package cn.autoforged.module_shop_eco;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import net.minecraftforge.common.ForgeConfigSpec;
import org.apache.commons.lang3.tuple.Pair;

/**
 * Module-Shop: Eco 独立附属配置文件（{@code config/module_shop_eco-common.toml}）。
 *
 * <p>完整保留原 Eco 2.8.1 全部经济参数默认值，确保从独立分叉版平滑过渡后体验一致。
 */
public final class EcoConfig {
    public static final ForgeConfigSpec SPEC;
    public static final EcoConfig INSTANCE;

    static {
        Pair<EcoConfig, ForgeConfigSpec> pair = new ForgeConfigSpec.Builder().configure(EcoConfig::new);
        INSTANCE = pair.getLeft();
        SPEC = pair.getRight();
    }

    // ---- [eco] 闭环国库与做市引擎 ----
    public final ForgeConfigSpec.BooleanValue ecoEnabled;
    public final ForgeConfigSpec.LongValue treasuryInitialReserve;
    public final ForgeConfigSpec.LongValue treasuryTargetReserve;
    public final ForgeConfigSpec.LongValue treasuryMinFloor;
    public final ForgeConfigSpec.DoubleValue treasuryMinFactor;
    public final ForgeConfigSpec.DoubleValue treasuryMaxFactor;
    public final ForgeConfigSpec.DoubleValue askFloor;
    public final ForgeConfigSpec.DoubleValue askCeiling;
    public final ForgeConfigSpec.DoubleValue bidFloor;
    public final ForgeConfigSpec.DoubleValue bidCeiling;
    public final ForgeConfigSpec.DoubleValue maxBidToAskRatio;
    public final ForgeConfigSpec.DoubleValue shippingToMallRatio;
    public final ForgeConfigSpec.DoubleValue buybackToMallRatio;
    public final ForgeConfigSpec.BooleanValue dynamicMallPricingForLimitedItems;
    public final ForgeConfigSpec.IntValue blackMarketDefaultCap;
    public final ForgeConfigSpec.DoubleValue blackMarketWarehouseFullRatio;
    public final ForgeConfigSpec.DoubleValue blackMarketDailyDecayRatio;
    public final ForgeConfigSpec.DoubleValue blackMarketScarcityDailyStep;
    public final ForgeConfigSpec.DoubleValue blackMarketScarcityMaxBonus;
    public final ForgeConfigSpec.ConfigValue<List<? extends String>> treasurySinkReasonPrefixes;
    public final ForgeConfigSpec.ConfigValue<List<? extends String>> treasuryRefundReasonPrefixes;
    public final ForgeConfigSpec.ConfigValue<String> quotaTimeZone;

    // ---- [eco_exchange] 外币单向结汇阀门 ----
    public final ForgeConfigSpec.BooleanValue exchangeAllowWithdraw;
    public final ForgeConfigSpec.LongValue playerDailyExchangeCap;
    public final ForgeConfigSpec.LongValue globalDailyFxCap;
    public final ForgeConfigSpec.DoubleValue treasuryDailyFxShare;

    // ---- [eco_professions] 职业专精与专注点 ----
    public final ForgeConfigSpec.BooleanValue professionsEnabled;
    public final ForgeConfigSpec.IntValue dailyFocusRestore;
    public final ForgeConfigSpec.IntValue maxFocusCap;
    public final ForgeConfigSpec.DoubleValue baseFocusCostPerItem;
    public final ForgeConfigSpec.DoubleValue maxProfessionPriceBonus;
    public final ForgeConfigSpec.DoubleValue scarcityBonusMax;
    public final ForgeConfigSpec.BooleanValue qualityBonusEnabled;
    public final ForgeConfigSpec.IntValue combatGrinderKillThreshold;

    private EcoConfig(ForgeConfigSpec.Builder builder) {
        builder.push("eco");
        ecoEnabled = builder.comment("是否启用阿尔比恩式官方做市商与闭环总钱箱机制")
                .define("enabled", true);
        treasuryInitialReserve = builder.comment("新世界官方总钱箱初始启动储备星币")
                .defineInRange("treasuryInitialReserve", 500_000L, 0L, Long.MAX_VALUE);
        treasuryTargetReserve = builder.comment("官方总钱箱健康水位 1.00x 对应的目标储备星币")
                .defineInRange("treasuryTargetReserve", 500_000L, 1L, Long.MAX_VALUE);
        treasuryMinFloor = builder.comment("官方总钱箱最低保底安全线（低于此值暂停收购与外币兑汇出账，绝不吞物品）")
                .defineInRange("treasuryMinFloor", 20_000L, 0L, Long.MAX_VALUE);
        treasuryMinFactor = builder.comment("总钱箱见底时对收购价的最低阻尼倍率")
                .defineInRange("treasuryMinFactor", 0.50D, 0.10D, 1.00D);
        treasuryMaxFactor = builder.comment("总钱箱充裕时对收购价的最高上浮倍率")
                .defineInRange("treasuryMaxFactor", 1.10D, 1.00D, 2.00D);
        askFloor = builder.comment("购物城做市商品库存充裕时的售价下限倍率（相对基准价）")
                .defineInRange("askFloor", 0.75D, 0.10D, 0.99D);
        askCeiling = builder.comment("购物城做市商品断货边缘时的售价上限倍率（相对基准价）")
                .defineInRange("askCeiling", 1.85D, 1.05D, 5.00D);
        bidFloor = builder.comment("官方收购在接近满仓前的最低收购倍率（满仓后直接停收）")
                .defineInRange("bidFloor", 0.35D, 0.05D, 0.99D);
        bidCeiling = builder.comment("官方收购在零库存断货时的基础悬赏倍率")
                .defineInRange("bidCeiling", 1.35D, 1.00D, 3.00D);
        maxBidToAskRatio = builder.comment("防倒买倒卖硬锁红线：单件最高收购到手价永远不超过同商品官店售价的该比例（默认 0.82）")
                .defineInRange("maxBidToAskRatio", 0.82D, 0.10D, 0.98D);
        shippingToMallRatio = builder.comment("出货箱成交物品计入官方做市/黑市库存的比例（默认 1.0 = 100% 实业供货）")
                .defineInRange("shippingToMallRatio", 1.00D, 0.00D, 1.00D);
        buybackToMallRatio = builder.comment("每日收购成交物品计入官方做市/黑市库存的比例（默认 0.30，其余 70% 销毁泄洪）")
                .defineInRange("buybackToMallRatio", 0.30D, 0.00D, 1.00D);
        dynamicMallPricingForLimitedItems = builder.comment("购物城限量商品未单独配置模式时，是否默认启用 PLAYER_POOL 动态做市定价")
                .define("dynamicMallPricingForLimitedItems", true);
        blackMarketDefaultCap = builder.comment("未在购物城上架的纯收购物品默认目标库存基数（达到 fullRatio 倍时满仓停收）")
                .defineInRange("blackMarketDefaultCap", 256, 8, 1_000_000);
        blackMarketWarehouseFullRatio = builder.comment("官方仓库满仓停收阈值倍数（例如 2.0 表示库存达到目标容量 200% 时直接停收）")
                .defineInRange("blackMarketWarehouseFullRatio", 2.00D, 1.00D, 10.00D);
        blackMarketDailyDecayRatio = builder.comment("官方黑市仓库每日自然消化库存比例（默认每天消耗 20%）")
                .defineInRange("blackMarketDailyDecayRatio", 0.20D, 0.00D, 1.00D);
        blackMarketScarcityDailyStep = builder.comment("某物品全天 0 库存断供时，次日自动增加的缺货求购加价幅度（默认每天 +5%）")
                .defineInRange("blackMarketScarcityDailyStep", 0.05D, 0.00D, 0.50D);
        blackMarketScarcityMaxBonus = builder.comment("长期缺货累积求购加价的最高上限（默认 +40%）")
                .defineInRange("blackMarketScarcityMaxBonus", 0.40D, 0.00D, 2.00D);
        treasurySinkReasonPrefixes = builder.comment("外部附属调用 EconomyApi.take 时视为系统净消耗并自动回流总钱箱的 reason 关键字")
                .defineList("treasurySinkReasonPrefixes",
                        List.of("lottery", "抽卡", "祈愿", "blind_tax", "遗迹盲仓门票", "印花税", "stock_fee", "星途纪行"),
                        o -> o instanceof String);
        treasuryRefundReasonPrefixes = builder.comment("外部附属调用 EconomyApi.add 时需从总钱箱冲正退回的 reason 关键字")
                .defineList("treasuryRefundReasonPrefixes",
                        List.of("退回门票", "blind_refund"),
                        o -> o instanceof String);
        quotaTimeZone = builder.comment("每日专注与总钱箱收支自然日统计时区（留空使用服务器系统默认时区，如 Asia/Shanghai）")
                .define("quotaTimeZone", "");
        builder.pop();

        builder.push("eco_exchange");
        exchangeAllowWithdraw = builder.comment("是否允许用星币逆向取款换回外部模组实体钱币（默认 false = 单向结汇防套利）")
                .define("exchangeAllowWithdraw", false);
        playerDailyExchangeCap = builder.comment("单名玩家每天通过外部实体钱币兑换星币的基础上限（0 = 不限）")
                .defineInRange("playerDailyExchangeCap", 1_200L, 0L, Long.MAX_VALUE);
        globalDailyFxCap = builder.comment("全服每天用于外部实体钱币结汇的星币总额上限（0 = 不限）")
                .defineInRange("globalDailyFxCap", 18_000L, 0L, Long.MAX_VALUE);
        treasuryDailyFxShare = builder.comment("全服每日外币结汇池最多动用当前官方总钱箱余额的比例（默认 0.12 = 12%）")
                .defineInRange("treasuryDailyFxShare", 0.12D, 0.01D, 1.00D);
        builder.pop();

        builder.push("eco_professions");
        professionsEnabled = builder.comment("是否启用内置八大职业与每日专注点系统（详细配置见 config/module_shop_eco/professions.json）")
                .define("professionsEnabled", true);
        dailyFocusRestore = builder.comment("每名玩家每天自动恢复的专注点数量")
                .defineInRange("dailyFocusRestore", 800, 0, 1_000_000);
        maxFocusCap = builder.comment("玩家专注点可累积的上限（默认 2400 = 最多攒 3 天护肝）")
                .defineInRange("maxFocusCap", 2400, 100, 10_000_000);
        baseFocusCostPerItem = builder.comment("Lv.1 新手精销单件本职物品的基础专注点消耗（随职业等级提升最高可省 75% 专注）")
                .defineInRange("baseFocusCostPerItem", 25.0D, 0.5D, 10_000.0D);
        maxProfessionPriceBonus = builder.comment("满级职业开启专注精销时的最高额外加价比例（默认 0.60 = +60%）")
                .defineInRange("maxProfessionPriceBonus", 0.60D, 0.0D, 5.0D);
        scarcityBonusMax = builder.comment("全服冷门紧缺职业自动享有的最高额外悬赏比例（默认 0.20 = +20%，热门职业保底 1.00x）")
                .defineInRange("scarcityBonusMax", 0.20D, 0.0D, 2.0D);
        qualityBonusEnabled = builder.comment("是否启用模组物品原生品质溢价与糊菜/黑暗料理拒收检测")
                .define("qualityBonusEnabled", true);
        combatGrinderKillThreshold = builder.comment("战斗职业防刷怪塔阈值：同一 3x3 区块每分钟击杀超过多少只普通怪后开始经验衰减")
                .defineInRange("combatGrinderKillThreshold", 25, 5, 10_000);
        builder.pop();
    }

    /** 当前自然日（epochDay），供专注点恢复、总钱箱当日统计与外币限额共用。 */
    public static long currentQuotaDay() {
        ZoneId zone = ZoneId.systemDefault();
        try {
            String raw = INSTANCE.quotaTimeZone.get();
            if (raw != null && !raw.isBlank()) {
                zone = ZoneId.of(raw.trim());
            }
        } catch (RuntimeException ignored) {
        }
        return Instant.now().atZone(zone).toLocalDate().toEpochDay();
    }

    public static boolean isEcoEnabled() {
        try {
            return INSTANCE.ecoEnabled.get();
        } catch (RuntimeException notLoaded) {
            return true;
        }
    }

    public static boolean isProfessionsEnabled() {
        try {
            return INSTANCE.professionsEnabled.get();
        } catch (RuntimeException notLoaded) {
            return true;
        }
    }

    public static long treasuryInitialReserve() {
        try { return INSTANCE.treasuryInitialReserve.get(); } catch (RuntimeException ignored) { return 500_000L; }
    }

    public static long treasuryTargetReserve() {
        try { return INSTANCE.treasuryTargetReserve.get(); } catch (RuntimeException ignored) { return 500_000L; }
    }

    public static long treasuryMinFloor() {
        try { return INSTANCE.treasuryMinFloor.get(); } catch (RuntimeException ignored) { return 20_000L; }
    }

    public static double treasuryMinFactor() {
        try { return INSTANCE.treasuryMinFactor.get(); } catch (RuntimeException ignored) { return 0.50D; }
    }

    public static double treasuryMaxFactor() {
        try { return INSTANCE.treasuryMaxFactor.get(); } catch (RuntimeException ignored) { return 1.10D; }
    }

    public static double askFloor() {
        try { return INSTANCE.askFloor.get(); } catch (RuntimeException ignored) { return 0.75D; }
    }

    public static double askCeiling() {
        try { return INSTANCE.askCeiling.get(); } catch (RuntimeException ignored) { return 1.85D; }
    }

    public static double bidFloor() {
        try { return INSTANCE.bidFloor.get(); } catch (RuntimeException ignored) { return 0.35D; }
    }

    public static double bidCeiling() {
        try { return INSTANCE.bidCeiling.get(); } catch (RuntimeException ignored) { return 1.35D; }
    }

    public static double maxBidToAskRatio() {
        try { return INSTANCE.maxBidToAskRatio.get(); } catch (RuntimeException ignored) { return 0.82D; }
    }

    public static double shippingToMallRatio() {
        try { return INSTANCE.shippingToMallRatio.get(); } catch (RuntimeException ignored) { return 1.00D; }
    }

    public static double buybackToMallRatio() {
        try { return INSTANCE.buybackToMallRatio.get(); } catch (RuntimeException ignored) { return 0.30D; }
    }

    public static boolean dynamicMallPricingForLimitedItems() {
        try { return INSTANCE.dynamicMallPricingForLimitedItems.get(); } catch (RuntimeException ignored) { return true; }
    }

    public static int blackMarketDefaultCap() {
        try { return INSTANCE.blackMarketDefaultCap.get(); } catch (RuntimeException ignored) { return 256; }
    }

    public static double blackMarketWarehouseFullRatio() {
        try { return INSTANCE.blackMarketWarehouseFullRatio.get(); } catch (RuntimeException ignored) { return 2.00D; }
    }

    public static double blackMarketDailyDecayRatio() {
        try { return INSTANCE.blackMarketDailyDecayRatio.get(); } catch (RuntimeException ignored) { return 0.20D; }
    }

    public static double blackMarketScarcityDailyStep() {
        try { return INSTANCE.blackMarketScarcityDailyStep.get(); } catch (RuntimeException ignored) { return 0.05D; }
    }

    public static double blackMarketScarcityMaxBonus() {
        try { return INSTANCE.blackMarketScarcityMaxBonus.get(); } catch (RuntimeException ignored) { return 0.40D; }
    }

    public static List<? extends String> treasurySinkReasonPrefixes() {
        try { return INSTANCE.treasurySinkReasonPrefixes.get(); } catch (RuntimeException ignored) { return List.of(); }
    }

    public static List<? extends String> treasuryRefundReasonPrefixes() {
        try { return INSTANCE.treasuryRefundReasonPrefixes.get(); } catch (RuntimeException ignored) { return List.of(); }
    }

    public static boolean exchangeAllowWithdraw() {
        try { return INSTANCE.exchangeAllowWithdraw.get(); } catch (RuntimeException ignored) { return false; }
    }

    public static long playerDailyExchangeCap() {
        try { return INSTANCE.playerDailyExchangeCap.get(); } catch (RuntimeException ignored) { return 1_200L; }
    }

    public static long globalDailyFxCap() {
        try { return INSTANCE.globalDailyFxCap.get(); } catch (RuntimeException ignored) { return 18_000L; }
    }

    public static double treasuryDailyFxShare() {
        try { return INSTANCE.treasuryDailyFxShare.get(); } catch (RuntimeException ignored) { return 0.12D; }
    }

    public static int dailyFocusRestore() {
        try { return INSTANCE.dailyFocusRestore.get(); } catch (RuntimeException ignored) { return 800; }
    }

    public static int maxFocusCap() {
        try { return INSTANCE.maxFocusCap.get(); } catch (RuntimeException ignored) { return 2400; }
    }

    public static double baseFocusCostPerItem() {
        try { return INSTANCE.baseFocusCostPerItem.get(); } catch (RuntimeException ignored) { return 25.0D; }
    }

    public static double maxProfessionPriceBonus() {
        try { return INSTANCE.maxProfessionPriceBonus.get(); } catch (RuntimeException ignored) { return 0.60D; }
    }

    public static double scarcityBonusMax() {
        try { return INSTANCE.scarcityBonusMax.get(); } catch (RuntimeException ignored) { return 0.20D; }
    }

    public static boolean qualityBonusEnabled() {
        try { return INSTANCE.qualityBonusEnabled.get(); } catch (RuntimeException ignored) { return true; }
    }

    public static int combatGrinderKillThreshold() {
        try { return INSTANCE.combatGrinderKillThreshold.get(); } catch (RuntimeException ignored) { return 25; }
    }
}
