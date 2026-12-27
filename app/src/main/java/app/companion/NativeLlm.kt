package app.companion

/** Thin wrapper around the llama.cpp JNI bridge in src/main/cpp. A handle of 0 means failure. */
object NativeLlm {
    init {
        System.loadLibrary("companion_llm")
    }

    external fun nativeLoad(path: String, threads: Int, nCtx: Int): Long
    external fun nativeStart(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
    ): Boolean
    external fun nativeNext(handle: Long): String?
    external fun nativeFree(handle: Long)
    external fun nativeLastError(): String
    external fun nativeDebug(handle: Long): String
}
