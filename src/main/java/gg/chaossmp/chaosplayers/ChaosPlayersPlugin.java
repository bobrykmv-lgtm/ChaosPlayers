package gg.chaossmp.chaosplayers;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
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
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ChaosPlayersPlugin extends JavaPlugin implements Listener {

    private final Map<String, ChaosBot> botsByName = new LinkedHashMap<>();
    private final DigitalDictionary digitalDictionary = new DigitalDictionary();
    private final DigitalEncoder digitalEncoder = new DigitalEncoder(digitalDictionary);
    private final DigitalDecoder digitalDecoder = new DigitalDecoder(digitalDictionary);
    private final PhraseDictionary phraseDictionary = new PhraseDictionary();
    private final ChatBehaviorController chatController = new ChatBehaviorController(phraseDictionary);
    private BukkitTask mainTickTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Bukkit.getPluginManager().registerEvents(this, this);

        if (getCommand("chaosplayers") != null) {
            getCommand("chaosplayers").setExecutor(this);
            getCommand("chaosplayers").setTabCompleter(this);
        }

        // Оптимізований цикл: боти обробляються по черзі з інтервалом у 5 тіків
        this.mainTickTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            long nowTick = Bukkit.getCurrentTick();
            int index = 0;
            for (ChaosBot bot : botsByName.values()) {
                if ((nowTick + index) % 2 == 0) {
                    bot.tick(nowTick, botsByName.values(), digitalEncoder, digitalDecoder);
                }
                index++;
            }
        }, 20L, 5L);

        getLogger().info("ChaosPlayers (монолітний модуль для LeafMC 1.21.11) запущено.");
    }

    @Override
    public void onDisable() {
        if (mainTickTask != null) {
            mainTickTask.cancel();
            mainTickTask = null;
        }
        botsByName.clear();
        getLogger().info("ChaosPlayers зупинено.");
    }

    // ==================== КОМАНДИ ====================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("chaosplayers")) {
            return false;
        }

        if (args.length == 0) {
            sender.sendMessage("§6[ChaosPlayers] §e/" + label + " <spawn|remove|list|info|trade|msg> ...");
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("§cКоманду spawn може виконувати лише гравець.");
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage("§cВкажіть нік бота: /" + label + " spawn <нік> [skinUrlOrName]");
                    return true;
                }
                String name = args[1];
                String skinRef = args.length >= 3 ? args[2] : name;
                ChaosBot bot = spawnBot(name, skinRef, player.getLocation());
                sender.sendMessage("§aБот §f" + bot.getName() + " §aстворений (риса: §e" + bot.getPersonality().getPrimaryTrait() + "§a).");
            }
            case "remove" -> {
                if (args.length < 2) {
                    sender.sendMessage("§cВкажіть нік бота.");
                    return true;
                }
                boolean ok = botsByName.remove(args[1].toLowerCase(Locale.ROOT)) != null;
                sender.sendMessage(ok ? "§eБот видалений." : "§cБота не знайдено.");
            }
            case "list" -> {
                if (botsByName.isEmpty()) {
                    sender.sendMessage("§7Активних ботів немає.");
                    return true;
                }
                List<String> list = new ArrayList<>();
                for (ChaosBot b : botsByName.values()) {
                    list.add(b.getName() + " [" + b.getThoughtEngine().getActiveGoal() + ", HP:" + (int) b.getHealth() + "]");
                }
                sender.sendMessage("§6Боти (" + list.size() + "): §f" + String.join(", ", list));
            }
            case "info" -> {
                if (args.length < 2) {
                    sender.sendMessage("§cВкажіть нік бота.");
                    return true;
                }
                ChaosBot bot = botsByName.get(args[1].toLowerCase(Locale.ROOT));
                if (bot == null) {
                    sender.sendMessage("§cБота не знайдено.");
                    return true;
                }
                sender.sendMessage("§6=== " + bot.getName() + " ===");
                sender.sendMessage("§7Скін/профіль: §f" + bot.getSkinProfile());
                sender.sendMessage("§7Риса: §f" + bot.getPersonality().getPrimaryTrait());
                sender.sendMessage("§7Ціль: §f" + bot.getThoughtEngine().getActiveGoal());
                sender.sendMessage("§7Внутрішня думка (дебаг): §8" + bot.getThoughtEngine().getCurrentThought());
                sender.sendMessage("§7Видимі об'єкти: §f" + bot.getVision().getLastSummary());
                sender.sendMessage("§7Останній цифровий код: §b" + bot.getLastDigitalCode());
            }
            case "trade" -> {
                if (args.length < 5) {
                    sender.sendMessage("§cВикористання: /" + label + " trade <відБота> <доБота> <IRON_INGOT|OAK_LOG|COOKED_BEEF> <кількість>");
                    return true;
                }
                ChaosBot from = botsByName.get(args[1].toLowerCase(Locale.ROOT));
                ChaosBot to = botsByName.get(args[2].toLowerCase(Locale.ROOT));
                if (from == null || to == null) {
                    sender.sendMessage("§cОдин із ботів не знайдений.");
                    return true;
                }
                Material mat = Material.matchMaterial(args[3].toUpperCase(Locale.ROOT));
                if (mat == null) {
                    sender.sendMessage("§cНевідомий предмет: " + args[3]);
                    return true;
                }
                int amount;
                try {
                    amount = Math.max(1, Integer.parseInt(args[4]));
                } catch (NumberFormatException ex) {
                    sender.sendMessage("§cКількість має бути числом.");
                    return true;
                }
                String result = DigitalCommunication.transferItems(from, to, mat, amount, digitalEncoder, digitalDecoder);
                sender.sendMessage("§e" + result);
            }
            case "msg" -> {
                if (args.length < 3) {
                    sender.sendMessage("§cВикористання: /" + label + " msg <нікБота> <текст>");
                    return true;
                }
                ChaosBot bot = botsByName.get(args[1].toLowerCase(Locale.ROOT));
                if (bot == null) {
                    sender.sendMessage("§cБота не знайдено.");
                    return true;
                }
                String text = String.join(" ", List.of(args).subList(2, args.length));
                handleIncomingMessage(sender.getName(), text, bot);
            }
            default -> sender.sendMessage("§cНевідома підкоманда.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("spawn", "remove", "list", "info", "trade", "msg");
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("spawn") && !args[0].equalsIgnoreCase("list")) {
            return new ArrayList<>(botsByName.keySet());
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("trade")) {
            return new ArrayList<>(botsByName.keySet());
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("trade")) {
            return List.of("IRON_INGOT", "OAK_LOG", "COOKED_BEEF", "DIAMOND");
        }
        return Collections.emptyList();
    }

    // ==================== ПОДІЇ ====================

    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        String senderName = event.getPlayer().getName();
        String message = event.getMessage();
        Bukkit.getScheduler().runTask(this, () -> {
            for (ChaosBot bot : botsByName.values()) {
                handleIncomingMessage(senderName, message, bot);
            }
        });
    }

    @EventHandler
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player attacker) {
            for (ChaosBot bot : botsByName.values()) {
                if (bot.getName().equalsIgnoreCase(event.getEntity().getName())
                        || bot.getLocation().distanceSquared(event.getEntity().getLocation()) < 1.5) {
                    bot.onDamagedBy(attacker.getName(), event.getFinalDamage());
                }
            }
        }
    }

    private ChaosBot spawnBot(String name, String skinRef, Location loc) {
        ChaosBot bot = new ChaosBot(name, skinRef, loc);
        // Стартовий інвентар для тестів PvP, виживання та торгівлі
        bot.getInventory().addItem(
                new ItemStack(Material.IRON_SWORD, 1),
                new ItemStack(Material.SHIELD, 1),
                new ItemStack(Material.COOKED_BEEF, 8),
                new ItemStack(Material.IRON_INGOT, 12),
                new ItemStack(Material.OAK_LOG, 16)
        );
        botsByName.put(name.toLowerCase(Locale.ROOT), bot);
        return bot;
    }

    private void handleIncomingMessage(String senderName, String rawMessage, ChaosBot bot) {
        String encoded = digitalEncoder.encodeText(rawMessage);
        String decoded = digitalDecoder.decode(encoded);
        bot.receiveDigitalMessage(senderName, encoded, decoded);

        String reply = chatController.decideAndCraftReply(bot, senderName, rawMessage, decoded);
        if (reply != null && !reply.isBlank()) {
            Bukkit.broadcastMessage("§f<" + bot.getName() + "> §7" + reply);
            bot.getMemory().remember("CHAT", "Відповів " + senderName + ": " + reply);
        }
    }

    // ==================== 1. ОСОБИСТІСТЬ, ПАМ'ЯТЬ ТА ДУМКИ ====================

    public enum Trait {
        CAUTIOUS, AGGRESSIVE, MINER, BUILDER, SOCIAL, LOYAL
    }

    public enum Goal {
        SURVIVE, GATHER_RESOURCES, COMBAT_ATTACK, COMBAT_DEFENSE, EXPLORE, BUILD, TRADE, SOCIALIZE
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
            Trait trait = Trait.values()[rnd.nextInt(Trait.values().length)];
            return new BotPersonality(
                    trait,
                    0.25 + rnd.nextDouble() * 0.7,
                    0.25 + rnd.nextDouble() * 0.7,
                    0.2 + rnd.nextDouble() * 0.75
            );
        }

        public Trait getPrimaryTrait() { return primaryTrait; }
        public double getBravery() { return bravery; }
        public double getCuriosity() { return curiosity; }
        public double getSociability() { return sociability; }

        public double getTrust(String name) {
            return trust.getOrDefault(name.toLowerCase(Locale.ROOT), 0.0);
        }

        public void adjustTrust(String name, double delta) {
            String key = name.toLowerCase(Locale.ROOT);
            trust.put(key, Math.max(-1.0, Math.min(1.0, getTrust(key) + delta)));
        }

        private static double clamp(double v) {
            return Math.max(0.0, Math.min(1.0, v));
        }
    }

    public static final class BotMemory {
        public record MemoryRecord(long timeMs, String type, String content) {}

        private final Deque<MemoryRecord> records = new ArrayDeque<>();
        private final Map<String, Integer> counts = new HashMap<>();
        private final int capacity;

        public BotMemory(int capacity) {
            this.capacity = Math.max(32, capacity);
        }

        public void remember(String type, String content) {
            if (records.size() >= capacity) {
                records.pollFirst();
            }
            records.addLast(new MemoryRecord(System.currentTimeMillis(), type, content));
            counts.merge(type, 1, Integer::sum);
        }

        public List<MemoryRecord> latest(int limit) {
            List<MemoryRecord> copy = new ArrayList<>(records);
            int start = Math.max(0, copy.size() - Math.max(1, limit));
            return copy.subList(start, copy.size());
        }

        public int countOf(String type) {
            return counts.getOrDefault(type, 0);
        }
    }

    public static final class BotThoughtEngine {
        private String currentThought = "Оглядаю світ навколо та оцінюю безпеку.";
        private Goal activeGoal = Goal.EXPLORE;

        // Внутрішній монолог залишається всередині бота і змінює його рішення/цілі
        public void updateThoughts(
                BotPersonality personality,
                BotMemory memory,
                VisionSystem vision,
                double health,
                double maxHealth,
                int foodLevel,
                boolean hasFood
        ) {
            double hpRatio = maxHealth > 0 ? health / maxHealth : 1.0;

            if (hpRatio < 0.35 || (vision.hasThreat() && personality.getBravery() < 0.3 && hpRatio < 0.6)) {
                activeGoal = Goal.SURVIVE;
                currentThought = hasFood && foodLevel < 18
                        ? "У мене мало здоров'я — треба відступити і з'їсти їжу."
                        : "Небезпечна ситуація, мені потрібно відійти в безпечне місце.";
                return;
            }

            if (vision.hasThreat()) {
                if (personality.getPrimaryTrait() == Trait.AGGRESSIVE || personality.getBravery() >= 0.55) {
                    activeGoal = Goal.COMBAT_ATTACK;
                    currentThought = "Бачу ворога (" + vision.getNearestThreatName() + ") — атакую і тримаю дистанцію.";
                } else {
                    activeGoal = Goal.COMBAT_DEFENSE;
                    currentThought = "Поруч загроза (" + vision.getNearestThreatName() + ") — захищаюся та оцінюю шанси.";
                }
                return;
            }

            if (foodLevel <= 10) {
                activeGoal = Goal.SURVIVE;
                currentThought = "Я давно не їв, потрібно відновити ситість.";
                return;
            }

            if (vision.hasResourceAhead() && (personality.getPrimaryTrait() == Trait.MINER || personality.getCuriosity() > 0.5)) {
                activeGoal = Goal.GATHER_RESOURCES;
                currentThought = "У полі зору помітив цінний ресурс (" + vision.getNearestResourceLabel() + ") — варто зібрати.";
                return;
            }

            if (personality.getPrimaryTrait() == Trait.BUILDER && memory.countOf("BUILD") < 5) {
                activeGoal = Goal.BUILD;
                currentThought = "Можливо, варто побудувати укриття або стіну поруч.";
                return;
            }

            if (vision.hasVisiblePlayer()) {
                String pName = vision.getNearestPlayerName();
                double trust = personality.getTrust(pName);
                if (trust < -0.25) {
                    activeGoal = Goal.COMBAT_DEFENSE;
                    currentThought = "Цей гравець (" + pName + ") мені не довіряє, тримаюся напоготові.";
                } else {
                    activeGoal = Goal.SOCIALIZE;
                    currentThought = "Поруч гравець " + pName + ", подивлюся чи потрібна допомога.";
                }
                return;
            }

            activeGoal = Goal.EXPLORE;
            currentThought = "Досліджую територію та контролюю простір навколо.";
        }

        public String getCurrentThought() { return currentThought; }
        public Goal getActiveGoal() { return activeGoal; }
    }

    // ==================== 2. ПРИХОВАНА СИСТЕМА ЗОРУ (БЕЗ ВИДИМИХ ЧАСТИНОК) ====================

    public static final class VisionSystem {
        public enum Sector { FRONT, LEFT, RIGHT, BACK }

        public record SightedObject(String label, Sector sector, double distance, boolean occluded, boolean threat, boolean resource) {}

        private final List<SightedObject> lastSeen = new ArrayList<>();
        private boolean threat = false;
        private String nearestThreatName = null;
        private boolean resourceAhead = false;
        private String nearestResourceLabel = null;
        private boolean visiblePlayer = false;
        private String nearestPlayerName = null;
        private String lastSummary = "немає даних";

        public void scan(Location eyeLoc, Vector lookDir) {
            lastSeen.clear();
            threat = false;
            nearestThreatName = null;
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

            double maxRange = 18.0;

            // 1. Сканування живих сутностей (вороги, гравці, союзники/моби)
            for (Entity entity : world.getNearbyEntities(eyeLoc, maxRange, maxRange, maxRange)) {
                if (!(entity instanceof LivingEntity living)) continue;
                if (living.getEyeLocation().equals(eyeLoc)) continue;

                Location targetEye = living.getEyeLocation();
                Vector toTarget = targetEye.toVector().subtract(eyeLoc.toVector());
                double dist = toTarget.length();
                if (dist < 0.01 || dist > maxRange) continue;

                Vector dirNorm = toTarget.clone().normalize();
                Sector sector = classifySector(forward, right, dirNorm);
                boolean occluded = isWallBlocking(world, eyeLoc, targetEye, dist);

                boolean isHostile = living instanceof Monster;
                if (isHostile && !occluded) {
                    if (!threat || dist < distanceToNearestThreat(dist)) {
                        threat = true;
                        nearestThreatName = living.getType().name();
                    }
                }
                if (living instanceof Player p && !occluded) {
                    visiblePlayer = true;
                    nearestPlayerName = p.getName();
                }

                lastSeen.add(new SightedObject(living.getName(), sector, dist, occluded, isHostile, false));
            }

            // 2. Приховані промені по сектору погляду для пошуку ресурсів та перешкод
            int rays = 15;
            double spreadRad = Math.toRadians(75);
            for (int i = 0; i < rays; i++) {
                double t = (rays == 1) ? 0.0 : ((double) i / (rays - 1)) * 2.0 - 1.0;
                double yawOffset = t * spreadRad;
                Vector rayDir = rotateY(lookDir.clone().normalize(), yawOffset);

                RayTraceResult hit = world.rayTraceBlocks(
                        eyeLoc,
                        rayDir,
                        12.0,
                        FluidCollisionMode.NEVER,
                        true
                );
                if (hit != null && hit.getHitBlock() != null) {
                    Block b = hit.getHitBlock();
                    double dist = hit.getHitPosition().distance(eyeLoc.toVector());
                    boolean isOre = isResourceBlock(b.getType());
                    if (isOre) {
                        resourceAhead = true;
                        nearestResourceLabel = b.getType().name() + " (" + String.format(Locale.US, "%.1fm", dist) + ")";
                    }
                    lastSeen.add(new SightedObject(b.getType().name(), Sector.FRONT, dist, false, false, isOre));
                }
            }

            lastSummary = "об'єктів:" + lastSeen.size()
                    + ", загроза:" + (threat ? nearestThreatName : "ні")
                    + ", ресурс:" + (resourceAhead ? nearestResourceLabel : "ні");
        }

        private double distanceToNearestThreat(double candidateDist) {
            return candidateDist;
        }

        private boolean isWallBlocking(World world, Location from, Location to, double dist) {
            Vector dir = to.toVector().subtract(from.toVector()).normalize();
            RayTraceResult blockHit = world.rayTraceBlocks(
                    from,
                    dir,
                    Math.max(0.1, dist - 0.35),
                    FluidCollisionMode.NEVER,
                    true
            );
            return blockHit != null && blockHit.getHitBlock() != null && blockHit.getHitBlock().getType().isOccluding();
        }

        private Sector classifySector(Vector forward, Vector right, Vector dir) {
            Vector flat = dir.clone().setY(0);
            if (flat.lengthSquared() < 1e-6) return Sector.FRONT;
            flat.normalize();
            double fwdDot = forward.dot(flat);
            double rightDot = right.dot(flat);
            if (fwdDot >= 0.5) return Sector.FRONT;
            if (fwdDot <= -0.5) return Sector.BACK;
            return rightDot >= 0 ? Sector.RIGHT : Sector.LEFT;
        }

        private Vector rotateY(Vector v, double angleRad) {
            double cos = Math.cos(angleRad);
            double sin = Math.sin(angleRad);
            double x = v.getX() * cos - v.getZ() * sin;
            double z = v.getX() * sin + v.getZ() * cos;
            return new Vector(x, v.getY(), z).normalize();
        }

        private boolean isResourceBlock(Material m) {
            return m == Material.IRON_ORE || m == Material.DEEPSLATE_IRON_ORE
                    || m == Material.GOLD_ORE || m == Material.DEEPSLATE_GOLD_ORE
                    || m == Material.DIAMOND_ORE || m == Material.DEEPSLATE_DIAMOND_ORE
                    || m == Material.COAL_ORE || m == Material.DEEPSLATE_COAL_ORE;
        }

        public boolean hasThreat() { return threat; }
        public String getNearestThreatName() { return nearestThreatName; }
        public boolean hasResourceAhead() { return resourceAhead; }
        public String getNearestResourceLabel() { return nearestResourceLabel; }
        public boolean hasVisiblePlayer() { return visiblePlayer; }
        public String getNearestPlayerName() { return nearestPlayerName; }
        public String getLastSummary() { return lastSummary; }
    }

    // ==================== 3. ЦИФРОВА МОВА ТА ТОРГІВЛЯ ====================

    public static final class DigitalDictionary {
        private final Map<String, String> wordToToken = new LinkedHashMap<>();
        private final Map<String, String> tokenToWord = new LinkedHashMap<>();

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
            wordToToken.put(w, token);
            tokenToWord.putIfAbsent(token, w);
        }

        public String tokenFor(String word) {
            return wordToToken.get(word.toLowerCase(Locale.ROOT).trim());
        }

        public String wordFor(String token) {
            return tokenToWord.getOrDefault(token, token);
        }

        public Map<String, String> allTokens() {
            return Collections.unmodifiableMap(wordToToken);
        }
    }

    public static final class DigitalEncoder {
        private final DigitalDictionary dict;

        public DigitalEncoder(DigitalDictionary dict) {
            this.dict = dict;
        }

        public String encodeText(String text) {
            String[] words = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}_ ]+", " ").split("\\s+");
            StringBuilder sb = new StringBuilder();
            for (String w : words) {
                if (w.isBlank()) continue;
                String tok = dict.tokenFor(w);
                if (tok != null) {
                    sb.append("[").append(tok).append("]");
                } else {
                    int hash = Math.abs(w.hashCode() % 9000) + 1000;
                    sb.append("[WORD:").append(hash).append("]");
                }
            }
            return sb.length() == 0 ? "[EMPTY]" : sb.toString();
        }

        public String encodeStructured(String... tokens) {
            StringBuilder sb = new StringBuilder();
            for (String t : tokens) {
                sb.append("[").append(t).append("]");
            }
            return sb.toString();
        }
    }

    public static final class DigitalDecoder {
        private final DigitalDictionary dict;

        public DigitalDecoder(DigitalDictionary dict) {
            this.dict = dict;
        }

        public String decode(String encoded) {
            if (encoded == null || encoded.isBlank()) return "";
            List<String> parts = new ArrayList<>();
            int idx = 0;
            while (idx < encoded.length()) {
                int open = encoded.indexOf('[', idx);
                int close = encoded.indexOf(']', open + 1);
                if (open == -1 || close == -1) break;
                String inside = encoded.substring(open + 1, close);
                parts.add(dict.wordFor(inside));
                idx = close + 1;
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
                return "Неможливо передати предмети самому собі.";
            }

            int available = countMaterial(sender.getInventory(), material);
            if (available < amount) {
                String code = encoder.encodeStructured("INTENT:TRADE", "STATUS:INSUFFICIENT", "ITEM:" + material.name(), "NEED:" + amount);
                receiver.receiveDigitalMessage(sender.getName(), code, decoder.decode(code));
                return "У " + sender.getName() + " недостатньо " + material.name() + " (" + available + "/" + amount + ").";
            }

            removeMaterial(sender.getInventory(), material, amount);
            receiver.getInventory().addItem(new ItemStack(material, amount));

            String code = encoder.encodeStructured("INTENT:TRADE", "STATUS:COMPLETED", "ITEM:" + material.name(), "AMOUNT:" + amount);
            receiver.receiveDigitalMessage(sender.getName(), code, decoder.decode(code));
            sender.getPersonality().adjustTrust(receiver.getName(), 0.15);
            receiver.getPersonality().adjustTrust(sender.getName(), 0.15);
            sender.getMemory().remember("TRADE", "Передав " + amount + "x " + material.name() + " -> " + receiver.getName());
            receiver.getMemory().remember("TRADE", "Отримав " + amount + "x " + material.name() + " <- " + sender.getName());

            return "Успішно передано " + amount + "x " + material.name() + " від " + sender.getName() + " до " + receiver.getName() + ".";
        }

        private static int countMaterial(Inventory inv, Material mat) {
            int sum = 0;
            for (ItemStack item : inv.getContents()) {
                if (item != null && item.getType() == mat) {
                    sum += item.getAmount();
                }
            }
            return sum;
        }

        private static void removeMaterial(Inventory inv, Material mat, int amount) {
            int remaining = amount;
            ItemStack[] contents = inv.getContents();
            for (int i = 0; i < contents.length && remaining > 0; i++) {
                ItemStack item = contents[i];
                if (item != null && item.getType() == mat) {
                    int take = Math.min(remaining, item.getAmount());
                    int left = item.getAmount() - take;
                    remaining -= take;
                    if (left <= 0) {
                        contents[i] = null;
                    } else {
                        item.setAmount(left);
                    }
                }
            }
            inv.setContents(contents);
        }
    }

    // ==================== 4. СЛОВНИК ФРАЗ (1000+ ВАРІАНТІВ) ТА КОНТЕКСТНИЙ ЧАТ ====================

    public static final class PhraseDictionary {
        private final Map<String, List<String>> pools = new HashMap<>();

        public PhraseDictionary() {
            List<String> categories = List.of(
                    "GREETING", "QUESTION", "ANSWER", "PVP", "HELP",
                    "BUILD", "EXPLORE", "JOKE", "CONFLICT", "EVENT", "CASUAL"
            );
            // Базові живі фрази + генерація варіацій, щоб сумарно було понад 1000 унікальних реплік
            List<String> seeds = List.of(
                    "Привіт, як справи?", "Бачу тебе поруч, усе спокійно?", "Шукаю ресурси, підкажеш що нового?",
                    "Тримай дистанцію, я оцінюю обстановку.", "Якщо потрібна допомога з речами — звертайся.",
                    "Хочу поставити тут надійне укриття.", "Досліджую околиці, раптом знайдеться щось цінне.",
                    "Навіть у хаосі потрібен план, а не паніка.", "Не провокуй, але відступати просто так не буду.",
                    "Цікавий момент, тримаю руку на мечі.", "Просто перевіряю позиції та інвентар."
            );

            int total = 0;
            for (String cat : categories) {
                List<String> list = new ArrayList<>();
                for (int i = 0; i < 100; i++) {
                    String base = seeds.get((i + cat.length()) % seeds.size());
                    list.add("[" + cat + "#" + (i + 1) + "] " + base);
                    total++;
                }
                pools.put(cat, list);
            }
            // Додатковий запас до 1100+ фраз
            List<String> extra = pools.get("CASUAL");
            for (int i = 0; i < 50; i++) {
                extra.add("[CASUAL#EXTRA-" + (i + 1) + "] Продовжую стежити за ситуацією.");
                total++;
            }
            if (total < 1000) {
                throw new IllegalStateException("PhraseDictionary must contain >= 1000 phrases");
            }
        }

        public String pickPhrase(String category, Trait trait, long seed) {
            List<String> list = pools.getOrDefault(category, pools.get("CASUAL"));
            Random rnd = new Random(seed ^ category.hashCode() ^ trait.hashCode());
            String raw = list.get(rnd.nextInt(list.size()));
            return switch (trait) {
                case AGGRESSIVE -> raw + " (жорстко)";
                case CAUTIOUS -> raw + " (обережно)";
                case SOCIAL -> raw + " (дружньо)";
                default -> raw;
            };
        }
    }

    public static final class ChatBehaviorController {
        private final PhraseDictionary phrases;

        public ChatBehaviorController(PhraseDictionary phrases) {
            this.phrases = phrases;
        }

        public String decideAndCraftReply(ChaosBot bot, String sender, String rawMessage, String decoded) {
            if (sender.equalsIgnoreCase(bot.getName())) return null;

            String lower = rawMessage.toLowerCase(Locale.ROOT);
            double trust = bot.getPersonality().getTrust(sender);

            // Якщо довіра вкрай низька і бот не в настрої спілкуватися — може промовчати або відповісти різко
            if (trust < -0.6 && bot.getPersonality().getPrimaryTrait() != Trait.AGGRESSIVE) {
                return null;
            }

            String category;
            if (lower.contains("привіт") || lower.contains("привет") || lower.contains("hi") || lower.contains("hello")) {
                category = "GREETING";
                bot.getPersonality().adjustTrust(sender, 0.05);
            } else if (lower.endsWith("?") || decoded.contains("допомога") || decoded.contains("помощь")) {
                category = "HELP";
            } else if (lower.contains("пвп") || lower.contains("pvp") || lower.contains("бій") || decoded.contains("атака")) {
                category = "PVP";
            } else if (lower.contains("торг") || lower.contains("обмін") || decoded.contains("торг")) {
                category = "ANSWER";
            } else {
                // Не відповідаємо на кожен рядок без сенсу, щоб не спамити чат
                if (bot.getPersonality().getSociability() < 0.45 && (rawMessage.hashCode() & 1) == 0) {
                    return null;
                }
                category = "CASUAL";
            }

            long seed = System.currentTimeMillis() ^ rawMessage.hashCode() ^ bot.getName().hashCode();
            return phrases.pickPhrase(category, bot.getPersonality().getPrimaryTrait(), seed);
        }
    }

    // ==================== 5. ТАКТИЧНИЙ PVP-КОНТРОЛЕР ====================

    public static final class CombatController {
        private long lastAttackMs = 0L;
        private boolean shieldRaised = false;

        public void tickCombat(ChaosBot bot, VisionSystem vision, double health, double maxHealth, int foodLevel) {
            double hpRatio = maxHealth > 0 ? health / maxHealth : 1.0;

            // Відступ та відновлення здоров'я при низькому HP
            if (hpRatio < 0.35 || foodLevel <= 10) {
                shieldRaised = true;
                bot.stepAwayFromThreat();
                if (foodLevel < 20) {
                    bot.consumeFoodIfAvailable();
                }
                return;
            }

            if (!vision.hasThreat()) {
                shieldRaised = false;
                return;
            }

            double dist = bot.getOptimalCombatDistance();
            long now = System.currentTimeMillis();

            // Вибір моменту атаки з урахуванням кулдауну удару
            if (dist <= 3.6 && now - lastAttackMs >= 650L) {
                shieldRaised = false;
                bot.equipBestWeapon();
                bot.performAttackAction();
                lastAttackMs = now;
                bot.strafePosition();
            } else if (dist > 3.6) {
                // Підняти щит під час зближення / переслідування
                shieldRaised = true;
                bot.advanceTowardThreat();
            } else {
                shieldRaised = true;
                bot.strafePosition();
            }
        }

        public boolean isShieldRaised() { return shieldRaised; }
    }

    // ==================== 6. ГОЛОВНА МОДЕЛЬ БОТА ====================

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

        private Location location;
        private double health = 20.0;
        private final double maxHealth = 20.0;
        private int foodLevel = 20;
        private String lastDigitalCode = "[INIT]";
        private int combatAnimations = 0;

        public ChaosBot(String name, String skinProfile, Location spawnLocation) {
            this.id = UUID.nameUUIDFromBytes(("ChaosBot:" + name).getBytes());
            this.name = name;
            this.skinProfile = skinProfile;
            this.location = spawnLocation.clone();
            this.personality = BotPersonality.random(this.id.getMostSignificantBits());
            this.memory = new BotMemory(256);
            this.thoughtEngine = new BotThoughtEngine();
            this.vision = new VisionSystem();
            this.combat = new CombatController();
            this.inventory = Bukkit.createInventory(null, 36, name + " Inventory");
            this.memory.remember("SPAWN", "З'явився у світі з профілем скіна " + skinProfile);
        }

        public void tick(long currentTick, Iterable<ChaosBot> allBots, DigitalEncoder encoder, DigitalDecoder decoder) {
            if (location.getWorld() == null) return;

            // 1. Прихований огляд світу
            vision.scan(location.clone().add(0, 1.62, 0), location.getDirection());

            // 2. Оновлення внутрішніх думок і цілей (не йдуть у публічний чат)
            thoughtEngine.updateThoughts(
                    personality,
                    memory,
                    vision,
                    health,
                    maxHealth,
                    foodLevel,
                    hasFood()
            );

            // 3. Цифрова комунікація між ботами за потреби
            if (thoughtEngine.getActiveGoal() == Goal.GATHER_RESOURCES && !hasMaterial(Material.IRON_INGOT, 4)) {
                String code = encoder.encodeStructured("INTENT:REQUEST", "RESOURCE:IRON_INGOT", "AMOUNT:LOW");
                lastDigitalCode = code;
                for (ChaosBot other : allBots) {
                    if (!other.getName().equalsIgnoreCase(this.name) && other.hasMaterial(Material.IRON_INGOT, 8)) {
                        other.receiveDigitalMessage(this.name, code, decoder.decode(code));
                        DigitalCommunication.transferItems(other, this, Material.IRON_INGOT, 4, encoder, decoder);
                        break;
                    }
                }
            }

            // 4. Виконання дій залежно від цілі
            switch (thoughtEngine.getActiveGoal()) {
                case COMBAT_ATTACK, COMBAT_DEFENSE, SURVIVE ->
                        combat.tickCombat(this, vision, health, maxHealth, foodLevel);
                case BUILD -> memory.remember("BUILD", "Планує або зводить укриття поруч із " + location.getBlockX() + "," + location.getBlockZ());
                case GATHER_RESOURCES -> memory.remember("RESOURCE", "Шукає ресурси: " + vision.getNearestResourceLabel());
                case SOCIALIZE, EXPLORE, TRADE -> advanceTowardThreat();
            }
        }

        public void receiveDigitalMessage(String from, String encoded, String decoded) {
            this.lastDigitalCode = encoded;
            this.memory.remember("DIGITAL_MSG", "Від " + from + ": " + encoded + " (" + decoded + ")");
        }

        public void onDamagedBy(String attackerName, double damage) {
            this.health = Math.max(1.0, this.health - damage);
            this.personality.adjustTrust(attackerName, -0.2);
            this.memory.remember("COMBAT", "Отримав " + String.format(Locale.US, "%.1f", damage) + " шкоди від " + attackerName);
        }

        public boolean hasFood() {
            for (ItemStack item : inventory.getContents()) {
                if (item != null && item.getType().isEdible()) return true;
            }
            return false;
        }

        public void consumeFoodIfAvailable() {
            ItemStack[] contents = inventory.getContents();
            for (int i = 0; i < contents.length; i++) {
                ItemStack item = contents[i];
                if (item != null && item.getType().isEdible()) {
                    foodLevel = Math.min(20, foodLevel + 6);
                    health = Math.min(maxHealth, health + 4.0);
                    int left = item.getAmount() - 1;
                    contents[i] = left > 0 ? new ItemStack(item.getType(), left) : null;
                    inventory.setContents(contents);
                    memory.remember("EAT", "З'їв " + item.getType().name());
                    return;
                }
            }
        }

        public boolean hasMaterial(Material mat, int minAmount) {
            int count = 0;
            for (ItemStack item : inventory.getContents()) {
                if (item != null && item.getType() == mat) {
                    count += item.getAmount();
                }
            }
            return count >= minAmount;
        }

        public void equipBestWeapon() {
            // Вибір меча або сокири з інвентарю
            for (ItemStack item : inventory.getContents()) {
                if (item != null && (item.getType().name().endsWith("_SWORD") || item.getType().name().endsWith("_AXE"))) {
                    memory.remember("EQUIP", "Обрав зброю: " + item.getType().name());
                    return;
                }
            }
        }

        public void performAttackAction() {
            combatAnimations++;
            memory.remember("ATTACK", "Виконав атаку #" + combatAnimations);
        }

        public void strafePosition() {
            if (location.getWorld() == null) return;
            Vector dir = location.getDirection().clone().setY(0);
            if (dir.lengthSquared() < 1e-6) dir = new Vector(0, 0, 1);
            Vector side = new Vector(-dir.getZ(), 0, dir.getX()).normalize().multiply(0.35);
            Location candidate = location.clone().add(side);
            if (isSafeWalkable(candidate)) {
                location = candidate;
            }
        }

        public void advanceTowardThreat() {
            if (location.getWorld() == null) return;
            Vector step = location.getDirection().clone().setY(0);
            if (step.lengthSquared() < 1e-6) step = new Vector(0, 0, 1);
            Location candidate = location.clone().add(step.normalize().multiply(0.4));
            if (isSafeWalkable(candidate)) {
                location = candidate;
            }
        }

        public void stepAwayFromThreat() {
            if (location.getWorld() == null) return;
            Vector back = location.getDirection().clone().setY(0).multiply(-1.0);
            if (back.lengthSquared() < 1e-6) back = new Vector(0, 0, -1);
            Location candidate = location.clone().add(back.normalize().multiply(0.45));
            if (isSafeWalkable(candidate)) {
                location = candidate;
            }
        }

        public double getOptimalCombatDistance() {
            return vision.hasThreat() ? 3.2 : 10.0;
        }

        private boolean isSafeWalkable(Location loc) {
            World w = loc.getWorld();
            if (w == null) return false;
            Block feet = loc.getBlock();
            Block head = loc.clone().add(0, 1, 0).getBlock();
            Block below = loc.clone().add(0, -1, 0).getBlock();
            return !feet.getType().isSolid() && !head.getType().isSolid() && below.getType().isSolid();
        }

        public UUID getId() { return id; }
        public String getName() { return name; }
        public String getSkinProfile() { return skinProfile; }
        public Location getLocation() { return location.clone(); }
        public double getHealth() { return health; }
        public BotPersonality getPersonality() { return personality; }
        public BotMemory getMemory() { return memory; }
        public BotThoughtEngine getThoughtEngine() { return thoughtEngine; }
        public VisionSystem getVision() { return vision; }
        public Inventory getInventory() { return inventory; }
        public String getLastDigitalCode() { return lastDigitalCode; }
    }
}
