package dev.reixaforge.cardsnx.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Text formats copied from the page (projects/companion/web/index.html), so both say the same.

/** The page's `friendCode()`: its 12 digits as `SW-xxxx-xxxx-xxxx`, anything else as it came. */
fun friendCode(c: String?): String {
    val d = (c ?: "").filter { it in '0'..'9' }
    return if (d.length == 12) "SW-${d.substring(0, 4)}-${d.substring(4, 8)}-${d.substring(8)}" else c ?: ""
}

/**
 * The page's `ago()`: how long since [sec] (epoch seconds; 0 = unknown, ""), a date after a month
 * (written by [date], from epoch ms).
 */
fun ago(sec: Long, nowMs: Long, date: (Long) -> String = { localDate(it) }): String {
    if (sec == 0L) return ""
    val m = Math.round((nowMs / 1000.0 - sec) / 60).coerceAtLeast(0)
    if (m < 60) return if (m < 2) "just now" else "$m min ago"
    if (m < 1440) return "${m / 60} h ago"
    val d = m / 1440
    return if (d < 31) "$d day${if (d > 1) "s" else ""} ago" else date(sec * 1000)
}

/** The page's `shotWhen()`: a photo key `YYYYMMDDhhmm…` as `DD/MM/YYYY hh:mm`. */
fun shotWhen(k: String): String =
    if (k.length >= 12) "${k.substring(6, 8)}/${k.substring(4, 6)}/${k.substring(0, 4)} ${k.substring(8, 10)}:${k.substring(10, 12)}" else ""

/** The page's `toLocaleDateString()`: the phone's own numeric date, full year (e.g. 12/3/2026). */
fun localDate(ms: Long, locale: Locale = Locale.getDefault()): String = dateFormat(locale).format(Date(ms))

private fun dateFormat(locale: Locale) = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "yMd"), locale)

/** [localDate] for a screen: the format is made once per locale, not once per row. */
@Composable
fun rememberLocalDate(): (Long) -> String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) {
        val format = dateFormat(locale)
        val write: (Long) -> String = { ms -> format.format(Date(ms)) }
        write
    }
}
