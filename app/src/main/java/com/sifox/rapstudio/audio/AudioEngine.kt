package com.sifox.rapstudio.audio

import com.sifox.rapstudio.library.LoopPart
import com.sifox.rapstudio.library.Style
import com.sifox.rapstudio.model.Clip
import com.sifox.rapstudio.model.Project
import com.sifox.rapstudio.model.ProjectStore
import kotlin.math.pow

/** Pushes [Project] state into a native engine instance and runs offline renders. */
class AudioEngine(private val store: ProjectStore, realtime: Boolean) : AutoCloseable {
    val h = Native.create(realtime)
    private var last: Project? = null

    /** Sends only what differs from the previously pushed project. */
    fun push(p: Project, arrangement: List<Int> = p.arrangement, loop: Boolean = p.loopArrangement) {
        val old = last?.takeIf { it.id == p.id }
        val before = old?.tracks?.associateBy { it.id } ?: emptyMap()
        for (t in p.tracks) { val o = before[t.id]; if (o?.params !== t.params) for (q in TP.entries) if (o == null || o[q] != t[q]) Native.setTrackParam(h, t.id, q.ordinal, t[q]) }
        for (q in MP.entries) if (old == null || old[q] != p[q]) Native.setMasterParam(h, q.ordinal, p[q])
        if (old == null || structure(old) != structure(p)) {
            Native.songBegin(h, p.bpm, p.swing, p.patternBars, p.bassInst, p.leadInst, loop)
            Native.songChannels(h, FloatArray(3) { db(p.channels[it].gainDb) }, bits(p) { it.mute }, bits(p) { it.solo })
            p.pads.forEachIndexed { i, d -> Native.songPad(h, i, p.kit, d.file?.let { store.audioFile(p.id, it).path }, d.gain, d.semis, d.pan) }
            for (x in p.patterns) Native.songPattern(h, x.hits.flatMap { listOf(it.step, it.pad, it.vel, it.rolls) }.toIntArray(),
                x.bass.flatMap { listOf(it.tick, it.len, it.note, it.vel) }.toIntArray(), x.lead.flatMap { listOf(it.tick, it.len, it.note, it.vel) }.toIntArray())
            Native.songArrangement(h, arrangement.toIntArray())
            for (t in p.tracks) Native.songTrack(h, t.id, t.mute, t.solo, paths(p, t.clips), geometry(t.clips), gains(t.clips))
            Native.songCommit(h)
        }
        for (id in before.keys - p.tracks.map { it.id }.toSet()) Native.removeTrack(h, id)
        last = p
    }

    /** Offline render on this (non-realtime) instance; [path] null only measures. */
    fun render(p: Project, end: Long, tail: Long, path: String?, format: Int, kbps: Int): FloatArray? {
        push(p, p.finiteArrangement(end), false)
        return Native.renderMix(h, 0, end + tail, path, format, kbps, p.name, "SIFOX RAP STUDIO")
    }

    fun paths(p: Project, c: List<Clip>) = Array(c.size) { store.audioFile(p.id, c[it].file).path }
    override fun close() = Native.destroy(h)

    companion object {
        const val WAV16 = 0; const val WAV24 = 1; const val WAV32F = 2; const val MP3 = 3
        fun db(x: Float) = if (x <= -59.5f) 0f else 10f.pow(x / 20f)
        fun geometry(c: List<Clip>) = LongArray(c.size * 5) { i -> val k = c[i / 5]; when (i % 5) { 0 -> k.start; 1 -> k.offset; 2 -> k.len; 3 -> k.fadeIn; else -> k.fadeOut } }
        fun gains(c: List<Clip>) = FloatArray(c.size) { c[it].gain }
        private fun bits(p: Project, f: (com.sifox.rapstudio.model.Channel) -> Boolean) = p.channels.foldIndexed(0) { i, a, c -> if (f(c)) a or (1 shl i) else a }
        private fun structure(p: Project) = listOf(p.bpm, p.swing, p.patternBars, p.patterns, p.arrangement, p.loopArrangement, p.kit, p.pads, p.bassInst, p.leadInst, p.channels, p.tracks.map { listOf(it.id, it.mute, it.solo, it.clips) })

        /** Renders a library beat, or one part of it, to a WAV loop. Returns its length in frames. */
        fun renderLoop(store: ProjectStore, style: Style, beat: Int, part: LoopPart?, key: Int, bpm: Float, out: String): Long {
            val full = style.beats[beat].pattern(key)
            val pat = when (part) { null -> full; LoopPart.DRUMS -> full.copy(bass = emptyList(), lead = emptyList()); LoopPart.BASS -> full.copy(hits = emptyList(), lead = emptyList()); LoopPart.LEAD -> full.copy(hits = emptyList(), bass = emptyList()) }
            val p = Project("loop", "loop", bpm = bpm, swing = style.swing, patterns = listOf(pat), kit = style.kit, bassInst = style.bassInst, leadInst = style.leadInst)
            val n = Math.round(p.slotFrames)
            return AudioEngine(store, false).use { if (it.render(p, n, 0, out, WAV32F, 0) != null) n else 0 }
        }
    }
}
