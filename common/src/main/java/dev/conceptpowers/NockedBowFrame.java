package dev.conceptpowers;

/** Only models that use a known nocked-arrow position can accept this overlay. */
public final class NockedBowFrame {
    public static final String TRACKED_AMMO = "conceptpowers_netherite_nocked";
    public static final String LOADED_CROSSBOW = "item/crossbow_arrow";

    private NockedBowFrame() {}

    public static String overlay(String namespace, String modelPath) {
        if (!namespace.equals("minecraft")) return null;
        return switch (modelPath) {
            case "item/bow_pulling_0" -> "item/netherite_bow_pulling_0";
            case "item/bow_pulling_1" -> "item/netherite_bow_pulling_1";
            case "item/bow_pulling_2" -> "item/netherite_bow_pulling_2";
            case "item/crossbow_pulling_0" -> "item/netherite_crossbow_pulling_0";
            case "item/crossbow_pulling_1" -> "item/netherite_crossbow_pulling_1";
            case "item/crossbow_pulling_2" -> "item/netherite_crossbow_pulling_2";
            case LOADED_CROSSBOW -> "item/netherite_crossbow_arrow";
            default -> null;
        };
    }
}
