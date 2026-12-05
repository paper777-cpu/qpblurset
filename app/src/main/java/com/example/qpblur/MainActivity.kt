package com.example.qpblur

import android.os.Bundle
import android.widget.Toast
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.roundToInt

private val PageBackground = Color(0xFFF4F5F9)
private val Accent = Color(0xFF535C87)
private val MainText = Color(0xFF202433)
private val SecondaryText = Color(0xFF777E90)
private val SoftWhite = Color(0xFFFFFFFF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(244, 245, 249)
        window.navigationBarColor = android.graphics.Color.rgb(244, 245, 249)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val preferences = getSharedPreferences("settings", MODE_PRIVATE)
        val initialValue = preferences.getInt("blur_percent", 70).coerceIn(0, 250)

        setContent {
            val colors = lightColorScheme(
                primary = Accent,
                onPrimary = Color.White,
                background = PageBackground,
                surface = SoftWhite,
                onSurface = MainText,
                secondary = Accent
            )
            MaterialTheme(colorScheme = colors) {
                var blurValue by remember { mutableIntStateOf(initialValue) }
                var showRestartDialog by remember { androidx.compose.runtime.mutableStateOf(false) }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = PageBackground
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(PageBackground)
                            .padding(horizontal = 22.dp, vertical = 30.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Header()

                        BlurIntensityCard(
                            value = blurValue,
                            onValueChange = { newValue ->
                                blurValue = newValue
                                preferences.edit().putInt("blur_percent", newValue).apply()
                            }
                        )

                        RestartCard(onRun = { showRestartDialog = true })

                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = "Changes are saved automatically. Restarting SystemUI may briefly refresh the status bar and Quick Panel.",
                            color = SecondaryText,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "ChatGPT X Github",
                            color = Accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "djx",
                            color = SecondaryText,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp)
                        )
                    }
                }

                if (showRestartDialog) {
                    AlertDialog(
                        onDismissRequest = { showRestartDialog = false },
                        title = { Text("Restart SystemUI?") },
                        text = {
                            Text("The Quick Panel and status bar may disappear briefly while Android restarts SystemUI. Continue?")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showRestartDialog = false
                                preferences.edit().putInt("blur_percent", blurValue).commit()
                                restartSystemUi()
                            }) {
                                Text("RUN", color = Accent, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showRestartDialog = false }) {
                                Text("CANCEL", color = SecondaryText)
                            }
                        },
                        containerColor = SoftWhite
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
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 8.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Accent.copy(alpha = 0.11f),
            modifier = Modifier.size(52.dp)
        ) {
            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = Accent,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Column {
            Text(
                text = "QPBlurSet",
                color = MainText,
                fontSize = 29.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Quick Panel Blur Settings",
                color = SecondaryText,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun BlurIntensityCard(
    value: Int,
    onValueChange: (Int) -> Unit
) {
    SoftCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Blur intensity",
                color = MainText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = "Adjust the Quick Panel background blur",
                color = SecondaryText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(22.dp))
            Surface(
                color = Accent.copy(alpha = 0.10f),
                shape = RoundedCornerShape(50),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(
                    text = "$value%",
                    color = Accent,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 25.dp, vertical = 8.dp)
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Slider(
                value = value.toFloat(),
                onValueChange = { onValueChange(it.roundToInt().coerceIn(0, 250)) },
                valueRange = 0f..250f,
                steps = 249,
                colors = SliderDefaults.colors(
                    thumbColor = Accent,
                    activeTrackColor = Accent,
                    inactiveTrackColor = Accent.copy(alpha = 0.18f),
                    activeTickColor = Color.White,
                    inactiveTickColor = Accent.copy(alpha = 0.35f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("0%", color = SecondaryText, fontSize = 12.sp)
                Spacer(modifier = Modifier.weight(1f))
                Text("250%", color = SecondaryText, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RestartCard(onRun: () -> Unit) {
    SoftCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Restart SystemUI",
                color = MainText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = "Apply the selected blur value by restarting the system interface.",
                color = SecondaryText,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            Spacer(modifier = Modifier.height(18.dp))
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
                androidx.compose.material3.Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.size(9.dp))
                Text(
                    text = "RUN",
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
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
        colors = CardDefaults.cardColors(containerColor = SoftWhite),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            content()
        }
    }
}
