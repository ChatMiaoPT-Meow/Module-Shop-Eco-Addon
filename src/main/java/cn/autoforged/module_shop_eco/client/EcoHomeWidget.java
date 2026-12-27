package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgetKit;
import cn.autoforged.module_shop.api.client.HomeWidgets;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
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
 * 玩家个人主页（Home）上的 Apple WWDC25 液态玻璃 Eco 经济与职业专精小组件（基于公开 MIT API 1.9.0 {@link HomeWidget} / {@link HomeWidgetKit}）。
 *
 * <p>原生适配 3 列 Bento 网格三档尺寸（1×1 / 2×1 / 2×2，由宿主统一绘制 {@code 12u} 同心圆角液态玻璃外壳）；
 * 全部强调色文字经 {@link ShopTheme#adaptiveAccent(int)} 与 {@link HomeWidgetKit#pill} 自适应，在浅色 / 深色与实景透视上稳过 WCAG AA。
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
        return EnumSet.of(Size.SMALL, Size.MEDIUM, Size.LARGE);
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
        if (size == Size.LARGE || size == Size.WIDE_TALL || size == Size.HERO) {
            renderLarge(canvas, ctx, s);
        } else if (size == Size.MEDIUM || size == Size.BANNER) {
            renderMedium(canvas, ctx, s);
        } else {
            renderSmall(canvas, ctx, s);
        }
        if (ctx.hovered()) {
            ctx.textTooltip(Component.translatable("gui.module_shop_eco.home_widget.tooltip"));
        }
    }

    private static float pillWidth(String label) {
        return Math.max(22.0F, V2.width(label, V2.FS_XS, ShopTheme.medium()) + 10.0F);
    }

    private static float drawWidgetHeading(Canvas c, String title, float ix, float cy, float maxW) {
        int tint = ShopTheme.green();
        int fg = ShopTheme.adaptiveAccent(tint);
        Draw.fill(c, ix, cy - 7.0F, 14.0F, 14.0F, 4.6F, Draw.alpha(tint, ShopTheme.dark() ? 0.22F : 0.12F));
        // 简约几何菱形宝石微标（与主模组 14×14 方圆标题同构）
        float icx = ix + 7.0F;
        Draw.line(c, icx, cy - 3.6F, icx + 3.4F, cy, 1.0F, fg);
        Draw.line(c, icx + 3.4F, cy, icx, cy + 3.6F, 1.0F, fg);
        Draw.line(c, icx, cy + 3.6F, icx - 3.4F, cy, 1.0F, fg);
        Draw.line(c, icx - 3.4F, cy, icx, cy - 3.6F, 1.0F, fg);
        float textW = Math.max(16.0F, maxW - 18.5F);
        return 18.5F + V2.semibold(c, title, 8.4F, ShopTheme.text(), ix + 18.5F, cy, textW, Text.Align.LEFT);
    }

    private static String formatOut(long amount) {
        return amount <= 0L ? "0" : "−" + V2.money(amount);
    }

    private void renderSmall(Canvas canvas, Context ctx, Summary s) {
        float x = ctx.x();
        float y = ctx.y();
        float w = ctx.w();
        float h = ctx.h();
        float pad = ctx.pad();
        float ix = x + pad;
        float iw = Math.max(24.0F, w - pad * 2.0F);
        int accentAdaptive = ShopTheme.adaptiveAccent(ShopTheme.accent());

        String fullTitle = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        float pillReserve = pillWidth(badge) + 4.0F;
        float availTitleW = Math.max(24.0F, iw - pillReserve);
        float fullTitleW = 18.5F + V2.width(fullTitle, 8.4F, ShopTheme.semibold());
        String title = fullTitleW <= availTitleW
                ? fullTitle
                : (EcoClientBootstrap.isZhClient() ? "经济专精" : "Eco Skills");
        drawWidgetHeading(canvas, title, ix, y + 15.0F, availTitleW);
        HomeWidgetKit.pill(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(), x + w - pad, y + 15.0F);

        float row1Y = y + h * 0.44F;
        float iconOff = HomeWidgetKit.iconBox(canvas, ctx.items(), s.topIcon(), ix, row1Y, ShopTheme.accent());
        String focusStr = s.focusPoints() + "/" + s.focusMax();
        float focusW = Math.min(iw * 0.40F, V2.width(focusStr, V2.FS_XS, ShopTheme.medium()) + 4.0F);
        V2.medium(canvas, s.topProfessionLabel(), V2.FS, ShopTheme.text(),
                ix + iconOff, row1Y, Math.max(16.0F, iw - iconOff - focusW - 4.0F), Text.Align.LEFT);
        V2.medium(canvas, focusStr, V2.FS_XS, ShopTheme.text2(),
                x + w - pad - focusW, row1Y, focusW, Text.Align.RIGHT);

        HomeWidgetKit.progressBar(canvas, ix, row1Y + 15.5F, iw, s.focusRatio(), accentAdaptive);

        float row2Y = y + h - 13.5F;
        String treasuryStr = Component.translatable("gui.module_shop_eco.home_widget.treasury",
                V2.money(s.treasuryBalance())).getString();
        String healthStr = Component.translatable("gui.module_shop_eco.home_widget.health",
                s.healthPct()).getString();
        float healthW = Math.min(iw * 0.45F, V2.width(healthStr, V2.FS_XS, ShopTheme.medium()) + 4.0F);
        V2.text(canvas, treasuryStr, V2.FS_XS, ShopTheme.text2(),
                ix, row2Y, Math.max(16.0F, iw - healthW - 4.0F), Text.Align.LEFT);
        V2.medium(canvas, healthStr, V2.FS_XS, ShopTheme.adaptiveAccent(healthColor(s.healthPct())),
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
        int accentAdaptive = ShopTheme.adaptiveAccent(ShopTheme.accent());
        int healthAdaptive = ShopTheme.adaptiveAccent(healthColor(s.healthPct()));

        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        int badgeColor = s.focusOn() ? ShopTheme.green() : ShopTheme.text3();
        float badgeW = pillWidth(badge);
        String rightMeta = Component.translatable("gui.module_shop_eco.home_widget.treasury_inline",
                V2.money(s.treasuryBalance()), s.healthPct()).getString();
        float fullTitleW = 18.5F + V2.width(title, 8.4F, ShopTheme.semibold());
        float rawMetaW = V2.width(rightMeta, V2.FS_XS, ShopTheme.medium()) + 6.0F;
        boolean metaInHeader = fullTitleW + badgeW + rawMetaW + 14.0F <= iw;

        if (metaInHeader) {
            float metaW = Math.min(iw * 0.44F, rawMetaW);
            float titleMaxW = Math.max(36.0F, iw - badgeW - metaW - 12.0F);
            float usedTitleW = drawWidgetHeading(canvas, title, ix, y + 15.0F, titleMaxW);
            HomeWidgetKit.pillLeft(canvas, badge, badgeColor,
                    ix + Math.min(titleMaxW, usedTitleW) + 6.0F, y + 15.0F);
            V2.medium(canvas, rightMeta, V2.FS_XS, healthAdaptive,
                    x + w - pad - metaW, y + 15.0F, metaW, Text.Align.RIGHT);
        } else {
            // Narrow 2-col card (e.g., Personal Bento beside left rail): keep full untruncated title + pill on row 0,
            // and move treasury/health cleanly into the bottom footer left.
            drawWidgetHeading(canvas, title, ix, y + 15.0F, Math.max(36.0F, iw - badgeW - 8.0F));
            HomeWidgetKit.pill(canvas, badge, badgeColor, x + w - pad, y + 15.0F);
        }

        float row1Y = y + 37.5F;
        float iconOff = HomeWidgetKit.iconBox(canvas, ctx.items(), s.topIcon(), ix, row1Y, ShopTheme.accent());
        String focusStr = Component.translatable("gui.module_shop_eco.home_widget.focus_label",
                s.focusPoints(), s.focusMax()).getString();
        float focusW = Math.min(iw * 0.48F, V2.width(focusStr, V2.FS_S, ShopTheme.medium()) + 4.0F);
        V2.semibold(canvas, s.topProfessionLabel(), 7.4F, ShopTheme.text(),
                ix + iconOff, row1Y, Math.max(20.0F, iw - iconOff - focusW - 6.0F), Text.Align.LEFT);
        V2.medium(canvas, focusStr, V2.FS_S, accentAdaptive,
                x + w - pad - focusW, row1Y, focusW, Text.Align.RIGHT);

        HomeWidgetKit.progressBar(canvas, ix, y + 54.0F, iw, s.focusRatio(), accentAdaptive);

        float row2Y = y + h - 13.0F;
        String leftFoot = metaInHeader
                ? Component.translatable("gui.module_shop_eco.home_widget.today_flow",
                        V2.money(s.treasuryInToday()), formatOut(s.treasuryOutToday())).getString()
                : rightMeta;
        String openHint = Component.translatable("gui.module_shop_eco.home_widget.open_hint").getString();
        float hintW = Math.min(iw * 0.42F, V2.width(openHint, V2.FS_XS, ShopTheme.regular()) + 4.0F);
        if (metaInHeader) {
            V2.text(canvas, leftFoot, V2.FS_XS, ShopTheme.text2(),
                    ix, row2Y, Math.max(20.0F, iw - hintW - 6.0F), Text.Align.LEFT);
        } else {
            V2.medium(canvas, leftFoot, V2.FS_XS, healthAdaptive,
                    ix, row2Y, Math.max(20.0F, iw - hintW - 6.0F), Text.Align.LEFT);
        }
        V2.text(canvas, openHint, V2.FS_XS, ShopTheme.text2(),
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
        int accentAdaptive = ShopTheme.adaptiveAccent(ShopTheme.accent());
        int goldAdaptive = ShopTheme.adaptiveAccent(ShopTheme.gold());
        int greenAdaptive = ShopTheme.adaptiveAccent(ShopTheme.green());
        int healthAdaptive = ShopTheme.adaptiveAccent(healthColor(s.healthPct()));

        // 顶行 Eyebrow + 精销状态药丸 + 右侧国库景气
        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        int badgeColor = s.focusOn() ? ShopTheme.green() : ShopTheme.text3();
        float badgeW = pillWidth(badge);
        String rightMeta = Component.translatable("gui.module_shop_eco.home_widget.treasury_inline",
                V2.money(s.treasuryBalance()), s.healthPct()).getString();
        float fullTitleW = 18.5F + V2.width(title, 8.4F, ShopTheme.semibold());
        float rawMetaW = V2.width(rightMeta, V2.FS_XS, ShopTheme.medium()) + 6.0F;
        boolean metaInHeader = fullTitleW + badgeW + rawMetaW + 14.0F <= iw;

        if (metaInHeader) {
            float metaW = Math.min(iw * 0.44F, rawMetaW);
            float titleMaxW = Math.max(36.0F, iw - badgeW - metaW - 12.0F);
            float usedTitleW = drawWidgetHeading(canvas, title, ix, y + 15.0F, titleMaxW);
            HomeWidgetKit.pillLeft(canvas, badge, badgeColor,
                    ix + Math.min(titleMaxW, usedTitleW) + 6.0F, y + 15.0F);
            V2.medium(canvas, rightMeta, V2.FS_XS, healthAdaptive,
                    x + w - pad - metaW, y + 15.0F, metaW, Text.Align.RIGHT);
        } else {
            drawWidgetHeading(canvas, title, ix, y + 15.0F, Math.max(36.0F, iw - badgeW - 8.0F));
            HomeWidgetKit.pill(canvas, badge, badgeColor, x + w - pad, y + 15.0F);
        }

        // 专注条主区域
        String focusStr = Component.translatable("gui.module_shop_eco.home_widget.focus_label",
                s.focusPoints(), s.focusMax()).getString();
        if (metaInHeader) {
            V2.medium(canvas, focusStr, V2.FS_S, accentAdaptive, ix, y + 32.0F, iw, Text.Align.LEFT);
        } else {
            float metaW = Math.min(iw * 0.48F, rawMetaW);
            V2.medium(canvas, focusStr, V2.FS_S, accentAdaptive, ix, y + 32.0F,
                    Math.max(20.0F, iw - metaW - 6.0F), Text.Align.LEFT);
            V2.medium(canvas, rightMeta, V2.FS_XS, healthAdaptive,
                    x + w - pad - metaW, y + 32.0F, metaW, Text.Align.RIGHT);
        }
        HomeWidgetKit.progressBar(canvas, ix, y + 41.5F, iw, s.focusRatio(), accentAdaptive);

        // 细分割线 + 前 3 职业精致列表
        float listTop = y + 53.0F;
        Draw.hairline(canvas, ix, listTop, iw, Draw.alpha(ShopTheme.dark() ? 0x44FFFFFF : ShopTheme.borderDim(), 0.42F));

        List<EcoClientState.ProfessionView> top = s.topProfessions();
        float footLineY = y + h - 24.0F;
        float listAvail = Math.max(48.0F, footLineY - listTop - 6.0F);
        int count = Math.min(3, top.size());
        if (count == 0) {
            V2.text(canvas, "—", V2.FS_S, ShopTheme.text3(), ix, listTop + listAvail * 0.5F, iw, Text.Align.CENTER);
        } else {
            float rowPitch = listAvail / 3.0F;
            for (int i = 0; i < count; i++) {
                EcoClientState.ProfessionView pv = top.get(i);
                float ry = listTop + 3.0F + rowPitch * (i + 0.5F);
                int rowTint = i == 0 ? ShopTheme.accent() : (i == 1 ? ShopTheme.gold() : ShopTheme.green());
                int rowTintAdaptive = ShopTheme.adaptiveAccent(rowTint);
                float iconOff = HomeWidgetKit.iconBox(canvas, ctx.items(), pv.icon, ix, ry, rowTint);
                String nameLv = pv.localizedName(zh) + " Lv." + pv.level;
                String bonus = String.format(Locale.ROOT, "+%.1f%%", pv.bonusPct);
                String xpTxt = pv.nextXp > 0L ? (pv.xp + "/" + pv.nextXp) : "MAX";
                float bonusW = 36.0F;
                float xpW = 46.0F;
                float nameW = Math.max(40.0F, iw * 0.34F - iconOff);
                float barX = ix + iconOff + nameW + 6.0F;
                float barW = Math.max(24.0F, iw - iconOff - nameW - xpW - bonusW - 18.0F);
                float xpRatio = pv.nextXp > 0L ? Math.max(0.0F, Math.min(1.0F, pv.xp / (float) pv.nextXp)) : 1.0F;

                V2.semibold(canvas, nameLv, V2.FS_S, i == 0 ? accentAdaptive : ShopTheme.text(),
                        ix + iconOff, ry, nameW, Text.Align.LEFT);
                HomeWidgetKit.progressBar(canvas, barX, ry - 2.25F, barW, xpRatio, rowTintAdaptive);
                V2.text(canvas, xpTxt, V2.FS_XS, ShopTheme.text2(),
                        barX + barW + 4.0F, ry, xpW, Text.Align.RIGHT);
                V2.medium(canvas, bonus, V2.FS_XS, greenAdaptive,
                        x + w - pad - bonusW, ry, bonusW, Text.Align.RIGHT);
            }
        }

        // 底行：今日钱箱收支 + 右侧跳转
        Draw.hairline(canvas, ix, footLineY, iw, Draw.alpha(ShopTheme.dark() ? 0x44FFFFFF : ShopTheme.borderDim(), 0.42F));
        float row2Y = footLineY + (y + h - footLineY) * 0.5F;
        String flowStr = Component.translatable("gui.module_shop_eco.home_widget.today_flow",
                V2.money(s.treasuryInToday()), formatOut(s.treasuryOutToday())).getString();
        String openHint = Component.translatable("gui.module_shop_eco.home_widget.open_hint").getString();
        float hintW = Math.min(iw * 0.42F, V2.width(openHint, V2.FS_XS, ShopTheme.regular()) + 4.0F);
        V2.medium(canvas, flowStr, V2.FS_XS, goldAdaptive,
                ix, row2Y, Math.max(20.0F, iw - hintW - 6.0F), Text.Align.LEFT);
        V2.text(canvas, openHint, V2.FS_XS, ShopTheme.text2(),
                x + w - pad - hintW, row2Y, hintW, Text.Align.RIGHT);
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
