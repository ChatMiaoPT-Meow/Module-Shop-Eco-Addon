package cn.autoforged.module_shop_eco.network;

import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.client.EcoClientState;
import cn.autoforged.module_shop_eco.data.BlackMarketBucket;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.PlayerProfessionProfile;
import cn.autoforged.module_shop_eco.eco.ClearingHouse;
import cn.autoforged.module_shop_eco.eco.EcoPricing;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionManager;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Module-Shop: Eco 独立网络层（与主模组完全解耦）。
 */
public final class EcoNetwork {
    private static final Gson JSON = new Gson();

    private EcoNetwork() {
    }

    private static <T> StreamCodec<FriendlyByteBuf, T> jsonCodec(Class<T> cls, int limit) {
        return StreamCodec.of(
                (buf, val) -> buf.writeUtf(JSON.toJson(val), limit),
                buf -> Objects.requireNonNull(JSON.fromJson(buf.readUtf(limit), cls))
        );
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var r = event.registrar("1");
        r.playToClient(EcoSnapshotPayload.TYPE, jsonCodec(EcoSnapshotPayload.class, 262_144),
                (payload, ctx) -> ctx.enqueueWork(() -> EcoClientState.applySnapshot(payload)));
        r.playToServer(EcoActionPayload.TYPE, jsonCodec(EcoActionPayload.class, 65_536),
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof ServerPlayer sp) {
                        handleAction(sp, payload);
                    }
                }));
    }

    public static void syncPlayer(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) {
            return;
        }
        EcoSnapshotPayload snapshot = buildSnapshot(player);
        PacketDistributor.sendToPlayer(player, snapshot);
    }

    public static void syncAll(MinecraftServer server) {
        if (server == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            syncPlayer(player);
        }
    }

    public static EcoSnapshotPayload buildSnapshot(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        EcoSavedData data = EcoSavedData.get(server);
        PlayerProfessionProfile career = data.career(player.getUUID());
        ProfessionManager.ensureFocusRefreshed(career);

        long quotaDay = EcoConfig.currentQuotaDay();
        long gameDay = server.overworld().getOverworldClockTime() / 24000L;
        data.treasury.rollDayIfNeeded(quotaDay);

        double health = data.treasury.healthFactor(EcoConfig.treasuryMinFactor(), EcoConfig.treasuryMaxFactor());
        double fullRatio = EcoConfig.blackMarketWarehouseFullRatio();
        int totalBuckets = data.blackMarket.size();
        int fullBuckets = 0;
        for (BlackMarketBucket b : data.blackMarket.values()) {
            if (b != null && b.isWarehouseFull(fullRatio)) {
                fullBuckets++;
            }
        }

        long personalExCap = ClearingHouse.computePersonalExchangeCap(career);
        long personalExUsed = career.exchangeUsedOn(quotaDay);
        long globalRoom = ClearingHouse.computeGlobalExchangeRoom(data, quotaDay);

        ProfessionConfig profCfg = ProfessionConfig.get();
        int maxLv = profCfg.resolvedMaxLevel();
        long[] xpArr = new long[Math.max(0, maxLv - 1)];
        for (int lv = 1; lv < maxLv; lv++) {
            xpArr[lv - 1] = profCfg.xpRequiredForNextLevel(lv);
        }
        int[] bonusBpsArr = new int[maxLv];
        double fallbackMaxBonus = EcoConfig.maxProfessionPriceBonus();
        for (int lv = 1; lv <= maxLv; lv++) {
            bonusBpsArr[lv - 1] = (int) Math.round(profCfg.bonusRatioForLevel(lv, fallbackMaxBonus) * 10000.0D);
        }

        List<EcoSnapshotPayload.ProfessionRow> rows = new ArrayList<>();
        for (ProfessionConfig.ProfessionSpec spec : ProfessionManager.activeSpecs()) {
            int lv = career.getLevel(spec.id);
            long xp = career.getXp(spec.id);
            long nextXp = PlayerProfessionProfile.xpRequiredForNextLevel(lv, profCfg);
            double scarcity = ProfessionManager.computeScarcityMultiplier(data, gameDay, spec.id);
            double bonusMult = EcoPricing.computeProfessionFocusMultiplier(lv, fallbackMaxBonus, scarcity, profCfg);
            double focusCost = EcoPricing.computeFocusCostPerItem(lv, EcoConfig.baseFocusCostPerItem(), profCfg);
            long weekRev = career.sumVerifiedRevenue(gameDay, spec.id, 7);

            rows.add(new EcoSnapshotPayload.ProfessionRow(
                    spec.id,
                    spec.nameZh == null ? spec.id : spec.nameZh,
                    spec.nameEn == null ? spec.id : spec.nameEn,
                    spec.descZh == null ? "" : spec.descZh,
                    spec.descEn == null ? "" : spec.descEn,
                    ProfessionManager.iconIdOf(spec),
                    lv,
                    xp,
                    nextXp,
                    (bonusMult - 1.0D) * 100.0D,
                    (scarcity - 1.0D) * 100.0D,
                    focusCost,
                    weekRev
            ));
        }

        boolean canAdmin = Commands.LEVEL_GAMEMASTERS.check(player.permissions())
                || ModuleShopApi.adminAuth().canEditAdmin(player);

        return new EcoSnapshotPayload(
                EcoPricing.isEcoActive(),
                ProfessionManager.isEnabled(),
                canAdmin,
                data.treasury.balance,
                data.treasury.targetReserve,
                EcoConfig.treasuryMinFloor(),
                health,
                data.treasury.inflowToday,
                data.treasury.outflowToday,
                totalBuckets,
                fullBuckets,
                EcoConfig.exchangeAllowWithdraw(),
                personalExCap,
                personalExUsed,
                globalRoom,
                (int) Math.floor(Math.max(0.0D, career.focusPoints)),
                EcoConfig.maxFocusCap(),
                EcoConfig.dailyFocusRestore(),
                career.focusSellEnabled,
                maxLv,
                profCfg.starterPriceBonus,
                profCfg.maxPriceBonus,
                EcoConfig.baseFocusCostPerItem(),
                EcoConfig.scarcityBonusMax(),
                profCfg.xpBase,
                profCfg.xpLinear,
                profCfg.xpQuad,
                xpArr,
                bonusBpsArr,
                rows
        );
    }

    private static void handleAction(ServerPlayer player, EcoActionPayload payload) {
        if (payload == null || payload.action() == null) {
            return;
        }
        switch (payload.action()) {
            case REQUEST_SYNC -> syncPlayer(player);
            case TOGGLE_FOCUS -> toggleFocus(player);
            case ADMIN_SAVE_PROFESSION_CONFIG -> saveProfessionConfig(player, payload);
        }
    }

    public static void toggleFocus(ServerPlayer player) {
        EcoSavedData data = EcoSavedData.get(player.level().getServer());
        PlayerProfessionProfile career = data.career(player.getUUID());
        ProfessionManager.ensureFocusRefreshed(career);
        career.focusSellEnabled = !career.focusSellEnabled;
        data.setDirty();
        player.sendSystemMessage(Component.translatable(
                career.focusSellEnabled
                        ? "msg.module_shop_eco.focus_on"
                        : "msg.module_shop_eco.focus_off")
                .withStyle(career.focusSellEnabled ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
        syncPlayer(player);
        ModuleShopApi.catalog().invalidatePlayerView(player.getUUID());
    }

    private static void saveProfessionConfig(ServerPlayer player, EcoActionPayload p) {
        if (!ModuleShopApi.adminAuth().requireUnlockedAdmin(player)) {
            return;
        }
        int maxLevel = Math.max(2, Math.min(500, p.maxLevel()));
        double starterBonus = Math.max(0.0D, Math.min(5.0D, p.starterBonus()));
        double maxBonus = Math.max(starterBonus, Math.min(5.0D, p.maxBonus()));
        int dailyFocus = Math.max(0, Math.min(1_000_000, p.dailyFocus()));
        int maxFocus = Math.max(100, Math.min(10_000_000, p.maxFocus()));
        double baseFocusCost = Math.max(0.5D, Math.min(10_000.0D, p.baseFocusCost()));
        double scarcityMax = Math.max(0.0D, Math.min(2.0D, p.scarcityBonusMax()));
        long xpBase = Math.max(0L, p.xpBase());
        long xpLinear = Math.max(0L, p.xpLinear());
        double xpQuad = Math.max(0.0D, p.xpQuad());

        ProfessionConfig cfg = ProfessionConfig.get();
        cfg.maxLevel = maxLevel;
        cfg.starterPriceBonus = starterBonus;
        cfg.maxPriceBonus = maxBonus;
        cfg.xpBase = xpBase;
        cfg.xpLinear = xpLinear;
        cfg.xpQuad = xpQuad;

        List<Long> xpList = new ArrayList<>(maxLevel - 1);
        long[] xpArr = p.levelXp() == null ? new long[0] : p.levelXp();
        for (int i = 0; i < maxLevel - 1; i++) {
            long xp = (i < xpArr.length && xpArr[i] > 0L)
                    ? xpArr[i]
                    : ProfessionConfig.formulaXp(i + 1, xpBase, xpLinear, xpQuad);
            xpList.add(xp);
        }
        cfg.levelXpTable = xpList;

        List<Double> bonusList = new ArrayList<>(maxLevel);
        int[] bpsArr = p.levelBonusBps() == null ? new int[0] : p.levelBonusBps();
        for (int i = 0; i < maxLevel; i++) {
            double ratio;
            if (i < bpsArr.length && bpsArr[i] >= 0) {
                ratio = Math.min(5.0D, bpsArr[i] / 10000.0D);
            } else {
                ratio = starterBonus + (maxBonus - starterBonus) * (i / (double) Math.max(1, maxLevel - 1));
            }
            bonusList.add(ratio);
        }
        cfg.levelBonusCaps = bonusList;
        cfg.sanitizeProgression();

        boolean savedJson = ProfessionConfig.saveCurrent();
        try {
            EcoConfig.INSTANCE.dailyFocusRestore.set(dailyFocus);
            EcoConfig.INSTANCE.maxFocusCap.set(maxFocus);
            EcoConfig.INSTANCE.baseFocusCostPerItem.set(baseFocusCost);
            EcoConfig.INSTANCE.maxProfessionPriceBonus.set(maxBonus);
            EcoConfig.INSTANCE.scarcityBonusMax.set(scarcityMax);
            EcoConfig.SPEC.save();
        } catch (RuntimeException ignored) {
        }

        if (savedJson) {
            player.sendSystemMessage(Component.translatable("msg.module_shop_eco.prof_cfg_saved",
                    maxLevel, String.format(Locale.ROOT, "%.1f", maxBonus * 100.0D))
                    .withStyle(ChatFormatting.GREEN));
        } else {
            player.sendSystemMessage(Component.translatable("msg.module_shop_eco.prof_cfg_save_warn")
                    .withStyle(ChatFormatting.YELLOW));
        }
        syncAll(player.level().getServer());
        ModuleShopApi.catalog().invalidateAllViews();
    }
}
