package dev.conceptpowers;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/** Checks real migrations without starting Minecraft or accepting an EULA. */
public final class Alpha4ConfigChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static JsonObject resource(String name) throws Exception {
        try (var input = Alpha4ConfigChecks.class.getResourceAsStream("/" + name)) {
            if (input == null) throw new AssertionError("Missing " + name);
            return JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
    public static void main(String[] args) throws Exception {
        JsonObject fresh = resource("conceptpowers-defaults.json");
        for (String filename : new String[]{"conceptpowers-legacy-defaults.json", "conceptpowers-alpha2-defaults.json", "conceptpowers-alpha3-defaults.json"}) {
            JsonObject old = resource(filename);
            Path folder = Files.createTempDirectory("conceptpowers-alpha4-check-");
            Path file = folder.resolve("conceptpowers-balance.json");
            String original = old.toString();
            Files.writeString(file, original);
            BalanceFile.migrate(file, old);
            require(old.get("version").equals(fresh.get("version")), "version not migrated");
            require(old.getAsJsonObject("momentum").equals(fresh.getAsJsonObject("momentum")), "untouched values did not migrate");
            require(old.get("note").equals(fresh.get("note")), "old recovery explanation remains");
            require(Files.readString(folder.resolve("conceptpowers-balance.pre-alpha9.json")).equals(original), "backup not exact");
            String saved = Files.readString(file);
            BalanceFile.migrate(file, old);
            require(Files.readString(file).equals(saved), "migration is not idempotent");
            JsonObject edited = JsonParser.parseString(original).getAsJsonObject();
            edited.addProperty("note", "Operator's own notes");
            JsonArray cost = edited.getAsJsonObject("momentum").getAsJsonArray("strongMana");
            cost.set(0, new JsonPrimitive(123));
            String customized = cost.toString();
            Path customFile = folder.resolve("custom.json");
            Files.writeString(customFile, edited.toString());
            BalanceFile.migrate(customFile, edited);
            require(edited.getAsJsonObject("momentum").getAsJsonArray("strongMana").toString().equals(customized), "custom cost array overwritten");
            require(edited.get("note").getAsString().equals("Operator's own notes"), "custom notes overwritten");
            require(Files.readString(folder.resolve("conceptpowers-balance.pre-alpha9.json")).equals(original), "existing backup overwritten");
        }
        JsonObject alpha3 = resource("conceptpowers-alpha3-defaults.json");
        JsonObject alpha4 = resource("conceptpowers-alpha4-defaults.json");
        for (String section : new String[]{"resource", "momentum", "restoration", "explosion"})
            require(alpha3.get(section).equals(alpha4.get(section)), "alpha4 snapshot changed unrelated balance: " + section);
        require(State.RECOVERY_DELAY_TICKS == 3600, "recovery period incorrect");
        System.out.println("PASS: alpha1/2/3 migration to current defaults, exact backup, custom arrays, idempotence and historical alpha4 balance");
    }
}
