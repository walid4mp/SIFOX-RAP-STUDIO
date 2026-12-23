package com.sifox.rapstudio

import com.sifox.rapstudio.audio.*
import com.sifox.rapstudio.library.LoopPart
import com.sifox.rapstudio.library.STYLES
import com.sifox.rapstudio.model.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Kotlin side against the real C++ engine. */
class EngineTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun parameterTablesMatchTheEngine() {
        for (master in listOf(false, true)) {
            val names = if (master) MP.entries.map { it.name } else TP.entries.map { it.name }
            val r = if (master) MP.entries.flatMap { listOf(it.min, it.max, it.def) } else TP.entries.flatMap { listOf(it.min, it.max, it.def) }
            assertEquals(names, Native.paramNames(master).toList()); assertEquals(r, Native.paramRanges(master).toList())
        }
        assertEquals(ScaleId.entries.map { it.name }, Native.scaleNames().toList())
    }

    @Test fun everyBeatPlaysWithoutClippingAndStaysInRange() {
        val store = ProjectStore(tmp.root); assertEquals(6, STYLES.size)
        for (s in STYLES) for ((i, b) in s.beats.withIndex()) {
            for (key in 0..11) { val p = b.pattern(key); assertTrue(b.name, p.bass.all { it.note in 24..55 } && p.lead.all { it.note in 48..87 }) }
            val p = Project("x", "x", bpm = s.bpm, swing = s.swing, patterns = listOf(b.pattern(9)), kit = s.kit, bassInst = s.bassInst, leadInst = s.leadInst)
            val r = AudioEngine(store, false).use { it.render(p.with(MP.M_CEIL, 0f), p.endFrames, 0, null, 0, 0) }!!
            println("%-16s %-18s %.1f LUFS peak %.2f low/mid %.1f dB".format(s.name, b.name, r[0], r[1], 10 * kotlin.math.log10(r[2] / r[3])))
            assertTrue("${b.name} level ${r[0]}", r[0] in -24f..-11f)
        }
        val out = File(tmp.root, "l.wav").path
        val n = AudioEngine.renderLoop(store, STYLES[0], 0, LoopPart.BASS, 9, 100f, out)
        assertEquals(n, Native.fileInfo(out)!![0]); assertEquals(230400L, n)
    }

    private fun voice(f: File, seconds: Int, noise: Float) {
        val r = Random(1); val b = ByteBuffer.allocate(seconds * SR * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until seconds * SR) { val on = (i / 24000) % 2 == 1; var x = 0.0; if (on) for (h in 1..12) x += sin(2 * PI * 140 * h * i / SR) / h * .12; b.putFloat((x + (r.nextFloat() - .5f) * noise).toFloat()) }
        val raw = File(tmp.root, "raw"); raw.writeBytes(b.array()); assertTrue(Native.convertPcm(raw.path, SR, 1, true, f.path))
    }

    @Test fun vocalEnginesReactToTheMeasuredRecording() {
        val clean = File(tmp.root, "c.wav"); val noisy = File(tmp.root, "n.wav"); voice(clean, 4, 0.00005f); voice(noisy, 4, 0.05f)
        fun st(f: File) = VocalStats.from(Native.analyseVocal(f.path, 0, 4L * SR)!!)
        val a = st(clean); val b = st(noisy); assertEquals(140f, a.medianHz, 2f); assertTrue(a.snr > b.snr + 25)
        val t = Track(1, "v")
        assertFalse(VocalEngine.VOCAL.apply(t, a).isOn(TP.NR_ON)); assertTrue(VocalEngine.VOCAL.apply(t, b).isOn(TP.NR_ON))
        assertTrue(VocalEngine.CLEAN.apply(t, b)[TP.NR_AMT] > VocalEngine.CLEAN.apply(t, a)[TP.NR_AMT])
        val rap = VocalEngine.RAP.apply(t, b); assertTrue(rap.isOn(TP.DB_ON) && rap[TP.CP_RATIO] > VocalEngine.VOCAL.apply(t, b)[TP.CP_RATIO])
    }

    @Test fun masteringReachesItsLoudnessTargetBelowTheCeiling() {
        val s = STYLES[3]; val p = Project("m", "m", bpm = s.bpm, patterns = listOf(s.beats[0].pattern(9)), arrangement = listOf(0, 0), kit = s.kit, bassInst = s.bassInst, leadInst = s.leadInst)
        AudioEngine(ProjectStore(tmp.root), false).use { e ->
            for (target in listOf(-14f, -9f)) {
                val r = MasteringEngine.run(p, target) { q -> e.render(q, q.endFrames, 0, null, 0, 0) }!!
                println("master ${r.before} -> ${r.after} LUFS (target $target) peak ${r.peakDb}")
                assertEquals(target, r.after, 0.8f); assertTrue(r.peakDb <= -0.99f)
            }
        }
    }

    @Test fun exportsAreValidFilesOfTheRightLength() {
        val s = STYLES[0]; val p = Project("e", "أغنية", bpm = 120f, patterns = listOf(s.beats[0].pattern(0)))
        for ((fmt, bits) in listOf(AudioEngine.WAV16 to 16, AudioEngine.WAV24 to 24, AudioEngine.WAV32F to 32)) {
            val f = File(tmp.root, "$bits.wav"); AudioEngine(ProjectStore(tmp.root), false).use { assertNotNull(it.render(p, p.endFrames, SR.toLong(), f.path, fmt, 0)) }
            assertEquals(p.endFrames + SR, Native.fileInfo(f.path)!![0]); assertEquals(44 + (p.endFrames + SR) * 2 * bits / 8, f.length())
        }
        val m = File(tmp.root, "a.mp3"); AudioEngine(ProjectStore(tmp.root), false).use { assertNotNull(it.render(p, p.endFrames, 0, m.path, AudioEngine.MP3, 192)) }
        assertEquals(p.endFrames / 48000.0 * 24000, m.length().toDouble(), 4000.0); assertEquals("ID3", String(m.readBytes(), 0, 3))
    }

    // ---- project store
    @Test fun interruptedTakeIsRecoveredAndOrphansAreRemoved() {
        val store = ProjectStore(tmp.root); var p = Edits.addTrack(Project("p1", "p"), "v")
        val rec = store.audioFile("p1", "rec.wav"); voice(rec, 2, 0.01f)
        RandomAccessFile(rec, "rw").use { it.seek(40); it.writeInt(0) }                     // the app died before the header was finalised
        store.audioFile("p1", "old.wav").writeText("x"); store.save(p.copy(pending = PendingTake("rec.wav", p.tracks[0].id, 9600, 480)))
        p = store.open("p1")!!
        assertEquals(1, p.tracks[0].clips.size); p.tracks[0].clips[0].let { assertEquals(9600L, it.start); assertEquals(480L, it.offset); assertEquals(96000L - 480, it.len) }
        assertFalse(store.audioFile("p1", "old.wav").exists()); assertNull(store.load("p1")!!.pending)
    }
    @Test fun damagedProjectFallsBackToTheBackup() {
        val store = ProjectStore(tmp.root); store.save(Project("p", "one")); store.save(Project("p", "two")); File(store.dir("p"), "project.json").writeText("{broken")
        assertEquals("one", store.load("p")!!.name)
        val d = store.duplicate("p", "copy")!!; assertEquals(2, store.list().size); store.delete(d.id); assertEquals(1, store.list().size)
    }
}

class EditsTest {
    private val base = Edits.addClip(Edits.addTrack(Project("p", "p", bpm = 120f), "t"), 1, "a.wav", 48000, 96000, 1000)
    private val c = base.tracks[0].clips[0]
    @Test fun splitKeepsAudioContinuous() { val (a, b) = Edits.split(base, c.id, 72000).tracks[0].clips
        assertEquals(24000L, a.len); assertEquals(a.end, b.start); assertEquals(a.offset + a.len, b.offset); assertEquals(c.end, b.end); assertNotEquals(a.id, b.id); assertSame(base, Edits.split(base, c.id, 48000)) }
    @Test fun trimsStayInsideTheFile() {
        assertEquals(47000L, Edits.trimStart(base, c.id, 0).clip(c.id)!!.start); assertEquals(0L, Edits.trimStart(base, c.id, 0).clip(c.id)!!.offset)
        assertEquals(c.end, Edits.trimStart(base, c.id, 60000).clip(c.id)!!.end); assertEquals(99000L, Edits.trimEnd(base, c.id, 999999, 100000).clip(c.id)!!.len) }
    @Test fun newTakeReplacesWhatItCovers() { val q = Edits.clearRange(base, 1, 72000, 96000).tracks[0].clips
        assertEquals(listOf(48000L to 72000L, 96000L to 144000L), q.map { it.start to it.end }); assertEquals(1000L + 48000, q[1].offset); assertTrue(Edits.clearRange(base, 1, 0, 200000).tracks[0].clips.isEmpty()) }
    @Test fun tempoChangeKeepsTheBeatPosition() { val q = Edits.setBpm(base, 60f); assertEquals(c.start / base.framesPerBeat, q.tracks[0].clips[0].start / q.framesPerBeat, 1e-6) }
    @Test fun patternLength() { val p = base.copy(patternBars = 1, patterns = listOf(Pattern(listOf(Hit(3, 0)), listOf(Note(24, 24, 40))))); val g = Edits.setPatternBars(p, 2)
        assertEquals(listOf(3, 19), g.patterns[0].hits.map { it.step }); assertEquals(listOf(24, 24 * 17), g.patterns[0].bass.map { it.tick }); assertEquals(p.patterns, Edits.setPatternBars(g, 1).patterns) }
    @Test fun moveBetweenTracksAndSnap() { val p = Edits.addTrack(base, "u"); val u = p.tracks[1].id; val q = Edits.move(p, c.id, 5, u); assertTrue(q.tracks[0].clips.isEmpty()); assertEquals(5L, q.tracks[1].clips[0].start); assertEquals(24000L, Edits.snap(p, 23000)) }
    @Test fun exportArrangementIsFinite() { val p = base.copy(patterns = listOf(Pattern(listOf(Hit(0, 0)))), arrangement = listOf(0, -1)); assertEquals(192000L, p.slotFrames.toLong()); assertEquals(listOf(0, -1, 0), p.finiteArrangement(500000)); assertEquals(emptyList<Int>(), base.finiteArrangement(1000)) }
}
