package com.example.qpblur

import android.os.Bundle
import android.widget.Toast
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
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
        val initialHideBatteryPercent = preferences.getBoolean("hide_battery_percent", false)
        val initialPanelAnimation = preferences.getBoolean("panel_animation", false)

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
                var hideBatteryPercent by remember { mutableStateOf(initialHideBatteryPercent) }
                var panelAnimation by remember { mutableStateOf(initialPanelAnimation) }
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
                        Header()
                        QuickPanelPreview(value = blurValue)
                        BlurIntensityCard(
                            value = blurValue,
                            onValueChange = { newValue ->
                                blurValue = newValue
                                preferences.edit().putInt("blur_percent", newValue).apply()
                            }
                        )
                        BatteryPercentCard(
                            enabled = hideBatteryPercent,
                            onEnabledChange = { enabled ->
                                hideBatteryPercent = enabled
                                preferences.edit().putBoolean("hide_battery_percent", enabled).apply()
                            }
                        )
                        PanelAnimationCard(
                            enabled = panelAnimation,
                            onEnabledChange = { enabled ->
                                panelAnimation = enabled
                                preferences.edit().putBoolean("panel_animation", enabled).apply()
                            }
                        )
                        RestartCard(onRun = { showRestartDialog = true })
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
                                preferences.edit().putInt("blur_percent", blurValue).putBoolean("hide_battery_percent", hideBatteryPercent).putBoolean("panel_animation", panelAnimation).commit()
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
private fun Header() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(15.dp),
            color = Accent.copy(alpha = 0.13f),
            modifier = Modifier.size(52.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = Accent,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "QPBlurSet",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 27.sp,
                lineHeight = 31.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Quick Panel Blur Settings",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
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
            .height(208.dp)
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
private fun BlurIntensityCard(value: Int, onValueChange: (Int) -> Unit) {
    SoftCard {
        Column(modifier = Modifier.fillMaxWidth()) {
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
            Slider(
                value = value.toFloat(),
                onValueChange = { onValueChange(it.roundToInt().coerceIn(0, 250)) },
                valueRange = 0f..250f,
                steps = 249,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .graphicsLayer { scaleY = 1.45f }
            )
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
private fun BatteryPercentCard(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    SoftCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Battery Icon", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Hide percentage digits inside the One UI battery icon. Other status bar icons remain unchanged.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
    }
}


@Composable
private fun PanelAnimationCard(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    SoftCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Panel Animation", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Use smooth Pixel-inspired easing when the Quick Panel opens or closes. One UI layout and controls stay unchanged.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
    }
}

@Composable
private fun RestartCard(onRun: () -> Unit) {
    SoftCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Apply Settings",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(13.dp))
            Text(
                text = "Applying changes will restart SystemUI to refresh the Quick Panel. Save all work first.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = onRun,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(9.dp))
                Text(
                    text = "Apply & Restart SystemUI",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }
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
