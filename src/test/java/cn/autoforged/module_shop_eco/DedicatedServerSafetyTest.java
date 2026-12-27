package cn.autoforged.module_shop_eco;

import cn.autoforged.module_shop_eco.client.EcoClientState;
import cn.autoforged.module_shop_eco.network.EcoNetwork;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 专用服务端（Dedicated Server）零客户端类引用守卫：
 * 扫描服务端必载类的字节码常量池，确保绝不包含 {@code net/minecraft/client/}、
 * {@code net/minecraftforge/client/} 或 {@code cn/autoforged/module_shop/api/client/} 引用。
 */
class DedicatedServerSafetyTest {
    private static final List<String> FORBIDDEN_CLIENT_PREFIXES = List.of(
            "net/minecraft/client/",
            "net/minecraftforge/client/",
            "net/neoforged/neoforge/client/",
            "cn/autoforged/module_shop/api/client/",
            "cn/autoforged/module_shop_eco/client/EcoClientBootstrap",
            "cn/autoforged/module_shop_eco/client/ProfessionPage",
            "cn/autoforged/module_shop_eco/client/ProfessionConfigScreen",
            "cn/autoforged/module_shop_eco/client/ProfessionFallbackScreen",
            "cn/autoforged/module_shop_eco/client/EcoHomeWidget"
    );

    @Test
    @DisplayName("服务端加载类（EcoMod / EcoNetwork / EcoClientState）字节码零客户端类引用")
    void serverClassesHaveZeroClientBytecodeRefs() throws Exception {
        List<Class<?>> serverClasses = List.of(
                EcoMod.class,
                EcoNetwork.class,
                EcoClientState.class,
                EcoClientState.ProfessionView.class
        );
        for (Class<?> cls : serverClasses) {
            String res = "/" + cls.getName().replace('.', '/') + ".class";
            try (InputStream in = cls.getResourceAsStream(res)) {
                assertNotNull(in, "无法读取类字节码: " + res);
                String raw = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
                for (String forbidden : FORBIDDEN_CLIENT_PREFIXES) {
                    assertFalse(raw.contains(forbidden),
                            cls.getName() + " 字节码包含禁用客户端引用: " + forbidden);
                }
            }
        }
    }
}
