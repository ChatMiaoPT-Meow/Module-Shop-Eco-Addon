package cn.autoforged.module_shop_eco.data;

import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.EcoMod;
import com.mojang.serialization.DataResult;
import java.util.LinkedHashMap;
import java.util.Map;
import cn.autoforged.module_shop.api.ModuleShopApi;
import net.minecraft.util.datafix.DataFixTypes;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Module-Shop: Eco 独立持久化存档（{@code <world>/data/module_shop_eco.dat}）。
 *
 * <p>完全独立于主模组的 {@code module_shop.dat}，永不污染主模组存档结构。
 */
public final class EcoSavedData extends SavedData {
    public static final String DATA_NAME = "module_shop_eco";
    public static final int SCHEMA_VERSION = 1;

    private static volatile MinecraftServer activeServer;

    public static void setActiveServer(MinecraftServer server) {
        activeServer = server;
    }

    private static final SavedDataType<EcoSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(EcoMod.MODID, DATA_NAME),
            EcoSavedData::new,
            CompoundTag.CODEC.flatXmap(tag -> {
                try {
                    MinecraftServer srv = activeServer != null ? activeServer : ModuleShopApi.server();
                    HolderLookup.Provider regs = srv == null ? null : srv.registryAccess();
                    return DataResult.success(load(tag, regs));
                } catch (RuntimeException ex) {
                    return DataResult.error(() -> "Invalid module_shop_eco data: " + ex);
                }
            }, data -> {
                try {
                    MinecraftServer srv = activeServer != null ? activeServer : ModuleShopApi.server();
                    HolderLookup.Provider regs = srv == null ? null : srv.registryAccess();
                    return DataResult.success(data.save(new CompoundTag(), regs));
                } catch (RuntimeException ex) {
                    return DataResult.error(() -> "Cannot encode module_shop_eco data: " + ex);
                }
            }),
            DataFixTypes.LEVEL);

    public ShopTreasury treasury;
    public final Map<String, BlackMarketBucket> blackMarket = new LinkedHashMap<>();
    public final Map<UUID, PlayerProfessionProfile> careers = new LinkedHashMap<>();
    /** 按购物城商品稳定 entryId 记录的供需模式覆盖（未配置时按 EcoConfig 默认策略决定）。 */
    public final Map<String, SupplyMode> mallSupplyModes = new LinkedHashMap<>();
    public long lastBlackMarketDecayDay = Long.MIN_VALUE;

    /** 是否已执行过旧版 Eco 2.8.1（module_shop.dat）幂等迁移检测。 */
    public boolean legacyMigrationChecked = false;
    public boolean legacyMigrated = false;
    public String legacyMigrationSummary = "";

    public EcoSavedData() {
        this.treasury = new ShopTreasury(
                EcoConfig.treasuryInitialReserve(),
                EcoConfig.treasuryTargetReserve()
        );
    }

    public static EcoSavedData get(MinecraftServer server) {
        activeServer = server;
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public PlayerProfessionProfile career(UUID playerId) {
        return careers.computeIfAbsent(playerId, id -> new PlayerProfessionProfile());
    }

    public PlayerProfessionProfile careerIfPresent(UUID playerId) {
        return playerId == null ? null : careers.get(playerId);
    }

    public SupplyMode supplyModeFor(String entryId, boolean unlimited, boolean personalStock) {
        if (unlimited || personalStock) {
            return SupplyMode.STATIC;
        }
        if (entryId != null && !entryId.isBlank()) {
            SupplyMode override = mallSupplyModes.get(entryId);
            if (override != null) {
                return override;
            }
        }
        return EcoConfig.dynamicMallPricingForLimitedItems() ? SupplyMode.PLAYER_POOL : SupplyMode.STATIC;
    }

    public void setSupplyMode(String entryId, SupplyMode mode) {
        if (entryId == null || entryId.isBlank()) {
            return;
        }
        if (mode == null) {
            mallSupplyModes.remove(entryId);
        } else {
            mallSupplyModes.put(entryId, mode);
        }
        setDirty();
    }

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("schemaVersion", SCHEMA_VERSION);
        tag.put("treasury", treasury.save());

        CompoundTag bmTag = new CompoundTag();
        for (Map.Entry<String, BlackMarketBucket> e : blackMarket.entrySet()) {
            if (e.getKey() != null && !e.getKey().isEmpty() && e.getValue() != null) {
                bmTag.put(e.getKey(), e.getValue().save());
            }
        }
        tag.put("blackMarket", bmTag);

        CompoundTag careersTag = new CompoundTag();
        for (Map.Entry<UUID, PlayerProfessionProfile> e : careers.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                careersTag.put(e.getKey().toString(), e.getValue().save());
            }
        }
        tag.put("careers", careersTag);

        CompoundTag modesTag = new CompoundTag();
        for (Map.Entry<String, SupplyMode> e : mallSupplyModes.entrySet()) {
            if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null) {
                modesTag.putString(e.getKey(), e.getValue().id());
            }
        }
        tag.put("mallSupplyModes", modesTag);

        tag.putLong("lastBlackMarketDecayDay", lastBlackMarketDecayDay);
        tag.putBoolean("legacyMigrationChecked", legacyMigrationChecked);
        tag.putBoolean("legacyMigrated", legacyMigrated);
        if (legacyMigrationSummary != null && !legacyMigrationSummary.isEmpty()) {
            tag.putString("legacyMigrationSummary", legacyMigrationSummary);
        }
        return tag;
    }

    public static EcoSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        EcoSavedData data = new EcoSavedData();
        if (tag == null || tag.isEmpty()) {
            return data;
        }
        long defInit = EcoConfig.treasuryInitialReserve();
        long defTarget = EcoConfig.treasuryTargetReserve();
        int defCap = EcoConfig.blackMarketDefaultCap();

        if (tag.contains("treasury")) {
            data.treasury = ShopTreasury.load(tag.getCompoundOrEmpty("treasury"), defInit, defTarget);
        }
        if (tag.contains("blackMarket")) {
            CompoundTag bmTag = tag.getCompoundOrEmpty("blackMarket");
            for (String key : bmTag.keySet()) {
                data.blackMarket.put(key, BlackMarketBucket.load(bmTag.getCompoundOrEmpty(key), defCap));
            }
        }
        if (tag.contains("careers")) {
            CompoundTag careersTag = tag.getCompoundOrEmpty("careers");
            for (String key : careersTag.keySet()) {
                try {
                    UUID id = UUID.fromString(key);
                    data.careers.put(id, PlayerProfessionProfile.load(careersTag.getCompoundOrEmpty(key)));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        if (tag.contains("mallSupplyModes")) {
            CompoundTag modesTag = tag.getCompoundOrEmpty("mallSupplyModes");
            for (String key : modesTag.keySet()) {
                SupplyMode mode = SupplyMode.byId(modesTag.getStringOr(key, ""), null);
                if (mode != null) {
                    data.mallSupplyModes.put(key, mode);
                }
            }
        }
        data.lastBlackMarketDecayDay = tag.getLongOr("lastBlackMarketDecayDay", Long.MIN_VALUE);
        data.legacyMigrationChecked = tag.getBooleanOr("legacyMigrationChecked", false);
        data.legacyMigrated = tag.getBooleanOr("legacyMigrated", false);
        data.legacyMigrationSummary = tag.getStringOr("legacyMigrationSummary", "");
        return data;
    }
}
