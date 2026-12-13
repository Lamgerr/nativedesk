package com.termux.app.desktop

class FakeDesktopStarter(
    private val paths: DesktopPaths,
    private val failX: Boolean = false,
    private val failSession: Boolean = false,
    private val xExitCode: Int? = null,
    private val sessionExitCode: Int? = null,
) : DesktopStarter {
    var xStarts = 0
        private set
    var sessionStarts = 0
        private set

    override fun startXServer(): Boolean {
        xStarts++
        if (failX) return false
        if (xExitCode != null) {
            paths.x11Exit.writeText("$xExitCode\n")
            return true
        }
        paths.xSocket.parentFile?.mkdirs()
        paths.xSocket.writeText("")
        paths.xPidFile.writeText("123\n")
        return true
    }

    override fun startDesktopSession(): Boolean {
        sessionStarts++
        if (failSession) return false
        if (sessionExitCode != null) {
            paths.sessionExit.writeText("$sessionExitCode\n")
            return true
        }
        paths.desktopPidFile.writeText("456\n")
        return true
    }
}
