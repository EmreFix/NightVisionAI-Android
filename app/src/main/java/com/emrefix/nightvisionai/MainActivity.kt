package com.emrefix.nightvisionai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NightVisionAndroidScreen()
        }
    }
}

@Composable
fun NightVisionAndroidScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember { CameraController(context) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var showHUD by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var showReticle by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (granted) {
            controller.startCamera(lifecycleOwner)
        }
    }

    LaunchedEffect(hasCameraPermission) {
        if (hasCameraPermission) {
            controller.startCamera(lifecycleOwner)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(Unit) {
        onDispose { controller.release() }
    }

    val hudAccent = when (controller.selectedFilter) {
        NVGFilter.GREEN -> Color(0xFF33FF59)
        NVGFilter.WHITE -> Color(0xFFBFF0FF)
        NVGFilter.RED -> Color(0xFFFF4040)
        NVGFilter.NORMAL -> Color.White
    }
    val targetColor = when (controller.selectedFilter) {
        NVGFilter.GREEN -> Color.Red
        NVGFilter.WHITE -> Color(0xFFFF8800)
        NVGFilter.RED -> Color.Cyan
        NVGFilter.NORMAL -> Color.Green
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { showHUD = !showHUD }
    ) {
        if (!hasCameraPermission) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("KAMERA İZNİ GEREKLİ", color = hudAccent, fontFamily = FontFamily.Monospace)
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(containerColor = hudAccent, contentColor = Color.Black)
                ) {
                    Text("İZİN VER", fontWeight = FontWeight.Bold)
                }
            }
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val frame = controller.processedBitmap
                if (frame != null) {
                    Image(
                        bitmap = frame.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )

                    if (controller.enableVisionAI && controller.detectedBoxes.isNotEmpty()) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            controller.detectedBoxes.forEach { box ->
                                val left = box.left * size.width
                                val top = box.top * size.height
                                val w = (box.right - box.left) * size.width
                                val h = (box.bottom - box.top) * size.height
                                drawRoundRect(
                                    color = targetColor,
                                    topLeft = Offset(left, top),
                                    size = Size(w, h),
                                    cornerRadius = CornerRadius(12f, 12f),
                                    style = Stroke(width = 3f)
                                )
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "SİSTEM BAŞLATILIYOR...",
                            color = hudAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        if (showReticle) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color = targetColor.copy(alpha = 0.45f), radius = 110f, center = c, style = Stroke(2f))
                drawLine(targetColor.copy(alpha = 0.75f), Offset(c.x - 32f, c.y), Offset(c.x + 32f, c.y), 2f)
                drawLine(targetColor.copy(alpha = 0.75f), Offset(c.x, c.y - 32f), Offset(c.x, c.y + 32f), 2f)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = controller.stealthDim.coerceIn(0f, 0.88f)))
        )

        if (showHUD) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 38.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .border(1.dp, hudAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "MOD:${controller.performanceMode.label}",
                            color = hudAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        if (controller.enableVisionAI) {
                            Text(
                                "HD:${controller.detectedHumanCount}",
                                color = if (controller.detectedHumanCount == 0) hudAccent else targetColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    when {
                                        controller.torchEnabled -> Color.Yellow
                                        controller.autoTorchEnabled -> hudAccent.copy(alpha = 0.85f)
                                        else -> Color.Black.copy(alpha = 0.55f)
                                    }
                                )
                                .border(1.dp, hudAccent.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                .clickable { controller.toggleAutoTorch() }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Icon(
                                    imageVector = if (controller.torchEnabled) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                                    contentDescription = null,
                                    tint = if (controller.torchEnabled || controller.autoTorchEnabled) Color.Black else hudAccent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (controller.torchEnabled) "${(controller.torchLevel * 100).toInt()}%" else "A",
                                    color = if (controller.torchEnabled || controller.autoTorchEnabled) Color.Black else hudAccent,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        HudPill("∞", controller.infinityFocusLocked, hudAccent) {
                            controller.infinityFocusLocked = !controller.infinityFocusLocked
                            controller.savePrefs()
                        }
                        HudPill(controller.performanceMode.label, controller.performanceMode != PerformanceMode.ECO, hudAccent) {
                            controller.cyclePerformanceMode()
                        }
                        HudPill("AE", controller.autoExposure, hudAccent) {
                            controller.autoExposure = !controller.autoExposure
                            controller.savePrefs()
                        }
                        HudPill("AI", controller.enableVisionAI, hudAccent) {
                            controller.enableVisionAI = !controller.enableVisionAI
                            controller.savePrefs()
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showSettings) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.80f))
                                .border(1.dp, hudAccent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SettingSlider(
                                label = "FENER",
                                valueText = if (controller.torchEnabled) "${(controller.torchLevel * 100).toInt()}%" else if (controller.autoTorchEnabled) "OTO" else "KAPALI",
                                value = controller.torchLevel,
                                range = 0.01f..1.0f,
                                accent = if (controller.torchEnabled) Color.Yellow else hudAccent,
                                onValueChange = { controller.setManualTorchLevel(it) }
                            )
                            SettingSlider(
                                label = "BOOST",
                                valueText = String.format("+%.1f", controller.digitalBoost),
                                value = controller.digitalBoost,
                                range = 0.0f..2.5f,
                                accent = hudAccent,
                                onValueChange = { controller.digitalBoost = it }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "GİZLİLİK",
                                    color = hudAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.width(64.dp)
                                )
                                HudPill("OTO", controller.autoStealthDim, hudAccent) {
                                    controller.autoStealthDim = !controller.autoStealthDim
                                    controller.savePrefs()
                                }
                                Slider(
                                    value = controller.stealthDim,
                                    onValueChange = {
                                        controller.autoStealthDim = false
                                        controller.stealthDim = it.coerceIn(0f, 0.88f)
                                        controller.savePrefs()
                                    },
                                    valueRange = 0f..0.88f,
                                    colors = SliderDefaults.colors(thumbColor = hudAccent, activeTrackColor = hudAccent),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "${(controller.stealthDim * 100).toInt()}%",
                                    color = hudAccent,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.width(38.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AndroidLens.entries.forEach { lens ->
                                val active = controller.selectedLens == lens
                                Box(
                                    modifier = Modifier
                                        .height(30.dp)
                                        .clip(CircleShape)
                                        .background(if (active) hudAccent else Color.Black.copy(alpha = 0.65f))
                                        .border(1.dp, hudAccent.copy(alpha = 0.5f), CircleShape)
                                        .clickable { controller.switchLens(lens) }
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        lens.label,
                                        color = if (active) Color.Black else hudAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(if (showReticle) hudAccent else Color.Black.copy(alpha = 0.65f))
                                    .border(1.dp, hudAccent.copy(alpha = 0.5f), CircleShape)
                                    .clickable { showReticle = !showReticle },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "+",
                                    color = if (showReticle) Color.Black else hudAccent,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.68f))
                            .border(1.dp, hudAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        NVGFilter.entries.forEach { filter ->
                            val selected = controller.selectedFilter == filter
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) hudAccent else Color.Transparent)
                                    .clickable { controller.selectFilter(filter) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    filter.label,
                                    color = if (selected) Color.Black else hudAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (showSettings) hudAccent else Color.Black.copy(alpha = 0.5f))
                                .border(1.dp, hudAccent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .clickable { showSettings = !showSettings },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = if (showSettings) Color.Black else hudAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HudPill(label: String, isActive: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isActive) accent else Color.Black.copy(alpha = 0.55f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (isActive) Color.Black else accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun SettingSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            color = accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(64.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = valueText,
            color = accent,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(48.dp)
        )
    }
}
