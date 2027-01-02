package cn.autoforged.module_shop_eco;

import cn.autoforged.module_shop_eco.command.EcoCommands;
import cn.autoforged.module_shop_eco.config.EcoPlatform;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.LegacyEcoMigrator;
import cn.autoforged.module_shop_eco.eco.ClearingHouse;
import cn.autoforged.module_shop_eco.eco.profession.PlacedBlockTracker;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionBehaviorListeners;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import cn.autoforged.module_shop_eco.network.EcoNetwork;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;

/**
 * Module-Shop: Eco v3.0.1 独立官方附属入口（Fabric 26.3，{@code modid = "module_shop_eco"}）。
 */
public final class EcoMod implements ModInitializer {
    public static final String MODID = "module_shop_eco";

    private static int tickCounter;

    @Override
    public void onInitialize() {
        // Trigger initial TOML load/create in config/module_shop_eco-common.toml
        EcoConfig.SPEC.file();
        EcoNetwork.registerCommon();
        ClearingHouse.registerHooks();
        ProfessionBehaviorListeners.register();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                EcoCommands.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            EcoPlatform.setCurrentServer(server);
            EcoSavedData.setActiveServer(server);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(EcoMod::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(EcoMod::onServerStopping);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            EcoPlatform.setCurrentServer(null);
            EcoSavedData.setActiveServer(null);
        });
        ServerTickEvents.END_SERVER_TICK.register(EcoMod::onServerTick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                EcoNetwork.syncPlayer(handler.player));
    }

    private static void onServerStarted(MinecraftServer server) {
        EcoPlatform.setCurrentServer(server);
        EcoSavedData.setActiveServer(server);
        tickCounter = 0;
        ProfessionConfig.reload();
        QualityEvaluator.reloadConfig();
        ProfessionBehaviorListeners.registerOptionalModHooks();
        PlacedBlockTracker.clearAll();
        ProfessionBehaviorListeners.clearTransientCaches();
        LegacyEcoMigrator.migrateOnServerStart(server);
        ClearingHouse.registerHooks();
    }

    private static void onServerStopping(MinecraftServer server) {
        PlacedBlockTracker.clearAll();
        ProfessionBehaviorListeners.clearTransientCaches();
    }

    private static void onServerTick(MinecraftServer server) {
        tickCounter++;
        if (tickCounter % 20 == 0) {
            ClearingHouse.tickBlackMarketDaily(server, EcoSavedData.get(server));
        }
    }
}
