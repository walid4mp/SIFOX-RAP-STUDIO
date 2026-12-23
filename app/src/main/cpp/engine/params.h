// Parameter tables. The order is the ABI shared with Kotlin (audio/Params.kt); a unit test
// compares both tables, so only append, never reorder (project files store parameter names).
#pragma once
namespace sifox {
// X(id, min, max, default)
#define SIFOX_TRACK_PARAMS(X) \
    X(NR_ON, 0, 1, 0) X(NR_AMT, 0, 1, 0.6f) \
    X(AT_ON, 0, 1, 0) X(AT_KEY, 0, 11, 0) X(AT_SCALE, 0, 13, 1) X(AT_SPEED, 0, 400, 20) X(AT_AMT, 0, 1, 1) X(AT_FORMANT, -6, 6, 0) \
    X(PS_ON, 0, 1, 0) X(PS_SEMI, -12, 12, 0) X(PS_MIX, 0, 1, 1) \
    X(DS_ON, 0, 1, 0) X(DS_AMT, 0, 1, 0.5f) X(DS_FREQ, 3000, 10000, 6000) \
    X(EQ_ON, 0, 1, 0) X(EQ_HPF, 20, 400, 80) X(EQ_LOW, -15, 15, 0) X(EQ_LOMID, -15, 15, 0) X(EQ_MID, -15, 15, 0) X(EQ_HIMID, -15, 15, 0) X(EQ_HIGH, -15, 15, 0) \
    X(CP_ON, 0, 1, 0) X(CP_THR, -50, 0, -18) X(CP_RATIO, 1, 20, 4) X(CP_ATT, 0.1f, 100, 5) X(CP_REL, 10, 800, 90) X(CP_MAKEUP, 0, 24, 4) \
    X(EN_ON, 0, 1, 0) X(EN_AMT, 0, 1, 0.4f) \
    X(DT_ON, 0, 1, 0) X(DT_DRIVE, 0, 40, 12) X(DT_TONE, 1000, 16000, 6000) X(DT_MIX, 0, 1, 0.4f) \
    X(DB_ON, 0, 1, 0) X(DB_DETUNE, 0, 40, 12) X(DB_SPREAD, 0, 1, 0.8f) X(DB_MIX, 0, 1, 0.4f) \
    X(HM_ON, 0, 1, 0) X(HM_V1, -7, 7, 2) X(HM_V2, -7, 7, 4) X(HM_MIX, 0, 1, 0.4f) \
    X(CH_ON, 0, 1, 0) X(CH_RATE, 0.05f, 5, 0.8f) X(CH_DEPTH, 0, 1, 0.4f) X(CH_MIX, 0, 1, 0.35f) \
    X(FL_ON, 0, 1, 0) X(FL_RATE, 0.02f, 5, 0.25f) X(FL_DEPTH, 0, 1, 0.6f) X(FL_FB, -0.95f, 0.95f, 0.5f) X(FL_MIX, 0, 1, 0.4f) \
    X(DL_ON, 0, 1, 0) X(DL_DIV, 0, 6, 4) X(DL_FB, 0, 0.92f, 0.35f) X(DL_PING, 0, 1, 1) X(DL_MIX, 0, 1, 0.25f) \
    X(EC_ON, 0, 1, 0) X(EC_TIME, 40, 1200, 320) X(EC_FB, 0, 0.95f, 0.45f) X(EC_TONE, 500, 12000, 3000) X(EC_MIX, 0, 1, 0.25f) \
    X(RV_ON, 0, 1, 0) X(RV_SIZE, 0, 1, 0.45f) X(RV_DAMP, 0, 1, 0.5f) X(RV_PRE, 0, 150, 20) X(RV_MIX, 0, 1, 0.2f) \
    X(VOL, -60, 12, 0) X(PAN, -1, 1, 0)

#define SIFOX_MASTER_PARAMS(X) \
    X(M_BASS, 0, 1, 0) X(M_LOW, -12, 12, 0) X(M_MID, -12, 12, 0) X(M_HIGH, -12, 12, 0) \
    X(M_COMP_ON, 0, 1, 0) X(M_COMP_THR, -40, 0, -14) X(M_COMP_RATIO, 1, 10, 2) \
    X(M_WIDTH, 0, 2, 1) X(M_DRIVE, -12, 24, 0) X(M_LIM_ON, 0, 1, 1) X(M_CEIL, -6, 0, -1) X(M_VOL, 0, 1, 1)

enum TrackParam {
#define X(id, a, b, c) id,
    SIFOX_TRACK_PARAMS(X)
#undef X
    TP_COUNT
};
enum MasterParam {
#define X(id, a, b, c) id,
    SIFOX_MASTER_PARAMS(X)
#undef X
    MP_COUNT
};
struct ParamInfo { const char* name; float lo, hi, def; };
extern const ParamInfo kTrackParams[TP_COUNT];
extern const ParamInfo kMasterParams[MP_COUNT];
}  // namespace sifox
