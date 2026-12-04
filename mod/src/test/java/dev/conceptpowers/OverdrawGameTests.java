package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Native state-only charge observations and paid momentum time use separate clocks. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class OverdrawGameTests {
    private OverdrawGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 60)
    public static void survivalTridentOnlyConsumesPreparationWhenThrown(GameTestHelper helper) {
        Probe probe = new Probe(helper, Items.TRIDENT);
        probe.checked(() -> {
            probe.player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            RootServices.action(probe.player, Net.PREPARE, 0);
            probe.begin();
            probe.at(9, () -> {
                probe.sample();
                probe.player.releaseUsingItem();
                helper.assertTrue(probe.owned().isEmpty() && probe.player.getMainHandItem() == probe.weapon
                        && probe.weapon.getDamageValue() == 0 && State.of(probe.player).energy() == 100
                        && State.of(probe.player).tag().getBoolean("pendingImpulse"),
                    "Releasing before the native ten-tick threshold must preserve the trident and preparation");
                probe.begin();
            });
            probe.at(19, () -> probe.finish(() -> {
                probe.sample();
                probe.checkSurvivalTrident(InteractionHand.MAIN_HAND, 0);
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 65)
    public static void survivalOffhandTridentCarriesFullOverdraw(GameTestHelper helper) {
        Probe probe = new Probe(helper, Items.TRIDENT);
        probe.checked(() -> {
            probe.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            probe.player.setItemInHand(InteractionHand.OFF_HAND, probe.weapon);
            RootServices.action(probe.player, Net.PREPARE, 0);
            probe.begin(InteractionHand.OFF_HAND);
            probe.at(30, () -> probe.finish(() -> {
                probe.sample();
                probe.preview(TridentItem.THROW_THRESHOLD_TIME, 1, "Ten native ticks followed by twenty extra ticks must fill momentum");
                probe.checkSurvivalTrident(InteractionHand.OFF_HAND, 1);
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 45)
    public static void changingSlotDuringTridentReleaseKeepsPreparation(GameTestHelper helper) {
        Probe probe = new Probe(helper, Items.TRIDENT);
        probe.checked(() -> {
            RootServices.action(probe.player, Net.PREPARE, 0);
            int originalSlot = probe.player.getInventory().selected;
            int nextSlot = (originalSlot + 1) % 9;
            probe.begin();
            probe.at(10, () -> probe.finish(() -> {
                probe.sample();
                // Vanilla plays the throw sound after adding the trident and before clearing the hand.
                Consumer<PlayLevelSoundEvent.AtEntity> switchSlot = event -> {
                    if (event.getEntity() instanceof ThrownTrident trident && trident.getOwner() == probe.player)
                        probe.player.getInventory().selected = nextSlot;
                };
                NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtEntity.class, switchSlot);
                Projectile shot;
                try { shot = probe.releaseOne(); }
                finally { NeoForge.EVENT_BUS.unregister(switchSlot); }
                State state = State.of(probe.player);
                helper.assertTrue(probe.player.getInventory().selected == nextSlot && probe.player.getMainHandItem().isEmpty(),
                    "An actual hotbar switch must leave an empty hand before the launch scope closes");
                helper.assertTrue(shot instanceof ThrownTrident && !shot.getPersistentData().contains("conceptpowers_momentum")
                        && state.tag().getBoolean("pendingImpulse") && state.energy() == 100,
                    "Changing the selected slot must not pass the empty-hand survival throw exception");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 150)
    public static void rawStateBowArmedAfterFull(GameTestHelper helper) {
        lateArm(helper, TestItems.raw, false);
    }

    @GameTest(template = "volley_empty", timeoutTicks = 150)
    public static void eventStateBowArmedAfterFull(GameTestHelper helper) {
        lateArm(helper, TestItems.event, true);
    }

    private static void lateArm(GameTestHelper helper, Item item, boolean arrowLoose) {
        Probe probe = new Probe(helper, item);
        probe.checked(() -> {
            probe.assertStateOnly(arrowLoose);
            probe.begin();
            probe.at(1, probe::sample);
            probe.at(36, probe::sample);
            probe.at(37, probe::sample);
            probe.at(100, () -> {
                probe.sample();
                probe.toggle();
                probe.preview(37, 0, "late V must reuse the observed native boundary without crediting earlier overdraw");
            });
            probe.at(110, () -> probe.finish(() -> {
                probe.sample();
                probe.preview(37, .5, "ten real ticks after late V must charge half the first-tier extra draw");
                probe.releaseCharged(.5);
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 90)
    public static void stateBowArmedBeforeFull(GameTestHelper helper) {
        Probe probe = new Probe(helper, TestItems.raw);
        probe.checked(() -> {
            probe.begin();
            probe.at(1, probe::sample);
            probe.at(18, () -> { probe.sample(); probe.toggle(); });
            probe.at(37, () -> {
                probe.sample();
                probe.preview(37, 0, "arming before full must spend the remaining native preparation before extra charge");
            });
            probe.at(47, () -> probe.finish(() -> {
                probe.sample();
                probe.preview(37, .5, "learning the boundary later must retain the eighteen native ticks already completed before V");
                probe.releaseCharged(.5);
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 90)
    public static void stateBowArmedBeforeDraw(GameTestHelper helper) {
        Probe probe = new Probe(helper, TestItems.event);
        probe.checked(() -> {
            probe.toggle();
            probe.begin();
            probe.at(1, probe::sample);
            probe.at(36, probe::sample);
            probe.at(37, () -> {
                probe.sample();
                probe.preview(37, 0, "preparing V before use must still honor the native thirty-seven-tick rule");
            });
            probe.at(47, () -> probe.finish(() -> {
                probe.sample();
                probe.preview(37, .5, "the existing pre-draw flow must continue to charge on real server time");
                probe.releaseCharged(.5);
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 110)
    public static void cancelAndRearmSameUseResetsExtraCharge(GameTestHelper helper) {
        Probe probe = new Probe(helper, TestItems.raw);
        probe.checked(() -> {
            probe.begin();
            probe.at(1, probe::sample);
            probe.at(37, probe::sample);
            probe.at(60, () -> { probe.sample(); probe.toggle(); });
            probe.at(70, () -> {
                probe.sample();
                probe.preview(37, .5, "the original prepared draw must have accumulated ten paid ticks");
                probe.toggle();
                helper.assertFalse(ChargedProjectileService.preview(probe.player).getBoolean("drawing"),
                    "cancel must immediately clear the armed draw, without waiting for another server tick");
                probe.toggle();
                probe.preview(37, 0, "same-tick rearm must retain native recognition but discard previous extra charge");
            });
            probe.at(75, () -> probe.finish(() -> {
                probe.sample();
                probe.preview(37, .25, "a rearmed draw must accrue only five new ticks");
                probe.releaseCharged(.25);
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 90)
    public static void unknownNativeBowKeepsItsOriginalTimer(GameTestHelper helper) {
        Probe probe = new Probe(helper, TestItems.unknown);
        probe.checked(() -> {
            helper.assertTrue(NativeWeaponCharge.resolve(probe.weapon, probe.player).isEmpty(),
                "an unverified release family must remain unknown");
            probe.begin();
            probe.at(1, probe::sample);
            probe.at(42, () -> { probe.sample(); probe.toggle(); });
            probe.at(62, () -> probe.finish(() -> {
                probe.sample();
                helper.assertFalse(ChargedProjectileService.preview(probe.player).getBoolean("drawing"),
                    "an unknown charge rule must never start guessed twenty-tick overdraw");
                Projectile projectile = probe.releaseOne();
                helper.assertFalse(projectile.getPersistentData().contains("conceptpowers_charged_projectile"),
                    "the unknown native shot may receive ordinary impulse, but must not receive charged momentum");
                helper.assertTrue(probe.player.getPersistentData().getInt("overdrawNativeElapsed") == 62,
                    "native release must see its untouched sixty-two-tick use time");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 130)
    public static void aNewUseCannotBorrowPreviousStateBoundary(GameTestHelper helper) {
        Probe probe = new Probe(helper, TestItems.raw);
        probe.checked(() -> {
            probe.begin();
            probe.at(1, probe::sample);
            probe.at(37, () -> {
                probe.sample();
                probe.player.stopUsingItem();
                probe.begin();
            });
            // Deliberately miss the new use's natural partial -> full boundary. This must
            // remain conservative instead of borrowing the old session's learned threshold.
            probe.at(97, () -> { probe.sample(); probe.toggle(); });
            probe.at(107, () -> probe.finish(() -> {
                probe.sample();
                CompoundTag preview = ChargedProjectileService.preview(probe.player);
                helper.assertTrue(preview.getInt("nativeFullTicks") <= 0 && preview.getDouble("fraction") == 0,
                    "a new state-only use first observed already full must not reuse the old preparation session");
                Projectile projectile = probe.releaseOne();
                helper.assertFalse(projectile.getPersistentData().contains("conceptpowers_charged_projectile"),
                    "missing a reliable boundary must leave the new shot on native preparation and ordinary impulse");
            }));
        });
    }

    @EventBusSubscriber(modid = "conceptpowers", bus = EventBusSubscriber.Bus.MOD)
    public static final class TestItems {
        private static RawStateBow raw;
        private static EventStateBow event;
        private static UnknownBow unknown;
        @SubscribeEvent public static void register(RegisterEvent event) {
            event.register(Registries.ITEM, registration -> {
                registration.register(id("raw"), raw = new RawStateBow());
                registration.register(id("event"), TestItems.event = new EventStateBow());
                registration.register(id("unknown"), unknown = new UnknownBow());
                // Only these fixture authors verify that the predicate is the entire
                // native final state, driven solely by elapsed use time.
                NativeWeaponCharge.registerPublicFamily(RawStateBow.class);
                NativeWeaponCharge.registerPublicFamily(EventStateBow.class);
            });
        }
        private static ResourceLocation id(String suffix) {
            return ResourceLocation.fromNamespaceAndPath("conceptpowers", "test_overdraw_" + suffix);
        }
    }

    public static final class RawStateBow extends BowItem {
        public RawStateBow() { super(new Item.Properties().durability(128)); }
        public boolean isFullyCharged(ItemStack stack, LivingEntity user, int elapsed) { return elapsed >= 37; }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            if (isFullyCharged(stack, user, elapsed)) spawn(level, user);
        }
    }

    public static final class EventStateBow extends BowItem {
        public EventStateBow() { super(new Item.Properties().durability(128)); }
        public boolean isFullyCharged(ItemStack stack, LivingEntity user, int elapsed) { return elapsed >= 37; }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            if (!(user instanceof net.minecraft.world.entity.player.Player player)) return;
            int elapsed = getUseDuration(stack, user) - remaining;
            elapsed = EventHooks.onArrowLoose(stack, level, player, elapsed, true);
            if (elapsed < 0) return;
            if (isFullyCharged(stack, user, elapsed)) spawn(level, user);
        }
    }

    public static final class UnknownBow extends BowItem {
        public UnknownBow() { super(new Item.Properties().durability(128)); }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            user.getPersistentData().putInt("overdrawNativeElapsed", getUseDuration(stack, user) - remaining);
            spawn(level, user);
        }
    }

    private static void spawn(Level level, LivingEntity user) {
        if (level.isClientSide()) return;
        Snowball projectile = new Snowball(EntityType.SNOWBALL, level);
        projectile.setOwner(user);
        projectile.setPos(user.getEyePosition().add(0, 0, 1));
        projectile.setNoGravity(true);
        projectile.setDeltaMovement(0, 0, 1);
        level.addFreshEntity(projectile);
    }

    private static final class Probe implements AutoCloseable {
        private final GameTestHelper helper;
        private final ServerPlayer player;
        private final ItemStack weapon;
        private final Map<UUID, ServerPlayer> playersByUUID;
        private long begunAt;
        private boolean closed;

        @SuppressWarnings("unchecked")
        private Probe(GameTestHelper helper, Item item) {
            this.helper = helper;
            helper.assertTrue(item != null, "the opt-in test item must be registered");
            weapon = new ItemStack(item);
            player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "overdraw-test"));
            player.setPos(helper.absoluteVec(new Vec3(3, 2, 3)));
            player.setNoGravity(true);
            player.setInvulnerable(true);
            player.setDeltaMovement(Vec3.ZERO);
            player.setYRot(0);
            player.setXRot(0);
            player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARROW, 64));
            CompoundTag state = State.of(player).tag();
            state.putInt("power", Power.MOMENTUM.ordinal());
            state.putInt("mode", 1);
            state.putInt("strength", 0);
            state.putLong("xp", 0);
            state.putDouble("energy", 100);
            // The real server cleanup deliberately rejects disconnected UUIDs. Register
            // only this fake connection's lookup for the test, never a world-ticked player.
            try {
                Field field = PlayerList.class.getDeclaredField("playersByUUID");
                field.setAccessible(true);
                playersByUUID = (Map<UUID, ServerPlayer>) field.get(player.server.getPlayerList());
                playersByUUID.put(player.getUUID(), player);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("could not install test-only player lookup", error);
            }
        }

        private void assertStateOnly(boolean arrowLoose) {
            NativeWeaponCharge.Profile profile = NativeWeaponCharge.resolve(weapon, player).orElseThrow();
            helper.assertTrue(profile.fullTicks(weapon, player) <= 0 && profile.observesNativeTime()
                    && profile.arrowLoose() == arrowLoose,
                "the fixture must expose verified final state only, without a declared full-tick constant");
        }
        private void begin() {
            begin(InteractionHand.MAIN_HAND);
        }
        private void begin(InteractionHand hand) {
            helper.assertFalse(player.isUsingItem(), "a new native use must start after the previous use ended");
            weapon.use(helper.getLevel(), player, hand);
            helper.assertTrue(player.isUsingItem() && player.getUseItem() == weapon,
                "real item use must install its native stack and emit Start");
            begunAt = State.now(player);
        }
        private void sample() {
            // FakePlayer is intentionally not world-ticked. Its native use sample advances
            // with actual GameTest server ticks, not a modified global clock or loop of events.
            int elapsed = Math.toIntExact(State.now(player) - begunAt);
            player.useItemRemaining = weapon.getUseDuration(player) - elapsed;
            var event = new LivingEntityUseItemEvent.Tick(player, weapon, player.getUseItemRemainingTicks());
            NeoForge.EVENT_BUS.post(event);
            player.useItemRemaining = event.getDuration();
            ChargedProjectileService.keepArmedWhileDrawing(player);
        }
        private void toggle() {
            ShotVolley.invalidate(player);
            MomentumService.prepare(player);
        }
        private void preview(int full, double fraction, String message) {
            CompoundTag preview = ChargedProjectileService.preview(player);
            helper.assertTrue(preview.getBoolean("drawing") && preview.getInt("nativeFullTicks") == full
                    && Math.abs(preview.getDouble("fraction") - fraction) < 1e-7,
                message + "; actual preview=" + preview);
        }
        private Projectile releaseOne() {
            Set<UUID> before = new HashSet<>();
            owned().forEach(projectile -> before.add(projectile.getUUID()));
            player.releaseUsingItem();
            List<Projectile> created = owned().stream().filter(projectile -> !before.contains(projectile.getUUID())).toList();
            helper.assertTrue(created.size() == 1, "native release must create one actual projectile");
            return created.getFirst();
        }
        private void releaseCharged(double fraction) {
            double before = State.of(player).energy();
            Projectile projectile = releaseOne();
            CompoundTag payload = projectile.getPersistentData().getCompound("conceptpowers_charged_projectile");
            helper.assertTrue(Math.abs(payload.getDouble("fraction") - fraction) < 1e-7,
                "the real native projectile must carry exactly the HUD's paid overdraw fraction; actual=" + payload);
            double cost = Balance.STRONG_COST[0] + Balance.CHARGE_EXTRA_MANA[0] * fraction;
            helper.assertTrue(Math.abs(State.of(player).energy() - (before - cost)) < 1e-7,
                "the released projectile must pay base plus extra momentum exactly once");
        }
        private void checkSurvivalTrident(InteractionHand hand, double expectedCharge) {
            helper.assertFalse(player.hasInfiniteMaterials(), "This regression requires survival inventory semantics");
            Projectile shot = releaseOne();
            helper.assertTrue(shot instanceof ThrownTrident, "Vanilla release must spawn a real trident");
            ThrownTrident trident = (ThrownTrident) shot;
            helper.assertTrue(player.getItemInHand(hand).isEmpty() && trident.pickup == AbstractArrow.Pickup.ALLOWED
                    && trident.getPickupItemStackOrigin().is(Items.TRIDENT) && trident.getPickupItemStackOrigin().getDamageValue() == 1,
                "The single thrown trident must leave the hand and remain recoverable with one point of wear");
            State state = State.of(player);
            double price = Balance.STRONG_COST[0] + expectedCharge * Balance.CHARGE_EXTRA_MANA[0];
            helper.assertTrue(!state.tag().getBoolean("pendingImpulse") && Math.abs(state.energy() - (100 - price)) < 1e-7,
                "Throwing the last survival trident must consume V and pay for the actual charge once");
            CompoundTag payload = trident.getPersistentData().getCompound("conceptpowers_charged_projectile");
            helper.assertTrue(Math.abs(payload.getDouble("fraction") - expectedCharge) < 1e-7,
                "The released trident must carry the same overdraw as its native preparation");
            helper.assertTrue(Math.abs(ChargedProjectileService.minimumDirectDamage(trident)
                    - (expectedCharge == 0 ? 0 : 16.8)) < 1e-7,
                "An ordinary throw has no charged floor, while a full tier-one throw reaches 16.8");
            // Allow native throw dispersion while requiring the boost itself to match the selected mode.
            double normalSpeed = trident.getPersistentData().getCompound("conceptpowers_momentum").getDouble("reference");
            double expectedSpeed = normalSpeed + Balance.STRONG_DELTA[0] + Balance.CHARGE_DELTA_SPEED[0] * 1.4 * expectedCharge;
            helper.assertTrue(Math.abs(normalSpeed - TridentItem.SHOOT_POWER * 20) < 4
                    && Math.abs(trident.getDeltaMovement().length() * 20 - expectedSpeed) < .001,
                "The trident must receive the real momentum velocity on top of its native throw speed");
        }
        private List<Projectile> owned() {
            return helper.getLevel().getEntitiesOfClass(Projectile.class, helper.getBounds().inflate(8),
                projectile -> projectile.getOwner() == player);
        }
        private void at(long ticks, Runnable work) { helper.runAfterDelay(ticks, () -> checked(work)); }
        private void checked(Runnable work) {
            try { work.run(); }
            catch (RuntimeException | Error error) { close(); throw error; }
        }
        private void finish(Runnable assertions) {
            try { assertions.run(); }
            finally { close(); }
            helper.succeed();
        }
        @Override public void close() {
            if (closed) return;
            closed = true;
            player.stopUsingItem();
            State.of(player).tag().putInt("power", Power.NONE.ordinal());
            ChargedProjectileService.keepArmedWhileDrawing(player);
            ShotVolley.invalidate(player);
            owned().forEach(Projectile::discard);
            playersByUUID.remove(player.getUUID(), player);
            player.discard();
        }
    }
}
