package cn.autoforged.module_shop_eco.eco.profession;

import java.util.UUID;
import net.minecraftforge.eventbus.api.Event;

/**
 * 玩家职业等级提升通知事件（同时发布到 {@code ModuleShopApi.events()} 与 {@code MinecraftForge.EVENT_BUS}）。
 */
public final class ProfessionLevelUpEvent extends Event {
    private final UUID playerId;
    private final String professionId;
    private final int oldLevel;
    private final int newLevel;

    public ProfessionLevelUpEvent(UUID playerId, String professionId, int oldLevel, int newLevel) {
        this.playerId = playerId;
        this.professionId = professionId;
        this.oldLevel = oldLevel;
        this.newLevel = newLevel;
    }

    public UUID playerId() {
        return playerId;
    }

    public String professionId() {
        return professionId;
    }

    public int oldLevel() {
        return oldLevel;
    }

    public int newLevel() {
        return newLevel;
    }
}
