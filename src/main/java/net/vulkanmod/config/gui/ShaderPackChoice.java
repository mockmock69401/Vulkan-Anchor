package net.vulkanmod.config.gui;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * 2026-12-07 (the user: "셰이더 설정 내에서 다른 셰이더 사용하기 버튼을 추가해 UI를 만들어줘"): the shader pack picked on the settings
 * screen, waiting for Apply like the screen's options. VOptionScreen counts it in its changed state, Apply writes it (PackRuntime.choose)
 * and Undo puts the applied pick back. A null name is none: Vulkan Anchor's own shaders.
 */
public final class ShaderPackChoice {
    private String applied;
    private String selected;
    private final Consumer<String> writer;

    /** applied: the pick in force now; writer: what Apply hands the new pick to. */
    public ShaderPackChoice(String applied, Consumer<String> writer) {
        this.applied = applied;
        this.selected = applied;
        this.writer = writer;
    }

    /** The pick in force (applied), or null for none. */
    public String applied() {
        return this.applied;
    }

    /** The pick shown on the screen, applied or waiting for Apply, or null for none. */
    public String selected() {
        return this.selected;
    }

    public void select(String name) {
        this.selected = name;
    }

    /** Whether the pick on the screen waits for Apply. */
    public boolean changed() {
        return !Objects.equals(this.applied, this.selected);
    }

    /** Apply: the pick on the screen is written and is in force from now. */
    public void apply() {
        if (!this.changed()) return;
        this.writer.accept(this.selected);
        this.applied = this.selected;
    }

    /** Undo: the pick in force is shown again. */
    public void undo() {
        this.selected = this.applied;
    }

    /** A pack's name as shown: its file name without ".zip" and without Minecraft's formatting codes (§l...). */
    public static String displayName(String fileName) {
        String name = fileName.replaceAll("§.", "");
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) name = name.substring(0, name.length() - 4);
        return name.strip();
    }
}
