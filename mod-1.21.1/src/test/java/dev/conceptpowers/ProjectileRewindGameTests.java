package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.minecraft.gametest.framework.GameTest;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class ProjectileRewindGameTests {
    @GameTest(template = "volley_empty")
    public static void rewindProjectile(GameTestHelper test) {
        ServerLevel level = test.getLevel();
        var mover = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Impulse"));
        var restorer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Rewind"));
        var origin = Vec3.atCenterOf(test.absolutePos(new BlockPos(1, 2, 1)));
        mover.setPos(origin);
        mover.setYRot(0);
        mover.setXRot(0);
        restorer.setPos(origin);
        restorer.setYRot(0);
        restorer.setXRot(0);
        var shot = new FixedDamageShot(level);
        try {
            shot.setOwner(restorer);
            Vec3 recorded = mover.getEyePosition().add(0, -shot.getBbHeight() / 2, 1.5);
            shot.setPos(recorded);
            shot.setDeltaMovement(0, 0, 2);
            test.assertTrue(level.addFreshEntity(shot), "A real, contact-selectable projectile must spawn");
            RootServices.action(restorer, Net.CHOOSE, Power.RESTORATION.ordinal());
            RootServices.action(restorer, Net.ROUTE, 1);
            RestorationService.setCategory(restorer, 2);
            RestorationService.record(restorer);
            RootServices.action(mover, Net.CHOOSE, Power.MOMENTUM.ordinal());
            RootServices.action(mover, Net.ROUTE, 1);
            MomentumService.cast(mover);
            var before = shot.getPersistentData().getCompound("conceptpowers_momentum");
            double reference = before.getDouble("reference");
            test.assertTrue(reference == 40 && shot.getDamage() > 6 && before.contains("originalFixedDamage"),
                "A direct impulse must raise native fixed damage and record the original speed");
            shot.setPos(recorded.add(0, 1, 2));
            shot.fallDistance = 10;
            RestorationService.cast(restorer);
            test.assertTrue(shot.position().distanceToSqr(recorded) < 1.0e-8 && shot.getDeltaMovement().equals(Vec3.ZERO)
                && shot.fallDistance == 0 && shot.getDamage() == 6, "Rewinding must return the shot and undo the impulse's fixed damage");
            var after = shot.getPersistentData().getCompound("conceptpowers_momentum");
            test.assertTrue(after.getAllKeys().equals(Set.of("reference", "caster", "playerShooter"))
                && after.getDouble("reference") == reference && after.getUUID("caster").equals(mover.getUUID())
                && after.getUUID("playerShooter").equals(restorer.getUUID()), "Only launch reference and PvP attribution should survive");
            test.assertTrue(MomentumService.blocksPlayerHit(shot, restorer), "A rewound shot must still check its absent impulse caster");
        } finally {
            shot.discard();
            mover.discard();
            restorer.discard();
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void sameIdOutsideServerCannotConsumePendingImpact(GameTestHelper test) {
        ServerLevel level = test.getLevel();
        var authoritative = new FixedDamageShot(level);
        var mirror = new FixedDamageShot(level);
        mirror.setId(authoritative.getId());
        // Dedicated GameTests have no client world. Detach the mirror to exercise the non-ServerLevel path.
        mirror.detachFromTestLevel();
        test.assertTrue(authoritative.equals(mirror), "The fixture must reproduce the native ID collision");
        var state = new CompoundTag();
        state.putLong("until", level.getServer().overworld().getGameTime() + 10);
        state.putDouble("originalFixedDamage", 6);
        authoritative.getPersistentData().put("conceptpowers_momentum", state);
        authoritative.setDamage(11);
        var service = new MomentumService();
        var contact = new BlockHitResult(Vec3.ZERO, Direction.UP, BlockPos.ZERO, false);
        service.rememberGuidedImpact(new ProjectileImpactEvent(authoritative, contact));
        service.beforeTick(new EntityTickEvent.Pre(mirror));
        service.afterTick(new EntityTickEvent.Post(mirror));
        test.assertTrue(authoritative.getDamage() == 11, "Only the authoritative post-tick may consume its hit");
        service.afterTick(new EntityTickEvent.Post(authoritative));
        test.assertTrue(authoritative.getDamage() == 6 && !state.contains("originalFixedDamage"),
            "The pending server hit must survive the matching remote ID and restore native damage");
        test.succeed();
    }

    /** A selectable projectile exposing the same fixed-damage accessors used by modded weapons. */
    public static final class FixedDamageShot extends Snowball {
        private float damage = 6;
        FixedDamageShot(ServerLevel level) { super(EntityType.SNOWBALL, level); }
        private void detachFromTestLevel() { setLevel(null); }
        @Override public boolean isPickable() { return true; }
        public float getDamage() { return damage; }
        public void setDamage(float value) { damage = value; }
    }
}
