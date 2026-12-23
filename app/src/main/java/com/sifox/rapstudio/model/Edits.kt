package com.sifox.rapstudio.model

import com.sifox.rapstudio.audio.TP
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Pure editing operations on a [Project]. */
object Edits {
    const val MIN_CLIP = 480L          // 10 ms
    private const val SEAM = 96L       // 2 ms fade at cuts so they never click

    fun addTrack(p: Project, name: String): Project =
        p.copy(tracks = p.tracks + Track(p.nextId, name, params = mapOf(TP.AT_KEY.name to p.key.toFloat(), TP.AT_SCALE.name to p.scale.toFloat())), nextId = p.nextId + 1)

    fun addClip(p: Project, trackId: Int, file: String, start: Long, len: Long, offset: Long = 0): Project =
        p.mapTrack(trackId) { it.copy(clips = (it.clips + Clip(p.nextId, file, start, offset, len)).sortedBy(Clip::start)) }.copy(nextId = p.nextId + 1)

    /** Removes [from, to) from the track, splitting clips that straddle it (used when a new take is recorded over an old one). */
    fun clearRange(p: Project, trackId: Int, from: Long, to: Long): Project {
        var next = p.nextId
        return p.mapTrack(trackId) { t ->
            t.copy(clips = t.clips.flatMap { c ->
                if (c.end <= from || c.start >= to) return@flatMap listOf(c)
                buildList {
                    if (from - c.start >= MIN_CLIP) add(c.copy(len = from - c.start, fadeOut = SEAM))
                    if (c.end - to >= MIN_CLIP) add(c.copy(id = next++, start = to, offset = c.offset + (to - c.start), len = c.end - to, fadeIn = SEAM))
                }
            })
        }.copy(nextId = next)
    }

    fun split(p: Project, clipId: Int, at: Long): Project {
        val c = p.clip(clipId) ?: return p
        if (at - c.start < MIN_CLIP || c.end - at < MIN_CLIP) return p
        val a = c.copy(len = at - c.start, fadeIn = min(c.fadeIn, at - c.start), fadeOut = SEAM)
        val b = c.copy(id = p.nextId, start = at, offset = c.offset + (at - c.start), len = c.end - at, fadeIn = SEAM, fadeOut = min(c.fadeOut, c.end - at))
        return mapClips(p, clipId) { cs -> cs.flatMap { if (it.id == clipId) listOf(a, b) else listOf(it) } }.copy(nextId = p.nextId + 1)
    }

    fun delete(p: Project, clipId: Int) = mapClips(p, clipId) { cs -> cs.filter { it.id != clipId } }

    fun duplicate(p: Project, clipId: Int): Project {
        val c = p.clip(clipId) ?: return p
        return mapClips(p, clipId) { cs -> (cs + c.copy(id = p.nextId, start = c.end)).sortedBy(Clip::start) }.copy(nextId = p.nextId + 1)
    }

    fun move(p: Project, clipId: Int, start: Long, trackId: Int? = null): Project {
        val c = (p.clip(clipId) ?: return p).copy(start = max(0, start))
        val from = p.trackOfClip(clipId)!!.id
        val to = trackId?.takeIf { p.track(it) != null } ?: from
        return delete(p, clipId).mapTrack(to) { it.copy(clips = (it.clips + c).sortedBy(Clip::start)) }
    }

    /** Moves the left edge to [at] (cuts or reveals audio); never reveals before the file starts. */
    fun trimStart(p: Project, clipId: Int, at: Long) = update(p, clipId) { c ->
        val s = at.coerceIn(max(0, c.start - c.offset), c.end - MIN_CLIP)
        c.copy(start = s, offset = c.offset + (s - c.start), len = c.end - s, fadeIn = min(c.fadeIn, c.end - s), fadeOut = min(c.fadeOut, c.end - s))
    }
    fun trimEnd(p: Project, clipId: Int, at: Long, fileFrames: Long) = update(p, clipId) { c ->
        val l = (at - c.start).coerceIn(MIN_CLIP, max(MIN_CLIP, fileFrames - c.offset))
        c.copy(len = l, fadeIn = min(c.fadeIn, l), fadeOut = min(c.fadeOut, l))
    }
    fun update(p: Project, clipId: Int, f: (Clip) -> Clip) = mapClips(p, clipId) { cs -> cs.map { if (it.id == clipId) f(it) else it } }

    /** Replaces [ids] on one track by a single clip that plays [file]. */
    fun replaceWith(p: Project, trackId: Int, ids: Set<Int>, file: String, start: Long, len: Long): Project =
        addClip(p.mapTrack(trackId) { t -> t.copy(clips = t.clips.filter { it.id !in ids }) }, trackId, file, start, len)

    /** Keeps musical positions when the tempo changes: clip starts stay on the same beat. */
    fun setBpm(p: Project, bpm: Float): Project {
        val b = bpm.coerceIn(50f, 220f); val r = p.bpm.toDouble() / b
        return p.copy(bpm = b, tracks = p.tracks.map { t -> t.copy(clips = t.clips.map { it.copy(start = (it.start * r).roundToLong()) }) })
    }

    fun snap(p: Project, frame: Long, division: Double = 1.0): Long { val g = p.framesPerBeat * division; return max(0, ((frame / g).roundToLong() * g).roundToLong()) }

    fun setPatternBars(p: Project, bars: Int): Project = p.copy(patternBars = bars, patterns = p.patterns.map { pt ->
        // growing repeats the old content, shrinking keeps the first bars
        val old = p.steps; val new = bars * 16
        fun <T> fit(l: List<T>, unit: Int, at: (T) -> Int, shift: (T, Int) -> T): List<T> =
            if (new <= old) l.filter { at(it) < new * unit } else (0 until new / old).flatMap { k -> l.map { shift(it, k * old * unit) } }
        Pattern(fit(pt.hits, 1, Hit::step) { h, d -> h.copy(step = h.step + d) }, fit(pt.bass, 24, Note::tick) { n, d -> n.copy(tick = n.tick + d) }, fit(pt.lead, 24, Note::tick) { n, d -> n.copy(tick = n.tick + d) })
    })

    private fun mapClips(p: Project, clipId: Int, f: (List<Clip>) -> List<Clip>): Project {
        val t = p.trackOfClip(clipId) ?: return p
        return p.mapTrack(t.id) { it.copy(clips = f(it.clips)) }
    }
}
