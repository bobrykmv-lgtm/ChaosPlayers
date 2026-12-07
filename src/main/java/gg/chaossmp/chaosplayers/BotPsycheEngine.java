package gg.chaossmp.chaosplayers.mind;

import gg.chaossmp.chaosplayers.storage.BrainStorageManager.BotBrainData;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.BotProfileData;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.LoadedBotData;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BotPsycheEngine {

    public enum Emotion {
        HAPPY("happy"),
        SAD("sad"),
        ANGRY("angry"),
        SCARED("scared"),
        CURIOUS("curious"),
        NEUTRAL("neutral"),
        EXCITED("excited"),
        LONELY("lonely"),
        CONFIDENT("confident"),
        TIRED("tired");

        private final String key;

        Emotion(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public static Emotion fromKey(String raw) {
            if (raw == null) return NEUTRAL;
            for (Emotion e : values()) {
                if (e.key.equalsIgnoreCase(raw.trim()) || e.name().equalsIgnoreCase(raw.trim())) {
                    return e;
                }
            }
            return NEUTRAL;
        }
    }

    public enum EventKind {
        ATTACKED,
        DEFEATED,
        HELPED_BY_ALLY,
        FOUND_RESOURCE,
        LONELY_TICK,
        SOCIAL_CHAT,
        EXPLORED_AREA,
        BETRAYED_OR_HOSTILE
    }

    public void applyEvent(LoadedBotData data, EventKind kind, String actorName, double magnitude, String contextNote) {
        if (data == null || data.profile() == null || data.brain() == null) {
            return;
        }

        BotProfileData profile = data.profile();
        BotBrainData brain = data.brain();
        Emotion current = Emotion.fromKey(profile.emotionCurrent());
        int intensity = clampPercent(profile.emotionIntensity());
        int deltaIntensity = (int) Math.round(Math.max(4.0, Math.min(35.0, magnitude * 10.0)));

        switch (kind) {
            case ATTACKED -> {
                int bravery = getTrait(profile, "bravery");
                Emotion nextEmotion = (bravery >= 65 && current != Emotion.SCARED) ? Emotion.ANGRY : Emotion.SCARED;
                int nextIntensity = clampPercent(intensity + deltaIntensity);
                setEmotion(profile, nextEmotion, nextIntensity);

                if (actorName != null && !actorName.isBlank()) {
                    adjustRelationship(profile, brain, actorName, -15, "агресія/напад");
                    brain.mistakes().add("Не встиг уникнути удару від " + actorName + (contextNote != null ? " (" + contextNote + ")" : ""));
                }
                adjustTrait(profile, brain, "bravery", 1, "Зіткнувся з нападом і отримав бойовий досвід");
                setThought(brain,
                        nextEmotion == Emotion.ANGRY
                                ? "Мене атакували — треба відповісти жорстко, але не втратити голову."
                                : "На мене напали, зараз головне — оцінити сили та вижити.",
                        "Захиститися та визначити, чи безпечно залишатися на позиції."
                );
            }
            case DEFEATED -> {
                setEmotion(profile, Emotion.SAD, clampPercent(Math.max(intensity, 55) + deltaIntensity / 2));
                adjustTrait(profile, brain, "bravery", -1, "Після поразки став обережнішим у ризикованих сутичках");
                brain.mistakes().add("Програв зіткнення" + (contextNote != null ? ": " + contextNote : ""));
                brain.learnedLessons().add("Потрібно краще готувати спорядження та відступати раніше при низькому здоров'я.");
                setThought(brain,
                        "Цього разу я не втримався — треба переглянути тактику та відновитися.",
                        "Чому я пропустив вирішальний удар і як краще діяти наступного разу?"
                );
            }
            case HELPED_BY_ALLY -> {
                setEmotion(profile, Emotion.HAPPY, clampPercent(Math.max(intensity, 50) + deltaIntensity / 2));
                if (actorName != null && !actorName.isBlank()) {
                    adjustRelationship(profile, brain, actorName, 20, "допомога");
                    brain.memories().add("Отримав допомогу від " + actorName + (contextNote != null ? ": " + contextNote : ""));
                }
                adjustTrait(profile, brain, "friendliness", 1, "Частіше помічає користь взаємодопомоги");
                adjustTrait(profile, brain, "sociability", 1, "Став охочіше підтримувати контакт");
                brain.successfulDecisions().add("Прийняв допомогу від " + (actorName != null ? actorName : "союзника"));
                setThought(brain,
                        "Приємно, коли поруч є хтось, хто готовий підтримати.",
                        "Як я можу віддячити або допомогти у відповідь?"
                );
            }
            case FOUND_RESOURCE -> {
                setEmotion(profile, Emotion.EXCITED, clampPercent(Math.max(intensity, 45) + deltaIntensity / 2));
                if (contextNote != null && !contextNote.isBlank()) {
                    if (!brain.knownItems().contains(contextNote)) {
                        brain.knownItems().add(contextNote);
                    }
                    brain.memories().add("Знайшов цінний ресурс: " + contextNote);
                    brain.successfulDecisions().add("Знайшов і зафіксував ресурс " + contextNote);
                }
                adjustTrait(profile, brain, "curiosity", 1, "Посилився інтерес до пошуку ресурсів та досліджень");
                setThought(brain,
                        "Є корисний ресурс — треба зберегти його й використати з розумом.",
                        "Які ще матеріали ховаються неподалік?"
                );
            }
            case LONELY_TICK -> {
                if (current == Emotion.NEUTRAL || current == Emotion.LONELY || current == Emotion.TIRED) {
                    Emotion next = (intensity > 75) ? Emotion.TIRED : Emotion.LONELY;
                    setEmotion(profile, next, clampPercent(intensity + 4));
                } else {
                    // Поступове згасання сильної емоції з часом
                    setEmotion(profile, current, clampPercent(intensity - 3));
                }
                if (intensity > 65) {
                    setThought(brain,
                            "Довго нікого не бачу поруч — трохи самотньо, але можна зайнятися справами.",
                            "Чи є хтось поблизу, з ким можна обмінятися інформацією?"
                    );
                }
            }
            case SOCIAL_CHAT -> {
                setEmotion(profile, Emotion.CURIOUS, clampPercent(Math.max(35, intensity)));
                if (actorName != null && !actorName.isBlank()) {
                    adjustRelationship(profile, brain, actorName, 5, "спілкування");
                    brain.knownPlayers().put(actorName, "Спілкувався у чаті");
                }
                adjustTrait(profile, brain, "sociability", 1, "Більше досвіду спілкування з іншими");
                setThought(brain,
                        "Цікава розмова — варто врахувати контекст і не сказати зайвого.",
                        "Що насправді мав на увазі співрозмовник?"
                    );
            }
            case EXPLORED_AREA -> {
                setEmotion(profile, Emotion.CONFIDENT, clampPercent(Math.max(30, intensity - 2)));
                if (contextNote != null && !contextNote.isBlank()) {
                    brain.worldKnowledge().add(contextNote);
                    brain.memories().add("Дослідив локацію: " + contextNote);
                }
                adjustTrait(profile, brain, "curiosity", 1, "Розширив знання про навколишній світ");
                setThought(brain,
                        "Нова ділянка досліджена — тримаю маршрут у пам'яті.",
                        "Чи є тут зручне місце для укриття або бази?"
                    );
            }
            case BETRAYED_OR_HOSTILE -> {
                setEmotion(profile, Emotion.ANGRY, clampPercent(Math.max(intensity, 60) + deltaIntensity / 2));
                if (actorName != null && !actorName.isBlank()) {
                    adjustRelationship(profile, brain, actorName, -25, "ворожість/обман");
                    brain.mistakes().add("Занадто швидко довірився " + actorName);
                }
                adjustTrait(profile, brain, "friendliness", -1, "Став обережнішим у довірі після ворожих дій");
                setThought(brain,
                        "Цей гравець мені не довіряє і діє вороже — потрібно тримати дистанцію.",
                        "Як убезпечити себе та свої речі від подібних ситуацій?"
                );
            }
        }

        trimLists(brain);
    }

    private void setEmotion(BotProfileData profile, Emotion emotion, int intensity) {
        profile = profile;
        // BotProfileData є record — оновлюємо значення через допоміжний метод нижче
    }

    public LoadedBotData withUpdatedPsyche(
            LoadedBotData data,
            EventKind kind,
            String actorName,
            double magnitude,
            String contextNote
    ) {
        if (data == null || data.profile() == null || data.brain() == null) {
            return data;
        }

        BotProfileData oldProfile = data.profile();
        BotBrainData brain = data.brain();

        Map<String, Integer> traits = new java.util.LinkedHashMap<>(oldProfile.traits());
        Map<String, String> relationships = new java.util.LinkedHashMap<>(oldProfile.relationships());

        Emotion current = Emotion.fromKey(oldProfile.emotionCurrent());
        int intensity = clampPercent(oldProfile.emotionIntensity());
        int deltaIntensity = (int) Math.round(Math.max(4.0, Math.min(35.0, magnitude * 10.0)));

        Emotion nextEmotion = current;
        int nextIntensity = intensity;

        switch (kind) {
            case ATTACKED -> {
                int bravery = traits.getOrDefault("bravery", 50);
                nextEmotion = (bravery >= 65 && current != Emotion.SCARED) ? Emotion.ANGRY : Emotion.SCARED;
                nextIntensity = clampPercent(intensity + deltaIntensity);
                if (actorName != null && !actorName.isBlank()) {
                    changeTrust(traits, relationships, actorName, -15, "напад");
                    brain.mistakes().add("Отримав удар від " + actorName + (contextNote != null ? " (" + contextNote + ")" : ""));
                }
                stepTrait(traits, brain, "bravery", 1, "Отримав бойовий досвід після атаки");
                setThought(brain,
                        nextEmotion == Emotion.ANGRY
                                ? "Мене атакували — треба діяти рішуче, але оцінити ризик."
                                : "На мене напали, зараз важливо вберегти здоров'я.",
                        "Чи вистачить мені сил утримати позицію або краще відступити?"
                );
            }
            case DEFEATED -> {
                nextEmotion = Emotion.SAD;
                nextIntensity = clampPercent(Math.max(intensity, 55) + deltaIntensity / 2);
                stepTrait(traits, brain, "bravery", -1, "Став обережнішим після невдалого бою");
                brain.mistakes().add("Зазнав поразки" + (contextNote != null ? ": " + contextNote : ""));
                brain.learnedLessons().add("Не варто затягувати бій, коли здоров'я падає нижче критичного рівня.");
                setThought(brain,
                        "Цього разу не пощастило — треба перегрупуватися та не повторювати помилку.",
                        "Що саме пішло не так у цьому бою?"
                );
            }
            case HELPED_BY_ALLY -> {
                nextEmotion = Emotion.HAPPY;
                nextIntensity = clampPercent(Math.max(intensity, 50) + deltaIntensity / 2);
                if (actorName != null && !actorName.isBlank()) {
                    changeTrust(traits, relationships, actorName, 20, "допомога");
                    brain.memories().add("Отримав допомогу від " + actorName + (contextNote != null ? ": " + contextNote : ""));
                }
                stepTrait(traits, brain, "friendliness", 1, "Зросла схильність до дружньої взаємодії");
                stepTrait(traits, brain, "sociability", 1, "Поступово стає відкритішим до спілкування");
                brain.successfulDecisions().add("Прийняв допомогу від " + (actorName != null ? actorName : "союзника"));
                setThought(brain,
                        "Приємно відчувати підтримку — це додає впевненості.",
                        "Які спільні цілі можемо закрити далі?"
                );
            }
            case FOUND_RESOURCE -> {
                nextEmotion = Emotion.EXCITED;
                nextIntensity = clampPercent(Math.max(intensity, 45) + deltaIntensity / 2);
                if (contextNote != null && !contextNote.isBlank()) {
                    if (!brain.knownItems().contains(contextNote)) {
                        brain.knownItems().add(contextNote);
                    }
                    brain.memories().add("Знайшов ресурс: " + contextNote);
                    brain.successfulDecisions().add("Знайшов корисний ресурс " + contextNote);
                }
                stepTrait(traits, brain, "curiosity", 1, "Зросла допитливість після знахідки ресурсів");
                setThought(brain,
                        "Є корисний ресурс — варто надійно зберегти його і спланувати наступний крок.",
                        "Що ще цінного можна знайти в цьому районі?"
                );
            }
            case LONELY_TICK -> {
                if (current == Emotion.NEUTRAL || current == Emotion.LONELY || current == Emotion.TIRED) {
                    nextEmotion = intensity > 75 ? Emotion.TIRED : Emotion.LONELY;
                    nextIntensity = clampPercent(intensity + 3);
                } else {
                    nextIntensity = clampPercent(intensity - 3);
                    if (nextIntensity <= 15) {
                        nextEmotion = Emotion.NEUTRAL;
                        nextIntensity = 30;
                    }
                }
                if (nextEmotion == Emotion.LONELY && nextIntensity >= 55) {
                    setThought(brain,
                            "Поруч нікого немає — трохи самотньо, продовжую займатися своїми справами.",
                            "Чи з'явиться хтось поблизу найближчим часом?"
                    );
                }
            }
            case SOCIAL_CHAT -> {
                nextEmotion = Emotion.CURIOUS;
                nextIntensity = clampPercent(Math.max(35, intensity));
                if (actorName != null && !actorName.isBlank()) {
                    changeTrust(traits, relationships, actorName, 5, "діалог");
                    brain.knownPlayers().put(actorName, "Спілкувався у чаті");
                }
                stepTrait(traits, brain, "sociability", 1, "Накопичив досвід спілкування");
                setThought(brain,
                        "Цікавий діалог — оцінюю слова та наміри співрозмовника.",
                        "Наскільки щиро звучить це повідомлення?"
                );
            }
            case EXPLORED_AREA -> {
                nextEmotion = Emotion.CONFIDENT;
                nextIntensity = clampPercent(Math.max(30, intensity - 2));
                if (contextNote != null && !contextNote.isBlank()) {
                    brain.worldKnowledge().add(contextNote);
                    brain.memories().add("Дослідив місце: " + contextNote);
                }
                stepTrait(traits, brain, "curiosity", 1, "Розширив знання території");
                setThought(brain,
                        "Оглянув місцевість — орієнтуюся краще, ніж раніше.",
                        "Де тут краще облаштувати укриття?"
                    );
            }
            case BETRAYED_OR_HOSTILE -> {
                nextEmotion = Emotion.ANGRY;
                nextIntensity = clampPercent(Math.max(intensity, 60) + deltaIntensity / 2);
                if (actorName != null && !actorName.isBlank()) {
                    changeTrust(traits, relationships, actorName, -25, "ворожість");
                    brain.mistakes().add("Недостатньо обережно поставився до " + actorName);
                }
                stepTrait(traits, brain, "friendliness", -1, "Став обережнішим у ставленні до невідомих");
                setThought(brain,
                        "Цей гравець викликає напругу — триматимуся насторожі.",
                        "Як уникнути пастки або раптового удару?"
                );
            }
        }

        trimLists(brain);

        BotProfileData updatedProfile = new BotProfileData(
                oldProfile.nickname(),
                oldProfile.id(),
                oldProfile.skin(),
                oldProfile.age(),
                traits,
                nextEmotion.key(),
                nextIntensity,
                new java.util.ArrayList<>(oldProfile.favoriteActivities()),
                new java.util.ArrayList<>(oldProfile.interests()),
                new java.util.ArrayList<>(oldProfile.goals()),
                oldProfile.profession(),
                relationships,
                oldProfile.createdAt()
        );

        return new LoadedBotData(updatedProfile, brain);
    }

    private void changeTrust(
            Map<String, Integer> traits,
            Map<String, String> relationships,
            String actorName,
            int delta,
            String reason
    ) {
        String key = actorName.toLowerCase(Locale.ROOT);
        int currentTrust = parseTrustScore(relationships.get(key));
        int nextTrust = Math.max(-100, Math.min(100, currentTrust + delta));
        relationships.put(key, nextTrust + " (" + reason + ")");

        if (nextTrust <= -35) {
            int friendliness = traits.getOrDefault("friendliness", 50);
            traits.put("friendliness", Math.max(0, friendliness - 1));
        }
    }

    private void stepTrait(
            Map<String, Integer> traits,
            BotBrainData brain,
            String traitKey,
            int step,
            String behaviorNote
    ) {
        int current = traits.getOrDefault(traitKey, 50);
        int next = Math.max(0, Math.min(100, current + step));
        if (next != current) {
            traits.put(traitKey, next);
            brain.behaviorChanges().add(traitKey + ": " + current + " -> " + next + " (" + behaviorNote + ")");
        }
    }

    private void setThought(BotBrainData brain, String thought, String question) {
        brain.currentThoughts().clear();
        brain.currentThoughts().add(thought);
        if (question != null && !question.isBlank() && !brain.openQuestions().contains(question)) {
            brain.openQuestions().add(question);
        }
    }

    private void trimLists(BotBrainData brain) {
        trimTo(brain.memories(), 200);
        trimTo(brain.worldKnowledge(), 100);
        trimTo(brain.openQuestions(), 25);
        trimTo(brain.learnedLessons(), 50);
        trimTo(brain.successfulDecisions(), 50);
        trimTo(brain.mistakes(), 50);
        trimTo(brain.behaviorChanges(), 50);
    }

    private void trimTo(List<String> list, int max) {
        while (list.size() > max) {
            list.remove(0);
        }
    }

    private int parseTrustScore(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        String digits = raw.trim().split("\\s+")[0];
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private int getTrait(BotProfileData profile, String key) {
        return profile.traits().getOrDefault(key, 50);
    }

    private void adjustTrait(BotProfileData profile, BotBrainData brain, String key, int delta, String note) {
        stepTrait(profile.traits(), brain, key, delta, note);
    }

    private void adjustRelationship(BotProfileData profile, BotBrainData brain, String actorName, int delta, String reason) {
        changeTrust(profile.traits(), profile.relationships(), actorName, delta, reason);
    }

    private static int clampPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }
}
