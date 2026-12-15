package com.aod.personal

import android.app.Notification
import android.content.ComponentName
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap

class NotifService : NotificationListenerService() {

    /** True when nearly every pixel is opaque, so a tint would paint a solid block rather than a symbol. */
    private fun isSolid(b: android.graphics.Bitmap): Boolean {
        var opaque = 0
        var n = 0
        for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) {
            n++
            if (android.graphics.Color.alpha(b.getPixel(x, y)) > 200) opaque++
        }
        return n > 0 && opaque * 100 / n >= 85
    }

    private val appIconCache = HashMap<String, android.graphics.Bitmap?>()
    private val lastLogged = HashMap<String, Long>()
    private val iconCache = HashMap<String, android.graphics.Bitmap?>()

    // A chatty app can post several times a second; do the (fairly heavy) rebuild once for the burst.
    private val refreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingEmit = false
    private val refreshRun = Runnable {
        val e = pendingEmit
        pendingEmit = false
        refresh(e)
    }

    private fun refreshSoon(emit: Boolean) {
        pendingEmit = pendingEmit || emit
        refreshHandler.removeCallbacks(refreshRun)
        refreshHandler.postDelayed(refreshRun, 400)
    }

    companion object {
        @Volatile private var instance: NotifService? = null

        /** Clears a notification from the phone (same as swiping it away in the shade). */
        /** Re-applies the hide rules straight away. */
        /** Look again after [delayMs] (when a timed mute ends). */
        fun refreshAt(delayMs: Long) {
            val svc = instance ?: return
            svc.refreshHandler.postDelayed({ svc.refresh(false) }, delayMs.coerceAtLeast(500L))
        }

        fun refreshNow() {
            instance?.refresh(false)
        }

        /** Clears several notifications at once (all alerts from one app). */
        fun dismissAll(keys: List<String>) {
            try {
                instance?.cancelNotifications(keys.toTypedArray())
            } catch (e: Exception) {
            }
        }

        fun mediaPlayPause() { instance?.playPause() }
        fun mediaStop() { instance?.stopPlayer() }
        fun mediaLike() { instance?.likeTrack() }
        fun mediaRestart() { instance?.restartTrack() }
        fun mediaSeek(deltaMs: Long) { instance?.seekBy(deltaMs) }

        fun dismiss(key: String) {
            try {
                instance?.cancelNotification(key)
            } catch (e: Exception) {
            }
        }
    }

    private val PAUSED_SHOW_MS = 60 * 60_000L
    private val recheckMedia = Runnable { updateMedia() }
    private lateinit var msm: MediaSessionManager
    private lateinit var cn: ComponentName
    private var watched: List<MediaController> = emptyList()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { watch(it ?: emptyList()) }
    private val controllerCb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = updateMedia()
        override fun onMetadataChanged(metadata: MediaMetadata?) = updateMedia()
    }

    /** The system keeps this listener alive, so use it as a watchdog: restart the AOD service if it has died. */
    private var lastEnsure = 0L

    private fun ensureService() {
        Prefs.init(this)
        val now = System.currentTimeMillis()
        if (now - lastEnsure < 30_000) return
        if (Prefs.enabled && !AodService.running) {
            lastEnsure = now
            try {
                androidx.core.content.ContextCompat.startForegroundService(
                    this, Intent(this, AodService::class.java).putExtra("reason", "keeper")
                )
            } catch (e: Exception) {
            }
        }
    }

    override fun onListenerConnected() {
        instance = this
        Prefs.init(this)
        ensureService()
        msm = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
        cn = ComponentName(this, NotifService::class.java)
        refresh(false)
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, cn)
            watch(msm.getActiveSessions(cn))
        } catch (e: SecurityException) {
        }
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        try {
            msm.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (e: Exception) {
        }
        watched.forEach { it.unregisterCallback(controllerCb) }
        watched = emptyList()
    }

    /** Suggested replies: the phone's own smart replies for this message (on-device, nothing is sent anywhere), plus any the app offers. */
    private fun suggestionsFor(sbn: StatusBarNotification): List<String> {
        val out = mutableListOf<String>()
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val r = NotificationListenerService.Ranking()
                if (currentRanking.getRanking(sbn.key, r)) r.smartReplies?.forEach { out.add(it.toString()) }
            }
        } catch (e: Exception) {
        }
        try {
            sbn.notification.actions?.forEach { a -> a.remoteInputs?.forEach { ri -> ri.choices?.forEach { out.add(it.toString()) } } }
        } catch (e: Exception) {
        }
        return out.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 60 }.distinct().take(4)
    }

    /** The whole message: the expanded text, an inbox list, or all the lines of a chat, whichever the app provides. */
    @Suppress("DEPRECATION")
    private fun fullText(ex: android.os.Bundle): String {
        val big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        if (big.isNotBlank()) return big
        val lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n") { it.toString() }.orEmpty()
        if (lines.isNotBlank()) return lines
        val msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull { m ->
            (m as? android.os.Bundle)?.let { b ->
                val t = b.getCharSequence("text")?.toString().orEmpty()
                val who = b.getCharSequence("sender")?.toString()
                if (t.isBlank()) null else if (who.isNullOrBlank()) t else "$who: $t"
            }
        }?.joinToString("\n").orEmpty()
        return msgs
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Our own foreground/alert notification must never trigger anything (that caused a restart loop).
        if (sbn.packageName == packageName) return
        ensureService()
        val n = sbn.notification
        // Log each app's posts at most once a minute, so a chatty app can't push the useful lines out of the log.
        val nowMs = System.currentTimeMillis()
        if (nowMs - (lastLogged[sbn.packageName] ?: 0L) > 60_000L) {
            lastLogged[sbn.packageName] = nowMs
            val x = n.extras
            AodLog.add(
                "notification posted pkg=${sbn.packageName} category=${n.category} " +
                    "text=${x.getCharSequence(Notification.EXTRA_TEXT)?.length ?: 0} big=${x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.length ?: 0} " +
                    "lines=${x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.size ?: 0} msgs=${x.getParcelableArray(Notification.EXTRA_MESSAGES)?.size ?: 0} " +
                    "full=${fullText(x).length}"
            )
        }
        if (n.fullScreenIntent != null || n.category == Notification.CATEGORY_CALL || n.category == Notification.CATEGORY_ALARM) {
            AodState.lastFullScreenAt = System.currentTimeMillis()
        } else if (sbn.packageName != packageName) {
            AodState.lastNotifAt = System.currentTimeMillis()
        }
        refreshSoon(true)
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification) = refreshSoon(false)

    /** Alarm Clock Xtreme shows the next alarm in a notification: read the time from it (the phone's own next-alarm value is wrong on some vivos). */
    private fun readAlarmApp() {
        try {
            val sbn = activeNotifications.orEmpty().firstOrNull { it.packageName.startsWith("com.alarmclock.xtreme") }
            if (sbn == null) { NextAlarm.setFromNotification(null); return }
            val n = sbn.notification
            val x = n.extras
            val acts = n.actions?.joinToString { it.title?.toString().orEmpty() }.orEmpty()
            val text = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT)
                .mapNotNull { x.getCharSequence(it)?.toString() }.plus(n.tickerText?.toString().orEmpty()).joinToString(" | ")
            AodLog.limited("alarmapp", 600_000, "alarm app notification: cat=${n.category} text=$text actions=$acts")
            // One that is ringing right now (snooze/dismiss buttons) is not the "next" alarm.
            val ringing = n.category == Notification.CATEGORY_ALARM || Regex("snooze|dismiss", RegexOption.IGNORE_CASE).containsMatchIn(acts)
            NextAlarm.setFromNotification(if (ringing) null else text)
        } catch (e: Exception) {
        }
    }

    fun refresh(emit: Boolean) {
        readAlarmApp()
        if (iconCache.size > 80) iconCache.clear()
        Prefs.init(this)
        val blocked = Prefs.blocked
        val muted = Prefs.muted
        val old = NotifRepo.items.value
        val list = try {
            activeNotifications.orEmpty()
        } catch (e: Exception) {
            emptyArray()
        }.filter { sbn ->
            val n = sbn.notification
            sbn.packageName != packageName &&
                sbn.packageName !in blocked &&
                "${sbn.packageName}|${n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()}" !in muted &&
                !Prefs.mutedNow(sbn.packageName, n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()) &&
                n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                n.flags and Notification.FLAG_ONGOING_EVENT == 0 &&
                n.category != Notification.CATEGORY_TRANSPORT
        }.sortedByDescending { it.postTime }.map { sbn ->
            val ex = sbn.notification.extras
            val smallIcon = try {
                iconCache.getOrPut("${sbn.key}|${sbn.postTime}") { sbn.notification.smallIcon?.loadDrawable(this)?.toBitmap(64, 64) }
            } catch (e: Exception) {
                null
            }
            NotifItem(
                key = sbn.key,
                pkg = sbn.packageName,
                app = try {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
                } catch (e: Exception) {
                    sbn.packageName
                },
                title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty(),
                full = fullText(ex),
                // When it arrived: the time the app stamped on it (for an email, when the email came in), else when it was posted.
                sentAt = sbn.notification.`when`.takeIf { it > 0L } ?: sbn.postTime,
                reply = sbn.notification.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true },
                suggestions = suggestionsFor(sbn),
                // The app's own "Archive" (Gmail and other mail apps): files the message away in the app itself.
                archive = sbn.notification.actions?.firstOrNull { a ->
                    (android.os.Build.VERSION.SDK_INT >= 28 && a.semanticAction == Notification.Action.SEMANTIC_ACTION_ARCHIVE) ||
                        a.title?.toString()?.contains("archive", ignoreCase = true) == true
                },
                // The app's own "Mark as read" (e.g. WhatsApp): marks the chat read on every device, unlike clearing it here.
                markRead = sbn.notification.actions?.firstOrNull { a ->
                    (android.os.Build.VERSION.SDK_INT >= 28 && a.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ) ||
                        a.title?.toString()?.contains("mark as read", ignoreCase = true) == true
                },
                intent = sbn.notification.contentIntent,
                color = sbn.notification.color,
                appIcon = appIconCache.getOrPut(sbn.packageName) { try {
                    packageManager.getApplicationIcon(sbn.packageName).toBitmap(64, 64)
                } catch (e: Exception) {
                    null
                } },
                icon = smallIcon,
                // Some phones' apps send a small icon with no see-through background; tinted, it would be a plain square.
                iconSolid = smallIcon?.let { isSolid(it) } == true
            )
        }
        NotifRepo.items.value = list
        NotifRepo.players.value = findPlayers()
        val fresh = if (emit) list.firstOrNull { n -> old.none { it.key == n.key } } else null
        if (fresh != null) NotifRepo.events.tryEmit(fresh.pkg)
    }

    private val controlWords = Regex("(?i)pause|play|resume|stop|forward|rewind|back|next|prev|skip|fast|seek|speak|close")

    /** Notifications that are really a reader or player (buttons like Pause / Stop / Next) but have no media session. */
    private fun findPlayers(): List<PlayerNotif> = try {
        activeNotifications.orEmpty().mapNotNull { sbn ->
            if (sbn.packageName == packageName) return@mapNotNull null
            val n = sbn.notification
            // Notifications backed by a live media session are the media line's job. One whose session isn't active (some readers and
            // players, e.g. text-to-speech apps) is not in that list, so its buttons are offered here instead.
            val token = n.extras.get(Notification.EXTRA_MEDIA_SESSION) as? android.media.session.MediaSession.Token
            if (token != null && watched.any { it.sessionToken == token }) return@mapNotNull null
            val mediaStyle = token != null
            val all = n.actions?.filter { it.actionIntent != null && it.remoteInputs == null }.orEmpty()
            if (all.isNotEmpty() && n.flags and Notification.FLAG_ONGOING_EVENT != 0) {
                // For diagnosis: what buttons do ongoing notifications offer? (once per app per 5 minutes)
                AodLog.limited("actions-${sbn.packageName}", 300_000, "ongoing ${sbn.packageName} buttons: " + all.joinToString { "\"${it.title}\"" })
            }
            if (mediaStyle && all.isNotEmpty()) AodLog.limited("actions-${sbn.packageName}", 300_000, "media-style ${sbn.packageName} (no active session) buttons: " + all.joinToString { "\"${it.title}\"" })
            val acts = if (mediaStyle) all.filter { !it.title.isNullOrBlank() } else all.filter { !it.title.isNullOrBlank() && controlWords.containsMatchIn(it.title) }
            if (acts.size < (if (mediaStyle) 1 else 2)) return@mapNotNull null
            val ex = n.extras
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().ifBlank { ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() }
            val app = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            } catch (e: Exception) {
                sbn.packageName
            }
            PlayerNotif(sbn.key, sbn.packageName, app, title, acts.map { it.title.toString() to it.actionIntent })
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun watch(list: List<MediaController>) {
        watched.forEach { it.unregisterCallback(controllerCb) }
        watched = list
        list.forEach { it.registerCallback(controllerCb) }
        updateMedia()
    }

    /** The player to show and control: whatever is playing, else whatever is paused (so a paused podcast can be resumed). */
    private fun currentController(): MediaController? =
        watched.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: watched.firstOrNull { c ->
                // Only a track we saw playing in the last hour: players leave their last track "paused" for days.
                c.playbackState?.state == PlaybackState.STATE_PAUSED &&
                    (lastPlayed[c.packageName]?.let { android.os.SystemClock.elapsedRealtime() - it < PAUSED_SHOW_MS } ?: false)
            }

    private val lastPlayed = HashMap<String, Long>()
    private val wasPlaying = HashSet<String>()

    private fun trackPlaying() {
        val now = android.os.SystemClock.elapsedRealtime()
        for (c in watched) {
            val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
            if (playing) { lastPlayed[c.packageName] = now; wasPlaying.add(c.packageName) }
            else if (wasPlaying.remove(c.packageName)) lastPlayed[c.packageName] = now
        }
    }

    private fun updateMedia() {
        trackPlaying()
        val c = currentController()
        val md = c?.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val like = c?.let { likeAction(it) }
        NotifRepo.media.value = if (c == null || title.isNullOrBlank()) null
        else MediaInfo(title, md.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(), c.playbackState?.state == PlaybackState.STATE_PLAYING, like != null, like?.second == true)
        // A paused track fades from the screen after a while: look again in a minute.
        if (c != null && c.playbackState?.state == PlaybackState.STATE_PAUSED) {
            refreshHandler.removeCallbacks(recheckMedia)
            refreshHandler.postDelayed(recheckMedia, 60_000L)
        }
    }

    private val likeWords = Regex("like|heart|favou?rite|save|add to|thumb", RegexOption.IGNORE_CASE)
    private val unlikeWords = Regex("remove|unlike|unsave|liked|saved|delete|undo", RegexOption.IGNORE_CASE)

    /** The player's own "like" button (Spotify exposes it as a custom action): the action, and whether the track is already liked. */
    private fun likeAction(c: MediaController): Pair<PlaybackState.CustomAction, Boolean>? {
        val acts = c.playbackState?.customActions ?: return null
        if (acts.isNotEmpty()) AodLog.limited("custom-${c.packageName}", 600_000, "media buttons ${c.packageName}: " + acts.joinToString { "${it.action} / ${it.name}" })
        val a = acts.firstOrNull { likeWords.containsMatchIn(it.action) || likeWords.containsMatchIn(it.name) } ?: return null
        return a to (unlikeWords.containsMatchIn(a.action) || unlikeWords.containsMatchIn(a.name))
    }

    fun likeTrack() {
        val c = currentController() ?: return
        val a = likeAction(c)?.first ?: return
        c.transportControls.sendCustomAction(a, null)
        AodLog.add("media: like/unlike (${c.packageName}: ${a.action})")
        refreshHandler.postDelayed({ updateMedia() }, 1200)
    }

    /** Back to the start of this track (a player that can't seek gets \"previous\", which most treat as restart). */
    fun restartTrack() {
        val c = currentController() ?: return
        val st = c.playbackState
        if (st != null && st.actions and PlaybackState.ACTION_SEEK_TO != 0L) c.transportControls.seekTo(0L)
        else c.transportControls.skipToPrevious()
        AodLog.add("media: restart track (${c.packageName})")
    }

    /** Pause if playing, play if paused. */
    fun playPause() {
        val c = currentController() ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
        AodLog.add("media: play/pause (${c.packageName})")
    }

    fun stopPlayer() {
        val c = currentController() ?: return
        c.transportControls.stop()
        AodLog.add("media: stop (${c.packageName})")
    }

    /** Jump [deltaMs] back (negative) or forward from where the player is now. Uses the player's own skip if it can't seek. */
    fun seekBy(deltaMs: Long) {
        val c = currentController() ?: return
        val st = c.playbackState ?: return
        val pos = if (st.position < 0) -1L
        else if (st.state == PlaybackState.STATE_PLAYING) st.position + ((android.os.SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        else st.position
        if (pos >= 0 && st.actions and PlaybackState.ACTION_SEEK_TO != 0L) {
            val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            var target = (pos + deltaMs).coerceAtLeast(0L)
            if (dur > 0) target = target.coerceAtMost(dur)
            c.transportControls.seekTo(target)
            AodLog.add("media: seek ${deltaMs / 1000} s (${c.packageName})")
        } else if (deltaMs > 0 && st.actions and PlaybackState.ACTION_FAST_FORWARD != 0L) {
            c.transportControls.fastForward()
        } else if (deltaMs < 0 && st.actions and PlaybackState.ACTION_REWIND != 0L) {
            c.transportControls.rewind()
        } else AodLog.add("media: this player can't jump (${c.packageName})")
    }
}
