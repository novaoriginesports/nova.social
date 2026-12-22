package com.music.bitchord.recognition

data class RecognitionResult(
    val trackId: String, val title: String, val artist: String, val album: String?,
    val coverArtUrl: String?, val coverArtHqUrl: String?, val genre: String?,
    val releaseDate: String?, val label: String?, val lyrics: List<String>?,
    val shazamUrl: String?, val appleMusicUrl: String?, val spotifyUrl: String?,
    val isrc: String?, val youtubeVideoId: String? = null,
)

sealed class RecognitionStatus {
    data object Ready : RecognitionStatus()
    data object Listening : RecognitionStatus()
    data object Processing : RecognitionStatus()
    data class Success(val result: RecognitionResult) : RecognitionStatus()
    data class NoMatch(val message: String = "No matches found") : RecognitionStatus()
    data class Error(val message: String) : RecognitionStatus()
}
