package com.drtech.ledsync

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/** What the lights should do when an app comes to the front. */
sealed interface AppLook {
    fun encode(): String

    /** A sync, scene or sound mode: the first byte of DP 25. */
    data class Mode(val code: Int) : AppLook { override fun encode() = "mode:$code" }
    data class SavedPreset(val slot: Int) : AppLook { override fun encode() = "preset:$slot" }
    data object LightsOff : AppLook { override fun encode() = "off" }

    companion object {
        fun decode(raw: String?): AppLook? {
            if (raw == "off") return LightsOff
            val value = raw?.substringAfter(':', "")?.toIntOrNull() ?: return null
            return when (raw.substringBefore(':')) {
                "mode" -> Mode(value).takeIf { modeLabel(value) != null }
                "preset" -> SavedPreset(value).takeIf { value in 0 until PresetStore.SLOTS }
                else -> null
            }
        }

        fun modeLabel(code: Int): String? = SceneMode.entries.firstOrNull { it.code == code }?.label
            ?: SoundMode.entries.firstOrNull { it.code == code }?.label
    }
}

fun AppLook?.label(): String = when (this) {
    null -> "Leave alone"
    AppLook.LightsOff -> "Lights off"
    is AppLook.Mode -> AppLook.modeLabel(code) ?: "Leave alone"
    is AppLook.SavedPreset -> PresetStore.TITLES.getOrElse(slot) { "Preset" } + " preset"
}

fun suggestedLook(kind: AppKind): AppLook = AppLook.Mode(
    when (kind) {
        AppKind.VIDEO -> SceneMode.MOVIE.code
        AppKind.GAMES -> SceneMode.GAMING.code
        AppKind.MUSIC -> SoundMode.CLASSIC.code
    },
)

/** One row on the App looks screen. [key] is stable even when a service changes its package name. */
data class AppEntry(val key: String, val name: String, val kind: AppKind?, val installed: Boolean)

internal const val HOME_KEY = "home"

internal fun appKey(packageName: String, known: KnownApp?): String = known?.let { "app:${it.id}" } ?: "pkg:$packageName"

/** Home screen, then installed apps, then the rest of the known services. */
internal fun buildAppEntries(installed: List<Pair<String, String>>): List<AppEntry> {
    val here = installed.map { (packageName, label) ->
        val known = StreamingApps.find(packageName, label)
        AppEntry(appKey(packageName, known), known?.name ?: label, known?.kind, installed = true)
    }.distinctBy { it.key }.sortedWith(compareBy({ it.kind == null }, { it.name.lowercase() }))
    val present = here.map { it.key }.toSet()
    val others = StreamingApps.all.map { AppEntry("app:${it.id}", it.name, it.kind, installed = false) }.filter { it.key !in present }
    return listOf(AppEntry(HOME_KEY, "Home screen", null, installed = true)) + here + others
}

/**
 * Applies [look]. Lights the owner switched off stay off: only lights an earlier look turned off
 * ([offByLook]) are switched back on. Returns the new [offByLook], or null when a command failed.
 */
internal suspend fun applyAppLook(provider: SyncBoxProvider, look: AppLook, presets: List<Preset?>, offByLook: Boolean): Boolean? {
    fun ok() = provider.state.value.phase == ConnectionPhase.CONNECTED
    if (!ok()) return null
    val powered = provider.state.value.isPowered
    if (!powered && !offByLook) return false
    when (look) {
        AppLook.LightsOff -> {
            if (powered) provider.setPower(false)
            return if (ok()) true else null
        }
        is AppLook.SavedPreset -> {
            val preset = presets.getOrNull(look.slot) ?: return offByLook && !powered
            return if (applyLook(provider, preset)) false else null
        }
        is AppLook.Mode -> {
            if (!powered) provider.setPower(true)
            if (!ok()) return null
            val current = provider.state.value.let { it.sceneMode?.code ?: it.soundMode?.code }
            if (current != look.code) {
                SceneMode.entries.firstOrNull { it.code == look.code }?.let { provider.selectScene(it) }
                SoundMode.entries.firstOrNull { it.code == look.code }?.let { provider.selectSoundMode(it) }
            }
            return if (ok()) false else null
        }
    }
}

/** Decides when a foreground change is real: quick detours and repeat events do nothing. */
internal class ForegroundTracker {
    enum class Step { NOTHING, CANCEL, SCHEDULE }

    private var settled: String? = null
    private var pending: String? = null

    fun onApp(key: String): Step = when (key) {
        pending -> Step.NOTHING
        settled -> { pending = null; Step.CANCEL }
        else -> { pending = key; Step.SCHEDULE }
    }

    /** Called once the pending app has stayed in front long enough. */
    fun settle() {
        pending?.let { settled = it }
        pending = null
    }
}

/** Per-app looks, kept on this TV only. */
class AppLookStore(context: Context) {
    private val prefs = context.getSharedPreferences("ledsync_app_looks", Context.MODE_PRIVATE)

    fun get(key: String): AppLook? = AppLook.decode(prefs.getString(key, null))

    fun load(): Map<String, AppLook> = prefs.all.mapNotNull { (key, raw) ->
        AppLook.decode(raw as? String)?.let { key to it }
    }.toMap()

    fun set(key: String, look: AppLook?) {
        prefs.edit().apply { if (look == null) remove(key) else putString(key, look.encode()) }.apply()
    }

    /** True while the lights are off because a look turned them off, not the owner. */
    var offByLook: Boolean
        get() = prefs.getBoolean(OFF_BY_LOOK, false)
        set(value) = prefs.edit().putBoolean(OFF_BY_LOOK, value).apply()

    private companion object { const val OFF_BY_LOOK = "_off_by_look" }
}

/** Reads which TV apps are installed; visibility comes from the manifest's `queries` block. */
object InstalledApps {
    fun list(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != context.packageName }
            .distinctBy { it.first }
    }

    /** Stable key for a foreground package, or null for overlays, keyboards and system windows. */
    fun keyFor(context: Context, packageName: String): String? {
        if (packageName == context.packageName) return null
        val pm = context.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homePackage = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (packageName == homePackage) return HOME_KEY
        if (pm.getLeanbackLaunchIntentForPackage(packageName) == null) return null
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString() }.getOrNull()
        return appKey(packageName, StreamingApps.find(packageName, label))
    }

    fun isWatching(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val mine = ComponentName(context, AppWatchService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == mine }
    }

    fun openAccessibilitySettings(context: Context) {
        for (action in listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_SETTINGS)) {
            val opened = runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (opened) return
        }
    }
}
