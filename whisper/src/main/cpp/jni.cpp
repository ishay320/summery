#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <chrono>
#include <cstring>
#include <cstdint>
#include <string>
#include <thread>
#include <vector>

#include "ggml.h"
#include "whisper.h"

#define TAG "WhisperJNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

constexpr jint RESULT_CANCELLED = -1000;
constexpr jint RESULT_CALLBACK_FAILED = -1001;
constexpr jint RESULT_NATIVE_EXCEPTION = -1002;
constexpr jint RESULT_BAD_ARGUMENT = -1003;

constexpr auto CANCEL_POLL_INTERVAL = std::chrono::milliseconds(50);

void log_to_android(enum ggml_log_level level, const char * text, void * /*user_data*/) {
    int prio;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_DEBUG: return;
        default:                   prio = ANDROID_LOG_INFO;  break;
    }
    __android_log_write(prio, "whisper.cpp", text);
}

std::string bytes_to_string(JNIEnv * env, jbyteArray bytes) {
    if (bytes == nullptr) {
        return std::string();
    }
    const jsize len = env->GetArrayLength(bytes);
    std::string out(static_cast<size_t>(len), '\0');
    if (len > 0) {
        env->GetByteArrayRegion(bytes, 0, len, reinterpret_cast<jbyte *>(&out[0]));
    }
    return out;
}

// State shared with the whisper callbacks for the duration of one whisper_full call.
// whisper_full and both callbacks run on the thread that called transcribe (ggml compute thread 0
// is the caller), so `env` is valid there; other threads only ever read `aborted`.
struct CallState {
    JNIEnv *               env;
    jobject                callbacks;
    jmethodID              on_segment;
    jmethodID              poll_cancelled;
    int64_t                offset_ms;
    std::thread::id        owner;
    std::atomic<bool>      aborted{false};
    std::atomic<bool>      callback_failed{false};
    std::chrono::steady_clock::time_point last_poll{};
};

bool abort_callback(void * user_data) {
    auto * s = static_cast<CallState *>(user_data);
    if (s->aborted.load(std::memory_order_relaxed)) {
        return true;
    }
    if (std::this_thread::get_id() != s->owner) {
        return false;
    }
    const auto now = std::chrono::steady_clock::now();
    if (now - s->last_poll < CANCEL_POLL_INTERVAL) {
        return false;
    }
    s->last_poll = now;

    const jboolean cancelled = s->env->CallBooleanMethod(s->callbacks, s->poll_cancelled);
    if (s->env->ExceptionCheck()) {
        s->callback_failed.store(true);
        s->aborted.store(true);
        return true;
    }
    if (cancelled) {
        s->aborted.store(true);
    }
    return s->aborted.load();
}

void new_segment_callback(whisper_context * /*ctx*/, whisper_state * state, int n_new, void * user_data) {
    auto * s = static_cast<CallState *>(user_data);
    if (s->callback_failed.load()) {
        return;
    }
    JNIEnv * env = s->env;
    const int n_segments = whisper_full_n_segments_from_state(state);
    for (int i = n_segments - n_new; i < n_segments; ++i) {
        if (i < 0) {
            continue;
        }
        const char * text = whisper_full_get_segment_text_from_state(state, i);
        const size_t len = text ? strlen(text) : 0;
        const int64_t t0 = whisper_full_get_segment_t0_from_state(state, i) * 10 + s->offset_ms;
        const int64_t t1 = whisper_full_get_segment_t1_from_state(state, i) * 10 + s->offset_ms;

        jbyteArray bytes = env->NewByteArray(static_cast<jsize>(len));
        if (bytes == nullptr) {
            s->callback_failed.store(true);
            s->aborted.store(true);
            return;
        }
        if (len > 0) {
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte *>(text));
        }
        env->CallVoidMethod(s->callbacks, s->on_segment, static_cast<jlong>(t0), static_cast<jlong>(t1), bytes);
        env->DeleteLocalRef(bytes);
        if (env->ExceptionCheck()) {
            s->callback_failed.store(true);
            s->aborted.store(true);
            return;
        }
    }
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM * /*vm*/, void * /*reserved*/) {
    whisper_log_set(log_to_android, nullptr);
    return JNI_VERSION_1_6;
}

JNIEXPORT jlong JNICALL
Java_com_ishay_summery_whisper_WhisperNative_nativeInit(JNIEnv * env, jclass /*clazz*/, jbyteArray model_path_utf8) {
    try {
        const std::string path = bytes_to_string(env, model_path_utf8);
        whisper_context_params cparams = whisper_context_default_params();
        cparams.use_gpu = false;
        whisper_context * ctx = whisper_init_from_file_with_params(path.c_str(), cparams);
        return reinterpret_cast<jlong>(ctx);
    } catch (...) {
        LOGE("exception while loading model");
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_com_ishay_summery_whisper_WhisperNative_nativeFree(JNIEnv * /*env*/, jclass /*clazz*/, jlong ptr) {
    if (ptr != 0) {
        whisper_free(reinterpret_cast<whisper_context *>(ptr));
    }
}

JNIEXPORT jstring JNICALL
Java_com_ishay_summery_whisper_WhisperNative_nativeSystemInfo(JNIEnv * env, jclass /*clazz*/) {
    return env->NewStringUTF(whisper_print_system_info());
}

JNIEXPORT jint JNICALL
Java_com_ishay_summery_whisper_WhisperNative_nativeTranscribe(
        JNIEnv * env, jclass /*clazz*/, jlong ptr, jfloatArray samples, jlong offset_ms,
        jbyteArray language_utf8, jint n_threads, jint beam_size, jbyteArray initial_prompt_utf8,
        jboolean use_context, jobject callbacks) {
    if (ptr == 0 || samples == nullptr || callbacks == nullptr) {
        return RESULT_BAD_ARGUMENT;
    }

    jclass cb_class = env->GetObjectClass(callbacks);
    CallState state;
    state.env            = env;
    state.callbacks      = callbacks;
    state.on_segment     = env->GetMethodID(cb_class, "onSegment", "(JJ[B)V");
    state.poll_cancelled = env->GetMethodID(cb_class, "pollCancelled", "()Z");
    state.offset_ms      = offset_ms;
    state.owner          = std::this_thread::get_id();
    env->DeleteLocalRef(cb_class);
    if (state.on_segment == nullptr || state.poll_cancelled == nullptr) {
        return RESULT_BAD_ARGUMENT; // NoSuchMethodError is pending
    }

    try {
        const jsize n_samples = env->GetArrayLength(samples);
        std::vector<float> pcm(static_cast<size_t>(n_samples));
        if (n_samples > 0) {
            env->GetFloatArrayRegion(samples, 0, n_samples, pcm.data());
        }

        // whisper keeps raw pointers to these for the duration of whisper_full
        const std::string language = bytes_to_string(env, language_utf8);
        const std::string prompt   = bytes_to_string(env, initial_prompt_utf8);

        const bool beam = beam_size > 1;
        whisper_full_params params = whisper_full_default_params(
                beam ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
        if (beam) {
            params.beam_search.beam_size = beam_size;
        }

        params.n_threads        = n_threads > 0 ? n_threads : 4;
        params.language         = language.empty() ? "auto" : language.c_str();
        params.detect_language  = false;
        params.translate        = false;
        params.no_context       = !use_context;
        params.single_segment   = false;
        params.print_realtime   = false;
        params.print_progress   = false;
        params.print_timestamps = false;
        params.print_special    = false;
        params.token_timestamps = false;
        params.initial_prompt   = prompt.empty() ? nullptr : prompt.c_str();

        params.temperature     = 0.0f;
        params.temperature_inc = 0.2f;
        params.entropy_thold   = 2.4f;
        params.logprob_thold   = -1.0f;
        params.no_speech_thold = 0.6f;

        params.new_segment_callback           = new_segment_callback;
        params.new_segment_callback_user_data = &state;
        params.abort_callback                 = abort_callback;
        params.abort_callback_user_data       = &state;

        whisper_context * ctx = reinterpret_cast<whisper_context *>(ptr);
        const int rc = whisper_full(ctx, params, pcm.data(), static_cast<int>(pcm.size()));

        if (state.callback_failed.load()) {
            return RESULT_CALLBACK_FAILED; // Java exception is pending and propagates on return
        }
        if (state.aborted.load()) {
            return RESULT_CANCELLED;
        }
        return rc;
    } catch (...) {
        LOGE("exception during transcription");
        return RESULT_NATIVE_EXCEPTION;
    }
}

} // extern "C"
