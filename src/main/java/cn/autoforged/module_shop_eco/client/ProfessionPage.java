package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.AddonFrame;
import cn.autoforged.module_shop.api.client.AddonPage;
import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.HomeWidgetKit;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.ItemOverlay;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.ListTable;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop.client.ui.widget.SkiaTextField;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 职业专精与官方国库行情内嵌页面（实现公开 MIT API {@link AddonPage}）。
 *
 * <p>严格遵循 Module-Shop 2.1.0 Apple WWDC25 液态玻璃规范（范式 A：工作台型）：
 * 顶部 {@code V2.CTRL} 全胶囊工具条（间隔 {@code ShopTheme.CTRL_GAP}） +
 * Tier 4 统一 {@link ShopTheme#contentStage}（{@code R = 12u}） +
 * 舞台内 {@link ShopTheme#stageCard}（{@code R = 6u}，零玻璃叠玻璃） +
 * {@link V2#footInStage} 同心底栏。
 */
public final class ProfessionPage implements AddonPage {
    private static final float OVERVIEW_H = 40.0F;
    private static String query = "";
    private static final ListTable TABLE = new ListTable();

    private SkiaTextField search;
    private List<EcoClientState.ProfessionView> shown = List.of();
    private float[] focusBtnRect;
    private float[] configBtnRect;

    @Override
    public void init(AddonPageHost host) {
        search = new SkiaTextField(host.screen(), host.font(), 48)
                .placeholder(tr("gui.module_shop_eco.search.placeholder"))
                .clearable(true)
                .fontSize(V2.FS_S)
                .onChange(t -> {
                    query = t == null ? "" : t;
                    TABLE.scrollToTop();
                });
        search.setValue(query);
        host.registerInput(search.editBox());
        EcoClientBootstrap.requestSync();
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private static boolean over(AddonFrame f, float x, float y, float w, float h) {
        return f.mouseX() >= x && f.mouseX() < x + w && f.mouseY() >= y && f.mouseY() < y + h;
    }

    private static boolean matchesQuery(String q, String... fields) {
        if (q == null || q.isBlank()) {
            return true;
        }
        String needle = q.trim().toLowerCase(Locale.ROOT);
        for (String field : fields) {
            if (field != null && field.toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void render(Canvas c, AddonFrame f) {
        float stageX = f.x() + ShopTheme.GAP;
        float stageRight = f.x() + f.w() - ShopTheme.GAP;
        float stageW = Math.max(40.0F, stageRight - stageX);
        float barY = f.y() + ShopTheme.GAP;
        float stageY = f.y() + V2.BAR;
        float stageH = Math.max(40.0F, f.y() + f.h() - ShopTheme.GAP - stageY);
        float footY = f.y() + f.h() - V2.FOOT;

        if (!EcoClientState.profEnabled) {
            if (search != null) {
                search.visible(false);
            }
            focusBtnRect = null;
            configBtnRect = null;
            float titleCy = barY + V2.CTRL * 0.5F;
            V2.bold(c, tr("tab.module_shop_eco.profession"), V2.FS_T, ShopTheme.text(),
                    stageX, titleCy, stageW, Text.Align.LEFT);
            ShopTheme.contentStage(c, stageX, stageY, stageW, stageH);
            V2.empty(c, tr("gui.module_shop_eco.profession.disabled"), stageX, stageY, stageW, stageH);
            return;
        }

        boolean zh = EcoClientBootstrap.isZhClient();
        List<EcoClientState.ProfessionView> all = EcoClientState.professions;
        List<EcoClientState.ProfessionView> nextShown = new ArrayList<>();
        for (EcoClientState.ProfessionView pv : all) {
            if (matchesQuery(query, pv.localizedName(zh), pv.id, pv.localizedDesc(zh))) {
                nextShown.add(pv);
            }
        }
        shown = nextShown;

        // 1. 顶部工具条（无装饰分隔线，控件统一 V2.CTRL 高度与 ShopTheme.CTRL_GAP 间距）
        drawToolbar(c, f, stageX, stageRight, barY);

        // 2. Tier 4 统一柔雾内容舞台（R = 12u，四边外边距 8u）
        ShopTheme.contentStage(c, stageX, stageY, stageW, stageH);

        // 3. 舞台内总览轻卡片（内收 STAGE_PAD = 6u，R = STAGE_CARD_R = 6u，严禁玻璃叠玻璃）
        float overviewX = stageX + ShopTheme.STAGE_PAD;
        float overviewW = Math.max(24.0F, stageW - ShopTheme.STAGE_PAD * 2.0F);
        float overviewY = stageY + ShopTheme.STAGE_PAD;
        drawOverview(c, overviewX, overviewY, overviewW);

        // 4. 舞台内列表（ListTable / V2.tableHead / V2.rowBg 自动按 STAGE_PAD = 6u 对齐）
        float tableY = overviewY + OVERVIEW_H + 5.0F;
        float tableH = Math.max(24.0F, footY - tableY - 4.0F);
        drawTable(c, f, stageX, tableY, stageW, tableH, all.isEmpty());

        // 5. 舞台内同心底栏（R = 6u，左右与底部均精确内收 6u）
        String footLeft = query.isBlank()
                ? tr("gui.module_shop_eco.profession.count", all.size())
                : tr("gui.module_shop_eco.showing", TABLE.firstVisible(), TABLE.lastVisible(), shown.size());
        V2.footInStage(c, stageX, footY, stageW, footLeft, tr("gui.module_shop_eco.profession.hint"));
    }

    private void drawToolbar(Canvas c, AddonFrame f, float stageX, float stageRight, float barY) {
        float cy = barY + V2.CTRL * 0.5F;
        float tw = V2.bold(c, tr("tab.module_shop_eco.profession"), V2.FS_T, ShopTheme.text(),
                stageX, cy, 108.0F, Text.Align.LEFT);

        float right = stageRight;
        configBtnRect = null;
        if (EcoClientState.canAdmin) {
            String cfgText = tr("gui.module_shop_eco.profession.config_btn");
            float cw = V2.buttonWidth(cfgText);
            right -= cw;
            V2.button(c, cfgText, V2.Btn.NORMAL, right, barY, cw, V2.CTRL,
                    over(f, right, barY, cw, V2.CTRL) ? 1.0F : 0.0F);
            configBtnRect = new float[]{right, barY, cw, V2.CTRL};
            right -= ShopTheme.CTRL_GAP;
        }
        String toggleText = tr(EcoClientState.focusSellEnabled
                ? "gui.module_shop_eco.profession.focus_on"
                : "gui.module_shop_eco.profession.focus_off");
        float bw = V2.buttonWidth(toggleText);
        right -= bw;
        V2.button(c, toggleText, EcoClientState.focusSellEnabled ? V2.Btn.PRIMARY : V2.Btn.NORMAL,
                right, barY, bw, V2.CTRL, over(f, right, barY, bw, V2.CTRL) ? 1.0F : 0.0F);
        focusBtnRect = new float[]{right, barY, bw, V2.CTRL};

        float sx = stageX + tw + ShopTheme.GAP;
        float avail = right - ShopTheme.CTRL_GAP - sx;
        float afterSearch = sx;
        if (search != null) {
            if (avail >= 52.0F) {
                float sw = Math.min(140.0F, Math.max(52.0F, avail >= 220.0F ? 116.0F : avail));
                search.visible(true).bounds(sx, barY, sw, V2.CTRL);
                search.render(c, f.mouseX(), f.mouseY(), f.dtMs());
                afterSearch = sx + sw + ShopTheme.CTRL_GAP;
            } else {
                search.visible(false);
            }
        }
        float infoW = right - ShopTheme.CTRL_GAP - afterSearch;
        if (infoW >= 60.0F) {
            V2.text(c, tr("gui.module_shop_eco.profession.daily_restore",
                            EcoClientState.focusDaily, EcoClientState.focusMax),
                    V2.FS_XS, ShopTheme.text2(), afterSearch, cy, infoW, Text.Align.RIGHT);
        }
    }

    private void drawOverview(Canvas c, float x, float y, float w) {
        ShopTheme.stageCard(c, x, y, w, OVERVIEW_H, ShopTheme.STAGE_CARD_R, 0.0F);

        boolean zh = EcoClientBootstrap.isZhClient();
        String topJobName = "—";
        long totalWeekRev = 0L;
        int bestLv = 0;
        for (EcoClientState.ProfessionView pv : EcoClientState.professions) {
            totalWeekRev += pv.weekRev;
            if (pv.level > bestLv) {
                bestLv = pv.level;
                topJobName = pv.localizedName(zh) + " Lv." + pv.level;
            }
        }
        int healthPct = (int) Math.round(EcoClientState.treasuryHealth * 100.0D);

        String[][] cells = {
                {tr("gui.module_shop_eco.profession.focus_now"),
                        EcoClientState.focusPoints + " / " + EcoClientState.focusMax, ""},
                {tr("gui.module_shop_eco.profession.top_job"), topJobName,
                        tr("gui.module_shop_eco.profession.no_lock")},
                {tr("gui.module_shop_eco.profession.treasury"), V2.money(EcoClientState.treasuryBalance),
                        tr("gui.module_shop_eco.profession.health", healthPct)},
                {tr("gui.module_shop_eco.profession.treasury_flow"),
                        "+" + V2.money(EcoClientState.treasuryInToday) + " / -" + V2.money(EcoClientState.treasuryOutToday),
                        tr("gui.module_shop_eco.profession.today_flow")},
                {tr("gui.module_shop_eco.profession.week_rev"), V2.money(totalWeekRev),
                        tr("gui.module_shop_eco.profession.ipo_ready")}
        };

        float cw = w / cells.length;
        int dividerColor = Draw.alpha(ShopTheme.dark() ? 0x44FFFFFF : ShopTheme.borderDim(), 0.35F);
        int accentAdaptive = ShopTheme.adaptiveAccent(ShopTheme.accent());
        int goldAdaptive = ShopTheme.adaptiveAccent(ShopTheme.gold());
        for (int i = 0; i < cells.length; i++) {
            float cx = x + i * cw;
            if (i > 0) {
                Draw.fill(c, cx, y + 7.0F, 0.5F, OVERVIEW_H - 14.0F, 0.0F, dividerColor);
            }
            float padX = 8.0F;
            float innerCw = Math.max(12.0F, cw - padX * 2.0F);
            V2.text(c, cells[i][0], V2.FS_XS, ShopTheme.text2(), cx + padX, y + 9.5F, innerCw, Text.Align.LEFT);
            int valColor = i == 0 ? accentAdaptive : (i == 2 ? goldAdaptive : ShopTheme.text());
            V2.bold(c, cells[i][1], V2.FS, valColor, cx + padX, y + 21.0F, innerCw, Text.Align.LEFT);
            if (i == 0) {
                float ratio = EcoClientState.focusPoints / (float) Math.max(1, EcoClientState.focusMax);
                HomeWidgetKit.progressBar(c, cx + padX, y + 29.75F, innerCw, 3.5F, ratio, accentAdaptive);
            } else if (!cells[i][2].isEmpty()) {
                V2.text(c, cells[i][2], V2.FS_XS, ShopTheme.text3(), cx + padX, y + 31.5F, innerCw, Text.Align.LEFT);
            }
        }
    }

    private void drawTable(Canvas c, AddonFrame f, float stageX, float y, float stageW, float h, boolean totalEmpty) {
        float[][] cols = V2.columnsMin(stageX, stageW, ShopTheme.STAGE_PAD + 6.0F, 6.0F,
                new float[]{14, 104, 118, 64, 70, 78, 0},
                new float[]{14, 72, 86, 48, 52, 58, 0});
        String[] heads = {
                "",
                tr("gui.module_shop_eco.col.prof_name"),
                tr("gui.module_shop_eco.col.prof_level"),
                tr("gui.module_shop_eco.col.prof_bonus"),
                tr("gui.module_shop_eco.col.prof_focus_cost"),
                tr("gui.module_shop_eco.col.prof_week_rev"),
                tr("gui.module_shop_eco.col.prof_desc")
        };
        Text.Align[] al = {
                Text.Align.LEFT, Text.Align.LEFT, Text.Align.LEFT,
                Text.Align.RIGHT, Text.Align.RIGHT, Text.Align.RIGHT, Text.Align.LEFT
        };
        TABLE.layout(stageX, y, stageW, h, cols, heads, al, null);
        if (shown.isEmpty()) {
            V2.tableHead(c, stageX, y, stageW, cols, heads, al, -1, false);
            V2.empty(c, tr(totalEmpty ? "gui.module_shop_eco.profession.disabled" : "gui.module_shop_eco.search.empty"),
                    stageX, y + V2.HEAD, stageW, h - V2.HEAD);
            return;
        }
        boolean zh = EcoClientBootstrap.isZhClient();
        List<EcoClientState.ProfessionView> rows = shown;
        ItemOverlay items = f.host().items();
        int accentAdaptive = ShopTheme.adaptiveAccent(ShopTheme.accent());
        int greenAdaptive = ShopTheme.adaptiveAccent(ShopTheme.green());
        int goldAdaptive = ShopTheme.adaptiveAccent(ShopTheme.gold());
        TABLE.render(c, items, f.mouseX(), f.mouseY(), f.dtMs(), rows.size(), (cv, row, ry, hover) -> {
            EcoClientState.ProfessionView pv = rows.get(row);
            float cy = ry + V2.ROW / 2;
            if (items != null) {
                items.add(pv.icon, cols[0][0], ry + (V2.ROW - V2.ICON) / 2, V2.ICON, false);
            }

            String scarceStr = pv.scarcityPct >= 2.0D
                    ? tr("gui.module_shop_eco.profession.scarce", Math.round(pv.scarcityPct)) : null;
            float tagReserve = scarceStr != null ? (V2.tagWidth(scarceStr) + 4.0F) : 0.0F;
            float nameMax = Math.max(16.0F, cols[1][1] - tagReserve);
            float nw = V2.semibold(cv, pv.localizedName(zh), V2.FS, ShopTheme.text(),
                    cols[1][0], cy, nameMax, Text.Align.LEFT);
            if (scarceStr != null) {
                V2.tag(cv, scarceStr, ShopTheme.gold(), cols[1][0] + Math.min(nw, nameMax) + 4.0F, cy);
            }

            String lvText = "Lv." + pv.level;
            float lvMaxW = Math.min(Math.max(28.0F, V2.width(lvText, V2.FS_S, ShopTheme.semibold()) + 1.0F), cols[2][1] * 0.48F);
            float lvw = V2.semibold(cv, lvText, V2.FS_S, accentAdaptive, cols[2][0], cy, lvMaxW, Text.Align.LEFT);
            float barX = cols[2][0] + Math.min(lvw, lvMaxW) + 4.0F;
            float barW = Math.max(20.0F, cols[2][1] - Math.min(lvw, lvMaxW) - 8.0F);
            float ratio = pv.nextXp <= 0 ? 1.0F : Math.min(1.0F, pv.xp / (float) pv.nextXp);
            V2.bar(cv, barX, cy + 3.5F, barW, ratio,
                    pv.level >= EcoClientState.profMaxLevel ? goldAdaptive : accentAdaptive);
            String xpStr = pv.nextXp <= 0 ? "MAX" : (pv.xp + "/" + pv.nextXp);
            V2.text(cv, xpStr, V2.FS_XS, ShopTheme.text2(), barX, cy - 3.5F, barW + 0.5F, Text.Align.RIGHT);

            V2.medium(cv, String.format(Locale.ROOT, "+%.1f%%", pv.bonusPct), V2.FS,
                    EcoClientState.focusSellEnabled ? greenAdaptive : ShopTheme.text3(),
                    cols[3][0], cy, cols[3][1] + 0.5F, Text.Align.RIGHT);

            V2.medium(cv, String.format(Locale.ROOT, "%.1f", pv.focusCost), V2.FS_S, ShopTheme.text2(),
                    cols[4][0], cy, cols[4][1] + 0.5F, Text.Align.RIGHT);

            V2.medium(cv, pv.weekRev > 0 ? V2.money(pv.weekRev) : "—", V2.FS_S,
                    pv.weekRev > 0 ? goldAdaptive : ShopTheme.text3(),
                    cols[5][0], cy, cols[5][1] + 0.5F, Text.Align.RIGHT);

            float descGutter = TABLE.scroll().canScroll() ? 12.0F : 0.0F;
            String desc = pv.localizedDesc(zh);
            V2.text(cv, desc, V2.FS_XS, ShopTheme.text2(), cols[6][0], cy,
                    Math.max(16.0F, cols[6][1] - descGutter), Text.Align.LEFT);
            if (hover > 0.5F && !desc.isEmpty()) {
                f.host().textTooltip(Component.literal(pv.localizedName(zh) + ": " + desc));
            }
        });
    }

    @Override
    public boolean mouseClicked(AddonFrame f, double mx, double my, int button) {
        if (search != null && search.isVisible() && search.mouseClicked(mx, my, button)) {
            return true;
        }
        if (search != null && search.isFocused()) {
            search.blur();
        }
        if (button != 0) {
            return false;
        }
        if (configBtnRect != null && mx >= configBtnRect[0] && mx < configBtnRect[0] + configBtnRect[2]
                && my >= configBtnRect[1] && my < configBtnRect[1] + configBtnRect[3]) {
            EcoClientBootstrap.playClickSound();
            Minecraft.getInstance().gui.setScreen(new ProfessionConfigScreen(f.host().screen()));
            return true;
        }
        if (focusBtnRect != null && mx >= focusBtnRect[0] && mx < focusBtnRect[0] + focusBtnRect[2]
                && my >= focusBtnRect[1] && my < focusBtnRect[1] + focusBtnRect[3]) {
            EcoClientBootstrap.playClickSound();
            EcoClientBootstrap.sendToggleFocus();
            return true;
        }
        if (TABLE.pressBar(mx, my)) {
            return true;
        }
        return TABLE.click(mx, my) != null;
    }

    @Override
    public boolean mouseReleased(AddonFrame f, double mx, double my, int button) {
        if (search != null) {
            search.mouseReleased(mx, my, button);
        }
        return TABLE.releaseBar();
    }

    @Override
    public boolean mouseDragged(AddonFrame f, double mx, double my, int button, double dx, double dy) {
        if (search != null && search.mouseDragged(mx, my, button, dx, dy)) {
            return true;
        }
        return TABLE.dragBar(my);
    }

    @Override
    public void clickedOutside() {
        if (search != null && search.isFocused()) {
            search.blur();
        }
    }

    @Override
    public void cancelInput() {
        if (search != null) {
            search.visible(false);
        }
        TABLE.releaseBar();
    }

    @Override
    public boolean mouseScrolled(AddonFrame f, double mx, double my, double scrollY) {
        return TABLE.wheel(mx, my, scrollY, false);
    }

    @Override
    public boolean isInputFocused() {
        return search != null && search.isVisible() && search.isFocused();
    }
}
