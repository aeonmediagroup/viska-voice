#include <jni.h>
#include <whisper.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

namespace {
struct Engine { whisper_context * ctx; std::atomic<bool> abort{false}; std::mutex mutex; int threads; };
struct Vad { whisper_vad_context * ctx; std::mutex mutex; };
void fail(JNIEnv * env, const char * message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, message);
}
std::string str(JNIEnv * env, jstring value) {
    if (!value) return {};
    const char * utf = env->GetStringUTFChars(value, nullptr);
    if (!utf) return {};
    std::string result(utf);
    env->ReleaseStringUTFChars(value, utf);
    return result;
}
}
extern "C" JNIEXPORT jlong JNICALL Java_se_idealvision_viska_voice_local_WhisperNative_nativeInit(JNIEnv * env, jobject, jstring path, jint threads) {
    auto filename = str(env, path);
    auto params = whisper_context_default_params(); params.use_gpu = false;
    auto * ctx = whisper_init_from_file_with_params(filename.c_str(), params);
    if (!ctx) { fail(env, "Cannot load Whisper model"); return 0; }
    return reinterpret_cast<jlong>(new Engine{ctx, false, {}, std::max(1, int(threads))});
}
extern "C" JNIEXPORT void JNICALL Java_se_idealvision_viska_voice_local_WhisperNative_nativeAbort(JNIEnv *, jobject, jlong handle) {
    if (handle) reinterpret_cast<Engine *>(handle)->abort = true;
}
extern "C" JNIEXPORT jobjectArray JNICALL Java_se_idealvision_viska_voice_local_WhisperNative_nativeTranscribe(JNIEnv * env, jobject, jlong handle, jfloatArray pcm, jstring language, jstring prompt) {
    if (!handle || !pcm) { fail(env, "Whisper handle or PCM missing"); return nullptr; }
    auto * engine = reinterpret_cast<Engine *>(handle);
    std::lock_guard<std::mutex> lock(engine->mutex);
    engine->abort = false;
    auto lang = str(env, language), initial = str(env, prompt);
    auto samples = env->GetFloatArrayElements(pcm, nullptr);
    if (!samples) return nullptr;
    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = engine->threads;
    params.no_context = true; params.single_segment = false;
    params.print_progress = false; params.print_realtime = false; params.print_timestamps = false; params.print_special = false;
    params.language = lang.empty() ? "auto" : lang.c_str();
    params.initial_prompt = initial.empty() ? nullptr : initial.c_str();
    params.abort_callback = [](void * user) -> bool { return static_cast<Engine *>(user)->abort.load(); };
    params.abort_callback_user_data = engine;
    int status = whisper_full(engine->ctx, params, samples, env->GetArrayLength(pcm));
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    if (engine->abort) { fail(env, "Whisper transcription cancelled"); return nullptr; }
    if (status) { fail(env, "Whisper transcription failed"); return nullptr; }
    auto klass = env->FindClass("se/idealvision/viska/voice/local/LocalSegment");
    if (!klass) return nullptr;
    auto ctor = env->GetMethodID(klass, "<init>", "(Ljava/lang/String;JJ)V");
    if (!ctor) return nullptr;
    const int count = whisper_full_n_segments(engine->ctx);
    auto result = env->NewObjectArray(count, klass, nullptr);
    for (int i = 0; i < count; ++i) {
        auto text = env->NewStringUTF(whisper_full_get_segment_text(engine->ctx, i));
        auto segment = env->NewObject(klass, ctor, text, jlong(whisper_full_get_segment_t0(engine->ctx, i) * 10), jlong(whisper_full_get_segment_t1(engine->ctx, i) * 10));
        env->SetObjectArrayElement(result, i, segment);
        env->DeleteLocalRef(text); env->DeleteLocalRef(segment);
    }
    return result;
}
extern "C" JNIEXPORT void JNICALL Java_se_idealvision_viska_voice_local_WhisperNative_nativeFree(JNIEnv *, jobject, jlong handle) {
    if (!handle) return;
    auto * engine = reinterpret_cast<Engine *>(handle);
    { std::lock_guard<std::mutex> lock(engine->mutex); whisper_free(engine->ctx); }
    // Lifecycle is serialized by LocalTranscriber; no other caller may use this handle after free.
    delete engine;
}
extern "C" JNIEXPORT jlong JNICALL Java_se_idealvision_viska_voice_local_WhisperNative_nativeVadInit(JNIEnv * env, jobject, jstring path) {
    auto filename = str(env, path);
    auto params = whisper_vad_default_context_params(); params.use_gpu = false; params.n_threads = 1;
    auto * ctx = whisper_vad_init_from_file_with_params(filename.c_str(), params);
    if (!ctx) { fail(env, "Cannot load Silero VAD model"); return 0; }
    return reinterpret_cast<jlong>(new Vad{ctx});
}
extern "C" JNIEXPORT jfloatArray JNICALL Java_se_idealvision_viska_voice_local_WhisperNative_nativeVadSpeech(JNIEnv * env, jobject, jlong handle, jfloatArray pcm) {
    if (!handle || !pcm) { fail(env, "VAD handle or PCM missing"); return nullptr; }
    auto * vad = reinterpret_cast<Vad *>(handle);
    std::lock_guard<std::mutex> lock(vad->mutex);
    auto samples = env->GetFloatArrayElements(pcm, nullptr);
    if (!samples) return nullptr;
    auto params = whisper_vad_default_params(); params.speech_pad_ms = 0;
    auto segments = whisper_vad_segments_from_samples(vad->ctx, params, samples, env->GetArrayLength(pcm));
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    if (!segments) { fail(env, "VAD failed"); return nullptr; }
    int n = whisper_vad_segments_n_segments(segments);
    std::vector<float> ranges; ranges.reserve(n * 2);
    for (int i = 0; i < n; ++i) {
        ranges.push_back(whisper_vad_segments_get_segment_t0(segments, i) / 100.f);
        ranges.push_back(whisper_vad_segments_get_segment_t1(segments, i) / 100.f);
    }
    whisper_vad_free_segments(segments);
    auto out = env->NewFloatArray(ranges.size());
    if (out && !ranges.empty()) env->SetFloatArrayRegion(out, 0, ranges.size(), ranges.data());
    return out;
}
extern "C" JNIEXPORT void JNICALL Java_se_idealvision_viska_voice_local_WhisperNative_nativeVadFree(JNIEnv *, jobject, jlong handle) {
    if (!handle) return;
    auto * vad = reinterpret_cast<Vad *>(handle);
    whisper_vad_free(vad->ctx); delete vad;
}
