#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define TAG "StoreAI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

namespace {
struct Engine {
    llama_model*   model = nullptr;
    llama_context* ctx   = nullptr;
    mtmd_context*  mtmd  = nullptr;
    int n_batch = 512;
    int n_ctx   = 4096;
} g;
std::mutex g_mu;
std::atomic<bool> g_cancel{false};
bool g_backend = false;

std::string bytes_to_str(JNIEnv* env, jbyteArray a) {
    if (!a) return {};
    jsize n = env->GetArrayLength(a);
    std::string s(n, '\0');
    env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte*>(s.data()));
    return s;
}
jbyteArray str_to_bytes(JNIEnv* env, const std::string& s) {
    jbyteArray a = env->NewByteArray((jsize)s.size());
    env->SetByteArrayRegion(a, 0, (jsize)s.size(), reinterpret_cast<const jbyte*>(s.data()));
    return a;
}
size_t utf8_safe_len(const std::string& s) {
    size_t n = s.size();
    for (size_t k = 1; k <= 4 && k <= n; ++k) {
        unsigned char c = (unsigned char)s[n - k];
        if ((c & 0xC0) == 0x80) continue;
        size_t need = c >= 0xF0 ? 4 : c >= 0xE0 ? 3 : c >= 0xC0 ? 2 : 1;
        return k >= need ? n : n - k;
    }
    return n;
}
void free_locked() {
    if (g.mtmd)  { mtmd_free(g.mtmd);        g.mtmd  = nullptr; }
    if (g.ctx)   { llama_free(g.ctx);        g.ctx   = nullptr; }
    if (g.model) { llama_model_free(g.model); g.model = nullptr; }
}
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_store_autopost_ai_NativeLlama_nativeLoad(JNIEnv* env, jobject, jbyteArray jModel, jbyteArray jMmproj,
                                                  jint nCtx, jint nThreads) {
    std::lock_guard<std::mutex> lk(g_mu);
    free_locked();
    if (!g_backend) { llama_backend_init(); g_backend = true; }

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.use_mmap = true;
    g.model = llama_model_load_from_file(bytes_to_str(env, jModel).c_str(), mp);
    if (!g.model) { LOGE("model load failed"); return JNI_FALSE; }

    g.n_ctx = nCtx;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nCtx; cp.n_batch = g.n_batch; cp.n_ubatch = g.n_batch;
    cp.n_threads = nThreads; cp.n_threads_batch = nThreads;
    g.ctx = llama_init_from_model(g.model, cp);
    if (!g.ctx) { LOGE("context init failed"); free_locked(); return JNI_FALSE; }

    mtmd_context_params vp = mtmd_context_params_default();
    vp.use_gpu = false;
    vp.n_threads = nThreads;
    g.mtmd = mtmd_init_from_file(bytes_to_str(env, jMmproj).c_str(), g.model, vp);
    if (!g.mtmd) { LOGE("mmproj load failed"); free_locked(); return JNI_FALSE; }
    LOGI("loaded (ctx=%d threads=%d)", nCtx, nThreads);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL Java_com_store_autopost_ai_NativeLlama_nativeUnload(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_mu);
    free_locked();
}

JNIEXPORT void JNICALL Java_com_store_autopost_ai_NativeLlama_nativeCancel(JNIEnv*, jobject) { g_cancel = true; }

JNIEXPORT jbyteArray JNICALL
Java_com_store_autopost_ai_NativeLlama_nativeGenerate(JNIEnv* env, jobject, jbyteArray jPrompt, jobjectArray jImgs,
                                                      jintArray jW, jintArray jH, jint maxTokens, jfloat temp,
                                                      jbyteArray jGrammar, jobject sink) {
    std::lock_guard<std::mutex> lk(g_mu);
    g_cancel = false;
    if (!g.ctx || !g.mtmd) return str_to_bytes(env, "");

    const std::string prompt  = bytes_to_str(env, jPrompt);
    const std::string grammar = bytes_to_str(env, jGrammar);
    llama_memory_clear(llama_get_memory(g.ctx), true);

    std::vector<mtmd_bitmap*> bitmaps;
    jsize nImg = jImgs ? env->GetArrayLength(jImgs) : 0;
    if (nImg > 0) {
        std::vector<jint> w(nImg), h(nImg);
        env->GetIntArrayRegion(jW, 0, nImg, w.data());
        env->GetIntArrayRegion(jH, 0, nImg, h.data());
        for (jsize i = 0; i < nImg; ++i) {
            auto arr = (jbyteArray)env->GetObjectArrayElement(jImgs, i);
            jsize len = env->GetArrayLength(arr);
            std::vector<unsigned char> buf(len);
            env->GetByteArrayRegion(arr, 0, len, reinterpret_cast<jbyte*>(buf.data()));
            env->DeleteLocalRef(arr);
            bitmaps.push_back(mtmd_bitmap_init((uint32_t)w[i], (uint32_t)h[i], buf.data()));
        }
    }
    auto cleanup_bitmaps = [&] { for (auto* b : bitmaps) mtmd_bitmap_free(b); };

    mtmd_input_text txt{prompt.c_str(), true, true};
    mtmd_input_chunks* chunks = mtmd_input_chunks_init();
    std::vector<const mtmd_bitmap*> cb(bitmaps.begin(), bitmaps.end());
    if (mtmd_tokenize(g.mtmd, chunks, &txt, cb.data(), cb.size()) != 0) {
        LOGE("mtmd_tokenize failed");
        mtmd_input_chunks_free(chunks); cleanup_bitmaps();
        return str_to_bytes(env, "");
    }
    llama_pos n_past = 0;
    if (mtmd_helper_eval_chunks(g.mtmd, g.ctx, chunks, 0, 0, g.n_batch, true, &n_past) != 0) {
        LOGE("prefill failed");
        mtmd_input_chunks_free(chunks); cleanup_bitmaps();
        return str_to_bytes(env, "");
    }
    mtmd_input_chunks_free(chunks); cleanup_bitmaps();

    const llama_vocab* vocab = llama_model_get_vocab(g.model);
    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!grammar.empty()) llama_sampler_chain_add(smpl, llama_sampler_init_grammar(vocab, grammar.c_str(), "root"));
    if (temp <= 0.f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    jmethodID mid = nullptr;
    if (sink) {
        jclass sc = env->FindClass("com/store/autopost/ai/NativeLlama$TokenSink");
        mid = env->GetMethodID(sc, "onToken", "([B)V");
    }

    std::string out, pending;
    llama_batch batch = llama_batch_init(1, 0, 1);
    const int budget = std::min<int>(maxTokens, g.n_ctx - (int)n_past - 1);
    for (int i = 0; i < budget && !g_cancel; ++i) {
        llama_token tok = llama_sampler_sample(smpl, g.ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;

        char piece[256];
        int n = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, true);
        if (n > 0) pending.append(piece, n);
        size_t k = utf8_safe_len(pending);
        if (k > 0) {
            std::string part = pending.substr(0, k);
            pending.erase(0, k);
            out += part;
            if (sink && mid) {
                jbyteArray ba = str_to_bytes(env, part);
                env->CallVoidMethod(sink, mid, ba);
                env->DeleteLocalRef(ba);
            }
        }
        batch.n_tokens = 1; batch.token[0] = tok; batch.pos[0] = n_past++;
        batch.n_seq_id[0] = 1; batch.seq_id[0][0] = 0; batch.logits[0] = true;
        if (llama_decode(g.ctx, batch) != 0) { LOGE("decode failed"); break; }
    }
    llama_batch_free(batch);
    llama_sampler_free(smpl);
    return str_to_bytes(env, out);
}

}  // extern "C"