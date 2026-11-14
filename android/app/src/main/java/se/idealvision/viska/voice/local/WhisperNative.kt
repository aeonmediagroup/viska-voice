package se.idealvision.viska.voice.local

/** JNI handles are owned by LocalTranscriber and must never be used after free. */
object WhisperNative {
    init { System.loadLibrary("viska_whisper") }
    external fun nativeInit(modelPath: String, threads: Int): Long
    external fun nativeTranscribe(handle: Long, pcm: FloatArray, language: String, prompt: String?): Array<LocalSegment>
    external fun nativeAbort(handle: Long)
    external fun nativeFree(handle: Long)
    external fun nativeVadInit(vadModelPath: String): Long
    /** Paired start/end seconds, computed from 16 kHz mono float32 PCM. */
    external fun nativeVadSpeech(handle: Long, pcm: FloatArray): FloatArray
    external fun nativeVadFree(handle: Long)
}
