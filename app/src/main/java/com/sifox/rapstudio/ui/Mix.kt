package com.sifox.rapstudio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sifox.rapstudio.R
import com.sifox.rapstudio.StudioViewModel
import com.sifox.rapstudio.audio.MP
import com.sifox.rapstudio.audio.TP
import com.sifox.rapstudio.model.Channel

private fun vol(v: Float) = if (v <= -59.5f) "−∞" else num(v, 1, true) + " dB"

@Composable
fun Mix(vm: StudioViewModel) { val p = vm.project ?: return; var target by remember { mutableFloatStateOf(-14f) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(p.channels) { i, c -> val name = stringResource(listOf(R.string.drums, R.string.bass, R.string.melody)[i])
            fun set(k: String?, f: (Channel) -> Channel) = vm.edit(k) { it.copy(channels = it.channels.mapIndexed { n, x -> if (n == i) f(x) else x }) }
            Strip(name, c.gainDb, c.mute, c.solo, { vm.meters[3 + i] }, { set(null) { it.copy(mute = !it.mute) } }, { set(null) { it.copy(solo = !it.solo) } }, null, {}) { v -> set("ch$i") { it.copy(gainDb = v) } } }
        itemsIndexed(p.tracks, key = { _, t -> t.id }) { i, t -> Strip(t.name, t[TP.VOL], t.mute, t.solo, { vm.meters.getOrElse(9 + i) { 0f } }, { vm.edit { it.mapTrack(t.id) { x -> x.copy(mute = !x.mute) } } }, { vm.edit { it.mapTrack(t.id) { x -> x.copy(solo = !x.solo) } } }, t[TP.PAN], { vm.setTrackParam(t.id, TP.PAN, it) }) { vm.setTrackParam(t.id, TP.VOL, it) } }
        item { Panel(title = "Mastering Engine") {
            Note(stringResource(R.string.mastering_help))
            Chips(listOf(-14f, -11f, -9f), target, { stringResource(when (it) { -14f -> R.string.lufs_stream; -11f -> R.string.lufs_loud; else -> R.string.lufs_max }) }) { target = it }
            Primary(stringResource(R.string.run_mastering), Modifier.fillMaxWidth()) { vm.runMastering(target) }
        } }
        item { Panel(title = "Master") {
            Meter({ vm.meters[1] }, Modifier.fillMaxWidth()); Meter({ vm.meters[2] }, Modifier.fillMaxWidth())
            val gr = vm.meters[8]; Note(stringResource(R.string.limiter_now, num(gr, 1)))
            @Composable fun m(q: MP, label: Int, text: String) = Fader(stringResource(label), p[q], q.min..q.max, text) { vm.setMaster(q, it) }
            m(MP.M_VOL, R.string.q_master, pct(p[MP.M_VOL])); m(MP.M_BASS, R.string.q_bass, pct(p[MP.M_BASS]))
            m(MP.M_LOW, R.string.k_low, vol(p[MP.M_LOW])); m(MP.M_MID, R.string.k_mid, vol(p[MP.M_MID])); m(MP.M_HIGH, R.string.k_high, vol(p[MP.M_HIGH]))
            m(MP.M_WIDTH, R.string.k_width, pct(p[MP.M_WIDTH])); m(MP.M_DRIVE, R.string.k_loudness, vol(p[MP.M_DRIVE]))
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Compressor", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); Toggle(p[MP.M_COMP_ON] > .5f, "Compressor") { vm.setMaster(MP.M_COMP_ON, if (it) 1f else 0f) } }
            if (p[MP.M_COMP_ON] > .5f) { m(MP.M_COMP_THR, R.string.k_threshold, vol(p[MP.M_COMP_THR])); m(MP.M_COMP_RATIO, R.string.k_ratio, num(p[MP.M_COMP_RATIO]) + ":1") }
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Limiter", style = MaterialTheme.typography.bodySmall); Note(stringResource(R.string.limiter_note)) }; Toggle(p[MP.M_LIM_ON] > .5f, "Limiter") { vm.setMaster(MP.M_LIM_ON, if (it) 1f else 0f) } }
            if (p[MP.M_LIM_ON] > .5f) m(MP.M_CEIL, R.string.k_ceiling, vol(p[MP.M_CEIL]))
        } }
    }
}

@Composable
private fun Strip(name: String, db: Float, mute: Boolean, solo: Boolean, level: () -> Float, onMute: () -> Unit, onSolo: () -> Unit, pan: Float?, onPan: (Float) -> Unit, onVol: (Float) -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Key("M", stringResource(R.string.mute), mute, C.Dim, onMute); Key("S", stringResource(R.string.solo), solo, C.Good, onSolo) }
    Meter(level, Modifier.fillMaxWidth())
    Fader(stringResource(R.string.volume), db, -60f..12f, vol(db), onChange = onVol)
    if (pan != null) Fader(stringResource(R.string.pan), pan, -1f..1f, if (kotlin.math.abs(pan) < .02f) "C" else (if (pan < 0) "L" else "R") + (kotlin.math.abs(pan) * 100).toInt(), ltr = true) { onPan(if (kotlin.math.abs(it) < .04f) 0f else it) }
}
