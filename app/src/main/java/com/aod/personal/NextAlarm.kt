package com.aod.personal

import android.app.AlarmManager
import android.content.Context
import java.util.Calendar

/**
 * The next alarm clock, working around a vivo/OriginOS bug: a system job registers a fake alarm clock at 00:00 every night
 * (DNS_DAILY_FLUSH), which hides the real alarm whenever that is later than the coming midnight.
 */
object NextAlarm {
    private var cached = 0L // last genuine alarm seen
    /** True when the time shown is a guess from the last real alarm's time of day (the phone only reports the fake midnight one). */
    @Volatile var estimated = false
    @Volatile private var fromNotif = 0L // alarm time read from the alarm app's "upcoming alarm" notification

    private val timeRx = Regex("""(?<!\d)(\d{1,2})[:.](\d{2})\s*([AaPp])?\.?[Mm]?\.?(?!\d)""")

    /** Called with whatever text the alarm app's notifications carry; picks out the time. Null/blank clears it. */
    fun setFromNotification(text: String?) {
        if (text.isNullOrBlank()) { fromNotif = 0L; return }
        val m = timeRx.find(text) ?: run { fromNotif = 0L; return }
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val ap = m.groupValues[3].lowercase()
        if (min > 59 || h > 23) { fromNotif = 0L; return }
        if (ap == "p" && h < 12) h += 12
        if (ap == "a" && h == 12) h = 0
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, min); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        fromNotif = c.timeInMillis
    }

    /** Time of the next real alarm, or null if none can be determined. */
    fun read(ctx: Context): Long? {
        val info = (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock
        val now = System.currentTimeMillis()
        estimated = false
        AodLog.limited("nextalarm", 15 * 60_000L, "next alarm clock: " + (info?.let {
            "${java.text.SimpleDateFormat("EEE HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(it.triggerTime))} owner=${it.showIntent?.creatorPackage} bogus=${isBogus(it)}"
        } ?: "none") + " | from notification: ${if (fromNotif > now) java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(fromNotif)) else "none"} | last real: ${if (Prefs.lastRealAlarm > 0) java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(Prefs.lastRealAlarm)) else "none"}")
        if (info != null && !isBogus(info)) {
            cached = info.triggerTime
            Prefs.lastRealAlarm = cached
            return info.triggerTime
        }
        // The alarm app's own notification says when its next alarm is: better than a guess.
        if (info != null && fromNotif > now) return fromNotif
        if (info == null) return null
        // Only the fake midnight one is visible: the last real alarm we saw, while it is still ahead.
        if (cached == 0L) cached = Prefs.lastRealAlarm
        if (cached > now) return cached
        // Otherwise a guess: the same time of day as the last real alarm, next time round (marked "~" on screen).
        if (Prefs.lastRealAlarm > 0) {
            val t = Calendar.getInstance().apply { timeInMillis = Prefs.lastRealAlarm }
            val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, t.get(Calendar.HOUR_OF_DAY)); set(Calendar.MINUTE, t.get(Calendar.MINUTE)); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
            estimated = true
            return c.timeInMillis
        }
        return null
    }

    private fun isBogus(info: AlarmManager.AlarmClockInfo): Boolean {
        val c = Calendar.getInstance().apply { timeInMillis = info.triggerTime }
        val midnight = c.get(Calendar.HOUR_OF_DAY) == 0 && c.get(Calendar.MINUTE) == 0 && c.get(Calendar.SECOND) == 0
        if (!midnight) return false
        // A real alarm has a "show" screen from its own app; the system job has none or belongs to "android".
        val owner = info.showIntent?.creatorPackage
        return owner == null || owner == "android"
    }
}
