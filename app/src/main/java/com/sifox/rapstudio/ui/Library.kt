package com.sifox.rapstudio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sifox.rapstudio.R
import com.sifox.rapstudio.StudioViewModel
import com.sifox.rapstudio.library.LoopPart
import com.sifox.rapstudio.library.STYLES

@Composable
fun Library(vm: StudioViewModel) { var tab by remember { mutableIntStateOf(0) }; var style by remember { mutableIntStateOf(vm.project?.style ?: 0) }; val s = STYLES[style]
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.importAudio(u) } }; var replace by remember { mutableStateOf<Int?>(null) }; var assign by remember { mutableStateOf<Int?>(null) }
    val slot = "ABCD"[vm.patternIndex].toString()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Beats", "Loops", "Samples").forEachIndexed { i, n -> Chip(n, tab == i, Modifier.weight(1f)) { tab = i } }; Chip(stringResource(R.string.my_files), tab == 3, Modifier.weight(1f)) { tab = 3 } } }
        if (tab < 3) item { Chips(STYLES.indices.toList(), style, { STYLES[it].name }) { style = it } }
        when (tab) {
            0 -> { item { Note(stringResource(R.string.beats_help, slot)) }
                s.beats.forEachIndexed { i, b -> item(key = "b$style$i") { Panel { Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(b.name, fontWeight = FontWeight.Bold); Note("${s.name} · ${s.bpm.toInt()} BPM") }; Preview(vm) { vm.previewLoop(style, i, null) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Primary(stringResource(R.string.use_beat, slot), Modifier.weight(1f)) { if (vm.project!!.patterns[vm.patternIndex].isEmpty) vm.applyBeat(style, i) else replace = i }
                        Secondary(stringResource(R.string.as_audio), Modifier.weight(1f)) { vm.addLoopAsAudio(style, i, null, b.name) } } } } } }
            1 -> { item { Note(stringResource(R.string.loops_help, slot)) }
                s.beats.forEachIndexed { i, b -> LoopPart.entries.forEach { part -> item(key = "l$style$i$part") { val n = b.name + " · " + stringResource(when (part) { LoopPart.DRUMS -> R.string.drums; LoopPart.BASS -> R.string.bass; LoopPart.LEAD -> R.string.melody })
                    Panel { Row(verticalAlignment = Alignment.CenterVertically) { Text(n, Modifier.weight(1f), fontWeight = FontWeight.Bold); Preview(vm) { vm.previewLoop(style, i, part) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Secondary(stringResource(R.string.into_pattern, slot), Modifier.weight(1f)) { vm.applyLoop(style, i, part) }; Secondary(stringResource(R.string.as_audio), Modifier.weight(1f)) { vm.addLoopAsAudio(style, i, part, n) } } } } } } }
            2 -> { item { Note(stringResource(R.string.samples_help)) }
                PAD_NAMES.forEachIndexed { i, n -> item(key = "s$style$i") { Panel { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(n, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    IconBtn(Icons.Rounded.PlayArrow, stringResource(R.string.play)) { vm.previewSample(style, i) } ; Chip(stringResource(R.string.to_pad), false) { assign = i }; Chip(stringResource(R.string.to_track), false) { vm.addSampleAsAudio(style, i, "$n ${s.name}") } } } } } }
            else -> item { Panel(title = stringResource(R.string.import_title)) { Note(stringResource(R.string.import_help)); Primary(stringResource(R.string.import_pick), Modifier.fillMaxWidth()) { pick.launch(arrayOf("audio/*")) } } }
        }
    }
    replace?.let { i -> Confirm(stringResource(R.string.replace_pattern_q, slot), stringResource(R.string.replace), { replace = null }) { vm.applyBeat(style, i) } }
    assign?.let { a -> AlertDialog({ assign = null }, {}, title = { Text(stringResource(R.string.choose_pad)) }, text = { LazyColumn { items(PAD_NAMES.size) { k -> TextButton({ vm.assignSample(style, a, k); assign = null }, Modifier.fillMaxWidth()) { Text(PAD_NAMES[k], color = C.Text) } } } }) }
}

@Composable
private fun Preview(vm: StudioViewModel, play: () -> Unit) = Row { IconBtn(Icons.Rounded.PlayArrow, stringResource(R.string.play), onClick = play); IconBtn(Icons.Rounded.Stop, stringResource(R.string.stop)) { vm.stopPreview() } }
