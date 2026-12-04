package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class ProjectilePortGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(id("delayed_blast"), ProjectilePortGameTests::delayedBlast);
            registry.register(id("projectile_volley"), ProjectilePortGameTests::projectileVolley);
            registry.register(id("block_use_firework"), ProjectilePortGameTests::blockUseFirework);
            registry.register(id("netherite_airburst_routes"), ProjectilePortGameTests::netheriteAirburstRoutes);
            registry.register(id("airburst_volley"), ProjectilePortGameTests::airburstVolley);
            registry.register(id("airburst_contact"), ProjectilePortGameTests::airburstContact);
            registry.register(id("airburst_native_flight"), ProjectilePortGameTests::airburstNativeFlight);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "survival_trident"), ProjectilePortGameTests::survivalTrident);
            registry.register(id("overdraw_damage"), ProjectilePortGameTests::overdrawDamage);
            registry.register(id("charged_crater"), ProjectilePortGameTests::chargedCrater);
        });
    }

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(ConceptPowers.MODID, name);
    }

    private static FakePlayer caster(GameTestHelper test, Power power) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "ProjectileTest"));
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(1, 3, 1))));
        RootServices.action(player, Net.CHOOSE, power.ordinal());
        return player;
    }

    private static void survivalTrident(GameTestHelper test) {
        for (InteractionHand hand : InteractionHand.values()) {
            var player = caster(test, Power.MOMENTUM);
            var state = State.of(player);
            var trident = new ItemStack(Items.TRIDENT);
            RootServices.action(player, Net.MODE, 1);
            player.setItemInHand(hand, trident);
            RootServices.action(player, Net.PREPARE, 0);
            test.assertTrue(!player.hasInfiniteMaterials(), "The last survival trident must be consumed by the native throw");
            trident.use(test.getLevel(), player, hand);
            player.useItemRemaining = trident.getUseDuration(player) - 6;
            player.releaseUsingItem();
            test.assertTrue(player.getItemInHand(hand) == trident && state.tag().getBooleanOr("pendingImpulse", false),
                "An undercharged release must keep both trident and preparation");
            trident.use(test.getLevel(), player, hand);
            player.useItemRemaining = trident.getUseDuration(player) - 10;
            player.releaseUsingItem();
            var thrown = test.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.arrow.ThrownTrident.class,
                player.getBoundingBox().inflate(5), arrow -> arrow.getOwner() == player);
            test.assertTrue(player.getItemInHand(hand).isEmpty() && thrown.size() == 1,
                "Native survival release must leave an empty hand and create one recoverable trident");
            var arrow = thrown.getFirst();
            var momentum = arrow.getPersistentData().getCompoundOrEmpty("conceptpowers_momentum");
            test.assertTrue(!state.tag().getBooleanOr("pendingImpulse", false) && state.energy() == 100 - Balance.STRONG_COST[0]
                && momentum.getDoubleOr("reference", 0d) > 40 && arrow.getDeltaMovement().length() * 20 > momentum.getDoubleOr("reference", 0d),
                "Releasing the last main/offhand trident must apply momentum, consume preparation and charge exactly once");
            arrow.discard();
            ShotVolley.invalidate(player);
        }
        test.succeed();
    }

    private static List<CompoundTag> bombsOn(GameTestHelper test, UUID target) {
        return BombData.get(test.getLevel()).bombs.stream().flatMap(tag -> tag.asCompound().stream())
            .filter(bomb -> bomb.read("target", UUIDUtil.CODEC).filter(target::equals).isPresent()).toList();
    }

    private static void delayedBlast(GameTestHelper test) {
        var player = caster(test, Power.EXPLOSION);
        var cow = test.spawn(EntityTypes.COW, 1, 3, 1);
        cow.setNoAi(true);
        cow.setNoGravity(true);
        float health = cow.getHealth();
        RootServices.action(player, Net.MODE, 1);
        RootServices.action(player, Net.PREPARE, 0);
        NeoForge.EVENT_BUS.post(new AttackEntityEvent(player, cow));
        var armed = bombsOn(test, cow.getUUID());
        test.assertTrue(armed.size() == 1 && armed.getFirst().getLongOr("due", -1L) == State.now(player) + 60,
            "Contact must attach a three-second fuse to the target UUID");
        test.runAfterDelay(57, () -> test.assertTrue(cow.getHealth() == health && bombsOn(test, cow.getUUID()).size() == 1,
            "The attached bomb must leave its host unharmed before its fuse expires"));
        test.runAfterDelay(62, () -> {
            test.assertTrue(bombsOn(test, cow.getUUID()).isEmpty() && cow.getHealth() < health,
                "The expired bomb must damage its host and be removed");
            cow.discard();
            test.succeed();
        });
    }

    private static void blockUseFirework(GameTestHelper test) {
        var level = test.getLevel();
        var player = caster(test, Power.EXPLOSION);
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
            test.assertTrue(firework.getPersistentData().getBooleanOr("blastPayload", false)
                && firework.getPersistentData().getIntOr("blastMode", -1) == 1
                && !ExplosionService.hasContactPreparation(State.of(player), State.now(player)),
                "The real block-use call must attach the selected fuse and spend the preparation");
            test.succeed();
        } finally {
            launched.forEach(FireworkRocketEntity::discard);
            level.setBlockAndUpdate(block, previous);
            ShotVolley.invalidate(player);
        }
    }

    private static void projectileVolley(GameTestHelper test) {
        var player = caster(test, Power.EXPLOSION);
        var weapon = new ItemStack(Items.SNOWBALL, 8);
        player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
        RootServices.action(player, Net.MODE, 1);
        RootServices.action(player, Net.PREPARE, 0);
        ShotVolley.beginExternal(player, weapon, new Event() {});
        List<Snowball> volley = new ArrayList<>();
        try {
            ShotVolley listener = new ShotVolley();
            var parent = new Snowball(EntityTypes.SNOWBALL, test.getLevel());
            listener.beforeTick(new EntityTickEvent.Pre(parent));
            try {
                listener.playerTick(new PlayerTickEvent.Pre(test.makeMockPlayer(GameType.SURVIVAL)));
                try (var source = ShotVolley.enterSource(weapon, player)) {
                    var child = new Snowball(EntityTypes.SNOWBALL, test.getLevel());
                    child.setOwner(player);
                    child.setPos(player.getEyePosition());
                    try {
                        test.assertTrue(test.getLevel().addFreshEntity(child), "A secondary projectile must enter the world");
                        test.assertTrue(!child.getPersistentData().getBooleanOr("blastPayload", false)
                            && State.of(player).tag().getLongOr("blastPendingUntil", 0L) > State.now(player),
                            "A non-server player tick cannot make a secondary projectile consume the volley");
                    } finally { child.discard(); }
                }
            } finally { listener.afterTick(new EntityTickEvent.Post(parent)); }
            try (var source = ShotVolley.enterSource(weapon, player)) {
                for (int i = 0; i < 8; i++) {
                    var ball = new Snowball(EntityTypes.SNOWBALL, test.getLevel());
                    // The last members are created at a spell target rather than its caster.
                    ball.setPos(player.getEyePosition().add(0, i >= 6 ? 12 : 0, 1));
                    volley.add(ball);
                    if (i != 7) ball.setOwner(player);
                    test.assertTrue(test.getLevel().addFreshEntity(ball), "All eight projectiles must enter the world");
                    if (i == 7) ball.setOwner(player);
                }
            }
            for (var ball : volley) {
                var tag = ball.getPersistentData();
                test.assertTrue(tag.getBooleanOr("blastPayload", false) && tag.getIntOr("blastMode", -1) == 1,
                    "Every original volley member must inherit the chosen fuse, including late owner assignment");
            }
            test.assertTrue(State.of(player).tag().getLongOr("blastPendingUntil", 0L) <= State.now(player),
                "The confirmed volley must consume its preparation");
            test.succeed();
        } finally {
            volley.forEach(Snowball::discard);
            ShotVolley.invalidate(player);
        }
    }

    private static List<Snowball> instantVolley(GameTestHelper test, FakePlayer player, int count) {
        var stack = new ItemStack(Items.SNOWBALL, count);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        RootServices.action(player, Net.PREPARE, 0);
        ShotVolley.beginExternal(player, stack, new Event() {});
        List<Snowball> balls = new ArrayList<>();
        try (var source = ShotVolley.enterSource(stack, player)) {
            for (int i = 0; i < count; i++) {
                var ball = new Snowball(EntityTypes.SNOWBALL, test.getLevel());
                ball.setPos(player.getEyePosition().add(0, 4, 0));
                ball.setNoGravity(true);
                ball.setOwner(player);
                test.assertTrue(test.getLevel().addFreshEntity(ball), "The snowball must be in the server world");
                balls.add(ball);
            }
        }
        return balls;
    }

    private static void airburstVolley(GameTestHelper test) {
        var player = caster(test, Power.EXPLOSION);
        var state = State.of(player);
        var old = instantVolley(test, player, 1).getFirst();
        var balls = instantVolley(test, player, 4);
        var deflected = balls.get(3);
        deflected.setOwner(caster(test, Power.EXPLOSION));
        var victim = test.spawn(EntityTypes.COW, 1, 3, 1);
        victim.setPos(balls.getFirst().position());
        float before = victim.getHealth();
        double cost = Balance.BLAST_COST[0][0];
        try {
            state.tag().putDouble("energy", 2 * cost);
            RootServices.action(player, Net.CAST_ON, 0);
            test.assertTrue(balls.get(0).isRemoved() && balls.get(1).isRemoved() && state.energy() == 0
                && victim.getHealth() < before, "Default contact-route R must airburst two paid members at their actual position");
            test.assertTrue(!old.isRemoved() && !deflected.isRemoved() && !balls.get(2).isRemoved()
                && balls.get(2).getPersistentData().getBooleanOr("blastPayload", false),
                "Previous volleys, deflected members and unaffordable carriers must keep flying");
            state.tag().putDouble("energy", 2 * cost);
            ExplosionService.tick(player);
            test.assertTrue(!balls.get(2).isRemoved(), "A held key must not automatically consume another regular projectile");
            RootServices.action(player, Net.CAST_OFF, 0);
            RootServices.action(player, Net.CAST_ON, 0);
            test.assertTrue(balls.get(2).isRemoved() && !deflected.isRemoved() && !old.isRemoved() && state.energy() == cost,
                "Repressing R must find the remaining member even when the last-born member was deflected");
            test.succeed();
        } finally {
            old.discard();
            balls.forEach(Snowball::discard);
            victim.discard();
            ShotVolley.invalidate(player);
        }
    }

    private static void netheriteAirburstRoutes(GameTestHelper test) {
        var player = caster(test, Power.EXPLOSION);
        var state = State.of(player);
        var bow = new ItemStack(Items.BOW);
        player.setItemInHand(InteractionHand.MAIN_HAND, bow);
        try {
            for (int route = 1; route <= 2; route++) {
                RootServices.action(player, Net.ROUTE, route);
                RootServices.action(player, Net.PREPARE, 0);
                ShotVolley.beginExternal(player, bow, new Event() {});
                var arrow = ModItems.NETHERITE_ARROW.get().createArrow(test.getLevel(),
                    new ItemStack(ModItems.NETHERITE_ARROW.get()), player, bow);
                arrow.setPos(player.getEyePosition().add(0, 4, 0));
                try {
                    try (var source = ShotVolley.enterSource(bow, player)) {
                        test.assertTrue(test.getLevel().addFreshEntity(arrow), "The netherite arrow must enter the world");
                    }
                    test.assertTrue(arrow.getPersistentData().getBooleanOr("blastPayload", false),
                        "Both routes must start with a deliberately imbued netherite arrow");
                    double energy = state.energy();
                    RootServices.action(player, Net.CAST_ON, 0);
                    test.assertTrue(state.energy() == energy - Balance.BLAST_COST[0][0]
                        && !arrow.isRemoved() && NetheriteArrowItem.remaining(arrow) == 9
                        && !arrow.getPersistentData().getBooleanOr("blastPayload", false),
                        "Both routes must spend one charge and clear the instant payload without removing the arrow");
                    RootServices.action(player, Net.CAST_OFF, 0);
                } finally {
                    arrow.discard();
                }
            }
            test.succeed();
        } finally {
            ShotVolley.invalidate(player);
        }
    }

    private static void airburstContact(GameTestHelper test) {
        var player = caster(test, Power.EXPLOSION);
        var state = State.of(player);
        var balls = instantVolley(test, player, 2);
        var cow = test.spawn(EntityTypes.COW, 1, 3, 1);
        cow.setNoAi(true);
        cow.setNoGravity(true);
        var block = test.absolutePos(new BlockPos(1, 15, 1));
        test.getLevel().setBlockAndUpdate(block, Blocks.DIRT.defaultBlockState());
        var surface = new BlockHitResult(Vec3.atCenterOf(block), Direction.WEST, block, false);
        double energy = state.energy();
        float health = cow.getHealth();
        state.tag().putBoolean("terrain", true);
        NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(balls.getFirst(), new EntityHitResult(cow)));
        NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(balls.getLast(), surface));
        // A simultaneous R press must yield even when the struck mob is still a valid direct target.
        RootServices.action(player, Net.ROUTE, 1);
        player.setYRot(0);
        player.setXRot(0);
        cow.setPos(player.getEyePosition().add(0, -.6, 2));
        test.assertTrue(Targeting.entity(player) == cow, "The struck mob must also be under the direct-contact crosshair");
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(state.energy() == energy, "Claimed contacts must be unavailable for midair detonation");
        balls.forEach(Snowball::discard); // Vanilla snowballs also disappear before the deferred contact runs.
        test.runAfterDelay(2, () -> {
            try {
                test.assertTrue(cow.getHealth() < health && test.getLevel().isEmptyBlock(block),
                    "The two contact transfers must detonate on the struck entity and block");
                test.assertTrue(state.energy() == energy - 2 * Balance.BLAST_COST[0][0],
                    "Each struck target must cost exactly one activation");
                test.succeed();
            } finally {
                test.getLevel().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
                cow.discard();
                ShotVolley.invalidate(player);
            }
        });
    }

    private static void airburstNativeFlight(GameTestHelper test) {
        var player = caster(test, Power.EXPLOSION);
        var state = State.of(player);
        var balls = instantVolley(test, player, 2);
        var wall = test.absolutePos(new BlockPos(1, 15, 1));
        var cow = test.spawn(EntityTypes.COW, 1, 8, 1);
        cow.setNoAi(true);
        cow.setNoGravity(true);
        test.getLevel().setBlockAndUpdate(wall, Blocks.DIRT.defaultBlockState());
        balls.getFirst().setPos(cow.getBoundingBox().getCenter().add(-2, 0, 0));
        balls.getLast().setPos(Vec3.atCenterOf(wall).add(-2, 0, 0));
        for (var ball : balls) ball.setDeltaMovement(new Vec3(1, 0, 0));
        state.tag().putBoolean("terrain", true);
        float health = cow.getHealth();
        double energy = state.energy();
        test.runAfterDelay(6, () -> {
            try {
                test.assertTrue(balls.stream().allMatch(Snowball::isRemoved) && cow.getHealth() < health
                    && test.getLevel().isEmptyBlock(wall) && state.energy() == energy - 2 * Balance.BLAST_COST[0][0],
                    "Two flying vanilla snowballs must transfer once on a real mob and block collision without R");
                test.succeed();
            } finally {
                balls.forEach(Snowball::discard);
                cow.discard();
                test.getLevel().setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
                ShotVolley.invalidate(player);
            }
        });
    }

    private static void overdrawDamage(GameTestHelper test) {
        double[] expected = {26.25, 84, 141.75, 168};
        for (int i = 0; i < expected.length; i++) {
            var player = caster(test, Power.MOMENTUM);
            var state = State.of(player).tag();
            state.putLong("xp", Balance.XP[4]);
            state.putInt("strength", 4);
            state.putDouble("energy", 1000);
            var bow = new ItemStack(Items.BOW);
            player.setItemInHand(InteractionHand.MAIN_HAND, bow);
            RootServices.action(player, Net.MODE, 1);
            RootServices.action(player, Net.PREPARE, 0);
            ShotVolley.beginExternal(player, bow, new Event() {});
            ShotVolley.setCharge(player, new ChargedProjectileService.Charge(bow, 4, true, (i + 1) / 4.0));
            var arrow = ModItems.NETHERITE_ARROW.get().createArrow(test.getLevel(), new ItemStack(ModItems.NETHERITE_ARROW.get()), player, bow);
            try {
                try (var source = ShotVolley.enterSource(bow, player)) {
                    arrow.setPos(player.getEyePosition());
                    arrow.setDeltaMovement(0, 0, 1);
                    test.assertTrue(test.getLevel().addFreshEntity(arrow), "The charged arrow must enter the level");
                }
                double actual = ChargedProjectileService.minimumDirectDamage(arrow);
                test.assertTrue(Math.abs(actual - expected[i]) < 1e-6, "Unexpected charged damage " + actual + " at stage " + (i + 1));
            } finally {
                arrow.discard();
                ShotVolley.invalidate(player);
            }
        }
        test.succeed();
    }

    private static void chargedCrater(GameTestHelper test) {
        var player = caster(test, Power.MOMENTUM);
        var level = test.getLevel();
        var surface = test.absolutePos(new BlockPos(1, 3, 1));
        var origin = Vec3.atCenterOf(surface).subtract(.49, 0, 0);
        var hit = new BlockHitResult(origin, Direction.WEST, surface, false);
        var carrier = ModItems.NETHERITE_ARROW.get().createArrow(level,
            new ItemStack(ModItems.NETHERITE_ARROW.get()), player, null);
        var early = ChargedImpactCrater.forCharge(4, true, .75);
        var full = ChargedImpactCrater.forCharge(4, true, 1);
        test.assertTrue(early.radius() == full.radius() && full.boreDepth() > early.boreDepth(),
            "The final quarter charge must deepen penetration at constant width");
        for (int i = 0; i < 5; i++)
            level.setBlockAndUpdate(surface.east(i), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(surface.east(5), Blocks.BEDROCK.defaultBlockState());
        try {
            early.carve(level, player, carrier, origin, Direction.EAST.getUnitVec3(), hit, 240);
            test.assertTrue(level.isEmptyBlock(surface) && level.getBlockState(surface.east(4)).is(Blocks.STONE),
                "Three-quarter charge must break the entrance but stop short of the back wall");
            for (int i = 0; i < 5; i++)
                level.setBlockAndUpdate(surface.east(i), Blocks.STONE.defaultBlockState());
            full.carve(level, player, carrier, origin, Direction.EAST.getUnitVec3(), hit, 240);
            test.assertTrue(level.isEmptyBlock(surface.east(4)) && level.getBlockState(surface.east(5)).is(Blocks.BEDROCK),
                "Full charge must penetrate the back wall while respecting bedrock");
            test.succeed();
        } finally {
            for (int i = 0; i <= 5; i++)
                level.setBlockAndUpdate(surface.east(i), Blocks.AIR.defaultBlockState());
        }
    }
}
