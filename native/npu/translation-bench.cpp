#include "geniex.h"
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <dlfcn.h>
#include <fstream>
#include <iterator>
#include <string>
using Clock = std::chrono::steady_clock;
static double ms(Clock::time_point a, Clock::time_point b) { return std::chrono::duration<double,std::milli>(b-a).count(); }
static void check(int code) { if(code) { fprintf(stderr,"BENCH_ERROR %d %s\n",code,geniex_get_error_message((geniex_ErrorCode)code)); exit(2); } }
struct Stream { Clock::time_point start; double first=-1; };
static bool token(const char*,void* ptr) { auto& s=*(Stream*)ptr; if(s.first<0)s.first=ms(s.start,Clock::now()); return true; }
int main(int argc,char** argv) {
    if(argc!=4)return 1;
    check(geniex_set_log_level(GENIEX_LOG_LEVEL_INFO)); check(geniex_init());
    auto plugin=dlopen("./libgeniex_plugin_llama_cpp.so",RTLD_NOW|RTLD_LOCAL);
    if(!plugin){fprintf(stderr,"%s\n",dlerror());return 2;}
    check(geniex_register_plugin((geniex_plugin_id_func)dlsym(plugin,"plugin_id"),(geniex_create_plugin_func)dlsym(plugin,"create_plugin")));
    geniex_ResolveDeviceInput deviceIn{};deviceIn.plugin_id="llama_cpp";deviceIn.mode=argv[1];deviceIn.ngl_default=99;
    geniex_ResolveDeviceOutput device{};check(geniex_resolve_device(&deviceIn,&device));
    if(device.warning){fprintf(stderr,"Unexpected device coercion: %s\n",device.warning);return 3;}
    printf("DEVICE=%s\n",device.device_id?device.device_id:"CPU");
    geniex_LlmCreateInput in{};in.model_path=argv[2];in.plugin_id="llama_cpp";in.device_id=device.device_id;
    in.config.n_ctx=4096;in.config.n_threads=4;in.config.n_threads_batch=4;in.config.n_batch=64;in.config.n_ubatch=64;
    in.config.n_seq_max=1;in.config.n_gpu_layers=device.ngl;in.config.power_mode=GENIEX_POWER_MODE_BALANCED;
    geniex_LLM* model=nullptr;auto load=Clock::now();check(geniex_llm_create(&in,&model));double loadMs=ms(load,Clock::now());
    std::ifstream file(argv[3]);std::string source((std::istreambuf_iterator<char>(file)),{});if(source.empty())return 4;
    std::string prompt="将以下文本翻译为简体中文，注意**只需要输出翻译后的结果，不要额外解释**：\n\n"+source;
    geniex_LlmChatMessage messages[2]{};
    messages[0].role="system";messages[0].content="你是翻译引擎。只输出译文，不要解释，不要复述原文，不要加格式标记。";
    messages[1].role="user";messages[1].content=prompt.c_str();
    for(int iteration=0;iteration<4;++iteration){
        check(geniex_llm_reset(model));
        geniex_LlmApplyChatTemplateInput chat{};chat.messages=messages;chat.message_count=2;chat.add_generation_prompt=true;
        geniex_LlmApplyChatTemplateOutput formatted{};check(geniex_llm_apply_chat_template(model,&chat,&formatted));
        geniex_SamplerConfig sampler{};sampler.temperature=0;sampler.top_k=20;sampler.top_p=.6f;sampler.repetition_penalty=1;sampler.seed=1;
        const char* stops[]={"<｜hy_place▁holder▁no▁2｜>","<｜hy_End｜>","<｜hy_Assistant｜>","<｜hy_User｜>","</s>","<|im_end|>","<|endoftext|>","<|eot_id|>"};
        geniex_GenerationConfig config{};config.max_tokens=768;config.sampler_config=&sampler;config.stop=stops;config.stop_count=8;
        Stream stream{Clock::now()};geniex_LlmGenerateInput request{};request.prompt_utf8=formatted.formatted_text;request.config=&config;request.on_token=token;request.user_data=&stream;
        geniex_LlmGenerateOutput output{};check(geniex_llm_generate(model,&request,&output));double total=ms(stream.start,Clock::now());auto& p=output.profile_data;
        printf("BENCH {\"iteration\":%d,\"load_ms\":%.3f,\"first_callback_ms\":%.3f,\"total_ms\":%.3f,\"ttft_ms\":%.3f,\"prefill_tps\":%.3f,\"decode_tps\":%.3f,\"prompt_tokens\":%lld,\"generated_tokens\":%lld,\"stop\":\"%s\"}\n",iteration,loadMs,stream.first,total,p.ttft/1000.,p.prefill_speed,p.decoding_speed,(long long)p.prompt_tokens,(long long)p.generated_tokens,p.stop_reason?p.stop_reason:"");
        printf("TEXT_HEX ");if(output.full_text)for(auto s=(const unsigned char*)output.full_text;*s;++s)printf("%02x",*s);printf("\n");fflush(stdout);
        geniex_free(output.full_text);geniex_free(formatted.formatted_text);
        auto& g=formatted.chat_template_grammar;geniex_free(g.grammar);geniex_free(g.generation_prompt);for(int i=0;i<g.trigger_count;++i)geniex_free(g.triggers[i].value);geniex_free(g.triggers);geniex_free(g.preserved_tokens);
    }
    check(geniex_llm_destroy(model));geniex_free(device.device_id);check(geniex_deinit());
}
