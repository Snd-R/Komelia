package snd.komelia.ui.reader.image

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.Orientation.Horizontal
import androidx.compose.foundation.gestures.Orientation.Vertical
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.min

private val logger = KotlinLogging.logger {}

class ScreenScaleState {
    val zoom = MutableStateFlow(1f)
    private val zoomLimits = MutableStateFlow(1.0f..5f)
    private var currentOffset = Offset.Zero

    val areaSize = MutableStateFlow(IntSize.Zero)
    val targetSize = MutableStateFlow(Size(1f, 1f))

    val offsetXLimits = MutableStateFlow(-1f..1f)
    val offsetYLimits = MutableStateFlow(-1f..1f)

    private val scrollScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val velocityTracker = VelocityTracker()

    val scrollOrientation = MutableStateFlow<Orientation?>(null)
    val scrollReversed = MutableStateFlow(false)
    private val scrollState = MutableStateFlow<ScrollableState?>(null)

    val transformation = MutableStateFlow(Transformation(offset = Offset.Zero, scale = 1f))

    @Volatile
    var composeScope: CoroutineScope? = null

    @Volatile
    private var scrollJob: Job? = null

    @Volatile
    private var enableOverscrollArea = false

    fun scaleFor100PercentZoom() =
        max(
            areaSize.value.width.toFloat() / targetSize.value.width,
            areaSize.value.height.toFloat() / targetSize.value.height
        )

    fun scaleForFullVisibility() =
        min(
            areaSize.value.width.toFloat() / targetSize.value.width,
            areaSize.value.height.toFloat() / targetSize.value.height
        )

    fun zoomToScale(zoom: Float) = zoom * scaleFor100PercentZoom()

    private fun limitTargetInsideArea(areaSize: IntSize, targetSize: Size, zoom: Float?) {
        this.areaSize.value = areaSize
        this.targetSize.value = Size(
            width = targetSize.width,
            height = targetSize.height
        )
        zoomLimits.value = (scaleForFullVisibility() / scaleFor100PercentZoom())..zoomLimits.value.endInclusive
        if (zoom != null) this.zoom.value = zoom

        applyLimits()
    }

    fun setAreaSize(areaSize: IntSize) {
        this.areaSize.value = areaSize
        if (targetSize.value == Size(1f, 1f)) {
            setTargetSize(areaSize.toSize())
        }
    }

    fun setTargetSize(targetSize: Size, zoom: Float? = null) {
        if (targetSize == this.targetSize.value && zoom == this.zoom.value) return
        limitTargetInsideArea(areaSize.value, targetSize, zoom)
    }

    private fun applyLimits() {
        zoom.value = zoom.value.coerceIn(zoomLimits.value)
        val scale = zoomToScale(zoom.value)
        offsetXLimits.update { offsetLimits(targetSize.value.width * scale, areaSize.value.width.toFloat()) }
        offsetYLimits.update { offsetLimits(targetSize.value.height * scale, areaSize.value.height.toFloat()) }

        currentOffset = Offset(
            currentOffset.x.coerceIn(offsetXLimits.value),
            currentOffset.y.coerceIn(offsetYLimits.value),
        )

        val newTransform = Transformation(offset = currentOffset, scale = zoomToScale(zoom.value))
        transformation.value = newTransform
    }

    private fun offsetLimits(targetSize: Float, areaSize: Float): ClosedFloatingPointRange<Float> {
        val areaCenter = areaSize / 2
        val targetCenter = targetSize / 2
        val extra = (targetCenter - areaCenter).coerceAtLeast(0f)
        val overscroll = if (enableOverscrollArea) areaCenter else 0f
        return -extra - overscroll..extra + overscroll
    }

    fun scrollTo(offset: Offset) {
        val coroutineScope = composeScope
        check(coroutineScope != null)
        scrollJob?.cancel()
        scrollJob = coroutineScope.launch {
            logger.info { "current offset $currentOffset" }
            AnimationState(
                typeConverter = Offset.VectorConverter,
                initialValue = currentOffset,
            ).animateTo(
                targetValue = offset,
                animationSpec = tween(durationMillis = 1000)
            ) {
                currentOffset = value
                applyLimits()
            }
            logger.info { "scrolled to offset $currentOffset" }
        }
    }

    suspend fun performFling(spec: DecayAnimationSpec<Offset>) {
        val scale = transformation.value.scale
        val velocity = velocityTracker.calculateVelocity().div(scale)
        velocityTracker.resetTracking()

        var lastValue = Offset(0f, 0f)
        AnimationState(
            typeConverter = Offset.VectorConverter,
            initialValue = Offset.Zero,
            initialVelocity = Offset(velocity.x, velocity.y),
        ).animateDecay(spec) {
            val delta = value - lastValue
            lastValue = value

            if (scrollState.value == null) {
                val canPanHorizontally = when {
                    delta.x < 0 -> canPanLeft()
                    delta.x > 0 -> canPanRight()
                    else -> false
                }
                val canPanVertically = when {
                    delta.y > 0 -> canPanDown()
                    delta.y < 0 -> canPanUp()
                    else -> false
                }
                if (!canPanHorizontally && !canPanVertically) {
                    this.cancelAnimation()
                    return@animateDecay
                }
            }

            addPan(delta)
        }
    }

    private fun canPanUp(): Boolean {
        return currentOffset.y > offsetYLimits.value.start
    }

    private fun canPanDown(): Boolean {
        return currentOffset.y < offsetYLimits.value.endInclusive
    }

    private fun canPanLeft(): Boolean {
        return currentOffset.x > offsetXLimits.value.start
    }

    private fun canPanRight(): Boolean {
        return currentOffset.x < offsetXLimits.value.endInclusive
    }

    fun addPan(pan: Offset) {
        val zoomToScale = zoomToScale(zoom.value)
        val newOffset = currentOffset + (pan * zoomToScale)
        currentOffset = newOffset
        applyLimits()
        val delta = (newOffset - currentOffset)

        when (scrollOrientation.value) {
            Vertical -> applyScroll((delta / -zoomToScale).y)
            Horizontal -> applyScroll((delta / -zoomToScale).x)
            null -> {}
        }
    }

    fun addPan(changes: List<PointerInputChange>, pan: Offset) {
        changes.forEach { velocityTracker.addPointerInputChange(it) }
        addPan(pan)
    }

    // Touch screen scroll delivered as scroll events (see ScrollConfig.touchScrollPhase).
    // Finger positions are in screen pixels. Pan and velocity are converted to the unscaled content space
    // like the drag gesture path, so the content follows the finger at any zoom.
    private var lastTouchPosition = Offset.Zero
    private var touchScrollPosition = Offset.Zero
    private var lastTouchSampleTime = 0L

    fun startTouchScroll(position: Offset, timeMillis: Long) {
        velocityTracker.resetTracking()
        lastTouchPosition = position
        touchScrollPosition = Offset.Zero
        lastTouchSampleTime = timeMillis
        velocityTracker.addPosition(timeMillis, touchScrollPosition)
    }

    fun moveTouchScroll(position: Offset, timeMillis: Long) {
        if (position == lastTouchPosition) return
        addTouchScrollSample(position, timeMillis)
    }

    // Like Compose's own velocity tracking, finger up adds no sample when the finger did not move since the
    // last one: a flat last sample flattens the velocity fit and weakens or even reverses the fling.
    // A finger that rested longer than 40 ms (Compose's AssumePointerMoveStoppedMilliseconds) gives no fling.
    fun endTouchScroll(position: Offset, timeMillis: Long) {
        if (position != lastTouchPosition) addTouchScrollSample(position, timeMillis)
        else if (timeMillis - lastTouchSampleTime > 40) velocityTracker.resetTracking()
    }

    private fun addTouchScrollSample(position: Offset, timeMillis: Long) {
        val pan = (position - lastTouchPosition) / transformation.value.scale
        lastTouchPosition = position
        lastTouchSampleTime = timeMillis
        touchScrollPosition += pan
        velocityTracker.addPosition(timeMillis, touchScrollPosition)
        if (pan != Offset.Zero) addPan(pan)
    }

    private fun applyScroll(value: Float) {
        if (value == 0f) return
        val scrollState = this.scrollState.value
        if (scrollState != null) {
            scrollScope.launch { scrollState.scrollBy(if (scrollReversed.value) -value else value) }
        }
    }

    fun multiplyZoom(zoomMultiplier: Float, focus: Offset = Offset.Zero) {
        setZoom(zoom.value * zoomMultiplier, focus)
    }

    fun addZoom(addZoom: Float, focus: Offset = Offset.Zero) {
        setZoom(zoom.value + addZoom, focus)
    }

    fun setScrollState(scrollableState: ScrollableState?) {
        this.scrollState.value = scrollableState
    }

    fun setScrollOrientation(orientation: Orientation, reversed: Boolean) {
        this.scrollOrientation.value = orientation
        this.scrollReversed.value = reversed
    }

    fun setZoom(zoom: Float, focus: Offset = Offset.Zero) {
        val newZoom = zoom.coerceIn(zoomLimits.value)
        val newOffset = Transformation.offsetOf(
            point = transformation.value.pointOf(focus),
            transformedPoint = focus,
            scale = zoomToScale(newZoom)
        )
        this.currentOffset = newOffset
        this.zoom.value = newZoom
        applyLimits()
    }

    fun setOffset(offset: Offset) {
        currentOffset = offset
        applyLimits()
    }

    fun enableOverscrollArea(enable: Boolean) {
        this.enableOverscrollArea = enable
        applyLimits()
    }

    fun apply(other: ScreenScaleState) {
        scrollJob?.cancel()
        currentOffset = other.currentOffset

        if (other.targetSize.value != this.targetSize.value || other.zoom.value != this.zoom.value) {
            this.areaSize.value = other.areaSize.value
            this.targetSize.value = Size(
                width = other.targetSize.value.width,
                height = other.targetSize.value.height
            )
            zoomLimits.value = (scaleForFullVisibility() / scaleFor100PercentZoom())..zoomLimits.value.endInclusive
            this.zoom.value = other.zoom.value
        }
        applyLimits()
    }

    data class Transformation(
        val offset: Offset,
        val scale: Float,
    ) {
        fun pointOf(transformedPoint: Offset) = (transformedPoint - offset) / scale

        companion object {
            // is derived from the equation `point = (transformedPoint - offset) / scale`
            fun offsetOf(point: Offset, transformedPoint: Offset, scale: Float) =
                transformedPoint - point * scale
        }
    }
}
