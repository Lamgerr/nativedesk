package com.termux.app

import com.termux.x11.X11NativeLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class X11NativeLoaderTest {
    @Test
    fun mapsAndroidAbiNamesToExtractedLibraryDirectories() {
        assertEquals("arm64", X11NativeLoader.mapAbi("arm64-v8a"))
        assertEquals("arm", X11NativeLoader.mapAbi("armeabi-v7a"))
        assertEquals("x86", X11NativeLoader.mapAbi("x86"))
        assertEquals("x86_64", X11NativeLoader.mapAbi("x86_64"))
    }

    @Test
    fun nativeDirIsFirstAndApkEntryIsLast() {
        val attempts = X11NativeLoader.attempts(
            "/data/app/com.termux/lib/arm64",
            "/data/user/0/com.termux/base.apk",
            "arm64-v8a",
            "/data/app/com.termux/base.apk",
        )

        assertEquals("ND_X11_NATIVE_DIR", attempts[0].label)
        assertEquals("/data/app/com.termux/lib/arm64/libXlorie.so", attempts[0].path)
        assertEquals("CLASSPATH/lib", attempts[1].label)
        assertEquals("/data/user/0/com.termux/lib/arm64/libXlorie.so", attempts[1].path)
        assertTrue(attempts.any { it.label == "System.loadLibrary" && it.loadLibrary })
        assertEquals("APK", attempts.last().label)
        assertEquals("/data/app/com.termux/base.apk!/lib/arm64-v8a/libXlorie.so", attempts.last().path)
    }

    @Test
    fun classpathCandidateWorksWithoutNativeDir() {
        val attempts = X11NativeLoader.attempts(
            null,
            "/data/user/0/com.termux/base.apk",
            "x86_64",
            "/data/user/0/com.termux/base.apk",
        )

        assertEquals("CLASSPATH/lib", attempts[0].label)
        assertEquals("/data/user/0/com.termux/lib/x86_64/libXlorie.so", attempts[0].path)
    }

    @Test
    fun failureLogNamesEveryCandidateAndContainsTheStack() {
        val attempts = listOf(
            X11NativeLoader.Attempt("ND_X11_NATIVE_DIR", "/missing/libXlorie.so", false),
            X11NativeLoader.Attempt("System.loadLibrary", null, true),
            X11NativeLoader.Attempt("APK", "/base.apk!/lib/arm64-v8a/libXlorie.so", false),
        )
        val log = mutableListOf<String>()
        val loaded = X11NativeLoader.load(
            attempts,
            object : X11NativeLoader.Loader {
                override fun load(path: String) {
                    throw UnsatisfiedLinkError("dlopen failed: $path")
                }

                override fun loadLibrary(name: String) {
                    throw UnsatisfiedLinkError("dlopen failed: $name")
                }
            },
            object : X11NativeLoader.Log {
                override fun line(message: String) {
                    log += message
                }
            },
        )

        assertFalse(loaded)
        assertTrue(log.any { it.contains("/missing/libXlorie.so") && it.contains("exists=false") })
        assertTrue(log.any { it.contains("System.loadLibrary(\"Xlorie\")") && it.contains("exists=n/a") })
        assertTrue(log.any { it.contains("APK /base.apk!/lib/arm64-v8a/libXlorie.so") })
        assertTrue(log.any { it.contains("java.lang.UnsatisfiedLinkError") })
        assertTrue(log.any { it.contains("X11NativeLoaderTest") })
    }

    @Test
    fun existingNativeDirLoadsWithoutTryingTheApkEntry() {
        val directory = File.createTempFile("nativedesk-native", "").parentFile
        val library = File(directory, "libXlorie.so").apply { writeText("stub") }
        try {
            val attempts = X11NativeLoader.attempts(directory.absolutePath, null, "arm64-v8a", "/base.apk")
            val loaded = mutableListOf<String>()
            assertTrue(
                X11NativeLoader.load(
                    attempts,
                    object : X11NativeLoader.Loader {
                        override fun load(path: String) {
                            loaded += path
                        }

                        override fun loadLibrary(name: String) {
                            error("should not fall back to loadLibrary")
                        }
                    },
                    object : X11NativeLoader.Log {
                        override fun line(message: String) {}
                    },
                ),
            )
            assertEquals(listOf(library.absolutePath), loaded)
        } finally {
            library.delete()
        }
    }
}
