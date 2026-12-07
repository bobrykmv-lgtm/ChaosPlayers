package gg.chaossmp.chaosplayers;

import gg.chaossmp.chaosplayers.npc.NpcEntityManager;
import gg.chaossmp.chaosplayers.spawn.BotSpawnService;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.LoadedBotData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ChaosPlayersPlugin extends JavaPlugin implements Listener {

    private BrainStorageManager storageManager;
    private BotSpawnService spawnService;
    private NpcEntityManager npcEntityManager;

    private final Map<String, LoadedBotData> loadedBots = new LinkedHashMap<>();
    private final Map<String, Location> botLocations = new LinkedHashMap<>();

    private BukkitTask autoSaveTask;
    private BukkitTask bodySyncTask;

    private int maxTotalBots = 50;
    private int maxBatchSpawn = 25;
    private int spawnRadius = 6;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSpawnLimits();

        this.storageManager = new BrainStorageManager(this);
        this.spawnService = new BotSpawnService();
        this.npcEntityManager = new NpcEntityManager(this);

        Bukkit.getPluginManager().registerEvents(this, this);

        if (getCommand("chaosplayers") != null) {
            getCommand("chaosplayers").setExecutor(this);
            getCommand("chaosplayers").setTabCompleter(this);
        }

        this.autoSaveTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (LoadedBotData botData : loadedBots.values()) {
                storageManager.saveAsync(botData);
            }
        }, 200L, 200L);

        this.bodySyncTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (LoadedBotData botData : loadedBots.values()) {
                String key = botData.profile().nickname().toLowerCase(Locale.ROOT);
                Location loc = botLocations.get(key);
                if (loc != null && loc.getWorld() != null) {
                    npcEntityManager.syncMovementAndPose(botData.profile().nickname(), loc, new Vector(0, 0, 0), false);
                }
            }
        }, 10L, 5L);

        getLogger().info("ChaosPlayers (Етап 3: фізичне тіло NPC, хітбокси, анімації та взаємодія) запущено.");
    }

    @Override
    public void onDisable() {
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
            autoSaveTask = null;
        }
        if (bodySyncTask != null) {
            bodySyncTask.cancel();
            bodySyncTask = null;
        }
        if (npcEntityManager != null) {
            npcEntityManager.despawnAll();
        }
        if (storageManager != null) {
            for (LoadedBotData botData : loadedBots.values()) {
                storageManager.saveSync(botData);
            }
        }
        loadedBots.clear();
        botLocations.clear();
        getLogger().info("ChaosPlayers зупинено, NPC очищено, дані збережено.");
    }

    private void loadSpawnLimits() {
        this.maxTotalBots = Math.max(1, Math.min(500, getConfig().getInt("spawn.max-bots", 50)));
        this.maxBatchSpawn = Math.max(1, Math.min(200, getConfig().getInt("spawn.max-batch-size", 25)));
        this.spawnRadius = Math.max(2, Math.min(32, getConfig().getInt("spawn.radius", 6)));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("chaosplayers")) {
            return false;
        }

        if (args.length == 0) {
            sender.sendMessage("§6[ChaosPlayers] §e/" + label + " <spawn <нік|кількість> [скін]|remove <нік>|list|info <нік>|save|reload>");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "spawn" -> handleSpawnCommand(sender, label, args);
            case "remove" -> {
                if (args.length < 2) {
                    sender.sendMessage("§cВкажіть нік бота.");
                    return true;
                }
                String key = args[1].toLowerCase(Locale.ROOT);
                LoadedBotData removed = loadedBots.remove(key);
                botLocations.remove(key);
                npcEntityManager.despawnNpc(args[1]);
                if (removed != null) {
                    storageManager.saveSync(removed);
                    sender.sendMessage("§eБота §f" + removed.profile().nickname() + " §eприбрано зі світу та збережено у BrainBots.");
                } else {
                    sender.sendMessage("§cБота не знайдено серед активних.");
                }
            }
            case "list" -> {
                if (loadedBots.isEmpty()) {
                    sender.sendMessage("§7Активних ботів немає.");
                    return true;
                }
                List<String> names = new ArrayList<>();
                for (LoadedBotData d : loadedBots.values()) {
                    String key = d.profile().nickname().toLowerCase(Locale.ROOT);
                    Location loc = botLocations.get(key);
                    String coords = loc != null ? " @" + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ() : "";
                    names.add(d.profile().nickname() + " (" + d.profile().emotions().current() + coords + ")");
                }
                sender.sendMessage("§6Боти (" + names.size() + "/" + maxTotalBots + "): §f" + String.join(", ", names));
            }
            case "info" -> {
                if (args.length < 2) {
                    sender.sendMessage("§cВкажіть нік бота.");
                    return true;
                }
                String key = args[1].toLowerCase(Locale.ROOT);
                LoadedBotData d = loadedBots.get(key);
                if (d == null) {
                    sender.sendMessage("§cБота не знайдено.");
                    return true;
                }
                Location loc = botLocations.get(key);
                BoundingBox box = npcEntityManager.getHitbox(d.profile().nickname());
                sender.sendMessage("§6=== " + d.profile().nickname() + " (" + d.profile().id() + ") ===");
                sender.sendMessage("§7Скін: §f" + d.profile().skin() + " §7| Професія: §f" + d.profile().profession());
                sender.sendMessage("§7Емоція: §e" + d.profile().emotions().current() + " (" + d.profile().emotions().intensity() + ")");
                if (loc != null && loc.getWorld() != null) {
                    sender.sendMessage("§7Позиція: §f" + loc.getWorld().getName() + " " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
                }
                if (box != null) {
                    sender.sendMessage("§7Хітбокс: §f" + String.format(Locale.US, "%.2fx%.2f", box.getWidthX(), box.getHeight()));
                }
                sender.sendMessage("§7Спогадів у Brain: §f" + d.brain().memories().size() + " §7| Слів: §f" + d.brain().words().size());
            }
            case "save" -> {
                for (LoadedBotData d : loadedBots.values()) {
                    storageManager.saveSync(d);
                }
                sender.sendMessage("§aУсі активні мозки та профілі збережено в BrainBots/.");
            }
            case "reload" -> {
                reloadConfig();
                loadSpawnLimits();
                sender.sendMessage("§aКонфігурацію та ліміти спавну перезавантажено (ліміт: " + maxTotalBots + ", пакет: " + maxBatchSpawn + ").");
            }
            default -> sender.sendMessage("§cНевідома підкоманда.");
        }
        return true;
    }

    private void handleSpawnCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cВикористання: /" + label + " spawn <нік|кількість> [скін]");
            return;
        }

        Location baseLocation = resolveOriginLocation(sender);
        if (baseLocation == null || baseLocation.getWorld() == null) {
            sender.sendMessage("§cНе вдалося визначити точку спавну.");
            return;
        }

        Integer parsedCount = tryParsePositiveInt(args[1]);
        if (parsedCount != null) {
            spawnBatch(sender, baseLocation, parsedCount);
            return;
        }

        if (loadedBots.size() >= maxTotalBots) {
            sender.sendMessage("§cДосягнуто ліміт активних ботів (" + maxTotalBots + ").");
            return;
        }

        String nick = args[1].trim();
        String skin = spawnService.pickSkin(nick, args.length >= 3 ? args[2] : null);
        List<Location> spots = spawnService.findSafeSpawnLocations(baseLocation, 1, spawnRadius);
        Location spawnSpot = spots.isEmpty() ? baseLocation : spots.get(0);

        LoadedBotData data = storageManager.loadOrCreate(nick, skin);
        data.brain().memories().add("Створено/завантажено у світі на "
                + spawnSpot.getBlockX() + "," + spawnSpot.getBlockY() + "," + spawnSpot.getBlockZ());

        String key = data.profile().nickname().toLowerCase(Locale.ROOT);
        loadedBots.put(key, data);
        botLocations.put(key, spawnSpot);
        npcEntityManager.spawnOrRespawnNpc(data, spawnSpot);
        storageManager.saveAsync(data);

        sender.sendMessage("§aБот §f" + data.profile().nickname()
                + " §aз'явився у світі (скін: §e" + data.profile().skin()
                + "§a, точка: §f" + spawnSpot.getBlockX() + "," + spawnSpot.getBlockY() + "," + spawnSpot.getBlockZ() + "§a).");
    }

    private void spawnBatch(CommandSender sender, Location origin, int requestedCount) {
        int availableSlots = Math.max(0, maxTotalBots - loadedBots.size());
        if (availableSlots == 0) {
            sender.sendMessage("§cДосягнуто максимальний ліміт ботів на сервері (" + maxTotalBots + ").");
            return;
        }

        int actualCount = Math.min(requestedCount, Math.min(maxBatchSpawn, availableSlots));
        if (actualCount < requestedCount) {
            sender.sendMessage("§eЗапитано " + requestedCount + " ботів, але буде створено " + actualCount
                    + " (ліміт: " + maxTotalBots + ", пакет: " + maxBatchSpawn + ").");
        }

        List<Location> safeSpots = spawnService.findSafeSpawnLocations(origin, actualCount, spawnRadius);
        List<String> createdNames = new ArrayList<>();

        for (int i = 0; i < actualCount; i++) {
            String uniqueNick = spawnService.generateUniqueNickname(loadedBots::containsKey);
            String skin = spawnService.pickSkin(uniqueNick, null);
            Location spot = safeSpots.get(i);

            LoadedBotData data = storageManager.loadOrCreate(uniqueNick, skin);
            data.brain().memories().add("Масовий спавн #" + (i + 1) + " на "
                    + spot.getBlockX() + "," + spot.getBlockY() + "," + spot.getBlockZ());

            String key = data.profile().nickname().toLowerCase(Locale.ROOT);
            loadedBots.put(key, data);
            botLocations.put(key, spot);
            npcEntityManager.spawnOrRespawnNpc(data, spot);
            storageManager.saveAsync(data);
            createdNames.add(data.profile().nickname());
        }

        sender.sendMessage("§aСтворено §f" + createdNames.size() + " §aботів у світі: §7" + String.join(", ", createdNames));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamaged(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        String nick = npcEntityManager.findNicknameByEntity(victim);
        if (nick == null) return;

        LoadedBotData data = loadedBots.get(nick.toLowerCase(Locale.ROOT));
        if (data != null) {
            String attackerName = event.getDamager().getName();
            data.brain().memories().add("Отримав удар (" + String.format(Locale.US, "%.1f", event.getFinalDamage())
                    + " шкоди) від " + attackerName);
            storageManager.saveAsync(data);
        }
        npcEntityManager.playAttackAnimation(nick);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        String nick = npcEntityManager.findNicknameByEntity(event.getRightClicked());
        if (nick == null) return;

        Player player = event.getPlayer();
        LoadedBotData data = loadedBots.get(nick.toLowerCase(Locale.ROOT));
        if (data != null) {
            data.brain().memories().add("Взаємодія з гравцем " + player.getName());
            player.sendMessage("§7[" + data.profile().nickname() + "] §fПривіт, " + player.getName() + "!");
        }
    }

    private Location resolveOriginLocation(CommandSender sender) {
        if (sender instanceof Player player) {
            return player.getLocation();
        }
        if (!Bukkit.getWorlds().isEmpty()) {
            return Bukkit.getWorlds().get(0).getSpawnLocation();
        }
        return null;
    }

    private static Integer tryParsePositiveInt(String raw) {
        try {
            int val = Integer.parseInt(raw.trim());
            return val > 0 ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("spawn", "remove", "list", "info", "save", "reload");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("spawn")) {
            return List.of("5", "10", "SteveCraft", "AlexMiner");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("remove") || args[0].equalsIgnoreCase("info"))) {
            return new ArrayList<>(loadedBots.keySet());
        }
        return Collections.emptyList();
    }
}
