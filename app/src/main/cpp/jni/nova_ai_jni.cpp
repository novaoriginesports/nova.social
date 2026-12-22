#include <jni.h>
#include <android/log.h>
#include "llama.h"

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <new>
#include <string>
#include <vector>

namespace {
constexpr const char * LOG_TAG = "NovaLlama";
constexpr uint32_t CONTEXT_TOKENS = 2048;
constexpr int32_t MAX_NEW_TOKENS = 256;
constexpr int32_t THREADS = 4;

struct NovaSession {
    llama_model * model = nullptr;
    std::mutex generation_mutex;
    std::atomic<bool> cancelled{false};
};

void log_error(const char * message) {
    __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s", message);
}

void fill_batch(llama_batch_ext * batch, const llama_token * tokens, int32_t count, llama_pos start) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < count; ++i) {
        const int32_t index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (index < 0) return;
        const llama_pos position = start + i;
        llama_batch_ext_set_pos(batch, index, &position);
        if (i == count - 1) {
            llama_batch_ext_set_output_logits(batch, index, true);
        }
    }
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_music_bitchord_ai_NativeLlamaNovaChatEngine_nativeLoad(
    JNIEnv * env, jclass, jstring model_path
) {
    if (model_path == nullptr) return 0;
    const char * path = env->GetStringUTFChars(model_path, nullptr);
    if (path == nullptr) return 0;

    llama_backend_init();
    auto * session = new (std::nothrow) NovaSession();
    if (session == nullptr) {
        env->ReleaseStringUTFChars(model_path, path);
        llama_backend_free();
        return 0;
    }

    auto parameters = llama_model_default_params();
    parameters.n_gpu_layers = 0;
    session->model = llama_model_load_from_file(path, parameters);
    env->ReleaseStringUTFChars(model_path, path);

    if (session->model == nullptr) {
        log_error("Could not load the verified GGUF model.");
        delete session;
        llama_backend_free();
        return 0;
    }
    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_music_bitchord_ai_NativeLlamaNovaChatEngine_nativeGenerate(
    JNIEnv * env, jclass, jlong handle, jstring prompt, jobject callback
) {
    auto * session = reinterpret_cast<NovaSession *>(handle);
    if (session == nullptr || session->model == nullptr || prompt == nullptr || callback == nullptr) return -1;

    const char * prompt_chars = env->GetStringUTFChars(prompt, nullptr);
    if (prompt_chars == nullptr) return -1;
    const std::string prompt_text(prompt_chars);
    env->ReleaseStringUTFChars(prompt, prompt_chars);

    jclass callback_class = env->GetObjectClass(callback);
    if (callback_class == nullptr) return -1;
    const jmethodID on_token = env->GetMethodID(callback_class, "onToken", "(Ljava/lang/String;)Z");
    env->DeleteLocalRef(callback_class);
    if (on_token == nullptr) return -1;

    std::unique_lock<std::mutex> lock(session->generation_mutex);
    session->cancelled.store(false, std::memory_order_release);

    const llama_vocab * vocab = llama_model_get_vocab(session->model);
    if (vocab == nullptr) return -2;

    const int32_t required = -llama_tokenize(
        vocab, prompt_text.c_str(), static_cast<int32_t>(prompt_text.size()),
        nullptr, 0, true, true
    );
    if (required <= 0 || required > static_cast<int32_t>(CONTEXT_TOKENS - MAX_NEW_TOKENS)) {
        return -3;
    }

    std::vector<llama_token> prompt_tokens(static_cast<size_t>(required));
    if (llama_tokenize(
        vocab, prompt_text.c_str(), static_cast<int32_t>(prompt_text.size()),
        prompt_tokens.data(), required, true, true
    ) < 0) {
        return -4;
    }

    auto context_parameters = llama_context_default_params();
    context_parameters.n_ctx = CONTEXT_TOKENS;
    context_parameters.n_batch = CONTEXT_TOKENS;
    context_parameters.n_ubatch = 512;
    context_parameters.n_threads = THREADS;
    context_parameters.n_threads_batch = THREADS;
    context_parameters.no_perf = true;

    llama_context * context = llama_init_from_model(session->model, context_parameters);
    if (context == nullptr) return -5;

    llama_batch_ext * batch = llama_batch_ext_init(context);
    if (batch == nullptr) {
        llama_free(context);
        return -5;
    }

    fill_batch(batch, prompt_tokens.data(), required, 0);
    int result = 0;
    if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
        result = -6;
    } else {
        auto sampler_parameters = llama_sampler_chain_default_params();
        sampler_parameters.no_perf = true;
        llama_sampler * sampler = llama_sampler_chain_init(sampler_parameters);
        if (sampler == nullptr) {
            result = -7;
        } else {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
            llama_sampler_chain_add(sampler, llama_sampler_init_dist(0x4E4F5641));

            llama_pos position = required;
            for (int32_t step = 0; step < MAX_NEW_TOKENS; ++step) {
                if (session->cancelled.load(std::memory_order_acquire)) break;

                const llama_token token = llama_sampler_sample(sampler, context, -1);
                if (llama_vocab_is_eog(vocab, token)) break;

                char piece[256];
                const int32_t piece_length = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, true);
                if (piece_length < 0) {
                    result = -8;
                    break;
                }
                if (piece_length > 0) {
                    const std::string token_text(piece, static_cast<size_t>(piece_length));
                    jstring token_string = env->NewStringUTF(token_text.c_str());
                    if (token_string == nullptr) {
                        result = -9;
                        break;
                    }
                    const jboolean keep_going = env->CallBooleanMethod(callback, on_token, token_string);
                    env->DeleteLocalRef(token_string);
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                        result = -9;
                        break;
                    }
                    if (keep_going != JNI_TRUE) {
                        session->cancelled.store(true, std::memory_order_release);
                        break;
                    }
                }

                ++position;
                fill_batch(batch, &token, 1, position - 1);
                if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                    result = -6;
                    break;
                }
            }
            llama_sampler_free(sampler);
        }
    }

    llama_batch_ext_free(batch);
    llama_free(context);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_music_bitchord_ai_NativeLlamaNovaChatEngine_nativeCancel(
    JNIEnv *, jclass, jlong handle
) {
    auto * session = reinterpret_cast<NovaSession *>(handle);
    if (session != nullptr) session->cancelled.store(true, std::memory_order_release);
}

extern "C" JNIEXPORT void JNICALL
Java_com_music_bitchord_ai_NativeLlamaNovaChatEngine_nativeUnload(
    JNIEnv *, jclass, jlong handle
) {
    auto * session = reinterpret_cast<NovaSession *>(handle);
    if (session == nullptr) return;
    session->cancelled.store(true, std::memory_order_release);
    std::lock_guard<std::mutex> lock(session->generation_mutex);
    if (session->model != nullptr) llama_model_free(session->model);
    session->model = nullptr;
    delete session;
    llama_backend_free();
}
