package com.sifox.rapstudio.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sifox.rapstudio.R
import com.sifox.rapstudio.StudioViewModel
import com.sifox.rapstudio.audio.MP
import com.sifox.rapstudio.audio.NOTE_NAMES
import com.sifox.rapstudio.audio.ScaleId
import com.sifox.rapstudio.audio.TP
import com.sifox.rapstudio.audio.VocalEngine
import com.sifox.rapstudio.audio.noteName
import com.sifox.rapstudio.model.Track

private enum class U { PCT, DB, MS, HZ, RATIO, SEMI, CENT, DEG, RATE }
private fun show(v: Float, u: U) = when (u) {
    U.PCT -> pct(v); U.DB -> num(v, 1, true) + " dB"; U.MS -> "${v.toInt()} ms"; U.HZ -> if (v >= 1000) num(v / 1000, 1) + " kHz" else "${v.toInt()} Hz"
    U.RATIO -> num(v, 1) + ":1"; U.SEMI -> num(v, 1, true) + " st"; U.CENT -> "${v.toInt()} ct"; U.DEG -> num(v, 0, true); U.RATE -> num(v, 2) + " Hz"
}
private class Knob(val p: TP, val label: Int, val u: U, val step: Float = 0f)
private class Effect(val on: TP, val name: String, val about: Int, vararg val knobs: Knob)

private val EFFECTS = listOf(
    Effect(TP.NR_ON, "Noise Reduction", R.string.fx_nr, Knob(TP.NR_AMT, R.string.k_amount, U.PCT)),
    Effect(TP.PS_ON, "Pitch Shift", R.string.fx_ps, Knob(TP.PS_SEMI, R.string.k_semis, U.SEMI, 1f), Knob(TP.PS_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.DS_ON, "De-Esser", R.string.fx_ds, Knob(TP.DS_AMT, R.string.k_amount, U.PCT), Knob(TP.DS_FREQ, R.string.k_freq, U.HZ)),
    Effect(TP.EQ_ON, "Equalizer", R.string.fx_eq, Knob(TP.EQ_HPF, R.string.k_hpf, U.HZ), Knob(TP.EQ_LOW, R.string.k_low, U.DB), Knob(TP.EQ_LOMID, R.string.k_lomid, U.DB), Knob(TP.EQ_MID, R.string.k_mid, U.DB), Knob(TP.EQ_HIMID, R.string.k_himid, U.DB), Knob(TP.EQ_HIGH, R.string.k_high, U.DB)),
    Effect(TP.CP_ON, "Compressor", R.string.fx_cp, Knob(TP.CP_THR, R.string.k_threshold, U.DB), Knob(TP.CP_RATIO, R.string.k_ratio, U.RATIO), Knob(TP.CP_ATT, R.string.k_attack, U.MS), Knob(TP.CP_REL, R.string.k_release, U.MS), Knob(TP.CP_MAKEUP, R.string.k_makeup, U.DB)),
    Effect(TP.EN_ON, "Vocal Enhancer", R.string.fx_en, Knob(TP.EN_AMT, R.string.k_amount, U.PCT)),
    Effect(TP.DT_ON, "Distortion", R.string.fx_dt, Knob(TP.DT_DRIVE, R.string.k_drive, U.DB), Knob(TP.DT_TONE, R.string.k_tone, U.HZ), Knob(TP.DT_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.DB_ON, "Vocal Doubler", R.string.fx_db, Knob(TP.DB_DETUNE, R.string.k_detune, U.CENT), Knob(TP.DB_SPREAD, R.string.k_width, U.PCT), Knob(TP.DB_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.HM_ON, "Harmony", R.string.fx_hm, Knob(TP.HM_V1, R.string.k_voice1, U.DEG, 1f), Knob(TP.HM_V2, R.string.k_voice2, U.DEG, 1f), Knob(TP.HM_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.CH_ON, "Chorus", R.string.fx_ch, Knob(TP.CH_RATE, R.string.k_rate, U.RATE), Knob(TP.CH_DEPTH, R.string.k_depth, U.PCT), Knob(TP.CH_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.FL_ON, "Flanger", R.string.fx_fl, Knob(TP.FL_RATE, R.string.k_rate, U.RATE), Knob(TP.FL_DEPTH, R.string.k_depth, U.PCT), Knob(TP.FL_FB, R.string.k_feedback, U.PCT), Knob(TP.FL_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.DL_ON, "Delay", R.string.fx_dl, Knob(TP.DL_FB, R.string.k_feedback, U.PCT), Knob(TP.DL_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.EC_ON, "Echo", R.string.fx_ec, Knob(TP.EC_TIME, R.string.k_time, U.MS), Knob(TP.EC_FB, R.string.k_feedback, U.PCT), Knob(TP.EC_TONE, R.string.k_tone, U.HZ), Knob(TP.EC_MIX, R.string.k_mix, U.PCT)),
    Effect(TP.RV_ON, "Reverb", R.string.fx_rv, Knob(TP.RV_SIZE, R.string.k_size, U.PCT), Knob(TP.RV_DAMP, R.string.k_damp, U.PCT), Knob(TP.RV_PRE, R.string.k_predelay, U.MS), Knob(TP.RV_MIX, R.string.k_mix, U.PCT)),
)
private val DIVS = listOf("1/16", "1/8T", "1/8", "1/8D", "1/4", "1/4D", "1/2")

@Composable fun scaleName(i: Int) = stringResource(listOf(R.string.sc_chromatic, R.string.sc_minor, R.string.sc_major, R.string.sc_harmonic, R.string.sc_dorian, R.string.sc_penta, R.string.sc_blues, R.string.sc_hijaz, R.string.sc_kurd, R.string.sc_nikriz, R.string.sc_rast, R.string.sc_bayati, R.string.sc_saba, R.string.sc_sikah)[i])

@Composable
fun Fx(vm: StudioViewModel) {
    val p = vm.project ?: return; val t = p.track(vm.selectedTrack)
    if (t == null) { Note(stringResource(R.string.no_track), Modifier.padding(20.dp)); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Chips(p.tracks, t, { it.name }) { vm.selectTrack(it.id) } }
        item { Panel(title = stringResource(R.string.engines)) {
            Note(stringResource(R.string.engines_help))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { VocalEngine.entries.forEach { e -> Primary(e.name.lowercase().replaceFirstChar { it.uppercase() }, Modifier.weight(1f)) { vm.runEngine(e) } } }
            Note(stringResource(R.string.engine_vocal)); Note(stringResource(R.string.engine_clean)); Note(stringResource(R.string.engine_rap))
        } }
        item { Quick(vm, t) }
        item { AutoTuneCard(vm, t) }
        items(EFFECTS, key = { it.on.name }) { EffectCard(vm, t, it) }
    }
}

/** The eight main sound settings; moving one also switches its effect on (or off at zero). */
@Composable
private fun Quick(vm: StudioViewModel, t: Track) { val p = vm.project ?: return
    @Composable fun amount(label: Int, on: TP, amt: TP, max: Float = 1f) { val v = if (t.isOn(on)) t[amt] else 0f
        Fader(stringResource(label), v, 0f..max, pct(v / max)) { x -> vm.edit("q${t.id}${amt.name}") { it.mapTrack(t.id) { y -> y.with(on to (if (x > 0.005f) 1f else 0f), amt to x) } } } }
    Panel(title = stringResource(R.string.sound_settings)) {
        amount(R.string.q_pitch, TP.AT_ON, TP.AT_AMT)
        val sp = t[TP.AT_SPEED]; Fader(stringResource(R.string.q_speed), 400f - sp, 0f..400f, if (sp < 2) stringResource(R.string.instant) else "${sp.toInt()} ms", enabled = t.isOn(TP.AT_ON)) { vm.setTrackParam(t.id, TP.AT_SPEED, 400f - it) }
        amount(R.string.q_noise, TP.NR_ON, TP.NR_AMT); amount(R.string.q_enhance, TP.EN_ON, TP.EN_AMT); amount(R.string.q_reverb, TP.RV_ON, TP.RV_MIX); amount(R.string.q_echo, TP.EC_ON, TP.EC_MIX)
        Fader(stringResource(R.string.q_bass), p[MP.M_BASS], 0f..1f, pct(p[MP.M_BASS])) { vm.setMaster(MP.M_BASS, it) }
        Fader(stringResource(R.string.q_master), p[MP.M_VOL], 0f..1f, pct(p[MP.M_VOL])) { vm.setMaster(MP.M_VOL, it) }
    } }

@Composable
private fun AutoTuneCard(vm: StudioViewModel, t: Track) = Panel(title = "Auto-Tune", trailing = { Toggle(t.isOn(TP.AT_ON), "Auto-Tune") { vm.setTrackParam(t.id, TP.AT_ON, if (it) 1f else 0f) } }) {
    Note(stringResource(R.string.at_about))
    if (vm.monitor && vm.monitorFx && t.isOn(TP.AT_ON)) Ltr { val a = vm.meters[6]; val b = vm.meters[7]; Text(if (a > 0) "${noteName(Math.round(a))} ${num((a - Math.round(a)) * 100, 0, true)} ct  →  ${noteName(Math.round(b))}" else "—", color = C.Ember, fontWeight = FontWeight.Bold) }
    Text(stringResource(R.string.key), style = MaterialTheme.typography.bodySmall); Ltr { Chips(NOTE_NAMES.indices.toList(), t[TP.AT_KEY].toInt(), { NOTE_NAMES[it] }) { vm.setTrackParam(t.id, TP.AT_KEY, it.toFloat()) } }
    Text(stringResource(R.string.scale), style = MaterialTheme.typography.bodySmall); Chips(ScaleId.entries.indices.toList(), t[TP.AT_SCALE].toInt(), { scaleName(it) }) { vm.setTrackParam(t.id, TP.AT_SCALE, it.toFloat()) }
    if (t[TP.AT_SCALE].toInt() >= 10) Note(stringResource(R.string.quarter_tones))
    val on = t.isOn(TP.AT_ON); val sp = t[TP.AT_SPEED]
    Fader(stringResource(R.string.k_retune), sp, 0f..400f, "${sp.toInt()} ms", enabled = on) { vm.setTrackParam(t.id, TP.AT_SPEED, it) }
    Fader(stringResource(R.string.k_amount), t[TP.AT_AMT], 0f..1f, pct(t[TP.AT_AMT]), enabled = on) { vm.setTrackParam(t.id, TP.AT_AMT, it) }
    Fader(stringResource(R.string.k_formant), t[TP.AT_FORMANT], -6f..6f, num(t[TP.AT_FORMANT], 1, true) + " st", enabled = on) { vm.setTrackParam(t.id, TP.AT_FORMANT, it) }
}

@Composable
private fun EffectCard(vm: StudioViewModel, t: Track, e: Effect) { val on = t.isOn(e.on); var open by remember { mutableStateOf(false) }
    Panel {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Ltr { Text(e.name, style = MaterialTheme.typography.titleMedium, color = if (on) C.Text else C.Dim) }; Note(stringResource(e.about)) }
            Toggle(on, e.name) { open = it || open; vm.setTrackParam(t.id, e.on, if (it) 1f else 0f) }
        }
        AnimatedVisibility(open) { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (e.on == TP.DL_ON) { Ltr { Chips(DIVS.indices.toList(), t[TP.DL_DIV].toInt(), { DIVS[it] }) { vm.setTrackParam(t.id, TP.DL_DIV, it.toFloat()) } }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Ping-Pong", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); Toggle(t.isOn(TP.DL_PING), "Ping-Pong") { vm.setTrackParam(t.id, TP.DL_PING, if (it) 1f else 0f) } } }
            if (e.on == TP.HM_ON) Note(stringResource(R.string.harmony_key, NOTE_NAMES[t[TP.AT_KEY].toInt()], scaleName(t[TP.AT_SCALE].toInt())))
            e.knobs.forEach { k -> Fader(stringResource(k.label), t[k.p], k.p.min..k.p.max, show(t[k.p], k.u), enabled = on) { v -> vm.setTrackParam(t.id, k.p, if (k.step > 0) Math.round(v / k.step) * k.step else v) } }
        } }
    }
}
