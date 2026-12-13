package com.termux.app.desktop

class FakeDisplayProbe(
    private val answers: MutableList<Boolean> = mutableListOf(),
    var fallback: Boolean = false,
) : DisplayProbe {
    var calls = 0
        private set

    override fun canConnect(timeoutMs: Long): Boolean {
        calls++
        return if (answers.isNotEmpty()) answers.removeAt(0) else fallback
    }
}
