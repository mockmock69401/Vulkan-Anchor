package net.vulkanmod.config.option;

import net.vulkanmod.config.gui.OptionBlock;
import net.vulkanmod.config.gui.VOptionList;

public class OptionPage {
    public final String name;
    public OptionBlock[] optionBlocks;
    private VOptionList optionList;
    private int order;
    /** 2026-12-06: what the page shows above its list (the colours page's preview), or null. */
    private net.vulkanmod.config.gui.PageHeader header;
    /**
     * 2026-12-06 (the user: "셰이더 후처리를 없애고 왼쪽 탭에서 ON/OFF 토글을 만들어줘"): the switch the settings window shows in its sidebar
     * instead of in this page's list, or null. It stays in its own block of optionBlocks (Apply, Undo and the pilot find it there); the
     * list leaves that block out.
     */
    private Option<Boolean> masterSwitch;

    public OptionPage(String name, OptionBlock[] optionBlocks) {
        this.name = name;
        this.optionBlocks = optionBlocks;
    }

    public void createList(int x, int y, int width, int height, int itemHeight) {
        this.optionList = new VOptionList(x, y, width, height, itemHeight);
        java.util.List<OptionBlock> shown = new java.util.ArrayList<>();
        for (OptionBlock block : this.optionBlocks) {
            boolean onlySwitch = this.masterSwitch != null && block.options().length == 1 && block.options()[0] == this.masterSwitch;
            if (!onlySwitch) shown.add(block);
        }
        this.optionList.addAll(shown.toArray(OptionBlock[]::new));
    }

    public OptionPage setMasterSwitch(Option<Boolean> option) {
        this.masterSwitch = option;
        return this;
    }

    public Option<Boolean> getMasterSwitch() {
        return this.masterSwitch;
    }

    public OptionPage setHeader(net.vulkanmod.config.gui.PageHeader header) {
        this.header = header;
        return this;
    }

    public net.vulkanmod.config.gui.PageHeader getHeader() {
        return this.header;
    }

    public VOptionList getOptionList() {
        return this.optionList;
    }

    public boolean optionChanged() {
        boolean changed = false;
        for (var block : this.optionBlocks) {
            for (var option : block.options()) {
                if (option.isChanged())
                    changed = true;
            }
        }
        return changed;
    }

    public void applyOptionChanges() {
        for (var block : this.optionBlocks) {
            for (var option : block.options()) {
                if (option.isChanged()) {
                    option.apply();
                }
            }
        }
    }

    public void updateOptionStates() {
        for (var block : this.optionBlocks) {
            for (var option : block.options()) {
                option.updateActiveState();
            }
        }
    }

    public void resetToOriginalState() {
        for (var block : this.optionBlocks) {
            for (var option : block.options()) {
                option.resetValue();
            }
        }
    }

    public void setOrder(int order) {
        this.order = order;
    }

    public int getOrder() {
        return order;
    }
}