package cn.autoforged.module_shop_eco.data;

import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 品质评估器纯逻辑 + 旧版 Eco 2.8.1 存档无损幂等迁移（含磁盘 module_shop.dat 只读保护）+ EcoSavedData NBT 往返单测。
 */
class QualityEvaluatorAndMigrationTest {

    @Test
    @DisplayName("1. QualityEvaluator 废品列表、烟火火候与酒桶陈酿倍率单测")
    void qualityEvaluatorPureLogic() {
        assertTrue(QualityEvaluator.isRejectedItemId("kaleidoscope_cookery:dark_cuisine"));
        assertTrue(QualityEvaluator.isRejectedItemId("kaleidoscope_tavern:vinegar"));
        assertFalse(QualityEvaluator.isRejectedItemId("minecraft:cooked_beef"));

        QualityEvaluator.QualityConfig cfg = new QualityEvaluator.QualityConfig();
        QualityEvaluator.QualityResult burnt = QualityEvaluator.evaluateWokDishPure(14, true, cfg);
        assertTrue(burnt.rejected(), "翻炒>=13 次烧糊菜必须拒收");

        QualityEvaluator.QualityResult perfectSeasoned = QualityEvaluator.evaluateWokDishPure(7, true, cfg);
        assertFalse(perfectSeasoned.rejected());
        assertEquals(1.25D * 1.10D, perfectSeasoned.multiplier(), 1e-6D);
        assertEquals("i18n:badge.module_shop_eco.quality_perfect_seasoned", perfectSeasoned.badge());

        QualityEvaluator.QualityResult undercooked = QualityEvaluator.evaluateWokDishPure(2, false, cfg);
        assertFalse(undercooked.rejected());
        assertEquals(0.75D, undercooked.multiplier(), 1e-6D);

        assertEquals(1.00D, QualityEvaluator.evaluateBrewLevelMultiplierPure(1, cfg), 1e-6D);
        assertEquals(1.68D, QualityEvaluator.evaluateBrewLevelMultiplierPure(6, cfg), 1e-6D);
    }

    @Test
    @DisplayName("2. LegacyEcoMigrator 无损迁移旧版 module_shop.dat：严格只读不修改源文件 + 重复调用幂等")
    void legacyMigrationReadOnlyAndIdempotent(@TempDir Path tempDir) throws Exception {
        UUID alice = UUID.fromString("11111111-2222-3333-4444-555555555555");
        UUID bob = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

        // 构造旧版 Eco 2.8.1 module_shop.dat 完整 NBT（SavedData 外层包含 "data" Compound）
        CompoundTag legacyData = new CompoundTag();

        ShopTreasury oldTreasury = new ShopTreasury(312_500L, 600_000L);
        oldTreasury.fxDay = 20_500L;
        oldTreasury.fxPaidToday = 1_500L;
        oldTreasury.inflowToday = 42_000L;
        oldTreasury.outflowToday = 19_000L;
        legacyData.put("treasury", oldTreasury.save());

        CompoundTag bmTag = new CompoundTag();
        BlackMarketBucket wheatBucket = new BlackMarketBucket(140, 256);
        wheatBucket.scarcityBonus = 0.15D;
        wheatBucket.lastSettleDay = 88L;
        bmTag.put("minecraft:wheat", wheatBucket.save());
        legacyData.put("blackMarket", bmTag);
        legacyData.putLong("lastBlackMarketDecayDay", 88L);

        PlayerProfessionProfile aliceCareer = new PlayerProfessionProfile();
        aliceCareer.focusPoints = 1350.5D;
        aliceCareer.lastFocusRestoreDay = 20_500L;
        aliceCareer.focusSellEnabled = false;
        aliceCareer.addXp("cooking", 5000L, null);
        aliceCareer.recordVerifiedRevenue(88L, "cooking", 4200L);

        CompoundTag aliceAcct = new CompoundTag();
        aliceAcct.putLong("balance", 99999L); // 非 Eco 字段应被忽略
        aliceAcct.putLong("exchangeDay", 20_500L);
        aliceAcct.putLong("exchangeToday", 650L);
        aliceAcct.put("career", aliceCareer.save());

        CompoundTag bobAcct = new CompoundTag();
        bobAcct.putLong("balance", 100L); // 无 career，不应产生空迁移

        CompoundTag accountsTag = new CompoundTag();
        accountsTag.put(alice.toString(), aliceAcct);
        accountsTag.put(bob.toString(), bobAcct);
        legacyData.put("accounts", accountsTag);

        ListTag mallPool = new ListTag();
        CompoundTag mallEntry = new CompoundTag();
        mallEntry.putString("entryId", "mall-diamond-01");
        mallEntry.putString("supplyMode", "player_pool");
        mallPool.add(mallEntry);
        CompoundTag mallSink = new CompoundTag();
        mallSink.putString("entryId", "mall-ticket-02");
        mallSink.putString("supplyMode", "system_sink");
        mallPool.add(mallSink);
        legacyData.put("mallPool", mallPool);

        CompoundTag fileRoot = new CompoundTag();
        fileRoot.put("data", legacyData);

        Path datFile = tempDir.resolve("module_shop.dat");
        NbtIo.writeCompressed(fileRoot, datFile.toFile());
        byte[] originalBytes = Files.readAllBytes(datFile);

        // 首次迁移
        EcoSavedData target = new EcoSavedData();
        LegacyEcoMigrator.MigrationResult r1 = LegacyEcoMigrator.migrateFromFile(datFile, target, false);
        assertEquals(LegacyEcoMigrator.Status.MIGRATED, r1.status());
        assertTrue(r1.treasuryMigrated());
        assertEquals(1, r1.blackMarketBucketsMigrated());
        assertEquals(1, r1.playerCareersMigrated());
        assertEquals(2, r1.mallSupplyModesMigrated());

        // 校验旧文件一字节未改
        assertArrayEquals(originalBytes, Files.readAllBytes(datFile), "迁移过程绝不能修改或污染旧版 module_shop.dat");

        // 校验迁移后的所有数据字段
        assertEquals(312_500L, target.treasury.balance);
        assertEquals(600_000L, target.treasury.targetReserve);
        assertEquals(1_500L, target.treasury.fxPaidToday);
        assertEquals(88L, target.lastBlackMarketDecayDay);
        assertEquals(140, target.blackMarket.get("minecraft:wheat").currentStock);
        assertEquals(0.15D, target.blackMarket.get("minecraft:wheat").scarcityBonus, 1e-6D);
        assertEquals(SupplyMode.PLAYER_POOL, target.mallSupplyModes.get("mall-diamond-01"));
        assertEquals(SupplyMode.SYSTEM_SINK, target.mallSupplyModes.get("mall-ticket-02"));

        PlayerProfessionProfile migratedAlice = target.careers.get(alice);
        assertNotNull(migratedAlice);
        assertEquals(1350.5D, migratedAlice.focusPoints, 1e-6D);
        assertFalse(migratedAlice.focusSellEnabled);
        assertEquals(650L, migratedAlice.exchangeUsedOn(20_500L));
        assertTrue(migratedAlice.getLevel("cooking") > 1);
        assertEquals(4200L, migratedAlice.sumVerifiedRevenue(88L, "cooking", 7));
        assertNull(target.careers.get(bob));

        // 模拟迁移后玩家在新版 Eco 3.0 产生了新进度
        target.treasury.balance = 400_000L;
        migratedAlice.addXp("cooking", 2000L, null);
        int lvAfterNewProgress = migratedAlice.getLevel("cooking");

        // 第二次调用（非 force）必须严格幂等：返回 ALREADY_MIGRATED 且绝不覆盖新版进度
        LegacyEcoMigrator.MigrationResult r2 = LegacyEcoMigrator.migrateFromFile(datFile, target, false);
        assertEquals(LegacyEcoMigrator.Status.ALREADY_MIGRATED, r2.status());
        assertEquals(400_000L, target.treasury.balance);
        assertEquals(lvAfterNewProgress, target.careers.get(alice).getLevel("cooking"));

        // 验证 EcoSavedData NBT 持久化往返
        CompoundTag saved = target.save(new CompoundTag());
        EcoSavedData reloaded = EcoSavedData.load(saved);
        assertTrue(reloaded.legacyMigrated);
        assertEquals(400_000L, reloaded.treasury.balance);
        assertEquals(lvAfterNewProgress, reloaded.careers.get(alice).getLevel("cooking"));
        assertEquals(SupplyMode.SYSTEM_SINK, reloaded.mallSupplyModes.get("mall-ticket-02"));
    }

    @Test
    @DisplayName("3. LegacyEcoMigrator 边界防御：缺失文件 / 纯净非 Eco 旧档 / 备用 professions 根节点")
    void legacyMigrationEdgeCases(@TempDir Path tempDir) {
        EcoSavedData d1 = new EcoSavedData();
        LegacyEcoMigrator.MigrationResult missing = LegacyEcoMigrator.migrateFromFile(
                tempDir.resolve("nonexistent.dat"), d1, false);
        assertEquals(LegacyEcoMigrator.Status.NO_LEGACY_FILE, missing.status());
        assertTrue(d1.legacyMigrationChecked);
        assertFalse(d1.legacyMigrated);

        // 纯净原版 Module-Shop 2.0.1 存档（无 treasury / blackMarket / career）
        CompoundTag vanillaShop = new CompoundTag();
        CompoundTag inner = new CompoundTag();
        inner.putLong("catalogRevision", 5L);
        vanillaShop.put("data", inner);
        EcoSavedData d2 = new EcoSavedData();
        LegacyEcoMigrator.MigrationResult noEco = LegacyEcoMigrator.migrateFromLegacyRoot(vanillaShop, d2, false);
        assertEquals(LegacyEcoMigrator.Status.NO_LEGACY_ECO_DATA, noEco.status());
        assertFalse(d2.legacyMigrated);

        // 备用根节点 professions.<uuid>
        UUID charlie = UUID.randomUUID();
        PlayerProfessionProfile p = new PlayerProfessionProfile();
        p.addXp("fishing", 1200L, null);
        CompoundTag alt = new CompoundTag();
        CompoundTag profs = new CompoundTag();
        profs.put(charlie.toString(), p.save());
        alt.put("professions", profs);

        EcoSavedData d3 = new EcoSavedData();
        LegacyEcoMigrator.MigrationResult altRes = LegacyEcoMigrator.migrateFromLegacyRoot(alt, d3, false);
        assertEquals(LegacyEcoMigrator.Status.MIGRATED, altRes.status());
        assertEquals(1, altRes.playerCareersMigrated());
        assertTrue(d3.careers.get(charlie).getLevel("fishing") > 1);
    }

    @Test
    @DisplayName("4. LegacyEcoMigrator 候选文件探测优先级：module_shop_eco_data.dat > module_shop_data.dat > module_shop.dat")
    void legacyWorldDataDirCandidatePriority(@TempDir Path worldDataDir) throws Exception {
        // 1) 当 module_shop_eco_data.dat 与 module_shop_data.dat 同时存在时，优先读取 Eco 2.8.1 主档 module_shop_eco_data.dat
        CompoundTag ecoDat = wrapTreasury(777_000L);
        CompoundTag mainDat = wrapTreasury(111_000L);
        Path ecoPath = worldDataDir.resolve("module_shop_eco_data.dat");
        Path mainPath = worldDataDir.resolve("module_shop_data.dat");
        NbtIo.writeCompressed(ecoDat, ecoPath.toFile());
        NbtIo.writeCompressed(mainDat, mainPath.toFile());
        byte[] ecoOrigBytes = Files.readAllBytes(ecoPath);

        EcoSavedData t1 = new EcoSavedData();
        LegacyEcoMigrator.MigrationResult r1 = LegacyEcoMigrator.migrateFromWorldDataDir(worldDataDir, t1, false);
        assertEquals(LegacyEcoMigrator.Status.MIGRATED, r1.status());
        assertEquals(777_000L, t1.treasury.balance);
        assertTrue(r1.detail().contains("source=module_shop_eco_data.dat"));
        assertArrayEquals(ecoOrigBytes, Files.readAllBytes(ecoPath), "module_shop_eco_data.dat 必须严格只读");

        // 2) 当 module_shop_eco_data.dat 不存在，且 module_shop_data.dat 包含 Eco 数据时，正确读取 module_shop_data.dat
        Files.delete(ecoPath);
        EcoSavedData t2 = new EcoSavedData();
        LegacyEcoMigrator.MigrationResult r2 = LegacyEcoMigrator.migrateFromWorldDataDir(worldDataDir, t2, false);
        assertEquals(LegacyEcoMigrator.Status.MIGRATED, r2.status());
        assertEquals(111_000L, t2.treasury.balance);
        assertTrue(r2.detail().contains("source=module_shop_data.dat"));

        // 3) 若 module_shop_data.dat 为纯净原版无 Eco 数据，继续向下探测 module_shop.dat
        CompoundTag plainMain = new CompoundTag();
        CompoundTag plainInner = new CompoundTag();
        plainInner.putLong("catalogRevision", 2L);
        plainMain.put("data", plainInner);
        NbtIo.writeCompressed(plainMain, mainPath.toFile());
        NbtIo.writeCompressed(wrapTreasury(333_000L), worldDataDir.resolve("module_shop.dat").toFile());

        EcoSavedData t3 = new EcoSavedData();
        LegacyEcoMigrator.MigrationResult r3 = LegacyEcoMigrator.migrateFromWorldDataDir(worldDataDir, t3, false);
        assertEquals(LegacyEcoMigrator.Status.MIGRATED, r3.status());
        assertEquals(333_000L, t3.treasury.balance);
        assertTrue(r3.detail().contains("source=module_shop.dat"));
    }

    private static CompoundTag wrapTreasury(long balance) {
        CompoundTag inner = new CompoundTag();
        inner.put("treasury", new ShopTreasury(balance, 500_000L).save());
        CompoundTag root = new CompoundTag();
        root.put("data", inner);
        return root;
    }
}
