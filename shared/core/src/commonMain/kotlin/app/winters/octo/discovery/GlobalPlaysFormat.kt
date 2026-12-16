package app.winters.octo.discovery

import kotlin.math.roundToLong

// Compact formatting for YouTube Music global play counts in track tables:
//   null / <= 0              -> ""
//   1..999                   -> exact ("842")
//   1_000..9_999             -> 1 decimal with K, strip trailing .0 ("1.2K", "2K")
//   10_000..999_999          -> integer K ("363K"; 999_500+ promotes to "1M")
//   1_000_000..9_999_999     -> 1 decimal with M, strip trailing .0 ("8.1M", "2M")
//   10_000_000..999_999_999  -> integer M ("151M"; 999_500_000+ promotes to "1B")
//   >= 1_000_000_000         -> 1 decimal with B, strip trailing .0 ("2.4B", "2B")
fun formatGlobalPlays(count: Long?): String {
    if (count == null || count <= 0L) return ""
    if (count < 1_000L) return count.toString()
    if (count < 10_000L) {
        val tenths = (count * 10.0 / 1_000.0).roundToLong()
        return formatTenths(tenths, "K")
    }
    if (count < 1_000_000L) {
        val k = (count / 1_000.0).roundToLong()
        return if (k >= 1_000L) "1M" else "${k}K"
    }
    if (count < 10_000_000L) {
        val tenths = (count * 10.0 / 1_000_000.0).roundToLong()
        return formatTenths(tenths, "M")
    }
    if (count < 1_000_000_000L) {
        val m = (count / 1_000_000.0).roundToLong()
        return if (m >= 1_000L) "1B" else "${m}M"
    }
    val tenths = (count * 10.0 / 1_000_000_000.0).roundToLong()
    return formatTenths(tenths, "B")
}

private fun formatTenths(tenths: Long, suffix: String): String {
    val whole = tenths / 10L
    val frac = tenths % 10L
    return if (frac == 0L) "$whole$suffix" else "$whole.$frac$suffix"
}
