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
        if (info != null && !isBogus(info)) {
            cached = info.triggerTime
            Prefs.lastRealAlarm = cached
            return info.triggerTime
        }
        // The alarm app's own notification says when its next alarm is: better than a guess.
        if (info != null && fromNotif > now) return fromNotif
        // Only the fake midnight one (or nothing) is visible: fall back to the last real alarm we saw, while it is still ahead.
        if (cached == 0L) cached = Prefs.lastRealAlarm
        return if (info != null && cached > now) cached else null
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
