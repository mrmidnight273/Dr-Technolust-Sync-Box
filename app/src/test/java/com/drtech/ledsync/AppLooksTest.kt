package com.drtech.ledsync

import com.drtech.tuya.DiscoveredDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AppLooksTest {
    /** Records what was sent; [failOn] simulates a lost connection. */
    private class FakeBox(start: ControllerState, private val failOn: String? = null) : SyncBoxProvider by UnconfiguredProvider() {
        val sent = mutableListOf<String>()
        override val state = MutableStateFlow(start.copy(phase = ConnectionPhase.CONNECTED))
        private fun send(name: String, change: ControllerState.() -> ControllerState) {
            sent += name
            state.value = if (name == failOn) state.value.copy(phase = ConnectionPhase.ERROR) else state.value.change()
        }
        override suspend fun setPower(enabled: Boolean) = send("power=$enabled") { copy(isPowered = enabled) }
        override suspend fun setBrightness(percent: Int) = send("brightness=$percent") { copy(brightnessPercent = percent) }
        override suspend fun setColorCalibration(calibration: ColorCalibration) = send("calibration") { copy(colorCalibration = calibration) }
        override suspend fun selectScene(mode: SceneMode) = send("scene=$mode") { copy(sceneMode = mode, soundMode = null) }
        override suspend fun selectSoundMode(mode: SoundMode) = send("sound=$mode") { copy(soundMode = mode, sceneMode = null) }
    }

    private val movie = AppLook.Mode(SceneMode.MOVIE.code)
    private val noPresets = List<Preset?>(PresetStore.SLOTS) { null }

    @Test fun looksRoundTripAndRejectCorruption() {
        for (look in listOf(movie, AppLook.SavedPreset(3), AppLook.LightsOff)) assertEquals(look, AppLook.decode(look.encode()))
        for (raw in listOf(null, "", "mode:", "mode:255", "preset:4", "preset:-1", "hdmi:1")) assertNull(AppLook.decode(raw))
    }

    @Test fun knownAppsAreUniqueAndFoundByPackageOrName() {
        val apps = StreamingApps.all
        assertEquals(apps.size, apps.map { it.id }.toSet().size)
        val packages = apps.flatMap { it.packages }
        assertEquals(packages.size, packages.toSet().size)
        val names = apps.flatMap { (it.aliases + it.name) }.map { it.lowercase() }
        assertEquals(names.size, names.toSet().size)
        assertEquals("netflix", StreamingApps.find("com.netflix.ninja", null)?.id)
        assertEquals("disney", StreamingApps.find("some.regional.build", " disney+ ")?.id)
        assertNull(StreamingApps.find("com.example", "Something Else"))
    }

    @Test fun installedAppsComeFirstAndAreNotRepeated() {
        val entries = buildAppEntries(listOf("com.example.tv" to "My App", "com.netflix.ninja" to "Netflix"))
        assertEquals(listOf(HOME_KEY, "app:netflix", "pkg:com.example.tv"), entries.filter { it.installed }.map { it.key })
        assertEquals(1, entries.count { it.key == "app:netflix" })
        assertEquals(StreamingApps.all.size + 2, entries.size)
    }

    @Test fun lookNeverTurnsOnLightsTheOwnerSwitchedOff() = runBlocking {
        val box = FakeBox(ControllerState(isPowered = false))
        assertEquals(false, applyAppLook(box, movie, noPresets, offByLook = false))
        assertTrue(box.sent.isEmpty())
    }

    @Test fun lightsOffLookIsUndoneByTheNextLook() = runBlocking {
        val box = FakeBox(ControllerState(isPowered = true))
        assertEquals(true, applyAppLook(box, AppLook.LightsOff, noPresets, offByLook = false))
        assertEquals(false, applyAppLook(box, movie, noPresets, offByLook = true))
        assertEquals(listOf("power=false", "power=true", "scene=MOVIE"), box.sent)
    }

    @Test fun activeModeIsNotSentAgainAndFailuresAreReported() = runBlocking {
        val same = FakeBox(ControllerState(sceneMode = SceneMode.MOVIE))
        assertEquals(false, applyAppLook(same, movie, noPresets, false))
        assertTrue(same.sent.isEmpty())
        assertNull(applyAppLook(FakeBox(ControllerState(), failOn = "scene=MOVIE"), movie, noPresets, false))
    }

    @Test fun emptyPresetChangesNothing() = runBlocking {
        val box = FakeBox(ControllerState())
        assertEquals(false, applyAppLook(box, AppLook.SavedPreset(0), noPresets, false))
        assertTrue(box.sent.isEmpty())
    }

    @Test fun presetsCarryCalibrationAndOldOnesLeaveItAlone() = runBlocking {
        val trim = ColorCalibration(-10, 0, 4, 10)
        val preset = Preset.capture(ControllerState(colorCalibration = trim, sceneMode = SceneMode.MOVIE))
        assertEquals(preset, Preset.decode(preset.encode()))
        val box = FakeBox(ControllerState())
        assertTrue(applyLook(box, preset))
        assertEquals(trim, box.state.value.colorCalibration)

        val old = Preset.decode("46,0,0,1,100,128,200,100,100")!!
        assertNull(old.calibration)
        assertTrue(applyLook(box, old))
        assertEquals(trim, box.state.value.colorCalibration)
        assertNull(Preset.decode("46,0,0,1,100,128,200,100,100,1,2,3"))
    }

    @Test fun quickDetoursDoNotRetrigger() {
        val t = ForegroundTracker()
        assertEquals(ForegroundTracker.Step.SCHEDULE, t.onApp("netflix"))
        assertEquals(ForegroundTracker.Step.NOTHING, t.onApp("netflix"))
        t.settle()
        assertEquals(ForegroundTracker.Step.SCHEDULE, t.onApp("home"))
        assertEquals(ForegroundTracker.Step.CANCEL, t.onApp("netflix"))
        assertEquals(ForegroundTracker.Step.SCHEDULE, t.onApp("home"))
        t.settle()
        assertEquals(ForegroundTracker.Step.SCHEDULE, t.onApp("netflix"))
    }

    @Test fun remoteCommandsActOnCurrentState() = runBlocking {
        val box = FakeBox(ControllerState(brightnessPercent = 95, sceneMode = SceneMode.GAMING))
        assertTrue(runRemoteCommand(box, RemoteCommand.BRIGHTER, noPresets))
        assertTrue(runRemoteCommand(box, RemoteCommand.NEXT_MODE, noPresets))
        assertTrue(runRemoteCommand(box, RemoteCommand.POWER_TOGGLE, noPresets))
        assertTrue(runRemoteCommand(box, RemoteCommand.DIMMER, noPresets))
        assertFalse(runRemoteCommand(box, RemoteCommand.PRESET_1, noPresets))
        assertEquals(listOf("brightness=100", "scene=MOVIE", "power=false"), box.sent)
    }

    @Test fun onlyExactCommandActionsAreAccepted() {
        for (command in RemoteCommand.entries) assertEquals(command, RemoteCommand.fromAction(command.action))
        for (action in listOf(null, "", "POWER_ON", "com.drtech.ledsync.command.HDMI_2")) assertNull(RemoteCommand.fromAction(action))
    }

    @Test fun movedBoxIsMatchedByIdOnLocalAddressesOnly() {
        fun heard(ip: String, id: String = "mybox") = listOf(DiscoveredDevice("192.168.1.9", "other", null, null), DiscoveredDevice(ip, id, null, null))
        assertEquals("192.168.1.77", movedAddress("mybox", "192.168.1.50", heard("192.168.1.77")))
        assertNull(movedAddress("mybox", "192.168.1.50", heard("192.168.1.50")))
        assertNull(movedAddress("mybox", "192.168.1.50", heard("8.8.8.8")))
        assertNull(movedAddress("mybox", "192.168.1.50", heard("192.168.1.77", "stranger")))
    }
}
