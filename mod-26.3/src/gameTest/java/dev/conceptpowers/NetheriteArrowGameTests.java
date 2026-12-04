package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class NetheriteArrowGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "arrow_shield_and_dodge"), NetheriteArrowGameTests::shieldAndTeleportRejectAttachment);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "arrow_failed_pickup"), NetheriteArrowGameTests::spentArrowDropsOnceOnSlowRejectedHit);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "drill_dirt"), NetheriteArrowGameTests::drillDirt);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "netherite_multishot"), NetheriteArrowGameTests::multishotNetheriteDetonation);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "stop_drilling"), NetheriteArrowGameTests::stopDrilling);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "release_drill"), NetheriteArrowGameTests::releaseDrill);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "flight_cadence"), NetheriteArrowGameTests::heldFlightRepeatsUntilReleased);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "attached_cadence"), NetheriteArrowGameTests::attachedArrowUsesAirburstCadence);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "single_wall_charge"), NetheriteArrowGameTests::imminentWallTakesPriorityOverAirburst);
        });
    }

    private static NetheriteArrowEntity incomingArrow(GameTestHelper test, Vec3 position, double speed) {
        var arrow = new NetheriteArrowEntity(test.getLevel(), position.x, position.y, position.z,
            new ItemStack(ModItems.NETHERITE_ARROW.get()));
        arrow.setDeltaMovement(0, 0, -speed);
        return arrow;
    }

    public static void shieldAndTeleportRejectAttachment(GameTestHelper test) {
        var guard = test.spawn(EntityTypes.IRON_GOLEM, 4, 2, 4);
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

            var crossbow = new ItemStack(Items.CROSSBOW);
            crossbow.enchant(test.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.PIERCING), 1);
            var piercing = new NetheriteArrowEntity(test.getLevel(), guard,
                new ItemStack(ModItems.NETHERITE_ARROW.get()), crossbow);
            piercing.setPos(contact.add(0, 0, 2));
            piercing.setDeltaMovement(0, 0, -2);
            test.assertTrue(piercing.getPierceLevel() == 1, "The shot must retain native Piercing until impact");
            piercing.onHitEntity(new EntityHitResult(guard, contact));
            test.assertTrue(guard.getHealth() < health && piercing.isNoPhysics() && !piercing.isRemoved(),
                "A piercing arrow that defeats the shield must attach on its first accepted hit");

            var enderman = test.spawn(EntityTypes.ENDERMAN, 8, 2, 4);
            Vec3 original = enderman.getBoundingBox().getCenter();
            var dodged = incomingArrow(test, original.add(0, 0, 1), 2);
            health = enderman.getHealth();
            dodged.onHitEntity(new EntityHitResult(enderman, original));
            test.assertTrue(enderman.getHealth() == health && !dodged.isNoPhysics()
                && dodged.getDeltaMovement().lengthSqr() > 0, "A dodged arrow must keep its native movement");
            test.succeed();
        });
    }

    public static void spentArrowDropsOnceOnSlowRejectedHit(GameTestHelper test) {
        var guard = test.spawn(EntityTypes.IRON_GOLEM, 4, 2, 4);
        guard.setPermanentlyInvulnerable(true);
        var contact = guard.getBoundingBox().getCenter();
        var arrow = incomingArrow(test, contact.add(0, 0, 1), 0.00001);
        arrow.pickup = net.minecraft.world.entity.projectile.arrow.AbstractArrow.Pickup.ALLOWED;
        NetheriteArrowItem.consumeBlast(arrow);
        arrow.onHitEntity(new EntityHitResult(guard, contact));
        var drops = test.getLevel().getEntitiesOfClass(ItemEntity.class, guard.getBoundingBox().inflate(2),
            item -> item.getItem().is(ModItems.NETHERITE_ARROW.get()));
        test.assertTrue(arrow.isRemoved() && drops.size() == 1 && drops.get(0).getItem().getCount() == 1
            && NetheriteArrowItem.remaining(drops.get(0).getItem()) == 9,
            "A slow rejected hit must preserve the nine remaining charges on exactly one pickup");
        test.succeed();
    }

    private record Shot(FakePlayer player, NetheriteArrowEntity arrow, Vec3 origin) {}

    private static Shot shoot(GameTestHelper test) {
        var level = test.getLevel();
        var origin = Vec3.atCenterOf(test.absolutePos(new BlockPos(1, 3, 2)));
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "DrillingTest"));
        player.setPos(origin.subtract(1, 0, 0));
        RootServices.action(player, Net.CHOOSE, Power.EXPLOSION.ordinal());
        State state = State.of(player);
        state.tag().putLong("xp", Balance.XP[2]);
        RootServices.action(player, Net.ROUTE, 2);
        RootServices.action(player, Net.SECONDARY, 0);
        var arrow = (NetheriteArrowEntity) ModItems.NETHERITE_ARROW.get().createArrow(
            level, new ItemStack(ModItems.NETHERITE_ARROW.get()), player, null);
        arrow.setPos(origin);
        arrow.setNoGravity(true);
        arrow.shoot(1, 0, 0, 2.4F, 0);
        test.assertTrue(level.addFreshEntity(arrow), "Arrow must enter the world");
        state.tag().store("lastProjectile", UUIDUtil.CODEC, arrow.getUUID());
        RootServices.action(player, Net.CAST_ON, 0);
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(NetheriteArrowItem.remaining(arrow) == 9, "Press and duplicate input must spend exactly one charge");
        return new Shot(player, arrow, origin);
    }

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

    public static void attachedArrowUsesAirburstCadence(GameTestHelper test) {
        var shot = shoot(test);
        var target = test.spawn(EntityTypes.IRON_GOLEM, 10, 3, 2);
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

    private static void stopDrilling(GameTestHelper test) {
        var shot = shoot(test);
        var wall = BlockPos.containing(shot.origin).east(10);
        var level = test.getLevel();
        level.setBlockAndUpdate(wall, Blocks.BEDROCK.defaultBlockState());
        int[] stuckCharges = {-1};
        test.onEachTick(() -> ExplosionService.tick(shot.player));
        test.runAfterDelay(11, () -> stuckCharges[0] = NetheriteArrowItem.remaining(shot.arrow));
        test.runAfterDelay(18, () -> {
            try {
                test.assertTrue(stuckCharges[0] >= 8 && NetheriteArrowItem.remaining(shot.arrow) == stuckCharges[0],
                    "An unbroken obstacle must stop automatic blasts");
                test.assertTrue(shot.arrow.getX() <= wall.getX() + .1 && shot.arrow.getDeltaMovement().length() < .1 && level.getBlockState(wall).is(Blocks.BEDROCK),
                    "The arrow must stay lodged on the entry side of bedrock");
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

    private static void releaseDrill(GameTestHelper test) {
        var shot = shoot(test);
        var wall = BlockPos.containing(shot.origin).east(7);
        var level = test.getLevel();
        level.setBlockAndUpdate(wall, Blocks.DIRT.defaultBlockState());
        RootServices.action(shot.player, Net.CAST_OFF, 0);
        test.onEachTick(() -> ExplosionService.tick(shot.player));
        test.runAfterDelay(12, () -> {
            try {
                test.assertTrue(level.getBlockState(wall).is(Blocks.DIRT) && shot.arrow.getDeltaMovement().lengthSqr() < .01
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

    private static List<NetheriteArrowEntity> fireCrossbow(GameTestHelper test, FakePlayer owner, boolean multishot) {
        var level = test.getLevel();
        var hand = InteractionHand.MAIN_HAND;
        var bow = new ItemStack(Items.CROSSBOW);
        if (multishot) bow.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT), 1);
        owner.setItemInHand(hand, bow);
        owner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ModItems.NETHERITE_ARROW.get()));
        var area = owner.getBoundingBox().inflate(4);
        var before = level.getEntitiesOfClass(NetheriteArrowEntity.class, area, a -> a.getOwner() == owner);
        owner.gameMode.useItem(owner, level, bow, hand);
        owner.useItemRemaining = bow.getUseDuration(owner) - CrossbowItem.getChargeDuration(bow, owner);
        bow.onUseTick(level, owner, owner.useItemRemaining);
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
