package com.termux.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class DesktopStyle(
    val number: Int,
    val name: String,
    val previewUrls: List<String>,
) {
    val previewUrl: String? get() = previewUrls.firstOrNull()
}

internal object DesktopStyleCatalog {
    private const val DOCUMENTS_BASE =
        "https://raw.githubusercontent.com/sabamdarif/termux-desktop/refs/heads/main/docs/"
    private const val MAX_DOCUMENT_BYTES = 1_000_000L
    private const val MAX_IMAGE_BYTES = 20_000_000L
    private val cacheAge = TimeUnit.DAYS.toMillis(7)
    private val headingPattern = Regex("^##\\s+(\\d+)\\.\\s+(.+?)\\s*$")
    private val markdownImagePattern =
        Regex("!\\[[^]]*]\\((?:<([^>]+)>|([^\\s)]+))(?:\\s+[^)]*)?\\)")
    private val htmlImagePattern = Regex("<img\\b[^>]*\\bsrc\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    fun defaultStyleNumber(desktop: String): Int = when (desktop) {
        "xfce", "mate", "i3wm" -> 1
        "lxqt", "openbox" -> 2
        else -> 0
    }

    fun parseMarkdown(markdown: String, documentUrl: String): List<DesktopStyle> {
        val sections = mutableListOf<Pair<Int, MutableList<String>>>()
        markdown.lineSequence().forEach { line ->
            val heading = headingPattern.matchEntire(line)
            if (heading != null) {
                val number = heading.groupValues[1].toIntOrNull() ?: return@forEach
                sections += number to mutableListOf(heading.groupValues[2])
            } else if (sections.isNotEmpty()) {
                sections.last().second += line
            }
        }

        val styles = sections.map { (number, lines) ->
            val name = lines.first().trim().removeSuffix(":").trim()
            val sectionText = lines.drop(1).joinToString("\n")
            val markdownImages = markdownImagePattern.findAll(sectionText).mapNotNull {
                resolvePreviewUrl(documentUrl, it.groups[1]?.value ?: it.groups[2]?.value.orEmpty())
            }
            val htmlImages = htmlImagePattern.findAll(sectionText).mapNotNull {
                resolvePreviewUrl(documentUrl, it.groupValues[1])
            }
            DesktopStyle(number, name, (markdownImages + htmlImages).distinct().toList())
        }.filter { it.name.isNotEmpty() }.sortedBy { it.number }

        return if (styles.any { it.number == 0 }) styles else {
            listOf(DesktopStyle(0, "Stock", emptyList())) + styles
        }
    }

    suspend fun load(context: Context, desktop: String): List<DesktopStyle> =
        withContext(Dispatchers.IO) {
            val directory = File(context.filesDir, "desktop-style-cache")
            if (!directory.exists() && !directory.mkdirs()) {
                return@withContext listOf(DesktopStyle(0, "Stock", emptyList()))
            }
            val markdownFile = File(directory, "$desktop.md")
            val documentUrl = DOCUMENTS_BASE + "${desktop}_styles.md"
            val cacheIsFresh = markdownFile.isFile &&
                System.currentTimeMillis() - markdownFile.lastModified() < cacheAge

            if (!cacheIsFresh) {
                try {
                    val content = downloadText(documentUrl)
                    val temporary = File(directory, "$desktop.md.tmp")
                    temporary.writeText(content, Charsets.UTF_8)
                    if (!temporary.renameTo(markdownFile)) {
                        temporary.delete()
                        throw IOException("Could not save style catalog cache.")
                    }
                } catch (_: IOException) {
                    if (!markdownFile.isFile) {
                        return@withContext listOf(DesktopStyle(0, "Stock", emptyList()))
                    }
                }
            }

            parseMarkdown(markdownFile.readText(Charsets.UTF_8), documentUrl)
                .ifEmpty { listOf(DesktopStyle(0, "Stock", emptyList())) }
        }

    suspend fun loadPreview(context: Context, imageUrl: String): Bitmap? =
        withContext(Dispatchers.IO) {
            val directory = File(context.filesDir, "desktop-style-cache")
            if (!directory.exists() && !directory.mkdirs()) return@withContext null
            val imageFile = File(directory, sha256(imageUrl))
            if (!imageFile.isFile) {
                try {
                    downloadImage(imageUrl, imageFile)
                } catch (_: IOException) {
                    return@withContext null
                }
            }
            decodeSampledBitmap(imageFile)
        }

    private fun resolvePreviewUrl(documentUrl: String, imagePath: String): String? =
        try {
            URI(documentUrl).resolve(imagePath.trim().replace(" ", "%20")).toURL().toString()
                .takeIf { it.startsWith("https://", ignoreCase = true) }
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: java.net.URISyntaxException) {
            null
    }

    private fun downloadText(url: String): String {
        val connection = openConnection(url)
        try {
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_DOCUMENT_BYTES) throw IOException("Style catalog is too large.")
                    output.write(buffer, 0, count)
                }
                return output.toString(Charsets.UTF_8.name())
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadImage(url: String, destination: File) {
        val connection = openConnection(url)
        val temporary = File(destination.parentFile, "${destination.name}.tmp")
        try {
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_IMAGE_BYTES) throw IOException("Style preview image is too large.")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (!temporary.renameTo(destination)) {
                throw IOException("Could not save style preview cache.")
            }
        } finally {
            temporary.delete()
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 12_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "NativeDesk-Android")
        connection.connect()
        val responseCode = connection.responseCode
        if (responseCode !in 200..299) {
            connection.disconnect()
            throw IOException("Style request failed with HTTP $responseCode.")
        }
        return connection
    }

    private fun decodeSampledBitmap(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1200)
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize },
        )
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
