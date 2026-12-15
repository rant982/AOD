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

    /** Time of the next real alarm, or null if none can be determined. */
    fun read(ctx: Context): Long? {
        val info = (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock
        val now = System.currentTimeMillis()
        if (info != null && !isBogus(info)) {
            cached = info.triggerTime
            Prefs.lastRealAlarm = cached
            return info.triggerTime
        }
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
