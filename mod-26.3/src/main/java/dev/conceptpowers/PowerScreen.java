package dev.conceptpowers;

import static net.minecraft.network.chat.Component.translatable;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/** One layout for all abilities; destructive category changes retain explicit confirmation. */
public final class PowerScreen extends PowerScreenInput {
    private static final int[] COLORS = {0xFFD4DEE6, 0xFFFFA967, 0xFF68D4E5, 0xFFBEA1F1};
    private static final Component[] POWERS = {translatable("conceptpowers.power.explosion"),
        translatable("conceptpowers.power.momentum"), translatable("conceptpowers.power.restoration")};
    private static final Component[] BLAST_MODES = {translatable("conceptpowers.mode.instant"),
        translatable("conceptpowers.menu.seconds", 3), translatable("conceptpowers.menu.seconds", 8),
        translatable("conceptpowers.mode.self_destruct")};
    private static final Component[] PUSH_MODES = {translatable("conceptpowers.mode.light_push"),
        translatable("conceptpowers.mode.heavy_push")};
    private static final Component[] RECORD_TYPES = {translatable("conceptpowers.record.health"),
        translatable("conceptpowers.record.hunger"), translatable("conceptpowers.record.position")};
    private static final Component SELF = translatable("conceptpowers.route.self");
    private static final Component[] SELF_ONLY = {SELF};
    private static final Component[] ROUTES = {SELF, translatable("conceptpowers.route.contact"),
        translatable("conceptpowers.route.projectile")};
    private static final Component[] RECORD_ROUTES = {SELF, translatable("conceptpowers.route.record_target"),
        translatable("conceptpowers.route.record_projectile")};
    private final long openedAt = System.nanoTime();
    private int pendingCategory = -1;
    private int detailScroll, maxDetailScroll;
    private int displayedPower = -1, displayedTier = -1, displayedMode = -1, displayedRoute = -1;
    private final Map<Button, Integer> strengthButtons = new LinkedHashMap<>();
    private Button selfButton;
    private long modeStartedAt = openedAt;
    private double frameOpacity = 1;
    private int hoveredStrength = -1;

    public PowerScreen() { super(translatable("itemGroup.conceptpowers")); PowerMenuBackdrop.opened(); }
    private int ink(int color) { return PowerMenuEffects.alpha(color, frameOpacity); }
    private int power() { return Mth.clamp(ClientMain.data.getIntOr("power", 0), 0, 3); }
    private int tier() { return Mth.clamp(ClientMain.data.getIntOr("tier", 0), 0, 4); }
    private PowerMenuLayout layout() { return PowerMenuLayout.fit(width, height); }

    private void send(int action, int value) {
        if (action == Net.MODE && power() == 3 && value != ClientMain.data.getIntOr("mode", 0)
                && ClientMain.data.getBooleanOr("hasRecords", false)) {
            pendingCategory = value; rebuild(); return;
        }
        ClientNet.action(action, action == Net.CHOOSE ? value + 1 : value);
        if (action == Net.MODE) {
            ClientMain.selectMode(value);
            modeStartedAt = System.nanoTime();
        } else if (action == Net.ROUTE) ClientMain.data.putInt("route", value);
        else if (action == Net.STRENGTH) ClientMain.data.putInt("strength", value);
        if (action == Net.CHOOSE) minecraft.gui.setScreen(null); else rebuild();
    }

    private void rebuild() { detailScroll = 0; clearWidgets(); init(); }

    private void row(Component[] labels, int y, int action, String key) {
        PowerMenuLayout box = layout();
        int w = box.buttonWidth(labels.length);
        for (int i = 0; i < labels.length; i++) {
            final int value = i;
            Component label = key != null && ClientMain.data.getIntOr(key, 0) == i
                ? translatable("conceptpowers.menu.selected", labels[i]) : labels[i];
            Button button = addRenderableWidget(Button.builder(label, b -> send(action, value))
                .bounds(box.buttonX(labels.length, i), y, w, box.buttonHeight()).build());
            if (action == Net.STRENGTH) strengthButtons.put(button, value);
            if (action == Net.ROUTE && i == 0) selfButton = button;
        }
    }

    @Override protected void init() {
        displayedPower = power(); displayedTier = tier(); displayedRoute = ClientMain.data.getIntOr("route", 0);
        strengthButtons.clear(); selfButton = null;
        if (displayedMode != ClientMain.data.getIntOr("mode", 0)) {
            displayedMode = ClientMain.data.getIntOr("mode", 0); modeStartedAt = System.nanoTime();
        }
        PowerMenuLayout box = layout();
        int y = box.buttonTop(), gap = box.rowGap();
        addRenderableWidget(Button.builder(translatable(PowerMenuBackdrop.reducedMotion
            ? "conceptpowers.menu.effects_static" : "conceptpowers.menu.effects_on"), b -> {
            PowerMenuBackdrop.reducedMotion = !PowerMenuBackdrop.reducedMotion; rebuild();
        }).bounds(box.viewportWidth() - 108, box.footerButtonY(), 100, 22).build());
        if (pendingCategory >= 0) {
            int w = box.secondaryWidth();
            addRenderableWidget(Button.builder(translatable("conceptpowers.menu.switch_confirm"), b -> {
                ClientNet.action(Net.MODE, pendingCategory); ClientMain.selectMode(pendingCategory);
                ClientMain.data.putBoolean("hasRecords", false); pendingCategory = -1; rebuild();
            }).bounds((box.viewportWidth() - w) / 2, box.confirmTop(), w, box.buttonHeight()).build());
            addRenderableWidget(Button.builder(translatable("conceptpowers.menu.switch_cancel"), b -> {
                pendingCategory = -1; rebuild();
            }).bounds((box.viewportWidth() - w) / 2, box.confirmTop() + gap, w, box.buttonHeight()).build());
            return;
        }
        if (power() == 0) { row(POWERS, y, Net.CHOOSE, null); return; }
        Component[] modes = switch (power()) {
            case 1 -> BLAST_MODES;
            case 2 -> PUSH_MODES;
            default -> RECORD_TYPES;
        };
        row(modes, y, Net.MODE, "mode");
        Component[] routes = power() == 3 ? RECORD_ROUTES : ROUTES;
        row(ClientMain.selfDestructSelected() ? SELF_ONLY : routes, y + gap, Net.ROUTE, "route");
        Component[] strengths = new Component[tier() + 1];
        for (int i = 0; i < strengths.length; i++) strengths[i] = translatable("conceptpowers.menu.strength", i + 1);
        row(strengths, y + gap * 2, Net.STRENGTH, "strength");
        Component label = switch (power()) {
            case 1 -> translatable("conceptpowers.menu.terrain", onOff(ClientMain.data.getBooleanOr("terrain", false)));
            case 2 -> translatable("conceptpowers.menu.brake");
            default -> translatable("conceptpowers.menu.attack", onOff(ClientMain.data.getBooleanOr("attackRestore", false)));
        };
        int w = box.secondaryWidth();
        addRenderableWidget(Button.builder(label, b -> {
            ClientNet.action(Net.SECONDARY, 0);
            if (power() != 2) {
                String key = power() == 1 ? "terrain" : "attackRestore";
                ClientMain.data.putBoolean(key, !ClientMain.data.getBooleanOr(key, false));
            }
            rebuild();
        }).bounds((box.viewportWidth() - w) / 2, y + gap * 3, w, box.buttonHeight()).build());
    }

    private static Component onOff(boolean enabled) {
        return translatable(enabled ? "conceptpowers.menu.on" : "conceptpowers.menu.off");
    }

    private void drawMenuBackground(GuiGraphicsExtractor g) {
        PowerMenuLayout box = layout();
        double elapsed = Math.max(0, (System.nanoTime() - openedAt) / 1_000_000_000.0);
        PowerMenuEffects.Bounds self = selfButton == null ? null : new PowerMenuEffects.Bounds(
            selfButton.getX(), selfButton.getY(), selfButton.getX() + selfButton.getWidth(), selfButton.getY() + selfButton.getHeight());
        var settings = new PowerMenuEffects.Settings(power(), tier(), ClientMain.data.getIntOr("mode", 0),
            hoveredStrength >= 0 ? hoveredStrength : ClientMain.data.getIntOr("strength", 0),
            ClientMain.data.getBooleanOr("terrain", false), PowerMenuBackdrop.reducedMotion, frameOpacity);
        PowerMenuBackdrop.draw(g, box, self, settings, elapsed,
            (System.nanoTime() - modeStartedAt) / 1_000_000_000.0);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        if (displayedPower != power() || displayedTier != tier() || displayedMode != ClientMain.data.getIntOr("mode", 0)
                || displayedRoute != ClientMain.data.getIntOr("route", 0)) {
            if (displayedPower != power()) pendingCategory = -1;
            rebuild();
        }
        PowerMenuLayout box = layout();
        int logicalX = (int)Math.floor(mouseX / box.scale()), logicalY = (int)Math.floor(mouseY / box.scale());
        hoveredStrength = -1;
        for (var entry : strengthButtons.entrySet())
            if (entry.getKey().isMouseOver(logicalX, logicalY)) hoveredStrength = entry.getValue();
        frameOpacity = PowerMenuEffects.smooth(0, .15, (System.nanoTime() - openedAt) / 1_000_000_000.0);
        renderContent(g, logicalX, logicalY, partial);
        renderProgressTooltip(g, box, logicalX, logicalY, mouseX, mouseY);
    }

    void renderFadeOut(GuiGraphicsExtractor g, float partial, double opacity) {
        frameOpacity = opacity; hoveredStrength = -1;
        renderContent(g, -999, -999, partial);
    }

    @Override public void removed() {
        PowerMenuBackdrop.closed(this, frameOpacity);
        super.removed();
    }

    private void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        // Minecraft's font treats alpha 0..3 as opaque; skip that tiny transition tail.
        if (frameOpacity <= .02) return;
        PowerMenuLayout box = layout();
        // Dim the live world before drawing the approved effects and crisp controls.
        // A full-screen neutral veil keeps this an overlay rather than a separate window.
        g.fill(0, 0, width, height, ink(0x78333333));
        g.pose().pushMatrix();
        g.pose().scale((float)box.scale(), (float)box.scale());
        drawMenuBackground(g);
        for (var child : children()) if (child instanceof AbstractWidget widget) widget.setAlpha((float)frameOpacity);
        super.extractRenderState(g, mouseX, mouseY, partial);
        Component name = power() == 0 ? getTitle() : POWERS[power() - 1];
        g.centeredText(font, translatable("conceptpowers.menu.title", name, ClientMain.PREPARE.getTranslatedKeyMessage()),
            box.viewportWidth() / 2, box.titleY(), ink(0xFFFFFFFF));
        renderProgress(g, box);
        if (pendingCategory >= 0) {
            int y = box.buttonTop();
            for (Component line : List.of(translatable("conceptpowers.menu.switch_warning", RECORD_TYPES[pendingCategory]),
                    translatable("conceptpowers.menu.switch_bottles", ClientMain.PREPARE.getTranslatedKeyMessage()))) {
                for (FormattedCharSequence wrapped : font.split(line, box.contentRight() - box.contentLeft())) {
                    g.text(font, wrapped, box.contentLeft(), y, ink(0xFFFFCC77), true); y += 12;
                }
                y += 2;
            }
        } else if (power() > 0) {
            g.centeredText(font, translatable(power() == 3 ? "conceptpowers.menu.hint_records" : "conceptpowers.menu.hint_modes"),
                box.viewportWidth() / 2, box.hintY(), ink(0xFFCFDAE2));
            renderDetails(g, box);
        }
        g.pose().popMatrix();
    }

    private TierProgress progress() {
        if (!ClientMain.data.getLong("xp").isPresent() || !ClientMain.data.getLong("tierXpStart").isPresent()
                || !ClientMain.data.getLong("tierXpNext").isPresent()) return TierProgress.unavailable();
        return TierProgress.of(ClientMain.data.getLongOr("xp", 0L), ClientMain.data.getLongOr("tierXpStart", 0L),
            ClientMain.data.getLongOr("tierXpNext", 0L), tier());
    }

    private static String number(long value) {
        return value >= 1_000_000_000_000L ? String.format(Locale.ROOT, "%.2e", (double)value)
            : String.format(Locale.ROOT, "%,d", value);
    }

    private void renderProgress(GuiGraphicsExtractor g, PowerMenuLayout box) {
        TierProgress progress = progress();
        int left = box.contentLeft(), right = box.contentRight(), y = box.xpBarY(), height = box.xpBarHeight();
        Component label = tier() == 4
            ? translatable(progress.maxed() ? "conceptpowers.menu.tier_max" : "conceptpowers.menu.tier", tier() + 1)
            : translatable("conceptpowers.menu.tier_next", tier() + 1, tier() + 2);
        Component remaining = !progress.available() ? translatable("conceptpowers.menu.xp_sync")
            : progress.maxed() ? translatable("conceptpowers.menu.xp_max")
            : translatable("conceptpowers.menu.xp_remaining", number(progress.remaining()));
        g.text(font, label, left, box.xpLabelY(), ink(0xFFEAF3F5), true);
        g.text(font, remaining, right - font.width(remaining), box.xpLabelY(), ink(COLORS[power()]), true);
        g.fill(left, y, right, y + height, ink(0xB04F5D6A));
        g.fill(left + 1, y + 1, right - 1, y + height - 1, ink(0xDF101820));
        int amount = (int)Math.floor((right - left - 2) * progress.fraction());
        if (amount > 0) {
            g.fill(left + 1, y + 1, left + 1 + amount, y + height - 1, ink(COLORS[power()]));
            g.fill(left + 1, y + height - 2, left + 1 + amount, y + height - 1, ink(0x50202A31));
            g.fill(left + amount, y + 1, left + amount + 1, y + height - 2, ink(0xFFF5E4BE));
        }
    }

    private void renderProgressTooltip(GuiGraphicsExtractor g, PowerMenuLayout box, int mouseX, int mouseY, int realX, int realY) {
        if (mouseX < box.contentLeft() || mouseX >= box.contentRight()
                || mouseY < box.xpLabelY() || mouseY >= box.xpBarY() + box.xpBarHeight()) return;
        TierProgress progress = progress();
        if (!progress.available()) return;
        List<Component> lines = new ArrayList<>();
        lines.add(translatable("conceptpowers.menu.xp_total", String.format(Locale.ROOT, "%,d", ClientMain.data.getLongOr("xp", 0L))));
        if (!progress.maxed()) {
            lines.add(translatable("conceptpowers.menu.xp_in_tier", String.format(Locale.ROOT, "%,d", progress.earned()),
                String.format(Locale.ROOT, "%,d", progress.required())));
            lines.add(translatable("conceptpowers.menu.xp_to_next", String.format(Locale.ROOT, "%,d", progress.remaining())));
        }
        lines.add(translatable("conceptpowers.menu.xp_spending"));
        g.setComponentTooltipForNextFrame(font, lines, realX, realY);
    }

    private void renderDetails(GuiGraphicsExtractor g, PowerMenuLayout box) {
        int left = box.contentLeft(), right = box.contentRight(), top = box.detailsTop(), bottom = box.detailsBottom();
        if (bottom <= top) return;
        ArrayList<FormattedCharSequence> lines = new ArrayList<>();
        for (Component line : AbilityHud.details()) lines.addAll(font.split(line, Math.max(40, right - left - 8)));
        int lineAdvance = Math.max(12, font.lineHeight + 3), visibleHeight = bottom - top;
        int visibleLines = visibleHeight / lineAdvance;
        if (visibleLines == 0) return;
        maxDetailScroll = Math.max(0, lines.size() - visibleLines);
        detailScroll = Mth.clamp(detailScroll, 0, maxDetailScroll);
        // The extractor applies the current menu transform to the scissor rectangle.
        g.enableScissor(left, top, right, bottom);
        int end = Math.min(lines.size(), detailScroll + visibleLines);
        for (int i = detailScroll; i < end; i++)
            g.text(font, lines.get(i), left, top + (i - detailScroll) * lineAdvance,
                ink(i < 2 ? 0xFFEAF3F5 : 0xFFC1CFD8), true);
        g.disableScissor();
        if (maxDetailScroll > 0) {
            g.fill(right - 2, top, right, bottom, ink(0x50465765));
            int thumb = Math.min(visibleHeight, Math.max(8, visibleHeight * visibleLines / lines.size()));
            int thumbY = top + (visibleHeight - thumb) * detailScroll / maxDetailScroll;
            g.fill(right - 2, thumbY, right, thumbY + thumb, ink(0xB0B3C1CB));
            g.text(font, translatable("conceptpowers.menu.scroll", detailScroll + 1, end, lines.size()),
                left, box.detailsHintY(), ink(0xFFC1CFD8), true);
        }
    }

    @Override protected boolean scrollDetails(double mouseX, double mouseY, double scrollY) {
        PowerMenuLayout box = layout();
        mouseX /= box.scale(); mouseY /= box.scale();
        if (power() > 0 && pendingCategory < 0 && mouseX >= box.contentLeft() && mouseX < box.contentRight()
                && mouseY >= box.detailsTop() - 2 && mouseY < box.detailsHintY() + font.lineHeight
                && maxDetailScroll > 0 && scrollY != 0) {
            int step = (int)Math.copySign(Math.max(1, Math.round(Math.abs(scrollY))), scrollY);
            detailScroll = Mth.clamp(detailScroll - step, 0, maxDetailScroll); return true;
        }
        return false;
    }
    private MouseButtonEvent logical(MouseButtonEvent event) {
        double scale = layout().scale();
        return new MouseButtonEvent(event.x() / scale, event.y() / scale, event.buttonInfo());
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return super.mouseClicked(logical(event), doubleClick);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        return super.mouseReleased(logical(event));
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        double scale = layout().scale();
        return super.mouseDragged(logical(event), dx / scale, dy / scale);
    }
    @Override public void mouseMoved(double x, double y) {
        double scale = layout().scale(); super.mouseMoved(x / scale, y / scale);
    }
    @Override public boolean isPauseScreen() { return false; }
}
