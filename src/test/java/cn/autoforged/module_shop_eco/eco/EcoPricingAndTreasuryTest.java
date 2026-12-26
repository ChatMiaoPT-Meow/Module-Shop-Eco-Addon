package cn.autoforged.module_shop_eco.eco;

import cn.autoforged.module_shop_eco.data.BlackMarketBucket;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.PlayerProfessionProfile;
import cn.autoforged.module_shop_eco.data.ShopTreasury;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Module-Shop: Eco v3.0.0 核心做市定价、防套利硬锁、黑市满仓停收、闭环国库守恒、清算限额与职业专注自动化单测。
 */
class EcoPricingAndTreasuryTest {

    @Test
    @DisplayName("1. 批量购买逐件积分恒等式：一次买64个 == 分64次每次买1个 == 分8次每次买8个（零拆单漏洞）")
    void batchAskIntegralIdentity() {
        long[] anchors = {5L, 48L, 120L, 1500L};
        int[] startStocks = {256, 128, 64, 30, 0};
        int targetStock = 128;
        double askFloor = 0.75D;
        double askCeiling = 2.20D;

        for (long anchor : anchors) {
            for (int startStock : startStocks) {
                long allAtOnce = EcoPricing.quoteBatchAskPure(anchor, startStock, targetStock, 64, askFloor, askCeiling);

                long oneByOne = 0L;
                for (int i = 0; i < 64; i++) {
                    oneByOne += EcoPricing.quoteBatchAskPure(anchor, Math.max(0, startStock - i), targetStock, 1, askFloor, askCeiling);
                }

                long eightByEight = 0L;
                for (int chunk = 0; chunk < 8; chunk++) {
                    int curStock = Math.max(0, startStock - chunk * 8);
                    eightByEight += EcoPricing.quoteBatchAskPure(anchor, curStock, targetStock, 8, askFloor, askCeiling);
                }

                assertEquals(allAtOnce, oneByOne,
                        "一次买64个必须严格等于连点64次单买 (anchor=" + anchor + ", stock=" + startStock + ")");
                assertEquals(allAtOnce, eightByEight,
                        "一次买64个必须严格等于分8批每批8个 (anchor=" + anchor + ", stock=" + startStock + ")");
            }
        }

        assertEquals(100L, EcoPricing.computeAskUnitPure(100L, 128, 128, askFloor, askCeiling));
        long lowStockAsk = EcoPricing.computeAskUnitPure(100L, 10, 128, askFloor, askCeiling);
        long highStockAsk = EcoPricing.computeAskUnitPure(100L, 300, 128, askFloor, askCeiling);
        assertTrue(lowStockAsk > 100L && 100L > highStockAsk, "缺货时应涨价，积压时应降价");
    }

    @Test
    @DisplayName("2. 0.82 防套利硬钳位：叠满 Lv.100 职业+专注+紧缺+满健康度，回收价仍永不超过官方卖价 82%")
    void antiArbitrageHardLock() {
        double maxProfBonus = 0.70D;
        double maxScarcity = 1.25D;
        double maxTreasuryHealth = 1.25D;
        double maxBidInv = EcoPricing.computeBidInventoryMultiplier(0, 128, 0.35D, 1.35D, 2.0D, 0.40D);
        double profFocusMult = EcoPricing.computeProfessionFocusMultiplier(100, maxProfBonus, maxScarcity);

        for (long officialAsk : new long[]{1L, 2L, 5L, 10L, 50L, 100L, 999L, 10_000L}) {
            long baseBid = officialAsk;
            long inflatedBid = Math.round(baseBid * maxBidInv * maxTreasuryHealth * profFocusMult);
            long clamped = EcoPricing.clampBidAgainstAsk(inflatedBid, officialAsk, 0.82D);

            if (officialAsk <= 1L) {
                assertEquals(0L, clamped, "官方只卖 1 星币的物品必须禁止倒卖套利");
            } else {
                long expectedCap = Math.min(officialAsk - 1L, Math.max(1L, (long) Math.floor(officialAsk * 0.82D)));
                assertTrue(clamped <= expectedCap,
                        "钳位后收购价(" + clamped + ")超过 0.82 上限(" + expectedCap + ")，ask=" + officialAsk);
                assertTrue(clamped < officialAsk,
                        "任何情况下官方回收单价必须严格低于官方卖价，ask=" + officialAsk);
            }
        }
    }

    @Test
    @DisplayName("3. 黑市满仓停收与零库存每日缺货悬赏单次爬坡（防同日双加）")
    void blackMarketFullStopAndScarcityClimb() {
        int targetCap = 100;
        double fullRatio = 2.0D;
        BlackMarketBucket bucket = new BlackMarketBucket(0, targetCap);

        bucket.tickDaily(1L, 0.20D, 0.05D, 0.40D);
        assertEquals(0.05D, bucket.scarcityBonus, 1e-6D);
        bucket.tickDaily(1L, 0.20D, 0.05D, 0.40D);
        assertEquals(0.05D, bucket.scarcityBonus, 1e-6D, "同日重复结算必须幂等");

        for (long day = 2; day <= 10; day++) {
            bucket.tickDaily(day, 0.20D, 0.05D, 0.40D);
        }
        assertEquals(0.40D, bucket.scarcityBonus, 1e-6D, "零库存断供悬赏应封顶 +40%");

        double emptyMult = EcoPricing.computeBidInventoryMultiplier(
                bucket.currentStock, bucket.targetCapacity, 0.35D, 1.35D, fullRatio, bucket.scarcityBonus);
        assertTrue(emptyMult > 1.35D);

        bucket.addStock(200, fullRatio);
        assertTrue(bucket.isWarehouseFull(fullRatio));
        assertEquals(0.0D, bucket.scarcityBonus, 1e-6D);
        assertEquals(0.0D, EcoPricing.computeBidInventoryMultiplier(
                bucket.currentStock, bucket.targetCapacity, 0.35D, 1.35D, fullRatio, bucket.scarcityBonus), 0.0D);

        bucket.tickDaily(11L, 0.20D, 0.05D, 0.40D);
        assertEquals(160, bucket.currentStock);
        assertFalse(bucket.isWarehouseFull(fullRatio));
        assertTrue(EcoPricing.computeBidInventoryMultiplier(
                bucket.currentStock, bucket.targetCapacity, 0.35D, 1.35D, fullRatio, bucket.scarcityBonus) > 0.0D);

        bucket.consumeStock(60);
        assertEquals(100, bucket.currentStock);
    }

    @Test
    @DisplayName("4. 官方总钱箱保底安全线截断、冲正回补与 Long.MAX_VALUE 防溢出守恒")
    void treasuryFloorProtectionAndOverflowSafety() {
        ShopTreasury treasury = new ShopTreasury(50_000L, 50_000L);
        long minFloor = 20_000L;

        assertEquals(1.00D, treasury.healthFactor(0.65D, 1.25D), 1e-6D);
        assertEquals(30_000L, treasury.spendableAboveFloor(minFloor));

        long drawn = treasury.outflowUpTo(20_000L, minFloor, 100L);
        assertEquals(20_000L, drawn);
        assertEquals(30_000L, treasury.balance);
        assertEquals(20_000L, treasury.outflowToday);

        treasury.refundOutflow(8_000L, 100L);
        assertEquals(38_000L, treasury.balance);
        assertEquals(12_000L, treasury.outflowToday);
        assertEquals(0L, treasury.inflowToday);

        long paidRest = treasury.outflowUpTo(45_000L, minFloor, 100L);
        assertEquals(18_000L, paidRest);
        assertEquals(minFloor, treasury.balance);
        assertEquals(0L, treasury.outflowUpTo(5_000L, minFloor, 100L));

        treasury.inflow(12_000L, 100L);
        assertEquals(32_000L, treasury.balance);
        assertEquals(12_000L, treasury.inflowToday);

        treasury.rollDayIfNeeded(101L);
        assertEquals(32_000L, treasury.balance);
        assertEquals(0L, treasury.inflowToday);
        assertEquals(0L, treasury.outflowToday);

        // 饱和防溢出校验
        ShopTreasury huge = new ShopTreasury(Long.MAX_VALUE - 10L, 500_000L);
        huge.inflow(1_000L, 101L);
        assertEquals(Long.MAX_VALUE, huge.balance);
        assertEquals(10L, huge.inflowToday);
    }

    @Test
    @DisplayName("5. 每日收购日内官店降价二次钳位防套利")
    void dailyBuybackLiveReclampAgainstIntradayMallDrop() {
        long morningMallAsk = EcoPricing.computeAskUnitPure(100L, 20, 100, 0.75D, 2.20D);
        long morningLockedBid = EcoPricing.clampBidAgainstAsk(110L, morningMallAsk, 0.82D);
        assertTrue(morningLockedBid > 82L);

        long afternoonMallAsk = EcoPricing.computeAskUnitPure(100L, 200, 100, 0.75D, 2.20D);
        long liveClampedBid = EcoPricing.clampBidAgainstAsk(morningLockedBid, afternoonMallAsk, 0.82D);
        assertTrue(liveClampedBid <= (long) Math.floor(afternoonMallAsk * 0.82D));
        assertTrue(liveClampedBid < afternoonMallAsk);
    }

    @Test
    @DisplayName("6. 职业经验连升封顶、自定义表、专注点跨天恢复与 7 日滚动营收窗口")
    void professionLevelingAndFocusCap() {
        PlayerProfessionProfile profile = new PlayerProfessionProfile();

        profile.refreshFocusIfNeeded(10L, 1000, 3000);
        assertEquals(1000.0D, profile.focusPoints, 1e-6D);
        profile.refreshFocusIfNeeded(10L, 1000, 3000);
        assertEquals(1000.0D, profile.focusPoints, 1e-6D);
        profile.refreshFocusIfNeeded(11L, 1000, 3000);
        assertEquals(2000.0D, profile.focusPoints, 1e-6D);
        profile.refreshFocusIfNeeded(18L, 1000, 3000);
        assertEquals(3000.0D, profile.focusPoints, 1e-6D);

        assertEquals(1, profile.getLevel("cooking"));
        int lvAfter60 = profile.addXp("cooking", 60L, null);
        assertEquals(2, lvAfter60);
        assertEquals(0L, profile.getXp("cooking"));

        int maxLv = profile.addXp("cooking", 10_000_000L, null);
        assertEquals(PlayerProfessionProfile.MAX_LEVEL, maxLv);
        assertEquals(0L, profile.getXp("cooking"));

        // 自定义配置最大等级与单级经验表
        ProfessionConfig customCfg = ProfessionConfig.createDefault();
        customCfg.maxLevel = 20;
        customCfg.levelXpTable = List.of(100L, 200L);
        customCfg.levelBonusCaps = List.of(0.10D, 0.25D);
        assertEquals(100L, customCfg.xpRequiredForNextLevel(1));
        assertEquals(200L, customCfg.xpRequiredForNextLevel(2));
        assertEquals(0.25D, customCfg.bonusRatioForLevel(2, 0.60D), 1e-6D);

        double costLv1 = EcoPricing.computeFocusCostPerItem(1, 24.0D, null);
        double costLv100 = EcoPricing.computeFocusCostPerItem(100, 24.0D, null);
        assertEquals(24.0D, costLv1, 1e-6D);
        assertTrue(costLv100 < 6.1D && costLv100 > 6.0D);

        profile.recordVerifiedRevenue(100L, "cooking", 1200L);
        profile.recordVerifiedRevenue(105L, "cooking", 800L);
        profile.recordVerifiedRevenue(106L, "farming", 500L);
        assertEquals(2000L, profile.sumVerifiedRevenue(106L, "cooking", 7));
        assertEquals(800L, profile.sumVerifiedRevenue(107L, "cooking", 7));
    }

    @Test
    @DisplayName("7. ClearingHouse 个人/全服外币结汇上限与外部附属 Sink/Refund 关键字匹配")
    void clearingHouseExchangeCapsAndReasonPrefixes() {
        PlayerProfessionProfile novice = new PlayerProfessionProfile();
        long capLv1 = ClearingHouse.computePersonalExchangeCap(novice);
        assertEquals(1_200L, capLv1);

        novice.addXp("cooking", 10_000_000L, null);
        long capLv100 = ClearingHouse.computePersonalExchangeCap(novice);
        assertEquals(2_400L, capLv100, "满级职业个人外币结汇上限应放大至 2.0x");

        EcoSavedData data = new EcoSavedData();
        data.treasury = new ShopTreasury(100_000L, 500_000L);
        // spendable = 100,000 - 20,000 = 80,000; 12% share = 9,600 < globalCap 18,000
        long room = ClearingHouse.computeGlobalExchangeRoom(data, 50L);
        assertEquals(9_600L, room);

        data.treasury.recordFxPaid(4_000L, 50L);
        assertEquals(5_600L, ClearingHouse.computeGlobalExchangeRoom(data, 50L));

        assertTrue(ClearingHouse.matchesReasonPrefix("module_shop_lottery 抽卡十连", List.of("lottery", "抽卡")));
        assertTrue(ClearingHouse.matchesReasonPrefix("blind_refund 人数不足退回门票", List.of("退回门票", "blind_refund")));
        assertFalse(ClearingHouse.matchesReasonPrefix("player_red_packet 红包转账", List.of("lottery", "抽卡", "stock_fee")));
    }
}
