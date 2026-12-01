package com.tools123.epubreader.data.offline

/**
 * llama.cpp built locally with ARMv8.2 dotprod/i8mm kernels and a per-token callback, which is how
 * the reference implementation streams. The library is prebuilt and statically links llama.cpp, so it
 * carries its own kernels and does not collide with the libllama.so that llama-android ships.
 *
 * Build notes are in app/native/hellajni.cpp.
 */
object NativeLlama {

    /** True when the prebuilt kernels are present on this ABI. */
    val available: Boolean by lazy { runCatching { System.loadLibrary("hellajni") }.isSuccess }

    /** Returns a session handle, or 0 when the model could not be loaded. */
    external fun nativeLoad(modelPath: String, contextSize: Int, threads: Int, batchSize: Int): Long

    external fun nativeSystemInfo(): String

    /**
     * Runs one completion. [onToken] receives the text produced so far, a few times per token batch.
     * [stats] is filled with promptEvalMs, generateMs, tokensGenerated, firstTokenMs, totalMs.
     */
    external fun nativeComplete(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        stats: LongArray,
        onToken: (String) -> Unit,
    ): String

    /**
     * [nativeComplete] with the knobs the debug bench compares: an optional system turn, a repetition
     * penalty over the last 64 tokens, and stop strings. Passing null / 1f / empty keeps the behaviour
     * of [nativeComplete].
     */
    external fun nativeCompleteEx(
        handle: Long,
        systemPrompt: String?,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        penaltyRepeat: Float,
        stopStrings: Array<String>?,
        stats: LongArray,
        onToken: (String) -> Unit,
    ): String

    external fun nativeAnnotation(handle: Long, prompt: String, onToken: (String) -> Unit): String

    external fun nativeChat(handle: Long, roles: Array<String>, contents: Array<String>, onToken: (String) -> Unit): String

    external fun nativeCancel(handle: Long)
    external fun nativeRelease(handle: Long)
}
