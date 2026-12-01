// JNI bridge for a locally built llama.cpp (arm64 dotprod/i8mm) with per-token streaming.
//
// The .so files are committed under app/src/main/jniLibs/arm64-v8a, so the normal Gradle build
// needs no NDK. Rebuild notes (WSL/Linux, NDK r27):
//
//   cmake -S llama.cpp -B llama.cpp/build -G "Unix Makefiles" -DCMAKE_BUILD_TYPE=Release \
//     -DBUILD_SHARED_LIBS=ON -DLLAMA_CURL=OFF -DGGML_OPENMP=OFF \
//     -DGGML_CPU_ARM_ARCH="armv8.2-a+dotprod+i8mm" \
//     -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
//     -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31
// Rebuild with app/native/build.sh (it caps make at -j4 to stay inside the available memory).
//   $NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang++ --target=aarch64-linux-android31 \
//     -shared -fPIC -O2 -std=c++17 -I llama.cpp/include -I llama.cpp/ggml/include \
//     app/native/hellajni.cpp -o libhellajni.so -L llama.cpp/build/ggml -L llama.cpp/build/src \
//     -lllama -lggml -llog
//
// Ship libggml.so, libggml-base.so, libggml-cpu.so, libllama.so and libhellajni.so.

#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

#define HELLA_TAG "HellaLlama"
#define HELLA_LOGI(...) __android_log_print(ANDROID_LOG_INFO, HELLA_TAG, __VA_ARGS__)

namespace {

// llama.cpp hands back one token at a time, and a byte level BPE splits a single character across two
// tokens. NewStringUTF refuses the half character left at the end of a progress callback and aborts the
// process, so the text is decoded here: a callback drops the incomplete tail for the next piece to
// finish, and the finished text keeps its place with U+FFFD.
jstring newJavaString(JNIEnv *env, const std::string &text, bool completeOnly) {
    std::vector<jchar> utf16;
    utf16.reserve(text.size());
    size_t i = 0;
    while (i < text.size()) {
        const unsigned char lead = (unsigned char)text[i];
        size_t need = 0;
        unsigned int code = 0;
        if (lead < 0x80) {
            need = 1;
            code = lead;
        } else if ((lead & 0xE0) == 0xC0) {
            need = 2;
            code = lead & 0x1F;
        } else if ((lead & 0xF0) == 0xE0) {
            need = 3;
            code = lead & 0x0F;
        } else if ((lead & 0xF8) == 0xF0) {
            need = 4;
            code = lead & 0x07;
        } else {
            if (completeOnly) break;
            utf16.push_back(0xFFFD);
            i++;
            continue;
        }
        bool complete = i + need <= text.size();
        for (size_t k = 1; complete && k < need; k++) {
            const unsigned char byte = (unsigned char)text[i + k];
            if ((byte & 0xC0) != 0x80) {
                complete = false;
            } else {
                code = (code << 6) | (byte & 0x3F);
            }
        }
        if (!complete || code > 0x10FFFF) {
            if (completeOnly) break;
            utf16.push_back(0xFFFD);
            i++;
            continue;
        }
        if (code < 0x10000) {
            utf16.push_back((jchar)code);
        } else {
            code -= 0x10000;
            utf16.push_back((jchar)(0xD800 + (code >> 10)));
            utf16.push_back((jchar)(0xDC00 + (code & 0x3FF)));
        }
        i += need;
    }
    if (utf16.empty()) {
        return env->NewStringUTF("");
    }
    return env->NewString(utf16.data(), (jsize)utf16.size());
}

struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    llama_sampler *smpl = nullptr;
    int n_batch = 512;
    std::string chat_template;
    std::atomic<bool> cancelled{false};
};

class UtfString {
public:
    UtfString(JNIEnv *env, jstring value) : env(env), value(value) {
        chars = value ? env->GetStringUTFChars(value, nullptr) : "";
    }
    ~UtfString() {
        if (chars && value) {
            env->ReleaseStringUTFChars(value, chars);
        }
    }
    const char *c_str() const { return chars ? chars : ""; }

private:
    JNIEnv *env;
    jstring value;
    const char *chars;
};

long long elapsedMs(std::chrono::steady_clock::time_point from) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - from).count();
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_tools123_epubreader_data_offline_NativeLlama_nativeLoad(JNIEnv *env, jobject, jstring path, jint nCtx, jint nThreads, jint nBatch) {
    // llama.cpp is very chatty at debug/info level (per-node graph dumps); only forward warnings up.
    llama_log_set([](ggml_log_level level, const char *text, void *) {
        if (level >= GGML_LOG_LEVEL_WARN) {
            HELLA_LOGI("%s", text);
        }
    }, nullptr);

    UtfString file(env, path);
    llama_model_params mp = llama_model_default_params();
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nCtx > 0 ? nCtx : 4096;
    cp.n_batch = nBatch > 0 ? nBatch : 512;
    cp.n_threads = nThreads > 0 ? nThreads : cp.n_threads;
    cp.n_threads_batch = nThreads > 0 ? nThreads : cp.n_threads;

    auto *session = new Session();
    session->n_batch = cp.n_batch;
    cp.abort_callback = [](void *data) { return static_cast<Session *>(data)->cancelled.load(); };
    cp.abort_callback_data = session;
    // Read the weights into anonymous memory. A file-backed mapping gets its pages evicted under
    // memory pressure, and every decode pass then re-faults the whole 1.1GB model: a measured
    // 47s first translation instead of 4s. Fall back to a locked mapping if that fails.
    mp.load_mode = LLAMA_LOAD_MODE_NONE;
    session->model = llama_model_load_from_file(file.c_str(), mp);
    if (!session->model) {
        HELLA_LOGI("weights did not fit in RAM, retrying with a locked mapping");
        mp.load_mode = LLAMA_LOAD_MODE_MMAP_MLOCK;
        session->model = llama_model_load_from_file(file.c_str(), mp);
    }
    if (!session->model) {
        delete session;
        return 0;
    }
    session->ctx = llama_init_from_model(session->model, cp);
    if (!session->ctx) {
        llama_model_free(session->model);
        delete session;
        return 0;
    }
    const char *tpl = llama_model_chat_template(session->model, nullptr);
    if (tpl) {
        session->chat_template = tpl;
    }
    HELLA_LOGI("loaded ctx=%d batch=%d load=%s chat_template=%s", cp.n_ctx, cp.n_batch,
               llama_load_mode_name(mp.load_mode), session->chat_template.empty() ? "none" : "found");
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT jstring JNICALL Java_com_tools123_epubreader_data_offline_NativeLlama_nativeSystemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

JNIEXPORT void JNICALL
Java_com_tools123_epubreader_data_offline_NativeLlama_nativeCancel(JNIEnv *, jobject, jlong handle) {
    if (handle) {
        reinterpret_cast<Session *>(handle)->cancelled.store(true);
    }
}

JNIEXPORT void JNICALL
Java_com_tools123_epubreader_data_offline_NativeLlama_nativeRelease(JNIEnv *, jobject, jlong handle) {
    if (!handle) {
        return;
    }
    auto *session = reinterpret_cast<Session *>(handle);
    if (session->smpl) {
        llama_sampler_free(session->smpl);
    }
    if (session->ctx) {
        llama_free(session->ctx);
    }
    if (session->model) {
        llama_model_free(session->model);
    }
    delete session;
}

// One completion run. [systemPrompt] may be null and only adds a system turn when it carries text;
// [penaltyRepeat] and [stops] stay off (1.0 / empty) for the production path. The debug bench turns
// them on to measure how far the same weights move when output repeats itself or leaks chat markup.
//
// stats: [0]=promptEvalMs [1]=generateMs [2]=tokensGenerated [3]=firstTokenMs [4]=totalMs
// onToken is a Kotlin lambda (Function1<String, Unit>) called with the text produced so far.
static jstring runCompletion(
        JNIEnv *env, Session *session, jstring prompt, jstring systemPrompt, jint maxTokens,
        jfloat temperature, jfloat topP, jint topK, jfloat penaltyRepeat,
        const std::vector<std::string> &stops, jlongArray stats, jobject onToken,
        const std::vector<llama_chat_message> *history = nullptr, bool directAnswer = false) {
    session->cancelled.store(false);

    jmethodID invoke = nullptr;
    if (onToken) {
        jclass cls = env->GetObjectClass(onToken);
        invoke = env->GetMethodID(cls, "invoke", "(Ljava/lang/Object;)Ljava/lang/Object;");
        if (!invoke && env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }

    const llama_vocab *vocab = llama_model_get_vocab(session->model);
    UtfString promptText(env, prompt);
    UtfString systemText(env, systemPrompt);

    // Wrap the instruction in the model's own chat template. A bare prompt makes the model start
    // the answer with stray punctuation, because the GGUF was trained on chat-formatted input.
    std::string full = promptText.c_str();
    if (!session->chat_template.empty()) {
        std::vector<llama_chat_message> messages;
        const char *system = systemText.c_str();
        if (system && system[0]) {
            messages.push_back(llama_chat_message{ "system", system });
        }
        if (history) messages.insert(messages.end(), history->begin(), history->end());
        else messages.push_back(llama_chat_message{ "user", promptText.c_str() });
        std::vector<char> formatted(full.size() * 2 + 256 + (system ? strlen(system) * 2 : 0));
        int32_t applied = llama_chat_apply_template(
            session->chat_template.c_str(), messages.data(), (int32_t)messages.size(), true,
            formatted.data(), (int32_t)formatted.size());
        if (applied > (int32_t)formatted.size()) {
            formatted.resize(applied);
            applied = llama_chat_apply_template(session->chat_template.c_str(), messages.data(),
                (int32_t)messages.size(), true, formatted.data(), (int32_t)formatted.size());
        }
        if (applied > 0) {
            full.assign(formatted.data(), (size_t)applied);
        } else {
            HELLA_LOGI("chat template rejected code=%d, using plain prompt", applied);
        }
    }

    // Structured annotation needs the answer budget, not a long reasoning preamble.
    if (directAnswer) full += "<think></think>\n";

    std::vector<llama_token> tokens;
    {
        const int32_t len = (int32_t)full.size();
        tokens.resize((size_t)len + 8);
        int32_t n = llama_tokenize(vocab, full.c_str(), len, tokens.data(), (int32_t)tokens.size(), true, true);
        if (n < 0) {
            tokens.resize((size_t)-n);
            n = llama_tokenize(vocab, full.c_str(), len, tokens.data(), (int32_t)tokens.size(), true, true);
        }
        if (n < 0) {
            return env->NewStringUTF("");
        }
        tokens.resize((size_t)n);
    }
    if (tokens.size() + maxTokens >= llama_n_ctx(session->ctx)) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Conversation exceeds context; start a new chat");
        return nullptr;
    }
    if (tokens.empty()) {
        return env->NewStringUTF("");
    }

    if (session->smpl) {
        llama_sampler_free(session->smpl);
        session->smpl = nullptr;
    }
    session->smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (temperature > 0.0f) {
        llama_sampler_chain_add(session->smpl, llama_sampler_init_temp(temperature));
        if (topK > 0) {
            llama_sampler_chain_add(session->smpl, llama_sampler_init_top_k(topK));
        }
        if (topP > 0.0f) {
            llama_sampler_chain_add(session->smpl, llama_sampler_init_top_p(topP, 1.0f));
        }
        // Penalties scan the whole vocabulary, so they go after the truncators on purpose.
        if (penaltyRepeat > 0.0f && penaltyRepeat != 1.0f) {
            llama_sampler_chain_add(session->smpl, llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab), 64, penaltyRepeat, 0.0f, 0.0f));
        }
    }
    llama_sampler_chain_add(session->smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    auto totalStart = std::chrono::steady_clock::now();
    auto promptStart = std::chrono::steady_clock::now();

    // Every request is its own conversation. Left alone, the previous request's KV sits in front of
    // the model: prefill got slower run over run (2061ms then 3676ms for prompts of the same size on
    // one web page), the answers collapsed to one or two tokens, and once the accumulated positions
    // reached n_ctx the prefill failed outright. That is what made page translation look dead.
    llama_memory_clear(llama_get_memory(session->ctx), false);

    const int n_ctx = llama_n_ctx(session->ctx);
    int processed = 0;
    bool failed = false;
    while (processed < (int)tokens.size() && !session->cancelled.load()) {
        int chunk = std::min(session->n_batch, (int)tokens.size() - processed);
        llama_batch batch = llama_batch_get_one(tokens.data() + processed, chunk);
        if (llama_decode(session->ctx, batch) != 0) {
            failed = true;
            break;
        }
        processed += chunk;
        if (processed >= n_ctx) {
            failed = true;
            break;
        }
    }
    const long long promptMs = elapsedMs(promptStart);

    std::string out;
    long long firstTokenMs = -1;
    int generated = 0;
    auto generateStart = std::chrono::steady_clock::now();
    if (!failed) {
        for (int i = 0; i < maxTokens && !session->cancelled.load(); i++) {
            llama_token token = llama_sampler_sample(session->smpl, session->ctx, -1);
            if (llama_vocab_is_eog(vocab, token)) {
                break;
            }
            char piece[128];
            int len = llama_token_to_piece(vocab, token, piece, (int)sizeof(piece) - 1, 0, true);
            if (len > 0) {
                piece[len] = '\0';
                out.append(piece);
                bool stopped = false;
                for (const std::string &stop : stops) {
                    if (stop.empty()) {
                        continue;
                    }
                    size_t at = out.find(stop);
                    if (at != std::string::npos) {
                        out.erase(at);
                        stopped = true;
                        break;
                    }
                }
                if (stopped) {
                    break;
                }
            }
            generated++;
            if (firstTokenMs < 0) {
                firstTokenMs = elapsedMs(generateStart);
            }
            if (invoke && (generated % 3 == 0 || i + 1 == maxTokens)) {
                jstring partial = newJavaString(env, out, true);
                env->CallObjectMethod(onToken, invoke, partial);
                env->DeleteLocalRef(partial);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    break;
                }
                if (session->cancelled.load()) {
                    break;
                }
            }
            if (llama_decode(session->ctx, llama_batch_get_one(&token, 1)) != 0) {
                break;
            }
        }
    }
    const long long generateMs = elapsedMs(generateStart);

    if (stats && env->GetArrayLength(stats) >= 5) {
        jlong values[5] = {promptMs, generateMs, generated, firstTokenMs, elapsedMs(totalStart)};
        env->SetLongArrayRegion(stats, 0, 5, values);
    }
    HELLA_LOGI("complete prompt_ms=%lld gen_ms=%lld tokens=%d", promptMs, generateMs, generated);
    return newJavaString(env, out, false);
}

// Production entry point: no system turn, no repetition penalty, no stop strings.
JNIEXPORT jstring JNICALL Java_com_tools123_epubreader_data_offline_NativeLlama_nativeComplete(
    JNIEnv *env, jobject, jlong handle, jstring prompt, jint maxTokens, jfloat temperature, jfloat topP, jint topK,
    jlongArray stats, jobject onToken) {
    if (!handle) {
        return env->NewStringUTF("");
    }
    return runCompletion(env, reinterpret_cast<Session *>(handle), prompt, nullptr, maxTokens, temperature, topP,
        topK, 1.0f, std::vector<std::string>(), stats, onToken);
}

// The same run with the knobs the debug bench compares: a system turn, a repetition penalty over the
// last 64 tokens, and stop strings that cut the answer where chat markup starts.
JNIEXPORT jstring JNICALL Java_com_tools123_epubreader_data_offline_NativeLlama_nativeCompleteEx(
    JNIEnv *env, jobject, jlong handle, jstring systemPrompt, jstring prompt, jint maxTokens, jfloat temperature,
    jfloat topP, jint topK, jfloat penaltyRepeat, jobjectArray stopStrings, jlongArray stats, jobject onToken) {
    if (!handle) {
        return env->NewStringUTF("");
    }
    std::vector<std::string> stops;
    if (stopStrings) {
        for (jsize index = 0; index < env->GetArrayLength(stopStrings); ++index) {
            jstring value = (jstring) env->GetObjectArrayElement(stopStrings, index);
            if (value) {
                {
                    UtfString text(env, value);
                    stops.emplace_back(text.c_str());
                }
                env->DeleteLocalRef(value);
            }
        }
    }
    return runCompletion(env, reinterpret_cast<Session *>(handle), prompt, systemPrompt, maxTokens, temperature,
        topP, topK, penaltyRepeat, stops, stats, onToken);
}

JNIEXPORT jstring JNICALL Java_com_tools123_epubreader_data_offline_NativeLlama_nativeChat(
    JNIEnv *env, jobject, jlong handle, jobjectArray roles, jobjectArray contents, jobject onToken) {
    if (!handle) return env->NewStringUTF("");
    const jsize count = env->GetArrayLength(roles);
    if (count != env->GetArrayLength(contents)) return env->NewStringUTF("");
    std::vector<std::string> roleValues, textValues;
    for (jsize i = 0; i < count; ++i) {
        auto role = (jstring)env->GetObjectArrayElement(roles, i);
        auto text = (jstring)env->GetObjectArrayElement(contents, i);
        { UtfString r(env, role), t(env, text); roleValues.emplace_back(r.c_str()); textValues.emplace_back(t.c_str()); }
        env->DeleteLocalRef(role); env->DeleteLocalRef(text);
    }
    std::vector<llama_chat_message> messages;
    for (jsize i = 0; i < count; ++i) messages.push_back({roleValues[i].c_str(), textValues[i].c_str()});
    return runCompletion(env, reinterpret_cast<Session *>(handle), nullptr, nullptr, 512, 0.1f, 0.95f,
        50, 1.1f, {}, nullptr, onToken, &messages);
}

JNIEXPORT jstring JNICALL Java_com_tools123_epubreader_data_offline_NativeLlama_nativeAnnotation(
    JNIEnv *env, jobject, jlong handle, jstring prompt, jobject onToken) {
    if (!handle) return env->NewStringUTF("");
    return runCompletion(env, reinterpret_cast<Session *>(handle), prompt, nullptr, 384, 0.1f, 0.95f,
        50, 1.0f, {"\n\n", "\nWait", "\nBut"}, nullptr, onToken, nullptr, true);
}

} // extern "C"
