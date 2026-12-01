// Uses Qualcomm's public GenieX C API and unmodified Maven AAR libraries.
// Mirrors the official Android demo's init -> create -> template -> generate flow.
#include "geniex.h"
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <unistd.h>

static void checked(int code, const char* stage) {
    if (!code) return;
    fprintf(stderr,"GENIEX_FAIL stage=%s code=%d message=%s\n",stage,code,geniex_get_error_message((geniex_ErrorCode)code));
    exit(2);
}
int main(int argc,char** argv) {
    if(argc<3){fprintf(stderr,"Usage: geniex-probe cpu|npu MODEL [PROMPT]\n");return 1;}
    bool npu=strcmp(argv[1],"npu")==0;
    printf("GENIEX_PROBE backend=%s pid=%d\n",argv[1],getpid());fflush(stdout);
    checked(geniex_set_log_level(GENIEX_LOG_LEVEL_INFO),"log");
    checked(geniex_init(),"init");
    void* plugin=dlopen("./libgeniex_plugin_llama_cpp.so",RTLD_NOW|RTLD_LOCAL);
    if(!plugin){fprintf(stderr,"PLUGIN_LOAD_FAILED %s\n",dlerror());return 3;}
    auto id=(geniex_plugin_id_func)dlsym(plugin,"plugin_id");
    auto create=(geniex_create_plugin_func)dlsym(plugin,"create_plugin");
    if(!id||!create)return 4;
    checked(geniex_register_plugin(id,create),"register");
    geniex_LlmCreateInput in{};
    const char* requested=getenv("GENIEX_PROBE_DEVICE");
    in.model_path=argv[2];in.plugin_id="llama_cpp";in.device_id=npu?(requested?requested:"HTP0"):nullptr;
    in.config.n_ctx=512;in.config.n_threads=2;in.config.n_threads_batch=2;
    in.config.n_batch=64;in.config.n_ubatch=64;in.config.n_seq_max=1;
    in.config.n_gpu_layers=npu?99:0;in.config.power_mode=GENIEX_POWER_MODE_BALANCED;
    geniex_LLM* llm=nullptr;
    checked(geniex_llm_create(&in,&llm),"load");
    geniex_LlmChatMessage message{};message.role="user";
    message.content=argc>3?argv[3]:"将以下文本翻译为中文，注意只需要输出翻译后的结果，不要额外解释：\n\nHello world.";
    geniex_LlmApplyChatTemplateInput chat{};chat.messages=&message;chat.message_count=1;chat.add_generation_prompt=true;
    geniex_LlmApplyChatTemplateOutput templated{};
    checked(geniex_llm_apply_chat_template(llm,&chat,&templated),"template");
    printf("PROMPT=%s\n",templated.formatted_text);fflush(stdout);
    geniex_SamplerConfig sampler{};sampler.temperature=0;sampler.top_k=20;sampler.top_p=.8f;sampler.repetition_penalty=1;sampler.seed=1;
    geniex_GenerationConfig config{};config.max_tokens=32;config.sampler_config=&sampler;
    geniex_LlmGenerateInput request{};request.prompt_utf8=templated.formatted_text;request.config=&config;
    geniex_LlmGenerateOutput output{};
    checked(geniex_llm_generate(llm,&request,&output),"generate");
    printf("RESULT=%s\nPROFILE ttft_us=%lld generated=%lld decode_tps=%.3f\n",output.full_text,(long long)output.profile_data.ttft,(long long)output.profile_data.generated_tokens,output.profile_data.decoding_speed);fflush(stdout);
    geniex_free(output.full_text);geniex_free(templated.formatted_text);
    checked(geniex_llm_destroy(llm),"destroy");checked(geniex_deinit(),"deinit");
}
