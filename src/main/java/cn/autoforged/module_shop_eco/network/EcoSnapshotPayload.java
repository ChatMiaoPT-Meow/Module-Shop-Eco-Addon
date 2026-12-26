package cn.autoforged.module_shop_eco.network;

import cn.autoforged.module_shop_eco.EcoMod;
import java.util.List;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -> 客户端同步的 Eco 全量状态快照（国库、黑市摘要、外币限额、玩家专注点、职业列表与专精成长配置表）。
 */
public record EcoSnapshotPayload(
        boolean ecoEnabled,
        boolean profEnabled,
        boolean canAdmin,
        long treasuryBalance,
        long treasuryTarget,
        long treasuryMinFloor,
        double treasuryHealth,
        long treasuryInToday,
        long treasuryOutToday,
        int blackMarketBuckets,
        int blackMarketFullBuckets,
        boolean exchangeAllowWithdraw,
        long exchangePersonalCap,
        long exchangePersonalUsed,
        long exchangeGlobalRoom,
        int focusPoints,
        int focusMax,
        int focusDaily,
        boolean focusSellEnabled,
        int profMaxLevel,
        double profStarterBonus,
        double profMaxBonus,
        double profBaseFocusCost,
        double profScarcityBonusMax,
        long profXpBase,
        long profXpLinear,
        double profXpQuad,
        long[] profLevelXp,
        int[] profLevelBonusBps,
        List<ProfessionRow> professions
) implements CustomPacketPayload {

    public static final Type<EcoSnapshotPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(EcoMod.MODID, "eco_snapshot"));

    public record ProfessionRow(
            String id,
            String nameZh,
            String nameEn,
            String descZh,
            String descEn,
            String iconItemId,
            int level,
            long xp,
            long nextXp,
            double bonusPct,
            double scarcityPct,
            double focusCost,
            long weekRev
    ) {}

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
