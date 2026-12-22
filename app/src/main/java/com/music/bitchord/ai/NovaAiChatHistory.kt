package com.music.bitchord.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Small, device-local chat history. It deliberately stores only the last 40
 * non-empty messages and never syncs chat content to a remote account.
 */
object NovaAiChatHistory {
    private const val PREFS = "nova_ai_chat"
    private const val KEY_MESSAGES = "messages"
    private const val MAX_MESSAGES = 40

    fun load(context: Context): List<NovaAiMessage> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val messages = mutableListOf<NovaAiMessage>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val role = item.optString("role")
                val content = item.optString("content")
                if (role == "user" || role == "assistant") {
                    if (content.isNotBlank()) {
                        messages.add(NovaAiMessage(role, content.take(16_000)))
                    }
                }
            }
            messages.takeLast(MAX_MESSAGES)
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, messages: List<NovaAiMessage>) {
        val array = JSONArray()
        messages
            .filter { (it.role == "user" || it.role == "assistant") && it.content.isNotBlank() }
            .takeLast(MAX_MESSAGES)
            .forEach { message ->
                array.put(
                    JSONObject()
                        .put("role", message.role)
                        .put("content", message.content.take(16_000)),
                )
            }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MESSAGES, array.toString())
            .apply()
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_MESSAGES)
            .apply()
    }
}
