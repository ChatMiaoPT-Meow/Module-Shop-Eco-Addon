package cn.autoforged.module_shop_eco.client;

import cn.autoforged.module_shop_eco.EcoMod;
import cn.autoforged.module_shop_eco.eco.profession.ProfessionManager;
import cn.autoforged.module_shop_eco.network.EcoSnapshotPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 纯客户端同步数据缓存（严格不引用任何 {@code net.minecraft.client.*}、{@code neoforge.client.*}
 * 或 {@code api.client.*} 类型，确保被 {@code EcoNetwork} 在专用服务端加载验证时 100% 安全无 {@code NoClassDefFoundError}）。
 *
 * <p>客户端 UI 注册、音效与发包动作位于仅客户端加载的 {@link EcoClientBootstrap}。
 */
public final class EcoClientState {
    public static final String MODULE_ID = EcoMod.MODID + "_profession";
    public static final String ADMIN_ACTION_ID = EcoMod.MODID + "_prof_config";
    public static final String HOME_WIDGET_ID = EcoMod.MODID + "_overview";

    public static final class ProfessionView {
        public final String id;
        public final String nameZh;
        public final String nameEn;
        public final String descZh;
        public final String descEn;
        public final ItemStack icon;
        public final int level;
        public final long xp;
        public final long nextXp;
        public final double bonusPct;
        public final double scarcityPct;
        public final double focusCost;
        public final long weekRev;

        public ProfessionView(EcoSnapshotPayload.ProfessionRow row) {
            this.id = row.id() == null ? "" : row.id();
            this.nameZh = row.nameZh() == null ? this.id : row.nameZh();
            this.nameEn = row.nameEn() == null ? this.id : row.nameEn();
            this.descZh = row.descZh() == null ? "" : row.descZh();
            this.descEn = row.descEn() == null ? "" : row.descEn();
            Item resolved = ProfessionManager.resolveItemOrNull(row.iconItemId());
            this.icon = new ItemStack(resolved != null && resolved != Items.AIR ? resolved : Items.BOOK);
            this.level = Math.max(1, row.level());
            this.xp = Math.max(0L, row.xp());
            this.nextXp = Math.max(0L, row.nextXp());
            this.bonusPct = row.bonusPct();
            this.scarcityPct = row.scarcityPct();
            this.focusCost = row.focusCost();
            this.weekRev = Math.max(0L, row.weekRev());
        }

        public String localizedName(boolean zh) {
            return zh ? nameZh : (nameEn.isBlank() ? nameZh : nameEn);
        }

        public String localizedDesc(boolean zh) {
            return zh ? descZh : (descEn.isBlank() ? descZh : descEn);
        }
    }

    public static volatile boolean synced;
    public static volatile boolean ecoEnabled = true;
    public static volatile boolean profEnabled = true;
    public static volatile boolean canAdmin;

    public static volatile long treasuryBalance;
    public static volatile long treasuryTarget = 500_000L;
    public static volatile long treasuryMinFloor = 20_000L;
    public static volatile double treasuryHealth = 1.0D;
    public static volatile long treasuryInToday;
    public static volatile long treasuryOutToday;
    public static volatile int blackMarketBuckets;
    public static volatile int blackMarketFullBuckets;

    public static volatile boolean exchangeAllowWithdraw;
    public static volatile long exchangePersonalCap;
    public static volatile long exchangePersonalUsed;
    public static volatile long exchangeGlobalRoom;

    public static volatile int focusPoints;
    public static volatile int focusMax = 2400;
    public static volatile int focusDaily = 800;
    public static volatile boolean focusSellEnabled = true;

    public static volatile int profMaxLevel = 100;
    public static volatile double profStarterBonus = 0.05D;
    public static volatile double profMaxBonus = 0.60D;
    public static volatile double profBaseFocusCost = 25.0D;
    public static volatile double profScarcityBonusMax = 0.20D;
    public static volatile long profXpBase = 50L;
    public static volatile long profXpLinear = 10L;
    public static volatile double profXpQuad = 0.5D;
    public static volatile long[] profLevelXp = new long[0];
    public static volatile int[] profLevelBonusBps = new int[0];

    public static volatile List<ProfessionView> professions = List.of();

    private EcoClientState() {
    }

    public static void applySnapshot(EcoSnapshotPayload p) {
        if (p == null) {
            return;
        }
        ecoEnabled = p.ecoEnabled();
        profEnabled = p.profEnabled();
        canAdmin = p.canAdmin();
        treasuryBalance = Math.max(0L, p.treasuryBalance());
        treasuryTarget = Math.max(1L, p.treasuryTarget());
        treasuryMinFloor = Math.max(0L, p.treasuryMinFloor());
        treasuryHealth = p.treasuryHealth();
        treasuryInToday = Math.max(0L, p.treasuryInToday());
        treasuryOutToday = Math.max(0L, p.treasuryOutToday());
        blackMarketBuckets = Math.max(0, p.blackMarketBuckets());
        blackMarketFullBuckets = Math.max(0, p.blackMarketFullBuckets());

        exchangeAllowWithdraw = p.exchangeAllowWithdraw();
        exchangePersonalCap = p.exchangePersonalCap();
        exchangePersonalUsed = p.exchangePersonalUsed();
        exchangeGlobalRoom = p.exchangeGlobalRoom();

        focusPoints = Math.max(0, p.focusPoints());
        focusMax = Math.max(100, p.focusMax());
        focusDaily = Math.max(0, p.focusDaily());
        focusSellEnabled = p.focusSellEnabled();

        profMaxLevel = Math.max(2, Math.min(500, p.profMaxLevel()));
        profStarterBonus = Math.max(0.0D, p.profStarterBonus());
        profMaxBonus = Math.max(profStarterBonus, p.profMaxBonus());
        profBaseFocusCost = Math.max(0.5D, p.profBaseFocusCost());
        profScarcityBonusMax = Math.max(0.0D, p.profScarcityBonusMax());
        profXpBase = Math.max(0L, p.profXpBase());
        profXpLinear = Math.max(0L, p.profXpLinear());
        profXpQuad = Math.max(0.0D, p.profXpQuad());
        profLevelXp = p.profLevelXp() == null ? new long[0] : p.profLevelXp().clone();
        profLevelBonusBps = p.profLevelBonusBps() == null ? new int[0] : p.profLevelBonusBps().clone();

        List<ProfessionView> list = new ArrayList<>();
        if (p.professions() != null) {
            for (EcoSnapshotPayload.ProfessionRow row : p.professions()) {
                if (row != null) {
                    list.add(new ProfessionView(row));
                }
            }
        }
        professions = List.copyOf(list);
        synced = true;
    }

    public static void reset() {
        synced = false;
        canAdmin = false;
        professions = List.of();
        treasuryBalance = 0L;
        treasuryInToday = 0L;
        treasuryOutToday = 0L;
        blackMarketBuckets = 0;
        blackMarketFullBuckets = 0;
        focusPoints = 0;
    }
}
