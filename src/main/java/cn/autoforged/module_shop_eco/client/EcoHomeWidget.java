package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgets;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.ItemOverlay;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * 玩家个人主页（Home）上的 Eco 经济与职业专精小组件（基于公开 MIT API 1.9.0 {@link HomeWidget}）。
 *
 * <p>原生支持 iOS 风格三档尺寸自适应（由宿主统一绘制 5px 圆角底板与 0.75px 外框）：
 * <ul>
 *   <li>{@link Size#SMALL}（1×1，68px）：主力职业 + 专注进度条 + 国库与景气度；</li>
 *   <li>{@link Size#MEDIUM}（2×1，68px）：全宽横栏，完整呈现主力职业、专注点、国库景气度与今日钱箱收支；</li>
 *   <li>{@link Size#LARGE}（2×2，144px）：完整仪表盘，展开前 3 活跃职业进度条、加成比例、专注点与今日钱箱收支；</li>
 *   <li>右键菜单附带「打开职业专精」与「开启/关闭专注精销」快捷操作。</li>
 * </ul>
 */
public final class EcoHomeWidget implements HomeWidget {
    @Override
    public String id() {
        return EcoClientState.HOME_WIDGET_ID;
    }

    @Override
    public Component displayName() {
        return Component.translatable("gui.module_shop_eco.home_widget.title");
    }

    @Override
    public Span span() {
        return Span.HALF;
    }

    @Override
    public Set<Size> supportedSizes() {
        return EnumSet.allOf(Size.class);
    }

    @Override
    public Size defaultSize() {
        return Size.MEDIUM;
    }

    @Override
    public boolean defaultEnabled() {
        return true;
    }

    @Override
    public boolean hostDrawsCardChrome() {
        return true;
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public float preferredHeight(float availableWidth) {
        return HomeWidgets.UNIT_HEIGHT;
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
            long treasuryInToday,
            long treasuryOutToday,
            int healthPct,
            @org.jetbrains.annotations.Nullable ItemStack topIcon,
            List<EcoClientState.ProfessionView> topProfessions
    ) {}

    public static Summary currentSummary() {
        boolean zh = EcoClientBootstrap.isZhClient();
        List<EcoClientState.ProfessionView> sorted = new ArrayList<>();
        for (EcoClientState.ProfessionView pv : EcoClientState.professions) {
            if (pv != null) {
                sorted.add(pv);
            }
        }
        sorted.sort(Comparator.comparingInt((EcoClientState.ProfessionView p) -> p.level).reversed()
                .thenComparingLong((EcoClientState.ProfessionView p) -> p.xp).reversed());

        String topLabel = "—";
        ItemStack icon = null;
        if (!sorted.isEmpty()) {
            EcoClientState.ProfessionView best = sorted.get(0);
            topLabel = best.localizedName(zh) + " Lv." + best.level;
            icon = best.icon;
        }
        int fMax = Math.max(1, EcoClientState.focusMax);
        int fNow = Math.max(0, Math.min(fMax, EcoClientState.focusPoints));
        float ratio = Math.max(0.0F, Math.min(1.0F, fNow / (float) fMax));
        int healthPct = Math.max(0, (int) Math.round(EcoClientState.treasuryHealth * 100.0D));
        List<EcoClientState.ProfessionView> top3 = sorted.size() > 3 ? List.copyOf(sorted.subList(0, 3)) : List.copyOf(sorted);
        return new Summary(topLabel, fNow, fMax, ratio, EcoClientState.focusSellEnabled,
                Math.max(0L, EcoClientState.treasuryBalance),
                Math.max(0L, EcoClientState.treasuryInToday),
                Math.max(0L, EcoClientState.treasuryOutToday),
                healthPct, icon, top3);
    }

    @Override
    public void render(Canvas canvas, Context ctx) {
        Summary s = currentSummary();
        Size size = ctx.size();
        switch (size) {
            case LARGE -> renderLarge(canvas, ctx, s);
            case MEDIUM -> renderMedium(canvas, ctx, s);
            default -> renderSmall(canvas, ctx, s);
        }
        if (ctx.hovered()) {
            ctx.textTooltip(Component.translatable("gui.module_shop_eco.home_widget.tooltip"));
        }
    }

    private void renderSmall(Canvas canvas, Context ctx, Summary s) {
        float x = ctx.x();
        float y = ctx.y();
        float w = ctx.w();
        float h = ctx.h();
        float pad = ctx.pad();
        float ix = x + pad;
        float iw = Math.max(20.0F, w - pad * 2.0F);

        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        float badgeW = V2.tagWidth(badge);
        V2.bold(canvas, title, V2.FS, ShopTheme.text(), ix, y + 13.0F, Math.max(20.0F, iw - badgeW - 4.0F),
                Text.Align.LEFT);
        V2.tag(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(),
                x + w - pad - badgeW + 3.0F, y + 13.0F);

        float row1Y = y + 29.0F;
        float iconOffset = drawSmallIcon(ctx.items(), s.topIcon(), ix, row1Y);
        String focusStr = s.focusPoints() + "/" + s.focusMax();
        float focusW = Math.min(iw * 0.42F, V2.width(focusStr, V2.FS_S, true) + 4.0F);
        V2.bold(canvas, s.topProfessionLabel(), V2.FS_S, ShopTheme.accent(),
                ix + iconOffset, row1Y, Math.max(16.0F, iw - iconOffset - focusW - 4.0F), Text.Align.LEFT);
        V2.bold(canvas, focusStr, V2.FS_S, ShopTheme.text2(),
                x + w - pad - focusW, row1Y, focusW, Text.Align.RIGHT);

        V2.bar(canvas, ix, y + 41.0F, iw, s.focusRatio(), ShopTheme.accent());

        float row2Y = y + h - 11.0F;
        String treasuryStr = Component.translatable("gui.module_shop_eco.home_widget.treasury",
                V2.money(s.treasuryBalance())).getString();
        String healthStr = Component.translatable("gui.module_shop_eco.home_widget.health",
                s.healthPct()).getString();
        float healthW = Math.min(iw * 0.45F, V2.width(healthStr, V2.FS_XS, false) + 4.0F);
        V2.text(canvas, treasuryStr, V2.FS_XS, ShopTheme.gold(),
                ix, row2Y, Math.max(16.0F, iw - healthW - 4.0F), Text.Align.LEFT);
        V2.text(canvas, healthStr, V2.FS_XS, healthColor(s.healthPct()),
                x + w - pad - healthW, row2Y, healthW, Text.Align.RIGHT);
    }

    private void renderMedium(Canvas canvas, Context ctx, Summary s) {
        float x = ctx.x();
        float y = ctx.y();
        float w = ctx.w();
        float h = ctx.h();
        float pad = ctx.pad();
        float ix = x + pad;
        float iw = Math.max(40.0F, w - pad * 2.0F);

        // 顶行：标题 + 状态角标 + 右侧国库景气摘要
        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        float badgeW = V2.tagWidth(badge);
        String rightMeta = Component.translatable("gui.module_shop_eco.home_widget.treasury_inline",
                V2.money(s.treasuryBalance()), s.healthPct()).getString();
        float metaW = Math.min(iw * 0.45F, V2.width(rightMeta, V2.FS_XS, false) + 4.0F);
        float titleMaxW = Math.max(24.0F, iw - badgeW - metaW - 10.0F);
        float usedTitleW = V2.bold(canvas, title, V2.FS, ShopTheme.text(), ix, y + 13.0F, titleMaxW, Text.Align.LEFT);
        V2.tag(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(),
                ix + Math.min(titleMaxW, usedTitleW) + 5.0F, y + 13.0F);
        V2.text(canvas, rightMeta, V2.FS_XS, healthColor(s.healthPct()),
                x + w - pad - metaW, y + 13.0F, metaW, Text.Align.RIGHT);

        // 中行：主力职业（带图标）+ 右侧专注点
        float row1Y = y + 29.0F;
        float iconOffset = drawSmallIcon(ctx.items(), s.topIcon(), ix, row1Y);
        String focusStr = Component.translatable("gui.module_shop_eco.home_widget.focus_label",
                s.focusPoints(), s.focusMax()).getString();
        float focusW = Math.min(iw * 0.46F, V2.width(focusStr, V2.FS_S, true) + 4.0F);
        V2.bold(canvas, s.topProfessionLabel(), V2.FS_S, ShopTheme.accent(),
                ix + iconOffset, row1Y, Math.max(20.0F, iw - iconOffset - focusW - 6.0F), Text.Align.LEFT);
        V2.bold(canvas, focusStr, V2.FS_S, ShopTheme.text2(),
                x + w - pad - focusW, row1Y, focusW, Text.Align.RIGHT);

        V2.bar(canvas, ix, y + 41.0F, iw, s.focusRatio(), ShopTheme.accent());

        // 底行：今日钱箱收支 + 右侧引导
        float row2Y = y + h - 11.0F;
        String flowStr = Component.translatable("gui.module_shop_eco.home_widget.today_flow",
                V2.money(s.treasuryInToday()), V2.money(s.treasuryOutToday())).getString();
        String openHint = Component.translatable("gui.module_shop_eco.home_widget.open_hint").getString();
        float hintW = Math.min(iw * 0.42F, V2.width(openHint, V2.FS_XS, false) + 4.0F);
        V2.text(canvas, flowStr, V2.FS_XS, ShopTheme.gold(),
                ix, row2Y, Math.max(20.0F, iw - hintW - 6.0F), Text.Align.LEFT);
        V2.text(canvas, openHint, V2.FS_XS, ShopTheme.text3(),
                x + w - pad - hintW, row2Y, hintW, Text.Align.RIGHT);
    }

    private void renderLarge(Canvas canvas, Context ctx, Summary s) {
        float x = ctx.x();
        float y = ctx.y();
        float w = ctx.w();
        float h = ctx.h();
        float pad = ctx.pad();
        float ix = x + pad;
        float iw = Math.max(40.0F, w - pad * 2.0F);
        boolean zh = EcoClientBootstrap.isZhClient();

        // 顶行：标题 + 精销状态角标 + 右侧国库与景气度
        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        float badgeW = V2.tagWidth(badge);
        String rightMeta = Component.translatable("gui.module_shop_eco.home_widget.treasury_inline",
                V2.money(s.treasuryBalance()), s.healthPct()).getString();
        float metaW = Math.min(iw * 0.48F, V2.width(rightMeta, V2.FS_XS, false) + 4.0F);
        float titleMaxW = Math.max(24.0F, iw - badgeW - metaW - 10.0F);
        float usedTitleW = V2.bold(canvas, title, V2.FS, ShopTheme.text(), ix, y + 13.0F, titleMaxW, Text.Align.LEFT);
        V2.tag(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(),
                ix + Math.min(titleMaxW, usedTitleW) + 5.0F, y + 13.0F);
        V2.text(canvas, rightMeta, V2.FS_XS, healthColor(s.healthPct()),
                x + w - pad - metaW, y + 13.0F, metaW, Text.Align.RIGHT);

        // 专注条区域
        String focusStr = Component.translatable("gui.module_shop_eco.home_widget.focus_label",
                s.focusPoints(), s.focusMax()).getString();
        V2.text(canvas, focusStr, V2.FS_XS, ShopTheme.text2(), ix, y + 27.0F, iw, Text.Align.LEFT);
        V2.bar(canvas, ix, y + 34.0F, iw, s.focusRatio(), ShopTheme.accent());

        // 分割线 + 前 3 职业进度明细
        float listTop = y + 44.0F;
        Draw.hairline(canvas, ix, listTop, iw, Draw.alpha(ShopTheme.borderDim(), 0.75F));

        List<EcoClientState.ProfessionView> top = s.topProfessions();
        float rowPitch = 24.0F;
        if (top.isEmpty()) {
            V2.text(canvas, "—", V2.FS_S, ShopTheme.text3(), ix, listTop + 34.0F, iw, Text.Align.CENTER);
        } else {
            for (int i = 0; i < Math.min(3, top.size()); i++) {
                EcoClientState.ProfessionView pv = top.get(i);
                float ry = listTop + 11.0F + i * rowPitch;
                float iconOff = drawSmallIcon(ctx.items(), pv.icon, ix, ry);
                String nameLv = pv.localizedName(zh) + " Lv." + pv.level;
                String bonus = String.format(Locale.ROOT, "+%.1f%%", pv.bonusPct * 100.0D);
                String xpTxt = pv.nextXp > 0L ? (pv.xp + "/" + pv.nextXp) : "MAX";
                float bonusW = 36.0F;
                float xpW = 46.0F;
                float nameW = Math.max(36.0F, iw * 0.36F - iconOff);
                float barX = ix + iconOff + nameW + 6.0F;
                float barW = Math.max(24.0F, iw - iconOff - nameW - xpW - bonusW - 16.0F);
                float xpRatio = pv.nextXp > 0L ? Math.max(0.0F, Math.min(1.0F, pv.xp / (float) pv.nextXp)) : 1.0F;

                V2.bold(canvas, nameLv, V2.FS_S, i == 0 ? ShopTheme.accent() : ShopTheme.text(),
                        ix + iconOff, ry, nameW, Text.Align.LEFT);
                V2.bar(canvas, barX, ry - 1.5F, barW, xpRatio, i == 0 ? ShopTheme.accent() : ShopTheme.gold());
                V2.text(canvas, xpTxt, V2.FS_XS, ShopTheme.text3(),
                        barX + barW + 4.0F, ry, xpW, Text.Align.RIGHT);
                V2.bold(canvas, bonus, V2.FS_XS, ShopTheme.green(),
                        x + w - pad - bonusW, ry, bonusW, Text.Align.RIGHT);
            }
        }

        // 底行：今日钱箱收支 + 右侧跳转提示
        float footLineY = y + h - 20.0F;
        Draw.hairline(canvas, ix, footLineY, iw, Draw.alpha(ShopTheme.borderDim(), 0.75F));
        float row2Y = y + h - 10.0F;
        String flowStr = Component.translatable("gui.module_shop_eco.home_widget.today_flow",
                V2.money(s.treasuryInToday()), V2.money(s.treasuryOutToday())).getString();
        String openHint = Component.translatable("gui.module_shop_eco.home_widget.open_hint").getString();
        float hintW = Math.min(iw * 0.42F, V2.width(openHint, V2.FS_XS, false) + 4.0F);
        V2.text(canvas, flowStr, V2.FS_XS, ShopTheme.gold(),
                ix, row2Y, Math.max(20.0F, iw - hintW - 6.0F), Text.Align.LEFT);
        V2.text(canvas, openHint, V2.FS_XS, ShopTheme.text3(),
                x + w - pad - hintW, row2Y, hintW, Text.Align.RIGHT);
    }

    private static float drawSmallIcon(@org.jetbrains.annotations.Nullable ItemOverlay items,
                                       @org.jetbrains.annotations.Nullable ItemStack icon,
                                       float ix, float cy) {
        if (items != null && icon != null && !icon.isEmpty()) {
            items.add(icon, ix, cy - 6.0F, 12.0F, false);
            return 15.0F;
        }
        return 0.0F;
    }

    private static String focusBadge(Summary s) {
        return Component.translatable(
                s.focusOn() ? "gui.module_shop_eco.home_widget.focus_on" : "gui.module_shop_eco.home_widget.focus_off")
                .getString();
    }

    private static int healthColor(int healthPct) {
        return healthPct >= 95 ? ShopTheme.green()
                : (healthPct >= 70 ? ShopTheme.gold() : ShopTheme.red());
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

    @Override
    public List<MenuAction> contextMenuActions(Context ctx) {
        String focusKey = EcoClientState.focusSellEnabled
                ? "gui.module_shop_eco.home_widget.act_focus_off"
                : "gui.module_shop_eco.home_widget.act_focus_on";
        return List.of(
                MenuAction.of("eco_open_prof",
                        Component.translatable("gui.module_shop_eco.home_widget.act_open"),
                        () -> ctx.openModule(EcoClientState.MODULE_ID)),
                MenuAction.of("eco_toggle_focus",
                        Component.translatable(focusKey),
                        EcoClientBootstrap::sendToggleFocus)
        );
    }
}
