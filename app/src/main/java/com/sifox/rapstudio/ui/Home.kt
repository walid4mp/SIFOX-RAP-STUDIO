package com.sifox.rapstudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sifox.rapstudio.R
import com.sifox.rapstudio.StudioViewModel
import com.sifox.rapstudio.audio.NOTE_NAMES
import com.sifox.rapstudio.library.STYLES
import com.sifox.rapstudio.model.ProjectStore
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun Home(vm: StudioViewModel, onSettings: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refreshProjects() }
    LazyColumn(Modifier.fillMaxSize().background(C.Bg).systemBarsPadding(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) { Ltr {
                    Text("SIFOX", fontSize = 46.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp, color = C.Red)
                    Text("RAP STUDIO", fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 9.sp, color = C.Text)
                } }
                IconBtn(Icons.Rounded.Settings, stringResource(R.string.settings), onClick = onSettings)
            }
        }
        item { Canvas(Modifier.fillMaxWidth().height(64.dp).padding(vertical = 6.dp)) {
            val n = 56; val w = size.width / n
            for (i in 0 until n) { val a = (abs(sin(i * 0.83f)) * 0.55f + abs(sin(i * 0.31f + 1f)) * 0.45f) * (1f - abs(i - n / 2f) / n)
                drawLine(if (i % 7 == 3) C.Red else C.Wine, Offset((i + .5f) * w, size.height * (.5f - a / 2)), Offset((i + .5f) * w, size.height * (.5f + a / 2)), w * .5f, StrokeCap.Round) } } }
        item { Primary(stringResource(R.string.new_project), Modifier.fillMaxWidth()) { creating = true } }
        item { Text(stringResource(R.string.my_projects), Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleMedium) }
        if (vm.projects.isEmpty()) item { Note(stringResource(R.string.no_projects)) }
        items(vm.projects, key = { it.project.id }) { ProjectRow(vm, it) }
    }
    if (creating) NewProject({ creating = false }) { n, s, v -> creating = false; vm.createProject(n, s, v) }
}

@Composable
private fun ProjectRow(vm: StudioViewModel, e: ProjectStore.Entry) {
    val p = e.project; var menu by remember { mutableStateOf(false) }; var rename by remember { mutableStateOf(false) }; var delete by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Panel).border(1.dp, C.Line, RoundedCornerShape(12.dp)).clickable { vm.openProject(p.id) }.padding(start = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Note("${STYLES[p.style.coerceIn(STYLES.indices)].name} · ${p.bpm.toInt()} BPM · ${NOTE_NAMES[p.key]} · ${fmtTime(e.seconds * 48000L)}")
            Note(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.updated)))
        }
        Box { IconBtn(Icons.Rounded.MoreVert, stringResource(R.string.more)) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                val copyName = stringResource(R.string.copy_of, p.name)
                DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { menu = false; rename = true })
                DropdownMenuItem({ Text(stringResource(R.string.duplicate)) }, { menu = false; vm.duplicateProject(p.id, copyName) })
                DropdownMenuItem({ Text(stringResource(R.string.delete), color = C.Ember) }, { menu = false; delete = true })
            } }
    }
    if (rename) NameDialog(stringResource(R.string.rename), p.name, { rename = false }) { vm.renameProject(p.id, it) }
    if (delete) Confirm(stringResource(R.string.delete_project_q, p.name), stringResource(R.string.delete), { delete = false }) { vm.deleteProject(p.id) }
}

@Composable
private fun NewProject(onDismiss: () -> Unit, onCreate: (String, Int, String) -> Unit) {
    var name by remember { mutableStateOf("") }; var style by remember { mutableIntStateOf(0) }; val vocal = stringResource(R.string.vocal_n, 1)
    AlertDialog(onDismiss, { TextButton({ onCreate(name, style, vocal) }) { Text(stringResource(R.string.create)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.new_project)) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.project_name)) }, singleLine = true)
            Text(stringResource(R.string.rap_style), style = MaterialTheme.typography.titleMedium)
            STYLES.forEachIndexed { i, s -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (i == style) C.Wine else C.Raised).clickable { style = i }.padding(12.dp)) {
                Text(s.name, Modifier.weight(1f), fontWeight = FontWeight.Bold); Text("${s.bpm.toInt()} BPM", color = C.Dim) } }
        } })
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) { var v by remember { mutableStateOf(initial) }
    AlertDialog(onDismiss, { TextButton({ if (v.isNotBlank()) onOk(v.trim()); onDismiss() }) { Text(stringResource(R.string.ok)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(title) }, text = { OutlinedTextField(v, { v = it.take(60) }, singleLine = true) }) }

@Composable
fun Confirm(text: String, action: String, onDismiss: () -> Unit, onOk: () -> Unit) =
    AlertDialog(onDismiss, { TextButton({ onOk(); onDismiss() }) { Text(action, color = C.Ember) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } }, text = { Text(text) })
