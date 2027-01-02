package cn.autoforged.module_shop_eco.eco.profession;

import cn.autoforged.module_shop_eco.EcoConfig;
import cn.autoforged.module_shop_eco.config.EcoPlatform;
import cn.autoforged.module_shop_eco.eco.quality.QualityEvaluator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.cow.MushroomCow;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.goat.Goat;
import net.minecraft.world.entity.animal.golem.AbstractGolem;
import net.minecraft.world.entity.animal.golem.SnowGolem;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.CustomData;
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
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 八大职业真人行为检测与防刷过滤监听器（纯 Fabric API 服务端事件，100% 软联动，零 Mixin、零第三方模组编译期依赖）。
 */
public final class ProfessionBehaviorListeners {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_eco/listeners");
    private static final String FRESH_BREW_MARKER = "ms_eco_fresh_brew";

    private static final Map<String, Integer> COMBAT_REGION_KILLS = new ConcurrentHashMap<>();
    private static long lastCombatCleanupMinute = -1L;

    private static final Map<UUID, Long> MILK_COOLDOWN = new ConcurrentHashMap<>();
    private static final List<PendingRightClickCheck> PENDING_RIGHT_CLICKS = new ArrayList<>();

    private static final Map<UUID, TrackedMenuSession> OPEN_MENUS = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> LAST_OPEN_MENU_ID = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> ENCHANT_LAST_XP_LEVEL = new ConcurrentHashMap<>();
    private static final Map<UUID, RecentCookingBlockClick> RECENT_COOKING_BLOCK_CLICKS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<String>> CLASS_HIERARCHY_CACHE = new ConcurrentHashMap<>();

    private static final Map<UUID, Long> LAST_FISH_AWARD_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, RecentBreedFeed> RECENT_BREED_FEED = new ConcurrentHashMap<>();
    private static final Set<UUID> CREDITED_BABIES = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> COUNTED_FORAGE_DROPS = ConcurrentHashMap.newKeySet();

    private static final List<PendingBarrelTapWatch> PENDING_TAP_WATCHES = new ArrayList<>();
    private static final List<WatchedBrewingStand> WATCHED_BREWING_STANDS = new ArrayList<>();

    private static volatile boolean registered;
    private static volatile boolean optionalHooksRegistered;

    private ProfessionBehaviorListeners() {
    }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        ServerLivingEntityEvents.AFTER_DEATH.register(ProfessionBehaviorListeners::onLivingDeath);
        PlayerBlockBreakEvents.AFTER.register(ProfessionBehaviorListeners::onBlockBreak);
        UseEntityCallback.EVENT.register(ProfessionBehaviorListeners::onEntityInteract);
        UseBlockCallback.EVENT.register(ProfessionBehaviorListeners::onRightClickBlockPre);
        ServerEntityEvents.ENTITY_LOAD.register(ProfessionBehaviorListeners::onEntityLoad);
        ServerEntityEvents.ENTITY_UNLOAD.register(ProfessionBehaviorListeners::onEntityUnload);
        ServerTickEvents.END_SERVER_TICK.register(ProfessionBehaviorListeners::onServerTickPost);
    }

    public static void clearTransientCaches() {
        COMBAT_REGION_KILLS.clear();
        MILK_COOLDOWN.clear();
        OPEN_MENUS.clear();
        LAST_OPEN_MENU_ID.clear();
        ENCHANT_LAST_XP_LEVEL.clear();
        RECENT_COOKING_BLOCK_CLICKS.clear();
        LAST_FISH_AWARD_TICK.clear();
        RECENT_BREED_FEED.clear();
        CREDITED_BABIES.clear();
        COUNTED_FORAGE_DROPS.clear();
        synchronized (PENDING_RIGHT_CLICKS) {
            PENDING_RIGHT_CLICKS.clear();
        }
        synchronized (PENDING_TAP_WATCHES) {
            PENDING_TAP_WATCHES.clear();
        }
        synchronized (WATCHED_BREWING_STANDS) {
            WATCHED_BREWING_STANDS.clear();
        }
    }

    private record RecentCookingBlockClick(String blockId, BlockPos pos, long gameTime) {}

    private record RecentBreedFeed(EntityType<?> entityType, BlockPos pos, long gameTime) {}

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

    private static final TagKey<Item> TAG_C_SEEDS = TagKey.create(
            Registries.ITEM, Identifier.fromNamespaceAndPath("c", "seeds"));
    private static final TagKey<Item> TAG_FID_SEEDS = TagKey.create(
            Registries.ITEM, Identifier.fromNamespaceAndPath("fid", "seeds"));
    private static final TagKey<Item> TAG_C_CROPS = TagKey.create(
            Registries.ITEM, Identifier.fromNamespaceAndPath("c", "crops"));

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
        int furnaceOutCount;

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

    private static final class WatchedBrewingStand {
        final ServerLevel level;
        final BlockPos pos;
        int lastBrewTime;
        int ticksRemaining;

        WatchedBrewingStand(ServerLevel level, BlockPos pos, int lastBrewTime) {
            this.level = level;
            this.pos = pos;
            this.lastBrewTime = lastBrewTime;
            this.ticksRemaining = 500;
        }
    }

    public static synchronized void registerOptionalModHooks() {
        if (optionalHooksRegistered) {
            return;
        }
        optionalHooksRegistered = true;
        if (EcoPlatform.isModLoaded("irons_spellbooks")) {
            LOG.info("[ModuleShop-Eco] 检测到 irons_spellbooks（Fabric 环境无 NeoForge 总线，使用通用容器与坩埚监听）");
        }
    }

    private static void onLivingDeath(LivingEntity victim, DamageSource source) {
        if (!ProfessionManager.isEnabled() || victim == null || victim.level().isClientSide() || source == null) {
            return;
        }
        ServerPlayer killer = resolveRealPlayerAttacker(source.getEntity(), source.getDirectEntity());
        if (killer == null) {
            return;
        }
        if (victim == killer || isSummonOrPetOrNpc(victim)) {
            return;
        }
        Identifier victimKey = BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType());
        String ns = victimKey != null ? victimKey.getNamespace() : "";
        String path = victimKey != null ? victimKey.getPath() : "";

        boolean isEnemy = victim instanceof Enemy;
        boolean isBoss = ProfessionOutputFilter.isHostileBossCandidate(
                ns, path, victim.getMaxHealth(),
                victim.getType().builtInRegistryHolder().is(EntityTypeTags.RAIDERS),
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
            if (CREDITED_BABIES.size() > 1024) {
                CREDITED_BABIES.clear();
            }
            if (COUNTED_FORAGE_DROPS.size() > 1024) {
                COUNTED_FORAGE_DROPS.clear();
            }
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
        Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String ns = id != null ? id.getNamespace() : "";
        String path = id != null ? id.getPath() : "";
        boolean isTamable = entity instanceof TamableAnimal;
        boolean isOwnedNonHorse = !(entity instanceof AbstractHorse)
                && entity instanceof OwnableEntity ownable
                && ownable.getOwnerReference() != null;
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
        Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String ns = id != null ? id.getNamespace() : "";
        String path = id != null ? id.getPath() : "";
        boolean fidaLoaded = EcoPlatform.isModLoaded("flavor_immersed_daily_argo");
        return ProfessionOutputFilter.isAdultButcherLivestockId(
                ns, path, entity instanceof Animal, fidaLoaded);
    }

    private static boolean isBreedableLivestock(LivingEntity entity) {
        if (entity == null || isSummonOrPetOrNpc(entity)) {
            return false;
        }
        Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String ns = id != null ? id.getNamespace() : "";
        String path = id != null ? id.getPath() : "";
        return ProfessionOutputFilter.isBreedableLivestockId(
                ns, path, entity instanceof Animal);
    }

    private static boolean isPlainWaterBottle(ItemStack stack) {
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null) {
            return true;
        }
        return contents.is(Potions.WATER) || contents.is(Potions.MUNDANE) || contents.is(Potions.THICK);
    }

    private static void markFreshBrewedPotion(ItemStack stack) {
        CustomData cd = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag tag = cd.copyTag();
        tag.putBoolean(FRESH_BREW_MARKER, true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    private static boolean consumeFreshBrewedMarker(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null || cd.isEmpty()) {
            return false;
        }
        CompoundTag tag = cd.copyTag();
        if (!tag.getBooleanOr(FRESH_BREW_MARKER, false)) {
            return false;
        }
        tag.remove(FRESH_BREW_MARKER);
        if (tag.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        return true;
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
        return block == Blocks.SHORT_GRASS || block == Blocks.TALL_GRASS
                || block == Blocks.FERN || block == Blocks.LARGE_FERN;
    }

    private static boolean isForageableSeedOrCropDrop(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.is(TAG_C_SEEDS) || stack.is(TAG_FID_SEEDS) || stack.is(TAG_C_CROPS)) {
            return true;
        }
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) {
            return false;
        }
        String ns = id.getNamespace();
        String path = id.getPath();
        return ("flavor_immersed_daily".equals(ns) || "flavor_immersed_daily_argo".equals(ns))
                && (path.endsWith("_seeds") || path.endsWith("_seed") || path.contains("shepherds_purse"));
    }

    private static void onBlockBreak(Level world, Player player, BlockPos pos, BlockState state, BlockEntity blockEntity) {
        if (!ProfessionManager.isEnabled() || !(world instanceof ServerLevel level)) {
            return;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(player);
        if (sp == null) {
            return;
        }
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

        if (isForageableGrassBlock(block)) {
            if (PlacedBlockTracker.consumeIfPlayerPlaced(level, pos)) {
                return;
            }
            List<ItemEntity> nearby = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2.0D));
            for (ItemEntity ie : nearby) {
                if (ie.getAge() <= 2
                        && isForageableSeedOrCropDrop(ie.getItem())
                        && COUNTED_FORAGE_DROPS.add(ie.getUUID())) {
                    ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 2L, "forage_seeds");
                    break;
                }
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
        }
    }

    private static InteractionResult onEntityInteract(Player player, Level world, InteractionHand hand, Entity target, EntityHitResult hitResult) {
        if (world.isClientSide() || !ProfessionManager.isEnabled()) {
            return InteractionResult.PASS;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(player);
        if (sp == null || target == null) {
            return InteractionResult.PASS;
        }
        ItemStack held = sp.getItemInHand(hand);

        if (held.getItem() instanceof ShearsItem) {
            if ((target instanceof Sheep sheep && sheep.readyForShearing())
                    || (target instanceof MushroomCow mooshroom && mooshroom.readyForShearing())
                    || (target instanceof SnowGolem golem && golem.readyForShearing())) {
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 6L, "shear");
            }
            return InteractionResult.PASS;
        }

        if (held.is(Items.BUCKET) && (target instanceof Cow || target instanceof Goat) && !((Animal) target).isBaby()) {
            long nowTick = world.getGameTime();
            Long until = MILK_COOLDOWN.get(target.getUUID());
            if (until == null || nowTick >= until) {
                MILK_COOLDOWN.put(target.getUUID(), nowTick + 6000L);
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 5L, "milk");
            }
            return InteractionResult.PASS;
        }

        if (target instanceof Animal animal && !animal.isBaby() && isBreedableLivestock(animal) && animal.isFood(held)) {
            RECENT_BREED_FEED.put(sp.getUUID(), new RecentBreedFeed(animal.getType(), animal.blockPosition().immutable(), world.getGameTime()));
        }
        return InteractionResult.PASS;
    }

    private static void onEntityLoad(Entity entity, ServerLevel level) {
        if (!ProfessionManager.isEnabled() || !(entity instanceof Animal baby) || !baby.isBaby() || !isBreedableLivestock(baby)) {
            return;
        }
        if (baby.tickCount > 2 || !CREDITED_BABIES.add(baby.getUUID())) {
            return;
        }
        long now = level.getGameTime();
        for (ServerPlayer sp : level.players()) {
            if (RealPlayerGuard.asRealSurvivalPlayer(sp) == null) {
                continue;
            }
            RecentBreedFeed feed = RECENT_BREED_FEED.get(sp.getUUID());
            if (feed == null || feed.entityType() != baby.getType()) {
                continue;
            }
            if (Math.abs(now - feed.gameTime()) <= 200L && baby.blockPosition().distSqr(feed.pos()) <= 256.0D) {
                ProfessionManager.grantXp(sp, ProfessionConfig.FARMING, 12L, "breed_animal");
                return;
            }
        }
    }

    private static InteractionResult onRightClickBlockPre(Player player, Level world, InteractionHand hand, BlockHitResult hitResult) {
        if (!(world instanceof ServerLevel level) || !ProfessionManager.isEnabled() || hitResult == null) {
            return InteractionResult.PASS;
        }
        ServerPlayer sp = RealPlayerGuard.asRealSurvivalPlayer(player);
        if (sp == null) {
            return InteractionResult.PASS;
        }
        BlockPos pos = hitResult.getBlockPos().immutable();
        BlockState state = level.getBlockState(pos);
        ItemStack heldStack = sp.getItemInHand(hand);

        // Anti-exploit placed-block tracking for natural plants/fruit/grass
        if (heldStack.getItem() instanceof BlockItem blockItem) {
            Block placingBlock = blockItem.getBlock();
            if (isPlaceTrackablePlant(placingBlock) || isHangingFruitBlock(placingBlock) || isForageableGrassBlock(placingBlock)) {
                BlockPos targetPos = state.canBeReplaced() ? pos : pos.relative(hitResult.getDirection());
                if (level.getBlockState(targetPos).canBeReplaced()) {
                    PlacedBlockTracker.markPlaced(level, targetPos);
                }
            }
        }

        Identifier blockKey = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String blockId = blockKey == null ? "" : blockKey.toString();

        if ("minecraft:brewing_stand".equals(blockId)) {
            consumeFreshBrewedMarker(heldStack);
            watchBrewingStand(level, pos);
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
        boolean shakerHadResult = hasTavernShakerResult(heldStack);
        boolean isHangingFruit = isHangingFruitBlock(state.getBlock());

        Map<BlockPos, String> areaHarvestTargets = collectAreaHarvestTargets(level, pos, heldStack);
        List<BlockPos> stickFruitTargets = collectStickFruitTargets(level, pos, state, heldStack);

        if (!isCooking && !isBartending && !isAlchCauldron && !isHangingFruit
                && maturityBefore < 100 && honeyBefore < 5
                && areaHarvestTargets.isEmpty() && stickFruitTargets.isEmpty()) {
            return InteractionResult.PASS;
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
        return InteractionResult.PASS;
    }

    private static void watchBrewingStand(ServerLevel level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof BrewingStandBlockEntity)) {
            return;
        }
        int brewTime = be.saveWithoutMetadata(level.registryAccess()).getIntOr("BrewTime", 0);
        synchronized (WATCHED_BREWING_STANDS) {
            for (WatchedBrewingStand w : WATCHED_BREWING_STANDS) {
                if (w.level == level && w.pos.equals(pos)) {
                    w.ticksRemaining = Math.max(w.ticksRemaining, 500);
                    return;
                }
            }
            WATCHED_BREWING_STANDS.add(new WatchedBrewingStand(level, pos.immutable(), brewTime));
        }
    }

    private static void processWatchedBrewingStands() {
        synchronized (WATCHED_BREWING_STANDS) {
            if (WATCHED_BREWING_STANDS.isEmpty()) {
                return;
            }
            Iterator<WatchedBrewingStand> it = WATCHED_BREWING_STANDS.iterator();
            while (it.hasNext()) {
                WatchedBrewingStand watch = it.next();
                watch.ticksRemaining--;
                BlockEntity be = watch.level.getBlockEntity(watch.pos);
                if (!(be instanceof BrewingStandBlockEntity stand)) {
                    it.remove();
                    continue;
                }
                int curBrewTime = stand.saveWithoutMetadata(watch.level.registryAccess()).getIntOr("BrewTime", 0);
                if (curBrewTime > 0) {
                    watch.ticksRemaining = Math.max(watch.ticksRemaining, 440);
                } else if (watch.lastBrewTime > 0) {
                    for (int i = 0; i < 3; i++) {
                        ItemStack stack = stand.getItem(i);
                        if (!stack.isEmpty() && stack.getItem() instanceof PotionItem && !isPlainWaterBottle(stack)) {
                            markFreshBrewedPotion(stack);
                        }
                    }
                }
                watch.lastBrewTime = curBrewTime;
                if (watch.ticksRemaining <= 0) {
                    it.remove();
                }
            }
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
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);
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
        if (held.is(net.minecraft.tags.ItemTags.HOES)) {
            return true;
        }
        Identifier id = BuiltInRegistries.ITEM.getKey(held.getItem());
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
                Identifier key = BuiltInRegistries.BLOCK.getKey(s.getBlock());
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
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null || !"kaleidoscope_tavern:shaker".equals(id.toString())) {
            return false;
        }
        Identifier compId = Identifier.fromNamespaceAndPath("kaleidoscope_tavern", "shaker_result");
        var opt = BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(compId);
        return opt.isPresent() && stack.has(opt.get());
    }

    private static void registerTapWatchIfAttachedToBarrel(ServerPlayer sp, ServerLevel level, BlockPos tapPos, BlockState tapState) {
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos adj = tapPos.relative(dir);
            BlockEntity be = level.getBlockEntity(adj);
            if (be == null) continue;
            Identifier beBlockId = BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock());
            if (beBlockId != null && "kaleidoscope_tavern:barrel".equals(beBlockId.toString())) {
                CompoundTag nbt = be.saveWithoutMetadata(level.registryAccess());
                if ("kaleidoscope_tavern:empty".equals(nbt.getStringOr("recipe_id", ""))) {
                    return;
                }
                int outCount = countBarrelOutputFromNbt(nbt);
                int brewLv = Math.max(1, nbt.getIntOr("brew_level", 0));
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
        if (!(barrelTag.get("output") instanceof CompoundTag out)) {
            return 0;
        }
        var list = out.getListOrEmpty("Items");
        if (!list.isEmpty()) {
            return Math.max(1, list.getCompoundOrEmpty(0).getIntOr("count", 0));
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

    private static void onTrackedMenuOpened(ServerPlayer sp, AbstractContainerMenu menu) {
        if (menu instanceof BrewingStandMenu) {
            for (int i = 0; i < sp.getInventory().getContainerSize(); i++) {
                consumeFreshBrewedMarker(sp.getInventory().getItem(i));
            }
            OPEN_MENUS.put(sp.getUUID(), new TrackedMenuSession(menu.containerId, "brewing", "minecraft:brewing_stand", Map.of()));
            return;
        }
        if (menu instanceof AbstractFurnaceMenu) {
            TrackedMenuSession sess = new TrackedMenuSession(menu.containerId, "furnace", "minecraft:furnace", snapshotPlayerItems(sp));
            sess.furnaceOutCount = menu.slots.size() > 2 ? menu.slots.get(2).getItem().getCount() : 0;
            OPEN_MENUS.put(sp.getUUID(), sess);
            return;
        }
        if (menu instanceof EnchantmentMenu) {
            ENCHANT_LAST_XP_LEVEL.put(sp.getUUID(), sp.experienceLevel);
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

    private static void settleMenuCookingDelta(ServerPlayer sp, TrackedMenuSession sess) {
        Map<String, Integer> now = snapshotPlayerItems(sp);
        int gainedDishes = ProfessionOutputFilter.advanceHighWaterCookDelta(sess.playerOutputsSnapshot, now);
        if (gainedDishes > 0) {
            ProfessionManager.grantXp(sp, ProfessionConfig.COOKING, 10L * Math.min(64, gainedDishes), "menu_cook");
        }
    }

    private static void settleFurnaceSmeltDelta(ServerPlayer sp, TrackedMenuSession sess, AbstractFurnaceMenu menu) {
        int curOut = (menu != null && menu.slots.size() > 2) ? menu.slots.get(2).getItem().getCount() : 0;
        boolean hadOutputOrDropped = sess.furnaceOutCount > 0 || curOut < sess.furnaceOutCount;
        sess.furnaceOutCount = curOut;
        Map<String, Integer> now = snapshotPlayerItems(sp);
        int gainedDishes = ProfessionOutputFilter.advanceHighWaterCookDelta(sess.playerOutputsSnapshot, now);
        if (gainedDishes > 0 && hadOutputOrDropped) {
            ProfessionManager.grantXp(sp, ProfessionConfig.COOKING, 6L * Math.min(64, gainedDishes), "smelt_cook");
        }
    }

    private static void settleBrewedPotionsInPlayerBag(ServerPlayer sp) {
        for (int i = 0; i < sp.getInventory().getContainerSize(); i++) {
            ItemStack stack = sp.getInventory().getItem(i);
            if (!stack.isEmpty() && consumeFreshBrewedMarker(stack) && !isPlainWaterBottle(stack)) {
                ProfessionManager.grantXp(sp, ProfessionConfig.BREWING, 18L * Math.max(1, stack.getCount()), "brewing_stand");
            }
        }
        ItemStack carried = sp.containerMenu != null ? sp.containerMenu.getCarried() : ItemStack.EMPTY;
        if (!carried.isEmpty() && consumeFreshBrewedMarker(carried) && !isPlainWaterBottle(carried)) {
            ProfessionManager.grantXp(sp, ProfessionConfig.BREWING, 18L * Math.max(1, carried.getCount()), "brewing_stand");
        }
    }

    private static void onEntityUnload(Entity entity, ServerLevel level) {
        if (!ProfessionManager.isEnabled() || entity == null) {
            return;
        }
        Identifier typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String typeId = typeKey != null ? typeKey.toString() : "";
        String cls = entity.getClass().getName();

        if ("minecraft:fishing_bobber".equals(typeId) && entity instanceof Projectile proj) {
            ServerPlayer owner = RealPlayerGuard.asRealSurvivalPlayer(proj.getOwner());
            if (owner != null) {
                List<ItemEntity> loot = level.getEntitiesOfClass(ItemEntity.class, new AABB(entity.blockPosition()).inflate(3.5D));
                for (ItemEntity ie : loot) {
                    if (ie.getAge() <= 2 && !ie.getItem().isEmpty()) {
                        awardFishingOncePerTick(owner, 18L);
                        return;
                    }
                }
            }
            return;
        }

        if ("com.flavor_immersed_daily_argo.fishing.ModFishingHook".equals(cls) && entity instanceof Projectile proj) {
            ServerPlayer owner = RealPlayerGuard.asRealSurvivalPlayer(proj.getOwner());
            if (owner != null) {
                List<ItemEntity> loot = level.getEntitiesOfClass(ItemEntity.class, new AABB(entity.blockPosition()).inflate(4.0D));
                for (ItemEntity ie : loot) {
                    if (ie.getAge() <= 2 && !ie.getItem().isEmpty()) {
                        awardFishingOncePerTick(owner, 22L);
                        return;
                    }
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

    private static void onServerTickPost(MinecraftServer server) {
        if (!ProfessionManager.isEnabled()) {
            return;
        }
        processPendingRightClicks(server);
        processPendingTapWatches(server);
        processWatchedBrewingStands();
        processPlayerMenusAndEnchanting(server);
    }

    private static void processPendingRightClicks(MinecraftServer server) {
        List<PendingRightClickCheck> batch;
        synchronized (PENDING_RIGHT_CLICKS) {
            if (PENDING_RIGHT_CLICKS.isEmpty()) {
                return;
            }
            batch = new ArrayList<>(PENDING_RIGHT_CLICKS);
            PENDING_RIGHT_CLICKS.clear();
        }

        for (PendingRightClickCheck check : batch) {
            ServerPlayer sp = server.getPlayerList().getPlayer(check.playerId());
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
            Identifier afterKey = BuiltInRegistries.BLOCK.getKey(afterState.getBlock());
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
                    Identifier curKey = BuiltInRegistries.BLOCK.getKey(cur.getBlock());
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

    private static void processPendingTapWatches(MinecraftServer server) {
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
                CompoundTag nbt = be.saveWithoutMetadata(watch.level.registryAccess());
                int curOut = countBarrelOutputFromNbt(nbt);
                if (curOut < watch.lastOutputCount) {
                    ServerPlayer sp = server.getPlayerList().getPlayer(watch.playerId);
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

    private static void processPlayerMenusAndEnchanting(MinecraftServer server) {
        int tickCount = server.getTickCount();
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            UUID uid = sp.getUUID();
            if (RealPlayerGuard.asRealSurvivalPlayer(sp) == null) {
                OPEN_MENUS.remove(uid);
                ENCHANT_LAST_XP_LEVEL.remove(uid);
                LAST_OPEN_MENU_ID.remove(uid);
                continue;
            }
            AbstractContainerMenu curMenu = sp.containerMenu;
            int curId = curMenu != null ? curMenu.containerId : -1;
            Integer prevId = LAST_OPEN_MENU_ID.put(uid, curId);

            // Detect container transitions (close previous, open new)
            if (prevId == null || prevId != curId) {
                TrackedMenuSession oldSess = OPEN_MENUS.remove(uid);
                if (oldSess != null) {
                    if ("cooking".equals(oldSess.mode)) {
                        settleMenuCookingDelta(sp, oldSess);
                    } else if ("furnace".equals(oldSess.mode)) {
                        settleFurnaceSmeltDelta(sp, oldSess, null);
                    } else if ("brewing".equals(oldSess.mode)) {
                        settleBrewedPotionsInPlayerBag(sp);
                    }
                }
                ENCHANT_LAST_XP_LEVEL.remove(uid);
                if (curMenu != null && curMenu != sp.inventoryMenu) {
                    onTrackedMenuOpened(sp, curMenu);
                }
            }

            // Track enchanting table XP level consumption
            if (curMenu instanceof EnchantmentMenu) {
                Integer lastLv = ENCHANT_LAST_XP_LEVEL.put(uid, sp.experienceLevel);
                if (lastLv != null && sp.experienceLevel < lastLv) {
                    int spent = lastLv - sp.experienceLevel;
                    int tier = Math.min(3, Math.max(1, spent));
                    long xp = switch (tier) {
                        case 1 -> 12L;
                        case 2 -> 28L;
                        default -> 55L;
                    };
                    ProfessionManager.grantXp(sp, ProfessionConfig.ENCHANTING, xp, "enchant_table");
                }
            }

            // Poll active menu sessions
            TrackedMenuSession sess = OPEN_MENUS.get(uid);
            if (sess != null && curMenu != null && curMenu.containerId == sess.containerId) {
                if ("brewing".equals(sess.mode)) {
                    settleBrewedPotionsInPlayerBag(sp);
                } else if ("furnace".equals(sess.mode) && curMenu instanceof AbstractFurnaceMenu furnace) {
                    settleFurnaceSmeltDelta(sp, sess, furnace);
                } else if (tickCount % 10 == 0) {
                    if ("cooking".equals(sess.mode)) {
                        settleMenuCookingDelta(sp, sess);
                    } else if ("arcane_anvil".equals(sess.mode) && curMenu.slots.size() >= 2) {
                        ItemStack cur0 = curMenu.slots.get(0).getItem();
                        ItemStack cur1 = curMenu.slots.get(1).getItem();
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
        }

        // Prune disconnected players periodically
        if (tickCount % 200 == 0) {
            var playerList = server.getPlayerList();
            OPEN_MENUS.keySet().removeIf(id -> playerList.getPlayer(id) == null);
            LAST_OPEN_MENU_ID.keySet().removeIf(id -> playerList.getPlayer(id) == null);
            ENCHANT_LAST_XP_LEVEL.keySet().removeIf(id -> playerList.getPlayer(id) == null);
            RECENT_COOKING_BLOCK_CLICKS.keySet().removeIf(id -> playerList.getPlayer(id) == null);
            RECENT_BREED_FEED.keySet().removeIf(id -> playerList.getPlayer(id) == null);
        }
    }

    private static boolean isShrivingStone(ItemStack stack) {
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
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
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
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
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && ProfessionOutputFilter.isEligibleCookedDishForXp(
                id.getNamespace(), id.getPath(), hasFoodOrPlaceableDishFeature(stack));
    }

    private static boolean hasFoodOrPlaceableDishFeature(ItemStack stack) {
        if (stack.has(DataComponents.FOOD)) {
            return true;
        }
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd != null && !cd.isEmpty() && cd.copyTag().get("WokDish") instanceof CompoundTag) {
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
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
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
