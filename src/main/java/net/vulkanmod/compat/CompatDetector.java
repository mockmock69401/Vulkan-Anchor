package net.vulkanmod.compat;

import java.util.concurrent.ConcurrentHashMap;

public class CompatDetector {
    private static final ConcurrentHashMap<String, Boolean> loadedCache = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> versionCache = new ConcurrentHashMap<>();

    public static boolean isModLoaded(String modId) {
        if (modId == null) return false;
        String key = modId.toLowerCase();
        return loadedCache.computeIfAbsent(key, CompatDetector::checkModLoadedReflective);
    }

    private static boolean checkModLoadedReflective(String modId) {
        try {
            return net.vulkanmod.loader.Loader.isModLoaded(modId);
        } catch (Throwable t) {
            return false;
        }
    }

    public static String getModVersion(String modId) {
        if (modId == null) return "UNKNOWN";
        String key = modId.toLowerCase();
        return versionCache.computeIfAbsent(key, CompatDetector::getModVersionReflective);
    }

    private static String getModVersionReflective(String modId) {
        try {
            return net.vulkanmod.loader.Loader.modVersion(modId).orElse("UNKNOWN");
        } catch (Throwable t) {
            return "UNKNOWN";
        }
    }
}

