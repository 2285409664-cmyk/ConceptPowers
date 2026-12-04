package dev.conceptpowers;

import net.minecraft.core.UUIDUtil;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * v0.3 momentum. Public balance values are blocks/second; Minecraft velocities are
 * blocks/tick. Collision checks stay within a tagged entity's swept path and
 * the nearby cells reached from blocks that it actually broke.
 */
public final class MomentumService {
    private static final String KEY = "conceptpowers_momentum";
    private static final Set<String> PROJECTILE_HISTORY_FIELDS = Set.of("reference", "caster", "playerShooter");
    static final double EPS = 1.0e-6;
    private static final int EMPOWERMENT_TICKS = 60;
    private static final int LIGHT_STEP_TICKS = 10;
    private static final String SELF_DASH_TAIL = "selfDashGravityTicks";
    // The vanilla tracker sends a clamped motion packet after entity ticks.
    // Flush only this tick's actual changes once more after that tracker.
    private static final Set<Entity> MOTION_CHANGED = new HashSet<>();
    public static void cast(ServerPlayer player) {
        cancelSelfLight(player);
        State state = State.of(player);
        if (state.power() != Power.MOMENTUM || !ready(player, state)) return;
        Entity target = MultipartTargets.root(Targeting.entity(player));
        if (target == null || !target.isAlive() || target.isSpectator() || target.level() != player.level()) {
            RootServices.msg(player, "message.conceptpowers.momentum.no_target");
            return;
        }
        if (target == player && state.mode() == 0) {
            MomentumLightPush.begin(player, state);
        } else {
            apply(player, target, state, player.getLookAngle());
        }
    }

    public static void cancelSelfLight(ServerPlayer player) {
        MomentumLightPush.cancelSelfLight(player);
    }

    public static boolean selfLightPending(ServerPlayer player) {
        return MomentumLightPush.selfLightPending(player);
    }

    public static int lightAirLimit(ServerPlayer player) {
        return MomentumLightPush.lightAirLimit(player);
    }

    public static int lightAirRemaining(ServerPlayer player) {
        return MomentumLightPush.lightAirRemaining(player);
    }

    public static void moveSelfLight(ServerPlayer player, int keys) {
        MomentumLightPush.moveSelfLight(player, keys);
    }

    /** Emergency brake always acts on the caster, independently of the HUD route. */
    public static void brake(ServerPlayer player) {
        cancelSelfLight(player);
        State state = State.of(player);
        if (state.power() != Power.MOMENTUM || !ready(player, state)) return;
        clearLightStep(player);
        Vec3 before = physicalVelocity(player);
        double speed = before.length() * 20;
        if (speed < EPS) return;
        int strength = state.strength();
        double pricePerSpeed = Balance.STRONG_COST[strength] / Balance.STRONG_DELTA[strength];
        double removed = Math.min(speed, state.energy() / pricePerSpeed);
        if (removed < EPS || !state.spend(removed * pricePerSpeed)) return;
        Vec3 after = before.scale(Math.max(0, 1 - removed / speed));
        reduceFall(player, before, after);
        authorize(player, player, strength, before, after, false);
        clearInertia(player);
        setMotion(player, after);
        state.tag().putLong("lastImpulse", State.now(player));
    }

    /** Prepare the next actually fired arrow/trident, not a preassigned inventory slot. */
    public static void prepare(ServerPlayer player) {
        cancelSelfLight(player);
        State state = State.of(player);
        if (state.power() != Power.MOMENTUM) return;
        boolean enabled = !state.tag().getBooleanOr("pendingImpulse", false);
        state.tag().putBoolean("pendingImpulse", enabled);
        state.tag().putLong("pendingImpulseUntil", State.now(player) + 200);
        ChargedProjectileService.preparationChanged(player);
        RootServices.msg(player, enabled ? "message.conceptpowers.momentum.primed" : "message.conceptpowers.momentum.prime_cancelled");
    }

    public static void tick(ServerPlayer player) {
        ChargedProjectileService.keepArmedWhileDrawing(player);
        State state = State.of(player);
        MomentumLightPush.tick(player, state);
        if (state.tag().getBooleanOr("pendingImpulse", false)
                && (state.power() != Power.MOMENTUM
                    || State.now(player) > state.tag().getLongOr("pendingImpulseUntil", 0L))) {
            state.tag().putBoolean("pendingImpulse", false);
        }
    }

    static boolean ready(ServerPlayer player, State state) {
        return !state.tag().contains("lastImpulse") || State.now(player) - state.tag().getLongOr("lastImpulse", 0L)
                >= Math.max(1, (int)Math.ceil(Balance.IMPULSE_INTERVAL[state.tier()] * 20));
    }

    private static void apply(ServerPlayer player, Entity target, State state, Vec3 direction) {
        apply(player,target,state,direction,state.strength(),state.mode()==1);
    }

    static boolean apply(ServerPlayer player, Entity target, State state, Vec3 direction, int strength, boolean strong) {
        // Parts follow their parent's movement and do not own the normal tick/network path.
        // Keep velocity, inertia and impact budgets together on that real entity.
        target = MultipartTargets.root(target);
        if (target == null || !target.isAlive() || target.isSpectator() || target.level() != player.level()) return false;
        if (!CombatPermissions.canMoveEntity(player, target)) {
            RootServices.msg(player, "message.conceptpowers.momentum.protected_target");
            return false;
        }
        if (direction.lengthSqr() < EPS) return false;
        // Looking at a shorter mob should not accidentally drive it into the floor.
        // Self movement and projectile aim retain their full three-dimensional control.
        if (target != player && !(target instanceof Projectile)
                && MomentumAim.flattenDownward(direction.x, direction.y, direction.z)) {
            direction = new Vec3(direction.x, 0, direction.z);
        }
        Vec3 before = physicalVelocity(target);
        CompoundTag old = data(target);
        if (target instanceof AbstractArrow && old.contains("landedX")
                && target.position().distanceToSqr(new Vec3(old.getDoubleOr("landedX", 0.0), old.getDoubleOr("landedY", 0.0), old.getDoubleOr("landedZ", 0.0))) < .01) {
            RootServices.msg(player, "message.conceptpowers.momentum.embedded");
            return false;
        }
        double reference = RangedCompatibility.isSupportedProjectile(target)
                ? (old.contains("reference") ? old.getDoubleOr("reference", 0.0) : Math.max(20, before.length() * 20)) : 0;
        double cap = reference + (strong ? Balance.STRONG_CAP[strength] : Balance.LIGHT_CAP[strength]);
        double delta = (strong ? Balance.STRONG_DELTA[strength] : Balance.LIGHT_DELTA[strength]) / 20;
        Vec3 candidate = before.add(direction.normalize().scale(delta));
        double allowed = Math.max(before.length(), cap / 20);
        Vec3 after = candidate.length() > allowed ? candidate.normalize().scale(allowed) : candidate;
        if (after.distanceToSqr(before) < EPS * EPS) {
            RootServices.msg(player, "message.conceptpowers.momentum.speed_limit");
            return false;
        }
        if (!state.spend(strong ? Balance.STRONG_COST[strength] : Balance.LIGHT_COST[strength])) {
            RootServices.msg(player, "message.conceptpowers.energy.low");
            return false;
        }
        reduceFall(target, before, after);
        authorize(player, target, strength, before, after, true);
        if (strong && target instanceof Player) {
            // The protection belongs to the moved player, not to their selected power.
            CompoundTag protection = data(target);
            protection.putLong("dashFallUntil", State.now(player) + 200);
            protection.putInt("dashFallStrength", state.tier());
        }
        if (target instanceof LivingEntity living) {
            // A short coast prevents ordinary ground friction (about 0.546/tick)
            // from eating the impulse before the player traverses even one block.
            // Strong impulses commit to a direction; light pushes remain precise.
            int coastTicks = strong ? 6 + strength : 2;
            int gravityTicks = target == player && strong ? (coastTicks + 2) / 3 : 0;
            startInertia(living, coastTicks, gravityTicks);
        }
        if (target instanceof Projectile projectile) {
            data(projectile).putDouble("reference", reference);
            MomentumProjectileFlight.updateFixedDamage(projectile, after);
        }
        if (target instanceof Player) {
            if (target == player && !strong) grantLightStep(target, LIGHT_STEP_TICKS);
            else clearLightStep(target);
        }
        setMotion(target, after);
        state.tag().putLong("lastImpulse", State.now(player));
        return true;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {cancelSelfLight(player);clearLightStep(player);}
    }

    @SubscribeEvent
    public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {cancelSelfLight(player);clearLightStep(player);}
    }

    @SubscribeEvent
    public void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {cancelSelfLight(player);clearLightStep(player);}
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void clone(PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancelSelfLight(player);
            clearLightStep(player);
            if (event.isWasDeath()) MomentumLightPush.resetAirUses(player);
        }
    }

    @SubscribeEvent
    public void stopped(ServerStoppedEvent event) {
        MomentumLightPush.clear();
        MOTION_CHANGED.clear();
        MomentumProjectileFlight.clearFrames();
    }

    private static void authorize(ServerPlayer caster, Entity target, int strength, Vec3 before, Vec3 after, boolean newImpact) {
        CompoundTag tag = data(target);
        if (target instanceof LivingEntity && newImpact) {
            // One paid push authorizes at most one body-impact hit. Remaining
            // contact ticks still handle material/velocity, without grinding HP.
            tag.putBoolean("impactUsed", false);
            tag.remove("impactResolvedAt");tag.remove("impactResolvedAmount");
        }
        if (target instanceof Player) {
            tag.putLong("impactProtectionUntil", State.now(caster) + EMPOWERMENT_TICKS);
            tag.putInt("impactProtectionStrength", State.of(caster).tier());
        }
        recordImpulse(caster, target, strength, before, after, tag, State.now(caster) + EMPOWERMENT_TICKS, 260);
    }

    /** A newly launched overdraw starts with the weapon's own reference speed and a fresh grant. */
    static void authorizeChargedLaunch(ServerPlayer caster, Projectile arrow, int strength,
                                      Vec3 before, Vec3 after, double reference, long expires) {
        var tag = new CompoundTag();
        tag.putDouble("reference", reference);
        recordImpulse(caster, arrow, strength, before, after, tag, expires, Balance.CHARGE_SPEED_LIMIT);
    }

    private static void recordImpulse(ServerPlayer caster, Entity target, int strength, Vec3 before, Vec3 after,
                                      CompoundTag tag, long expires, double maxProjectileGrant) {
        boolean previouslyActive = tag.contains("until") && tag.getLongOr("until", 0L) >= State.now(caster);
        tag.putLong("until", expires);
        tag.store("caster", UUIDUtil.CODEC, caster.getUUID());
        if (target instanceof Projectile projectile) rememberPlayerShooter(tag, projectile, caster);
        tag.putInt("strength", strength);
        Vec3 added = after.subtract(before).scale(20);
        for (Direction.Axis axis : Direction.Axis.values()) {
            String key = grantKey(axis);
            double granted = (previouslyActive ? tag.getDoubleOr(key, 0.0) : 0) + added.get(axis);
            double actual = after.get(axis) * 20;
            // Opposing impulses cancel. Natural gravity, sprinting and another
            // mod's acceleration can never top this signed ability budget up.
            tag.putDouble(key, granted * actual <= 0 ? 0
                    : Math.copySign(Math.min(Math.abs(granted), Math.abs(actual)), actual));
        }
        if (target instanceof Projectile) {
            // This is physical granted speed, not a second player resource. It
            // prevents a tiny late tag + natural free fall giving a huge trident multiplier.
            double extraSpeed = Math.max(0, (after.length() - before.length()) * 20);
            tag.putDouble("granted", Math.min(maxProjectileGrant, (previouslyActive ? tag.getDoubleOr("granted", 0.0) : 0) + extraSpeed));
        }
        target.getPersistentData().put(KEY, tag);
    }

    static void reduceFall(Entity entity, Vec3 before, Vec3 after) {
        if (before.y >= -EPS || after.y <= before.y + EPS) return;
        double retained = Math.max(0, -after.y) / -before.y;
        entity.fallDistance *= (float)(retained * retained);
    }

    static CompoundTag data(Entity entity) {
        return entity.getPersistentData().getCompoundOrEmpty(KEY);
    }

    static Vec3 physicalVelocity(Entity entity) {
        // ServerPlayer's deltaMovement is not continuously updated by client
        // movement packets. KnownMovement is the accepted actual movement; using
        // stale deltaMovement made repeated pushes and falling impacts unreliable.
        return entity instanceof ServerPlayer player ? player.getKnownMovement() : entity.getDeltaMovement();
    }

    static String grantKey(Direction.Axis axis) { return "grant" + axis.getName(); }

    private static void startInertia(LivingEntity entity, int ticks, int gravityTicks) {
        CompoundTag tag = data(entity);
        if (!tag.getBooleanOr("inertiaOwned", false)) {
            tag.putBoolean("inertiaPrevious", entity.shouldDiscardFriction());
            tag.putBoolean("inertiaOwned", true);
        }
        tag.putInt("inertiaTicks", ticks);
        if (gravityTicks > 0) tag.putInt(SELF_DASH_TAIL, gravityTicks);
        else tag.remove(SELF_DASH_TAIL);
        entity.setDiscardFriction(true);
        entity.getPersistentData().put(KEY, tag);
    }

    private static void clearInertia(Entity entity) {
        CompoundTag tag = data(entity);
        if (entity instanceof LivingEntity living && tag.getBooleanOr("inertiaOwned", false)) {
            living.setDiscardFriction(tag.getBooleanOr("inertiaPrevious", false));
        }
        tag.remove("inertiaOwned");tag.remove("inertiaPrevious");tag.remove("inertiaTicks");
        tag.remove(SELF_DASH_TAIL);
    }

    /** Included with custom motion so LocalPlayer runs the same short coast. */
    public static int remainingInertia(Entity entity) { return data(entity).getIntOr("inertiaTicks", 0); }

    static int selfDashTailTicks(Entity entity) { return data(entity).getIntOr(SELF_DASH_TAIL, 0); }

    public static double travelGravity(Player player, double gravity) {
        // Pre has already consumed this movement tick. Zero is the final tick until Post clears the coast.
        if (player.getPersistentData().get(KEY) instanceof CompoundTag tag && player.isAlive() && !player.isSpectator()
                && tag.getIntOr("inertiaTicks", 0) < tag.getIntOr(SELF_DASH_TAIL, 0))
            return gravity * 0.75;
        return gravity;
    }

    public static void receiveInertia(Entity entity, int ticks, int gravityTicks) {
        if (!entity.level().isClientSide()) return;
        if (ticks > 0 && entity instanceof LivingEntity living)
            startInertia(living, Math.min(10, ticks), entity instanceof Player ? Mth.clamp(gravityTicks, 0, 4) : 0);
        else clearInertia(entity);
    }

    /** A brief native step assist accompanies a successful self light push. */
    private static void grantLightStep(Entity entity, int ticks) {
        CompoundTag tag = data(entity);
        tag.putLong("lightStepUntil", entity.level().getGameTime() + ticks);
        entity.getPersistentData().put(KEY, tag);
    }

    public static int remainingLightStep(Entity entity) {
        if (!(entity instanceof Player player) || !player.isAlive() || player.isSpectator()
                || player.isPassenger() || player.isFallFlying() || player.getAbilities().flying) return 0;
        CompoundTag tag = data(entity);
        if (!tag.contains("lightStepUntil")) return 0;
        long remaining = tag.getLongOr("lightStepUntil", 0L) - entity.level().getGameTime();
        return remaining > 0 && remaining <= LIGHT_STEP_TICKS ? (int)remaining : 0;
    }

    public static void clearLightStep(Entity entity) {
        CompoundTag tag = data(entity);
        if (!tag.contains("lightStepUntil")) return;
        tag.remove("lightStepUntil");
        // State-only cancellation travels in Sync; replaying Motion here could
        // resend a ServerPlayer's stale deltaMovement after they already stopped.
    }

    /** Apply in the motion packet, so the first client movement can already step. */
    public static void receiveLightStep(Entity entity, int ticks) {
        if (!entity.level().isClientSide()) return;
        if (ticks > 0) grantLightStep(entity, Math.min(LIGHT_STEP_TICKS, ticks));
        else clearLightStep(entity);
    }

    /** End the current impulse, keeping the projectile's launch reference and hit permissions. */
    public static void clearMotionEffects(Entity entity) {
        clearInertia(entity);
        if (entity instanceof ServerPlayer player) player.setKnownMovement(Vec3.ZERO);
        CompoundTag persistent = entity.getPersistentData();
        if (entity instanceof Projectile projectile && persistent.get(KEY) instanceof CompoundTag previous) {
            MomentumProjectileFlight.clear(projectile);
            CompoundTag history = new CompoundTag();
            for (String field : PROJECTILE_HISTORY_FIELDS) {
                var value = previous.get(field);
                if (value != null) history.put(field, value);
            }
            // An older impulse with no valid caster must keep denying player hits after it ends.
            if (previous.contains("until") && previous.read("caster", UUIDUtil.CODEC).isEmpty()) history.putLong("until", -1L);
            if (history.isEmpty()) persistent.remove(KEY);
            else persistent.put(KEY, history);
        } else {
            persistent.remove(KEY);
        }
        MOTION_CHANGED.remove(entity);
    }

    static void cancelPlayerMotion(ServerPlayer player) {
        cancelSelfLight(player);
        if (player.getPersistentData().get(KEY) instanceof CompoundTag tag && !tag.isEmpty()) {
            clearInertia(player);
            player.getPersistentData().remove(KEY);
        }
        MOTION_CHANGED.remove(player);
    }

    private static void beforeInertiaTick(Entity entity) {
        CompoundTag tag = data(entity);
        if (!(entity instanceof LivingEntity living) || !tag.getBooleanOr("inertiaOwned", false)) return;
        if (tag.getIntOr("inertiaTicks", 0) <= 0 || !entity.isAlive()) { clearInertia(entity); return; }
        living.setDiscardFriction(true);
        tag.putInt("inertiaTicks", tag.getIntOr("inertiaTicks", 0) - 1);
    }

    private static void afterInertiaTick(Entity entity) {
        CompoundTag tag = data(entity);
        if (tag.getBooleanOr("inertiaOwned", false) && tag.getIntOr("inertiaTicks", 0) <= 0) clearInertia(entity);
    }

    static boolean active(Entity entity) {
        if (!(entity.level() instanceof ServerLevel level)
                || !entity.getPersistentData().contains(KEY)) return false;
        CompoundTag tag = data(entity);
        return tag.contains("until") && tag.getLongOr("until", 0L) >= level.getServer().overworld().getGameTime();
    }

    static long now(Entity entity) {
        return ((ServerLevel)entity.level()).getServer().overworld().getGameTime();
    }

    static void setMotion(Entity entity, Vec3 velocity) {
        entity.setDeltaMovement(velocity);
        if (entity instanceof ServerPlayer player) player.setKnownMovement(velocity);
        entity.needsSync = true;
        entity.syncVelocity = true;
        Net.motion(entity); // Custom double packet avoids vanilla's per-axis 3.9/tick clamp.
        MOTION_CHANGED.add(entity);
    }

    /** Also used by faster unempowered netherite arrows after their normal launch packet. */
    public static void queueFullMotion(Entity entity) {
        if (entity.level().isClientSide()) return;
        Net.motion(entity);
        MOTION_CHANGED.add(entity);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void flushMotion(ServerTickEvent.Post event) {
        for (Entity entity : MOTION_CHANGED) if (!entity.isRemoved()) Net.motion(entity);
        MOTION_CHANGED.clear();
        MomentumProjectileFlight.clearFrames();
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile arrow)) return;
        if(event.loadedFromDisk()) {
            if (!active(arrow)) MomentumProjectileFlight.restoreFixedDamage(arrow);
            return;
        }
        if(!(arrow.getOwner() instanceof ServerPlayer owner) || !owner.isAlive() || owner.isSpectator())return;
        // Keep targeting unempowered arrows; attachment itself waits for final launch setup.
        State.of(owner).tag().store("lastProjectile", UUIDUtil.CODEC, arrow.getUUID());
    }

    /** Called once per admitted projectile after owner and native launch velocity are available. */
    public static void attachLaunch(ServerPlayer owner,Projectile arrow,ShotVolley.Context context) {
        State state=State.of(owner);
        if(context.power()!=Power.MOMENTUM||state.power()!=Power.MOMENTUM)return;
        if(ChargedProjectileService.consumeLaunch(owner,arrow,context))return;
        if(context.firstMember()&&!ready(owner,state)){
            context.close();return;
        }
        if(!context.claim(arrow,"momentum"))return;
        // The whole action retains its selected strength and mode. Every actual member
        // still pays independently; the first member's impulse interval cannot block siblings.
        apply(owner,arrow,state,RangedCompatibility.launchDirection(arrow,owner),context.strength(),context.mode()==1);
    }

    @SubscribeEvent
    public void beforeTick(EntityTickEvent.Pre event) {
        // ServerPlayer.tick is administrative. Actual player physics runs from
        // doTick -> Player.tick and is wrapped by PlayerTickEvent instead.
        if (!(event.getEntity() instanceof Player)) beforeEntityTick(event.getEntity());
    }

    @SubscribeEvent
    public void beforePlayerTick(PlayerTickEvent.Pre event) {
        beforeEntityTick(event.getEntity());
    }

    private static void beforeEntityTick(Entity entity) {
        if (entity instanceof Player player && (!player.isAlive() || player.isSpectator())) {
            if (player instanceof ServerPlayer serverPlayer) cancelPlayerMotion(serverPlayer);
            else if (player.getPersistentData().contains(KEY)) {
                clearInertia(player);
                player.getPersistentData().remove(KEY);
            }
            return;
        }
        beforeInertiaTick(entity);
        if (!(entity.level() instanceof ServerLevel)) return;
        if(entity instanceof Projectile arrow&&entity.getPersistentData().contains(KEY)){
            if (arrow instanceof AbstractArrow shaft && data(shaft).getBooleanOr("syncArrowFlight", false)) {
                // The chunk tracker broadcasts the previous tick's block changes before entities tick.
                data(shaft).remove("syncArrowFlight");
                if (shaft.isAlive()) Net.arrowFlight(shaft);
            }
            MomentumProjectileFlight.beforeTick(arrow);
        }
        if (!active(entity) || entity.isRemoved()) return;
        if(entity instanceof Projectile arrow&&!RangedCompatibility.projectileActive(arrow))return;
        if (!mayContinueBodyImpulse(entity)) {
            clearInertia(entity);
            data(entity).remove("until");
            return;
        }
        CompoundTag tag = data(entity);
        // Drag or a collision may consume granted speed; acceleration cannot add
        // it back. In particular upward light push + later fall has no down budget.
        for (Direction.Axis axis : Direction.Axis.values()) {
            String key = grantKey(axis);
            double grant = tag.getDoubleOr(key, 0.0), actual = physicalVelocity(entity).get(axis) * 20;
            tag.putDouble(key, grant * actual <= 0 ? 0
                    : Math.copySign(Math.min(Math.abs(grant), Math.abs(actual)), actual));
        }
        tag.remove("impactDamage");
        tag.remove("impactConsumed");
        tag.remove("brokeWall");
        tag.remove("bounceX");
        if (physicalVelocity(entity).lengthSqr() < EPS) return;
        if (entity instanceof Projectile arrow) MomentumProjectileFlight.beforeMove(arrow, tag);
        else MomentumCollision.bodyPath(entity);
    }

    @SubscribeEvent
    public void afterTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Player)) afterEntityTick(event.getEntity());
    }

    @SubscribeEvent
    public void afterPlayerTick(PlayerTickEvent.Post event) {
        afterEntityTick(event.getEntity());
    }

    private static void afterEntityTick(Entity entity) {
        if (entity instanceof Player player && (!player.isAlive() || player.isSpectator())) return;
        afterInertiaTick(entity);
        if (!(entity.level() instanceof ServerLevel)) return;
        if(entity instanceof Projectile arrow){
            MomentumProjectileFlight.afterTick(arrow);
        }
        if (!active(entity) || !mayContinueBodyImpulse(entity)) return;
        CompoundTag tag = data(entity);
        if (tag.contains("bounceX")) {
            Vec3 bounced = new Vec3(tag.getDoubleOr("bounceX", 0.0), tag.getDoubleOr("bounceY", 0.0), tag.getDoubleOr("bounceZ", 0.0));
            if (entity instanceof Projectile) {
                entity.setPos(tag.getDoubleOr("bouncePosX", 0.0), tag.getDoubleOr("bouncePosY", 0.0), tag.getDoubleOr("bouncePosZ", 0.0));
                setMotion(entity, bounced);
            } else if (entity.horizontalCollision || entity.verticalCollision) {
                reduceFall(entity, new Vec3(0, Math.min(0, -bounced.y / .8), 0), bounced);
                setMotion(entity, bounced);
            }
            tag.remove("bounceX");
        }
        if (entity instanceof LivingEntity living && tag.getDoubleOr("impactDamage", 0.0) > EPS
                && (entity.horizontalCollision || entity.verticalCollision || tag.getBooleanOr("brokeWall", false))
                && !tag.getBooleanOr("impactConsumed", false) && !tag.getBooleanOr("impactUsed", false)) {
            // Vanilla landing/elytra damage consumes the pending candidate first.
            // If vanilla emitted no damage, issue the one remaining impact here.
            float damage = (float)tag.getDoubleOr("impactDamage", 0.0);
            tag.putBoolean("impactConsumed", true);
            tag.putBoolean("impactUsed", true);
            DamageSource source = living.damageSources().flyIntoWall();
            ServerPlayer caster = caster(entity);
            if (caster != null && caster != living) source = new DamageSource(source.typeHolder(), entity, caster);
            tag.putBoolean("impactApplying", true);
            try { living.hurtServer((ServerLevel)living.level(), source, damage); }
            finally { tag.remove("impactApplying"); }
        }
        // The spawn packet can precede tracking and clamps each velocity axis.
        // Repeat briefly after spawn, and at low frequency for very fast arrows.
        if (entity instanceof Projectile && (entity.tickCount <= 3
                || (entity.tickCount % 5 == 0 && entity.getDeltaMovement().lengthSqr() > 3.8 * 3.8))) {
            Net.motion(entity);
            MOTION_CHANGED.add(entity);
        }
    }

    static ServerPlayer caster(Entity entity) {
        CompoundTag tag = data(entity);
        return tag.read("caster", UUIDUtil.CODEC).map(((ServerLevel)entity.level()).getServer().getPlayerList()::getPlayer).orElse(null);
    }

    private static boolean mayContinueBodyImpulse(Entity body) {
        if (!(body instanceof ServerPlayer) && !body.isVehicle()) return true;
        CompoundTag tag = data(body);
        UUID casterId = tag.read("caster", UUIDUtil.CODEC).orElse(null);
        ServerPlayer source = casterId == null ? null : body instanceof ServerPlayer self && self.getUUID().equals(casterId)
            ? self : ((ServerLevel)body.level()).getServer().getPlayerList().getPlayer(casterId);
        return CombatPermissions.canMoveEntity(source, body);
    }

    private static void rememberPlayerShooter(CompoundTag tag, Projectile projectile, ServerPlayer caster) {
        Entity owner = projectile.getOwner();
        if (owner instanceof ServerPlayer shooter && shooter != caster) tag.store("playerShooter", UUIDUtil.CODEC, shooter.getUUID());
        else if (owner != null) tag.remove("playerShooter");
    }

    /** A projectile can retain the velocity of a paid impulse after its terrain budget expires. */
    static boolean blocksPlayerHit(Projectile projectile, Entity hit) {
        if (!projectile.getPersistentData().contains(KEY) || !(MultipartTargets.root(hit) instanceof ServerPlayer player))
            return false;
        CompoundTag tag = data(projectile);
        UUID casterId = tag.read("caster", UUIDUtil.CODEC).orElse(null);
        if (casterId == null) return tag.contains("until");
        ServerPlayer caster = casterId.equals(player.getUUID()) ? player : player.level().getServer().getPlayerList().getPlayer(casterId);
        if (!CombatPermissions.canAffectPlayer(caster, player)) return true;
        // Contact casting can accelerate another player's projectile.
        Entity owner = projectile.getOwner();
        if (owner instanceof ServerPlayer shooter && shooter != caster) {
            return !CombatPermissions.canAffectPlayer(shooter, player);
        }
        if (owner == null) {
            UUID shooterId = tag.read("playerShooter", UUIDUtil.CODEC).orElse(null);
            if (shooterId == null) return false;
            ServerPlayer shooter = shooterId.equals(player.getUUID()) ? player : player.level().getServer().getPlayerList().getPlayer(shooterId);
            return !CombatPermissions.canAffectPlayer(shooter, player);
        }
        return false;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void protectProjectileImpact(ProjectileImpactEvent event) {
        if (event.getRayTraceResult() instanceof EntityHitResult hit
                && blocksPlayerHit(event.getProjectile(), hit.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void protectProjectileDamage(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer target
                && event.getSource().getDirectEntity() instanceof Projectile projectile
                && blocksPlayerHit(projectile, target)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void protectFromProjectileBlast(ExplosionEvent.Detonate event) {
        if (event.getExplosion().getDirectSourceEntity() instanceof Projectile projectile
                && projectile.getPersistentData().contains(KEY)) {
            // Native explosions apply knockback independently of the damage result.
            event.getAffectedEntities().removeIf(target -> blocksPlayerHit(projectile, target));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void rememberLanding(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof AbstractArrow arrow) || arrow.level().isClientSide()
                || !(event.getRayTraceResult() instanceof BlockHitResult hit)) return;
        // Record contact without reflecting/access-transforming vanilla's protected inGround field.
        // A returning trident or dislodged arrow can be accelerated after it has moved away.
        CompoundTag tag = data(arrow);
        Vec3 position = hit.getLocation();
        tag.putDouble("landedX", position.x);
        tag.putDouble("landedY", position.y);
        tag.putDouble("landedZ", position.z);
        arrow.getPersistentData().put(KEY, tag);
    }

    @SubscribeEvent
    public void onProjectileImpact(ProjectileImpactEvent event) {
        Projectile arrow=event.getProjectile();
        if (!active(arrow)
                || !RangedCompatibility.projectileActive(arrow) || !(event.getRayTraceResult() instanceof BlockHitResult hit)
                || !arrow.level().getBlockState(hit.getBlockPos()).is(BlockTags.WOOL)) return;
        MomentumCollision.bounceProjectile(arrow, hit);
        event.setCanceled(true);
        // Canceled native impacts still advance the arrow for the current tick.
        // Post completes the bounce at its actual contact point, outside the wool.
    }

    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public void rememberGuidedImpact(ProjectileImpactEvent event) {
        MomentumProjectileFlight.rememberImpact(event);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.getSource().getDirectEntity() instanceof Projectile trident && active(trident)
            && !RangedCompatibility.hasMutableDamage(trident) && event.getAmount() > 0
            && !event.getSource().is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) {
            CompoundTag projectile = data(trident);
            double reference = Math.max(20, projectile.getDoubleOr("reference", 0.0));
            double actualExtra = Math.max(0, trident.getDeltaMovement().length() * 20 - reference);
            double granted = Math.max(0, projectile.getDoubleOr("granted", 0.0));
            double multiplier = Math.min(4, 1 + Math.min(granted, actualExtra) / reference);
            event.setAmount((float)Math.max(event.getAmount() * multiplier, ChargedProjectileService.minimumDirectDamage(trident)));
        }
        if (event.getSource().getDirectEntity() instanceof Projectile arrow) MomentumProjectileFlight.restoreFixedDamage(arrow);
        LivingEntity entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel)) return;
        boolean fall = event.getSource().is(DamageTypes.FALL);
        boolean wall = event.getSource().is(DamageTypes.FLY_INTO_WALL);
        if (!fall && !wall) return;
        CompoundTag tag = data(entity);
        double impactMultiplier = 1;
        if (entity instanceof Player && tag.contains("impactProtectionUntil") && tag.getLongOr("impactProtectionUntil", 0L) >= now(entity)) {
            int strength = Mth.clamp(tag.getIntOr("impactProtectionStrength", 0), 0, 4);
            impactMultiplier -= Balance.IMPACT_PLAYER_REDUCTION[strength];
        }
        double incoming = event.getAmount();
        if (event.getSource() instanceof MomentumImpactSpread.Damage) {
            // The nearby target keeps its own pending body collision and player protection.
            double amount = incoming * impactMultiplier;
            if (amount < 1) event.setCanceled(true);
            else event.setAmount((float) amount);
            return;
        }
        if (fall && entity instanceof Player && tag.contains("dashFallUntil") && tag.getLongOr("dashFallUntil", 0L) >= now(entity)) {
            int strength = Mth.clamp(tag.getIntOr("dashFallStrength", 0), 0, 4);
            incoming *= 1 - Balance.DASH_FALL_REDUCTION[strength];
        }
        // Permissions may change after the push and before this native landing/wall event.
        if (active(entity) && !mayContinueBodyImpulse(entity)) {
            if (tag.getBooleanOr("impactApplying", false)) event.setCanceled(true);
            else event.setAmount((float)incoming);
            return;
        }
        if (tag.getBooleanOr("impactApplying", false)) {
            incoming *= impactMultiplier;
            event.setAmount((float)incoming);
            recordImpactResolution(entity, tag, incoming);
            return;
        }
        // A native elytra collision can arrive before Post has issued our
        // fallback body hit. It must consume the same bounded hit, not bring
        // its old large velocity-derived amount back on top of the new cap.
        int impactStrength = Mth.clamp(tag.getIntOr("strength", 0), 0, 4);
        double candidate = Math.min(tag.getDoubleOr("impactDamage", 0.0), Balance.IMPACT_CAP[impactStrength]);
        if (wall && active(entity) && candidate <= EPS && !tag.getBooleanOr("impactUsed", false)) {
            double grant = 0;
            for (Direction.Axis axis : Direction.Axis.values()) grant = Math.max(grant, Math.abs(tag.getDoubleOr(grantKey(axis), 0.0)));
            int strength = Mth.clamp(tag.getIntOr("strength", 0), 0, 4);
            candidate = Math.min(Balance.IMPACT_CAP[strength], Balance.IMPACT_SLOPE * Math.max(0, grant - 8));
        }
        if (active(entity) && candidate > EPS && !tag.getBooleanOr("impactUsed", false)) {
            double bounded = candidate * impactMultiplier;
            incoming = fall ? Math.max(incoming, bounded) : bounded;
            event.setAmount((float)incoming);
            tag.putBoolean("impactConsumed", true);
            tag.putBoolean("impactUsed", true);
            recordImpactResolution(entity, tag, incoming);
            return;
        }
        if (wall && active(entity) && tag.getBooleanOr("impactUsed", false)) {
            event.setAmount(0);
            return;
        }
        if (fall) {
            // Normal invulnerability already keeps only the larger raw hit.
            // If a damage type bypasses it, explicitly subtract the body hit
            // paid in this/previous tick instead of charging both in full.
            if (event.getSource().is(DamageTypeTags.BYPASSES_COOLDOWN)
                    && tag.contains("impactResolvedAt") && now(entity) - tag.getLongOr("impactResolvedAt", 0L) <= 1) {
                incoming = Math.max(0, incoming - tag.getDoubleOr("impactResolvedAmount", 0.0));
            }
            event.setAmount((float)incoming);
        }
    }

    private static void recordImpactResolution(Entity entity, CompoundTag tag, double amount) {
        tag.putLong("impactResolvedAt", now(entity));
        tag.putDouble("impactResolvedAmount", amount);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void finishSpreadDamage(LivingDamageEvent.Pre event) {
        if (!(event.getSource() instanceof MomentumImpactSpread.Damage)) return;
        float amount = event.getNewDamage();
        if (amount < 1) {
            event.setNewDamage(0);
            return;
        }
        // Armor, resistance and the native difference hit have already been applied.
        // Absorption follows Pre on both players and other living entities. Preserve
        // the normal yellow-heart cost if the remaining red-heart loss is below 1 HP.
        float absorbed = Math.min(amount, event.getEntity().getAbsorptionAmount());
        float healthDamage = amount - absorbed;
        if (healthDamage > 0 && healthDamage < 1) event.setNewDamage(absorbed);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void onFall(LivingFallEvent event) {
        if (!active(event.getEntity())) return;
        CompoundTag tag = data(event.getEntity());
        if (tag.getLongOr("softLandingUntil", 0L) >= now(event.getEntity())) {
            event.setCanceled(true);
            event.getEntity().fallDistance = 0;
        }
    }
}
