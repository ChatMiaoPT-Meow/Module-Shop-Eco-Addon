package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 无 AtomLib 环境下的职业专精与国库状态原版回退界面（支持普通玩家查看等级/切换专注，管理员跳转专精配置）。
 */
public final class ProfessionFallbackScreen extends Screen {
    public ProfessionFallbackScreen() {
        super(Component.translatable("tab.module_shop_eco.profession"));
    }

    @Override
    protected void init() {
        EcoClientBootstrap.requestSync();
        int pw = Math.min(340, this.width - 24);
        int ph = Math.min(220, this.height - 24);
        int left = (this.width - pw) / 2;
        int top = (this.height - ph) / 2;

        addRenderableWidget(Button.builder(
                        Component.translatable(EcoClientState.focusSellEnabled
                                ? "gui.module_shop_eco.profession.focus_on"
                                : "gui.module_shop_eco.profession.focus_off"),
                        b -> {
                            EcoClientBootstrap.sendToggleFocus();
                            b.setMessage(Component.translatable(!EcoClientState.focusSellEnabled
                                    ? "gui.module_shop_eco.profession.focus_on"
                                    : "gui.module_shop_eco.profession.focus_off"));
                        })
                .bounds(left + 10, top + ph - 26, 116, 18).build());

        if (EcoClientState.canAdmin) {
            addRenderableWidget(Button.builder(
                            Component.translatable("gui.module_shop_eco.profession.config_btn"),
                            b -> {
                                if (this.minecraft != null) {
                                    this.minecraft.gui.setScreen(new ProfessionConfigScreen(this));
                                }
                            })
                    .bounds(left + 132, top + ph - 26, 100, 18).build());
        }

        addRenderableWidget(Button.builder(Component.translatable("gui.module_shop_eco.cancel"), b -> onClose())
                .bounds(left + pw - 72, top + ph - 26, 62, 18).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        extractTransparentBackground(g);
        int pw = Math.min(340, this.width - 24);
        int ph = Math.min(220, this.height - 24);
        int left = (this.width - pw) / 2;
        int top = (this.height - ph) / 2;

        g.fill(left, top, left + pw, top + ph, 0xE6141822);
        g.centeredText(this.font, this.title, left + pw / 2, top + 10, 0xFFFFFFFF);

        EcoHomeWidget.Summary s = EcoHomeWidget.currentSummary();
        String summaryLine = Component.translatable("gui.module_shop_eco.profession.focus_now").getString()
                + ": " + s.focusPoints() + "/" + s.focusMax()
                + "  |  " + Component.translatable("gui.module_shop_eco.home_widget.treasury", s.treasuryBalance()).getString()
                + " (" + s.healthPct() + "%)";
        g.text(this.font, summaryLine, left + 12, top + 26, 0xFFFFCC66, false);

        boolean zh = EcoClientBootstrap.isZhClient();
        List<EcoClientState.ProfessionView> list = EcoClientState.professions;
        int rowY = top + 44;
        int maxY = top + ph - 36;
        for (EcoClientState.ProfessionView pv : list) {
            if (rowY + 14 > maxY) {
                break;
            }
            String line = String.format(Locale.ROOT, "%s  Lv.%d  (+%.1f%% · %.1f)",
                    pv.localizedName(zh), pv.level, pv.bonusPct, pv.focusCost);
            g.text(this.font, line, left + 12, rowY, 0xFFE8ECF2, false);
            rowY += 15;
        }
        super.extractRenderState(g, mx, my, partialTick);
    }

    @Override
    public void onClose() {
        ShopModules.back();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
