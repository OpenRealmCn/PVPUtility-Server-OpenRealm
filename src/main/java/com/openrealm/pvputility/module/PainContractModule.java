package com.openrealm.pvputility.module;

import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.api.AbstractUtilityItemModule;
import com.openrealm.pvputility.compat.ServerVersionCompat;
import com.openrealm.pvputility.compat.TrueDamageUtil;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerInteractEvent;

/**
 * 苦痛契约 (Outility:pain_contract)
 * <p>
 * Right-click to consume: immediately loses 4 HP (2 hearts) with zero knockback
 * and grants Speed II (8s) + Strength I (3s). Refuses if current health <= 6 HP (3 hearts).
 */
public class PainContractModule extends AbstractUtilityItemModule {

    public static final String MODULE_KEY = "pain_contract";

    private double minHealthExclusive = 6.0D;
    private double selfDamage = 4.0D;
    private int speedDurationTicks = 160;
    private int speedLevel = 2;
    private int strengthDurationTicks = 60;
    private int strengthLevel = 1;
    private String useSound = "ENTITY_WITHER_HURT";
    private String rejectSound = "ENTITY_VILLAGER_NO";
    private String rejectMessage = "§c生命不足，契约拒绝回应";

    public PainContractModule(PVPUtilityPlugin plugin) {
        super(plugin, MODULE_KEY);
    }

    @Override
    protected void loadSettings(ConfigurationSection settings) {
        if (settings == null) {
            return;
        }
        // Validate and clamp configuration values to safe ranges
        this.minHealthExclusive = Math.max(0.0D, Math.min(20.0D, settings.getDouble("min-health-exclusive", 6.0D)));
        this.selfDamage = Math.max(0.0D, Math.min(20.0D, settings.getDouble("self-damage", 4.0D)));
        this.speedDurationTicks = Math.max(1, Math.min(6000, settings.getInt("speed-duration-ticks", 160)));
        this.speedLevel = Math.max(1, Math.min(10, settings.getInt("speed-level", 2)));
        this.strengthDurationTicks = Math.max(1, Math.min(6000, settings.getInt("strength-duration-ticks", 60)));
        this.strengthLevel = Math.max(1, Math.min(10, settings.getInt("strength-level", 1)));
        this.useSound = settings.getString("use-sound", "ENTITY_WITHER_HURT");
        this.rejectSound = settings.getString("reject-sound", "ENTITY_VILLAGER_NO");
        this.rejectMessage = settings.getString("reject-message", "§c生命不足，契约拒绝回应");
    }

    /**
     * Pure rule check: returns true if the player has strictly more health than {@code minHealthExclusive}.
     */
    public static boolean canActivate(double currentHealth, double minHealthExclusive) {
        return currentHealth > minHealthExclusive;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (!isTriggeredRightClick(event)) {
            return;
        }
        event.setCancelled(true);

        Player player = event.getPlayer();
        if (!canActivate(player.getHealth(), minHealthExclusive)) {
            sendMessage(player, rejectMessage);
            ServerVersionCompat.playSound(player, rejectSound, 1.0F, 1.0F);
            return;
        }

        consumeUsedItem(event);

        // Immediate knockback-free true self-damage (2 hearts)
        TrueDamageUtil.applySelfTrueDamage(player, selfDamage, true);

        // Speed II (8s) + Strength I (3s), cross-version safe across 1.8.8 / 1.20.1 / 26.3
        ServerVersionCompat.applyPotion(player, "SPEED", speedDurationTicks, speedLevel);
        ServerVersionCompat.applyPotion(player, "STRENGTH", strengthDurationTicks, strengthLevel);

        ServerVersionCompat.playSound(player.getLocation(), useSound, 0.9F, 1.1F);
        ServerVersionCompat.spawnDarkBurstParticles(player.getLocation().add(0.0, 1.0, 0.0), 16);
    }
}
