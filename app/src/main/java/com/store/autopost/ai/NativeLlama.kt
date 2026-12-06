package com.store.autopost.ai

/** Thin JNI facade. All strings cross as UTF-8 byte arrays (see llama_jni.cpp for why). */
object NativeLlama {
    init { System.loadLibrary("storeai") }

    fun interface TokenSink { fun onToken(utf8: ByteArray) }

    external fun nativeLoad(model: ByteArray, mmproj: ByteArray, nCtx: Int, nThreads: Int): Boolean
    external fun nativeUnload()
    external fun nativeCancel()
    external fun nativeGenerate(
        prompt: ByteArray, images: Array<ByteArray>, widths: IntArray, heights: IntArray,
        maxTokens: Int, temperature: Float, grammar: ByteArray, sink: TokenSink?,
    ): ByteArray
}
