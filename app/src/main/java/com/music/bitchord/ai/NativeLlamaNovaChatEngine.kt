package com.music.bitchord.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * On-device NOVA AI backed by the pinned llama.cpp CPU runtime.
 *
 * The model is loaded only after the user downloads and verifies it. The GGUF
 * model remains in app-private storage and can be unloaded to release RAM.
 */
class NativeLlamaNovaChatEngine(
    private val contextTokens: Int = 2048,
    private val maxNewTokens: Int = 256,
    private val threads: Int = 4,
) : NovaChatEngine {
    private val mutableState = MutableStateFlow<NovaChatState>(NovaChatState.Unloaded)
    override val state: StateFlow<NovaChatState> = mutableState

    @Volatile
    private var nativeHandle: Long = 0L

    init {
        require(contextTokens in 512..4096)
        require(maxNewTokens in 32..1024)
        require(threads in 1..8)
    }

    override suspend fun loadModel(modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (nativeHandle != 0L) return@withContext Result.success(Unit)
        mutableState.value = NovaChatState.Loading
        val handle = runCatching { nativeLoad(modelPath) }.getOrElse { 0L }
        if (handle == 0L) {
            val failure = IllegalStateException("NOVA Local could not load the GGUF model. Check free memory and storage.")
            mutableState.value = NovaChatState.Failed(failure.message.orEmpty())
            Result.failure(failure)
        } else {
            nativeHandle = handle
            mutableState.value = NovaChatState.Ready
            Result.success(Unit)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun streamReply(prompt: String): Flow<String> = callbackFlow {
        require(prompt.isNotBlank()) { "NOVA Local needs a non-empty prompt." }
        require(prompt.length <= 16_000) { "The offline prompt is too long. Clear older messages and try again." }
        val handle = nativeHandle
        check(handle != 0L) { "Download and load the NOVA Local model first." }

        val producer = this
        val generation = launch(Dispatchers.IO) {
            val result = runCatching {
                nativeGenerate(handle, prompt) { token -> trySend(token).isSuccess }
            }
            result.fold(
                onSuccess = { code ->
                    if (code == 0) producer.close()
                    else producer.close(IllegalStateException(when (code) {
                        -3 -> "NOVA Local context is full. Clear older chat messages and retry."
                        -6 -> "NOVA Local could not evaluate the prompt."
                        else -> "NOVA Local generation failed ($code)."
                    }))
                },
                onFailure = { producer.close(it) },
            )
        }

        awaitClose {
            nativeCancel(handle)
            generation.cancel()
        }
    }

    override suspend fun unloadModel() = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        nativeHandle = 0L
        if (handle != 0L) nativeUnload(handle)
        mutableState.value = NovaChatState.Unloaded
    }

    private fun interface TokenCallback {
        fun onToken(token: String): Boolean
    }

    private companion object {
        init {
            System.loadLibrary("bitchord_novaai")
        }

        @JvmStatic external fun nativeLoad(modelPath: String): Long
        @JvmStatic external fun nativeGenerate(handle: Long, prompt: String, callback: TokenCallback): Int
        @JvmStatic external fun nativeCancel(handle: Long)
        @JvmStatic external fun nativeUnload(handle: Long)
    }
}
