package cn.autoforged.module_shop_eco.eco.profession;

import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.EcoMod;
import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.AbstractGolem;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.MushroomCow;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.animal.SnowGolem;
import net.minecraft.world.entity.animal.goat.Goat;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BambooSaplingBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MangrovePropaguleBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.PumpkinBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.brewing.PlayerBrewedPotionEvent;
import net.minecraftforge.event.brewing.PotionBrewEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.ItemFishedEvent;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerXpEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 八大职业真人行为检测与防刷过滤监听器（纯 Forge 1.20.1 服务端事件，100% 软联动，零第三方模组编译期依赖）。
 */
@Mod.EventBusSubscriber(modid = EcoMod.MODID)
public final class ProfessionBehaviorListeners {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_eco/listeners");
    private static final String FRESH_BREW_MARKER = "ms_eco_fresh_brew";

    private static final Map<String, Integer> COMBAT_REGION_KILLS = new ConcurrentHashMap<>();
    private static long lastCombatCleanupMinute = -1L;

    private static final Map<UUID, Long> MILK_COOLDOWN = new ConcurrentHashMap<>();
    private static final List<PendingBreakDropCheck> PENDING_BREAK_DROPS = new ArrayList<>();
    private static final List<PendingRightClickCheck> PENDING_RIGHT_CLICKS = new ArrayList<>();

    private static final Map<UUID, TrackedMenuSession> OPEN_MENUS = new ConcurrentHashMap<>();
    private static final Map<UUID, RecentCookingBlockClick> RECENT_COOKING_BLOCK_CLICKS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<String>> CLASS_HIERARCHY_CACHE = new ConcurrentHashMap<>();

    private static final Map<UUID, Long> LAST_FISH_AWARD_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> RECENT_BOBBER_RETRIEVE_SOUND_TICK = new ConcurrentHashMap<>();

    private static final List<PendingBarrelTapWatch> PENDING_TAP_WATCHES = new ArrayList<>();

    private static volatile boolean optionalHooksRegistered;

    private ProfessionBehaviorListeners() {
    }

    public static void clearTransientCaches() {
        COMBAT_REGION_KILLS.clear();
        MILK_COOLDOWN.clear();
        OPEN_MENUS.clear();
        RECENT_COOKING_BLOCK_CLICKS.clear();
        LAST_FISH_AWARD_TICK.clear();
        RECENT_BOBBER_RETRIEVE_SOUND_TICK.clear();
        synchronized (PENDING_BREAK_DROPS) {
            PENDING_BREAK_DROPS.clear();
        }
        synchronized (PENDING_RIGHT_CLICKS) {
            PENDING_RIGHT_CLICKS.clear();
        }
        synchronized (PENDING_TAP_WATCHES) {
            PENDING_TAP_WATCHES.clear();
        }
    }

    private record RecentCookingBlockClick(String blockId, BlockPos pos, long gameTime) {}

    private static List<String> collectHierarchyNames(Class<?> cls) {
        return CLASS_HIERARCHY_CACHE.computeIfAbsent(cls, c -> {
            List<String> names = new ArrayList<>();
            for (Class<?> cur = c; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
                names.add(cur.getName().toLowerCase(Locale.ROOT));
                for (Class<?> iface : cur.getInterfaces()) {
                    addInterfaceHierarchy(iface, names);
                }
            }
            return List.copyOf(names);
        });
    }

    private static void addInterfaceHierarchy(Class<?> iface, List<String> out) {
        String name = iface.getName().toLowerCase(Locale.ROOT);
        if (!out.contains(name)) {
            out.add(name);
        }
        for (Class<?> parent : iface.getInterfaces()) {
            addInterfaceHierarchy(parent, out);
        }
    }

    private static final TagKey<Item> TAG_FORGE_SEEDS = TagKey.create(
            Registries.ITEM, new ResourceLocation("forge", "seeds"));
    private static final TagKey<Item> TAG_C_SEEDS = TagKey.create(
            Registries.ITEM, new ResourceLocation("c", "seeds"));
    private static final TagKey<Item> TAG_FID_SEEDS = TagKey.create(
            Registries.ITEM, new ResourceLocation("fid", "seeds"));
    private static final TagKey<Item> TAG_FORGE_CROPS = TagKey.create(
            Registries.ITEM, new ResourceLocation("forge", "crops"));
    private static final TagKey<Item> TAG_C_CROPS = TagKey.create(
            Registries.ITEM, new ResourceLocation("c", "crops"));

    private record PendingBreakDropCheck(
            UUID playerId,
            ServerLevel level,
            BlockPos pos,
            List<UUID> dropsBefore
    ) {}

    private record PendingRightClickCheck(
            UUID playerId,
            ServerLevel level,
            BlockPos pos,
            String blockId,
            int beforeMaturityScore,
            int beforeHoneyLevel,
            boolean isCookingBlock,
            boolean isBartendingBlock,
            boolean isAlchemistCauldron,
            boolean isHangingFruit,
            boolean heldShakerHadResult,
            Map<String, Integer> bagBefore,
            List<UUID> nearbyDropsBefore,
            Map<BlockPos, String> areaHarvestTargets,
            List<BlockPos> stickFruitTargets
    ) {}

    private static final class TrackedMenuSession {
        final int containerId;
        final String mode;
        final String blockId;
        Map<String, Integer> playerOutputsSnapshot;
        ItemStack anvilIn0 = ItemStack.EMPTY;
        ItemStack anvilIn1 = ItemStack.EMPTY;

        TrackedMenuSession(int containerId, String mode, String blockId, Map<String, Integer> snapshot) {
            this.containerId = containerId;
            this.mode = mode;
            this.blockId = blockId;
            this.playerOutputsSnapshot = snapshot;
        }
    }

    private static final class PendingBarrelTapWatch {
        final UUID playerId;
        final ServerLevel level;
        final BlockPos barrelPos;
        int lastOutputCount;
        int brewLevel;
        int ticksRemaining;

        PendingBarrelTapWatch(UUID playerId, ServerLevel level, BlockPos barrelPos, int lastOutputCount, int brewLevel) {
            this.playerId = playerId;
            this.level = level;
            this.barrelPos = barrelPos;
            this.lastOutputCount = lastOutputCount;
            this.brewLevel = brewLevel;
            this.ticksRemaining = 50;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static synchronized void registerOptionalModHooks() {
        if (optionalHooksRegistered) {
            return;
        }
        optionalHooksRegistered = true;
        try {
            if (ModList.get().isLoaded("irons_spellbooks")) {
                Class<? extends Event> inscribeCls = (Class<? extends Event>) Class.forName(
                        "io.redspace.ironsspellbooks.api.events.InscribeSpellEvent");
                Method getEntity = inscribeCls.getMethod("getEntity");
                Method getSpellData = inscribeCls.getMethod("getSpellData");
                MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, (Class) inscribeCls, event -> {
                    try {
                        if (((Event) event).isCancelable() && ((Event) event).isCanceled()) {
                            return;
                        }
                        Object playerObj = getEntity.invoke(event);
                        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(playerObj instanceof Entity e ? e : null);
                        if (sp == null) {
                            return;
                        }
                        Object spellData = getSpellData.invoke(event);
                        long xp = computeIronsSpellDataXp(spellData);
                        ProfessionManager.grantXp(sp, ProfessionConfig.ARCHMAGE, xp, "inscribe");
                    } catch (Throwable ignored) {
                    }
                });
                LOG.info("[ModuleShop-Eco] 已软联动挂载 Iron's Spellbooks 卷轴抄写事件（魔导师）");
            }
        } catch (Throwable ex) {
            LOG.warn("[ModuleShop-Eco] 软联动挂载可选魔法事件跳过：{}", ex.toString());
        }
    }

    private static long computeIronsSpellDataXp(Object spellData) {
        if (spellData == null) {
            return 18L;
        }
        try {
            Method getRarity = spellData.getClass().getMethod("getRarity");
            Method getLevel = spellData.getClass().getMethod("getLevel");
            Object rarity = getRarity.invoke(spellData);
            int lv = Math.max(1, (Integer) getLevel.invoke(spellData));
            long base = 15L;
            if (rarity instanceof Enum<?> e) {
                base = switch (e.name()) {
                    case "UNCOMMON" -> 24L;
                    case "RARE" -> 38L;
                    case "EPIC" -> 60L;
                    case "LEGENDARY" -> 95L;
                    default -> 15L;
                };
            }
            return base + (lv - 1) * 4L;
        } catch (Throwable ignored) {
            return 18L;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !ProfessionManager.isEnabled()) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (victim == null || victim.level().isClientSide()) {
            return;
        }
        ServerPlayer killer = resolveRealPlayerAttacker(event.getSource().getEntity(), event.getSource().getDirectEntity());
        if (killer == null) {
            return;
        }
        if (victim == killer || isSummonOrPetOrNpc(victim)) {
            return;
        }
        ResourceLocation victimKey = BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType());
        String ns = victimKey != null ? victimKey.getNamespace() : "";
        String path = victimKey != null ? victimKey.getPath() : "";

        boolean isEnemy = victim instanceof Enemy;
        boolean isBoss = ProfessionOutputFilter.isHostileBossCandidate(
                ns, path, victim.getMaxHealth(),
                victim.getType().is(EntityTypeTags.RAIDERS),
                isEnemy,
                victim.getType().getCategory().isFriendly(),
                victim instanceof Animal,
                victim instanceof AbstractGolem && !isEnemy,
                false);
        if (isEnemy || isBoss) {
            float maxHp = Math.max(1.0F, victim.getMaxHealth());
            long baseXp;
            if (maxHp >= 200.0F) {
                baseXp = 120L;
            } else if (maxHp >= 80.0F) {
                baseXp = 45L;
            } else if (maxHp >= 35.0F) {
                baseXp = 14L;
            } else {
                baseXp = 6L;
            }

            if (!isBoss) {
                double decay = computeGrinderDecay(killer, victim.blockPosition());
                baseXp = Math.round(baseXp * decay);
            }
            if (baseXp > 0L) {
                ProfessionManager.grantXp(killer, ProfessionConfig.COMBAT, baseXp, "kill_mob");
            }
            return;
        }

        if (isAdultLivestock(victim)) {
            ProfessionManager.grantXp(killer, ProfessionConfig.FARMING, 6L, "butcher");
        }
    }

    private static ServerPlayer resolveRealPlayerAttacker(Entity sourceEntity, Entity directEntity) {
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(sourceEntity);
        if (sp != null) {
            return sp;
        }
        if (directEntity instanceof Projectile proj && proj.getOwner() != null) {
            return RealPlayerGuard.asRealSurvivalPlayer(proj.getOwner());
        }
        return RealPlayerGuard.asRealSurvivalPlayer(directEntity);
    }

    private static double computeGrinderDecay(ServerPlayer player, BlockPos pos) {
        long nowMinute = System.currentTimeMillis() / 60_000L;
        if (nowMinute != lastCombatCleanupMinute) {
            lastCombatCleanupMinute = nowMinute;
            String suffix = "|" + nowMinute;
            COMBAT_REGION_KILLS.keySet().removeIf(k -> !k.endsWith(suffix));
        }
        int rx = (pos.getX() >> 4) / 3;
        int rz = (pos.getZ() >> 4) / 3;
        String key = player.getUUID() + "|" + rx + "|" + rz + "|" + nowMinute;
        int count = COMBAT_REGION_KILLS.merge(key, 1, Integer::sum);
        int threshold = Math.max(5, EcoConfig.combatGrinderKillThreshold());
        if (count <= threshold) {
            return 1.0D;
        }
        if (count >= threshold * 2) {
            return 0.0D;
        }
        return (double) (threshold * 2 - count) / (double) threshold;
    }

    private static boolean isSummonOrPetOrNpc(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String ns = id != null ? id.getNamespace() : "";
        String path = id != null ? id.getPath() : "";
        boolean isTamable = entity instanceof TamableAnimal;
        boolean isOwnedNonHorse = !(entity instanceof AbstractHorse)
                && entity instanceof OwnableEntity ownable
                && ownable.getOwnerUUID() != null;
        boolean isTamedHorse = entity instanceof AbstractHorse horse && horse.isTamed();
        boolean isNpc = entity instanceof Npc;
        return ProfessionOutputFilter.isSummonOrPetOrNpc(
                ns, path, isTamable, isOwnedNonHorse, isTamedHorse, isNpc,
                collectHierarchyNames(entity.getClass()));
    }

    private static boolean isAdultLivestock(LivingEntity entity) {
        if (entity == null || entity.isBaby() || isSummonOrPetOrNpc(entity)) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String ns = id != null ? id.getNamespace() : "";
        String path = id != null ? id.getPath() : "";
        boolean fidaLoaded = ModList.get().isLoaded("flavor_immersed_daily_argo");
        return ProfessionOutputFilter.isAdultButcherLivestockId(
                ns, path, entity instanceof Animal, fidaLoaded);
    }

    private static boolean isBreedableLivestock(LivingEntity entity) {
        if (entity == null || isSummonOrPetOrNpc(entity)) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String ns = id != null ? id.getNamespace() : "";
        String path = id != null ? id.getPath() : "";
        return ProfessionOutputFilter.isBreedableLivestockId(
                ns, path, entity instanceof Animal);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerLevelChange(PlayerXpEvent.LevelChange event) {
        if (event.isCanceled() || event.getLevels() >= 0 || !ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getEntity());
        if (sp == null) {
            return;
        }
        if (sp.containerMenu instanceof EnchantmentMenu) {
            int tier = Math.min(3, Math.max(1, -event.getLevels()));
            long xp = switch (tier) {
                case 1 -> 12L;
                case 2 -> 28L;
                default -> 55L;
            };
            ProfessionManager.grantXp(sp, ProfessionConfig.ENCHANTING, xp, "enchant_table");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPotionBrewPost(PotionBrewEvent.Post event) {
        if (!ProfessionManager.isEnabled()) {
            return;
        }
        for (int i = 0; i < Math.min(3, event.getLength()); i++) {
            ItemStack stack = event.getItem(i);
            if (!stack.isEmpty() && stack.getItem() instanceof PotionItem && !isPlainWaterBottle(stack)) {
                markFreshBrewedPotion(stack);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerBrewedPotion(PlayerBrewedPotionEvent event) {
        if (!ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getEntity());
        ItemStack stack = event.getStack();
        if (sp == null || stack == null || stack.isEmpty()) {
            return;
        }
        if (consumeFreshBrewedMarker(stack) && !isPlainWaterBottle(stack)) {
            ProfessionManager.grantXp(sp, ProfessionConfig.BREWING, 18L * Math.max(1, stack.getCount()), "brewing_stand");
        }
    }

    private static boolean isPlainWaterBottle(ItemStack stack) {
        Potion potion = PotionUtils.getPotion(stack);
        if (potion == null || potion == Potions.EMPTY) {
            return true;
        }
        return potion == Potions.WATER || potion == Potions.MUNDANE || potion == Potions.THICK;
    }

    private static void markFreshBrewedPotion(ItemStack stack) {
        stack.getOrCreateTag().putBoolean(FRESH_BREW_MARKER, true);
    }

    private static boolean consumeFreshBrewedMarker(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.getBoolean(FRESH_BREW_MARKER)) {
            return false;
        }
        stack.removeTagKey(FRESH_BREW_MARKER);
        if (stack.getTag() != null && stack.getTag().isEmpty()) {
            stack.setTag(null);
        }
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBlockPlaced(BlockEvent.EntityPlaceEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof Level level) || level.isClientSide()) {
            return;
        }
        Block block = event.getPlacedBlock().getBlock();
        if (isPlaceTrackablePlant(block) || isHangingFruitBlock(block) || isForageableGrassBlock(block)) {
            PlacedBlockTracker.markPlaced(level, event.getPos());
        }
    }

    private static boolean isPlaceTrackablePlant(Block block) {
        return block == Blocks.MELON || block == Blocks.PUMPKIN || block instanceof PumpkinBlock
                || block instanceof SugarCaneBlock || block instanceof BambooStalkBlock
                || block instanceof CactusBlock || block instanceof CocoaBlock;
    }

    private static boolean isHangingFruitBlock(Block block) {
        String cls = block.getClass().getSimpleName();
        return "HangingFruitBlock".equals(cls) || "FallingFruitBlock".equals(cls);
    }

    private static boolean isForageableGrassBlock(Block block) {
        return block == Blocks.GRASS || block == Blocks.TALL_GRASS
                || block == Blocks.FERN || block == Blocks.LARGE_FERN;
    }

    private static boolean isForageableSeedOrCropDrop(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.is(TAG_FORGE_SEEDS) || stack.is(TAG_C_SEEDS) || stack.is(TAG_FID_SEEDS)
                || stack.is(TAG_FORGE_CROPS) || stack.is(TAG_C_CROPS)) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) {
            return false;
        }
        String ns = id.getNamespace();
        String path = id.getPath();
        return ("flavor_immersed_daily".equals(ns) || "flavor_immersed_daily_argo".equals(ns))
                && (path.endsWith("_seeds") || path.endsWith("_seed") || path.contains("shepherds_purse"));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (event.isCanceled() || !ProfessionManager.isEnabled() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getPlayer());
        if (sp == null) {
            return;
        }
        BlockPos pos = event.getPos();
        BlockState state = event.getState();
        Block block = state.getBlock();

        if (isPlaceTrackablePlant(block)) {
            if (PlacedBlockTracker.consumeIfPlayerPlaced(level, pos)) {
                return;
            }
            if (block instanceof CocoaBlock) {
                if (state.getValue(CocoaBlock.AGE) >= CocoaBlock.MAX_AGE) {
                    ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L, "harvest_cocoa");
                }
                return;
            }
            ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 3L, "harvest_natural");
            return;
        }

        if (isHangingFruitBlock(block)) {
            if (!PlacedBlockTracker.consumeIfPlayerPlaced(level, pos)) {
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L, "harvest_fruit");
            }
            return;
        }

        if (block instanceof CropBlock crop && crop.isMaxAge(state)) {
            ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L, "harvest_crop");
        } else if (block instanceof NetherWartBlock && state.getValue(NetherWartBlock.AGE) >= NetherWartBlock.MAX_AGE) {
            ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L, "harvest_wart");
        } else if (block instanceof SweetBerryBushBlock && state.getValue(SweetBerryBushBlock.AGE) >= 2) {
            ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 3L, "harvest_berry");
        } else if (isCropLikeBlock(block, state) && extractMaturityScore(state) >= 100) {
            ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L, "harvest_mod_crop");
        } else if (isForageableGrassBlock(block)) {
            if (!PlacedBlockTracker.consumeIfPlayerPlaced(level, pos)) {
                List<UUID> dropsBefore = snapshotNearbyItemEntities(level, pos);
                synchronized (PENDING_BREAK_DROPS) {
                    PENDING_BREAK_DROPS.add(new PendingBreakDropCheck(
                            sp.getUUID(), level, pos.immutable(), dropsBefore));
                }
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBabySpawn(BabyEntitySpawnEvent event) {
        if (event.isCanceled() || !ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getCausedByPlayer());
        if (sp != null && isBreedableLivestock(event.getParentA())) {
            ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 12L, "breed_animal");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.isCanceled() || event.getLevel().isClientSide() || !ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getEntity());
        if (sp == null) {
            return;
        }
        ItemStack held = event.getItemStack();
        Entity target = event.getTarget();

        if (held.getItem() instanceof ShearsItem) {
            if ((target instanceof Sheep sheep && sheep.readyForShearing())
                    || (target instanceof MushroomCow mooshroom && mooshroom.readyForShearing())
                    || (target instanceof SnowGolem golem && golem.readyForShearing())) {
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 6L, "shear");
            }
            return;
        }

        if (held.is(Items.BUCKET) && (target instanceof Cow || target instanceof Goat) && !((Animal) target).isBaby()) {
            long nowTick = event.getLevel().getGameTime();
            Long until = MILK_COOLDOWN.get(target.getUUID());
            if (until == null || nowTick >= until) {
                MILK_COOLDOWN.put(target.getUUID(), nowTick + 6000L);
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 5L, "milk");
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickBlockPre(PlayerInteractEvent.RightClickBlock event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level) || !ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getEntity());
        if (sp == null) {
            return;
        }
        BlockPos pos = event.getPos().immutable();
        BlockState state = level.getBlockState(pos);
        ResourceLocation blockKey = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String blockId = blockKey == null ? "" : blockKey.toString();

        if ("minecraft:brewing_stand".equals(blockId)) {
            consumeFreshBrewedMarker(event.getItemStack());
        }

        ProfessionConfig cfg = ProfessionConfig.get();
        boolean isCooking = cfg.isCookingBlockBound(blockId);
        if (isCooking) {
            RECENT_COOKING_BLOCK_CLICKS.put(sp.getUUID(), new RecentCookingBlockClick(blockId, pos, level.getGameTime()));
        }
        boolean isBartending = cfg.isBartendingBlockBound(blockId);
        boolean isAlchCauldron = "irons_spellbooks:alchemist_cauldron".equals(blockId);

        if ("kaleidoscope_tavern:tap".equals(blockId)) {
            registerTapWatchIfAttachedToBarrel(sp, level, pos, state);
        }

        int maturityBefore = extractMaturityScore(state);
        int honeyBefore = state.hasProperty(BeehiveBlock.HONEY_LEVEL) ? state.getValue(BeehiveBlock.HONEY_LEVEL) : -1;
        boolean shakerHadResult = hasTavernShakerResult(event.getItemStack());
        boolean isHangingFruit = isHangingFruitBlock(state.getBlock());

        ItemStack heldStack = event.getItemStack();
        Map<BlockPos, String> areaHarvestTargets = collectAreaHarvestTargets(level, pos, heldStack);
        List<BlockPos> stickFruitTargets = collectStickFruitTargets(level, pos, state, heldStack);

        if (!isCooking && !isBartending && !isAlchCauldron && !isHangingFruit
                && maturityBefore < 100 && honeyBefore < 5
                && areaHarvestTargets.isEmpty() && stickFruitTargets.isEmpty()) {
            return;
        }

        Map<String, Integer> bagSnap = (isCooking || isBartending || isAlchCauldron)
                ? snapshotPlayerItems(sp) : Map.of();
        List<UUID> dropsBefore = (isCooking || isBartending)
                ? snapshotNearbyItemEntities(level, pos) : List.of();

        synchronized (PENDING_RIGHT_CLICKS) {
            PENDING_RIGHT_CLICKS.add(new PendingRightClickCheck(
                    sp.getUUID(), level, pos, blockId,
                    maturityBefore, honeyBefore,
                    isCooking, isBartending, isAlchCauldron,
                    isHangingFruit, shakerHadResult, bagSnap, dropsBefore,
                    areaHarvestTargets, stickFruitTargets
            ));
        }
    }

    private static boolean hasFruitingBooleanProperty(BlockState state) {
        for (Property<?> prop : state.getProperties()) {
            if (prop instanceof BooleanProperty) {
                String name = prop.getName().toLowerCase(Locale.ROOT);
                if (name.equals("berries") || name.equals("has_fruit") || name.equals("ripe")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isNonCropStageOrFruitBlock(Block block, BlockState state) {
        if (block instanceof SaplingBlock
                || block instanceof MangrovePropaguleBlock
                || block instanceof BambooSaplingBlock
                || block instanceof CactusBlock
                || block instanceof SugarCaneBlock
                || block instanceof BambooStalkBlock) {
            return true;
        }
        if (block instanceof GrowingPlantBlock && !hasFruitingBooleanProperty(state)) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        String blockId = id != null ? id.toString() : "";
        return ProfessionOutputFilter.isNonCropStageOrFruitBlockName(blockId, block.getClass().getName());
    }

    private static boolean isCropLikeBlock(Block block, BlockState state) {
        if (isNonCropStageOrFruitBlock(block, state)) {
            return false;
        }
        return block instanceof CropBlock
                || block instanceof BushBlock
                || block instanceof StemBlock
                || block instanceof BonemealableBlock
                || block instanceof LeavesBlock
                || isHangingFruitBlock(block);
    }

    private static boolean isAreaHarvestTool(ItemStack held) {
        if (held == null || held.isEmpty()) {
            return false;
        }
        if (held.getItem() instanceof HoeItem) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(held.getItem());
        if (id == null) {
            return false;
        }
        String path = id.getPath();
        return path.contains("sickle") || path.contains("scythe");
    }

    private static Map<BlockPos, String> collectAreaHarvestTargets(ServerLevel level, BlockPos center, ItemStack held) {
        if (!isAreaHarvestTool(held)) {
            return Map.of();
        }
        Map<BlockPos, String> targets = new HashMap<>();
        for (BlockPos scanPos : BlockPos.betweenClosed(center.offset(-1, -1, -1), center.offset(1, 1, 1))) {
            BlockState s = level.getBlockState(scanPos);
            if (isCropLikeBlock(s.getBlock(), s) && extractMaturityScore(s) >= 100) {
                ResourceLocation key = BuiltInRegistries.BLOCK.getKey(s.getBlock());
                targets.put(scanPos.immutable(), key == null ? "" : key.toString());
            }
        }
        return targets.isEmpty() ? Map.of() : Map.copyOf(targets);
    }

    private static List<BlockPos> collectStickFruitTargets(
            ServerLevel level, BlockPos logPos, BlockState clickedState, ItemStack held) {
        if (held == null || !held.is(Items.STICK) || !clickedState.is(BlockTags.LOGS)) {
            return List.of();
        }
        List<BlockPos> targets = new ArrayList<>();
        for (BlockPos scanPos : BlockPos.betweenClosed(logPos.offset(-6, -2, -6), logPos.offset(6, 10, 6))) {
            BlockState s = level.getBlockState(scanPos);
            Block b = s.getBlock();
            if (isHangingFruitBlock(b) || (b instanceof LeavesBlock && extractMaturityScore(s) >= 100)) {
                targets.add(scanPos.immutable());
            }
        }
        return targets.isEmpty() ? List.of() : List.copyOf(targets);
    }

    private static boolean hasTavernShakerResult(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null || !"kaleidoscope_tavern:shaker".equals(id.toString())) {
            return false;
        }
        CompoundTag tag = stack.getTag();
        if (tag == null || tag.isEmpty()) {
            return false;
        }
        return tag.contains("shaker_result")
                || tag.contains("ShakerResult")
                || tag.contains("kaleidoscope_tavern:shaker_result")
                || tag.size() > (tag.contains("Damage") ? 1 : 0);
    }

    private static void registerTapWatchIfAttachedToBarrel(ServerPlayer sp, ServerLevel level, BlockPos tapPos, BlockState tapState) {
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos adj = tapPos.relative(dir);
            BlockEntity be = level.getBlockEntity(adj);
            if (be == null) continue;
            ResourceLocation beBlockId = BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock());
            if (beBlockId != null && "kaleidoscope_tavern:barrel".equals(beBlockId.toString())) {
                CompoundTag nbt = be.saveWithoutMetadata();
                if ("kaleidoscope_tavern:empty".equals(nbt.getString("recipe_id"))) {
                    return;
                }
                int outCount = countBarrelOutputFromNbt(nbt);
                int brewLv = Math.max(1, nbt.getInt("brew_level"));
                if (outCount > 0) {
                    synchronized (PENDING_TAP_WATCHES) {
                        PENDING_TAP_WATCHES.removeIf(w -> w.barrelPos.equals(adj));
                        PENDING_TAP_WATCHES.add(new PendingBarrelTapWatch(sp.getUUID(), level, adj.immutable(), outCount, brewLv));
                    }
                }
                return;
            }
        }
    }

    private static int countBarrelOutputFromNbt(CompoundTag barrelTag) {
        if (!barrelTag.contains("output", 10)) {
            return 0;
        }
        CompoundTag out = barrelTag.getCompound("output");
        if (out.contains("Items", 9)) {
            var list = out.getList("Items", 10);
            if (!list.isEmpty()) {
                return Math.max(1, list.getCompound(0).getInt("count"));
            }
        }
        return 0;
    }

    private static int extractMaturityScore(BlockState state) {
        if (isNonCropStageOrFruitBlock(state.getBlock(), state)) {
            return -1;
        }
        if (state.getBlock() instanceof CropBlock crop) {
            int max = Math.max(1, crop.getMaxAge());
            return crop.isMaxAge(state) ? 100 : (crop.getAge(state) * 90 / max);
        }
        for (Property<?> prop : state.getProperties()) {
            String name = prop.getName().toLowerCase(Locale.ROOT);
            if (prop instanceof BooleanProperty boolProp
                    && (name.equals("berries") || name.equals("has_fruit") || name.equals("ripe"))) {
                return Boolean.TRUE.equals(state.getValue(boolProp)) ? 100 : 0;
            }
        }
        for (Property<?> prop : state.getProperties()) {
            String name = prop.getName().toLowerCase(Locale.ROOT);
            if (prop instanceof IntegerProperty intProp
                    && (name.equals("age") || name.equals("stage") || name.equals("fruit") || name.equals("maturity"))) {
                int cur = state.getValue(intProp);
                int max = intProp.getPossibleValues().stream().mapToInt(Integer::intValue).max().orElse(cur);
                if (max > 0) {
                    return cur >= max ? 100 : (cur * 90 / max);
                }
            }
        }
        return -1;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onItemSmelted(PlayerEvent.ItemSmeltedEvent event) {
        if (!ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getEntity());
        ItemStack smelted = event.getSmelting();
        if (sp == null || smelted == null || smelted.isEmpty() || QualityEvaluator.isRejectedWaste(smelted)) {
            return;
        }
        if (ProfessionConfig.COOKING.equals(ProfessionManager.matchProfessionForOutput(smelted))
                && isEligibleCookedDishForXp(smelted)) {
            ProfessionManager.grantXp(sp, ProfessionConfig.COOKING, 6L * Math.max(1, smelted.getCount()), "smelt_cook");
        }
    }

    @SubscribeEvent
    public static void onContainerOpen(PlayerContainerEvent.Open event) {
        if (!ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getEntity());
        if (sp == null) {
            return;
        }
        AbstractContainerMenu menu = event.getContainer();
        if (menu instanceof BrewingStandMenu) {
            for (ItemStack s : sp.getInventory().items) {
                consumeFreshBrewedMarker(s);
            }
            return;
        }
        if (menu instanceof AbstractFurnaceMenu) {
            return;
        }
        String menuCls = menu.getClass().getName();
        if ("io.redspace.ironsspellbooks.gui.arcane_anvil.ArcaneAnvilMenu".equals(menuCls)) {
            TrackedMenuSession sess = new TrackedMenuSession(menu.containerId, "arcane_anvil", "irons_spellbooks:arcane_anvil", Map.of());
            if (menu.slots.size() >= 2) {
                sess.anvilIn0 = menu.slots.get(0).getItem().copy();
                sess.anvilIn1 = menu.slots.get(1).getItem().copy();
            }
            OPEN_MENUS.put(sp.getUUID(), sess);
            return;
        }
        RecentCookingBlockClick recentClick = RECENT_COOKING_BLOCK_CLICKS.remove(sp.getUUID());
        if (recentClick == null
                || !ProfessionOutputFilter.isAllowedModCookingMenu(menuCls)
                || !(sp.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        long ageTicks = Math.abs(serverLevel.getGameTime() - recentClick.gameTime());
        if (ageTicks > 5L || sp.blockPosition().distSqr(recentClick.pos()) > 100.0D) {
            return;
        }
        Map<String, Integer> baseline = snapshotPlayerItems(sp);
        for (Slot slot : menu.slots) {
            if (slot.container != sp.getInventory() && slot.hasItem()) {
                ItemStack slotStack = slot.getItem();
                if (slot.mayPlace(slotStack)) {
                    accumulateForSnapshot(baseline, slotStack);
                }
            }
        }
        OPEN_MENUS.put(sp.getUUID(), new TrackedMenuSession(
                menu.containerId, "cooking", recentClick.blockId(), baseline));
    }

    @SubscribeEvent
    public static void onContainerClose(PlayerContainerEvent.Close event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            TrackedMenuSession sess = OPEN_MENUS.remove(sp.getUUID());
            if (sess != null && "cooking".equals(sess.mode)) {
                settleMenuCookingDelta(sp, sess);
            }
        }
    }

    private static void settleMenuCookingDelta(ServerPlayer sp, TrackedMenuSession sess) {
        Map<String, Integer> now = snapshotPlayerItems(sp);
        int gainedDishes = ProfessionOutputFilter.advanceHighWaterCookDelta(sess.playerOutputsSnapshot, now);
        if (gainedDishes > 0) {
            ProfessionManager.grantXp(sp, ProfessionConfig.COOKING, 10L * Math.min(64, gainedDishes), "menu_cook");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onVanillaItemFished(ItemFishedEvent event) {
        if (event.isCanceled() || !ProfessionManager.isEnabled()) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(event.getEntity());
        if (sp == null) {
            return;
        }
        NonNullList<ItemStack> drops = event.getDrops();
        if (drops == null || drops.isEmpty()) {
            return;
        }
        awardFishingOncePerTick(sp, 18L);
    }

    @SubscribeEvent
    public static void onPlaySoundAtPos(PlayLevelSoundEvent.AtPosition event) {
        if (!(event.getLevel() instanceof ServerLevel level) || event.getSound() == null || !ProfessionManager.isEnabled()) {
            return;
        }
        if (event.getSound().value() == SoundEvents.FISHING_BOBBER_RETRIEVE) {
            var pos = event.getPosition();
            for (ServerPlayer sp : level.players()) {
                if (RealPlayerGuard.asRealSurvivalPlayer(sp) != null && sp.distanceToSqr(pos) <= 4.0D) {
                    RECENT_BOBBER_RETRIEVE_SOUND_TICK.put(sp.getUUID(), level.getGameTime());
                }
            }
        }
    }

    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getLevel() instanceof ServerLevel level) || !ProfessionManager.isEnabled()) {
            return;
        }
        Entity entity = event.getEntity();
        String cls = entity.getClass().getName();

        if ("com.flavor_immersed_daily_argo.fishing.ModFishingHook".equals(cls) && entity instanceof Projectile proj) {
            ServerPlayer owner = RealPlayerGuard.asRealSurvivalPlayer(proj.getOwner());
            if (owner != null) {
                Long soundTick = RECENT_BOBBER_RETRIEVE_SOUND_TICK.get(owner.getUUID());
                if (soundTick != null && Math.abs(level.getGameTime() - soundTick) <= 2L) {
                    awardFishingOncePerTick(owner, 22L);
                }
            }
            return;
        }

        if ("com.wdiscute.starcatcher.bobentity.FishingBobEntity".equals(cls)) {
            for (ServerPlayer sp : level.players()) {
                if (RealPlayerGuard.asRealSurvivalPlayer(sp) != null && sp.distanceToSqr(entity) <= 1024.0D) {
                    synchronized (PENDING_RIGHT_CLICKS) {
                        PENDING_RIGHT_CLICKS.add(new PendingRightClickCheck(
                                sp.getUUID(), level, sp.blockPosition(), "starcatcher:fishing_bob",
                                -1, -1, false, false, false, false, false,
                                snapshotPlayerItems(sp), snapshotNearbyItemEntities(level, sp.blockPosition()),
                                Map.of(), List.of()
                        ));
                    }
                }
            }
        }
    }

    private static void awardFishingOncePerTick(ServerPlayer sp, long xp) {
        long tick = sp.level().getGameTime();
        Long prev = LAST_FISH_AWARD_TICK.put(sp.getUUID(), tick);
        if (prev != null && Math.abs(tick - prev) <= 3L) {
            return;
        }
        ProfessionManager.grantXp(sp, ProfessionConfig.FISHING, xp, "fishing");
    }

    @SubscribeEvent
    public static void onServerTickPost(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !ProfessionManager.isEnabled()) {
            return;
        }
        processPendingRightClicks(event);
        processPendingBreakDrops(event);
        processPendingTapWatches(event);
        if (event.getServer().getTickCount() % 10 == 0) {
            processOpenMenus(event);
        }
    }

    private static void processPendingBreakDrops(TickEvent.ServerTickEvent event) {
        List<PendingBreakDropCheck> batch;
        synchronized (PENDING_BREAK_DROPS) {
            if (PENDING_BREAK_DROPS.isEmpty()) {
                return;
            }
            batch = new ArrayList<>(PENDING_BREAK_DROPS);
            PENDING_BREAK_DROPS.clear();
        }
        for (PendingBreakDropCheck check : batch) {
            ServerPlayer sp = event.getServer().getPlayerList().getPlayer(check.playerId());
            if (sp == null) {
                continue;
            }
            List<ItemStack> newDrops = collectNewNearbyDrops(check.level(), check.pos(), check.dropsBefore());
            if (newDrops.stream().anyMatch(ProfessionBehaviorListeners::isForageableSeedOrCropDrop)) {
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 2L, "forage_seeds");
            }
        }
    }

    private static void processPendingRightClicks(TickEvent.ServerTickEvent event) {
        List<PendingRightClickCheck> batch;
        synchronized (PENDING_RIGHT_CLICKS) {
            if (PENDING_RIGHT_CLICKS.isEmpty()) {
                return;
            }
            batch = new ArrayList<>(PENDING_RIGHT_CLICKS);
            PENDING_RIGHT_CLICKS.clear();
        }

        for (PendingRightClickCheck check : batch) {
            ServerPlayer sp = event.getServer().getPlayerList().getPlayer(check.playerId());
            if (sp == null) {
                continue;
            }

            if ("starcatcher:fishing_bob".equals(check.blockId())) {
                if (hasNewFishInWorldOrBag(sp, check.level(), check.pos(), check.bagBefore(), check.nearbyDropsBefore())) {
                    awardFishingOncePerTick(sp, 22L);
                }
                continue;
            }

            BlockState afterState = check.level().getBlockState(check.pos());
            ResourceLocation afterKey = BuiltInRegistries.BLOCK.getKey(afterState.getBlock());
            String afterBlockId = afterKey == null ? "" : afterKey.toString();

            if (!check.areaHarvestTargets().containsKey(check.pos())
                    && check.beforeMaturityScore() >= 100
                    && afterBlockId.equals(check.blockId())
                    && isCropLikeBlock(afterState.getBlock(), afterState)) {
                int afterMaturity = extractMaturityScore(afterState);
                if (afterMaturity >= 0 && afterMaturity < check.beforeMaturityScore()) {
                    ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L, "right_click_harvest");
                }
            }

            if (!check.areaHarvestTargets().isEmpty()) {
                int areaHarvested = 0;
                for (Map.Entry<BlockPos, String> entry : check.areaHarvestTargets().entrySet()) {
                    BlockState cur = check.level().getBlockState(entry.getKey());
                    if (cur.isAir()) {
                        areaHarvested++;
                        continue;
                    }
                    ResourceLocation curKey = BuiltInRegistries.BLOCK.getKey(cur.getBlock());
                    String curId = curKey == null ? "" : curKey.toString();
                    if (!curId.equals(entry.getValue())
                            || (isCropLikeBlock(cur.getBlock(), cur) && extractMaturityScore(cur) < 100)) {
                        areaHarvested++;
                    }
                }
                if (areaHarvested > 0) {
                    ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L * Math.min(16, areaHarvested), "right_click_harvest");
                }
            }

            if (check.isHangingFruit()
                    && (afterState.isAir() || !afterBlockId.equals(check.blockId()))
                    && !PlacedBlockTracker.consumeIfPlayerPlaced(check.level(), check.pos())) {
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 4L, "right_click_harvest_fruit");
            }

            if (!check.stickFruitTargets().isEmpty()) {
                int stickHarvested = 0;
                for (BlockPos targetPos : check.stickFruitTargets()) {
                    BlockState cur = check.level().getBlockState(targetPos);
                    boolean picked = cur.isAir()
                            || (!isHangingFruitBlock(cur.getBlock()) && extractMaturityScore(cur) < 100);
                    if (picked && !PlacedBlockTracker.consumeIfPlayerPlaced(check.level(), targetPos)) {
                        stickHarvested++;
                    }
                }
                if (stickHarvested > 0) {
                    ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 3L * Math.min(16, stickHarvested), "stick_harvest_fruit");
                }
            }

            if (check.beforeHoneyLevel() >= 5 && afterState.hasProperty(BeehiveBlock.HONEY_LEVEL)
                    && afterState.getValue(BeehiveBlock.HONEY_LEVEL) == 0) {
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 10L, "harvest_honey");
            }

            if (check.isCookingBlock() || check.isBartendingBlock() || check.isAlchemistCauldron()) {
                Map<String, Integer> bagAfter = snapshotPlayerItems(sp);
                List<ItemStack> newDrops = collectNewNearbyDrops(check.level(), check.pos(), check.nearbyDropsBefore());

                if (check.isCookingBlock()) {
                    int dishes = countPositiveDeltaByPrefix(check.bagBefore(), bagAfter, "COOK|")
                            + countMatchingStacksForProf(newDrops, ProfessionConfig.COOKING);
                    if (dishes > 0) {
                        ProfessionManager.grantXp(sp, ProfessionConfig.COOKING, 10L * Math.min(32, dishes), "appliance_cook");
                    }
                }

                if (check.isBartendingBlock()) {
                    if ("kaleidoscope_tavern:empty_glassware".equals(check.blockId())) {
                        if (check.heldShakerHadResult()
                                && !afterBlockId.equals(check.blockId())
                                && !"kaleidoscope_tavern:mystery_cocktail".equals(afterBlockId)) {
                            ProfessionManager.grantXp(sp, ProfessionConfig.BARTENDING, 18L, "pour_cocktail");
                        }
                    } else {
                        int drinks = countPositiveDeltaByPrefix(check.bagBefore(), bagAfter, "BARTEND|")
                                + countMatchingStacksForProf(newDrops, ProfessionConfig.BARTENDING);
                        if (drinks > 0) {
                            long perItem = "kaleidoscope_tavern:pressing_tub".equals(check.blockId()) ? 4L : 14L;
                            ProfessionManager.grantXp(sp, ProfessionConfig.BARTENDING, perItem * Math.min(16, drinks), "brew_extract");
                        }
                    }
                }

                if (check.isAlchemistCauldron()) {
                    int arcaneItems = countPositiveDeltaByPrefix(check.bagBefore(), bagAfter, "ARCHMAGE|");
                    if (arcaneItems > 0) {
                        ProfessionManager.grantXp(sp, ProfessionConfig.ARCHMAGE, 14L * Math.min(16, arcaneItems), "alchemist_cauldron");
                    }
                }
            }
        }
    }

    private static void processPendingTapWatches(TickEvent.ServerTickEvent event) {
        synchronized (PENDING_TAP_WATCHES) {
            if (PENDING_TAP_WATCHES.isEmpty()) {
                return;
            }
            Iterator<PendingBarrelTapWatch> it = PENDING_TAP_WATCHES.iterator();
            while (it.hasNext()) {
                PendingBarrelTapWatch watch = it.next();
                watch.ticksRemaining--;
                BlockEntity be = watch.level.getBlockEntity(watch.barrelPos);
                if (be == null) {
                    it.remove();
                    continue;
                }
                CompoundTag nbt = be.saveWithoutMetadata();
                int curOut = countBarrelOutputFromNbt(nbt);
                if (curOut < watch.lastOutputCount) {
                    ServerPlayer sp = event.getServer().getPlayerList().getPlayer(watch.playerId);
                    if (sp != null) {
                        long xp = 10L + (long) Math.max(1, watch.brewLevel) * 5L;
                        ProfessionManager.grantXp(sp, ProfessionConfig.BARTENDING, xp, "barrel_tap");
                    }
                    it.remove();
                    continue;
                }
                if (watch.ticksRemaining <= 0) {
                    it.remove();
                }
            }
        }
    }

    private static void processOpenMenus(TickEvent.ServerTickEvent event) {
        if (OPEN_MENUS.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, TrackedMenuSession>> it = OPEN_MENUS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, TrackedMenuSession> entry = it.next();
            ServerPlayer sp = event.getServer().getPlayerList().getPlayer(entry.getKey());
            TrackedMenuSession sess = entry.getValue();
            if (sp == null || sp.containerMenu == null || sp.containerMenu.containerId != sess.containerId) {
                it.remove();
                continue;
            }
            if ("cooking".equals(sess.mode)) {
                settleMenuCookingDelta(sp, sess);
            } else if ("arcane_anvil".equals(sess.mode) && sp.containerMenu.slots.size() >= 2) {
                ItemStack cur0 = sp.containerMenu.slots.get(0).getItem();
                ItemStack cur1 = sp.containerMenu.slots.get(1).getItem();
                if (!sess.anvilIn0.isEmpty() && !sess.anvilIn1.isEmpty()
                        && cur0.getCount() < sess.anvilIn0.getCount()
                        && cur1.getCount() < sess.anvilIn1.getCount()
                        && !isShrivingStone(sess.anvilIn1)) {
                    ProfessionManager.grantXp(sp, ProfessionConfig.ARCHMAGE, 25L, "arcane_anvil_upgrade");
                }
                sess.anvilIn0 = cur0.copy();
                sess.anvilIn1 = cur1.copy();
            }
        }
    }

    private static boolean isShrivingStone(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && id.getPath().contains("shriving_stone");
    }

    private static Map<String, Integer> snapshotPlayerItems(ServerPlayer sp) {
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < sp.getInventory().getContainerSize(); i++) {
            accumulateForSnapshot(map, sp.getInventory().getItem(i));
        }
        accumulateForSnapshot(map, sp.containerMenu != null ? sp.containerMenu.getCarried() : ItemStack.EMPTY);
        return map;
    }

    private static void accumulateForSnapshot(Map<String, Integer> map, ItemStack stack) {
        if (stack == null || stack.isEmpty() || QualityEvaluator.isRejectedWaste(stack)) {
            return;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) {
            return;
        }
        String itemStr = id.toString();
        if ("kaleidoscope_tavern:vinegar".equals(itemStr) || "minecraft:glass_bottle".equals(itemStr)
                || "minecraft:bowl".equals(itemStr)) {
            return;
        }
        String prof = ProfessionManager.matchProfessionForOutput(stack);
        if (ProfessionConfig.COOKING.equals(prof) && isEligibleCookedDishForXp(stack)) {
            map.merge("COOK|" + itemStr, stack.getCount(), Integer::sum);
        } else if (ProfessionConfig.BARTENDING.equals(prof) && isEligibleBartendingOutputForXp(stack)) {
            map.merge("BARTEND|" + itemStr, stack.getCount(), Integer::sum);
        } else if (ProfessionConfig.ARCHMAGE.equals(prof)) {
            map.merge("ARCHMAGE|" + itemStr, stack.getCount(), Integer::sum);
        } else if (ProfessionConfig.FISHING.equals(prof)) {
            map.merge("FISH|" + itemStr, stack.getCount(), Integer::sum);
        }
    }

    private static boolean isEligibleCookedDishForXp(ItemStack stack) {
        if (stack == null || stack.isEmpty() || QualityEvaluator.isRejectedWaste(stack)) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && ProfessionOutputFilter.isEligibleCookedDishForXp(
                id.getNamespace(), id.getPath(), hasFoodOrPlaceableDishFeature(stack));
    }

    private static boolean hasFoodOrPlaceableDishFeature(ItemStack stack) {
        if (stack.isEdible()) {
            return true;
        }
        CompoundTag tag = stack.getTag();
        if (tag != null && !tag.isEmpty() && tag.contains("WokDish", CompoundTag.TAG_COMPOUND)) {
            return true;
        }
        return isPlaceableFoodBlockItem(stack.getItem());
    }

    private static boolean isPlaceableFoodBlockItem(Item item) {
        if (!(item instanceof BlockItem blockItem)) {
            return false;
        }
        Block block = blockItem.getBlock();
        if (block instanceof CakeBlock) {
            return true;
        }
        for (String clsName : collectHierarchyNames(block.getClass())) {
            int dot = clsName.lastIndexOf('.');
            String simple = dot >= 0 ? clsName.substring(dot + 1) : clsName;
            if (simple.contains("feast")
                    || simple.contains("cake")
                    || simple.equals("pieblock")
                    || simple.endsWith("pieblock")
                    || simple.contains("foodblock")
                    || simple.contains("dish")
                    || simple.contains("dessert")
                    || simple.contains("edible")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isEligibleBartendingOutputForXp(ItemStack stack) {
        if (stack == null || stack.isEmpty() || QualityEvaluator.isRejectedWaste(stack)) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && ProfessionOutputFilter.isEligibleBartendingOutputForXp(
                id.getNamespace(), id.getPath());
    }

    private static int countPositiveDeltaByPrefix(Map<String, Integer> before, Map<String, Integer> after, String prefix) {
        int sum = 0;
        for (Map.Entry<String, Integer> e : after.entrySet()) {
            if (e.getKey().startsWith(prefix)) {
                int diff = e.getValue() - before.getOrDefault(e.getKey(), 0);
                if (diff > 0) {
                    sum += diff;
                }
            }
        }
        return sum;
    }

    private static List<UUID> snapshotNearbyItemEntities(ServerLevel level, BlockPos pos) {
        List<ItemEntity> list = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3.0D));
        List<UUID> ids = new ArrayList<>(list.size());
        for (ItemEntity ie : list) {
            ids.add(ie.getUUID());
        }
        return ids;
    }

    private static List<ItemStack> collectNewNearbyDrops(ServerLevel level, BlockPos pos, List<UUID> beforeIds) {
        List<ItemEntity> list = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3.0D));
        List<ItemStack> out = new ArrayList<>();
        for (ItemEntity ie : list) {
            if (!beforeIds.contains(ie.getUUID()) && !ie.getItem().isEmpty()
                    && !QualityEvaluator.isRejectedWaste(ie.getItem())) {
                out.add(ie.getItem());
            }
        }
        return out;
    }

    private static int countMatchingStacksForProf(List<ItemStack> stacks, String wantProf) {
        int sum = 0;
        for (ItemStack s : stacks) {
            if (!wantProf.equals(ProfessionManager.matchProfessionForOutput(s))) {
                continue;
            }
            if (ProfessionConfig.COOKING.equals(wantProf) && !isEligibleCookedDishForXp(s)) {
                continue;
            }
            if (ProfessionConfig.BARTENDING.equals(wantProf) && !isEligibleBartendingOutputForXp(s)) {
                continue;
            }
            sum += s.getCount();
        }
        return sum;
    }

    private static boolean hasNewFishInWorldOrBag(ServerPlayer sp, ServerLevel level, BlockPos pos,
                                                  Map<String, Integer> bagBefore, List<UUID> dropsBefore) {
        Map<String, Integer> bagAfter = snapshotPlayerItems(sp);
        if (countPositiveDeltaByPrefix(bagBefore, bagAfter, "FISH|") > 0) {
            return true;
        }
        List<ItemStack> drops = collectNewNearbyDrops(level, pos, dropsBefore);
        return countMatchingStacksForProf(drops, ProfessionConfig.FISHING) > 0;
    }
}
