package io.github.adyan5786.phantompad.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Paint
import android.graphics.Typeface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.adyan5786.phantompad.BuildConfig
import io.github.adyan5786.phantompad.core.pad.ControllerTouchTracker
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadTouchMath
import io.github.adyan5786.phantompad.core.pad.WideControllerLayout
import io.github.adyan5786.phantompad.core.pad.XboxControllerLayout
import io.github.adyan5786.phantompad.core.stats.LinkStatsCalculator
import io.github.adyan5786.phantompad.core.stats.LinkStatsSnapshot
import io.github.adyan5786.phantompad.core.stats.UNKNOWN_HOST_LOAD
import kotlinx.coroutines.delay

@Composable
fun ControllerScreen(
    layoutId: LayoutId = LayoutId.WIDE,
    onPadStateChanged: (
        buttons: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
    ) -> Unit,
    onDisconnect: () -> Unit,
    linkStats: LinkStatsSnapshot = LinkStatsSnapshot.EMPTY,
    isActive: Boolean = true,
    isPausedIdle: Boolean = false,
    statusBanner: String? = null,
    onResumeFromIdle: () -> Unit = {},
    isDevBuild: Boolean = BuildConfig.DEBUG,
    trafficClassEf: Boolean = false,
    onTrafficClassToggled: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = context as? Activity

    var backHintVisible by remember { mutableStateOf(false) }
    var exitHolding by remember { mutableStateOf(false) }
    var exitProgress by remember { mutableFloatStateOf(0f) }

    BackHandler {
        backHintVisible = true
    }

    LaunchedEffect(backHintVisible) {
        if (backHintVisible) {
            delay(2_000L)
            backHintVisible = false
        }
    }

    LaunchedEffect(exitHolding) {
        if (!exitHolding) {
            exitProgress = 0f
            return@LaunchedEffect
        }
        val startMs = System.currentTimeMillis()
        while (exitHolding) {
            val elapsed = System.currentTimeMillis() - startMs
            exitProgress = (elapsed / 1_000f).coerceIn(0f, 1f)
            if (elapsed >= 1_000L) {
                exitHolding = false
                onDisconnect()
                break
            }
            delay(16L)
        }
    }

    DisposableEffect(activity, view) {
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }
        if (window != null && insetsController != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (window != null && insetsController != null) {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
                WindowCompat.setDecorFitsSystemWindows(window, true)
            }
            activity?.requestedOrientation = prevOrientation
        }
    }

    DisposableEffect(activity, isActive) {
        val window = activity?.window
        if (isActive) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val tracker = remember(layoutId) { ControllerTouchTracker(layoutId = layoutId) }
    var renderTick by remember { mutableIntStateOf(0) }
    var startPressed by remember { mutableStateOf(false) }
    var showStatsOverlay by remember { mutableStateOf(false) }
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    if (isDevBuild) {
        LaunchedEffect(startPressed) {
            if (startPressed) {
                delay(1_000L)
                showStatsOverlay = !showStatsOverlay
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgColor),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val updated = if (layoutId == LayoutId.WIDE) {
                        tracker.wideLayout.update(w, h)
                    } else {
                        tracker.layout.update(w, h)
                    }
                    if (updated) {
                        renderTick++
                    }
                }
                .pointerInput(isActive) {
                    if (!isActive) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val changes = event.changes
                            var changed = false
                            val prevGyro = tracker.gyroEnabled
                            for (i in 0 until changes.size) {
                                val c = changes[i]
                                val id = c.id.value
                                val wasPressed = c.previousPressed
                                val isPressed = c.pressed
                                val didChange = when {
                                    !wasPressed && isPressed ->
                                        tracker.onPointerDown(id, c.position.x, c.position.y)
                                    wasPressed && isPressed ->
                                        tracker.onPointerMove(id, c.position.x, c.position.y)
                                    wasPressed && !isPressed ->
                                        tracker.onPointerUp(id)
                                    else -> false
                                }
                                if (didChange) changed = true
                                c.consume()
                            }
                            if (tracker.gyroEnabled != prevGyro) {
                                renderTick++
                            }
                            if (changed) {
                                renderTick++
                                val nowStartPressed = (tracker.buttons and PadButtons.START) != 0
                                if (nowStartPressed != startPressed) {
                                    startPressed = nowStartPressed
                                }
                                onPadStateChanged(
                                    tracker.buttons,
                                    tracker.leftX,
                                    tracker.leftY,
                                    tracker.rightX,
                                    tracker.rightY,
                                    tracker.leftTrigger,
                                    tracker.rightTrigger,
                                )
                            }
                        }
                    }
                },
        ) {
            // Reading renderTick inside DrawScope ensures Canvas redraws only when touch state changes.
            @Suppress("UNUSED_VARIABLE")
            val tick = renderTick
            if (layoutId == LayoutId.WIDE) {
                drawWideLayout(tracker.wideLayout, tracker, labelPaint)
            } else {
                val layout = tracker.layout
                if (layout.width <= 0f || layout.height <= 0f) return@Canvas

                val buttons = tracker.buttons
                drawTriggerRect(layout.ltLeft, layout.ltTop, layout.ltRight, layout.ltBottom, "LT", tracker.leftTrigger > 0, labelPaint)
                drawTriggerRect(layout.lbLeft, layout.lbTop, layout.lbRight, layout.lbBottom, "LB", (buttons and PadButtons.LB) != 0, labelPaint)
                drawTriggerRect(layout.rtLeft, layout.rtTop, layout.rtRight, layout.rtBottom, "RT", tracker.rightTrigger > 0, labelPaint)
                drawTriggerRect(layout.rbLeft, layout.rbTop, layout.rbRight, layout.rbBottom, "RB", (buttons and PadButtons.RB) != 0, labelPaint)

                drawTriggerRect(layout.backLeft, layout.backTop, layout.backRight, layout.backBottom, "BACK", (buttons and PadButtons.BACK) != 0, labelPaint)
                drawTriggerRect(layout.startLeft, layout.startTop, layout.startRight, layout.startBottom, "START", (buttons and PadButtons.START) != 0, labelPaint)

                drawStick(layout.leftStickCx, layout.leftStickCy, layout.stickRadius, tracker.leftX, tracker.leftY, "L", labelPaint)
                drawStick(layout.rightStickCx, layout.rightStickCy, layout.stickRadius, tracker.rightX, tracker.rightY, "R", labelPaint)
                drawDpad(layout, buttons)

                drawFaceButton(layout.aCx, layout.aCy, layout.abxyRadius, "A", ColorA, (buttons and PadButtons.A) != 0, labelPaint)
                drawFaceButton(layout.bCx, layout.bCy, layout.abxyRadius, "B", ColorB, (buttons and PadButtons.B) != 0, labelPaint)
                drawFaceButton(layout.xCx, layout.xCy, layout.abxyRadius, "X", ColorX, (buttons and PadButtons.X) != 0, labelPaint)
                drawFaceButton(layout.yCx, layout.yCy, layout.abxyRadius, "Y", ColorY, (buttons and PadButtons.Y) != 0, labelPaint)
            }
        }

        if (isPausedIdle) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC0D1117))
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val evt = awaitPointerEvent()
                                if (evt.changes.any { !it.previousPressed && it.pressed }) {
                                    evt.changes.forEach { it.consume() }
                                    onResumeFromIdle()
                                }
                            }
                        }
                    },
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .background(color = Color(0xE6161B22), shape = RoundedCornerShape(12.dp))
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                ) {
                    Text(
                        text = "Paused",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Touch anywhere to resume",
                        color = Color(0xFFB0BEC5),
                        fontSize = 14.sp,
                    )
                }
            }
        } else if (statusBanner != null) {
            Text(
                text = statusBanner,
                color = Color(0xFFE0E6ED),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .background(color = Color(0xCC0D1117), shape = RoundedCornerShape(6.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        if (backHintVisible) {
            Text(
                text = "Hold Exit to leave",
                color = Color(0xFFE0E6ED),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 64.dp)
                    .background(color = Color(0xCC0D1117), shape = RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .background(
                    color = if (exitHolding) ActiveFill else ControlFill,
                    shape = RoundedCornerShape(20.dp),
                )
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            exitHolding = true
                            tryAwaitRelease()
                            exitHolding = false
                        },
                    )
                }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            if (exitHolding) {
                CircularProgressIndicator(
                    progress = { exitProgress },
                    color = ActiveStroke,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Text(text = "Exit", color = Color(0xFFB0BEC5), fontSize = 11.sp)
            }
        }

        if (isDevBuild && showStatsOverlay) {
            DevStatsOverlay(
                stats = linkStats,
                trafficClassEf = trafficClassEf,
                onTrafficClassToggled = onTrafficClassToggled,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp),
            )
        }
    }
}

@Composable
private fun DevStatsOverlay(
    stats: LinkStatsSnapshot,
    trafficClassEf: Boolean,
    onTrafficClassToggled: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rttStr = LinkStatsCalculator.formatTenthsMs(stats.smoothedRttMs)
    val rawRttStr = LinkStatsCalculator.formatTenthsMs(stats.latestRttMs)
    val jitterStr = LinkStatsCalculator.formatTenthsMs(stats.jitterMs)
    val lossStr = LinkStatsCalculator.formatTenthsMs(stats.lossPct)
    val loadStr = if (stats.hostLoadPct == UNKNOWN_HOST_LOAD) "--" else "${stats.hostLoadPct}%"
    val totalWindow = stats.windowReceived + stats.windowLost

    Column(
        modifier = modifier
            .background(color = Color(0xB80D1117), shape = RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = "RTT $rttStr ms (raw $rawRttStr) | Jit $jitterStr ms",
            color = Color(0xFF80CBC4),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = "Loss $lossStr% (${stats.windowLost}/$totalWindow) | OOO ${stats.rxOutOfOrder} | Load $loadStr",
            color = Color(0xFFB0BEC5),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = "Traffic class: ${if (trafficClassEf) "EF" else "Off"} (tap)",
            color = if (trafficClassEf) Color(0xFF81C784) else Color(0xFFB0BEC5),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .clickable { onTrafficClassToggled(!trafficClassEf) }
                .padding(top = 2.dp),
        )
    }
}

private fun DrawScope.drawTriggerRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    label: String,
    pressed: Boolean,
    paint: Paint,
) {
    val w = right - left
    val h = bottom - top
    val radius = h * 0.25f
    drawRoundRect(
        color = if (pressed) ActiveFill else ControlFill,
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = CornerRadius(radius, radius),
    )
    drawRoundRect(
        color = if (pressed) ActiveStroke else ControlStroke,
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = CornerRadius(radius, radius),
        style = Stroke(width = 3f),
    )
    drawCenteredLabel(label, (left + right) * 0.5f, (top + bottom) * 0.5f, h * 0.42f, paint)
}

private fun DrawScope.drawStick(
    cx: Float,
    cy: Float,
    radius: Float,
    axisX: Short,
    axisY: Short,
    label: String,
    paint: Paint,
) {
    val active = axisX != 0.toShort() || axisY != 0.toShort()
    drawCircle(
        color = ControlFill,
        radius = radius,
        center = Offset(cx, cy),
    )
    drawCircle(
        color = if (active) ActiveStroke else ControlStroke,
        radius = radius,
        center = Offset(cx, cy),
        style = Stroke(width = 3f),
    )
    drawCircle(
        color = DeadzoneStroke,
        radius = radius * PadTouchMath.DEFAULT_STICK_DEADZONE,
        center = Offset(cx, cy),
        style = Stroke(width = 1.5f),
    )

    val maxTravel = radius * 0.58f
    val knobX = cx + (axisX.toFloat() / Short.MAX_VALUE.toFloat()) * maxTravel
    val knobY = cy - (axisY.toFloat() / Short.MAX_VALUE.toFloat()) * maxTravel
    val knobR = radius * 0.42f
    drawCircle(
        color = if (active) ActiveFill else KnobFill,
        radius = knobR,
        center = Offset(knobX, knobY),
    )
    drawCircle(
        color = if (active) ActiveStroke else ControlStroke,
        radius = knobR,
        center = Offset(knobX, knobY),
        style = Stroke(width = 2.5f),
    )
    drawCenteredLabel(label, knobX, knobY, knobR * 0.65f, paint)
}

private fun DrawScope.drawDpad(layout: XboxControllerLayout, buttons: Int) {
    val cx = layout.dpadCx
    val cy = layout.dpadCy
    val r = layout.dpadRadius
    drawCircle(color = ControlFill, radius = r, center = Offset(cx, cy))
    drawCircle(color = ControlStroke, radius = r, center = Offset(cx, cy), style = Stroke(width = 3f))

    val armLen = r * 0.44f
    val armWidth = r * 0.38f
    val innerOffset = r * 0.24f
    val corner = CornerRadius(8f, 8f)

    // Up arm
    drawRoundRect(
        color = if ((buttons and PadButtons.D_UP) != 0) ActiveStroke else KnobFill,
        topLeft = Offset(cx - armWidth * 0.5f, cy - innerOffset - armLen),
        size = Size(armWidth, armLen),
        cornerRadius = corner,
    )
    // Down arm
    drawRoundRect(
        color = if ((buttons and PadButtons.D_DOWN) != 0) ActiveStroke else KnobFill,
        topLeft = Offset(cx - armWidth * 0.5f, cy + innerOffset),
        size = Size(armWidth, armLen),
        cornerRadius = corner,
    )
    // Left arm
    drawRoundRect(
        color = if ((buttons and PadButtons.D_LEFT) != 0) ActiveStroke else KnobFill,
        topLeft = Offset(cx - innerOffset - armLen, cy - armWidth * 0.5f),
        size = Size(armLen, armWidth),
        cornerRadius = corner,
    )
    // Right arm
    drawRoundRect(
        color = if ((buttons and PadButtons.D_RIGHT) != 0) ActiveStroke else KnobFill,
        topLeft = Offset(cx + innerOffset, cy - armWidth * 0.5f),
        size = Size(armLen, armWidth),
        cornerRadius = corner,
    )
}

private fun DrawScope.drawFaceButton(
    cx: Float,
    cy: Float,
    radius: Float,
    label: String,
    accent: Color,
    pressed: Boolean,
    paint: Paint,
) {
    drawCircle(
        color = if (pressed) accent else ControlFill,
        radius = radius,
        center = Offset(cx, cy),
    )
    drawCircle(
        color = accent,
        radius = radius,
        center = Offset(cx, cy),
        style = Stroke(width = if (pressed) 5f else 3f),
    )
    drawCenteredLabel(label, cx, cy, radius * 0.85f, paint)
}

private fun DrawScope.drawCenteredLabel(
    text: String,
    cx: Float,
    cy: Float,
    textSizePx: Float,
    paint: Paint,
) {
    paint.textSize = textSizePx
    val yOffset = -(paint.descent() + paint.ascent()) * 0.5f
    drawContext.canvas.nativeCanvas.drawText(text, cx, cy + yOffset, paint)
}

private fun DrawScope.drawWideLayout(
    wide: WideControllerLayout,
    tracker: ControllerTouchTracker,
    paint: Paint,
) {
    if (wide.width <= 0f || wide.height <= 0f) return
    val buttons = tracker.buttons
    val widgets = wide.widgets
    for (i in widgets.indices) {
        val w = widgets[i]
        val l = wide.leftPx(i)
        val t = wide.topPx(i)
        val r = wide.rightPx(i)
        val b = wide.bottomPx(i)
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f
        val radius = kotlin.math.min(r - l, b - t) * 0.48f

        when (w.action) {
            XboxControllerLayout.CONTROL_LT ->
                drawTriggerRect(l, t, r, b, "LT", tracker.leftTrigger > 0, paint)
            XboxControllerLayout.CONTROL_LB ->
                drawTriggerRect(l, t, r, b, "LB", (buttons and PadButtons.LB) != 0, paint)
            XboxControllerLayout.CONTROL_RB ->
                drawTriggerRect(l, t, r, b, "RB", (buttons and PadButtons.RB) != 0, paint)
            XboxControllerLayout.CONTROL_RT ->
                drawTriggerRect(l, t, r, b, "RT", tracker.rightTrigger > 0, paint)
            XboxControllerLayout.CONTROL_GYRO_TOGGLE -> {
                val label = if (tracker.gyroEnabled) "GYRO ON" else "GYRO"
                drawTriggerRect(l, t, r, b, label, tracker.gyroEnabled, paint)
            }
            XboxControllerLayout.CONTROL_DPAD_UP ->
                drawTriggerRect(l, t, r, b, "▲", (buttons and PadButtons.D_UP) != 0, paint)
            XboxControllerLayout.CONTROL_DPAD_DOWN ->
                drawTriggerRect(l, t, r, b, "▼", (buttons and PadButtons.D_DOWN) != 0, paint)
            XboxControllerLayout.CONTROL_DPAD_LEFT ->
                drawTriggerRect(l, t, r, b, "◀", (buttons and PadButtons.D_LEFT) != 0, paint)
            XboxControllerLayout.CONTROL_DPAD_RIGHT ->
                drawTriggerRect(l, t, r, b, "▶", (buttons and PadButtons.D_RIGHT) != 0, paint)
            XboxControllerLayout.CONTROL_START ->
                drawTriggerRect(l, t, r, b, "▶", (buttons and PadButtons.START) != 0, paint)
            XboxControllerLayout.CONTROL_BACK ->
                drawTriggerRect(l, t, r, b, "◀", (buttons and PadButtons.BACK) != 0, paint)
            XboxControllerLayout.CONTROL_LS_CLICK ->
                drawTriggerRect(l, t, r, b, "LS", (buttons and PadButtons.L_STICK) != 0, paint)
            XboxControllerLayout.CONTROL_RS_CLICK ->
                drawTriggerRect(l, t, r, b, "RS", (buttons and PadButtons.R_STICK) != 0, paint)
            XboxControllerLayout.CONTROL_A ->
                drawFaceButton(cx, cy, radius, "A", ColorA, (buttons and PadButtons.A) != 0, paint)
            XboxControllerLayout.CONTROL_B ->
                drawFaceButton(cx, cy, radius, "B", ColorB, (buttons and PadButtons.B) != 0, paint)
            XboxControllerLayout.CONTROL_X ->
                drawFaceButton(cx, cy, radius, "X", ColorX, (buttons and PadButtons.X) != 0, paint)
            XboxControllerLayout.CONTROL_Y ->
                drawFaceButton(cx, cy, radius, "Y", ColorY, (buttons and PadButtons.Y) != 0, paint)
            XboxControllerLayout.CONTROL_LEFT_STICK ->
                drawStick(wide.leftStickCx, wide.leftStickCy, wide.stickRadius, tracker.leftX, tracker.leftY, "L", paint)
            XboxControllerLayout.CONTROL_RIGHT_STICK ->
                drawStick(wide.rightStickCx, wide.rightStickCy, wide.stickRadius, tracker.rightX, tracker.rightY, "R", paint)
        }
    }
}

private val BgColor = Color(0xFF101419)
private val ControlFill = Color(0xFF1F2733)
private val KnobFill = Color(0xFF2E3A4A)
private val ControlStroke = Color(0xFF4A5A70)
private val DeadzoneStroke = Color(0xFF344152)
private val ActiveFill = Color(0xFF2E5E4E)
private val ActiveStroke = Color(0xFF5CE0A8)
private val ColorA = Color(0xFF43A047)
private val ColorB = Color(0xFFE53935)
private val ColorX = Color(0xFF1E88E5)
private val ColorY = Color(0xFFFDD835)
