package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class ProjectileRewindGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> registry.register(
            Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "rewind_projectile"),
            ProjectileRewindGameTests::rewindProjectile));
    }

    public static void rewindProjectile(GameTestHelper test) {
        ServerLevel level = test.getLevel();
        var mover = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Impulse"));
        var restorer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Rewind"));
        // Keep the contact ray clear of generated terrain and neighboring GameTest structures.
        BlockPos column = test.absolutePos(new BlockPos(1, 0, 1));
        int surface = Math.max(level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ()),
            level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ() + 2));
        var origin = Vec3.atCenterOf(new BlockPos(column.getX(), Math.max(150, surface + 8), column.getZ()));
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
            test.assertTrue(Targeting.entity(mover) == shot, "The contact ray must select the test projectile");
            MomentumService.cast(mover);
            var before = shot.getPersistentData().getCompoundOrEmpty("conceptpowers_momentum");
            double reference = before.getDoubleOr("reference", 0);
            test.assertTrue(reference == 40 && shot.getDamage() > 6 && before.contains("originalFixedDamage"),
                "A direct impulse must raise native fixed damage and record the original speed");
            shot.setPos(recorded.add(0, 1, 2));
            shot.fallDistance = 10;
            RestorationService.cast(restorer);
            test.assertTrue(shot.position().distanceToSqr(recorded) < 1.0e-8 && shot.getDeltaMovement().equals(Vec3.ZERO)
                && shot.fallDistance == 0 && shot.getDamage() == 6, "Rewinding must return the shot and undo the impulse's fixed damage");
            var after = shot.getPersistentData().getCompoundOrEmpty("conceptpowers_momentum");
            test.assertTrue(after.keySet().equals(Set.of("reference", "caster", "playerShooter"))
                && after.getDoubleOr("reference", 0) == reference && after.read("caster", net.minecraft.core.UUIDUtil.CODEC).orElseThrow().equals(mover.getUUID())
                && after.read("playerShooter", net.minecraft.core.UUIDUtil.CODEC).orElseThrow().equals(restorer.getUUID()), "Only launch reference and PvP attribution should survive");
            test.assertTrue(MomentumService.blocksPlayerHit(shot, restorer), "A rewound shot must still check its absent impulse caster");
        } finally {
            shot.discard();
            mover.discard();
            restorer.discard();
        }
        test.succeed();
    }

    /** A selectable projectile exposing the same fixed-damage accessors used by modded weapons. */
    public static final class FixedDamageShot extends Snowball {
        private float damage = 6;
        FixedDamageShot(ServerLevel level) { super(EntityTypes.SNOWBALL, level); }
        @Override public boolean isPickable() { return true; }
        public float getDamage() { return damage; }
        public void setDamage(float value) { damage = value; }
    }
}
