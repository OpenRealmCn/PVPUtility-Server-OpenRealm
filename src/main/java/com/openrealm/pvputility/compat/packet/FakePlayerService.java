package com.openrealm.pvputility.compat.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfo;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPlayer;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import com.openrealm.pvputility.PVPUtilityPlugin;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * PacketEvents-based Fake Player Afterimage service supporting Minecraft 1.8.8 (1.8.9), 1.20.1, and 26.3.
 * <p>
 * Spawns purely client-side fake player entities carrying the caster's real username and exact skin textures:
 * <ul>
 *     <li>Zero server-side entity -> no hitbox, no AI, never attacks, never blocks arrows, hovers freely in mid-air</li>
 *     <li>Extracts skin textures from PacketEvents UserProfile with automatic CraftPlayer GameProfile fallback</li>
 *     <li>Adapts packets across 1.8.8 (PlayerInfo + SpawnPlayer), 1.20.1 (PlayerInfoUpdate + SpawnPlayer),
 *         and 1.20.2 ~ 26.3 (PlayerInfoUpdate + SpawnEntity[PLAYER])</li>
 *     <li>Adapts skin outer-layer metadata index across 1.8.8 (10), 1.20.1 (17), and 1.21.9 ~ 26.3 (16)</li>
 * </ul>
 */
public class FakePlayerService {

    // High isolated entity ID range to avoid collisions with server-assigned entity IDs
    private static final AtomicInteger ENTITY_ID_COUNTER = new AtomicInteger(1_850_000_000);
    private static final AtomicInteger NAME_COUNTER = new AtomicInteger(1);

    private final PVPUtilityPlugin plugin;
    private final Set<ActiveAfterimage> activeAfterimages = ConcurrentHashMap.newKeySet();

    public FakePlayerService(PVPUtilityPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Resolves the Player/Avatar displayed-skin-parts byte metadata index for any server version.
     */
    public static int resolveSkinLayerMetadataIndex(ServerVersion version) {
        if (version == null) {
            return 17;
        }
        if (version.isNewerThanOrEquals(ServerVersion.V_1_21_9)) {
            // 1.21.9+ / 26.x: Avatar superclass introduced -> DATA_PLAYER_MODE_CUSTOMISATION moved to index 16
            return 16;
        }
        if (version.isNewerThanOrEquals(ServerVersion.V_1_17)) {
            // 1.17 ~ 1.21.8 (including 1.20.1)
            return 17;
        }
        if (version.isNewerThanOrEquals(ServerVersion.V_1_15)) {
            return 16;
        }
        if (version.isNewerThanOrEquals(ServerVersion.V_1_14)) {
            return 15;
        }
        if (version.isNewerThanOrEquals(ServerVersion.V_1_9)) {
            return 13;
        }
        // 1.8.x (including 1.8.8 / 1.8.9)
        return 10;
    }

    /**
     * Spawns a client-side fake player afterimage cloning {@code sourcePlayer}'s username and skin at {@code location}
     * for {@code durationTicks} (e.g. 30 ticks = 1.5s).
     */
    public void spawnAfterimage(
            Player sourcePlayer,
            Location location,
            int durationTicks,
            double viewDistance,
            boolean hideNametag) {
        if (sourcePlayer == null || location == null || location.getWorld() == null) {
            return;
        }

        ServerVersion serverVersion = PacketEvents.getAPI().getServerManager().getVersion();
        PlayerManager playerManager = PacketEvents.getAPI().getPlayerManager();

        int entityId = ENTITY_ID_COUNTER.incrementAndGet();
        int seq = NAME_COUNTER.incrementAndGet();
        UUID fakeUuid = UUID.randomUUID();
        // Use the player's real username unless nametag hiding is explicitly enabled
        // (using a distinct synthetic name when hiding nametag avoids accidentally hiding the real player's tag)
        String fakeName = hideNametag
                ? "oe_" + Integer.toHexString(seq & 0xFFFFF)
                : sanitizeUsername(sourcePlayer.getName());
        String teamName = "ot_" + Integer.toHexString(seq & 0xFFFFF);

        List<TextureProperty> textures = extractTextures(sourcePlayer, playerManager);
        UserProfile fakeProfile = new UserProfile(fakeUuid, fakeName, textures);

        com.github.retrooper.packetevents.protocol.world.Location peLocation =
                SpigotConversionUtil.fromBukkitLocation(location);

        List<UUID> viewerIds = collectViewers(location.getWorld(), location, viewDistance);
        if (viewerIds.isEmpty()) {
            return;
        }

        int skinIndex = resolveSkinLayerMetadataIndex(serverVersion);
        boolean modernPlayerInfo = serverVersion.isNewerThanOrEquals(ServerVersion.V_1_19_3);
        boolean modernSpawnEntity = serverVersion.isNewerThanOrEquals(ServerVersion.V_1_20_2);

        for (UUID viewerId : viewerIds) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer == null || !viewer.isOnline()) {
                continue;
            }
            sendSpawnSequence(
                    playerManager,
                    viewer,
                    fakeProfile,
                    entityId,
                    fakeUuid,
                    fakeName,
                    teamName,
                    peLocation,
                    skinIndex,
                    modernPlayerInfo,
                    modernSpawnEntity,
                    hideNametag);
        }

        ActiveAfterimage handle = new ActiveAfterimage(
                entityId,
                fakeUuid,
                fakeProfile,
                teamName,
                viewerIds,
                modernPlayerInfo,
                hideNametag);
        activeAfterimages.add(handle);

        // On 1.8 ~ 1.19.2, remove fakeUuid from tablist shortly after spawning so client keeps skin without tab clutter
        if (!modernPlayerInfo) {
            BukkitTask tabCleanupTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!activeAfterimages.contains(handle)) {
                    return;
                }
                WrapperPlayServerPlayerInfo removeInfo = new WrapperPlayServerPlayerInfo(
                        WrapperPlayServerPlayerInfo.Action.REMOVE_PLAYER,
                        new WrapperPlayServerPlayerInfo.PlayerData(null, fakeProfile, GameMode.SURVIVAL, 0));
                for (UUID viewerId : viewerIds) {
                    Player viewer = Bukkit.getPlayer(viewerId);
                    if (viewer != null && viewer.isOnline()) {
                        playerManager.sendPacket(viewer, removeInfo);
                    }
                }
            }, 3L);
            handle.tabCleanupTask = tabCleanupTask;
        }

        // Schedule exact destruction after durationTicks (default 30 ticks = 1.5s)
        BukkitTask destroyTask = Bukkit.getScheduler().runTaskLater(plugin, () -> destroyAfterimage(handle), durationTicks);
        handle.destroyTask = destroyTask;
    }

    /**
     * Immediately destroys all active afterimages (called on plugin disable).
     */
    public void cleanupAll() {
        List<ActiveAfterimage> snapshot = new ArrayList<>(activeAfterimages);
        for (ActiveAfterimage handle : snapshot) {
            destroyAfterimage(handle);
        }
        activeAfterimages.clear();
    }

    private String sanitizeUsername(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "Echo";
        }
        return raw.length() > 16 ? raw.substring(0, 16) : raw;
    }

    private void sendSpawnSequence(
            PlayerManager playerManager,
            Player viewer,
            UserProfile fakeProfile,
            int entityId,
            UUID fakeUuid,
            String fakeName,
            String teamName,
            com.github.retrooper.packetevents.protocol.world.Location peLocation,
            int skinIndex,
            boolean modernPlayerInfo,
            boolean modernSpawnEntity,
            boolean hideNametag) {
        // 1. Optional hidden-nametag team
        if (hideNametag) {
            WrapperPlayServerTeams.ScoreBoardTeamInfo teamInfo = new WrapperPlayServerTeams.ScoreBoardTeamInfo(
                    Component.empty(),
                    Component.empty(),
                    Component.empty(),
                    WrapperPlayServerTeams.NameTagVisibility.NEVER,
                    WrapperPlayServerTeams.CollisionRule.NEVER,
                    NamedTextColor.WHITE,
                    WrapperPlayServerTeams.OptionData.NONE);
            WrapperPlayServerTeams createTeam = new WrapperPlayServerTeams(
                    teamName,
                    WrapperPlayServerTeams.TeamMode.CREATE,
                    teamInfo,
                    Collections.singletonList(fakeName));
            playerManager.sendPacket(viewer, createTeam);
        }

        // 2. Player info (skin profile + real username registration)
        if (modernPlayerInfo) {
            WrapperPlayServerPlayerInfoUpdate.PlayerInfo entry =
                    new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(
                            fakeProfile,
                            false, // listed = false -> never pollutes tab list on 1.19.3 ~ 26.3
                            0,
                            GameMode.SURVIVAL,
                            null,
                            null);
            WrapperPlayServerPlayerInfoUpdate addInfo = new WrapperPlayServerPlayerInfoUpdate(
                    EnumSet.of(WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER),
                    Collections.singletonList(entry));
            playerManager.sendPacket(viewer, addInfo);
        } else {
            WrapperPlayServerPlayerInfo addInfo = new WrapperPlayServerPlayerInfo(
                    WrapperPlayServerPlayerInfo.Action.ADD_PLAYER,
                    new WrapperPlayServerPlayerInfo.PlayerData(null, fakeProfile, GameMode.SURVIVAL, 0));
            playerManager.sendPacket(viewer, addInfo);
        }

        // 3. Spawn player entity
        if (modernSpawnEntity) {
            WrapperPlayServerSpawnEntity spawnEntity = new WrapperPlayServerSpawnEntity(
                    entityId,
                    Optional.of(fakeUuid),
                    EntityTypes.PLAYER,
                    peLocation.getPosition(),
                    peLocation.getPitch(),
                    peLocation.getYaw(),
                    peLocation.getYaw(),
                    0,
                    Optional.of(Vector3d.zero()));
            playerManager.sendPacket(viewer, spawnEntity);
        } else {
            WrapperPlayServerSpawnPlayer spawnPlayer = new WrapperPlayServerSpawnPlayer(
                    entityId,
                    fakeUuid,
                    peLocation);
            playerManager.sendPacket(viewer, spawnPlayer);
        }

        // 4. Enable all outer skin layers (hat, jacket, sleeves, pants, cape)
        List<EntityData<?>> metadata = Collections.singletonList(
                new EntityData<>(skinIndex, EntityDataTypes.BYTE, (byte) 0x7F));
        WrapperPlayServerEntityMetadata metaPacket = new WrapperPlayServerEntityMetadata(entityId, metadata);
        playerManager.sendPacket(viewer, metaPacket);

        // 5. Sync head yaw so the afterimage faces the same direction as the caster
        WrapperPlayServerEntityHeadLook headLook = new WrapperPlayServerEntityHeadLook(entityId, peLocation.getYaw());
        playerManager.sendPacket(viewer, headLook);
    }

    private void destroyAfterimage(ActiveAfterimage handle) {
        if (!activeAfterimages.remove(handle)) {
            return;
        }
        handle.cancelTasks();

        PlayerManager playerManager = PacketEvents.getAPI().getPlayerManager();
        WrapperPlayServerDestroyEntities destroyPacket = new WrapperPlayServerDestroyEntities(handle.entityId);

        for (UUID viewerId : handle.viewerIds) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer == null || !viewer.isOnline()) {
                continue;
            }
            playerManager.sendPacket(viewer, destroyPacket);
            if (handle.modernPlayerInfo) {
                playerManager.sendPacket(viewer, new WrapperPlayServerPlayerInfoRemove(handle.fakeUuid));
            } else {
                playerManager.sendPacket(viewer, new WrapperPlayServerPlayerInfo(
                        WrapperPlayServerPlayerInfo.Action.REMOVE_PLAYER,
                        new WrapperPlayServerPlayerInfo.PlayerData(null, handle.fakeProfile, GameMode.SURVIVAL, 0)));
            }
            if (handle.hideNametag) {
                playerManager.sendPacket(viewer, new WrapperPlayServerTeams(
                        handle.teamName,
                        WrapperPlayServerTeams.TeamMode.REMOVE,
                        (WrapperPlayServerTeams.ScoreBoardTeamInfo) null,
                        Collections.emptyList()));
            }
        }
    }

    /**
     * Extracts skin texture properties from PacketEvents UserProfile, falling back to
     * CraftPlayer#getProfile() (Mojang Authlib GameProfile) for 1.8.8 & SkinsRestorer compatibility.
     */
    private List<TextureProperty> extractTextures(Player sourcePlayer, PlayerManager playerManager) {
        List<TextureProperty> result = new ArrayList<>();
        try {
            User user = playerManager.getUser(sourcePlayer);
            if (user != null && user.getProfile() != null && user.getProfile().getTextureProperties() != null) {
                for (TextureProperty prop : user.getProfile().getTextureProperties()) {
                    if (prop != null && prop.getName() != null && prop.getValue() != null) {
                        result.add(new TextureProperty(prop.getName(), prop.getValue(), prop.getSignature()));
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        if (!result.isEmpty()) {
            return result;
        }

        // Fallback: read GameProfile directly from CraftPlayer#getProfile() via reflection
        try {
            Method getProfileMethod = sourcePlayer.getClass().getMethod("getProfile");
            Object gameProfile = getProfileMethod.invoke(sourcePlayer);
            if (gameProfile != null) {
                Method getPropertiesMethod = gameProfile.getClass().getMethod("getProperties");
                Object propertyMap = getPropertiesMethod.invoke(gameProfile);
                if (propertyMap != null) {
                    Method getMethod = propertyMap.getClass().getMethod("get", Object.class);
                    Object texturesCollection = getMethod.invoke(propertyMap, "textures");
                    if (texturesCollection instanceof Collection<?>) {
                        for (Object propObj : (Collection<?>) texturesCollection) {
                            if (propObj == null) {
                                continue;
                            }
                            String name = invokeStringGetter(propObj, "getName", "name");
                            String value = invokeStringGetter(propObj, "getValue", "value");
                            String signature = invokeStringGetter(propObj, "getSignature", "signature");
                            if (name != null && value != null) {
                                result.add(new TextureProperty(name, value, signature));
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    private String invokeStringGetter(Object target, String legacyGetter, String recordGetter) {
        try {
            Method m = target.getClass().getMethod(legacyGetter);
            Object val = m.invoke(target);
            return val instanceof String ? (String) val : null;
        } catch (Throwable ignored) {
        }
        try {
            Method m = target.getClass().getMethod(recordGetter);
            Object val = m.invoke(target);
            return val instanceof String ? (String) val : null;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private List<UUID> collectViewers(World world, Location center, double viewDistance) {
        double maxDistSq = viewDistance * viewDistance;
        List<UUID> viewers = new ArrayList<>();
        for (Player player : world.getPlayers()) {
            if (player.isOnline() && player.getLocation().distanceSquared(center) <= maxDistSq) {
                viewers.add(player.getUniqueId());
            }
        }
        return viewers;
    }

    private static final class ActiveAfterimage {
        private final int entityId;
        private final UUID fakeUuid;
        private final UserProfile fakeProfile;
        private final String teamName;
        private final List<UUID> viewerIds;
        private final boolean modernPlayerInfo;
        private final boolean hideNametag;
        private BukkitTask tabCleanupTask;
        private BukkitTask destroyTask;

        private ActiveAfterimage(
                int entityId,
                UUID fakeUuid,
                UserProfile fakeProfile,
                String teamName,
                List<UUID> viewerIds,
                boolean modernPlayerInfo,
                boolean hideNametag) {
            this.entityId = entityId;
            this.fakeUuid = fakeUuid;
            this.fakeProfile = fakeProfile;
            this.teamName = teamName;
            this.viewerIds = viewerIds;
            this.modernPlayerInfo = modernPlayerInfo;
            this.hideNametag = hideNametag;
        }

        private void cancelTasks() {
            if (tabCleanupTask != null) {
                tabCleanupTask.cancel();
                tabCleanupTask = null;
            }
            if (destroyTask != null) {
                destroyTask.cancel();
                destroyTask = null;
            }
        }
    }
}
