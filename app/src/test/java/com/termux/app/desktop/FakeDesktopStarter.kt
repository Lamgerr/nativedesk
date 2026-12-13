package com.termux.app.desktop

class FakeDesktopStarter(
    private val paths: DesktopPaths,
    private val failX: Boolean = false,
    private val failSession: Boolean = false,
) : DesktopStarter {
    var xStarts = 0
        private set
    var sessionStarts = 0
        private set

    override fun startXServer(): Boolean {
        xStarts++
        if (failX) return false
        paths.xSocket.parentFile?.mkdirs()
        paths.xSocket.writeText("")
        paths.xPidFile.writeText("123\n")
        return true
    }

    override fun startDesktopSession(): Boolean {
        sessionStarts++
        if (failSession) return false
        paths.desktopPidFile.writeText("456\n")
        return true
    }
}
