package com.sifox.rapstudio.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sifox.rapstudio.R
import com.sifox.rapstudio.StudioViewModel
import kotlin.math.ceil
import kotlin.math.floor

enum class Tab(val label: Int, val icon: ImageVector) {
    TRACKS(R.string.tab_tracks, Icons.Rounded.GraphicEq), DRUMS(R.string.tab_drums, Icons.Rounded.GridView), PIANO(R.string.tab_piano, Icons.Rounded.Piano),
    FX(R.string.tab_fx, Icons.Rounded.AutoFixHigh), MIX(R.string.tab_mix, Icons.Rounded.Tune), LIBRARY(R.string.tab_library, Icons.Rounded.LibraryMusic)
}

/** Runs [action] once the microphone permission is granted. */
@Composable
fun rememberMic(vm: StudioViewModel): (() -> Unit) -> Unit {
    val ctx = LocalContext.current; var next by remember { mutableStateOf<(() -> Unit)?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) next?.invoke() else vm.message = com.sifox.rapstudio.Message(R.string.mic_denied); next = null }
    return { a -> if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) a() else { next = a; ask.launch(Manifest.permission.RECORD_AUDIO) } }
}

@Composable
fun Studio(vm: StudioViewModel, initial: Tab = Tab.TRACKS, onSettings: () -> Unit) {
    val p = vm.project ?: return
    var tab by remember { mutableStateOf(initial) }; var export by remember { mutableStateOf(false) }; var tempo by remember { mutableStateOf(false) }
    BackHandler { if (vm.pitch != null) vm.closePitch() else if (tab != Tab.TRACKS) tab = Tab.TRACKS else vm.closeProject() }
    Column(Modifier.fillMaxSize().background(C.Bg).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), onClick = vm::closeProject)
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconBtn(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.undo), enabled = vm.canUndo, onClick = vm::undo)
            IconBtn(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.redo), enabled = vm.canRedo, onClick = vm::redo)
            IconBtn(Icons.Rounded.Save, stringResource(R.string.save), onClick = vm::saveNow)
            IconBtn(Icons.Rounded.IosShare, stringResource(R.string.export)) { export = true }
            IconBtn(Icons.Rounded.Settings, stringResource(R.string.settings), onClick = onSettings)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (vm.pitch != null) PitchEditor(vm) else when (tab) {
                Tab.TRACKS -> Tracks(vm) { tab = it }
                Tab.DRUMS -> Drums(vm)
                Tab.PIANO -> Piano(vm)
                Tab.FX -> Fx(vm)
                Tab.MIX -> Mix(vm)
                Tab.LIBRARY -> Library(vm)
            }
        }
        Transport(vm) { tempo = true }
        Row(Modifier.fillMaxWidth().background(C.Panel)) {
            Tab.entries.forEach { t -> val on = t == tab && vm.pitch == null
                Column(Modifier.weight(1f).clickable { if (vm.pitch != null) vm.closePitch(); tab = t }.semantics { selected = on; role = Role.Tab }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(t.icon, null, Modifier.size(22.dp), tint = if (on) C.Red else C.Dim)
                    Text(stringResource(t.label), color = if (on) C.Text else C.Dim, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } }
        }
    }
    if (export) ExportDialog(vm) { export = false }
    if (tempo) TempoDialog(vm) { tempo = false }
}

@Composable
private fun Transport(vm: StudioViewModel, onTempo: () -> Unit) {
    val p = vm.project ?: return; val mic = rememberMic(vm)
    Ltr { Row(Modifier.fillMaxWidth().background(C.Panel).border(1.dp, C.Line).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.width(84.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onTempo).padding(4.dp)) {
            val pos = vm.position
            if (vm.recording && pos < vm.recordStart) Text("−${ceil((vm.recordStart - pos) / p.framesPerBeat).toInt()}", color = C.Ember, fontWeight = FontWeight.Black, fontSize = 18.sp)
            else Text("${floor(pos / p.framesPerBar).toInt() + 1}.${floor(pos % p.framesPerBar / p.framesPerBeat).toInt() + 1}", fontFamily = FontFamily.Monospace, fontSize = 17.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(fmtTime(pos), fontFamily = FontFamily.Monospace, color = C.Dim, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1)
            Text("${num(p.bpm, if (p.bpm % 1f == 0f) 0 else 1)} BPM", color = C.Ember, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
        }
        IconBtn(Icons.Rounded.SkipPrevious, stringResource(R.string.to_start)) { vm.seek(0) }
        Box(Modifier.size(50.dp).clip(CircleShape).background(C.Raised).clickable { vm.play() }.semantics { role = Role.Button }, contentAlignment = Alignment.Center) {
            Icon(if (vm.playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, stringResource(if (vm.playing) R.string.stop else R.string.play), Modifier.size(30.dp)) }
        val rec = stringResource(if (vm.recording) R.string.stop_recording else R.string.record)
        Box(Modifier.size(58.dp).clip(CircleShape).border(3.dp, if (vm.recording) C.Ember else C.Wine, CircleShape).clickable { if (vm.recording) vm.stop() else mic { vm.record() } }.semantics { role = Role.Button; contentDescription = rec }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(if (vm.recording) 22.dp else 40.dp).clip(if (vm.recording) RoundedCornerShape(5.dp) else CircleShape).background(C.Red)) }
        IconBtn(Icons.Rounded.Repeat, stringResource(R.string.loop), on = vm.looping, onClick = vm::toggleLoop)
        IconBtn(Icons.Rounded.Timer, stringResource(R.string.metronome), on = vm.metronome, onClick = vm::toggleMetronome)
    } }
}
