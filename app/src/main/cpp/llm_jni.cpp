// JNI bridge between the Kotlin app and llama.cpp.
// Generation is pull-based: Kotlin calls nativeNext() repeatedly, so no JNI callbacks are needed.
#include <jni.h>
#include <android/log.h>
#include <cmath>
#include <cstdio>
#include <random>
#include <string>
#include <vector>
#include "llama.h"

#define LOG_TAG "CompanionLLM"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct Engine {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    llama_sampler *sampler = nullptr;
    const llama_vocab *vocab = nullptr;
    int remaining = 0;
    bool active = false;
    int generated = 0;
    int promptTokens = 0;
    llama_token firstTok = -1;
    int nanCount = 0;
    int logitCount = 0;
    std::string held;  // bytes that do not form a complete UTF-8 character yet
};

bool backendReady = false;

// Last error message from llama.cpp, shown in the app so load failures are not a mystery.
std::string gLastError;

void logCallback(enum ggml_log_level level, const char *text, void *) {
    if (level == GGML_LOG_LEVEL_ERROR) {
        gLastError += text;
    }
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "%s", text);
}

void ensureBackend() {
    if (!backendReady) {
        llama_log_set(logCallback, nullptr);
        llama_backend_init();
        backendReady = true;
    }
}

// Length of the prefix of s that ends on a complete UTF-8 character.
size_t completeUtf8Prefix(const std::string &s) {
    const size_t n = s.size();
    for (size_t back = 1; back <= 4 && back <= n; ++back) {
        const unsigned char c = static_cast<unsigned char>(s[n - back]);
        if ((c & 0xC0) == 0x80) continue;  // continuation byte, keep looking for the lead byte
        const size_t need = (c >= 0xF0) ? 4 : (c >= 0xE0) ? 3 : (c >= 0xC0) ? 2 : 1;
        return need > back ? n - back : n;
    }
    return n;
}

void freeEngine(Engine *e) {
    if (!e) return;
    if (e->sampler) llama_sampler_free(e->sampler);
    if (e->ctx) llama_free(e->ctx);
    if (e->model) llama_model_free(e->model);
    delete e;
}

// Java String from UTF-8 bytes (NewStringUTF cannot handle 4-byte characters such as emoji).
jstring toJavaString(JNIEnv *env, const std::string &s) {
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(s.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(s.size()),
                            reinterpret_cast<const jbyte *>(s.data()));
    jclass strCls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    return static_cast<jstring>(env->NewObject(strCls, ctor, bytes, charset));
}

// UTF-8 bytes from a Java String.
std::string fromJavaString(JNIEnv *env, jstring js) {
    if (!js) return "";
    jclass strCls = env->GetObjectClass(js);
    jmethodID getBytes = env->GetMethodID(strCls, "getBytes", "(Ljava/lang/String;)[B");
    jstring charset = env->NewStringUTF("UTF-8");
    jbyteArray arr = static_cast<jbyteArray>(env->CallObjectMethod(js, getBytes, charset));
    jsize len = env->GetArrayLength(arr);
    std::string out(static_cast<size_t>(len), '\0');
    env->GetByteArrayRegion(arr, 0, len, reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_app_companion_NativeLlm_nativeLoad(JNIEnv *env, jobject, jstring jpath, jint threads,
                                        jint nCtx) {
    ensureBackend();
    gLastError.clear();
    const std::string path = fromJavaString(env, jpath);

    llama_model *model = llama_model_load_from_file(path.c_str(), llama_model_default_params());
    if (!model) {
        LOGE("Failed to load model: %s", path.c_str());
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(nCtx);
    cparams.n_batch = static_cast<uint32_t>(nCtx);
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;

    llama_context *ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        LOGE("Failed to create context");
        llama_model_free(model);
        return 0;
    }

    Engine *e = new Engine();
    e->model = model;
    e->ctx = ctx;
    e->vocab = llama_model_get_vocab(model);
    return reinterpret_cast<jlong>(e);
}

// Formats the chat with the model's own template, runs the prompt, and prepares sampling.
extern "C" JNIEXPORT jboolean JNICALL
Java_app_companion_NativeLlm_nativeStart(JNIEnv *env, jobject, jlong handle, jobjectArray roles,
                                         jobjectArray contents, jint maxTokens,
                                         jfloat temperature, jint topK, jfloat topP,
                                         jfloat repeatPenalty) {
    Engine *e = reinterpret_cast<Engine *>(handle);
    if (!e) return JNI_FALSE;

    const jsize n = env->GetArrayLength(roles);
    std::vector<std::string> roleStr;
    std::vector<std::string> textStr;
    for (jsize i = 0; i < n; ++i) {
        roleStr.push_back(fromJavaString(env, static_cast<jstring>(env->GetObjectArrayElement(roles, i))));
        textStr.push_back(fromJavaString(env, static_cast<jstring>(env->GetObjectArrayElement(contents, i))));
    }
    std::vector<llama_chat_message> msgs;
    for (jsize i = 0; i < n; ++i) {
        msgs.push_back({roleStr[i].c_str(), textStr[i].c_str()});
    }

    const char *tmpl = llama_model_chat_template(e->model, nullptr);
    std::vector<char> buf(8192);
    int32_t len = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, buf.data(),
                                            static_cast<int32_t>(buf.size()));
    if (len < 0) {
        LOGE("Chat template failed");
        return JNI_FALSE;
    }
    if (static_cast<size_t>(len) > buf.size()) {
        buf.resize(static_cast<size_t>(len));
        len = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, buf.data(),
                                        static_cast<int32_t>(buf.size()));
    }
    const std::string prompt(buf.data(), static_cast<size_t>(len));

    // Tokenize: a negative return value is the number of tokens needed.
    const int32_t needed = -llama_tokenize(e->vocab, prompt.c_str(),
                                           static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (needed <= 0) return JNI_FALSE;
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    const int32_t count = llama_tokenize(e->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                                         tokens.data(), needed, true, true);
    if (count < 0) return JNI_FALSE;
    tokens.resize(static_cast<size_t>(count));
    e->promptTokens = count;

    const int32_t nCtx = static_cast<int32_t>(llama_n_ctx(e->ctx));
    if (count + maxTokens > nCtx) {
        LOGE("Prompt too long: %d tokens (context %d)", count, nCtx);
        return JNI_FALSE;
    }

    // Each reply resends the whole conversation, so start from an empty cache.
    llama_memory_clear(llama_get_memory(e->ctx), true);
    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()));
    if (llama_decode(e->ctx, batch) != 0) {
        LOGE("Prompt decode failed");
        return JNI_FALSE;
    }

    if (e->sampler) llama_sampler_free(e->sampler);
    e->sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    // Order matters: penalties first, then the filters, then temperature, then the final pick.
    if (repeatPenalty > 1.0f) {
        llama_sampler_chain_add(e->sampler, llama_sampler_init_penalties(
            llama_vocab_n_tokens(e->vocab), 64, repeatPenalty, 0.0f, 0.0f));
    }
    if (topK > 0) {
        llama_sampler_chain_add(e->sampler, llama_sampler_init_top_k(topK));
    }
    if (topP < 1.0f) {
        llama_sampler_chain_add(e->sampler, llama_sampler_init_top_p(topP, 1));
    }
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(e->sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(e->sampler, llama_sampler_init_temp(temperature));
        std::random_device rd;
        llama_sampler_chain_add(e->sampler, llama_sampler_init_dist(rd()));
    }

    // Diagnostics: how many logits are valid after the prompt.
    const float *logits = llama_get_logits_ith(e->ctx, -1);
    e->logitCount = llama_vocab_n_tokens(e->vocab);
    e->nanCount = 0;
    if (logits) {
        for (int i = 0; i < e->logitCount; ++i) {
            if (std::isnan(logits[i])) e->nanCount++;
        }
    }
    e->generated = 0;
    e->firstTok = -1;

    e->remaining = maxTokens;
    e->held.clear();
    e->active = true;
    return JNI_TRUE;
}

// Returns the next piece of text, or null when the reply is finished.
extern "C" JNIEXPORT jstring JNICALL
Java_app_companion_NativeLlm_nativeNext(JNIEnv *env, jobject, jlong handle) {
    Engine *e = reinterpret_cast<Engine *>(handle);
    if (!e) return nullptr;

    while (e->active) {
        if (e->remaining <= 0) {
            e->active = false;
            break;
        }
        const llama_token tok = llama_sampler_sample(e->sampler, e->ctx, -1);
        if (e->generated == 0) e->firstTok = tok;
        if (llama_vocab_is_eog(e->vocab, tok)) {
            e->active = false;
            break;
        }
        llama_sampler_accept(e->sampler, tok);
        e->remaining--;
        e->generated++;

        llama_token next = tok;
        llama_batch batch = llama_batch_get_one(&next, 1);
        if (llama_decode(e->ctx, batch) != 0) {
            LOGE("Decode failed during generation");
            e->active = false;
            break;
        }

        char piece[256];
        const int32_t n = llama_token_to_piece(e->vocab, tok, piece, sizeof(piece), 0, false);
        if (n > 0) e->held.append(piece, static_cast<size_t>(n));

        const size_t ready = completeUtf8Prefix(e->held);
        if (ready > 0) {
            std::string out = e->held.substr(0, ready);
            e->held.erase(0, ready);
            return toJavaString(env, out);
        }
    }

    if (!e->held.empty()) {
        std::string out = e->held;
        e->held.clear();
        return toJavaString(env, out);
    }
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_app_companion_NativeLlm_nativeFree(JNIEnv *, jobject, jlong handle) {
    freeEngine(reinterpret_cast<Engine *>(handle));
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_companion_NativeLlm_nativeLastError(JNIEnv *env, jobject) {
    return toJavaString(env, gLastError.empty() ? std::string("unknown error") : gLastError);
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_companion_NativeLlm_nativeDebug(JNIEnv *env, jobject, jlong handle) {
    Engine *e = reinterpret_cast<Engine *>(handle);
    if (!e) return toJavaString(env, std::string("no engine"));
    char buf[256];
    const int eog = (e->firstTok >= 0) ? (llama_vocab_is_eog(e->vocab, e->firstTok) ? 1 : 0) : -1;
    snprintf(buf, sizeof(buf),
             "generated=%d, prompt_tokens=%d, first_token=%d, first_is_end=%d, nan_logits=%d of %d",
             e->generated, e->promptTokens, static_cast<int>(e->firstTok), eog, e->nanCount,
             e->logitCount);
    return toJavaString(env, std::string(buf));
}
