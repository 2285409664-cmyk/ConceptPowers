package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class ContactReachGameTests {
    @GameTest(template = "arrow_lane")
    public static void touchingEntityGetsBothEffects(GameTestHelper test) {
        try (var cast = new ContactCast(test)) {
            Cow touching = cast.cowAtFrontFace(-.20);
            Cow farther = cast.cowAtFrontFace(1.2);
            test.assertTrue(touching.getBoundingBox().contains(cast.exploder.getEyePosition()),
                "The caster's eye must start inside the nearest target");
            cast.pressR();
            cast.assertAffected(touching);
            test.assertTrue(farther.getDeltaMovement().equals(Vec3.ZERO), "A target beyond the overlapping hitbox must be untouched");
        }
        test.succeed();
    }

    @GameTest(template = "arrow_lane")
    public static void useAttackReachToEntitySurface(GameTestHelper test) {
        try (var cast = new ContactCast(test)) {
            Cow target = cast.cowAtFrontFace(cast.exploder.entityInteractionRange() - .01);
            cast.pressR();
            cast.assertAffected(target);
        }
        try (var cast = new ContactCast(test)) {
            Cow target = cast.cowAtFrontFace(cast.exploder.entityInteractionRange() + .12);
            cast.pressR();
            cast.assertMissed(target);
        }
        test.succeed();
    }

    @GameTest(template = "arrow_lane")
    public static void useCurrentAttackRangeAttribute(GameTestHelper test) {
        try (var cast = new ContactCast(test)) {
            Cow target = cast.cowAtFrontFace(4.9);
            cast.setReach(4.5);
            cast.pressR();
            cast.assertMissed(target);
            cast.setReach(5.0);
            cast.pressR();
            cast.assertAffected(target);
        }
        test.succeed();
    }

    @GameTest(template = "arrow_lane")
    public static void blockBombAlsoUsesAttackReach(GameTestHelper test) {
        try (var cast = new ContactCast(test)) {
            // From the center of the player's block the near face is exactly 3.5 blocks away.
            BlockPos wall = BlockPos.containing(cast.exploder.getEyePosition()).east(4);
            cast.level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            try {
                cast.setReach(3.45);
                cast.pressR();
                test.assertTrue(cast.bomb() == null && State.of(cast.exploder).energy() == 100,
                    "Ordinary block interaction reach must not extend a bomb cast beyond attack range");
                cast.setReach(3.55);
                cast.pressR();
                var bomb = cast.bomb();
                test.assertTrue(bomb != null && bomb.contains("block") && bomb.getLong("block") == wall.asLong(),
                    "Increased attack range must let the caster arm the same block face");
            } finally {
                cast.level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            }
        }
        test.succeed();
    }

    @GameTest(template = "arrow_lane")
    public static void newlyAimedWallBlocksEntityContact(GameTestHelper test) {
        try (var cast = new ContactCast(test)) {
            Cow target = cast.cowAtFrontFace(2.85);
            BlockPos wall = BlockPos.containing(cast.exploder.getEyePosition()).east(2);
            cast.level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            try {
                // The previous cursor direction misses the wall. The current ray hits it before the mob.
                for (var player : List.of(cast.exploder, cast.mover)) {
                    player.yRotO = player.yHeadRotO = 0;
                    player.setYHeadRot(0);
                }
                cast.pressR();
                var bomb = cast.bomb();
                test.assertTrue(bomb != null && bomb.contains("block") && bomb.getLong("block") == wall.asLong(),
                    "This turn must arm the wall under the crosshair");
                test.assertTrue(target.getDeltaMovement().equals(Vec3.ZERO) && State.of(cast.mover).energy() == 100,
                    "An occluded target must receive no impulse and cost no energy");
            } finally {
                cast.level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            }
        }
        test.succeed();
    }

    private static final class ContactCast implements AutoCloseable {
        final GameTestHelper test;
        final ServerLevel level;
        final FakePlayer exploder;
        final FakePlayer mover;
        final List<Cow> cows = new ArrayList<>();

        ContactCast(GameTestHelper test) {
            this.test = test;
            level = test.getLevel();
            exploder = player(Power.EXPLOSION);
            mover = player(Power.MOMENTUM);
        }

        private FakePlayer player(Power power) {
            var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "ContactRange"));
            var origin = Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(4, 2, 3)));
            player.moveTo(origin.x, origin.y, origin.z, -90, 0);
            player.setYHeadRot(player.getYRot());
            player.yRotO = player.yHeadRotO = player.getYRot();
            RootServices.action(player, Net.CHOOSE, power.ordinal());
            RootServices.action(player, Net.ROUTE, 1);
            RootServices.action(player, Net.MODE, 1); // Three-second fuse or strong push.
            return player;
        }

        Cow cowAtFrontFace(double distance) {
            var cow = EntityType.COW.create(level);
            var eye = exploder.getEyePosition();
            cow.setPos(eye.x + distance + cow.getBbWidth() / 2, eye.y - cow.getBbHeight() / 2, eye.z);
            cow.setNoAi(true);
            cow.setNoGravity(true);
            test.assertTrue(level.addFreshEntity(cow), "The target must be spawned in the test world");
            cows.add(cow);
            return cow;
        }

        void setReach(double reach) {
            for (var player : List.of(exploder, mover))
                player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE).setBaseValue(reach);
        }

        void pressR() {
            for (var player : List.of(exploder, mover)) {
                RootServices.action(player, Net.CAST_ON, 0);
                RootServices.action(player, Net.CAST_OFF, 0);
            }
        }

        CompoundTag bomb() {
            return BombData.get(level).bombs.stream().map(CompoundTag.class::cast)
                .filter(tag -> exploder.getUUID().equals(tag.getUUID("owner"))).findFirst().orElse(null);
        }

        void assertAffected(Cow target) {
            var bomb = bomb();
            test.assertTrue(bomb != null && bomb.hasUUID("target") && bomb.getUUID("target").equals(target.getUUID()),
                "Direct contact must arm the entity under the current crosshair");
            test.assertTrue(target.getDeltaMovement().x > 0 && mover.getDeltaMovement().equals(Vec3.ZERO),
                "The push must accelerate the targeted mob along the caster's aim");
            test.assertTrue(State.of(exploder).energy() == 100 - Balance.BLAST_COST[1][0] && State.of(mover).energy() < 100,
                "Each successful cast must spend its ability cost");
        }

        void assertMissed(Cow target) {
            test.assertTrue(bomb() == null && target.getDeltaMovement().equals(Vec3.ZERO)
                && State.of(exploder).energy() == 100 && State.of(mover).energy() == 100,
                "An entity beyond attack reach must not receive either effect or spend energy");
        }

        @Override public void close() {
            cows.forEach(Cow::discard);
            var data = BombData.get(level);
            if (data.bombs.removeIf(entry -> entry instanceof CompoundTag tag && exploder.getUUID().equals(tag.getUUID("owner"))))
                data.setDirty();
        }
    }
}
