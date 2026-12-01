// Persistent, private pipe worker. Never load vendor GGML into the app's JNI process.
#include "geniex.h"
#include <arpa/inet.h>
#include <sys/prctl.h>
#include <signal.h>
#include <unistd.h>
#include <dlfcn.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>

static FILE* wire;
static void frame(char kind, const std::string& text = {}) {
    uint32_t size = htonl(static_cast<uint32_t>(text.size()));
    if (fputc(kind, wire) == EOF || fwrite(&size, 4, 1, wire) != 1 ||
        (!text.empty() && fwrite(text.data(), 1, text.size(), wire) != text.size()) || fflush(wire)) _exit(3);
}
static void checked(int code, const char* stage) {
    if (code) throw std::runtime_error(std::string(stage) + ": " + geniex_get_error_message((geniex_ErrorCode)code));
}
static uint32_t number() {
    uint32_t value;
    if (fread(&value, 4, 1, stdin) != 1) throw std::runtime_error("Input closed");
    return ntohl(value);
}
static std::string string() {
    auto length = number();
    if (length > 1024 * 1024) throw std::runtime_error("Request too large");
    std::string result(length, '\0');
    if (length && fread(result.data(), 1, length, stdin) != length) throw std::runtime_error("Input truncated");
    return result;
}
static bool token(const char* value, void*) { frame('T', value ? value : ""); return true; }
static void linkVendorDrivers() {
    // An exec() worker uses ld.config's system namespace, not the Java classloader
    // namespace configured by uses-native-library. Keep driver dependencies in
    // sphal; adding /vendor/lib64 to LD_LIBRARY_PATH mixes incompatible system libs.
    // These platform APIs are optional and this adapter is scoped to tested SM8950.
    auto bridge = dlopen("libdl_android.so", RTLD_NOW | RTLD_LOCAL);
    if (!bridge) throw std::runtime_error(std::string("driver namespace bridge: ") + dlerror());
    auto getNamespace = (void* (*)(const char*))dlsym(bridge, "android_get_exported_namespace");
    auto linkNamespaces = (bool (*)(void*, void*, const char*))dlsym(bridge, "android_link_namespaces");
    if (!getNamespace || !linkNamespaces) throw std::runtime_error("Driver namespace API unavailable");
    auto vendor = getNamespace("sphal");
    auto current = getNamespace("default");
    // Only expose the two dependencies listed in this phone's public.libraries.txt.
    if (!vendor || !current) throw std::runtime_error("Driver linker namespace unavailable");
    if (!linkNamespaces(current, vendor, "libOpenCL.so:libcdsprpc.so")) {
        const char* error = dlerror();
        throw std::runtime_error(std::string("Cannot link public Qualcomm drivers: ") + (error ? error : "unknown"));
    }
}
int main(int argc, char** argv) {
    // Stop the DSP session even if Android kills the owning application mid-generation.
    pid_t parent = getppid();
    prctl(PR_SET_PDEATHSIG, SIGKILL);
    if (getppid() != parent || parent == 1) return 1;
    wire = fdopen(dup(STDOUT_FILENO), "wb");
    if (!wire) return 1;
    dup2(STDERR_FILENO, STDOUT_FILENO); // SDK diagnostics must never enter the binary protocol.
    setvbuf(stdout, nullptr, _IONBF, 0);
    try {
        if (argc != 3) throw std::runtime_error("Expected model and context size");
        linkVendorDrivers();
        checked(geniex_set_log_level(GENIEX_LOG_LEVEL_ERROR), "log");
        checked(geniex_init(), "init");
        auto plugin = dlopen("./libgeniex_plugin_llama_cpp.so", RTLD_NOW | RTLD_LOCAL);
        if (!plugin) throw std::runtime_error(dlerror());
        auto id = (geniex_plugin_id_func)dlsym(plugin, "plugin_id");
        auto create = (geniex_create_plugin_func)dlsym(plugin, "create_plugin");
        if (!id || !create) throw std::runtime_error("Missing plugin entry point");
        checked(geniex_register_plugin(id, create), "register");
        geniex_LlmCreateInput in{};
        in.model_path = argv[1]; in.plugin_id = "llama_cpp"; in.device_id = "HTP0";
        in.config.n_ctx = atoi(argv[2]); in.config.n_threads = 2; in.config.n_threads_batch = 2;
        in.config.n_batch = 64; in.config.n_ubatch = 64; in.config.n_seq_max = 1;
        in.config.n_gpu_layers = 99; in.config.power_mode = GENIEX_POWER_MODE_BALANCED;
        geniex_LLM* llm = nullptr;
        checked(geniex_llm_create(&in, &llm), "load");
        frame('R');
        while (true) {
            int command = fgetc(stdin);
            if (command == EOF || command == 'Q') break;
            if (command != 'G') throw std::runtime_error("Unknown command");
            bool reasoning = fgetc(stdin) == 1;
            auto maxTokens = number();
            auto count = number();
            if (count == 0 || count > 256 || maxTokens == 0 || maxTokens > 8192) throw std::runtime_error("Invalid request");
            std::vector<std::string> roles(count), contents(count);
            std::vector<geniex_LlmChatMessage> messages(count);
            for (size_t i = 0; i < count; ++i) {
                roles[i] = string(); contents[i] = string();
                messages[i].role = roles[i].c_str(); messages[i].content = contents[i].c_str();
            }
            // Each request supplies its entire history; never leak a previous book/chat's KV state.
            checked(geniex_llm_reset(llm), "reset");
            geniex_LlmApplyChatTemplateInput chat{};
            chat.messages = messages.data(); chat.message_count = count; chat.add_generation_prompt = true;
            geniex_LlmApplyChatTemplateOutput templated{};
            checked(geniex_llm_apply_chat_template(llm, &chat, &templated), "template");
            geniex_SamplerConfig sampler{};
            sampler.temperature = reasoning ? .1f : .7f; sampler.top_k = reasoning ? 50 : 20;
            sampler.top_p = reasoning ? .95f : .6f;
            sampler.repetition_penalty = reasoning ? 1.1f : 1; sampler.seed = -1;
            const char* stops[] = {"<｜hy_place▁holder▁no▁2｜>", "<｜hy_End｜>", "<｜hy_Assistant｜>", "<｜hy_User｜>", "</s>", "<|im_end|>", "<|endoftext|>", "<|eot_id|>"};
            geniex_GenerationConfig config{};
            config.max_tokens = maxTokens; config.sampler_config = &sampler;
            config.stop = stops; config.stop_count = sizeof(stops) / sizeof(stops[0]);
            geniex_LlmGenerateInput request{};
            request.prompt_utf8 = templated.formatted_text; request.config = &config; request.on_token = token;
            geniex_LlmGenerateOutput output{};
            int result = geniex_llm_generate(llm, &request, &output);
            geniex_free(templated.formatted_text);
            auto& grammar = templated.chat_template_grammar;
            geniex_free(grammar.grammar); geniex_free(grammar.generation_prompt);
            for (int i = 0; i < grammar.trigger_count; ++i) geniex_free(grammar.triggers[i].value);
            geniex_free(grammar.triggers); geniex_free(grammar.preserved_tokens);
            checked(result, "generate");
            frame('D', output.full_text ? output.full_text : "");
            geniex_free(output.full_text);
        }
        geniex_llm_destroy(llm);
        geniex_deinit();
        return 0;
    } catch (const std::exception& e) { frame('E', e.what()); return 2; }
}
