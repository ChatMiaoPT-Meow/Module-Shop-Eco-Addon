package cn.autoforged.module_shop_eco.config;

import java.nio.file.Path;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.server.MinecraftServer;

/**
 * Module-Shop 与 Fabric Loader 之间的轻量平台桥接层。
 *
 * <p>集中替代原 NeoForge 版本的 {@code FMLPaths / FMLEnvironment / ModList / ServerLifecycleHooks}，
 * 并对未启动 FabricLoader 的离线 JUnit 单测环境做安全回退。</p>
 */
public final class EcoPlatform {
    private static volatile MinecraftServer currentServer;

    private EcoPlatform() {
    }

    public static boolean isLoaderAvailable() {
        try {
            return FabricLoader.getInstance() != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Path configDir() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader != null) {
                return loader.getConfigDir();
            }
        } catch (Throwable ignored) {
        }
        return Path.of("config");
    }

    public static boolean isClient() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            return loader != null && loader.getEnvironmentType() == EnvType.CLIENT;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isModLoaded(String modId) {
        if (modId == null || modId.isEmpty()) {
            return false;
        }
        try {
            FabricLoader loader = FabricLoader.getInstance();
            return loader != null && loader.isModLoaded(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String modDisplayName(String modId) {
        if (modId == null || modId.isEmpty()) {
            return "";
        }
        try {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader != null) {
                return loader.getModContainer(modId)
                        .map(EcoPlatform::displayName)
                        .orElse(modId);
            }
        } catch (Throwable ignored) {
        }
        return modId;
    }

    public static String modVersion(String modId) {
        if (modId == null || modId.isEmpty()) {
            return "";
        }
        try {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader != null) {
                return loader.getModContainer(modId)
                        .map(container -> container.getMetadata().getVersion().getFriendlyString())
                        .orElse("");
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String displayName(ModContainer container) {
        String name = container.getMetadata().getName();
        return name == null || name.isEmpty() ? container.getMetadata().getId() : name;
    }

    public static MinecraftServer currentServer() {
        return currentServer;
    }

    public static void setCurrentServer(MinecraftServer server) {
        currentServer = server;
    }
}
