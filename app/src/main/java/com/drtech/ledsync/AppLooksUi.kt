package com.drtech.ledsync

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val COLUMNS = 4

@Composable
internal fun AppLooksSettings(presets: List<Preset?>, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AppLookStore(context) }
    var looks by remember { mutableStateOf(store.load()) }
    var editing by remember { mutableStateOf<AppEntry?>(null) }
    var lastEdited by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val apps by produceState(emptyList<AppEntry>()) {
        value = withContext(Dispatchers.IO) { buildAppEntries(InstalledApps.list(context)) }
    }
    val watching by produceState(InstalledApps.isWatching(context)) {
        while (true) {
            value = InstalledApps.isWatching(context)
            delay(1_000)
        }
    }
    val app = editing
    if (app != null) {
        BackHandler { editing = null }
        LookPicker(app, looks[app.key], presets, onBack = { editing = null }) { look ->
            store.set(app.key, look)
            looks = store.load()
            editing = null
        }
        return
    }
    val returnFocus = remember { FocusRequester() }
    LaunchedEffect(apps.isNotEmpty()) {
        // After the header has taken its initial focus, go back to the app just edited.
        if (lastEdited != null && apps.isNotEmpty()) {
            delay(250)
            runCatching { returnFocus.requestFocus() }
        }
    }
    SettingsSubpage("App looks", "Change the lights automatically when you open an app", onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!watching) {
                Notice("App looks are off. In Accessibility, turn on \"Dr.Technolust app looks\". It sees which app is open, never what is on screen.")
                ChoiceTile(
                    label = "Open Accessibility settings", caption = "NEEDED ONCE", selected = false, accent = Warm,
                    modifier = Modifier.fillMaxWidth().height(84.dp),
                    onClick = { InstalledApps.openAccessibilitySettings(context) },
                )
            }
            ChoiceTile(
                label = "Use suggested looks",
                caption = "VIDEO: MOVIE · GAMES: GAMING · MUSIC: CLASSIC · KEEPS YOUR CHOICES",
                selected = false, accent = Mint,
                modifier = Modifier.fillMaxWidth().height(84.dp),
                onClick = {
                    apps.forEach { entry -> if (entry.kind != null && entry.key !in looks) store.set(entry.key, suggestedLook(entry.kind)) }
                    looks = store.load()
                },
            )
            @Composable
            fun group(title: String, entries: List<AppEntry>) {
                if (entries.isEmpty()) return
                GroupLabel(title)
                TileGrid(entries) { entry, modifier ->
                    val look = looks[entry.key]
                    ChoiceTile(
                        label = entry.name, caption = look.label().uppercase(), selected = look != null, accent = Cyan,
                        modifier = if (entry.key == lastEdited) modifier.focusRequester(returnFocus) else modifier,
                        onClick = { lastEdited = entry.key; editing = entry },
                    )
                }
            }
            group("ON THIS TV", apps.filter { it.installed })
            group("OTHER SERVICES · USED IF YOU INSTALL THEM", apps.filterNot { it.installed })
        }
    }
}

@Composable
private fun LookPicker(app: AppEntry, current: AppLook?, presets: List<Preset?>, onBack: () -> Unit, onPick: (AppLook?) -> Unit) {
    val scroll = rememberScrollState()
    SettingsSubpage(app.name, "Choose what the lights do when this opens", onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            @Composable
            fun looks(title: String, options: List<AppLook?>) {
                GroupLabel(title)
                TileGrid(options) { look, modifier ->
                    val saved = look !is AppLook.SavedPreset || presets.getOrNull(look.slot) != null
                    ChoiceTile(
                        label = if (look is AppLook.SavedPreset) PresetStore.TITLES[look.slot] else look.label(),
                        caption = if (saved) null else "EMPTY · SAVE IT IN PRESETS",
                        selected = look == current, accent = Cyan, enabled = saved,
                        modifier = modifier, onClick = { onPick(look) },
                    )
                }
            }
            looks("BASIC", listOf(null, AppLook.LightsOff))
            looks("FOLLOW THE PICTURE", SceneMode.entries.filter { it.group == SceneGroup.SYNC }.map { AppLook.Mode(it.code) })
            looks("YOUR PRESETS", List(PresetStore.SLOTS) { AppLook.SavedPreset(it) })
            looks("FOLLOW THE SOUND", SoundMode.entries.map { AppLook.Mode(it.code) })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun <T> TileGrid(items: List<T>, tile: @Composable (T, Modifier) -> Unit) {
    items.chunked(COLUMNS).forEach { row ->
        Row(modifier = Modifier.fillMaxWidth().height(92.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            row.forEach { tile(it, Modifier.weight(1f).fillMaxHeight()) }
            repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun RemoteCommandsSettings(onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(RemoteCommandSettings.enabled(context)) }
    SettingsSubpage("Remote buttons", "Control the lights from Button Mapper, Tasker or adb", onBack) {
        ChoiceTile(
            label = if (enabled) "Outside commands allowed" else "Outside commands blocked",
            caption = "ANY APP ON THIS TV CAN SEND THEM WHEN ALLOWED",
            selected = enabled, accent = Mint,
            modifier = Modifier.fillMaxWidth().height(96.dp),
            onClick = {
                enabled = !enabled
                RemoteCommandSettings.setEnabled(context, enabled)
            },
        )
        InfoCard(
            "How to send one",
            "Broadcast an intent to package com.drtech.ledsync, class com.drtech.ledsync.RemoteCommandReceiver, with action ${RemoteCommand.PREFIX}NAME, using a name below.",
        )
        RemoteCommand.entries.chunked(5).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { command ->
                    Column(modifier = Modifier.weight(1f)) { InfoCard(command.name, command.label) }
                }
                repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
