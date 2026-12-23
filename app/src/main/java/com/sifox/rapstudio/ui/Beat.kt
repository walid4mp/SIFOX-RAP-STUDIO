package com.sifox.rapstudio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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
import com.sifox.rapstudio.audio.Native
import com.sifox.rapstudio.audio.noteName
import com.sifox.rapstudio.library.STYLES
import com.sifox.rapstudio.model.Edits
import com.sifox.rapstudio.model.Hit
import com.sifox.rapstudio.model.Note
import com.sifox.rapstudio.model.PadSound
import com.sifox.rapstudio.model.Pattern
import com.sifox.rapstudio.model.Project
import kotlin.math.abs

val PAD_NAMES = listOf("Kick", "Snare", "Clap", "Hi-Hat", "Open Hat", "Rim", "Tom", "Conga", "Derbouka D", "Derbouka T", "Karkabou", "Crash")

private fun StudioViewModel.editPattern(key: String? = null, f: (Pattern) -> Pattern) = edit(key) { p -> p.copy(patterns = p.patterns.mapIndexed { i, x -> if (i == patternIndex) f(x) else x }) }

/** Step (fractional) inside the pattern being edited, or -1 when that pattern is not sounding. */
private fun playStep(vm: StudioViewModel, p: Project): Float {
    if (!vm.playing || vm.position < 0) return -1f; val slot = (vm.position / p.slotFrames).toInt()
    if (!p.loopArrangement && slot >= p.arrangement.size) return -1f
    return if (p.arrangement[slot % p.arrangement.size] == vm.patternIndex) ((vm.position % p.slotFrames) / p.framesPerStep).toFloat() else -1f
}

@Composable
private fun PatternBar(vm: StudioViewModel) { val p = vm.project ?: return; var copy by remember { mutableStateOf<Pattern?>(null) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.pattern), color = C.Dim, fontSize = 12.sp)
        for (i in 0 until Project.PATTERNS) Chip("ABCD"[i].toString(), i == vm.patternIndex) { vm.patternIndex = i }
        Chip(stringResource(R.string.copy), false) { copy = p.patterns[vm.patternIndex] }
        copy?.let { c -> Chip(stringResource(R.string.paste), false) { vm.editPattern { c } } }
        Chip(stringResource(R.string.clear), false) { vm.editPattern { Pattern() } }
    } }

@Composable
fun Drums(vm: StudioViewModel) {
    val p = vm.project ?: return; val pat = p.patterns[vm.patternIndex]; var brush by remember { mutableIntStateOf(0) }; var pad by remember { mutableStateOf<Int?>(null) }; val m = rememberTextMeasurer()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PatternBar(vm)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.hit_type), color = C.Dim, fontSize = 12.sp)
            listOf(stringResource(R.string.hit_normal), stringResource(R.string.hit_accent), stringResource(R.string.hit_soft), "×2", "×3", "×4").forEachIndexed { i, s -> Chip(s, brush == i) { brush = i } }
        }
        Ltr { Row(Modifier.clip(RoundedCornerShape(10.dp)).background(C.Panel)) {
            Column { PAD_NAMES.forEachIndexed { i, n -> val hit = stringResource(R.string.play_pad, n)
                Row(Modifier.width(98.dp).height(38.dp).padding(1.dp).clip(RoundedCornerShape(5.dp)).background(C.Raised), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).fillMaxHeight().pointerInput(i) { awaitEachGesture { awaitFirstDown(); vm.hitPad(i); waitForUpOrCancellation() } }.semantics { contentDescription = hit }.padding(start = 7.dp), contentAlignment = Alignment.CenterStart) {
                        Text(n, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, color = if (p.pads[i].file != null) C.Good else C.Text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    val opt = stringResource(R.string.pad_settings, n)
                    Box(Modifier.width(24.dp).fillMaxHeight().clickable { pad = i }.semantics { contentDescription = opt }, contentAlignment = Alignment.Center) { Text("⋮", color = C.Dim) }
                } } }
            val live by rememberUpdatedState(pat); val grid = stringResource(R.string.drum_grid)
            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                Canvas(Modifier.size(28.dp * p.steps, 38.dp * PAD_NAMES.size).semantics { contentDescription = grid }.pointerInput(p.steps, vm.patternIndex, brush) { detectTapGestures { o ->
                    val s = (o.x / 28.dp.toPx()).toInt(); val r = (o.y / 38.dp.toPx()).toInt(); if (s !in 0 until p.steps || r !in PAD_NAMES.indices) return@detectTapGestures
                    val new = when (brush) { 1 -> Hit(s, r, 125); 2 -> Hit(s, r, 50); 3 -> Hit(s, r, 95, 2); 4 -> Hit(s, r, 95, 3); 5 -> Hit(s, r, 95, 4); else -> Hit(s, r, 96) }
                    val old = live.hits.firstOrNull { it.step == s && it.pad == r }
                    // tapping with the same brush removes the hit, a different brush changes it
                    val same = old != null && (old.rolls == new.rolls && (old.rolls > 1 || abs(old.vel - new.vel) < 15))
                    vm.editPattern { x -> x.copy(hits = x.hits.filterNot { it.step == s && it.pad == r } + if (same) emptyList() else listOf(new)) }
                    if (!same && !vm.playing) vm.hitPad(r)
                } }) {
                    val w = 28.dp.toPx(); val h = 38.dp.toPx(); val g = 2.dp.toPx(); val now = playStep(vm, p)
                    for (r in PAD_NAMES.indices) for (s in 0 until p.steps) drawRoundRect(if (now.toInt() == s && now >= 0) C.Line else if ((s / 4) % 2 == 0) C.Raised else Color(0xFF161317), Offset(s * w + g, r * h + g), Size(w - 2 * g, h - 2 * g), CornerRadius(6f))
                    for (x in pat.hits) if (x.step < p.steps) { val o = Offset(x.step * w + g, x.pad * h + g); val z = Size(w - 2 * g, h - 2 * g)
                        drawRoundRect(if (x.vel > 110) C.Ember else C.Red.copy(alpha = .35f + .65f * x.vel / 127f), o, z, CornerRadius(6f)); if (x.rolls > 1) drawText(m, "×${x.rolls}", Offset(o.x + 7, o.y + 14), TextStyle(Color.White, 11.sp, FontWeight.Black)) }
                    for (b in 1 until p.patternBars) drawLine(C.Dim, Offset(b * 16 * w, 0f), Offset(b * 16 * w, size.height), 2f)
                }
            }
        } }
        Panel(title = stringResource(R.string.kit)) {
            Chips(STYLES.indices.toList(), p.kit, { STYLES[it].name }) { k -> vm.edit { it.copy(kit = k) } }
            Fader(stringResource(R.string.swing), p.swing, 0f..0.7f, pct(p.swing)) { s -> vm.edit("swing") { it.copy(swing = s) } }
            Text(stringResource(R.string.pattern_length), style = MaterialTheme.typography.bodySmall)
            Chips(listOf(1, 2, 4), p.patternBars, { stringResource(R.string.bars_n, it) }) { b -> vm.edit { Edits.setPatternBars(it, b) } }
        }
        Panel(title = stringResource(R.string.arrangement)) {
            Note(stringResource(R.string.arrangement_help))
            Ltr { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                p.arrangement.forEachIndexed { i, a -> Chip(if (a < 0) "–" else "ABCD"[a].toString(), a >= 0) { vm.edit { q -> q.copy(arrangement = q.arrangement.mapIndexed { k, x -> if (k == i) (if (x >= Project.PATTERNS - 1) -1 else x + 1) else x }) } } }
                Chip("+", false) { vm.edit { it.copy(arrangement = it.arrangement + vm.patternIndex) } }
                if (p.arrangement.size > 1) Chip("−", false) { vm.edit { it.copy(arrangement = it.arrangement.dropLast(1)) } }
            } }
            Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.loop_beat), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); Toggle(p.loopArrangement, stringResource(R.string.loop_beat)) { on -> vm.edit { it.copy(loopArrangement = on) } } }
        }
    }
    pad?.let { PadDialog(vm, it) { pad = null } }
}

@Composable
private fun PadDialog(vm: StudioViewModel, i: Int, onDismiss: () -> Unit) { val p = vm.project ?: return; val d = p.pads[i]
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.importAudio(u, i) } }
    fun set(f: (PadSound) -> PadSound) { vm.edit("pad$i") { q -> q.copy(pads = q.pads.mapIndexed { k, x -> if (k == i) f(x) else x }) } }
    AlertDialog(onDismiss, { TextButton(onDismiss) { Text(stringResource(R.string.ok)) } }, title = { Text(PAD_NAMES[i]) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Fader(stringResource(R.string.volume), d.gain, 0f..1.4f, pct(d.gain)) { v -> set { it.copy(gain = v) } }
        Fader(stringResource(R.string.tune), d.semis, -12f..12f, num(d.semis, 1, true)) { v -> set { it.copy(semis = v) } }
        Fader(stringResource(R.string.pan), d.pan, -1f..1f, num(d.pan, 2, true), ltr = true) { v -> set { it.copy(pan = v) } }
        Secondary(stringResource(R.string.own_sound), Modifier.fillMaxWidth()) { pick.launch(arrayOf("audio/*")) }
        if (d.file != null) Secondary(stringResource(R.string.kit_sound), Modifier.fillMaxWidth()) { set { it.copy(file = null) } }
        Secondary(stringResource(R.string.play), Modifier.fillMaxWidth()) { vm.hitPad(i) }
    } }) }

private val BASS_NAMES = listOf("808", "Sub", "Reese", "Pluck Bass")
private val LEAD_NAMES = listOf("E-Piano", "Bell", "Gasba", "Strings", "Synth Lead", "Guitar", "Rai Synth")

@Composable
fun Piano(vm: StudioViewModel) {
    val p = vm.project ?: return; var bass by remember { mutableStateOf(true) }; var len by remember { mutableIntStateOf(4) }; val ch = if (bass) 1 else 2
    val low = if (bass) 24 else 48; val rows = if (bass) 32 else 40; val high = low + rows - 1
    val pat = p.patterns[vm.patternIndex]; val notes = if (bass) pat.bass else pat.lead
    fun set(key: String? = null, f: (List<Note>) -> List<Note>) = vm.editPattern(key) { if (bass) it.copy(bass = f(it.bass)) else it.copy(lead = f(it.lead)) }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PatternBar(vm)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Chip("Bass", bass) { bass = true }; Chip(stringResource(R.string.melody), !bass) { bass = false } }
        if (bass) Chips(BASS_NAMES.indices.toList(), p.bassInst, { BASS_NAMES[it] }) { i -> vm.edit { it.copy(bassInst = i) } }
        else Chips(LEAD_NAMES.indices.toList(), p.leadInst - 4, { LEAD_NAMES[it] }) { i -> vm.edit { it.copy(leadInst = i + 4) } }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.note_length), color = C.Dim, fontSize = 12.sp)
            listOf(1 to "1/16", 2 to "1/8", 4 to "1/4", 8 to "1/2", 16 to "1").forEach { (n, s) -> Chip(s, len == n) { len = n } } }
        Ltr { Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(C.Panel)) {
            val vs = rememberScrollState(); val inScale = remember(p.key, p.scale) { BooleanArray(12) { abs(Native.snap(60f + it, p.key, p.scale) - 60 - it) < 0.05f } }
            LaunchedEffect(bass) { vs.scrollTo((vs.maxValue * if (bass) .55f else .45f).toInt()) }
            Column(Modifier.verticalScroll(vs).width(44.dp)) { for (n in high downTo low) { val black = n % 12 in listOf(1, 3, 6, 8, 10); val nm = noteName(n)
                Box(Modifier.fillMaxWidth().height(24.dp).padding(bottom = 1.dp).background(if (black) Color(0xFF1A171B) else Color(0xFFD9D2CF)).semantics { contentDescription = nm }.pointerInput(n, ch) { awaitEachGesture { awaitFirstDown(); vm.note(ch, n, true); waitForUpOrCancellation(); vm.note(ch, n, false) } }, contentAlignment = Alignment.CenterEnd) {
                    if (n % 12 == 0 || n % 12 == p.key) Text(nm, Modifier.padding(end = 3.dp), color = if (black) C.Ember else C.Wine, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold) } } }
            val live by rememberUpdatedState(notes); val roll = stringResource(R.string.piano_roll)
            Box(Modifier.weight(1f).verticalScroll(vs).horizontalScroll(rememberScrollState())) {
                Canvas(Modifier.size(30.dp * p.steps, 24.dp * rows).semantics { contentDescription = roll }
                    .pointerInput(p.steps, bass, len, vm.patternIndex) { val w = 30.dp.toPx(); val h = 24.dp.toPx()
                        fun hit(o: Offset): Note? { val n = high - (o.y / h).toInt(); val t = o.x / w * 24; return live.lastOrNull { it.note == n && t >= it.tick && t < it.tick + it.len } }
                        detectTapGestures { o -> val e = hit(o); if (e != null) set { l -> l - e } else { val s = (o.x / w).toInt(); val n = high - (o.y / h).toInt(); if (s < p.steps && n in low..high) { set { it + Note(s * 24, minOf(len, p.steps - s) * 24, n) }; if (!vm.playing) vm.tapNote(ch, n) } } } }
                    .pointerInput(p.steps, bass, vm.patternIndex) { val w = 30.dp.toPx(); val h = 24.dp.toPx()
                        awaitEachGesture { val d = awaitFirstDown(requireUnconsumed = false); val n = high - (d.position.y / h).toInt(); val t = d.position.x / w * 24
                            var cur = live.lastOrNull { it.note == n && t >= it.tick && t < it.tick + it.len } ?: return@awaitEachGesture
                            val orig = cur; val resize = (cur.tick + cur.len) / 24f * w - d.position.x < 11.dp.toPx() && cur.len > 24 || (cur.tick + cur.len) / 24f * w - d.position.x < 8.dp.toPx(); var moved = false
                            while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; if (!e.pressed) { if (moved) e.consume(); break }
                                val dx = e.position.x - d.position.x; val dy = e.position.y - d.position.y; if (!moved && dx * dx + dy * dy < viewConfiguration.touchSlop * viewConfiguration.touchSlop) continue
                                moved = true; e.consume(); val ds = Math.round(dx / w); val next = if (resize) orig.copy(len = (orig.len + ds * 24).coerceIn(24, p.steps * 24 - orig.tick)) else orig.copy(tick = (orig.tick + ds * 24).coerceIn(0, p.steps * 24 - 24), note = (orig.note - Math.round(dy / h)).coerceIn(low, high))
                                if (next != cur) { val c0 = cur; set("note$bass") { l -> l - c0 + next }; if (next.note != cur.note && !vm.playing) { vm.note(ch, cur.note, false); vm.note(ch, next.note, true) }; cur = next } }
                            vm.note(ch, cur.note, false) } }) {
                    val w = 30.dp.toPx(); val h = 24.dp.toPx(); val now = playStep(vm, p)
                    for (r in 0 until rows) { val n = high - r; drawRect(if (n % 12 == p.key) Color(0xFF2A1218) else if (inScale[n % 12]) C.Raised else Color(0xFF100E11), Offset(0f, r * h), Size(size.width, h - 1)) }
                    for (s in 0..p.steps) drawLine(if (s % 16 == 0) C.Dim else if (s % 4 == 0) C.Line else Color(0xFF231F24), Offset(s * w, 0f), Offset(s * w, size.height), if (s % 4 == 0) 2f else 1f)
                    for (x in notes) { if (x.note !in low..high || x.tick >= p.steps * 24) continue; val o = Offset(x.tick / 24f * w + 1, (high - x.note) * h + 1); val z = Size(x.len / 24f * w - 2, h - 3); drawRoundRect(C.Red.copy(alpha = .5f + .5f * x.vel / 127f), o, z, CornerRadius(5f)); drawRect(C.Ember, Offset(o.x + z.width - 5, o.y), Size(5f, z.height)) }
                    if (now >= 0) drawLine(C.Text, Offset(now * w, 0f), Offset(now * w, size.height), 3f)
                }
            }
        } }
        Note(stringResource(R.string.piano_help))
    }
}
