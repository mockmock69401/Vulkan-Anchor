package net.vulkanmod.config.gui;

import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.vulkanmod.config.option.OptionPage;

import java.util.List;
import java.util.function.Supplier;

public class ModSettingsEntry {
    public final FormattedText modName;
    public final Supplier<ResourceLocation> iconSupplier;
    private final Supplier<List<OptionPage>> optionPageSupplier;
    private final Runnable onApply;

    private ResourceLocation icon;
    List<OptionPage> pages;

    /**
     * 2026-12-06 (the user: "셰이더 전체 메뉴를 그래픽 하위로 옮겨줘. 셰이더 설정 버튼을 누르면 별도의 모달 창이 떠야 해"): the translation key of
     * the page (of another entry) that shows this entry as a button opening its pages in a modal window, or null: its pages are in the
     * sidebar.
     */
    private String hostPageKey;
    private net.minecraft.network.chat.Component openLabel;
    private boolean ownModal;

    public ModSettingsEntry(FormattedText modName, Supplier<ResourceLocation> iconSupplier, Supplier<List<OptionPage>> optionPageSupplier, Runnable onApply) {
        this.modName = modName;
        this.iconSupplier = iconSupplier;
        this.optionPageSupplier = optionPageSupplier;
        this.onApply = onApply;
    }

    /** Shows this entry's pages in a modal opened by a button labelled label on the page named by hostPageKey (VOptionScreen). */
    public ModSettingsEntry inModal(String hostPageKey, net.minecraft.network.chat.Component label) {
        this.hostPageKey = hostPageKey;
        this.openLabel = label;
        return this;
    }

    /** 2026-12-08: shows this entry's pages only in a modal opened from code (a shader pack's options), with no button on any page. */
    public ModSettingsEntry ownModal() {
        this.ownModal = true;
        return this;
    }

    public boolean isModal() {
        return this.hostPageKey != null || this.ownModal;
    }

    public String hostPageKey() {
        return this.hostPageKey;
    }

    public net.minecraft.network.chat.Component openLabel() {
        return this.openLabel;
    }

    public List<OptionPage> initPages() {
        this.pages = this.optionPageSupplier.get();
        return this.pages;
    }

    public List<OptionPage> getPages() {
        return pages;
    }

    public ResourceLocation getIcon() {
        if (this.icon == null) {
            this.icon = this.iconSupplier.get();
        }

        return icon;
    }

    public void runOnApply() {
        onApply.run();
    }
}
