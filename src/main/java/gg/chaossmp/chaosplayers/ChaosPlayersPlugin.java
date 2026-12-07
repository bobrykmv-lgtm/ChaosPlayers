package gg.chaossmp.chaosplayers;

import gg.chaossmp.chaosplayers.language.WordLearningAndDigitalService;
import gg.chaossmp.chaosplayers.language.WordLearningAndDigitalService.TradeOutcome;
import gg.chaossmp.chaosplayers.mind.BotPsycheEngine;
import gg.chaossmp.chaosplayers.mind.BotPsycheEngine.EventKind;
import gg.chaossmp.chaosplayers.npc.NpcEntityManager;
import gg.chaossmp.chaosplayers.spawn.BotSpawnService;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.LoadedBotData;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.WordKnowledge;
import gg.chaossmp.chaosplayers.survival.SurvivalSystem;
import gg.chaossmp.chaosplayers.survival.SurvivalSystem.BotRuntimeState;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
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
    private BotPsycheEngine psycheEngine;
    private WordLearningAndDigitalService languageService;
    private SurvivalSystem survivalSystem;

    private final Map<String, LoadedBotData> loadedBots = new LinkedHashMap<>();
    private final Map<String, Location> botLocations = new LinkedHashMap<>();
    private final Map<String, Inventory> botInventories = new LinkedHashMap<>();

    private BukkitTask autoSaveTask;
    private BukkitTask bodySyncTask;
    private BukkitTask psycheTickTask;
    private BukkitTask survivalTickTask;

    private int maxTotalBots = 50;
    private int maxBatchSpawn = 25;
    private int spawnRadius = 6;
    private boolean debugThoughtsAllowed = true;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadPluginConfig();

        this.storageManager = new BrainStorageManager(this);
        this.spawnService = new BotSpawnService();
        this.npcEntityManager = new NpcEntityManager(this);
        this.psycheEngine = new BotPsycheEngine();
        this.languageService = new WordLearningAndDigitalService();
        this.survivalSystem = new SurvivalSystem();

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

        this.psycheTickTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Map.Entry<String, LoadedBotData> entry : loadedBots.entrySet()) {
                String key = entry.getKey();
                LoadedBotData currentData = entry.getValue();
                Location loc = botLocations.get(key);
                boolean nearPlayer = hasNearbyPlayer(loc, 16.0);
                if (!nearPlayer) {
                    LoadedBotData updated = psycheEngine.withUpdatedPsyche(
                            currentData,
                            EventKind.LONELY_TICK,
                            null,
                            0.5,
                            null
                    );
                    entry.setValue(updated);
                }
            }
        }, 100L, 100L);

        this.survivalTickTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Map.Entry<String, LoadedBotData> entry : loadedBots.entrySet()) {
                String key = entry.getKey();
                LoadedBotData currentData = entry.getValue();
                Location loc = botLocations.get(key);
                if (loc == null || loc.getWorld() == null) continue;
                Inventory inv = ensureBotInventory(currentData.profile().nickname());
                LoadedBotData updated = survivalSystem.tickSurvival(
                        currentData,
                        loc,
                        inv,
                        npcEntityManager,
                        psycheEngine
                );
                entry.setValue(updated);
            }
        }, 40L, 15L);

        getLogger().info("ChaosPlayers (Етап 6: пріоритети, виживання, захист/PvP та будівництво) запущено.");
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
        if (psycheTickTask != null) {
            psycheTickTask.cancel();
            psycheTickTask = null;
        }
        if (survivalTickTask != null) {
            survivalTickTask.cancel();
            survivalTickTask = null;
        }
        if (npcEntityManager != null) {
            npcEntityManager.despawnAll();
        }
        if (survivalSystem != null) {
            survivalSystem.clearAll();
        }
        if (storageManager != null) {
            for (LoadedBotData botData : loadedBots.values()) {
                storageManager.saveSync(botData);
            }
        }
        loadedBots.clear();
        botLocations.clear();
        botInventories.clear();
        getLogger().info("ChaosPlayers зупинено, NPC очищено, дані збережено.");
    }

    private void loadPluginConfig() {
        this.maxTotalBots = Math.max(1, Math.min(500, getConfig().getInt("spawn.max-bots", 50)));
        this.maxBatchSpawn = Math.max(1, Math.min(200, getConfig().getInt("spawn.max-batch-size", 25)));
        this.spawnRadius = Math.max(2, Math.min(32, getConfig().getInt("spawn.radius", 6)));
        this.debugThoughtsAllowed = getConfig().getBoolean("debug.allow-thought-inspect", true);
    }

    private boolean hasNearbyPlayer(Location loc, double radius) {
        if (loc == null || loc.getWorld() == null) return false;
        double rSq = radius * radius;
        for (Player p : loc.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(loc) <= rSq) {
                return true;
            }
        }
        return false;
    }

    private Inventory ensureBotInventory(String nickname) {
        String key = nickname.toLowerCase(Locale.ROOT);
        return botInventories.computeIfAbsent(key, k -> {
            Inventory inv = Bukkit.createInventory(null, 36, nickname + " Inventory");
            inv.addItem(
                    new ItemStack(Material.IRON_SWORD, 1),
                    new ItemStack(Material.STONE_PICKAXE, 1),
                    new ItemStack(Material.STONE_AXE, 1),
                    new ItemStack(Material.IRON_INGOT, 12),
                    new ItemStack(Material.OAK_PLANKS, 24),
                    new ItemStack(Material.COBBLESTONE, 24),
                    new ItemStack(Material.COOKED_BEEF, 10)
            );
            return inv;
        });
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("chaosplayers")) {
            return false;
        }

        if (args.length == 0) {
            sender.sendMessage("§6[ChaosPlayers] §e/" + label + " <spawn|remove|list|info|status|msg|trade|dict|word|save|reload>");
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
                botInventories.remove(key);
                survivalSystem.removeState(args[1]);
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
                    BotRuntimeState st = survivalSystem.getOrCreateState(d.profile().nickname());
                    String coords = loc != null ? " @" + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ() : "";
                    names.add(d.profile().nickname() + " [" + st.getActivePriority().label() + ", " + d.profile().emotionCurrent() + coords + "]");
                }
                sender.sendMessage("§6Боти (" + names.size() + "/" + maxTotalBots + "): §f" + String.join(", ", names));
            }
            case "info", "status" -> {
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
                BotRuntimeState st = survivalSystem.getOrCreateState(d.profile().nickname());
                sender.sendMessage("§6=== " + d.profile().nickname() + " (" + d.profile().id() + ") ===");
                sender.sendMessage("§7Пріоритет: §a" + st.getActivePriority().label() + " §7| Зброя: §f" + st.getActiveWeapon() + " §7| Щит: §f" + st.isShieldActive());
                sender.sendMessage("§7HP / Голод: §f" + String.format(Locale.US, "%.1f", st.getHealth()) + "/" + String.format(Locale.US, "%.1f", st.getMaxHealth()) + " §7| §f" + st.getFoodLevel() + "/20");
                sender.sendMessage("§7Емоція: §e" + d.profile().emotionCurrent() + " (" + d.profile().emotionIntensity() + "%) §7| Риси: §f" + d.profile().traits());
                if (st.getHousePlan() != null) {
                    sender.sendMessage("§7Будинок (" + st.getHousePlan().getStyle() + "): §f" + st.getHousePlan().getPlacedCount() + "/" + st.getHousePlan().getTotalPlannedCount());
                }
                if (loc != null && loc.getWorld() != null) {
                    sender.sendMessage("§7Позиція: §f" + loc.getWorld().getName() + " " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
                }
                if (box != null) {
                    sender.sendMessage("§7Хітбокс: §f" + String.format(Locale.US, "%.2fx%.2f", box.getWidthX(), box.getHeight()));
                }
                sender.sendMessage("§7Спогадів у Brain: §f" + d.brain().memories().size() + " §7| Слів: §f" + d.brain().words().size());
                if (debugThoughtsAllowed && !d.brain().currentThoughts().isEmpty()) {
                    sender.sendMessage("§7Приватна думка (дебаг): §8" + d.brain().currentThoughts().get(0));
                }
            }
            case "msg" -> {
                if (args.length < 3) {
                    sender.sendMessage("§cВикористання: /" + label + " msg <нікБота> <текст>");
                    return true;
                }
                String key = args[1].toLowerCase(Locale.ROOT);
                LoadedBotData d = loadedBots.get(key);
                if (d == null) {
                    sender.sendMessage("§cБота не знайдено.");
                    return true;
                }
                String message = String.join(" ", List.of(args).subList(2, args.length));
                LoadedBotData updated = processObservedMessage(sender.getName(), message, d);
                loadedBots.put(key, updated);
                storageManager.saveAsync(updated);
                sender.sendMessage("§aПовідомлення оброблено ботом §f" + updated.profile().nickname()
                        + "§a. Код: §b" + languageService.encodeText(message));
            }
            case "trade" -> {
                if (args.length < 5) {
                    sender.sendMessage("§cВикористання: /" + label + " trade <відБота> <доБота> <IRON_INGOT|OAK_LOG|COOKED_BEEF|DIAMOND> <кількість>");
                    return true;
                }
                String fromKey = args[1].toLowerCase(Locale.ROOT);
                String toKey = args[2].toLowerCase(Locale.ROOT);
                LoadedBotData fromData = loadedBots.get(fromKey);
                LoadedBotData toData = loadedBots.get(toKey);
                if (fromData == null || toData == null) {
                    sender.sendMessage("§cОдин із вказаних ботів не знайдений.");
                    return true;
                }
                Material mat = Material.matchMaterial(args[3].toUpperCase(Locale.ROOT));
                if (mat == null) {
                    sender.sendMessage("§cНевідомий матеріал: " + args[3]);
                    return true;
                }
                int amount;
                try {
                    amount = Math.max(1, Integer.parseInt(args[4]));
                } catch (NumberFormatException ex) {
                    sender.sendMessage("§cКількість має бути цілим числом.");
                    return true;
                }
                ensureBotInventory(fromData.profile().nickname());
                ensureBotInventory(toData.profile().nickname());

                TradeOutcome outcome = languageService.executeDigitalTrade(
                        fromData,
                        botInventories,
                        toData,
                        mat,
                        amount,
                        psycheEngine
                );
                loadedBots.put(fromKey, outcome.updatedSender());
                loadedBots.put(toKey, outcome.updatedReceiver());
                storageManager.saveAsync(outcome.updatedSender());
                storageManager.saveAsync(outcome.updatedReceiver());
                sender.sendMessage((outcome.success() ? "§a" : "§e") + outcome.message());
            }
            case "dict" -> {
                if (args.length < 4 || !args[1].equalsIgnoreCase("add")) {
                    sender.sendMessage("§cВикористання: /" + label + " dict add <слово> <ТОКЕН>");
                    return true;
                }
                languageService.registerToken(args[2], args[3]);
                sender.sendMessage("§aДодано до цифрового словника: §f" + args[2] + " §7-> §b" + args[3].toUpperCase(Locale.ROOT));
            }
            case "word" -> {
                if (args.length < 3) {
                    sender.sendMessage("§cВикористання: /" + label + " word <нікБота> <слово>");
                    return true;
                }
                LoadedBotData d = loadedBots.get(args[1].toLowerCase(Locale.ROOT));
                if (d == null) {
                    sender.sendMessage("§cБота не знайдено.");
                    return true;
                }
                String w = args[2].toLowerCase(Locale.ROOT).trim();
                WordKnowledge wk = d.brain().words().get(w);
                if (wk == null) {
                    sender.sendMessage("§7Бот §f" + d.profile().nickname() + " §7ще не зустрічав слово '§f" + w + "§7' у словнику Brain.");
                    return true;
                }
                sender.sendMessage("§6=== Слово '" + w + "' у мозку " + d.profile().nickname() + " ===");
                sender.sendMessage("§7Засвоєно (known): §f" + wk.known() + " §7| Згадок: §f" + wk.occurrences() + " §7| Впевненість: §e" + wk.confidence() + "%");
                sender.sendMessage("§7Гіпотеза/значення: §f" + wk.assumedMeaning());
                sender.sendMessage("§7Контексти: §7" + String.join(" | ", wk.contexts()));
            }
            case "save" -> {
                for (LoadedBotData d : loadedBots.values()) {
                    storageManager.saveSync(d);
                }
                sender.sendMessage("§aУсі активні мозки та профілі збережено в BrainBots/.");
            }
            case "reload" -> {
                reloadConfig();
                loadPluginConfig();
                sender.sendMessage("§aКонфігурацію перезавантажено (ліміт: " + maxTotalBots + ", пакет: " + maxBatchSpawn + ").");
            }
            default -> sender.sendMessage("§cНевідома підкоманда.");
        }
        return true;
    }

    private LoadedBotData processObservedMessage(String speakerName, String rawMessage, LoadedBotData botData) {
        LoadedBotData updated = languageService.observeMessageAndLearnWords(
                botData,
                speakerName,
                rawMessage,
                psycheEngine
        );
        String encoded = languageService.encodeText(rawMessage);
        String decoded = languageService.decode(encoded);
        updated.brain().memories().add("Цифрове представлення від " + speakerName + ": " + encoded + " => " + decoded);
        return updated;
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
        data = psycheEngine.withUpdatedPsyche(
                data,
                EventKind.EXPLORED_AREA,
                null,
                1.0,
                spawnSpot.getWorld().getName() + " (" + spawnSpot.getBlockX() + "," + spawnSpot.getBlockY() + "," + spawnSpot.getBlockZ() + ")"
        );

        String key = data.profile().nickname().toLowerCase(Locale.ROOT);
        loadedBots.put(key, data);
        botLocations.put(key, spawnSpot);
        ensureBotInventory(data.profile().nickname());
        survivalSystem.getOrCreateState(data.profile().nickname());
        npcEntityManager.spawnOrRespawnNpc(data, spawnSpot);
        storageManager.saveAsync(data);

        sender.sendMessage("§aБот §f" + data.profile().nickname()
                + " §aз'явився у світі (скін: §e" + data.profile().skin()
                + "§a, емоція: §e" + data.profile().emotionCurrent()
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
            data = psycheEngine.withUpdatedPsyche(
                    data,
                    EventKind.EXPLORED_AREA,
                    null,
                    1.0,
                    spot.getWorld().getName() + " (" + spot.getBlockX() + "," + spot.getBlockY() + "," + spot.getBlockZ() + ")"
            );

            String key = data.profile().nickname().toLowerCase(Locale.ROOT);
            loadedBots.put(key, data);
            botLocations.put(key, spot);
            ensureBotInventory(data.profile().nickname());
            survivalSystem.getOrCreateState(data.profile().nickname());
            npcEntityManager.spawnOrRespawnNpc(data, spot);
            storageManager.saveAsync(data);
            createdNames.add(data.profile().nickname());
        }

        sender.sendMessage("§aСтворено §f" + createdNames.size() + " §aботів у світі: §7" + String.join(", ", createdNames));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        String speaker = event.getPlayer().getName();
        String message = event.getMessage();
        Bukkit.getScheduler().runTask(this, () -> {
            for (Map.Entry<String, LoadedBotData> entry : loadedBots.entrySet()) {
                LoadedBotData updated = processObservedMessage(speaker, message, entry.getValue());
                entry.setValue(updated);
                storageManager.saveAsync(updated);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamaged(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        String nick = npcEntityManager.findNicknameByEntity(victim);
        if (nick == null) return;

        String key = nick.toLowerCase(Locale.ROOT);
        LoadedBotData data = loadedBots.get(key);
        double dmg = event.getFinalDamage();
        BotRuntimeState state = survivalSystem.getOrCreateState(nick);
        state.setHealth(state.getHealth() - dmg);

        if (data != null) {
            String attackerName = event.getDamager().getName();
            EventKind evKind = state.getHealth() <= 1.0 ? EventKind.DEFEATED : EventKind.ATTACKED;
            LoadedBotData updated = psycheEngine.withUpdatedPsyche(
                    data,
                    evKind,
                    attackerName,
                    Math.max(1.0, dmg / 2.0),
                    "удар " + String.format(Locale.US, "%.1f", dmg)
            );
            loadedBots.put(key, updated);
            storageManager.saveAsync(updated);
        }
        npcEntityManager.playAttackAnimation(nick);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        String nick = npcEntityManager.findNicknameByEntity(event.getRightClicked());
        if (nick == null) return;

        Player player = event.getPlayer();
        String key = nick.toLowerCase(Locale.ROOT);
        LoadedBotData data = loadedBots.get(key);
        if (data != null) {
            LoadedBotData updated = psycheEngine.withUpdatedPsyche(
                    data,
                    EventKind.SOCIAL_CHAT,
                    player.getName(),
                    0.8,
                    "контакт біля NPC"
            );
            loadedBots.put(key, updated);
            storageManager.saveAsync(updated);
            player.sendMessage("§7[" + updated.profile().nickname() + "] §fПривіт, " + player.getName() + "!");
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
            return List.of("spawn", "remove", "list", "info", "status", "msg", "trade", "dict", "word", "save", "reload");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("spawn")) {
            return List.of("5", "10", "SteveCraft", "AlexMiner");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("remove")
                || args[0].equalsIgnoreCase("info")
                || args[0].equalsIgnoreCase("status")
                || args[0].equalsIgnoreCase("msg")
                || args[0].equalsIgnoreCase("word"))) {
            return new ArrayList<>(loadedBots.keySet());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("dict")) {
            return List.of("add");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("trade")) {
            return new ArrayList<>(loadedBots.keySet());
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("trade")) {
            return new ArrayList<>(loadedBots.keySet());
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("trade")) {
            return List.of("IRON_INGOT", "OAK_LOG", "COOKED_BEEF", "DIAMOND");
        }
        return Collections.emptyList();
    }
}
