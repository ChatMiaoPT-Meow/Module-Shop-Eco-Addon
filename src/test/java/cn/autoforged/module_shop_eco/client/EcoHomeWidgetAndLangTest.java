package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgets;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * EcoHomeWidget 安全性/布局合规性测试 + 中英文语言文件 100% 键一致性回归校验。
 */
class EcoHomeWidgetAndLangTest {

    @AfterEach
    void cleanup() {
        HomeWidgets.unregister(EcoClientState.HOME_WIDGET_ID);
        EcoClientState.reset();
        EcoClientState.ecoEnabled = true;
        EcoClientState.profEnabled = true;
    }

    @Test
    @DisplayName("1. EcoHomeWidget 注册、可见性、布局尺寸与异常态安全汇总测试")
    void homeWidgetSafetyAndLayout() throws Exception {
        EcoHomeWidget widget = new EcoHomeWidget();
        assertTrue(widget.id().matches("[a-z0-9_]{1,48}"), "HomeWidget ID 必须符合规范");
        assertEquals(HomeWidget.Span.HALF, widget.span());
        assertEquals(java.util.EnumSet.of(HomeWidget.Size.SMALL, HomeWidget.Size.MEDIUM, HomeWidget.Size.LARGE),
                widget.supportedSizes());
        assertEquals(HomeWidget.Size.MEDIUM, widget.defaultSize());
        assertTrue(widget.hostDrawsCardChrome());
        float prefH = widget.preferredHeight(240.0F);
        assertTrue(prefH >= HomeWidgets.MIN_HEIGHT && prefH <= HomeWidgets.MAX_HEIGHT);

        // 可见性随 Eco / Profession 开关联动
        EcoClientState.ecoEnabled = false;
        EcoClientState.profEnabled = false;
        assertFalse(widget.isVisible());
        EcoClientState.ecoEnabled = true;
        assertTrue(widget.isVisible());

        // 极端/负值客户端缓存下汇总不抛异常且安全夹紧
        EcoClientState.focusMax = 0;
        EcoClientState.focusPoints = -50;
        EcoClientState.treasuryBalance = -100L;
        EcoClientState.treasuryHealth = -0.5D;
        EcoClientState.professions = List.of();
        EcoHomeWidget.Summary safe = EcoHomeWidget.currentSummary();
        assertEquals("—", safe.topProfessionLabel());
        assertEquals(0, safe.focusPoints());
        assertEquals(0.0F, safe.focusRatio(), 1e-6F);
        assertEquals(0L, safe.treasuryBalance());
        assertEquals(0, safe.healthPct());

        // 正常注册到公开 API HomeWidgets 并验证网格排布
        try (AutoCloseable handle = HomeWidgets.register(widget)) {
            assertTrue(HomeWidgets.hasRegistered());
            List<HomeWidget> visible = HomeWidgets.visible();
            assertTrue(visible.stream().anyMatch(w -> w.id().equals(widget.id())));
            HomeWidgets.LayoutResult layout = HomeWidgets.layout(visible, 0, 0, 320, 6);
            assertFalse(layout.placed().isEmpty());
            assertTrue(layout.totalHeight() >= HomeWidgets.MIN_HEIGHT);
        }
        assertTrue(HomeWidgets.visible().stream().noneMatch(w -> w.id().equals(widget.id())));
    }

    @Test
    @DisplayName("2. zh_cn.json 与 en_us.json 语言键 100% 对齐且无空值")
    void langKeyParity() throws Exception {
        Map<String, String> zh = loadLang("/assets/module_shop_eco/lang/zh_cn.json");
        Map<String, String> en = loadLang("/assets/module_shop_eco/lang/en_us.json");

        assertFalse(zh.isEmpty(), "zh_cn.json 不能为空");
        assertFalse(en.isEmpty(), "en_us.json 不能为空");

        Set<String> zhKeys = zh.keySet();
        Set<String> enKeys = en.keySet();
        assertEquals(zhKeys, enKeys, "zh_cn.json 与 en_us.json 必须保持 100% 键对齐");

        for (Map.Entry<String, String> e : zh.entrySet()) {
            assertNotNull(e.getValue(), "zh_cn 空值: " + e.getKey());
            assertFalse(e.getValue().isBlank(), "zh_cn 空白值: " + e.getKey());
        }
        for (Map.Entry<String, String> e : en.entrySet()) {
            assertNotNull(e.getValue(), "en_us 空值: " + e.getKey());
            assertFalse(e.getValue().isBlank(), "en_us 空白值: " + e.getKey());
        }
    }

    private static Map<String, String> loadLang(String resourcePath) throws Exception {
        Type mapType = new TypeToken<Map<String, String>>() {}.getType();
        try (InputStream in = EcoHomeWidgetAndLangTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "缺少语言文件: " + resourcePath);
            return new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), mapType);
        }
    }
}
