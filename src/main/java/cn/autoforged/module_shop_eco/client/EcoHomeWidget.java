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
 * 玩家个人主页（Home）上的 Apple Bento 风格 Eco 经济与职业专精小组件（基于公开 MIT API 1.9.0 {@link HomeWidget}）。
 *
 * <p>原生适配 3 列 Bento 网格三档尺寸（1×1 = 84px / 2×1 = 84px / 2×2 = 176px，由宿主统一绘制 9px Apple 圆角卡片与投影）。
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

    private static void drawPill(Canvas c, String label, int accentColor, float rightX, float cy) {
        float pw = Math.max(24.0F, V2.width(label, V2.FS_XS, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 10.0F);
        float ph = 13.0F;
        float px = rightX - pw;
        float py = cy - ph * 0.5F;
        Draw.fill(c, px, py, pw, ph, ph * 0.5F, Draw.alpha(accentColor, ShopTheme.dark() ? 0.20F : 0.11F));
        V2.medium(c, label, V2.FS_XS, accentColor, px + 2.0F, cy, pw - 4.0F, Text.Align.CENTER);
    }

    private static float drawWidgetHeading(Canvas c, String title, float ix, float cy, float maxW) {
        int tint = ShopTheme.green();
        Draw.fill(c, ix, cy - 7.0F, 14.0F, 14.0F, 4.6F, Draw.alpha(tint, ShopTheme.dark() ? 0.20F : 0.12F));
        // 简约几何菱形宝石微标（与主模组 Studio.heading 14×14 方圆标题完全同构）
        float icx = ix + 7.0F;
        Draw.line(c, icx, cy - 3.6F, icx + 3.4F, cy, 1.0F, tint);
        Draw.line(c, icx + 3.4F, cy, icx, cy + 3.6F, 1.0F, tint);
        Draw.line(c, icx, cy + 3.6F, icx - 3.4F, cy, 1.0F, tint);
        Draw.line(c, icx - 3.4F, cy, icx, cy - 3.6F, 1.0F, tint);
        float textW = Math.max(16.0F, maxW - 18.5F);
        return 18.5F + V2.semibold(c, title, 8.4F, ShopTheme.text(), ix + 18.5F, cy, textW, Text.Align.LEFT);
    }

    private static void drawCapsuleBar(Canvas c, float x, float y, float w, float ratio, int fillColor) {
        float h = 4.5F;
        float r = h * 0.5F;
        float clamped = Math.max(0.0F, Math.min(1.0F, ratio));
        Draw.fill(c, x, y, w, h, r, Draw.alpha(ShopTheme.borderDim(), 0.72F));
        if (clamped > 0.005F) {
            Draw.fill(c, x, y, Math.max(h, w * clamped), h, r, fillColor);
        }
    }

    private static float drawSquircleIcon(Canvas c, @org.jetbrains.annotations.Nullable ItemOverlay items,
                                          @org.jetbrains.annotations.Nullable ItemStack icon,
                                          float ix, float cy, int tintColor) {
        if (items == null || icon == null || icon.isEmpty()) {
            return 0.0F;
        }
        float box = 16.0F;
        float by = cy - box * 0.5F;
        Draw.fill(c, ix, by, box, box, 4.8F, Draw.alpha(tintColor, ShopTheme.dark() ? 0.20F : 0.11F));
        items.add(icon, ix + 2.0F, by + 2.0F, 12.0F, false);
        return box + 6.0F;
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

        String fullTitle = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        float pillReserve = Math.max(26.0F, V2.width(badge, V2.FS_XS, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 14.0F);
        float availTitleW = Math.max(24.0F, iw - pillReserve);
        float fullTitleW = 18.5F + V2.width(fullTitle, 8.4F, cn.autoforged.module_shop.client.ui.AtomUi.SEMIBOLD);
        String title = fullTitleW <= availTitleW
                ? fullTitle
                : (EcoClientBootstrap.isZhClient() ? "经济专精" : "Eco Skills");
        drawWidgetHeading(canvas, title, ix, y + 15.0F, availTitleW);
        drawPill(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(), x + w - pad, y + 15.0F);

        float row1Y = y + h * 0.44F;
        float iconOff = drawSquircleIcon(canvas, ctx.items(), s.topIcon(), ix, row1Y, ShopTheme.accent());
        String focusStr = s.focusPoints() + "/" + s.focusMax();
        float focusW = Math.min(iw * 0.40F, V2.width(focusStr, V2.FS_XS, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 4.0F);
        V2.medium(canvas, s.topProfessionLabel(), V2.FS, ShopTheme.text(),
                ix + iconOff, row1Y, Math.max(16.0F, iw - iconOff - focusW - 4.0F), Text.Align.LEFT);
        V2.medium(canvas, focusStr, V2.FS_XS, ShopTheme.text2(),
                x + w - pad - focusW, row1Y, focusW, Text.Align.RIGHT);

        drawCapsuleBar(canvas, ix, row1Y + 15.5F, iw, s.focusRatio(), ShopTheme.accent());

        float row2Y = y + h - 13.5F;
        String treasuryStr = Component.translatable("gui.module_shop_eco.home_widget.treasury",
                V2.money(s.treasuryBalance())).getString();
        String healthStr = Component.translatable("gui.module_shop_eco.home_widget.health",
                s.healthPct()).getString();
        float healthW = Math.min(iw * 0.45F, V2.width(healthStr, V2.FS_XS, false) + 4.0F);
        V2.text(canvas, treasuryStr, V2.FS_XS, ShopTheme.text2(),
                ix, row2Y, Math.max(16.0F, iw - healthW - 4.0F), Text.Align.LEFT);
        V2.medium(canvas, healthStr, V2.FS_XS, healthColor(s.healthPct()),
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

        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        float badgeW = Math.max(24.0F, V2.width(badge, V2.FS_XS, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 10.0F);
        String rightMeta = Component.translatable("gui.module_shop_eco.home_widget.treasury_inline",
                V2.money(s.treasuryBalance()), s.healthPct()).getString();
        float fullTitleW = 18.5F + V2.width(title, 8.4F, cn.autoforged.module_shop.client.ui.AtomUi.SEMIBOLD);
        float rawMetaW = V2.width(rightMeta, V2.FS_XS, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 6.0F;
        boolean metaInHeader = fullTitleW + badgeW + rawMetaW + 14.0F <= iw;

        if (metaInHeader) {
            float metaW = Math.min(iw * 0.44F, rawMetaW);
            float titleMaxW = Math.max(36.0F, iw - badgeW - metaW - 12.0F);
            float usedTitleW = drawWidgetHeading(canvas, title, ix, y + 15.0F, titleMaxW);
            drawPill(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(),
                    ix + Math.min(titleMaxW, usedTitleW) + 6.0F + badgeW, y + 15.0F);
            V2.medium(canvas, rightMeta, V2.FS_XS, healthColor(s.healthPct()),
                    x + w - pad - metaW, y + 15.0F, metaW, Text.Align.RIGHT);
        } else {
            // Narrow 2-col card (e.g., Personal Bento beside left rail): keep full untruncated title + pill on row 0,
            // and move treasury/health cleanly into the bottom footer left.
            drawWidgetHeading(canvas, title, ix, y + 15.0F, Math.max(36.0F, iw - badgeW - 8.0F));
            drawPill(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(), x + w - pad, y + 15.0F);
        }

        float row1Y = y + 37.5F;
        float iconOff = drawSquircleIcon(canvas, ctx.items(), s.topIcon(), ix, row1Y, ShopTheme.accent());
        String focusStr = Component.translatable("gui.module_shop_eco.home_widget.focus_label",
                s.focusPoints(), s.focusMax()).getString();
        float focusW = Math.min(iw * 0.48F, V2.width(focusStr, V2.FS_S, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 4.0F);
        V2.semibold(canvas, s.topProfessionLabel(), 7.4F, ShopTheme.text(),
                ix + iconOff, row1Y, Math.max(20.0F, iw - iconOff - focusW - 6.0F), Text.Align.LEFT);
        V2.medium(canvas, focusStr, V2.FS_S, ShopTheme.accent(),
                x + w - pad - focusW, row1Y, focusW, Text.Align.RIGHT);

        drawCapsuleBar(canvas, ix, y + 54.0F, iw, s.focusRatio(), ShopTheme.accent());

        float row2Y = y + h - 13.0F;
        String leftFoot = metaInHeader
                ? Component.translatable("gui.module_shop_eco.home_widget.today_flow",
                        V2.money(s.treasuryInToday()), formatOut(s.treasuryOutToday())).getString()
                : rightMeta;
        String openHint = Component.translatable("gui.module_shop_eco.home_widget.open_hint").getString();
        float hintW = Math.min(iw * 0.42F, V2.width(openHint, V2.FS_XS, false) + 4.0F);
        if (metaInHeader) {
            V2.text(canvas, leftFoot, V2.FS_XS, ShopTheme.text2(),
                    ix, row2Y, Math.max(20.0F, iw - hintW - 6.0F), Text.Align.LEFT);
        } else {
            V2.medium(canvas, leftFoot, V2.FS_XS, healthColor(s.healthPct()),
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

        // 顶行 Eyebrow + 精销状态药丸 + 右侧国库景气
        String title = Component.translatable("gui.module_shop_eco.home_widget.title").getString();
        String badge = focusBadge(s);
        float badgeW = Math.max(24.0F, V2.width(badge, V2.FS_XS, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 10.0F);
        String rightMeta = Component.translatable("gui.module_shop_eco.home_widget.treasury_inline",
                V2.money(s.treasuryBalance()), s.healthPct()).getString();
        float metaW = Math.min(iw * 0.44F, V2.width(rightMeta, V2.FS_XS, cn.autoforged.module_shop.client.ui.AtomUi.MEDIUM) + 6.0F);
        float titleMaxW = Math.max(36.0F, iw - badgeW - metaW - 12.0F);
        float usedTitleW = drawWidgetHeading(canvas, title, ix, y + 15.0F, titleMaxW);
        drawPill(canvas, badge, s.focusOn() ? ShopTheme.green() : ShopTheme.text3(),
                ix + Math.min(titleMaxW, usedTitleW) + 6.0F + badgeW, y + 15.0F);
        V2.medium(canvas, rightMeta, V2.FS_XS, healthColor(s.healthPct()),
                x + w - pad - metaW, y + 15.0F, metaW, Text.Align.RIGHT);

        // 专注条主区域
        String focusStr = Component.translatable("gui.module_shop_eco.home_widget.focus_label",
                s.focusPoints(), s.focusMax()).getString();
        V2.medium(canvas, focusStr, V2.FS_S, ShopTheme.text(), ix, y + 32.0F, iw, Text.Align.LEFT);
        drawCapsuleBar(canvas, ix, y + 41.5F, iw, s.focusRatio(), ShopTheme.accent());

        // 细分割线 + 前 3 职业精致列表（176px 高空间充裕，每行 29px 舒展排布）
        float listTop = y + 53.0F;
        Draw.hairline(canvas, ix, listTop, iw, Draw.alpha(ShopTheme.borderDim(), 0.55F));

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
                float iconOff = drawSquircleIcon(canvas, ctx.items(), pv.icon, ix, ry, rowTint);
                String nameLv = pv.localizedName(zh) + " Lv." + pv.level;
                String bonus = String.format(Locale.ROOT, "+%.1f%%", pv.bonusPct);
                String xpTxt = pv.nextXp > 0L ? (pv.xp + "/" + pv.nextXp) : "MAX";
                float bonusW = 36.0F;
                float xpW = 46.0F;
                float nameW = Math.max(40.0F, iw * 0.34F - iconOff);
                float barX = ix + iconOff + nameW + 6.0F;
                float barW = Math.max(24.0F, iw - iconOff - nameW - xpW - bonusW - 18.0F);
                float xpRatio = pv.nextXp > 0L ? Math.max(0.0F, Math.min(1.0F, pv.xp / (float) pv.nextXp)) : 1.0F;

                V2.bold(canvas, nameLv, V2.FS_S, i == 0 ? ShopTheme.accent() : ShopTheme.text(),
                        ix + iconOff, ry, nameW, Text.Align.LEFT);
                drawCapsuleBar(canvas, barX, ry - 2.25F, barW, xpRatio, rowTint);
                V2.text(canvas, xpTxt, V2.FS_XS, ShopTheme.text3(),
                        barX + barW + 4.0F, ry, xpW, Text.Align.RIGHT);
                V2.bold(canvas, bonus, V2.FS_XS, ShopTheme.green(),
                        x + w - pad - bonusW, ry, bonusW, Text.Align.RIGHT);
            }
        }

        // 底行：今日钱箱收支 + 右侧跳转
        Draw.hairline(canvas, ix, footLineY, iw, Draw.alpha(ShopTheme.borderDim(), 0.55F));
        float row2Y = footLineY + (y + h - footLineY) * 0.5F;
        String flowStr = Component.translatable("gui.module_shop_eco.home_widget.today_flow",
                V2.money(s.treasuryInToday()), formatOut(s.treasuryOutToday())).getString();
        String openHint = Component.translatable("gui.module_shop_eco.home_widget.open_hint").getString();
        float hintW = Math.min(iw * 0.42F, V2.width(openHint, V2.FS_XS, false) + 4.0F);
        V2.text(canvas, flowStr, V2.FS_XS, ShopTheme.gold(),
                ix, row2Y, Math.max(20.0F, iw - hintW - 6.0F), Text.Align.LEFT);
        V2.text(canvas, openHint, V2.FS_XS, ShopTheme.text3(),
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
