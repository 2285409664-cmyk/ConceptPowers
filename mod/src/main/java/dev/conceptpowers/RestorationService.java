package dev.conceptpowers;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** Server-authoritative snapshots, including intentionally permitted hostile health rewinds. */
public final class RestorationService {
    static final String BOTTLE_RECORD = "memory";
    static final String THROWN_RECORD = "conceptpowersMemory";
    private final MemoryBottleActions bottles = new MemoryBottleActions();
    private static final String PENDING = "restorePending";
    private static final String PAYLOAD = "conceptpowersRestorePayload";

    static void clearServerState() {
        WeaponRestorationService.clearServerState();
    }

    static void clearPreparation(ServerPlayer player) {
        WeaponRestorationService.clear(player.getUUID());
    }

    static boolean enabled(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && State.of(player).power() == Power.RESTORATION;
    }

    private static Entity normalize(Entity target) {
        return MultipartTargets.root(target);
    }

    static boolean hasRecords(ServerPlayer player) {
        return RestorationRecords.hasRecords(player);
    }

    public static void setCategory(ServerPlayer player, int category) {
        if (!enabled(player) || category < 0 || category > 2) return;
        State state = State.of(player);
        if (state.mode() == category) return;
        ShotVolley.invalidate(player);
        state.tag().putInt("mode", category);
        RestorationRecords.clear(state.tag());
        state.tag().remove(PENDING);
        RootServices.msg(player, "message.conceptpowers.restoration.category_changed");
    }

    public static void record(ServerPlayer player) {
        if (!enabled(player)) return;
        if (State.of(player).tag().getInt("route") == 2 && !player.isShiftKeyDown()) {
            armRecord(player);
            return;
        }
        Entity target = normalize(Targeting.entity(player));
        if (target == null) {
            RootServices.msg(player, "message.conceptpowers.restoration.touch_required");
            return;
        }
        if (!MemoryBottleActions.tryFill(player, target)) recordTarget(player, target);
    }

    /** May also be called on a real weapon/projectile impact by the shared targeting service. */
    public static void recordTarget(ServerPlayer player, Entity target) {
        target = normalize(target);
        if (!enabled(player) || target == null || !target.isAlive()) return;
        int category = State.of(player).mode();
        if (!RestorationRecords.supportsRecord(target, category)) {
            RootServices.msg(player, "message.conceptpowers.restoration.unsupported_state");
            return;
        }
        if (RestorationRecords.allowRecord(player)) {
            CompoundTag saved = RestorationRecords.snapshot(player, target, category);
            RestorationRecords.saveRecord(player, target, saved);
        }
    }

    /** Only recording needs contact. R always resolves the explicitly bound record target. */
    public static void cast(ServerPlayer player) {
        if (!enabled(player)) return;
        Entity target = RestorationRecords.restoreTarget(player);
        if (target == null) {
            RootServices.msg(player, RestorationRecords.hasBoundTarget(player)
                ? "message.conceptpowers.restoration.target_unavailable"
                : "message.conceptpowers.restoration.no_target");
            return;
        }
        castTarget(player, target);
    }

    public static void castTarget(ServerPlayer player, Entity target) {
        target = normalize(target);
        if (!enabled(player) || target == null) return;
        CompoundTag saved = RestorationRecords.latest(player, target);
        if (saved == null) {
            RootServices.msg(player, "message.conceptpowers.restoration.no_record");
        } else if (restore(player, target, saved)) {
            RestorationRecords.consume(player, target, saved);
        }
    }

    public static boolean restoreBottle(ServerPlayer player, Entity target, CompoundTag itemData) {
        return enabled(player) && itemData.contains(BOTTLE_RECORD, Tag.TAG_COMPOUND)
            && restore(player, target, itemData.getCompound(BOTTLE_RECORD));
    }

    private static boolean restore(ServerPlayer caster, Entity target, CompoundTag saved) {
        target = normalize(target);
        if (target == null) return false;
        if (!RestorationRecords.valid(caster, target, saved)) {
            RootServices.msg(caster, "message.conceptpowers.restoration.expired");
            return false;
        }
        State state = State.of(caster);
        if (!caster.level().dimension().equals(target.level().dimension())) {
            RootServices.msg(caster, "message.conceptpowers.restoration.dimension");
            return false;
        }
        int category = saved.getInt("category");
        if (category == 0 && target instanceof LivingEntity living) {
            float maximum = living.getMaxHealth();
            if (!(maximum > 0) || !Float.isFinite(maximum)) return false;
            float value = Mth.clamp(saved.getFloat("value"), 0, maximum);
            if (!(value > 0) || !Float.isFinite(value)) return false;
            if (value < living.getHealth() && living instanceof ServerPlayer other
                    && !CombatPermissions.canAffectPlayer(caster, other)) {
                RootServices.msg(caster, "message.conceptpowers.restoration.protected_health");
                return false;
            }
            double fee = state.cap() * Balance.HEALTH_FRACTION[state.tier()]
                * Math.abs(value - living.getHealth()) / maximum;
            if (!pay(caster, fee)) return false;
            if (value < living.getHealth()) {
                living.setLastHurtByPlayer(caster);
                living.setLastHurtByMob(caster);
            }
            living.setHealth(value);
        } else if (category == 1 && target instanceof Player player) {
            // Vanilla exposes no maximum-hunger attribute. Pack-specific maxima need an adapter.
            int value = Mth.clamp(saved.getInt("value"), 0, 20);
            if (value < player.getFoodData().getFoodLevel() && player instanceof ServerPlayer other
                    && !CombatPermissions.canAffectPlayer(caster, other)) {
                RootServices.msg(caster, "message.conceptpowers.restoration.protected_hunger");
                return false;
            }
            if (!pay(caster, Balance.HUNGER_COST * Math.abs(value - player.getFoodData().getFoodLevel()) / 20.0)) return false;
            player.getFoodData().setFoodLevel(value);
        } else if (category == 2) {
            // Rewinding motion can interrupt a player even when the recorded position is identical.
            Entity root = target.getRootVehicle();
            if (!CombatPermissions.canMoveEntity(caster, root)) {
                RootServices.msg(caster, "message.conceptpowers.restoration.protected_position");
                return false;
            }
            if (!target.level().dimension().location().toString().equals(saved.getString("dimension"))) {
                RootServices.msg(caster, "message.conceptpowers.restoration.position_dimension");
                return false;
            }
            Vec3 point = new Vec3(saved.getDouble("x"), saved.getDouble("y"), saved.getDouble("z"));
            double distance = target.position().distanceTo(point);
            if (!Double.isFinite(distance) || distance > Balance.POSITION_RANGE[state.tier()]) {
                RootServices.msg(caster, "message.conceptpowers.restoration.out_of_range");
                return false;
            }
            if (!pay(caster, Balance.POSITION_BASE + Math.ceil(distance * Balance.POSITION_PER_BLOCK))) return false;
            rewindPosition(target, root, point);
        } else {
            RootServices.msg(caster, "message.conceptpowers.restoration.unsupported_record");
            return false;
        }
        RootServices.msg(caster, "message.conceptpowers.restoration.restored", target.getName());
        return true;
    }

    private static void rewindPosition(Entity target, Entity root, Vec3 point) {
        if (!root.isVehicle()) {
            if (target instanceof ServerPlayer player) {
                player.connection.teleport(point.x, point.y, point.z, player.getYRot(), player.getXRot());
            } else {
                target.teleportTo(point.x, point.y, point.z);
            }
            endMotion(target);
            return;
        }

        List<Entity> group = root.getSelfAndPassengers().toList();
        // Boarding or changing seats can precede the next riding tick. Ask each mount
        // for its actual seat placement, from the root down, before measuring the offset.
        group.forEach(RestorationService::positionInSeat);
        Vec3 offset = point.subtract(target.position());
        for (Entity member : group) {
            Vec3 destination = member == target ? point : member.position().add(offset);
            member.moveTo(destination, member.getYRot(), member.getXRot());
            endMotion(member);
            member.hasImpulse = true; // Let the tracker publish the root's new position this tick.
        }
        // The driver simulates the vehicle locally and ignores ordinary entity position packets.
        // Correct the vehicle before acknowledging each player's new seat.
        Net.rewindVehicle(root, group);
        if (root.getControllingPassenger() instanceof ServerPlayer driver) {
            driver.connection.send(new ClientboundMoveVehiclePacket(root));
        }
        for (Entity member : group) {
            if (member instanceof ServerPlayer player) {
                player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
                player.connection.resetPosition();
            }
        }
    }

    static void positionInSeat(Entity rider) {
        Entity mount = rider.getVehicle();
        if (mount == null) return;
        float yaw = rider.getYRot(), pitch = rider.getXRot(), head = rider.getYHeadRot();
        mount.positionRider(rider);
        rider.setYRot(yaw);
        rider.setXRot(pitch);
        rider.setYHeadRot(head);
    }

    private static void endMotion(Entity entity) {
        entity.setDeltaMovement(Vec3.ZERO);
        MomentumService.clearMotionEffects(entity);
        entity.fallDistance = 0;
        entity.hurtMarked = true;
        Net.motion(entity);
    }

    private static boolean pay(ServerPlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0) return false;
        if (State.of(player).spend(amount)) return true;
        RootServices.msg(player, "message.conceptpowers.restoration.energy_low");
        return false;
    }

    private static void armRecord(ServerPlayer player) {
        CompoundTag pending = new CompoundTag();
        pending.putInt("category", State.of(player).mode());
        pending.putLong("expires", State.now(player) + 200);
        pending.putUUID("caster", player.getUUID());
        State.of(player).tag().put(PENDING, pending);
        RootServices.msg(player, "message.conceptpowers.restoration.primed", Component.keybind("key.conceptpowers.cast"));
    }

    private static void deliver(ServerPlayer caster, Entity target, CompoundTag payload) {
        target = recordContact(caster, target, payload);
        if (target != null) recordTarget(caster, target);
    }

    private static Entity recordContact(ServerPlayer caster, Entity target, CompoundTag payload) {
        if (target == null || payload.getBoolean("cast") || !enabled(caster) || State.now(caster) >= payload.getLong("expires")
            || State.of(caster).mode() != payload.getInt("category")
            || !caster.level().dimension().equals(target.level().dimension())
            || caster.distanceToSqr(target) > Math.pow(Balance.RANGE[State.of(caster).tier()], 2)) return null;
        // Range belongs to the contacted limb; store the state of its parent.
        return normalize(target);
    }

    public static void attachLaunch(ServerPlayer caster, Projectile projectile, ShotVolley.Context shot) {
        if (enabled(caster) && shot.claim(projectile, "restoration"))
            projectile.getPersistentData().put(PAYLOAD, shot.recordPayload());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void payloadImpact(ProjectileImpactEvent event) {
        Projectile projectile = event.getProjectile();
        if (projectile.level().isClientSide || !projectile.getPersistentData().contains(PAYLOAD, Tag.TAG_COMPOUND)
            || event.getRayTraceResult().getType() == net.minecraft.world.phys.HitResult.Type.MISS) return;
        var server = projectile.getServer();
        if (server == null) return;
        CompoundTag payload = projectile.getPersistentData().getCompound(PAYLOAD);
        ServerPlayer caster = payloadCaster(projectile, payload);
        Entity hit = event.getRayTraceResult() instanceof EntityHitResult entityHit ? entityHit.getEntity() : null;
        Entity target = caster == null ? null : recordContact(caster, hit, payload);
        int category = payload.getInt("category");
        CompoundTag saved = target != null && target.isAlive() && RestorationRecords.supportsRecord(target, category)
            ? RestorationRecords.snapshot(caster, target, category) : null;
        // Capture before vanilla applies damage; only a final, accepted contact can spend the payload.
        server.tell(new net.minecraft.server.TickTask(server.getTickCount(), () -> {
            if (event.isCanceled() || projectile.getPersistentData().get(PAYLOAD) != payload) return;
            projectile.getPersistentData().remove(PAYLOAD);
            if (target == null || caster != payloadCaster(projectile, payload) || !enabled(caster)
                || State.of(caster).mode() != category) return;
            if (saved == null) {
                if (target.isAlive()) RootServices.msg(caster, "message.conceptpowers.restoration.unsupported_state");
                return;
            }
            if (RestorationRecords.valid(caster, target, saved) && RestorationRecords.allowRecord(caster)) {
                RestorationRecords.saveRecord(caster, target, saved);
            }
        }));
    }

    private static ServerPlayer payloadCaster(Projectile projectile, CompoundTag payload) {
        UUID caster = payload.hasUUID("caster") ? payload.getUUID("caster") : null;
        var server = projectile.getServer();
        if (caster == null || server == null) return null;
        Entity owner = projectile.getOwner();
        if (owner != null && !caster.equals(owner.getUUID())) return null;
        return server.getPlayerList().getPlayer(caster);
    }

    static void deliverProjectilePayload(Projectile projectile, Entity target) {
        CompoundTag payload = projectile.getPersistentData().getCompound(PAYLOAD);
        projectile.getPersistentData().remove(PAYLOAD);
        ServerPlayer caster = payloadCaster(projectile, payload);
        if (caster != null) deliver(caster, target, payload);
    }

    public static void toggleAttack(ServerPlayer player) {
        WeaponRestorationService.toggleAttack(player);
    }

    public static void tick(ServerPlayer player) {
        if (enabled(player) && player.tickCount % 200 == 0) RestorationRecords.pruneExpired(player);
        WeaponRestorationService.tick(player);
    }

    public static boolean bowReady(ServerPlayer player) {
        return WeaponRestorationService.view(player).bowReady();
    }

    public static boolean meleeReady(ServerPlayer player) {
        return WeaponRestorationService.view(player).meleeReady();
    }

    public static long preparationEpoch(ServerPlayer player) {
        return WeaponRestorationService.view(player).epoch();
    }

    public static int fullDrawTicks(ServerPlayer player) {
        return WeaponRestorationService.view(player).fullDrawTicks();
    }

    public static String chargeWeaponId(ServerPlayer player) {
        return WeaponRestorationService.view(player).weaponId();
    }

    public static boolean currentDrawMayRestore(ServerPlayer player) {
        return WeaponRestorationService.view(player).canRestoreDraw();
    }

    static void requestDrawPreview(ServerPlayer player, int id) {
        WeaponRestorationService.requestDrawPreview(player, id);
    }

    public static void emptySwing(ServerPlayer player) {
        WeaponRestorationService.emptySwing(player);
    }

    /**
     * Private-to-owner visual destinations for the same target that R will restore.
     * The stack remains unlimited; only its last 64 entries can produce at most three markers.
     */
    public static CompoundTag positionMarkers(ServerPlayer player) {
        return RestorationRecords.positionMarkers(player);
    }

    /** Bounded HUD summary. Never serialize or linearly scan the unlimited record stack. */
    public static CompoundTag preview(ServerPlayer player) {
        return RestorationRecords.preview(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void melee(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !enabled(player)) return;
        CompoundTag state = State.of(player).tag();
        if (state.contains(PENDING, Tag.TAG_COMPOUND)) {
            CompoundTag payload = state.getCompound(PENDING);
            state.remove(PENDING);
            deliver(player, event.getTarget(), payload);
        }
        WeaponRestorationService.melee(player);
    }

    @SubscribeEvent
    public void clone(PlayerEvent.Clone event) {
        RestorationRecords.copyLife(event.getOriginal(), event.getEntity(), event.isWasDeath());
        WeaponRestorationService.clear(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        WeaponRestorationService.clear(event.getEntity().getUUID());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void bottleImpact(ProjectileImpactEvent event) {
        bottles.bottleImpact(event);
    }
}
