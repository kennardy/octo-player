package app.winters.octo.subsonic

import kotlinx.serialization.Serializable

const val TRACK_TRIM = "octoTrackTrim"

@Serializable
data class TrackTrim(
    val id: String,
    val fileRevision: String,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long,
    val peaks: List<Int> = emptyList(),
    val rms: List<Int> = emptyList(),
) {
    val length get() = endMs - startMs
    val active get() = startMs > 0 || endMs < durationMs
    val valid get() = id.isNotBlank() && fileRevision.isNotBlank() && startMs >= 0 && endMs in (startMs + 1)..durationMs
    fun local(source: Long) = (source - startMs).coerceIn(0, length)
    fun source(local: Long) = local.coerceIn(0, length) + startMs
}

@Serializable
data class TrackTrims(val entry: List<TrackTrim> = emptyList(), val reset: Map<String, String> = emptyMap())
