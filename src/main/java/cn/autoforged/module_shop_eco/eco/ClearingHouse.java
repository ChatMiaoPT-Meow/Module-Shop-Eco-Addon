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
        long gameDay = server.overworld().getDayTime() / 24000L;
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

        Set<String> mallPoolKeys = new HashSet<>();
        try {
            for (CatalogEntryView entry : ModuleShopApi.catalog().entries(ShopScope.MALL)) {
                if (entry.unlimited() || entry.stock() <= 0 || entry.stack().isEmpty()) {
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
                BlackMarketBucket bucket = data.blackMarket.computeIfAbsent(key,
                        k -> new BlackMarketBucket(entry.stock(), entry.stock()));
                bucket.targetCapacity = Math.max(1, entry.stock());
                if (bucket.currentStock > bucket.targetCapacity) {
                    int excess = bucket.currentStock - bucket.targetCapacity;
                    int digest = Math.max(1, (int) Math.round(excess * decay));
                    int nextStock = Math.max(bucket.targetCapacity, bucket.currentStock - digest);
                    int actualDelta = nextStock - bucket.currentStock;
                    bucket.currentStock = nextStock;
                    if (actualDelta < 0) {
                        EconomyExtensions.adjustMallStock(entry.entryId(), actualDelta, 0,
                                bucket.maxWarehouseStock(EcoConfig.blackMarketWarehouseFullRatio()));
                    }
                }
                if (bucket.lastSettleDay != gameDay) {
                    bucket.lastSettleDay = gameDay;
                    if (bucket.currentStock <= 0 && step > 0.0D && maxScarcity > 0.0D) {
                        bucket.scarcityBonus = Math.min(maxScarcity, bucket.scarcityBonus + step);
                    } else if (bucket.currentStock >= bucket.targetCapacity / 2) {
                        bucket.scarcityBonus = 0.0D;
                    }
                }
            }
        } catch (Throwable ignored) {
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
        bucket.addStock(intoStock, fullRatio);

        // 若购物城存在精确同款 PLAYER_POOL 货架，同步注入货架库存（受满仓上限夹紧）
        try {
            for (CatalogEntryView entry : ModuleShopApi.catalog().entries(ShopScope.MALL)) {
                if (entry.unlimited() || entry.stock() <= 0 || entry.stack().isEmpty()) {
                    continue;
                }
                if (data.supplyModeFor(entry.entryId(), entry.unlimited(), false) != SupplyMode.PLAYER_POOL) {
                    continue;
                }
                if (ItemStack.isSameItemSameComponents(entry.stack(), soldStack)) {
                    int maxCap = Math.max(entry.stock(), (int) Math.round(entry.stock() * Math.max(1.0D, fullRatio)));
                    int updated = EconomyExtensions.adjustMallStock(entry.entryId(), intoStock, 0, maxCap);
                    if (updated >= 0) {
                        bucket.currentStock = updated;
                        bucket.targetCapacity = Math.max(1, entry.stock());
                        if (updated >= entry.stock() / 2) {
                            bucket.scarcityBonus = 0.0D;
                        }
                    }
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        data.setDirty();
        return intoStock;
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
        return server == null ? 0L : server.overworld().getDayTime() / 24000L;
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
            String hint = String.format(Locale.ROOT, "Eco 做市库存 %d/%d", curStock, targetStock);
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
                        "废品/烧糊料理已被官方拒收", qr.badge());
            }
            int ruleCap = ctx.ruleDailyMax() > 0 ? ctx.ruleDailyMax() : Math.max(0, ctx.maxStock());
            int warehouseLeft = EcoPricing.remainingWarehouseCapacity(data, stack, ruleCap);
            if (warehouseLeft <= 0) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "官方仓库该物资已满仓停收", "满仓停收");
            }
            PlayerProfessionProfile career = ctx.playerId() == null ? null : data.career(ctx.playerId());
            long gameDay = currentGameDay();
            double profMult = ProfessionManager.previewProfessionMultiplier(data, career, gameDay, stack);
            long base = Math.max(ctx.currentUnitPrice(), qr.intrinsicBaseFloor());
            long dynUnit = EcoPricing.computeBuyoutUnitAtStock(
                    data, stack, base, qr.multiplier(), profMult, ruleCap, ctx.virtualStockOffset());
            if (dynUnit <= 0L) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "官方仓库该物资已满仓停收", "满仓停收");
            }
            // 二次实时钳位保证任何日内官店降价都不会产生套利空间
            dynUnit = EcoPricing.clampLiveBuybackUnit(data, stack, dynUnit, ctx.virtualStockOffset());
            if (dynUnit <= 0L) {
                return PriceQuoteResult.reject("msg.module_shop_eco.arbitrage_blocked",
                        "防套利保护：该商品当前暂不开放回收", "停收");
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
                        "废品/烧糊料理已被官方拒收", qr.badge());
            }
            int warehouseLeft = EcoPricing.remainingWarehouseCapacity(data, stack, ctx.ruleDailyMax());
            if (warehouseLeft <= 0) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "官方仓库该物资已满仓停收", "满仓停收");
            }
            PlayerProfessionProfile career = ctx.playerId() == null ? null : data.career(ctx.playerId());
            double profMult = ProfessionManager.previewProfessionMultiplier(data, career, currentGameDay(), stack);
            long base = Math.max(ctx.currentUnitPrice(), qr.intrinsicBaseFloor());
            long dynUnit = EcoPricing.computeBuyoutUnitAtStock(
                    data, stack, base, qr.multiplier(), profMult, ctx.ruleDailyMax(), ctx.virtualStockOffset());
            if (dynUnit <= 0L) {
                return PriceQuoteResult.reject("msg.module_shop_eco.warehouse_full",
                        "官方仓库该物资已满仓停收", "满仓停收");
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

            // 1) 外币逆向取款阀门
            if (ctx.kind() == ClearingKind.EXCHANGE_WITHDRAW && !EcoConfig.exchangeAllowWithdraw()) {
                return ClearingDecision.deny("msg.module_shop_eco.exchange_one_way_only",
                        "当前仅支持外币单向兑入星币，不可反向取款");
            }

            // 2) 外币单向结汇三重限额（个人日上限 + 全服日上限 + 国库 12% 占比 + 保底安全线）
            if (ctx.kind() == ClearingKind.EXCHANGE_DEPOSIT && ctx.direction() == ClearingDirection.OUTFLOW) {
                long budget = availableOutflowBudget(ClearingKind.EXCHANGE_DEPOSIT, ctx.playerId(), day);
                if (budget <= 0L) {
                    if (ctx.playerId() != null) {
                        PlayerProfessionProfile career = data.career(ctx.playerId());
                        long personalCap = computePersonalExchangeCap(career);
                        if (personalCap != Long.MAX_VALUE && career.exchangeUsedOn(day) >= personalCap) {
                            return ClearingDecision.deny("msg.module_shop_eco.exchange_daily_cap_reached",
                                    "今日个人外币兑换额度已用完（提升任意职业等级可提高额度）");
                        }
                    }
                    return ClearingDecision.deny("msg.module_shop_eco.treasury_capped",
                            "官方总钱箱已触及安全保底线或今日外币结汇池已耗尽");
                }
                if (ctx.grossStarAmount() > budget) {
                    return ClearingDecision.capStarAmount(budget);
                }
                return ClearingDecision.allow();
            }

            // 3) 系统星币支出通道（每日收购 / 全额奖励 / 出货箱 / 系统支出）受国库保底安全线保护
            if (ctx.direction() == ClearingDirection.OUTFLOW) {
                long spendable = data.treasury.spendableAboveFloor(EcoConfig.treasuryMinFloor());
                if (spendable <= 0L) {
                    return ClearingDecision.deny("msg.module_shop_eco.treasury_capped",
                            "官方总钱箱已触及安全保底线，剩余物品已原样保留");
                }
                int maxItems = -1;
                if (ctx.kind() == ClearingKind.DAILY_BUYBACK_SELL && !ctx.item().isEmpty()) {
                    if (QualityEvaluator.isRejectedWaste(ctx.item())) {
                        return ClearingDecision.deny("msg.module_shop_eco.waste_rejected",
                                "废品或烧糊料理已被官方拒收");
                    }
                    int warehouseLeft = EcoPricing.remainingWarehouseCapacity(data, ctx.item(), 0);
                    if (warehouseLeft <= 0) {
                        return ClearingDecision.deny("msg.module_shop_eco.warehouse_full",
                                "官方仓库该物资已满仓停收");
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

            // 购物城售出 -> 扣减对应黑市库存桶计数，保持供需联动
            if (ctx.kind() == ClearingKind.MALL_BUY && actualItemCount > 0 && !ctx.item().isEmpty()) {
                BlackMarketBucket bucket = data.blackMarket.get(EcoPricing.bucketKey(ctx.item()));
                if (bucket != null) {
                    bucket.consumeStock(actualItemCount);
                    changed = true;
                }
            }

            // 每日收购成交 -> 按 buybackToMallRatio (默认 30%) 回流市场/黑市，其余 70% 销毁泄洪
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
                // 阿尔比恩式 10% 应急底仓：绝不凭空补满抢玩家实业市场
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
                        "出货箱内含有烧糊或制作失败的料理，官方拒收，已原样保留", qr.badge());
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
                        "官方仓库该物资已满仓停收，剩余物品已原样保留", "满仓停收");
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
                        "官方仓库该物资已满仓停收，剩余物品已原样保留", "满仓停收");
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
