package com.termux.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopStyleCatalogTest {
    @Test
    fun parsesNamesAndResolvesMarkdownAndHtmlPreviews() {
        val styles = DesktopStyleCatalog.parseMarkdown(
            """
                ## 1. Basic Style:
                ![preview](../images/basic.png)
                <img src="../images/extra.png">

                ## 2. Modern:
                <img src="images/modern.webp">
            """.trimIndent(),
            "https://raw.githubusercontent.com/example/repo/main/docs/xfce_styles.md",
        )

        assertEquals(listOf("Stock", "Basic Style", "Modern"), styles.map { it.name })
        assertNull(styles.first().previewUrl)
        assertEquals(
            "https://raw.githubusercontent.com/example/repo/main/images/basic.png",
            styles[1].previewUrl,
        )
        assertEquals(2, styles[1].previewUrls.size)
        assertEquals(
            "https://raw.githubusercontent.com/example/repo/main/docs/images/modern.webp",
            styles[2].previewUrl,
        )
    }

    @Test
    fun preservesStockHeadingAndProvidesRequestedDefaults() {
        val styles = DesktopStyleCatalog.parseMarkdown(
            "## 0. Stock:\n\n## 1. Custom:\n",
            "https://example.test/xfce_styles.md",
        )

        assertEquals(listOf("Stock", "Custom"), styles.map { it.name })
        assertEquals(1, DesktopStyleCatalog.defaultStyleNumber("xfce"))
        assertEquals(1, DesktopStyleCatalog.defaultStyleNumber("mate"))
        assertEquals(1, DesktopStyleCatalog.defaultStyleNumber("i3wm"))
        assertEquals(2, DesktopStyleCatalog.defaultStyleNumber("lxqt"))
        assertEquals(2, DesktopStyleCatalog.defaultStyleNumber("openbox"))
        assertEquals(0, DesktopStyleCatalog.defaultStyleNumber("gnome"))
    }
}
