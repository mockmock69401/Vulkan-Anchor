package net.vulkanmod.config.gui;

import net.vulkanmod.config.option.Option;

/**
 * A titled group of options, drawn as one card; note, when not null or empty, is a line of text shown under them (wrapped to the list's
 * width).
 * folds: 2026-12-06 (the user: "각 셰이더 하위메뉴들을 아코디언 형태로 묶어봐줘"), null or the accordions in the block, each over a run of its
 * options (Fold). An option in no fold is always shown.
 */
public record OptionBlock(String title, Option<?>[] options, String note, Fold[] folds) {

    public OptionBlock(String title, Option<?>[] options) {
        this(title, options, null, null);
    }

    public OptionBlock(String title, Option<?>[] options, String note) {
        this(title, options, note, null);
    }

    /**
     * An accordion over options[start .. start + count). led: its first option is the header (its row shows the option and a chevron; the
     * others fold under it), else the header is title with a chevron. key names it for its open or closed state (FoldState), which
     * outlives the screen; it is unique across the screen.
     */
    public record Fold(String key, String title, int start, int count, boolean led) {
        public boolean holds(int option) {
            return option >= this.start && option < this.start + this.count;
        }
    }

    /** The fold whose run holds option i, or null. */
    public Fold foldOf(int i) {
        if (this.folds == null) return null;
        for (Fold f : this.folds) if (f.holds(i)) return f;
        return null;
    }
}
