package com.termux.app.desktop;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Repairs a Termux login-shell symlink that points at a doubled prefix, e.g.
 * {@code $PREFIX/bin//data/user/0/.../zsh}. Old termux-tools chsh releases
 * always prepended {@code $PREFIX/bin/}, even to an absolute path, so the
 * terminal could not start its shell at all.
 */
public final class LoginShellRepair {
    private LoginShellRepair() {
    }

    /** @return true when a broken link was replaced. */
    public static boolean repair(File home, File prefixBin) {
        if (home == null || prefixBin == null) return false;
        File termuxDirectory = new File(home, ".termux");
        File shellLink = new File(termuxDirectory, "shell");
        Path link = shellLink.toPath();
        try {
            if (!Files.isSymbolicLink(link)) return false;
            Path rawTarget = Files.readSymbolicLink(link);
            String raw = rawTarget.toString();
            File target = rawTarget.isAbsolute() ? rawTarget.toFile() : new File(termuxDirectory, raw);
            if (!raw.contains("/usr/bin//") && target.isFile() && target.canExecute()) return false;

            File replacement = firstExecutable(prefixBin, "zsh", "bash", "sh");
            if (replacement == null) return false;
            Files.deleteIfExists(link);
            if (!termuxDirectory.isDirectory() && !termuxDirectory.mkdirs()) return false;
            Files.createSymbolicLink(link, replacement.toPath());
            return true;
        } catch (IOException | UnsupportedOperationException exception) {
            return false;
        }
    }

    private static File firstExecutable(File directory, String... names) {
        for (String name : names) {
            File candidate = new File(directory, name);
            if (candidate.isFile() && candidate.canExecute()) return candidate;
        }
        return null;
    }
}
