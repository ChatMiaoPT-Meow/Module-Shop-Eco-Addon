package cn.autoforged.module_shop_eco.eco.profession;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 八大职业配置文件模型（{@code config/module_shop_eco/professions.json}）。
 *
 * <p>前 6 大职业（战斗、附魔、药水、农牧、厨师、钓鱼）纯原版默认 {@code "always"} 开启；
 * 【调酒师】与【魔导师】默认 {@code "auto"} 智能显隐，检测到对应模组时自动亮出。
 */
public final class ProfessionConfig {
    private static final class LogHolder {
        private static final Logger LOG = LoggerFactory.getLogger("module_shop_eco/professions");
    }

    private static final class GsonHolder {
        private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    }

    public static final String COMBAT = "combat";
    public static final String ENCHANTING = "enchanting";
    public static final String BREWING = "brewing";
    public static final String FARMING = "farming";
    public static final String COOKING = "cooking";
    public static final String FISHING = "fishing";
    public static final String BARTENDING = "bartending";
    public static final String ARCHMAGE = "archmage";

    public static final class ProfessionSpec {
        public String id;
        public String nameZh;
        public String nameEn;
        public String descZh;
        public String descEn;
        public String iconItem;
        public String fallbackIconItem;
        public String enableMode = "always";
        public List<String> autoDetectMods = new ArrayList<>();
        public List<String> outputMatchers = new ArrayList<>();

        public ProfessionSpec() {
        }

        public ProfessionSpec(String id, String nameZh, String nameEn, String descZh, String descEn,
                              String iconItem, String fallbackIconItem, String enableMode,
                              List<String> autoDetectMods, List<String> outputMatchers) {
            this.id = id;
            this.nameZh = nameZh;
            this.nameEn = nameEn;
            this.descZh = descZh;
            this.descEn = descEn;
            this.iconItem = iconItem;
            this.fallbackIconItem = fallbackIconItem;
            this.enableMode = enableMode;
            this.autoDetectMods = new ArrayList<>(autoDetectMods);
            this.outputMatchers = new ArrayList<>(outputMatchers);
        }

        public boolean isEnabledRuntime() {
            if (enableMode == null || enableMode.isBlank() || "always".equalsIgnoreCase(enableMode)
                    || "true".equalsIgnoreCase(enableMode)) {
                return true;
            }
            if ("false".equalsIgnoreCase(enableMode) || "off".equalsIgnoreCase(enableMode)) {
                return false;
            }
            if ("auto".equalsIgnoreCase(enableMode)) {
                try {
                    ModList modList = ModList.get();
                    if (modList == null) {
                        return false;
                    }
                    for (String modId : autoDetectMods) {
                        if (modId != null && !modId.isBlank() && modList.isLoaded(modId.trim())) {
                            return true;
                        }
                    }
                } catch (Throwable ignored) {
                }
                return false;
            }
            return true;
        }
    }

    public List<ProfessionSpec> professions = new ArrayList<>();
    public List<String> boundCookingBlocks = new ArrayList<>();
    public List<String> boundBartendingBlocks = new ArrayList<>();

    public int maxLevel = 100;
    public double starterPriceBonus = 0.05D;
    public double maxPriceBonus = 0.60D;
    public long xpBase = 50L;
    public long xpLinear = 10L;
    public double xpQuad = 0.5D;
    public List<Long> levelXpTable = new ArrayList<>();
    public List<Double> levelBonusCaps = new ArrayList<>();

    private static volatile ProfessionConfig instance;

    public static ProfessionConfig getIfLoaded() {
        return instance;
    }

    public static synchronized ProfessionConfig get() {
        if (instance == null) {
            reload();
        }
        return instance;
    }

    public int resolvedMaxLevel() {
        return Math.max(2, Math.min(500, this.maxLevel <= 0 ? 100 : this.maxLevel));
    }

    public static long formulaXp(int level, long base, long linear, double quad) {
        int lv = Math.max(1, level);
        long b = Math.max(0L, base);
        long l = Math.max(0L, linear);
        double q = Math.max(0.0D, quad);
        return Math.max(1L, Math.round(b + l * (double) lv + q * (double) lv * (double) lv));
    }

    public long xpRequiredForNextLevel(int currentLevel) {
        int maxLv = resolvedMaxLevel();
        if (currentLevel >= maxLv) {
            return 0L;
        }
        int lv = Math.max(1, currentLevel);
        int idx = lv - 1;
        if (this.levelXpTable != null && idx >= 0 && idx < this.levelXpTable.size()) {
            Long custom = this.levelXpTable.get(idx);
            if (custom != null && custom > 0L) {
                return custom;
            }
        }
        return formulaXp(lv, this.xpBase, this.xpLinear, this.xpQuad);
    }

    public double bonusRatioForLevel(int level, double fallbackMaxBonus) {
        int maxLv = resolvedMaxLevel();
        int lv = Math.max(1, Math.min(maxLv, level));
        int idx = lv - 1;
        if (this.levelBonusCaps != null && idx >= 0 && idx < this.levelBonusCaps.size()) {
            Double custom = this.levelBonusCaps.get(idx);
            if (custom != null && custom >= 0.0D && Double.isFinite(custom)) {
                return Math.min(5.0D, custom);
            }
        }
        double top = Math.max(0.0D, Math.min(5.0D, this.maxPriceBonus >= 0.0D ? this.maxPriceBonus : fallbackMaxBonus));
        double starter = Math.min(Math.max(0.0D, this.starterPriceBonus), top);
        return starter + (top - starter) * ((lv - 1) / (double) Math.max(1, maxLv - 1));
    }

    public void sanitizeProgression() {
        this.maxLevel = Math.max(2, Math.min(500, this.maxLevel <= 0 ? 100 : this.maxLevel));
        if (!Double.isFinite(this.starterPriceBonus) || this.starterPriceBonus < 0.0D) {
            this.starterPriceBonus = 0.05D;
        }
        if (!Double.isFinite(this.maxPriceBonus) || this.maxPriceBonus < 0.0D) {
            this.maxPriceBonus = 0.60D;
        }
        this.starterPriceBonus = Math.min(5.0D, this.starterPriceBonus);
        this.maxPriceBonus = Math.min(5.0D, Math.max(this.starterPriceBonus, this.maxPriceBonus));
        if (this.xpBase < 0L) {
            this.xpBase = 50L;
        }
        if (this.xpLinear < 0L) {
            this.xpLinear = 10L;
        }
        if (!Double.isFinite(this.xpQuad) || this.xpQuad < 0.0D) {
            this.xpQuad = 0.5D;
        }
        if (this.levelXpTable == null) {
            this.levelXpTable = new ArrayList<>();
        }
        if (this.levelBonusCaps == null) {
            this.levelBonusCaps = new ArrayList<>();
        }
    }

    public static synchronized void reload() {
        ProfessionConfig defaults = createDefault();
        try {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("module_shop_eco");
            Files.createDirectories(dir);
            Path file = dir.resolve("professions.json");
            if (Files.isRegularFile(file)) {
                ProfessionConfig parsed = GsonHolder.GSON.fromJson(
                        Files.readString(file, StandardCharsets.UTF_8), ProfessionConfig.class);
                if (parsed != null && parsed.professions != null && !parsed.professions.isEmpty()) {
                    parsed.sanitizeProgression();
                    instance = parsed;
                    return;
                }
            } else {
                defaults.sanitizeProgression();
                Files.writeString(file, GsonHolder.GSON.toJson(defaults), StandardCharsets.UTF_8);
            }
        } catch (Throwable ex) {
            LogHolder.LOG.warn("[ModuleShop-Eco] 读取 professions.json 失败，使用内置默认职业配置：{}", ex.toString());
        }
        defaults.sanitizeProgression();
        instance = defaults;
    }

    public static synchronized boolean saveCurrent() {
        if (instance == null) {
            return false;
        }
        try {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("module_shop_eco");
            Files.createDirectories(dir);
            Path file = dir.resolve("professions.json");
            Files.writeString(file, GsonHolder.GSON.toJson(instance), StandardCharsets.UTF_8);
            return true;
        } catch (Throwable ex) {
            LogHolder.LOG.warn("[ModuleShop-Eco] 保存 professions.json 失败：{}", ex.toString());
            return false;
        }
    }

    /** 切换某个方块 ID 在厨师绑定表中的状态（返回 true=已绑定，false=已解绑）。 */
    public static synchronized boolean toggleCookingBlock(String blockId) {
        if (blockId == null || blockId.isBlank()) {
            return false;
        }
        ProfessionConfig cfg = get();
        String norm = blockId.trim().toLowerCase(Locale.ROOT);
        if (cfg.boundCookingBlocks.removeIf(s -> s != null && s.trim().equalsIgnoreCase(norm))) {
            saveCurrent();
            return false;
        }
        cfg.boundCookingBlocks.add(norm);
        saveCurrent();
        return true;
    }

    public boolean isCookingBlockBound(String blockId) {
        return matchesBlockList(boundCookingBlocks, blockId);
    }

    public boolean isBartendingBlockBound(String blockId) {
        return matchesBlockList(boundBartendingBlocks, blockId);
    }

    private static boolean matchesBlockList(List<String> patterns, String blockId) {
        if (patterns == null || blockId == null || blockId.isEmpty()) {
            return false;
        }
        String lower = blockId.toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        String ns = colon > 0 ? lower.substring(0, colon) : "";
        for (String p : patterns) {
            if (p == null || p.isBlank()) {
                continue;
            }
            String clean = p.trim().toLowerCase(Locale.ROOT);
            if (clean.endsWith(":*")) {
                String wantNs = clean.substring(0, clean.length() - 2);
                if (wantNs.equals(ns)) {
                    return true;
                }
            } else if (clean.equals(lower)) {
                return true;
            }
        }
        return false;
    }

    public Map<String, ProfessionSpec> activeMap() {
        Map<String, ProfessionSpec> map = new LinkedHashMap<>();
        for (ProfessionSpec spec : professions) {
            if (spec != null && spec.id != null && !spec.id.isBlank() && spec.isEnabledRuntime()) {
                map.put(spec.id, spec);
            }
        }
        return map;
    }

    public static ProfessionConfig createDefault() {
        ProfessionConfig cfg = new ProfessionConfig();

        cfg.boundCookingBlocks = new ArrayList<>(List.of(
                "minecraft:smoker",
                "minecraft:campfire",
                "minecraft:soul_campfire",
                "kaleidoscope_cookery:wok",
                "kaleidoscope_cookery:pot",
                "kaleidoscope_cookery:stove",
                "kaleidoscope_cookery:stockpot",
                "kaleidoscope_cookery:steamer",
                "kaleidoscope_cookery:shawarma_spit",
                "kaleidoscope_cookery:teapot",
                "kaleidoscope_cookery:millstone",
                "kaleidoscope_cookery:enamel_basin",
                "kaleidoscope_nether:nether_stove",
                "kaleidoscope_end:end_stove",
                "fidworkblock:pot",
                "fidworkblock:wok",
                "fidworkblock:fryingpan",
                "fidworkblock:pressurecooker",
                "fidworkblock:steambox",
                "fidworkblock:stove",
                "fidworkblock:dryer",
                "fidworkblock:teapot",
                "fidworkblock:jar",
                "fidworkblock:soup",
                "fidworkblock:meatmincer",
                "fidworkblock:mortar",
                "fidworkblock:squeezingmachine",
                "baishi_pantry:*",
                "bakeries:oven",
                "bakeries:toaster",
                "bakeries:blender",
                "bakeries:moka_pot",
                "bakeries:fermentation_box",
                "bakeries:fermentation_tank",
                "bakeries:cheese_tank",
                "bakeries:milk_tank",
                "bakeries:yeast_tank",
                "bakeries:mix_block",
                "bakeries:dough_crafting_table",
                "orients_hotpot_chronicles:copper_four_grid_hotpot",
                "orients_hotpot_chronicles:copper_nine_grid_hotpot",
                "orients_hotpot_chronicles:copper_round_yuanyang_hotpot",
                "orients_hotpot_chronicles:copper_split_yuanyang_hotpot",
                "orients_hotpot_chronicles:copper_square_yuanyang_hotpot",
                "orients_hotpot_chronicles:copper_taiji_yuanyang_hotpot",
                "orients_hotpot_chronicles:iron_four_grid_hotpot",
                "orients_hotpot_chronicles:iron_nine_grid_hotpot",
                "orients_hotpot_chronicles:iron_round_yuanyang_hotpot",
                "orients_hotpot_chronicles:iron_split_yuanyang_hotpot",
                "orients_hotpot_chronicles:iron_square_yuanyang_hotpot",
                "orients_hotpot_chronicles:iron_taiji_yuanyang_hotpot",
                "bountifulfares:fermentation_vessel",
                "bountifulfares:gristmill",
                "farmersdelight:cooking_pot",
                "farmersdelight:skillet",
                "farmersdelight:stove"
        ));

        cfg.boundBartendingBlocks = new ArrayList<>(List.of(
                "kaleidoscope_tavern:barrel",
                "kaleidoscope_tavern:tap",
                "kaleidoscope_tavern:pressing_tub",
                "kaleidoscope_tavern:empty_glassware",
                "kaleidoscope_world_liquor:freezer",
                "kaleidoscope_world_liquor:bamboo_barrel",
                "vinery:fermentation_barrel",
                "vinery:apple_press",
                "brewinandchewin:keg"
        ));

        cfg.professions.add(new ProfessionSpec(
                COMBAT, "战斗", "Combat",
                "亲手击杀怪物与Boss获得经验，提升怪物战利品的官方收购价值",
                "Slay monsters and bosses for XP; increases monster loot sell value",
                "minecraft:diamond_sword", "minecraft:iron_sword", "always", List.of(),
                List.of(
                        "minecraft:rotten_flesh", "minecraft:bone", "minecraft:gunpowder", "minecraft:string",
                        "minecraft:spider_eye", "minecraft:ender_pearl", "minecraft:blaze_rod", "minecraft:ghast_tear",
                        "minecraft:slime_ball", "minecraft:magma_cream", "minecraft:phantom_membrane",
                        "minecraft:prismarine_shard", "minecraft:prismarine_crystals", "minecraft:shulker_shell",
                        "minecraft:nether_star", "minecraft:wither_skeleton_skull", "minecraft:breeze_rod",
                        "upgrade_aquatic:thrasher_tooth", "takesapillage:ravager_horn",
                        "cataclysm:*", "twilightforest:*", "irons_artifice:*"
                )
        ));

        cfg.professions.add(new ProfessionSpec(
                ENCHANTING, "附魔", "Enchanting",
                "使用附魔台消耗经验成功附魔获得经验，提升附魔书的官方收购价值",
                "Enchant items at an Enchanting Table for XP; increases Enchanted Book sell value",
                "minecraft:enchanting_table", "minecraft:enchanted_book", "always", List.of(),
                List.of("minecraft:enchanted_book")
        ));

        cfg.professions.add(new ProfessionSpec(
                BREWING, "药水", "Potions",
                "使用酿造台炼成药水获得经验，提升原版药水类的官方收购价值",
                "Brew fresh potions in a Brewing Stand for XP; increases potion sell value",
                "minecraft:brewing_stand", "minecraft:potion", "always", List.of(),
                List.of("minecraft:potion", "minecraft:splash_potion", "minecraft:lingering_potion")
        ));

        cfg.professions.add(new ProfessionSpec(
                FARMING, "农牧", "Farming & Ranching",
                "收获成熟农作物与饲养畜牧获得经验，提升基础作物和生鲜食材的收购价值",
                "Harvest mature crops and tend livestock for XP; increases raw crops & livestock sell value",
                "minecraft:golden_hoe", "minecraft:wheat", "always", List.of(),
                List.of(
                        "minecraft:wheat", "minecraft:carrot", "minecraft:potato", "minecraft:beetroot",
                        "minecraft:sugar_cane", "minecraft:pumpkin", "minecraft:melon_slice", "minecraft:melon",
                        "minecraft:sweet_berries", "minecraft:glow_berries", "minecraft:cocoa_beans",
                        "minecraft:apple", "minecraft:nether_wart", "minecraft:cactus", "minecraft:bamboo",
                        "minecraft:egg", "minecraft:milk_bucket", "minecraft:leather", "minecraft:rabbit_hide",
                        "minecraft:feather", "minecraft:honey_bottle", "minecraft:honeycomb",
                        "minecraft:beef", "minecraft:porkchop", "minecraft:chicken", "minecraft:mutton", "minecraft:rabbit",
                        "#minecraft:wool", "#c:crops", "#c:seeds", "#c:eggs",
                        "flavor_immersed_daily_argo:*", "guaniao:*", "wilderflowers:*", "kaleidoscope_flora:*"
                )
        ));

        cfg.professions.add(new ProfessionSpec(
                COOKING, "厨师", "Chef",
                "从绑定的做饭方块端出熟食成品获得经验，提升菜肴甜点与火锅熟食的收购价值",
                "Cook dishes in bound kitchen blocks for XP; increases cooked dishes & bakery sell value",
                "minecraft:smoker", "minecraft:cooked_beef", "always", List.of(),
                List.of(
                        "minecraft:cooked_beef", "minecraft:cooked_porkchop", "minecraft:cooked_chicken",
                        "minecraft:cooked_mutton", "minecraft:cooked_rabbit", "minecraft:cooked_cod",
                        "minecraft:cooked_salmon", "minecraft:baked_potato", "minecraft:bread",
                        "minecraft:pumpkin_pie", "minecraft:cake", "minecraft:cookie", "minecraft:golden_carrot",
                        "minecraft:rabbit_stew", "minecraft:mushroom_stew", "minecraft:beetroot_soup",
                        "upgrade_aquatic:cooked_pike", "upgrade_aquatic:cooked_perch", "upgrade_aquatic:cooked_lionfish",
                        "tlm_overture:sweet_berry_cake", "tlm_overture:sweet_berry_candy",
                        "kaleidoscope_cookery:*", "kaleidoscope_chinesefood:*", "kaleidoscope_nether:*",
                        "kaleidoscope_end:*", "baishi_pantry:*",
                        "fidworkblock:*", "flavor_immersed_daily:*", "bakeries:*",
                        "orients_hotpot_chronicles:*", "bountifulfares:*", "farmersdelight:*"
                )
        ));

        cfg.professions.add(new ProfessionSpec(
                FISHING, "钓鱼", "Fishing",
                "亲手垂钓起竿获得经验（支持原版/捕星者/东篱遛鱼），提升鱼类与海鲜的收购价值",
                "Catch fish with rods & minigames for XP; increases fish & seafood sell value",
                "minecraft:fishing_rod", "minecraft:cod", "always", List.of(),
                List.of(
                        "#minecraft:fishes", "minecraft:cod", "minecraft:salmon", "minecraft:tropical_fish",
                        "minecraft:pufferfish", "minecraft:nautilus_shell",
                        "upgrade_aquatic:pike", "upgrade_aquatic:perch", "upgrade_aquatic:lionfish",
                        "kaleidoscope_chinesefood:yellow_croaker",
                        "starcatcher:*"
                )
        ));

        cfg.professions.add(new ProfessionSpec(
                BARTENDING, "调酒师", "Bartender",
                "酒桶陈酿接酒与调酒壶摇酒获得经验，提升果酒、名酒与鸡尾酒的收购价值",
                "Age wines in barrels and shake cocktails for XP; increases wines & cocktails sell value",
                "kaleidoscope_tavern:barrel", "minecraft:honey_bottle", "auto",
                List.of("kaleidoscope_tavern", "kaleidoscope_dim_wine", "kaleidoscope_world_liquor",
                        "vinery", "brewery", "brewinandchewin"),
                List.of(
                        "kaleidoscope_tavern:*", "kaleidoscope_dim_wine:*", "kaleidoscope_world_liquor:*",
                        "vinery:*", "brewery:*", "brewinandchewin:*"
                )
        ));

        cfg.professions.add(new ProfessionSpec(
                ARCHMAGE, "魔导师", "Archmage",
                "抄写法术卷轴、奥术铁砧升阶与炼金锅熬墨获得经验，提升卷轴与奥术秘药的收购价值",
                "Inscribe spell scrolls, upgrade on Arcane Anvil & brew arcane inks for XP",
                "irons_spellbooks:scroll", "minecraft:writable_book", "auto",
                List.of("irons_spellbooks", "ars_nouveau"),
                List.of("irons_spellbooks:*", "ars_nouveau:*")
        ));

        return cfg;
    }
}
