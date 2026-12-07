package gg.chaossmp.chaosplayers;

import gg.chaossmp.chaosplayers.storage.BrainStorageManager;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.LoadedBotData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ChaosPlayersPlugin extends JavaPlugin {

    private BrainStorageManager storageManager;
    private final Map<String, LoadedBotData> loadedBots = new LinkedHashMap<>();
    private BukkitTask autoSaveTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.storageManager = new BrainStorageManager(this);

        if (getCommand("chaosplayers") != null) {
            getCommand("chaosplayers").setExecutor(this);
            getCommand("chaosplayers").setTabCompleter(this);
        }

        // Періодичне автоматичне збереження мозків і профілів без блокування головного потоку
        this.autoSaveTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (LoadedBotData botData : loadedBots.values()) {
                storageManager.saveAsync(botData);
            }
        }, 200L, 200L);

        getLogger().info("ChaosPlayers (Етап 1: BrainBots, profile.yml, Brain.yml) запущено.");
    }

    @Override
    public void onDisable() {
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
            autoSaveTask = null;
        }
        if (storageManager != null) {
            for (LoadedBotData botData : loadedBots.values()) {
                storageManager.saveSync(botData);
            }
        }
        loadedBots.clear();
        getLogger().info("ChaosPlayers зупинено, дані ботів збережено.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("chaosplayers")) {
            return false;
        }

        if (args.length == 0) {
            sender.sendMessage("§6[ChaosPlayers] §e/" + label + " <spawn|remove|list|info|save> <нік> [скін]");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "spawn" -> {
                if (args.length < 2) {
                    sender.sendMessage("§cВикористання: /" + label + " spawn <нік> [скін]");
                    return true;
                }
                String nick = args[1];
                String skin = args.length >= 3 ? args[2] : "default";
                if (sender instanceof Player player) {
                    Location loc = player.getLocation();
                    LoadedBotData data = storageManager.loadOrCreate(nick, skin);
                    data.brain().memories().add("Завантажено/створено біля " + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ());
                    loadedBots.put(nick.toLowerCase(Locale.ROOT), data);
                    storageManager.saveAsync(data);
                    sender.sendMessage("§aПрофіль та мозок бота §f" + data.profile().nickname() + " §aготовий у BrainBots/" + data.profile().nickname() + "/");
                } else {
                    LoadedBotData data = storageManager.loadOrCreate(nick, skin);
                    loadedBots.put(nick.toLowerCase(Locale.ROOT), data);
                    storageManager.saveAsync(data);
                    sender.sendMessage("§aПрофіль та мозок бота §f" + data.profile().nickname() + " §aзавантажено/створено.");
                }
            }
            case "remove" -> {
                if (args.length < 2) {
                    sender.sendMessage("§cВкажіть нік бота.");
                    return true;
                }
                LoadedBotData removed = loadedBots.remove(args[1].toLowerCase(Locale.ROOT));
                if (removed != null) {
                    storageManager.saveSync(removed);
                    sender.sendMessage("§eБота прибрано зі списку активних і збережено у BrainBots.");
                } else {
                    sender.sendMessage("§cБота не знайдено серед завантажених.");
                }
            }
            case "list" -> {
                if (loadedBots.isEmpty()) {
                    sender.sendMessage("§7Завантажених ботів немає.");
                    return true;
                }
                List<String> names = new ArrayList<>();
                for (LoadedBotData d : loadedBots.values()) {
                    names.add(d.profile().nickname() + " (" + d.profile().emotions().current() + ")");
                }
                sender.sendMessage("§6Боти (" + names.size() + "): §f" + String.join(", ", names));
            }
            case "info" -> {
                if (args.length < 2) {
                    sender.sendMessage("§cВкажіть нік бота.");
                    return true;
                }
                LoadedBotData d = loadedBots.get(args[1].toLowerCase(Locale.ROOT));
                if (d == null) {
                    sender.sendMessage("§cБота не знайдено.");
                    return true;
                }
                sender.sendMessage("§6=== " + d.profile().nickname() + " (" + d.profile().id() + ") ===");
                sender.sendMessage("§7Скін: §f" + d.profile().skin() + " §7| Професія: §f" + d.profile().profession());
                sender.sendMessage("§7Емоція: §e" + d.profile().emotions().current() + " (" + d.profile().emotions().intensity() + ")");
                sender.sendMessage("§7Спогадів у Brain: §f" + d.brain().memories().size() + " §7| Слів: §f" + d.brain().words().size());
            }
            case "save" -> {
                for (LoadedBotData d : loadedBots.values()) {
                    storageManager.saveSync(d);
                }
                sender.sendMessage("§aУсі активні мозки та профілі збережено в BrainBots/.");
            }
            default -> sender.sendMessage("§cНевідома підкоманда.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("spawn", "remove", "list", "info", "save");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("remove") || args[0].equalsIgnoreCase("info"))) {
            return new ArrayList<>(loadedBots.keySet());
        }
        return Collections.emptyList();
    }
}
