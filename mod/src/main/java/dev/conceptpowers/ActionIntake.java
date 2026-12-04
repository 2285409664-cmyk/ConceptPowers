package dev.conceptpowers;

import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;

/** Admit client input before scheduling any game-thread work. The game thread replenishes each tick. */
final class ActionIntake {
    private static final int MAX_ACTIONS = 12;
    private static final WeakHashMap<ServerPlayer, ActionIntake> players = new WeakHashMap<>();
    private int remaining = MAX_ACTIONS;
    private int releases;

    static synchronized boolean accept(ServerPlayer player, int action) {
        if (action < Net.CAST_ON || action > Net.LAST_ACTION) return false;
        ActionIntake budget = players.computeIfAbsent(player, ignored -> new ActionIntake());
        if (budget.remaining > 0) {
            budget.remaining--;
            return true;
        }
        // Even after a burst, let a key-up release the last accepted press.
        if (action != Net.CAST_OFF && action != Net.LIGHT_CANCEL && action != Net.ROCKET_RELEASE) return false;
        int flag = 1 << action;
        if ((budget.releases & flag) != 0) return false;
        budget.releases |= flag;
        return true;
    }

    static synchronized void nextTick(ServerPlayer player) {
        players.remove(player);
    }
}
