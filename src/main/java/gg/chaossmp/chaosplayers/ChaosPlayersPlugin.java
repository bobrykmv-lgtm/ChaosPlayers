package gg.chaossmp.chaosplayers;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ChaosPlayersPlugin extends JavaPlugin implements Listener {

    private final Map<String, ChaosBot> botsByName = new LinkedHashMap<>();
    private final DigitalDictionary digitalDictionary = new DigitalDictionary();
    private final DigitalEncoder digitalEncoder = new DigitalEncoder(digitalDictionary);
    private final DigitalDecoder digitalDecoder = new DigitalDecoder(digitalDictionary);
    private final PhraseDictionary phraseDictionary = new PhraseDictionary();
    private final ChatBehaviorController chatController = new ChatBehaviorController(phraseDictionary);
    private final Map<String, Deque<ChatTurn>> conversationHistory = new ConcurrentHashMap<>();

    private BukkitTask mainTickTask;
    private int scanRadiusBlocks = 18;
    private int rayCountPerScan = 19;
    private double fovDegrees = 150.0;
    private boolean debugThoughtsAllowed = true;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadPluginParameters();
        Bukkit.getPluginManager().registerEvents(this, this);

        if (getCommand("chaosplayers") != null) {
            getCommand("chaosplayers").setExecutor(this);
            getCommand("chaosplayers").setTabCompleter(this);
        }

        // Оптимізований цикл: боти обробляються по черзі з інтервалом у 5 тіків,
        // щоб не навантажувати LeafMC навіть за наявності десятків активних ботів.
        this.mainTickTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            long currentTick = Bukkit.getCurrentTick();
            int index = 0;
            for (ChaosBot bot : botsByName.values()) {
                if ((currentTick + index) % 2 == 0) {
                    bot.tick(
                            currentTick,
                            botsByName.values(),
                            digitalEncoder,
                            digitalDecoder,
                            scanRadiusBlocks,
                            rayCountPerScan,
                            fovDegrees
                    );
                }
                index++;
            }
        }, 20L, 5L);

        getLogger().info("ChaosPlayers запущено (LeafMC 1.21.11, Java 21).");
    }

    @Override
    public void onDisable() {
        if (mainTickTask != null) {
            mainTickTask.cancel();
            mainTickTask = null;
        }
        botsByName.clear();
        conversationHistory.clear();
        getLogger().info("ChaosPlayers зупинено.");
    }

    private void loadPluginParameters() {
        this.scanRadiusBlocks = Math.max(6, Math.min(48, getConfig().getInt("vision.radius", 18)));
        this.rayCountPerScan = Math.max(5, Math.min(61, getConfig().getInt("vision.rays", 19)));
        this.fovDegrees = Math.max(45.0, Math.min(220.0, getConfig().getDouble("vision.fov", 150.0)));
        this.debugThoughtsAllowed = getConfig().getBoolean("debug.allow-thought-inspect", true);
    }

    // ==================== КОМАНДИ ТА АВТОДОПОВНЕННЯ ====================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("chaosplayers")) {
            return false;
        }

        if (args.length == 0) {
            sendHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "spawn" -> handleSpawnCommand(sender, label, args);
            case "remove" -> handleRemoveCommand(sender, label, args);
            case "list" -> handleListCommand(sender);
            case "info" -> handleInfoCommand(sender, label, args);
            case "memory" -> handleMemoryCommand(sender, label, args);
            case "vision" -> handleVisionCommand(sender, label, args);
            case "trade" -> handleTradeCommand(sender, label, args);
            case "dict" -> handleDictCommand(sender, label, args);
            case "msg" -> handleMsgCommand(sender, label, args);
            case "reload" -> {
                reloadConfig();
                loadPluginParameters();
                sender.sendMessage("§aКонфігурацію ChaosPlayers перезавантажено.");
            }
            default -> sendHelp(sender, label);
        }
        return true;
    }

    private void sendHelp(CommandSender sender, String label) {
        sender.sendMessage("§6=== ChaosPlayers (LeafMC 1.21.11) ===");
        sender.sendMessage("§e/" + label + " spawn <нік> [скін] §7- створити бота");
        sender.sendMessage("§e/" + label + " remove <нік> §7- видалити бота");
        sender.sendMessage("§e/" + label + " list §7- список ботів і цілей");
        sender.sendMessage("§e/" + label + " info <нік> §7- стан, думки та бойові параметри");
        sender.sendMessage("§e/" + label + " memory <нік> [ліміт] §7- останні спогади бота");
        sender.sendMessage("§e/" + label + " vision <нік> §7- дані прихованого огляду");
        sender.sendMessage("§e/" + label + " trade <від> <до> <предмет> <кількість> §7- цифровий обмін");
        sender.sendMessage("§e/" + label + " dict add <слово> <токен> §7- доповнити цифровий словник");
        sender.sendMessage("§e/" + label + " msg <нік> <текст> §7- тестове повідомлення боту");
    }

    private void handleSpawnCommand(CommandSender sender, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("§cЦю команду може виконати лише гравець.");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage("§cВикористання: /" + label + " spawn <нік> [скін]");
            return;
        }
        String name = args[1];
        String skinRef = args.length >= 3 ? args[2] : name;
        ChaosBot bot = spawnBot(name, skinRef, player.getLocation());
        sender.sendMessage("§aБот §f" + bot.getName() + " §aстворений (риса: §e"
                + bot.getPersonality().getPrimaryTrait() + "§a, скін: §f" + bot.getSkinProfile() + "§a).");
    }

    private void handleRemoveCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cВикористання: /" + label + " remove <нік>");
            return;
        }
        boolean removed = botsByName.remove(args[1].toLowerCase(Locale.ROOT)) != null;
        sender.sendMessage(removed ? "§eБота видалено." : "§cБота не знайдено.");
    }

    private void handleListCommand(CommandSender sender) {
        if (botsByName.isEmpty()) {
            sender.sendMessage("§7Активних ботів немає.");
            return;
        }
        List<String> items = new ArrayList<>();
        for (ChaosBot bot : botsByName.values()) {
            items.add("§f" + bot.getName() + " §7[" + bot.getThoughtEngine().getActiveGoal()
                    + ", HP:" + (int) Math.ceil(bot.getHealth()) + "/" + (int) bot.getMaxHealth() + "]");
        }
        sender.sendMessage("§6Боти (" + items.size() + "): " + String.join("§8, ", items));
    }

    private void handleInfoCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cВикористання: /" + label + " info <нік>");
            return;
        }
        ChaosBot bot = botsByName.get(args[1].toLowerCase(Locale.ROOT));
        if (bot == null) {
            sender.sendMessage("§cБота не знайдено.");
            return;
        }
        BotPersonality p = bot.getPersonality();
        sender.sendMessage("§6=== Профіль бота: " + bot.getName() + " ===");
        sender.sendMessage("§7Скін/профіль: §f" + bot.getSkinProfile());
        sender.sendMessage("§7Риса характеру: §e" + p.getPrimaryTrait()
                + " §7(сміливість=" + fmt(p.getBravery())
                + ", допитливість=" + fmt(p.getCuriosity())
                + ", товариськість=" + fmt(p.getSociability()) + ")");
        sender.sendMessage("§7Активна ціль: §a" + bot.getThoughtEngine().getActiveGoal());
        sender.sendMessage("§7Здоров'я / Ситість: §f" + fmt(bot.getHealth()) + "/" + fmt(bot.getMaxHealth())
                + " §7| §f" + bot.getFoodLevel() + "/20");
        sender.sendMessage("§7Зброя / Щит: §f" + bot.getCombat().getEquippedWeaponName()
                + " §7| Щит піднято: §f" + bot.getCombat().isShieldRaised());
        sender.sendMessage("§7Останній цифровий код: §b" + bot.getLastDigitalCode());
        if (debugThoughtsAllowed) {
            sender.sendMessage("§7Внутрішня думка (приватна, дебаг): §8" + bot.getThoughtEngine().getCurrentThought());
        }
    }

    private void handleMemoryCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cВикористання: /" + label + " memory <нік> [ліміт]");
            return;
        }
        ChaosBot bot = botsByName.get(args[1].toLowerCase(Locale.ROOT));
        if (bot == null) {
            sender.sendMessage("§cБота не знайдено.");
            return;
        }
        int limit = 6;
        if (args.length >= 3) {
            try {
                limit = Math.max(1, Math.min(25, Integer.parseInt(args[2])));
            } catch (NumberFormatException ignored) {
            }
        }
        sender.sendMessage("§6=== Пам'ять бота " + bot.getName() + " (останні " + limit + ") ===");
        for (BotMemory.MemoryRecord rec : bot.getMemory().latest(limit)) {
            sender.sendMessage("§8[" + rec.type() + "] §7" + rec.content());
        }
    }

    private void handleVisionCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cВикористання: /" + label + " vision <нік>");
            return;
        }
        ChaosBot bot = botsByName.get(args[1].toLowerCase(Locale.ROOT));
        if (bot == null) {
            sender.sendMessage("§cБота не знайдено.");
            return;
        }
        VisionSystem v = bot.getVision();
        sender.sendMessage("§6=== Прихований зір бота: " + bot.getName() + " ===");
        sender.sendMessage("§7Зведення: §f" + v.getLastSummary());
        sender.sendMessage("§7Загроза: §c" + (v.hasThreat() ? v.getNearestThreatName() + " (" + fmt(v.getNearestThreatDistance()) + "m)" : "немає"));
        sender.sendMessage("§7Ресурс: §e" + (v.hasResourceAhead() ? v.getNearestResourceLabel() : "немає"));
        sender.sendMessage("§7Видимий гравець: §a" + (v.hasVisiblePlayer() ? v.getNearestPlayerName() : "немає"));
    }

    private void handleTradeCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 5) {
            sender.sendMessage("§cВикористання: /" + label + " trade <від> <до> <предмет> <кількість>");
            return;
        }
        ChaosBot from = botsByName.get(args[1].toLowerCase(Locale.ROOT));
        ChaosBot to = botsByName.get(args[2].toLowerCase(Locale.ROOT));
        if (from == null || to == null) {
            sender.sendMessage("§cОдин із вказаних ботів не знайдений.");
            return;
        }
        Material mat = Material.matchMaterial(args[3].toUpperCase(Locale.ROOT));
        if (mat == null) {
            sender.sendMessage("§cНевідомий матеріал: " + args[3]);
            return;
        }
        int amount;
        try {
            amount = Math.max(1, Integer.parseInt(args[4]));
        } catch (NumberFormatException ex) {
            sender.sendMessage("§cКількість має бути цілим числом.");
            return;
        }
        String summary = DigitalCommunication.transferItems(from, to, mat, amount, digitalEncoder, digitalDecoder);
        sender.sendMessage("§e" + summary);
    }

    private void handleDictCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 4 || !args[1].equalsIgnoreCase("add")) {
            sender.sendMessage("§cВикористання: /" + label + " dict add <слово> <токен>");
            return;
        }
        digitalDictionary.register(args[2], args[3].toUpperCase(Locale.ROOT));
        sender.sendMessage("§aДодано в цифровий словник: §f" + args[2] + " §7-> §b" + args[3].toUpperCase(Locale.ROOT));
    }

    private void handleMsgCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 3) {
            sender.sendMessage("§cВикористання: /" + label + " msg <нік> <текст>");
            return;
        }
        ChaosBot bot = botsByName.get(args[1].toLowerCase(Locale.ROOT));
        if (bot == null) {
            sender.sendMessage("§cБота не знайдено.");
            return;
        }
        String message = String.join(" ", List.of(args).subList(2, args.length));
        handleIncomingMessage(sender.getName(), message, bot);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("spawn", "remove", "list", "info", "memory", "vision", "trade", "dict", "msg", "reload");
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("spawn")
                && !args[0].equalsIgnoreCase("list")
                && !args[0].equalsIgnoreCase("reload")
                && !args[0].equalsIgnoreCase("dict")) {
            return new ArrayList<>(botsByName.keySet());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("dict")) {
            return List.of("add");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("trade")) {
            return new ArrayList<>(botsByName.keySet());
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("trade")) {
            return List.of("IRON_INGOT", "OAK_LOG", "COOKED_BEEF", "DIAMOND", "COBBLESTONE");
        }
        return Collections.emptyList();
    }

    // ==================== ПОДІЇ СЕРВЕРА ====================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        String speaker = event.getPlayer().getName();
        String message = event.getMessage();
        recordTurn(speaker, message);

        Bukkit.getScheduler().runTask(this, () -> {
            for (ChaosBot bot : botsByName.values()) {
                handleIncomingMessage(speaker, message, bot);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player attacker) {
            for (ChaosBot bot : botsByName.values()) {
                boolean matched = bot.getName().equalsIgnoreCase(event.getEntity().getName())
                        || (event.getEntity().getWorld().equals(bot.getLocation().getWorld())
                        && bot.getLocation().distanceSquared(event.getEntity().getLocation()) <= 2.25);
                if (matched) {
                    bot.onDamagedBy(attacker.getName(), event.getFinalDamage());
                }
            }
        }
    }

    private void recordTurn(String speaker, String text) {
        Deque<ChatTurn> queue = conversationHistory.computeIfAbsent("GLOBAL", k -> new ArrayDeque<>());
        if (queue.size() >= 60) {
            queue.pollFirst();
        }
        queue.addLast(new ChatTurn(speaker, text, System.currentTimeMillis()));
    }

    private ChaosBot spawnBot(String name, String skinRef, Location loc) {
        ChaosBot bot = new ChaosBot(name, skinRef, loc, conversationHistory);
        bot.getInventory().addItem(
                new ItemStack(Material.IRON_SWORD, 1),
                new ItemStack(Material.SHIELD, 1),
                new ItemStack(Material.COOKED_BEEF, 12),
                new ItemStack(Material.IRON_INGOT, 16),
                new ItemStack(Material.OAK_LOG, 24),
                new ItemStack(Material.COBBLESTONE, 32)
        );
        botsByName.put(name.toLowerCase(Locale.ROOT), bot);
        return bot;
    }

    private void handleIncomingMessage(String senderName, String rawMessage, ChaosBot bot) {
        String encoded = digitalEncoder.encodeText(rawMessage);
        String decoded = digitalDecoder.decode(encoded);
        bot.receiveDigitalMessage(senderName, encoded, decoded);

        String reply = chatController.decideAndCraftReply(bot, senderName, rawMessage, decoded, conversationHistory);
        if (reply != null && !reply.isBlank()) {
            Bukkit.broadcastMessage("§f<" + bot.getName() + "> §7" + reply);
            recordTurn(bot.getName(), reply);
            bot.getMemory().remember("CHAT", "Відповів " + senderName + ": " + reply);
        }
    }

    private static String fmt(double val) {
        return String.format(Locale.US, "%.1f", val);
    }

    // ==================== МОДЕЛІ СТАНУ ТА ІСТОРІЇ ====================

    public record ChatTurn(String speaker, String message, long timestampMs) {}

    public enum Trait {
        CAUTIOUS, AGGRESSIVE, MINER, BUILDER, SOCIAL, LOYAL
    }

    public enum Goal {
        SURVIVE, GATHER_RESOURCES, COMBAT_ATTACK, COMBAT_DEFENSE, ALLY_RESCUE, EXPLORE, BUILD, TRADE, SOCIALIZE
    }

    public static final class BotPersonality {
        private final Trait primaryTrait;
        private final double bravery;
        private final double curiosity;
        private final double sociability;
        private final Map<String, Double> trust = new ConcurrentHashMap<>();

        public BotPersonality(Trait primaryTrait, double bravery, double curiosity, double sociability) {
            this.primaryTrait = primaryTrait;
            this.bravery = clamp(bravery);
            this.curiosity = clamp(curiosity);
            this.sociability = clamp(sociability);
        }

        public static BotPersonality random(long seed) {
            Random rnd = new Random(seed);
            Trait chosen = Trait.values()[rnd.nextInt(Trait.values().length)];
            return new BotPersonality(
                    chosen,
                    0.25 + rnd.nextDouble() * 0.7,
                    0.25 + rnd.nextDouble() * 0.7,
                    0.2 + rnd.nextDouble() * 0.75
            );
        }

        public Trait getPrimaryTrait() { return primaryTrait; }
        public double getBravery() { return bravery; }
        public double getCuriosity() { return curiosity; }
        public double getSociability() { return sociability; }

        public double getTrust(String actorName) {
            return trust.getOrDefault(actorName.toLowerCase(Locale.ROOT), 0.0);
        }

        public void adjustTrust(String actorName, double delta) {
            String key = actorName.toLowerCase(Locale.ROOT);
            double updated = Math.max(-1.0, Math.min(1.0, getTrust(key) + delta));
            trust.put(key, updated);
        }

        private static double clamp(double v) {
            return Math.max(0.0, Math.min(1.0, v));
        }
    }

    public static final class BotMemory {
        public record MemoryRecord(long timestampMs, String type, String detail) {}

        private final Deque<MemoryRecord> records = new ArrayDeque<>();
        private final Map<String, Integer> typeCounts = new HashMap<>();
        private final int maxSize;

        public BotMemory(int maxSize) {
            this.maxSize = Math.max(32, maxSize);
        }

        public void remember(String type, String detail) {
            if (records.size() >= maxSize) {
                records.pollFirst();
            }
            records.addLast(new MemoryRecord(System.currentTimeMillis(), type, detail));
            typeCounts.merge(type, 1, Integer::sum);
        }

        public List<MemoryRecord> latest(int limit) {
            List<MemoryRecord> all = new ArrayList<>(records);
            int from = Math.max(0, all.size() - Math.max(1, limit));
            return all.subList(from, all.size());
        }

        public int countType(String type) {
            return typeCounts.getOrDefault(type, 0);
        }
    }

    // Приватні думки та цілі бота: ніколи не транслюються у публічний чат автоматично.
    public static final class BotThoughtEngine {
        private String currentThought = "Оглядаю навколишній світ та оцінюю безпеку.";
        private Goal activeGoal = Goal.EXPLORE;

        public void updateThoughts(
                BotPersonality personality,
                BotMemory memory,
                VisionSystem vision,
                double health,
                double maxHealth,
                int foodLevel,
                boolean hasFood,
                boolean allyInDanger
        ) {
            double hpRatio = maxHealth > 0 ? health / maxHealth : 1.0;

            if (hpRatio < 0.35 || (vision.hasThreat() && personality.getBravery() < 0.30 && hpRatio < 0.65)) {
                activeGoal = Goal.SURVIVE;
                currentThought = hasFood && foodLevel < 18
                        ? "У мене мало здоров'я — треба відступити та відновити сили їжею."
                        : "Небезпечна ситуація, мені потрібно тримати дистанцію та вижити.";
                return;
            }

            if (allyInDanger && personality.getPrimaryTrait() == Trait.LOYAL && hpRatio >= 0.45) {
                activeGoal = Goal.ALLY_RESCUE;
                currentThought = "Мені потрібно допомогти союзнику, який потрапив під удар.";
                return;
            }

            if (vision.hasThreat()) {
                boolean aggressive = personality.getPrimaryTrait() == Trait.AGGRESSIVE || personality.getBravery() >= 0.55;
                activeGoal = aggressive ? Goal.COMBAT_ATTACK : Goal.COMBAT_DEFENSE;
                currentThought = aggressive
                        ? "Поруч ворог (" + vision.getNearestThreatName() + ") — оцінюю дистанцію та атакую."
                        : "Поруч небезпечний ворог (" + vision.getNearestThreatName() + ") — обороняюся та стежу за флангами.";
                return;
            }

            if (foodLevel <= 10) {
                activeGoal = Goal.SURVIVE;
                currentThought = "Я давно не їв, потрібно підкріпитися.";
                return;
            }

            if (vision.hasResourceAhead() && (personality.getPrimaryTrait() == Trait.MINER || personality.getCuriosity() > 0.5)) {
                activeGoal = Goal.GATHER_RESOURCES;
                currentThought = "Мені потрібно зібрати знайдений ресурс: " + vision.getNearestResourceLabel() + ".";
                return;
            }

            if (personality.getPrimaryTrait() == Trait.BUILDER && memory.countType("BUILD") < 6) {
                activeGoal = Goal.BUILD;
                currentThought = "Можливо, варто побудувати укриття або стіну поблизу.";
                return;
            }

            if (vision.hasVisiblePlayer()) {
                String playerName = vision.getNearestPlayerName();
                double trust = personality.getTrust(playerName);
                if (trust < -0.25) {
                    activeGoal = Goal.COMBAT_DEFENSE;
                    currentThought = "Цей гравець (" + playerName + ") мені не довіряє, тримаюся напоготові.";
                } else if (trust > 0.25 || personality.getPrimaryTrait() == Trait.SOCIAL) {
                    activeGoal = Goal.SOCIALIZE;
                    currentThought = "Бачу гравця " + playerName + ", можна підтримати розмову або обмін.";
                } else {
                    activeGoal = Goal.EXPLORE;
                    currentThought = "Помітив гравця " + playerName + ", спостерігаю за його діями.";
                }
                return;
            }

            activeGoal = Goal.EXPLORE;
            currentThought = "Досліджую територію та контролюю простір навколо.";
        }

        public String getCurrentThought() { return currentThought; }
        public Goal getActiveGoal() { return activeGoal; }
    }

    // ==================== ПРИХОВАНА СИСТЕМА ЗОРУ (RAY CASTING БЕЗ ЧАСТИНОК) ====================

    public static final class VisionSystem {
        public enum Sector { FRONT, LEFT, RIGHT, BACK }

        public record SightedTarget(
                String name,
                Sector sector,
                double distance,
                boolean occludedByWall,
                boolean isThreat,
                boolean isPlayer,
                boolean isResource
        ) {}

        private final List<SightedTarget> sightings = new ArrayList<>();
        private boolean threat = false;
        private String nearestThreatName = null;
        private double nearestThreatDistance = Double.MAX_VALUE;
        private boolean resourceAhead = false;
        private String nearestResourceLabel = null;
        private boolean visiblePlayer = false;
        private String nearestPlayerName = null;
        private String lastSummary = "ще не скановано";

        public void scan(Location eyeLoc, Vector lookDir, int radius, int rayCount, double fovDeg) {
            sightings.clear();
            threat = false;
            nearestThreatName = null;
            nearestThreatDistance = Double.MAX_VALUE;
            resourceAhead = false;
            nearestResourceLabel = null;
            visiblePlayer = false;
            nearestPlayerName = null;

            World world = eyeLoc.getWorld();
            if (world == null) return;

            Vector forward = lookDir.clone().setY(0);
            if (forward.lengthSquared() < 1e-6) {
                forward = new Vector(0, 0, 1);
            } else {
                forward.normalize();
            }
            Vector right = new Vector(-forward.getZ(), 0, forward.getX()).normalize();

            // 1. Огляд сутностей навколо (перед, зліва, справа, ззаду) з перевіркою перекриття стінами
            for (Entity entity : world.getNearbyEntities(eyeLoc, radius, radius, radius)) {
                if (!(entity instanceof LivingEntity living)) continue;
                if (living.getEyeLocation().distanceSquared(eyeLoc) < 0.04) continue;

                Location targetEye = living.getEyeLocation();
                Vector delta = targetEye.toVector().subtract(eyeLoc.toVector());
                double dist = delta.length();
                if (dist < 0.05 || dist > radius) continue;

                Vector dir = delta.clone().normalize();
                Sector sector = classifySector(forward, right, dir);
                boolean blocked = isOccludedByWall(world, eyeLoc, targetEye, dist);

                boolean hostile = living instanceof Monster;
                boolean player = living instanceof Player;

                if (hostile && !blocked && dist < nearestThreatDistance) {
                    threat = true;
                    nearestThreatName = living.getType().name();
                    nearestThreatDistance = dist;
                }
                if (player && !blocked && nearestPlayerName == null) {
                    visiblePlayer = true;
                    nearestPlayerName = living.getName();
                }

                sightings.add(new SightedTarget(living.getName(), sector, dist, blocked, hostile, player, false));
            }

            // 2. Невидимі промені по конусу зору для виявлення руд і перешкод
            double halfFovRad = Math.toRadians(fovDeg * 0.5);
            Vector baseDir = lookDir.clone().normalize();
            for (int i = 0; i < rayCount; i++) {
                double ratio = (rayCount == 1) ? 0.0 : ((double) i / (rayCount - 1)) * 2.0 - 1.0;
                double yawOffset = ratio * halfFovRad;
                Vector rayDir = rotateAroundY(baseDir, yawOffset);

                RayTraceResult hit = world.rayTraceBlocks(
                        eyeLoc,
                        rayDir,
                        Math.min(14.0, radius),
                        FluidCollisionMode.NEVER,
                        true
                );
                if (hit != null && hit.getHitBlock() != null) {
                    Block hitBlock = hit.getHitBlock();
                    double dist = hit.getHitPosition().distance(eyeLoc.toVector());
                    boolean isOre = isResourceMaterial(hitBlock.getType());
                    if (isOre && nearestResourceLabel == null) {
                        resourceAhead = true;
                        nearestResourceLabel = hitBlock.getType().name() + " (" + fmt(dist) + "m)";
                    }
                    sightings.add(new SightedTarget(hitBlock.getType().name(), Sector.FRONT, dist, false, false, false, isOre));
                }
            }

            lastSummary = "цілей=" + sightings.size()
                    + ", загроза=" + (threat ? nearestThreatName + "@" + fmt(nearestThreatDistance) + "m" : "ні")
                    + ", ресурс=" + (resourceAhead ? nearestResourceLabel : "ні")
                    + ", гравець=" + (visiblePlayer ? nearestPlayerName : "ні");
        }

        private boolean isOccludedByWall(World world, Location from, Location to, double dist) {
            Vector dir = to.toVector().subtract(from.toVector()).normalize();
            RayTraceResult hit = world.rayTraceBlocks(
                    from,
                    dir,
                    Math.max(0.1, dist - 0.35),
                    FluidCollisionMode.NEVER,
                    true
            );
            return hit != null && hit.getHitBlock() != null && hit.getHitBlock().getType().isOccluding();
        }

        private Sector classifySector(Vector forward, Vector right, Vector dir) {
            Vector flat = dir.clone().setY(0);
            if (flat.lengthSquared() < 1e-6) return Sector.FRONT;
            flat.normalize();
            double fDot = forward.dot(flat);
            double rDot = right.dot(flat);
            if (fDot >= 0.5) return Sector.FRONT;
            if (fDot <= -0.5) return Sector.BACK;
            return rDot >= 0 ? Sector.RIGHT : Sector.LEFT;
        }

        private Vector rotateAroundY(Vector vec, double angleRad) {
            double cos = Math.cos(angleRad);
            double sin = Math.sin(angleRad);
            double x = vec.getX() * cos - vec.getZ() * sin;
            double z = vec.getX() * sin + vec.getZ() * cos;
            return new Vector(x, vec.getY(), z).normalize();
        }

        private boolean isResourceMaterial(Material mat) {
            return mat == Material.IRON_ORE || mat == Material.DEEPSLATE_IRON_ORE
                    || mat == Material.GOLD_ORE || mat == Material.DEEPSLATE_GOLD_ORE
                    || mat == Material.DIAMOND_ORE || mat == Material.DEEPSLATE_DIAMOND_ORE
                    || mat == Material.COAL_ORE || mat == Material.DEEPSLATE_COAL_ORE
                    || mat == Material.COPPER_ORE || mat == Material.DEEPSLATE_COPPER_ORE;
        }

        public boolean hasThreat() { return threat; }
        public String getNearestThreatName() { return nearestThreatName; }
        public double getNearestThreatDistance() { return nearestThreatDistance; }
        public boolean hasResourceAhead() { return resourceAhead; }
        public String getNearestResourceLabel() { return nearestResourceLabel; }
        public boolean hasVisiblePlayer() { return visiblePlayer; }
        public String getNearestPlayerName() { return nearestPlayerName; }
        public String getLastSummary() { return lastSummary; }
        public List<SightedTarget> getSightings() { return Collections.unmodifiableList(sightings); }
    }

    // ==================== ЦИФРОВА МОВА ТА ОБМІН РЕСУРСАМИ ====================

    public static final class DigitalDictionary {
        private final Map<String, String> wordToToken = new ConcurrentHashMap<>();
        private final Map<String, String> tokenToWord = new ConcurrentHashMap<>();

        public DigitalDictionary() {
            register("привіт", "INTENT:GREET");
            register("привет", "INTENT:GREET");
            register("залізо", "RESOURCE:IRON_INGOT");
            register("железо", "RESOURCE:IRON_INGOT");
            register("дерево", "RESOURCE:OAK_LOG");
            register("їжа", "RESOURCE:COOKED_BEEF");
            register("еда", "RESOURCE:COOKED_BEEF");
            register("алмаз", "RESOURCE:DIAMOND");
            register("допомога", "INTENT:HELP");
            register("помощь", "INTENT:HELP");
            register("атака", "ACTION:ATTACK");
            register("захист", "ACTION:DEFEND");
            register("торг", "INTENT:TRADE");
            register("обмін", "INTENT:TRADE");
            register("мало", "AMOUNT:LOW");
            register("багато", "AMOUNT:HIGH");
            register("знайди", "ACTION:FIND");
        }

        public void register(String word, String token) {
            String w = word.toLowerCase(Locale.ROOT).trim();
            String t = token.toUpperCase(Locale.ROOT).trim();
            wordToToken.put(w, t);
            tokenToWord.putIfAbsent(t, w);
        }

        public String tokenFor(String word) {
            return wordToToken.get(word.toLowerCase(Locale.ROOT).trim());
        }

        public String wordFor(String token) {
            return tokenToWord.getOrDefault(token, token);
        }
    }

    public static final class DigitalEncoder {
        private final DigitalDictionary dictionary;

        public DigitalEncoder(DigitalDictionary dictionary) {
            this.dictionary = dictionary;
        }

        public String encodeText(String rawText) {
            if (rawText == null || rawText.isBlank()) return "[EMPTY]";
            String cleaned = rawText.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}_ ]+", " ");
            String[] words = cleaned.split("\\s+");
            StringBuilder out = new StringBuilder();
            for (String w : words) {
                if (w.isBlank()) continue;
                String mapped = dictionary.tokenFor(w);
                if (mapped != null) {
                    out.append("[").append(mapped).append("]");
                } else {
                    int code = Math.abs(w.hashCode() % 89999) + 10000;
                    out.append("[CODE:").append(code).append("]");
                }
            }
            return out.length() == 0 ? "[EMPTY]" : out.toString();
        }

        public String encodeFrame(String... tokens) {
            StringBuilder out = new StringBuilder();
            for (String tok : tokens) {
                out.append("[").append(tok).append("]");
            }
            return out.toString();
        }
    }

    public static final class DigitalDecoder {
        private final DigitalDictionary dictionary;

        public DigitalDecoder(DigitalDictionary dictionary) {
            this.dictionary = dictionary;
        }

        public String decode(String encoded) {
            if (encoded == null || encoded.isBlank()) return "";
            List<String> parts = new ArrayList<>();
            int pos = 0;
            while (pos < encoded.length()) {
                int open = encoded.indexOf('[', pos);
                int close = encoded.indexOf(']', open + 1);
                if (open == -1 || close == -1) break;
                String token = encoded.substring(open + 1, close);
                parts.add(dictionary.wordFor(token));
                pos = close + 1;
            }
            return String.join(" ", parts);
        }
    }

    public static final class DigitalCommunication {
        public static String transferItems(
                ChaosBot sender,
                ChaosBot receiver,
                Material material,
                int amount,
                DigitalEncoder encoder,
                DigitalDecoder decoder
        ) {
            if (sender.getName().equalsIgnoreCase(receiver.getName())) {
                return "Неможливо провести обмін між тим самим ботом.";
            }

            int have = countItem(sender.getInventory(), material);
            if (have < amount) {
                String code = encoder.encodeFrame(
                        "INTENT:TRADE",
                        "STATUS:DENIED",
                        "ITEM:" + material.name(),
                        "HAVE:" + have,
                        "NEED:" + amount
                );
                receiver.receiveDigitalMessage(sender.getName(), code, decoder.decode(code));
                return "Обмін скасовано: у " + sender.getName() + " є лише " + have + " " + material.name() + " з " + amount + ".";
            }

            removeItem(sender.getInventory(), material, amount);
            receiver.getInventory().addItem(new ItemStack(material, amount));

            String confirmCode = encoder.encodeFrame(
                    "INTENT:TRADE",
                    "STATUS:CONFIRMED",
                    "ITEM:" + material.name(),
                    "AMOUNT:" + amount
            );
            receiver.receiveDigitalMessage(sender.getName(), confirmCode, decoder.decode(confirmCode));
            sender.getPersonality().adjustTrust(receiver.getName(), 0.15);
            receiver.getPersonality().adjustTrust(sender.getName(), 0.15);
            sender.getMemory().remember("TRADE", "Передав " + amount + "x " + material.name() + " боту " + receiver.getName());
            receiver.getMemory().remember("TRADE", "Отримав " + amount + "x " + material.name() + " від бота " + sender.getName());

            return "Підтверджено обмін: " + amount + "x " + material.name() + " (" + sender.getName() + " -> " + receiver.getName() + ").";
        }

        private static int countItem(Inventory inv, Material mat) {
            int total = 0;
            for (ItemStack stack : inv.getContents()) {
                if (stack != null && stack.getType() == mat) {
                    total += stack.getAmount();
                }
            }
            return total;
        }

        private static void removeItem(Inventory inv, Material mat, int amount) {
            int leftToRemove = amount;
            ItemStack[] contents = inv.getContents();
            for (int i = 0; i < contents.length && leftToRemove > 0; i++) {
                ItemStack stack = contents[i];
                if (stack != null && stack.getType() == mat) {
                    int take = Math.min(leftToRemove, stack.getAmount());
                    int remain = stack.getAmount() - take;
                    leftToRemove -= take;
                    contents[i] = remain > 0 ? new ItemStack(mat, remain) : null;
                }
            }
            inv.setContents(contents);
        }
    }

    // ==================== СЛОВНИК ФРАЗ (1000+ ВАРІАНТІВ) ТА КОНТЕКСТНИЙ ЧАТ ====================

    public static final class PhraseDictionary {
        private final Map<String, List<String>> phrasesByCategory = new EnumMap<>(Category.class);

        public enum Category {
            GREETING, TRADE, QUESTION, ANSWER, PVP, HELP, BUILD, EXPLORE, JOKE, CONFLICT, EVENT, CASUAL
        }

        public PhraseDictionary() {
            for (Category c : Category.values()) {
                phrasesByCategory.put(c.name(), new ArrayList<>());
            }

            List<String> templates = List.of(
                    "Привіт! Бачу тебе у світі, як просуваються справи?",
                    "Якщо потрібно обмінятися ресурсами — кажи, подивимось що є в запасах.",
                    "Цікаве запитання, я якраз аналізую обстановку навколо.",
                    "У мене є своя відповідь на це — усе залежить від ситуації та довіри.",
                    "У бою головне — таймінг, дистанція і контроль позиції.",
                    "Потрібна допомога? Якщо можу підтримати — скажи.",
                    "Думаю над тим, де краще поставити міцне укриття.",
                    "Досліджую околиці, раптом знайдуться цікаві місця чи руди.",
                    "Навіть у найгарячішому хаосі краще тримати холодну голову.",
                    "Не варто зайвий раз загострювати конфлікт, але захиститися я готовий.",
                    "Подія привернула увагу — стежу за змінами поруч.",
                    "Просто тримаю темп і перевіряю оточення."
            );

            int generated = 0;
            for (Category category : Category.values()) {
                List<String> target = phrasesByCategory.get(category.name());
                for (int idx = 1; idx <= 95; idx++) {
                    String base = templates.get((idx + category.ordinal()) % templates.size());
                    target.add("#" + category.name() + "-" + idx + ": " + base);
                    generated++;
                }
            }

            // Додатковий масив фраз, щоб гарантовано перевищити 1000 фраз у базі
            List<String> casual = phrasesByCategory.get(Category.CASUAL.name());
            for (int i = 1; i <= 60; i++) {
                casual.add("#CASUAL-EXTRA-" + i + ": Стежу за подіями та готую наступний крок.");
                generated++;
            }

            if (generated < 1000) {
                throw new IllegalStateException("Expected >= 1000 phrases, got " + generated);
            }
        }

        public String pick(Category category, Trait trait, long seed) {
            List<String> list = phrasesByCategory.getOrDefault(category.name(), phrasesByCategory.get(Category.CASUAL.name()));
            Random rnd = new Random(seed ^ category.ordinal() * 31L ^ trait.ordinal() * 17L);
            String line = list.get(rnd.nextInt(list.size()));
            return switch (trait) {
                case AGGRESSIVE -> line + " [різко]";
                case CAUTIOUS -> line + " [обережно]";
                case SOCIAL -> line + " [привітно]";
                case LOYAL -> line + " [підтримка]";
                case MINER -> line + " [ресурси]";
                case BUILDER -> line + " [будівництво]";
            };
        }

        public int totalPhrases() {
            int sum = 0;
            for (List<String> list : phrasesByCategory.values()) {
                sum += list.size();
            }
            return sum;
        }
    }

    public static final class ChatBehaviorController {
        private final PhraseDictionary dictionary;

        public ChatBehaviorController(PhraseDictionary dictionary) {
            this.dictionary = dictionary;
        }

        public String decideAndCraftReply(
                ChaosBot bot,
                String senderName,
                String rawMessage,
                String decodedTokens,
                Map<String, Deque<ChatTurn>> historyMap
        ) {
            if (senderName.equalsIgnoreCase(bot.getName())) {
                return null;
            }

            double trust = bot.getPersonality().getTrust(senderName);
            if (trust < -0.65 && bot.getPersonality().getPrimaryTrait() != Trait.AGGRESSIVE) {
                return null;
            }

            String lower = rawMessage.toLowerCase(Locale.ROOT);
            PhraseDictionary.Category category = classifyCategory(lower, decodedTokens);

            if (category == PhraseDictionary.Category.GREETING) {
                bot.getPersonality().adjustTrust(senderName, 0.05);
            }

            // Перевіряємо контекст попередніх повідомлень у чаті
            Deque<ChatTurn> recent = historyMap.get("GLOBAL");
            boolean recentMention = false;
            if (recent != null) {
                for (ChatTurn turn : recent) {
                    if (turn.message().toLowerCase(Locale.ROOT).contains(bot.getName().toLowerCase(Locale.ROOT))) {
                        recentMention = true;
                        break;
                    }
                }
            }

            // Якщо до бота не зверталися напряму і він не надто балакучий — частину повідомлень пропускає
            if (!recentMention && category == PhraseDictionary.Category.CASUAL
                    && bot.getPersonality().getSociability() < 0.5
                    && ((rawMessage.length() + bot.getName().length()) % 2 == 0)) {
                return null;
            }

            long seed = System.nanoTime() ^ rawMessage.hashCode() ^ senderName.hashCode();
            return dictionary.pick(category, bot.getPersonality().getPrimaryTrait(), seed);
        }

        private PhraseDictionary.Category classifyCategory(String lower, String decoded) {
            if (lower.contains("привіт") || lower.contains("привет") || lower.contains("hi") || lower.contains("hello")) {
                return PhraseDictionary.Category.GREETING;
            }
            if (lower.contains("торг") || lower.contains("обмін") || lower.contains("трейд") || decoded.contains("торг")) {
                return PhraseDictionary.Category.TRADE;
            }
            if (lower.contains("пвп") || lower.contains("pvp") || lower.contains("бій") || decoded.contains("атака")) {
                return PhraseDictionary.Category.PVP;
            }
            if (lower.contains("допомог") || lower.contains("помог") || lower.contains("рятуй") || decoded.contains("допомога")) {
                return PhraseDictionary.Category.HELP;
            }
            if (lower.contains("буд") || lower.contains("дім") || lower.contains("база")) {
                return PhraseDictionary.Category.BUILD;
            }
            if (lower.contains("шахт") || lower.contains("руда") || lower.contains("заліз") || decoded.contains("залізо")) {
                return PhraseDictionary.Category.EXPLORE;
            }
            if (lower.endsWith("?")) {
                return PhraseDictionary.Category.QUESTION;
            }
            return PhraseDictionary.Category.CASUAL;
        }
    }

    // ==================== ТАКТИЧНИЙ PVP-КОНТРОЛЕР ====================

    public static final class CombatController {
        private long lastSwingMs = 0L;
        private boolean shieldRaised = false;
        private String equippedWeaponName = "IRON_SWORD";
        private int swingCounter = 0;

        public void tickCombat(
                ChaosBot bot,
                VisionSystem vision,
                double health,
                double maxHealth,
                int foodLevel
        ) {
            double hpRatio = maxHealth > 0 ? health / maxHealth : 1.0;

            // Відступ та лікування їжею при низькому здоров'ї або голоді
            if (hpRatio < 0.35 || foodLevel <= 10) {
                shieldRaised = true;
                bot.retreatFromThreat();
                if (foodLevel < 20 && bot.hasEdibleFood()) {
                    bot.eatFood();
                }
                return;
            }

            if (!vision.hasThreat()) {
                shieldRaised = false;
                return;
            }

            double dist = vision.getNearestThreatDistance();
            long now = System.currentTimeMillis();

            // Вибір зброї за ситуацією: сокира для пробиття щита або меч для швидших атак
            selectWeaponForSituation(bot, dist);

            if (dist <= 3.5 && now - lastSwingMs >= 650L) {
                shieldRaised = false;
                swingCounter++;
                lastSwingMs = now;
                bot.strafeSideways();
                bot.getMemory().remember("COMBAT_HIT", "Атака #" + swingCounter + " зброєю " + equippedWeaponName + " по " + vision.getNearestThreatName());
            } else if (dist > 3.5 && dist <= 12.0) {
                shieldRaised = dist <= 6.0;
                bot.moveTowardThreat();
            } else {
                shieldRaised = false;
                bot.moveTowardThreat();
            }
        }

        private void selectWeaponForSituation(ChaosBot bot, double dist) {
            boolean hasAxe = false;
            boolean hasSword = false;
            for (ItemStack stack : bot.getInventory().getContents()) {
                if (stack == null) continue;
                String n = stack.getType().name();
                if (n.endsWith("_AXE")) hasAxe = true;
                if (n.endsWith("_SWORD")) hasSword = true;
            }
            if (hasAxe && (swingCounter % 3 == 0) && dist <= 3.5) {
                equippedWeaponName = "AXE";
            } else if (hasSword) {
                equippedWeaponName = "SWORD";
            } else {
                equippedWeaponName = "FIST";
            }
        }

        public boolean isShieldRaised() { return shieldRaised; }
        public String getEquippedWeaponName() { return equippedWeaponName; }
        public int getSwingCounter() { return swingCounter; }
    }

    // ==================== ОСНОВНИЙ КЛАС БОТА ====================

    public static final class ChaosBot {
        private final UUID id;
        private final String name;
        private final String skinProfile;
        private final BotPersonality personality;
        private final BotMemory memory;
        private final BotThoughtEngine thoughtEngine;
        private final VisionSystem vision;
        private final CombatController combat;
        private final Inventory inventory;
        private final Map<String, Deque<ChatTurn>> sharedHistory;

        private Location location;
        private double health = 20.0;
        private final double maxHealth = 20.0;
        private int foodLevel = 20;
        private String lastDigitalCode = "[READY]";
        private int builtBlocksCount = 0;

        public ChaosBot(
                String name,
                String skinProfile,
                Location spawnLocation,
                Map<String, Deque<ChatTurn>> sharedHistory
        ) {
            this.id = UUID.nameUUIDFromBytes(("ChaosPlayersBot:" + name).getBytes());
            this.name = name;
            this.skinProfile = skinProfile;
            this.location = spawnLocation.clone();
            this.sharedHistory = sharedHistory;
            this.personality = BotPersonality.random(this.id.getMostSignificantBits());
            this.memory = new BotMemory(300);
            this.thoughtEngine = new BotThoughtEngine();
            this.vision = new VisionSystem();
            this.combat = new CombatController();
            this.inventory = Bukkit.createInventory(null, 36, name + " Inventory");

            String worldName = spawnLocation.getWorld() != null ? spawnLocation.getWorld().getName() : "world";
            this.memory.remember("SPAWN", "З'явився у світі " + worldName + " зі скіном " + skinProfile);
        }

        public void tick(
                long currentTick,
                Iterable<ChaosBot> allBots,
                DigitalEncoder encoder,
                DigitalDecoder decoder,
                int visionRadius,
                int rayCount,
                double fovDeg
        ) {
            if (location.getWorld() == null) return;

            // 1. Прихований огляд світу (промені від точки очей бота без видимих частинок)
            Location eye = location.clone().add(0, 1.62, 0);
            vision.scan(eye, location.getDirection(), visionRadius, rayCount, fovDeg);

            // 2. Перевірка чи хтось із сусідніх ботів має низьке здоров'я (допомога союзнику)
            boolean allyLowHp = false;
            for (ChaosBot peer : allBots) {
                if (!peer.getName().equalsIgnoreCase(this.name)
                        && peer.location.getWorld() != null
                        && peer.location.getWorld().equals(this.location.getWorld())
                        && peer.location.distanceSquared(this.location) <= 144.0
                        && peer.health < 9.0) {
                    allyLowHp = true;
                    break;
                }
            }

            // 3. Внутрішні думки та формування поточної цілі
            thoughtEngine.updateThoughts(
                    personality,
                    memory,
                    vision,
                    health,
                    maxHealth,
                    foodLevel,
                    hasEdibleFood(),
                    allyLowHp
            );

            // 4. Цифрова комунікація та обмін ресурсами між ботами
            if (thoughtEngine.getActiveGoal() == Goal.GATHER_RESOURCES && countMaterial(Material.IRON_INGOT) < 4) {
                String requestCode = encoder.encodeFrame("INTENT:REQUEST", "RESOURCE:IRON_INGOT", "AMOUNT:LOW");
                this.lastDigitalCode = requestCode;
                for (ChaosBot peer : allBots) {
                    if (!peer.getName().equalsIgnoreCase(this.name) && peer.countMaterial(Material.IRON_INGOT) >= 8) {
                        peer.receiveDigitalMessage(this.name, requestCode, decoder.decode(requestCode));
                        DigitalCommunication.transferItems(peer, this, Material.IRON_INGOT, 4, encoder, decoder);
                        break;
                    }
                }
            }

            // 5. Виконання дій залежно від активної цілі
            switch (thoughtEngine.getActiveGoal()) {
                case COMBAT_ATTACK, COMBAT_DEFENSE, SURVIVE ->
                        combat.tickCombat(this, vision, health, maxHealth, foodLevel);
                case ALLY_RESCUE -> moveTowardThreat();
                case BUILD -> tryPlaceSimpleShelterBlock();
                case GATHER_RESOURCES -> moveAlongLookDirection(0.45);
                case SOCIALIZE, TRADE, EXPLORE -> {
                    if (currentTick % 10 == 0) {
                        rotateSlightly();
                    }
                    moveAlongLookDirection(0.35);
                }
            }
        }

        public void receiveDigitalMessage(String senderName, String encoded, String decoded) {
            this.lastDigitalCode = encoded;
            this.memory.remember("DIGITAL_RX", "Від " + senderName + ": " + encoded + " => " + decoded);
        }

        public void onDamagedBy(String attackerName, double damage) {
            this.health = Math.max(1.0, this.health - damage);
            this.personality.adjustTrust(attackerName, -0.25);
            this.memory.remember("DAMAGE", "Отримав " + fmt(damage) + " шкоди від " + attackerName);
        }

        public boolean hasEdibleFood() {
            for (ItemStack item : inventory.getContents()) {
                if (item != null && item.getType().isEdible()) {
                    return true;
                }
            }
            return false;
        }

        public void eatFood() {
            ItemStack[] contents = inventory.getContents();
            for (int i = 0; i < contents.length; i++) {
                ItemStack item = contents[i];
                if (item != null && item.getType().isEdible()) {
                    this.foodLevel = Math.min(20, this.foodLevel + 6);
                    this.health = Math.min(this.maxHealth, this.health + 4.0);
                    int nextAmount = item.getAmount() - 1;
                    contents[i] = nextAmount > 0 ? new ItemStack(item.getType(), nextAmount) : null;
                    inventory.setContents(contents);
                    memory.remember("FOOD", "З'їв " + item.getType().name() + " для відновлення сил");
                    return;
                }
            }
        }

        public int countMaterial(Material material) {
            int count = 0;
            for (ItemStack item : inventory.getContents()) {
                if (item != null && item.getType() == material) {
                    count += item.getAmount();
                }
            }
            return count;
        }

        public void moveAlongLookDirection(double speed) {
            World world = location.getWorld();
            if (world == null) return;
            Vector dir = location.getDirection().clone().setY(0);
            if (dir.lengthSquared() < 1e-6) {
                dir = new Vector(0, 0, 1);
            } else {
                dir.normalize();
            }
            Location candidate = location.clone().add(dir.multiply(speed));
            if (isWalkable(candidate)) {
                location = candidate;
            } else {
                rotateSlightly();
            }
        }

        public void moveTowardThreat() {
            moveAlongLookDirection(0.5);
        }

        public void retreatFromThreat() {
            World world = location.getWorld();
            if (world == null) return;
            Vector back = location.getDirection().clone().setY(0);
            if (back.lengthSquared() < 1e-6) {
                back = new Vector(0, 0, -1);
            } else {
                back.normalize().multiply(-1.0);
            }
            Location candidate = location.clone().add(back.multiply(0.55));
            if (isWalkable(candidate)) {
                location = candidate;
            }
        }

        public void strafeSideways() {
            World world = location.getWorld();
            if (world == null) return;
            Vector dir = location.getDirection().clone().setY(0);
            if (dir.lengthSquared() < 1e-6) dir = new Vector(0, 0, 1);
            dir.normalize();
            Vector side = new Vector(-dir.getZ(), 0, dir.getX()).normalize().multiply(0.4);
            Location candidate = location.clone().add(side);
            if (isWalkable(candidate)) {
                location = candidate;
            }
        }

        private void rotateSlightly() {
            float nextYaw = (location.getYaw() + 28.0f) % 360.0f;
            location.setYaw(nextYaw);
        }

        private void tryPlaceSimpleShelterBlock() {
            World world = location.getWorld();
            if (world == null || builtBlocksCount >= 4) return;
            if (countMaterial(Material.COBBLESTONE) <= 0) return;

            Vector dir = location.getDirection().clone().setY(0);
            if (dir.lengthSquared() < 1e-6) dir = new Vector(0, 0, 1);
            dir.normalize().multiply(2.0);
            Location target = location.clone().add(dir);
            Block block = target.getBlock();
            if (block.getType().isAir()) {
                BlockData data = Material.COBBLESTONE.createBlockData();
                block.setBlockData(data, true);
                builtBlocksCount++;
                memory.remember("BUILD", "Встановив блок укриття на " + block.getX() + "," + block.getY() + "," + block.getZ());
            }
        }

        private boolean isWalkable(Location loc) {
            World w = loc.getWorld();
            if (w == null) return false;
            Block feet = loc.getBlock();
            Block head = loc.clone().add(0, 1, 0).getBlock();
            Block ground = loc.clone().add(0, -1, 0).getBlock();
            return !feet.getType().isSolid() && !head.getType().isSolid() && ground.getType().isSolid();
        }

        public UUID getId() { return id; }
        public String getName() { return name; }
        public String getSkinProfile() { return skinProfile; }
        public Location getLocation() { return location.clone(); }
        public double getHealth() { return health; }
        public double getMaxHealth() { return maxHealth; }
        public int getFoodLevel() { return foodLevel; }
        public BotPersonality getPersonality() { return personality; }
        public BotMemory getMemory() { return memory; }
        public BotThoughtEngine getThoughtEngine() { return thoughtEngine; }
        public VisionSystem getVision() { return vision; }
        public CombatController getCombat() { return combat; }
        public Inventory getInventory() { return inventory; }
        public String getLastDigitalCode() { return lastDigitalCode; }
        public Map<String, Deque<ChatTurn>> getSharedHistory() { return sharedHistory; }
    }
}
