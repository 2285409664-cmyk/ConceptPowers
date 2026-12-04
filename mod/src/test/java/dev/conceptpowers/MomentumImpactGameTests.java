package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MomentumImpactGameTests {
    private MomentumImpactGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void onlyOverdrawAddsFortyPercent(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 200)) {
            Arrow arrow = p.paidArrow(2, 1, new Vec3(0, 0, 1));
            p.closeTo(arrow.getDeltaMovement().length() * 20, 190, "full tier-three release speed");
            p.closeTo(arrow.getBaseDamage() * arrow.getDeltaMovement().length(), 56,
                "the native arrow must carry the stronger minimum direct damage");
            ItemStack snowballs = new ItemStack(Items.SNOWBALL, 2);
            p.arm(snowballs, 2);
            Snowball[] thrown = new Snowball[1];
            double[] nativeSpeed = new double[1];
            Consumer<EntityJoinLevelEvent> launch = event -> {
                if (event.getEntity() instanceof Snowball ball && ball.getOwner() == p.player) {
                    thrown[0] = ball;
                    nativeSpeed[0] = ball.getDeltaMovement().length() * 20;
                    p.entities.add(ball);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, launch);
            try {
                NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(p.player, InteractionHand.MAIN_HAND));
                snowballs.use(p.level, p.player, InteractionHand.MAIN_HAND);
            } finally { NeoForge.EVENT_BUS.unregister(launch); }
            helper.assertTrue(thrown[0] != null, "ordinary right click must really throw a snowball");
            p.closeTo(thrown[0].getDeltaMovement().length() * 20 - nativeSpeed[0], 58, "ordinary strong impulse on snowball");
            helper.assertFalse(thrown[0].getPersistentData().contains("conceptpowers_charged_projectile"),
                "a direct throw must not receive a charged crater or impact damage");

            Arrow narrow = p.paidArrow(0, 1, new Vec3(0, 0, 1));
            BlockPos soil = p.origin.above(4);
            p.block(soil, Blocks.DIRT);
            p.block(soil.east(), Blocks.DIRT);
            narrow.setPos(Vec3.atCenterOf(soil).add(0, 0, -2));
            NeoForge.EVENT_BUS.post(new EntityTickEvent.Pre(narrow));
            NeoForge.EVENT_BUS.post(new EntityTickEvent.Post(narrow));
            helper.assertTrue(p.level.isEmptyBlock(soil) && p.level.getBlockState(soil.east()).is(Blocks.DIRT),
                "a full tier-one shot must still drill soft blocks on its flight line alone");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void softBlocksDampBothArrowModes(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 208)) {
            var hay = new BlockPos((p.origin.getX() & ~15) + 5, p.origin.getY(), (p.origin.getZ() & ~15) + 5);
            for (boolean charged : new boolean[]{false, true}) {
                p.block(hay, Blocks.HAY_BLOCK);
                p.block(hay.east(), Blocks.OAK_LEAVES);
                Vec3 muzzle = Vec3.atCenterOf(hay).add(-1, 0, 0);
                Arrow arrow;
                if (charged) {
                    double fraction = (100 - Balance.STRONG_DELTA[3]) / (1.4 * Balance.CHARGE_DELTA_SPEED[3]);
                    arrow = p.paidArrow(3, fraction, new Vec3(2, 0, 0));
                    Vec3 face = Vec3.atCenterOf(hay).add(-.5, 0, 0);
                    p.contact(arrow, new BlockHitResult(face, Direction.WEST, hay, false));
                    ((ArrowFlightAccess)arrow).conceptpowers$setEmbedded(true);
                    p.flush();
                } else {
                    arrow = new Arrow(EntityType.ARROW, p.level);
                    arrow.setOwner(p.player);
                    arrow.setPos(muzzle);
                    arrow.setDeltaMovement(2, 0, 0);
                    p.arm(new ItemStack(Items.CROSSBOW), 4);
                    helper.assertTrue(MomentumService.apply(p.player, arrow, State.of(p.player), new Vec3(1, 0, 0), 4, true),
                        "The direct arrow must receive its paid impulse");
                }
                MomentumCollision.projectilePath(arrow);
                helper.assertTrue(p.level.isEmptyBlock(hay) && p.level.isEmptyBlock(hay.east()),
                    "Both modes must pass hay and leaves even when hay absorbs the extra crater volume");
                p.closeTo(arrow.getDeltaMovement().x * 20, (140 * .5 - 4) * .8 - 2.8, "remaining physical speed");
                p.closeTo(MomentumService.data(arrow).getDouble("grantx"), (100 * .5 - 4) * .8 - 2.8, "remaining paid speed");
                arrow.discard();
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void overdrawDamageRewardsMidCharge(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 190)) {
            double[] expected = {26.25, 84, 141.75, 168};
            for (boolean strong : new boolean[]{true, false}) {
                for (int i = 0; i < expected.length; i++) {
                    double fraction = (i + 1) / 4.0;
                    Arrow arrow = p.paidArrow(4, fraction, new Vec3(0, 0, 1), strong);
                    double floor = expected[i] * (strong ? 1.0 : .6);
                    p.closeTo(ChargedProjectileService.minimumDirectDamage(arrow), floor, "stored minimum at " + fraction);
                    p.closeTo(arrow.getBaseDamage() * arrow.getDeltaMovement().length(), floor, "native arrow damage at " + fraction);
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void finalQuarterDeepensWithoutWidening(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 115)) {
            Crater atPlateau = p.shootWall(p.origin, .75);
            Crater full = p.shootWall(p.origin.above(16), 1);
            helper.assertTrue(atPlateau.radiusSquared() >= 9, "the tier-five plateau must already open a broad crater");
            helper.assertTrue(full.radiusSquared() == atPlateau.radiusSquared(),
                "the two solid walls must have equal maximum transverse radii: " + atPlateau + " vs " + full);
            helper.assertTrue(full.depth() > atPlateau.depth(),
                "full overdraw must penetrate further along a horizontal incoming arrow: " + atPlateau + " vs " + full);
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void targetHitAtFirstPaidCrater(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 196)) {
            BlockPos early = p.origin, target = early.above(3);
            p.block(early, Blocks.TARGET);
            p.block(target, Blocks.TARGET);
            double extraTicks = Balance.CHARGE_EXTRA_TICKS[4];
            p.shootBlock(early, .5, 3 / extraTicks);
            helper.assertTrue(p.level.isEmptyBlock(early), "The tier-five strong shot at three extra ticks should drill before impact");
            Arrow arrow = p.shootBlock(target, .5, 4 / extraTicks);
            helper.assertTrue(p.level.getBlockState(target).is(Blocks.TARGET)
                    && p.level.getBlockState(target).getValue(BlockStateProperties.POWER) == 15,
                "At four extra ticks vanilla must hit the unpowered bullseye and turn it on before crater resolution");
            p.flush();
            helper.assertTrue(p.level.isEmptyBlock(target), "Powering the same target must not cancel the paid crater");
            helper.assertTrue(arrow.isAlive() && !((ArrowFlightAccess)arrow).conceptpowers$isEmbedded() && arrow.getDeltaMovement().x > 0,
                "Clearing the target should release the original arrow with remaining momentum");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void recheckSurfaceAndPermissionBeforeChargedBreak(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 204)) {
            BlockPos replaced = p.origin, moved = replaced.above(4), protectedTarget = moved.above(4);
            p.block(replaced, Blocks.TARGET);
            p.shootBlock(replaced, .5, 1);
            p.block(replaced, Blocks.GLASS);
            p.flush();
            helper.assertTrue(p.level.getBlockState(replaced).is(Blocks.GLASS),
                "A different full block placed on the same face must survive a stale impact");

            p.block(moved, Blocks.STONE_SLAB);
            Arrow arrow = p.shootBlock(moved, .25, 1);
            helper.assertTrue(((ArrowFlightAccess)arrow).conceptpowers$isEmbedded(), "The arrow must first strike the bottom slab");
            BlockState upper = p.level.getBlockState(moved).setValue(SlabBlock.TYPE, SlabType.TOP);
            p.level.setBlock(moved, upper, Block.UPDATE_CLIENTS);
            p.flush();
            helper.assertTrue(p.level.getBlockState(moved) == upper,
                "The current slab no longer covers the actual point struck");

            p.block(moved, Blocks.STONE_SLAB);
            p.shootBlock(moved, .25, 1);
            p.level.setBlock(moved, p.level.getBlockState(moved).setValue(SlabBlock.TYPE, SlabType.DOUBLE), Block.UPDATE_CLIENTS);
            p.flush();
            helper.assertTrue(p.level.isEmptyBlock(moved),
                "Adding the upper half of the slab leaves the lower part of the struck face intact");

            p.block(protectedTarget, Blocks.TARGET);
            p.shootBlock(protectedTarget, .5, 1);
            List<BlockState> attempts = new ArrayList<>();
            Consumer<BlockEvent.BreakEvent> protect = event -> {
                if (event.getPlayer() == p.player && event.getPos().equals(protectedTarget)) {
                    attempts.add(event.getState());
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, protect);
            try { p.flush(); } finally { NeoForge.EVENT_BUS.unregister(protect); }
            BlockState kept = p.level.getBlockState(protectedTarget);
            helper.assertTrue(kept.is(Blocks.TARGET) && kept.getValue(BlockStateProperties.POWER) == 15
                    && attempts.equals(List.of(kept)),
                "Breaking the newly powered target must still require permission for its current state exactly once");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void replantedBarrelIsNotTheOriginalImpact(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 214)) {
            p.block(p.origin, Blocks.BARREL);
            var before = p.level.getBlockEntity(p.origin);
            Arrow arrow = p.shootBlock(p.origin, .5, 1);
            helper.assertTrue(((ArrowFlightAccess)arrow).conceptpowers$isEmbedded(), "The arrow must strike the original barrel");
            p.block(p.origin, Blocks.AIR);
            p.block(p.origin, Blocks.BARREL);
            var replacement = p.level.getBlockEntity(p.origin);
            helper.assertTrue(before != null && replacement != null && before != replacement, "The second barrel has its own inventory");
            p.flush();
            helper.assertTrue(p.level.getBlockEntity(p.origin) == replacement, "A newly placed identical barrel must survive the old hit");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void replacementDuringSurfaceDamageSurvives(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 206)) {
            p.block(p.origin, Blocks.STONE);
            Pig victim = p.pig(Vec3.atBottomCenterOf(p.origin.above()));
            p.shootBlock(p.origin, .5, 1);
            Consumer<LivingIncomingDamageEvent> replace = event -> {
                if (event.getEntity() == victim) p.block(p.origin, Blocks.GLASS);
            };
            NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent.class, replace);
            try { p.flush(); } finally { NeoForge.EVENT_BUS.unregister(replace); }
            helper.assertTrue(victim.getHealth() < 100 && p.level.getBlockState(p.origin).is(Blocks.GLASS),
                "After surface damage a replacement placed by the damage listener must survive the crater");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void entityHitCraterStartsAtCollidableTerrain(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 220)) {
            BlockPos wall = p.origin.east(2);
            Vec3 contact = Vec3.atCenterOf(p.origin).add(-.6, 0, 0);
            Pig target = p.pig(contact.add(0, -.5, 0));
            for (Block near : List.of(Blocks.SHORT_GRASS, Blocks.WATER, Blocks.BEDROCK, Blocks.WHITE_WOOL)) {
                p.block(p.origin, near);
                p.block(wall, Blocks.STONE);
                Arrow arrow = p.paidArrow(4, 1, new Vec3(1, 0, 0));
                p.contact(arrow, new EntityHitResult(target, contact));
                p.flush();
                if (near == Blocks.SHORT_GRASS || near == Blocks.WATER) {
                    helper.assertTrue(p.level.isEmptyBlock(wall), "A non-colliding " + near + " must let the entity impact reach the stone");
                } else {
                    helper.assertTrue(p.level.getBlockState(p.origin).is(near) && p.level.getBlockState(wall).is(Blocks.STONE),
                        "An intact collidable " + near + " must stop the crater at its first surface");
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void exposedEntityAboveImpactAndCoveredNeighbor(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 160)) {
            p.block(p.origin, Blocks.STONE);
            // A horizontal arrow hits the side of the block supporting this pig. All
            // direct sight lines to its feet initially intersect that contacted block.
            Vec3 point = Vec3.atCenterOf(p.origin).add(-.5, 0, 0);
            Vec3 top = Vec3.atBottomCenterOf(p.origin.above());
            Pig exposed = p.pig(top);
            Pig covered = p.pig(top.add(2, 0, 0));
            for (int y = 0; y <= 4; y++) for (int z = -2; z <= 2; z++)
                p.block(p.origin.offset(1, y, z), Blocks.BARRIER);
            int[] hits = new int[1];
            Consumer<LivingIncomingDamageEvent> count = event -> { if (event.getEntity() == exposed) hits[0]++; };
            NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent.class, count);
            try {
                Arrow arrow = p.paidArrow(4, 1, new Vec3(1, 0, 0));
                BlockHitResult hit = new BlockHitResult(point, Direction.WEST, p.origin, false);
                ProjectileImpactEvent canceled = p.contact(arrow, hit);
                canceled.setCanceled(true); // A later listener vetoes the queued impact.
                p.flush();
                helper.assertTrue(p.level.getBlockState(p.origin).is(Blocks.STONE) && hits[0] == 0,
                    "a canceled impact must neither open the crater nor hurt an exposed entity");
                p.contact(arrow, hit); p.flush();
                helper.assertTrue(p.level.isEmptyBlock(p.origin) && exposed.getHealth() < 100,
                    "a paid block impact must damage the visible mob above its surface");
                p.closeTo(covered.getHealth(), 100, "an intact barrier must shield the neighboring mob");
                p.contact(arrow, hit); p.flush();
                helper.assertTrue(hits[0] == 1, "a repeated impact notification must not even attempt a second surface hit");
            } finally { NeoForge.EVENT_BUS.unregister(count); }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void bodyBreakSpreadsByCellsAndHitsEachMobOnce(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 180)) {
            BlockPos center = p.origin;
            p.block(center, Blocks.STONE); p.block(center.east(), Blocks.STONE);
            p.block(center.south(), Blocks.DIRT); p.block(center.south(2), Blocks.DIRT);
            p.block(center.north(), Blocks.STONE); p.block(center.below(), Blocks.DIRT);
            Vec3 feet = Vec3.atBottomCenterOf(center).add(0, .01, 0);
            Pig mover = p.pig(feet.add(-2, 0, 0));
            Pig near = p.pig(feet.add(.5, 1, 0)); // Overlaps the two adjacent broken cells in X, one cell above both.
            Pig far = p.pig(feet.add(.5, 2, 0));
            Pig resistant = p.pig(feet.add(0, 1, 0));
            resistant.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 3));
            Pig shielded = p.pig(feet.add(1, 1, 0));
            shielded.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(2.5);
            shielded.setAbsorptionAmount(2.5f);
            CompoundTag grant = new CompoundTag();
            grant.putUUID("caster", p.player.getUUID()); grant.putLong("until", State.now(p.player) + 60);
            grant.putInt("strength", 4); grant.putDouble("grantx", 130);
            mover.getPersistentData().put("conceptpowers_momentum", grant);
            mover.setDeltaMovement(6.5, 0, 0);
            int[] hits = new int[2];
            Consumer<LivingIncomingDamageEvent> count = event -> {
                if (event.getEntity() == near) hits[0]++;
                if (event.getEntity() == resistant) {
                    hits[1]++;
                    p.closeTo(event.getAmount(), 3, "the resistant mob must receive the same incoming wave");
                }
            };
            Consumer<BlockEvent.BreakEvent> protect = event -> {
                if (event.getPlayer() == p.player && event.getPos().equals(center.below())) event.setCanceled(true);
            };
            NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent.class, count);
            NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, protect);
            try {
                NeoForge.EVENT_BUS.post(new EntityTickEvent.Pre(mover));
                NeoForge.EVENT_BUS.post(new EntityTickEvent.Post(mover));
            } finally { NeoForge.EVENT_BUS.unregister(protect); NeoForge.EVENT_BUS.unregister(count); }
            helper.assertTrue(p.level.isEmptyBlock(center) && p.level.isEmptyBlock(center.east()), "both direct wall contacts must break");
            helper.assertTrue(p.level.isEmptyBlock(center.south()), "26 blocks/s in the adjacent cell must break dirt");
            helper.assertTrue(p.level.getBlockState(center.north()).is(Blocks.STONE) && p.level.getBlockState(center.south(2)).is(Blocks.DIRT),
                "the adjacent stone and second layer of dirt must resist the attenuated speed");
            helper.assertTrue(p.level.getBlockState(center.below()).is(Blocks.DIRT), "protected neighboring blocks must survive");
            p.closeTo(near.getHealth(), 97, "one adjacent mob receives fifteen percent of twenty damage");
            p.closeTo(far.getHealth(), 100, "the second cell's 0.45 HP must not be rounded to one");
            helper.assertTrue(hits[0] == 1, "overlapping two impacts must produce a single damage attempt");
            helper.assertTrue(hits[1] == 1, "the resistant mob must actually be reached once");
            p.closeTo(resistant.getHealth(), 100, "resistance IV reduces the three-damage wave below one red HP");
            p.closeTo(shielded.getAbsorptionAmount(), 0, "native absorption must spend its 2.5 HP");
            p.closeTo(shielded.getHealth(), 100, "the half point remaining after absorption must not damage red health");
            far.hurt(far.damageSources().generic(), .5f);
            p.closeTo(far.getHealth(), 99.5, "the cutoff must still permit ordinary half-point damage from other sources");
        }
        helper.succeed();
    }

    private record Crater(int radiusSquared, int depth) {}

    private static final class Probe implements AutoCloseable {
        final GameTestHelper helper;
        final ServerLevel level;
        final BlockPos origin;
        final ServerPlayer player;
        final List<Entity> entities = new ArrayList<>();
        final Map<BlockPos, BlockState> original = new HashMap<>();
        final Map<UUID, ServerPlayer> players;

        @SuppressWarnings("unchecked")
        Probe(GameTestHelper helper, int height) {
            this.helper = helper;
            level = helper.getLevel();
            origin = helper.absolutePos(new BlockPos(3, height, 3));
            player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "impact-test"));
            player.setPos(Vec3.atCenterOf(origin).add(0, 0, -4));
            State.of(player).tag().putInt("power", Power.MOMENTUM.ordinal());
            // Real break permissions and queued impacts resolve their caster through the server UUID lookup.
            try {
                Field field = PlayerList.class.getDeclaredField("playersByUUID");
                field.setAccessible(true);
                players = (Map<UUID, ServerPlayer>)field.get(level.getServer().getPlayerList());
                players.put(player.getUUID(), player);
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        }

        void arm(ItemStack weapon, int strength) {
            ShotVolley.invalidate(player);
            player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
            CompoundTag state = State.of(player).tag();
            state.putInt("power", Power.MOMENTUM.ordinal()); state.putLong("xp", Balance.XP[4]);
            state.putInt("strength", strength); state.putInt("mode", 1); state.putDouble("energy", 1000);
            state.remove("lastImpulse"); state.putBoolean("pendingImpulse", true);
            state.putLong("pendingImpulseUntil", State.now(player) + 200);
        }

        Arrow paidArrow(int strength, double fraction, Vec3 direction) {
            return paidArrow(strength, fraction, direction, true);
        }

        Arrow paidArrow(int strength, double fraction, Vec3 direction, boolean strong) {
            ItemStack weapon = new ItemStack(Items.BOW);
            arm(weapon, strength);
            State.of(player).tag().putInt("mode", strong ? 1 : 0);
            // The overdraw tests cover native draw/release timing. Start here with its captured paid-shot fraction.
            ShotVolley.beginExternal(player, weapon, new Event() {});
            ShotVolley.setCharge(player, new ChargedProjectileService.Charge(weapon, strength, strong, fraction));
            Arrow arrow = new Arrow(EntityType.ARROW, level);
            arrow.setOwner(player); arrow.setNoGravity(true); arrow.setPos(player.getEyePosition()); arrow.setDeltaMovement(direction);
            entities.add(arrow);
            try (var scope = ShotVolley.enterSource(weapon, player)) {
                helper.assertTrue(level.addFreshEntity(arrow), "the arrow must enter the world");
            }
            helper.assertTrue(arrow.getPersistentData().contains("conceptpowers_charged_projectile"), "the launched arrow must have paid for overdraw");
            return arrow;
        }

        Arrow shootBlock(BlockPos pos, double hitHeight, double fraction) {
            Arrow arrow = paidArrow(4, fraction, new Vec3(1, 0, 0));
            arrow.setPos(pos.getX() - 1, pos.getY() + hitHeight, pos.getZ() + .5);
            level.tickNonPassenger(arrow);
            return arrow;
        }

        ProjectileImpactEvent contact(Arrow arrow, HitResult hit) {
            arrow.setPos(hit.getLocation().subtract(arrow.getDeltaMovement().normalize().scale(.01)));
            return NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(arrow, hit));
        }
        void flush() { new ChargedProjectileService().flush(new ServerTickEvent.Post(() -> true, level.getServer())); }

        Crater shootWall(BlockPos face, double fraction) {
            for (int x = -5; x <= 5; x++) for (int y = -5; y <= 5; y++) for (int z = 0; z < 13; z++)
                block(face.offset(x, y, z), Blocks.STONE);
            Arrow arrow = paidArrow(4, fraction, new Vec3(0, 0, 1));
            Vec3 hit = Vec3.atCenterOf(face).add(0, 0, -.5);
            contact(arrow, new BlockHitResult(hit, Direction.NORTH, face, false)); flush();
            int radiusSquared = 0, depth = 0;
            for (int x = -5; x <= 5; x++) for (int y = -5; y <= 5; y++) for (int z = 0; z < 13; z++) {
                if (level.isEmptyBlock(face.offset(x, y, z))) {
                    radiusSquared = Math.max(radiusSquared, x*x + y*y);
                    depth = Math.max(depth, z + 1);
                }
            }
            return new Crater(radiusSquared, depth);
        }

        Pig pig(Vec3 feet) {
            Pig target = new Pig(EntityType.PIG, level);
            target.setNoAi(true); target.setNoGravity(true); target.setPos(feet);
            target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100); target.setHealth(100);
            entities.add(target);
            helper.assertTrue(level.addFreshEntity(target), "the test mob must enter the world");
            return target;
        }
        void block(BlockPos pos, Block block) {
            original.putIfAbsent(pos, level.getBlockState(pos));
            level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        void closeTo(double actual, double expected, String message) {
            helper.assertTrue(Math.abs(actual - expected) < .0001, message + ", got " + actual + ", expected " + expected);
        }
        @Override public void close() {
            entities.forEach(Entity::discard);
            if (!original.isEmpty()) {
                var fixture = AABB.ofSize(Vec3.atCenterOf(origin).add(0, 8, 5), 18, 36, 24);
                level.getEntitiesOfClass(ItemEntity.class, fixture).forEach(Entity::discard);
                original.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
            }
            ShotVolley.invalidate(player); players.remove(player.getUUID(), player); player.discard();
        }
    }
}
