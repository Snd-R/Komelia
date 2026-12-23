package snd.komelia

import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseWheelEvent
import java.awt.EventQueue

// JetBrains Runtime on Windows turns touch screen input into MouseWheelEvents with the touch scroll types
// TOUCH_BEGIN/UPDATE/END (sun.awt.event.TouchEvent). Their modifiers come from the current key state, and Windows
// reports the left mouse button as pressed a few events into a touch scroll (touch to mouse promotion).
// Compose then sees a pressed mouse button: it synthesizes a press and the touch scroll events no longer reach
// the reader's scroll handling, so the content stops following the finger after the first few pixels.
// The button is not really pressed: drop it from touch scroll events before Compose gets them.
internal fun installWindowsTouchScrollFix() {
    Toolkit.getDefaultToolkit().systemEventQueue.push(TouchScrollEventQueue())
}

private const val TOUCH_BEGIN = 2
private const val TOUCH_END = 4

private class TouchScrollEventQueue : EventQueue() {
    override fun dispatchEvent(event: AWTEvent) {
        super.dispatchEvent(if (event is MouseWheelEvent && event.isTouchScrollWithButton()) event.withoutButton() else event)
    }

    private fun MouseWheelEvent.isTouchScrollWithButton() =
        scrollType in TOUCH_BEGIN..TOUCH_END && modifiersEx and InputEvent.BUTTON1_DOWN_MASK != 0

    private fun MouseWheelEvent.withoutButton() = MouseWheelEvent(
        component, id, `when`, modifiersEx and InputEvent.BUTTON1_DOWN_MASK.inv(),
        x, y, xOnScreen, yOnScreen, clickCount, isPopupTrigger,
        scrollType, scrollAmount, wheelRotation, preciseWheelRotation
    )
}
