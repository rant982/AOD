package com.aod.personal

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.app.PendingIntent
import android.graphics.Bitmap
import android.location.LocationManager
import android.provider.CalendarContract
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class NotifItem(val key: String, val pkg: String, val app: String, val title: String, val text: String, val icon: Bitmap?, val intent: PendingIntent?, val color: Int = 0, val appIcon: Bitmap? = null, val full: String = "", val reply: android.app.Notification.Action? = null, val suggestions: List<String> = emptyList(), val markRead: android.app.Notification.Action? = null, val archive: android.app.Notification.Action? = null, val sentAt: Long = 0L, val iconSolid: Boolean = false)
/** A reader or player that shows its controls only as notification buttons (no media session), e.g. a text-to-speech app. */
data class PlayerNotif(val key: String, val pkg: String, val app: String, val title: String, val actions: List<Pair<String, PendingIntent>>)
data class MediaInfo(val title: String, val artist: String, val playing: Boolean = true, val canLike: Boolean = false, val liked: Boolean = false)
data class Weather(val tempC: Float, val code: Int, val feelsC: Float? = null, val hiC: Float? = null, val loC: Float? = null)
data class CalEvent(val title: String, val begin: Long, val end: Long, val id: Long = 0, val calendar: String = "", val color: Int = 0)

object NotifRepo {
    val items = MutableStateFlow<List<NotifItem>>(emptyList())
    val media = MutableStateFlow<MediaInfo?>(null)
    val players = MutableStateFlow<List<PlayerNotif>>(emptyList())
    /** Emits the package name of each genuinely new notification (for edge lighting and the icon flash). */
    val events = MutableSharedFlow<String>(extraBufferCapacity = 4)
}

/** Default diary colours, for diaries that have none of their own. */
val DIARY_PALETTE = listOf(0xFF4FC3F7.toInt(), 0xFFFFB74D.toInt(), 0xFF81C784.toInt(), 0xFFBA68C8.toInt(), 0xFFF06292.toInt(), 0xFFFFF176.toInt(), 0xFF4DB6AC.toInt(), 0xFFE57373.toInt())

/** A diary's colour: the one you chose in Settings, else the colour it has in the calendar app (Gmail, Outlook...), else a default. Lightened if too dark to see on black. */
fun diaryColor(name: String, calendarColor: Int): Int {
    val chosen = Prefs.diaryColors.firstOrNull { it.startsWith("$name\u0001") }?.substringAfter('\u0001')?.toIntOrNull()
    val base = chosen ?: if (calendarColor != 0) calendarColor or 0xFF000000.toInt() else DIARY_PALETTE[Math.floorMod(name.hashCode(), DIARY_PALETTE.size)]
    val r = (base shr 16) and 0xFF
    val g = (base shr 8) and 0xFF
    val b = base and 0xFF
    val lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
    if (lum >= 0.5) return base
    val t = 0.55f
    fun mix(v: Int) = (v + (255 - v) * t).toInt()
    return (0xFF shl 24) or (mix(r) shl 16) or (mix(g) shl 8) or mix(b)
}

/** Whose diary: the calendar's own name, or the owner's account. */
fun niceCalendarName(display: String?, owner: String?): String {
    val raw = (display?.takeIf { it.isNotBlank() } ?: owner).orEmpty().trim()
    return raw // an account name is shown in full ("grant@shapps.com"), so two of your diaries can't both read "Grant"
}

/** One upcoming appointment for the diary panel; [hidden] says why the AOD isn't showing it ("snoozed until 16:50", "removed"), empty if it is. */
data class DiaryRow(val ev: CalEvent, val hidden: String, val color: Int = 0)

object CalendarRepo {
    /** Your diaries (switched on in the calendar app) with the colour each has there, for the colour choices in Settings. */
    fun diaries(ctx: Context): List<Pair<String, Int>> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
        return try {
            ctx.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.OWNER_ACCOUNT, CalendarContract.Calendars.CALENDAR_COLOR),
                "${CalendarContract.Calendars.VISIBLE} = 1", null, null
            )?.use { c ->
                val out = LinkedHashMap<String, Int>()
                while (c.moveToNext()) out.putIfAbsent(niceCalendarName(c.getString(0), c.getString(1)), c.getInt(2))
                out.map { it.key to it.value }.filter { it.first.isNotBlank() }
            } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Puts a snoozed or removed appointment back. */
    fun restore(e: CalEvent) {
        undismiss(e)
        unsnooze(e)
    }

    /** Everything coming up (any distance, up to a year), earliest first, with why any of it is hidden. All-day items are left out. */
    fun upcoming(ctx: Context): List<DiaryRow> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val now = System.currentTimeMillis()
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, now)
        ContentUris.appendId(b, now + 365L * 24 * 3600_000L)
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        return try {
            ctx.contentResolver.query(
                b.build(),
                arrayOf(
                    CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.CALENDAR_DISPLAY_NAME, CalendarContract.Instances.OWNER_ACCOUNT,
                    CalendarContract.Instances.VISIBLE, CalendarContract.Instances.SELF_ATTENDEE_STATUS, CalendarContract.Instances.CALENDAR_COLOR
                ),
                null, null, "begin ASC"
            )?.use { c ->
                val dismissed = Prefs.dismissedEvents
                val rows = ArrayList<DiaryRow>()
                while (c.moveToNext()) {
                    if (c.getInt(3) == 1 || c.getInt(7) == 0) continue
                    if (!c.isNull(8) && c.getInt(8) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    val begin = c.getLong(1)
                    val end = c.getLong(2)
                    if (end <= now) continue
                    val id = c.getLong(4)
                    val snoozed = snoozedUntil(id, begin)
                    val hidden = when {
                        key(id, begin) in dismissed -> "removed"
                        snoozed > now -> "snoozed until ${fmt.format(java.util.Date(snoozed))}"
                        else -> ""
                    }
                    val name = niceCalendarName(c.getString(5), c.getString(6))
                    rows.add(DiaryRow(CalEvent(c.getString(0) ?: "(no title)", begin, end, id, name), hidden, diaryColor(name, c.getInt(9))))
                    if (rows.size >= 200) break
                }
                rows
            } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun key(id: Long, begin: Long) = "$id|$begin"

    /** Hides this appointment from the AOD (it is not deleted from the calendar). */
    fun dismiss(e: CalEvent) {
        val cutoff = System.currentTimeMillis() - 24 * 3600_000L
        Prefs.dismissedEvents = Prefs.dismissedEvents.filter { (it.substringAfter('|').toLongOrNull() ?: 0L) > cutoff }.toSet() + key(e.id, e.begin)
    }

    fun undismiss(e: CalEvent) {
        Prefs.dismissedEvents = Prefs.dismissedEvents - key(e.id, e.begin)
    }

    /** Hides this appointment until [until]; then it comes back by itself. */
    fun snooze(e: CalEvent, until: Long) {
        val now = System.currentTimeMillis()
        Prefs.snoozedEvents = Prefs.snoozedEvents.filter { (it.substringAfterLast('|').toLongOrNull() ?: 0L) > now && !it.startsWith("${e.id}|${e.begin}|") }.toSet() + "${e.id}|${e.begin}|$until"
    }

    fun unsnooze(e: CalEvent) {
        Prefs.snoozedEvents = Prefs.snoozedEvents.filterNot { it.startsWith("${e.id}|${e.begin}|") }.toSet()
    }

    private fun snoozedUntil(id: Long, begin: Long): Long =
        Prefs.snoozedEvents.firstOrNull { it.startsWith("$id|$begin|") }?.substringAfterLast('|')?.toLongOrNull() ?: 0L

    /** When the earliest running snooze ends (so the AOD can look again then), or null. */
    fun nextSnoozeEnd(): Long? {
        val now = System.currentTimeMillis()
        return Prefs.snoozedEvents.mapNotNull { it.substringAfterLast('|').toLongOrNull() }.filter { it > now }.minOrNull()
    }

    /** Opens the appointment itself in the calendar app. */
    fun viewIntent(e: CalEvent): android.content.Intent =
        android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)

    fun next(ctx: Context): CalEvent? {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        if (!Prefs.calResetDone) {
            Prefs.dismissedEvents = emptySet()
            Prefs.snoozedEvents = emptySet()
            Prefs.calResetDone = true
        }
        val now = System.currentTimeMillis()
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, now)
        ContentUris.appendId(b, now + 24 * 3600_000L)
        return try {
            ctx.contentResolver.query(
                b.build(),
                arrayOf(
                    CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.CALENDAR_DISPLAY_NAME, CalendarContract.Instances.OWNER_ACCOUNT,
                    CalendarContract.Instances.VISIBLE, CalendarContract.Instances.SELF_ATTENDEE_STATUS, CalendarContract.Instances.CALENDAR_COLOR
                ),
                null, null, "begin ASC"
            )?.use { c ->
                // Look at every appointment in the window (not trusting the order they come back in) and show the earliest that counts.
                val dismissed = Prefs.dismissedEvents
                val seen = StringBuilder()
                val fmt = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                val keep = ArrayList<CalEvent>()
                while (c.moveToNext()) {
                    val title = c.getString(0) ?: "(no title)"
                    val begin = c.getLong(1)
                    val end = c.getLong(2)
                    val why = when {
                        c.getInt(3) == 1 -> "all-day"
                        c.getInt(7) == 0 -> "diary switched off"
                        !c.isNull(8) && c.getInt(8) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED -> "declined"
                        end <= now -> "over"
                        key(c.getLong(4), begin) in dismissed -> "removed"
                        snoozedUntil(c.getLong(4), begin) > now -> "snoozed"
                        else -> ""
                    }
                    seen.append("\n  ${fmt.format(java.util.Date(begin))} ${title.take(24)} [${c.getString(5)}]").append(if (why.isEmpty()) "" else " - $why")
                    val cal = niceCalendarName(c.getString(5), c.getString(6))
                    // Following the chosen diaries: appointments from the others aren't shown on the line.
                    if (why.isEmpty() && Prefs.diaryPicks.isNotEmpty() && cal !in Prefs.diaryPicks) { seen.append(" - other diary"); continue }
                    if (why.isEmpty()) keep.add(CalEvent(title, begin, end, c.getLong(4), cal, diaryColor(cal, c.getInt(9))))
                }
                AodLog.limited("calendar", 5 * 60_000L, "calendar: ${keep.size} usable$seen")
                val result = keep.minByOrNull { it.begin }
                result
            }
        } catch (e: Exception) {
            null
        }
    }
}

object WeatherRepo {
    /** Returns cached weather if fresh, otherwise fetches from Open-Meteo. Call off the main thread. */
    fun load(ctx: Context, force: Boolean = false): Weather? {
        val age = System.currentTimeMillis() - Prefs.wTime
        if (!force && Prefs.wCode >= 0 && age < 30 * 60_000L) return cached()
        val (lat, lon) = location(ctx) ?: return cached()
        return try {
            val url = URL(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m,weather_code,apparent_temperature" +
                    "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto"
            )
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val cur = root.getJSONObject("current")
            Prefs.wTemp = cur.getDouble("temperature_2m").toFloat()
            Prefs.wCode = cur.getInt("weather_code")
            Prefs.wFeels = if (cur.has("apparent_temperature")) cur.getDouble("apparent_temperature").toFloat() else -999f
            val daily = root.optJSONObject("daily")
            Prefs.wHi = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)?.toFloat() ?: -999f
            Prefs.wLo = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)?.toFloat() ?: -999f
            Prefs.wTime = System.currentTimeMillis()
            resolvePlace(ctx, lat, lon)
            cached()
        } catch (e: Exception) {
            cached()
        }
    }

    private fun cached(): Weather? {
        if (Prefs.wCode < 0) return null
        fun v(x: Float) = if (x <= -900f || x.isNaN()) null else x
        return Weather(Prefs.wTemp, Prefs.wCode, v(Prefs.wFeels), v(Prefs.wHi), v(Prefs.wLo))
    }

    fun description(code: Int) = when (code) {
        0 -> "clear"
        1 -> "mostly clear"
        2 -> "partly cloudy"
        3 -> "cloudy"
        45, 48 -> "foggy"
        51, 53, 55 -> "drizzle"
        56, 57 -> "freezing drizzle"
        61 -> "light rain"
        63 -> "rain"
        65 -> "heavy rain"
        66, 67 -> "freezing rain"
        71 -> "light snow"
        73 -> "snow"
        75 -> "heavy snow"
        77 -> "snow grains"
        80 -> "light showers"
        81 -> "showers"
        82 -> "heavy showers"
        85, 86 -> "snow showers"
        95 -> "thunderstorm"
        96, 99 -> "thunderstorm with hail"
        else -> "unsettled"
    }

    /** style 0: "3°C" (temperature only); 1: "☁️ 3°C and cloudy"; 2: adds feels-like and today's high and low. */
    fun format(w: Weather, fahrenheit: Boolean, style: Int): String {
        fun t(c: Float) = if (fahrenheit) "${Math.round(c * 9f / 5f + 32)}°F" else "${Math.round(c)}°C"
        if (style == 0) return t(w.tempC)
        val base = "${emoji(w.code)} ${t(w.tempC)}"
        return buildString {
            append("$base and ${description(w.code)}")
            if (style >= 2) {
                w.feelsC?.let { append(", feels like ${t(it)}") }
                if (w.hiC != null && w.loC != null) append(" · High ${t(w.hiC)}, low ${t(w.loC)}")
            }
        }
    }

    fun location(ctx: Context): Pair<Double, Double>? {
        val la = Prefs.lat.trim().toDoubleOrNull()
        val lo = Prefs.lon.trim().toDoubleOrNull()
        if (la != null && lo != null) return la to lo // a place typed in Settings overrides the phone's location
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return try {
            val last = lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
            // A position more than 30 minutes old may be where you were, not where you are: ask for a fresh one.
            val stale = last == null || System.currentTimeMillis() - last.time > 30 * 60_000L
            val fresh = if (stale) freshFix(lm) else null
            (fresh ?: last)?.let { it.latitude to it.longitude }
        } catch (e: SecurityException) {
            null
        }
    }

    private fun freshFix(lm: LocationManager): android.location.Location? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        return try {
            val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER)
                .firstOrNull { lm.isProviderEnabled(it) } ?: return null
            val latch = java.util.concurrent.CountDownLatch(1)
            var out: android.location.Location? = null
            lm.getCurrentLocation(provider, null, java.util.concurrent.Executors.newSingleThreadExecutor()) { l ->
                out = l
                latch.countDown()
            }
            latch.await(6, java.util.concurrent.TimeUnit.SECONDS)
            out
        } catch (e: Exception) {
            null
        }
    }

    /** Names the place ("Hatfield") for the forecast, again only when you've moved more than 3 km since it was last named. */
    @Suppress("DEPRECATION")
    private fun resolvePlace(ctx: Context, lat: Double, lon: Double) {
        try {
            val prev = Prefs.wPlaceAt.split(",").mapNotNull { it.toDoubleOrNull() }
            if (Prefs.wPlace.isNotBlank() && prev.size == 2) {
                val d = FloatArray(1)
                android.location.Location.distanceBetween(prev[0], prev[1], lat, lon, d)
                if (d[0] < 3000f) return
            }
            if (!android.location.Geocoder.isPresent()) return
            val a = android.location.Geocoder(ctx, java.util.Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull() ?: return
            val name = a.locality ?: a.subLocality ?: a.subAdminArea ?: a.adminArea
            if (!name.isNullOrBlank()) {
                Prefs.wPlace = name
                Prefs.wPlaceAt = "$lat,$lon"
            }
        } catch (e: Exception) {
        }
    }

    fun emoji(code: Int) = when (code) {
        0 -> "☀️"
        1, 2 -> "🌤️"
        3 -> "☁️"
        45, 48 -> "🌫️"
        in 51..57 -> "🌦️"
        in 61..67, in 80..82 -> "🌧️"
        in 71..77, 85, 86 -> "❄️"
        in 95..99 -> "⛈️"
        else -> "🌡️"
    }
}
