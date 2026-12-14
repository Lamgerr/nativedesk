package com.termux.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GraphicsProfilesTest {
    @Test fun snapdragon8UsesAdrenoZink() {
        val profile = GraphicsProfiles.detect("qcom sm8650 adreno 750", 12_000)!!
        assertEquals("adreno", profile.gpu)
        assertEquals("zink", profile.renderer)
    }

    @Test fun tensorUsesMaliVirglAngle() {
        val profile = GraphicsProfiles.detect("google tensor g3 mali-g715", 8_000)!!
        assertEquals("mali", profile.gpu)
        assertEquals("virgl_angle", profile.renderer)
    }

    @Test fun exynosXclipseUsesVirglAngle() {
        val profile = GraphicsProfiles.detect("samsung exynos 2400 xclipse 940", 8_000)!!
        assertEquals("xclipse", profile.gpu)
        assertEquals("virgl_angle", profile.renderer)
    }

    @Test fun dimensityUsesMaliVirglAngle() {
        val profile = GraphicsProfiles.detect("mediatek dimensity 9300 mali-g715", 12_000)!!
        assertEquals("mali", profile.gpu)
        assertEquals("virgl_angle", profile.renderer)
    }

    @Test fun lowRamForcesSoftware() {
        val profile = GraphicsProfiles.detect("qcom adreno 750", 2_500)!!
        assertEquals("software", profile.rendering)
        assertEquals("skip", profile.renderer)
    }

    @Test fun chromebookUsesVirgl() {
        val profile = GraphicsProfiles.detect("chromeos intel x86_64", 8_000)!!
        assertEquals("virgl", profile.renderer)
    }

    @Test fun unknownDeviceHasNoProfile() {
        assertNull(GraphicsProfiles.detect("unknown board", 8_000))
    }
}
