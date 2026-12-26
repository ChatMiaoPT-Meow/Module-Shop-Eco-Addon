package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.ItemOverlay;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import io.github.humbleui.skija.Canvas;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * 玩家个人主页（Home）上的 Eco 经济与职业专精卡片（基于公开 MIT API 1.9.0 {@link HomeWidget}）。
 *
 * <p>展示：
 * <ul>
 *   <li>玩家当前最高职业与等级（含物品图标）+ 今日专注点余额与进度条；</li>
 *   <li>官方总钱箱水位与收购景气健康系数；</li>
 *   <li>点击卡片任意区域直接跳转至侧栏「职业专精」详情页。</li>
 * </ul>
 */
public final class EcoHomeWidget implements HomeWidget {
    @Override
    public String id() {
        return EcoClientState.HOME_WIDGET_ID;
    }

    @Override
    public Span span() {
        return Span.HALF;
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public float preferredHeight(float availableWidth) {
        return 68.0F;
    }

    @Override
    public boolean isVisible() {
        return EcoClientState.ecoEnabled || EcoClientState.profEnabled;
    }

    /** 纯方法汇总卡片展示摘要（便于无 Skija 环境的 JUnit 安全单测）。 */
    public record Summary(
            String topProfessionLabel,
            int focusPoints,
            int focusMax,
            float focusRatio,
            boolean focusOn,
            long treasuryBalance,
            int healthPct,
            @org.jetbrains.annotations.Nullable ItemStack topIcon
    ) {}

    public static Summary currentSummary() {
        boolean zh = EcoClientBootstrap.isZhClient();
        String topLabel = "—";
        int bestLv = 0;
        ItemStack icon = null;
        for (EcoClientState.ProfessionView pv : EcoClientState.professions) {
            if (pv != null && pv.level > bestLv) {
                bestLv = pv.level;
                topLabel = pv.localizedName(zh) + " Lv." + pv.level;
                icon = pv.icon;
            }
        }
        int fMax = Math.max(1, EcoClientState.focusMax);
        int fNow = Math.max(0, Math.min(fMax, EcoClientState.focusPoints));
        float ratio = Math.max(0.0F, Math.min(1.0F, fNow / (float) fMax));
        int healthPct = Math.max(0, (int) Math.round(EcoClientState.treasuryHealth * 100.0D));
        return new Summary(topLabel, fNow, fMax, ratio, EcoClientState.focusSellEnabled,
                Math.max(0L, EcoClientState.treasuryBalance), healthPct, icon);
    }

    @Override
    public void render(Canvas canvas, Context ctx) {
        float x = ctx.x();
        float y = ctx.y();
        float w = ctx.w();
        float h = ctx.h();

        int bg = ctx.hovered() ? ShopTheme.rowHover() : ShopTheme.card();
        int border = ctx.hovered() ? ShopTheme.accent() : ShopTheme.borderDim();
        Draw.fill(canvas, x, y, w, h, 5.0F, bg);
        Draw.stroke(canvas, x, y, w, h, 5.0F, ctx.hovered() ? 0.95F : 0.75F, border);

        Summary s = currentSummary();
        float pad = 9.0F;
        float ix = x + pad;
        float iw = Math.max(20.0F, w - pad * 2.0F);

        // 顶部标题行 + 状态角标（统一 68px 卡片基准线：y + 13）
        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = Component.translatable(
                s.focusOn() ? "gui.module_shop_eco.home_widget.focus_on" : "gui.module_shop_eco.home_widget.focus_off")
                .getString();
        float badgeW = V2.tagWidth(badge);
        V2.bold(canvas, title, V2.FS, ShopTheme.text(), ix, y + 13.0F, Math.max(20.0F, iw - badgeW - 4.0F),
                Text.Align.LEFT);
        V2.tag(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(),
                x + w - pad - badgeW + 3.0F, y + 13.0F);

        // 中部行 1：主力职业 + 专注点（统一基线：y + 29）
        float row1Y = y + 29.0F;
        float iconOffset = 0.0F;
        ItemOverlay items = ctx.items();
        if (items != null && s.topIcon() != null && !s.topIcon().isEmpty()) {
            items.add(s.topIcon(), ix, row1Y - 6.0F, 12.0F, false);
            iconOffset = 15.0F;
        }
        String focusStr = s.focusPoints() + "/" + s.focusMax();
        float focusW = Math.min(iw * 0.42F, V2.width(focusStr, V2.FS_S, true) + 4.0F);
        V2.bold(canvas, s.topProfessionLabel(), V2.FS_S, ShopTheme.accent(),
                ix + iconOffset, row1Y, Math.max(16.0F, iw - iconOffset - focusW - 4.0F), Text.Align.LEFT);
        V2.bold(canvas, focusStr, V2.FS_S, ShopTheme.text2(),
                x + w - pad - focusW, row1Y, focusW, Text.Align.RIGHT);

        // 专注进度条（统一基线：y + 41）
        V2.bar(canvas, ix, y + 41.0F, iw, s.focusRatio(), ShopTheme.accent());

        // 底部行：官方总钱箱 + 收购景气度（统一底基线：y + h - 11）
        float row2Y = y + h - 11.0F;
        String treasuryStr = Component.translatable("gui.module_shop_eco.home_widget.treasury",
                V2.money(s.treasuryBalance())).getString();
        String healthStr = Component.translatable("gui.module_shop_eco.home_widget.health",
                s.healthPct()).getString();
        float healthW = Math.min(iw * 0.45F, V2.width(healthStr, V2.FS_XS, false) + 4.0F);
        V2.text(canvas, treasuryStr, V2.FS_XS, ShopTheme.gold(),
                ix, row2Y, Math.max(16.0F, iw - healthW - 4.0F), Text.Align.LEFT);
        int healthColor = s.healthPct() >= 95 ? ShopTheme.green()
                : (s.healthPct() >= 70 ? ShopTheme.gold() : ShopTheme.red());
        V2.text(canvas, healthStr, V2.FS_XS, healthColor,
                x + w - pad - healthW, row2Y, healthW, Text.Align.RIGHT);

        if (ctx.hovered()) {
            ctx.textTooltip(Component.translatable("gui.module_shop_eco.home_widget.tooltip"));
        }
    }

    @Override
    public boolean mouseClicked(Context ctx, double mouseX, double mouseY, int button) {
        if (button != 0 || !ctx.contains(mouseX, mouseY)) {
            return false;
        }
        EcoClientBootstrap.playClickSound();
        ctx.openModule(EcoClientState.MODULE_ID);
        return true;
    }
}
