package snd.komelia.ui.reader.image.common

import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseWheelEvent
import java.util.concurrent.atomic.AtomicInteger

// JetBrains Runtime on Windows turns touch screen input into MouseWheelEvents with the touch scroll types
// TOUCH_BEGIN/UPDATE/END (sun.awt.event.TouchEvent). Their modifiers come from the current key state, and Windows
// reports the left mouse button as pressed a few events into a touch scroll (touch to mouse promotion).
// Compose then sees a pressed mouse button: it synthesizes a press and the touch scroll events no longer reach
// the reader's scroll handling (see ScalableContainer), so the content stopped following the finger after the first
// few pixels.
// Outside the reader, Compose's scrollable lists and scrollbars rely on exactly that pressed button: they follow
// the finger as a mouse drag. So the button is only dropped while a reader handles touch scrolling.
// TOUCH_BEGIN and TOUCH_END carry a wheel rotation of 1. Only the reader understands them; everywhere else they
// were one mouse wheel step down for every tap (a tap on a list's toolbar scrolled the list), so outside the
// reader they are delivered without rotation.
fun installWindowsTouchScrollFix() {
    Toolkit.getDefaultToolkit().systemEventQueue.push(TouchScrollEventQueue())
}

internal object TouchScrollCapture {
    private val readers = AtomicInteger(0)
    val isActive get() = readers.get() > 0
    fun acquire() = readers.incrementAndGet()
    fun release() = readers.decrementAndGet()
}

private const val TOUCH_BEGIN = 2
private const val TOUCH_UPDATE = 3
private const val TOUCH_END = 4

private class TouchScrollEventQueue : EventQueue() {
    override fun dispatchEvent(event: AWTEvent) {
        super.dispatchEvent(if (event is MouseWheelEvent) event.adjustTouchScroll() else event)
    }

    private fun MouseWheelEvent.adjustTouchScroll(): MouseWheelEvent {
        if (scrollType !in TOUCH_BEGIN..TOUCH_END) return this
        return if (TouchScrollCapture.isActive) {
            if (modifiersEx and InputEvent.BUTTON1_DOWN_MASK == 0) this
            else copy(modifiers = modifiersEx and InputEvent.BUTTON1_DOWN_MASK.inv())
        } else {
            if (scrollType == TOUCH_UPDATE || wheelRotation == 0) this
            else copy(rotation = 0)
        }
    }

    private fun MouseWheelEvent.copy(modifiers: Int = modifiersEx, rotation: Int? = null) = MouseWheelEvent(
        component, id, `when`, modifiers,
        x, y, xOnScreen, yOnScreen, clickCount, isPopupTrigger,
        scrollType, scrollAmount, rotation ?: wheelRotation, rotation?.toDouble() ?: preciseWheelRotation
    )
}
