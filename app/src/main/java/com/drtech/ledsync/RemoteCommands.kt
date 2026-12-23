package com.drtech.ledsync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Commands other apps (Button Mapper, Tasker, adb) can send. HDMI switching is deliberately
 * absent: it can blank the picture and needs the in-app confirmation.
 */
enum class RemoteCommand(val label: String) {
    POWER_TOGGLE("Lights on/off"), POWER_ON("Lights on"), POWER_OFF("Lights off"),
    BRIGHTER("Brighter by 10%"), DIMMER("Dimmer by 10%"),
    MOVIE("Movie mode"), LEISURE("Leisure mode"), GAMING("Gaming mode"), NEXT_MODE("Next sync mode"),
    PRESET_1("Movie night preset"), PRESET_2("Gaming preset"), PRESET_3("Late night preset"), PRESET_4("Daytime preset"),
    HDR_AUTO_TOGGLE("HDR auto on/off");

    val action: String get() = PREFIX + name

    companion object {
        const val PREFIX = "com.drtech.ledsync.command."
        fun fromAction(action: String?): RemoteCommand? = entries.firstOrNull { it.action == action }
    }
}

/** Returns false when the command could not be carried out. */
internal suspend fun runRemoteCommand(provider: SyncBoxProvider, command: RemoteCommand, presets: List<Preset?>): Boolean {
    val state = provider.state.value
    suspend fun preset(slot: Int): Boolean = presets.getOrNull(slot)?.let { applyLook(provider, it) } ?: false
    suspend fun mode(mode: SceneMode) {
        if (!state.isPowered) provider.setPower(true)
        if (provider.state.value.phase == ConnectionPhase.CONNECTED) provider.selectScene(mode)
    }
    when (command) {
        RemoteCommand.POWER_TOGGLE -> provider.setPower(!state.isPowered)
        RemoteCommand.POWER_ON -> provider.setPower(true)
        RemoteCommand.POWER_OFF -> provider.setPower(false)
        RemoteCommand.BRIGHTER -> if (state.isPowered) provider.setBrightness((state.brightnessPercent + 10).coerceAtMost(100))
        RemoteCommand.DIMMER -> if (state.isPowered) provider.setBrightness((state.brightnessPercent - 10).coerceAtLeast(1))
        RemoteCommand.MOVIE -> mode(SceneMode.MOVIE)
        RemoteCommand.LEISURE -> mode(SceneMode.LEISURE)
        RemoteCommand.GAMING -> mode(SceneMode.GAMING)
        RemoteCommand.NEXT_MODE -> {
            val modes = SceneMode.entries.filter { it.group == SceneGroup.SYNC }
            mode(modes[(modes.indexOf(state.sceneMode) + 1) % modes.size])
        }
        RemoteCommand.PRESET_1 -> return preset(0)
        RemoteCommand.PRESET_2 -> return preset(1)
        RemoteCommand.PRESET_3 -> return preset(2)
        RemoteCommand.PRESET_4 -> return preset(3)
        RemoteCommand.HDR_AUTO_TOGGLE -> provider.setHdrAuto(!state.hdrAutoEnabled)
    }
    return provider.state.value.phase == ConnectionPhase.CONNECTED
}

/** Runs one background action at a time, reusing the open app's connection when there is one. */
object BoxCommander {
    private const val CONNECT_TIMEOUT_MS = 25_000L
    private val lock = Mutex()

    suspend fun run(block: suspend (SyncBoxProvider) -> Boolean): Boolean = lock.withLock {
        val open = LedSyncApplication.activeProvider?.takeIf { it.state.value.phase == ConnectionPhase.CONNECTED }
        if (open != null) return@withLock block(open)
        val provider = LedSyncApplication.createProvider()
        try {
            if (provider is UnconfiguredProvider) return@withLock false
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                provider.state.first { it.phase == ConnectionPhase.CONNECTED }
            } ?: return@withLock false
            block(provider)
        } finally {
            provider.close()
        }
    }
}

/** Off by default, because any app on this TV can send these broadcasts once it is on. */
object RemoteCommandSettings {
    private fun prefs(context: Context) = context.getSharedPreferences("ledsync_ui", Context.MODE_PRIVATE)
    fun enabled(context: Context): Boolean = prefs(context).getBoolean("remote_commands", false)
    fun setEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("remote_commands", enabled).apply()
}

class RemoteCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = RemoteCommand.fromAction(intent.action) ?: return
        if (!RemoteCommandSettings.enabled(context)) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            "remote_command", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<RemoteCommandWorker>()
                .setInputData(workDataOf("command" to command.name, "at" to System.currentTimeMillis())).build(),
        )
    }
}

class RemoteCommandWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** Always succeeds: a failed press must not block queued presses or replay much later. */
    override suspend fun doWork(): Result {
        val command = RemoteCommand.entries.firstOrNull { it.name == inputData.getString("command") } ?: return Result.success()
        if (System.currentTimeMillis() - inputData.getLong("at", 0) > MAX_AGE_MS) return Result.success()
        BoxCommander.run { provider ->
            val done = runRemoteCommand(provider, command, PresetStore(applicationContext).load())
            if (done) AppLookStore(applicationContext).offByLook = false
            done
        }
        return Result.success()
    }

    private companion object { const val MAX_AGE_MS = 30_000L }
}
