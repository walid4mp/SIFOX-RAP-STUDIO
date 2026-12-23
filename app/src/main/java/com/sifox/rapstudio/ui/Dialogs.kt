package com.sifox.rapstudio.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.sifox.rapstudio.BuildConfig
import com.sifox.rapstudio.ExportContent
import com.sifox.rapstudio.R
import com.sifox.rapstudio.StudioViewModel
import com.sifox.rapstudio.audio.AudioEngine
import com.sifox.rapstudio.audio.NOTE_NAMES
import com.sifox.rapstudio.audio.SR
import com.sifox.rapstudio.audio.ScaleId
import com.sifox.rapstudio.audio.TP
import com.sifox.rapstudio.audio.noteName
import com.sifox.rapstudio.model.Edits
import kotlin.math.floor

@Composable
fun TempoDialog(vm: StudioViewModel, onDismiss: () -> Unit) { val p = vm.project ?: return; val taps = remember { mutableListOf<Long>() }
    AlertDialog(onDismiss, { TextButton(onDismiss) { Text(stringResource(R.string.ok)) } }, title = { Text(stringResource(R.string.tempo_key)) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Fader("BPM", p.bpm, 50f..220f, num(p.bpm, 1)) { v -> vm.edit("bpm") { Edits.setBpm(it, Math.round(v).toFloat()) } }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Chip("−1", false) { vm.edit("bpm") { Edits.setBpm(it, p.bpm - 1) } }; Chip("+1", false) { vm.edit("bpm") { Edits.setBpm(it, p.bpm + 1) } }
            Chip(stringResource(R.string.tap_tempo), false) { val n = System.nanoTime(); if (taps.isNotEmpty() && n - taps.last() > 2_000_000_000) taps.clear(); taps += n; if (taps.size > 8) taps.removeAt(0)
                if (taps.size >= 3) vm.edit("bpm") { Edits.setBpm(it, Math.round(60e9 / ((taps.last() - taps.first()).toDouble() / (taps.size - 1))).toFloat()) } } }
        Note(stringResource(R.string.bpm_note))
        Text(stringResource(R.string.key)); Ltr { Chips(NOTE_NAMES.indices.toList(), p.key, { NOTE_NAMES[it] }) { k -> vm.edit { q -> q.copy(key = k, tracks = q.tracks.map { it.with(TP.AT_KEY, k.toFloat()) }) } } }
        Text(stringResource(R.string.scale)); Chips(ScaleId.entries.indices.toList(), p.scale, { scaleName(it) }) { s -> vm.edit { q -> q.copy(scale = s, tracks = q.tracks.map { it.with(TP.AT_SCALE, s.toFloat()) }) } }
        Note(stringResource(R.string.key_note))
    } }) }

@Composable
fun ExportDialog(vm: StudioViewModel, onDismiss: () -> Unit) { var mp3 by remember { mutableStateOf(true) }; var kbps by remember { mutableIntStateOf(320) }; var bits by remember { mutableIntStateOf(AudioEngine.WAV24) }; var content by remember { mutableStateOf(ExportContent.FULL) }
    AlertDialog(onDismiss, { TextButton({ onDismiss(); vm.export(if (mp3) AudioEngine.MP3 else bits, kbps, content) }) { Text(stringResource(R.string.export)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.export)) }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Chips(ExportContent.entries, content, { stringResource(when (it) { ExportContent.FULL -> R.string.full_mix; ExportContent.VOCALS -> R.string.vocals_only; ExportContent.BEAT -> R.string.beat_only }) }) { content = it }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Chip("MP3", mp3) { mp3 = true }; Chip("WAV", !mp3) { mp3 = false } }
            if (mp3) Chips(listOf(128, 192, 256, 320), kbps, { "$it kbps" }) { kbps = it } else Chips(listOf(AudioEngine.WAV16, AudioEngine.WAV24, AudioEngine.WAV32F), bits, { listOf("16-bit", "24-bit", "32-bit float")[it] }) { bits = it }
            Note(stringResource(R.string.export_help))
        } }) }

@Composable
fun ExportedDialog(vm: StudioViewModel) { val f = vm.exported ?: return; val ctx = LocalContext.current; val mime = if (f.extension == "mp3") "audio/mpeg" else "audio/x-wav"; val share = stringResource(R.string.share)
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { it?.let(vm::saveExportTo) }
    AlertDialog({ vm.exported = null }, { TextButton({ vm.exported = null }) { Text(stringResource(R.string.close)) } }, title = { Text(stringResource(R.string.export_ready)) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(f.name, fontWeight = FontWeight.Bold); Note("%.1f MB".format(java.util.Locale.ROOT, f.length() / 1048576f))
        Primary(stringResource(R.string.save_to_phone), Modifier.fillMaxWidth()) { save.launch(f.name) }
        Secondary(share, Modifier.fillMaxWidth()) { val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, u) }, share)) }
    } }) }

@Composable
fun BusyOverlay(vm: StudioViewModel) { val b = vm.busy ?: return
    AlertDialog({}, { if (vm.progress >= 0) TextButton(vm::cancelJob) { Text(stringResource(R.string.cancel)) } }, title = { Text(stringResource(b), style = MaterialTheme.typography.titleMedium) },
        text = { if (vm.progress >= 0) LinearProgressIndicator({ vm.progress }, Modifier.fillMaxWidth(), color = C.Red, trackColor = C.Line) else LinearProgressIndicator(Modifier.fillMaxWidth(), color = C.Red, trackColor = C.Line) }) }

@Composable
fun PitchEditor(vm: StudioViewModel) { val s = vm.pitch ?: return; val p = vm.project ?: return; val t = p.track(vm.selectedTrack); var sel by remember { mutableIntStateOf(-1) }; val m = rememberTextMeasurer()
    val key = t?.get(TP.AT_KEY)?.toInt() ?: p.key; val scale = t?.get(TP.AT_SCALE)?.toInt() ?: p.scale
    val lo = floor(s.notes.minOf { it.midi }).toInt() - 5; val hi = floor(s.notes.maxOf { it.midi }).toInt() + 6
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.pitch_editor), style = MaterialTheme.typography.titleMedium); Note(stringResource(R.string.pitch_help))
        Ltr { Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(C.Panel)) {
            val live by rememberUpdatedState(s); val d = stringResource(R.string.pitch_editor); val vs = rememberScrollState(); val rows = hi - lo + 1
            Column(Modifier.width(38.dp).verticalScroll(vs)) { for (n in hi downTo lo) Text(noteName(n), Modifier.height(26.dp).padding(start = 5.dp, top = 5.dp), color = if (n.mod(12) == key) C.Ember else C.Dim, fontSize = 10.sp, lineHeight = 13.sp) }
            Box(Modifier.weight(1f).verticalScroll(vs).horizontalScroll(rememberScrollState())) {
                Canvas(Modifier.size((s.contour.size * 0.8f).dp.coerceIn(320.dp, 30000.dp), 26.dp * rows).semantics { contentDescription = d }.pointerInput(lo, hi) { val h = 26.dp.toPx()
                    awaitEachGesture { val dn = awaitFirstDown(requireUnconsumed = false); val hop = dn.position.x / size.width * live.contour.size
                        val i = live.notes.indexOfFirst { hop >= it.startHop && hop <= it.endHop && kotlin.math.abs((hi + .5f - it.midi - it.shift) * h - dn.position.y) < h }; if (i < 0) return@awaitEachGesture; sel = i; val s0 = live.notes[i].shift
                        while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == dn.id } ?: break; if (!e.pressed) break; e.consume(); val dy = dn.position.y - e.position.y
                            if (kotlin.math.abs(dy) > 4) { val target = live.notes[i].midi + s0 + dy / h; vm.setPitchNote(i, Math.round(target) - live.notes[i].midi) } } } }) {
                    val h = 26.dp.toPx(); val w = size.width / s.contour.size; fun y(midi: Float) = (hi + .5f - midi) * h
                    for (n in lo..hi) drawRect(if (n.mod(12) == key) C.Raised else C.Bg, Offset(0f, (hi - n) * h), Size(size.width, h - 1))
                    s.notes.forEachIndexed { i, n -> val a = n.startHop * w; val b = n.endHop * w; drawRoundRect(C.Line, Offset(a, y(n.midi) - h * .3f), Size(b - a, h * .6f), CornerRadius(8f), Stroke(2f)); drawRoundRect(if (i == sel) C.Ember else C.Red, Offset(a, y(n.midi + n.shift) - h * .4f), Size(b - a, h * .8f), CornerRadius(8f))
                        if (b - a > 30.dp.toPx()) drawText(m, noteName(Math.round(n.midi + n.shift)), Offset(a + 6, y(n.midi + n.shift) - 8.dp.toPx()), TextStyle(C.Text, 10.sp, FontWeight.Bold)) }
                    for (i in 1 until s.contour.size) if (s.contour[i] > 0 && s.contour[i - 1] > 0 && kotlin.math.abs(s.contour[i] - s.contour[i - 1]) < 2) drawLine(C.Good, Offset((i - 1) * w, y(s.contour[i - 1])), Offset(i * w, y(s.contour[i])), 2.5f)
                    // the playhead, when it is over this clip
                    val at = (vm.position - s.clip.start) / 256f; if (at >= 0 && at < s.contour.size) drawLine(C.Text, Offset(at * w, 0f), Offset(at * w, size.height), 2f)
                }
            }
        } }
        Fader(stringResource(R.string.flatten), s.flatten, 0f..1f, pct(s.flatten), onChange = vm::setFlatten)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Chip(stringResource(R.string.snap_scale, NOTE_NAMES[key], scaleName(scale)), false, Modifier.weight(1f)) { vm.snapPitch(key, scale) }; Chip(stringResource(R.string.reset), false) { vm.resetPitch() } }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Secondary(stringResource(R.string.cancel), Modifier.weight(1f)) { vm.closePitch() }; Secondary(stringResource(R.string.listen), Modifier.weight(1f)) { vm.previewPitch() }; Primary(stringResource(R.string.apply), Modifier.weight(1f)) { vm.applyPitch() } }
    } }

@Composable
fun SettingsScreen(vm: StudioViewModel, onLanguage: (String) -> Unit, onBack: () -> Unit) { val s = vm.settings; val mic = rememberMic(vm); var gain by remember { mutableFloatStateOf(s.inputGain) }; var nudge by remember { mutableIntStateOf(s.nudgeMs) }; var count by remember { mutableIntStateOf(s.countIn) }; var lat by remember { mutableIntStateOf(s.measuredLatency) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(C.Bg).systemBarsPadding().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), onClick = onBack); Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge) }
        Panel(title = stringResource(R.string.language)) { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Chip("العربية", s.language == "ar") { onLanguage("ar") }; Chip("Français", s.language == "fr") { onLanguage("fr") } } }
        Panel(title = stringResource(R.string.recording)) {
            Text(stringResource(R.string.count_in), style = MaterialTheme.typography.bodySmall); Chips(listOf(0, 1, 2), count, { if (it == 0) stringResource(R.string.none) else stringResource(R.string.bars_n, it) }) { count = it; s.countIn = it }
            Fader(stringResource(R.string.input_gain), gain, -12f..24f, num(gain, 1, true) + " dB") { gain = it; vm.changeInputGain(it) }
        }
        Panel(title = stringResource(R.string.sync)) {
            Note(stringResource(R.string.sync_help)); Text(if (lat >= 0) stringResource(R.string.measured, lat * 1000 / SR) else stringResource(R.string.not_measured), color = C.Ember, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Primary(stringResource(R.string.measure)) { mic { vm.calibrate { lat = it } } }; if (lat >= 0) Secondary(stringResource(R.string.automatic)) { s.measuredLatency = -1; lat = -1 } }
            Fader(stringResource(R.string.nudge), nudge.toFloat(), -150f..150f, "$nudge ms", ltr = true) { nudge = Math.round(it); s.nudgeMs = nudge }
        }
        Panel(title = stringResource(R.string.about)) { Ltr { Text("SIFOX RAP STUDIO ${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.Bold) }; Text(stringResource(R.string.developer)); Note(stringResource(R.string.about_text)); Note(stringResource(R.string.licences)) }
    } }
