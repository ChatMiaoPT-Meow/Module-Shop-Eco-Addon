package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.AdminExtensions;
import cn.autoforged.module_shop.api.client.HomeWidgets;
import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop_eco.network.EcoActionPayload;
import cn.autoforged.module_shop_eco.network.EcoSnapshotPayload;
import java.util.EnumSet;
import java.util.Locale;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/**
 * 严格仅客户端加载的 Fabric 26.3 UI 注册、断线清理与客户端辅助工具（绝不被服务端类引用）。
 */
public final class EcoClientBootstrap implements ClientModInitializer {
    private static volatile boolean uiInstalled;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(EcoSnapshotPayload.TYPE,
                (payload, ctx) -> EcoClientState.applySnapshot(payload));
        registerUi();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> EcoClientState.reset());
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
                ctx -> Minecraft.getInstance().gui.setScreen(new ProfessionConfigScreen(ctx.parentScreen()))
        );
        HomeWidgets.register(new EcoHomeWidget());
    }

    public static void sendToggleFocus() {
        if (Minecraft.getInstance().getConnection() != null) {
            ClientPlayNetworking.send(EcoActionPayload.simple(EcoActionPayload.Action.TOGGLE_FOCUS));
        }
    }

    public static void requestSync() {
        if (Minecraft.getInstance().getConnection() != null) {
            ClientPlayNetworking.send(EcoActionPayload.simple(EcoActionPayload.Action.REQUEST_SYNC));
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
