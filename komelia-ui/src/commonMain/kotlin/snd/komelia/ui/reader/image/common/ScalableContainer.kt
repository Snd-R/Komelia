package snd.komelia.ui.reader.image.common

import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.Orientation.Horizontal
import androidx.compose.foundation.gestures.Orientation.Vertical
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import snd.komelia.ui.LocalKeyEvents
import snd.komelia.ui.LocalPlatform
import snd.komelia.ui.platform.PlatformType.WEB_KOMF
import snd.komelia.ui.reader.image.ScreenScaleState
import kotlin.math.abs

@Composable
fun ScalableContainer(
    scaleState: ScreenScaleState,
    content: @Composable BoxScope.() -> Unit,
) {
    val platform = LocalPlatform.current
    var isCtrlPressed by remember { mutableStateOf(false) }
    val keyEvents: SharedFlow<KeyEvent> = LocalKeyEvents.current
    LaunchedEffect(Unit) {
        keyEvents.collect { event ->
            isCtrlPressed =
                if (platform == WEB_KOMF) event.isShiftPressed
                else event.isCtrlPressed
        }
    }

    val areaSize = scaleState.areaSize.collectAsState().value
    val currentTransforms = scaleState.transformation.collectAsState().value
    val areaCenter = remember(areaSize) { Offset(areaSize.width / 2f, areaSize.height / 2f) }

    val flingScope = rememberCoroutineScope()
    val flingSpec = rememberSplineBasedDecay<Offset>()
    var flingInProgress by remember { mutableStateOf(false) }
    var touchScrollMoved by remember { mutableStateOf(false) }
    var touchScrollBegin by remember { mutableStateOf(Offset.Zero) }
    var consumeNextTouchClick by remember { mutableStateOf(false) }
    val scrollOrientation = scaleState.scrollOrientation.collectAsState().value ?: Vertical
    val scrollConfig = remember { platformScrollConfig() }
    DisposableEffect(scrollConfig) {
        scrollConfig.captureTouchScroll(true)
        onDispose { scrollConfig.captureTouchScroll(false) }
    }
    val density = LocalDensity.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .graphicsLayer {
                scaleX = currentTransforms.scale
                scaleY = currentTransforms.scale
                translationX = currentTransforms.offset.x
                translationY = currentTransforms.offset.y
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = {
                        flingScope.launch {
                            flingInProgress = true
                            scaleState.performFling(flingSpec)
                            flingInProgress = false
                        }
                    },
                    onDrag = { _, _ -> }
                )

            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (flingInProgress || consumeNextTouchClick) {
                        flingScope.coroutineContext.cancelChildren()
                        flingInProgress = false
                        consumeNextTouchClick = false
                        down.consume()
                    }
                }

            }
            .pointerInput(areaSize) {
                detectTransformGestures { event, centroid, pan, zoom, _ ->
                    if (zoom != 1.0f) {
                        scaleState.multiplyZoom(zoom, centroid - areaCenter)
                    } else {
                        scaleState.addPan(event, pan)
                    }
                }
            }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val touchPhase = scrollConfig.touchScrollPhase(event)
                if (touchPhase != null) {
                    val position = with(density) { with(scrollConfig) { touchScrollPosition(event) } }
                        ?: return@onPointerEvent
                    val time = event.changes.first().uptimeMillis
                    when (touchPhase) {
                        TouchScrollPhase.Begin -> {
                            // a touch without movement is followed by a click.
                            // Like a press during a fling, that click should only stop the fling
                            consumeNextTouchClick = flingInProgress
                            if (flingInProgress) {
                                flingScope.coroutineContext.cancelChildren()
                                flingInProgress = false
                            }
                            touchScrollMoved = false
                            touchScrollBegin = position
                            scaleState.startTouchScroll(position, time)
                        }

                        TouchScrollPhase.Update -> {
                            // no click follows a touch that moved
                            touchScrollMoved = true
                            consumeNextTouchClick = false
                            scaleState.moveTouchScroll(position, time)
                        }

                        TouchScrollPhase.End -> {
                            // With display scaling JetBrains Runtime sends no Update while each touch report
                            // moves the finger by less than a scaled pixel, but it already counts the touch as
                            // a scroll (no click follows) once the finger left its 10 px click radius.
                            val moved = position - touchScrollBegin
                            if (touchScrollMoved || abs(moved.x) > TOUCH_CLICK_RADIUS || abs(moved.y) > TOUCH_CLICK_RADIUS) {
                                touchScrollMoved = false
                                scaleState.endTouchScroll(position, time)
                                flingScope.launch {
                                    flingInProgress = true
                                    scaleState.performFling(flingSpec)
                                    flingInProgress = false
                                }
                            }
                        }
                    }
                    return@onPointerEvent
                }

                val scrollDelta = with(density) { with(scrollConfig) { calculateMouseWheelScroll(event, size) } }
                if (isCtrlPressed) {
                    val centroid = event.changes[0].position
                    val delta = if (scrollDelta.y != 0f) scrollDelta.y else scrollDelta.x
                    val zoom = if (delta >= 0) 0.2f else -0.2f
                    scaleState.addZoom(zoom, centroid - areaCenter)
                } else {
                    val maxDelta = if (abs(scrollDelta.y) > abs(scrollDelta.x)) scrollDelta.y else scrollDelta.x
                    val pan = (if (scaleState.scrollReversed.value) -maxDelta else maxDelta)
                    when (scrollOrientation) {
                        Vertical -> scaleState.addPan(Offset(0f, pan))
                        Horizontal -> scaleState.addPan(Offset(pan, 0f))
                    }

                }
            }
    ) {
        content()
    }
}

// JetBrains Runtime's sun.awt.event.TouchEvent.CLICK_RADIUS, in physical pixels
private const val TOUCH_CLICK_RADIUS = 10f

private fun Modifier.onPointerEvent(
    eventType: PointerEventType,
    pass: PointerEventPass = PointerEventPass.Main,
    onEvent: AwaitPointerEventScope.(event: PointerEvent) -> Unit
): Modifier = composed {
    val currentEventType by rememberUpdatedState(eventType)
    val currentOnEvent by rememberUpdatedState(onEvent)
    pointerInput(pass) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(pass)
                if (event.type == currentEventType) {
                    currentOnEvent(event)
                }
            }
        }
    }
}
