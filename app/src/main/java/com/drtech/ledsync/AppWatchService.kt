package com.drtech.ledsync

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Notices which app is in front and applies its look. It receives only window-change events and
 * uses only the package name: it cannot read screen content (see res/xml/app_watch_service.xml).
 */
class AppWatchService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tracker = ForegroundTracker()
    private var job: Job? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val key = InstalledApps.keyFor(this, event.packageName?.toString() ?: return) ?: return
        when (tracker.onApp(key)) {
            ForegroundTracker.Step.NOTHING -> Unit
            ForegroundTracker.Step.CANCEL -> job?.cancel()
            ForegroundTracker.Step.SCHEDULE -> {
                job?.cancel()
                job = scope.launch {
                    delay(SETTLE_MS)
                    tracker.settle()
                    apply(key)
                }
            }
        }
    }

    private suspend fun apply(key: String) {
        val store = AppLookStore(this)
        val look = store.get(key) ?: return
        try {
            BoxCommander.run { provider ->
                val offByLook = applyAppLook(provider, look, PresetStore(this).load(), store.offByLook)
                if (offByLook != null) store.offByLook = offByLook
                offByLook != null
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("LedSyncAppLooks", "look failed: ${error.javaClass.simpleName}")
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object { const val SETTLE_MS = 1_500L }
}
