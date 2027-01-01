package io.github.adyan5786.phantompad.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.math.roundToInt
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.adyan5786.phantompad.BuildConfig
import io.github.adyan5786.phantompad.core.input.CanvasInsets
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.MutableKeyEvent
import io.github.adyan5786.phantompad.core.input.MutableMouseState
import io.github.adyan5786.phantompad.core.input.OledBurnInShift
import io.github.adyan5786.phantompad.core.input.PcInputAccumulator
import io.github.adyan5786.phantompad.core.input.SafeInsets
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.protocol.KeyboardAction
import io.github.adyan5786.phantompad.core.protocol.MouseButtons
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.motion.LandscapeRotation
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.MotionPadPipeline
import io.github.adyan5786.phantompad.core.motion.PadOutputSink
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.stats.LinkStatsCalculator
import io.github.adyan5786.phantompad.core.stats.LinkStatsSnapshot
import io.github.adyan5786.phantompad.core.stats.UNKNOWN_HOST_LOAD
import kotlinx.coroutines.delay

@Composable
fun ControllerScreen(
    layoutId: LayoutId = LayoutId.WIDE,
    layoutDocument: LayoutDocument = BuiltinLayouts.forLayoutId(layoutId),
    onPadStateChanged: (
        buttons: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
        gyroX: Short,
        gyroY: Short,
        gyroZ: Short,
        accelX: Short,
        accelY: Short,
        accelZ: Short,
        motionFlags: Int,
    ) -> Unit,
    onDisconnect: () -> Unit,
    linkStats: LinkStatsSnapshot = LinkStatsSnapshot.EMPTY,
    isActive: Boolean = true,
    isPausedIdle: Boolean = false,
    statusBanner: String? = null,
    onResumeFromIdle: () -> Unit = {},
    isDevBuild: Boolean = BuildConfig.DEBUG,
    devOptionsUnlocked: Boolean = false,
    trafficClassEf: Boolean = true,
    onTrafficClassToggled: (Boolean) -> Unit = {},
    showHitboxes: Boolean = false,
    onShowHitboxesChanged: (Boolean) -> Unit = {},
    onPressHaptic: () -> Unit = {},
    refreshRateCapHz: Int = 60,
    motionPipeline: MotionPadPipeline? = null,
    motionConfig: MotionConfig = MotionConfig.OFF,
    motionOutput: MotionOutput = motionConfig.motionOutput,
    pcInputActive: Boolean = false,
    onKeyboardEvent: (action: Int, keyCode: Int, modifiers: Int) -> Unit = { _, _, _ -> },
    onMouseDelta: (dx: Int, dy: Int, scrollX: Int, scrollY: Int, buttons: Int) -> Unit = { _, _, _, _, _ -> },
    onMouseTap: (button: Int) -> Unit = {},
    onReleaseAllPcInput: () -> Unit = {},
    onRegisterHardwareKeyHandler: (((keyCode: Int, isDown: Boolean) -> Boolean)?) -> Unit = {},
    pcName: String = "",
    linkLabel: String = "LAN",
    statusLabel: String = "Connected",
    statusColor: Color = DesignColors.Success,
    allLayouts: List<LayoutDocument> = BuiltinLayouts.ALL,
    onLayoutSelected: (String) -> Unit = {},
    hasGyroSensor: Boolean = true,
    isMotionCompanion: Boolean = false,
    onToggleMotionCompanion: (Boolean) -> Unit = {},
    userExplicitlySetAutoDim: Boolean = false,
    onSelectMotionUiMode: (MotionUiMode) -> Unit = {},
    onRecenterMotion: () -> Unit = {},
    oledBurnInProtection: Boolean = true,
    autoDimTimeout: AutoDimTimeout = AutoDimTimeout.OFF,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    var backHintVisible by remember { mutableStateOf(false) }
    var overlayState by remember { mutableStateOf(PlayScreenOverlayState(lastActivityNs = System.nanoTime())) }
    val lastActivityNsRef = remember { longArrayOf(System.nanoTime()) }

    val dimController = remember(activity) {
        ScreenDimController { brightness ->
            val window = activity?.window ?: return@ScreenDimController
            val attrs = window.attributes
            attrs.screenBrightness = brightness
            window.attributes = attrs
        }
    }

    DisposableEffect(lifecycleOwner, dimController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                dimController.onPauseOrStop()
                if (overlayState.isDimmed) {
                    overlayState = overlayState.wakeFromDim(System.nanoTime())
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            dimController.onDispose()
        }
    }

    BackHandler {
        val (nextState, action) = overlayState.onBackPressed(System.nanoTime())
        overlayState = nextState
        when (action) {
            PlayBackAction.CloseDrawer -> lastActivityNsRef[0] = System.nanoTime()
            PlayBackAction.WakeDim -> {
                dimController.wake()
                lastActivityNsRef[0] = System.nanoTime()
            }
            PlayBackAction.ShowHint -> backHintVisible = true
        }
    }

    LaunchedEffect(backHintVisible) {
        if (backHintVisible) {
            delay(2_000L)
            backHintVisible = false
        }
    }

    LaunchedEffect(overlayState.isDimmed, dimController) {
        dimController.setDimmed(overlayState.isDimmed)
    }

    val dsuActive = isDsuOrientationActive(
        motionOutput = motionOutput,
        gyroMode = motionConfig.gyroMode,
        layoutOrientation = layoutDocument.orientation,
        isMotionCompanion = isMotionCompanion,
    )
    DisposableEffect(activity, view) {
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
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
    LaunchedEffect(activity, motionOutput, layoutDocument.orientation, dsuActive, isMotionCompanion) {
        activity?.requestedOrientation = controllerOrientationFor(
            motionOutput = motionOutput,
            layoutOrientation = layoutDocument.orientation,
            isDsuActive = dsuActive,
            isMotionCompanion = isMotionCompanion,
        )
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

    DisposableEffect(activity, refreshRateCapHz) {
        val window = activity?.window
        val prevRate = window?.attributes?.preferredRefreshRate ?: 0f
        if (window != null) {
            val attrs = window.attributes
            attrs.preferredRefreshRate = if (refreshRateCapHz > 0) refreshRateCapHz.toFloat() else 0f
            window.attributes = attrs
        }
        onDispose {
            if (window != null) {
                val attrs = window.attributes
                attrs.preferredRefreshRate = prevRate
                window.attributes = attrs
            }
        }
    }

    val rotationCache = remember(motionPipeline) {
        DisplayRotationCache { rotation ->
            motionPipeline?.setRotation(rotation)
        }
    }

    DisposableEffect(context, activity, motionPipeline, dsuActive, rotationCache) {
        if (dsuActive) {
            rotationCache.updateFromSurfaceRotation(Surface.ROTATION_90, isDsuActive = true)
            motionPipeline?.setRotation(LandscapeRotation.ROTATION_90)
            onDispose {}
        } else {
            val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val initialDisplay = activity?.display ?: displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            val trackedDisplayId = initialDisplay?.displayId ?: Display.DEFAULT_DISPLAY
            initialDisplay?.rotation?.let { rot ->
                rotationCache.updateFromSurfaceRotation(rot, isDsuActive = false)
            }
            motionPipeline?.setRotation(rotationCache.current)
            val listener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != trackedDisplayId) return
                    val rot = displayManager?.getDisplay(displayId)?.rotation ?: return
                    rotationCache.updateFromSurfaceRotation(rot, isDsuActive = false)
                }
            }
            displayManager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
            onDispose {
                displayManager?.unregisterDisplayListener(listener)
            }
        }
    }

    val cutout = WindowInsets.displayCutout
    val cutoutInsets = SafeInsets(
        left = cutout.getLeft(density, layoutDirection).toFloat(),
        top = cutout.getTop(density).toFloat(),
        right = cutout.getRight(density, layoutDirection).toFloat(),
        bottom = cutout.getBottom(density).toFloat(),
    )

    val minPaddingPx = 0f
    val minEdgeGuardPx = 0f
    val hitPadPx = 0f

    var canvasWidth by remember { mutableFloatStateOf(0f) }
    var canvasHeight by remember { mutableFloatStateOf(0f) }

    val safeBounds = remember(canvasWidth, canvasHeight, cutoutInsets, minPaddingPx) {
        CanvasInsets.computeSafeBounds(canvasWidth, canvasHeight, cutoutInsets, SafeInsets.ZERO, minPaddingPx)
    }
    val edgeGuard = remember(cutoutInsets, minEdgeGuardPx) {
        CanvasInsets.computeEdgeGuard(cutoutInsets, minEdgeGuardPx)
    }
    val widgetLayout = remember(layoutDocument, safeBounds, hitPadPx, motionConfig) {
        ControllerWidgetLayout.fromDocument(
            document = layoutDocument,
            safeBounds = safeBounds,
            hitPadPx = hitPadPx,
        ).filterVisible(motionConfig)
    }
    val pcInputAccumulator = remember(widgetLayout) { PcInputAccumulator() }
    val keyScratch = remember { MutableKeyEvent() }
    val mouseScratch = remember { MutableMouseState() }
    val monoClock = remember {
        object : IClock {
            override fun nowNs(): Long = System.nanoTime()
            override fun schedule(delayNs: Long, callback: Runnable): ScheduledTask = ScheduledTask {}
        }
    }
    val processor = remember(widgetLayout, motionPipeline, pcInputAccumulator, monoClock, layoutDocument.hardwareBindings, isMotionCompanion) {
        MultiTouchProcessor(
            widgets = processorWidgetsFor(widgetLayout, isMotionCompanion),
            gyroMapper = motionPipeline?.gyroMapper,
            tiltMapper = motionPipeline?.tiltMapper,
            pcInputSink = pcInputAccumulator,
            clock = monoClock,
            hardwareBindings = if (isMotionCompanion) emptyList() else layoutDocument.hardwareBindings,
        )
    }
    val drawResources = remember(density.density) { CanvasDrawResources(density.density) }
    val layoutHasPcControls = remember(layoutDocument) { hasPcInputControls(layoutDocument) }

    LaunchedEffect(isActive, isPausedIdle, pcInputActive, layoutDocument.id) {
        if (!isActive || isPausedIdle || !pcInputActive) {
            pcInputAccumulator.reset()
            onReleaseAllPcInput()
        }
    }

    DisposableEffect(motionPipeline, isActive, isPausedIdle) {
        if (motionPipeline != null) {
            if (isActive && !isPausedIdle) {
                motionPipeline.outputSink = PadOutputSink { b, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf ->
                    onPadStateChanged(b, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf)
                }
            } else {
                deactivatePipelineWithNeutral(
                    processor = processor,
                    motionPipeline = motionPipeline,
                    pcInputAccumulator = pcInputAccumulator,
                    onReleaseAllPcInput = onReleaseAllPcInput,
                    onPadStateChanged = onPadStateChanged,
                )
                motionPipeline.recenter()
            }
        }
        onDispose {
            deactivatePipelineWithNeutral(
                processor = processor,
                motionPipeline = motionPipeline,
                pcInputAccumulator = pcInputAccumulator,
                onReleaseAllPcInput = onReleaseAllPcInput,
                onPadStateChanged = onPadStateChanged,
            )
        }
    }

    DisposableEffect(processor) {
        onDispose {
            pcInputAccumulator.reset()
            onReleaseAllPcInput()
            releaseHeldInputsOnDispose(processor, motionPipeline, onPadStateChanged)
        }
    }

    var renderTick by remember { mutableIntStateOf(0) }
    var pendingTapVersion by remember { mutableIntStateOf(0) }
    var startPressed by remember { mutableStateOf(false) }
    var showStatsOverlay by remember { mutableStateOf(false) }

    val currentPcInputActive by rememberUpdatedState(pcInputActive)
    val currentIsPausedIdle by rememberUpdatedState(isPausedIdle)
    val currentOnKeyboardEvent by rememberUpdatedState(onKeyboardEvent)
    val currentOnMouseDelta by rememberUpdatedState(onMouseDelta)
    val currentOnMouseTap by rememberUpdatedState(onMouseTap)

    val resetAllActiveInputs: () -> Unit = {
        pcInputAccumulator.reset()
        onReleaseAllPcInput()
        releaseHeldInputsOnDispose(processor, motionPipeline, onPadStateChanged)
        startPressed = false
        renderTick++
    }

    LaunchedEffect(isMotionCompanion, processor, motionPipeline) {
        if (isMotionCompanion) {
            lastActivityNsRef[0] = System.nanoTime()
            resetAllActiveInputs()
        }
    }

    val currentOverlayState by rememberUpdatedState(overlayState)
    val effectiveDimTimeout = effectiveAutoDimTimeout(
        userTimeout = autoDimTimeout,
        userExplicitlySet = userExplicitlySetAutoDim,
        isMotionCompanion = isMotionCompanion,
    )

    LaunchedEffect(effectiveDimTimeout, isActive, isPausedIdle, overlayState.drawerOpen, overlayState.isDimmed) {
        if (!isActive || isPausedIdle || overlayState.drawerOpen || overlayState.isDimmed || effectiveDimTimeout == AutoDimTimeout.OFF) {
            return@LaunchedEffect
        }
        while (true) {
            delay(1_000L)
            val nowNs = System.nanoTime()
            val cur = currentOverlayState
            if (!cur.drawerOpen && !cur.isDimmed && (nowNs - lastActivityNsRef[0]) >= effectiveDimTimeout.timeoutNs) {
                overlayState = cur.copy(isDimmed = true, lastActivityNs = lastActivityNsRef[0])
                break
            }
        }
    }

    var burnInShiftXPx by remember { mutableFloatStateOf(0f) }
    var burnInShiftYPx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(oledBurnInProtection, isActive, isPausedIdle, density.density) {
        if (!oledBurnInProtection || !isActive || isPausedIdle) {
            burnInShiftXPx = 0f
            burnInShiftYPx = 0f
            return@LaunchedEffect
        }
        val startMs = System.nanoTime() / 1_000_000L
        while (true) {
            val elapsedMs = (System.nanoTime() / 1_000_000L) - startMs
            burnInShiftXPx = OledBurnInShift.offsetX(elapsedMs) * density.density
            burnInShiftYPx = OledBurnInShift.offsetY(elapsedMs) * density.density
            delay(OledBurnInShift.STEP_INTERVAL_MS)
        }
    }

    LaunchedEffect(pendingTapVersion, processor, pcInputAccumulator) {
        if (pendingTapVersion == 0) return@LaunchedEffect
        delay(225L)
        val flushed = if (motionPipeline != null) {
            motionPipeline.withLock { processor.flushPendingTaps() }
        } else {
            processor.flushPendingTaps()
        }
        if (flushed && currentPcInputActive && !currentIsPausedIdle) {
            if (pcInputAccumulator.flushMouse(mouseScratch)) {
                val tapMask = mouseScratch.tapMask
                if ((tapMask and MouseButtons.LEFT) != 0) currentOnMouseTap(MouseButtons.LEFT)
                if ((tapMask and MouseButtons.RIGHT) != 0) currentOnMouseTap(MouseButtons.RIGHT)
                if ((tapMask and MouseButtons.MIDDLE) != 0) currentOnMouseTap(MouseButtons.MIDDLE)
            }
        }
    }

    DisposableEffect(
        processor,
        motionPipeline,
        isActive,
        isPausedIdle,
        isMotionCompanion,
        overlayState.drawerOpen,
        overlayState.isDimmed,
        pcInputAccumulator,
        onRegisterHardwareKeyHandler,
    ) {
        val handler: (Int, Boolean) -> Boolean = { keyCode, isDown ->
            if (!isActive || isPausedIdle || isMotionCompanion || overlayState.drawerOpen || overlayState.isDimmed || !processor.hasHardwareBinding(keyCode)) {
                false
            } else {
                var padChanged = false
                var pipelineChanged = false
                val applyKey = {
                    padChanged = if (isDown) {
                        processor.onHardwareKeyDown(keyCode)
                    } else {
                        processor.onHardwareKeyUp(keyCode)
                    }
                    if (padChanged && motionPipeline != null) {
                        pipelineChanged = motionPipeline.syncFromProcessorLocked(processor)
                    }
                }
                if (motionPipeline != null) {
                    motionPipeline.withLock { applyKey() }
                } else {
                    applyKey()
                }
                if (currentPcInputActive && !currentIsPausedIdle) {
                    while (pcInputAccumulator.pollKeyEvent(keyScratch)) {
                        currentOnKeyboardEvent(
                            if (keyScratch.isDown) KeyboardAction.DOWN else KeyboardAction.UP,
                            keyScratch.keyCode,
                            keyScratch.modifiers,
                        )
                    }
                    if (pcInputAccumulator.flushMouse(mouseScratch)) {
                        currentOnMouseDelta(
                            mouseScratch.dx,
                            mouseScratch.dy,
                            mouseScratch.scrollX,
                            mouseScratch.scrollY,
                            mouseScratch.buttons,
                        )
                    }
                } else {
                    pcInputAccumulator.reset()
                }
                if (padChanged || pipelineChanged) {
                    if (motionPipeline != null) {
                        motionPipeline.emitSnapshotIfChanged(pipelineChanged)
                    } else if (padChanged) {
                        onPadStateChanged(
                            processor.buttons,
                            processor.leftX,
                            processor.leftY,
                            processor.rightX,
                            processor.rightY,
                            processor.leftTrigger,
                            processor.rightTrigger,
                            0, 0, 0, 0, 0, 0, 0,
                        )
                    }
                }
                true
            }
        }
        onRegisterHardwareKeyHandler(handler)
        onDispose {
            onRegisterHardwareKeyHandler(null)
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

    val menuShiftPx = menuPillHorizontalShiftPx(safeBounds, canvasWidth)
    val safeInsetLeftDp = with(density) { cutoutInsets.left.toDp() }
    val safeInsetRightDp = with(density) { cutoutInsets.right.toDp() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DesignColors.ControllerBg)
            .onSizeChanged { size ->
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                if (w != canvasWidth || h != canvasHeight) {
                    canvasWidth = w
                    canvasHeight = h
                    renderTick++
                }
            },
    ) {
        if (isMotionCompanion) {
            MotionCompanionContent(
                motionConfig = motionConfig,
                motionPipeline = motionPipeline,
                statusLabel = statusLabel,
                statusColor = statusColor,
                linkLabel = linkLabel,
                isActive = isActive && !isPausedIdle,
                burnInShiftXPx = burnInShiftXPx,
                burnInShiftYPx = burnInShiftYPx,
                onRecenterMotion = {
                    lastActivityNsRef[0] = System.nanoTime()
                    onRecenterMotion()
                },
                onDimScreen = {
                    val nowNs = System.nanoTime()
                    lastActivityNsRef[0] = nowNs
                    overlayState = overlayState.copy(isDimmed = true, lastActivityNs = nowNs)
                },
                safeInsetLeftDp = safeInsetLeftDp,
                safeInsetRightDp = safeInsetRightDp,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Canvas(
            modifier = Modifier
                .fillMaxSize()
                .systemGestureExclusion()
                .drawWithContent {
                    val sx = burnInShiftXPx
                    val sy = burnInShiftYPx
                    if (sx != 0f || sy != 0f) {
                        translate(left = sx, top = sy) {
                            this@drawWithContent.drawContent()
                        }
                    } else {
                        drawContent()
                    }
                }
                .pointerInput(isActive, overlayState.drawerOpen, overlayState.isDimmed, processor, edgeGuard, canvasWidth, canvasHeight) {
                    if (!isActive || overlayState.drawerOpen || overlayState.isDimmed) return@pointerInput
                    try {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                lastActivityNsRef[0] = System.nanoTime()
                                val changes = event.changes
                                var padChanged = false
                                var pipelineChanged = false
                                val prevVisualVersion = processor.visualStateVersion
                                val processChanges = {
                                    for (i in 0 until changes.size) {
                                        val c = changes[i]
                                        val didChange = applyPointerChange(
                                            processor = processor,
                                            pointerId = c.id.value,
                                            x = c.position.x,
                                            y = c.position.y,
                                            wasPressed = c.previousPressed,
                                            isPressed = c.pressed,
                                            isConsumed = c.isConsumed,
                                            canvasWidth = canvasWidth,
                                            canvasHeight = canvasHeight,
                                            edgeGuard = edgeGuard,
                                            onPressHaptic = onPressHaptic,
                                        )
                                        if (didChange) padChanged = true
                                        c.consume()
                                    }
                                    val visualChanged = processor.visualStateVersion != prevVisualVersion
                                    if ((padChanged || visualChanged) && motionPipeline != null) {
                                        pipelineChanged = motionPipeline.syncFromProcessorLocked(processor)
                                    }
                                }
                                if (motionPipeline != null) {
                                    motionPipeline.withLock { processChanges() }
                                } else {
                                    processChanges()
                                }
                                if (processor.visualStateVersion != prevVisualVersion) {
                                    renderTick++
                                }
                                if (processor.hasPendingTap) {
                                    pendingTapVersion++
                                }
                                if (currentPcInputActive && !currentIsPausedIdle) {
                                    while (pcInputAccumulator.pollKeyEvent(keyScratch)) {
                                        currentOnKeyboardEvent(
                                            if (keyScratch.isDown) KeyboardAction.DOWN else KeyboardAction.UP,
                                            keyScratch.keyCode,
                                            keyScratch.modifiers,
                                        )
                                    }
                                    if (pcInputAccumulator.flushMouse(mouseScratch)) {
                                        val tapMask = mouseScratch.tapMask
                                        if (mouseScratch.dx != 0 || mouseScratch.dy != 0 ||
                                            mouseScratch.scrollX != 0 || mouseScratch.scrollY != 0 ||
                                            tapMask == MouseButtons.NONE
                                        ) {
                                            currentOnMouseDelta(
                                                mouseScratch.dx,
                                                mouseScratch.dy,
                                                mouseScratch.scrollX,
                                                mouseScratch.scrollY,
                                                mouseScratch.buttons,
                                            )
                                        }
                                        if ((tapMask and MouseButtons.LEFT) != 0) {
                                            currentOnMouseTap(MouseButtons.LEFT)
                                        }
                                        if ((tapMask and MouseButtons.RIGHT) != 0) {
                                            currentOnMouseTap(MouseButtons.RIGHT)
                                        }
                                        if ((tapMask and MouseButtons.MIDDLE) != 0) {
                                            currentOnMouseTap(MouseButtons.MIDDLE)
                                        }
                                    }
                                } else {
                                    pcInputAccumulator.reset()
                                }
                                if (padChanged || pipelineChanged) {
                                    val nowStartPressed = (processor.buttons and PadButtons.START) != 0
                                    if (nowStartPressed != startPressed) {
                                        startPressed = nowStartPressed
                                    }
                                    if (motionPipeline != null) {
                                        motionPipeline.emitSnapshotIfChanged(pipelineChanged)
                                    } else if (padChanged) {
                                        onPadStateChanged(
                                            processor.buttons,
                                            processor.leftX,
                                            processor.leftY,
                                            processor.rightX,
                                            processor.rightY,
                                            processor.leftTrigger,
                                            processor.rightTrigger,
                                            0,
                                            0,
                                            0,
                                            0,
                                            0,
                                            0,
                                            0,
                                        )
                                    }
                                }
                            }
                        }
                    } finally {
                        releaseHeldInputsOnDispose(processor, motionPipeline, onPadStateChanged)
                    }
                },
        ) {
            // Reading renderTick & showHitboxes ensures Canvas redraws only when visual state or debug toggle changes.
            @Suppress("UNUSED_VARIABLE")
            val tick = renderTick
            if (widgetLayout.visuals.isNotEmpty()) {
                drawControllerWidgets(
                    layout = widgetLayout,
                    processor = processor,
                    resources = drawResources,
                    showHitboxes = showHitboxes,
                    isTiltActive = motionPipeline?.isTiltActive ?: processor.isTiltActive,
                )
            }
        }
        }

        if (isPausedIdle) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(DesignColors.ControllerBg.copy(alpha = 0.8f))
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
                        .background(color = DesignColors.Surface, shape = RoundedCornerShape(12.dp))
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                ) {
                    Text(
                        text = "Paused",
                        color = DesignColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Touch anywhere to resume",
                        color = DesignColors.TextSecondary,
                        fontSize = 14.sp,
                    )
                }
            }
        } else if (statusBanner != null) {
            Text(
                text = statusBanner,
                color = DesignColors.TextPrimary,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .background(color = DesignColors.Surface, shape = RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        } else if (isActive && !isMotionCompanion && layoutHasPcControls && !pcInputActive) {
            Text(
                text = "PC input is off on your PC — touchpad & key controls are inactive",
                color = DesignColors.TextSecondary,
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .background(color = DesignColors.HudBg, shape = RoundedCornerShape(12.dp))
                    .border(width = 1.dp, color = DesignColors.Outline, shape = RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }

        if (backHintVisible) {
            Text(
                text = "Tap Menu to disconnect",
                color = DesignColors.TextPrimary,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset { IntOffset(menuShiftPx.roundToInt(), 0) }
                    .padding(bottom = 68.dp)
                    .background(color = DesignColors.Surface, shape = RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset { IntOffset(menuShiftPx.roundToInt(), 0) }
                .padding(bottom = 12.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .background(
                    color = if (overlayState.drawerOpen) DesignColors.SurfaceRaised else DesignColors.Surface,
                    shape = RoundedCornerShape(12.dp),
                )
                .border(width = 1.dp, color = DesignColors.Outline, shape = RoundedCornerShape(12.dp))
                .clickable {
                    val nowNs = System.nanoTime()
                    lastActivityNsRef[0] = nowNs
                    overlayState = overlayState.openDrawer(nowNs, resetAllActiveInputs)
                }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            MenuLineIcon(tint = DesignColors.TextSecondary)
            Text(text = "Menu", color = DesignColors.TextSecondary, fontSize = 12.sp)
        }

        QuickControlDrawer(
            visible = overlayState.drawerOpen,
            pcName = pcName,
            linkLabel = linkLabel,
            statusLabel = statusLabel,
            statusColor = statusColor,
            allLayouts = allLayouts,
            activeLayout = layoutDocument,
            motionConfig = motionConfig,
            hasGyroSensor = hasGyroSensor,
            isMotionCompanion = isMotionCompanion,
            onToggleMotionCompanion = { enabled ->
                lastActivityNsRef[0] = System.nanoTime()
                resetAllActiveInputs()
                onToggleMotionCompanion(enabled)
            },
            onSelectLayout = { newId ->
                lastActivityNsRef[0] = System.nanoTime()
                if (isMotionCompanion) {
                    resetAllActiveInputs()
                    onLayoutSelected(newId)
                } else {
                    overlayState = overlayState.selectLayout(
                        layoutId = newId,
                        currentLayoutId = layoutDocument.id,
                        onResetInputs = resetAllActiveInputs,
                        onApplyLayout = onLayoutSelected,
                    )
                }
            },
            onSelectMotionUiMode = { mode ->
                lastActivityNsRef[0] = System.nanoTime()
                onSelectMotionUiMode(mode)
            },
            onRecenterMotion = {
                lastActivityNsRef[0] = System.nanoTime()
                onRecenterMotion()
            },
            onDimScreen = {
                val nowNs = System.nanoTime()
                lastActivityNsRef[0] = nowNs
                overlayState = overlayState.dimFromDrawer(nowNs)
            },
            onDisconnect = {
                dimController.onDisconnect()
                overlayState = overlayState.closeDrawer(System.nanoTime())
                resetAllActiveInputs()
                onDisconnect()
            },
            onDismiss = {
                val nowNs = System.nanoTime()
                lastActivityNsRef[0] = nowNs
                overlayState = overlayState.closeDrawer(nowNs)
            },
        )

        if (overlayState.isDimmed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DesignColors.ControllerBg.copy(alpha = 0.65f))
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val evt = awaitPointerEvent()
                                if (evt.changes.any { !it.previousPressed && it.pressed }) {
                                    evt.changes.forEach { it.consume() }
                                    val nowNs = System.nanoTime()
                                    lastActivityNsRef[0] = nowNs
                                    dimController.wake()
                                    overlayState = overlayState.wakeFromDim(nowNs)
                                }
                            }
                        }
                    },
            )
        }

        if (isDevBuild && showStatsOverlay) {
            val telemetryHudState = remember(devOptionsUnlocked) {
                ControllerTelemetryHudState(devOptionsUnlocked = devOptionsUnlocked)
            }
            val placement = remember(widgetLayout, density.density) {
                computeTelemetryHudPlacement(widgetLayout, density.density)
            }
            var hudWidthPx by remember { mutableIntStateOf(0) }
            val maxWidthDp = with(density) { placement.maxWidthPx.toDp() }
            DevStatsOverlay(
                stats = linkStats,
                showDeveloperControls = telemetryHudState.showDeveloperControls,
                trafficClassEf = trafficClassEf,
                onTrafficClassToggled = onTrafficClassToggled,
                showHitboxes = showHitboxes,
                onShowHitboxesToggled = onShowHitboxesChanged,
                modifier = Modifier
                    .widthIn(max = maxWidthDp)
                    .onSizeChanged { hudWidthPx = it.width }
                    .offset {
                        IntOffset(
                            x = (placement.centerX - hudWidthPx * 0.5f).roundToInt().coerceAtLeast(0),
                            y = placement.topY.roundToInt().coerceAtLeast(0),
                        )
                    },
            )
        }
    }
}

@Composable
private fun DevStatsOverlay(
    stats: LinkStatsSnapshot,
    showDeveloperControls: Boolean,
    trafficClassEf: Boolean,
    onTrafficClassToggled: (Boolean) -> Unit,
    showHitboxes: Boolean,
    onShowHitboxesToggled: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rttStr = LinkStatsCalculator.formatTenthsMs(stats.smoothedRttMs)
    val rawRttStr = LinkStatsCalculator.formatTenthsMs(stats.latestRttMs)
    val jitterStr = LinkStatsCalculator.formatTenthsMs(stats.jitterMs)
    val lossStr = LinkStatsCalculator.formatTenthsMs(stats.lossPct)
    val loadStr = if (stats.hostLoadPct == UNKNOWN_HOST_LOAD) "--" else "${stats.hostLoadPct}%"
    val totalWindow = stats.windowReceived + stats.windowLost

    val pillShape = RoundedCornerShape(12.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .background(color = DesignColors.HudBg, shape = pillShape)
            .border(width = 1.dp, color = DesignColors.Outline, shape = pillShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = "RTT $rttStr ($rawRttStr) | Jit $jitterStr ms",
            color = DesignColors.Accent,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = "Loss $lossStr% (${stats.windowLost}/$totalWindow) | OOO ${stats.rxOutOfOrder} | $loadStr",
            color = DesignColors.TextSecondary,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = FontFamily.Monospace,
        )
        if (showDeveloperControls) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Text(
                    text = "EF:${if (trafficClassEf) "On" else "Off"}",
                    color = if (trafficClassEf) DesignColors.Success else DesignColors.TextSecondary,
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.clickable { onTrafficClassToggled(!trafficClassEf) },
                )
                Text(
                    text = "Hitbox:${if (showHitboxes) "On" else "Off"}",
                    color = if (showHitboxes) DesignColors.Warning else DesignColors.TextSecondary,
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.clickable { onShowHitboxesToggled(!showHitboxes) },
                )
            }
        }
    }
}

internal fun menuPillHorizontalShiftPx(
    safeBounds: io.github.adyan5786.phantompad.core.input.RectZone,
    canvasWidth: Float,
): Float {
    if (!canvasWidth.isFinite() || canvasWidth <= 0f || safeBounds.width <= 0f) return 0f
    return ((safeBounds.left + safeBounds.right) * 0.5f) - (canvasWidth * 0.5f)
}

internal fun applyPointerChange(
    processor: MultiTouchProcessor,
    pointerId: Long,
    x: Float,
    y: Float,
    wasPressed: Boolean,
    isPressed: Boolean,
    isConsumed: Boolean,
    canvasWidth: Float,
    canvasHeight: Float,
    edgeGuard: io.github.adyan5786.phantompad.core.input.EdgeGuard,
    onPressHaptic: () -> Unit,
): Boolean = when {
    isConsumed -> if (wasPressed) processor.onPointerUp(pointerId) else false
    !wasPressed && isPressed -> {
        if (CanvasInsets.isAccidentalEdgeTouch(x, y, canvasWidth, canvasHeight, edgeGuard)) {
            false
        } else {
            val hit = processor.onPointerDown(pointerId, x, y)
            if (hit) onPressHaptic()
            hit
        }
    }
    wasPressed && isPressed -> processor.onPointerMove(pointerId, x, y)
    wasPressed && !isPressed -> processor.onPointerUp(pointerId)
    else -> false
}

internal fun releaseHeldInputsOnDispose(
    processor: MultiTouchProcessor,
    motionPipeline: MotionPadPipeline?,
    onPadStateChanged: (
        buttons: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
        gyroX: Short,
        gyroY: Short,
        gyroZ: Short,
        accelX: Short,
        accelY: Short,
        accelZ: Short,
        motionFlags: Int,
    ) -> Unit,
) {
    if (motionPipeline != null) {
        motionPipeline.withLock {
            processor.resetAll()
            motionPipeline.syncFromProcessorLocked(processor)
        }
        motionPipeline.emitSnapshotIfChanged(true)
    } else {
        processor.resetAll()
        onPadStateChanged(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
    }
}

internal fun hasPcInputControls(document: LayoutDocument): Boolean =
    document.widgets.any { w ->
        w.type == WidgetType.TOUCHPAD ||
            w.action is LayoutAction.Key ||
            w.action is LayoutAction.MouseButton ||
            w.action is LayoutAction.MouseMove
    } || document.hardwareBindings.any { b ->
        b.action is LayoutAction.Key || b.action is LayoutAction.MouseButton
    }

internal fun processorWidgetsFor(
    widgetLayout: ControllerWidgetLayout,
    isMotionCompanion: Boolean,
): Array<io.github.adyan5786.phantompad.core.input.InputWidget> =
    if (isMotionCompanion) emptyArray() else widgetLayout.widgets

internal fun deactivatePipelineWithNeutral(
    processor: MultiTouchProcessor,
    motionPipeline: MotionPadPipeline?,
    pcInputAccumulator: PcInputAccumulator,
    onReleaseAllPcInput: () -> Unit,
    onPadStateChanged: (
        buttons: Int,
        leftX: Short,
        leftY: Short,
        rightX: Short,
        rightY: Short,
        leftTrigger: Int,
        rightTrigger: Int,
        gyroX: Short,
        gyroY: Short,
        gyroZ: Short,
        accelX: Short,
        accelY: Short,
        accelZ: Short,
        motionFlags: Int,
    ) -> Unit,
) {
    pcInputAccumulator.reset()
    onReleaseAllPcInput()
    releaseHeldInputsOnDispose(processor, motionPipeline, onPadStateChanged)
    motionPipeline?.outputSink = null
}

internal fun isDsuOrientationActive(
    motionOutput: MotionOutput,
    gyroMode: GyroMode,
    layoutOrientation: LayoutOrientation,
    isMotionCompanion: Boolean,
): Boolean {
    val effectiveOrientation = if (isMotionCompanion) LayoutOrientation.LANDSCAPE else layoutOrientation
    return effectiveOrientation != LayoutOrientation.PORTRAIT &&
        motionOutput == MotionOutput.DSU &&
        gyroMode != GyroMode.OFF
}

internal fun controllerOrientationFor(
    motionOutput: MotionOutput,
    layoutOrientation: LayoutOrientation = LayoutOrientation.LANDSCAPE,
    isDsuActive: Boolean = motionOutput == MotionOutput.DSU,
    isMotionCompanion: Boolean = false,
): Int = when {
    isMotionCompanion && isDsuActive -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    isMotionCompanion -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    layoutOrientation == LayoutOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    isDsuActive -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
}

internal class DisplayRotationCache(
    private val onRotationChanged: (LandscapeRotation) -> Unit = {},
) {
    @Volatile
    var current: LandscapeRotation = LandscapeRotation.ROTATION_90
        private set

    fun updateFromSurfaceRotation(surfaceRotation: Int, motionOutput: MotionOutput): LandscapeRotation =
        updateFromSurfaceRotation(surfaceRotation, isDsuActive = motionOutput == MotionOutput.DSU)

    fun updateFromSurfaceRotation(surfaceRotation: Int, isDsuActive: Boolean): LandscapeRotation {
        val next = if (isDsuActive) {
            LandscapeRotation.ROTATION_90
        } else {
            LandscapeRotation.fromAndroidSurfaceRotation(surfaceRotation)
        }
        if (current != next) {
            current = next
            onRotationChanged(next)
        }
        return next
    }
}
