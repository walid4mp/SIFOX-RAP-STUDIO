package com.sifox.rapstudio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object C {
    val Bg = Color(0xFF09080A); val Panel = Color(0xFF131114); val Raised = Color(0xFF1D1A1E); val Line = Color(0xFF322B30)
    val Red = Color(0xFFE5142E); val Ember = Color(0xFFFF5A4D); val Wine = Color(0xFF5C0A17); val Text = Color(0xFFF6F0EE); val Dim = Color(0xFFA69A9C)
    val Good = Color(0xFFE9C9A0)
}

@Composable
fun SifoxTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(primary = C.Red, onPrimary = Color.White, secondary = C.Ember, background = C.Bg, onBackground = C.Text, surface = C.Panel, onSurface = C.Text,
        surfaceVariant = C.Raised, onSurfaceVariant = C.Dim, outline = C.Line, error = C.Ember, surfaceContainerHigh = C.Panel, surfaceContainer = C.Panel, surfaceContainerHighest = C.Raised,
        secondaryContainer = C.Wine, onSecondaryContainer = C.Text),
    typography = Typography(
        titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Black, lineHeight = 28.sp), titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp), bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp), labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp)),
    content = content,
)

@Composable fun Ltr(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Panel).border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); trailing?.invoke(this) }
        content()
    }

@Composable fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = C.Dim, style = MaterialTheme.typography.bodySmall)

@Composable
fun Fader(label: String, value: Float, range: ClosedFloatingPointRange<Float>, text: String, modifier: Modifier = Modifier, enabled: Boolean = true, ltr: Boolean = false, onChange: (Float) -> Unit) =
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Ltr { Text(text, color = if (enabled) C.Ember else C.Dim, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold) } }
        val s = @Composable { Slider(value.coerceIn(range), onChange, Modifier.height(36.dp).semantics { contentDescription = label }, enabled = enabled, valueRange = range,
            colors = SliderDefaults.colors(thumbColor = C.Red, activeTrackColor = C.Red, inactiveTrackColor = C.Line)) }
        if (ltr) Ltr { s() } else s()
    }

@Composable
fun Toggle(on: Boolean, label: String, onChange: (Boolean) -> Unit) = Switch(on, onChange, Modifier.semantics { contentDescription = label },
    colors = SwitchDefaults.colors(checkedTrackColor = C.Red, checkedThumbColor = Color.White, uncheckedTrackColor = C.Raised, uncheckedBorderColor = C.Line, uncheckedThumbColor = C.Dim))

@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).background(if (on) C.Red else C.Raised).clickable(onClick = onClick).semantics { selected = on; role = Role.Button }.padding(horizontal = 14.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center) { Text(text, color = if (on) Color.White else C.Text, style = MaterialTheme.typography.bodySmall, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1) }

@Composable
fun <T> Chips(items: List<T>, selected: T?, label: @Composable (T) -> String, onSelect: (T) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { items.forEach { i -> Chip(label(i), i == selected) { onSelect(i) } } }

@Composable
fun Tool(icon: ImageVector, label: String, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Column(
    modifier.width(60.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled, onClick = onClick).semantics { role = Role.Button }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val c = if (!enabled) C.Line else if (on) C.Red else C.Text
    Icon(icon, null, Modifier.size(21.dp), tint = c); Text(label, color = c, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun IconBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled, onClick = onClick).semantics { contentDescription = label; role = Role.Button }, contentAlignment = Alignment.Center) {
    Icon(icon, null, Modifier.size(23.dp), tint = if (!enabled) C.Line else if (on) C.Red else C.Text)
}

/** M / S style square key. */
@Composable
fun Key(text: String, label: String, on: Boolean, color: Color = C.Red, onClick: () -> Unit) = Box(
    Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(if (on) color else C.Raised).clickable(onClick = onClick).semantics { contentDescription = label; selected = on; role = Role.Button }, contentAlignment = Alignment.Center) {
    Text(text, color = if (on) C.Bg else C.Dim, fontWeight = FontWeight.Black, fontSize = 12.sp)
}

@Composable
fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(onClick, modifier.heightIn(min = 48.dp), enabled, RoundedCornerShape(10.dp),
    ButtonDefaults.buttonColors(containerColor = C.Red, contentColor = Color.White, disabledContainerColor = C.Raised)) { Text(text, fontWeight = FontWeight.Bold) }

@Composable
fun Secondary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled, RoundedCornerShape(10.dp),
    border = BorderStroke(1.dp, C.Line), colors = ButtonDefaults.outlinedButtonColors(contentColor = C.Text), contentPadding = PaddingValues(horizontal = 14.dp)) { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }

@Composable
fun Meter(level: () -> Float, modifier: Modifier = Modifier) = Ltr { Spacer(modifier.height(5.dp).clip(RoundedCornerShape(3.dp)).background(C.Raised).drawBehind {
    val v = level(); val db = 20 * kotlin.math.log10(v.coerceAtLeast(1e-5f)); val f = ((db + 54f) / 54f).coerceIn(0f, 1f)
    drawRoundRect(Brush.horizontalGradient(listOf(C.Wine, C.Red, C.Good), endX = size.width), size = Size(size.width * f, size.height), cornerRadius = CornerRadius(3.dp.toPx()))
}) }

fun fmtTime(frames: Long): String { val s = frames.coerceAtLeast(0) / 48000.0; return "%d:%04.1f".format(java.util.Locale.ROOT, (s / 60).toInt(), s % 60) }
fun pct(v: Float) = "${(v * 100).toInt()}%"
fun num(v: Float, digits: Int = 1, plus: Boolean = false) = (if (plus) "%+.${digits}f" else "%.${digits}f").format(java.util.Locale.ROOT, v)
