package cn.autoforged.module_shop_eco.eco.quality;

import cn.autoforged.module_shop_eco.EcoConfig;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.serialization.Codec;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.SuspiciousStewItem;
import net.minecraft.world.item.TippedArrowItem;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 零硬前置的全模组原生品质溢价与废品拒收评估器。
 *
 * <p>通过 MC 1.21 原生 {@link BuiltInRegistries#DATA_COMPONENT_TYPE} + {@link NbtOps} 动态解码任意模组组件，
 * 无需在编译期引用任何第三方玩法模组类，单装原版或混装任意整合包均 100% 安全。
 */
public final class QualityEvaluator {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_eco/quality");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public record QualityResult(
            boolean rejected,
            double multiplier,
            long intrinsicBaseFloor,
            String badge
    ) {
        public static final QualityResult NORMAL = new QualityResult(false, 1.0D, 0L, "");

        public static QualityResult reject(String reasonBadge) {
            return new QualityResult(true, 0.0D, 0L, reasonBadge);
        }
    }

    public static final class QualityConfig {
        public List<String> rejectedItems = new ArrayList<>(List.of(
                "kaleidoscope_cookery:dark_cuisine",
                "kaleidoscope_cookery:suspicious_stir_fry",
                "kaleidoscope_cookery:mystery_tea",
                "kaleidoscope_tavern:mystery_cocktail",
                "kaleidoscope_tavern:vinegar",
                "bountifulfares:foul_flesh",
                "twilightforest:stale_bread"
        ));
        public double[] wineBrewLevelMultipliers = {1.00D, 1.10D, 1.22D, 1.35D, 1.50D, 1.68D};
        public double starcatcherGoldenMultiplier = 2.00D;
        public double starcatcherTopSizeMaxBonus = 0.45D;
        public double fidaWeightBaseline = 1.50D;
        public double fidaWeightSlope = 0.06D;
        public double fidaWeightMaxBonus = 0.50D;
        public double fidPerfectCookMultiplier = 1.25D;
        public double fidSeasoningBonusMultiplier = 1.10D;
        public double fidImperfectCookMultiplier = 0.75D;
        public boolean rejectFidBurntDish = true;
        public double maxTotalQualityMultiplier = 2.50D;
    }

    private static volatile QualityConfig config = new QualityConfig();
    private static volatile Set<String> rejectedSet = Set.of(
            "kaleidoscope_cookery:dark_cuisine",
            "kaleidoscope_cookery:suspicious_stir_fry",
            "kaleidoscope_cookery:mystery_tea",
            "kaleidoscope_tavern:mystery_cocktail",
            "kaleidoscope_tavern:vinegar",
            "bountifulfares:foul_flesh",
            "twilightforest:stale_bread"
    );
    private static volatile boolean loaded;

    private static volatile boolean ironsChecked;
    private static Method ironsGetSpellMethod;
    private static Method ironsGetRarityMethod;

    private QualityEvaluator() {
    }

    public static synchronized void reloadConfig() {
        loaded = true;
        try {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("module_shop_eco");
            Files.createDirectories(dir);
            Path file = dir.resolve("quality_rules.json");
            if (Files.isRegularFile(file)) {
                QualityConfig parsed = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), QualityConfig.class);
                if (parsed != null) {
                    config = parsed;
                }
            } else {
                Files.writeString(file, GSON.toJson(config), StandardCharsets.UTF_8);
            }
            rebuildRejectedSet();
        } catch (Throwable ex) {
            LOG.warn("[ModuleShop-Eco] 读取 quality_rules.json 失败，使用内置默认值：{}", ex.toString());
        }
    }

    private static void rebuildRejectedSet() {
        Set<String> rej = new HashSet<>();
        if (config.rejectedItems != null) {
            for (String id : config.rejectedItems) {
                if (id != null && !id.isBlank()) {
                    rej.add(id.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        rejectedSet = Set.copyOf(rej);
    }

    private static void ensureLoaded() {
        if (!loaded) {
            reloadConfig();
        }
    }

    /** 纯函数判定：给定物品 ID 是否命中废品拒收列表（供无 MC 环境单测使用）。 */
    public static boolean isRejectedItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return false;
        }
        return rejectedSet.contains(itemId.trim().toLowerCase(Locale.ROOT));
    }

    /** 纯函数计算：给定火候翻炒次数与调味状态，返回烟火凡人心菜肴品质评估（便于 JUnit 直接单测）。 */
    public static QualityResult evaluateWokDishPure(int stirCount, boolean hasSeasoning, QualityConfig cfg) {
        QualityConfig c = cfg != null ? cfg : config;
        if (stirCount >= 13 && c.rejectFidBurntDish) {
            return QualityResult.reject("i18n:badge.module_shop_eco.quality_burnt");
        }
        double mult = 1.0D;
        boolean perfect = false;
        boolean undercooked = false;
        if (stirCount >= 5 && stirCount <= 9) {
            mult *= c.fidPerfectCookMultiplier;
            perfect = true;
        } else {
            mult *= c.fidImperfectCookMultiplier;
            undercooked = stirCount <= 4;
        }
        if (hasSeasoning) {
            mult *= c.fidSeasoningBonusMultiplier;
        }
        mult = Math.min(Math.max(0.10D, mult), c.maxTotalQualityMultiplier);
        String badge;
        if (perfect) {
            badge = hasSeasoning
                    ? "i18n:badge.module_shop_eco.quality_perfect_seasoned"
                    : "i18n:badge.module_shop_eco.quality_perfect";
        } else if (undercooked) {
            badge = hasSeasoning
                    ? "i18n:badge.module_shop_eco.quality_undercooked_seasoned"
                    : "i18n:badge.module_shop_eco.quality_undercooked";
        } else {
            badge = hasSeasoning
                    ? "i18n:badge.module_shop_eco.quality_overcooked_seasoned"
                    : "i18n:badge.module_shop_eco.quality_overcooked";
        }
        return new QualityResult(false, mult, 0L, badge);
    }

    /** 纯函数计算：酒桶陈酿等级倍率（1~6）。 */
    public static double evaluateBrewLevelMultiplierPure(int level, QualityConfig cfg) {
        QualityConfig c = cfg != null ? cfg : config;
        int lv = Math.max(1, Math.min(6, level));
        double[] table = c.wineBrewLevelMultipliers;
        if (table != null && table.length >= lv) {
            return Math.min(c.maxTotalQualityMultiplier, Math.max(0.10D, table[lv - 1]));
        }
        return 1.0D;
    }

    /** 快速判断某物品是否属于烧糊/黑暗料理等拒收废品。 */
    public static boolean isRejectedWaste(ItemStack stack) {
        return evaluate(stack).rejected();
    }

    /** 每日收购智能分档匹配：拒收废品，避免水瓶冒充药水，并避免误吞已改名/附魔/损耗的随身装备。 */
    public static boolean matchesBuybackCandidate(ItemStack template, ItemStack candidate) {
        if (template == null || template.isEmpty() || candidate == null || candidate.isEmpty()) {
            return false;
        }
        if (candidate.getItem() != template.getItem()) {
            return false;
        }
        if (isRejectedWaste(candidate)) {
            return false;
        }
        Item item = template.getItem();
        if (!template.isComponentsPatchEmpty()
                || item instanceof PotionItem
                || item instanceof EnchantedBookItem
                || item instanceof TippedArrowItem
                || item instanceof SuspiciousStewItem) {
            return ItemStack.isSameItemSameComponents(template, candidate);
        }
        if (candidate.has(DataComponents.CUSTOM_NAME) || candidate.isDamaged()) {
            return false;
        }
        ItemEnchantments ench = candidate.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (!ench.isEmpty()) {
            return false;
        }
        ItemEnchantments stored = candidate.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        return stored.isEmpty();
    }

    public static QualityResult evaluate(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return QualityResult.NORMAL;
        }
        if (!EcoConfig.qualityBonusEnabled()) {
            return QualityResult.NORMAL;
        }
        ensureLoaded();

        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String itemId = itemKey == null ? "" : itemKey.toString();
        if (rejectedSet.contains(itemId)) {
            return QualityResult.reject("i18n:badge.module_shop_eco.quality_waste");
        }

        // 0. 防刷底线校验：拒收普通水瓶/无效果基底药水、空餐盘、无词条空附魔书
        if (stack.getItem() instanceof PotionItem) {
            PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
            if (pc == null || !pc.hasEffects()) {
                return QualityResult.reject("i18n:badge.module_shop_eco.quality_plain_potion");
            }
        }
        if (stack.getItem() instanceof EnchantedBookItem) {
            ItemEnchantments bk = stack.get(DataComponents.STORED_ENCHANTMENTS);
            if (bk == null || bk.isEmpty()) {
                return QualityResult.reject("i18n:badge.module_shop_eco.quality_empty_book");
            }
        }

        QualityConfig cfg = config;
        double mult = 1.0D;
        long floorPrice = 0L;
        String primaryBadge = "";

        // 1. 烟火凡人心（fidworkblock）火候与调味检测
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (("fidworkblock:plate".equals(itemId) || "fidworkblock:long_plate".equals(itemId)
                || "fidworkblock:small_plate".equals(itemId))
                && (customData == null || customData.isEmpty())) {
            return QualityResult.reject("i18n:badge.module_shop_eco.quality_empty_plate");
        }
        if (customData != null && !customData.isEmpty()) {
            CompoundTag root = customData.copyTag();
            if (root.contains("WokDish", Tag.TAG_COMPOUND)) {
                CompoundTag wok = root.getCompound("WokDish");
                boolean hasSeasoning = !root.getString("seasoning").isEmpty();
                if (wok.contains("StirCount", Tag.TAG_ANY_NUMERIC)) {
                    int stir = wok.getInt("StirCount");
                    QualityResult wokRes = evaluateWokDishPure(stir, hasSeasoning, cfg);
                    if (wokRes.rejected()) {
                        return wokRes;
                    }
                    mult *= wokRes.multiplier();
                    primaryBadge = wokRes.badge();
                } else if (hasSeasoning) {
                    mult *= cfg.fidSeasoningBonusMultiplier;
                    primaryBadge = "i18n:badge.module_shop_eco.quality_seasoned";
                }
            }
        }

        // 2. 森罗酒馆 / 次元酒窖 / 世界名酒：酒桶陈酿等级
        Tag brewTag = encodeDynamicComponent(stack, "kaleidoscope_tavern", "brew_level");
        if (brewTag instanceof NumericTag num) {
            int level = Math.max(1, Math.min(6, num.getAsInt()));
            double[] table = cfg.wineBrewLevelMultipliers;
            if (table != null && table.length >= level) {
                double m = table[level - 1];
                if (m > 1.001D) {
                    mult *= m;
                    if (primaryBadge.isEmpty()) {
                        primaryBadge = "i18n:badge.module_shop_eco.quality_brew|" + level;
                    }
                }
            }
        }

        // 3. 捕星者（Starcatcher）
        Tag fishInfoTag = encodeDynamicComponent(stack, "starcatcher", "caught_fish_info");
        if (fishInfoTag instanceof CompoundTag fishCompound) {
            boolean golden = fishCompound.getBoolean("golden");
            if (golden) {
                mult *= cfg.starcatcherGoldenMultiplier;
                if (primaryBadge.isEmpty()) {
                    primaryBadge = "i18n:badge.module_shop_eco.quality_golden_fish";
                }
            } else if (fishCompound.contains("percentile", Tag.TAG_ANY_NUMERIC)) {
                float pct = fishCompound.getFloat("percentile");
                if (pct >= 0.0F && pct < 50.0F) {
                    double sizeBonus = cfg.starcatcherTopSizeMaxBonus * ((50.0D - pct) / 50.0D);
                    if (sizeBonus > 0.02D) {
                        mult *= (1.0D + sizeBonus);
                        if (primaryBadge.isEmpty()) {
                            primaryBadge = "i18n:badge.module_shop_eco.quality_trophy_fish";
                        }
                    }
                }
            }
        }

        // 4. 东篱南山居（FIDA）称重鱼获与活禽
        double weight = readDoubleComponent(stack, "flavor_immersed_daily_argo", "weighed_weight");
        if (weight <= 0.0D) {
            weight = readDoubleComponent(stack, "flavor_immersed_daily_argo", "captured_weight");
        }
        if (weight > cfg.fidaWeightBaseline) {
            double wBonus = Math.min(cfg.fidaWeightMaxBonus, (weight - cfg.fidaWeightBaseline) * cfg.fidaWeightSlope);
            if (wBonus > 0.02D) {
                mult *= (1.0D + wBonus);
                if (primaryBadge.isEmpty()) {
                    primaryBadge = "i18n:badge.module_shop_eco.quality_weight|" + String.format(Locale.ROOT, "%.1f", weight);
                }
            }
        }

        // 5. 铁魔法（Iron's Spellbooks）法术卷轴
        if ("irons_spellbooks:scroll".equals(itemId)) {
            Tag spellContainer = encodeDynamicComponent(stack, "irons_spellbooks", "spell_container");
            if (spellContainer instanceof CompoundTag scTag && scTag.contains("data", Tag.TAG_LIST)) {
                ListTag list = scTag.getList("data", Tag.TAG_COMPOUND);
                if (!list.isEmpty()) {
                    CompoundTag slot0 = list.getCompound(0);
                    String spellId = slot0.getString("id");
                    int spellLevel = Math.max(1, slot0.getInt("level"));
                    double rarityMult = resolveIronsSpellRarityMultiplier(spellId, spellLevel);
                    double levelMult = 1.0D + 0.18D * (spellLevel - 1);
                    double scrollMult = Math.min(cfg.maxTotalQualityMultiplier, rarityMult * levelMult);
                    mult *= scrollMult;
                    floorPrice = Math.max(floorPrice, Math.round(35L * scrollMult));
                    if (primaryBadge.isEmpty()) {
                        primaryBadge = "i18n:badge.module_shop_eco.quality_scroll|" + spellLevel;
                    }
                }
            }
        }

        // 6. 原版附魔书
        ItemEnchantments stored = stack.get(DataComponents.STORED_ENCHANTMENTS);
        if (stored != null && !stored.isEmpty()) {
            double enchScore = 0.0D;
            for (var entry : stored.entrySet()) {
                Holder<Enchantment> holder = entry.getKey();
                int lv = Math.max(1, entry.getIntValue());
                int weightVal = Math.max(1, holder.value().getWeight());
                int maxLv = Math.max(1, holder.value().getMaxLevel());
                double rarityFactor = Math.min(5.0D, 10.0D / weightVal);
                double lvRatio = (double) lv / (double) maxLv;
                double treasure = holder.is(EnchantmentTags.TREASURE) ? 1.40D : 1.0D;
                enchScore += rarityFactor * (0.55D + 0.75D * lvRatio) * treasure;
            }
            double bookMult = Math.min(3.50D, Math.max(1.0D, 0.85D + enchScore * 0.35D));
            mult *= bookMult;
            floorPrice = Math.max(floorPrice, Math.round(40L * enchScore));
            if (bookMult > 1.08D && primaryBadge.isEmpty()) {
                primaryBadge = "i18n:badge.module_shop_eco.quality_high_enchant";
            }
        }

        // 7. Quality Food 星级食材
        Tag qfTag = encodeDynamicComponent(stack, "quality_food", "quality");
        if (qfTag instanceof CompoundTag qf && qf.contains("level", Tag.TAG_ANY_NUMERIC)) {
            int qLv = qf.getInt("level");
            if (qLv == 1) {
                mult *= 1.15D;
                if (primaryBadge.isEmpty()) {
                    primaryBadge = "i18n:badge.module_shop_eco.quality_iron_star";
                }
            } else if (qLv == 2) {
                mult *= 1.35D;
                if (primaryBadge.isEmpty()) {
                    primaryBadge = "i18n:badge.module_shop_eco.quality_gold_star";
                }
            } else if (qLv >= 3) {
                mult *= 1.65D;
                if (primaryBadge.isEmpty()) {
                    primaryBadge = "i18n:badge.module_shop_eco.quality_diamond_star";
                }
            }
        }

        mult = Math.min(Math.max(0.10D, mult), cfg.maxTotalQualityMultiplier);
        return new QualityResult(false, mult, floorPrice, primaryBadge);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Tag encodeDynamicComponent(ItemStack stack, String namespace, String path) {
        try {
            ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(namespace, path);
            Optional<DataComponentType<?>> opt = BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(rl);
            if (opt.isEmpty()) {
                return null;
            }
            DataComponentType type = opt.get();
            Object val = stack.get(type);
            if (val == null) {
                return null;
            }
            Codec codec = type.codec();
            if (codec == null) {
                return null;
            }
            return (Tag) codec.encodeStart(NbtOps.INSTANCE, val).result().orElse(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static double readDoubleComponent(ItemStack stack, String namespace, String path) {
        Tag t = encodeDynamicComponent(stack, namespace, path);
        if (t instanceof NumericTag num) {
            return num.getAsDouble();
        }
        return 0.0D;
    }

    private static double resolveIronsSpellRarityMultiplier(String spellId, int level) {
        if (spellId == null || spellId.isEmpty()) {
            return 1.0D;
        }
        try {
            if (!ironsChecked) {
                ironsChecked = true;
                if (ModList.get().isLoaded("irons_spellbooks")) {
                    Class<?> regCls = Class.forName("io.redspace.ironsspellbooks.api.registry.SpellRegistry");
                    ironsGetSpellMethod = regCls.getMethod("getSpell", ResourceLocation.class);
                    Class<?> spellCls = Class.forName("io.redspace.ironsspellbooks.api.spells.AbstractSpell");
                    ironsGetRarityMethod = spellCls.getMethod("getRarity", int.class);
                }
            }
            if (ironsGetSpellMethod != null && ironsGetRarityMethod != null) {
                Object spell = ironsGetSpellMethod.invoke(null, ResourceLocation.tryParse(spellId));
                if (spell != null) {
                    Object rarityEnum = ironsGetRarityMethod.invoke(spell, level);
                    if (rarityEnum instanceof Enum<?> e) {
                        return switch (e.name()) {
                            case "UNCOMMON" -> 1.35D;
                            case "RARE" -> 1.80D;
                            case "EPIC" -> 2.50D;
                            case "LEGENDARY" -> 3.60D;
                            default -> 1.00D;
                        };
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return 1.0D;
    }
}
