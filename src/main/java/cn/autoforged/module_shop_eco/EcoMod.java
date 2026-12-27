package cn.autoforged.module_shop_eco;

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
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * Module-Shop: Eco v3.0.0 独立官方附属入口（Forge 1.20.1，{@code modid = "module_shop_eco"}）。
 *
 * <p>100% 构建在 Module-Shop 2.1.0+ 公开 MIT API 1.9.0 之上，与主模组零 modid 冲突、零内部类耦合。
 * 客户端 UI 注册与客户端事件由仅在 {@code Dist.CLIENT} 加载的 {@code EcoClientBootstrap} 独立托管，
 * 确保本类与网络层在专用服务器（Dedicated Server）上零客户端类字节码引用。
 */
@Mod(EcoMod.MODID)
public final class EcoMod {
    public static final String MODID = "module_shop_eco";

    private static int tickCounter;

    public EcoMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, EcoConfig.SPEC, "module_shop_eco-common.toml");
        EcoNetwork.register();

        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener((FMLCommonSetupEvent e) -> e.enqueueWork(ClearingHouse::registerHooks));

        MinecraftForge.EVENT_BUS.addListener(EcoMod::onRegisterCommands);
        MinecraftForge.EVENT_BUS.addListener(EcoMod::onServerStarted);
        MinecraftForge.EVENT_BUS.addListener(EcoMod::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(EcoMod::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(EcoMod::onPlayerLoggedIn);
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

    private static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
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
