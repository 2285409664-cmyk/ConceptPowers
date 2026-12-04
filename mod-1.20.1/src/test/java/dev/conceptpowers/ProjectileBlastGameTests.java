package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class ProjectileBlastGameTests {
    private static NetheriteArrowEntity incomingArrow(GameTestHelper test, Vec3 position, double speed) {
        var arrow = new NetheriteArrowEntity(test.getLevel(), position.x, position.y, position.z,
            new ItemStack(ModItems.NETHERITE_ARROW.get()));
        arrow.setDeltaMovement(0, 0, -speed);
        return arrow;
    }

    @GameTest(template = "arrow_lane")
    public static void shieldAndTeleportRejectAttachment(GameTestHelper test) {
        var guard = test.spawn(EntityType.IRON_GOLEM, 4, 2, 4);
        guard.setNoAi(true);
        guard.setNoGravity(true);
        guard.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
        guard.startUsingItem(InteractionHand.MAIN_HAND);
        test.runAfterDelay(8, () -> {
            guard.setYRot(0);
            guard.setXRot(0);
            test.assertTrue(guard.isBlocking(), "The shield must be actively blocking before the arrow arrives");
            Vec3 contact = guard.getBoundingBox().getCenter();
            var blocked = incomingArrow(test, contact.add(0, 0, 2), 2);
            float health = guard.getHealth();
            blocked.onHitEntity(new EntityHitResult(guard, contact));
            test.assertTrue(guard.getHealth() == health && !blocked.isRemoved() && !blocked.isNoPhysics()
                && blocked.getDeltaMovement().z > 0, "A shield must return the native rebound without attaching");

            var piercing = incomingArrow(test, contact.add(0, 0, 2), 2);
            piercing.setPierceLevel((byte)1);
            test.assertTrue(piercing.getPierceLevel() == 1, "The shot must retain native Piercing until impact");
            piercing.onHitEntity(new EntityHitResult(guard, contact));
            test.assertTrue(guard.getHealth() < health && piercing.isNoPhysics() && !piercing.isRemoved(),
                "A piercing arrow that defeats the shield must attach on its first accepted hit");

            var enderman = test.spawn(EntityType.ENDERMAN, 8, 2, 4);
            Vec3 original = enderman.getBoundingBox().getCenter();
            var dodged = incomingArrow(test, original.add(0, 0, 1), 2);
            health = enderman.getHealth();
            dodged.onHitEntity(new EntityHitResult(enderman, original));
            test.assertTrue(enderman.getHealth() == health && !dodged.isNoPhysics()
                && dodged.getDeltaMovement().lengthSqr() > 0, "A dodged arrow must keep its native movement");
            test.succeed();
        });
    }

    @GameTest(template = "arrow_lane")
    public static void spentArrowDropsOnceOnSlowRejectedHit(GameTestHelper test) {
        var guard = test.spawn(EntityType.IRON_GOLEM, 4, 2, 4);
        guard.setInvulnerable(true);
        var contact = guard.getBoundingBox().getCenter();
        var arrow = incomingArrow(test, contact.add(0, 0, 1), 0.00001);
        arrow.pickup = net.minecraft.world.entity.projectile.AbstractArrow.Pickup.ALLOWED;
        NetheriteArrowItem.consumeBlast(arrow);
        var area = guard.getBoundingBox().inflate(2);
        var earlierDrops = test.getLevel().getEntitiesOfClass(ItemEntity.class, area);
        arrow.onHitEntity(new EntityHitResult(guard, contact));
        var drops = test.getLevel().getEntitiesOfClass(ItemEntity.class, area,
            item -> !earlierDrops.contains(item) && item.getItem().is(ModItems.NETHERITE_ARROW.get()));
        test.assertTrue(arrow.isRemoved() && drops.size() == 1 && drops.get(0).getItem().getCount() == 1
            && NetheriteArrowItem.remaining(drops.get(0).getItem()) == 9,
            "A slow rejected hit must preserve the nine remaining charges on exactly one pickup");
        drops.get(0).discard();
        test.succeed();
    }

    private record Shot(FakePlayer player, NetheriteArrowEntity arrow, Vec3 origin) {}

    private static Shot shoot(GameTestHelper test) {
        var level = test.getLevel();
        var origin = Vec3.atCenterOf(test.absolutePos(new BlockPos(3, 3, 3)));
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "DrillingTest"));
        player.setPos(origin.subtract(1, 0, 0));
        RootServices.action(player, Net.CHOOSE, Power.EXPLOSION.ordinal());
        State state = State.of(player);
        state.tag().putLong("xp", Balance.XP[2]);
        RootServices.action(player, Net.ROUTE, 2);
        RootServices.action(player, Net.SECONDARY, 0);
        var arrow = (NetheriteArrowEntity) ModItems.NETHERITE_ARROW.get().createArrow(
            level, new ItemStack(ModItems.NETHERITE_ARROW.get()), player);
        arrow.setPos(origin);
        arrow.setNoGravity(true);
        arrow.shoot(1, 0, 0, 2.4F, 0);
        test.assertTrue(level.addFreshEntity(arrow), "Arrow must enter the world");
        state.tag().putUUID("lastProjectile", arrow.getUUID());
        RootServices.action(player, Net.CAST_ON, 0);
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(NetheriteArrowItem.remaining(arrow) == 9, "Press and duplicate input must spend exactly one charge");
        return new Shot(player, arrow, origin);
    }

    @GameTest(template = "arrow_lane")
    public static void drillDirt(GameTestHelper test) {
        var shot = shoot(test);
        var level = test.getLevel();
        var origin = BlockPos.containing(shot.origin);
        var start = origin.offset(10, -1, -1);
        var end = origin.offset(17, 1, 1);
        BlockPos.betweenClosed(start, end).forEach(pos -> level.setBlockAndUpdate(pos, Blocks.DIRT.defaultBlockState()));
        double launchSpeed = shot.arrow.getDeltaMovement().x;
        int[] exitCharges = {-1};
        int[] lastCharges = {NetheriteArrowItem.remaining(shot.arrow)};
        long[] lastBlast = {State.now(shot.player)};
        test.onEachTick(() -> {
            ExplosionService.tick(shot.player); // FakePlayer does not tick in the player list.
            int charges = NetheriteArrowItem.remaining(shot.arrow);
            if (charges != lastCharges[0]) {
                long now = State.now(shot.player);
                test.assertTrue(charges == lastCharges[0] - 1 && now - lastBlast[0] >= 8,
                    "Tunneling must spend at most one charge every eight ticks");
                lastCharges[0] = charges;
                lastBlast[0] = now;
            }
            if (exitCharges[0] < 0 && shot.arrow.getX() > end.getX() + 2) {
                exitCharges[0] = NetheriteArrowItem.remaining(shot.arrow);
                RootServices.action(shot.player, Net.CAST_OFF, 0);
                test.assertTrue(exitCharges[0] > 0 && exitCharges[0] < 9, "The dirt must require charges and leave a surviving arrow");
                test.assertTrue(shot.arrow.getDeltaMovement().x > launchSpeed * .8, "The tunnel must preserve flight speed apart from normal drag");
            }
        });
        test.runAfterDelay(70, () -> {
            try {
                test.assertTrue(exitCharges[0] >= 0 && shot.arrow.getX() > end.getX() + 13, "The physical arrow must emerge and continue into open air, observed distance " + (shot.arrow.getX() - shot.origin.x));
                for (int i = 10; i <= 17; i++) test.assertTrue(level.isEmptyBlock(origin.east(i)), "The arrow must clear each dirt block it crosses");
                test.assertTrue(NetheriteArrowItem.remaining(shot.arrow) == exitCharges[0], "Releasing R after the hill must stop further charges");
                test.assertTrue(State.of(shot.player).energy() == 100 - (10 - exitCharges[0]) * Balance.BLAST_COST[0][0], "Each detonation must debit energy exactly once");
                test.succeed();
            } finally {
                shot.arrow.discard();
                BlockPos.betweenClosed(start, end).forEach(pos -> level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState()));
            }
        });
    }

    @GameTest(template = "arrow_lane")
    public static void heldFlightRepeatsUntilReleased(GameTestHelper test) {
        var shot = shoot(test);
        shot.arrow.setDeltaMovement(1, 0, 0);
        long first = State.now(shot.player);
        List<Long> blasts = new ArrayList<>();
        test.onEachTick(() -> {
            ExplosionService.tick(shot.player);
            int used = 9 - NetheriteArrowItem.remaining(shot.arrow);
            if (used > blasts.size()) {
                test.assertTrue(used == blasts.size() + 1, "The projectile may spend only one charge per pulse");
                blasts.add(State.now(shot.player) - first);
                if (blasts.size() == 3) RootServices.action(shot.player, Net.CAST_OFF, 0);
            }
        });
        test.runAfterDelay(70, () -> {
            try {
                test.assertTrue(blasts.equals(List.of(8L, 28L, 48L)), "Expected held airbursts at 8, 28 and 48 ticks, got " + blasts);
                test.assertTrue(shot.arrow.getX() - shot.origin.x > 20 && NetheriteArrowItem.remaining(shot.arrow) == 6,
                    "The same physical arrow must fly on after R is released");
                test.assertTrue(State.of(shot.player).energy() == 100 - 4 * Balance.BLAST_COST[0][0],
                    "The initial blast and three repeats must each debit one ability cost");
                test.succeed();
            } finally {
                shot.arrow.discard();
            }
        });
    }

    @GameTest(template = "arrow_lane")
    public static void attachedArrowUsesAirburstCadence(GameTestHelper test) {
        var shot = shoot(test);
        var target = test.spawn(EntityType.IRON_GOLEM, 12, 3, 3);
        target.setNoAi(true);
        target.setNoGravity(true);
        test.onEachTick(() -> ExplosionService.tick(shot.player));
        test.runAfterDelay(47, () -> {
            try {
                test.assertTrue(target.isAlive() && target.getBoundingBox().inflate(.3).contains(shot.arrow.position())
                    && shot.arrow.getDeltaMovement().equals(Vec3.ZERO), "The original arrow must remain attached to its target");
                test.assertTrue(NetheriteArrowItem.remaining(shot.arrow) == 7
                    && State.of(shot.player).energy() == 100 - 3 * Balance.BLAST_COST[0][0],
                    "An attached arrow may pulse at ticks eight and twenty-eight, with one charge and energy cost each");
                test.succeed();
            } finally {
                shot.arrow.discard();
                target.discard();
            }
        });
    }

    @GameTest(template = "arrow_lane")
    public static void imminentWallTakesPriorityOverAirburst(GameTestHelper test) {
        var shot = shoot(test);
        var level = test.getLevel();
        shot.arrow.setDeltaMovement(1, 0, 0);
        long first = State.now(shot.player);
        BlockPos[] wall = {null};
        test.onEachTick(() -> {
            long elapsed = State.now(shot.player) - first;
            if (elapsed == 8 && wall[0] == null) {
                wall[0] = BlockPos.containing(shot.arrow.position().add(shot.arrow.getDeltaMovement()));
                level.setBlockAndUpdate(wall[0], Blocks.DIRT.defaultBlockState());
                ExplosionService.tick(shot.player);
                test.assertTrue(NetheriteArrowItem.remaining(shot.arrow) == 9 && !level.isEmptyBlock(wall[0]),
                    "An air pulse due on the approach must wait for native impact");
            } else {
                ExplosionService.tick(shot.player);
            }
        });
        test.runAfterDelay(11, () -> {
            try {
                test.assertTrue(wall[0] != null && level.isEmptyBlock(wall[0]) && shot.arrow.getX() > wall[0].getX(),
                    "The single collision blast must open the wall and resume flight");
                test.assertTrue(NetheriteArrowItem.remaining(shot.arrow) == 8
                    && State.of(shot.player).energy() == 100 - 2 * Balance.BLAST_COST[0][0],
                    "A due pulse and immediately adjacent drill must share one blast");
                test.succeed();
            } finally {
                shot.arrow.discard();
                if (wall[0] != null) level.setBlockAndUpdate(wall[0], Blocks.AIR.defaultBlockState());
            }
        });
    }

    @GameTest(template = "arrow_lane")
    public static void stopDrilling(GameTestHelper test) {
        var shot = shoot(test);
        var wall = BlockPos.containing(shot.origin).east(10);
        var level = test.getLevel();
        level.setBlockAndUpdate(wall, Blocks.BEDROCK.defaultBlockState());
        int[] stuckCharges = {-1};
        Vec3[] lodged = {null};
        test.onEachTick(() -> ExplosionService.tick(shot.player));
        test.runAfterDelay(11, () -> {
            stuckCharges[0] = NetheriteArrowItem.remaining(shot.arrow);
            lodged[0] = shot.arrow.position();
        });
        test.runAfterDelay(18, () -> {
            try {
                test.assertTrue(stuckCharges[0] >= 8 && NetheriteArrowItem.remaining(shot.arrow) == stuckCharges[0],
                    "An unbroken obstacle must stop automatic blasts");
                test.assertTrue(Math.abs(shot.arrow.getX() - wall.getX()) <= .1 && shot.arrow.position().equals(lodged[0]) && level.getBlockState(wall).is(Blocks.BEDROCK),
                    "The arrow must stay lodged on the entry side of bedrock, arrow=" + shot.arrow.position() + ", previous=" + lodged[0] + ", wall=" + wall);
                RootServices.action(shot.player, Net.CAST_OFF, 0);
                RootServices.action(shot.player, Net.CAST_ON, 0);
                test.assertTrue(NetheriteArrowItem.remaining(shot.arrow) == stuckCharges[0] - 1, "A fresh press must still fire once on a lodged arrow");
                test.succeed();
            } finally {
                shot.arrow.discard();
                level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            }
        });
    }

    @GameTest(template = "arrow_lane")
    public static void releaseDrill(GameTestHelper test) {
        var shot = shoot(test);
        var wall = BlockPos.containing(shot.origin).east(7);
        var level = test.getLevel();
        level.setBlockAndUpdate(wall, Blocks.DIRT.defaultBlockState());
        RootServices.action(shot.player, Net.CAST_OFF, 0);
        test.onEachTick(() -> ExplosionService.tick(shot.player));
        test.runAfterDelay(12, () -> {
            try {
                test.assertTrue(level.getBlockState(wall).is(Blocks.DIRT) && Math.abs(shot.arrow.getX() - wall.getX()) <= .1
                    && NetheriteArrowItem.remaining(shot.arrow) == 9, "Releasing R must leave the next obstacle intact");
                RootServices.action(shot.player, Net.CAST_ON, 0);
                test.assertTrue(level.isEmptyBlock(wall) && shot.arrow.getDeltaMovement().x > 2
                    && NetheriteArrowItem.remaining(shot.arrow) == 8, "Pressing R on the lodged arrow must reopen its flight path");
                test.succeed();
            } finally {
                shot.arrow.discard();
                level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            }
        });
    }

    private static FakePlayer airburstCaster(GameTestHelper test) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "AirburstTest"));
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(3, 3, 3))));
        RootServices.action(player, Net.CHOOSE, Power.EXPLOSION.ordinal());
        return player;
    }

    @GameTest(template = "volley_empty", batch = "block_use")
    public static void blockUseFirework(GameTestHelper test) {
        var level = test.getLevel();
        var player = airburstCaster(test);
        var hand = InteractionHand.OFF_HAND;
        var rocket = new ItemStack(Items.FIREWORK_ROCKET);
        player.setItemInHand(hand, rocket);
        var block = test.absolutePos(new BlockPos(2, 4, 2));
        var previous = level.getBlockState(block);
        var face = Vec3.atCenterOf(block).add(-.5, 0, 0);
        player.setPos(face.add(-4.4, -player.getEyeHeight(), 0));
        level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
        List<FireworkRocketEntity> launched = List.of();
        try {
            RootServices.action(player, Net.MODE, 1);
            RootServices.action(player, Net.PREPARE, 0);
            var hit = new BlockHitResult(face, Direction.WEST, block, false);
            player.gameMode.useItemOn(player, level, rocket, hand, hit);
            launched = level.getEntitiesOfClass(FireworkRocketEntity.class, new AABB(block).inflate(1),
                firework -> firework.getOwner() == player);
            test.assertTrue(launched.size() == 1 && player.getItemInHand(hand).isEmpty(),
                "Using the last offhand rocket on a reachable stone face must place exactly one firework");
            var firework = launched.get(0);
            test.assertTrue(firework.position().distanceToSqr(player.getEyePosition()) > 16,
                "The vanilla firework must spawn beyond the four-block fallback");
            test.assertTrue(firework.getPersistentData().getBoolean("blastPayload")
                && firework.getPersistentData().getInt("blastMode") == 1
                && !ExplosionService.hasContactPreparation(State.of(player), State.now(player)),
                "The real block-use call must attach the selected fuse and spend the preparation");
            test.succeed();
        } finally {
            launched.forEach(FireworkRocketEntity::discard);
            level.setBlockAndUpdate(block, previous);
            ShotVolley.invalidate(player);
        }
    }

    private static List<Snowball> prepareSnowballs(GameTestHelper test, FakePlayer player, int count) {
        var level = test.getLevel();
        var weapon = new ItemStack(Items.SNOWBALL, count);
        player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
        RootServices.action(player, Net.PREPARE, 0);
        ShotVolley.beginExternal(player, weapon, new Event() {});
        List<Snowball> projectiles = new ArrayList<>();
        try (var scope = ShotVolley.enterSource(weapon, player)) {
            for (int i = 0; i < count; i++) {
                var ball = new Snowball(EntityType.SNOWBALL, level);
                ball.setOwner(player);
                // The last bolt materializes at a spell target within this same weapon invocation.
                ball.setPos(player.getEyePosition().add(i - 1, i == count - 1 ? 12 : 0, 1));
                ball.setNoGravity(true);
                test.assertTrue(level.addFreshEntity(ball), "The volley member must be inserted");
                projectiles.add(ball);
            }
        }
        for (var ball : projectiles) {
            test.assertTrue(ball.getPersistentData().getBoolean("blastPayload"), "Each volley member must receive the instant attachment");
        }
        return projectiles;
    }

    @GameTest(template = "volley_empty")
    public static void airburstOnlyConsumesPaidSnowballs(GameTestHelper test) {
        var player = airburstCaster(test);
        var projectiles = prepareSnowballs(test, player, 3);
        try {
            var state = State.of(player);
            double cost = Balance.BLAST_COST[0][0];
            state.tag().putDouble("energy", 2 * cost);
            RootServices.action(player, Net.CAST_ON, 0);
            test.assertTrue(projectiles.get(0).isRemoved() && projectiles.get(1).isRemoved()
                && !projectiles.get(2).isRemoved() && state.energy() == 0, "Airburst consumes only paid projectiles in launch order");
            test.assertTrue(projectiles.get(2).getPersistentData().getBoolean("blastPayload"), "Unpaid projectile must retain its impact attachment");
            state.tag().putDouble("energy", cost);
            RootServices.action(player, Net.CAST_OFF, 0);
            RootServices.action(player, Net.CAST_ON, 0);
            test.assertTrue(projectiles.get(2).isRemoved() && state.energy() == 0, "A fresh R press must detonate the surviving snowball");
            test.succeed();
        } finally {
            projectiles.forEach(Snowball::discard);
            ShotVolley.invalidate(player);
        }
    }

    private static NetheriteArrowEntity primedNetheriteArrow(GameTestHelper test, FakePlayer player, int charges) {
        var level = test.getLevel();
        var bow = new ItemStack(Items.BOW);
        var ammo = new ItemStack(ModItems.NETHERITE_ARROW.get());
        var data = ItemData.get(ammo);
        data.putInt(NetheriteArrowItem.BLASTS, charges);
        ItemData.put(ammo, data);
        player.setItemInHand(InteractionHand.MAIN_HAND, bow);
        RootServices.action(player, Net.PREPARE, 0);
        ShotVolley.beginExternal(player, bow, new Event() {});
        var arrow = (NetheriteArrowEntity) ModItems.NETHERITE_ARROW.get().createArrow(level, ammo, player);
        try (var scope = ShotVolley.enterSource(bow, player)) {
            arrow.setPos(player.getEyePosition().add(1, 0, 0));
            arrow.setNoGravity(true);
            arrow.shoot(1, 0, 0, 1.5F, 0);
            test.assertTrue(level.addFreshEntity(arrow), "Netherite arrow must spawn");
        }
        test.assertTrue(arrow.getPersistentData().getBoolean("blastPayload"), "V must arm the default contact shot");
        return arrow;
    }

    @GameTest(template = "volley_empty")
    public static void directAirburstSpendsLastArrowCharge(GameTestHelper test) {
        var player = airburstCaster(test);
        var arrow = primedNetheriteArrow(test, player, 1);
        var victim = test.spawn(EntityType.COW, 4, 3, 3);
        victim.setPos(arrow.position());
        float health = victim.getHealth();
        var state = State.of(player);
        double energy = state.energy();
        try {
            RootServices.action(player, Net.CAST_ON, 0);
            RootServices.action(player, Net.CAST_ON, 0);
            test.assertTrue(arrow.isRemoved() && NetheriteArrowItem.remaining(arrow) == 0
                && state.energy() == energy - Balance.BLAST_COST[0][0] && victim.getHealth() < health,
                "Spending the last arrow charge must detonate once and remove the exhausted arrow");
            test.succeed();
        } finally {
            arrow.discard();
            victim.discard();
            ShotVolley.invalidate(player);
        }
    }

    @GameTest(template = "arrow_lane")
    public static void directAirburstKeepsNetheriteArrow(GameTestHelper test) {
        var player = airburstCaster(test);
        var level = test.getLevel();
        var state = State.of(player);
        RootServices.action(player, Net.SECONDARY, 0);
        var arrow = primedNetheriteArrow(test, player, 10);
        var origin = arrow.position();
        var velocity = arrow.getDeltaMovement();
        var wall = BlockPos.containing(origin).east(12);
        level.setBlockAndUpdate(wall, Blocks.DIRT.defaultBlockState());
        var cost = Balance.BLAST_COST[0][0];
        state.tag().putDouble("energy", cost - 1);
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(NetheriteArrowItem.remaining(arrow) == 10 && arrow.getPersistentData().getBoolean("blastPayload")
            && state.energy() == cost - 1, "Unaffordable R must preserve both the arrow and its primed payload");
        RootServices.action(player, Net.CAST_OFF, 0);
        state.tag().putDouble("energy", 100);
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(level.getEntity(arrow.getUUID()) == arrow && arrow.getDeltaMovement().equals(velocity)
            && NetheriteArrowItem.remaining(arrow) == 9 && !arrow.getPersistentData().getBoolean("blastPayload"),
            "The default contact route must retain the moving original arrow, spend one use, and clear V");
        test.onEachTick(() -> ExplosionService.tick(player));
        test.runAfterDelay(12, () -> {
            try {
                test.assertTrue(Math.abs(arrow.getX() - wall.getX()) < .1 && level.getBlockState(wall).is(Blocks.DIRT),
                    "The surviving arrow must reach the test wall without a second contact blast");
                test.assertTrue(NetheriteArrowItem.remaining(arrow) == 9 && state.energy() == 100 - cost,
                    "Holding direct-contact R must charge this V shot just once");
                test.succeed();
            } finally {
                arrow.discard();
                level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
                ShotVolley.invalidate(player);
            }
        });
    }

    @GameTest(template = "arrow_lane")
    public static void nativeSnowballContacts(GameTestHelper test) {
        var player = airburstCaster(test);
        var state = State.of(player);
        var balls = prepareSnowballs(test, player, 2);
        var level = test.getLevel();
        var block = test.absolutePos(new BlockPos(8, 3, 3));
        var cow = test.spawn(EntityType.COW, 29, 3, 3);
        cow.setNoAi(true);
        cow.setNoGravity(true);
        level.setBlockAndUpdate(block, Blocks.DIRT.defaultBlockState());
        balls.get(0).setPos(cow.getBoundingBox().getCenter().add(-2, 0, 0));
        balls.get(1).setPos(Vec3.atCenterOf(block).add(-2, 0, 0));
        for (var ball : balls) ball.setDeltaMovement(new Vec3(1, 0, 0));
        state.tag().putBoolean("terrain", true);
        float health = cow.getHealth();
        double energy = state.energy();
        test.runAfterDelay(6, () -> {
            try {
                test.assertTrue(balls.stream().allMatch(Snowball::isRemoved), "Both snowballs must complete vanilla impact");
                test.assertTrue(cow.getHealth() < health && level.isEmptyBlock(block), "The mob and block must receive their own contact blasts");
                test.assertTrue(state.energy() == energy - 2 * Balance.BLAST_COST[0][0], "Each collision must spend energy once");
                test.succeed();
            } finally {
                balls.forEach(Snowball::discard);
                cow.discard();
                level.setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
                ShotVolley.invalidate(player);
            }
        });
    }

    private static List<NetheriteArrowEntity> fireCrossbow(GameTestHelper test, FakePlayer owner, boolean multishot) {
        var level = test.getLevel();
        var hand = InteractionHand.MAIN_HAND;
        var bow = new ItemStack(Items.CROSSBOW);
        if (multishot) bow.enchant(Enchantments.MULTISHOT, 1);
        owner.setItemInHand(hand, bow);
        owner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ModItems.NETHERITE_ARROW.get()));
        var area = owner.getBoundingBox().inflate(4);
        var before = level.getEntitiesOfClass(NetheriteArrowEntity.class, area, a -> a.getOwner() == owner);
        owner.gameMode.useItem(owner, level, bow, hand);
        owner.useItemRemaining = bow.getUseDuration() - CrossbowItem.getChargeDuration(bow);
        owner.releaseUsingItem();
        owner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARROW));
        test.assertTrue(CrossbowItem.isCharged(bow) && RangedCompatibility.hasLoadedNetheriteArrow(bow.copy()),
            "The charged crossbow must retain its netherite arrow appearance after changing ammunition in hand");
        owner.gameMode.useItem(owner, level, bow, hand);
        test.assertTrue(!RangedCompatibility.hasLoadedNetheriteArrow(bow), "A fired crossbow must clear its loaded arrow appearance");
        var fired = level.getEntitiesOfClass(NetheriteArrowEntity.class, area,
            arrow -> arrow.getOwner() == owner && !before.contains(arrow));
        test.assertTrue(fired.size() == (multishot ? 3 : 1), "Native crossbow must produce the requested volley");
        for (var arrow : fired) {
            // Keep the arrows in tracking range through the hold timer, retaining their individual directions.
            arrow.setNoGravity(true);
            arrow.setDeltaMovement(arrow.getDeltaMovement().scale(.025));
        }
        return fired;
    }

    @GameTest(template = "volley_empty")
    public static void multishotNetheriteDetonation(GameTestHelper test) {
        var level = test.getLevel();
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "VolleyBlast"));
        var origin = test.absolutePos(BlockPos.ZERO);
        owner.setPos((origin.getX() & ~15) + 7.5, 229, (origin.getZ() & ~15) + 7.5);
        RootServices.action(owner, Net.CHOOSE, Power.EXPLOSION.ordinal());
        RootServices.action(owner, Net.ROUTE, 2);
        var state = State.of(owner);
        state.tag().putBoolean("terrain", false);
        state.tag().putDouble("energy", 100);
        double cost = Balance.BLAST_COST[0][0];

        // Three distinct releases occur in one tick. Holding R belongs to the selected release.
        var older = fireCrossbow(test, owner, false).get(0);
        var selected = fireCrossbow(test, owner, true);
        RootServices.action(owner, Net.CAST_ON, 0);
        RootServices.action(owner, Net.CAST_ON, 0);
        test.assertTrue(older.isAlive() && NetheriteArrowItem.remaining(older) == 10
            && selected.stream().allMatch(a -> NetheriteArrowItem.remaining(a) == 9)
            && state.energy() == 100 - 3 * cost,
            "One press must spend one charge and one ability cost per arrow in the latest volley only");

        var newer = fireCrossbow(test, owner, true);
        var transferred = selected.get(0);
        var reflector = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "OtherShooter"));
        transferred.setOwner(reflector);
        test.onEachTick(() -> ExplosionService.tick(owner));
        test.runAfterDelay(10, () -> {
            try {
                test.assertTrue(NetheriteArrowItem.remaining(transferred) == 9
                    && selected.stream().filter(a -> a != transferred).allMatch(a -> NetheriteArrowItem.remaining(a) == 8)
                    && newer.stream().allMatch(a -> NetheriteArrowItem.remaining(a) == 10)
                    && NetheriteArrowItem.remaining(older) == 10 && state.energy() == 100 - 5 * cost,
                    "Holding R must repeat only for still-owned members of the locked volley");
                RootServices.action(owner, Net.CAST_OFF, 0);
                state.tag().putDouble("energy", cost);
                RootServices.action(owner, Net.CAST_ON, 0);
                test.assertTrue(state.energy() == 0 && newer.stream().filter(a -> NetheriteArrowItem.remaining(a) == 9).count() == 1
                    && newer.stream().filter(a -> NetheriteArrowItem.remaining(a) == 10).count() == 2,
                    "Repressing R must select the new volley and spend durability only on the affordable arrow");
                test.succeed();
            } finally {
                RootServices.action(owner, Net.CAST_OFF, 0);
                older.discard();
                selected.forEach(NetheriteArrowEntity::discard);
                newer.forEach(NetheriteArrowEntity::discard);
                reflector.discard();
                ShotVolley.invalidate(owner);
                owner.discard();
            }
        });
    }
}
