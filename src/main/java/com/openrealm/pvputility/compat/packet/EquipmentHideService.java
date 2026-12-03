package com.openrealm.pvputility.compat.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCollectItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMovement;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRemoveEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPlayer;
import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.compat.ServerVersionCompat;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PacketEvents invisibility & anti-ESP vanish service for {@code SilentCloakModule}.
 * <p>
 * Supports two modes across Minecraft 1.8.8 (1.8.9), 1.20.1, and 26.3:
 * <ul>
 *     <li><b>Anti-ESP Full Packet Vanish (default)</b>: Sends {@code DESTROY_ENTITIES} to all other clients
 *         (without touching the Tab list!) and cancels every outgoing spawn, position, rotation, metadata,
 *         equipment, animation, effect, sound, and item-pickup packet for the cloaked entity. Because other
 *         clients hold zero entity or coordinate data, ESP / Tracers / TrueSight / Nametags / KillAura hacks
 *         cannot detect the cloaked player at all. On expiry, seamlessly respawns the entity with full metadata
 *         and equipment.</li>
 *     <li><b>Equipment-Only Masking</b>: Keeps the entity visible in memory (with vanilla INVISIBILITY)
 *         while masking armor and held items to empty slots.</li>
 * </ul>
 */
public class EquipmentHideService {

    private static final double RESPAWN_VIEW_DISTANCE_SQ = 128.0D * 128.0D;

    private final PVPUtilityPlugin plugin;
    // entityId -> HideState for O(1) packet-thread lookup
    private final Map<Integer, HideState> hiddenEntityIds = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> hiddenPlayerToEntityId = new ConcurrentHashMap<>();
    private PacketListenerCommon packetListener;

    public EquipmentHideService(PVPUtilityPlugin plugin) {
        this.plugin = plugin;
    }

    public void registerPacketListener() {
        if (packetListener != null) {
            return;
        }
        packetListener = PacketEvents.getAPI().getEventManager().registerListener(
                new PacketListenerAbstract(PacketListenerPriority.HIGH) {
                    @Override
                    public void onPacketSend(PacketSendEvent event) {
                        if (hiddenEntityIds.isEmpty()) {
                            return;
                        }
                        PacketTypeCommon type = event.getPacketType();
                        if (!(type instanceof PacketType.Play.Server)) {
                            return;
                        }
                        PacketType.Play.Server serverType = (PacketType.Play.Server) type;
                        int entityId = extractTargetEntityId(event, serverType);
                        if (entityId < 0) {
                            return;
                        }

                        HideState state = hiddenEntityIds.get(entityId);
                        if (state == null) {
                            return;
                        }
                        // Never hide a player's own packets from themselves
                        if (event.getUser() != null && state.playerId.equals(event.getUser().getUUID())) {
                            return;
                        }

                        if (state.fullPacketVanish) {
                            // Full Anti-ESP Vanish: drop all entity sync packets completely
                            event.setCancelled(true);
                            return;
                        }

                        // Equipment-only fallback mode
                        if (serverType == PacketType.Play.Server.ENTITY_EQUIPMENT) {
                            WrapperPlayServerEntityEquipment wrapper = new WrapperPlayServerEntityEquipment(event);
                            List<Equipment> original = wrapper.getEquipment();
                            if (original == null || original.isEmpty()) {
                                return;
                            }
                            List<Equipment> masked = new ArrayList<>(original.size());
                            for (Equipment eq : original) {
                                masked.add(new Equipment(eq.getSlot(), ItemStack.EMPTY));
                            }
                            wrapper.setEquipment(masked);
                            event.markForReEncode(true);
                        }
                    }
                });
    }

    /**
     * Hides a player from other clients using full anti-ESP packet vanish (when {@code fullPacketVanish=true})
     * or equipment-only masking.
     */
    public void hidePlayer(Player player, boolean fullPacketVanish) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        int entityId = player.getEntityId();
        hiddenPlayerToEntityId.put(uuid, entityId);
        hiddenEntityIds.put(entityId, new HideState(uuid, fullPacketVanish));

        if (fullPacketVanish) {
            // Immediately remove entity from all other clients' memory without touching Tab list
            broadcastDestroyEntity(player);
        } else {
            List<Equipment> emptySlots = buildEmptyEquipmentList(getServerVersion());
            broadcastEquipment(player, emptySlots);
        }
    }

    /**
     * Backwards-compatible overload defaulting to full anti-ESP packet vanish.
     */
    public void hidePlayer(Player player) {
        hidePlayer(player, true);
    }

    /**
     * Restores visibility of the player to all nearby observers without Tab-list flicker.
     */
    public void unhidePlayer(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        Integer oldEntityId = hiddenPlayerToEntityId.remove(uuid);
        HideState removedState = null;
        if (oldEntityId != null) {
            removedState = hiddenEntityIds.remove(oldEntityId);
        }
        HideState currentRemoved = hiddenEntityIds.remove(player.getEntityId());
        if (removedState == null) {
            removedState = currentRemoved;
        }

        if (removedState == null || !player.isOnline()) {
            return;
        }

        if (removedState.fullPacketVanish) {
            broadcastRespawnEntity(player);
        } else {
            List<Equipment> realSlots = buildRealEquipmentList(player, getServerVersion());
            broadcastEquipment(player, realSlots);
        }
    }

    public void removePlayerId(UUID uuid) {
        if (uuid == null) {
            return;
        }
        Integer entityId = hiddenPlayerToEntityId.remove(uuid);
        if (entityId != null) {
            hiddenEntityIds.remove(entityId);
        }
    }

    public boolean isVanished(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        Integer entityId = hiddenPlayerToEntityId.get(uuid);
        if (entityId == null) {
            return false;
        }
        HideState state = hiddenEntityIds.get(entityId);
        return state != null && state.fullPacketVanish;
    }

    public void shutdown() {
        List<UUID> remaining = new ArrayList<>(hiddenPlayerToEntityId.keySet());
        for (UUID uuid : remaining) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                unhidePlayer(player);
            } else {
                removePlayerId(uuid);
            }
        }
        hiddenEntityIds.clear();
        hiddenPlayerToEntityId.clear();

        if (packetListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetListener = null;
        }
    }

    /**
     * Extracts the target entity ID for all entity-bound server packets that could leak a vanished player.
     */
    private int extractTargetEntityId(PacketSendEvent event, PacketType.Play.Server type) {
        switch (type) {
            case SPAWN_PLAYER:
                return new WrapperPlayServerSpawnPlayer(event).getEntityId();
            case SPAWN_ENTITY:
                return new WrapperPlayServerSpawnEntity(event).getEntityId();
            case ENTITY_MOVEMENT:
                return new WrapperPlayServerEntityMovement(event).getEntityId();
            case ENTITY_RELATIVE_MOVE:
                return new WrapperPlayServerEntityRelativeMove(event).getEntityId();
            case ENTITY_RELATIVE_MOVE_AND_ROTATION:
                return new WrapperPlayServerEntityRelativeMoveAndRotation(event).getEntityId();
            case ENTITY_ROTATION:
                return new WrapperPlayServerEntityRotation(event).getEntityId();
            case ENTITY_HEAD_LOOK:
                return new WrapperPlayServerEntityHeadLook(event).getEntityId();
            case ENTITY_TELEPORT:
                return new WrapperPlayServerEntityTeleport(event).getEntityId();
            case ENTITY_POSITION_SYNC:
                return new WrapperPlayServerEntityPositionSync(event).getId();
            case ENTITY_VELOCITY:
                return new WrapperPlayServerEntityVelocity(event).getEntityId();
            case ENTITY_METADATA:
                return new WrapperPlayServerEntityMetadata(event).getEntityId();
            case ENTITY_EQUIPMENT:
                return new WrapperPlayServerEntityEquipment(event).getEntityId();
            case ENTITY_ANIMATION:
                return new WrapperPlayServerEntityAnimation(event).getEntityId();
            case ENTITY_STATUS:
                return new WrapperPlayServerEntityStatus(event).getEntityId();
            case ENTITY_EFFECT:
                return new WrapperPlayServerEntityEffect(event).getEntityId();
            case REMOVE_ENTITY_EFFECT:
                return new WrapperPlayServerRemoveEntityEffect(event).getEntityId();
            case ENTITY_SOUND_EFFECT:
                return new WrapperPlayServerEntitySoundEffect(event).getEntityId();
            case COLLECT_ITEM:
                return new WrapperPlayServerCollectItem(event).getCollectorEntityId();
            default:
                return -1;
        }
    }

    private void broadcastDestroyEntity(Player target) {
        if (target.getWorld() == null) {
            return;
        }
        PlayerManager playerManager = PacketEvents.getAPI().getPlayerManager();
        WrapperPlayServerDestroyEntities destroyPacket = new WrapperPlayServerDestroyEntities(target.getEntityId());
        for (Player observer : target.getWorld().getPlayers()) {
            if (!observer.isOnline() || observer.getUniqueId().equals(target.getUniqueId())) {
                continue;
            }
            playerManager.sendPacket(observer, destroyPacket);
        }
    }

    /**
     * Respawns the real player entity on all nearby observers' clients when anti-ESP vanish expires.
     */
    private void broadcastRespawnEntity(Player target) {
        if (target.getWorld() == null || target.isDead()) {
            return;
        }
        ServerVersion version = getServerVersion();
        PlayerManager playerManager = PacketEvents.getAPI().getPlayerManager();
        int entityId = target.getEntityId();
        UUID uuid = target.getUniqueId();
        Location bukkitLoc = target.getLocation();
        com.github.retrooper.packetevents.protocol.world.Location peLoc =
                SpigotConversionUtil.fromBukkitLocation(bukkitLoc);

        boolean modernSpawnEntity = version.isNewerThanOrEquals(ServerVersion.V_1_20_2);
        List<EntityData<?>> metadata = buildRespawnMetadata(target, version);
        List<Equipment> realEquipment = buildRealEquipmentList(target, version);
        boolean batchedEquipment = version.isNewerThanOrEquals(ServerVersion.V_1_16);

        for (Player observer : target.getWorld().getPlayers()) {
            if (!observer.isOnline() || observer.getUniqueId().equals(uuid)) {
                continue;
            }
            if (observer.getLocation().distanceSquared(bukkitLoc) > RESPAWN_VIEW_DISTANCE_SQ) {
                continue;
            }

            // 1. Spawn player entity
            if (modernSpawnEntity) {
                playerManager.sendPacket(observer, new WrapperPlayServerSpawnEntity(
                        entityId,
                        Optional.of(uuid),
                        EntityTypes.PLAYER,
                        peLoc.getPosition(),
                        peLoc.getPitch(),
                        peLoc.getYaw(),
                        peLoc.getYaw(),
                        0,
                        Optional.of(Vector3d.zero())));
            } else {
                playerManager.sendPacket(observer, new WrapperPlayServerSpawnPlayer(entityId, uuid, peLoc));
            }

            // 2. Sync head look
            playerManager.sendPacket(observer, new WrapperPlayServerEntityHeadLook(entityId, peLoc.getYaw()));

            // 3. Sync entity metadata (including skin layers & non-invisible flag)
            if (!metadata.isEmpty()) {
                playerManager.sendPacket(observer, new WrapperPlayServerEntityMetadata(entityId, metadata));
            }

            // 4. Sync worn armor & held items
            if (batchedEquipment) {
                playerManager.sendPacket(observer, new WrapperPlayServerEntityEquipment(entityId, realEquipment));
            } else {
                for (Equipment single : realEquipment) {
                    playerManager.sendPacket(observer, new WrapperPlayServerEntityEquipment(
                            entityId, Collections.singletonList(single)));
                }
            }
        }
    }

    private List<EntityData<?>> buildRespawnMetadata(Player target, ServerVersion version) {
        try {
            List<EntityData<?>> converted = SpigotConversionUtil.getEntityMetadata(target);
            if (converted != null && !converted.isEmpty()) {
                return converted;
            }
        } catch (Throwable ignored) {
        }
        int skinIndex = FakePlayerService.resolveSkinLayerMetadataIndex(version);
        List<EntityData<?>> fallback = new ArrayList<>(2);
        fallback.add(new EntityData<>(0, EntityDataTypes.BYTE, (byte) 0));
        fallback.add(new EntityData<>(skinIndex, EntityDataTypes.BYTE, (byte) 0x7F));
        return fallback;
    }

    private void broadcastEquipment(Player target, List<Equipment> equipmentList) {
        if (target.getWorld() == null || equipmentList.isEmpty()) {
            return;
        }
        ServerVersion version = getServerVersion();
        PlayerManager playerManager = PacketEvents.getAPI().getPlayerManager();
        int entityId = target.getEntityId();
        boolean batched = version.isNewerThanOrEquals(ServerVersion.V_1_16);

        for (Player observer : target.getWorld().getPlayers()) {
            if (!observer.isOnline() || observer.getUniqueId().equals(target.getUniqueId())) {
                continue;
            }
            if (batched) {
                playerManager.sendPacket(observer, new WrapperPlayServerEntityEquipment(entityId, equipmentList));
            } else {
                for (Equipment single : equipmentList) {
                    playerManager.sendPacket(
                            observer,
                            new WrapperPlayServerEntityEquipment(entityId, Collections.singletonList(single)));
                }
            }
        }
    }

    private List<Equipment> buildEmptyEquipmentList(ServerVersion version) {
        List<Equipment> list = new ArrayList<>(6);
        list.add(new Equipment(EquipmentSlot.MAIN_HAND, ItemStack.EMPTY));
        if (version.isNewerThanOrEquals(ServerVersion.V_1_9)) {
            list.add(new Equipment(EquipmentSlot.OFF_HAND, ItemStack.EMPTY));
        }
        list.add(new Equipment(EquipmentSlot.HELMET, ItemStack.EMPTY));
        list.add(new Equipment(EquipmentSlot.CHEST_PLATE, ItemStack.EMPTY));
        list.add(new Equipment(EquipmentSlot.LEGGINGS, ItemStack.EMPTY));
        list.add(new Equipment(EquipmentSlot.BOOTS, ItemStack.EMPTY));
        return list;
    }

    private List<Equipment> buildRealEquipmentList(Player player, ServerVersion version) {
        PlayerInventory inv = player.getInventory();
        List<Equipment> list = new ArrayList<>(6);
        list.add(new Equipment(EquipmentSlot.MAIN_HAND, toPacketItem(ServerVersionCompat.getMainHandItem(player))));
        if (version.isNewerThanOrEquals(ServerVersion.V_1_9)) {
            list.add(new Equipment(EquipmentSlot.OFF_HAND, toPacketItem(ServerVersionCompat.getOffHandItem(player))));
        }
        list.add(new Equipment(EquipmentSlot.HELMET, toPacketItem(inv.getHelmet())));
        list.add(new Equipment(EquipmentSlot.CHEST_PLATE, toPacketItem(inv.getChestplate())));
        list.add(new Equipment(EquipmentSlot.LEGGINGS, toPacketItem(inv.getLeggings())));
        list.add(new Equipment(EquipmentSlot.BOOTS, toPacketItem(inv.getBoots())));
        return list;
    }

    private ItemStack toPacketItem(org.bukkit.inventory.ItemStack bukkitItem) {
        if (bukkitItem == null) {
            return ItemStack.EMPTY;
        }
        ItemStack converted = SpigotConversionUtil.fromBukkitItemStack(bukkitItem);
        return converted != null ? converted : ItemStack.EMPTY;
    }

    private ServerVersion getServerVersion() {
        return PacketEvents.getAPI().getServerManager().getVersion();
    }

    private static final class HideState {
        private final UUID playerId;
        private final boolean fullPacketVanish;

        private HideState(UUID playerId, boolean fullPacketVanish) {
            this.playerId = playerId;
            this.fullPacketVanish = fullPacketVanish;
        }
    }
}
