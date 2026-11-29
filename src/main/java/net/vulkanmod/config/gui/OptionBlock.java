package net.vulkanmod.config.gui;

import net.vulkanmod.config.option.Option;

/**
 * A titled group of options; note, when not null or empty, is a line of text shown under them (wrapped to the list's width).
 * subtitles: 2026-11-29, null or one per option: the subtitle shown above that option, null where none; an option under a
 * subtitle lines up with the others.
 */
public record OptionBlock(String title, Option<?>[] options, String note, String[] subtitles) {

    public OptionBlock(String title, Option<?>[] options) {
        this(title, options, null, null);
    }

    public OptionBlock(String title, Option<?>[] options, String note) {
        this(title, options, note, null);
    }
}

