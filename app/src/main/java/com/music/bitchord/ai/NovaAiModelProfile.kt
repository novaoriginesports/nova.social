package com.music.bitchord.ai

/**
 * Conservative starting profile for mid-range Android phones.
 *
 * These are tuning defaults, not a guarantee that a model will fit in RAM.
 * The runtime must still handle allocation failures and allow unloading.
 */
data class NovaAiModelProfile(
    val contextTokens: Int = 2048,
    val maxNewTokens: Int = 256,
    val threads: Int = 4,
    val useMemoryMapping: Boolean = true,
) {
    init {
        require(contextTokens in 512..4096)
        require(maxNewTokens in 32..1024)
        require(threads in 1..8)
    }
}
