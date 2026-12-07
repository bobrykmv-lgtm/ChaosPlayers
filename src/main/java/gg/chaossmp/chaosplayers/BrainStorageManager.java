package gg.chaossmp.chaosplayers.storage;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class BrainStorageManager {

    public record WordKnowledge(
            boolean known,
            int occurrences,
            List<String> contexts,
            String assumedMeaning,
            int confidence
    ) {}

    public record BotProfileData(
            String nickname,
            String id,
            String skin,
            int age,
            Map<String, Integer> traits,
            String emotionCurrent,
            int emotionIntensity,
            List<String> favoriteActivities,
            List<String> interests,
            List<String> goals,
            String profession,
            Map<String, String> relationships,
            String createdAt
    ) {}

    public record BotBrainData(
            Map<String, WordKnowledge> words,
            List<String> knownItems,
            List<String> knownBlocks,
            Map<String, String> knownPlayers,
            Map<String, String> knownBots,
            List<String> worldKnowledge,
            List<String> memories,
            List<String> currentThoughts,
            List<String> longTermThoughts,
            List<String> plans,
            List<String> openQuestions,
            List<String> unfinishedGoals,
            List<String> learnedLessons,
            List<String> successfulDecisions,
            List<String> mistakes,
            List<String> behaviorChanges
    ) {}

    public record LoadedBotData(BotProfileData profile, BotBrainData brain) {}

    private final JavaPlugin plugin;
    private final File brainBotsRoot;

    public BrainStorageManager(JavaPlugin plugin) {
        this.plugin = plugin;
        File serverRoot = plugin.getServer().getWorldContainer().getAbsoluteFile();
        this.brainBotsRoot = new File(serverRoot, "BrainBots");
        if (!brainBotsRoot.exists() && !brainBotsRoot.mkdirs()) {
            plugin.getLogger().warning("Не вдалося створити кореневу папку BrainBots: " + brainBotsRoot.getAbsolutePath());
        }
    }

    public File getBrainBotsRoot() {
        return brainBotsRoot;
    }

    public File getBotFolder(String nickname) {
        String safeName = sanitizeNickname(nickname);
        return new File(brainBotsRoot, safeName);
    }

    public BotProfileData createDefaultProfile(String nickname, String skin) {
        String cleanNick = nickname.trim();
        String shortId = "bot_" + UUID.nameUUIDFromBytes(("ChaosPlayers:" + cleanNick.toLowerCase(Locale.ROOT)).getBytes())
                .toString().substring(0, 8);

        Map<String, Integer> traits = new LinkedHashMap<>();
        traits.put("bravery", 50);
        traits.put("friendliness", 60);
        traits.put("curiosity", 75);
        traits.put("aggressiveness", 30);
        traits.put("sociability", 65);

        return new BotProfileData(
                cleanNick,
                shortId,
                (skin == null || skin.isBlank()) ? "default" : skin.trim(),
                22,
                traits,
                "neutral",
                40,
                new ArrayList<>(List.of("mining", "exploring", "building")),
                new ArrayList<>(List.of("resources", "survival", "trading")),
                new ArrayList<>(List.of("Знайти залізо", "Побудувати безпечне укриття")),
                "survivor",
                new LinkedHashMap<>(),
                Instant.now().toString()
        );
    }

    public BotBrainData createDefaultBrain(String nickname) {
        return new BotBrainData(
                new LinkedHashMap<>(),
                new ArrayList<>(List.of("IRON_INGOT", "OAK_LOG", "COOKED_BEEF")),
                new ArrayList<>(List.of("GRASS_BLOCK", "STONE", "OAK_PLANKS")),
                new LinkedHashMap<>(),
                new LinkedHashMap<>(),
                new ArrayList<>(List.of("Початок автономного життя бота " + nickname)),
                new ArrayList<>(List.of("Профіль і мозок ініціалізовано")),
                new ArrayList<>(List.of("Оглядаю навколишній світ та оцінюю безпеку.")),
                new ArrayList<>(List.of("Вижити, накопичити ресурси та облаштувати базу.")),
                new ArrayList<>(List.of("Перевірити інвентар та знайти корисні матеріали.")),
                new ArrayList<>(List.of("Де поруч безпечне місце для бази?")),
                new ArrayList<>(List.of("Побудувати будинок")),
                new ArrayList<>(),
                new ArrayList<>(),
                new ArrayList<>(),
                new ArrayList<>()
        );
    }

    public LoadedBotData loadOrCreate(String nickname, String skin) {
        File folder = getBotFolder(nickname);
        if (!folder.exists() && !folder.mkdirs()) {
            plugin.getLogger().warning("Не вдалося створити папку бота: " + folder.getAbsolutePath());
        }

        File profileFile = new File(folder, "profile.yml");
        File brainFile = new File(folder, "Brain.yml");

        BotProfileData profile = loadProfileSafe(profileFile, nickname, skin);
        BotBrainData brain = loadBrainSafe(brainFile, nickname);

        LoadedBotData loaded = new LoadedBotData(profile, brain);
        if (!profileFile.exists() || !brainFile.exists()) {
            saveAsync(loaded);
        }
        return loaded;
    }

    public void saveAsync(LoadedBotData data) {
        if (data == null || data.profile() == null || data.brain() == null) {
            return;
        }
        final BotProfileData profileSnapshot = copyProfile(data.profile());
        final BotBrainData brainSnapshot = copyBrain(data.brain());

        if (!plugin.isEnabled()) {
            writeFilesSync(profileSnapshot, brainSnapshot);
            return;
        }

        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () ->
                writeFilesSync(profileSnapshot, brainSnapshot)
        );
    }

    public void saveSync(LoadedBotData data) {
        if (data == null || data.profile() == null || data.brain() == null) {
            return;
        }
        writeFilesSync(copyProfile(data.profile()), copyBrain(data.brain()));
    }

    private synchronized void writeFilesSync(BotProfileData profile, BotBrainData brain) {
        File folder = getBotFolder(profile.nickname());
        if (!folder.exists() && !folder.mkdirs()) {
            plugin.getLogger().warning("Не вдалося створити папку для збереження: " + folder.getAbsolutePath());
            return;
        }

        File profileFile = new File(folder, "profile.yml");
        File brainFile = new File(folder, "Brain.yml");

        YamlConfiguration profileYaml = serializeProfile(profile);
        YamlConfiguration brainYaml = serializeBrain(brain);

        writeYamlWithBackup(profileFile, profileYaml);
        writeYamlWithBackup(brainFile, brainYaml);
    }

    private void writeYamlWithBackup(File target, YamlConfiguration yaml) {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        File backup = new File(target.getParentFile(), target.getName() + ".bak");
        try {
            yaml.save(temp);
            if (target.exists()) {
                Files.copy(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            plugin.getLogger().severe("Помилка запису файлу " + target.getName() + ": " + ex.getMessage());
            if (temp.exists()) {
                //noinspection ResultIgnored
                temp.delete();
            }
        }
    }

    private BotProfileData loadProfileSafe(File file, String nickname, String skin) {
        BotProfileData fallback = createDefaultProfile(nickname, skin);
        if (!file.exists()) {
            return fallback;
        }
        try {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            ConfigurationSection sec = cfg.getConfigurationSection("profile");
            if (sec == null) {
                return restoreProfileBackupOrFallback(file, fallback);
            }

            Map<String, Integer> traits = new LinkedHashMap<>(fallback.traits());
            ConfigurationSection traitsSec = cfg.getConfigurationSection("personality.traits");
            if (traitsSec != null) {
                for (String key : traitsSec.getKeys(false)) {
                    traits.put(key, traitsSec.getInt(key, traits.getOrDefault(key, 50)));
                }
            }

            Map<String, String> rels = new LinkedHashMap<>();
            ConfigurationSection relSec = cfg.getConfigurationSection("relationships");
            if (relSec != null) {
                for (String key : relSec.getKeys(false)) {
                    rels.put(key, String.valueOf(relSec.get(key)));
                }
            }

            return new BotProfileData(
                    sec.getString("nickname", fallback.nickname()),
                    sec.getString("id", fallback.id()),
                    sec.getString("skin", fallback.skin()),
                    cfg.getInt("age", fallback.age()),
                    traits,
                    cfg.getString("emotions.current", fallback.emotionCurrent()),
                    cfg.getInt("emotions.intensity", fallback.emotionIntensity()),
                    new ArrayList<>(stringListOrDefault(cfg, "favorite_activities", fallback.favoriteActivities())),
                    new ArrayList<>(stringListOrDefault(cfg, "interests", fallback.interests())),
                    new ArrayList<>(stringListOrDefault(cfg, "goals", fallback.goals())),
                    cfg.getString("profession", fallback.profession()),
                    rels,
                    cfg.getString("created_at", fallback.createdAt())
            );
        } catch (Exception ex) {
            plugin.getLogger().warning("Пошкоджений profile.yml для " + nickname + ": " + ex.getMessage());
            return restoreProfileBackupOrFallback(file, fallback);
        }
    }

    private BotProfileData restoreProfileBackupOrFallback(File file, BotProfileData fallback) {
        File backup = new File(file.getParentFile(), file.getName() + ".bak");
        if (backup.exists()) {
            try {
                YamlConfiguration cfg = YamlConfiguration.loadConfiguration(backup);
                ConfigurationSection sec = cfg.getConfigurationSection("profile");
                if (sec != null) {
                    plugin.getLogger().info("Відновлено " + file.getName() + " з резервної копії .bak.");
                    Map<String, Integer> traits = new LinkedHashMap<>(fallback.traits());
                    ConfigurationSection traitsSec = cfg.getConfigurationSection("personality.traits");
                    if (traitsSec != null) {
                        for (String key : traitsSec.getKeys(false)) {
                            traits.put(key, traitsSec.getInt(key, traits.getOrDefault(key, 50)));
                        }
                    }
                    Map<String, String> rels = new LinkedHashMap<>();
                    ConfigurationSection relSec = cfg.getConfigurationSection("relationships");
                    if (relSec != null) {
                        for (String key : relSec.getKeys(false)) {
                            rels.put(key, String.valueOf(relSec.get(key)));
                        }
                    }
                    return new BotProfileData(
                            sec.getString("nickname", fallback.nickname()),
                            sec.getString("id", fallback.id()),
                            sec.getString("skin", fallback.skin()),
                            cfg.getInt("age", fallback.age()),
                            traits,
                            cfg.getString("emotions.current", fallback.emotionCurrent()),
                            cfg.getInt("emotions.intensity", fallback.emotionIntensity()),
                            new ArrayList<>(stringListOrDefault(cfg, "favorite_activities", fallback.favoriteActivities())),
                            new ArrayList<>(stringListOrDefault(cfg, "interests", fallback.interests())),
                            new ArrayList<>(stringListOrDefault(cfg, "goals", fallback.goals())),
                            cfg.getString("profession", fallback.profession()),
                            rels,
                            cfg.getString("created_at", fallback.createdAt())
                    );
                }
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }

    private BotBrainData loadBrainSafe(File file, String nickname) {
        BotBrainData fallback = createDefaultBrain(nickname);
        if (!file.exists()) {
            return fallback;
        }
        try {
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
            Map<String, WordKnowledge> words = new LinkedHashMap<>();
            ConfigurationSection wordsSec = cfg.getConfigurationSection("knowledge.words");
            if (wordsSec != null) {
                for (String word : wordsSec.getKeys(false)) {
                    ConfigurationSection wSec = wordsSec.getConfigurationSection(word);
                    if (wSec != null) {
                        words.put(word, new WordKnowledge(
                                wSec.getBoolean("known", false),
                                wSec.getInt("occurrences", 1),
                                new ArrayList<>(wSec.getStringList("contexts")),
                                wSec.getString("assumed_meaning", "Невідоме значення"),
                                wSec.getInt("confidence", 10)
                        ));
                    }
                }
            }

            Map<String, String> knownPlayers = new LinkedHashMap<>();
            ConfigurationSection playersSec = cfg.getConfigurationSection("knowledge.players");
            if (playersSec != null) {
                for (String k : playersSec.getKeys(false)) {
                    knownPlayers.put(k, String.valueOf(playersSec.get(k)));
                }
            }

            Map<String, String> knownBots = new LinkedHashMap<>();
            ConfigurationSection botsSec = cfg.getConfigurationSection("knowledge.bots");
            if (botsSec != null) {
                for (String k : botsSec.getKeys(false)) {
                    knownBots.put(k, String.valueOf(botsSec.get(k)));
                }
            }

            return new BotBrainData(
                    words,
                    new ArrayList<>(stringListOrDefault(cfg, "knowledge.items", fallback.knownItems())),
                    new ArrayList<>(stringListOrDefault(cfg, "knowledge.blocks", fallback.knownBlocks())),
                    knownPlayers,
                    knownBots,
                    new ArrayList<>(stringListOrDefault(cfg, "knowledge.world", fallback.worldKnowledge())),
                    new ArrayList<>(stringListOrDefault(cfg, "memories.events", fallback.memories())),
                    new ArrayList<>(stringListOrDefault(cfg, "thoughts.current", fallback.currentThoughts())),
                    new ArrayList<>(stringListOrDefault(cfg, "thoughts.long_term", fallback.longTermThoughts())),
                    new ArrayList<>(stringListOrDefault(cfg, "thoughts.plans", fallback.plans())),
                    new ArrayList<>(stringListOrDefault(cfg, "thoughts.questions", fallback.openQuestions())),
                    new ArrayList<>(stringListOrDefault(cfg, "thoughts.unfinished_goals", fallback.unfinishedGoals())),
                    new ArrayList<>(stringListOrDefault(cfg, "experience.learned", fallback.learnedLessons())),
                    new ArrayList<>(stringListOrDefault(cfg, "experience.successful_decisions", fallback.successfulDecisions())),
                    new ArrayList<>(stringListOrDefault(cfg, "experience.mistakes", fallback.mistakes())),
                    new ArrayList<>(stringListOrDefault(cfg, "experience.behavior_changes", fallback.behaviorChanges()))
            );
        } catch (Exception ex) {
            plugin.getLogger().warning("Пошкоджений Brain.yml для " + nickname + ": " + ex.getMessage());
            File backup = new File(file.getParentFile(), file.getName() + ".bak");
            if (backup.exists()) {
                plugin.getLogger().info("Спроба відновлення Brain.yml з резервної копії .bak.");
                return loadBrainSafe(backup, nickname);
            }
            return fallback;
        }
    }

    private YamlConfiguration serializeProfile(BotProfileData p) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("profile.nickname", p.nickname());
        yaml.set("profile.id", p.id());
        yaml.set("profile.skin", p.skin());
        yaml.set("age", p.age());
        for (Map.Entry<String, Integer> entry : p.traits().entrySet()) {
            yaml.set("personality.traits." + entry.getKey(), entry.getValue());
        }
        yaml.set("emotions.current", p.emotionCurrent());
        yaml.set("emotions.intensity", p.emotionIntensity());
        yaml.set("favorite_activities", p.favoriteActivities());
        yaml.set("interests", p.interests());
        yaml.set("goals", p.goals());
        yaml.set("profession", p.profession());
        for (Map.Entry<String, String> entry : p.relationships().entrySet()) {
            yaml.set("relationships." + entry.getKey(), entry.getValue());
        }
        yaml.set("created_at", p.createdAt());
        return yaml;
    }

    private YamlConfiguration serializeBrain(BotBrainData b) {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<String, WordKnowledge> entry : b.words().entrySet()) {
            String base = "knowledge.words." + entry.getKey();
            WordKnowledge wk = entry.getValue();
            yaml.set(base + ".known", wk.known());
            yaml.set(base + ".occurrences", wk.occurrences());
            yaml.set(base + ".contexts", wk.contexts());
            yaml.set(base + ".assumed_meaning", wk.assumedMeaning());
            yaml.set(base + ".confidence", wk.confidence());
        }
        yaml.set("knowledge.items", b.knownItems());
        yaml.set("knowledge.blocks", b.knownBlocks());
        for (Map.Entry<String, String> e : b.knownPlayers().entrySet()) {
            yaml.set("knowledge.players." + e.getKey(), e.getValue());
        }
        for (Map.Entry<String, String> e : b.knownBots().entrySet()) {
            yaml.set("knowledge.bots." + e.getKey(), e.getValue());
        }
        yaml.set("knowledge.world", b.worldKnowledge());

        yaml.set("memories.events", b.memories());

        yaml.set("thoughts.current", b.currentThoughts());
        yaml.set("thoughts.long_term", b.longTermThoughts());
        yaml.set("thoughts.plans", b.plans());
        yaml.set("thoughts.questions", b.openQuestions());
        yaml.set("thoughts.unfinished_goals", b.unfinishedGoals());

        yaml.set("experience.learned", b.learnedLessons());
        yaml.set("experience.successful_decisions", b.successfulDecisions());
        yaml.set("experience.mistakes", b.mistakes());
        yaml.set("experience.behavior_changes", b.behaviorChanges());
        return yaml;
    }

    private List<String> stringListOrDefault(YamlConfiguration cfg, String path, List<String> def) {
        if (!cfg.isList(path)) {
            return def;
        }
        return cfg.getStringList(path);
    }

    private static String sanitizeNickname(String raw) {
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        return cleaned.isBlank() ? "Bot" : cleaned;
    }

    private static BotProfileData copyProfile(BotProfileData p) {
        return new BotProfileData(
                p.nickname(),
                p.id(),
                p.skin(),
                p.age(),
                new LinkedHashMap<>(p.traits()),
                p.emotionCurrent(),
                p.emotionIntensity(),
                new ArrayList<>(p.favoriteActivities()),
                new ArrayList<>(p.interests()),
                new ArrayList<>(p.goals()),
                p.profession(),
                new LinkedHashMap<>(p.relationships()),
                p.createdAt()
        );
    }

    private static BotBrainData copyBrain(BotBrainData b) {
        Map<String, WordKnowledge> copiedWords = new LinkedHashMap<>();
        for (Map.Entry<String, WordKnowledge> e : b.words().entrySet()) {
            WordKnowledge w = e.getValue();
            copiedWords.put(e.getKey(), new WordKnowledge(
                    w.known(),
                    w.occurrences(),
                    new ArrayList<>(w.contexts()),
                    w.assumedMeaning(),
                    w.confidence()
            ));
        }
        return new BotBrainData(
                copiedWords,
                new ArrayList<>(b.knownItems()),
                new ArrayList<>(b.knownBlocks()),
                new LinkedHashMap<>(b.knownPlayers()),
                new LinkedHashMap<>(b.knownBots()),
                new ArrayList<>(b.worldKnowledge()),
                new ArrayList<>(b.memories()),
                new ArrayList<>(b.currentThoughts()),
                new ArrayList<>(b.longTermThoughts()),
                new ArrayList<>(b.plans()),
                new ArrayList<>(b.openQuestions()),
                new ArrayList<>(b.unfinishedGoals()),
                new ArrayList<>(b.learnedLessons()),
                new ArrayList<>(b.successfulDecisions()),
                new ArrayList<>(b.mistakes()),
                new ArrayList<>(b.behaviorChanges())
        );
    }
}
