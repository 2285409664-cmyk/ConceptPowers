package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MomentumTerrainGameTests {
    @GameTest(template = "volley_empty")
    public static void hardnessControlsResistance(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(BlockPos.ZERO);
        for (Block block : new Block[]{Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN}) {
            checkResistance(test, MomentumTerrain.resistance(block.defaultBlockState(), level, pos), 125, 60);
        }
        for (Block block : new Block[]{Blocks.OAK_PLANKS, Blocks.COBBLESTONE}) {
            checkResistance(test, MomentumTerrain.resistance(block.defaultBlockState(), level, pos), 54, 10 + 8.0 / 7);
        }
        checkResistance(test, MomentumTerrain.resistance(Blocks.IRON_BLOCK.defaultBlockState(), level, pos), 90, 18);
        checkResistance(test, MomentumResistance.forHardness(0), 20, 2);
        checkResistance(test, MomentumResistance.forHardness(1), 36, 7);
        checkResistance(test, MomentumResistance.forHardness(27.5), 107.5, 39);
        checkResistance(test, MomentumResistance.forHardness(100), 250, 120);
        for (double hardness : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            var resistance = MomentumResistance.forHardness(hardness);
            test.assertTrue(resistance.breakSpeed() == Double.POSITIVE_INFINITY
                    && resistance.speedLoss() == Double.POSITIVE_INFINITY, "Invalid hardness must prevent impact breaks");
        }
        test.succeed();
    }

    private static void checkResistance(GameTestHelper test, MomentumResistance actual, double threshold, double loss) {
        test.assertTrue(Math.abs(actual.breakSpeed() - threshold) < 1e-6 && Math.abs(actual.speedLoss() - loss) < 1e-6,
            "Expected break speed " + threshold + " and speed loss " + loss + ", got " + actual);
    }

    @GameTest(template = "volley_empty")
    public static void terrainPermission(GameTestHelper test) {
        var level = test.getLevel();
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Impact"));
        var traveler = new FakePlayer(level.getServer().getLevel(Level.NETHER), new GameProfile(UUID.randomUUID(), "Traveler"));
        var arrow = EntityType.ARROW.create(level);
        var origin = test.absolutePos(BlockPos.ZERO);
        var pos = new BlockPos((origin.getX() & ~15) + 4, 225, (origin.getZ() & ~15) + 5);
        var old = level.getBlockState(pos);
        var stone = Blocks.STONE.defaultBlockState();
        var glass = Blocks.GLASS.defaultBlockState();
        var center = Vec3.atCenterOf(pos);
        var axis = new Vec3(1, 0, 0);
        var hit = new BlockHitResult(center, Direction.WEST, pos, false);
        var crater = ChargedImpactCrater.forCharge(4, true, 1);
        try {
            var obsidian = Blocks.OBSIDIAN.defaultBlockState();
            level.setBlockAndUpdate(pos, obsidian);
            test.assertTrue(!Double.isFinite(MomentumTerrain.tryBreakProjectile(level, owner, arrow, pos, obsidian, 124.99))
                    && level.getBlockState(pos) == obsidian, "Obsidian must withstand 124.99 blocks/s");
            test.assertTrue(MomentumTerrain.tryBreakProjectile(level, owner, arrow, pos, obsidian, 125) == 60
                    && level.isEmptyBlock(pos), "125 blocks/s must break obsidian and spend 60 blocks/s");
        } finally {
            level.setBlockAndUpdate(pos, old);
        }
        int[] callbacks = {0};
        Consumer<BlockEvent.BreakEvent> protect = event -> {
            if (!event.getPos().equals(pos) || event.getPlayer() != owner && event.getPlayer() != traveler) return;
            callbacks[0]++;
            test.assertTrue(event.getLevel() == level && event.getState() == stone, "Break requests must describe the impact world and expected block");
            if (callbacks[0] == 1) event.setCanceled(true);
            else if (callbacks[0] == 2) level.setBlockAndUpdate(pos, glass);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, protect);
        try {
            level.setBlockAndUpdate(pos, stone);
            crater.carve(level, traveler, arrow, center, axis, hit, 240);
            test.assertTrue(callbacks[0] == 0 && level.getBlockState(pos) == stone,
                "A crater may not ask permission or destroy terrain on behalf of a caster in another dimension");
            test.assertTrue(!MomentumTerrain.tryBreak(level, owner, arrow, pos, glass) && callbacks[0] == 0,
                "A stale expected block must be rejected before posting a break event");
            test.assertTrue(!MomentumTerrain.tryBreak(level, owner, arrow, pos, stone) && callbacks[0] == 1
                && level.getBlockState(pos) == stone, "Canceling one impact break must preserve the original block");
            test.assertTrue(!MomentumTerrain.tryBreak(level, owner, arrow, pos, stone) && callbacks[0] == 2
                && level.getBlockState(pos) == glass, "A replacement made by a break listener must survive the impact");
            level.setBlockAndUpdate(pos, stone);
            test.assertTrue(MomentumTerrain.tryBreak(level, owner, arrow, pos, stone) && callbacks[0] == 3 && level.isEmptyBlock(pos),
                "The unchanged, permitted block should break exactly once");
        } finally {
            NeoForge.EVENT_BUS.unregister(protect);
            level.setBlockAndUpdate(pos, old);
        }
        test.succeed();
    }

    private enum Shot { ORDINARY, IMPULSE, OVERDRAW }

    private static Arrow launch(GameTestHelper test, FakePlayer owner, BlockPos wall, Shot shot) {
        return launch(test, owner, wall, shot, 1);
    }

    private static Arrow launch(GameTestHelper test, FakePlayer owner, BlockPos wall, Shot shot, double fraction) {
        var level = test.getLevel();
        var arrow = new Arrow(EntityType.ARROW, level);
        var muzzle = Vec3.atCenterOf(wall).add(-2, 0, 0);
        owner.setPos(muzzle.add(0, -owner.getEyeHeight(), 0));
        arrow.setOwner(owner);
        arrow.setPos(muzzle);
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(3, 0, 0);
        if (shot != Shot.ORDINARY) {
            State.of(owner).tag().remove("lastImpulse");
            var bow = new ItemStack(Items.BOW);
            owner.setItemInHand(InteractionHand.MAIN_HAND, bow);
            RootServices.action(owner, Net.PREPARE, 0);
            ShotVolley.beginExternal(owner, bow, new Event() {});
            if (shot == Shot.OVERDRAW) {
                var state = State.of(owner);
                ShotVolley.setCharge(owner, new ChargedProjectileService.Charge(bow, state.strength(), state.mode() == 1, fraction));
            }
            try (var source = ShotVolley.enterSource(bow, owner)) {
                test.assertTrue(level.addFreshEntity(arrow), "The empowered arrow must spawn");
            }
            test.assertTrue(arrow.getPersistentData().contains("conceptpowers_momentum")
                    && (ChargedProjectileService.minimumDirectDamage(arrow) > 0) == (shot == Shot.OVERDRAW),
                "The arrow must have the requested impulse or paid overdraw before impact");
            ShotVolley.invalidate(owner);
        } else {
            test.assertTrue(level.addFreshEntity(arrow), "The ordinary arrow must spawn");
        }
        return arrow;
    }

    private static Arrow fireCrossbow(GameTestHelper test, FakePlayer owner, BlockPos wall) {
        var level = test.getLevel();
        var hand = InteractionHand.MAIN_HAND;
        var crossbow = new ItemStack(Items.CROSSBOW);
        owner.setPos(Vec3.atCenterOf(wall).add(-2, -owner.getEyeHeight(), 0));
        owner.setYRot(-90);
        owner.setYHeadRot(-90);
        owner.setXRot(0);
        owner.setItemInHand(hand, crossbow);
        owner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARROW));
        owner.gameMode.useItem(owner, level, crossbow, hand);
        owner.useItemRemaining = crossbow.getUseDuration(owner) - CrossbowItem.getChargeDuration(crossbow, owner);
        owner.releaseUsingItem();
        test.assertTrue(CrossbowItem.isCharged(crossbow), "The real crossbow must have an arrow loaded");
        State.of(owner).tag().remove("lastImpulse");
        RootServices.action(owner, Net.PREPARE, 0);
        owner.gameMode.useItem(owner, level, crossbow, hand);
        var arrows = level.getEntitiesOfClass(Arrow.class, owner.getBoundingBox().inflate(2),
            arrow -> arrow.getOwner() == owner);
        test.assertTrue(arrows.size() == 1, "One loaded crossbow must produce one bolt in its lane");
        var arrow = arrows.get(0);
        test.assertTrue(arrow.getPersistentData().contains("conceptpowers_momentum")
                && ChargedProjectileService.minimumDirectDamage(arrow) == 0,
            "A crossbow bolt must take the direct impulse path without a paid overdraw");
        var velocity = arrow.getDeltaMovement();
        test.assertTrue(velocity.normalize().x > .99, "The native crossbow must launch along the test lane; got " + velocity);
        // Remove vanilla inaccuracy without changing paid speed before the first physical tick.
        arrow.setDeltaMovement(velocity.length(), 0, 0);
        arrow.setNoGravity(true);
        return arrow;
    }

    private static boolean atFace(Arrow arrow, BlockPos wall) {
        return !arrow.isRemoved() && ((ArrowFlightAccess) arrow).conceptpowers$isEmbedded()
            && Math.abs(arrow.getX() - wall.getX()) < .3
            && Math.abs(arrow.getY() - wall.getY() - .5) <= .6 && Math.abs(arrow.getZ() - wall.getZ() - .5) <= .6;
    }

    private static Arrow twiceAcceleratedBolt(GameTestHelper test, FakePlayer owner, BlockPos wall) {
        Arrow arrow = fireCrossbow(test, owner, wall);
        test.assertTrue(MomentumService.apply(owner, arrow, State.of(owner), new Vec3(1, 0, 0), 4, true),
            "The airborne bolt must accept a second paid strong impulse");
        return arrow;
    }

    @GameTest(template = "volley_empty")
    public static void chargedArrowFlight(GameTestHelper test) {
        var level = test.getLevel();
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "CraterFlight"));
        var players = PayloadContactGameTests.online(test);
        players.put(owner.getUUID(), owner);
        RootServices.action(owner, Net.CHOOSE, Power.MOMENTUM.ordinal());
        var state = State.of(owner).tag();
        state.putLong("xp", Balance.XP[4]);
        state.putInt("strength", 4);
        state.putDouble("energy", State.of(owner).cap());
        RootServices.action(owner, Net.MODE, 1);

        // Stay in the loaded test chunk. Each lane has a separate height, clear of the other craters.
        var column = test.absolutePos(BlockPos.ZERO);
        var face = new BlockPos((column.getX() & ~15) + 5, 245, column.getZ());
        var hard = face.below(12);
        var lowBolt = face.below(24);
        var lowDraw = face.below(36);
        var protectedDraw = face.below(48);
        var protectedBolt = face.below(60);
        var matchedDraw = face.below(72);
        var backstop = face.east(3);
        var blocked = face.above(12);
        var ordinary = face.above(24);
        var mobLane = face.above(36);
        var witness = mobLane.east(4).north();
        var narrow = face.above(48);
        Map<BlockPos, Block> blocks = Map.ofEntries(
            Map.entry(hard, Blocks.OBSIDIAN), Map.entry(hard.east(), Blocks.OBSIDIAN), Map.entry(hard.east(2), Blocks.DIRT),
            Map.entry(matchedDraw, Blocks.OBSIDIAN), Map.entry(matchedDraw.east(), Blocks.OBSIDIAN),
            Map.entry(matchedDraw.east(2), Blocks.DIRT),
            Map.entry(lowBolt, Blocks.OBSIDIAN), Map.entry(lowDraw, Blocks.OBSIDIAN),
            Map.entry(protectedDraw, Blocks.OBSIDIAN), Map.entry(protectedDraw.east(), Blocks.DIRT),
            Map.entry(protectedBolt, Blocks.OBSIDIAN), Map.entry(protectedBolt.east(), Blocks.DIRT),
            Map.entry(face, Blocks.OBSIDIAN), Map.entry(face.east(), Blocks.CRYING_OBSIDIAN), Map.entry(face.east(2), Blocks.OBSIDIAN),
            Map.entry(backstop, Blocks.BEDROCK),
            Map.entry(blocked, Blocks.BEDROCK), Map.entry(blocked.east(), Blocks.STONE), Map.entry(ordinary, Blocks.STONE),
            Map.entry(mobLane, Blocks.STONE), Map.entry(mobLane.east(6), Blocks.BEDROCK), Map.entry(witness, Blocks.STONE),
            Map.entry(narrow, Blocks.DIRT), Map.entry(narrow.north(), Blocks.DIRT), Map.entry(narrow.east(2), Blocks.BEDROCK));
        Map<BlockPos, BlockState> original = new LinkedHashMap<>();
        blocks.forEach((pos, block) -> {
            original.put(pos, level.getBlockState(pos));
            level.setBlockAndUpdate(pos, block.defaultBlockState());
        });
        var target = test.spawn(EntityType.COW, 1, 2, 1);
        target.setNoAi(true);
        target.setNoGravity(true);
        target.setPos(Vec3.atBottomCenterOf(mobLane.east(4)));
        float health = target.getHealth();
        var tunneled = launch(test, owner, face, Shot.OVERDRAW);
        var stopped = launch(test, owner, blocked, Shot.OVERDRAW);
        var plain = launch(test, owner, ordinary, Shot.ORDINARY);
        var mobShot = launch(test, owner, mobLane, Shot.OVERDRAW);
        var drilled = launch(test, owner, narrow, Shot.IMPULSE);
        var hardBolt = twiceAcceleratedBolt(test, owner, hard);
        var deniedDraw = launch(test, owner, protectedDraw, Shot.OVERDRAW);
        var deniedBolt = twiceAcceleratedBolt(test, owner, protectedBolt);
        var weakBolt = fireCrossbow(test, owner, lowBolt);
        state.putInt("strength", 3);
        // At tier IV, 30% overdraw grants 130.6 blocks/s, close to the repeated direct impulse's 130 cap.
        var matchedArrow = launch(test, owner, matchedDraw, Shot.OVERDRAW, .30);
        for (var shot : java.util.List.of(hardBolt, matchedArrow)) {
            double paid = MomentumService.data(shot).getDouble("grantx");
            test.assertTrue(paid >= 125 && paid < 185, "Both test shots must have exactly one layer of paid speed; got " + paid);
        }
        var weakDraw = launch(test, owner, lowDraw, Shot.OVERDRAW, .13);
        Consumer<BlockEvent.BreakEvent> protect = event -> {
            if (event.getPlayer() == owner && (event.getPos().equals(protectedDraw) || event.getPos().equals(protectedBolt)))
                event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, protect);
        test.runAfterDelay(7, () -> {
            try {
                test.assertTrue(level.isEmptyBlock(face) && level.isEmptyBlock(face.east()),
                    "A full tier-five overdraw must open the first two obsidian blocks");
                test.assertTrue(level.isEmptyBlock(hard) && atFace(hardBolt, hard.east()) && level.getBlockState(hard.east()).is(Blocks.OBSIDIAN)
                        && level.getBlockState(hard.east(2)).is(Blocks.DIRT),
                    "A crossbow bolt must spend its speed on the first obsidian block and lodge in the second");
                test.assertTrue(level.isEmptyBlock(matchedDraw) && atFace(matchedArrow, matchedDraw.east())
                        && level.getBlockState(matchedDraw.east()).is(Blocks.OBSIDIAN) && level.getBlockState(matchedDraw.east(2)).is(Blocks.DIRT),
                    "An overdraw arrow with one block of budget must lodge in the second obsidian without carving behind it");
                test.assertTrue(level.getBlockState(lowBolt).is(Blocks.OBSIDIAN) && atFace(weakBolt, lowBolt)
                        && level.getBlockState(lowDraw).is(Blocks.OBSIDIAN) && atFace(weakDraw, lowDraw),
                    "One direct tier-five impulse and a comparable 100 blocks/s overdraw must lodge in the first obsidian");
                test.assertTrue(atFace(deniedBolt, protectedBolt) && atFace(deniedDraw, protectedDraw)
                        && level.getBlockState(protectedBolt).is(Blocks.OBSIDIAN) && level.getBlockState(protectedBolt.east()).is(Blocks.DIRT)
                        && level.getBlockState(protectedDraw).is(Blocks.OBSIDIAN) && level.getBlockState(protectedDraw.east()).is(Blocks.DIRT),
                    "A protected obsidian face must stop both paid arrows and shield the dirt behind it");
                test.assertTrue(atFace(tunneled, face.east(2)) && level.getBlockState(face.east(2)).is(Blocks.OBSIDIAN)
                        && level.getBlockState(backstop).is(Blocks.BEDROCK),
                    "After two 60 blocks/s losses the original arrow must lodge in the third obsidian block");
                test.assertTrue(atFace(stopped, blocked) && level.getBlockState(blocked.east()).is(Blocks.STONE),
                    "An unbroken first contact must stop the arrow and protect the stone behind it");
                test.assertTrue(atFace(plain, ordinary) && level.getBlockState(ordinary).is(Blocks.STONE),
                    "An ordinary arrow must lodge at its original stone face");
                test.assertTrue(level.isEmptyBlock(narrow) && level.getBlockState(narrow.north()).is(Blocks.DIRT)
                        && atFace(drilled, narrow.east(2)),
                    "An impulse without overdraw must break only the block on its line and lodge in the bedrock behind it");
                test.assertTrue(level.isEmptyBlock(mobLane) && mobShot.isRemoved() && target.getHealth() < health,
                    "The remaining flight must register a native hit on the mob before the far wall");
                test.assertTrue(level.getBlockState(witness).is(Blocks.STONE),
                    "Hitting that mob must not spend the same crater a second time");
                test.succeed();
            } finally {
                tunneled.discard();
                stopped.discard();
                plain.discard();
                mobShot.discard();
                drilled.discard();
                hardBolt.discard();
                matchedArrow.discard();
                weakBolt.discard();
                weakDraw.discard();
                deniedBolt.discard();
                deniedDraw.discard();
                NeoForge.EVENT_BUS.unregister(protect);
                target.discard();
                original.forEach(level::setBlockAndUpdate);
                ShotVolley.invalidate(owner);
                players.remove(owner.getUUID(), owner);
                owner.discard();
            }
        });
    }
}
