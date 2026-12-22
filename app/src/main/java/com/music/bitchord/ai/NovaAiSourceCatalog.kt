package com.music.bitchord.ai

/**
 * Consumer-facing NOVA AI routes.
 *
 * Provider credentials belong to NOVA's server, never to the app user.
 * Entries describe intended routes; they do not claim adapters are connected.
 */
object NovaAiSourceCatalog {
    val localQwen = NovaAiSourceDescriptor(
        id = "local-qwen-0.5b",
        name = "NOVA Local",
        kind = NovaAiSourceKind.ON_DEVICE,
        requiresUserCredential = false,
        description = "Offline AI; requires the model download and native runtime.",
    )

    val novaOnline = NovaAiSourceDescriptor(
        id = "nova-online",
        name = "NOVA AI",
        kind = NovaAiSourceKind.ONLINE,
        requiresUserCredential = false,
        description = "NOVA-managed online AI; requires NOVA's hosted gateway, not a user API key.",
    )

    // Gemini, Groq, and other inference providers are server-side implementation
    // choices. They must never appear as services the user has to connect.
    val all = listOf(novaOnline, localQwen)
}
