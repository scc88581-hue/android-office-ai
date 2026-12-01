// Standalone Android QNN probe: no APK install, app restart or production-model writes.
// QNN mode forbids CPU operator fallback. CPU recovery is a separate process.
#include "onnxruntime_c_api.h"
#include <chrono>
#include <cstdio>
#include <cstring>
#include <vector>
#include <unistd.h>

const OrtApi* api;
void check(OrtStatus* s) {
    if (!s) return;
    fprintf(stderr, "PROBE_ERROR code=%d message=%s\n", api->GetErrorCode(s), api->GetErrorMessage(s));
    api->ReleaseStatus(s);
    exit(2);
}
int main(int argc, char** argv) {
    if (argc < 3) { fprintf(stderr, "Usage: probe cpu|qnn model.onnx [prepare-only]\n"); return 1; }
    api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
    if (!api) return 3;
    printf("ORT=%s backend=%s pid=%d\n", OrtGetApiBase()->GetVersionString(), argv[1],getpid()); fflush(stdout);
    OrtEnv* env; check(api->CreateEnv(ORT_LOGGING_LEVEL_VERBOSE, "NpuProbe", &env));
    OrtSessionOptions* opts; check(api->CreateSessionOptions(&opts));
    check(api->SetIntraOpNumThreads(opts, 2));
    check(api->AddSessionConfigEntry(opts, "session.intra_op.allow_spinning", "0"));
    if (strcmp(argv[1], "qnn") == 0) {
        check(api->RegisterExecutionProviderLibrary(env, "QNNExecutionProvider", "./libonnxruntime_providers_qnn.so"));
        const OrtEpDevice* const* devices; size_t count;
        check(api->GetEpDevices(env, &devices, &count));
        const OrtEpDevice* selected = nullptr;
        for (size_t i=0;i<count;i++) {
            printf("EP=%s\n", api->EpDevice_EpName(devices[i]));
            if (strcmp(api->EpDevice_EpName(devices[i]), "QNNExecutionProvider") == 0) selected=devices[i];
        }
        fflush(stdout);
        if (!selected) { fprintf(stderr,"PROBE_ERROR no QNN device\n"); return 4; }
        const char* keys[]={"backend_path","htp_performance_mode","profiling_level","profiling_file_path"};
        const char* backend=getenv("QNN_PROBE_BACKEND");
        const char* values[]={backend ? backend : "./libQnnHtp.so","balanced","basic","./qnn-profile.csv"};
        check(api->SessionOptionsAppendExecutionProvider_V2(opts,env,&selected,1,keys,values,4));
        check(api->AddSessionConfigEntry(opts,"session.disable_cpu_ep_fallback","1"));
    }
    auto begin=std::chrono::steady_clock::now();
    OrtSession* session; check(api->CreateSession(env,argv[2],opts,&session));
    printf("SESSION_OK load_ms=%lld\n", (long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-begin).count()); fflush(stdout);
    if (argc > 3) return 0;
    OrtAllocator* allocator; check(api->GetAllocatorWithDefaultOptions(&allocator));
    char *inputName,*outputName;
    check(api->SessionGetInputName(session,0,allocator,&inputName));
    check(api->SessionGetOutputName(session,0,allocator,&outputName));
    // Static synthetic test model with known result: 2 + 3 = 5.
    std::vector<float> input(256,2.0f);
    std::vector<uint8_t> quantized(256,20);
    bool u8=getenv("PROBE_U8")!=nullptr;
    int64_t shape[]={1,1,16,16};
    OrtMemoryInfo* memory; check(api->CreateCpuMemoryInfo(OrtArenaAllocator,OrtMemTypeDefault,&memory));
    OrtValue* tensor; check(api->CreateTensorWithDataAsOrtValue(memory,u8?(void*)quantized.data():(void*)input.data(),u8?quantized.size():input.size()*sizeof(float),shape,4,u8?ONNX_TENSOR_ELEMENT_DATA_TYPE_UINT8:ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT,&tensor));
    const OrtValue* inputs[]={tensor};
    double total=0;
    for(int i=0;i<6;i++) {
        OrtValue* result=nullptr;
        begin=std::chrono::steady_clock::now();
        check(api->Run(session,nullptr,&inputName,inputs,1,&outputName,1,&result));
        double elapsed=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-begin).count();
        float* output; check(api->GetTensorMutableData(result,(void**)&output));
        auto value=[&](int j){return u8?((uint8_t*)output)[j]*.1f:output[j];};
        for(int j=0;j<256;j++) if(value(j)<4.99f||value(j)>5.01f) {fprintf(stderr,"WRONG_OUTPUT index=%d value=%f\n",j,value(j));return 5;}
        printf("RUN_OK iteration=%d ms=%.3f result=%f\n",i,elapsed,value(0));
        if(i)total+=elapsed;
        api->ReleaseValue(result);
    }
    printf("PASS backend=%s warm_mean_ms=%.3f\n",argv[1],total/5);
    api->ReleaseValue(tensor); api->ReleaseMemoryInfo(memory);
    allocator->Free(allocator,inputName);allocator->Free(allocator,outputName);
    api->ReleaseSession(session);api->ReleaseSessionOptions(opts);api->ReleaseEnv(env);
}

