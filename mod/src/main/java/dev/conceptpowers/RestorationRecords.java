package dev.conceptpowers;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Per-caster snapshot stacks, target bindings, expiry and owner-visible previews. */
final class RestorationRecords {
    private static final String RECORDS = "records";
    private static final String RESTORE_TARGET = "restoreTarget";
    private static final String RESTORE_TARGET_NAME = "restoreTargetName";
    private static final String LIFE = "conceptpowersLife";
    private static final long LIFETIME = 24_000;
    private static final int RECORD_REFILL_TICKS = 2;
    private static final int RECORD_BURST = 128;
    private static final String RECORD_READY_AT = "recordRefillAt";

    private RestorationRecords() {}

    private static UUID life(Entity target) {
        CompoundTag tag = target.getPersistentData();
        if (!tag.hasUUID(LIFE)) tag.putUUID(LIFE, UUID.randomUUID());
        return tag.getUUID(LIFE);
    }

    private static ListTag writableStack(ServerPlayer player, Entity target) {
        CompoundTag state = State.of(player).tag();
        if (!state.contains(RECORDS, Tag.TAG_COMPOUND)) state.put(RECORDS, new CompoundTag());
        CompoundTag records = state.getCompound(RECORDS);
        String id = target.getUUID().toString();
        if (!records.contains(id, Tag.TAG_LIST)) records.put(id, new ListTag());
        return records.getList(id, Tag.TAG_COMPOUND);
    }

    private static ListTag readStack(ServerPlayer player, Entity target) {
        return State.of(player).tag().getCompound(RECORDS).getList(target.getStringUUID(), Tag.TAG_COMPOUND);
    }

    private static void forgetEmptyStack(ServerPlayer player, Entity target, ListTag stack) {
        if (!stack.isEmpty()) return;
        CompoundTag state = State.of(player).tag();
        CompoundTag records = state.getCompound(RECORDS);
        if (records.get(target.getStringUUID()) == stack) records.remove(target.getStringUUID());
        if (records.isEmpty()) state.remove(RECORDS);
    }

    static boolean hasRecords(ServerPlayer player) {
        CompoundTag records = State.of(player).tag().getCompound(RECORDS);
        long now = State.now(player);
        for (String id : records.getAllKeys()) {
            ListTag stack = records.getList(id, Tag.TAG_COMPOUND);
            if (!stack.isEmpty() && stack.getCompound(stack.size() - 1).getLong("expires") > now) return true;
        }
        return false;
    }

    static boolean valid(ServerPlayer player, Entity target, CompoundTag snapshot) {
        return target.isAlive() && snapshot.hasUUID("target") && snapshot.hasUUID("life")
            && target.getUUID().equals(snapshot.getUUID("target"))
            && life(target).equals(snapshot.getUUID("life"))
            && State.now(player) < snapshot.getLong("expires");
    }

    private static CompoundTag top(ServerPlayer player, Entity target, ListTag records) {
        while (!records.isEmpty()) {
            CompoundTag last = records.getCompound(records.size() - 1);
            if (valid(player, target, last)) return last;
            records.remove(records.size() - 1);
        }
        return null;
    }

    static boolean supportsRecord(Entity target, int category) {
        return (category != 0 || target instanceof LivingEntity) && (category != 1 || target instanceof Player);
    }

    static CompoundTag snapshot(ServerPlayer player, Entity target, int category) {
        CompoundTag saved = new CompoundTag();
        saved.putUUID("target", target.getUUID());
        saved.putUUID("life", life(target));
        RecordNames.write(saved, target);
        saved.putInt("category", category);
        saved.putLong("expires", State.now(player) + LIFETIME);
        saved.putString("dimension", target.level().dimension().location().toString());
        if (category == 0) saved.putFloat("value", ((LivingEntity) target).getHealth());
        if (category == 1) saved.putInt("value", ((Player) target).getFoodData().getFoodLevel());
        if (category == 2) {
            saved.putDouble("x", target.getX());
            saved.putDouble("y", target.getY());
            saved.putDouble("z", target.getZ());
        }
        return saved;
    }

    static void saveRecord(ServerPlayer player, Entity target, CompoundTag saved) {
        ListTag records = writableStack(player, target);
        top(player, target, records);
        records.add(saved);
        bindRestoreTarget(player, target);
        State.of(player).used();
        RootServices.msg(player, "message.conceptpowers.restoration.saved", target.getName(), records.size());
    }

    // One shared recording budget covers every target and contact route, including a whole volley.
    // Persist the refill time so a reconnect, dimension change or category change cannot refill it.
    static boolean allowRecord(ServerPlayer player) {
        CompoundTag tag = State.of(player).tag();
        long now = State.now(player);
        long latest = now + RECORD_BURST * RECORD_REFILL_TICKS;
        long readyAt = Math.max(now, tag.getLong(RECORD_READY_AT));
        if (readyAt > latest - RECORD_REFILL_TICKS) {
            if (readyAt > latest) tag.putLong(RECORD_READY_AT, latest);
            long notice = tag.getLong("recordNoticeAt");
            if (notice <= now || notice > now + 20) {
                tag.putLong("recordNoticeAt", now + 20);
                RootServices.msg(player, "message.conceptpowers.restoration.record_rate");
            }
            return false;
        }
        tag.putLong(RECORD_READY_AT, readyAt + RECORD_REFILL_TICKS);
        return true;
    }

    static void bindRestoreTarget(ServerPlayer player, Entity target) {
        CompoundTag tag = State.of(player).tag();
        tag.putUUID(RESTORE_TARGET, target.getUUID());
        CompoundTag name = new CompoundTag();
        RecordNames.write(name, target);
        tag.put(RESTORE_TARGET_NAME, name);
    }

    /** Shared by the cast and HUD: no raycast, contact check, or silent fallback to another entity. */
    static Entity restoreTarget(ServerPlayer player) {
        CompoundTag tag = State.of(player).tag();
        if (player.isShiftKeyDown() || tag.getInt("route") == 0) return player;
        return tag.hasUUID(RESTORE_TARGET) ? MultipartTargets.root(player.serverLevel().getEntity(tag.getUUID(RESTORE_TARGET))) : null;
    }

    private static int firstUnexpired(ListTag records, long now) {
        int low = 0;
        int high = records.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (records.getCompound(middle).getLong("expires") <= now) low = middle + 1;
            else high = middle;
        }
        return low;
    }

    static void pruneExpired(ServerPlayer player) {
        CompoundTag state = State.of(player).tag();
        CompoundTag records = state.getCompound(RECORDS);
        long now = State.now(player);
        for (String target : new ArrayList<>(records.getAllKeys())) {
            ListTag stack = records.getList(target, Tag.TAG_COMPOUND);
            if (stack.isEmpty() || stack.getCompound(stack.size() - 1).getLong("expires") <= now) {
                records.remove(target);
            } else if (stack.getCompound(0).getLong("expires") <= now) {
                int first = firstUnexpired(stack, now);
                ListTag remaining = new ListTag();
                for (int i = first; i < stack.size(); i++) remaining.add(stack.get(i));
                records.put(target, remaining);
            }
        }
        if (records.isEmpty()) state.remove(RECORDS);
    }

    static CompoundTag positionMarkers(ServerPlayer player) {
        CompoundTag result = new CompoundTag();
        ListTag markers = new ListTag();
        result.put("markers", markers);
        result.putInt("count", 0);
        if (!RestorationService.enabled(player)) return result;
        State state = State.of(player);
        if (state.mode() != 2) return result;
        Entity target = restoreTarget(player);
        if (target == null || !target.isAlive()) return result;
        ListTag records = readStack(player, target);
        if (records.isEmpty()) return result;
        CompoundTag newest = records.getCompound(records.size() - 1);
        if (newest.getInt("category") != 2 || !valid(player, target, newest)) return result;
        long now = State.now(player);
        int first = firstUnexpired(records, now);
        result.putInt("count", records.size() - first);
        String dimension = player.level().dimension().location().toString();
        PositionMarkerSelection.Selection selection = PositionMarkerSelection.select(records.size(), first, dimension, index -> {
            CompoundTag saved = records.getCompound(index);
            double x = saved.getDouble("x"), y = saved.getDouble("y"), z = saved.getDouble("z");
            double distance = target.position().distanceTo(new Vec3(x, y, z));
            boolean eligible = saved.getInt("category") == 2 && valid(player, target, saved)
                && saved.contains("x", Tag.TAG_ANY_NUMERIC) && saved.contains("y", Tag.TAG_ANY_NUMERIC)
                && saved.contains("z", Tag.TAG_ANY_NUMERIC);
            return new PositionMarkerSelection.Point(x, y, z, saved.getString("dimension"),
                saved.getLong("expires") - now,
                Double.isFinite(distance) && distance <= Balance.POSITION_RANGE[state.tier()], eligible);
        });
        for (PositionMarkerSelection.Marker selected : selection.markers()) {
            PositionMarkerSelection.Point point = selected.point();
            CompoundTag marker = new CompoundTag();
            marker.putDouble("x", point.x());
            marker.putDouble("y", point.y());
            marker.putDouble("z", point.z());
            marker.putString("dimension", point.dimension());
            marker.putLong("remaining", point.remaining());
            marker.putBoolean("primary", selected.order() == 1);
            marker.putBoolean("inRange", point.inRange());
            marker.putInt("count", selected.count());
            markers.add(marker);
        }
        return result;
    }

    static CompoundTag preview(ServerPlayer player) {
        CompoundTag result = new CompoundTag();
        result.putInt("count", 0);
        if (!RestorationService.enabled(player)) return result;
        Entity target = restoreTarget(player);
        State state = State.of(player);
        if (target == null) {
            if (state.tag().contains(RESTORE_TARGET_NAME, Tag.TAG_COMPOUND)) {
                result.merge(state.tag().getCompound(RESTORE_TARGET_NAME));
            } else {
                // Beta 1 stored the bound target name as plain text.
                result.putString("name", state.tag().getString(RESTORE_TARGET_NAME));
            }
            result.putBoolean("available", false);
            return result;
        }
        RecordNames.write(result, target);
        result.putBoolean("available", true);
        ListTag records = readStack(player, target);
        if (records.isEmpty()) return result;
        CompoundTag saved = records.getCompound(records.size() - 1);
        if (!valid(player, target, saved)) return result;
        // Records are appended with monotonically increasing expiry times. Binary search excludes
        // old entries without traversing the whole stack during every HUD synchronization.
        long now = State.now(player);
        int low = firstUnexpired(records, now);
        int category = saved.getInt("category");
        result.putInt("count", records.size() - low);
        result.putInt("category", category);
        result.putLong("expires", saved.getLong("expires"));
        result.putLong("remaining", saved.getLong("expires") - now);
        if (category == 0 && target instanceof LivingEntity living) {
            float maximum = living.getMaxHealth();
            if (!(maximum > 0) || !Float.isFinite(maximum)) return result;
            float value = Mth.clamp(saved.getFloat("value"), 0, maximum);
            result.putDouble("value", value);
            result.putDouble("delta", value - living.getHealth());
            result.putDouble("cost", state.cap() * Balance.HEALTH_FRACTION[state.tier()]
                * Math.abs(value - living.getHealth()) / maximum);
        } else if (category == 1 && target instanceof Player hungry) {
            int value = Mth.clamp(saved.getInt("value"), 0, 20);
            result.putDouble("value", value);
            result.putDouble("delta", value - hungry.getFoodData().getFoodLevel());
            result.putDouble("cost", Balance.HUNGER_COST * Math.abs(value - hungry.getFoodData().getFoodLevel()) / 20.0);
        } else if (category == 2) {
            Vec3 point = new Vec3(saved.getDouble("x"), saved.getDouble("y"), saved.getDouble("z"));
            double distance = target.position().distanceTo(point);
            result.putDouble("x", point.x);
            result.putDouble("y", point.y);
            result.putDouble("z", point.z);
            result.putDouble("distance", distance);
            result.putDouble("cost", Balance.POSITION_BASE + Math.ceil(distance * Balance.POSITION_PER_BLOCK));
            result.putBoolean("inRange", distance <= Balance.POSITION_RANGE[state.tier()]
                && target.level().dimension().location().toString().equals(saved.getString("dimension")));
        }
        return result;
    }

    static CompoundTag latest(ServerPlayer player, Entity target) {
        ListTag stack = readStack(player, target);
        CompoundTag latest = top(player, target, stack);
        if (latest == null) forgetEmptyStack(player, target, stack);
        return latest;
    }

    static void consume(ServerPlayer player, Entity target, CompoundTag used) {
        ListTag stack = readStack(player, target);
        // Usually the first comparison succeeds. A nested game callback may have pushed another record.
        for (int i = stack.size() - 1; i >= 0; i--) {
            if (stack.get(i) == used) {
                stack.remove(i);
                break;
            }
        }
        forgetEmptyStack(player, target, stack);
    }

    static void clear(CompoundTag state) {
        state.remove(RECORDS);
        state.remove(RESTORE_TARGET);
        state.remove(RESTORE_TARGET_NAME);
    }

    static boolean hasBoundTarget(ServerPlayer player) {
        return State.of(player).tag().hasUUID(RESTORE_TARGET);
    }

    static void copyLife(Entity original, Entity replacement, boolean died) {
        if (died) replacement.getPersistentData().putUUID(LIFE, UUID.randomUUID());
        else if (original.getPersistentData().hasUUID(LIFE))
            replacement.getPersistentData().putUUID(LIFE, original.getPersistentData().getUUID(LIFE));
    }
}
