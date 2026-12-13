package com.termux.app.desktop

/** The fallback shell used when the user's interactive startup files are slow. */
object SafeTerminal {
    const val SHELL_NAME = "bash"
    val ARGUMENTS = arrayOf("--noprofile", "--norc", "-i")
}
