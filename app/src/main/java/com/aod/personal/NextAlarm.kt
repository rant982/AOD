package com.aod.personal

import android.app.AlarmManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.util.Calendar

/**
 * The next alarm clock, working around a vivo/OriginOS bug: system jobs register fake alarm clocks (00:00 DNS_DAILY_FLUSH and
 * others), which hide the real alarm whenever it is later than they are. The phone will not list its alarms to an app either
 * (dumpsys comes back empty), so the real alarm is read from the alarm app itself.
 */
object NextAlarm {
    /** What the last look found, for the Settings screen. */
    var status by androidx.compose.runtime.mutableStateOf("not checked yet")

    private var cached = 0L // last genuine alarm seen
    /** True when the time shown is a guess from the last real alarm's time of day (the phone only reports the fake midnight one). */
    @Volatile var estimated = false
    @Volatile private var fromNotif = 0L // alarm time read from the alarm app's "upcoming alarm" notification

    private var watching = false

    /** Notices the moment the phone's next alarm changes (just after midnight the real one appears), so it is remembered even with the screen off. */
    fun watch(ctx: Context) {
        if (watching) return
        watching = true
        val app = ctx.applicationContext
        app.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) { read(app) }
        }, android.content.IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        read(app)
    }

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

    private fun fmt(t: Long) = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t))

    /**
     * Time of the next real alarm, or null if none can be determined. Sources, all of them things the phone or the alarm app
     * actually state (nothing is estimated):
     *  1. the phone's own "next alarm", when that is a real app's alarm;
     *  2. when a system alarm is in the way: the alarm app's own list of alarms, read off its screen (see [AlarmApp]),
     *     or the real alarm the phone last reported, whichever is the more recent information.
     */
    fun read(ctx: Context): Long? {
        val info = (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock
        val now = System.currentTimeMillis()
        estimated = false
        if (Prefs.alarmFix < 2) { Prefs.lastRealAlarm = 0L; cached = 0L; Prefs.alarmPkg = ""; Prefs.alarmFix = 2 } // an earlier version could remember a system alarm
        if (info != null && !isBogus(info)) {
            cached = info.triggerTime
            if (Prefs.lastRealAlarm != cached) Prefs.lastRealAlarm = cached
            if (now - Prefs.lastRealAt > 10 * 60_000L) Prefs.lastRealAt = now
            info.showIntent?.creatorPackage?.let { if (it != "android" && Prefs.alarmPkg != it) Prefs.alarmPkg = it }
            AlarmApp.reconcile(info.triggerTime, now)
            AodLog.limited("nextalarm", 15 * 60_000L, "next alarm clock: ${fmt(info.triggerTime)} owner=${info.showIntent?.creatorPackage} (real) | alarm app list: ${AlarmApp.next(now)?.let { fmt(it) } ?: "none"}")
            val s = "The phone reports an alarm for ${fmt(info.triggerTime)} from ${info.showIntent?.creatorPackage ?: "an unknown app"}"
            if (status != s) status = s
            return info.triggerTime
        }
        if (info == null) {
            if (Prefs.lastRealAlarm != 0L) Prefs.lastRealAlarm = 0L
            if (status != "The phone says no alarm is set") status = "The phone says no alarm is set"
            return null
        }
        // A system alarm is first in the phone's queue. The phone always reports the EARLIEST alarm clock, so no real alarm can
        // be due before this one: anything remembered or read that claims to ring earlier has been cancelled since.
        val floor = info.triggerTime - 60_000L
        if (Prefs.lastRealAlarm > now && Prefs.lastRealAlarm < floor) {
            AodLog.add("alarm ${fmt(Prefs.lastRealAlarm)} is no longer set (the phone's next alarm is now its own ${fmt(info.triggerTime)} one): cleared")
            Prefs.lastRealAlarm = 0L
        }
        AlarmApp.reconcile(info.triggerTime, now)
        val fromApp = AlarmApp.next(now)
        val remembered = Prefs.lastRealAlarm.takeIf { it > now } // only possible when it is hidden behind the system alarm
        val notif = fromNotif.takeIf { it > now && it >= floor }
        // The alarm app's list, once read, is the newest word whenever it was read after the phone last named a real alarm.
        val appIsNewer = Prefs.alarmRowsAt > 0L && Prefs.alarmRowsAt >= Prefs.lastRealAt
        // (The alarm app's notifications are logged but not used: any time mentioned in one would pass for an alarm.)
        val pick = when {
            appIsNewer -> fromApp
            remembered != null -> remembered
            else -> fromApp
        }
        AodLog.limited("nextalarm", 15 * 60_000L, "next alarm clock: ${fmt(info.triggerTime)} owner=${info.showIntent?.creatorPackage} (system) | alarm app list: ${fromApp?.let { fmt(it) } ?: "none"}" +
            " | notification: ${notif?.let { fmt(it) } ?: "none"} | remembered: ${remembered?.let { fmt(it) } ?: "none"} | showing: ${pick?.let { fmt(it) } ?: "nothing"}")
        val s = "The phone only reports its own ${fmt(info.triggerTime)} system alarm" + when {
            pick == null -> "; no later alarm is known, so none is shown"
            pick == fromApp -> "; showing ${fmt(pick ?: 0L)} from the alarm app's list"
            else -> "; showing ${fmt(pick ?: 0L)}, the real alarm the phone reported earlier"
        }
        if (status != s) status = s
        return pick
    }

    /** The phone's own housekeeping alarms (the vivo midnight flush and similar): registered as alarm clocks by the system, with no app to open. */
    private fun isBogus(info: AlarmManager.AlarmClockInfo): Boolean {
        val owner = info.showIntent?.creatorPackage
        return owner == null || owner == "android"
    }
}

/**
 * The alarm app's own list of alarms (time, repeat days, on/off), read off its screen by the accessibility service whenever
 * that app is open. Alarms can only be changed in that app, so the copy kept here is up to date whenever it matters.
 */
object AlarmApp {
    private val known = listOf("com.alarmclock.xtreme.free", "com.alarmclock.xtreme")

    /** The apps whose screen may be read: the one the phone named as owning the alarm, and Alarm Clock Xtreme. */
    fun packages(): List<String> = (listOf(Prefs.alarmPkg) + known).filter { it.isNotBlank() }.distinct()

    /** The last alarm list seen, and the last screen that was not recognised, as plain lines (for "Copy what was read"). */
    @Volatile var raw = ""
    @Volatile var rawMiss = ""
    /** Why the last look found no alarms ("" when it did). */
    var miss by androidx.compose.runtime.mutableStateOf("")

    private var loaded = false
    private var rows: List<AppAlarm> = emptyList()

    @Synchronized fun rows(): List<AppAlarm> {
        if (!loaded) { rows = try { AlarmAppParse.load(Prefs.alarmRows) } catch (e: Exception) { emptyList() }; loaded = true }
        return rows
    }

    @Synchronized private fun store(r: List<AppAlarm>) { rows = r; loaded = true; Prefs.alarmRows = AlarmAppParse.save(r) }

    fun next(now: Long): Long? = try { AlarmAppParse.next(rows(), now) } catch (e: Exception) { null }

    /** Called by the accessibility service with a copy of the alarm app's screen. */
    fun onScreen(root: ScreenNode, pkg: String) {
        val now = System.currentTimeMillis()
        val res = AlarmAppParse.parse(root, now)
        val hm = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(now))
        if (res.rows.isEmpty()) {
            rawMiss = AlarmAppParse.dump(root)
            val m = "$hm: ${res.note}"
            if (miss != m) miss = m
            // The alarm list's own screen, with no alarms on it: they have all been deleted.
            val sig = Prefs.alarmListSig.split('\n')
            if (rows().isNotEmpty() && !res.note.startsWith("not the alarm list") && AlarmAppParse.looksLikeList(root, sig.getOrElse(0) { "" }, sig.getOrElse(1) { "" })) {
                store(emptyList())
                Prefs.alarmRowsAt = now
                AodLog.add("alarm app ($pkg): its alarm list is empty now")
            }
            return
        }
        raw = AlarmAppParse.dump(root)
        (res.listId + "\n" + res.tab).let { if (it.length > 1 && Prefs.alarmListSig != it) Prefs.alarmListSig = it }
        if (miss.isNotEmpty()) miss = ""
        val merged = AlarmAppParse.merge(rows(), res.rows, res.partial)
        if (merged != rows()) {
            store(merged)
            Prefs.alarmRowsAt = now
            if (Prefs.alarmPkg.isBlank()) Prefs.alarmPkg = pkg
            AodLog.add("alarm app ($pkg): read " + merged.joinToString("; ") { AlarmAppParse.describe(it) } + " -> next " + (next(now)?.let { java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: "none"))
        } else if (now - Prefs.alarmRowsAt > 60_000L) Prefs.alarmRowsAt = now
    }

    /** The phone has just reported the true next alarm: drop anything in the stored list that contradicts it. */
    fun reconcile(genuine: Long, now: Long) {
        try {
            val r = AlarmAppParse.reconcile(rows(), genuine, now)
            if (r != rows()) { store(r); AodLog.add("alarm app list corrected by the phone's own report: " + r.joinToString("; ") { AlarmAppParse.describe(it) }) }
        } catch (e: Exception) { }
    }

    /** What has been read, in words, for the Settings screen. */
    fun summary(ctx: Context): String {
        val r = rows()
        val name = try { val pm = ctx.packageManager; packages().firstNotNullOfOrNull { p -> try { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() } catch (e: Exception) { null } } } catch (e: Exception) { null } ?: "your alarm app"
        return when {
            LockHelperService.instance == null -> "To read your alarms from $name, switch on \"My AOD Lock Helper\" in the phone's Accessibility settings."
            !LockHelperService.canRead -> "One-off step: in the phone's Accessibility settings switch \"My AOD Lock Helper\" off and on again, so it is allowed to read $name."
            r.isEmpty() && Prefs.alarmRowsAt > 0L -> "Read from $name (${java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(Prefs.alarmRowsAt))}): no alarms in its list."
            r.isEmpty() -> "Open $name once, on its list of alarms. My AOD reads your alarms from there, and again each time you change them." + (if (miss.isNotEmpty()) "\nLast look, $miss." else "")
            else -> "Read from $name (${java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(Prefs.alarmRowsAt))}): " + r.joinToString("; ") { AlarmAppParse.describe(it) } +
                ". Next from that list: " + (next(System.currentTimeMillis())?.let { java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: "none") + "."
        }
    }

    /** Everything needed to work out a screen this reader gets wrong. */
    fun report(ctx: Context): String = "My AOD alarm reading\n" + summary(ctx) + "\nPhone: " + NextAlarm.status + "\n\nAlarm list as read:\n" + raw.ifEmpty { "(none yet)" } + "\nLast screen not recognised (" + miss + "):\n" + rawMiss.ifEmpty { "(none)" }
}
