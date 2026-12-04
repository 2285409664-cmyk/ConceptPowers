package dev.conceptpowers;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Bounded, server-thread shot bookkeeping. Attribution belongs to the caller. */
public final class VolleyWindow {
    public static final int DELAY_TICKS = 40;
    public static final int MAX_PROJECTILES = 64;

    private VolleyWindow() {}

    /**
     * A use may keep its window alive until release. Release fixes one final deadline;
     * admissions and claims never extend it. The deadline tick itself is inclusive.
     */
    public static final class Session {
        private final long token;
        private final long startTick;
        private final int maxCount;
        private final Set<UUID> members = new HashSet<>();
        private final Map<String, Set<UUID>> claims = new HashMap<>();
        private long lastTick;
        private long expiresAt;
        private boolean released;
        private boolean closed;

        public Session(long token, long startTick) {
            this(token, startTick, MAX_PROJECTILES);
        }

        public Session(long token, long startTick, int maxCount) {
            if (token <= 0) throw new IllegalArgumentException("shot token must be positive");
            if (startTick < 0) throw new IllegalArgumentException("start tick must be nonnegative");
            if (maxCount <= 0) throw new IllegalArgumentException("projectile limit must be positive");
            this.token = token;
            this.startTick = startTick;
            this.maxCount = Math.min(MAX_PROJECTILES, maxCount);
            this.lastTick = startTick;
            this.expiresAt = deadline(startTick);
        }

        public long token() { return token; }
        public long startTick() { return startTick; }
        public long expiresAt() { return expiresAt; }
        public int maxCount() { return maxCount; }
        public int size() { return members.size(); }
        public boolean released() { return released; }
        public boolean isClosed() { return closed; }
        public boolean contains(UUID projectile) { return members.contains(projectile); }

        /** A backwards timestamp cannot renew, admit to, or claim from this session. */
        public boolean valid(long now) {
            if (closed || now < lastTick) return false;
            lastTick = now;
            if (now > expiresAt) {
                closed = true;
                return false;
            }
            return true;
        }

        /** Call only while the original use is still in progress. Cannot revive an expired use. */
        public boolean refresh(long now) {
            if (!valid(now) || released) return false;
            expiresAt = deadline(now);
            return true;
        }

        /** Duplicate Stop/ArrowLoose notifications cannot extend a released shot's lifetime. */
        public boolean release(long now) {
            if (!valid(now) || released) return false;
            released = true;
            expiresAt = deadline(now);
            return true;
        }

        public void close() { closed = true; }

        /** The same physical projectile is admitted only once, across every delivery path. */
        public boolean admit(UUID projectile, long now) {
            return projectile != null && valid(now) && members.size() < maxCount && members.add(projectile);
        }

        /** Each channel can handle each admitted projectile once; channels do not consume each other. */
        public boolean claim(UUID projectile, String channel, long now) {
            if (projectile == null || channel == null || channel.isBlank()
                    || !valid(now) || !members.contains(projectile)) return false;
            return claims.computeIfAbsent(channel, ignored -> new HashSet<>()).add(projectile);
        }

        private static long deadline(long now) {
            return now > Long.MAX_VALUE - DELAY_TICKS ? Long.MAX_VALUE : now + DELAY_TICKS;
        }
    }
}
