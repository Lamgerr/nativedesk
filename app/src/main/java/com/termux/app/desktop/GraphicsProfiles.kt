package com.termux.app.desktop

/**
 * Device hints for the first-run graphics choice. Android exposes the SoC and
 * GPU through Build.SOC_MODEL/Build.HARDWARE and ro.hardware.vulkan, but the
 * values are inconsistent across OEMs. These profiles only provide a safe
 * starting point; the desktop supervisor still verifies the renderer and falls
 * back to software if the chosen backend fails.
 */
data class GraphicsProfile(
    val id: String,
    val hints: List<String>,
    val gpu: String,
    val renderer: String,
    val rendering: String,
    val packages: List<String>,
    val notes: String,
)

object GraphicsProfiles {
    private val profiles = listOf(
        GraphicsProfile(
            id = "adreno-7xx",
            hints = listOf("adreno 7", "adreno7", "sm8550", "sm8650", "sm8450", "sm7475", "snapdragon 8 gen"),
            gpu = "adreno",
            renderer = "zink",
            rendering = "auto",
            packages = listOf("mesa-zink", "mesa-vulkan-icd-freedreno", "vulkan-loader-generic", "virglrenderer"),
            notes = "Adreno 7xx: Turnip + Zink gives the best GL compatibility; fall back to virgl_angle if Vulkan fails.",
        ),
        GraphicsProfile(
            id = "adreno-6xx",
            hints = listOf("adreno 6", "adreno6", "sm8250", "sm8350", "sm7325", "snapdragon 7", "snapdragon 8"),
            gpu = "adreno",
            renderer = "zink",
            rendering = "auto",
            packages = listOf("mesa-zink", "mesa-vulkan-icd-freedreno", "vulkan-loader-generic", "virglrenderer"),
            notes = "Adreno 6xx: Turnip support is good on most drivers; keep virgl_angle as the repair fallback.",
        ),
        GraphicsProfile(
            id = "mali-g710-g715",
            hints = listOf("mali-g710", "mali-g715", "tensor g2", "tensor g3", "tensor g4", "dimensity 9200", "dimensity 9300"),
            gpu = "mali",
            renderer = "virgl_angle",
            rendering = "auto",
            packages = listOf("mesa", "virglrenderer", "angle-android", "virglrenderer-android"),
            notes = "Mali-G710/G715: ANGLE over VirGL is the most reliable path; avoid Turnip on Mali.",
        ),
        GraphicsProfile(
            id = "mali-g78-g68",
            hints = listOf("mali-g78", "mali-g77", "mali-g68", "mali-g57", "exynos 1380", "exynos 1280", "dimensity 810", "dimensity 900"),
            gpu = "mali",
            renderer = "virgl_angle",
            rendering = "auto",
            packages = listOf("mesa", "virglrenderer", "angle-android", "virglrenderer-android"),
            notes = "Mid-range Mali: VirGL + ANGLE, software fallback for broken vendor drivers.",
        ),
        GraphicsProfile(
            id = "xclipse",
            hints = listOf("xclipse", "exynos 2200", "exynos 2400"),
            gpu = "xclipse",
            renderer = "virgl_angle",
            rendering = "auto",
            packages = listOf("mesa", "virglrenderer", "angle-android", "virglrenderer-android"),
            notes = "Xclipse (RDNA): VirGL + ANGLE is stable; Zink support varies by driver version.",
        ),
        GraphicsProfile(
            id = "powervr",
            hints = listOf("powervr", "imagination", "mt6765", "mt6768", "helio g"),
            gpu = "others",
            renderer = "virgl_angle",
            rendering = "auto",
            packages = listOf("mesa", "virglrenderer", "angle-android", "virglrenderer-android"),
            notes = "PowerVR: use VirGL + ANGLE; software rendering is the reliable fallback.",
        ),
        GraphicsProfile(
            id = "chromebook-x86",
            hints = listOf("chromebook", "chromeos", "intel", "amd", "x86_64"),
            gpu = "others",
            renderer = "virgl",
            rendering = "auto",
            packages = listOf("mesa", "virglrenderer", "vulkan-loader-generic"),
            notes = "Chromebooks/containers: use VirGL when the container exposes a GPU; otherwise software.",
        ),
    )

    fun detect(hardware: String, ramMb: Int): GraphicsProfile? {
        if (ramMb < 3000) {
            return GraphicsProfile(
                id = "software-low-ram",
                hints = emptyList(),
                gpu = "others",
                renderer = "skip",
                rendering = "software",
                packages = listOf("mesa", "vulkan-loader-generic"),
                notes = "Under 3 GB RAM: software rendering avoids GPU driver memory pressure.",
            )
        }
        val normalized = hardware.lowercase()
        return profiles.firstOrNull { profile -> profile.hints.any { normalized.contains(it) } }
    }
}
