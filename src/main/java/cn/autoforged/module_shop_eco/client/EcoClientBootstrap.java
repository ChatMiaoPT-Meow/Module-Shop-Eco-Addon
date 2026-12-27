package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.AdminExtensions;
import cn.autoforged.module_shop.api.client.HomeWidgets;
import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop_eco.EcoMod;
import cn.autoforged.module_shop_eco.network.EcoActionPayload;
import cn.autoforged.module_shop_eco.network.EcoNetwork;
import java.util.EnumSet;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * 严格仅客户端加载的 UI 注册、断线清理与客户端辅助工具（绝不被服务端类引用）。
 */
@Mod.EventBusSubscriber(modid = EcoMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class EcoClientBootstrap {
    private static volatile boolean uiInstalled;

    private EcoClientBootstrap() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(EcoClientBootstrap::registerUi);
    }

    @Mod.EventBusSubscriber(modid = EcoMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static final class ForgeEvents {
        private ForgeEvents() {
        }

        @SubscribeEvent
        public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            EcoClientState.reset();
        }
    }

    private static synchronized void registerUi() {
        if (uiInstalled) {
            return;
        }
        uiInstalled = true;
        ShopModules.registerPage(
                EcoClientState.MODULE_ID,
                () -> Component.translatable("tab.module_shop_eco.profession"),
                ProfessionPage::new,
                ProfessionFallbackScreen::new
        );
        AdminExtensions.registerAdminAction(
                EcoClientState.ADMIN_ACTION_ID,
                () -> Component.translatable("gui.module_shop_eco.profession.config_btn"),
                EnumSet.allOf(AdminExtensions.AdminMode.class),
                ctx -> Minecraft.getInstance().setScreen(new ProfessionConfigScreen(ctx.parentScreen()))
        );
        HomeWidgets.register(new EcoHomeWidget());
    }

    public static void sendToggleFocus() {
        if (Minecraft.getInstance().getConnection() != null) {
            EcoNetwork.sendToServer(EcoActionPayload.simple(EcoActionPayload.Action.TOGGLE_FOCUS));
        }
    }

    public static void requestSync() {
        if (Minecraft.getInstance().getConnection() != null) {
            EcoNetwork.sendToServer(EcoActionPayload.simple(EcoActionPayload.Action.REQUEST_SYNC));
        }
    }

    public static void playClickSound() {
        try {
            Minecraft.getInstance().getSoundManager().play(
                    SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        } catch (Throwable ignored) {
        }
    }

    public static boolean isZhClient() {
        try {
            String code = Minecraft.getInstance().getLanguageManager().getSelected();
            return code != null && code.toLowerCase(Locale.ROOT).startsWith("zh");
        } catch (Throwable ignored) {
            return true;
        }
    }
}
