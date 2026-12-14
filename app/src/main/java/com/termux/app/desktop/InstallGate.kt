package com.termux.app.desktop

import java.io.File

/**
 * The desktop may start only after setup finished and wrote its final marker.
 * State alone is not enough: an interrupted finalize leaves state complete but
 * no marker, and that must still keep X and the session stopped.
 */
object InstallGate {
    fun isOpen(state: InstallState, marker: File): Boolean =
        state.isComplete && marker.isFile
}
