package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MemoryBottleReturnGameTests {
    @GameTest(template = "volley_empty")
    public static void rejectedDropReturnsExactlyOnce(GameTestHelper test) {
        try (var shot = new RefundShot(test)) {
            float saved = shot.bound.getHealth();
            shot.bound.setHealth(saved - 1);
            // A listener inside the rejected spawn tries to resolve the same projectile again.
            shot.onFirstDrop = () -> shot.hit(shot.bound);
            var level = test.getLevel();
            BlockPos floor = test.absolutePos(new BlockPos(1, 7, 1));
            var original = level.getBlockState(floor);
            try {
                level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                shot.ball.setPos(Vec3.atCenterOf(floor.above()));
                shot.ball.setDeltaMovement(0, -1.5, 0);
                shot.ball.tick(); // Let the native collision, including cancellation, run to completion.
            } finally {
                level.setBlockAndUpdate(floor, original);
            }
            shot.hit(shot.bound);
            test.assertTrue(shot.dropAttempts == 1 && shot.ball.isRemoved() && shot.returned(shot.player) == 1,
                "A vetoed drop with inventory space returns one original item, even with reentrant impacts");
            test.assertTrue(shot.bound.getHealth() == saved - 1 && State.of(shot.player).energy() == 100,
                "A repeated contact must not restore the bound target or charge its thrower");
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void fullCreativeInventoryKeepsBottlesUntilSpace(GameTestHelper test) {
        try (var shot = new RefundShot(test)) {
            // Inventory.add can report success and discard overflow for creative players.
            shot.player.setGameMode(GameType.CREATIVE);
            var inventory = shot.player.getInventory();
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                inventory.setItem(i, new ItemStack(Items.STONE, 64));
            }
            shot.player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.STONE, 64));
            shot.hit(shot.wrong);
            shot.player.tickCount = 20;
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(shot.player));
            test.assertTrue(shot.ball.isRemoved() && shot.returned(shot.player) == 0 && shot.dropAttempts == 1,
                "A full inventory must keep the rejected bottle pending without repeated drop attempts");
            // A partly filled matching stack offers room even without any empty slots.
            int limit = shot.expected.getMaxStackSize();
            inventory.setItem(7, shot.expected.copyWithCount(limit - 1));
            shot.player.tickCount = 40;
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(shot.player));
            test.assertTrue(inventory.getItem(7).getCount() == limit,
                "A pending bottle must be deliverable into an existing matching stack");
            inventory.setItem(8, ItemStack.EMPTY);
            shot.player.tickCount = 60;
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(shot.player));
            test.assertTrue(shot.returned(shot.player) == limit && inventory.getItem(8).isEmpty(),
                "Later retries must not duplicate the named bottle or its saved record");
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void offlineThrowerGetsSavedBottleOnLoginInAnotherDimension(GameTestHelper test) {
        try (var shot = new RefundShot(test)) {
            var level = test.getLevel();
            var other = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Deflector"));
            shot.online.put(other.getUUID(), other);
            try {
                shot.ball.setOwner(other);
                shot.online.remove(shot.player.getUUID());
                shot.player.discard();
                shot.hit(shot.wrong);
                test.assertTrue(shot.ball.isRemoved() && shot.dropAttempts == 1 && shot.returned(other) == 0,
                    "A deflection must not transfer ownership of a rejected bottle refund");

                // Replace only this SavedData with a round-trip of its complete contents.
                var storage = level.getServer().overworld().getDataStorage();
                var registry = level.registryAccess();
                var saved = MemoryBottleReturns.get(level).save(new CompoundTag(), registry);
                storage.set("conceptpowers_bottle_returns", MemoryBottleReturns.load(saved.copy(), registry));
                var rejoined = shot.rejoinInNether();
                test.assertTrue(shot.returned(rejoined) == 1,
                    "Logging back in to another dimension must deliver the serialized item to the original thrower");
                var claimed = MemoryBottleReturns.get(rejoined.serverLevel()).save(new CompoundTag(), registry);
                storage.set("conceptpowers_bottle_returns", MemoryBottleReturns.load(claimed.copy(), registry));
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(rejoined));
                test.assertTrue(shot.returned(rejoined) == 1 && shot.returned(other) == 0,
                    "Saving after delivery and logging in again must not duplicate the refund");
            } finally {
                shot.online.remove(other.getUUID(), other);
                other.discard();
            }
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void legacyProjectileReturnsBySavedVanillaOwner(GameTestHelper test) {
        try (var shot = new RefundShot(test)) {
            var level = test.getLevel();
            shot.ball.getPersistentData().remove(MemoryBottleReturns.THROWER);
            CompoundTag legacy = shot.ball.saveWithoutId(new CompoundTag());
            test.assertTrue(legacy.hasUUID("Owner") && legacy.getUUID("Owner").equals(shot.player.getUUID()),
                "The legacy save must still identify the thrower via the vanilla projectile owner");
            shot.ball.discard();
            shot.online.remove(shot.player.getUUID());
            shot.player.discard();
            var reloaded = new Snowball(EntityType.SNOWBALL, level);
            try {
                reloaded.load(legacy);
                test.assertTrue(level.addFreshEntity(reloaded) && reloaded.getOwner() == null
                        && !reloaded.getPersistentData().contains(MemoryBottleReturns.THROWER),
                    "The reloaded legacy projectile must have no resolvable player or mod-specific owner field");
                NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(reloaded, new EntityHitResult(shot.wrong)));
                var joined = shot.rejoinInNether();
                test.assertTrue(reloaded.isRemoved() && shot.dropAttempts == 1 && shot.returned(joined) == 1,
                    "The vanilla owner UUID must recover an old throw across logout and a different dimension");
            } finally {
                reloaded.discard();
            }
        }
        test.succeed();
    }

    private static final class RefundShot implements AutoCloseable {
        final FakePlayer player;
        final Cow bound;
        final Entity wrong;
        final ItemStack expected;
        final Snowball ball;
        final Map<UUID, ServerPlayer> online;
        final Consumer<EntityJoinLevelEvent> veto;
        int dropAttempts;
        Runnable onFirstDrop;
        FakePlayer rejoined;

        RefundShot(GameTestHelper test) {
            var level = test.getLevel();
            player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BottleRefund"));
            online = onlinePlayers(level.getServer().getPlayerList());
            online.put(player.getUUID(), player);
            bound = test.spawn(EntityType.COW, 1, 2, 1);
            wrong = test.spawn(EntityType.PIG, 2, 2, 1);
            player.setPos(bound.position());
            level.addNewPlayer(player);
            var state = State.of(player).tag();
            state.putInt("power", Power.RESTORATION.ordinal());
            state.putDouble("energy", 100);
            RestorationService.recordTarget(player, bound);
            var record = state.getCompound("records").getList(bound.getStringUUID(), Tag.TAG_COMPOUND).getCompound(0);
            var data = new CompoundTag();
            data.put(RestorationService.BOTTLE_RECORD, record.copy());
            data.putString("other_mod", "arbitrary item data");
            expected = new ItemStack(ModItems.MEMORY_BOTTLE.get());
            ItemData.put(expected, data);
            expected.set(DataComponents.CUSTOM_NAME, Component.literal("Remember " + bound.getUUID()));
            expected.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            player.setItemInHand(InteractionHand.MAIN_HAND, expected.copy());
            player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND);
            var thrown = level.getEntitiesOfClass(Snowball.class, player.getBoundingBox().inflate(4), s -> s.getOwner() == player);
            test.assertTrue(thrown.size() == 1 && player.getMainHandItem().isEmpty(), "A real throw must consume the bottle");
            ball = thrown.getFirst();
            veto = event -> {
                if (event.getEntity() instanceof ItemEntity item && ItemStack.matches(expected, item.getItem())) {
                    dropAttempts++;
                    event.setCanceled(true);
                    if (dropAttempts == 1 && onFirstDrop != null) onFirstDrop.run();
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, veto);
        }

        void hit(Entity entity) {
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(ball, new EntityHitResult(entity)));
        }

        FakePlayer rejoinInNether() {
            var nether = player.serverLevel().getServer().getLevel(Level.NETHER);
            rejoined = new FakePlayer(nether, player.getGameProfile());
            online.put(rejoined.getUUID(), rejoined);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(rejoined));
            return rejoined;
        }

        int returned(ServerPlayer recipient) {
            int count = 0;
            var inventory = recipient.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                var stack = inventory.getItem(i);
                if (ItemStack.isSameItemSameComponents(expected, stack)) count += stack.getCount();
            }
            return count;
        }

        @Override public void close() {
            NeoForge.EVENT_BUS.unregister(veto);
            if (rejoined != null) {
                online.remove(rejoined.getUUID(), rejoined);
                rejoined.discard();
            }
            online.remove(player.getUUID(), player);
            ball.discard();
            player.discard();
            bound.discard();
            wrong.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, ServerPlayer> onlinePlayers(PlayerList list) {
        try {
            var field = PlayerList.class.getDeclaredField("playersByUUID");
            field.setAccessible(true);
            return (Map<UUID, ServerPlayer>) field.get(list);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
