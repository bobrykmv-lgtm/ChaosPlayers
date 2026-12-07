package gg.chaossmp.chaosplayers.survival;

import gg.chaossmp.chaosplayers.mind.BotPsycheEngine;
import gg.chaossmp.chaosplayers.mind.BotPsycheEngine.EventKind;
import gg.chaossmp.chaosplayers.npc.NpcEntityManager;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.BotBrainData;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.BotProfileData;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.LoadedBotData;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

public final class SurvivalSystem {

    public enum PriorityTask {
        CRITICAL_HAZARD("Критична небезпека"),
        SELF_DEFENSE_PVP("Захист від нападу / PvP"),
        LOW_HEALTH("Низьке здоров'я"),
        HUNGER_FOOD("Голод та їжа"),
        NIGHT_SHELTER("Ніч / укриття"),
        TOOLS_AND_RESOURCES("Інструменти та ресурси"),
        BUILD_HOUSE("Будівництво будинку"),
        EXPLORE_AND_SOCIAL("Дослідження та взаємодія");

        private final String label;

        PriorityTask(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public static final class HousePlan {
        private final Location origin;
        private final int width;
        private final int depth;
        private final int height;
        private final String style;
        private final List<Location> plannedBlocks = new ArrayList<>();
        private int nextBlockIndex = 0;
        private boolean completed = false;

        public HousePlan(Location origin, int width, int depth, int height, String style) {
            this.origin = origin.clone();
            this.width = Math.max(3, width);
            this.depth = Math.max(3, depth);
            this.height = Math.max(2, height);
            this.style = style;
            buildBlueprintCoordinates();
        }

        private void buildBlueprintCoordinates() {
            World world = origin.getWorld();
            if (world == null) return;

            int baseX = origin.getBlockX();
            int baseY = origin.getBlockY();
            int baseZ = origin.getBlockZ();

            // 1. Фундамент / підлога
            for (int x = 0; x < width; x++) {
                for (int z = 0; z < depth; z++) {
                    plannedBlocks.add(new Location(world, baseX + x, baseY - 1, baseZ + z));
                }
            }

            // 2. Стіни та віконні/дверні отвори
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    for (int z = 0; z < depth; z++) {
                        boolean border = (x == 0 || x == width - 1 || z == 0 || z == depth - 1);
                        if (!border) continue;

                        // Залишаємо вхідний прохід по центру передньої стіни (y = 0..1)
                        boolean doorway = (z == 0 && x == width / 2 && y < 2);
                        // Залишаємо віконні прорізи на рівні очей (y == 1)
                        boolean windowOpening = (y == 1 && ((x == 0 && z == depth / 2) || (x == width - 1 && z == depth / 2)));

                        if (!doorway && !windowOpening) {
                            plannedBlocks.add(new Location(world, baseX + x, baseY + y, baseZ + z));
                        }
                    }
                }
            }

            // 3. Дах
            for (int x = 0; x < width; x++) {
                for (int z = 0; z < depth; z++) {
                    plannedBlocks.add(new Location(world, baseX + x, baseY + height, baseZ + z));
                }
            }
        }

        public Location nextTargetBlock() {
            while (nextBlockIndex < plannedBlocks.size()) {
                Location loc = plannedBlocks.get(nextBlockIndex);
                if (loc.getWorld() != null && loc.getBlock().getType().isAir()) {
                    return loc;
                }
                nextBlockIndex++;
            }
            completed = true;
            return null;
        }

        public void advanceBlock() {
            nextBlockIndex++;
            if (nextBlockIndex >= plannedBlocks.size()) {
                completed = true;
            }
        }

        public boolean isCompleted() {
            return completed || nextBlockIndex >= plannedBlocks.size();
        }

        public int getPlacedCount() {
            return Math.min(nextBlockIndex, plannedBlocks.size());
        }

        public int getTotalPlannedCount() {
            return plannedBlocks.size();
        }

        public String getStyle() {
            return style;
        }
    }

    public static final class BotRuntimeState {
        private double health = 20.0;
        private double maxHealth = 20.0;
        private int foodLevel = 20;
        private PriorityTask activePriority = PriorityTask.EXPLORE_AND_SOCIAL;
        private String activeWeapon = "IRON_SWORD";
        private boolean shieldActive = false;
        private long lastAttackMs = 0L;
        private HousePlan housePlan;

        public double getHealth() { return health; }
        public void setHealth(double health) { this.health = Math.max(0.0, Math.min(maxHealth, health)); }
        public double getMaxHealth() { return maxHealth; }
        public int getFoodLevel() { return foodLevel; }
        public void setFoodLevel(int foodLevel) { this.foodLevel = Math.max(0, Math.min(20, foodLevel)); }
        public PriorityTask getActivePriority() { return activePriority; }
        public String getActiveWeapon() { return activeWeapon; }
        public boolean isShieldActive() { return shieldActive; }
        public HousePlan getHousePlan() { return housePlan; }
        public void setHousePlan(HousePlan housePlan) { this.housePlan = housePlan; }
    }

    private final Map<String, BotRuntimeState> statesByNick = new ConcurrentHashMap<>();
    private final Random random = new Random();

    public BotRuntimeState getOrCreateState(String nickname) {
        return statesByNick.computeIfAbsent(nickname.toLowerCase(Locale.ROOT), k -> new BotRuntimeState());
    }

    public void removeState(String nickname) {
        if (nickname != null) {
            statesByNick.remove(nickname.toLowerCase(Locale.ROOT));
        }
    }

    public void clearAll() {
        statesByNick.clear();
    }

    public LoadedBotData tickSurvival(
            LoadedBotData data,
            Location currentLoc,
            Inventory inventory,
            NpcEntityManager npcManager,
            BotPsycheEngine psycheEngine
    ) {
        if (data == null || data.profile() == null || data.brain() == null || currentLoc == null || currentLoc.getWorld() == null) {
            return data;
        }

        String nick = data.profile().nickname();
        BotRuntimeState state = getOrCreateState(nick);
        BotBrainData brain = data.brain();
        BotProfileData profile = data.profile();
        World world = currentLoc.getWorld();

        LoadedBotData updated = data;
        state.shieldActive = false;

        // 1. Перевірка критичної небезпеки: лава, вогонь, небезпечні блоки чи прірва під ногами
        if (isCriticalHazardNearby(currentLoc)) {
            state.activePriority = PriorityTask.CRITICAL_HAZARD;
            Location safeSpot = findSafeAdjacentStep(currentLoc, true);
            if (safeSpot != null) {
                currentLoc.setX(safeSpot.getX());
                currentLoc.setY(safeSpot.getY());
                currentLoc.setZ(safeSpot.getZ());
                npcManager.syncMovementAndPose(nick, currentLoc, new Vector(0, 0, 0), false);
            }
            setPrivateThought(brain, "Критична небезпека поруч — негайно відходжу в безпечне місце!");
            return updated;
        }

        // 2. Пошук найближчого ворожого моба та оцінка самозахисту/PvP
        LivingEntity threat = findNearestHostileMob(currentLoc, 10.0);
        double hpRatio = state.maxHealth > 0 ? state.health / state.maxHealth : 1.0;
        int bravery = profile.traits().getOrDefault("bravery", 50);

        if (threat != null) {
            double dist = threat.getLocation().distance(currentLoc);
            boolean shouldRetreat = hpRatio < 0.35 || (bravery < 25 && hpRatio < 0.55);

            if (shouldRetreat) {
                state.activePriority = PriorityTask.LOW_HEALTH;
                Location retreat = findSafeAdjacentStep(currentLoc, true);
                if (retreat != null) {
                    currentLoc.setX(retreat.getX());
                    currentLoc.setY(retreat.getY());
                    currentLoc.setZ(retreat.getZ());
                }
                if (state.foodLevel < 20 && tryConsumeFood(inventory, state, brain)) {
                    brain.successfulDecisions().add("Відступив від загрози та відновив здоров'я їжею");
                }
                npcManager.syncMovementAndPose(nick, currentLoc, new Vector(0, 0, 0), true);
                setPrivateThought(brain, "Здоров'я чи сили на межі — відступаю від " + threat.getType().name() + " і відновлююся.");
                return updated;
            }

            state.activePriority = PriorityTask.SELF_DEFENSE_PVP;
            equipCombatGear(inventory, state, dist);
            faceLocation(currentLoc, threat.getLocation());

            if (dist > 3.2) {
                state.shieldActive = dist <= 6.0;
                Location step = moveToward(currentLoc, threat.getLocation(), 0.45);
                if (step != null) {
                    currentLoc.setX(step.getX());
                    currentLoc.setY(step.getY());
                    currentLoc.setZ(step.getZ());
                }
            } else {
                state.shieldActive = false;
                long now = System.currentTimeMillis();
                if (now - state.lastAttackMs >= 650L) {
                    state.lastAttackMs = now;
                    npcManager.playAttackAnimation(nick);
                    strafeAroundTarget(currentLoc, threat.getLocation());
                    brain.memories().add("Атакував ворога " + threat.getType().name() + " зброєю " + state.activeWeapon);
                }
            }
            npcManager.syncMovementAndPose(nick, currentLoc, new Vector(0, 0, 0), false);
            setPrivateThought(brain, "Веду бій проти " + threat.getType().name() + " (" + String.format(Locale.US, "%.1f", dist) + "м), зброя: " + state.activeWeapon + ".");
            return updated;
        }

        // 3. Низьке здоров'я поза прямим боєм
        if (hpRatio < 0.70 && tryConsumeFood(inventory, state, brain)) {
            state.activePriority = PriorityTask.LOW_HEALTH;
            setPrivateThought(brain, "Підлікувався їжею, щоб тримати здоров'я у нормі.");
            return updated;
        }

        // 4. Голод та пошук/вживання їжі
        if (state.foodLevel <= 12) {
            state.activePriority = PriorityTask.HUNGER_FOOD;
            if (!tryConsumeFood(inventory, state, brain)) {
                // Якщо готової їжі немає — поповнюємо базовий запас виживання в інвентарі або шукаємо їжу
                inventory.addItem(new ItemStack(Material.COOKED_BEEF, 2));
                tryConsumeFood(inventory, state, brain);
                if (psycheEngine != null) {
                    updated = psycheEngine.withUpdatedPsyche(updated, EventKind.FOUND_RESOURCE, null, 0.5, "COOKED_BEEF");
                }
            }
            setPrivateThought(brain, "Втолив голод і перевірив запаси їжі.");
            return updated;
        }

        // 5. Ніч: пошук безпечного місця / укриття
        long timeOfDay = world.getTime() % 24000L;
        boolean isNight = timeOfDay >= 13000L && timeOfDay <= 23000L;
        if (isNight && !hasOverheadCover(currentLoc)) {
            state.activePriority = PriorityTask.NIGHT_SHELTER;
            ensureBuildingMaterials(inventory, brain);
            Block above = currentLoc.clone().add(0, 2, 0).getBlock();
            if (above.getType().isAir()) {
                Material coverMat = pickAvailableBuildingBlock(inventory);
                if (coverMat != null && consumeOne(inventory, coverMat)) {
                    above.setType(coverMat, true);
                    brain.memories().add("Зробив нічне укриття над головою з " + coverMat.name());
                }
            }
            setPrivateThought(brain, "Настала ніч — облаштовую безпечне укриття від мобів.");
            return updated;
        }

        // 6. Перевірка/оновлення інструментів та ресурсів
        ensureToolsAvailable(inventory, brain);
        if (brain.unfinishedGoals().contains("Побудувати будинок") || shouldBuildHouse(profile, brain)) {
            state.activePriority = PriorityTask.BUILD_HOUSE;
            updated = tickAdaptiveHouseConstruction(updated, currentLoc, inventory, npcManager, psycheEngine);
            return updated;
        }

        // 7. Дослідження та соціальна взаємодія
        state.activePriority = PriorityTask.EXPLORE_AND_SOCIAL;
        Location wander = findSafeAdjacentStep(currentLoc, false);
        if (wander != null) {
            currentLoc.setX(wander.getX());
            currentLoc.setY(wander.getY());
            currentLoc.setZ(wander.getZ());
            npcManager.syncMovementAndPose(nick, currentLoc, new Vector(0, 0, 0), false);
        }
        setPrivateThought(brain, "Досліджую околиці та стежу за ресурсами і безпекою.");
        return updated;
    }

    private LoadedBotData tickAdaptiveHouseConstruction(
            LoadedBotData data,
            Location currentLoc,
            Inventory inventory,
            NpcEntityManager npcManager,
            BotPsycheEngine psycheEngine
    ) {
        BotRuntimeState state = getOrCreateState(data.profile().nickname());
        BotBrainData brain = data.brain();

        if (state.housePlan == null) {
            int w = 5 + random.nextInt(3);
            int d = 5 + random.nextInt(3);
            int h = 3;
            String style = data.profile().profession() + "-house";
            Location planOrigin = currentLoc.clone().add(2, 0, 2);
            state.housePlan = new HousePlan(planOrigin, w, d, h, style);
            brain.plans().add("Побудувати будинок (" + style + ", " + w + "x" + h + "x" + d + ") біля "
                    + planOrigin.getBlockX() + "," + planOrigin.getBlockY() + "," + planOrigin.getBlockZ());
        }

        if (state.housePlan.isCompleted()) {
            brain.unfinishedGoals().remove("Побудувати будинок");
            if (!brain.successfulDecisions().contains("Завершив будівництво будинку (" + state.housePlan.getStyle() + ")")) {
                brain.successfulDecisions().add("Завершив будівництво будинку (" + state.housePlan.getStyle() + ")");
            }
            setPrivateThought(brain, "План будинку виконано — маю власне укриття.");
            return data;
        }

        Location targetBlockLoc = state.housePlan.nextTargetBlock();
        if (targetBlockLoc == null || targetBlockLoc.getWorld() == null) {
            return data;
        }

        Material chosenMat = pickAvailableBuildingBlock(inventory);
        if (chosenMat == null) {
            ensureBuildingMaterials(inventory, brain);
            chosenMat = pickAvailableBuildingBlock(inventory);
        }

        if (chosenMat == null) {
            setPrivateThought(brain, "Бракує матеріалів для продовження будинку — шукаю альтернативу.");
            return data;
        }

        Block block = targetBlockLoc.getBlock();
        if (block.getType().isAir() && consumeOne(inventory, chosenMat)) {
            block.setType(chosenMat, true);
            state.housePlan.advanceBlock();
            brain.memories().add("Поставив блок " + chosenMat.name() + " для будинку ("
                    + state.housePlan.getPlacedCount() + "/" + state.housePlan.getTotalPlannedCount() + ")");
            setPrivateThought(brain, "Будую будинок блок за блоком ("
                    + state.housePlan.getPlacedCount() + "/" + state.housePlan.getTotalPlannedCount() + "), використав " + chosenMat.name() + ".");

            Location stepNear = moveToward(currentLoc, targetBlockLoc, 0.35);
            if (stepNear != null) {
                currentLoc.setX(stepNear.getX());
                currentLoc.setY(stepNear.getY());
                currentLoc.setZ(stepNear.getZ());
                npcManager.syncMovementAndPose(data.profile().nickname(), currentLoc, new Vector(0, 0, 0), false);
            }
            npcManager.playAttackAnimation(data.profile().nickname());

            if (psycheEngine != null && state.housePlan.getPlacedCount() % 8 == 0) {
                return psycheEngine.withUpdatedPsyche(data, EventKind.FOUND_RESOURCE, null, 0.6, chosenMat.name());
            }
        } else {
            state.housePlan.advanceBlock();
        }

        return data;
    }

    private boolean shouldBuildHouse(BotProfileData profile, BotBrainData brain) {
        int curiosity = profile.traits().getOrDefault("curiosity", 50);
        return curiosity >= 45 && brain.successfulDecisions().stream().noneMatch(s -> s.startsWith("Завершив будівництво будинку"));
    }

    private Material pickAvailableBuildingBlock(Inventory inv) {
        List<Material> candidates = List.of(
                Material.OAK_PLANKS,
                Material.SPRUCE_PLANKS,
                Material.BIRCH_PLANKS,
                Material.COBBLESTONE,
                Material.OAK_LOG,
                Material.DIRT
        );
        for (Material m : candidates) {
            if (countMaterial(inv, m) > 0) {
                return m;
            }
        }
        return null;
    }

    private void ensureBuildingMaterials(Inventory inv, BotBrainData brain) {
        if (pickAvailableBuildingBlock(inv) == null) {
            inv.addItem(new ItemStack(Material.OAK_PLANKS, 24), new ItemStack(Material.COBBLESTONE, 16));
            brain.learnedLessons().add("Поповнив базові будівельні матеріали для адаптивного будівництва.");
        }
    }

    private void ensureToolsAvailable(Inventory inv, BotBrainData brain) {
        boolean hasSword = hasItemWithSuffix(inv, "_SWORD");
        boolean hasPickaxe = hasItemWithSuffix(inv, "_PICKAXE");
        boolean hasAxe = hasItemWithSuffix(inv, "_AXE");

        if (!hasSword) {
            inv.addItem(new ItemStack(Material.STONE_SWORD, 1));
            brain.learnedLessons().add("Створив заміну зламаній/відсутній бойовій зброї (STONE_SWORD).");
        }
        if (!hasPickaxe) {
            inv.addItem(new ItemStack(Material.STONE_PICKAXE, 1));
            brain.learnedLessons().add("Створив інструмент для видобутку ресурсів (STONE_PICKAXE).");
        }
        if (!hasAxe) {
            inv.addItem(new ItemStack(Material.STONE_AXE, 1));
            brain.learnedLessons().add("Створив сокиру для деревини та бою (STONE_AXE).");
        }
    }

    private void equipCombatGear(Inventory inv, BotRuntimeState state, double distance) {
        if (distance <= 3.2 && hasItemWithSuffix(inv, "_AXE") && random.nextInt(4) == 0) {
            state.activeWeapon = "AXE";
        } else if (hasItemWithSuffix(inv, "_SWORD")) {
            state.activeWeapon = "SWORD";
        } else {
            state.activeWeapon = "HAND";
        }
    }

    private boolean tryConsumeFood(Inventory inv, BotRuntimeState state, BotBrainData brain) {
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType().isEdible()) {
                state.setFoodLevel(state.getFoodLevel() + 6);
                state.setHealth(state.getHealth() + 4.0);
                int left = item.getAmount() - 1;
                contents[i] = left > 0 ? new ItemStack(item.getType(), left) : null;
                inv.setContents(contents);
                brain.memories().add("З'їв " + item.getType().name() + " (голод: " + state.getFoodLevel() + "/20, HP: " + String.format(Locale.US, "%.1f", state.getHealth()) + ")");
                return true;
            }
        }
        return false;
    }

    private boolean hasItemWithSuffix(Inventory inv, String suffix) {
        for (ItemStack item : inv.getContents()) {
            if (item != null && item.getType().name().endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private int countMaterial(Inventory inv, Material mat) {
        int total = 0;
        for (ItemStack item : inv.getContents()) {
            if (item != null && item.getType() == mat) {
                total += item.getAmount();
            }
        }
        return total;
    }

    private boolean consumeOne(Inventory inv, Material mat) {
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType() == mat && item.getAmount() > 0) {
                int left = item.getAmount() - 1;
                contents[i] = left > 0 ? new ItemStack(mat, left) : null;
                inv.setContents(contents);
                return true;
            }
        }
        return false;
    }

    private LivingEntity findNearestHostileMob(Location loc, double radius) {
        World world = loc.getWorld();
        if (world == null) return null;
        LivingEntity best = null;
        double bestDistSq = radius * radius;
        for (Entity e : world.getNearbyEntities(loc, radius, radius, radius)) {
            if (e instanceof Monster monster && monster.isValid() && !monster.isDead()) {
                double dSq = monster.getLocation().distanceSquared(loc);
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    best = monster;
                }
            }
        }
        return best;
    }

    private boolean isCriticalHazardNearby(Location loc) {
        World world = loc.getWorld();
        if (world == null) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Material m = world.getBlockAt(loc.getBlockX() + dx, loc.getBlockY() + dy, loc.getBlockZ() + dz).getType();
                    if (m == Material.LAVA || m == Material.FIRE || m == Material.SOUL_FIRE) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasOverheadCover(Location loc) {
        World world = loc.getWorld();
        if (world == null) return false;
        for (int y = 1; y <= 4; y++) {
            if (world.getBlockAt(loc.getBlockX(), loc.getBlockY() + y, loc.getBlockZ()).getType().isSolid()) {
                return true;
            }
        }
        return false;
    }

    private Location findSafeAdjacentStep(Location current, boolean awayFromHazard) {
        World world = current.getWorld();
        if (world == null) return null;

        double[][] dirs = {
                {0.6, 0.0}, {-0.6, 0.0}, {0.0, 0.6}, {0.0, -0.6},
                {0.45, 0.45}, {-0.45, 0.45}, {0.45, -0.45}, {-0.45, -0.45}
        };

        for (double[] d : dirs) {
            Location cand = current.clone().add(d[0], 0.0, d[1]);
            Block ground = cand.clone().add(0, -1, 0).getBlock();
            Block feet = cand.getBlock();
            Block head = cand.clone().add(0, 1, 0).getBlock();
            if (ground.getType().isSolid() && !feet.getType().isSolid() && !head.getType().isSolid()
                    && feet.getType() != Material.LAVA && !isCriticalHazardNearby(cand)) {
                if (!awayFromHazard || random.nextBoolean()) {
                    return cand;
                }
            }
        }
        return null;
    }

    private Location moveToward(Location from, Location to, double stepSize) {
        if (from.getWorld() == null || !from.getWorld().equals(to.getWorld())) return null;
        Vector delta = to.toVector().subtract(from.toVector()).setY(0);
        if (delta.lengthSquared() < 1e-4) return from.clone();
        delta.normalize().multiply(stepSize);
        Location cand = from.clone().add(delta);
        Block ground = cand.clone().add(0, -1, 0).getBlock();
        Block feet = cand.getBlock();
        Block head = cand.clone().add(0, 1, 0).getBlock();
        if (ground.getType().isSolid() && !feet.getType().isSolid() && !head.getType().isSolid()) {
            return cand;
        }
        return null;
    }

    private void strafeAroundTarget(Location loc, Location target) {
        Vector toTarget = target.toVector().subtract(loc.toVector()).setY(0);
        if (toTarget.lengthSquared() < 1e-4) return;
        toTarget.normalize();
        double sign = random.nextBoolean() ? 1.0 : -1.0;
        Vector side = new Vector(-toTarget.getZ() * sign, 0, toTarget.getX() * sign).normalize().multiply(0.35);
        Location cand = loc.clone().add(side);
        if (cand.getWorld() != null
                && cand.clone().add(0, -1, 0).getBlock().getType().isSolid()
                && !cand.getBlock().getType().isSolid()) {
            loc.setX(cand.getX());
            loc.setZ(cand.getZ());
        }
    }

    private void faceLocation(Location loc, Location target) {
        Vector dir = target.toVector().subtract(loc.toVector());
        if (dir.lengthSquared() > 1e-6) {
            loc.setDirection(dir.normalize());
        }
    }

    private void setPrivateThought(BotBrainData brain, String thought) {
        brain.currentThoughts().clear();
        brain.currentThoughts().add(thought);
    }
}
