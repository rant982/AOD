package com.aod.personal

import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

/**
 * One thing on the alarm app's screen, copied out of the accessibility tree. Plain data (nothing from Android), so the
 * reading logic below can be tested off the phone.
 */
class ScreenNode(
    val text: String, val desc: String, val cls: String, val id: String,
    val checkable: Boolean, val checked: Boolean, val selected: Boolean,
    /** A list of items (RecyclerView and the like). */
    val collection: Boolean,
    /** Can be scrolled further up or down right now: not everything in it is on screen. */
    val canScroll: Boolean,
    val kids: List<ScreenNode>
) {
    var parent: ScreenNode? = null
    init { kids.forEach { it.parent = this } }
}

/**
 * One alarm as the alarm app lists it.
 * days: bit 0 = Monday … bit 6 = Sunday; 0 = rings once; -1 = the app shows repeat days but which ones could not be read.
 * firstAt: when it next rings, where the screen settled that at the moment of reading (a countdown or a date); else 0.
 */
data class AppAlarm(val h: Int, val m: Int, val on: Boolean, val days: Int, val firstAt: Long, val label: String) {
    val key get() = "$h:$m|$days|$label"
}

object AlarmAppParse {
    /** listId / tab: what the alarm list's screen looks like (the list's id, the selected tab's label), to recognise it later when it is empty. */
    class Result(val rows: List<AppAlarm>, val partial: Boolean, val note: String, val listId: String = "", val tab: String = "")

    // 07:45, 7:45 AM, 7:45pm. Not 07:45:30 (a ticking clock) and not part of a longer number.
    private val timeRx = Regex("""(?<![\d:.])(\d{1,2}):(\d{2})(?![\d:])(?:\s*([AaPp])\.?\s?[Mm]\b\.?)?""")
    private val ampmRx = Regex("""^\s*([AaPp])\.?\s?[Mm]\.?\s*$""")
    private val notAlarmRx = Regex("""\b(bedtime|wind down|reminders?)\b""", RegexOption.IGNORE_CASE)
    private val otherTabRx = Regex("""\b(reminders?|timers?|stopwatch|my day|bedtime|world clock|settings)\b""", RegexOption.IGNORE_CASE)

    private val dayIndex: Map<String, Int> by lazy {
        val m = HashMap<String, Int>()
        listOf(
            listOf("monday", "mon", "mo"), listOf("tuesday", "tue", "tues", "tu"), listOf("wednesday", "wed", "weds", "we"),
            listOf("thursday", "thu", "thur", "thurs", "th"), listOf("friday", "fri", "fr"), listOf("saturday", "sat", "sa"), listOf("sunday", "sun", "su")
        ).forEachIndexed { i, l -> l.forEach { m[it] = i } }
        try {
            val s = DateFormatSymbols(Locale.getDefault())
            for (cd in Calendar.SUNDAY..Calendar.SATURDAY) {
                val i = (cd + 5) % 7 // Calendar.MONDAY -> 0 … Calendar.SUNDAY -> 6
                for (n in listOf(s.weekdays[cd], s.shortWeekdays[cd])) { val k = n.lowercase().trim().trimEnd('.'); if (k.length >= 2 && !m.containsKey(k)) m[k] = i }
            }
        } catch (e: Exception) { }
        m
    }

    private val monthIndex: Map<String, Int> by lazy {
        val m = HashMap<String, Int>()
        listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
            .forEachIndexed { i, n -> m[n] = i; m[n.take(3)] = i }
        m["sept"] = 8
        try {
            val s = DateFormatSymbols(Locale.getDefault())
            for (i in 0..11) for (n in listOf(s.months[i], s.shortMonths[i])) { val k = n.lowercase().trim().trimEnd('.'); if (k.length >= 3 && !m.containsKey(k)) m[k] = i }
        } catch (e: Exception) { }
        m
    }

    private val filler = setOf("every", "each", "on", "repeat", "repeats", "repeating", "and", "&", "weekly")

    /** Marks a set of days that the text states outright ("Weekdays", "Mon–Fri") rather than lists one by one. */
    const val STATED = 0x100

    /** What a piece of text says about repeat days: a mask of days (plus [STATED]), 0 = "once", -1 = it is not about days at all. */
    fun daysOf(fragment: String): Int {
        val f = fragment.lowercase().replace('.', ' ').replace(Regex("\\s+"), " ").trim()
        if (f.isEmpty()) return -1
        when (f) {
            "every day", "everyday", "daily", "each day", "all days", "all week", "every single day" -> return 0x7F or STATED
            "weekdays", "week days", "every weekday", "on weekdays", "workdays", "work days", "working days" -> return 0x1F or STATED
            "weekends", "weekend", "every weekend", "on weekends" -> return 0x60 or STATED
            "tomorrow", "today", "once", "one time", "one-time", "only once", "ring once", "no repeat", "never", "not repeating", "does not repeat" -> return 0
        }
        Regex("""^(\p{L}+)\s*(?:-|–|—|to)\s*(\p{L}+)$""").matchEntire(f)?.let { r ->
            val a = dayIndex[r.groupValues[1]]; val b = dayIndex[r.groupValues[2]]
            if (a != null && b != null) { var mask = 0; var i: Int = a; while (true) { mask = mask or (1 shl i); if (i == b) break; i = (i + 1) % 7 }; return mask or STATED }
        }
        val words = f.split(' ', '/', '-', '–').filter { it.isNotBlank() && it !in filler }
        if (words.isEmpty()) return -1
        var mask = 0
        for (w in words) { val i = dayIndex[w] ?: return -1; mask = mask or (1 shl i) }
        return mask
    }

    /** A countdown such as "in 9 h 12 min" or "9 hours and 12 minutes from now": how long, and how exact that is. */
    private fun countdownOf(s: String): Pair<Long, Long>? {
        val f = s.lowercase()
        if (!Regex("""\bin\b|from now|remaining|\bleft\b|rings|until""").containsMatchIn(f)) return null
        val d = Regex("""(\d+)\s*(?:days?|d)\b""").find(f)?.groupValues?.get(1)?.toLong() ?: 0L
        val h = Regex("""(\d+)\s*(?:hours?|hrs?|h)\b""").find(f)?.groupValues?.get(1)?.toLong()
        val m = Regex("""(\d+)\s*(?:minutes?|mins?|m)\b""").find(f)?.groupValues?.get(1)?.toLong()
        if (h == null && m == null) return null
        return (d * 86_400_000L + (h ?: 0L) * 3_600_000L + (m ?: 0L) * 60_000L) to (if (m != null) 100_000L else 3_660_000L)
    }

    /** A calendar date in the text ("17 Dec", "Dec 17th"): that day at h:m. */
    private fun dateOf(s: String, h: Int, m: Int, now: Long): Long? {
        val f = s.lowercase()
        var day = 0; var month = -1
        Regex("""(?<!\d)(\d{1,2})(?:st|nd|rd|th)?\.?\s+(\p{L}{3,})""").findAll(f).forEach { r -> monthIndex[r.groupValues[2].trimEnd('.')]?.let { month = it; day = r.groupValues[1].toInt() } }
        if (month < 0) Regex("""(\p{L}{3,})\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?![\d:])""").findAll(f).forEach { r -> monthIndex[r.groupValues[1]]?.let { month = it; day = r.groupValues[2].toInt() } }
        if (month < 0 || day !in 1..31) return null
        val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.MONTH, month); set(Calendar.DAY_OF_MONTH, day); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (c.timeInMillis < now - 86_400_000L) c.add(Calendar.YEAR, 1)
        return c.timeInMillis
    }

    /** h:m on the day that is [off] days after the day of [from]. */
    private fun dayAt(from: Long, off: Int, h: Int, m: Int): Long =
        Calendar.getInstance().apply { timeInMillis = from; add(Calendar.DAY_OF_YEAR, off); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    private fun nextOccurrence(after: Long, h: Int, m: Int): Long { val t = dayAt(after, 0, h, m); return if (t > after) t else dayAt(after, 1, h, m) }

    private fun nextByDays(after: Long, h: Int, m: Int, days: Int): Long? {
        for (off in 0..7) {
            val t = dayAt(after, off, h, m)
            if (t <= after) continue
            val dow = Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.DAY_OF_WEEK)
            if (days and (1 shl ((dow + 5) % 7)) != 0) return t
        }
        return null
    }

    private fun matchCountdown(now: Long, h: Int, m: Int, cd: Pair<Long, Long>): Long? {
        val target = now + cd.first
        for (off in 0..9) { val t = dayAt(now, off, h, m); if (t > now && kotlin.math.abs(t - target) <= cd.second) return t }
        return null
    }

    private fun subtree(n: ScreenNode): List<ScreenNode> { val out = ArrayList<ScreenNode>(); fun walk(x: ScreenNode) { out.add(x); x.kids.forEach { walk(it) } }; walk(n); return out }
    private fun strings(n: ScreenNode): List<String> = listOf(n.text, n.desc).filter { it.isNotBlank() }.distinct()
    private fun hasTime(n: ScreenNode) = subtree(n).any { x -> strings(x).any { timeRx.containsMatchIn(it) } }

    /** A node that is one day and nothing else: "M", "Tue". Returns the day (0 = Monday), -2 for a single letter, or null. */
    private fun dayChip(n: ScreenNode): Int? {
        val t = n.text.ifBlank { n.desc }.trim().trimEnd('.')
        if (t.isEmpty() || t.contains(' ') || t.contains(',')) return null
        if (t.length == 1 && t[0].isLetter()) return -2
        return dayIndex[t.lowercase()]
    }

    private fun tabLabel(n: ScreenNode): String? {
        if (!n.selected) return null
        val sub = subtree(n)
        if (sub.size > 6) return null
        return sub.flatMap { strings(it) }.distinct().joinToString(" ").lowercase().trim().takeIf { it.isNotEmpty() }
    }

    /** Whether this screen is the alarm list seen before (same selected tab, or the same list on screen): used to notice that the list is now empty. */
    fun looksLikeList(root: ScreenNode, listId: String, tab: String): Boolean {
        val all = subtree(root)
        if (tab.isNotBlank()) return all.any { tabLabel(it) == tab }
        return listId.isNotBlank() && all.any { it.id == listId }
    }

    /** Reads the alarm list off a screen. Rows are only returned for things that really look like alarms (a time next to an on/off switch). */
    fun parse(root: ScreenNode, now: Long): Result {
        val all = subtree(root)
        all.firstOrNull { n -> n.selected && subtree(n).size <= 6 && subtree(n).flatMap { strings(it) }.joinToString(" ").let { otherTabRx.containsMatchIn(it) && !it.contains("alarm", true) } }
            ?.let { return Result(emptyList(), false, "not the alarm list (another tab is open)") }
        var anchors = all.filter { it.checkable && it.cls.contains("Switch", true) }
        if (anchors.isEmpty()) anchors = all.filter { it.checkable && dayChip(it) == null }
        if (anchors.isEmpty()) return Result(emptyList(), false, "no on/off switches on the screen")
        val anchorSet = anchors.toHashSet()
        val containers = ArrayList<Pair<ScreenNode, ScreenNode>>() // row, its switch
        for (a in anchors) {
            var c: ScreenNode? = a
            while (c != null && !hasTime(c)) c = c.parent
            if (c == null || subtree(c).count { it in anchorSet } != 1) continue
            if (containers.none { it.first === c }) containers.add(c to a)
        }
        if (containers.isEmpty()) return Result(emptyList(), false, "no time next to a switch")
        fun listOf(n: ScreenNode): ScreenNode? { var p = n.parent; while (p != null) { if (p.collection || p.canScroll) return p; p = p.parent }; return null }
        val inList = containers.filter { listOf(it.first) != null }
        val use = if (inList.isNotEmpty()) inList else if (containers.size >= 2) containers else return Result(emptyList(), false, "a time and a switch, but not in a list")
        val partial = use.any { listOf(it.first)?.canScroll == true }

        class Draft(val h: Int, val m: Int, val on: Boolean, val days: Int, var firstAt: Long, val label: String)
        val drafts = ArrayList<Draft>()
        val rowNodes = HashSet<ScreenNode>()
        for ((c, sw) in use) {
            val sub = subtree(c)
            rowNodes.addAll(sub)
            val chips = sub.filter { dayChip(it) != null }
            val chipMode = chips.size == 7
            val strs = sub.filter { !(chipMode && it in chips) }.flatMap { strings(it) }
            if (strs.any { notAlarmRx.containsMatchIn(it) }) continue // a bedtime or reminder entry, not an alarm
            if (strs.any { s -> timeRx.findAll(s).map { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }.distinct().count() > 1 }) continue // "22:00 – 07:00": a time range, not an alarm
            val tm = strs.firstNotNullOfOrNull { timeRx.find(it) } ?: continue
            var h = tm.groupValues[1].toInt()
            val m = tm.groupValues[2].toInt()
            var ap = tm.groupValues[3].lowercase()
            if (ap.isEmpty()) ap = strs.firstNotNullOfOrNull { ampmRx.find(it)?.groupValues?.get(1)?.lowercase() } ?: ""
            if (h > 23 || m > 59) continue
            if (ap == "p" && h < 12) h += 12
            if (ap == "a" && h == 12) h = 0

            var stated = 0; var listed = 0; var chipMask = 0; var once = false; var firstAt = 0L; var label = ""; var dated = false
            if (chipMode) {
                // Seven day markers: which are lit is only known if the app says so (ticked or selected).
                val letters = chips.joinToString("") { it.text.ifBlank { it.desc }.trim().lowercase() }
                val idx = chips.mapIndexed { i, n -> dayChip(n)!!.let { d -> if (d >= 0) d else when (letters) { "mtwtfss" -> i; "smtwtfs" -> (i + 6) % 7; else -> -1 } } }
                fun mask(f: (ScreenNode) -> Boolean): Int { var k = 0; chips.forEachIndexed { i, n -> if (f(n)) k = k or (1 shl idx[i]) }; return k }
                if (idx.none { it < 0 }) chipMask = mask { it.checked }.takeIf { it != 0 } ?: mask { it.selected }
            }
            for (s in strs) {
                dateOf(s, h, m, now)?.let { firstAt = it; dated = true }
                countdownOf(s)?.let { cd -> matchCountdown(now, h, m, cd)?.let { if (firstAt == 0L) firstAt = it } }
                for (f in s.replace(timeRx, " ").split(',', ';', '|', '\u00B7', '\u2022', '\n')) {
                    val d = daysOf(f)
                    val t = f.trim()
                    when {
                        d == 0 -> once = true
                        d > 0 && d and STATED != 0 -> stated = stated or (d and 0x7F)
                        d > 0 -> listed = listed or d
                        label.isEmpty() && t.length in 2..40 && !ampmRx.matches(t) && countdownOf(t) == null && !t.equals("on", true) && !t.equals("off", true) -> label = t
                    }
                }
            }
            var mask = stated or chipMask
            var unreadable = false
            // All seven days listed one by one could mean "every day", or a row that always prints the week and only colours the
            // active days (colour cannot be read). Only a list that leaves days out is trusted.
            if (listed == 0x7F && mask == 0) unreadable = true else mask = mask or listed
            if (chipMode && mask == 0 && !once) unreadable = true
            val finalDays = if (dated) 0 else if (mask != 0) mask else if (unreadable) -1 else 0 // a calendar date means it rings once, on that day
            if (firstAt == 0L && finalDays == 0) firstAt = nextOccurrence(now, h, m) // rings once: the next time the clock reads h:m
            drafts.add(Draft(h, m, sw.checked, finalDays, firstAt, label.replace('|', ' ').take(24)))
        }
        // A countdown elsewhere on the screen ("Next alarm in 9 h 12 min") pins down the alarm it fits.
        val loose = all.filter { it !in rowNodes }.flatMap { strings(it) }.mapNotNull { countdownOf(it) }.filter { it.second <= 100_000L }
        for (cd in loose) for (d in drafts) if (d.on) matchCountdown(now, d.h, d.m, cd)?.let { d.firstAt = it }
        val rows = drafts.map { AppAlarm(it.h, it.m, it.on, it.days, it.firstAt, it.label) }.distinctBy { it.key }
        val listId = use.firstNotNullOfOrNull { listOf(it.first)?.id?.takeIf { id -> id.isNotEmpty() } } ?: ""
        val tab = all.firstNotNullOfOrNull { n -> tabLabel(n)?.takeIf { it.contains("alarm") } } ?: ""
        return Result(rows, partial, if (rows.isEmpty()) "no alarms recognised" else "", listId, tab)
    }

    /** When this alarm next rings after [now], or null if it is off, has passed, or its days could not be read. */
    fun nextOf(a: AppAlarm, now: Long): Long? = when {
        !a.on -> null
        a.firstAt > now -> a.firstAt
        a.days > 0 -> nextByDays(now, a.h, a.m, a.days)
        else -> null
    }

    fun next(rows: List<AppAlarm>, now: Long): Long? = rows.mapNotNull { nextOf(it, now) }.minOrNull()

    /** A fresh reading replaces the old one, unless only part of the list was on screen: then alarms not seen this time are kept. */
    fun merge(old: List<AppAlarm>, fresh: List<AppAlarm>, partial: Boolean): List<AppAlarm> {
        if (!partial) return fresh
        val seen = fresh.map { "${it.h}:${it.m}|${it.label}" }.toSet()
        return fresh + old.filter { "${it.h}:${it.m}|${it.label}" !in seen }
    }

    /** The phone has just reported the true next alarm: any stored alarm that claims to ring before it is out of date, so switch it off. */
    fun reconcile(rows: List<AppAlarm>, genuine: Long, now: Long): List<AppAlarm> =
        rows.map { a -> val t = nextOf(a, now); if (t != null && t < genuine - 60_000L) a.copy(on = false) else a }

    private val dayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    fun describe(a: AppAlarm): String {
        val t = "%02d:%02d".format(a.h, a.m)
        val d = when {
            a.days == 0x7F -> "every day"
            a.days == 0x1F -> "Mon–Fri"
            a.days > 0 -> dayNames.filterIndexed { i, _ -> a.days and (1 shl i) != 0 }.joinToString(" ")
            a.days < 0 -> "days not readable"
            else -> "once"
        }
        return "$t $d ${if (a.on) "on" else "off"}"
    }

    fun save(rows: List<AppAlarm>): String = rows.joinToString("\n") { "${it.h}|${it.m}|${if (it.on) 1 else 0}|${it.days}|${it.firstAt}|${it.label.replace('\n', ' ')}" }

    fun load(s: String): List<AppAlarm> = s.split('\n').mapNotNull { line ->
        val p = line.split('|', limit = 6)
        if (p.size < 6) null else try { AppAlarm(p[0].toInt(), p[1].toInt(), p[2] == "1", p[3].toInt(), p[4].toLong(), p[5]) } catch (e: Exception) { null }
    }

    /** The screen as plain lines, for working out a layout this reader does not understand yet. */
    fun dump(root: ScreenNode, max: Int = 9000): String {
        val sb = StringBuilder()
        fun walk(n: ScreenNode, depth: Int) {
            if (sb.length > max) return
            val flags = buildString { if (n.checkable) append(if (n.checked) " [ticked]" else " [unticked]"); if (n.selected) append(" [selected]"); if (n.collection) append(" [list]"); if (n.canScroll) append(" [scrolls]") }
            if (n.text.isNotBlank() || n.desc.isNotBlank() || flags.isNotEmpty())
                sb.append(" ".repeat(depth.coerceAtMost(20))).append(n.cls.substringAfterLast('.')).append(if (n.id.isNotEmpty()) "#${n.id}" else "")
                    .append(if (n.text.isNotBlank()) " \"${n.text.take(80)}\"" else "").append(if (n.desc.isNotBlank() && n.desc != n.text) " (${n.desc.take(80)})" else "").append(flags).append('\n')
            n.kids.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
        return sb.toString()
    }
}
