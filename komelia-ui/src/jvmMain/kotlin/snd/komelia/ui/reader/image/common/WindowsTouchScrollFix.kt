package snd.komelia.ui.reader.image.common

import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseWheelEvent

// JetBrains Runtime on Windows turns touch screen input into MouseWheelEvents with the touch scroll types
// TOUCH_BEGIN/UPDATE/END (sun.awt.event.TouchEvent). Their modifiers come from the current key state, and Windows
// reports the left mouse button as pressed a few events into a touch scroll (touch to mouse promotion).
//
// - Compose's scrollable lists and scrollbars follow the finger through that pressed button (Compose sees a mouse
//   drag), so it is kept for them.
// - A reader (ScalableContainer) handles touch scrolling itself. With the button Compose synthesizes a press and the
//   touch scroll events no longer reach the reader, so the content stopped following the finger after a few pixels.
//   The button is dropped for touches that the reader received the TOUCH_BEGIN of (claimTouchScroll), and only
//   for those: overlays on top of a reader, like its settings menu, keep the list behaviour.
// - TOUCH_BEGIN and TOUCH_END carry a wheel rotation of 1 that every scrollable took as one wheel step down (a tap on
//   a list's toolbar scrolled the list). Nothing uses it, the reader only uses the type and position of the events.
fun installWindowsTouchScrollFix() {
    Toolkit.getDefaultToolkit().systemEventQueue.push(TouchScrollEventQueue())
}

// accessed on the event dispatch thread only
internal object TouchScrollCapture {
    var claimed = false
}

private const val TOUCH_BEGIN = 2
private const val TOUCH_UPDATE = 3
private const val TOUCH_END = 4

private class TouchScrollEventQueue : EventQueue() {
    override fun dispatchEvent(event: AWTEvent) {
        if (event !is MouseWheelEvent || event.scrollType !in TOUCH_BEGIN..TOUCH_END) {
            super.dispatchEvent(event)
            return
        }
        // the reader claims the touch synchronously while its TOUCH_BEGIN is dispatched
        if (event.scrollType == TOUCH_BEGIN) TouchScrollCapture.claimed = false
        val button = event.modifiersEx and InputEvent.BUTTON1_DOWN_MASK
        val dropButton = TouchScrollCapture.claimed && button != 0
        val zeroRotation = event.scrollType != TOUCH_UPDATE && event.wheelRotation != 0
        super.dispatchEvent(
            if (!dropButton && !zeroRotation) event
            else event.copy(
                modifiers = if (dropButton) event.modifiersEx and button.inv() else event.modifiersEx,
                rotation = if (zeroRotation) 0 else event.wheelRotation,
            )
        )
    }

    private fun MouseWheelEvent.copy(modifiers: Int, rotation: Int) = MouseWheelEvent(
        component, id, `when`, modifiers,
        x, y, xOnScreen, yOnScreen, clickCount, isPopupTrigger,
        scrollType, scrollAmount, rotation, if (rotation == wheelRotation) preciseWheelRotation else rotation.toDouble()
    )
}
