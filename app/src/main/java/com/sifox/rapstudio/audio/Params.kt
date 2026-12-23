package com.sifox.rapstudio.audio

// Mirrors cpp/engine/params.h (same order); EngineTest compares the two tables.

/** Per-track effect parameters. */
enum class TP(val min: Float, val max: Float, val def: Float) {
    NR_ON(0f, 1f, 0f),
    NR_AMT(0f, 1f, 0.6f),
    AT_ON(0f, 1f, 0f),
    AT_KEY(0f, 11f, 0f),
    AT_SCALE(0f, 13f, 1f),
    AT_SPEED(0f, 400f, 20f),
    AT_AMT(0f, 1f, 1f),
    AT_FORMANT(-6f, 6f, 0f),
    PS_ON(0f, 1f, 0f),
    PS_SEMI(-12f, 12f, 0f),
    PS_MIX(0f, 1f, 1f),
    DS_ON(0f, 1f, 0f),
    DS_AMT(0f, 1f, 0.5f),
    DS_FREQ(3000f, 10000f, 6000f),
    EQ_ON(0f, 1f, 0f),
    EQ_HPF(20f, 400f, 80f),
    EQ_LOW(-15f, 15f, 0f),
    EQ_LOMID(-15f, 15f, 0f),
    EQ_MID(-15f, 15f, 0f),
    EQ_HIMID(-15f, 15f, 0f),
    EQ_HIGH(-15f, 15f, 0f),
    CP_ON(0f, 1f, 0f),
    CP_THR(-50f, 0f, -18f),
    CP_RATIO(1f, 20f, 4f),
    CP_ATT(0.1f, 100f, 5f),
    CP_REL(10f, 800f, 90f),
    CP_MAKEUP(0f, 24f, 4f),
    EN_ON(0f, 1f, 0f),
    EN_AMT(0f, 1f, 0.4f),
    DT_ON(0f, 1f, 0f),
    DT_DRIVE(0f, 40f, 12f),
    DT_TONE(1000f, 16000f, 6000f),
    DT_MIX(0f, 1f, 0.4f),
    DB_ON(0f, 1f, 0f),
    DB_DETUNE(0f, 40f, 12f),
    DB_SPREAD(0f, 1f, 0.8f),
    DB_MIX(0f, 1f, 0.4f),
    HM_ON(0f, 1f, 0f),
    HM_V1(-7f, 7f, 2f),
    HM_V2(-7f, 7f, 4f),
    HM_MIX(0f, 1f, 0.4f),
    CH_ON(0f, 1f, 0f),
    CH_RATE(0.05f, 5f, 0.8f),
    CH_DEPTH(0f, 1f, 0.4f),
    CH_MIX(0f, 1f, 0.35f),
    FL_ON(0f, 1f, 0f),
    FL_RATE(0.02f, 5f, 0.25f),
    FL_DEPTH(0f, 1f, 0.6f),
    FL_FB(-0.95f, 0.95f, 0.5f),
    FL_MIX(0f, 1f, 0.4f),
    DL_ON(0f, 1f, 0f),
    DL_DIV(0f, 6f, 4f),
    DL_FB(0f, 0.92f, 0.35f),
    DL_PING(0f, 1f, 1f),
    DL_MIX(0f, 1f, 0.25f),
    EC_ON(0f, 1f, 0f),
    EC_TIME(40f, 1200f, 320f),
    EC_FB(0f, 0.95f, 0.45f),
    EC_TONE(500f, 12000f, 3000f),
    EC_MIX(0f, 1f, 0.25f),
    RV_ON(0f, 1f, 0f),
    RV_SIZE(0f, 1f, 0.45f),
    RV_DAMP(0f, 1f, 0.5f),
    RV_PRE(0f, 150f, 20f),
    RV_MIX(0f, 1f, 0.2f),
    VOL(-60f, 12f, 0f),
    PAN(-1f, 1f, 0f),
}

/** Master bus parameters. */
enum class MP(val min: Float, val max: Float, val def: Float) {
    M_BASS(0f, 1f, 0f),
    M_LOW(-12f, 12f, 0f),
    M_MID(-12f, 12f, 0f),
    M_HIGH(-12f, 12f, 0f),
    M_COMP_ON(0f, 1f, 0f),
    M_COMP_THR(-40f, 0f, -14f),
    M_COMP_RATIO(1f, 10f, 2f),
    M_WIDTH(0f, 2f, 1f),
    M_DRIVE(-12f, 24f, 0f),
    M_LIM_ON(0f, 1f, 1f),
    M_CEIL(-6f, 0f, -1f),
    M_VOL(0f, 1f, 1f),
}

/** Same order as kScales in cpp/engine/pitch.cpp. */
enum class ScaleId {
    chromatic, minor, major, harmonic_minor, dorian, minor_pentatonic, blues,
    hijaz, kurd, nikriz, rast, bayati, saba, sikah
}

const val SR = 48000
const val PADS = 12
const val KITS = 6
val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
fun noteName(midi: Int) = NOTE_NAMES[midi.mod(12)] + (midi / 12 - 1)
