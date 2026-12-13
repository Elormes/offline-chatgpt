// JNI bridge between the Kotlin app and llama.cpp.
//
// One Session holds one model and one context. Chat runs on one thread.
// Tokens stream to Kotlin through the TokenSink callback.

#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <string>
#include <vector>

#include "llama.h"

namespace {

constexpr const char * TAG = "OfflineChat";

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

struct Session {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    int n_ctx = 0;
    std::atomic<bool> stop{false};
    // Prompt tokens that are already inside the context. The next turn can
    // start from the first token that changed instead of reading them again.
    std::vector<llama_token> cache;
};

std::string to_std(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

// Number of bytes at the start of |text| that form complete UTF-8 characters.
// A token can end in the middle of a character, so we hold the rest back.
size_t complete_utf8_len(const std::string & text) {
    size_t i = 0;
    while (i < text.size()) {
        const unsigned char c = static_cast<unsigned char>(text[i]);
        size_t extra = 0;
        if (c < 0x80) {
            extra = 0;
        } else if ((c & 0xE0) == 0xC0) {
            extra = 1;
        } else if ((c & 0xF0) == 0xE0) {
            extra = 2;
        } else if ((c & 0xF8) == 0xF0) {
            extra = 3;
        } else {
            return i; // Not a valid start byte.
        }
        if (i + extra >= text.size()) break; // Wait for the next token.
        for (size_t k = 1; k <= extra; ++k) {
            if ((static_cast<unsigned char>(text[i + k]) & 0xC0) != 0x80) {
                return i + k; // Broken sequence: drop it.
            }
        }
        i += extra + 1;
    }
    return i;
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text) {
    const int32_t needed = -llama_tokenize(vocab, text.c_str(), text.size(), nullptr, 0, true, true);
    if (needed <= 0) return {};
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    if (llama_tokenize(vocab, text.c_str(), text.size(), tokens.data(), needed, true, true) < 0) {
        return {};
    }
    return tokens;
}

// Qwen3.5 starts a long hidden reasoning block unless the prompt says no.
// The model template ends the prompt with "<|im_start|>assistant\n thinking\n".
// We close that block at once, so the model answers without thinking first.
// Some Qwen files end with the assistant line only; those get the closed
// block too. Tested with llama.cpp v1.1.1 on a small Qwen model.
bool ends_with(const std::string & text, const std::string & tail) {
    return text.size() >= tail.size() &&
           text.compare(text.size() - tail.size(), tail.size(), tail) == 0;
}

std::string without_thinking(std::string prompt) {
    const std::string open = " thinking\n";
    const std::string closed = " thinking\n\n</think>\n\n";
    if (ends_with(prompt, open)) {
        prompt.resize(prompt.size() - open.size());
        prompt += closed;
        return prompt;
    }
    if (ends_with(prompt, "<|im_start|>assistant\n")) {
        prompt += closed;
    }
    return prompt;
}

// Build the prompt with the chat template inside the model file.
std::string build_prompt(Session * session, jobjectArray roles, jobjectArray texts, JNIEnv * env) {
    const jsize n = env->GetArrayLength(roles);
    std::vector<std::string> store;
    store.reserve(static_cast<size_t>(n) * 2);

    for (jsize i = 0; i < n; ++i) {
        auto role = static_cast<jstring>(env->GetObjectArrayElement(roles, i));
        auto text = static_cast<jstring>(env->GetObjectArrayElement(texts, i));
        store.push_back(to_std(env, role));
        store.push_back(to_std(env, text));
        env->DeleteLocalRef(role);
        env->DeleteLocalRef(text);
    }

    std::vector<llama_chat_message> chat;
    chat.reserve(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        chat.push_back({store[static_cast<size_t>(i) * 2].c_str(),
                        store[static_cast<size_t>(i) * 2 + 1].c_str()});
    }

    const char * tmpl = llama_model_chat_template(session->model, nullptr);
    if (tmpl != nullptr) {
        const int32_t len = llama_chat_apply_template(
                tmpl, chat.data(), chat.size(), true, nullptr, 0);
        if (len > 0) {
            std::string out(static_cast<size_t>(len), '\0');
            const int32_t written = llama_chat_apply_template(
                    tmpl, chat.data(), chat.size(), true, out.data(), len);
            if (written > 0) return without_thinking(out);
        }
        LOGE("chat template failed, using the fallback format");
    }

    // Fallback: ChatML, the format Qwen models use.
    std::string out;
    for (const auto & message : chat) {
        out += "<|im_start|>";
        out += message.role;
        out += "\n";
        out += message.content;
        out += "<|im_end|>\n";
    }
    out += "<|im_start|>assistant\n thinking\n\n</think>\n\n";
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_elormes_offlinechat_LlamaEngine_nativeLoad(
        JNIEnv * env, jobject, jstring model_path, jint n_ctx, jint n_threads,
        jint n_threads_batch) {
    static std::atomic<bool> backend_ready{false};
    if (!backend_ready.exchange(true)) {
        llama_backend_init();
        LOGI("llama.cpp %s", llama_version());
    }

    const std::string path = to_std(env, model_path);
    auto * session = new Session();
    session->stop.store(false);

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; // CPU only. Phone GPU drivers are not reliable.
    session->model = llama_model_load_from_file(path.c_str(), model_params);
    if (session->model == nullptr) {
        LOGE("cannot load the model: %s", path.c_str());
        delete session;
        return 0;
    }

    llama_context_params ctx_params = llama_context_default_params();
    session->n_ctx = n_ctx > 0 ? n_ctx : 2048;
    ctx_params.n_ctx = static_cast<uint32_t>(session->n_ctx);
    ctx_params.n_batch = 1024;
    ctx_params.n_ubatch = 512;
    ctx_params.no_perf = true;

    session->ctx = llama_init_from_model(session->model, ctx_params);
    if (session->ctx == nullptr) {
        LOGE("cannot create the context");
        llama_model_free(session->model);
        delete session;
        return 0;
    }

    const int32_t batch_threads = n_threads_batch > 0 ? n_threads_batch : n_threads;
    llama_set_n_threads(session->ctx, n_threads, batch_threads);
    session->vocab = llama_model_get_vocab(session->model);

    LOGI("model ready, context %d, threads %d/%d", session->n_ctx, n_threads, batch_threads);
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT void JNICALL
Java_com_elormes_offlinechat_LlamaEngine_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session == nullptr) return;
    session->stop.store(true);
    if (session->ctx != nullptr) llama_free(session->ctx);
    if (session->model != nullptr) llama_model_free(session->model);
    delete session;
}

JNIEXPORT void JNICALL
Java_com_elormes_offlinechat_LlamaEngine_nativeStop(JNIEnv *, jobject, jlong handle) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session != nullptr) session->stop.store(true);
}

// Returns 0 when the answer ends, 1 when the user stopped it, 2 when the model
// is not ready, and -1 on an error.
JNIEXPORT jint JNICALL
Java_com_elormes_offlinechat_LlamaEngine_nativeChat(
        JNIEnv * env, jobject, jlong handle, jobjectArray roles, jobjectArray texts,
        jint max_tokens, jfloat temperature, jfloat top_p, jobject sink) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session == nullptr || session->ctx == nullptr) return 2;

    session->stop.store(false);

    jclass sink_class = env->GetObjectClass(sink);
    jmethodID on_token = env->GetMethodID(sink_class, "onToken", "(Ljava/lang/String;)V");
    if (on_token == nullptr) {
        LOGE("TokenSink.onToken is missing");
        return -1;
    }

    std::string prompt = build_prompt(session, roles, texts, env);
    if (prompt.empty()) return -1;

    std::vector<llama_token> tokens = tokenize(session->vocab, prompt);
    if (tokens.empty()) {
        LOGE("the prompt has no tokens");
        return -1;
    }

    // Keep the answer inside the context. Drop the oldest tokens if needed.
    bool trimmed = false;
    const int32_t budget = session->n_ctx - max_tokens - 8;
    if (budget > 0 && static_cast<int32_t>(tokens.size()) > budget) {
        const size_t drop = tokens.size() - static_cast<size_t>(budget);
        LOGE("prompt is long: dropping %zu tokens", drop);
        tokens.erase(tokens.begin(), tokens.begin() + static_cast<long>(drop));
        trimmed = true;
    }

    llama_memory_t memory = llama_get_memory(session->ctx);

    // The chat grows by a few tokens from one turn to the next. Keep the part
    // that is already inside the context and read only the new end of it.
    size_t reuse = 0;
    if (!trimmed && !session->cache.empty() && !tokens.empty()) {
        const size_t limit = std::min(session->cache.size(), tokens.size());
        while (reuse < limit && session->cache[reuse] == tokens[reuse]) ++reuse;
        // The last token must be read again to get its logits.
        if (reuse >= tokens.size()) reuse = tokens.size() - 1;
        if (reuse > 0 &&
            !llama_memory_seq_rm(memory, 0, static_cast<llama_pos>(reuse), -1)) {
            reuse = 0; // Not possible with this model. Read everything again.
        }
    }

    if (reuse == 0) {
        llama_memory_clear(memory, true);
        session->cache.clear();
    } else {
        session->cache.resize(reuse);
        LOGI("reusing %d prompt tokens", static_cast<int>(reuse));
    }

    auto chain_params = llama_sampler_chain_default_params();
    chain_params.no_perf = true;
    llama_sampler * sampler = llama_sampler_chain_init(chain_params);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    llama_batch_ext * batch = llama_batch_ext_init(session->ctx);

    jint result = 0;
    int32_t n_past = 0;
    const int32_t start_token = static_cast<int32_t>(reuse);
    const int32_t n_prompt = static_cast<int32_t>(tokens.size());
    std::vector<llama_token> produced;
    produced.reserve(static_cast<size_t>(max_tokens));

    for (int32_t i = start_token; i < n_prompt; ++i) {
        const int32_t index = llama_batch_ext_add_token(batch, 0, tokens[static_cast<size_t>(i)]);
        llama_pos pos = i;
        llama_batch_ext_set_pos(batch, index, &pos);
        if (i == n_prompt - 1) llama_batch_ext_set_output_logits(batch, index, true);
    }
    n_past = n_prompt;

    if (llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
        LOGE("prompt evaluation failed");
        result = -1;
    }

    std::string pending;
    int32_t generated = 0;

    while (result == 0 && generated < max_tokens) {
        if (session->stop.load()) {
            result = 1;
            break;
        }

        const llama_token id = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, id)) break;

        char piece[256];
        const int32_t n = llama_token_to_piece(session->vocab, id, piece, sizeof(piece), 0, false);
        if (n > 0) {
            pending.append(piece, static_cast<size_t>(n));
            const size_t complete = complete_utf8_len(pending);
            if (complete > 0) {
                const std::string text = pending.substr(0, complete);
                pending.erase(0, complete);
                jstring chunk = env->NewStringUTF(text.c_str());
                if (chunk != nullptr) {
                    env->CallVoidMethod(sink, on_token, chunk);
                    env->DeleteLocalRef(chunk);
                }
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    result = -1;
                    break;
                }
            }
        }

        produced.push_back(id);

        llama_batch_ext_clear(batch);
        const int32_t index = llama_batch_ext_add_token(batch, 0, id);
        llama_pos pos = n_past;
        llama_batch_ext_set_pos(batch, index, &pos);
        llama_batch_ext_set_output_logits(batch, index, true);
        n_past += 1;
        ++generated;

        if (llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            LOGE("evaluation failed after %d tokens", generated);
            result = -1;
            break;
        }
    }

    // The answer can end in the middle of a character. Send what is left.
    if (result != -1 && !pending.empty()) {
        jstring chunk = env->NewStringUTF(pending.c_str());
        if (chunk != nullptr) {
            env->CallVoidMethod(sink, on_token, chunk);
            env->DeleteLocalRef(chunk);
        }
    }

    // Remember what is now inside the context, for the next turn.
    session->cache = tokens;
    session->cache.insert(session->cache.end(), produced.begin(), produced.end());

    llama_batch_ext_free(batch);
    llama_sampler_free(sampler);
    return result;
}

} // extern "C"
