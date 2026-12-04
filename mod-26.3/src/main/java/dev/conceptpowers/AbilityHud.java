package dev.conceptpowers;

import static net.minecraft.network.chat.Component.translatable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Small, texture-independent HUD attached to the vanilla bottom-centre status stack. */
public final class AbilityHud {
    private static final int WIDTH = 182;
    private static final int INK = 0xFF111923;
    private static final int DIM = 0xFF53606C;
    private static final int WHITE = 0xFFEAF3F5;
    private static final int AMBER = 0xFFFFCE78;
    private static final int[] COLORS = {WHITE, 0xFFFFA967, 0xFF68D4E5, 0xFFBEA1F1};
    private static long snapshotTick;
    private static boolean hasSnapshot;
    private static ClientLevel snapshotLevel;
    private static boolean recoveryActive;
    private static long recoveryStartedTick;

    // Seven-pixel flat glyphs stay readable at every integer GUI scale.
    private static final String[] BLAST = {"1001001","0101010","0011100","1111111","0011100","0101010","1001001"};
    private static final String[] MOMENTUM = {"1001000","0100100","0010010","0001001","0010010","0100100","1001000"};
    private static final String[] RESTORE = {"0011100","0100010","1000001","1000001","1010001","1110010","1111100"};
    private static final String[] BOLT = {"0001100","0011000","0110000","1111110","0001100","0011000","0110000"};
    private static final String[] CLOCK = {"0011100","0100010","1001001","1001101","1000001","0100010","0011100"};
    private static final String[] SKULL = {"0111110","1111111","1010101","1010101","0111110","0010100","0011100"};
    private static final String[] PUSH = {"0100000","0010000","0001000","0000100","0001000","0010000","0100000"};
    private static final String[] HEART = {"0110110","1111111","1111111","0111110","0011100","0001000","0000000"};
    private static final String[] FOOD = {"0011100","0111110","0111110","0011100","0011000","0110000","1100000"};
    private static final String[] PIN = {"0011100","0111110","0110110","0111110","0011100","0001000","0001000"};
    private static final String[] SELF = {"0011100","0011100","0001000","0111110","0001000","0010100","0100010"};
    private static final String[] TOUCH = {"0001000","0001000","0101010","0111110","0111111","0011110","0001100"};
    private static final String[] ARROW = {"0000111","0000011","0000101","0001000","1010000","1100000","1010000"};
    private static final String[] TERRAIN = {"1111111","1001001","1111111","1000101","1111111","1010001","1111111"};
    private static final String[] SWORD = {"0000011","0000111","0001110","1011100","0111000","1110100","1100000"};
    private static final String[] BRAKE = {"0111110","1100011","1001001","1001001","1001001","1100011","0111110"};
    private static final String[] ROCKET = {"0001000","0011100","0011100","0111110","1111111","0001000","0010100"};
    private static final String[] STACK = {"0011111","0010001","1111101","1000101","1000111","1000100","1111100"};

    private AbilityHud() {}

    public static void acceptSnapshot() {
        var level = Minecraft.getInstance().level;
        boolean recovering = level != null && ClientMain.data.getBooleanOr("recovering", false);
        if (recovering && (!recoveryActive || level != snapshotLevel))
            recoveryStartedTick = level.getGameTime();
        recoveryActive = recovering;
        snapshotTick = level == null ? 0 : level.getGameTime();
        hasSnapshot = level != null;
        snapshotLevel = level;
    }

    public static void clear() { hasSnapshot = false; snapshotLevel = null; recoveryActive = false; }

    /** Invalid/world-switched snapshots expire immediately for world markers. */
    public static long snapshotAgeTicks() {
        var level = Minecraft.getInstance().level;
        return !hasSnapshot || level == null || level != snapshotLevel
            ? Long.MAX_VALUE : Math.max(0, level.getGameTime() - snapshotTick);
    }

    /** Short interpolation only: the client must not invent recovery during lag. */
    public static double remainingWait(float partial) {
        double age = hasSnapshot ? Mth.clamp(snapshotAgeTicks() + (double)partial, 0, 10) : 0;
        return Math.max(0, ClientMain.data.getLongOr("wait", 0L) - age);
    }

    static void render(GuiGraphicsExtractor g, float partial) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.gameMode == null || mc.gui.hud.isHidden()
            || mc.player.isSpectator() || mc.gui.screen() != null) return;
        int x = (g.guiWidth() - WIDTH) / 2;
        int y = g.guiHeight() - ClientOverlays.reservedHeight(mc) - 1;
        int power = Mth.clamp(ClientMain.data.getIntOr("power", 0), 0, 3);
        // Honor health mods' height reservation instead of assuming ten hearts.
        int reservation = mc.gameMode.canHurtPlayer() ? 24 : 38;
        ClientOverlays.reserveHeight(mc, reservation);
        if (y < 22) return;
        if (power == 0) {
            g.centeredText(mc.font, translatable("conceptpowers.hud.choose", ClientMain.PREPARE.getTranslatedKeyMessage()),
                g.guiWidth() / 2, y - 8, WHITE);
            return;
        }

        CompoundTag data = ClientMain.data;
        int color = COLORS[power];
        int row = y - 11;
        glyph(g, power == 1 ? BLAST : power == 2 ? MOMENTUM : RESTORE, x, row, color);
        int mode = data.getIntOr("mode", 0);
        glyph(g, modeGlyph(power, mode), x + 14, row, WHITE);
        if (power == 1 && (mode == 1 || mode == 2))
            g.text(mc.font, mode == 1 ? "3" : "8", x + 22, row - 1, WHITE, false);
        int route = data.getIntOr("route", 0);
        glyph(g, route == 1 ? TOUCH : route == 2 ? ARROW : SELF, x + 34, row, WHITE);
        int tier = Mth.clamp(data.getIntOr("tier", 0), 0, 4);
        int strength = Mth.clamp(data.getIntOr("strength", 0), 0, tier);
        for (int i = 0; i < 5; i++) {
            int left = x + 48 + i * 6;
            outline(g, left, row + 2, 4, 4, i <= tier ? color : DIM);
            if (i <= strength) g.fill(left + 1, row + 3, left + 3, row + 5, color);
        }

        var offhand = mc.player.getOffhandItem();
        boolean rocket = power == 2 && offhand.is(ModItems.CROSS_ROCKET.get());
        String[] flag = power == 1 ? TERRAIN : power == 3 ? SWORD : rocket ? ROCKET : BRAKE;
        boolean flagOn = power == 1 ? data.getBooleanOr("terrain", false) : power == 3
            ? data.getBooleanOr("attackRestore", false) : !rocket || data.getBooleanOr("rocketActive", false);
        glyph(g, flag, x + 84, row, flagOn ? color : DIM);
        if (!flagOn) slash(g, x + 84, row, 0xFF9A737B);
        if (rocket && flagOn) {
            // Two small horizontal strokes mean hover; downward tip means fall/glide.
            int px = x + 94;
            if (data.getBooleanOr("rocketHovering", false)) {
                g.fill(px, row + 2, px + 4, row + 3, color);
                g.fill(px, row + 5, px + 4, row + 6, color);
            } else {
                g.fill(px + 1, row + 1, px + 2, row + 6, color);
                g.fill(px, row + 4, px + 3, row + 5, color);
            }
        }

        CompoundTag charge = data.getCompoundOrEmpty("chargePreview");
        boolean charging = power == 2 && charge.getBooleanOr("armed", false);
        if (charging) {
            String number = charge.getBooleanOr("drawing", false)
                ? Math.round(Mth.clamp(charge.getDoubleOr("fraction", 0D), 0, 1) * 100) + "%" : "…";
            glyph(g, ARROW, x + 112, row, AMBER);
            // The shot locks its strength/mode when drawing begins; show that
            // lock separately from the general selection dots on the left.
            glyph(g, charge.getBooleanOr("strong", false) ? MOMENTUM : PUSH, x + 124, row, AMBER);
            g.text(mc.font, Integer.toString(charge.getIntOr("strength", 0)), x + 134, row - 1, AMBER, false);
            rightNumber(g, number, x + WIDTH, row - 1, AMBER);
        } else if (power == 3) {
            CompoundTag preview = data.getCompoundOrEmpty("restorePreview");
            int count = preview.getIntOr("count", 0);
            int countColor = preview.getBooleanOr("available", false) ? color : DIM;
            glyph(g, STACK, x + 128, row, countColor);
            rightNumber(g, count > 999 ? "999+" : Integer.toString(Math.max(0, count)), x + WIDTH, row - 1, countColor);
        } else if (power == 1 && route == 2) {
            glyph(g, ARROW, x + 128, row, color);
            rightNumber(g, data.getIntOr("arrowBlasts", 0) + "/10", x + WIDTH, row - 1, color);
        } else if (rocket) {
            rightNumber(g, (int)Math.ceil(RocketItem.remaining(offhand) / 20.0) + "s", x + WIDTH, row - 1, color);
        }

        double cap = Math.max(1, data.getDoubleOr("cap", 0D));
        double ratio = Mth.clamp(data.getDoubleOr("energy", 0D) / cap, 0, 1);
        int filled = (int)Math.round((WIDTH - 2) * ratio);
        g.fill(x - 1, y - 1, x + WIDTH + 1, y + 7, 0x99101920);
        outline(g, x, y, WIDTH, 6, 0xFF69767D);
        g.fill(x + 1, y + 1, x + WIDTH - 1, y + 5, INK);
        if (filled > 0) {
            g.fill(x + 1, y + 1, x + 1 + filled, y + 5, color);
            g.fill(x + 1, y + 4, x + 1 + filled, y + 5, 0x50202A31);
        }
        double wait = remainingWait(partial);
        long total = Math.max(1, data.getLongOr("waitTotal", 0L));
        if (data.getLongOr("wait", 0L) > 0) {
            double progress = Mth.clamp(1 - wait / total, 0, 1);
            int glow = (int)Math.round((WIDTH - 2) * progress);
            if (glow > 0) {
                g.fill(x + 1, y - 1, x + 1 + glow, y + 6, 0x245FD9F2);
                g.fill(x + 1, y, x + 1 + glow, y + 1, 0xC0E0F7FF);
                int head = x + Math.max(1, glow);
                g.fill(head - 1, y - 2, head + 2, y + 7, 0x3872D7F4);
                g.fill(head, y, head + 1, y + 6, 0xE8E8FAFF);
            }
        } else if (data.getBooleanOr("recovering", false)) {
            double tick = mc.level == null ? 0 : mc.level.getGameTime() + partial;
            RecoveryGlow.draw(g, x, y, WIDTH, filled, color, Math.max(0, tick - recoveryStartedTick));
        }
        // Draw cost markers after the light so important warnings stay crisp.
        double cost = charging ? charge.getDoubleOr("mana", 0D)
            : power == 3 ? data.getCompoundOrEmpty("restorePreview").getDoubleOr("cost", 0D) : 0;
        if (cost > 0 && cost <= data.getDoubleOr("energy", 0D)) {
            int after = (int)Math.round((WIDTH - 2) * Math.max(0, (data.getDoubleOr("energy", 0D) - cost) / cap));
            g.fill(x + 1 + after, y + 2, x + 2 + after, y + 5, INK);
        } else if (cost > data.getDoubleOr("energy", 0D)) {
            g.fill(x + WIDTH - 4, y + 1, x + WIDTH - 1, y + 5, 0xFFF3747A);
        }
        if (charging) {
            int charged = (int)Math.round((WIDTH - 2) * Mth.clamp(charge.getDoubleOr("fraction", 0D), 0, 1));
            g.fill(x + 1, y - 3, x + WIDTH - 1, y - 2, 0xA0383025);
            if (charged > 0) g.fill(x + 1, y - 3, x + 1 + charged, y - 2, AMBER);
        }
    }

    private static String[] modeGlyph(int power, int mode) {
        return switch (power) {
            case 1 -> mode == 0 ? BOLT : mode == 3 ? SKULL : CLOCK;
            case 2 -> mode == 1 ? MOMENTUM : PUSH;
            default -> mode == 0 ? HEART : mode == 1 ? FOOD : PIN;
        };
    }

    private static void glyph(GuiGraphicsExtractor g, String[] pixels, int x, int y, int color) {
        for (int row = 0; row < pixels.length; row++)
            for (int col = 0; col < pixels[row].length(); col++)
                if (pixels[row].charAt(col) == '1') g.fill(x + col, y + row, x + col + 1, y + row + 1, color);
    }

    private static void outline(GuiGraphicsExtractor g, int x, int y, int width, int height, int color) {
        g.fill(x, y, x + width, y + 1, color);
        g.fill(x, y + height - 1, x + width, y + height, color);
        g.fill(x, y, x + 1, y + height, color);
        g.fill(x + width - 1, y, x + width, y + height, color);
    }

    private static void slash(GuiGraphicsExtractor g, int x, int y, int color) {
        for (int i = 0; i < 7; i++) g.fill(x + i, y + 6 - i, x + i + 1, y + 7 - i, color);
    }

    private static void rightNumber(GuiGraphicsExtractor g, String value, int right, int y, int color) {
        var font = Minecraft.getInstance().font;
        g.text(font, value, right - font.width(value), y, color, false);
    }

    /** Exact figures and icon meanings are available while holding the existing menu key. */
    public static List<Component> details() {
        CompoundTag data = ClientMain.data;
        ArrayList<Component> lines = new ArrayList<>();
        int power = data.getIntOr("power", 0);
        lines.add(translatable("conceptpowers.hud.energy", decimal(data.getDoubleOr("energy", 0D)),
            String.format(Locale.ROOT, "%.0f", data.getDoubleOr("cap", 0D)), data.getIntOr("strength", 0) + 1, data.getIntOr("tier", 0) + 1));
        long wait = (long)Math.ceil(remainingWait(0) / 20);
        lines.add(data.getIntOr("tier", 0) == 4 ? translatable("conceptpowers.hud.instant_recovery")
            : wait > 0 ? translatable("conceptpowers.hud.recovery_wait", wait)
            : translatable(data.getBooleanOr("recovering", false) ? "conceptpowers.hud.recovering" : "conceptpowers.hud.recovery_ready"));
        if (power == 1) {
            Component terrain = translatable(data.getBooleanOr("terrain", false) ? "conceptpowers.hud.enabled" : "conceptpowers.hud.disabled");
            lines.add(ClientMain.selfDestructSelected()
                ? translatable("conceptpowers.hud.self_blast", terrain)
                : translatable("conceptpowers.hud.terrain", terrain, data.getIntOr("arrowBlasts", 0)));
        } else if (power == 2) {
            lines.add(translatable(data.getBooleanOr("selfLightPending", false)
                ? "conceptpowers.hud.push_waiting" : "conceptpowers.hud.push_controls"));
            lines.add(translatable("conceptpowers.hud.air_pushes", data.getIntOr("lightAirRemaining", 0), data.getIntOr("lightAirLimit", 0)));
            var charge = data.getCompoundOrEmpty("chargePreview");
            lines.add(charge.getBooleanOr("armed", false)
                ? translatable("conceptpowers.hud.shot_charge", translatable(charge.getBooleanOr("strong", false)
                    ? "conceptpowers.mode.heavy_push" : "conceptpowers.mode.light_push"), charge.getIntOr("strength", 0),
                    Math.round(charge.getDoubleOr("fraction", 0D) * 100), decimal(charge.getDoubleOr("mana", 0D)))
                : translatable("conceptpowers.hud.shot_idle", ClientMain.PREPARE.getTranslatedKeyMessage()));
            var player = Minecraft.getInstance().player;
            if (player != null && player.getOffhandItem().is(ModItems.CROSS_ROCKET.get())) {
                Component state = !data.getBooleanOr("rocketActive", false) ? translatable("conceptpowers.hud.disabled")
                    : translatable(data.getBooleanOr("rocketHovering", false)
                        ? "conceptpowers.hud.rocket_hovering" : "conceptpowers.hud.rocket_gliding");
                lines.add(translatable("conceptpowers.hud.rocket", decimal(RocketItem.remaining(player.getOffhandItem()) / 20.0), state));
            } else if (charge.getBooleanOr("armed", false)) {
                lines.add(translatable("conceptpowers.hud.overdraw", decimal(charge.getIntOr("extraTicks", 0) / 20.0),
                    Math.max(1, charge.getIntOr("projectiles", 0))));
            }
        } else if (power == 3) {
            var preview = data.getCompoundOrEmpty("restorePreview");
            Component target = preview.getStringOr("name", "").isEmpty() ? translatable("conceptpowers.hud.unbound") : RecordNames.read(preview);
            lines.add(translatable("conceptpowers.hud.target", target));
            lines.add(translatable("conceptpowers.hud.records", preview.getIntOr("count", 0), decimal(preview.getDoubleOr("cost", 0D)),
                translatable(preview.getBooleanOr("available", false) ? "conceptpowers.hud.target_available" : "conceptpowers.hud.target_unavailable")));
        }
        lines.add(translatable("conceptpowers.hud.strength_legend"));
        lines.add(translatable("conceptpowers.hud.glow_legend"));
        return lines;
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
