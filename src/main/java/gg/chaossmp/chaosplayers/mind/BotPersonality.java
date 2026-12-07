package gg.chaossmp.chaosplayers.mind;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

public class BotPersonality {

    public enum Trait {
        CAUTIOUS,
        AGGRESSIVE,
        MINER,
        BUILDER,
        SOCIAL,
        LOYAL
    }

    private final Trait primaryTrait;
    private final Map<String, Double> trustMap = new EnumMap<>(String.class);
    private double bravery;
    private double curiosity;
    private double greed;

    public BotPersonality(Trait primaryTrait, double bravery, double curiosity, double greed) {
        this.primaryTrait = primaryTrait;
        this.bravery = clamp(bravery);
        this.curiosity = clamp(curiosity);
        this.greed = clamp(greed);
    }

    public static BotPersonality random(long seed) {
        Random rnd = new Random(seed);
        Trait[] traits = Trait.values();
        Trait chosen = traits[rnd.nextInt(traits.length)];
        return new BotPersonality(
                chosen,
                0.25 + rnd.nextDouble() * 0.7,
                0.25 + rnd.nextDouble() * 0.7,
                0.2 + rnd.nextDouble() * 0.75
        );
    }

    public Trait getPrimaryTrait() {
        return primaryTrait;
    }

    public double getBravery() {
        return bravery;
    }

    public double getCuriosity() {
        return curiosity;
    }

    public double getGreed() {
        return greed;
    }

    public double getTrust(String actorName) {
        return trustMap.getOrDefault(actorName.toLowerCase(), 0.0);
    }

    public void adjustTrust(String actorName, double delta) {
        String key = actorName.toLowerCase();
        double next = Math.max(-1.0, Math.min(1.0, getTrust(key) + delta));
        trustMap.put(key, next);
    }

    private double clamp(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
