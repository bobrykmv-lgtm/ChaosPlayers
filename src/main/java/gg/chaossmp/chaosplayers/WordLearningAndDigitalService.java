package gg.chaossmp.chaosplayers.language;

import gg.chaossmp.chaosplayers.mind.BotPsycheEngine;
import gg.chaossmp.chaosplayers.mind.BotPsycheEngine.EventKind;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.BotBrainData;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.LoadedBotData;
import gg.chaossmp.chaosplayers.storage.BrainStorageManager.WordKnowledge;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class WordLearningAndDigitalService {

    private static final Set<String> KNOWN_BASE_WORDS = Set.of(
            "привіт", "привет", "вітаю", "здоров", "дякую", "спасибо",
            "залізо", "железо", "дерево", "камінь", "камень", "їжа", "еда",
            "алмаз", "вугілля", "уголь", "допомога", "помощь", "атака",
            "захист", "защита", "торг", "обмін", "обмен", "знайди", "найди",
            "потрібен", "потрібна", "потрібно", "нужен", "нужна", "нужно",
            "мало", "багато", "много", "де", "як", "що", "хто", "так", "ні", "нет",
            "будинок", "дом", "укриття", "укрытие", "печера", "пещера"
    );

    private final Map<String, String> wordToToken = new ConcurrentHashMap<>();
    private final Map<String, String> tokenToWord = new ConcurrentHashMap<>();

    public WordLearningAndDigitalService() {
        registerToken("привіт", "INTENT:GREET");
        registerToken("привет", "INTENT:GREET");
        registerToken("залізо", "RESOURCE:IRON_INGOT");
        registerToken("железо", "RESOURCE:IRON_INGOT");
        registerToken("дерево", "RESOURCE:OAK_LOG");
        registerToken("камінь", "RESOURCE:COBBLESTONE");
        registerToken("камень", "RESOURCE:COBBLESTONE");
        registerToken("їжа", "RESOURCE:COOKED_BEEF");
        registerToken("еда", "RESOURCE:COOKED_BEEF");
        registerToken("алмаз", "RESOURCE:DIAMOND");
        registerToken("допомога", "INTENT:HELP");
        registerToken("помощь", "INTENT:HELP");
        registerToken("атака", "ACTION:ATTACK");
        registerToken("захист", "ACTION:DEFEND");
        registerToken("торг", "INTENT:TRADE");
        registerToken("обмін", "INTENT:TRADE");
        registerToken("обмен", "INTENT:TRADE");
        registerToken("мало", "AMOUNT:LOW");
        registerToken("багато", "AMOUNT:HIGH");
        registerToken("знайди", "ACTION:FIND");
    }

    public void registerToken(String word, String token) {
        if (word == null || token == null) return;
        String w = word.toLowerCase(Locale.ROOT).trim();
        String t = token.toUpperCase(Locale.ROOT).trim();
        if (w.isEmpty() || t.isEmpty()) return;
        wordToToken.put(w, t);
        tokenToWord.putIfAbsent(t, w);
    }

    public boolean isKnownWord(String word, BotBrainData brain) {
        String w = word.toLowerCase(Locale.ROOT).trim();
        if (KNOWN_BASE_WORDS.contains(w) || wordToToken.containsKey(w)) {
            return true;
        }
        if (brain != null && brain.words().containsKey(w)) {
            WordKnowledge wk = brain.words().get(w);
            return wk != null && wk.known();
        }
        return false;
    }

    public LoadedBotData observeMessageAndLearnWords(
            LoadedBotData data,
            String speakerName,
            String rawMessage,
            BotPsycheEngine psycheEngine
    ) {
        if (data == null || data.brain() == null || rawMessage == null || rawMessage.isBlank()) {
            return data;
        }

        LoadedBotData currentData = data;
        BotBrainData brain = currentData.brain();
        String cleanedContext = rawMessage.trim();
        if (cleanedContext.length() > 140) {
            cleanedContext = cleanedContext.substring(0, 140);
        }

        String[] tokens = rawMessage.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}_-]+", " ")
                .trim()
                .split("\\s+");

        String lowerSentence = rawMessage.toLowerCase(Locale.ROOT);
        boolean learnedSomethingNew = false;

        for (String rawWord : tokens) {
            String word = rawWord.trim();
            if (word.length() < 2) {
                continue;
            }
            if (isKnownWord(word, brain)) {
                continue;
            }

            WordKnowledge existing = brain.words().get(word);
            int nextOccurrences = existing != null ? existing.occurrences() + 1 : 1;

            List<String> contexts = existing != null
                    ? new ArrayList<>(existing.contexts())
                    : new ArrayList<>();
            if (!contexts.contains(cleanedContext)) {
                contexts.add(cleanedContext);
            }
            while (contexts.size() > 8) {
                contexts.remove(0);
            }

            String previousHypothesis = existing != null ? existing.assumedMeaning() : "Невідоме слово або поняття";
            String refinedHypothesis = inferMeaningFromContext(word, lowerSentence, contexts, previousHypothesis);

            int baseConfidence = existing != null ? existing.confidence() : 10;
            int gain = Math.min(25, 8 + contexts.size() * 4);
            if (!refinedHypothesis.equals(previousHypothesis)) {
                // Якщо контекст підказав точніше значення — коригуємо припущення, але тримаємо помірну впевненість
                brain.mistakes().add("Уточнив попереднє припущення для слова '" + word + "': було '"
                        + previousHypothesis + "', тепер '" + refinedHypothesis + "'");
                gain = Math.max(5, gain - 3);
            }

            int nextConfidence = Math.max(5, Math.min(95, baseConfidence + gain));
            boolean becomesKnown = nextOccurrences >= 3 && nextConfidence >= 55;

            if (becomesKnown && (existing == null || !existing.known())) {
                learnedSomethingNew = true;
                brain.learnedLessons().add("Засвоїв слово '" + word + "' як '" + refinedHypothesis
                        + "' (згадок: " + nextOccurrences + ", впевненість: " + nextConfidence + "%)");
            }

            WordKnowledge updatedWord = new WordKnowledge(
                    becomesKnown,
                    nextOccurrences,
                    contexts,
                    refinedHypothesis,
                    nextConfidence
            );
            brain.words().put(word, updatedWord);
        }

        brain.memories().add("Почув від " + speakerName + ": \"" + cleanedContext + "\"");
        if (learnedSomethingNew && psycheEngine != null) {
            currentData = psycheEngine.withUpdatedPsyche(
                    currentData,
                    EventKind.EXPLORED_AREA,
                    speakerName,
                    0.7,
                    "вивчив нове слово з контексту"
            );
        }
        return currentData;
    }

    private String inferMeaningFromContext(
            String targetWord,
            String lowerSentence,
            List<String> contexts,
            String currentHypothesis
    ) {
        String joined = (lowerSentence + " " + String.join(" ", contexts)).toLowerCase(Locale.ROOT);

        if (containsAny(joined, "брон", "меч", "кірк", "кирк", "сокир", "щит", "крафт", "споряджен", "броня")) {
            return "Гіпотеза: предмет, інструмент або спорядження у грі";
        }
        if (containsAny(joined, "руд", "копат", "шахт", "блок", "плав", "піч", "печ", "ресурс")) {
            return "Гіпотеза: ресурс, блок або матеріал для видобутку/обробки";
        }
        if (containsAny(joined, "їст", "з'їст", "голод", "хліб", "м'яс", "мяс", "ферм", "врожай")) {
            return "Гіпотеза: їжа, фермерство або відновлення сил";
        }
        if (containsAny(joined, "біг", "іти", "йти", "прийд", "прид", "місц", "координат", "баз")) {
            return "Гіпотеза: рух, локація або дія в просторі";
        }
        if (targetWord.length() >= 3 && currentHypothesis.startsWith("Невідоме")) {
            return "Припущення: ігровий термін або поняття (потребує більше прикладів)";
        }
        return currentHypothesis;
    }

    private boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    public String encodeText(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return "[EMPTY]";
        }
        String[] words = rawMessage.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}_-]+", " ")
                .trim()
                .split("\\s+");

        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isBlank()) continue;
            String mapped = wordToToken.get(w);
            if (mapped != null) {
                sb.append("[").append(mapped).append("]");
            } else {
                int code = Math.abs(w.hashCode() % 89999) + 10000;
                sb.append("[CODE:").append(code).append("]");
            }
        }
        return sb.length() == 0 ? "[EMPTY]" : sb.toString();
    }

    public String encodeStructured(String... tokens) {
        StringBuilder sb = new StringBuilder();
        for (String tok : tokens) {
            if (tok != null && !tok.isBlank()) {
                sb.append("[").append(tok.trim().toUpperCase(Locale.ROOT)).append("]");
            }
        }
        return sb.length() == 0 ? "[EMPTY]" : sb.toString();
    }

    public String decode(String encodedFrame) {
        if (encodedFrame == null || encodedFrame.isBlank()) {
            return "";
        }
        List<String> decodedParts = new ArrayList<>();
        int idx = 0;
        while (idx < encodedFrame.length()) {
            int open = encodedFrame.indexOf('[', idx);
            int close = encodedFrame.indexOf(']', open + 1);
            if (open == -1 || close == -1) {
                break;
            }
            String token = encodedFrame.substring(open + 1, close).trim();
            decodedParts.add(tokenToWord.getOrDefault(token, token));
            idx = close + 1;
        }
        return String.join(" ", decodedParts);
    }

    public record TradeOutcome(boolean success, String message, LoadedBotData updatedSender, LoadedBotData updatedReceiver) {}

    public TradeOutcome executeDigitalTrade(
            LoadedBotData senderData,
            Map<String, Inventory> inventoriesByNick,
            LoadedBotData receiverData,
            Material material,
            int amount,
            BotPsycheEngine psycheEngine
    ) {
        String senderNick = senderData.profile().nickname();
        String receiverNick = receiverData.profile().nickname();

        if (senderNick.equalsIgnoreCase(receiverNick)) {
            return new TradeOutcome(false, "Неможливо провести обмін між тим самим ботом.", senderData, receiverData);
        }

        Inventory senderInv = inventoriesByNick.get(senderNick.toLowerCase(Locale.ROOT));
        Inventory receiverInv = inventoriesByNick.get(receiverNick.toLowerCase(Locale.ROOT));
        if (senderInv == null || receiverInv == null) {
            return new TradeOutcome(false, "Інвентар одного з ботів недоступний.", senderData, receiverData);
        }

        String requestCode = encodeStructured("INTENT:TRADE_REQUEST", "ITEM:" + material.name(), "AMOUNT:" + amount);
        receiverData.brain().memories().add("Цифрове повідомлення від " + senderNick + ": " + requestCode + " (" + decode(requestCode) + ")");

        int available = countMaterial(senderInv, material);
        if (available < amount) {
            String denyCode = encodeStructured("INTENT:TRADE_DENIED", "ITEM:" + material.name(), "HAVE:" + available, "NEED:" + amount);
            receiverData.brain().memories().add("Цифрова відповідь від " + senderNick + ": " + denyCode);
            senderData.brain().mistakes().add("Спробував передати " + amount + "x " + material.name() + " боту " + receiverNick + ", але мав лише " + available);
            return new TradeOutcome(
                    false,
                    "Обмін не відбувся: у " + senderNick + " є лише " + available + "x " + material.name() + " (потрібно " + amount + ").",
                    senderData,
                    receiverData
            );
        }

        removeMaterial(senderInv, material, amount);
        receiverInv.addItem(new ItemStack(material, amount));

        String confirmCode = encodeStructured("INTENT:TRADE_CONFIRMED", "ITEM:" + material.name(), "AMOUNT:" + amount);
        receiverData.brain().memories().add("Отримав через цифровий обмін " + amount + "x " + material.name() + " від " + senderNick + " [" + confirmCode + "]");
        senderData.brain().memories().add("Передав через цифровий обмін " + amount + "x " + material.name() + " боту " + receiverNick + " [" + confirmCode + "]");
        senderData.brain().successfulDecisions().add("Успішно передав " + amount + "x " + material.name() + " боту " + receiverNick);
        receiverData.brain().successfulDecisions().add("Успішно отримав " + amount + "x " + material.name() + " від бота " + senderNick);

        LoadedBotData nextSender = senderData;
        LoadedBotData nextReceiver = receiverData;
        if (psycheEngine != null) {
            nextSender = psycheEngine.withUpdatedPsyche(nextSender, EventKind.HELPED_BY_ALLY, receiverNick, 0.9, "обмін " + amount + "x " + material.name());
            nextReceiver = psycheEngine.withUpdatedPsyche(nextReceiver, EventKind.HELPED_BY_ALLY, senderNick, 0.9, "отримав " + amount + "x " + material.name());
        }

        return new TradeOutcome(
                true,
                "Підтверджено передачу " + amount + "x " + material.name() + " від " + senderNick + " до " + receiverNick + " [" + confirmCode + "].",
                nextSender,
                nextReceiver
        );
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

    private void removeMaterial(Inventory inv, Material mat, int amount) {
        int remaining = amount;
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType() == mat) {
                int take = Math.min(remaining, item.getAmount());
                int left = item.getAmount() - take;
                remaining -= take;
                contents[i] = left > 0 ? new ItemStack(mat, left) : null;
            }
        }
        inv.setContents(contents);
    }
}
