package gg.chaossmp.chaosplayers.spawn;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

public final class BotSpawnService {

    private static final List<String> NAME_PREFIXES = List.of(
            "Steve", "Alex", "Night", "Max", "Shadow", "Iron", "Stone",
            "Oak", "Frost", "Ash", "Wolf", "Scout", "Craft", "Nova"
    );

    private static final List<String> NAME_SUFFIXES = List.of(
            "Craft", "Miner", "Fox", "Build", "Player", "Walker", "Hunter",
            "Shard", "Spark", "Drift", "Vale", "Core", "Edge", "Rook"
    );

    private static final List<String> SKIN_PRESETS = List.of(
            "steve",
            "alex",
            "sunny",
            "kai",
            "ari",
            "zuri",
            "makena",
            "noor",
            "efe",
            "default"
    );

    private final Random random = new Random();

    public String generateUniqueNickname(Predicate<String> isTaken) {
        for (int attempt = 0; attempt < 200; attempt++) {
            String prefix = NAME_PREFIXES.get(random.nextInt(NAME_PREFIXES.size()));
            String suffix = NAME_SUFFIXES.get(random.nextInt(NAME_SUFFIXES.size()));
            String candidate = prefix.equalsIgnoreCase(suffix) ? prefix + (10 + random.nextInt(89)) : prefix + suffix;
            if (attempt >= 60) {
                candidate = candidate + (1 + random.nextInt(999));
            }
            if (!isTaken.test(candidate.toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
        String fallbackBase = "Player_" + Math.abs(random.nextInt(90000) + 10000);
        while (isTaken.test(fallbackBase.toLowerCase(Locale.ROOT))) {
            fallbackBase = "Player_" + Math.abs(random.nextInt(900000) + 100000);
        }
        return fallbackBase;
    }

    public String pickSkin(String nickname, String explicitSkin) {
        if (explicitSkin != null && !explicitSkin.isBlank() && !explicitSkin.equalsIgnoreCase("default")) {
            return explicitSkin.trim();
        }
        int idx = Math.abs(nickname.toLowerCase(Locale.ROOT).hashCode()) % SKIN_PRESETS.size();
        return SKIN_PRESETS.get(idx);
    }

    public List<Location> findSafeSpawnLocations(Location origin, int count, int radius) {
        List<Location> results = new ArrayList<>();
        if (origin == null || origin.getWorld() == null || count <= 0) {
            return results;
        }

        World world = origin.getWorld();
        Set<String> usedCoords = new HashSet<>();
        int safeRadius = Math.max(2, radius);
        int maxAttempts = Math.max(40, count * 25);

        for (int i = 0; i < maxAttempts && results.size() < count; i++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double dist = 1.5 + random.nextDouble() * safeRadius;
            int dx = (int) Math.round(Math.cos(angle) * dist);
            int dz = (int) Math.round(Math.sin(angle) * dist);

            Location candidate = findGroundNear(world, origin.getBlockX() + dx, origin.getBlockY(), origin.getBlockZ() + dz);
            if (candidate == null) {
                continue;
            }

            String key = candidate.getBlockX() + ":" + candidate.getBlockY() + ":" + candidate.getBlockZ();
            if (usedCoords.contains(key) || isTooCloseToExisting(candidate, results, 1.35)) {
                continue;
            }

            usedCoords.add(key);
            candidate.setYaw(random.nextFloat() * 360.0f - 180.0f);
            candidate.setPitch(0.0f);
            results.add(candidate);
        }

        while (results.size() < count) {
            Location fallback = origin.clone().add(
                    (random.nextDouble() - 0.5) * 2.0,
                    0.0,
                    (random.nextDouble() - 0.5) * 2.0
            );
            fallback.setYaw(random.nextFloat() * 360.0f - 180.0f);
            fallback.setPitch(0.0f);
            results.add(fallback);
        }

        return results;
    }

    private Location findGroundNear(World world, int x, int baseY, int z) {
        int minY = Math.max(world.getMinHeight() + 1, baseY - 4);
        int maxY = Math.min(world.getMaxHeight() - 3, baseY + 4);

        for (int y = maxY; y >= minY; y--) {
            Block ground = world.getBlockAt(x, y - 1, z);
            Block feet = world.getBlockAt(x, y, z);
            Block head = world.getBlockAt(x, y + 1, z);

            if (isSafeGround(ground.getType()) && isPassable(feet) && isPassable(head)) {
                return new Location(world, x + 0.5, y, z + 0.5);
            }
        }
        return null;
    }

    private boolean isSafeGround(Material mat) {
        if (!mat.isSolid()) {
            return false;
        }
        return mat != Material.LAVA
                && mat != Material.MAGMA_BLOCK
                && mat != Material.CAMPFIRE
                && mat != Material.SOUL_CAMPFIRE
                && mat != Material.CACTUS
                && mat != Material.SWEET_BERRY_BUSH
                && mat != Material.POWDER_SNOW;
    }

    private boolean isPassable(Block block) {
        Material type = block.getType();
        if (type == Material.LAVA || type == Material.FIRE || type == Material.SOUL_FIRE || type == Material.POWDER_SNOW) {
            return false;
        }
        return !type.isSolid();
    }

    private boolean isTooCloseToExisting(Location candidate, List<Location> existing, double minDistance) {
        double minDistSq = minDistance * minDistance;
        for (Location loc : existing) {
            if (loc.getWorld() != null && loc.getWorld().equals(candidate.getWorld())) {
                if (loc.distanceSquared(candidate) < minDistSq) {
                    return true;
                }
            }
        }
        return false;
    }
}
