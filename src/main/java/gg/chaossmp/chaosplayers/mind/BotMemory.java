package gg.chaossmp.chaosplayers.mind;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class BotMemory {

    public record MemoryEntry(long timestampMs, String category, String detail) {}

    private final Deque<MemoryEntry> recentMemories = new ArrayDeque<>();
    private final Map<String, Integer> knownCounts = new HashMap<>();
    private final int maxEntries;

    public BotMemory(int maxEntries) {
        this.maxEntries = Math.max(16, maxEntries);
    }

    public void remember(String category, String detail) {
        if (recentMemories.size() >= maxEntries) {
            recentMemories.pollFirst();
        }
        recentMemories.addLast(new MemoryEntry(System.currentTimeMillis(), category, detail));
        knownCounts.merge(category, 1, Integer::sum);
    }

    public List<MemoryEntry> getRecentMemories(int limit) {
        List<MemoryEntry> all = new ArrayList<>(recentMemories);
        int from = Math.max(0, all.size() - Math.max(1, limit));
        return all.subList(from, all.size());
    }

    public int getCategoryCount(String category) {
        return knownCounts.getOrDefault(category, 0);
    }
}
