package cn.autoforged.module_shop_eco.command;

import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.data.BlackMarketBucket;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.LegacyEcoMigrator;
import cn.autoforged.module_shop_eco.data.PlayerProfessionProfile;
import cn.autoforged.module_shop_eco.data.SupplyMode;
import cn.autoforged.module_shop_eco.eco.ClearingHouse;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionConfig;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionManager;
import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import cn.autoforged.module_shop_eco.network.EcoNetwork;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * {@code /shopeco}（别名 {@code /eco}）指令集：
 * <ul>
 *   <li>玩家可用：{@code /shopeco status}、{@code /shopeco focus toggle}</li>
 *   <li>管理员 OP 2：{@code treasury add/set}、{@code focus set}、{@code prof addxp}、
 *       {@code bind_cook}、{@code supply <entryId> <mode>}、{@code reload}、{@code migrate [force]}</li>
 * </ul>
 */
public final class EcoCommands {
    private EcoCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = buildRoot("shopeco");
        var registered = dispatcher.register(root);
        dispatcher.register(Commands.literal("eco").redirect(registered));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildRoot(String name) {
        return Commands.literal(name)
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("focus")
                        .then(Commands.literal("toggle").executes(ctx -> focusToggle(ctx.getSource())))
                        .then(Commands.literal("set")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(0, 10_000_000))
                                                .executes(ctx -> focusSet(
                                                        ctx.getSource(),
                                                        EntityArgument.getPlayer(ctx, "target"),
                                                        IntegerArgumentType.getInteger(ctx, "amount")
                                                ))))))
                .then(Commands.literal("treasury")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("add")
                                .then(Commands.argument("amount", LongArgumentType.longArg())
                                        .executes(ctx -> treasuryAdd(ctx.getSource(), LongArgumentType.getLong(ctx, "amount")))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("amount", LongArgumentType.longArg(0L))
                                        .executes(ctx -> treasurySet(ctx.getSource(), LongArgumentType.getLong(ctx, "amount"))))))
                .then(Commands.literal("prof")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("addxp")
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("profId", StringArgumentType.word())
                                                .then(Commands.argument("amount", LongArgumentType.longArg(1L, 10_000_000L))
                                                        .executes(ctx -> profAddXp(
                                                                ctx.getSource(),
                                                                EntityArgument.getPlayer(ctx, "target"),
                                                                StringArgumentType.getString(ctx, "profId"),
                                                                LongArgumentType.getLong(ctx, "amount")
                                                        )))))))
                .then(Commands.literal("bind_cook")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> bindCook(ctx.getSource())))
                .then(Commands.literal("supply")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.argument("entryId", StringArgumentType.string())
                                .then(Commands.argument("mode", StringArgumentType.word())
                                        .executes(ctx -> setSupplyMode(
                                                ctx.getSource(),
                                                StringArgumentType.getString(ctx, "entryId"),
                                                StringArgumentType.getString(ctx, "mode")
                                        )))))
                .then(Commands.literal("reload")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> reload(ctx.getSource())))
                .then(Commands.literal("migrate")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> migrate(ctx.getSource(), false))
                        .then(Commands.literal("force")
                                .executes(ctx -> migrate(ctx.getSource(), true))));
    }

    private static int status(CommandSourceStack source) {
        EcoSavedData data = EcoSavedData.get(source.getServer());
        long quotaDay = EcoConfig.currentQuotaDay();
        data.treasury.rollDayIfNeeded(quotaDay);

        double health = data.treasury.healthFactor(EcoConfig.treasuryMinFactor(), EcoConfig.treasuryMaxFactor());
        long minFloor = EcoConfig.treasuryMinFloor();
        long spendable = data.treasury.spendableAboveFloor(minFloor);
        long fxRoom = ClearingHouse.computeGlobalExchangeRoom(data, quotaDay);

        double fullRatio = EcoConfig.blackMarketWarehouseFullRatio();
        int totalBuckets = data.blackMarket.size();
        int fullBuckets = 0;
        for (BlackMarketBucket b : data.blackMarket.values()) {
            if (b != null && b.isWarehouseFull(fullRatio)) {
                fullBuckets++;
            }
        }
        int finalFull = fullBuckets;

        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.status_header")
                .withStyle(ChatFormatting.GOLD), false);
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.status_treasury",
                data.treasury.balance, data.treasury.targetReserve, minFloor, spendable)
                .withStyle(ChatFormatting.YELLOW), false);
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.status_flow",
                String.format(Locale.ROOT, "%.1f", health * 100.0D),
                data.treasury.inflowToday, data.treasury.outflowToday)
                .withStyle(ChatFormatting.GREEN), false);
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.status_fx",
                data.treasury.fxPaidToday,
                fxRoom >= Long.MAX_VALUE / 2 ? "∞" : Long.toString(fxRoom))
                .withStyle(ChatFormatting.AQUA), false);
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.status_buckets",
                totalBuckets, finalFull)
                .withStyle(ChatFormatting.GRAY), false);

        if (source.getEntity() instanceof ServerPlayer sp) {
            PlayerProfessionProfile career = data.career(sp.getUUID());
            ProfessionManager.ensureFocusRefreshed(career);
            String topId = ProfessionManager.topProfessionOf(career);
            Component topLabel = topId.isEmpty()
                    ? Component.literal("-")
                    : Component.empty().append(ProfessionManager.displayNameComponent(topId))
                            .append(" Lv." + career.getLevel(topId));
            source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.status_player",
                    topLabel,
                    (int) Math.floor(Math.max(0.0D, career.focusPoints)),
                    EcoConfig.maxFocusCap(),
                    career.focusSellEnabled ? "ON" : "OFF")
                    .withStyle(ChatFormatting.WHITE), false);
        }
        return 1;
    }

    private static int focusToggle(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        EcoNetwork.toggleFocus(player);
        return 1;
    }

    private static int focusSet(CommandSourceStack source, ServerPlayer target, int amount) {
        EcoSavedData data = EcoSavedData.get(source.getServer());
        PlayerProfessionProfile career = data.career(target.getUUID());
        ProfessionManager.ensureFocusRefreshed(career);
        int maxCap = EcoConfig.maxFocusCap();
        int clamped = Math.max(0, Math.min(maxCap, amount));
        career.focusPoints = clamped;
        career.lastFocusRestoreDay = EcoConfig.currentQuotaDay();
        data.setDirty();
        EcoNetwork.syncPlayer(target);
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.focus_set",
                target.getGameProfile().name(), clamped, maxCap).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int treasuryAdd(CommandSourceStack source, long amount) {
        EcoSavedData data = EcoSavedData.get(source.getServer());
        long quotaDay = EcoConfig.currentQuotaDay();
        if (amount > 0L) {
            data.treasury.inflow(amount, quotaDay);
        } else if (amount < 0L) {
            data.treasury.rollDayIfNeeded(quotaDay);
            long dec = amount == Long.MIN_VALUE ? data.treasury.balance : Math.min(data.treasury.balance, -amount);
            data.treasury.balance -= dec;
        }
        data.setDirty();
        EcoNetwork.syncAll(source.getServer());
        long newBal = data.treasury.balance;
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.treasury_adjusted",
                (amount >= 0 ? "+" + amount : Long.toString(amount)), newBal).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int treasurySet(CommandSourceStack source, long amount) {
        EcoSavedData data = EcoSavedData.get(source.getServer());
        data.treasury.rollDayIfNeeded(EcoConfig.currentQuotaDay());
        data.treasury.balance = Math.max(0L, amount);
        data.setDirty();
        EcoNetwork.syncAll(source.getServer());
        long newBal = data.treasury.balance;
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.treasury_set", newBal)
                .withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int profAddXp(CommandSourceStack source, ServerPlayer target, String profId, long amount) {
        ProfessionConfig.ProfessionSpec spec = ProfessionManager.specOf(profId);
        if (spec == null) {
            String validIds = String.join(", ", ProfessionManager.activeSpecs().stream().map(s -> s.id).toList());
            source.sendFailure(Component.translatable("cmd.module_shop_eco.prof_unknown", profId, validIds));
            return 0;
        }
        int newLv = ProfessionManager.grantXp(target, profId, amount, "admin");
        EcoNetwork.syncPlayer(target);
        Component profName = ProfessionManager.displayNameComponent(profId);
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.prof_xp_granted",
                target.getGameProfile().name(), profName, amount, newLv).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int bindCook(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(6.0D, 0.0F, false);
        if (hit.getType() != HitResult.Type.BLOCK || !(hit instanceof BlockHitResult blockHit)) {
            source.sendFailure(Component.translatable("cmd.module_shop_eco.bind_cook_no_target"));
            return 0;
        }
        BlockState state = player.level().getBlockState(blockHit.getBlockPos());
        if (state.isAir()) {
            source.sendFailure(Component.translatable("cmd.module_shop_eco.bind_cook_no_target"));
            return 0;
        }
        Identifier key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String blockId = key.toString();
        String blockName = state.getBlock().getName().getString();
        boolean bound = ProfessionConfig.toggleCookingBlock(blockId);
        source.sendSuccess(() -> Component.translatable(
                bound ? "cmd.module_shop_eco.bind_cook_added" : "cmd.module_shop_eco.bind_cook_removed",
                blockName, blockId).withStyle(bound ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int setSupplyMode(CommandSourceStack source, String entryId, String rawMode) {
        SupplyMode mode = SupplyMode.byId(rawMode, null);
        if (mode == null) {
            source.sendFailure(Component.translatable("cmd.module_shop_eco.supply_invalid", rawMode));
            return 0;
        }
        EcoSavedData data = EcoSavedData.get(source.getServer());
        data.setSupplyMode(entryId, mode);
        ModuleShopApi.catalog().invalidateAllViews();
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.supply_updated",
                entryId, mode.id()).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int reload(CommandSourceStack source) {
        ProfessionConfig.reload();
        QualityEvaluator.reloadConfig();
        EcoNetwork.syncAll(source.getServer());
        ModuleShopApi.catalog().invalidateAllViews();
        source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.reloaded")
                .withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int migrate(CommandSourceStack source, boolean force) {
        LegacyEcoMigrator.MigrationResult res = LegacyEcoMigrator.migrateManual(source.getServer(), force);
        if (res.status() == LegacyEcoMigrator.Status.MIGRATED) {
            EcoNetwork.syncAll(source.getServer());
            ModuleShopApi.catalog().invalidateAllViews();
            source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.migrate_ok", res.detail())
                    .withStyle(ChatFormatting.GREEN), true);
            return 1;
        }
        if (res.status() == LegacyEcoMigrator.Status.ALREADY_MIGRATED) {
            source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.migrate_already", res.detail())
                    .withStyle(ChatFormatting.YELLOW), false);
            return 1;
        }
        if (res.status() == LegacyEcoMigrator.Status.NO_LEGACY_FILE
                || res.status() == LegacyEcoMigrator.Status.NO_LEGACY_ECO_DATA) {
            source.sendSuccess(() -> Component.translatable("cmd.module_shop_eco.migrate_none", res.detail())
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }
        source.sendFailure(Component.translatable("cmd.module_shop_eco.migrate_failed", res.detail()));
        return 0;
    }
}
