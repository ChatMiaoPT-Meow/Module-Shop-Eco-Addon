package cn.autoforged.module_shop_eco.data;

import cn.autoforged.module_shop_eco.EcoConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 旧版独立分叉 {@code Module-Shop Eco 2.8.1} 存档无损幂等迁移器。
 *
 * <p>当服务器从旧版 {@code Module-Shop Eco 2.8.1} 升级到「官方 {@code Module-Shop 2.1.0} + 独立附属 {@code Module-Shop-Eco 3.0.0}」时：
 * <ul>
 *   <li>以<b>严格只读</b>方式按优先级依次探测世界目录：
 *       {@code data/module_shop_eco_data.dat} → {@code data/module_shop_data.dat} → {@code data/module_shop.dat}
 *       （绝不修改或回写任何旧档文件）；</li>
 *   <li>自动提取首个包含旧版 Eco 数据的文件中的 {@code treasury}、{@code blackMarket}、{@code lastBlackMarketDecayDay}、
 *       {@code accounts.<uuid>.career}（及备用 {@code professions} 节点）、{@code accounts.<uuid>.exchangeDay/exchangeToday}
 *       以及 {@code mallPool} 中的 {@code supplyMode} 映射；</li>
 *   <li>幂等写入 {@link EcoSavedData}（{@code data/module_shop_eco.dat}），重复调用绝不覆盖新进度或重复叠加国库余额。</li>
 * </ul>
 */
public final class LegacyEcoMigrator {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_eco/migrator");

    /** 旧版存档探测优先级：Eco 2.8.1 主档 -> Module-Shop 2.x 主档 -> 历史兜底档。 */
    public static final List<String> LEGACY_FILE_CANDIDATES = List.of(
            "module_shop_eco_data.dat",
            "module_shop_data.dat",
            "module_shop.dat"
    );

    public enum Status {
        MIGRATED,
        ALREADY_MIGRATED,
        NO_LEGACY_FILE,
        NO_LEGACY_ECO_DATA,
        FAILED
    }

    public record MigrationResult(
            Status status,
            boolean treasuryMigrated,
            int blackMarketBucketsMigrated,
            int playerCareersMigrated,
            int mallSupplyModesMigrated,
            String detail
    ) {
        public boolean changed() {
            return status == Status.MIGRATED;
        }
    }

    private LegacyEcoMigrator() {
    }

    /** 服务端启动时自动检测一次（严格只读旧档，幂等）。 */
    public static MigrationResult migrateOnServerStart(MinecraftServer server) {
        if (server == null) {
            return new MigrationResult(Status.NO_LEGACY_FILE, false, 0, 0, 0, "server=null");
        }
        EcoSavedData target = EcoSavedData.get(server);
        if (target.legacyMigrated || target.legacyMigrationChecked) {
            return new MigrationResult(
                    target.legacyMigrated ? Status.ALREADY_MIGRATED : Status.NO_LEGACY_ECO_DATA,
                    false, 0, 0, 0, target.legacyMigrationSummary);
        }
        Path dataDir = resolveWorldDataDir(server);
        MigrationResult res = migrateFromWorldDataDir(dataDir, target, false);
        if (res.status() == Status.MIGRATED) {
            LOG.info("[ModuleShop-Eco] 已完成旧版 Eco 2.8.1 存档无损迁移：{}", res.detail());
        } else if (res.status() == Status.FAILED) {
            LOG.warn("[ModuleShop-Eco] 检测旧版 Eco 2.8.1 存档时发生异常（不影响正常运行）：{}", res.detail());
        }
        return res;
    }

    /** 管理员手动执行迁移（{@code force=true} 可强制重新从只读旧档补迁）。 */
    public static MigrationResult migrateManual(MinecraftServer server, boolean force) {
        EcoSavedData target = EcoSavedData.get(server);
        return migrateFromWorldDataDir(resolveWorldDataDir(server), target, force);
    }

    public static Path resolveWorldDataDir(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data");
    }

    /** 返回首个存在的旧版候选存档路径（按 {@link #LEGACY_FILE_CANDIDATES} 顺序），都不存在则返回默认 Eco 2.8.1 路径。 */
    public static Path resolveLegacyShopDat(MinecraftServer server) {
        Path dataDir = resolveWorldDataDir(server);
        for (String name : LEGACY_FILE_CANDIDATES) {
            Path candidate = dataDir.resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return dataDir.resolve(LEGACY_FILE_CANDIDATES.get(0));
    }

    /**
     * 按优先级探测世界 {@code data/} 目录下的全部候选旧档，从首个包含旧版 Eco 数据的文件执行无损迁移。
     * 仅在所有候选文件均探测完毕后才持久化 {@code legacyMigrationChecked = true}。
     */
    public static MigrationResult migrateFromWorldDataDir(Path worldDataDir, EcoSavedData target, boolean force) {
        if (target == null) {
            return new MigrationResult(Status.FAILED, false, 0, 0, 0, "target EcoSavedData is null");
        }
        if (target.legacyMigrated && !force) {
            return new MigrationResult(Status.ALREADY_MIGRATED, false, 0, 0, 0, target.legacyMigrationSummary);
        }
        if (worldDataDir == null || !Files.isDirectory(worldDataDir)) {
            target.legacyMigrationChecked = true;
            target.setDirty();
            return new MigrationResult(Status.NO_LEGACY_FILE, false, 0, 0, 0,
                    worldDataDir == null ? "null dir" : worldDataDir.toString());
        }

        // 若存在旧版 Eco 2.8.1 主档 module_shop_eco_data.dat 而尚无官方 Module-Shop 2.x 的 module_shop_data.dat，
        // 主动向腐竹输出清晰提示（提醒可按需把旧档同步给主模组继承玩家余额/商城池）
        Path ecoLegacy = worldDataDir.resolve("module_shop_eco_data.dat");
        Path mainShopDat = worldDataDir.resolve("module_shop_data.dat");
        if (Files.isRegularFile(ecoLegacy) && !Files.isRegularFile(mainShopDat)) {
            LOG.warn("[ModuleShop-Eco] 检测到旧版 Eco 2.8.1 存档 data/module_shop_eco_data.dat，但尚未检测到官方主模组存档 data/module_shop_data.dat。"
                    + "本附属已自动只读迁移国库/黑市/职业数据；如需同时继承旧版玩家星币余额与商店商品池，请在停服后将 data/module_shop_eco_data.dat 复制一份为 data/module_shop_data.dat。");
        }

        boolean sawAnyFile = false;
        MigrationResult lastFailure = null;
        for (String fileName : LEGACY_FILE_CANDIDATES) {
            Path candidate = worldDataDir.resolve(fileName);
            if (!Files.isRegularFile(candidate)) {
                continue;
            }
            sawAnyFile = true;
            MigrationResult res = migrateFromFileInternal(candidate, target, force, false);
            if (res.status() == Status.MIGRATED) {
                String enriched = "source=" + fileName + ", " + res.detail();
                target.legacyMigrationSummary = enriched;
                target.setDirty();
                return new MigrationResult(Status.MIGRATED, res.treasuryMigrated(),
                        res.blackMarketBucketsMigrated(), res.playerCareersMigrated(),
                        res.mallSupplyModesMigrated(), enriched);
            }
            if (res.status() == Status.FAILED) {
                lastFailure = res;
            }
        }

        if (lastFailure != null) {
            return lastFailure;
        }
        target.legacyMigrationChecked = true;
        target.setDirty();
        if (!sawAnyFile) {
            return new MigrationResult(Status.NO_LEGACY_FILE, false, 0, 0, 0,
                    "checked " + String.join(", ", LEGACY_FILE_CANDIDATES) + " in " + worldDataDir);
        }
        return new MigrationResult(Status.NO_LEGACY_ECO_DATA, false, 0, 0, 0,
                "no legacy Eco compounds found in " + worldDataDir);
    }

    /** 从指定路径的旧版 {@code .dat} 文件（严格只读）迁移至 {@code target}。 */
    public static MigrationResult migrateFromFile(Path legacyDatFile, EcoSavedData target, boolean force) {
        return migrateFromFileInternal(legacyDatFile, target, force, true);
    }

    private static MigrationResult migrateFromFileInternal(Path legacyDatFile, EcoSavedData target,
                                                           boolean force, boolean markCheckedOnMiss) {
        if (target == null) {
            return new MigrationResult(Status.FAILED, false, 0, 0, 0, "target EcoSavedData is null");
        }
        if (target.legacyMigrated && !force) {
            return new MigrationResult(Status.ALREADY_MIGRATED, false, 0, 0, 0, target.legacyMigrationSummary);
        }
        if (legacyDatFile == null || !Files.isRegularFile(legacyDatFile)) {
            if (markCheckedOnMiss) {
                target.legacyMigrationChecked = true;
                target.setDirty();
            }
            return new MigrationResult(Status.NO_LEGACY_FILE, false, 0, 0, 0,
                    legacyDatFile == null ? "null path" : legacyDatFile.toString());
        }
        try {
            CompoundTag fileRoot = NbtIo.readCompressed(legacyDatFile, NbtAccounter.unlimitedHeap());
            return migrateFromLegacyRootInternal(fileRoot, target, force, markCheckedOnMiss);
        } catch (Exception ex) {
            return new MigrationResult(Status.FAILED, false, 0, 0, 0, ex.getMessage());
        }
    }

    /**
     * 纯 NBT 层无损迁移入口（同时支持 SavedData 外层包装的 {@code root.data} 或直接传入内部 {@code data} CompoundTag，便于 JUnit 单测）。
     */
    public static MigrationResult migrateFromLegacyRoot(CompoundTag legacyRoot, EcoSavedData target, boolean force) {
        return migrateFromLegacyRootInternal(legacyRoot, target, force, true);
    }

    private static MigrationResult migrateFromLegacyRootInternal(CompoundTag legacyRoot, EcoSavedData target,
                                                                 boolean force, boolean markCheckedOnMiss) {
        if (target == null) {
            return new MigrationResult(Status.FAILED, false, 0, 0, 0, "target is null");
        }
        if (target.legacyMigrated && !force) {
            return new MigrationResult(Status.ALREADY_MIGRATED, false, 0, 0, 0, target.legacyMigrationSummary);
        }
        if (legacyRoot == null || legacyRoot.isEmpty()) {
            if (markCheckedOnMiss) {
                target.legacyMigrationChecked = true;
                target.setDirty();
            }
            return new MigrationResult(Status.NO_LEGACY_ECO_DATA, false, 0, 0, 0, "empty nbt");
        }

        CompoundTag dataTag = legacyRoot.contains("data", Tag.TAG_COMPOUND)
                ? legacyRoot.getCompound("data")
                : legacyRoot;

        boolean hasTreasury = dataTag.contains("treasury", Tag.TAG_COMPOUND)
                && !dataTag.getCompound("treasury").isEmpty();
        boolean hasBlackMarket = dataTag.contains("blackMarket", Tag.TAG_COMPOUND)
                && !dataTag.getCompound("blackMarket").isEmpty();
        boolean hasRootProfs = dataTag.contains("professions", Tag.TAG_COMPOUND)
                && !dataTag.getCompound("professions").isEmpty();
        boolean hasAccountCareers = hasAnyAccountCareer(dataTag);
        boolean hasSupplyModes = hasAnyMallSupplyMode(dataTag);

        if (!hasTreasury && !hasBlackMarket && !hasRootProfs && !hasAccountCareers && !hasSupplyModes) {
            if (markCheckedOnMiss) {
                target.legacyMigrationChecked = true;
                target.setDirty();
            }
            return new MigrationResult(Status.NO_LEGACY_ECO_DATA, false, 0, 0, 0,
                    "no legacy Eco 2.8.1 compounds found");
        }

        boolean treasuryMigrated = false;
        if (hasTreasury) {
            target.treasury = ShopTreasury.load(
                    dataTag.getCompound("treasury"),
                    EcoConfig.treasuryInitialReserve(),
                    EcoConfig.treasuryTargetReserve()
            );
            treasuryMigrated = true;
        }

        int bucketsMigrated = 0;
        if (hasBlackMarket) {
            int defCap = EcoConfig.blackMarketDefaultCap();
            CompoundTag bmTag = dataTag.getCompound("blackMarket");
            for (String key : bmTag.getAllKeys()) {
                if (key == null || key.isEmpty()) {
                    continue;
                }
                if (force || !target.blackMarket.containsKey(key)) {
                    target.blackMarket.put(key, BlackMarketBucket.load(bmTag.getCompound(key), defCap));
                    bucketsMigrated++;
                }
            }
        }
        if (dataTag.contains("lastBlackMarketDecayDay")) {
            long legacyDay = dataTag.getLong("lastBlackMarketDecayDay");
            if (force || target.lastBlackMarketDecayDay == Long.MIN_VALUE) {
                target.lastBlackMarketDecayDay = legacyDay;
            }
        }

        int careersMigrated = 0;
        if (dataTag.contains("accounts", Tag.TAG_COMPOUND)) {
            CompoundTag accountsTag = dataTag.getCompound("accounts");
            for (String key : accountsTag.getAllKeys()) {
                UUID uuid = tryParseUuid(key);
                if (uuid == null) {
                    continue;
                }
                CompoundTag acctTag = accountsTag.getCompound(key);
                if (!acctTag.contains("career", Tag.TAG_COMPOUND)) {
                    continue;
                }
                CompoundTag careerTag = acctTag.getCompound("career");
                if (careerTag.isEmpty()) {
                    continue;
                }
                if (force || !target.careers.containsKey(uuid)) {
                    PlayerProfessionProfile profile = PlayerProfessionProfile.load(careerTag);
                    if (acctTag.contains("exchangeDay")) {
                        profile.exchangeDay = acctTag.getLong("exchangeDay");
                    }
                    if (acctTag.contains("exchangeToday")) {
                        profile.exchangeToday = Math.max(0L, acctTag.getLong("exchangeToday"));
                    }
                    target.careers.put(uuid, profile);
                    careersMigrated++;
                }
            }
        }
        if (hasRootProfs) {
            CompoundTag profsTag = dataTag.getCompound("professions");
            for (String key : profsTag.getAllKeys()) {
                UUID uuid = tryParseUuid(key);
                if (uuid == null) {
                    continue;
                }
                if (force || !target.careers.containsKey(uuid)) {
                    target.careers.put(uuid, PlayerProfessionProfile.load(profsTag.getCompound(key)));
                    careersMigrated++;
                }
            }
        }

        int supplyModesMigrated = 0;
        if (dataTag.contains("mallPool", Tag.TAG_LIST)) {
            ListTag mallList = dataTag.getList("mallPool", Tag.TAG_COMPOUND);
            for (int i = 0; i < mallList.size(); i++) {
                CompoundTag itemTag = mallList.getCompound(i);
                String entryId = itemTag.getString("entryId");
                String rawMode = itemTag.getString("supplyMode");
                if (!entryId.isBlank() && !rawMode.isBlank()) {
                    SupplyMode mode = SupplyMode.byId(rawMode, null);
                    if (mode != null && (force || !target.mallSupplyModes.containsKey(entryId))) {
                        target.mallSupplyModes.put(entryId, mode);
                        supplyModesMigrated++;
                    }
                }
            }
        }

        String summary = String.format(
                "treasury=%s(bal=%d), buckets=%d, careers=%d, supplyModes=%d",
                treasuryMigrated, target.treasury.balance, bucketsMigrated, careersMigrated, supplyModesMigrated);
        target.legacyMigrationChecked = true;
        target.legacyMigrated = true;
        target.legacyMigrationSummary = summary;
        target.setDirty();

        return new MigrationResult(Status.MIGRATED, treasuryMigrated, bucketsMigrated,
                careersMigrated, supplyModesMigrated, summary);
    }

    private static boolean hasAnyAccountCareer(CompoundTag dataTag) {
        if (!dataTag.contains("accounts", Tag.TAG_COMPOUND)) {
            return false;
        }
        CompoundTag accounts = dataTag.getCompound("accounts");
        for (String k : accounts.getAllKeys()) {
            CompoundTag acct = accounts.getCompound(k);
            if (acct.contains("career", Tag.TAG_COMPOUND) && !acct.getCompound("career").isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyMallSupplyMode(CompoundTag dataTag) {
        if (!dataTag.contains("mallPool", Tag.TAG_LIST)) {
            return false;
        }
        ListTag list = dataTag.getList("mallPool", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.getString("entryId").isBlank() && !item.getString("supplyMode").isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static UUID tryParseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
