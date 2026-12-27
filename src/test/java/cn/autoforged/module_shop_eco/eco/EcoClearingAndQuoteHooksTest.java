package cn.autoforged.module_shop_eco.eco;

import cn.autoforged.module_shop.api.catalog.CatalogEntryView;
import cn.autoforged.module_shop.api.catalog.ShopScope;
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
        if (net.neoforged.fml.loading.FMLLoader.getCurrentOrNull() == null) {
            try {
                var ctor = net.neoforged.fml.loading.FMLLoader.class.getDeclaredConstructor(
                        ClassLoader.class, String[].class, net.neoforged.api.distmarker.Dist.class,
                        boolean.class, java.nio.file.Path.class);
                ctor.setAccessible(true);
                var loader = ctor.newInstance(
                        EcoClearingAndQuoteHooksTest.class.getClassLoader(),
                        new String[0], net.neoforged.api.distmarker.Dist.DEDICATED_SERVER,
                        false, java.nio.file.Path.of("."));
                var listField = net.neoforged.fml.loading.FMLLoader.class.getDeclaredField("loadingModList");
                listField.setAccessible(true);
                listField.set(loader, LoadingModList.of(
                        List.of(), List.of(), List.of(), List.of(), List.of(), Map.of()));
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Failed to initialize minimal FML loader for JUnit", ex);
            }
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            var raw = net.minecraft.data.registries.VanillaRegistries.createReloadableLookup(
                    net.minecraft.data.registries.VanillaRegistries.createWorldLookup());
            var namedCtor = net.minecraft.core.HolderSet.Named.class.getDeclaredConstructor(
                    net.minecraft.core.HolderOwner.class, net.minecraft.tags.TagKey.class);
            namedCtor.setAccessible(true);
            var bindMethod = net.minecraft.core.HolderSet.Named.class.getDeclaredMethod("bind", List.class);
            bindMethod.setAccessible(true);
            net.minecraft.core.HolderLookup.Provider provider = new net.minecraft.core.HolderLookup.Provider() {
                @Override
                public java.util.stream.Stream<net.minecraft.resources.ResourceKey<? extends net.minecraft.core.Registry<?>>> listRegistryKeys() {
                    return raw.listRegistryKeys();
                }

                @Override
                public <T> java.util.Optional<net.minecraft.core.HolderLookup.RegistryLookup<T>> lookup(
                        net.minecraft.resources.ResourceKey<? extends net.minecraft.core.Registry<? extends T>> key) {
                    return raw.lookup(key).map(delegate -> new net.minecraft.core.HolderLookup.RegistryLookup.Delegate<T>() {
                        @Override
                        public net.minecraft.core.HolderLookup.RegistryLookup<T> parent() {
                            return delegate;
                        }

                        @Override
                        @SuppressWarnings("unchecked")
                        public java.util.Optional<net.minecraft.core.HolderSet.Named<T>> get(net.minecraft.tags.TagKey<T> id) {
                            return delegate.get(id).map(hs -> {
                                if (hs.getClass() == net.minecraft.core.HolderSet.Named.class) {
                                    return hs;
                                }
                                try {
                                    var real = (net.minecraft.core.HolderSet.Named<T>) namedCtor.newInstance(delegate, id);
                                    bindMethod.invoke(real, List.of());
                                    return real;
                                } catch (ReflectiveOperationException e) {
                                    throw new IllegalStateException(e);
                                }
                            });
                        }
                    });
                }
            };
            net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS
                    .build(provider)
                    .forEach(net.minecraft.core.component.DataComponentInitializers.PendingComponents::apply);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to bind MC 26.3 item components for JUnit", ex);
        }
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
            assertEquals("i18n:hint.module_shop_eco.mall_stock|20|100", resolved.marketHint(),
                    "市场提示必须采用 i18n 键格式支持双语客户端");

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
            assertEquals("i18n:badge.module_shop_eco.warehouse_full", fullRes.badge());
        }
    }

    @Test
    @DisplayName("5. [P1-1] 售罄 PLAYER_POOL 货架可被出货补货 + bundleCount>1 防库存膨胀与防 82% 拆包套利 + permanentLimit 跳过")
    void soldOutRestockBundleAntiArbitrageAndPermanentLimitSkip() {
        EcoSavedData data = new EcoSavedData();
        data.treasury = new ShopTreasury(500_000L, 500_000L);
        data.setSupplyMode("mall-soldout-wheat", SupplyMode.PLAYER_POOL);
        data.setSupplyMode("mall-64pack-carrot", SupplyMode.PLAYER_POOL);
        data.setSupplyMode("mall-perm-apple", SupplyMode.PLAYER_POOL);

        // 1) 售罄（stock=0, maxStock=64, bundleCount=1）的 PLAYER_POOL 货架必须能被玩家出货重新补满
        int[] wheatShelfStock = {0};
        CatalogEntryView soldOutWheat = new CatalogEntryView(
                ShopScope.MALL, "mall-soldout-wheat", new ItemStack(Items.WHEAT),
                20L, wheatShelfStock[0], false, 64, 1, false);
        int injectedWheat = ClearingHouse.injectSoldItemIntoMarket(
                data, List.of(soldOutWheat), new ItemStack(Items.WHEAT), 15, 0, 1.0D,
                (entryId, delta, minS, maxS) -> {
                    assertEquals("mall-soldout-wheat", entryId);
                    wheatShelfStock[0] = Math.max(minS, Math.min(maxS, wheatShelfStock[0] + delta));
                    return wheatShelfStock[0];
                });
        assertEquals(15, injectedWheat);
        assertEquals(15, wheatShelfStock[0], "售罄的 PLAYER_POOL 货架必须被玩家出货重新补至 15");
        assertEquals(64, data.blackMarket.get("minecraft:wheat").targetCapacity, "目标容量必须锚定 maxStock=64 而非当前 stock");

        // 2) bundleCount=64 打包货架：卖 32 个单件不得刷出 32 组；再卖 32 个凑齐 64 才注入 +1 组；再卖 128 个注入 +2 组
        int[] carrotBundleStock = {0};
        ClearingHouse.MallStockAdjuster carrotAdj = (entryId, delta, minS, maxS) -> {
            assertEquals("mall-64pack-carrot", entryId);
            carrotBundleStock[0] = Math.max(minS, Math.min(maxS, carrotBundleStock[0] + delta));
            return carrotBundleStock[0];
        };
        CatalogEntryView carrotPack0 = new CatalogEntryView(
                ShopScope.MALL, "mall-64pack-carrot", new ItemStack(Items.CARROT),
                640L, carrotBundleStock[0], false, 10, 64, false);
        ClearingHouse.injectSoldItemIntoMarket(data, List.of(carrotPack0), new ItemStack(Items.CARROT), 32, 0, 1.0D, carrotAdj);
        assertEquals(0, carrotBundleStock[0], "卖 32 单件不满 1 组(64)，货架份数必须为 0");

        ClearingHouse.injectSoldItemIntoMarket(data, List.of(carrotPack0), new ItemStack(Items.CARROT), 32, 0, 1.0D, carrotAdj);
        assertEquals(1, carrotBundleStock[0], "累计卖满 64 单件后，货架份数应精确 +1 组");

        CatalogEntryView carrotPack1 = new CatalogEntryView(
                ShopScope.MALL, "mall-64pack-carrot", new ItemStack(Items.CARROT),
                640L, carrotBundleStock[0], false, 10, 64, false);
        ClearingHouse.injectSoldItemIntoMarket(data, List.of(carrotPack1), new ItemStack(Items.CARROT), 128, 0, 1.0D, carrotAdj);
        assertEquals(3, carrotBundleStock[0], "再卖 128 单件后，货架份数应精确达到 3 组（绝不膨胀成 192 组）");

        // 3) bundleCount=64 防套利：64 件一组卖 640 星币（静态等值 10 星币/件），单件回收价绝不得用 640 当锚点！
        CatalogEntryView staticPack = new CatalogEntryView(
                ShopScope.MALL, "mall-static-pack", new ItemStack(Items.POTATO),
                640L, 10, false, 10, 64, true); // permanentLimit=true -> 静态价 640 / 64 = 10/件
        long clampedPotato = EcoPricing.computeBuyoutUnitWithCatalog(
                data, List.of(staticPack), List.of(), new ItemStack(Items.POTATO),
                500L, 1.0D, 2.0D, 64, 0);
        assertTrue(clampedPotato <= 8L, "64件卖640(均价10)的商品单件回收价必须钳位在 8 星币以内，实得: " + clampedPotato);

        // 64 件一组只卖 32 星币（均价 0.5 < 1 星币/件）：单件回收价必须直接钳位为 0 严禁套利！
        CatalogEntryView cheapPack = new CatalogEntryView(
                ShopScope.MALL, "mall-cheap-pack", new ItemStack(Items.COBBLESTONE),
                32L, 10, false, 10, 64, true);
        long clampedCobble = EcoPricing.computeBuyoutUnitWithCatalog(
                data, List.of(cheapPack), List.of(), new ItemStack(Items.COBBLESTONE),
                50L, 1.0D, 1.5D, 64, 0);
        assertEquals(0L, clampedCobble, "均价低于 1 星币的打包商品必须直接禁止卖回套利");

        // 4) permanentLimit=true 货架严禁被出货注入改库存
        int[] permStock = {1};
        CatalogEntryView permApple = new CatalogEntryView(
                ShopScope.MALL, "mall-perm-apple", new ItemStack(Items.APPLE),
                100L, permStock[0], false, 5, 1, true);
        ClearingHouse.injectSoldItemIntoMarket(data, List.of(permApple), new ItemStack(Items.APPLE), 10, 0, 1.0D,
                (entryId, delta, minS, maxS) -> {
                    fail("permanentLimit=true 的货架绝不允许被 adjustMallStock 注入库存");
                    return -1;
                });
        assertEquals(1, permStock[0]);
    }
}
