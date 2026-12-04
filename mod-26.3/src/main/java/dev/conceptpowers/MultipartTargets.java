package dev.conceptpowers;

import net.minecraft.core.UUIDUtil;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.entity.PartEntity;

/** Standard NeoForge multipart identity. Never searches world entities or guesses owner fields. */
public final class MultipartTargets {
    private static final int MAX_DEPTH = 16, MAX_PARTS = 256;
    private record Located(Entity entity, int[] path) {}

    private MultipartTargets() {}

    /** Null signals a malformed parent chain; ordinary entities pass through unchanged. */
    public static Entity root(Entity target) {
        for (int depth = 0; target instanceof PartEntity<?> part; depth++) {
            Entity parent = part.getParent();
            if (depth >= MAX_DEPTH || parent == null || parent == target || parent.level() != target.level()) return null;
            target = parent;
        }
        return target;
    }

    /** Zero-sized retired segments are inactive; invisibility alone does not detach a live part. */
    public static boolean activePart(Entity entity) {
        if (!(entity instanceof PartEntity<?>) || entity.isRemoved()) return false;
        var box = entity.getBoundingBox();
        return box.getXsize() > 0 && box.getYsize() > 0 && box.getZsize() > 0;
    }

    /** Server-side binding. Part UUIDs are local identities and are never sent to client renderers. */
    public static CompoundTag capture(Entity hit) {
        CompoundTag result = new CompoundTag();
        Entity owner = root(hit);
        if (owner == null || owner == hit || !activePart(hit)) return result;
        Located located = find(owner, candidate -> candidate == hit);
        if (located != null) {
            result.putIntArray("path", located.path());
            result.putInt("id", hit.getId());
            result.store("uuid", UUIDUtil.CODEC, hit.getUUID());
        }
        return result;
    }

    /**
     * Resolve only inside this parent's bounded part tree. Reordering preserves identity;
     * replacement or deactivation clears the binding instead of attaching to another limb.
     */
    public static Entity resolve(Entity owner, CompoundTag binding) {
        if (owner == null || binding == null) return owner;
        UUID uuid = binding.read("uuid", UUIDUtil.CODEC).orElse(null);
        if (uuid == null) return owner;
        if (root(owner) != owner || !binding.contains("id")) { clear(binding); return owner; }
        Predicate<Entity> matches = candidate -> candidate.getUUID().equals(uuid);
        int[] path = binding.getIntArray("path").orElseGet(() -> new int[0]);
        Entity candidate = owner;
        if (path.length == 0 || path.length > MAX_DEPTH) candidate = null;
        else for (int index : path) {
            PartEntity<?>[] parts = candidate.getParts();
            if (parts == null || index < 0 || index >= parts.length || parts[index] == null) { candidate = null; break; }
            candidate = parts[index];
            if (!activePart(candidate) || root(candidate) != owner) { candidate = null; break; }
        }
        if (candidate != null && matches.test(candidate)) {
            binding.putInt("id", candidate.getId());
            return candidate;
        }
        Located found = find(owner, matches);
        if (found != null) {
            binding.putIntArray("path", found.path());
            binding.putInt("id", found.entity().getId());
            return found.entity();
        }
        clear(binding);
        return owner;
    }

    private static void clear(CompoundTag binding) {
        binding.remove("path");binding.remove("id");binding.remove("uuid");
    }

    private static Located find(Entity owner, Predicate<Entity> matches) {
        var queue = new ArrayDeque<Located>();
        Set<Entity> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        queue.add(new Located(owner, new int[0]));seen.add(owner);
        int examined = 0;
        while (!queue.isEmpty() && examined < MAX_PARTS) {
            Located current = queue.removeFirst();
            if (current.path().length >= MAX_DEPTH) continue;
            PartEntity<?>[] parts = current.entity().getParts();
            if (parts == null) continue;
            for (int index = 0; index < parts.length && examined++ < MAX_PARTS; index++) {
                PartEntity<?> part = parts[index];
                if (part == null || !seen.add(part) || !activePart(part) || root(part) != owner) continue;
                int[] path = Arrays.copyOf(current.path(), current.path().length + 1);
                path[path.length - 1] = index;
                if (matches.test(part)) return new Located(part, path);
                queue.addLast(new Located(part, path));
            }
        }
        return null;
    }
}
