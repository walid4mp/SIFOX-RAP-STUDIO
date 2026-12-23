package com.sifox.rapstudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sifox.rapstudio.R
import com.sifox.rapstudio.StudioViewModel
import com.sifox.rapstudio.model.Clip
import com.sifox.rapstudio.model.Edits
import com.sifox.rapstudio.model.Track
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

private val HEADER = 116.dp
private val LANE = 74.dp

private class View { var scroll by mutableFloatStateOf(0f); var pxPerSec by mutableFloatStateOf(0f); var width by mutableIntStateOf(1)
    val ppf get() = pxPerSec / 48000f
    fun x(frame: Long) = frame * ppf - scroll
    fun frame(x: Float) = ((x + scroll) / ppf).toLong().coerceAtLeast(0)
    fun drag(dx: Float) { scroll = (scroll - dx).coerceAtLeast(0f) }
    fun zoom(f: Float, anchor: Long) { val ax = x(anchor).coerceIn(0f, width.toFloat()); pxPerSec = (pxPerSec * f).coerceIn(8f, 1600f); scroll = (anchor * ppf - ax).coerceAtLeast(0f) }
}

@Composable
fun Tracks(vm: StudioViewModel, go: (Tab) -> Unit) = Ltr {
    val p = vm.project ?: return@Ltr; val density = LocalDensity.current
    val v = remember { View().apply { pxPerSec = with(density) { 34.dp.toPx() } } }
    LaunchedEffect(vm.playing) { if (vm.playing) snapshotFlow { vm.position }.collect { val x = v.x(it); if (x > v.width * 0.85f || x < 0) v.scroll = max(0f, it * v.ppf - v.width * 0.15f) } }
    val measurer = rememberTextMeasurer(); val vocal = stringResource(R.string.vocal_n, p.tracks.size + 1)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.height(30.dp)) {
            Row(Modifier.width(HEADER), horizontalArrangement = Arrangement.Center) {
                IconBtn(Icons.Rounded.ZoomOut, stringResource(R.string.zoom_out), Modifier.size(38.dp, 30.dp)) { v.zoom(1 / 1.5f, vm.position) }
                IconBtn(Icons.Rounded.ZoomIn, stringResource(R.string.zoom_in), Modifier.size(38.dp, 30.dp)) { v.zoom(1.5f, vm.position) }
                IconBtn(Icons.Rounded.GridOn, stringResource(R.string.snap), Modifier.size(38.dp, 30.dp), on = vm.snap) { vm.toggleSnap() }
            }
            val ruler = stringResource(R.string.ruler)
            Canvas(Modifier.weight(1f).fillMaxHeight().background(C.Panel).clipToBounds().onSizeChanged { v.width = it.width }.semantics { contentDescription = ruler }
                .pointerInput(p.bpm) { detectTapGestures { val f = v.frame(it.x); vm.seek(if (vm.snap) Edits.snap(vm.project!!, f) else f) } }
                .pointerInput(Unit) { hdrag { _, x -> vm.seek(v.frame(x)) } }) {
                val bar = p.framesPerBar * v.ppf; val every = max(1, ceil(34.dp.toPx() / bar).toInt()); var i = (v.scroll / bar).toInt() / every * every
                while (i * bar - v.scroll < size.width) { val x = (i * bar - v.scroll).toFloat(); drawLine(C.Line, Offset(x, 0f), Offset(x, size.height)); drawText(measurer, "${i + 1}", Offset(x + 5, 4.dp.toPx()), TextStyle(C.Dim, 11.sp)); i += every }
                playhead(vm, v)
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            BeatLane(vm, v) { go(Tab.DRUMS) }
            p.tracks.forEachIndexed { i, t -> key(t.id) { TrackRow(vm, v, t, i, measurer) { go(Tab.FX) } } }
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Secondary("+ " + stringResource(R.string.add_track)) { vm.addTrack(vocal) }
                val mic = rememberMic(vm)
                Chip(stringResource(R.string.monitor), vm.monitor) { if (vm.monitor) vm.setMonitoring(false) else mic { vm.setMonitoring(true) } }
                if (vm.monitor) Chip("FX", vm.monitorFx) { vm.changeMonitorFx(!vm.monitorFx) }
            }
            if (vm.monitor || vm.recording) Column(Modifier.padding(horizontal = 12.dp)) { Note(stringResource(R.string.input_level)); Meter({ vm.meters[0] }, Modifier.fillMaxWidth()) }
            if (p.tracks.all { it.clips.isEmpty() }) Note(stringResource(R.string.first_take_hint), Modifier.padding(16.dp))
        }
        ClipTools(vm)
    }
}

private fun DrawScope.playhead(vm: StudioViewModel, v: View) { val x = v.x(vm.position); if (x in 0f..size.width) drawLine(C.Ember, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx()) }
private fun DrawScope.grid(barPx: Float, beatPx: Float, scroll: Float) {
    val step = if (beatPx > 14.dp.toPx()) beatPx else if (barPx > 10.dp.toPx()) barPx else barPx * 4; var i = (scroll / step).toInt()
    while (i * step - scroll < size.width) { val x = i * step - scroll; val major = step != beatPx || i % 4 == 0; drawLine(if (major) C.Line else C.Raised, Offset(x, 0f), Offset(x, size.height)); i++ }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.hdrag(onStart: (Float) -> Unit = {}, onMove: (dx: Float, x: Float) -> Unit) = awaitEachGesture {
    val d = awaitFirstDown(requireUnconsumed = false); val s = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
    onStart(d.position.x); onMove(s.position.x - d.position.x, s.position.x); var last = s.position.x
    horizontalDrag(s.id) { it.consume(); onMove(it.position.x - last, it.position.x); last = it.position.x }
}

@Composable
private fun BeatLane(vm: StudioViewModel, v: View, open: () -> Unit) { val p = vm.project ?: return; val m = rememberTextMeasurer()
    Row(Modifier.height(46.dp).border(0.5.dp, C.Line)) {
        Row(Modifier.width(HEADER).fillMaxHeight().background(C.Panel).clickable(onClick = open).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.GridView, null, Modifier.size(18.dp), tint = C.Red); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.beat), fontWeight = FontWeight.Bold, fontSize = 13.sp) }
        Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds().pointerInput(Unit) { hdrag { dx, _ -> v.drag(dx) } }.pointerInput(Unit) { detectTapGestures { open() } }) {
            val w = (p.slotFrames * v.ppf).toFloat(); val n = p.arrangement.size; val total = if (p.loopArrangement) max(n, ceil(p.endFrames / p.slotFrames).toInt()) else n
            for (i in 0 until total) { val a = p.arrangement[i % n]; val x = i * w - v.scroll; if (a < 0 || x > size.width || x + w < 0) continue; val ghost = i >= n
                drawRoundRect(if (ghost) C.Raised else C.Wine, Offset(x + 1, 5f), Size(w - 2, size.height - 10), CornerRadius(8f))
                val pat = p.patterns[a]; for (h in pat.hits) if (h.step < p.steps) drawRect(if (ghost) C.Dim else C.Ember, Offset(x + w * h.step / p.steps, 10f + h.pad * (size.height - 20) / 12), Size(max(1.5f, w / p.steps * .6f), 2.5f))
                drawText(m, "ABCD"[a].toString(), Offset(x + 7, 7f), TextStyle(C.Text, 11.sp, FontWeight.Black)) }
            playhead(vm, v)
        }
    }
}

@Composable
private fun TrackRow(vm: StudioViewModel, v: View, t: Track, index: Int, m: androidx.compose.ui.text.TextMeasurer, openFx: () -> Unit) {
    val p = vm.project ?: return; val sel = t.id == vm.selectedTrack; var menu by remember { mutableStateOf(false) }; var rename by remember { mutableStateOf(false) }; var delete by remember { mutableStateOf(false) }
    Row(Modifier.height(LANE).border(0.5.dp, C.Line)) {
        Column(Modifier.width(HEADER).fillMaxHeight().background(if (sel) C.Raised else C.Panel).clickable { vm.selectTrack(t.id) }.padding(start = 8.dp, top = 5.dp, end = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(if (sel) C.Red else C.Line, RoundedCornerShape(5.dp))); Spacer(Modifier.width(6.dp))
                Text(t.name, Modifier.weight(1f), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Key("M", stringResource(R.string.mute), t.mute, C.Dim) { vm.edit { it.mapTrack(t.id) { x -> x.copy(mute = !x.mute) } } }
                Key("S", stringResource(R.string.solo), t.solo, C.Good) { vm.edit { it.mapTrack(t.id) { x -> x.copy(solo = !x.solo) } } }
                Box { IconBtn(Icons.Rounded.MoreHoriz, stringResource(R.string.more), Modifier.size(32.dp)) { vm.selectTrack(t.id); menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.effects)) }, { menu = false; openFx() })
                        DropdownMenuItem({ Text(stringResource(R.string.merge_all)) }, { menu = false; vm.mergeTrack() })
                        DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { menu = false; rename = true })
                        DropdownMenuItem({ Text(stringResource(R.string.delete), color = C.Ember) }, { menu = false; if (t.clips.isEmpty()) vm.edit { it.copy(tracks = it.tracks - t) } else delete = true })
                    } }
            }
            Meter({ vm.meters.getOrElse(9 + index) { 0f } }, Modifier.fillMaxWidth())
        }
        val live by rememberUpdatedState(t); val lane = stringResource(R.string.lane, t.name); var mode by remember { mutableIntStateOf(0) }; var grab by remember { mutableLongStateOf(0L) }
        Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds().semantics { contentDescription = lane }
            .pointerInput(t.id) { detectTapGestures { o -> val f = v.frame(o.x); val c = live.clips.lastOrNull { f in it.start until it.end }; vm.selectTrack(live.id); vm.selectClip(c?.id); vm.seek(if (vm.snap && c == null) Edits.snap(vm.project!!, f) else f) } }
            .pointerInput(t.id) { val edge = 22.dp.toPx()
                hdrag({ x -> val c = live.clips.firstOrNull { it.id == vm.selectedClip }
                    mode = if (c == null || vm.recording) 0 else { val a = v.x(c.start); val b = v.x(c.end); val e = minOf(edge, (b - a) / 3); when { abs(x - a) < e -> 1; abs(x - b) < e -> 2; x in a..b -> { grab = v.frame(x) - c.start; 3 }; else -> 0 } } }) { dx, x ->
                    val id = vm.selectedClip; if (mode == 0 || id == null) v.drag(dx) else { val f = v.frame(x)
                        vm.edit("drag$mode$id") { q -> fun s(a: Long) = if (vm.snap) Edits.snap(q, a, 0.25) else a
                            when (mode) { 1 -> Edits.trimStart(q, id, s(f)); 2 -> Edits.trimEnd(q, id, s(f), vm.fileLength(q.clip(id)!!.file)); else -> Edits.move(q, id, s(max(0, f - grab))) } } } } }) {
            grid((p.framesPerBar * v.ppf).toFloat(), (p.framesPerBeat * v.ppf).toFloat(), v.scroll)
            for (c in t.clips) clip(c, vm.peaks[c.file], v, c.id == vm.selectedClip, t.mute)
            if (vm.recording && sel) { val a = v.x(vm.recordStart); drawRoundRect(C.Red.copy(alpha = .45f), Offset(a, 6f), Size(max(2f, vm.recordedFrames * v.ppf), size.height - 12), CornerRadius(10f)) }
            playhead(vm, v)
        }
    }
    if (rename) NameDialog(stringResource(R.string.rename), t.name, { rename = false }) { n -> vm.edit { it.mapTrack(t.id) { x -> x.copy(name = n) } } }
    if (delete) Confirm(stringResource(R.string.delete_track_q, t.name), stringResource(R.string.delete), { delete = false }) { vm.edit { it.copy(tracks = it.tracks.filter { x -> x.id != t.id }) } }
}

private fun DrawScope.clip(c: Clip, peaks: FloatArray?, v: View, sel: Boolean, mute: Boolean) {
    val a = v.x(c.start); val b = v.x(c.end); if (b < 0 || a > size.width) return
    val top = 6f; val hgt = size.height - 12; val mid = top + hgt / 2
    drawRoundRect(if (mute) C.Raised else if (sel) Color(0xFF8E1022) else C.Wine, Offset(a, top), Size(b - a, hgt), CornerRadius(10f))
    if (peaks != null && peaks.isNotEmpty()) { val step = 3f; var x = max(0f, a); val spp = StudioViewModel.PEAK
        while (x < minOf(b, size.width)) { val o = c.offset + ((x - a) / v.ppf).toLong(); val i0 = (o / spp).toInt(); val i1 = ((o + step / v.ppf) / spp).toInt(); var pk = 0f; for (i in i0..i1) if (i in peaks.indices) pk = max(pk, peaks[i])
            val q = o - c.offset; var g = c.gain; if (q < c.fadeIn) g *= q.toFloat() / c.fadeIn; if (c.len - q < c.fadeOut) g *= (c.len - q).toFloat() / c.fadeOut
            val y = (pk * g).coerceAtMost(1f) * hgt * .48f + .7f; drawLine(if (mute) C.Dim else C.Text, Offset(x, mid - y), Offset(x, mid + y), 2f); x += step } }
    if (sel) { drawRoundRect(C.Ember, Offset(a, top), Size(b - a, hgt), CornerRadius(10f), Stroke(2.dp.toPx())); for (x in listOf(a + 5.dp.toPx(), b - 5.dp.toPx())) drawLine(C.Text, Offset(x, mid - 10.dp.toPx()), Offset(x, mid + 10.dp.toPx()), 3.dp.toPx()) }
}

@Composable
private fun ClipTools(vm: StudioViewModel) {
    val p = vm.project ?: return; val c = vm.selectedClip?.let(p::clip) ?: return; var fit by remember { mutableStateOf(false) }; var level by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(C.Panel).border(1.dp, C.Line).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
        Tool(Icons.Rounded.ContentCut, stringResource(R.string.split)) { vm.splitClip() }
        Tool(Icons.Rounded.Delete, stringResource(R.string.delete)) { vm.deleteClip() }
        Tool(Icons.Rounded.ContentCopy, stringResource(R.string.duplicate)) { vm.duplicateClip() }
        Tool(Icons.Rounded.Link, stringResource(R.string.merge)) { vm.mergeTrack() }
        Tool(Icons.Rounded.MusicNote, stringResource(R.string.fix_notes)) { vm.openPitch() }
        Tool(Icons.Rounded.AlignHorizontalLeft, stringResource(R.string.align)) { vm.alignClip() }
        Tool(Icons.Rounded.Speed, stringResource(R.string.fit_tempo)) { fit = true }
        Tool(Icons.AutoMirroredVolume, stringResource(R.string.level)) { level = true }
        if (p.tracks.size > 1) Tool(Icons.Rounded.SwapVert, stringResource(R.string.next_track)) { val i = p.tracks.indexOfFirst { it.id == vm.selectedTrack }; val to = p.tracks[(i + 1) % p.tracks.size].id; vm.edit { Edits.move(it, c.id, c.start, to) }; vm.selectClip(c.id) }
    }
    if (fit) FitDialog(vm) { fit = false }
    if (level) AlertDialog({ level = false }, { TextButton({ level = false }) { Text(stringResource(R.string.ok)) } }, title = { Text(stringResource(R.string.level)) }, text = { Column {
        val db = 20 * kotlin.math.log10(c.gain.coerceAtLeast(1e-3f))
        Fader(stringResource(R.string.clip_gain), db, -24f..18f, num(db, 1, true) + " dB") { g -> vm.edit("gain${c.id}") { Edits.update(it, c.id) { x -> x.copy(gain = Math.pow(10.0, g / 20.0).toFloat()) } } }
        val mx = (c.len / 48f / 2).coerceIn(1f, 5000f)
        Fader(stringResource(R.string.fade_in), c.fadeIn / 48f, 0f..mx, "${(c.fadeIn / 48)} ms") { f -> vm.edit("fi${c.id}") { Edits.update(it, c.id) { x -> x.copy(fadeIn = (f * 48).toLong()) } } }
        Fader(stringResource(R.string.fade_out), c.fadeOut / 48f, 0f..mx, "${(c.fadeOut / 48)} ms") { f -> vm.edit("fo${c.id}") { Edits.update(it, c.id) { x -> x.copy(fadeOut = (f * 48).toLong()) } } }
    } })
}
private val Icons.AutoMirroredVolume get() = Icons.Rounded.GraphicEq

@Composable
private fun FitDialog(vm: StudioViewModel, onDismiss: () -> Unit) { val p = vm.project ?: return; var bpm by remember { mutableStateOf("") }; var none by remember { mutableStateOf(false) }; val v = bpm.replace(',', '.').toFloatOrNull()
    AlertDialog(onDismiss, { TextButton({ vm.stretchClip(v!!); onDismiss() }, enabled = v != null && v in 40f..260f && p.bpm / v in 0.4f..2.5f) { Text(stringResource(R.string.apply)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.fit_tempo)) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note(stringResource(R.string.fit_help, num(p.bpm, 1)))
            OutlinedTextField(bpm, { bpm = it.take(6) }, label = { Text(stringResource(R.string.source_bpm)) }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Chip(stringResource(R.string.detect), false) { vm.detectBpm { none = it == 0f; if (it > 0) bpm = num(it, 2) } }
                Chip("×2", false) { v?.let { bpm = num(it * 2, 2) } }; Chip("÷2", false) { v?.let { bpm = num(it / 2, 2) } } }
            if (none) Note(stringResource(R.string.no_pulse))
        } }) }
