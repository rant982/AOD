package com.aod.personal

import android.app.KeyguardManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import java.lang.ref.WeakReference

/**
 * A plain black cover that sits where the AOD was while you unlock. Without it, closing the AOD lets the phone show whatever
 * app you were last in (the camera, say) the moment you unlock, and that app is then pushed away again by Home or by the
 * message you chose to open, so it seems to open and close. With the cover in place, nothing shows until the right thing
 * does: it runs the chosen action (Home, the message, the appointment, or nothing for "the app I was in") and goes.
 */
class BridgeActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AodState.bridge = WeakReference(this)
        setContentView(View(this).apply { setBackgroundColor(Color.BLACK) })
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        handler.postDelayed({ close("gave up waiting for an unlock") }, 60_000)
        AodLog.add("Unlock cover up")
    }

    override fun onResume() {
        super.onResume()
        if (done) return
        // Still locked: the lock screen is (or is about to be) in front. Once you've unlocked, this resumes.
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        done = true
        AodLog.add("Unlocked: running what you chose")
        AodService.instance?.afterUnlock(viaCover = true)
        close(null)
    }

    fun close(why: String?) {
        if (isFinishing) return
        done = true
        if (why != null) AodLog.add("Unlock cover closed: $why")
        handler.removeCallbacksAndMessages(null)
        if (AodState.bridge?.get() === this) AodState.bridge = null
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (AodState.bridge?.get() === this) AodState.bridge = null
        super.onDestroy()
    }
}
