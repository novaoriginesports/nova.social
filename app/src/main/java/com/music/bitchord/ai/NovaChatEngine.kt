package com.music.bitchord.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Runtime boundary for NOVA AI.
 *
 * Implementations own model loading and inference. The UI must never call JNI
 * directly, and closing the engine must release native model memory.
 */
interface NovaChatEngine {
    val state: StateFlow<NovaChatState>

    suspend fun loadModel(modelPath: String): Result<Unit>

    /**
     * Emits generated text chunks as the model produces them.
     *
     * Collection cancellation must stop native generation promptly. A runtime
     * must not buffer an unbounded response or hold the model lock after the
     * flow is cancelled.
     */
    fun streamReply(prompt: String): Flow<String>

    suspend fun unloadModel()
}

sealed interface NovaChatState {
    data object Unavailable : NovaChatState
    data object Unloaded : NovaChatState
    data object Loading : NovaChatState
    data object Ready : NovaChatState
    data class Failed(val reason: String) : NovaChatState
}

/** Safe default until the optional native runtime is installed. */
class UnavailableNovaChatEngine : NovaChatEngine {
    private val mutableState = kotlinx.coroutines.flow.MutableStateFlow<NovaChatState>(
        NovaChatState.Unavailable,
    )

    override val state: StateFlow<NovaChatState> = mutableState

    override suspend fun loadModel(modelPath: String): Result<Unit> =
        Result.failure(IllegalStateException("The NOVA AI runtime is not installed yet."))

    override fun streamReply(prompt: String): Flow<String> = kotlinx.coroutines.flow.flow {
        throw IllegalStateException("The NOVA AI model is not connected yet.")
    }

    override suspend fun unloadModel() = Unit
}
