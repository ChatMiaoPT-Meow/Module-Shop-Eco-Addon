package cn.autoforged.module_shop_eco.network;

/**
 * 客户端 -> 服务端操作包（专注精销开关、请求刷新快照、管理员保存职业专精配置）。
 */
public record EcoActionPayload(
        Action action,
        int maxLevel,
        double starterBonus,
        double maxBonus,
        int dailyFocus,
        int maxFocus,
        double baseFocusCost,
        double scarcityBonusMax,
        long xpBase,
        long xpLinear,
        double xpQuad,
        long[] levelXp,
        int[] levelBonusBps
) {

    public enum Action {
        TOGGLE_FOCUS,
        REQUEST_SYNC,
        ADMIN_SAVE_PROFESSION_CONFIG
    }

    public static EcoActionPayload simple(Action action) {
        return new EcoActionPayload(action, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new long[0], new int[0]);
    }
}
