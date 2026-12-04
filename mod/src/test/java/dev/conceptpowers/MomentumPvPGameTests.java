package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MomentumPvPGameTests {
    private static final String MOMENTUM = "conceptpowers_momentum";
    private static final String CHARGED = "conceptpowers_charged_projectile";

    @GameTest(template = "volley_empty")
    public static void strongContactPushKeepsTeammatesNormalGravity(GameTestHelper helper) {
        try (Arena a = new Arena(helper)) {
            TestPlayer target = a.player(a.caster.position().add(0, 0, 2));
            a.ally(target);
            a.level.getServer().setPvpAllowed(true);
            a.team.setAllowFriendlyFire(true);
            target.setNoGravity(false);
            a.cast();
            helper.assertTrue(MomentumService.remainingInertia(target) == 6 && target.getKnownMovement().z > 0,
                "The teammate must receive a real strong push");
            for (int tick = 1; tick <= 7; tick++) DashGravityGameTests.travelTick(helper, target, .08, tick <= 6);
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void contactImpulseChecksServerTeamAndGameModeBeforeSpending(GameTestHelper helper) {
        try (Arena a = new Arena(helper)) {
            TestPlayer target = a.player(a.caster.position().add(0, 0, 2));
            a.ally(target);
            for (int mode : new int[]{0, 1}) {
                a.state().putInt("mode", mode);
                a.level.getServer().setPvpAllowed(false);
                a.team.setAllowFriendlyFire(true);
                a.blocked(target);
                a.level.getServer().setPvpAllowed(true);
                a.team.setAllowFriendlyFire(false);
                a.blocked(target);
            }
            a.team.setAllowFriendlyFire(true);
            target.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            a.blocked(target);
            target.gameMode.changeGameModeForPlayer(GameType.SPECTATOR);
            a.blocked(target);
            target.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            a.cast();
            helper.assertTrue(target.getKnownMovement().z > 0 && a.energy() < 100,
                "enabling friendly fire permits an actual paid strong push on the teammate");

            a.level.getServer().setPvpAllowed(false);
            a.state().remove("lastImpulse");
            a.state().putInt("route", 0);
            a.cast();
            helper.assertTrue(a.caster.getKnownMovement().z > 0, "self movement must work with server PvP disabled");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void pushingMountChecksPassengerButUnoccupiedMobCanMove(GameTestHelper helper) {
        try (Arena a = new Arena(helper)) {
            a.level.getServer().setPvpAllowed(false);
            Pig pig = a.pig(a.caster.getEyePosition().add(0, -.45, 2));
            TestPlayer rider = a.player(a.caster.position().add(4, 0, 2));
            helper.assertTrue(rider.startRiding(pig, true), "rider must really mount the target");
            pig.positionRider(rider);
            helper.assertTrue(Targeting.entity(a.caster) == pig, "the crosshair must select the mount rather than the rider");
            a.cast();
            helper.assertTrue(pig.getDeltaMovement().lengthSqr() == 0 && a.energy() == 100,
                "a protected passenger must stop the mount from being forcibly moved or charged");
            rider.stopRiding();
            rider.setPos(a.caster.position().add(4, 0, 2));
            a.cast();
            helper.assertTrue(pig.getDeltaMovement().z > 0 && a.energy() < 100,
                "the same contact impulse applies to the unoccupied animal with PvP disabled");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void eachBystanderHasOwnPermissionForCraterAndCollisionWave(GameTestHelper helper) {
        try (Arena a = new Arena(helper)) {
            a.level.getServer().setPvpAllowed(true);
            Vec3 cell = Vec3.atCenterOf(a.origin);
            TestPlayer ally = a.player(cell);
            TestPlayer foe = a.player(cell.add(.1, 0, 0));
            a.ally(ally);
            Pig body = a.pig(cell.add(-3, 0, 0));
            MomentumImpactSpread.apply(body, a.caster, List.of(new MomentumImpactSpread.Contact(a.origin, 120, 20)), 0);
            a.checkHits(ally, foe, "body collision wave");

            foe.setHealth(20);
            foe.invulnerableTime = 0;
            foe.hurtCalls = ally.hurtCalls = 0;
            ChargedImpactCrater crater = ChargedImpactCrater.forCharge(4, true, 1);
            BlockHitResult hit = new BlockHitResult(cell.add(0, 0, -.5), Direction.NORTH, a.origin, false);
            Arrow first = a.arrow(a.caster);
            crater.damageSurface(a.level, a.caster, first, hit, 40);
            a.checkHits(ally, foe, "charged impact surface");
            first.discard(); // The next cast must have only its own projectile in the crosshair.

            // The original charged shot and its most recent paid acceleration can belong to different players.
            foe.setHealth(20);
            foe.invulnerableTime = 0;
            foe.hurtCalls = ally.hurtCalls = 0;
            Arrow carrier = a.arrow(a.caster);
            a.state().putInt("route", 2);
            a.state().putUUID("lastProjectile", carrier.getUUID());
            a.cast();
            TestPlayer originalShooter = a.player(cell.add(6, 0, 0));
            carrier.setOwner(originalShooter);
            helper.assertTrue(originalShooter.canHarmPlayer(ally) && !a.caster.canHarmPlayer(ally),
                "the two attributed players must have different permission over the teammate");
            crater.damageSurface(a.level, originalShooter, carrier, hit, 40);
            a.checkHits(ally, foe, "surface of another player's boosted charged shot");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void taggedProjectileRechecksAtImpactAndNativeDamageEvenAfterOwnerChanges(GameTestHelper helper) {
        try (Arena a = new Arena(helper)) {
            a.level.getServer().setPvpAllowed(true);
            TestPlayer target = a.player(a.caster.position().add(0, 0, 3));
            Arrow shot = a.arrow(a.caster);
            a.state().putInt("route", 2);
            a.state().putUUID("lastProjectile", shot.getUUID());
            a.cast();
            helper.assertTrue(shot.getPersistentData().getCompound(MOMENTUM).hasUUID("caster"),
                "a real in-flight route cast must mark the shot with the paying player's identity");
            a.ally(target);
            Pig changedOwner = a.pig(a.caster.position().add(3, 0, 0));
            shot.setOwner(changedOwner);
            helper.assertTrue(a.contact(shot, target).isCanceled(), "a protected hit must not run native collision effects");
            helper.assertFalse(target.hurt(a.level.damageSources().thrown(shot, changedOwner), 5),
                "a carrier that bypasses the collision event must still respect the recorded caster");
            helper.assertTrue(target.getHealth() == 20 && target.getDeltaMovement().lengthSqr() == 0,
                "a protected player cannot lose health or receive knockback");
            // Represent the persisted paid state just before a delayed modded charged hit.
            CompoundTag charge = new CompoundTag();
            charge.putUUID("caster", a.caster.getUUID());
            charge.putLong("expires", State.now(a.caster) + 100);
            charge.putDouble("fraction", 1);
            charge.putDouble("minimumDamage", 20);
            shot.getPersistentData().put(CHARGED, charge);
            helper.assertTrue(a.contact(shot, target).isCanceled() && !charge.getBoolean("queued") && !charge.getBoolean("spent"),
                "protected contacts must not queue a charged crater or spend the first-hit damage budget");
            a.team.setAllowFriendlyFire(true);
            TestPlayer newOwner = a.player(a.caster.position().add(4, 0, 0));
            a.level.getScoreboard().removePlayerFromTeam(a.caster.getScoreboardName());
            a.ally(newOwner);
            a.team.setAllowFriendlyFire(false);
            shot.setOwner(newOwner);
            helper.assertTrue(a.contact(shot, target).isCanceled(),
                "a permitted caster cannot bypass protection owed by the projectile's current player owner");
            shot.setOwner(changedOwner);
            a.ally(a.caster);
            a.team.setAllowFriendlyFire(true);
            helper.assertFalse(a.contact(shot, target).isCanceled(), "the shot must observe newly enabled friendly fire at impact");
            helper.assertTrue(target.hurt(a.level.damageSources().thrown(shot, changedOwner), 5) && target.getHealth() < 20,
                "legal direct projectile damage must still reach the target");
            a.team.setAllowFriendlyFire(false);
            Arrow nativeArrow = a.arrow(changedOwner);
            helper.assertFalse(a.contact(nativeArrow, target).isCanceled(), "ordinary projectiles retain their native collision path");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void taggedExplosiveCarrierCannotBlastOrKnockBackProtectedTeammates(GameTestHelper helper) {
        try (Arena a = new Arena(helper)) {
            a.level.getServer().setPvpAllowed(true);
            Arrow carrier = a.arrow(a.caster);
            a.state().putInt("route", 2);
            a.state().putUUID("lastProjectile", carrier.getUUID());
            a.cast();
            helper.assertTrue(carrier.getPersistentData().getCompound(MOMENTUM).hasUUID("caster"),
                "the projectile used as the native explosion source must really carry a paid impulse");
            Vec3 center = Vec3.atCenterOf(a.origin);
            carrier.setPos(center);
            TestPlayer ally = a.player(center.add(2, 0, 0));
            TestPlayer foe = a.player(center.add(-2, 0, 0));
            a.ally(ally);
            // Explosion.explode runs vanilla entity damage and the independent knockback calculation.
            Explosion blast = new Explosion(a.level, carrier, center.x, center.y, center.z, 2, false, Explosion.BlockInteraction.KEEP);
            blast.explode();
            a.checkHits(ally, foe, "projectile explosion");
            helper.assertTrue(ally.getDeltaMovement().lengthSqr() == 0 && !blast.getHitPlayers().containsKey(ally),
                "the protected player must receive neither actual impulse nor a client knockback notification");
            helper.assertTrue(foe.getDeltaMovement().lengthSqr() > 0 && blast.getHitPlayers().containsKey(foe),
                "the player opposite the protected teammate must receive normal explosion knockback");
        }
        helper.succeed();
    }

    private static final class TestPlayer extends ServerPlayer {
        int hurtCalls;

        TestPlayer(ServerLevel level, GameProfile profile) {
            super(level.getServer(), level, profile, ClientInformation.createDefault());
            // Keep native teams, riding, and hurt logic. Only outgoing connection traffic is suppressed.
            new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) {}
            };
            try {
                Field immunity = ServerPlayer.class.getDeclaredField("spawnInvulnerableTime");
                immunity.setAccessible(true);
                immunity.setInt(this, 0);
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }

        @Override public boolean hurt(DamageSource source, float amount) {
            hurtCalls++;
            return super.hurt(source, amount);
        }
    }

    private static final class Arena implements AutoCloseable {
        final GameTestHelper helper;
        final ServerLevel level;
        final BlockPos origin;
        final boolean originalPvp;
        final TestPlayer caster;
        final PlayerTeam team;
        final List<Entity> entities = new ArrayList<>();
        final Map<UUID, ServerPlayer> online;

        @SuppressWarnings("unchecked")
        Arena(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            origin = helper.absolutePos(new BlockPos(1, 120, 1));
            originalPvp = level.getServer().isPvpAllowed();
            try {
                Field lookup = PlayerList.class.getDeclaredField("playersByUUID");
                lookup.setAccessible(true);
                online = (Map<UUID, ServerPlayer>)lookup.get(level.getServer().getPlayerList());
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
            caster = player(Vec3.atCenterOf(origin).add(0, 0, -6));
            caster.setXRot(0);
            caster.setYRot(0);
            state().putInt("power", Power.MOMENTUM.ordinal());
            state().putInt("mode", 1);
            state().putInt("route", 1);
            state().putDouble("energy", 100);
            team = level.getScoreboard().addPlayerTeam("pv" + caster.getUUID().toString().substring(0, 8));
            team.setAllowFriendlyFire(false);
            ally(caster);
        }
        TestPlayer player(Vec3 position) {
            UUID id = UUID.randomUUID();
            TestPlayer p = new TestPlayer(level, new GameProfile(id, "m" + id.toString().substring(0, 8)));
            p.setPos(position);
            p.setNoGravity(true);
            entities.add(p);
            level.addNewPlayer(p);
            online.put(id, p);
            return p;
        }
        void ally(TestPlayer p) { level.getScoreboard().addPlayerToTeam(p.getScoreboardName(), team); }
        Pig pig(Vec3 pos) {
            Pig pig = new Pig(EntityType.PIG, level);
            pig.setNoAi(true);
            pig.setPos(pos);
            entities.add(pig);
            helper.assertTrue(level.addFreshEntity(pig), "test pig entered the entity index");
            return pig;
        }
        Arrow arrow(Entity owner) {
            Arrow arrow = new Arrow(EntityType.ARROW, level);
            arrow.setOwner(owner);
            arrow.setPos(caster.getEyePosition().add(0, 0, 1));
            arrow.setDeltaMovement(0, 0, .5);
            entities.add(arrow);
            helper.assertTrue(level.addFreshEntity(arrow), "test arrow entered the entity index");
            return arrow;
        }
        ProjectileImpactEvent contact(Arrow arrow, Entity target) {
            return NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(arrow, new EntityHitResult(target)));
        }
        CompoundTag state() { return State.of(caster).tag(); }
        double energy() { return State.of(caster).energy(); }
        void cast() { RootServices.action(caster, Net.CAST_ON, 0); }
        void blocked(TestPlayer target) {
            cast();
            helper.assertTrue(target.getKnownMovement().lengthSqr() == 0 && target.getDeltaMovement().lengthSqr() == 0
                && !target.getPersistentData().getCompound(MOMENTUM).contains("until")
                && energy() == 100 && !state().contains("lastImpulse"),
                "denied action must leave movement, impact authorization, cost and cooldown untouched");
        }
        void checkHits(TestPlayer ally, TestPlayer foe, String effect) {
            helper.assertTrue(ally.getHealth() == 20 && ally.hurtCalls == 0, effect + " must exclude the protected teammate before applying damage");
            helper.assertTrue(foe.getHealth() < 20 && foe.hurtCalls == 1, effect + " must hit the permitted player in the very same cell");
        }
        @Override public void close() {
            level.getServer().setPvpAllowed(originalPvp);
            level.getScoreboard().removePlayerTeam(team);
            for (Entity entity : entities) {
                if (entity instanceof TestPlayer p) online.remove(p.getUUID(), p);
                entity.discard();
            }
        }
    }
}
