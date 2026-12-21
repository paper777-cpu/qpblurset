package com.example.qpblur

import android.os.Bundle
import android.widget.Toast
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.roundToInt

private val Accent = Color(0xFF647DCB)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = getSharedPreferences("settings", MODE_PRIVATE)
        val initialValue = preferences.getInt("blur_percent", 70).coerceIn(0, 250)
        val initialBlurEnabled = preferences.getBoolean("blur_enabled", true)
        val initialShortcutEnabled = preferences.getBoolean("shortcut_enabled", true)
        val initialShortcutOpacity = preferences.getInt("shortcut_opacity_percent", 60).coerceIn(0, 100)
        val initialShortcutColor = preferences.getInt("shortcut_color", 0).coerceIn(0, 2)
        val initialShortcutEffect = preferences.getInt("shortcut_effect", 1).coerceIn(0, 2)

        setContent {
            val darkMode = isSystemInDarkTheme()
            val colors = if (darkMode) darkColorScheme(
                primary = Color(0xFF9EAEF2),
                onPrimary = Color(0xFF101A35),
                background = Color(0xFF101218),
                surface = Color(0xFF1C202A),
                onSurface = Color(0xFFE7E9F2),
                secondary = Color(0xFFB5BBD0),
                onSurfaceVariant = Color(0xFFB5B9C7),
                surfaceVariant = Color(0xFF303644)
            ) else lightColorScheme(
                primary = Accent,
                onPrimary = Color.White,
                background = Color(0xFFF4F5F9),
                surface = Color.White,
                onSurface = Color(0xFF202433),
                secondary = Accent,
                onSurfaceVariant = Color(0xFF777E90),
                surfaceVariant = Color(0xFFE9ECF8)
            )
            MaterialTheme(colorScheme = colors) {
                SideEffect {
                    val barColor = if (darkMode) android.graphics.Color.rgb(16, 18, 24)
                        else android.graphics.Color.rgb(244, 245, 249)
                    window.statusBarColor = barColor
                    window.navigationBarColor = barColor
                    window.decorView.systemUiVisibility = if (darkMode) 0 else
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                var blurValue by remember { mutableIntStateOf(initialValue) }
                var blurEnabled by remember { mutableStateOf(initialBlurEnabled) }
                var shortcutEnabled by remember { mutableStateOf(initialShortcutEnabled) }
                var shortcutOpacity by remember { mutableIntStateOf(initialShortcutOpacity) }
                var shortcutColor by remember { mutableIntStateOf(initialShortcutColor) }
                var shortcutEffect by remember { mutableIntStateOf(initialShortcutEffect) }
                var showRestartDialog by remember { mutableStateOf(false) }

                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Header(onRestart = { showRestartDialog = true })
                        QuickPanelPreview(value = blurValue)
                        ShortcutStyleCard(
                            enabled = shortcutEnabled,
                            onEnabledChange = { shortcutEnabled = it; preferences.edit().putBoolean("shortcut_enabled", it).apply() },
                            color = shortcutColor, effect = shortcutEffect, opacity = shortcutOpacity,
                            onColorChange = { shortcutColor = it; preferences.edit().putInt("shortcut_color", it).apply() },
                            onEffectChange = { shortcutEffect = it; preferences.edit().putInt("shortcut_effect", it).apply() },
                            onOpacityChange = { shortcutOpacity = it; preferences.edit().putInt("shortcut_opacity_percent", it).apply() }
                        )
                        BlurIntensityCard(
                            enabled = blurEnabled,
                            onEnabledChange = { blurEnabled = it; preferences.edit().putBoolean("blur_enabled", it).apply() },
                            value = blurValue,
                            onValueChange = { newValue ->
                                blurValue = newValue
                                preferences.edit().putInt("blur_percent", newValue).apply()
                            }
                        )
                        DescriptionCard()
                        Text(
                            text = "djx 갤럭시 A24",
                            color = Accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 8.dp)
                        )
                    }
                }

                if (showRestartDialog) {
                    AlertDialog(
                        onDismissRequest = { showRestartDialog = false },
                        title = { Text("Apply settings?") },
                        text = {
                            Text("Applying changes will restart SystemUI to refresh the Quick Panel. Save all work first.")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showRestartDialog = false
                                preferences.edit()
                                    .putInt("blur_percent", blurValue)
                                    .putBoolean("blur_enabled", blurEnabled)
                                    .putBoolean("shortcut_enabled", shortcutEnabled)
                                    .putInt("shortcut_opacity_percent", shortcutOpacity)
                                    .putInt("shortcut_color", shortcutColor)
                                    .putInt("shortcut_effect", shortcutEffect)
                                    .commit()
                                restartSystemUi()
                            }) {
                                Text("APPLY", color = Accent, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showRestartDialog = false }) {
                                Text("CANCEL", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                }
            }
        }
    }

    private fun restartSystemUi() {
        Toast.makeText(this, "Requesting SystemUI restart…", Toast.LENGTH_SHORT).show()
        Thread({
            var exitCode = -1
            var output = ""
            try {
                val command = "p=$(pidof com.android.systemui); if [ -z \"\$p\" ]; then exit 3; fi; kill -TERM \$p"
                val process = ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start()
                val result = StringBuilder()
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        result.append(line).append("\n")
                        line = reader.readLine()
                    }
                }
                exitCode = process.waitFor()
                output = result.toString().trim()
            } catch (error: Exception) {
                output = error.toString()
            }

            val code = exitCode
            val message = output
            runOnUiThread {
                if (code == 0) {
                    Toast.makeText(this, "SystemUI restart command sent.", Toast.LENGTH_LONG).show()
                } else {
                    val detail = if (code == 3) {
                        "SystemUI process was not found."
                    } else {
                        message.ifEmpty { "Root permission may have been denied." }
                    }
                    Toast.makeText(this, "Could not restart SystemUI: $detail", Toast.LENGTH_LONG).show()
                }
            }
        }, "QPBlurSet-SystemUI-Restart").start()
    }
}

@Composable
private fun Header(onRestart: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(15.dp),
            color = Accent.copy(alpha = 0.13f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(46.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "♦",
                    color = Accent,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "QPBlurSet",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 25.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Quick Panel Blur Settings",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        }

        Text(
            text = "↻",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 34.sp,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .clickable(onClick = onRestart)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun QuickPanelPreview(value: Int) {
    val darkModePreview = MaterialTheme.colorScheme.background == Color(0xFF101218)
    // Scale the module's 0–250 setting into a visible preview-only blur radius.
    // This affects only the wallpaper layer; the Quick Settings controls stay crisp.
    val previewBlurRadius = (value / 250f * 32f).dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(112.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(if (MaterialTheme.colorScheme.background == Color(0xFF101218)) Color(0xFF252B38) else Color(0xFF343A49))
    ) {
        Image(
            painter = painterResource(id = R.drawable.preview_wallpaper),
            contentDescription = "Quick Panel wallpaper preview",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .blur(previewBlurRadius)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (darkModePreview ) 0.28f else 0.12f))
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Text(
                text = "Live Preview · $value%",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.42f))
                    .padding(horizontal = 18.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun BlurIntensityCard(enabled: Boolean, onEnabledChange: (Boolean) -> Unit, value: Int, onValueChange: (Int) -> Unit) {
    SoftCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("QPBlur Value", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (enabled) "Feature enabled" else "Feature disabled", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                }
                Switch(checked = enabled, onCheckedChange = onEnabledChange)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Blur Intensity",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(7.dp))
            Surface(
                color = Accent.copy(alpha = 0.12f),
                shape = RoundedCornerShape(50),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(
                    text = "$value%",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 23.dp, vertical = 5.dp)
                )
            }
            Spacer(modifier = Modifier.height(7.dp))
            val sliderAccent = MaterialTheme.colorScheme.primary
            val sliderFraction = (value / 250f).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(50))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            onValueChange((offset.x / size.width * 250f).roundToInt().coerceIn(0, 250))
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            onValueChange((change.position.x / size.width * 250f).roundToInt().coerceIn(0, 250))
                        }
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .clip(RoundedCornerShape(50))
                        .background(sliderAccent.copy(alpha = 0.20f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(sliderFraction.coerceAtLeast(0.035f))
                        .height(26.dp)
                        .clip(RoundedCornerShape(50))
                        .background(sliderAccent)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("0%", "50%", "100%", "150%", "200%", "250%").forEach {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
            }
            Spacer(modifier = Modifier.height(13.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                PresetButton("Off", 0, value, onValueChange, Modifier.weight(1f))
                PresetButton("Subtle\n(40%)", 40, value, onValueChange, Modifier.weight(1f))
                PresetButton("Balanced\n(100%)", 100, value, onValueChange, Modifier.weight(1f))
                PresetButton("Max\n(250%)", 250, value, onValueChange, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PresetButton(
    label: String,
    preset: Int,
    current: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (current == preset) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onValueChange(preset) }
            .padding(horizontal = 3.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            textAlign = TextAlign.Center,
            fontWeight = if (current == preset) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}


@Composable
private fun ShortcutStyleCard(enabled: Boolean, onEnabledChange: (Boolean) -> Unit, color: Int, effect: Int, opacity: Int, onColorChange: (Int) -> Unit, onEffectChange: (Int) -> Unit, onOpacityChange: (Int) -> Unit) {
    val swatches = listOf(Color.Black, Color.White, Color(0xFF808080))
    val names = listOf("Black", "White", "Gray")
    val effects = listOf("Solid", "Translucent", "Blur")
    SoftCard { Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Lockscreen Shortcut", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(if (enabled) "Feature enabled" else "Feature disabled", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        }
        Switch(checked = enabled, onCheckedChange = onEnabledChange)
    }
        Spacer(Modifier.height(12.dp))
        Text("Background color", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            names.forEachIndexed { i, name -> Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (color == i) MaterialTheme.colorScheme.primary.copy(alpha = .18f) else MaterialTheme.colorScheme.surfaceVariant).clickable { onColorChange(i) }.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(13.dp).clip(RoundedCornerShape(50)).background(swatches[i]))
                    Text(name, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                }
            } }
        }
        Spacer(Modifier.height(14.dp))
        Text("Background effect", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            effects.forEachIndexed { i, name -> Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (effect == i) MaterialTheme.colorScheme.primary.copy(alpha = .18f) else MaterialTheme.colorScheme.surfaceVariant).clickable { onEffectChange(i) }.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Text(name, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = if (effect == i) FontWeight.Bold else FontWeight.Normal)
            } }
        }
        if (effect == 2) Text("Attempts Samsung native background blur; translucent tint is used if unavailable.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Opacity", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text(if (effect == 0) "100% · Solid" else "$opacity%", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        }
        Slider(value = opacity.toFloat(), onValueChange = { onOpacityChange(it.roundToInt().coerceIn(0,100)) }, valueRange = 0f..100f, steps = 99, enabled = effect != 0, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0% · Transparent", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            Text("100% · Opaque", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Box(Modifier.size(58.dp).clip(RoundedCornerShape(50)).background(swatches[color].copy(alpha = if (effect == 0) 1f else opacity / 100f))) }
        Text("${names[color]} · ${effects[effect]} · Restart SystemUI to apply", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    } }
}

@Composable
private fun DescriptionCard() {
    SoftCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "About QPBlurSet",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "QPBlurSet lets you customize the Quick Panel blur intensity on One UI. Adjust the blur to match your preference, preview the result instantly, and apply your changes with the restart button above.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
    }
}

@Composable
private fun SoftCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 3.dp,
                shape = RoundedCornerShape(24.dp),
                ambientColor = Color(0x180D1733),
                spotColor = Color(0x180D1733)
            ),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}
