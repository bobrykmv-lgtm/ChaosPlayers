package gg.chaossmp.chaosplayers.npc;

import gg.chaossmp.chaosplayers.storage.BrainStorageManager.LoadedBotData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class NpcEntityManager {

    private final JavaPlugin plugin;
    private final NamespacedKey botKey;
    private final Map<String, ActiveNpc> activeByNick = new ConcurrentHashMap<>();
    private final Map<UUID, String> nickByEntityId = new ConcurrentHashMap<>();

    public static final class ActiveNpc {
        private final String nickname;
        private final UUID botUuid;
        private final String skinProfile;
        private LivingEntity worldEntity;
        private Location currentLocation;
        private boolean crouching;
        private long lastSwingMs;

        public ActiveNpc(String nickname, UUID botUuid, String skinProfile, LivingEntity worldEntity, Location loc) {
            this.nickname = nickname;
            this.botUuid = botUuid;
            this.skinProfile = skinProfile;
            this.worldEntity = worldEntity;
            this.currentLocation = loc.clone();
        }

        public String getNickname() {
            return nickname;
        }

        public UUID getBotUuid() {
            return botUuid;
        }

        public String getSkinProfile() {
            return skinProfile;
        }

        public LivingEntity getWorldEntity() {
            return worldEntity;
        }

        public void setWorldEntity(LivingEntity worldEntity) {
            this.worldEntity = worldEntity;
        }

        public Location getCurrentLocation() {
            return currentLocation.clone();
        }

        public void setCurrentLocation(Location currentLocation) {
            this.currentLocation = currentLocation.clone();
        }

        public boolean isCrouching() {
            return crouching;
        }

        public void setCrouching(boolean crouching) {
            this.crouching = crouching;
        }

        public long getLastSwingMs() {
            return lastSwingMs;
        }

        public void markSwung() {
            this.lastSwingMs = System.currentTimeMillis();
        }
    }

    public NpcEntityManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.botKey = new NamespacedKey(plugin, "chaos_npc_nick");
    }

    public ActiveNpc spawnOrRespawnNpc(LoadedBotData data, Location location) {
        String nick = data.profile().nickname();
        String key = nick.toLowerCase();
        UUID botUuid = UUID.nameUUIDFromBytes(("ChaosPlayersNPC:" + key).getBytes());
        String skin = data.profile().skin();

        despawnNpc(nick);

        LivingEntity body = createPhysicalPlayerBody(location, nick, skin);
        if (body != null) {
            body.getPersistentDataContainer().set(botKey, PersistentDataType.STRING, nick);
            nickByEntityId.put(body.getUniqueId(), key);
        }

        syncTabAndSkin(botUuid, nick, skin, location, true);

        ActiveNpc active = new ActiveNpc(nick, botUuid, skin, body, location);
        activeByNick.put(key, active);
        return active;
    }

    public void despawnNpc(String nickname) {
        if (nickname == null) return;
        String key = nickname.toLowerCase();
        ActiveNpc removed = activeByNick.remove(key);
        if (removed == null) return;

        syncTabAndSkin(removed.getBotUuid(), removed.getNickname(), removed.getSkinProfile(), removed.getCurrentLocation(), false);

        LivingEntity entity = removed.getWorldEntity();
        if (entity != null) {
            nickByEntityId.remove(entity.getUniqueId());
            if (entity.isValid()) {
                entity.remove();
            }
        }
    }

    public void despawnAll() {
        for (String key : activeByNick.keySet().toArray(new String[0])) {
            despawnNpc(key);
        }
        activeByNick.clear();
        nickByEntityId.clear();
    }

    public ActiveNpc getActiveNpc(String nickname) {
        if (nickname == null) return null;
        return activeByNick.get(nickname.toLowerCase());
    }

    public String findNicknameByEntity(Entity entity) {
        if (entity == null) return null;
        String direct = nickByEntityId.get(entity.getUniqueId());
        if (direct != null) return direct;
        return entity.getPersistentDataContainer().get(botKey, PersistentDataType.STRING);
    }

    public void syncMovementAndPose(String nickname, Location targetLoc, Vector velocity, boolean sneaking) {
        ActiveNpc npc = activeByNick.get(nickname.toLowerCase());
        if (npc == null || targetLoc == null || targetLoc.getWorld() == null) return;

        npc.setCurrentLocation(targetLoc);
        npc.setCrouching(sneaking);

        LivingEntity body = npc.getWorldEntity();
        if (body == null || !body.isValid() || !body.getWorld().equals(targetLoc.getWorld())) {
            body = createPhysicalPlayerBody(targetLoc, npc.getNickname(), npc.getSkinProfile());
            if (body != null) {
                body.getPersistentDataContainer().set(botKey, PersistentDataType.STRING, npc.getNickname());
                nickByEntityId.remove(npc.getWorldEntity() != null ? npc.getWorldEntity().getUniqueId() : null);
                npc.setWorldEntity(body);
                nickByEntityId.put(body.getUniqueId(), nickname.toLowerCase());
            }
        }

        if (body != null && body.isValid()) {
            body.teleport(targetLoc);
            if (velocity != null && velocity.lengthSquared() <= 4.0) {
                body.setVelocity(velocity);
            }
            if (body instanceof Player playerBody) {
                playerBody.setSneaking(sneaking);
            }
        }
    }

    public void playAttackAnimation(String nickname) {
        ActiveNpc npc = activeByNick.get(nickname.toLowerCase());
        if (npc == null) return;
        npc.markSwung();
        LivingEntity body = npc.getWorldEntity();
        if (body instanceof LivingEntity living && living.isValid()) {
            living.swingMainHand();
        }
    }

    public BoundingBox getHitbox(String nickname) {
        ActiveNpc npc = activeByNick.get(nickname.toLowerCase());
        if (npc == null) return null;
        LivingEntity body = npc.getWorldEntity();
        if (body != null && body.isValid()) {
            return body.getBoundingBox();
        }
        Location loc = npc.getCurrentLocation();
        double halfWidth = 0.3;
        double height = npc.isCrouching() ? 1.5 : 1.8;
        return new BoundingBox(
                loc.getX() - halfWidth,
                loc.getY(),
                loc.getZ() - halfWidth,
                loc.getX() + halfWidth,
                loc.getY() + height,
                loc.getZ() + halfWidth
        );
    }

    private LivingEntity createPhysicalPlayerBody(Location location, String nickname, String skinProfile) {
        World world = location.getWorld();
        if (world == null) return null;

        // У Paper / LeafMC 1.21.11 доступний Mannequin для людської моделі/хітбокса NPC без штучних мобів;
        // якщо ж на конкретному зборі використовується інший тип сутності, робимо безпечний фолбек.
        try {
            Entity spawned = world.spawnEntity(location, EntityType.MANNEQUIN);
            if (spawned instanceof Mannequin mannequin) {
                mannequin.customName(net.kyori.adventure.text.Component.text(nickname));
                mannequin.setCustomNameVisible(true);
                mannequin.setAI(false);
                mannequin.setSilent(false);
                mannequin.setCollidable(true);
                return mannequin;
            }
            if (spawned instanceof LivingEntity living) {
                living.customName(net.kyori.adventure.text.Component.text(nickname));
                living.setCustomNameVisible(true);
                living.setAI(false);
                living.setCollidable(true);
                return living;
            }
            spawned.remove();
        } catch (Throwable ex) {
            plugin.getLogger().warning("Не вдалося створити фізичне тіло Mannequin для " + nickname + " (" + skinProfile + "): " + ex.getMessage());
        }
        return null;
    }

    /**
     * Адаптер мережевої синхронізації TAB / профілю скіна для LeafMC 1.21.11.
     * Повна відправка пакетів PlayerInfoUpdate / GameProfile зі скіном залежить від конкретного NMS-мапінгу ядра
     * і може бути підключена тут без зміни решти логіки плагіна.
     */
    private void syncTabAndSkin(UUID botUuid, String nickname, String skinProfile, Location loc, boolean online) {
        if (Bukkit.getServer() == null) return;
        // Точка розширення під пакети TAB/скінів LeafMC 1.21.11 (без фейкових обіцянок чи неперевіреного NMS).
        plugin.getLogger().fine("NPC TAB/Skin sync [" + nickname + "] online=" + online + " skin=" + skinProfile + " uuid=" + botUuid + " @" + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ());
    }
}
