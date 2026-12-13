package com.termux.x11;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Resolves and loads libXlorie.so without relying on the compressed APK entry.
 * Kept free of Android classes so the candidate order and failure log can be
 * exercised on a plain JVM.
 */
public final class X11NativeLoader {
    public interface Loader {
        void load(String path) throws Throwable;

        void loadLibrary(String name) throws Throwable;
    }

    public interface Log {
        void line(String message);

        default void stackTrace(Throwable throwable) {
            StringWriter writer = new StringWriter();
            throwable.printStackTrace(new PrintWriter(writer));
            line(writer.toString().trim());
        }
    }

    public static final class Attempt {
        public final String label;
        public final String path;
        public final boolean loadLibrary;

        public Attempt(String label, String path, boolean loadLibrary) {
            this.label = label;
            this.path = path;
            this.loadLibrary = loadLibrary;
        }
    }

    private X11NativeLoader() {
    }

    public static String mapAbi(String abi) {
        if ("arm64-v8a".equals(abi)) return "arm64";
        if ("armeabi-v7a".equals(abi)) return "arm";
        if ("x86_64".equals(abi)) return "x86_64";
        if ("x86".equals(abi)) return "x86";
        return abi == null ? "" : abi;
    }

    public static String firstClasspathEntry(String classpath) {
        if (classpath == null || classpath.isEmpty()) return null;
        int separator = classpath.indexOf(File.pathSeparatorChar);
        return separator < 0 ? classpath : classpath.substring(0, separator);
    }

    public static List<Attempt> attempts(String nativeDir, String classpath, String abi, String apkPath) {
        List<Attempt> attempts = new ArrayList<>();
        Set<String> paths = new LinkedHashSet<>();

        if (nativeDir != null && !nativeDir.isEmpty()) {
            String path = new File(nativeDir, "libXlorie.so").getAbsolutePath();
            if (paths.add(path)) attempts.add(new Attempt("ND_X11_NATIVE_DIR", path, false));
        }

        String entry = firstClasspathEntry(classpath);
        if (entry != null && !entry.isEmpty()) {
            File entryFile = new File(entry);
            File directory = entryFile.isDirectory() ? entryFile : entryFile.getParentFile();
            if (directory != null) {
                String path = new File(new File(directory, "lib"), mapAbi(abi) + "/libXlorie.so").getAbsolutePath();
                if (paths.add(path)) attempts.add(new Attempt("CLASSPATH/lib", path, false));
            }
        }

        attempts.add(new Attempt("System.loadLibrary", null, true));

        if (apkPath != null && !apkPath.isEmpty()) {
            String path = apkPath + "!/lib/" + abi + "/libXlorie.so";
            if (paths.add(path)) attempts.add(new Attempt("APK", path, false));
        }
        return attempts;
    }

    public static boolean load(List<Attempt> attempts, Loader loader, Log log) {
        for (Attempt attempt : attempts) {
            String shown = attempt.loadLibrary ? "System.loadLibrary(\"Xlorie\")" : attempt.path;
            boolean exists = !attempt.loadLibrary && new File(attempt.path).isFile();
            log.line("X11 native load attempt: " + attempt.label + " " + shown +
                " exists=" + (attempt.loadLibrary ? "n/a" : String.valueOf(exists)));
            // The APK entry is not a real filesystem path; System.load can still
            // open it when the library is stored uncompressed, so try it last.
            if (!attempt.loadLibrary && !exists && !"APK".equals(attempt.label)) continue;

            try {
                if (attempt.loadLibrary)
                    loader.loadLibrary("Xlorie");
                else
                    loader.load(attempt.path);
                log.line("X11 native library loaded: " + shown);
                return true;
            } catch (Throwable throwable) {
                log.line("X11 native library failed: " + shown + ": " + throwable);
                log.stackTrace(throwable);
            }
        }
        return false;
    }
}
