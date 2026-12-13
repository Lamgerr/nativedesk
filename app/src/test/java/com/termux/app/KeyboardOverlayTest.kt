package com.termux.app

import android.view.KeyEvent
import com.termux.x11.NativeDeskKeyboardOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardOverlayTest {
    @Test
    fun everyRowHasAnAddressableKey() {
        assertTrue(NativeDeskKeyboardOverlay.ROWS.isNotEmpty())
        for (row in NativeDeskKeyboardOverlay.ROWS) {
            for (label in row) {
                if (label == "Ctrl" || label == "Alt" || label == "Shift") continue
                assertTrue("unmapped key: $label", NativeDeskKeyboardOverlay.keyCodeFor(label) != KeyEvent.KEYCODE_UNKNOWN)
            }
        }
    }

    @Test
    fun mapsLettersAndSpecialKeys() {
        assertEquals(KeyEvent.KEYCODE_A, NativeDeskKeyboardOverlay.keyCodeFor("a"))
        assertEquals(KeyEvent.KEYCODE_0, NativeDeskKeyboardOverlay.keyCodeFor("0"))
        assertEquals(KeyEvent.KEYCODE_ENTER, NativeDeskKeyboardOverlay.keyCodeFor("Enter"))
        assertEquals(KeyEvent.KEYCODE_DEL, NativeDeskKeyboardOverlay.keyCodeFor("⌫"))
    }
}
