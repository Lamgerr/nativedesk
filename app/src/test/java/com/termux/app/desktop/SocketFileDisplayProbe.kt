package com.termux.app.desktop

import java.io.File

/** Test probe that answers true only while the socket file exists. */
class SocketFileDisplayProbe(private val socket: File) : DisplayProbe {
    override fun canConnect(timeoutMs: Long): Boolean = socket.exists()
}
