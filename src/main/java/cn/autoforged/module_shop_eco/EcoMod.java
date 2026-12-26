package cn.autoforged.module_shop_eco;

import cn.autoforged.module_shop_eco.client.EcoClientState;
import cn.autoforged.module_shop_eco.command.EcoCommands;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.LegacyEcoMigrator;
import cn.autoforged.module_shop_eco.eco.ClearingHouse;
import cn.autoforged.module_shop_eco.eco.profession.PlacedBlockTracker;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionBehaviorListeners;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import cn.autoforged.module_shop_eco.network.EcoNetwork;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Module-Shop: Eco v3.0.0 独立官方附属入口（{@code modid = "module_shop_eco"}）。
 *
 * <p>100% 构建在 Module-Shop 2.1.0+ 公开 MIT API 1.9.0 之上，与主模组零 modid 冲突、零内部类耦合。
 */
@Mod(EcoMod.MODID)
public final class EcoMod {
    public static final String MODID = "module_shop_eco";

    private static int tickCounter;

    public EcoMod(IEventBus modBus, ModContainer container, Dist dist) {
        container.registerConfig(ModConfig.Type.COMMON, EcoConfig.SPEC, "module_shop_eco-common.toml");
        modBus.addListener(EcoNetwork::register);
        modBus.addListener((FMLCommonSetupEvent e) -> e.enqueueWork(ClearingHouse::registerHooks));

        NeoForge.EVENT_BUS.addListener(EcoMod::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(EcoMod::onServerStarted);
        NeoForge.EVENT_BUS.addListener(EcoMod::onServerStopping);
        NeoForge.EVENT_BUS.addListener(EcoMod::onServerTick);
        NeoForge.EVENT_BUS.addListener(EcoMod::onPlayerLoggedIn);

        if (dist == Dist.CLIENT) {
            EcoClientState.install(modBus);
        }
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        EcoCommands.register(event.getDispatcher());
    }

    private static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        tickCounter = 0;
        ProfessionConfig.reload();
        QualityEvaluator.reloadConfig();
        ProfessionBehaviorListeners.registerOptionalModHooks();
        PlacedBlockTracker.clearAll();
        ProfessionBehaviorListeners.clearTransientCaches();
        LegacyEcoMigrator.migrateOnServerStart(server);
        ClearingHouse.registerHooks();
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        PlacedBlockTracker.clearAll();
        ProfessionBehaviorListeners.clearTransientCaches();
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        tickCounter++;
        if (tickCounter % 20 == 0) {
            MinecraftServer server = event.getServer();
            ClearingHouse.tickBlackMarketDaily(server, EcoSavedData.get(server));
        }
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            EcoNetwork.syncPlayer(sp);
        }
    }
}
