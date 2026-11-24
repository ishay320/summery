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

// Each native library binds to its own Kotlin holder class (WhisperNative / WhisperNativeVk) so the CPU and
// Vulkan libraries can be loaded in the same process without symbol clashes. Set per target in CMake.
#ifndef WHISPER_JNI_CLASS
#error "WHISPER_JNI_CLASS must be defined"
#endif
#define WJ_CONCAT(cls, fn) Java_com_ishay_summery_whisper_##cls##_##fn
#define WJ_EXPAND(cls, fn) WJ_CONCAT(cls, fn)
#define WJ(fn) WJ_EXPAND(WHISPER_JNI_CLASS, fn)

namespace {

constexpr jint RESULT_CANCELLED = -1000;
constexpr jint RESULT_CALLBACK_FAILED = -1001;
constexpr jint RESULT_NATIVE_EXCEPTION = -1002;
constexpr jint RESULT_BAD_ARGUMENT = -1003;

constexpr auto CANCEL_POLL_INTERVAL = std::chrono::milliseconds(50);

// Set only around model loading, to read whisper.cpp's backend selection from its log output.
thread_local std::string * g_log_capture = nullptr;

void log_to_android(enum ggml_log_level level, const char * text, void * /*user_data*/) {
    if (g_log_capture != nullptr && g_log_capture->size() < 65536) {
        g_log_capture->append(text);
    }
    int prio;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_DEBUG: return;
        default:                   prio = ANDROID_LOG_INFO;  break;
    }
    __android_log_write(prio, "whisper.cpp", text);
}

std::string capture_tail(const std::string & capture) {
    constexpr size_t MAX = 400;
    return capture.size() > MAX ? capture.substr(capture.size() - MAX) : capture;
}

// Reports a message to Kotlin through info[0]; non-ASCII bytes are replaced to keep the string valid modified UTF-8.
void set_info(JNIEnv * env, jobjectArray info, std::string message) {
    if (info == nullptr || env->GetArrayLength(info) < 1) {
        return;
    }
    for (char & c : message) {
        if (static_cast<unsigned char>(c) >= 0x80 || c == '\0') {
            c = '?';
        }
    }
    jstring js = env->NewStringUTF(message.c_str());
    env->SetObjectArrayElement(info, 0, js);
    env->DeleteLocalRef(js);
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
WJ(nativeInit)(JNIEnv * env, jobject /*thiz*/, jbyteArray model_path_utf8, jboolean use_gpu, jobjectArray info) {
    std::string capture;
    try {
        const std::string path = bytes_to_string(env, model_path_utf8);
        whisper_context_params cparams = whisper_context_default_params();
        cparams.use_gpu    = use_gpu;
        cparams.gpu_device = 0;

        g_log_capture = &capture;
        whisper_context * ctx = whisper_init_from_file_with_params(path.c_str(), cparams);
        g_log_capture = nullptr;

        if (ctx == nullptr) {
            set_info(env, info, use_gpu ? "failed to load the model with the GPU backend: " + capture_tail(capture)
                                        : "failed to load the model: " + capture_tail(capture));
            return 0;
        }
        if (!use_gpu) {
            set_info(env, info, "CPU");
            return reinterpret_cast<jlong>(ctx);
        }

        // whisper.cpp silently falls back to CPU when no GPU device exists or its init fails,
        // so the selection is verified from its own log line instead of being assumed.
        const std::string marker = "whisper_backend_init_gpu: using ";
        const size_t begin = capture.find(marker);
        const size_t end = begin == std::string::npos ? std::string::npos : capture.find(" backend", begin);
        if (end == std::string::npos) {
            whisper_free(ctx);
            set_info(env, info, "no GPU device was selected: " + capture_tail(capture));
            return 0;
        }
        const std::string name = capture.substr(begin + marker.size(), end - begin - marker.size());
        if (capture.find("failed to initialize " + name + " backend") != std::string::npos) {
            whisper_free(ctx);
            set_info(env, info, "GPU backend " + name + " failed to initialize: " + capture_tail(capture));
            return 0;
        }
        std::string label = name;
        if (ggml_backend_dev_t dev = ggml_backend_dev_by_name(name.c_str())) {
            const char * desc = ggml_backend_dev_description(dev);
            if (desc != nullptr && desc[0] != '\0') {
                label += ": ";
                label += desc;
            }
        }
        set_info(env, info, label);
        return reinterpret_cast<jlong>(ctx);
    } catch (...) {
        g_log_capture = nullptr;
        LOGE("exception while loading model");
        set_info(env, info, "native exception while loading the model");
        return 0;
    }
}

JNIEXPORT void JNICALL
WJ(nativeFree)(JNIEnv * /*env*/, jobject /*thiz*/, jlong ptr) {
    if (ptr != 0) {
        whisper_free(reinterpret_cast<whisper_context *>(ptr));
    }
}

JNIEXPORT jstring JNICALL
WJ(nativeSystemInfo)(JNIEnv * env, jobject /*thiz*/) {
    return env->NewStringUTF(whisper_print_system_info());
}

JNIEXPORT jint JNICALL
WJ(nativeTranscribe)(
        JNIEnv * env, jobject /*thiz*/, jlong ptr, jfloatArray samples, jlong offset_ms,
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
    } catch (const std::exception & e) {
        LOGE("exception during transcription: %s", e.what());
        return RESULT_NATIVE_EXCEPTION;
    } catch (...) {
        LOGE("exception during transcription");
        return RESULT_NATIVE_EXCEPTION;
    }
}

} // extern "C"
