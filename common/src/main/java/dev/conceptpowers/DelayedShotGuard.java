package dev.conceptpowers;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A retired action may still have scheduled projectiles that have not been born yet.
 * Without an exact native invocation scope, those births cannot be distinguished from
 * a newer action by player, weapon or proximity alone. Keep one deadline per owner.
 */
public final class DelayedShotGuard {
    private final Map<UUID, Long> retired = new HashMap<>();

    /**
     * Supply the retired window's already-fixed deadline. This method deliberately has
     * no current-time argument: observing a candidate must never renew the ambiguity.
     */
    public void retire(UUID owner, long expiresAt) {
        Objects.requireNonNull(owner, "owner");
        if (expiresAt < 0) throw new IllegalArgumentException("retired deadline must be nonnegative");
        retired.merge(owner, expiresAt, Math::max);
    }

    /** Exact invocation provenance may bypass this guard; a proximity guess may not. */
    public boolean ambiguous(UUID owner, long now) {
        Long deadline = retired.get(owner);
        return deadline != null && now <= deadline;
    }

    /** Deadline ticks are inclusive, matching VolleyWindow. */
    public void expire(long now) {
        retired.values().removeIf(deadline -> now > deadline);
    }

    public int size() { return retired.size(); }
    public long expiresAt(UUID owner) { return retired.getOrDefault(owner, -1L); }

    /**
     * Explicit administrative removal only. Do not call for logout, death, clone or
     * re-login: a scheduled old task may survive those events and retain the same UUID.
     */
    public void removeOwner(UUID owner) { retired.remove(owner); }

    /** Appropriate when the server, and therefore all its delayed tasks, has stopped. */
    public void clear() { retired.clear(); }
}
