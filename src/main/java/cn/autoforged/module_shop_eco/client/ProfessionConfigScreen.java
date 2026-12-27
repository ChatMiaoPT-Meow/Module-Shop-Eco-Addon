package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.SkiaFrame;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop.client.ui.widget.Motion;
import cn.autoforged.module_shop.client.ui.widget.ScrollController;
import cn.autoforged.module_shop.client.ui.widget.SkiaTextField;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import cn.autoforged.module_shop_eco.network.EcoActionPayload;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * 管理员「职业专精与专注配置」界面（Tier 5 WWDC25 液态玻璃独立二级弹窗 + 原版回退）。
 *
 * <p>通过 {@code AdminExtensions} 挂载到商店管理页，也可从职业专精页右上角直接打开。
 */
public final class ProfessionConfigScreen extends Screen {
    private static final float MAX_W = 440.0F;
    private static final float MAX_H = 266.0F;
    private static final float PAD = 10.0F;
    private static final float HEADER_H = 24.0F;

    @Nullable
    private final Screen parent;

    private int maxLevel;
    private double starterBonusPct;
    private double maxBonusPct;
    private int dailyFocus;
    private int maxFocus;
    private double baseFocusCost;
    private double scarcityPct;
    private long xpBase;
    private long xpLinear;
    private double xpQuad;

    private final List<Long> levelXp = new ArrayList<>();
    private final List<Double> levelBonusPct = new ArrayList<>();

    private int selectedLevel = 1;
    private boolean syncingFields;
    private String errorText = "";
    private String statusText = "";

    private final ScrollController listScroll = new ScrollController();
    private final Motion.Clock clock = new Motion.Clock();
    private final List<SkiaTextField> skiaFields = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();

    private float listX, listY, listW, listH;

    private SkiaTextField maxLevelField;
    private SkiaTextField starterBonusField;
    private SkiaTextField maxBonusField;
    private SkiaTextField dailyFocusField;
    private SkiaTextField maxFocusField;
    private SkiaTextField baseFocusField;
    private SkiaTextField scarcityField;
    private SkiaTextField selXpField;
    private SkiaTextField selBonusField;

    private EditBox fbMaxLevelBox;
    private EditBox fbMaxBonusBox;
    private EditBox fbDailyFocusBox;
    private EditBox fbMaxFocusBox;
    private EditBox fbBaseFocusBox;

    private record Hit(float x, float y, float w, float h, Runnable action) {}

    public ProfessionConfigScreen(@Nullable Screen parent) {
        super(Component.translatable("gui.module_shop_eco.prof_cfg.title"));
        this.parent = parent;
        this.maxLevel = Math.max(2, Math.min(500, EcoClientState.profMaxLevel));
        this.starterBonusPct = Math.max(0.0D, Math.min(500.0D, EcoClientState.profStarterBonus * 100.0D));
        this.maxBonusPct = Math.max(this.starterBonusPct, Math.min(500.0D, EcoClientState.profMaxBonus * 100.0D));
        this.dailyFocus = Math.max(0, EcoClientState.focusDaily);
        this.maxFocus = Math.max(100, EcoClientState.focusMax);
        this.baseFocusCost = Math.max(0.5D, EcoClientState.profBaseFocusCost);
        this.scarcityPct = Math.max(0.0D, Math.min(200.0D, EcoClientState.profScarcityBonusMax * 100.0D));
        this.xpBase = Math.max(0L, EcoClientState.profXpBase);
        this.xpLinear = Math.max(0L, EcoClientState.profXpLinear);
        this.xpQuad = Math.max(0.0D, EcoClientState.profXpQuad);

        for (int lv = 1; lv < this.maxLevel; lv++) {
            long xp = (lv - 1 < EcoClientState.profLevelXp.length && EcoClientState.profLevelXp[lv - 1] > 0L)
                    ? EcoClientState.profLevelXp[lv - 1]
                    : ProfessionConfig.formulaXp(lv, this.xpBase, this.xpLinear, this.xpQuad);
            this.levelXp.add(xp);
        }
        for (int lv = 1; lv <= this.maxLevel; lv++) {
            double pct;
            if (lv - 1 < EcoClientState.profLevelBonusBps.length && EcoClientState.profLevelBonusBps[lv - 1] >= 0) {
                pct = EcoClientState.profLevelBonusBps[lv - 1] / 100.0D;
            } else {
                pct = this.starterBonusPct + (this.maxBonusPct - this.starterBonusPct)
                        * ((lv - 1) / (double) Math.max(1, this.maxLevel - 1));
            }
            this.levelBonusPct.add(round2(pct));
        }
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private static double round2(double v) {
        return Math.round(v * 100.0D) / 100.0D;
    }

    private static String fmtPct(double pct) {
        if (Math.abs(pct - Math.rint(pct)) < 1e-6D) {
            return Long.toString(Math.round(pct));
        }
        return String.format(Locale.ROOT, "%.2f", pct).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(this.parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void resizeTables(int newMaxLevel) {
        int clamped = Math.max(2, Math.min(500, newMaxLevel));
        if (clamped == this.maxLevel) {
            return;
        }
        this.maxLevel = clamped;
        while (this.levelXp.size() < this.maxLevel - 1) {
            int lv = this.levelXp.size() + 1;
            this.levelXp.add(ProfessionConfig.formulaXp(lv, this.xpBase, this.xpLinear, this.xpQuad));
        }
        while (this.levelXp.size() > this.maxLevel - 1) {
            this.levelXp.remove(this.levelXp.size() - 1);
        }
        while (this.levelBonusPct.size() < this.maxLevel) {
            int lv = this.levelBonusPct.size() + 1;
            double pct = this.starterBonusPct + (this.maxBonusPct - this.starterBonusPct)
                    * ((lv - 1) / (double) Math.max(1, this.maxLevel - 1));
            this.levelBonusPct.add(round2(pct));
        }
        while (this.levelBonusPct.size() > this.maxLevel) {
            this.levelBonusPct.remove(this.levelBonusPct.size() - 1);
        }
        this.selectedLevel = Math.max(1, Math.min(this.maxLevel, this.selectedLevel));
        syncSelectedFields();
    }

    private void recalculateAllByFormula() {
        this.levelXp.clear();
        for (int lv = 1; lv < this.maxLevel; lv++) {
            this.levelXp.add(ProfessionConfig.formulaXp(lv, this.xpBase, this.xpLinear, this.xpQuad));
        }
        this.levelBonusPct.clear();
        for (int lv = 1; lv <= this.maxLevel; lv++) {
            double pct = this.starterBonusPct + (this.maxBonusPct - this.starterBonusPct)
                    * ((lv - 1) / (double) Math.max(1, this.maxLevel - 1));
            this.levelBonusPct.add(round2(pct));
        }
        this.errorText = "";
        this.statusText = tr("gui.module_shop_eco.prof_cfg.recalc_done");
        syncSelectedFields();
    }

    private void fillBonusLinearFromSelected() {
        int startIdx = Math.max(0, Math.min(this.maxLevel - 1, this.selectedLevel - 1));
        double startPct = this.levelBonusPct.get(startIdx);
        double endPct = this.maxBonusPct;
        int span = Math.max(1, (this.maxLevel - 1) - startIdx);
        for (int i = startIdx; i < this.maxLevel; i++) {
            double ratio = (i - startIdx) / (double) span;
            this.levelBonusPct.set(i, round2(startPct + (endPct - startPct) * ratio));
        }
        this.errorText = "";
        this.statusText = tr("gui.module_shop_eco.prof_cfg.fill_done",
                this.selectedLevel, this.maxLevel, String.format(Locale.ROOT, "%.1f", endPct));
        syncSelectedFields();
    }

    private void selectLevel(int lv) {
        this.selectedLevel = Math.max(1, Math.min(this.maxLevel, lv));
        syncSelectedFields();
    }

    private void syncSelectedFields() {
        if (this.selXpField == null || this.selBonusField == null) {
            return;
        }
        this.syncingFields = true;
        try {
            boolean isMax = this.selectedLevel >= this.maxLevel;
            this.selXpField.enabled(!isMax);
            this.selXpField.setValue(isMax ? "" : Long.toString(this.levelXp.get(this.selectedLevel - 1)));
            this.selBonusField.setValue(fmtPct(this.levelBonusPct.get(this.selectedLevel - 1)));
        } finally {
            this.syncingFields = false;
        }
    }

    private SkiaTextField makeField(int maxLen, String placeholder) {
        SkiaTextField tf = new SkiaTextField(this, this.font, maxLen)
                .placeholder(placeholder)
                .fontSize(Text.SMALL);
        addWidget(tf.editBox());
        skiaFields.add(tf);
        return tf;
    }

    @Override
    protected void init() {
        skiaFields.clear();
        if (ShopTheme.atomLibAvailable()) {
            initSkiaFields();
            return;
        }
        int pw = 248;
        int ph = 200;
        int left = (this.width - pw) / 2;
        int top = (this.height - ph) / 2;
        this.fbMaxLevelBox = addFallbackBox(left + 128, top + 28, 100, Integer.toString(this.maxLevel));
        this.fbMaxBonusBox = addFallbackBox(left + 128, top + 54, 100, fmtPct(this.maxBonusPct));
        this.fbDailyFocusBox = addFallbackBox(left + 128, top + 80, 100, Integer.toString(this.dailyFocus));
        this.fbMaxFocusBox = addFallbackBox(left + 128, top + 106, 100, Integer.toString(this.maxFocus));
        this.fbBaseFocusBox = addFallbackBox(left + 128, top + 132, 100, fmtPct(this.baseFocusCost));

        addRenderableWidget(Button.builder(Component.translatable("gui.module_shop_eco.cancel"), b -> onClose())
                .bounds(left + 18, top + ph - 28, 96, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.module_shop_eco.prof_cfg.save"), b -> saveConfig())
                .bounds(left + pw - 114, top + ph - 28, 96, 18).build());
    }

    private EditBox addFallbackBox(int x, int y, int w, String value) {
        EditBox b = new EditBox(this.font, x, y, w, 16, Component.empty());
        b.setValue(value);
        addRenderableWidget(b);
        return b;
    }

    private void initSkiaFields() {
        this.maxLevelField = makeField(4, "100");
        this.starterBonusField = makeField(7, "5");
        this.maxBonusField = makeField(7, "60");
        this.dailyFocusField = makeField(7, "800");
        this.maxFocusField = makeField(8, "2400");
        this.baseFocusField = makeField(7, "25");
        this.scarcityField = makeField(6, "20");
        this.selXpField = makeField(12, "60");
        this.selBonusField = makeField(7, "5");

        this.maxLevelField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,3}"));
        this.starterBonusField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,3}(\\.[0-9]{0,2})?"));
        this.maxBonusField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,3}(\\.[0-9]{0,2})?"));
        this.dailyFocusField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,7}"));
        this.maxFocusField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,8}"));
        this.baseFocusField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,5}(\\.[0-9]{0,2})?"));
        this.scarcityField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,3}(\\.[0-9]{0,2})?"));
        this.selXpField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,12}"));
        this.selBonusField.filteredBox().setFilter(s -> s.isEmpty() || s.matches("[0-9]{0,3}(\\.[0-9]{0,2})?"));

        this.syncingFields = true;
        try {
            this.maxLevelField.setValue(Integer.toString(this.maxLevel));
            this.starterBonusField.setValue(fmtPct(this.starterBonusPct));
            this.maxBonusField.setValue(fmtPct(this.maxBonusPct));
            this.dailyFocusField.setValue(Integer.toString(this.dailyFocus));
            this.maxFocusField.setValue(Integer.toString(this.maxFocus));
            this.baseFocusField.setValue(fmtPct(this.baseFocusCost));
            this.scarcityField.setValue(fmtPct(this.scarcityPct));
        } finally {
            this.syncingFields = false;
        }

        this.maxLevelField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try {
                int lv = Integer.parseInt(val.trim());
                if (lv >= 2 && lv <= 500) {
                    resizeTables(lv);
                    errorText = "";
                }
            } catch (NumberFormatException ignored) {}
        });
        this.starterBonusField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try {
                double v = Double.parseDouble(val.trim());
                if (v >= 0.0D && v <= 500.0D) { starterBonusPct = round2(v); errorText = ""; }
            } catch (NumberFormatException ignored) {}
        });
        this.maxBonusField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try {
                double v = Double.parseDouble(val.trim());
                if (v >= 0.0D && v <= 500.0D) { maxBonusPct = round2(v); errorText = ""; }
            } catch (NumberFormatException ignored) {}
        });
        this.dailyFocusField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try { dailyFocus = Math.max(0, Math.min(1_000_000, Integer.parseInt(val.trim()))); errorText = ""; }
            catch (NumberFormatException ignored) {}
        });
        this.maxFocusField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try { maxFocus = Math.max(100, Math.min(10_000_000, Integer.parseInt(val.trim()))); errorText = ""; }
            catch (NumberFormatException ignored) {}
        });
        this.baseFocusField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try {
                double v = Double.parseDouble(val.trim());
                if (v >= 0.5D && v <= 10_000.0D) { baseFocusCost = v; errorText = ""; }
            } catch (NumberFormatException ignored) {}
        });
        this.scarcityField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try {
                double v = Double.parseDouble(val.trim());
                if (v >= 0.0D && v <= 200.0D) { scarcityPct = round2(v); errorText = ""; }
            } catch (NumberFormatException ignored) {}
        });
        this.selXpField.onChange(val -> {
            if (syncingFields || selectedLevel >= maxLevel || val == null || val.isBlank()) return;
            try {
                long xp = Long.parseLong(val.trim());
                if (xp > 0L) { levelXp.set(selectedLevel - 1, xp); errorText = ""; }
            } catch (NumberFormatException ignored) {}
        });
        this.selBonusField.onChange(val -> {
            if (syncingFields || val == null || val.isBlank()) return;
            try {
                double pct = Double.parseDouble(val.trim());
                if (pct >= 0.0D && pct <= 500.0D) { levelBonusPct.set(selectedLevel - 1, round2(pct)); errorText = ""; }
            } catch (NumberFormatException ignored) {}
        });

        syncSelectedFields();
    }

    private void saveConfig() {
        if (!ShopTheme.atomLibAvailable()) {
            try {
                int lv = Integer.parseInt(this.fbMaxLevelBox.getValue().trim());
                double maxB = Double.parseDouble(this.fbMaxBonusBox.getValue().trim());
                int dFoc = Integer.parseInt(this.fbDailyFocusBox.getValue().trim());
                int mFoc = Integer.parseInt(this.fbMaxFocusBox.getValue().trim());
                double bFoc = Double.parseDouble(this.fbBaseFocusBox.getValue().trim());
                if (lv < 2 || lv > 500 || maxB < 0.0D || maxB > 500.0D || bFoc < 0.5D) {
                    this.errorText = tr("gui.module_shop_eco.prof_cfg.err_range");
                    return;
                }
                resizeTables(lv);
                this.maxBonusPct = round2(maxB);
                this.dailyFocus = Math.max(0, dFoc);
                this.maxFocus = Math.max(100, mFoc);
                this.baseFocusCost = bFoc;
            } catch (NumberFormatException ex) {
                this.errorText = tr("gui.module_shop_eco.prof_cfg.err_num");
                return;
            }
        }
        if (this.maxLevel < 2 || this.maxLevel > 500) {
            this.errorText = tr("gui.module_shop_eco.prof_cfg.err_max_lv");
            return;
        }
        if (this.maxBonusPct < this.starterBonusPct) {
            this.maxBonusPct = this.starterBonusPct;
        }
        long[] xpArr = new long[this.maxLevel - 1];
        for (int i = 0; i < xpArr.length; i++) {
            long xp = i < this.levelXp.size() ? this.levelXp.get(i) : 1L;
            if (xp <= 0L) {
                this.errorText = tr("gui.module_shop_eco.prof_cfg.err_xp", i + 1);
                selectLevel(i + 1);
                return;
            }
            xpArr[i] = xp;
        }
        int[] bonusBps = new int[this.maxLevel];
        for (int i = 0; i < bonusBps.length; i++) {
            double pct = i < this.levelBonusPct.size() ? this.levelBonusPct.get(i) : this.maxBonusPct;
            if (pct < 0.0D || pct > 500.0D) {
                this.errorText = tr("gui.module_shop_eco.prof_cfg.err_bonus", i + 1);
                selectLevel(i + 1);
                return;
            }
            bonusBps[i] = (int) Math.round(pct * 100.0D);
        }

        EcoActionPayload payload = new EcoActionPayload(
                EcoActionPayload.Action.ADMIN_SAVE_PROFESSION_CONFIG,
                this.maxLevel,
                this.starterBonusPct / 100.0D,
                this.maxBonusPct / 100.0D,
                this.dailyFocus,
                this.maxFocus,
                this.baseFocusCost,
                this.scarcityPct / 100.0D,
                this.xpBase,
                this.xpLinear,
                this.xpQuad,
                xpArr,
                bonusBps
        );
        if (this.minecraft != null && this.minecraft.getConnection() != null) {
            ClientPacketDistributor.sendToServer(payload);
        }
        onClose();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mx, int my, float partialTick) {
        if (!ShopTheme.atomLibAvailable()) {
            extractTransparentBackground(graphics);
            int pw = 248;
            int ph = 200;
            int left = (this.width - pw) / 2;
            int top = (this.height - ph) / 2;
            graphics.fill(left, top, left + pw, top + ph, 0xE6141822);
            graphics.centeredText(this.font, this.title, left + pw / 2, top + 10, 0xFFFFFFFF);
            graphics.text(this.font, tr("gui.module_shop_eco.prof_cfg.max_lv"), left + 16, top + 32, 0xFFCCCCCC, false);
            graphics.text(this.font, tr("gui.module_shop_eco.prof_cfg.max_bonus"), left + 16, top + 58, 0xFFCCCCCC, false);
            graphics.text(this.font, tr("gui.module_shop_eco.prof_cfg.daily_focus"), left + 16, top + 84, 0xFFCCCCCC, false);
            graphics.text(this.font, tr("gui.module_shop_eco.prof_cfg.max_focus"), left + 16, top + 110, 0xFFCCCCCC, false);
            graphics.text(this.font, tr("gui.module_shop_eco.prof_cfg.base_focus"), left + 16, top + 136, 0xFFCCCCCC, false);
            if (!this.errorText.isEmpty()) {
                graphics.text(this.font, this.errorText, left + 16, top + 156, 0xFFFF6666, false);
            }
            super.extractRenderState(graphics, mx, my, partialTick);
            return;
        }

        if (this.parent != null) {
            this.parent.extractRenderState(graphics, -10000, -10000, partialTick);
        } else {
            extractTransparentBackground(graphics);
        }
        float dt = clock.tick();
        hits.clear();
        SkiaFrame.draw(graphics, canvas -> paintSkia(canvas, mx, my, dt));
    }

    private void paintSkia(Canvas canvas, float mx, float my, float dt) {
        Draw.fill(canvas, 0, 0, this.width, this.height, 0, 0x7A080C16);

        float w = Math.max(320.0F, Math.min(MAX_W, this.width - 18.0F));
        float h = Math.max(230.0F, Math.min(MAX_H, this.height - 18.0F));
        float x = Math.round((this.width - w) / 2.0F);
        float y = Math.round((this.height - h) / 2.0F);

        ShopTheme.dialogPanel(canvas, x, y, w, h);
        Draw.hairline(canvas, x + PAD, y + HEADER_H, w - PAD * 2.0F,
                Draw.alpha(ShopTheme.dark() ? 0x44FFFFFF : ShopTheme.borderDim(), 0.38F));
        V2.bold(canvas, this.title.getString(), V2.FS_T, ShopTheme.text(),
                x + PAD, y + HEADER_H * 0.5F, w - PAD * 2.0F - 20.0F, Text.Align.LEFT);

        float closeX = x + w - PAD - 6.0F;
        float closeY = y + HEADER_H * 0.5F;
        boolean overClose = mx >= closeX - 6 && mx < closeX + 6 && my >= closeY - 6 && my < closeY + 6;
        Draw.cross(canvas, closeX, closeY, 3.0F, 1.1F,
                overClose ? ShopTheme.adaptiveAccent(ShopTheme.red()) : ShopTheme.text2());
        hits.add(new Hit(closeX - 6, closeY - 6, 12, 12, this::onClose));

        float innerX = x + PAD;
        float innerW = w - PAD * 2.0F;
        float topY = y + HEADER_H + 6.0F;

        float topCardH = 52.0F;
        drawCard(canvas, innerX, topY, innerW, topCardH);
        paintTopParams(canvas, innerX, topY, innerW, mx, my);

        float footerBtnH = V2.CTRL;
        float footerBtnY = y + h - PAD - footerBtnH;
        float splitTop = topY + topCardH + ShopTheme.STAGE_PAD;
        float splitBottom = footerBtnY - 12.0F;
        float splitH = Math.max(82.0F, splitBottom - splitTop);

        float leftW = Math.min(220.0F, Math.max(170.0F, innerW * 0.52F));
        float gap = ShopTheme.GAP;
        float rightX = innerX + leftW + gap;
        float rightW = innerX + innerW - rightX;

        paintLevelList(canvas, innerX, splitTop, leftW, splitH, mx, my, dt);
        paintLevelEditor(canvas, rightX, splitTop, rightW, splitH, mx, my);

        for (SkiaTextField tf : skiaFields) {
            if (tf.isVisible()) {
                tf.render(canvas, mx, my, dt);
            }
        }

        if (!this.errorText.isEmpty()) {
            V2.medium(canvas, this.errorText, V2.FS_S, ShopTheme.adaptiveAccent(ShopTheme.red()),
                    innerX, footerBtnY - 6.5F, innerW, Text.Align.LEFT);
        } else if (!this.statusText.isEmpty()) {
            V2.medium(canvas, this.statusText, V2.FS_S, ShopTheme.adaptiveAccent(ShopTheme.green()),
                    innerX, footerBtnY - 6.5F, innerW, Text.Align.LEFT);
        } else {
            V2.text(canvas, tr("gui.module_shop_eco.prof_cfg.hint"), V2.FS_XS,
                    ShopTheme.text2(), innerX, footerBtnY - 6.5F, innerW, Text.Align.LEFT);
        }

        String saveLabel = tr("gui.module_shop_eco.prof_cfg.save");
        String cancelLabel = tr("gui.module_shop_eco.cancel");
        float saveW = Math.max(88.0F, V2.buttonWidth(saveLabel));
        float cancelW = Math.max(54.0F, V2.buttonWidth(cancelLabel));
        drawBtn(canvas, cancelLabel, innerX + innerW - saveW - ShopTheme.CTRL_GAP - cancelW, footerBtnY,
                cancelW, footerBtnH, false, true, mx, my, this::onClose);
        drawBtn(canvas, saveLabel, innerX + innerW - saveW, footerBtnY,
                saveW, footerBtnH, true, true, mx, my, this::saveConfig);
    }

    private void paintTopParams(Canvas canvas, float x, float y, float w, float mx, float my) {
        float px = x + ShopTheme.STAGE_PAD;
        float pw = w - ShopTheme.STAGE_PAD * 2.0F;
        float gap = ShopTheme.CTRL_GAP;
        float row1Y = y + 4.0F;
        float row2Y = y + 28.0F;
        float colW4 = (pw - gap * 3.0F) / 4.0F;

        placeParam(canvas, tr("gui.module_shop_eco.prof_cfg.max_lv"), this.maxLevelField, px, row1Y, colW4);
        placeParam(canvas, tr("gui.module_shop_eco.prof_cfg.starter_bonus"), this.starterBonusField, px + (colW4 + gap), row1Y, colW4);
        placeParam(canvas, tr("gui.module_shop_eco.prof_cfg.max_bonus"), this.maxBonusField, px + (colW4 + gap) * 2.0F, row1Y, colW4);
        placeParam(canvas, tr("gui.module_shop_eco.prof_cfg.scarcity"), this.scarcityField, px + (colW4 + gap) * 3.0F, row1Y, colW4);

        placeParam(canvas, tr("gui.module_shop_eco.prof_cfg.daily_focus"), this.dailyFocusField, px, row2Y, colW4);
        placeParam(canvas, tr("gui.module_shop_eco.prof_cfg.max_focus"), this.maxFocusField, px + (colW4 + gap), row2Y, colW4);
        placeParam(canvas, tr("gui.module_shop_eco.prof_cfg.base_focus"), this.baseFocusField, px + (colW4 + gap) * 2.0F, row2Y, colW4);
        drawBtn(canvas, tr("gui.module_shop_eco.prof_cfg.recalc_btn"), px + (colW4 + gap) * 3.0F, row2Y + 7.5F,
                colW4, 14.0F, false, true, mx, my, this::recalculateAllByFormula);
    }

    private void placeParam(Canvas canvas, String label, SkiaTextField tf, float x, float y, float w) {
        V2.text(canvas, label, 5.0F, ShopTheme.text2(), x, y + 3.5F, w, Text.Align.LEFT);
        if (tf != null) {
            tf.visible(true).bounds(x, y + 7.5F, w, 14.0F);
        }
    }

    private void paintLevelList(Canvas canvas, float x, float y, float w, float h, float mx, float my, float dt) {
        float headH = 14.0F;
        V2.semibold(canvas, tr("gui.module_shop_eco.prof_cfg.level_list", this.maxLevel),
                V2.FS_S, ShopTheme.text2(), x, y + 6.5F, w, Text.Align.LEFT);
        this.listX = x;
        this.listY = y + headH + 2.0F;
        this.listW = w;
        this.listH = Math.max(40.0F, h - headH - 2.0F);
        drawCard(canvas, listX, listY, listW, listH);

        float rowH = 16.0F;
        float rowGap = 2.0F;
        float padIn = 3.0F;
        float contentH = this.maxLevel * rowH + Math.max(0, this.maxLevel - 1) * rowGap + padIn * 2.0F;
        listScroll.setContent(contentH, listH - 4.0F);
        listScroll.update();
        float off = listScroll.offset();

        float rx = listX + padIn + 1.0F;
        float rw = listW - padIn * 2.0F - 10.0F;
        int accentAdaptive = ShopTheme.adaptiveAccent(ShopTheme.accent());
        int goldAdaptive = ShopTheme.adaptiveAccent(ShopTheme.gold());
        int greenAdaptive = ShopTheme.adaptiveAccent(ShopTheme.green());

        int saved = canvas.save();
        Draw.clip(canvas, listX + 2.0F, listY + 2.0F, listW - 4.0F, listH - 4.0F);
        try {
            for (int lv = 1; lv <= this.maxLevel; lv++) {
                float ry = listY + 2.0F + padIn + (lv - 1) * (rowH + rowGap) - off;
                if (ry + rowH < listY || ry > listY + listH) {
                    continue;
                }
                final int targetLv = lv;
                boolean sel = lv == this.selectedLevel;
                boolean hover = mx >= rx && mx < rx + rw && my >= Math.max(ry, listY + 2.0F)
                        && my < Math.min(ry + rowH, listY + listH - 2.0F);
                int bg = sel
                        ? Draw.alpha(ShopTheme.accent(), ShopTheme.dark() ? 0.24F : 0.14F)
                        : (hover ? (ShopTheme.dark() ? 0x22FFFFFF : 0x62FFFFFF)
                                : (ShopTheme.dark() ? 0x10FFFFFF : 0x38FFFFFF));
                int border = sel ? accentAdaptive : Draw.alpha(ShopTheme.borderDim(), 0.42F);
                Draw.fill(canvas, rx, ry, rw, rowH, 4.5F, bg);
                Draw.stroke(canvas, rx, ry, rw, rowH, 4.5F, sel ? 0.85F : 0.5F, border);

                float cy = ry + rowH * 0.5F;
                if (sel) {
                    V2.semibold(canvas, "Lv." + lv, V2.FS_S, accentAdaptive, rx + 5.0F, cy, 34.0F, Text.Align.LEFT);
                } else {
                    V2.medium(canvas, "Lv." + lv, V2.FS_S, ShopTheme.text(), rx + 5.0F, cy, 34.0F, Text.Align.LEFT);
                }

                String xpText = lv >= this.maxLevel
                        ? tr("gui.module_shop_eco.prof_cfg.max_tag")
                        : tr("gui.module_shop_eco.prof_cfg.xp_col", this.levelXp.get(lv - 1));
                V2.text(canvas, xpText, V2.FS_XS,
                        lv >= this.maxLevel ? goldAdaptive : ShopTheme.text2(),
                        rx + 42.0F, cy, Math.max(30.0F, rw - 92.0F), Text.Align.LEFT);

                String bonusText = String.format(Locale.ROOT, "+%.1f%%", this.levelBonusPct.get(lv - 1));
                V2.medium(canvas, bonusText, V2.FS_S, greenAdaptive,
                        rx + rw - 48.0F, cy, 43.0F, Text.Align.RIGHT);

                float hitTop = Math.max(ry, listY + 2.0F);
                float hitBot = Math.min(ry + rowH, listY + listH - 2.0F);
                if (hitBot > hitTop) {
                    hits.add(new Hit(rx, hitTop, rw, hitBot - hitTop, () -> selectLevel(targetLv)));
                }
            }
        } finally {
            canvas.restoreToCount(saved);
        }
        listScroll.drawBar(canvas, listX + 2.0F, listY + 2.0F, listW - 4.0F, listH - 4.0F, mx, my, dt);
    }

    private void paintLevelEditor(Canvas canvas, float x, float y, float w, float h, float mx, float my) {
        float headH = 14.0F;
        V2.semibold(canvas, tr("gui.module_shop_eco.prof_cfg.editor_title", this.selectedLevel),
                V2.FS_S, ShopTheme.adaptiveAccent(ShopTheme.gold()), x, y + 6.5F, w, Text.Align.LEFT);
        float boxY = y + headH + 2.0F;
        float boxH = Math.max(40.0F, h - headH - 2.0F);
        drawCard(canvas, x, boxY, w, boxH);

        float ix = x + 8.0F;
        float iw = Math.max(40.0F, w - 16.0F);
        float cy = boxY + 9.0F;

        boolean isMax = this.selectedLevel >= this.maxLevel;
        String xpLabel = isMax
                ? tr("gui.module_shop_eco.prof_cfg.xp_max_label")
                : tr("gui.module_shop_eco.prof_cfg.xp_label", this.selectedLevel, this.selectedLevel + 1);
        V2.text(canvas, xpLabel, V2.FS_S, isMax ? ShopTheme.text3() : ShopTheme.text2(),
                ix, cy + 4.0F, iw, Text.Align.LEFT);
        cy += 10.0F;
        if (this.selXpField != null) {
            this.selXpField.visible(true).bounds(ix, cy, iw, V2.CTRL);
        }
        cy += V2.CTRL + 7.0F;

        String bonusLabel = tr("gui.module_shop_eco.prof_cfg.bonus_label", this.selectedLevel);
        V2.text(canvas, bonusLabel, V2.FS_S, ShopTheme.text2(),
                ix, cy + 4.0F, iw, Text.Align.LEFT);
        cy += 10.0F;
        if (this.selBonusField != null) {
            this.selBonusField.visible(true).bounds(ix, cy, iw, V2.CTRL);
        }
        cy += V2.CTRL + 6.0F;

        double progress = (this.selectedLevel - 1) / (double) Math.max(1, this.maxLevel - 1);
        double focusCost = Math.max(0.5D, this.baseFocusCost) / (1.0D + 2.97D * progress);
        double bonusPct = this.levelBonusPct.get(this.selectedLevel - 1);
        V2.text(canvas, tr("gui.module_shop_eco.prof_cfg.preview",
                        String.format(Locale.ROOT, "%.2f", bonusPct),
                        String.format(Locale.ROOT, "%.1f", focusCost)),
                V2.FS_XS, ShopTheme.text2(), ix, cy + 4.0F, iw, Text.Align.LEFT);
        cy += 12.0F;

        float navW = (iw - ShopTheme.CTRL_GAP) * 0.5F;
        drawBtn(canvas, tr("gui.module_shop_eco.prof_cfg.prev_lv"), ix, cy, navW, V2.CTRL, false,
                this.selectedLevel > 1, mx, my, () -> selectLevel(this.selectedLevel - 1));
        drawBtn(canvas, tr("gui.module_shop_eco.prof_cfg.next_lv"), ix + navW + ShopTheme.CTRL_GAP, cy, navW, V2.CTRL, false,
                this.selectedLevel < this.maxLevel, mx, my, () -> selectLevel(this.selectedLevel + 1));
        cy += V2.CTRL + ShopTheme.CTRL_GAP;

        if (cy + V2.CTRL <= boxY + boxH - 4.0F) {
            drawBtn(canvas, tr("gui.module_shop_eco.prof_cfg.fill_linear"), ix, cy, iw, V2.CTRL, false,
                    this.selectedLevel < this.maxLevel, mx, my, this::fillBonusLinearFromSelected);
        }
    }

    private void drawCard(Canvas canvas, float x, float y, float w, float h) {
        ShopTheme.stageCard(canvas, x, y, w, h, ShopTheme.STAGE_CARD_R, 0.0F);
    }

    private void drawBtn(Canvas canvas, String label, float x, float y, float w, float h,
                         boolean primary, boolean enabled, float mx, float my, Runnable action) {
        boolean hover = enabled && mx >= x && mx < x + w && my >= y && my < y + h;
        V2.Btn kind = !enabled ? V2.Btn.DISABLED : (primary ? V2.Btn.PRIMARY : V2.Btn.NORMAL);
        V2.button(canvas, label, kind, x, y, w, h, hover ? 1.0F : 0.0F);
        if (enabled) {
            hits.add(new Hit(x, y, w, h, action));
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean isDoubleClick) {
        if (!ShopTheme.atomLibAvailable()) {
            return super.mouseClicked(event, isDoubleClick);
        }
        double mx = event.x();
        double my = event.y();
        int button = event.button();
        for (SkiaTextField tf : skiaFields) {
            if (tf.isVisible() && tf.mouseClicked(mx, my, button)) {
                for (SkiaTextField other : skiaFields) {
                    if (other != tf) other.blur();
                }
                return true;
            }
        }
        if (button == 0) {
            if (listScroll.pressBar(mx, my, listX + 2.0F, listY + 2.0F, listW - 4.0F, listH - 4.0F)) {
                return true;
            }
            for (Hit hit : hits) {
                if (mx >= hit.x && mx < hit.x + hit.w && my >= hit.y && my < hit.y + hit.h) {
                    for (SkiaTextField tf : skiaFields) tf.blur();
                    EcoClientBootstrap.playClickSound();
                    hit.action.run();
                    return true;
                }
            }
        }
        return super.mouseClicked(event, isDoubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        double mx = event.x();
        double my = event.y();
        int button = event.button();
        for (SkiaTextField tf : skiaFields) {
            tf.mouseReleased(mx, my, button);
        }
        if (listScroll.releaseBar()) {
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        double mx = event.x();
        double my = event.y();
        int button = event.button();
        for (SkiaTextField tf : skiaFields) {
            if (tf.isVisible() && tf.mouseDragged(mx, my, button, dx, dy)) {
                return true;
            }
        }
        if (listScroll.dragBar(my, listH - 4.0F)) {
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (mx >= listX && mx < listX + listW && my >= listY && my < listY + listH) {
            listScroll.wheel(scrollY * 1.25D);
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }
}
