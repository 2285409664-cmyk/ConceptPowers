package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.FireworkRocketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.UseItemOnBlockEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Optional real-server checks. Only the isolated GameTest run adds sourceSets.test to
 * the mod; neither this class nor its empty structure belongs in the published JAR.
 */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class VolleyGameTests {
    private VolleyGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void localPlayerTickPreservesServerProjectileSource(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            probe.arm();
            probe.begin();
            ShotVolley listener = new ShotVolley();
            Snowball parent = new Snowball(EntityType.SNOWBALL, helper.getLevel());
            listener.beforeTick(new EntityTickEvent.Pre(parent));
            try {
                // A non-ServerPlayer tick emulates integrated-client interleaving without starting a renderer.
                listener.playerTick(new PlayerTickEvent.Pre(helper.makeMockPlayer(GameType.SURVIVAL)));
                Snowball child;
                try (var ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                    child = probe.spawn(false);
                }
                helper.assertTrue(!payload(child) && probe.pending(), "a derived spawn must leave the original shot armed");
            } finally {
                listener.afterTick(new EntityTickEvent.Post(parent));
            }
            Snowball original;
            try (var ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                original = probe.spawn(false);
            }
            helper.assertTrue(payload(original) && !probe.pending(), "a later real shot must still receive the payload");
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void unknownEightMemberVolley(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            probe.arm();
            probe.begin();
            List<Snowball> volley = new ArrayList<>();
            try (ShotVolley.SourceScope ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                for (int i = 0; i < 8; i++) volley.add(probe.spawn(false));
            }
            helper.assertTrue(volley.size() == 8, "the custom launch must create eight actual entities");
            for (Snowball projectile : volley)
                helper.assertTrue(payload(projectile), "every original member must receive the same-shot blast payload");
            helper.assertFalse(probe.pending(), "the first confirmed volley must consume its prepared shot");
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void ownerAssignedAfterWorldJoin(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            probe.arm();
            probe.begin();
            Snowball projectile;
            try (ShotVolley.SourceScope ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                projectile = probe.spawn(true);
                helper.assertFalse(payload(projectile), "Join must wait until native initialization has completed");
            }
            helper.assertTrue(projectile.getOwner() == probe.player, "the native launcher must have assigned its owner");
            helper.assertTrue(payload(projectile), "owner assignment after addFreshEntity must still attach the payload");
            helper.assertFalse(probe.pending(), "late owner confirmation must consume preparation exactly once");
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void delayedBirthKeepsOriginalShot(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        Snowball[] projectile = new Snowball[1];
        probe.checked(() -> {
            probe.arm();
            probe.begin();
            probe.after(5, () -> projectile[0] = probe.spawn(false));
            probe.after(7, () -> probe.finish(() -> {
                helper.assertTrue(projectile[0] != null, "the scheduled projectile must actually spawn");
                helper.assertTrue(payload(projectile[0]), "a five-tick delayed original projectile must inherit the shot");
                helper.assertFalse(probe.pending(), "the confirmed delayed launch must consume preparation");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void retiredShotCannotStealNewPreparation(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        Snowball[] oldLateProjectile = new Snowball[1];
        probe.checked(() -> {
            probe.arm();
            probe.begin();
            probe.after(3, () -> {
                probe.arm(); // Retires A before preparing a different action B.
                probe.begin();
            });
            probe.after(5, () -> oldLateProjectile[0] = probe.spawn(false));
            probe.after(7, () -> probe.finish(() -> {
                helper.assertTrue(oldLateProjectile[0] != null, "the old scheduled task must still create its entity");
                helper.assertFalse(payload(oldLateProjectile[0]), "an ambiguous old birth must not bind to action B");
                helper.assertTrue(probe.pending(), "rejecting the old birth must preserve B's new preparation");
                Snowball precise;
                try (ShotVolley.SourceScope ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                    precise = probe.spawn(false);
                }
                helper.assertTrue(payload(precise), "an exact source invocation may identify B despite the retired window");
                helper.assertFalse(probe.pending(), "only the exact new source may consume B's preparation");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void nativeUseScopeSeparatesTwoClicks(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            probe.arm();
            probe.begin();
            probe.arm(); // Establish a retired window. Only the installed native Mixin can bypass it.
            Vec3 target = probe.player.getEyePosition().add(0, 6, 0);
            Consumer<EntityJoinLevelEvent> spawnAtTarget = event -> {
                if (event.getEntity() instanceof Snowball ball && ball.getOwner() == probe.player) ball.setPos(target);
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, spawnAtTarget);
            try {
                Snowball first = probe.nativeThrow();
                helper.assertTrue(first.position().distanceToSqr(target) < .001 && payload(first),
                    "A distant shot from real ItemStack.use must finish attachment before returning");
                helper.assertFalse(probe.pending(), "the first native use must already consume preparation");
                Snowball second = probe.nativeThrow(); // A second actual click in the very same server tick.
                helper.assertFalse(payload(second), "a second independent native use must not inherit the first click's volley");
                helper.assertTrue(payload(first), "starting a new action must not remove an already attached payload");
            } finally { NeoForge.EVENT_BUS.unregister(spawnAtTarget); }
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void vanillaBlockUseEmpowersOnlyThePreparedFirework(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            probe.equipForBlockUse(new ItemStack(Items.FIREWORK_ROCKET, 2));
            probe.arm();
            probe.useBlock();
            var first = probe.rockets();
            helper.assertTrue(first.size() == 1 && first.getFirst().position().distanceToSqr(probe.player.getEyePosition()) > 16,
                    "Vanilla block use must place an owned firework beyond four blocks");
            helper.assertTrue(payload(first.getFirst()) && !probe.pending(),
                    "A personally placed distant firework must receive the prepared shot when useOn returns");
            probe.useBlock();
            var second = probe.rockets().stream().filter(rocket -> rocket != first.getFirst()).toList();
            helper.assertTrue(second.size() == 1 && !payload(second.getFirst()),
                    "Another block click in this same tick must produce its own unempowered firework");
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void blockUsePhaseObserversCannotConsumePreparation(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.checked(() -> {
            var rockets = new ItemStack(Items.FIREWORK_ROCKET, 2);
            probe.equipForBlockUse(rockets);
            probe.arm();
            List<Snowball> decoys = new ArrayList<>();
            Consumer<UseItemOnBlockEvent> observer = event -> {
                if (event.getPlayer() != probe.player || event.getUsePhase() == UseItemOnBlockEvent.UsePhase.BLOCK) return;
                // The same shooter and right-click are visible to listeners outside both item callbacks.
                decoys.add(probe.spawn(probe.player, false, 12));
                if (event.getUsePhase() == UseItemOnBlockEvent.UsePhase.ITEM_AFTER_BLOCK)
                    event.cancelWithResult(ItemInteractionResult.FAIL);
            };
            NeoForge.EVENT_BUS.addListener(UseItemOnBlockEvent.class, observer);
            try { probe.useBlock(); }
            finally { NeoForge.EVENT_BUS.unregister(observer); }
            helper.assertTrue(decoys.size() == 2 && rockets.getCount() == 2 && probe.rockets().isEmpty(),
                    "Both item phases must be observed and canceling the last phase must prevent vanilla launch");
            probe.after(2, () -> probe.finish(() -> helper.assertTrue(probe.pending() && decoys.stream().noneMatch(VolleyGameTests::payload),
                    "Remote projectiles spawned by phase observers must leave the canceled item's shot available")));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void earlyBlockItemCallbackCanLaunchItsOwnVolley(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            probe.equipForBlockUse(new ItemStack(TestItems.earlyLauncher));
            probe.arm();
            probe.useBlock();
            var rockets = probe.rockets();
            helper.assertTrue(rockets.size() == 1 && payload(rockets.getFirst()) && !probe.pending(),
                    "A projectile fired from the early item callback must receive its prepared shot");
        });
    }

    @EventBusSubscriber(modid = "conceptpowers", bus = EventBusSubscriber.Bus.MOD)
    public static class TestItems {
        private static Item earlyLauncher;

        @SubscribeEvent public static void register(RegisterEvent event) {
            event.register(Registries.ITEM, items -> {
                earlyLauncher = new FireworkRocketItem(new Item.Properties()) {
                    @Override public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
                        return super.useOn(context);
                    }
                    @Override public InteractionResult useOn(UseOnContext context) {
                        return InteractionResult.PASS;
                    }
                };
                items.register(ResourceLocation.fromNamespaceAndPath("conceptpowers", "test_early_launch"), earlyLauncher);
            });
        }
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void outerCallCannotClaimANewerNestedRelease(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            probe.arm();
            probe.begin();
            Snowball stale;
            try (var outer = ShotVolley.enterSource(probe.weapon, probe.player)) {
                try (var inner = ShotVolley.enterSource(probe.weapon, probe.player)) {
                    probe.begin(); // New release on the same player and ItemStack.
                }
                stale = probe.spawn(probe.player, false, 12);
            }
            helper.assertTrue(!payload(stale) && probe.pending(),
                "The outer call must retain its own retired release and leave the newer one armed");
            try (var current = ShotVolley.enterSource(probe.weapon, probe.player)) {
                probe.spawn(probe.player, false, 12);
            }
            helper.assertFalse(probe.pending(), "The actual new source can still consume its preparation");
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void distantBirthNeedsAnExactPermittedSource(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        Snowball[] delayed = new Snowball[1];
        probe.checked(() -> {
            probe.arm();
            probe.begin();
            probe.after(2, () -> delayed[0] = probe.spawn(probe.player, false, 12));
            probe.after(4, () -> probe.finish(() -> {
                helper.assertTrue(!payload(delayed[0]) && probe.pending(),
                    "A distant delayed birth with only the same owner and weapon must leave preparation available");

                var other = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "other-volley"));
                try {
                    Snowball foreign;
                    try (var ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                        foreign = probe.spawn(other, true, 12);
                    }
                    helper.assertTrue(!payload(foreign) && probe.pending(),
                        "An exact weapon call must not empower a distant projectile assigned to a different owner");
                } finally { other.discard(); }

                probe.arm();
                var click = new PlayerInteractEvent.RightClickItem(probe.player, InteractionHand.MAIN_HAND);
                ShotVolley.beginExternal(probe.player, probe.weapon, click);
                Snowball canceled;
                try (var ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                    canceled = probe.spawn(probe.player, false, 12);
                    click.setCanceled(true);
                }
                helper.assertTrue(!payload(canceled) && probe.pending(),
                    "Canceling the source before it returns must preserve preparation");
                probe.arm();
                probe.begin();
                Snowball confirmed;
                try (var ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                    confirmed = probe.spawn(probe.player, true, 12);
                }
                helper.assertTrue(payload(confirmed) && !probe.pending(),
                    "Only the confirmed remote release in this same tick may consume preparation");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void momentumPaysForEachActualMember(GameTestHelper helper) {
        Probe probe = new Probe(helper);
        probe.finish(() -> {
            ShotVolley.invalidate(probe.player);
            State state = State.of(probe.player);
            CompoundTag tag = state.tag();
            tag.putInt("power", Power.MOMENTUM.ordinal());
            tag.putInt("mode", 0);
            tag.remove("lastImpulse");
            tag.putDouble("energy", 2 * Balance.LIGHT_COST[0]);
            tag.putBoolean("pendingImpulse", true);
            tag.putLong("pendingImpulseUntil", State.now(probe.player) + 200);
            probe.begin();
            List<Snowball> volley = new ArrayList<>();
            try (ShotVolley.SourceScope ignored = ShotVolley.enterSource(probe.weapon, probe.player)) {
                // Paid members include a conventional muzzle spawn and a target-side creation.
                for (int i = 0; i < 8; i++) volley.add(probe.spawn(probe.player, false, i == 0 ? 0 : 12));
            }
            long empowered = volley.stream().filter(projectile -> {
                CompoundTag momentum = projectile.getPersistentData().getCompound("conceptpowers_momentum");
                return momentum.hasUUID("caster") && momentum.getUUID("caster").equals(probe.player.getUUID());
            }).count();
            helper.assertTrue(empowered == 2, "two shots of energy must empower exactly two of eight original projectiles");
            helper.assertTrue(Math.abs(state.energy()) < 1e-7, "per-projectile payment must consume exactly the available energy");
            helper.assertFalse(tag.getBoolean("pendingImpulse"), "the actual momentum volley must consume its preparation");
            helper.assertTrue(volley.stream().allMatch(projectile -> !projectile.isRemoved()),
                "unaffordable members must still exist as ordinary native projectiles");
        });
    }

    private static boolean payload(Projectile projectile) {
        CompoundTag tag = projectile.getPersistentData();
        return tag.getBoolean("blastPayload") && tag.getInt("blastMode") == 1;
    }

    private static final class Probe implements AutoCloseable {
        private final GameTestHelper helper;
        private final ServerPlayer player;
        private final ItemStack weapon = new ItemStack(Items.SNOWBALL, 16);
        private final List<Snowball> projectiles = new ArrayList<>();
        private BlockHitResult blockHit;
        private BlockState originalBlock;
        private boolean closed;

        private Probe(GameTestHelper helper) {
            this.helper = helper;
            // NeoForge's fake connection intentionally discards packets; a mock login has
            // no mod handshake and would reject our required HUD payload before the test starts.
            player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "volley-test"));
            Vec3 position = helper.absoluteVec(new Vec3(3, 2, 3));
            player.setPos(position.x, position.y, position.z);
            player.setNoGravity(true);
            player.setInvulnerable(true);
            player.setDeltaMovement(Vec3.ZERO);
            player.setYRot(0);
            player.setXRot(0);
            player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
            CompoundTag state = State.of(player).tag();
            state.putInt("power", Power.EXPLOSION.ordinal());
            state.putInt("mode", 1);
            state.putInt("strength", 0);
            state.putBoolean("terrain", false);
            state.putDouble("energy", 100);
        }

        private void equipForBlockUse(ItemStack stack) {
            BlockPos target = helper.absolutePos(new BlockPos(6, 3, 3));
            originalBlock = helper.getLevel().getBlockState(target);
            helper.getLevel().setBlockAndUpdate(target, Blocks.STONE.defaultBlockState());
            Vec3 face = Vec3.atCenterOf(target).add(-.5, 0, 0);
            blockHit = new BlockHitResult(face, Direction.WEST, target, false);
            player.setPos(face.x - 4.4, face.y - player.getEyeHeight(), face.z);
            player.setItemInHand(InteractionHand.OFF_HAND, stack);
        }

        private void useBlock() {
            player.gameMode.useItemOn(player, helper.getLevel(), player.getOffhandItem(), InteractionHand.OFF_HAND, blockHit);
        }

        private List<FireworkRocketEntity> rockets() {
            return helper.getLevel().getEntitiesOfClass(FireworkRocketEntity.class, new AABB(blockHit.getBlockPos()).inflate(2),
                    rocket -> rocket.getOwner() == player);
        }

        private void arm() {
            ShotVolley.invalidate(player);
            State.of(player).tag().putLong("blastPendingUntil", State.now(player) + 200);
        }

        private void begin() {
            ShotVolley.beginExternal(player, weapon, new Event() {});
        }

        private boolean pending() {
            return State.of(player).tag().getLong("blastPendingUntil") > State.now(player);
        }

        private Snowball spawn(boolean lateOwner) {
            return spawn(player, lateOwner, 0);
        }

        private Snowball spawn(ServerPlayer owner, boolean lateOwner, double height) {
            Snowball projectile = new Snowball(EntityType.SNOWBALL, helper.getLevel());
            Vec3 position = player.getEyePosition().add(0, height, 1);
            projectile.setPos(position.x, position.y, position.z);
            projectile.setNoGravity(true);
            projectile.setDeltaMovement(Vec3.ZERO);
            if (!lateOwner) projectile.setOwner(owner);
            projectiles.add(projectile);
            helper.assertTrue(helper.getLevel().addFreshEntity(projectile), "the native world insertion must succeed");
            if (lateOwner) projectile.setOwner(owner);
            return projectile;
        }

        /** Emit the same event and real stack call used by a right-click item action. */
        private Snowball nativeThrow() {
            Set<UUID> before = new HashSet<>();
            owned().forEach(projectile -> before.add(projectile.getUUID()));
            var event = new PlayerInteractEvent.RightClickItem(player, InteractionHand.MAIN_HAND);
            NeoForge.EVENT_BUS.post(event);
            helper.assertFalse(event.isCanceled(), "the test native right-click must not be cancelled");
            weapon.use(helper.getLevel(), player, InteractionHand.MAIN_HAND);
            List<Snowball> created = owned().stream().filter(projectile -> !before.contains(projectile.getUUID())).toList();
            helper.assertTrue(created.size() == 1, "each vanilla snowball use must create one real projectile");
            Snowball projectile = created.getFirst();
            projectile.setNoGravity(true);
            projectile.setDeltaMovement(Vec3.ZERO);
            projectiles.add(projectile);
            return projectile;
        }

        private List<Snowball> owned() {
            return helper.getLevel().getEntitiesOfClass(Snowball.class, helper.getBounds().inflate(8),
                projectile -> projectile.getOwner() == player);
        }

        private void after(long ticks, Runnable work) {
            helper.runAfterDelay(ticks, () -> checked(work));
        }

        private void checked(Runnable work) {
            try {
                work.run();
            } catch (RuntimeException | Error error) {
                close();
                throw error;
            }
        }

        private void finish(Runnable assertions) {
            try {
                assertions.run();
            } finally {
                close();
            }
            helper.succeed();
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            ShotVolley.invalidate(player);
            for (Snowball projectile : projectiles) projectile.discard();
            owned().forEach(Snowball::discard);
            if (blockHit != null) {
                rockets().forEach(Projectile::discard);
                helper.getLevel().setBlockAndUpdate(blockHit.getBlockPos(), originalBlock);
            }
            player.discard();
        }
    }
}
