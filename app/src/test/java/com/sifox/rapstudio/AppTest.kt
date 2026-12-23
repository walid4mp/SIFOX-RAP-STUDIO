package com.sifox.rapstudio

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.sifox.rapstudio.audio.*
import com.sifox.rapstudio.model.Edits
import com.sifox.rapstudio.ui.SifoxTheme
import com.sifox.rapstudio.ui.Tab
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Drives the real screens, the real view model and the real engine (host build with a simulated microphone). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var vm: StudioViewModel
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() { shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO); vm = StudioViewModel(app); vm.onForeground() }
    @After fun tearDown() { rule.runOnIdle { vm.onBackground() } }

    private fun show(lang: String, tab: Tab = Tab.TRACKS) { vm.settings.language = lang; vm.settings.countIn = 0; rule.mainClock.autoAdvance = true
        rule.setContent { val base = LocalContext.current; val loc = vm.settings.localized(base)
            CompositionLocalProvider(LocalContext provides object : android.content.ContextWrapper(base) { override fun getResources() = loc.resources },
                androidx.compose.ui.platform.LocalConfiguration provides loc.resources.configuration, androidx.compose.ui.platform.LocalResources provides loc.resources,
                LocalLayoutDirection provides if (lang == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr) { SifoxTheme { App(vm, tab) {} } } } }
    private fun until(what: String, ms: Long = 8000, c: () -> Boolean) { val end = System.currentTimeMillis() + ms
        while (true) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(40)); rule.waitForIdle(); if (c()) return; if (System.currentTimeMillis() > end) fail("timeout: $what; message=${vm.message?.text?.let(app::getString)}"); Thread.sleep(15) } }
    private fun shot(name: String) { rule.waitForIdle(); val d = File("build/screens").apply { mkdirs() }; val v = rule.activity.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }; File(d, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun tab(n: String) = rule.onAllNodes(hasText(n) and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab)).onFirst().performClick()
    private fun project(style: Int = 0) { rule.runOnUiThread { vm.createProject("ليل القصبة", style, "صوت 1") }; until("project") { vm.project != null } }
    private fun take(ms: Long = 1500) { rule.runOnUiThread { vm.record() }; assertTrue(vm.recording); until("recording") { vm.recordedFrames > ms * 48 }; rule.runOnUiThread { vm.stop() }; until("take") { vm.project!!.tracks.any { it.clips.isNotEmpty() } } }

    @Test fun recordEditProcessAndExport() {
        show("ar"); project(); take()
        val c = vm.project!!.tracks[0].clips.single(); assertTrue(c.len > 1200 * 48); assertEquals(c.id, vm.selectedClip)
        val before = vm.project
        rule.runOnUiThread { vm.seek(c.start + c.len / 2); vm.splitClip() }; assertEquals(2, vm.project!!.tracks[0].clips.size)
        rule.runOnUiThread { vm.undo() }; assertEquals(before!!.tracks, vm.project!!.tracks); rule.runOnUiThread { vm.redo() }
        rule.runOnUiThread { vm.mergeTrack() }; until("merge") { vm.busy == null && vm.project!!.tracks[0].clips.size == 1 }; assertEquals(c.len, vm.project!!.tracks[0].clips[0].len)
        // the simulated singer holds A3 (220 Hz): move it up two semitones and check the new audio
        rule.runOnUiThread { vm.openPitch() }; until("pitch") { vm.pitch != null }; assertEquals(57f, vm.pitch!!.notes[0].midi, 0.1f); shot("ar_pitch")
        rule.runOnUiThread { vm.setPitchNote(0, 2f); vm.applyPitch() }; until("pitch applied") { vm.pitch == null && vm.busy == null }
        val e = vm.project!!.tracks[0].clips[0]; val a = Native.analysePitch(vm.store.audioFile(vm.project!!.id, e.file).path, 0, e.len)!!; val n = a[0].toInt(); assertEquals(59f, a[1 + n / 2], 0.1f)
        rule.runOnUiThread { vm.runEngine(VocalEngine.VOCAL) }; until("engine") { vm.busy == null && vm.project!!.tracks[0].isOn(TP.CP_ON) }
        rule.runOnUiThread { vm.runMastering(-14f) }; until("master", 60000) { vm.busy == null && vm.project!![MP.M_COMP_ON] > 0 }
        for (f in listOf(AudioEngine.MP3, AudioEngine.WAV24)) for (k in ExportContent.entries) { rule.runOnUiThread { vm.exported = null; vm.export(f, 320, k) }; until("export", 60000) { vm.exported != null }; assertTrue("$k ${vm.exported} ${vm.exported!!.length()}", vm.exported!!.length() > 50000) }
        // everything is on disk
        rule.runOnUiThread { vm.exported = null; vm.closeProject() }; until("saved") { vm.projects.isNotEmpty() }
        val id = vm.projects[0].project.id; rule.runOnUiThread { vm.openProject(id) }; until("reopened") { vm.project != null }; assertEquals(e.file, vm.project!!.tracks[0].clips[0].file); assertTrue(vm.project!!.tracks[0].isOn(TP.CP_ON))
    }

    @Test fun transportLibraryAndClipTools() {
        show("fr"); project(1)
        rule.runOnUiThread { vm.play() }; until("moving") { vm.position > 24000 }; assertTrue(vm.playing); until("sound") { vm.meters[1] > 0.02f }; rule.runOnUiThread { vm.stop() }
        rule.runOnUiThread { vm.applyBeat(2, 0) }; assertEquals(98f, vm.project!!.bpm, 0f)
        rule.runOnUiThread { vm.applyLoop(4, 1, com.sifox.rapstudio.library.LoopPart.DRUMS) }; assertEquals(4, vm.project!!.kit)
        rule.runOnUiThread { vm.addLoopAsAudio(0, 0, null, "Loop") }; until("loop") { vm.busy == null && vm.project!!.tracks.size == 2 }
        var got = 0f; rule.runOnUiThread { vm.detectBpm { got = it } }; until("bpm") { vm.busy == null && got > 0 }; assertTrue("$got", listOf(1f, 2f, .5f).any { kotlin.math.abs(got * it - 98f) < 1f })
        val len = vm.project!!.clip(vm.selectedClip!!)!!.len; rule.runOnUiThread { vm.stretchClip(49f) }; until("stretch") { vm.busy == null && vm.project!!.clip(vm.selectedClip!!)!!.len != len }; assertEquals(len / 2.0, vm.project!!.clip(vm.selectedClip!!)!!.len.toDouble(), 2.0)
        rule.runOnUiThread { val id = vm.selectedClip!!; vm.edit { Edits.move(it, id, 1500) }; vm.alignClip() }; until("align") { vm.busy == null }; vm.project!!.clip(vm.selectedClip!!)!!.let { assertTrue("start ${it.start} len ${it.len}", it.start < 720) }
        rule.runOnUiThread { vm.assignSample(0, 1, 3) }; until("pad") { vm.busy == null && vm.project!!.pads[3].file != null }
        rule.runOnUiThread { vm.addSampleAsAudio(0, 0, "Kick") }; until("sample") { vm.busy == null && vm.project!!.tracks.size == 3 }
        rule.runOnUiThread { vm.previewLoop(5, 2, null) }; until("preview") { vm.busy == null && vm.meters[1] > 0.02f }
        rule.runOnUiThread { vm.toggleLoop(); vm.setMonitoring(true) }; assertTrue(vm.monitor); until("mic") { vm.meters[0] > 0.1f }
        var ms = -5; rule.runOnUiThread { vm.calibrate { ms = it } }; until("calibration ends") { vm.busy == null }; assertEquals(-5, ms)   // the simulated mic never hears the clicks
    }

    @Test fun buttonsOnScreenDoWhatTheySay() {
        show("fr"); project()
        rule.onNodeWithContentDescription("Enregistrer une prise").performClick(); assertTrue(vm.recording); until("rec") { vm.recordedFrames > 40000 }
        rule.onNodeWithContentDescription("Terminer la prise").performClick(); assertFalse(vm.recording); assertEquals(1, vm.project!!.tracks[0].clips.size)
        rule.onNodeWithText("Dupliquer").performClick(); assertEquals(2, vm.project!!.tracks[0].clips.size)
        rule.onNodeWithContentDescription("Annuler l’action").performClick(); assertEquals(1, vm.project!!.tracks[0].clips.size)
        rule.onAllNodesWithContentDescription("Muet")[0].performClick(); assertTrue(vm.project!!.tracks[0].mute)
        // drag the clip a bar to the right on the timeline
        val s0 = vm.project!!.tracks[0].clips[0].start; rule.onNodeWithContentDescription("Clips de صوت 1").performTouchInput { swipe(androidx.compose.ui.geometry.Offset(28f, height / 2f), androidx.compose.ui.geometry.Offset(200f, height / 2f), 300) }
        assertTrue("start ${vm.project!!.tracks[0].clips[0].start}", vm.project!!.tracks[0].clips[0].start > s0 + 20000)
        tab("Drums"); val hits = vm.project!!.patterns[0].hits
        rule.onNodeWithContentDescription("Grille de batterie").performTouchInput { click(androidx.compose.ui.geometry.Offset(28 * 2 * 1.5f, 20f)) }
        assertEquals(1, vm.project!!.patterns[0].hits.let { n -> (n - hits.toSet()).size + (hits - n.toSet()).size })
        tab("Piano"); val b = vm.project!!.patterns[0].bass.size
        rule.onNodeWithContentDescription("Piano roll").performTouchInput { click(androidx.compose.ui.geometry.Offset(30 * 2 * 5.5f, height - 24 * 2 * 4.5f)) }
        assertEquals(1, kotlin.math.abs(vm.project!!.patterns[0].bass.size - b))
        tab("Effets"); rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Auto-Tune")); rule.onNodeWithContentDescription("Auto-Tune").performClick(); assertTrue(vm.project!!.tracks[0].isOn(TP.AT_ON))
        for ((n, p) in listOf("Noise Reduction" to TP.NR_ON, "Pitch Shift" to TP.PS_ON, "De-Esser" to TP.DS_ON, "Equalizer" to TP.EQ_ON, "Compressor" to TP.CP_ON, "Vocal Enhancer" to TP.EN_ON, "Distortion" to TP.DT_ON, "Vocal Doubler" to TP.DB_ON, "Harmony" to TP.HM_ON, "Chorus" to TP.CH_ON, "Flanger" to TP.FL_ON, "Delay" to TP.DL_ON, "Echo" to TP.EC_ON, "Reverb" to TP.RV_ON)) {
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription(n)); rule.onNodeWithContentDescription(n).performClick(); assertTrue(n, vm.project!!.tracks[0].isOn(p)) }
        tab("Mix"); tab("Sons"); rule.onAllNodesWithText("Utiliser en A")[1].performClick(); rule.onNodeWithText("Remplacer").performClick()
        assertEquals(com.sifox.rapstudio.library.STYLES[0].beats[1].pattern(vm.project!!.key), vm.project!!.patterns[0])
    }

    @Test fun screensArabic() = screens("ar")
    @Test fun screensFrench() = screens("fr")
    private fun screens(lang: String) {
        show(lang); rule.waitForIdle(); project(0); rule.runOnUiThread { vm.closeProject() }; until("list") { vm.projects.isNotEmpty() }; shot("${lang}_home")
        rule.runOnUiThread { vm.openProject(vm.projects[0].project.id) }; until("open") { vm.project != null }; take(2500); until("peaks") { vm.peaks.isNotEmpty() }
        rule.runOnUiThread { vm.setTrackParam(vm.selectedTrack, TP.AT_ON, 1f) }; shot("${lang}_tracks")
        val names = if (lang == "ar") listOf("الإيقاع", "البيانو", "المؤثرات", "المكساج", "المكتبة") else listOf("Drums", "Piano", "Effets", "Mix", "Sons")
        for ((i, n) in names.withIndex()) { tab(n); shot("${lang}_${listOf("drums", "piano", "fx", "mix", "library")[i]}") }
        rule.onNodeWithContentDescription(if (lang == "ar") "الإعدادات" else "Réglages").performClick(); shot("${lang}_settings")
    }
}
