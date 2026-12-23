package com.sifox.rapstudio.model

import com.sifox.rapstudio.audio.MP
import com.sifox.rapstudio.audio.PADS
import com.sifox.rapstudio.audio.SR
import com.sifox.rapstudio.audio.TP
import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.max

/** All times are frames at 48 kHz; the model is immutable so undo is a list of earlier values. */
@Serializable
data class Clip(
    val id: Int, val file: String, val start: Long, val offset: Long, val len: Long,
    val gain: Float = 1f, val fadeIn: Long = 0, val fadeOut: Long = 0,
) { val end get() = start + len }

@Serializable
data class Track(
    val id: Int, val name: String, val clips: List<Clip> = emptyList(),
    val mute: Boolean = false, val solo: Boolean = false, val params: Map<String, Float> = emptyMap(),
) {
    operator fun get(p: TP) = params[p.name] ?: p.def
    fun with(p: TP, v: Float) = copy(params = params + (p.name to v.coerceIn(p.min, p.max)))
    fun with(vararg v: Pair<TP, Float>) = v.fold(this) { t, (p, x) -> t.with(p, x) }
    fun isOn(p: TP) = this[p] > 0.5f
}

@Serializable data class Hit(val step: Int, val pad: Int, val vel: Int = 100, val rolls: Int = 1)
/** [tick] and [len] use 24 ticks per 16th step. */
@Serializable data class Note(val tick: Int, val len: Int, val note: Int, val vel: Int = 100)
@Serializable data class Pattern(val hits: List<Hit> = emptyList(), val bass: List<Note> = emptyList(), val lead: List<Note> = emptyList()) {
    val isEmpty get() = hits.isEmpty() && bass.isEmpty() && lead.isEmpty()
}
@Serializable data class PadSound(val file: String? = null, val gain: Float = 0.8f, val semis: Float = 0f, val pan: Float = 0f)
@Serializable data class Channel(val gainDb: Float = -4f, val mute: Boolean = false, val solo: Boolean = false)
/** Written before a take starts so an interrupted recording can be recovered on the next open. */
@Serializable data class PendingTake(val file: String, val trackId: Int, val start: Long, val latency: Int)

@Serializable
data class Project(
    val id: String, val name: String, val created: Long = 0, val updated: Long = 0,
    val style: Int = 0, val bpm: Float = 90f, val key: Int = 9, val scale: Int = 1, val swing: Float = 0f,
    val patternBars: Int = 2, val patterns: List<Pattern> = List(PATTERNS) { Pattern() },
    val arrangement: List<Int> = listOf(0), val loopArrangement: Boolean = true,
    val kit: Int = 0, val pads: List<PadSound> = List(PADS) { PadSound() },
    val bassInst: Int = 0, val leadInst: Int = 4,
    val channels: List<Channel> = listOf(Channel(-9f), Channel(-13f), Channel(-13f)),
    val tracks: List<Track> = emptyList(), val master: Map<String, Float> = emptyMap(),
    val nextId: Int = 1, val pending: PendingTake? = null,
) {
    operator fun get(p: MP) = master[p.name] ?: p.def
    fun with(p: MP, v: Float) = copy(master = master + (p.name to v.coerceIn(p.min, p.max)))
    fun with(vararg v: Pair<MP, Float>) = v.fold(this) { t, (p, x) -> t.with(p, x) }
    fun track(id: Int) = tracks.firstOrNull { it.id == id }
    fun clip(id: Int) = tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == id } }
    fun trackOfClip(id: Int) = tracks.firstOrNull { t -> t.clips.any { it.id == id } }
    fun mapTrack(id: Int, f: (Track) -> Track) = copy(tracks = tracks.map { if (it.id == id) f(it) else it })

    val framesPerBeat get() = SR * 60.0 / bpm
    val framesPerStep get() = framesPerBeat / 4
    val framesPerBar get() = framesPerBeat * 4
    val slotFrames get() = framesPerBar * patternBars
    val steps get() = patternBars * 16
    private val hasBeat get() = arrangement.any { it in patterns.indices && !patterns[it].isEmpty }
    val clipsEnd get() = tracks.maxOfOrNull { t -> t.clips.maxOfOrNull { it.end } ?: 0L } ?: 0L
    val beatEnd get() = if (hasBeat) (arrangement.size * slotFrames).toLong() else 0L
    /** Musical end: a looping beat runs for as long as there are recordings on top of it. */
    val endFrames get() = max(clipsEnd, beatEnd)

    /** Explicit arrangement up to [end], for exports (so that the effect tail has no extra beat in it). */
    fun finiteArrangement(end: Long): List<Int> {
        if (!hasBeat) return emptyList()
        if (!loopArrangement) return arrangement
        val n = max(1, ceil(end / slotFrames - 1e-6).toInt())
        return List(n) { arrangement[it % arrangement.size] }
    }
    val audioFiles get() = tracks.flatMap { t -> t.clips.map { it.file } }.toSet() + pads.mapNotNull { it.file } + listOfNotNull(pending?.file)

    companion object { const val PATTERNS = 4 }
}
