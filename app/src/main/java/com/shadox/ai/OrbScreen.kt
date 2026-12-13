package com.shadox.ai

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

private fun palette(s: VoiceController.State): Pair<Color, Color> = when (s) {
    VoiceController.State.IDLE -> Color(0xFF8A4DFF) to Color(0xFF2F8BFF)
    VoiceController.State.LISTENING -> Color(0xFFB45CFF) to Color(0xFF22D3FF)
    VoiceController.State.THINKING -> Color(0xFF7A3CFF) to Color(0xFF3A6BFF)
    VoiceController.State.SPEAKING -> Color(0xFFC04DFF) to Color(0xFF35B6FF)
    VoiceController.State.ERROR -> Color(0xFFFF3377) to Color(0xFFFF6B3D)
}

@Composable
fun OrbScreen(vc: VoiceController, onOrbTap: () -> Unit) {
    val state = vc.state
    var showDiag by remember { mutableStateOf(false) }
    var greetOn by remember { mutableStateOf(vc.greetingEnabled()) }
    val target = palette(state)
    val a by animateColorAsState(target.first, tween(600), label = "colorA")
    val b by animateColorAsState(target.second, tween(600), label = "colorB")
    val level by animateFloatAsState(vc.level, tween(120), label = "level")

    val inf = rememberInfiniteTransition(label = "orb")
    val breathe by inf.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathe"
    )
    val spin by inf.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(9000, easing = LinearEasing)),
        label = "spin"
    )
    val spinFast by inf.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(1300, easing = LinearEasing)),
        label = "spinFast"
    )
    val wave by inf.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1900, easing = LinearOutSlowInEasing)),
        label = "wave"
    )
    val beat by inf.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(430, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "beat"
    )

    val scaleTarget = when (state) {
        VoiceController.State.IDLE -> 1f + 0.025f * breathe
        VoiceController.State.LISTENING -> 1.02f + 0.16f * level + 0.01f * breathe
        VoiceController.State.THINKING -> 0.97f + 0.03f * breathe
        VoiceController.State.SPEAKING -> 1f + 0.02f * beat + 0.14f * level
        VoiceController.State.ERROR -> 1f
    }
    val sc by animateFloatAsState(scaleTarget, tween(160), label = "scale")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding()
    ) {
        BasicText(
            text = "SHADOX",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp)
                .pointerInput(Unit) { detectTapGestures(onLongPress = { showDiag = !showDiag }) }
                .padding(12.dp),
            style = TextStyle(
                color = Color(0xFFB9A8FF),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 8.sp
            )
        )

        if (vc.notice.isNotEmpty()) {
            BasicText(
                text = vc.notice,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 32.dp, vertical = 56.dp),
                style = TextStyle(
                    color = if (state == VoiceController.State.ERROR) Color(0xFFFF8FA8) else Color(0xFF9C8FD0),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 420.dp)
                .fillMaxWidth(0.84f)
                .aspectRatio(1f)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val c = center
                val half = size.minDimension / 2f
                val body = half * 0.58f * sc

                // soft outer glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(a.copy(alpha = 0.50f), b.copy(alpha = 0.16f), Color.Transparent),
                        center = c,
                        radius = half
                    ),
                    radius = half,
                    center = c
                )

                // expanding waves while listening / speaking
                if (state == VoiceController.State.LISTENING || state == VoiceController.State.SPEAKING) {
                    for (i in 0..1) {
                        val p = (wave + i * 0.5f) % 1f
                        drawCircle(
                            color = b.copy(alpha = (1f - p) * 0.55f),
                            radius = body * (1.05f + 0.5f * p),
                            center = c,
                            style = Stroke(width = 2.5f)
                        )
                    }
                }

                // orb body
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFEDE4FF).copy(alpha = 0.92f),
                            a,
                            b.copy(alpha = 0.85f),
                            Color(0xFF07030F)
                        ),
                        center = Offset(c.x - body * 0.25f, c.y - body * 0.25f),
                        radius = body * 1.5f
                    ),
                    radius = body,
                    center = c
                )

                // thin crisp rim
                drawCircle(
                    color = a.copy(alpha = 0.65f),
                    radius = body,
                    center = c,
                    style = Stroke(width = 2f)
                )

                // slow rotating neon ring
                val ringW = max(2.5f, body * 0.035f)
                val rr = body * 1.14f
                rotate(degrees = spin, pivot = c) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(Color.Transparent, a, b, Color.Transparent),
                            center = c
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(c.x - rr, c.y - rr),
                        size = Size(rr * 2f, rr * 2f),
                        style = Stroke(width = ringW, cap = StrokeCap.Round)
                    )
                }

                // fast comet arc while thinking
                if (state == VoiceController.State.THINKING) {
                    val r2 = body * 1.26f
                    rotate(degrees = spinFast, pivot = c) {
                        drawArc(
                            color = b,
                            startAngle = 0f,
                            sweepAngle = 80f,
                            useCenter = false,
                            topLeft = Offset(c.x - r2, c.y - r2),
                            size = Size(r2 * 2f, r2 * 2f),
                            style = Stroke(width = ringW * 1.3f, cap = StrokeCap.Round)
                        )
                    }
                }

                // microphone glyph
                val micAlpha = if (state == VoiceController.State.THINKING) 0.45f else 0.94f
                val ink = Color.White.copy(alpha = micAlpha)
                val sw = max(3f, body * 0.05f)
                val capW = body * 0.17f
                val capTop = c.y - body * 0.36f
                val capH = body * 0.36f
                drawRoundRect(
                    color = ink,
                    topLeft = Offset(c.x - capW, capTop),
                    size = Size(capW * 2f, capH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(capW, capW),
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )
                val cr = body * 0.27f
                drawArc(
                    color = ink,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(c.x - cr, c.y - body * 0.30f),
                    size = Size(cr * 2f, cr * 2f),
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )
                drawLine(
                    color = ink,
                    start = Offset(c.x, c.y - body * 0.30f + cr * 2f),
                    end = Offset(c.x, c.y + body * 0.40f),
                    strokeWidth = sw,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = ink,
                    start = Offset(c.x - body * 0.12f, c.y + body * 0.40f),
                    end = Offset(c.x + body * 0.12f, c.y + body * 0.40f),
                    strokeWidth = sw,
                    cap = StrokeCap.Round
                )
            }

            // The tap target is exactly the circle: the whole orb is the button.
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxSize(0.62f)
                    .clip(CircleShape)
                    .semantics { contentDescription = "SHADOX voice orb" }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOrbTap
                    )
            )
        }

        // Diagnostics panel: long-press the SHADOX title to show or hide.
        if (showDiag) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp, start = 10.dp, end = 10.dp)
                    .fillMaxWidth()
                    .background(Color(0xEE000000))
                    .padding(10.dp)
            ) {
                BasicText(
                    text = "GREETING: ${if (greetOn) "ON" else "OFF"}  (tap to change)",
                    modifier = Modifier
                        .clickable {
                            greetOn = !greetOn
                            vc.setGreetingEnabled(greetOn)
                        }
                        .padding(vertical = 8.dp),
                    style = TextStyle(color = Color(0xFFB45CFF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                )
                BasicText(
                    text = "RUN TEST  (long-press SHADOX to close)",
                    modifier = Modifier
                        .clickable { vc.runSelfTest() }
                        .padding(vertical = 8.dp),
                    style = TextStyle(color = Color(0xFF22D3FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                )
                Diag.lines.takeLast(16).forEach { line ->
                    BasicText(
                        text = line,
                        style = TextStyle(
                            color = Color(0xFFCFC7F2),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            }
        }
    }
}
