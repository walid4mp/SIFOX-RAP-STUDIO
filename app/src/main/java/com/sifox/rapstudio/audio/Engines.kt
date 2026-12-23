package com.sifox.rapstudio.audio

import com.sifox.rapstudio.model.Project
import com.sifox.rapstudio.model.Track
import kotlin.math.abs
import kotlin.math.log10

/** What the C++ analyser measured on a recording. Levels in dB (relative ones to the voice level). */
data class VocalStats(
    val noiseDb: Float, val voiceDb: Float, val peakDb: Float, val sibilanceDb: Float,
    val mudDb: Float, val rumbleDb: Float, val airDb: Float, val medianHz: Float, val voiced: Float,
) {
    val snr get() = voiceDb - noiseDb
    companion object { fun from(a: FloatArray) = VocalStats(a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8]) }
}

/**
 * The processing engines. They are rule-based: each one measures the recording and derives settings for the
 * real effect chain from the measurements. There is no machine learning involved, and the UI says so.
 */
enum class VocalEngine {
    /** Balanced lead vocal: tone correction, levelling, presence and a little space. */
    VOCAL {
        override fun apply(t: Track, s: VocalStats) = cleanup(t, s).with(
            TP.CP_ON to 1f, TP.CP_THR to s.voiceDb - 2f, TP.CP_RATIO to 3f, TP.CP_ATT to 8f, TP.CP_REL to 120f,
            TP.CP_MAKEUP to makeup(s, -17f, 4f), TP.EN_ON to 1f, TP.EN_AMT to (0.35f + (-28f - s.airDb) * 0.015f).coerceIn(0.15f, 0.7f),
            TP.DT_ON to 0f, TP.DB_ON to 0f,
            TP.RV_ON to 1f, TP.RV_SIZE to 0.4f, TP.RV_DAMP to 0.5f, TP.RV_PRE to 25f, TP.RV_MIX to 0.16f,
        )
    },
    /** Repair only: noise, rumble, sibilance and box resonance; no colour, no space. */
    CLEAN {
        override fun apply(t: Track, s: VocalStats) = cleanup(t, s).with(
            TP.NR_ON to 1f, TP.NR_AMT to ((58f - s.snr) / 40f).coerceIn(0.25f, 0.95f),
            TP.CP_ON to 1f, TP.CP_THR to s.voiceDb + 2f, TP.CP_RATIO to 2f, TP.CP_ATT to 15f, TP.CP_REL to 160f, TP.CP_MAKEUP to makeup(s, -19f, 1.5f),
            TP.EN_ON to 0f, TP.DT_ON to 0f, TP.DB_ON to 0f, TP.RV_ON to 0f, TP.EC_ON to 0f, TP.DL_ON to 0f, TP.CH_ON to 0f, TP.FL_ON to 0f,
        )
    },
    /** Up-front rap: fast dense compression, bite, saturation and a tight double. */
    RAP {
        override fun apply(t: Track, s: VocalStats) = cleanup(t, s).with(
            TP.CP_ON to 1f, TP.CP_THR to s.voiceDb - 6f, TP.CP_RATIO to 5f, TP.CP_ATT to 2.5f, TP.CP_REL to 60f, TP.CP_MAKEUP to makeup(s, -14.5f, 7f),
            TP.EQ_HIMID to 3f, TP.EN_ON to 1f, TP.EN_AMT to 0.5f,
            TP.DT_ON to 1f, TP.DT_DRIVE to 10f, TP.DT_TONE to 7000f, TP.DT_MIX to 0.18f,
            TP.DB_ON to 1f, TP.DB_DETUNE to 9f, TP.DB_SPREAD to 0.9f, TP.DB_MIX to 0.18f,
            TP.RV_ON to 1f, TP.RV_SIZE to 0.22f, TP.RV_DAMP to 0.6f, TP.RV_PRE to 10f, TP.RV_MIX to 0.09f,
        )
    };

    abstract fun apply(t: Track, s: VocalStats): Track

    protected fun cleanup(t: Track, s: VocalStats): Track {
        val hpf = if (s.medianHz > 60f) (s.medianHz * 0.7f).coerceIn(60f, 160f) else 85f
        return t.with(
            TP.NR_ON to if (s.snr < 48f) 1f else 0f, TP.NR_AMT to ((50f - s.snr) / 40f).coerceIn(0.2f, 0.85f),
            TP.EQ_ON to 1f, TP.EQ_HPF to if (s.rumbleDb > -25f) hpf + 15f else hpf,
            TP.EQ_LOW to 0f, TP.EQ_LOMID to (-(s.mudDb + 7f) * 0.8f).coerceIn(-6f, 0f), TP.EQ_MID to 0f, TP.EQ_HIMID to 1.5f,
            TP.EQ_HIGH to ((-26f - s.airDb) * 0.25f).coerceIn(0f, 4f),
            TP.DS_ON to if (s.sibilanceDb > -18f) 1f else 0f, TP.DS_AMT to ((s.sibilanceDb + 24f) / 24f).coerceIn(0.2f, 0.85f),
            TP.DS_FREQ to if (s.medianHz > 170f) 6800f else 5800f,
        )
    }
    protected fun makeup(s: VocalStats, target: Float, compression: Float) = (target - s.voiceDb + compression * 0.5f).coerceIn(0f, 24f)
}

/** Loudness-driven mastering: measures the finished mix and corrects balance, dynamics and level. */
object MasteringEngine {
    data class Result(val project: Project, val before: Float, val after: Float, val peakDb: Float)

    fun run(p: Project, targetLufs: Float, measure: (Project) -> FloatArray?): Result? {
        val flat = p.with(MP.M_LOW to 0f, MP.M_MID to 0f, MP.M_HIGH to 0f, MP.M_COMP_ON to 0f, MP.M_DRIVE to 0f, MP.M_WIDTH to 1f, MP.M_LIM_ON to 1f, MP.M_CEIL to 0f, MP.M_VOL to 1f)
        val m = measure(flat) ?: return null
        val before = m[0]
        if (before <= -69f) return null                       // silence
        fun db(x: Float) = 10f * log10(x.coerceAtLeast(1e-12f))
        val low = db(m[2]) - db(m[3]); val high = db(m[4]) - db(m[3])
        // typical rap balance: lows about 6 dB above the mids, highs about 12 dB below; correct half-way at most
        var q = flat.with(
            MP.M_LOW to ((6f - low) * 0.4f).coerceIn(-4f, 4f), MP.M_HIGH to ((-12f - high) * 0.35f).coerceIn(-3f, 4f),
            MP.M_COMP_ON to 1f, MP.M_COMP_THR to (before + 5f).coerceIn(-40f, 0f), MP.M_COMP_RATIO to 2f,
            MP.M_WIDTH to 1.1f, MP.M_CEIL to -1f, MP.M_DRIVE to (targetLufs - before).coerceIn(-12f, 24f),
        )
        var after = before; var peak = 0f
        for (i in 0 until 4) {
            val r = measure(q) ?: return null
            after = r[0]; peak = r[1]
            if (abs(after - targetLufs) < 0.4f) break
            if (i < 3) q = q.with(MP.M_DRIVE, q[MP.M_DRIVE] + (targetLufs - after))
        }
        return Result(q.with(MP.M_VOL, p[MP.M_VOL]), before, after, 20f * log10(peak.coerceAtLeast(1e-9f)))
    }
}
