package com.sifox.rapstudio

import android.Manifest
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.sifox.rapstudio.audio.AudioEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What the JVM tests cannot cover: Android's own audio streams, codecs and packaged native libraries. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    @get:Rule(order = 0) val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val vm get() = ViewModelProvider(rule.activity)[StudioViewModel::class.java]
    private fun str(id: Int) = rule.activity.getString(id)
    private fun until(what: String, ms: Long = 60_000, c: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!rule.runOnUiThread(c)) { assertTrue("timeout: $what, message ${rule.runOnUiThread<String?> { vm.message?.text?.let(::str) }}", System.currentTimeMillis() < end); Thread.sleep(50) }
    }

    @Test fun recordPlayExportAndImport() {
        rule.runOnUiThread { vm.settings.countIn = 0 }
        rule.onNode(hasText(str(R.string.new_project))).performClick()
        rule.onNode(hasText(str(R.string.create))).performClick()
        until("project") { vm.project != null }

        // microphone and speaker streams through Oboe
        rule.onNodeWithContentDescription(str(R.string.record)).performClick()
        until("microphone frames") { vm.recording && vm.recordedFrames > 3 * 48000 }
        rule.runOnUiThread { vm.stop() }
        val clip = rule.runOnUiThread<com.sifox.rapstudio.model.Clip> { vm.project!!.tracks[0].clips.single() }
        assertTrue("take of ${clip.len} frames", clip.len > 2 * 48000)
        rule.runOnUiThread { vm.seek(0); vm.play() }
        until("beat is heard") { vm.position > 48000 && vm.meters[1] > 0.02f }
        rule.runOnUiThread { vm.stop() }

        // MP3 out, then back in through Android's decoder
        rule.runOnUiThread { vm.export(AudioEngine.MP3, 192, ExportContent.FULL) }
        until("export") { vm.exported != null }
        val mp3 = File(app.cacheDir, "song.mp3"); rule.runOnUiThread { vm.exported!!.copyTo(mp3, true); vm.exported = null }
        val songEnd = rule.runOnUiThread<Long> { vm.project!!.endFrames } + 2 * 48000
        rule.runOnUiThread { vm.importAudio(Uri.fromFile(mp3)) }
        until("import") { vm.busy == null && vm.project!!.tracks.size == 2 }
        val imported = rule.runOnUiThread<Long> { vm.project!!.tracks[1].clips.single().len }
        assertEquals("imported length", songEnd.toDouble(), imported.toDouble(), 4800.0)

        // closing and reopening finds the project as it was
        val id = rule.runOnUiThread<String> { vm.project!!.id }
        rule.runOnUiThread { vm.closeProject() }
        until("saved") { vm.projects.any { it.project.id == id } }
        rule.runOnUiThread { vm.openProject(id) }
        until("reopened") { vm.project?.tracks?.size == 2 }
        rule.onNodeWithText(str(R.string.tab_fx)).performClick()
        rule.onNodeWithText("Vocal").assertIsDisplayed()
    }
}
