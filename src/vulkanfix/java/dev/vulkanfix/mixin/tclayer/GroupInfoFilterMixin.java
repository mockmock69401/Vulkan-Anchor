package dev.vulkanfix.mixin.tclayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 2026-12-11 (Prominence II stutter): Accessories' Trinkets compat layer (TCLayer 3.8.1) answers filterGroupInfo with
 * String.replaceAll("(trinket_group_).*-", ""), which compiles the pattern on every call, and it runs for every slot of every
 * trinket query, on the render thread too: about 69 MB a second there, the largest share of what the collector had to clear. The
 * answer depends on the name alone, so names without the marker come back as they are and the others are answered once.
 */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "dev.emi.trinkets.compat.WrappingTrinketsUtils", remap = false)
public abstract class GroupInfoFilterMixin {
    @Unique
    private static final Pattern vulkanfix$GROUP_INFO = Pattern.compile("(trinket_group_).*-");
    @Unique
    private static final Map<String, String> vulkanfix$FILTERED = new ConcurrentHashMap<>();

    /**
     * @author vulkanfix
     * @reason replaceAll("(trinket_group_).*-", "") without compiling the pattern on every call
     */
    @Overwrite(remap = false)
    public static String filterGroupInfo(String name) {
        if (!name.contains("trinket_group_")) return name;
        String filtered = vulkanfix$FILTERED.get(name);
        if (filtered == null) {
            filtered = vulkanfix$GROUP_INFO.matcher(name).replaceAll("");
            //slot names are few; a map that somehow grew without end starts over
            if (vulkanfix$FILTERED.size() > 4096) vulkanfix$FILTERED.clear();
            vulkanfix$FILTERED.put(name, filtered);
        }
        return filtered;
    }
}
