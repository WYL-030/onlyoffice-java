package com.onlyoffice.document.batch;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 以解压后的同级目录为单位分配安全名称，保留中文和常用文件扩展名。@author WangYunL */
public final class LibraryFolderZipNames {
    private static final int MAX_COMPONENT_BYTES = 220;
    private static final int MAX_EXTENSION_LENGTH = 24;
    private static final Pattern INVALID = Pattern.compile("[\\\\/:*?\"<>|\\p{Cc}\\p{Cf}]");
    private static final Pattern TRAILING = Pattern.compile("[. ]+$");
    private static final Pattern DEVICE = Pattern.compile("(?:con|prn|aux|nul|conin\\$|conout\\$|com[1-9]|lpt[1-9])(?:\\..*)?");
    private final Set<String> used = new HashSet<>();

    public String allocate(String original, boolean directory) {
        String name = safeComponent(original);
        int dot = name.lastIndexOf('.');
        boolean hasExtension = !directory && dot > 0 && name.length() - dot <= MAX_EXTENSION_LENGTH;
        String extension = hasExtension ? name.substring(dot) : "";
        String stem = hasExtension ? name.substring(0, dot) : name;
        String candidate = fit(stem, extension);
        for (int number = 2; !used.add(key(candidate)); number++) {
            candidate = fit(stem, " (" + number + ")" + extension);
        }
        return candidate;
    }

    private static String safeComponent(String value) {
        String name = TRAILING.matcher(INVALID.matcher(value).replaceAll("_").trim()).replaceFirst("");
        String key = key(name);
        if (key.isEmpty()) {
            return "_";
        }
        return DEVICE.matcher(key).matches() ? "_" + name : name;
    }

    private static String fit(String stem, String suffix) {
        int remaining = MAX_COMPONENT_BYTES - suffix.getBytes(StandardCharsets.UTF_8).length;
        int end = stem.length();
        while (stem.substring(0, end).getBytes(StandardCharsets.UTF_8).length > remaining) {
            end = stem.offsetByCodePoints(end, -1);
        }
        return TRAILING.matcher(stem.substring(0, end) + suffix).replaceFirst("");
    }

    private static String key(String name) {
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
        return TRAILING.matcher(normalized).replaceFirst("");
    }
}
