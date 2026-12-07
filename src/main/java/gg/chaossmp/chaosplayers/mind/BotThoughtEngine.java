package gg.chaossmp.chaosplayers.mind;

public class BotThoughtEngine {

    public enum Goal {
        SURVIVE,
        GATHER_RESOURCES,
        COMBAT_DEFENSE,
        EXPLORE,
        BUILD,
        SOCIALIZE
    }

    private String currentThought = "Оглядаюся навколо та оцінюю ситуацію.";
    private Goal activeGoal = Goal.EXPLORE;

    public void tickThoughts(
            BotPersonality personality,
            BotMemory memory,
            double health,
            double maxHealth,
            int foodLevel,
            boolean dangerNearby,
            String nearestThreatOrPlayer
    ) {
        double hpRatio = maxHealth > 0 ? health / maxHealth : 1.0;

        if (hpRatio < 0.4 || (dangerNearby && personality.getBravery() < 0.35)) {
            activeGoal = Goal.SURVIVE;
            currentThought = dangerNearby
                    ? "Поруч небезпечний ворог, потрібно тримати дистанцію або відступити."
                    : "У мене мало здоров'я, треба відновитися.";
            return;
        }

        if (dangerNearby) {
            activeGoal = Goal.COMBAT_DEFENSE;
            currentThought = nearestThreatOrPlayer != null
                    ? "Поруч загроза (" + nearestThreatOrPlayer + "), готуюся до бою."
                    : "Поруч небезпека, оцінюю позицію.";
            return;
        }

        if (foodLevel <= 10) {
            activeGoal = Goal.SURVIVE;
            currentThought = "Я давно не їв, варто знайти їжу.";
            return;
        }

        if (nearestThreatOrPlayer != null) {
            double trust = personality.getTrust(nearestThreatOrPlayer);
            if (trust < -0.3) {
                currentThought = "Цей гравець мені не довіряє, краще бути обережним.";
                activeGoal = Goal.SURVIVE;
                return;
            }
            if (trust > 0.3) {
                currentThought = "Бачу знайомого (" + nearestThreatOrPlayer + "), можна поспілкуватися.";
                activeGoal = Goal.SOCIALIZE;
                return;
            }
        }

        switch (personality.getPrimaryTrait()) {
            case MINER -> {
                activeGoal = Goal.GATHER_RESOURCES;
                currentThought = "Мені потрібно знайти залізо та корисні ресурси.";
            }
            case BUILDER -> {
                activeGoal = Goal.BUILD;
                currentThought = "Можливо, варто побудувати укриття або дім.";
            }
            case SOCIAL -> {
                activeGoal = Goal.SOCIALIZE;
                currentThought = "Цікаво, що зараз відбувається поруч із гравцями.";
            }
            case AGGRESSIVE, LOYAL, CAUTIOUS -> {
                activeGoal = memory.getCategoryCount("COMBAT") > 0
                        ? Goal.GATHER_RESOURCES
                        : Goal.EXPLORE;
                currentThought = "Досліджую територію та стежу за оточенням.";
            }
        }
    }

    public String getCurrentThought() {
        return currentThought;
    }

    public Goal getActiveGoal() {
        return activeGoal;
    }
}
