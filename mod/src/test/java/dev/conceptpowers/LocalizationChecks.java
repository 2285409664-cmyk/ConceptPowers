package dev.conceptpowers;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

/** Render the very same menu, item and server components again after a client language switch. */
public final class LocalizationChecks {
    public static void main(String[] args) throws IOException {
        Language original = Language.getInstance();
        Map<String, String> english = translations("en_us");
        Map<String, String> chinese = translations("zh_cn");
        if (!english.keySet().equals(chinese.keySet())) throw new AssertionError("Language keys differ");

        Component title = Component.translatable("conceptpowers.menu.title",
                Component.translatable("conceptpowers.power.momentum"), "V");
        Component projectileSpeed = Component.translatable("tooltip.conceptpowers.arrow.speed", 25);
        Component saved = Component.translatable("message.conceptpowers.restoration.restored",
                Component.translatable("conceptpowers.record.position"));
        CompoundTag oldRecord = new CompoundTag();
        oldRecord.putString("name", "Arrow 42");
        Component bottle = Component.translatable("tooltip.conceptpowers.bottle.record",
                Component.translatable("conceptpowers.record.position"), RecordNames.read(oldRecord));
        try {
            select(english, original);
            expect(title, "Momentum", "V");
            expect(projectileSpeed, "25%", "Launch speed");
            expect(saved, "Restored", "Position");
            expect(bottle, "Position", "Arrow 42");
            select(chinese, original);
            expect(title, "动量", "V");
            expect(projectileSpeed, "25%", "初速");
            expect(saved, "位置");
            expect(bottle, "位置", "Arrow 42");
            select(english, original);
            expect(title, "Momentum", "V");
        } finally {
            Language.inject(original);
        }
    }

    private static Map<String, String> translations(String locale) throws IOException {
        String path = "/assets/conceptpowers/lang/" + locale + ".json";
        Map<String, String> result = new HashMap<>();
        try (var stream = Objects.requireNonNull(LocalizationChecks.class.getResourceAsStream(path), path)) {
            Language.loadFromJson(stream, (key, value) -> {
                if (value.isBlank()) throw new AssertionError("Empty translation: " + key);
                result.put(key, value);
            });
        }
        return result;
    }

    private static void select(Map<String, String> words, Language original) {
        Language.inject(new Language() {
            public String getOrDefault(String key, String fallback) { return words.getOrDefault(key, fallback); }
            public boolean has(String key) { return words.containsKey(key); }
            public boolean isDefaultRightToLeft() { return false; }
            public FormattedCharSequence getVisualOrder(FormattedText text) { return original.getVisualOrder(text); }
        });
    }

    private static void expect(Component component, String... words) {
        String result = component.getString();
        for (String word : words) {
            if (!result.contains(word)) throw new AssertionError("Missing " + word + " in " + result);
        }
    }
}
