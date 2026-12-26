package cn.autoforged.module_shop_eco.eco;

import cn.autoforged.module_shop.api.eco.ClearingContext;
import cn.autoforged.module_shop.api.eco.ClearingDecision;
import cn.autoforged.module_shop.api.eco.ClearingDirection;
import cn.autoforged.module_shop.api.eco.ClearingKind;
import cn.autoforged.module_shop.api.eco.EconomyExtensions;
import cn.autoforged.module_shop.api.eco.PriceQuoteContext;
import cn.autoforged.module_shop.api.eco.ResolvedPriceQuote;
import cn.autoforged.module_shop.api.eco.ShippingModifierResult;
import cn.autoforged.module_shop.api.eco.ShippingQuoteContext;
import cn.autoforged.module_shop.api.eco.TradeScope;
import cn.autoforged.module_shop_eco.data.BlackMarketBucket;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.PlayerProfessionProfile;
import cn.autoforged.module_shop_eco.data.ShopTreasury;
import cn.autoforged.module_shop_eco.data.SupplyMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Public API 1.9.0 钩子端到端集成测试：验证 EcoPriceQuoteModifier、EcoTreasuryClearingHook、EcoShippingModifier
 * 经由 EconomyExtensions 调度后的报价积分、国库守恒、外币单向阀门、10% 底仓补货与出货箱废品拒收/专注扣减。
 */
class EcoClearingAndQuoteHooksTest {
    private static final String TEST_QUOTE_ID = "test_eco_quote";
    private static final String TEST_CLEAR_ID = "test_eco_clearing";
    private static final String TEST_SHIP_ID = "test_eco_shipping";

    @BeforeAll
    static void bootstrapMinecraft() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void cleanup() {
        EconomyExtensions.unregisterPriceQuoteModifier(TEST_QUOTE_ID);
        EconomyExtensions.unregisterTreasuryClearingHook(TEST_CLEAR_ID);
        EconomyExtensions.unregisterShippingModifier(TEST_SHIP_ID);
    }

    @Test
    @DisplayName("1. EcoPriceQuoteModifier：PLAYER_POOL 批量积分报价、STATIC/无限/永久限购保持原价")
    void mallDynamicQuoteAndStaticBypass() throws Exception {
        EcoSavedData data = new EcoSavedData();
        data.setSupplyMode("mall-wheat", SupplyMode.PLAYER_POOL);
        data.setSupplyMode("mall-ticket", SupplyMode.SYSTEM_SINK);
        data.setSupplyMode("mall-static", SupplyMode.STATIC);

        try (AutoCloseable ignored = EconomyExtensions.registerPriceQuoteModifier(
                TEST_QUOTE_ID, new ClearingHouse.EcoPriceQuoteModifier(() -> data))) {

            PriceQuoteContext lowStockBatch = PriceQuoteContext.builder(TradeScope.MALL)
                    .entryId("mall-wheat")
                    .stack(new ItemStack(Items.WHEAT))
                    .baseUnitPrice(100L)
                    .quantity(10)
                    .currentStock(20)
                    .maxStock(100)
                    .unlimited(false)
                    .personalStock(false)
                    .permanentLimit(false)
                    .build();
            ResolvedPriceQuote resolved = EconomyExtensions.resolvePriceQuote(lowStockBatch);
            assertFalse(resolved.rejected());
            assertTrue(resolved.modified());
            assertTrue(resolved.unitPrice() > 100L, "低库存应高于基准价");
            long expectedTotal = EcoPricing.quoteBatchAskPure(100L, 20, 100, 10, 0.75D, 1.85D);
            assertEquals(expectedTotal, resolved.totalPrice(), "批量积分总价必须与纯数学核严格一致");
            assertTrue(resolved.badge().startsWith("+"), "涨价时应输出正涨幅徽标");

            for (PriceQuoteContext staticCtx : new PriceQuoteContext[]{
                    PriceQuoteContext.builder(TradeScope.MALL).entryId("mall-static")
                            .baseUnitPrice(100L).quantity(5).currentStock(10).maxStock(100).build(),
                    PriceQuoteContext.builder(TradeScope.MALL).entryId("mall-ticket")
                            .baseUnitPrice(100L).quantity(5).currentStock(10).maxStock(100).build(),
                    PriceQuoteContext.builder(TradeScope.MALL).entryId("mall-wheat")
                            .baseUnitPrice(100L).quantity(5).currentStock(-1).maxStock(-1).unlimited(true).build(),
                    PriceQuoteContext.builder(TradeScope.MALL).entryId("mall-wheat")
                            .baseUnitPrice(100L).quantity(5).currentStock(10).maxStock(100).permanentLimit(true).build()
            }) {
                ResolvedPriceQuote r = EconomyExtensions.resolvePriceQuote(staticCtx);
                assertEquals(100L, r.unitPrice());
                assertEquals(500L, r.totalPrice());
            }
        }
    }

    @Test
    @DisplayName("2. EcoTreasuryClearingHook：国库收支守恒、保底安全线拒绝、拍卖/摊位税入库、实体币旁路")
    void treasuryClearingConservationAndFloor() throws Exception {
        EcoSavedData data = new EcoSavedData();
        data.treasury = new ShopTreasury(25_000L, 500_000L);
        UUID player = UUID.randomUUID();
        long day = 20_600L;

        try (AutoCloseable ignored = EconomyExtensions.registerTreasuryClearingHook(
                TEST_CLEAR_ID, new ClearingHouse.EcoTreasuryClearingHook(() -> data))) {

            assertEquals(5_000L, EconomyExtensions.availableOutflowBudget(
                    ClearingKind.SHIPPING_SETTLE, player, day));

            ClearingContext shipCtx = ClearingContext.builder(ClearingKind.SHIPPING_SETTLE, ClearingDirection.OUTFLOW)
                    .playerId(player)
                    .grossStarAmount(12_000L)
                    .quotaDay(day)
                    .build();
            ClearingDecision shipDec = EconomyExtensions.beforeSettle(shipCtx);
            assertTrue(shipDec.allowed());
            assertEquals(5_000L, shipDec.maxStarAmount());

            EconomyExtensions.afterSettle(shipCtx, 5_000L, 50);
            assertEquals(20_000L, data.treasury.balance);
            assertEquals(5_000L, data.treasury.outflowToday);

            ClearingDecision denied = EconomyExtensions.beforeSettle(shipCtx);
            assertFalse(denied.allowed());
            assertEquals("msg.module_shop_eco.treasury_capped", denied.denyReasonKey());

            ClearingContext physCtx = ClearingContext.builder(ClearingKind.SHIPPING_SETTLE, ClearingDirection.OUTFLOW)
                    .playerId(player)
                    .grossStarAmount(0L)
                    .physicalCurrency(true)
                    .quotaDay(day)
                    .build();
            assertTrue(EconomyExtensions.beforeSettle(physCtx).allowed());

            ClearingContext mallCtx = ClearingContext.builder(ClearingKind.MALL_BUY, ClearingDirection.INFLOW)
                    .playerId(player)
                    .item(new ItemStack(Items.WHEAT))
                    .grossStarAmount(8_000L)
                    .quotaDay(day)
                    .build();
            EconomyExtensions.afterSettle(mallCtx, 8_000L, 4);

            ClearingContext auctionTaxCtx = ClearingContext.builder(ClearingKind.AUCTION_FEE, ClearingDirection.TAX)
                    .playerId(player)
                    .taxStarAmount(1_500L)
                    .grossStarAmount(1_500L)
                    .quotaDay(day)
                    .build();
            EconomyExtensions.afterSettle(auctionTaxCtx, 1_500L, 1);

            assertEquals(29_500L, data.treasury.balance);
            assertEquals(9_500L, data.treasury.inflowToday);
        }
    }

    @Test
    @DisplayName("3. EcoTreasuryClearingHook：外币单向取款禁令、个人日结汇上限与 PLAYER_POOL 10% 应急底仓补货")
    void exchangeOneWayGuardAndMallFloorRestock() throws Exception {
        EcoSavedData data = new EcoSavedData();
        data.treasury = new ShopTreasury(500_000L, 500_000L);
        data.setSupplyMode("mall-iron", SupplyMode.PLAYER_POOL);
        data.setSupplyMode("mall-decor", SupplyMode.SYSTEM_SINK);
        UUID player = UUID.randomUUID();
        long day = 20_601L;

        try (AutoCloseable ignored = EconomyExtensions.registerTreasuryClearingHook(
                TEST_CLEAR_ID, new ClearingHouse.EcoTreasuryClearingHook(() -> data))) {

            ClearingContext withdraw = ClearingContext.builder(ClearingKind.EXCHANGE_WITHDRAW, ClearingDirection.INFLOW)
                    .playerId(player)
                    .grossStarAmount(500L)
                    .quotaDay(day)
                    .build();
            ClearingDecision wDec = EconomyExtensions.beforeSettle(withdraw);
            assertFalse(wDec.allowed());
            assertEquals("msg.module_shop_eco.exchange_one_way_only", wDec.denyReasonKey());

            ClearingContext deposit = ClearingContext.builder(ClearingKind.EXCHANGE_DEPOSIT, ClearingDirection.OUTFLOW)
                    .playerId(player)
                    .grossStarAmount(2_000L)
                    .quotaDay(day)
                    .build();
            ClearingDecision dDec = EconomyExtensions.beforeSettle(deposit);
            assertTrue(dDec.allowed());
            assertEquals(1_200L, dDec.maxStarAmount());

            EconomyExtensions.afterSettle(deposit, 1_200L, 1);
            assertEquals(1_200L, data.treasury.fxPaidToday);
            assertEquals(1_200L, data.career(player).exchangeUsedOn(day));
            ClearingDecision dDec2 = EconomyExtensions.beforeSettle(deposit);
            assertFalse(dDec2.allowed());
            assertEquals("msg.module_shop_eco.exchange_daily_cap_reached", dDec2.denyReasonKey());

            ItemStack iron = new ItemStack(Items.IRON_INGOT);
            int poolTarget = EconomyExtensions.resolveMallRestockTarget("mall-iron", iron, 0, 100, 100);
            int sinkTarget = EconomyExtensions.resolveMallRestockTarget("mall-decor", iron, 0, 100, 100);
            assertEquals(10, poolTarget);
            assertEquals(100, sinkTarget);
        }
    }

    @Test
    @DisplayName("4. EcoShippingModifier：白水/空附魔书拒收、满仓停收、预览不扣专注而权威结算精确扣专注")
    void shippingModifierWasteRejectFocusAndWarehouseCap() throws Exception {
        EcoSavedData data = new EcoSavedData();
        data.treasury = new ShopTreasury(500_000L, 500_000L);
        UUID player = UUID.randomUUID();
        PlayerProfessionProfile career = data.career(player);
        career.focusPoints = 100.0D;
        career.lastFocusRestoreDay = 99_999L;
        career.focusSellEnabled = true;

        try (AutoCloseable ignored = EconomyExtensions.registerShippingModifier(
                TEST_SHIP_ID, new ClearingHouse.EcoShippingModifier(() -> data))) {

            // 1) 普通水瓶与空附魔书必须被品质守卫直接拒收
            ShippingModifierResult waterRes = EconomyExtensions.evaluateShipping(ShippingQuoteContext.builder()
                    .playerId(player)
                    .stack(new ItemStack(Items.POTION))
                    .baseUnitPrice(20L)
                    .preview(true)
                    .gameDay(10L)
                    .build());
            assertTrue(waterRes.rejected(), "无效果水瓶必须拒收");

            ShippingModifierResult emptyBookRes = EconomyExtensions.evaluateShipping(ShippingQuoteContext.builder()
                    .playerId(player)
                    .stack(new ItemStack(Items.ENCHANTED_BOOK))
                    .baseUnitPrice(50L)
                    .preview(true)
                    .gameDay(10L)
                    .build());
            assertTrue(emptyBookRes.rejected(), "无词条空附魔书必须拒收");

            // 2) 预览通道接受小麦不扣减真实专注点
            ShippingQuoteContext previewCtx = ShippingQuoteContext.builder()
                    .playerId(player)
                    .stack(new ItemStack(Items.WHEAT))
                    .baseUnitPrice(10L)
                    .baseRuleDailyMax(64)
                    .preview(true)
                    .gameDay(10L)
                    .build();
            EconomyExtensions.beginShippingPass(player, 10L, true);
            try {
                ShippingModifierResult res = EconomyExtensions.evaluateShipping(previewCtx);
                assertFalse(res.rejected());
                assertTrue(res.fixedUnitPrice() > 0L);
                assertTrue(res.bonusApplied());
                EconomyExtensions.onShippingUnitAccepted(previewCtx, res.fixedUnitPrice(), res);
            } finally {
                EconomyExtensions.endShippingPass(player, 10L, true);
            }
            assertEquals(100.0D, career.focusPoints, 1e-6D, "预览扫描绝不能扣减玩家真实专注点");

            // 3) 权威结算通道精确扣减 1 件专注点（Lv.1 扣 25.0 点）
            ShippingQuoteContext settleCtx = ShippingQuoteContext.builder()
                    .playerId(player)
                    .stack(new ItemStack(Items.WHEAT))
                    .baseUnitPrice(10L)
                    .baseRuleDailyMax(64)
                    .preview(false)
                    .gameDay(10L)
                    .build();
            EconomyExtensions.beginShippingPass(player, 10L, false);
            try {
                ShippingModifierResult res = EconomyExtensions.evaluateShipping(settleCtx);
                assertFalse(res.rejected());
                assertTrue(res.bonusApplied());
                EconomyExtensions.onShippingUnitAccepted(settleCtx, res.fixedUnitPrice(), res);
            } finally {
                EconomyExtensions.endShippingPass(player, 10L, false);
            }
            assertEquals(75.0D, career.focusPoints, 1e-6D, "权威结算应精确扣减 25.0 专注点");

            // 4) 仓库满仓时自动拒收该物资
            BlackMarketBucket fullBucket = new BlackMarketBucket(512, 256);
            data.blackMarket.put("minecraft:carrot", fullBucket);
            ShippingModifierResult fullRes = EconomyExtensions.evaluateShipping(ShippingQuoteContext.builder()
                    .playerId(player)
                    .stack(new ItemStack(Items.CARROT))
                    .baseUnitPrice(10L)
                    .baseRuleDailyMax(64)
                    .preview(false)
                    .gameDay(10L)
                    .build());
            assertTrue(fullRes.rejected(), "仓库达到 2.0x 容量上限时必须拒收防挂机倾销");
            assertEquals("msg.module_shop_eco.warehouse_full", fullRes.rejectReasonKey());
        }
    }
}
