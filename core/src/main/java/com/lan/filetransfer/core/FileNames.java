package com.lan.filetransfer.core;

import java.io.File;
import java.io.IOException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/** Portable names and canonical confinement; never accepts a caller-supplied path. */
public final class FileNames {
    private FileNames() { }
    public static String clean(String input) {
        String value = Normalizer.normalize(input == null ? "" : input, Normalizer.Form.NFC)
                .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        value = value.replaceAll("^[. ]+|[. ]+$", "");
        if (value.isEmpty()) value = "未命名文件";
        if (value.matches("(?i)(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(\\..*)?")) value = "_" + value;
        // Bound by UTF-8 bytes rather than UTF-16 units; do not split emoji surrogate pairs.
        while (value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 180) {
            value = value.substring(0, value.offsetByCodePoints(value.length(), -1));
        }
        if (value.toLowerCase(Locale.ROOT).endsWith(".part")) value += ".file";
        return value;
    }
    public static String numbered(String name, int n) {
        if (n == 0) return name;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) + "(" + n + ")" + name.substring(dot) : name + "(" + n + ")";
    }
    public static String unique(String name, Set<String> used) {
        String base = clean(name);
        for (int n = 0; n < 100000; n++) { String s = numbered(base, n); if (!used.contains(s)) return s; }
        throw new IllegalStateException("同名文件过多");
    }
    public static File confined(File root, String leaf) throws IOException {
        if (leaf == null || leaf.isEmpty() || leaf.equals(".") || leaf.equals("..")
                || leaf.contains("/") || leaf.contains("\\") || new File(leaf).isAbsolute()) {
            throw new ApiException(400, "INVALID_PATH", "不允许使用路径或目录穿越");
        }
        File canonicalRoot = root.getCanonicalFile();
        File candidate = new File(canonicalRoot, leaf);
        if (!candidate.getCanonicalFile().getParentFile().equals(canonicalRoot)
                || java.nio.file.Files.isSymbolicLink(candidate.toPath())) {
            throw new ApiException(403, "PATH_ESCAPE", "拒绝访问共享目录之外的文件");
        }
        return candidate;
    }
    public static String size(long bytes) {
        if (bytes < 0) return "未知大小";
        if (bytes < 1024) return bytes + " B";
        double n = bytes; String[] units = {"B", "KB", "MB", "GB", "TB", "PB"}; int i = 0;
        while (n >= 1024 && i < units.length - 1) { n /= 1024; i++; }
        return String.format(Locale.ROOT, "%.1f %s", n, units[i]);
    }
}
