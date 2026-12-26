package cn.autoforged.module_shop_eco.eco;

import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop.api.catalog.CatalogEntryView;
import cn.autoforged.module_shop.api.catalog.ShopScope;
import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.data.BlackMarketBucket;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.SupplyMode;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 阿尔比恩式官方做市商与黑市无套利定价引擎。
 *
 * <p>纯数学核与业务包装分层设计：所有核心公式均可脱离 MC 注册表直接执行 JUnit 5 高频防套利单测。
 */
public final class EcoPricing {
    private EcoPricing() {
    }

    // =========================================================================
    // 纯数学核（零外部静态状态依赖，供业务与 JUnit 单测共用）
    // =========================================================================

    /**
     * 购物城单件售价乘数 M_ask(r)：
     * 当 r = 1.0（目标平衡库存）时严格等于 1.00；r = 0（断货边缘）时升至 askCeiling；r 越大越趋近 askFloor。
     */
    public static double computeAskMultiplier(int virtualStock, int targetStock, double askFloor, double askCeiling) {
        if (targetStock <= 0) {
            return 1.0D;
        }
        double floor = Math.max(0.05D, Math.min(0.99D, askFloor));
        double ceil = Math.max(1.01D, askCeiling);
        double r = Math.max(0.0D, (double) Math.max(0, virtualStock) / (double) targetStock);
        double kAsk = (ceil - 1.0D) / Math.max(0.05D, 1.0D - floor);
        return floor + (ceil - floor) / (1.0D + kAsk * r);
    }

    public static long computeAskUnitPure(long anchorPrice, int virtualStock, int targetStock,
                                          double askFloor, double askCeiling) {
        long anchor = Math.max(1L, anchorPrice);
        if (targetStock <= 0) {
            return anchor;
        }
        double mult = computeAskMultiplier(virtualStock, targetStock, askFloor, askCeiling);
        return Math.max(1L, Math.round(anchor * mult));
    }

    /**
     * 批量购买逐件积分计价：保证「一次买 N 个」与「分 N 次每次买 1 个」总花费 100% 相等，彻底消灭拆单漏洞。
     */
    public static long quoteBatchAskPure(long anchorPrice, int currentStock, int targetStock, int count,
                                         double askFloor, double askCeiling) {
        if (count <= 0) {
            return 0L;
        }
        long sum = 0L;
        int cur = Math.max(0, currentStock);
        for (int i = 0; i < count; i++) {
            int stepStock = Math.max(0, cur - i);
            long unit = computeAskUnitPure(anchorPrice, stepStock, targetStock, askFloor, askCeiling);
            long room = Long.MAX_VALUE - sum;
            sum += Math.min(unit, room);
        }
        return sum;
    }

    /**
     * 黑市/官方收购库存乘数 M_bid(r)：
     * - 当库存达到 targetStock * fullRatio 时返回 0.0（满仓直接停收！专治全自动刷物机倾销）；
     * - 当 r = 0 时为 bidCeiling * (1 + scarcityBonus)（缺货悬赏）；
     * - 当 r = 1.0 且无缺货累积时严格等于 1.00。
     */
    public static double computeBidInventoryMultiplier(int effectiveStock, int targetStock,
                                                       double bidFloor, double bidCeiling,
                                                       double fullRatio, double scarcityBonus) {
        if (targetStock <= 0) {
            return 1.0D + Math.max(0.0D, scarcityBonus);
        }
        int maxCap = Math.max(1, (int) Math.round(targetStock * Math.max(1.0D, fullRatio)));
        if (effectiveStock >= maxCap) {
            return 0.0D;
        }
        double floor = Math.max(0.05D, Math.min(0.99D, bidFloor));
        double ceil = Math.max(1.00D, bidCeiling);
        double r = Math.max(0.0D, (double) Math.max(0, effectiveStock) / (double) targetStock);
        double kBid = (ceil - 1.0D) / Math.max(0.05D, 1.0D - floor);
        double baseMult = floor + (ceil - floor) / (1.0D + kBid * r);
        double scarcityFactor = r < 0.5D ? (1.0D + Math.max(0.0D, scarcityBonus) * (1.0D - r * 2.0D)) : 1.0D;
        return baseMult * scarcityFactor;
    }

    /** 单件物品消耗的专注点（阿尔比恩专精省点曲线）：Lv.1 耗 baseCost，满级约省 75% 专注。 */
    public static double computeFocusCostPerItem(int level, double baseCost) {
        return computeFocusCostPerItem(level, baseCost, ProfessionConfig.getIfLoaded());
    }

    public static double computeFocusCostPerItem(int level, double baseCost, ProfessionConfig cfg) {
        int maxLv = cfg != null ? cfg.resolvedMaxLevel() : 100;
        int lv = Math.max(1, Math.min(maxLv, level));
        double progress = (lv - 1) / (double) Math.max(1, maxLv - 1);
        return Math.max(0.5D, baseCost) / (1.0D + 2.97D * progress);
    }

    /** 开启专注精销时的职业加成倍率（优先读每级配置，再乘冷门紧缺倍率）。 */
    public static double computeProfessionFocusMultiplier(int level, double maxBonus, double scarcityMult) {
        return computeProfessionFocusMultiplier(level, maxBonus, scarcityMult, ProfessionConfig.getIfLoaded());
    }

    public static double computeProfessionFocusMultiplier(int level, double maxBonus, double scarcityMult,
                                                          ProfessionConfig cfg) {
        double bonus;
        if (cfg != null) {
            bonus = cfg.bonusRatioForLevel(level, maxBonus);
        } else {
            int lv = Math.max(1, Math.min(100, level));
            double top = Math.max(0.0D, maxBonus);
            double minStarter = Math.min(0.05D, top);
            bonus = minStarter + (top - minStarter) * ((lv - 1) / 99.0D);
        }
        return (1.0D + Math.max(0.0D, bonus)) * Math.max(1.0D, scarcityMult);
    }

    /**
     * 将官店打包售价折算为单件等价官方卖价（向下取整，且对于均价 &lt;= 1 星币的打包商品返回 1L，
     * 从而在 {@link #clampBidAgainstAsk} 中直接钳位为 0L 禁止买整组拆卖套利）。
     */
    public static long normalizeBundleAskToSingleItem(long bundleAskPrice, int bundleCount) {
        if (bundleAskPrice <= 0L) {
            return -1L;
        }
        int bc = Math.max(1, bundleCount);
        long perItem = bundleAskPrice / bc;
        return Math.max(1L, perItem);
    }

    /**
     * 防套利硬钳位：无论叠加多少加成，单件收购实付价绝不超过官方同款在售价格的 maxBidToAskRatio（且严格低于官方卖价）。
     */
    public static long clampBidAgainstAsk(long rawBid, long officialAskPrice, double maxBidToAskRatio) {
        if (rawBid <= 0L) {
            return 0L;
        }
        if (officialAskPrice <= 0L) {
            return rawBid;
        }
        if (officialAskPrice <= 1L) {
            return 0L;
        }
        double ratio = Math.max(0.05D, Math.min(0.98D, maxBidToAskRatio));
        long cap = Math.max(1L, (long) Math.floor(officialAskPrice * ratio));
        cap = Math.min(cap, officialAskPrice - 1L);
        return Math.min(rawBid, cap);
    }

    // =========================================================================
    // 游戏内业务包装（基于公共 API 1.9.0 ShopCatalogApi + EcoSavedData）
    // =========================================================================

    public static boolean isEcoActive() {
        return EcoConfig.isEcoEnabled();
    }

    /** 生成黑市仓库桶键名（按注册表物品 ID）。 */
    public static String bucketKey(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id == null ? "" : id.toString();
    }

    /** 获取或创建某物品对应的黑市库存桶。 */
    public static BlackMarketBucket getOrCreateBucket(EcoSavedData data, ItemStack stack, int ruleDailyMax) {
        String key = bucketKey(stack);
        int defaultCap = EcoConfig.blackMarketDefaultCap();
        int targetCap = ruleDailyMax > 0 ? Math.max(32, ruleDailyMax * 4) : defaultCap;
        if (data == null || key.isEmpty()) {
            return new BlackMarketBucket(0, targetCap);
        }
        return data.blackMarket.computeIfAbsent(key, k -> new BlackMarketBucket(0, targetCap));
    }

    /** 计算购物城某商品的实时单件/单份售价（非 PLAYER_POOL / 无限 / 个人限购 / 永久限购原样返回基准价）。 */
    public static long quoteMallUnitAsk(EcoSavedData data, String entryId, long baseUnitPrice,
                                        int currentStock, int maxStock, boolean unlimited, boolean personalStock) {
        long base = Math.max(0L, baseUnitPrice);
        if (base <= 0L || !isEcoActive() || unlimited || personalStock || maxStock <= 0) {
            return base;
        }
        SupplyMode mode = data != null ? data.supplyModeFor(entryId, unlimited, personalStock) : SupplyMode.STATIC;
        if (mode != SupplyMode.PLAYER_POOL) {
            return base;
        }
        return computeAskUnitPure(base, Math.max(0, currentStock), maxStock,
                EcoConfig.askFloor(), EcoConfig.askCeiling());
    }

    /** 计算购物城批量购买逐份积分总价。 */
    public static long quoteMallBatchAsk(EcoSavedData data, String entryId, long baseUnitPrice,
                                         int currentStock, int maxStock, int quantity,
                                         boolean unlimited, boolean personalStock) {
        if (quantity <= 0 || baseUnitPrice <= 0L) {
            return 0L;
        }
        if (!isEcoActive() || unlimited || personalStock || maxStock <= 0) {
            long room = Long.MAX_VALUE / quantity;
            return baseUnitPrice > room ? Long.MAX_VALUE : baseUnitPrice * quantity;
        }
        SupplyMode mode = data != null ? data.supplyModeFor(entryId, unlimited, personalStock) : SupplyMode.STATIC;
        if (mode != SupplyMode.PLAYER_POOL) {
            long room = Long.MAX_VALUE / quantity;
            return baseUnitPrice > room ? Long.MAX_VALUE : baseUnitPrice * quantity;
        }
        return quoteBatchAskPure(baseUnitPrice, Math.max(0, currentStock), maxStock, quantity,
                EcoConfig.askFloor(), EcoConfig.askCeiling());
    }

    /** 计算单个购物城目录条目折算为单件物品后的实时星币卖价（正确使用 maxStock 并在 bundleCount>1 时按每份件数归一化）。 */
    public static long effectiveSingleItemAsk(EcoSavedData data, CatalogEntryView entry, int virtualItemOffset) {
        if (entry == null || entry.price() <= 0L) {
            return -1L;
        }
        int bc = Math.max(1, entry.bundleCount());
        long bundleAsk;
        boolean playerPool = !entry.unlimited()
                && !entry.permanentLimit()
                && entry.maxStock() > 0
                && data != null
                && data.supplyModeFor(entry.entryId(), entry.unlimited(), false) == SupplyMode.PLAYER_POOL;
        if (playerPool) {
            int curBundles = Math.max(0, entry.stock());
            int offsetBundles = Math.max(0, virtualItemOffset) / bc;
            bundleAsk = computeAskUnitPure(
                    entry.price(),
                    curBundles + offsetBundles + 1,
                    entry.maxStock(),
                    EcoConfig.askFloor(),
                    EcoConfig.askCeiling()
            );
        } else {
            bundleAsk = entry.price();
        }
        return normalizeBundleAskToSingleItem(bundleAsk, bc);
    }

    /**
     * 查找官方商店（购物城 + 每日商店池）中同物品 ID 的最低单件等价星币卖价（显式目录参数版本，供业务与 JUnit 共用）。
     */
    public static long findCheapestOfficialAskPure(@Nullable EcoSavedData data,
                                                   List<CatalogEntryView> mallCatalog,
                                                   List<CatalogEntryView> dailyCatalog,
                                                   ItemStack stack,
                                                   int virtualStockOffset) {
        if (stack == null || stack.isEmpty()) {
            return -1L;
        }
        long cheapest = Long.MAX_VALUE;
        if (mallCatalog != null) {
            for (CatalogEntryView entry : mallCatalog) {
                if (entry == null || entry.stack().isEmpty() || entry.stack().getItem() != stack.getItem()
                        || entry.price() <= 0L) {
                    continue;
                }
                long singleAsk = effectiveSingleItemAsk(data, entry, virtualStockOffset);
                if (singleAsk > 0L) {
                    cheapest = Math.min(cheapest, singleAsk);
                }
            }
        }
        if (dailyCatalog != null) {
            for (CatalogEntryView entry : dailyCatalog) {
                if (entry == null || entry.stack().isEmpty() || entry.stack().getItem() != stack.getItem()
                        || entry.price() <= 0L) {
                    continue;
                }
                long singleAsk = normalizeBundleAskToSingleItem(entry.price(), entry.bundleCount());
                if (singleAsk > 0L) {
                    cheapest = Math.min(cheapest, singleAsk);
                }
            }
        }
        return cheapest == Long.MAX_VALUE ? -1L : cheapest;
    }

    /** 通过公共目录 API（{@link ModuleShopApi#catalog()}）查找同物品 ID 的最低单件等价星币卖价。 */
    public static long findCheapestOfficialAskForItem(EcoSavedData data, ItemStack stack, int virtualStockOffset) {
        if (stack == null || stack.isEmpty()) {
            return -1L;
        }
        try {
            return findCheapestOfficialAskPure(
                    data,
                    ModuleShopApi.catalog().entries(ShopScope.MALL),
                    ModuleShopApi.catalog().entries(ShopScope.DAILY_SHOP),
                    stack,
                    virtualStockOffset
            );
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    /** 在购物城目录中查找同组件完全一致的最便宜单件等价卖价（防止同物品既有高价单卖又有低价 64 件打包时选错锚点）。 */
    public static long findCheapestExactMallAskPure(@Nullable EcoSavedData data,
                                                    List<CatalogEntryView> mallCatalog,
                                                    ItemStack stack,
                                                    int virtualStockOffset) {
        if (stack == null || stack.isEmpty() || mallCatalog == null) {
            return -1L;
        }
        long cheapest = Long.MAX_VALUE;
        for (CatalogEntryView entry : mallCatalog) {
            if (entry != null && !entry.stack().isEmpty() && entry.price() > 0L
                    && ItemStack.isSameItemSameComponents(entry.stack(), stack)) {
                long singleAsk = effectiveSingleItemAsk(data, entry, virtualStockOffset);
                if (singleAsk > 0L) {
                    cheapest = Math.min(cheapest, singleAsk);
                }
            }
        }
        return cheapest == Long.MAX_VALUE ? -1L : cheapest;
    }

    /**
     * 计算官方单件实时收购价（显式目录参数版本，供业务与防套利单测共用）。
     */
    public static long computeBuyoutUnitWithCatalog(EcoSavedData data,
                                                    List<CatalogEntryView> mallCatalog,
                                                    List<CatalogEntryView> dailyCatalog,
                                                    ItemStack stack, long baseBidPrice,
                                                    double qualityMult, double professionAndFocusMult,
                                                    int ruleDailyMax, int virtualStockOffset) {
        if (baseBidPrice <= 0L || qualityMult <= 0.0D || stack == null || stack.isEmpty()) {
            return 0L;
        }
        if (!isEcoActive() || data == null) {
            return Math.max(1L, Math.round(baseBidPrice * qualityMult * Math.max(1.0D, professionAndFocusMult)));
        }

        double fullRatio = EcoConfig.blackMarketWarehouseFullRatio();
        double bidFloor = EcoConfig.bidFloor();
        double bidCeiling = EcoConfig.bidCeiling();

        BlackMarketBucket bucket = getOrCreateBucket(data, stack, ruleDailyMax);
        int effStock = Math.max(0, bucket.currentStock + virtualStockOffset);
        double invMult = computeBidInventoryMultiplier(effStock, bucket.targetCapacity,
                bidFloor, bidCeiling, fullRatio, bucket.scarcityBonus);
        if (invMult <= 0.0D) {
            return 0L;
        }

        double treasuryMult = data.treasury.healthFactor(
                EcoConfig.treasuryMinFactor(),
                EcoConfig.treasuryMaxFactor()
        );

        double combined = invMult * treasuryMult * qualityMult * Math.max(0.1D, professionAndFocusMult);
        long rawBid = Math.max(1L, Math.round(baseBidPrice * combined));

        double maxRatio = EcoConfig.maxBidToAskRatio();
        long exactAsk = findCheapestExactMallAskPure(data, mallCatalog, stack, virtualStockOffset);
        if (exactAsk > 0L) {
            rawBid = clampBidAgainstAsk(rawBid, exactAsk, maxRatio);
        } else {
            long baseOfficialAsk = findCheapestOfficialAskPure(data, mallCatalog, dailyCatalog, stack, virtualStockOffset);
            if (baseOfficialAsk > 0L) {
                long adjustedOfficialAsk = qualityMult > 1.001D
                        ? Math.max(baseOfficialAsk, Math.round(baseOfficialAsk * qualityMult))
                        : baseOfficialAsk;
                rawBid = clampBidAgainstAsk(rawBid, adjustedOfficialAsk, maxRatio);
            }
        }
        return rawBid;
    }

    /**
     * 计算官方单件实时收购价（综合：基础价、黑市库存与满仓停收、总钱箱健康度、品质溢价、职业专注加成、0.82 防套利锁）。
     */
    public static long computeBuyoutUnitAtStock(EcoSavedData data, ItemStack stack, long baseBidPrice,
                                                double qualityMult, double professionAndFocusMult,
                                                int ruleDailyMax, int virtualStockOffset) {
        List<CatalogEntryView> mall = List.of();
        List<CatalogEntryView> daily = List.of();
        try {
            mall = ModuleShopApi.catalog().entries(ShopScope.MALL);
            daily = ModuleShopApi.catalog().entries(ShopScope.DAILY_SHOP);
        } catch (Throwable ignored) {
        }
        return computeBuyoutUnitWithCatalog(data, mall, daily, stack, baseBidPrice,
                qualityMult, professionAndFocusMult, ruleDailyMax, virtualStockOffset);
    }

    /** 查询某物资在官方黑市仓库桶中的剩余可收容量（非 Eco 模式返回 Integer.MAX_VALUE）。 */
    public static int remainingWarehouseCapacity(EcoSavedData data, ItemStack stack, int ruleDailyMax) {
        if (!isEcoActive() || data == null || stack == null || stack.isEmpty()) {
            return Integer.MAX_VALUE;
        }
        BlackMarketBucket bucket = getOrCreateBucket(data, stack, ruleDailyMax);
        return bucket.remainingCapacity(EcoConfig.blackMarketWarehouseFullRatio());
    }

    /** 每日收购实时结算二次钳位（显式目录参数版本）：防止早间锁价在日内官店降价或面对打包商品时反超 82% 防套利上限。 */
    public static long clampLiveBuybackUnitWithCatalog(EcoSavedData data,
                                                       List<CatalogEntryView> mallCatalog,
                                                       List<CatalogEntryView> dailyCatalog,
                                                       ItemStack stack, long lockedUnitPrice, int virtualStockOffset) {
        if (lockedUnitPrice <= 0L || stack == null || stack.isEmpty()) {
            return 0L;
        }
        if (!isEcoActive() || data == null) {
            return lockedUnitPrice;
        }
        QualityEvaluator.QualityResult qr = QualityEvaluator.evaluate(stack);
        if (qr.rejected()) {
            return 0L;
        }
        double maxRatio = EcoConfig.maxBidToAskRatio();
        long exactAsk = findCheapestExactMallAskPure(data, mallCatalog, stack, virtualStockOffset);
        if (exactAsk > 0L) {
            return clampBidAgainstAsk(lockedUnitPrice, exactAsk, maxRatio);
        }
        long baseOfficialAsk = findCheapestOfficialAskPure(data, mallCatalog, dailyCatalog, stack, virtualStockOffset);
        if (baseOfficialAsk > 0L) {
            double qMult = qr.multiplier();
            long adjustedOfficialAsk = qMult > 1.001D
                    ? Math.max(baseOfficialAsk, Math.round(baseOfficialAsk * qMult))
                    : baseOfficialAsk;
            return clampBidAgainstAsk(lockedUnitPrice, adjustedOfficialAsk, maxRatio);
        }
        return lockedUnitPrice;
    }

    /** 每日收购实时结算二次钳位。 */
    public static long clampLiveBuybackUnit(EcoSavedData data, ItemStack stack,
                                            long lockedUnitPrice, int virtualStockOffset) {
        List<CatalogEntryView> mall = List.of();
        List<CatalogEntryView> daily = List.of();
        try {
            mall = ModuleShopApi.catalog().entries(ShopScope.MALL);
            daily = ModuleShopApi.catalog().entries(ShopScope.DAILY_SHOP);
        } catch (Throwable ignored) {
        }
        return clampLiveBuybackUnitWithCatalog(data, mall, daily, stack, lockedUnitPrice, virtualStockOffset);
    }
}
