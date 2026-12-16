package com.aod.personal

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Does two things:
 *  - performs the normal "lock screen" action (same as the power button). Unlike DevicePolicyManager.lockNow(), this does NOT
 *    force a PIN/password, so face and fingerprint keep working;
 *  - while the alarm app (Alarm Clock Xtreme) is on screen, reads its list of alarms, so the AOD can show the next alarm on
 *    phones that hide it behind system alarms. It is only sent events from the alarm app and reads no other app.
 */
class LockHelperService : AccessibilityService() {
    companion object {
        @Volatile var instance: LockHelperService? = null
        /** Whether the phone lets this service read a screen (false until it is switched off and on again after the update that added reading). */
        @Volatile var canRead = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private var pkgs: List<String> = emptyList()

    override fun onServiceConnected() {
        instance = this
        try {
            Prefs.init(this)
            pkgs = AlarmApp.packages()
            val info = serviceInfo
            canRead = info != null && info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0
            if (info != null) { info.packageNames = pkgs.toTypedArray(); serviceInfo = info }
            AodLog.add("lock helper connected; may read the alarm app: $canRead (${pkgs.joinToString()})")
        } catch (e: Exception) { }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        canRead = false
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (!canRead || pending || pkg !in pkgs) return
        // A short wait lets the screen settle, and limits the reading to about twice a second however busy the app is.
        pending = true
        handler.postDelayed({ pending = false; readAlarmApp() }, 450)
    }

    override fun onInterrupt() {}

    private fun readAlarmApp() {
        try {
            val root = rootInActiveWindow ?: return
            val pkg = root.packageName?.toString() ?: return
            if (pkg !in pkgs) return
            AlarmApp.onScreen(copy(root, 0, intArrayOf(700)), pkg)
        } catch (e: Exception) {
            AodLog.limited("alarmread", 600_000L, "alarm app: reading its screen failed: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    /** Copies what is on screen into plain data (only what is visible, and no more than a sensible number of items). */
    private fun copy(n: AccessibilityNodeInfo, depth: Int, budget: IntArray): ScreenNode {
        val kids = ArrayList<ScreenNode>()
        if (depth < 40) for (i in 0 until n.childCount) {
            if (budget[0] <= 0) break
            val c = try { n.getChild(i) } catch (e: Exception) { null } ?: continue
            if (!c.isVisibleToUser) continue
            budget[0]--
            kids.add(copy(c, depth + 1, budget))
        }
        val cls = n.className?.toString().orEmpty()
        return ScreenNode(
            text = n.text?.toString().orEmpty(),
            desc = n.contentDescription?.toString().orEmpty(),
            cls = cls,
            id = n.viewIdResourceName?.substringAfter(":id/").orEmpty(),
            checkable = n.isCheckable,
            checked = n.isChecked,
            selected = n.isSelected,
            collection = n.collectionInfo != null || cls.contains("RecyclerView") || cls.contains("ListView"),
            canScroll = n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD },
            kids = kids
        )
    }
}

fun lockPhone(@Suppress("UNUSED_PARAMETER") ctx: Context): Boolean =
    LockHelperService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) ?: false
