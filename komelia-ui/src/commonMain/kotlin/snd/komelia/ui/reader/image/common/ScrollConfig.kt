/*
 * Copyright 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package snd.komelia.ui.reader.image.common

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize

internal interface ScrollConfig {

    /**
     * Enables animated transition of scroll on mouse wheel events.
     */
    val isSmoothScrollingEnabled: Boolean
        get() = true

    fun isPreciseWheelScroll(event: PointerEvent): Boolean = false

    fun Density.calculateMouseWheelScroll(event: PointerEvent, bounds: IntSize): Offset

    /**
     * Phase of a touch screen scroll that the platform delivers as scroll events
     * (JetBrains Runtime on Windows), or null for a regular mouse wheel/touchpad event.
     */
    fun touchScrollPhase(event: PointerEvent): TouchScrollPhase? = null

    /**
     * Position of the finger for a touch scroll event in screen pixels, relative to a fixed origin
     * (not to the scaled and translated content), or null if unknown.
     */
    fun Density.touchScrollPosition(event: PointerEvent): Offset? = null

    /**
     * Called while a reader handles touch scroll events itself, so the platform can deliver them unchanged.
     */
    fun captureTouchScroll(active: Boolean) {}
}

internal enum class TouchScrollPhase { Begin, Update, End }

internal expect fun platformScrollConfig(): ScrollConfig
