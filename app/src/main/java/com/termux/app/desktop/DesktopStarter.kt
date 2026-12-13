package com.termux.app.desktop

/**
 * Starts desktop components in the Termux service so they appear in the
 * session list. The supervisor owns when to call this; implementations only
 * hand off the request and return whether the service accepted it.
 */
interface DesktopStarter {
    fun startXServer(): Boolean
    fun startDesktopSession(): Boolean
}

object NoopDesktopStarter : DesktopStarter {
    override fun startXServer(): Boolean = false
    override fun startDesktopSession(): Boolean = false
}
