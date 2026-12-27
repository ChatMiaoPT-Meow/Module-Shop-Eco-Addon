package cn.autoforged.module_shop_eco.eco;

import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop.api.catalog.CatalogEntryView;
import cn.autoforged.module_shop.api.catalog.ShopScope;
import cn.autoforged.module_shop.api.eco.ClearingContext;
import cn.autoforged.module_shop.api.eco.ClearingDecision;
import cn.autoforged.module_shop.api.eco.ClearingDirection;
import cn.autoforged.module_shop.api.eco.ClearingKind;
import cn.autoforged.module_shop.api.eco.EconomyExtensions;
import cn.autoforged.module_shop.api.eco.PriceQuoteContext;
import cn.autoforged.module_shop.api.eco.PriceQuoteModifier;
import cn.autoforged.module_shop.api.eco.PriceQuoteResult;
import cn.autoforged.module_shop.api.eco.ShippingModifier;
import cn.autoforged.module_shop.api.eco.ShippingModifierResult;
import cn.autoforged.module_shop.api.eco.ShippingQuoteContext;
import cn.autoforged.module_shop.api.eco.TradeScope;
import cn.autoforged.module_shop.api.eco.TreasuryClearingHook;
import cn.autoforged.module_shop.api.event.BalanceChangedEvent;
import cn.autoforged.module_shop.api.event.ShippingSettledEvent;
import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.EcoMod;
import cn.autoforged.module_shop_eco.data.BlackMarketBucket;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.PlayerProfessionProfile;
import cn.autoforged.module_shop_eco.data.SupplyMode;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionManager;
import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import cn.autoforged.module_shop_eco.network.EcoNetwork;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 全服唯一原子收银结算总台（ClearingHouse）与 Public API 1.9.0 经济钩子桥接层。
 *
 * <p>通过 {@link EconomyExtensions} 注册三大官方扩展钩子：
 * <ul>
 *   <li>{@link PriceQuoteModifier}：购物城动态做市积分定价、每日收购实时防套利钳位与废品过滤、出货箱实时报价；</li>
 *   <li>{@link TreasuryClearingHook}：闭环国库资金守恒、防超发保底安全线截断、外币单向三重限额、做市库存回流与 10% 应急底仓；</li>
 *   <li>{@link ShippingModifier} + {@link ShippingSettledEvent}：品质评估、专注精销扣减与 7 日实业营收核验。</li>
 * </ul>
 */
public final class ClearingHouse {
    public static final String HOOK_ID = EcoMod.MODID + "_clearing";
    public static final String QUOTE_ID = EcoMod.MODID + "_pricing";
    public static final String SHIPPING_ID = EcoMod.MODID + "_shipping";

    /** 受控货架调库回调（默认委托给 {@link EconomyExtensions#adjustMallStock}，单测可注入模拟货架）。 */
    @FunctionalInterface
    public interface MallStockAdjuster {
        int adjustStock(String entryId, int deltaBundles, int minStock, int maxStock);
    }

    private static final ThreadLocal<ShippingPassState> ACTIVE_SHIPPING_PASS = new ThreadLocal<>();
    private static volatile boolean registered;

    private static final class ShippingPassState {
        final UUID playerId;
        final long gameDay;
        final boolean preview;
        double availableFocus;
        final Map<String, Integer> virtualStockOffsets = new HashMap<>();

        ShippingPassState(UUID playerId, long gameDay, boolean preview, double initialFocus) {
            this.playerId = playerId;
            this.gameDay = gameDay;
            this.preview = preview;
            this.availableFocus = initialFocus;
        }
    }

    private ClearingHouse() {
    }

    /** 注册全部 API 1.9.0 经济钩子与事件监听器（幂等）。 */
    public static synchronized void registerHooks() {
        if (registered) {
            return;
        }
        registered = true;
        EconomyExtensions.registerPriceQuoteModifier(QUOTE_ID, new EcoPriceQuoteModifier());
        EconomyExtensions.registerTreasuryClearingHook(HOOK_ID, new EcoTreasuryClearingHook());
        EconomyExtensions.registerShippingModifier(SHIPPING_ID, new EcoShippingModifier());
        ModuleShopApi.events().addListener(ClearingHouse::onShippingSettled);
        ModuleShopApi.events().addListener(ClearingHouse::onBalanceChanged);
    }

    /** 每日推进黑市自然消化与零库存缺货悬赏爬坡（同日严格幂等）。 */
    public static void tickBlackMarketDaily(MinecraftServer server, EcoSavedData data) {
        if (server == null || data == null || !EcoPricing.isEcoActive()) {
            return;
        }
        long gameDay = server.overworld().getOverworldClockTime() / 24000L;
        List<CatalogEntryView> mall = List.of();
        try {
            mall = ModuleShopApi.catalog().entries(ShopScope.MALL);
        } catch (Throwable ignored) {
        }
        tickBlackMarketDaily(gameDay, data, mall, EconomyExtensions::adjustMallStock);
    }

    /** 可测试版本：严格按 maxStock 与 bundleCount 单位换算推进每日消化与断供悬赏。 */
    public static void tickBlackMarketDaily(long gameDay, EcoSavedData data,
                                            List<CatalogEntryView> mallCatalog,
                                            MallStockAdjuster stockAdjuster) {
        if (data == null || !EcoPricing.isEcoActive()) {
            return;
        }
        if (data.lastBlackMarketDecayDay == gameDay) {
            return;
        }
        if (data.lastBlackMarketDecayDay == Long.MIN_VALUE) {
            data.lastBlackMarketDecayDay = gameDay;
            data.setDirty();
            return;
        }
        data.lastBlackMarketDecayDay = gameDay;

        double decay = EcoConfig.blackMarketDailyDecayRatio();
        double step = EcoConfig.blackMarketScarcityDailyStep();
        double maxScarcity = EcoConfig.blackMarketScarcityMaxBonus();
        double fullRatio = EcoConfig.blackMarketWarehouseFullRatio();

        Set<String> mallPoolKeys = new HashSet<>();
        if (mallCatalog != null) {
            for (CatalogEntryView entry : mallCatalog) {
                if (entry == null || entry.unlimited() || entry.permanentLimit()
                        || entry.maxStock() <= 0 || entry.stack().isEmpty()) {
                    continue;
                }
                SupplyMode mode = data.supplyModeFor(entry.entryId(), entry.unlimited(), false);
                if (mode != SupplyMode.PLAYER_POOL) {
                    continue;
                }
                String key = EcoPricing.bucketKey(entry.stack());
                if (key.isEmpty()) {
                    continue;
                }
                mallPoolKeys.add(key);
                int bc = Math.max(1, entry.bundleCount());
                int curBundles = Math.max(0, entry.stock());
                int targetBundles = Math.max(1, entry.maxStock());
                int targetItems = safeMultiplyInt(targetBundles, bc);

                BlackMarketBucket bucket = data.blackMarket.computeIfAbsent(key,
                        k -> new BlackMarketBucket(safeMultiplyInt(curBundles, bc), targetItems));
                bucket.targetCapacity = targetItems;

                int effectiveBundles = curBundles;
                if (curBundles > targetBundles) {
                    int excessBundles = curBundles - targetBundles;
                    int digestBundles = Math.max(1, (int) Math.round(excessBundles * decay));
                    int nextBundles = Math.max(targetBundles, curBundles - digestBundles);
                    int deltaBundles = nextBundles - curBundles;
                    if (deltaBundles < 0 && stockAdjuster != null) {
                        int maxBundleCap = Math.max(targetBundles,
                                (int) Math.round(targetBundles * Math.max(1.0D, fullRatio)));
                        int updated = stockAdjuster.adjustStock(entry.entryId(), deltaBundles, 0, maxBundleCap);
                        if (updated >= 0) {
                            effectiveBundles = updated;
                        } else {
                            effectiveBundles = nextBundles;
                        }
                    } else {
                        effectiveBundles = nextBundles;
                    }
                }
                // bundleCount == 1 时桶库存与货架完全对齐；bundleCount > 1 时保留不满 1 份的零头计数
                int remainder = bc > 1 ? Math.max(0, bucket.currentStock % bc) : 0;
                bucket.currentStock = safeAddInt(safeMultiplyInt(effectiveBundles, bc), remainder);

                if (bucket.lastSettleDay != gameDay) {
                    bucket.lastSettleDay = gameDay;
                    if (effectiveBundles <= 0 && step > 0.0D && maxScarcity > 0.0D) {
                        bucket.scarcityBonus = Math.min(maxScarcity, bucket.scarcityBonus + step);
                    } else if (effectiveBundles >= targetBundles / 2) {
                        bucket.scarcityBonus = 0.0D;
                    }
                }
            }
        }

        for (Map.Entry<String, BlackMarketBucket> e : data.blackMarket.entrySet()) {
            if (!mallPoolKeys.contains(e.getKey()) && e.getValue() != null) {
                e.getValue().tickDaily(gameDay, decay, step, maxScarcity);
            }
        }
        data.setDirty();
        EconomyExtensions.notifyQuotesChanged();
    }

    /** 将成交物品按比例注入购物城做市库存与黑市库存桶（概率取整确保逐件卖与整批卖长期期望一致）。 */
    public static int injectSoldItemIntoMarket(EcoSavedData data, ItemStack soldStack, int count,
                                               int ruleDailyMax, double toMallRatio) {
        List<CatalogEntryView> mall = List.of();
        try {
            mall = ModuleShopApi.catalog().entries(ShopScope.MALL);
        } catch (Throwable ignored) {
        }
        return injectSoldItemIntoMarket(data, mall, soldStack, count, ruleDailyMax, toMallRatio,
                EconomyExtensions::adjustMallStock);
    }

    /**
     * 可测试版本：
     * <ul>
     *   <li>严格使用 {@code entry.maxStock()}（&gt;0）与 {@code !entry.permanentLimit()}，确保售罄（{@code stock == 0}）的 {@code PLAYER_POOL} 货架可被玩家出货重新补满；</li>
     *   <li>当 {@code bundleCount &gt; 1} 时严格按整份换算（{@code bucket.currentStock / bundleCount}），杜绝卖 64 单件刷出 64 组（4,096 件）的库存膨胀漏洞。</li>
     * </ul>
     */
    public static int injectSoldItemIntoMarket(EcoSavedData data,
                                               List<CatalogEntryView> mallCatalog,
                                               ItemStack soldStack, int count,
                                               int ruleDailyMax, double toMallRatio,
                                               @Nullable MallStockAdjuster stockAdjuster) {
        if (data == null || soldStack == null || soldStack.isEmpty() || count <= 0 || !EcoPricing.isEcoActive()) {
            return 0;
        }
        double ratio = Math.max(0.0D, Math.min(1.0D, toMallRatio));
        double exactInto = count * ratio;
        int intoStock = (int) Math.floor(exactInto);
        if (ThreadLocalRandom.current().nextDouble() < exactInto - intoStock) {
            intoStock++;
        }
        if (intoStock <= 0) {
            return 0;
        }

        double fullRatio = EcoConfig.blackMarketWarehouseFullRatio();
        BlackMarketBucket bucket = EcoPricing.getOrCreateBucket(data, soldStack, ruleDailyMax);

        if (mallCatalog != null && stockAdjuster != null) {
            for (CatalogEntryView entry : mallCatalog) {
                if (entry == null || entry.unlimited() || entry.permanentLimit()
                        || entry.maxStock() <= 0 || entry.stack().isEmpty()) {
                    continue;
                }
                if (data.supplyModeFor(entry.entryId(), entry.unlimited(), false) != SupplyMode.PLAYER_POOL) {
                    continue;
                }
                if (!ItemStack.isSameItemSameComponents(entry.stack(), soldStack)) {
                    continue;
                }
                int bc = Math.max(1, entry.bundleCount());
                int targetBundles = Math.max(1, entry.maxStock());
                int curBundles = Math.max(0, entry.stock());
                int maxBundleCap = Math.max(targetBundles,
                        (int) Math.round(targetBundles * Math.max(1.0D, fullRatio)));
                bucket.targetCapacity = safeMultiplyInt(targetBundles, bc);

                if (bc == 1) {
                    int updated = stockAdjuster.adjustStock(entry.entryId(), intoStock, 0, maxBundleCap);
                    if (updated >= 0) {
                        bucket.currentStock = updated;
                        if (updated >= targetBundles / 2) {
                            bucket.scarcityBonus = 0.0D;
                        }
                    } else {
                        bucket.addStock(intoStock, fullRatio);
                    }
                } else {
                    // 打包货架：单件累计在黑市桶中，满整份 bundleCount 才向购物城货架注入对应份数，零库存膨胀！
                    int prevRemainder = Math.max(0, bucket.currentStock % bc);
                    int baseItems = safeAddInt(safeMultiplyInt(curBundles, bc), prevRemainder);
                    bucket.currentStock = baseItems;
                    bucket.addStock(intoStock, fullRatio);
                    int targetTotalBundles = Math.min(maxBundleCap, bucket.currentStock / bc);
                    int deltaBundles = targetTotalBundles - curBundles;
                    if (deltaBundles > 0) {
                        int updated = stockAdjuster.adjustStock(entry.entryId(), deltaBundles, 0, maxBundleCap);
                        if (updated >= 0) {
                            int rem = bucket.currentStock % bc;
                            bucket.currentStock = safeAddInt(safeMultiplyInt(updated, bc), rem);
                            if (updated >= targetBundles / 2) {
                                bucket.scarcityBonus = 0.0D;
                            }
                        }
                    }
                }
                data.setDirty();
                return intoStock;
            }
        }

        bucket.addStock(intoStock, fullRatio);
        data.setDirty();
        return intoStock;
    }

    private static int safeMultiplyInt(int a, int b) {
        long res = (long) Math.max(0, a) * (long) Math.max(1, b);
        return res > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) res;
    }

    private static int safeAddInt(int a, int b) {
        long res = (long) Math.max(0, a) + (long) Math.max(0, b);
        return res > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) res;
    }

    /** 玩家当日外币结汇个人上限（随最高职业等级温和提额，最高放大 2.0x）。 */
    public static long computePersonalExchangeCap(@Nullable PlayerProfessionProfile career) {
        long base = EcoConfig.playerDailyExchangeCap();
        if (base <= 0L) {
            return Long.MAX_VALUE;
        }
        int bestLv = 1;
        if (career != null) {
            for (PlayerProfessionProfile.Progress p : career.professions.values()) {
                bestLv = Math.max(bestLv, p.level);
            }
        }
        int maxLv = ProfessionConfig.getIfLoaded() != null
                ? ProfessionConfig.getIfLoaded().resolvedMaxLevel()
                : PlayerProfessionProfile.MAX_LEVEL;
        double mult = 1.0D + ((Math.min(maxLv, bestLv) - 1) / (double) Math.max(1, maxLv - 1));
        return Math.round(base * mult);
    }

    /** 全服官方总钱箱今日剩余可用于外币结汇的星币池空间。 */
    public static long computeGlobalExchangeRoom(@Nullable EcoSavedData data, long quotaDay) {
        if (!EcoPricing.isEcoActive() || data == null) {
            return Long.MAX_VALUE;
        }
        data.treasury.rollDayIfNeeded(quotaDay);
        long globalCapCfg = EcoConfig.globalDailyFxCap();
        long spendable = data.treasury.spendableAboveFloor(EcoConfig.treasuryMinFloor());
        long shareCap = (long) Math.floor(spendable * EcoConfig.treasuryDailyFxShare());
        long effectiveCap = globalCapCfg <= 0L ? shareCap : Math.min(globalCapCfg, shareCap);
        return Math.max(0L, effectiveCap - data.treasury.fxPaidToday);
    }

    /** 纯方法判断：外部附属扣除/退回 reason 是否命中配置前缀（大小写不敏感）。 */
    public static boolean matchesReasonPrefix(String reason, List<? extends String> prefixes) {
        if (reason == null || reason.isBlank() || prefixes == null || prefixes.isEmpty()) {
            return false;
        }
        String lower = reason.toLowerCase(Locale.ROOT);
        for (String prefix : prefixes) {
            if (prefix != null && !prefix.isBlank() && lower.contains(prefix.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static EcoSavedData currentData() {
        MinecraftServer server = ModuleShopApi.server();
        if (server == null) {
            return null;
        }
        return EcoSavedData.get(server);
    }

    private static long currentGameDay() {
        MinecraftServer server = ModuleShopApi.server();
        return server == null ? 0L : server.overworld().getOverworldClockTime() / 24000L;
    }

    // =========================================================================
    // 1. PriceQuoteModifier 实现（购物城动态做市 + 收购防套利与品质评估 + 出货预览）
    // =========================================================================

    public static final class EcoPriceQuoteModifier implements PriceQuoteModifier {
        private final Supplier<EcoSavedData> dataSupplier;

        public EcoPriceQuoteModifier() {
            this(ClearingHouse::currentData);
        }

        EcoPriceQuoteModifier(Supplier<EcoSavedData> dataSupplier) {
            this.dataSupplier = dataSupplier;
        }

        @Override
        public int priority() {
            return 10;
        }

        @Override
        public PriceQuoteResult quote(PriceQuoteContext ctx) {
            if (!EcoPricing.isEcoActive() || ctx.baseUnitPrice() <= 0L) {
                return PriceQuoteResult.unchanged();
            }
            EcoSavedData data = dataSupplier.get();
            if (data == null) {
                return PriceQuoteResult.unchanged();
            }
            return switch (ctx.scope()) {
                case MALL -> quoteMall(data, ctx);
                case DAILY_BUYBACK -> quoteBuyback(data, ctx);
                case SHIPPING -> quoteShipping(data, ctx);
                case DAILY_SHOP -> PriceQuoteResult.unchanged();
            };
        }

        private PriceQuoteResult quoteMall(EcoSavedData data, PriceQuoteContext ctx) {
            if (ctx.unlimited() || ctx.personalStock() || ctx.permanentLimit() || ctx.maxStock() <= 0) {
                return PriceQuoteResult.unchanged();
            }
            SupplyMode mode = data.supplyModeFor(ctx.entryId(), ctx.unlimited(), ctx.personalStock());
            if (mode != SupplyMode.PLAYER_POOL) {
                return PriceQuoteResult.unchanged();
            }
            int curStock = Math.max(0, ctx.currentStock());
            int targetStock = Math.max(1, ctx.maxStock());
            long base = ctx.currentUnitPrice();
            long unitAsk = EcoPricing.computeAskUnitPure(base, curStock, targetStock,
                    EcoConfig.askFloor(), EcoConfig.askCeiling());
            long totalAsk = ctx.quantity() <= 1
                    ? unitAsk
                    : EcoPricing.quoteBatchAskPure(base, curStock, targetStock, ctx.quantity(),
                    EcoConfig.askFloor(), EcoConfig.askCeiling());
            int deltaPct = base > 0L ? (int) Math.round(((double) (unitAsk - base) / (double) base) * 100.0D) : 0;
            String badge = deltaPct >= 5 ? ("+" + deltaPct + "%") : (deltaPct <= -5 ? (deltaPct + "%") : "");
            String hint = "i18n:hint.module_shop_eco.mall_stock|" + curStock + "|" + targetStock;
            return PriceQuoteResult.builder()
                    .unitPrice(unitAsk)
                    .totalPrice(totalAsk)
                    .deltaPercent(deltaPct)
                    .badge(badge)
                    .marketHint(hint)
                    .build();
        }

        private PriceQuoteResult quoteBuyback(EcoSavedData data, PriceQuoteContext ctx) {
            ItemStack stack = ctx.stack();
            if (stack.isEmpty()) {
                return PriceQuoteResult.unchanged();
            }
            QualityEvaluator.QualityResult qr = QualityEvaluator.evaluate(stack);
            if (qr.rejected()) {
                return PriceQuoteResult.reject("msg.module_shop_eco.waste_rejected",
                        "Burnt or failed dishes were rejected", qr.badge());
            }
            int ruleCap = ctx.ruleDailyMax() > 0 ? ctx.ruleDailyMax() : Math.max(0, ctx.maxStock());
            int warehouseLeft = EcoPricing.remainingWarehouseCapacity(data, stack, ruleCap);
            if (warehouseLeft <= 0) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "Official warehouse is full for this item",
                        "i18n:badge.module_shop_eco.warehouse_full");
            }
            PlayerProfessionProfile career = ctx.playerId() == null ? null : data.career(ctx.playerId());
            long gameDay = currentGameDay();
            double profMult = ProfessionManager.previewProfessionMultiplier(data, career, gameDay, stack);
            long base = Math.max(ctx.currentUnitPrice(), qr.intrinsicBaseFloor());
            long dynUnit = EcoPricing.computeBuyoutUnitAtStock(
                    data, stack, base, qr.multiplier(), profMult, ruleCap, ctx.virtualStockOffset());
            if (dynUnit <= 0L) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "Official warehouse is full for this item",
                        "i18n:badge.module_shop_eco.warehouse_full");
            }
            dynUnit = EcoPricing.clampLiveBuybackUnit(data, stack, dynUnit, ctx.virtualStockOffset());
            if (dynUnit <= 0L) {
                return PriceQuoteResult.reject("msg.module_shop_eco.arbitrage_blocked",
                        "Anti-arbitrage protection: buyout temporarily paused",
                        "i18n:badge.module_shop_eco.suspended");
            }
            int deltaPct = ctx.baseUnitPrice() > 0L
                    ? (int) Math.round(((double) (dynUnit - ctx.baseUnitPrice()) / (double) ctx.baseUnitPrice()) * 100.0D)
                    : 0;
            String badge = !qr.badge().isEmpty() ? qr.badge()
                    : (deltaPct >= 5 ? ("+" + deltaPct + "%") : (deltaPct <= -5 ? (deltaPct + "%") : ""));
            return PriceQuoteResult.builder()
                    .unitPrice(dynUnit)
                    .maxAllowedCount(warehouseLeft)
                    .deltaPercent(deltaPct)
                    .badge(badge)
                    .build();
        }

        private PriceQuoteResult quoteShipping(EcoSavedData data, PriceQuoteContext ctx) {
            ItemStack stack = ctx.stack();
            if (stack.isEmpty()) {
                return PriceQuoteResult.unchanged();
            }
            QualityEvaluator.QualityResult qr = QualityEvaluator.evaluate(stack);
            if (qr.rejected()) {
                return PriceQuoteResult.reject("msg.module_shop_eco.waste_rejected",
                        "Burnt or failed dishes were rejected", qr.badge());
            }
            int warehouseLeft = EcoPricing.remainingWarehouseCapacity(data, stack, ctx.ruleDailyMax());
            if (warehouseLeft <= 0) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "Official warehouse is full for this item",
                        "i18n:badge.module_shop_eco.warehouse_full");
            }
            PlayerProfessionProfile career = ctx.playerId() == null ? null : data.career(ctx.playerId());
            double profMult = ProfessionManager.previewProfessionMultiplier(data, career, currentGameDay(), stack);
            long base = Math.max(ctx.currentUnitPrice(), qr.intrinsicBaseFloor());
            long dynUnit = EcoPricing.computeBuyoutUnitAtStock(
                    data, stack, base, qr.multiplier(), profMult, ctx.ruleDailyMax(), ctx.virtualStockOffset());
            if (dynUnit <= 0L) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "Official warehouse is full for this item",
                        "i18n:badge.module_shop_eco.warehouse_full");
            }
            return PriceQuoteResult.builder()
                    .unitPrice(dynUnit)
                    .maxAllowedCount(warehouseLeft)
                    .badge(qr.badge())
                    .build();
        }

        @Override
        public long viewFingerprint(@Nullable UUID playerId, TradeScope scope) {
            EcoSavedData data = dataSupplier.get();
            if (data == null || !EcoPricing.isEcoActive()) {
                return 0L;
            }
            long h = 31L * data.treasury.balance + data.blackMarket.size();
            if (playerId != null) {
                PlayerProfessionProfile c = data.careerIfPresent(playerId);
                if (c != null) {
                    h = 31L * h + (c.focusSellEnabled ? 1L : 0L);
                    h = 31L * h + (long) Math.floor(c.focusPoints);
                    h = 31L * h + c.professions.size();
                }
            }
            return h;
        }

        @Override
        public boolean acceptsSellStack(TradeScope scope, ItemStack template, ItemStack candidate) {
            if (scope == TradeScope.DAILY_BUYBACK) {
                return QualityEvaluator.matchesBuybackCandidate(template, candidate);
            }
            return !QualityEvaluator.isRejectedWaste(candidate);
        }
    }

    // =========================================================================
    // 2. TreasuryClearingHook 实现（闭环国库守恒 + 外币单向阀门 + 做市库存回流）
    // =========================================================================

    public static final class EcoTreasuryClearingHook implements TreasuryClearingHook {
        private final Supplier<EcoSavedData> dataSupplier;

        public EcoTreasuryClearingHook() {
            this(ClearingHouse::currentData);
        }

        EcoTreasuryClearingHook(Supplier<EcoSavedData> dataSupplier) {
            this.dataSupplier = dataSupplier;
        }

        @Override
        public int priority() {
            return 10;
        }

        @Override
        public long availableOutflowBudget(ClearingKind kind, @Nullable UUID playerId, long quotaDay) {
            if (!EcoPricing.isEcoActive()) {
                return Long.MAX_VALUE;
            }
            EcoSavedData data = dataSupplier.get();
            if (data == null) {
                return Long.MAX_VALUE;
            }
            long day = quotaDay > 0L ? quotaDay : EcoConfig.currentQuotaDay();
            data.treasury.rollDayIfNeeded(day);
            long spendable = data.treasury.spendableAboveFloor(EcoConfig.treasuryMinFloor());
            if (kind == ClearingKind.EXCHANGE_DEPOSIT) {
                long globalRoom = computeGlobalExchangeRoom(data, day);
                long cap = Math.min(spendable, globalRoom);
                if (playerId != null) {
                    PlayerProfessionProfile career = data.career(playerId);
                    long personalCap = computePersonalExchangeCap(career);
                    if (personalCap != Long.MAX_VALUE) {
                        long personalRoom = Math.max(0L, personalCap - career.exchangeUsedOn(day));
                        cap = Math.min(cap, personalRoom);
                    }
                }
                return Math.max(0L, cap);
            }
            if (kind == ClearingKind.DAILY_BUYBACK_SELL
                    || kind == ClearingKind.BUYBACK_ALL_BONUS
                    || kind == ClearingKind.SHIPPING_SETTLE
                    || kind == ClearingKind.SYSTEM_PAYOUT) {
                return spendable;
            }
            return Long.MAX_VALUE;
        }

        @Override
        public ClearingDecision beforeSettle(ClearingContext ctx) {
            if (!EcoPricing.isEcoActive() || ctx.physicalCurrency()) {
                return ClearingDecision.allow();
            }
            EcoSavedData data = dataSupplier.get();
            if (data == null) {
                return ClearingDecision.allow();
            }
            long day = ctx.quotaDay() > 0L ? ctx.quotaDay() : EcoConfig.currentQuotaDay();
            data.treasury.rollDayIfNeeded(day);

            if (ctx.kind() == ClearingKind.EXCHANGE_WITHDRAW && !EcoConfig.exchangeAllowWithdraw()) {
                return ClearingDecision.deny("msg.module_shop_eco.exchange_one_way_only",
                        "Only one-way deposit into Star Coins is enabled; withdrawal is disabled");
            }

            if (ctx.kind() == ClearingKind.EXCHANGE_DEPOSIT && ctx.direction() == ClearingDirection.OUTFLOW) {
                long budget = availableOutflowBudget(ClearingKind.EXCHANGE_DEPOSIT, ctx.playerId(), day);
                if (budget <= 0L) {
                    if (ctx.playerId() != null) {
                        PlayerProfessionProfile career = data.career(ctx.playerId());
                        long personalCap = computePersonalExchangeCap(career);
                        if (personalCap != Long.MAX_VALUE && career.exchangeUsedOn(day) >= personalCap) {
                            return ClearingDecision.deny("msg.module_shop_eco.exchange_daily_cap_reached",
                                    "Daily personal exchange cap reached");
                        }
                    }
                    return ClearingDecision.deny("msg.module_shop_eco.treasury_capped",
                            "Official Treasury reached its safety reserve floor");
                }
                if (ctx.grossStarAmount() > budget) {
                    return ClearingDecision.capStarAmount(budget);
                }
                return ClearingDecision.allow();
            }

            if (ctx.direction() == ClearingDirection.OUTFLOW) {
                long spendable = data.treasury.spendableAboveFloor(EcoConfig.treasuryMinFloor());
                if (spendable <= 0L) {
                    return ClearingDecision.deny("msg.module_shop_eco.treasury_capped",
                            "Official Treasury reached its safety reserve floor");
                }
                int maxItems = -1;
                if (ctx.kind() == ClearingKind.DAILY_BUYBACK_SELL && !ctx.item().isEmpty()) {
                    if (QualityEvaluator.isRejectedWaste(ctx.item())) {
                        return ClearingDecision.deny("msg.module_shop_eco.waste_rejected",
                                "Burnt or failed dishes were rejected");
                    }
                    int warehouseLeft = EcoPricing.remainingWarehouseCapacity(data, ctx.item(), 0);
                    if (warehouseLeft <= 0) {
                        return ClearingDecision.deny("msg.module_shop_eco.warehouse_full",
                                "Official warehouse is full for this item");
                    }
                    maxItems = warehouseLeft;
                }
                if (ctx.grossStarAmount() > spendable || maxItems >= 0) {
                    return ClearingDecision.cap(spendable, maxItems);
                }
            }
            return ClearingDecision.allow();
        }

        @Override
        public void afterSettle(ClearingContext ctx, long actualStarAmount, int actualItemCount) {
            if (!EcoPricing.isEcoActive() || ctx.physicalCurrency()) {
                return;
            }
            EcoSavedData data = dataSupplier.get();
            if (data == null) {
                return;
            }
            long day = ctx.quotaDay() > 0L ? ctx.quotaDay() : EcoConfig.currentQuotaDay();
            long minFloor = EcoConfig.treasuryMinFloor();
            boolean changed = false;

            if ((ctx.direction() == ClearingDirection.INFLOW || ctx.direction() == ClearingDirection.TAX)
                    && actualStarAmount > 0L) {
                data.treasury.inflow(actualStarAmount, day);
                changed = true;
            } else if (ctx.direction() == ClearingDirection.OUTFLOW && actualStarAmount > 0L) {
                data.treasury.outflowUpTo(actualStarAmount, minFloor, day);
                if (ctx.kind() == ClearingKind.EXCHANGE_DEPOSIT) {
                    data.treasury.recordFxPaid(actualStarAmount, day);
                    if (ctx.playerId() != null) {
                        data.career(ctx.playerId()).recordExchangeUsed(day, actualStarAmount);
                    }
                }
                changed = true;
            }

            if (ctx.kind() == ClearingKind.MALL_BUY && actualItemCount > 0 && !ctx.item().isEmpty()) {
                BlackMarketBucket bucket = data.blackMarket.get(EcoPricing.bucketKey(ctx.item()));
                if (bucket != null) {
                    bucket.consumeStock(actualItemCount);
                    changed = true;
                }
            }

            if (ctx.kind() == ClearingKind.DAILY_BUYBACK_SELL && actualItemCount > 0 && !ctx.item().isEmpty()) {
                injectSoldItemIntoMarket(data, ctx.item(), actualItemCount, 0, EcoConfig.buybackToMallRatio());
                changed = true;
            }

            if (changed) {
                data.setDirty();
                EconomyExtensions.notifyQuotesChanged();
                syncIfOnline(ctx.playerId());
            }
        }

        @Override
        public int resolveMallRestockTarget(String entryId, ItemStack stack, int currentStock, int stockMax,
                                            int defaultTarget) {
            if (!EcoPricing.isEcoActive() || stockMax <= 0) {
                return defaultTarget;
            }
            EcoSavedData data = dataSupplier.get();
            if (data == null) {
                return defaultTarget;
            }
            SupplyMode mode = data.supplyModeFor(entryId, false, false);
            if (mode == SupplyMode.PLAYER_POOL) {
                return Math.max(1, stockMax / 10);
            }
            return defaultTarget;
        }
    }

    // =========================================================================
    // 3. ShippingModifier 实现（品质溢价/废品拒收 + 职业专注精销 + 黑市满仓保护）
    // =========================================================================

    public static final class EcoShippingModifier implements ShippingModifier {
        private final Supplier<EcoSavedData> dataSupplier;

        public EcoShippingModifier() {
            this(ClearingHouse::currentData);
        }

        EcoShippingModifier(Supplier<EcoSavedData> dataSupplier) {
            this.dataSupplier = dataSupplier;
        }

        @Override
        public int priority() {
            return 10;
        }

        @Override
        public void beginShippingPass(@Nullable UUID playerId, long gameDay, boolean preview) {
            EcoSavedData data = dataSupplier.get();
            double initialFocus = 0.0D;
            if (data != null && playerId != null) {
                PlayerProfessionProfile career = data.career(playerId);
                ProfessionManager.ensureFocusRefreshed(career);
                initialFocus = Math.max(0.0D, career.focusPoints);
            }
            ACTIVE_SHIPPING_PASS.set(new ShippingPassState(playerId, gameDay, preview, initialFocus));
        }

        @Override
        public ShippingModifierResult evaluate(ShippingQuoteContext ctx) {
            ItemStack stack = ctx.stack();
            if (stack.isEmpty()) {
                return ShippingModifierResult.IDENTITY;
            }
            QualityEvaluator.QualityResult qr = QualityEvaluator.evaluate(stack);
            if (qr.rejected()) {
                return ShippingModifierResult.reject("msg.module_shop_eco.waste_rejected",
                        "Burnt or failed dishes were rejected", qr.badge());
            }
            EcoSavedData data = dataSupplier.get();
            if (data == null) {
                return ShippingModifierResult.builder()
                        .priceMultiplier(qr.multiplier())
                        .minBasePriceFloor(qr.intrinsicBaseFloor())
                        .badge(qr.badge())
                        .build();
            }

            ShippingPassState pass = ACTIVE_SHIPPING_PASS.get();
            String bKey = EcoPricing.bucketKey(stack);
            int passOffset = pass != null ? pass.virtualStockOffsets.getOrDefault(bKey, 0) : ctx.soldSoFarInSlot();
            int warehouseLeft = EcoPricing.isEcoActive()
                    ? Math.max(0, EcoPricing.remainingWarehouseCapacity(data, stack, ctx.baseRuleDailyMax()) - passOffset)
                    : Integer.MAX_VALUE;
            if (EcoPricing.isEcoActive() && warehouseLeft <= 0) {
                return ShippingModifierResult.reject("msg.module_shop_eco.warehouse_full",
                        "Official warehouse is full for this item",
                        "i18n:badge.module_shop_eco.warehouse_full");
            }

            String profId = ProfessionManager.matchProfessionForOutput(stack);
            PlayerProfessionProfile career = ctx.playerId() == null ? null : data.career(ctx.playerId());
            if (career != null) {
                ProfessionManager.ensureFocusRefreshed(career);
            }
            int profLv = (career == null || profId.isEmpty()) ? 1 : career.getLevel(profId);
            double scarcity = profId.isEmpty() ? 1.0D
                    : ProfessionManager.computeScarcityMultiplier(data, ctx.gameDay(), profId);
            double focusCost = EcoPricing.computeFocusCostPerItem(profLv, EcoConfig.baseFocusCostPerItem());
            double availFocus = pass != null ? pass.availableFocus
                    : (career != null ? Math.max(0.0D, career.focusPoints) : 0.0D);
            boolean canUseFocus = ProfessionManager.isEnabled()
                    && !profId.isEmpty()
                    && career != null
                    && career.focusSellEnabled
                    && availFocus + 1e-6D >= focusCost;
            double profMult = canUseFocus
                    ? EcoPricing.computeProfessionFocusMultiplier(profLv, EcoConfig.maxProfessionPriceBonus(), scarcity)
                    : scarcity;

            long baseUnit = Math.max(ctx.baseUnitPrice(), qr.intrinsicBaseFloor());
            if (baseUnit <= 0L) {
                return ShippingModifierResult.builder()
                        .useSpecialtyChannel(!profId.isEmpty())
                        .categoryTag(profId)
                        .badge(qr.badge())
                        .build();
            }
            long dynUnit = EcoPricing.computeBuyoutUnitAtStock(
                    data, stack, baseUnit, qr.multiplier(), profMult, ctx.baseRuleDailyMax(), passOffset);
            if (dynUnit <= 0L) {
                return ShippingModifierResult.reject("msg.module_shop_eco.warehouse_full",
                        "Official warehouse is full for this item",
                        "i18n:badge.module_shop_eco.warehouse_full");
            }

            return ShippingModifierResult.builder()
                    .fixedUnitPrice(dynUnit)
                    .minBasePriceFloor(qr.intrinsicBaseFloor())
                    .maxAllowedCount(warehouseLeft == Integer.MAX_VALUE ? -1 : warehouseLeft)
                    .useSpecialtyChannel(!profId.isEmpty())
                    .categoryTag(profId)
                    .badge(qr.badge())
                    .bonusApplied(canUseFocus)
                    .build();
        }

        @Override
        public void onUnitAccepted(ShippingQuoteContext ctx, long finalUnitPrice, ShippingModifierResult applied) {
            ShippingPassState pass = ACTIVE_SHIPPING_PASS.get();
            String bKey = EcoPricing.bucketKey(ctx.stack());
            if (pass != null && !bKey.isEmpty()) {
                pass.virtualStockOffsets.merge(bKey, 1, Integer::sum);
            }
            if (!applied.bonusApplied() || applied.categoryTag().isEmpty()) {
                return;
            }
            EcoSavedData data = dataSupplier.get();
            if (data == null || ctx.playerId() == null) {
                return;
            }
            PlayerProfessionProfile career = data.career(ctx.playerId());
            int profLv = career.getLevel(applied.categoryTag());
            double focusCost = EcoPricing.computeFocusCostPerItem(profLv, EcoConfig.baseFocusCostPerItem());
            if (pass != null) {
                pass.availableFocus = Math.max(0.0D, pass.availableFocus - focusCost);
            }
            if (!ctx.preview()) {
                career.focusPoints = Math.max(0.0D, career.focusPoints - focusCost);
                data.setDirty();
            }
        }

        @Override
        public void endShippingPass(@Nullable UUID playerId, long gameDay, boolean preview) {
            ACTIVE_SHIPPING_PASS.remove();
        }
    }

    // =========================================================================
    // 4. 事件联动（出货箱结算后入库/营收核验 + 外部附属 Sink/Refund 资金回流）
    // =========================================================================

    private static void onShippingSettled(ShippingSettledEvent event) {
        EcoSavedData data = currentData();
        if (data == null) {
            return;
        }
        PlayerProfessionProfile career = event.playerId() == null ? null : data.career(event.playerId());
        double toMallRatio = EcoConfig.shippingToMallRatio();

        for (ShippingSettledEvent.SettledLine line : event.lines()) {
            if (line.count() > 0 && !line.stack().isEmpty()) {
                injectSoldItemIntoMarket(data, line.stack(), line.count(), 0, toMallRatio);
            }
            if (career != null && !line.professionId().isEmpty() && line.lineTotal() > 0L) {
                career.recordVerifiedRevenue(event.gameDay(), line.professionId(), line.lineTotal());
            }
        }
        data.setDirty();
        EconomyExtensions.notifyQuotesChanged();
        syncIfOnline(event.playerId());
    }

    private static void onBalanceChanged(BalanceChangedEvent event) {
        if (!EcoPricing.isEcoActive() || event.delta() == 0L) {
            return;
        }
        EcoSavedData data = currentData();
        if (data == null) {
            return;
        }
        String reason = event.reason();
        long quotaDay = EcoConfig.currentQuotaDay();
        if (event.delta() < 0L && matchesReasonPrefix(reason, EcoConfig.treasurySinkReasonPrefixes())) {
            long spent = event.delta() == Long.MIN_VALUE ? Long.MAX_VALUE : -event.delta();
            data.treasury.inflow(spent, quotaDay);
            data.setDirty();
            EconomyExtensions.notifyQuotesChanged();
        } else if (event.delta() > 0L && matchesReasonPrefix(reason, EcoConfig.treasuryRefundReasonPrefixes())) {
            data.treasury.refundOutflow(event.delta(), quotaDay);
            data.setDirty();
            EconomyExtensions.notifyQuotesChanged();
        }
    }

    private static void syncIfOnline(@Nullable UUID playerId) {
        if (playerId == null) {
            return;
        }
        MinecraftServer server = ModuleShopApi.server();
        if (server == null) {
            return;
        }
        ServerPlayer sp = server.getPlayerList().getPlayer(playerId);
        if (sp != null) {
            EcoNetwork.syncPlayer(sp);
        }
    }
}
