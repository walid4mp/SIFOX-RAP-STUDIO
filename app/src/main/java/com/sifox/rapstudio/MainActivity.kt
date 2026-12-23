package com.sifox.rapstudio

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sifox.rapstudio.ui.BusyOverlay
import com.sifox.rapstudio.ui.C
import com.sifox.rapstudio.ui.ExportedDialog
import com.sifox.rapstudio.ui.Home
import com.sifox.rapstudio.ui.SettingsScreen
import com.sifox.rapstudio.ui.SifoxTheme
import com.sifox.rapstudio.ui.Studio
import com.sifox.rapstudio.ui.Tab
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

class MainActivity : ComponentActivity() {
    private val vm: StudioViewModel by viewModels()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Settings(base).localized(base))
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val bar = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT); enableEdgeToEdge(bar, bar)
        setContent {
            SifoxTheme { App(vm) { vm.settings.language = it; recreate() } }
            LaunchedEffect(vm.playing) { if (vm.playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
    }
    override fun onStart() { super.onStart(); vm.onForeground() }
    override fun onStop() { if (!isChangingConfigurations) vm.onBackground(); super.onStop() }
}

@Composable
fun App(vm: StudioViewModel, initial: Tab = Tab.TRACKS, onLanguage: (String) -> Unit) {
    var settings by rememberSaveable { mutableStateOf(false) }; val snack = remember { SnackbarHostState() }; val res = LocalContext.current.resources
    LaunchedEffect(Unit) { snapshotFlow { vm.message }.filterNotNull().collectLatest { m -> vm.message = null; snack.showSnackbar(res.getString(m.text, *m.args), duration = SnackbarDuration.Long) } }
    Surface(Modifier.fillMaxSize(), color = C.Bg) { Box {
        when { settings -> SettingsScreen(vm, onLanguage) { settings = false }; vm.project != null -> Studio(vm, initial) { settings = true }; else -> Home(vm) { settings = true } }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 130.dp)) { Snackbar(it, containerColor = C.Raised, contentColor = C.Text) }
        BusyOverlay(vm); ExportedDialog(vm)
    } }
}
