package app.winters.octo.subsonic

import kotlinx.serialization.Serializable

// The OpenSubsonic extension advertised when the server attaches YouTube Music
// global play counts (`globalPlayCount`) to songs and serves `getGlobalPlayCounts`.
const val OCTO_GLOBAL_PLAYS = "octoGlobalPlays"

// One track sent to `rest/getGlobalPlayCounts` so the server can look up or
// refresh its global play count statelessly (works for both library and outside songs).
@Serializable
data class GlobalPlayCountItem(
    val id: String,
    val artist: String? = null,
    val title: String? = null,
    val album: String? = null,
)

@Serializable
internal data class GlobalPlayCountsRequest(
    val scope: String? = null,
    val items: List<GlobalPlayCountItem>,
)

@Serializable
internal data class GlobalPlayCountEntry(
    val id: String = "",
    val globalPlayCount: Long? = null,
)

@Serializable
internal data class GlobalPlayCountsWire(
    val pending: Boolean = false,
    val entry: List<GlobalPlayCountEntry> = emptyList(),
)

// Result of `rest/getGlobalPlayCounts`: whether background lookups are still in
// flight on the server, and the positive play counts known right now by song id.
data class GlobalPlayCountsResult(
    val pending: Boolean,
    val counts: Map<String, Long>,
)
