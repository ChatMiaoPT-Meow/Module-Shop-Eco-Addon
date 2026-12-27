package cn.autoforged.module_shop_eco.eco.profession;

import cn.autoforged.module_shop.api.event.ApiEvents;
import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.data.EcoSavedData;
import cn.autoforged.module_shop_eco.data.PlayerProfessionProfile;
import cn.autoforged.module_shop_eco.eco.EcoPricing;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.TieredItem;
import net.minecraftforge.common.MinecraftForge;

/**
 * 八大职业核心服务：产出物归属识别、专注点恢复与结算、冷门紧缺倍率核算、经验发放与升级通知。
 */
public final class ProfessionManager {
    private ProfessionManager() {
    }

    public static boolean isEnabled() {
        return EcoConfig.isProfessionsEnabled();
    }

    public static List<ProfessionConfig.ProfessionSpec> activeSpecs() {
        if (!isEnabled()) {
            return List.of();
        }
        return new ArrayList<>(ProfessionConfig.get().activeMap().values());
    }

    public static ProfessionConfig.ProfessionSpec specOf(String professionId) {
        if (professionId == null || professionId.isEmpty()) {
            return null;
        }
        return ProfessionConfig.get().activeMap().get(professionId);
    }

    public static Component displayNameComponent(String professionId) {
        ProfessionConfig.ProfessionSpec s = specOf(professionId);
        String fallback = s != null && s.nameEn != null && !s.nameEn.isBlank()
                ? s.nameEn
                : (s != null && s.nameZh != null ? s.nameZh : professionId);
        return Component.translatableWithFallback("prof.module_shop_eco." + professionId, fallback);
    }

    public static String iconIdOf(ProfessionConfig.ProfessionSpec spec) {
        if (spec == null) {
            return "minecraft:book";
        }
        if (resolveItemOrNull(spec.iconItem) != null) {
            return spec.iconItem.trim();
        }
        if (resolveItemOrNull(spec.fallbackIconItem) != null) {
            return spec.fallbackIconItem.trim();
        }
        return "minecraft:book";
    }

    public static ItemStack iconStackOf(ProfessionConfig.ProfessionSpec spec) {
        if (spec == null) {
            return new ItemStack(Items.BOOK);
        }
        Item primary = resolveItemOrNull(spec.iconItem);
        if (primary != null && primary != Items.AIR) {
            return new ItemStack(primary);
        }
        Item fallback = resolveItemOrNull(spec.fallbackIconItem);
        if (fallback != null && fallback != Items.AIR) {
            return new ItemStack(fallback);
        }
        return new ItemStack(Items.BOOK);
    }

    public static Item resolveItemOrNull(String idStr) {
        if (idStr == null || idStr.isBlank()) {
            return null;
        }
        ResourceLocation rl = ResourceLocation.tryParse(idStr.trim());
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) {
            return null;
        }
        return BuiltInRegistries.ITEM.get(rl);
    }

    /** 确保某玩家的每日专注点已按当前自然日刷新。 */
    public static void ensureFocusRefreshed(PlayerProfessionProfile career) {
        if (career == null || !isEnabled()) {
            return;
        }
        long day = EcoConfig.currentQuotaDay();
        career.refreshFocusIfNeeded(
                day,
                EcoConfig.dailyFocusRestore(),
                EcoConfig.maxFocusCap()
        );
    }

    /** 查询玩家当前等级最高的激活职业。 */
    public static String topProfessionOf(PlayerProfessionProfile career) {
        if (career == null || !isEnabled()) {
            return "";
        }
        List<ProfessionConfig.ProfessionSpec> specs = activeSpecs();
        if (specs.isEmpty()) {
            return "";
        }
        String bestId = "";
        int bestLv = 1;
        long bestTotalXp = 0L;
        for (ProfessionConfig.ProfessionSpec spec : specs) {
            PlayerProfessionProfile.Progress p = career.professions.get(spec.id);
            if (p == null) {
                continue;
            }
            if (p.level > bestLv || (p.level == bestLv && p.totalXp > bestTotalXp)) {
                bestLv = p.level;
                bestTotalXp = p.totalXp;
                bestId = spec.id;
            }
        }
        return bestTotalXp > 0L ? bestId : "";
    }

    /**
     * 精准识别某件物品归属哪个职业（具体程度优先级：精确物品ID > 原生类别特征 > 物品标签 > 模组命名空间通配）。
     */
    public static String matchProfessionForOutput(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !isEnabled()) {
            return "";
        }
        Map<String, ProfessionConfig.ProfessionSpec> active = ProfessionConfig.get().activeMap();
        if (active.isEmpty()) {
            return "";
        }

        ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String fullId = key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
        String ns = key == null ? "" : key.getNamespace().toLowerCase(Locale.ROOT);
        String path = key == null ? "" : key.getPath().toLowerCase(Locale.ROOT);

        // 第 1 优先级：professions.json 中配置的精确物品 ID
        for (ProfessionConfig.ProfessionSpec spec : active.values()) {
            if (spec.outputMatchers == null) continue;
            for (String m : spec.outputMatchers) {
                if (m != null && !m.startsWith("#") && !m.endsWith(":*")
                        && m.trim().equalsIgnoreCase(fullId)) {
                    return spec.id;
                }
            }
        }

        // 非商业产出守卫
        if (stack.getItem() instanceof SpawnEggItem
                || ProfessionOutputFilter.isExcludedNonOutputItem(ns, path)
                || (isLifestyleToolOrGear(stack.getItem()) && isLifestyleNamespace(ns))) {
            return "";
        }

        // 第 2 优先级：强语义物品类别细分
        if (stack.getItem() instanceof EnchantedBookItem && active.containsKey(ProfessionConfig.ENCHANTING)) {
            return ProfessionConfig.ENCHANTING;
        }
        if (stack.getItem() instanceof PotionItem && "minecraft".equals(ns) && active.containsKey(ProfessionConfig.BREWING)) {
            return ProfessionConfig.BREWING;
        }
        if ((stack.is(ItemTags.FISHES)
                || "starcatcher".equals(ns)
                || ("flavor_immersed_daily_argo".equals(ns) && ProfessionOutputFilter.isFidaSeafoodOutputPath(path)))
                && active.containsKey(ProfessionConfig.FISHING)) {
            return ProfessionConfig.FISHING;
        }
        if ("flavor_immersed_daily_argo".equals(ns) && ProfessionOutputFilter.isFidaCookedDishPath(path)
                && active.containsKey(ProfessionConfig.COOKING)) {
            return ProfessionConfig.COOKING;
        }
        if ("twilightforest".equals(ns) && isTwilightCookedFoodPath(path)
                && active.containsKey(ProfessionConfig.COOKING)) {
            return ProfessionConfig.COOKING;
        }
        if (("kaleidoscope_cookery".equals(ns) || "kaleidoscope_chinesefood".equals(ns)
                || "kaleidoscope_nether".equals(ns) || "kaleidoscope_end".equals(ns)
                || "kaleidoscope_tavern".equals(ns) || "kaleidoscope_dim_wine".equals(ns)
                || "baishi_pantry".equals(ns) || "orients_hotpot_chronicles".equals(ns)
                || "bakeries".equals(ns) || "bountifulfares".equals(ns)
                || "farmersdelight".equals(ns) || "twilightforest".equals(ns)
                || "flavor_immersed_daily".equals(ns) || "flavor_immersed_daily_argo".equals(ns))
                && isRawCropOrSeed(stack, ns, path) && active.containsKey(ProfessionConfig.FARMING)) {
            return ProfessionConfig.FARMING;
        }

        // 第 3 优先级：#标签 规则
        for (ProfessionConfig.ProfessionSpec spec : active.values()) {
            if (spec.outputMatchers == null) continue;
            for (String m : spec.outputMatchers) {
                if (m != null && m.startsWith("#")) {
                    ResourceLocation tagId = ResourceLocation.tryParse(m.substring(1).trim());
                    if (tagId != null && stack.is(TagKey.create(Registries.ITEM, tagId))) {
                        return spec.id;
                    }
                }
            }
        }

        // 第 4 优先级：命名空间:* 规则
        for (ProfessionConfig.ProfessionSpec spec : active.values()) {
            if (spec.outputMatchers == null) continue;
            for (String m : spec.outputMatchers) {
                if (m != null && m.endsWith(":*")) {
                    String wantNs = m.substring(0, m.length() - 2).trim().toLowerCase(Locale.ROOT);
                    if (wantNs.equals(ns)) {
                        return spec.id;
                    }
                }
            }
        }

        // 第 5 优先级：通用熟食兜底
        FoodProperties food = stack.isEdible() ? stack.getFoodProperties(null) : null;
        if (food != null && food.getNutrition() >= 5 && active.containsKey(ProfessionConfig.COOKING)) {
            return ProfessionConfig.COOKING;
        }
        return "";
    }

    private static boolean isLifestyleToolOrGear(Item item) {
        return item instanceof TieredItem || item instanceof ArmorItem
                || item instanceof ShearsItem || item instanceof FishingRodItem;
    }

    private static boolean isLifestyleNamespace(String ns) {
        return "flavor_immersed_daily".equals(ns) || "flavor_immersed_daily_argo".equals(ns)
                || "fidworkblock".equals(ns) || "bakeries".equals(ns) || "bountifulfares".equals(ns)
                || "orients_hotpot_chronicles".equals(ns) || "kaleidoscope_cookery".equals(ns)
                || "kaleidoscope_chinesefood".equals(ns) || "kaleidoscope_nether".equals(ns)
                || "kaleidoscope_end".equals(ns) || "kaleidoscope_tavern".equals(ns)
                || "farmersdelight".equals(ns) || "guaniao".equals(ns)
                || "kaleidoscope_flora".equals(ns) || "wilderflowers".equals(ns);
    }

    private static boolean isTwilightCookedFoodPath(String path) {
        return path.equals("cooked_venison") || path.equals("cooked_meef")
                || path.equals("meef_stroganoff") || path.equals("maze_wafer")
                || path.equals("experiment_115") || path.equals("berry_medley")
                || path.equals("hydra_chop")
                || path.endsWith("_jerky");
    }

    private static boolean isRawCropOrSeed(ItemStack stack, String ns, String path) {
        if ("flavor_immersed_daily".equals(ns) && path.startsWith("raw")) {
            return true;
        }
        if (path.contains("seed") || path.equals("tomato") || path.equals("chili") || path.equals("red_chili")
                || path.equals("green_chili") || path.equals("chili_pepper") || path.equals("lettuce")
                || path.equals("rice") || path.equals("paddy") || path.equals("cabbage")
                || path.equals("onion") || path.equals("sand_onion") || path.equals("scallion")
                || path.equals("garlic") || path.equals("ginger") || path.equals("tea_leaves")
                || path.equals("lemon") || path.equals("orange") || path.equals("plum")
                || path.equals("smoked_plum") || path.equals("walnut") || path.equals("passion_fruit")
                || path.equals("elderberries") || path.equals("lapisberries") || path.equals("tea_berries")
                || path.equals("hoary_apple") || path.equals("maize") || path.equals("leek")
                || path.equals("eggplant") || path.equals("olive")
                || path.equals("raw_coffee_bean") || path.equals("coffee_bean") || path.equals("taro")
                || path.equals("basil") || path.equals("gai_lan") || path.equals("ginseng")
                || path.equals("goji_berry") || path.equals("longan") || path.equals("osmanthus")
                || path.equals("watermelon_radish") || path.equals("cilantro") || path.equals("greens")
                || path.equals("lotus_root") || path.equals("peanut") || path.equals("soybean")
                || path.equals("zhe_er_gen") || path.equals("soul_pepper") || path.equals("crimson_fruit")
                || path.equals("warped_fruit") || path.equals("dream_berry") || path.equals("ender_mint")
                || path.equals("chorus_petal") || path.equals("grape") || path.equals("green_grape")
                || path.equals("ice_grape") || path.equals("gold_grape") || path.equals("crimson_grape")
                || path.equals("warped_grape") || path.equals("dreamfruit") || path.equals("frostheart_fruit")
                || path.equals("hop") || path.equals("raw_venison") || path.equals("raw_meef")
                || path.equals("boarkchop") || path.equals("blackberry") || path.equals("blueberry")) {
            return true;
        }
        return stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("forge", "crops")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("forge", "seeds")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("forge", "fruits")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("forge", "raw_meats")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("forge", "eggs")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("c", "crops")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("c", "seeds")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("c", "fruit")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("c", "fruits")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("c", "raw_meats")))
                || stack.is(TagKey.create(Registries.ITEM, new ResourceLocation("c", "eggs")));
    }

    /**
     * 计算某职业当前在全服的「冷门紧缺悬赏倍率」（1.00 ~ 1 + scarcityBonusMax）。
     */
    public static double computeScarcityMultiplier(EcoSavedData data, long currentGameDay, String professionId) {
        if (data == null || professionId == null || professionId.isEmpty() || !isEnabled()) {
            return 1.0D;
        }
        List<ProfessionConfig.ProfessionSpec> active = activeSpecs();
        if (active.size() <= 1) {
            return 1.0D;
        }
        Map<String, Long> totals = new HashMap<>();
        long grandTotal = 0L;
        for (ProfessionConfig.ProfessionSpec spec : active) {
            totals.put(spec.id, 0L);
        }
        for (PlayerProfessionProfile career : data.careers.values()) {
            for (ProfessionConfig.ProfessionSpec spec : active) {
                long rev = career.sumVerifiedRevenue(currentGameDay, spec.id, 3);
                if (rev > 0L) {
                    totals.merge(spec.id, rev, Long::sum);
                    grandTotal += rev;
                }
            }
        }
        if (grandTotal < 1000L) {
            return 1.0D;
        }
        double avg = (double) grandTotal / (double) active.size();
        double myTotal = totals.getOrDefault(professionId, 0L);
        if (myTotal >= avg) {
            return 1.0D;
        }
        double maxBonus = EcoConfig.scarcityBonusMax();
        double deficitRatio = (avg - myTotal) / (avg + 500.0D);
        double bonus = Math.min(maxBonus, Math.max(0.0D, deficitRatio * maxBonus));
        return 1.0D + bonus;
    }

    /** 预览某玩家当前出售某物品可拿到的职业倍率（不扣减专注点）。 */
    public static double previewProfessionMultiplier(EcoSavedData data, PlayerProfessionProfile career,
                                                     long currentGameDay, ItemStack stack) {
        if (career == null || !isEnabled()) {
            return 1.0D;
        }
        String profId = matchProfessionForOutput(stack);
        if (profId.isEmpty()) {
            return 1.0D;
        }
        ensureFocusRefreshed(career);
        double scarcity = computeScarcityMultiplier(data, currentGameDay, profId);
        if (!career.focusSellEnabled) {
            return scarcity;
        }
        int lv = career.getLevel(profId);
        double cost = EcoPricing.computeFocusCostPerItem(lv, EcoConfig.baseFocusCostPerItem());
        if (career.focusPoints + 1e-6D < cost) {
            return scarcity;
        }
        return EcoPricing.computeProfessionFocusMultiplier(lv, EcoConfig.maxProfessionPriceBonus(), scarcity);
    }

    /** 向在线真人玩家发放职业经验（动作栏进度提示 + 升级音效与事件广播）。 */
    public static int grantXp(ServerPlayer player, String professionId, long amount, String actionHint) {
        if (player == null || amount <= 0L || !isEnabled()) {
            return 1;
        }
        ProfessionConfig.ProfessionSpec spec = specOf(professionId);
        if (spec == null) {
            return 1;
        }
        MinecraftServer server = player.server;
        EcoSavedData data = EcoSavedData.get(server);
        PlayerProfessionProfile career = data.career(player.getUUID());
        ensureFocusRefreshed(career);

        int oldLevel = career.getLevel(professionId);
        int newLevel = career.addXp(professionId, amount);
        data.setDirty();

        long curXp = career.getXp(professionId);
        long nextReq = PlayerProfessionProfile.xpRequiredForNextLevel(newLevel);
        String progressText = newLevel >= PlayerProfessionProfile.effectiveMaxLevel()
                ? "MAX"
                : (curXp + "/" + nextReq);

        Component profName = displayNameComponent(professionId);
        player.displayClientMessage(
                Component.translatable("msg.module_shop_eco.xp_gain",
                                profName, newLevel, amount, progressText)
                        .withStyle(ChatFormatting.GOLD),
                true
        );

        if (newLevel > oldLevel) {
            player.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.85F, 1.15F);
            double bonusPct = (EcoPricing.computeProfessionFocusMultiplier(
                    newLevel, EcoConfig.maxProfessionPriceBonus(), 1.0D) - 1.0D) * 100.0D;
            double focusCost = EcoPricing.computeFocusCostPerItem(newLevel, EcoConfig.baseFocusCostPerItem());
            player.sendSystemMessage(Component.translatable("msg.module_shop_eco.level_up",
                    profName,
                    newLevel,
                    String.format(Locale.ROOT, "%.1f", bonusPct),
                    String.format(Locale.ROOT, "%.1f", focusCost)
            ).withStyle(ChatFormatting.GREEN));
            postLevelUp(player.getUUID(), professionId, oldLevel, newLevel);
            cn.autoforged.module_shop_eco.network.EcoNetwork.syncPlayer(player);
        }
        return newLevel;
    }

    /** 供离线或外部系统发放职业经验。 */
    public static int grantXpByUuid(MinecraftServer server, UUID playerId, String professionId, long amount) {
        if (server == null || playerId == null || amount <= 0L || !isEnabled()) {
            return 1;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(playerId);
        if (online != null) {
            return grantXp(online, professionId, amount, "API");
        }
        ProfessionConfig.ProfessionSpec spec = specOf(professionId);
        if (spec == null) {
            return 1;
        }
        EcoSavedData data = EcoSavedData.get(server);
        PlayerProfessionProfile career = data.career(playerId);
        int oldLv = career.getLevel(professionId);
        int newLv = career.addXp(professionId, amount);
        data.setDirty();
        if (newLv > oldLv) {
            postLevelUp(playerId, professionId, oldLv, newLv);
        }
        return newLv;
    }

    private static void postLevelUp(UUID playerId, String professionId, int oldLv, int newLv) {
        ProfessionLevelUpEvent ev = new ProfessionLevelUpEvent(playerId, professionId, oldLv, newLv);
        ApiEvents.post(ev);
        try {
            MinecraftForge.EVENT_BUS.post(ev);
        } catch (Throwable ignored) {
        }
    }
}
