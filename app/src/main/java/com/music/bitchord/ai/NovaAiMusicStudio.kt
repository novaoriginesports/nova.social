package com.music.bitchord.ai

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.PlaylistPrivacy
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class NovaAiPlaylistDraft(
    val name: String,
    val songs: List<Song>,
    val unmatched: List<String>,
    val modeLabel: String,
)

data class NovaAiPlaylistChangePlan(
    val playlist: UserPlaylist,
    val removeSongs: List<Song>,
    val addSongs: List<Song>,
    val unmatched: List<String>,
    val totalExistingSongs: Int,
)

object NovaAiMusicStudio {
    private data class Suggestion(val title: String, val artist: String)

    suspend fun loadUserPlaylists(): Result<List<UserPlaylist>> = withContext(Dispatchers.IO) {
        YtMusicRepository.userPlaylists()
    }

    suspend fun generatePlaylist(
        prompt: String,
        djSet: Boolean,
        useLocalModel: Boolean,
        localEngine: NativeLlamaNovaChatEngine,
        onlineSource: NovaOnlineGatewaySource,
        onProgress: (String) -> Unit = {},
    ): NovaAiPlaylistDraft = withContext(Dispatchers.IO) {
        val idea = prompt.trim()
        require(idea.length in 3..500) { "Describe the vibe in 3 to 500 characters." }
        val system = buildString {
            append("You are NOVA MUSIC's expert music curator. Return exactly one valid JSON object, no markdown or prose. ")
            append("Schema: {\"playlist_name\":\"short name\",\"songs\":[{\"title\":\"exact track title\",\"artist\":\"primary artist\"}]}. ")
            append("Return 8 to 14 real released songs available in YouTube Music. Never invent songs, artists, remixes, or collaborations. ")
            if (djSet) append("Design a DJ energy arc: opener, rising build, peak and satisfying closer. Keep adjacent tracks stylistically compatible. ")
            else append("Build a coherent playlist matching the requested mood, language, era and artists. ")
            append("Only include playlist_name and songs fields.")
        }
        val raw = generateText(system, idea, useLocalModel, localEngine, onlineSource)
        onProgress("Checking AI track suggestions against YouTube Music…")
        val root = JSONObject(extractJson(raw))
        val name = root.optString("playlist_name").trim().take(80)
            .ifBlank { if (djSet) "NOVA DJ Set" else "NOVA Mix" }
        val suggestions = parseSuggestions(root.optJSONArray("songs"), 16)
        val (songs, unmatched) = resolveSuggestions(suggestions, onProgress)
        if (songs.isEmpty()) throw IllegalStateException("No suggested tracks could be found in YouTube Music.")
        onProgress("Ready: ${songs.size} real tracks matched.")
        NovaAiPlaylistDraft(name, songs, unmatched, if (djSet) "AI DJ set" else "AI playlist")
    }

    suspend fun previewPlaylistChanges(
        playlist: UserPlaylist,
        instruction: String,
        useLocalModel: Boolean,
        localEngine: NativeLlamaNovaChatEngine,
        onlineSource: NovaOnlineGatewaySource,
        onProgress: (String) -> Unit = {},
    ): NovaAiPlaylistChangePlan = withContext(Dispatchers.IO) {
        val prompt = instruction.trim()
        require(prompt.length in 3..500) { "Describe the changes in 3 to 500 characters." }
        onProgress("Reading your playlist…")
        val current = YtMusicRepository.playlistEntries(playlist.browseId).getOrThrow()
        if (current.isEmpty()) throw IllegalStateException("This playlist has no readable tracks.")
        val safeSongs = current.take(100)
        val allowedIds = safeSongs.mapNotNull { song -> song.setVideoId?.let { it to song } }.toMap()
        if (allowedIds.isEmpty()) throw IllegalStateException("YouTube Music did not provide editable playlist entry IDs.")
        val currentJson = JSONObject().apply {
            put("playlist_name", playlist.title)
            put("songs", org.json.JSONArray().apply {
                safeSongs.forEach { song ->
                    put(JSONObject().apply {
                        put("set_video_id", song.setVideoId.orEmpty())
                        put("title", song.title)
                        put("artist", song.artist)
                    })
                }
            })
        }
        val system = """
            You are a careful playlist editor. The current playlist data is supplied in the user message.
            Return exactly one JSON object with this schema:
            {"remove_set_video_ids":["existing-id"],"additions":[{"title":"real track title","artist":"primary artist"}]}.
            Only use set_video_id values that appear in the supplied playlist. Never invent or change IDs.
            Only remove tracks the instruction explicitly asks to remove. Preserve the rest.
            Add only real songs available in YouTube Music and matching the instruction.
            If the user only asks to add songs, remove_set_video_ids must be empty.
            If the user only asks to remove songs, additions must be empty.
            Return no markdown or explanations.
        """.trimIndent()
        onProgress("NOVA AI is planning safe playlist edits…")
        val raw = generateText(system, currentJson.toString() + "\nUser instruction: " + prompt, useLocalModel, localEngine, onlineSource)
        val root = JSONObject(extractJson(raw))
        val removeArray = root.optJSONArray("remove_set_video_ids")
        val removeIds = buildSet {
            if (removeArray != null) {
                for (i in 0 until minOf(removeArray.length(), 100)) {
                    val id = removeArray.optString(i)
                    if (id in allowedIds) add(id)
                }
            }
        }
        val additions = parseSuggestions(root.optJSONArray("additions"), 12)
        val (addSongs, unmatched) = resolveSuggestions(additions, onProgress)
        NovaAiPlaylistChangePlan(
            playlist = playlist,
            removeSongs = removeIds.mapNotNull(allowedIds::get),
            addSongs = addSongs.filterNot { song -> safeSongs.any { it.videoId == song.videoId } },
            unmatched = unmatched,
            totalExistingSongs = current.size,
        )
    }

    suspend fun applyPlaylistChanges(plan: NovaAiPlaylistChangePlan): Result<String> = withContext(Dispatchers.IO) {
        try {
            val removeEntries = plan.removeSongs.mapNotNull { song ->
                song.setVideoId?.let { it to song.videoId }
            }
            if (plan.addSongs.isNotEmpty()) {
                YtMusicRepository.addToPlaylist(plan.playlist.playlistId, plan.addSongs.map { it.videoId })
                    .getOrThrow()
            }
            if (removeEntries.isNotEmpty()) {
                YtMusicRepository.removeFromPlaylist(plan.playlist.playlistId, removeEntries).getOrThrow()
            }
            Result.success("Updated ${plan.playlist.title}: added ${plan.addSongs.size}, removed ${removeEntries.size}.")
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    suspend fun savePrivatePlaylist(draft: NovaAiPlaylistDraft): Result<String> = withContext(Dispatchers.IO) {
        if (draft.songs.isEmpty()) return@withContext Result.failure(IllegalArgumentException("No matched songs to save."))
        YtMusicRepository.createPlaylist(
            title = draft.name,
            privacy = PlaylistPrivacy.PRIVATE,
            videoIds = draft.songs.map { it.videoId }.distinct(),
        )
    }

    private suspend fun generateText(
        system: String,
        user: String,
        useLocalModel: Boolean,
        localEngine: NativeLlamaNovaChatEngine,
        onlineSource: NovaOnlineGatewaySource,
    ): String {
        val output = StringBuilder()
        if (useLocalModel) {
            val prompt = buildString {
                append("<|im_start|>system\n")
                append(system)
                append("\n<|im_end|>\n<|im_start|>user\n")
                append(user)
                append("\n<|im_end|>\n<|im_start|>assistant\n")
            }
            localEngine.streamReply(prompt).collect { token ->
                if (output.length < MAX_RESPONSE_CHARS) output.append(token)
            }
        } else {
            onlineSource.streamReply(listOf(
                NovaAiMessage("system", system),
                NovaAiMessage("user", user),
            )).collect { token ->
                if (output.length < MAX_RESPONSE_CHARS) output.append(token)
            }
        }
        return output.toString()
    }

    private fun parseSuggestions(array: org.json.JSONArray?, limit: Int): List<Suggestion> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until minOf(array.length(), limit)) {
                val item = array.optJSONObject(i) ?: continue
                val title = item.optString("title").trim().take(160)
                val artist = item.optString("artist").trim().take(120)
                if (title.isNotBlank() && artist.isNotBlank()) add(Suggestion(title, artist))
            }
        }.distinctBy { (it.title + "|" + it.artist).lowercase() }
    }

    private suspend fun resolveSuggestions(
        suggestions: List<Suggestion>,
        onProgress: (String) -> Unit,
    ): Pair<List<Song>, List<String>> {
        val resolved = mutableListOf<Song>()
        val unmatched = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        suggestions.forEachIndexed { index, suggestion ->
            onProgress("Finding ${index + 1}/${suggestions.size}: ${suggestion.title}")
            val results = runCatching {
                YtMusicRepository.search("${suggestion.title} ${suggestion.artist}", SearchFilter.SONGS).getOrThrow()
            }.getOrNull()
            val match = results?.firstNotNullOfOrNull { row ->
                when (row) {
                    is SearchResult.TopTrack -> row.song
                    is SearchResult.Track -> row.song
                    is SearchResult.Browse -> null
                }
            }
            if (match == null) unmatched += "${suggestion.title} — ${suggestion.artist}"
            else if (seen.add(match.videoId)) resolved += match
        }
        return resolved to unmatched
    }

    private fun extractJson(raw: String): String {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) throw IllegalStateException("NOVA AI did not return valid playlist data. Try again.")
        return cleaned.substring(start, end + 1)
    }

    private const val MAX_RESPONSE_CHARS = 24_000
}
