package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Exercises the real 1.20.1 trident release, including the removal of its inventory stack. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class SurvivalTridentGameTests {
    private SurvivalTridentGameTests() {}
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
                probe.checkSurvivalTrident(InteractionHand.MAIN_HAND, 0, 0);
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 65)
    public static void survivalTridentCarriesHalfOverdraw(GameTestHelper helper) {
        Probe probe = new Probe(helper, Items.TRIDENT);
        probe.checked(() -> {
            RootServices.action(probe.player, Net.PREPARE, 0);
            probe.begin();
            probe.at(TridentItem.THROW_THRESHOLD_TIME + Balance.CHARGE_EXTRA_TICKS[0] / 2, () -> probe.finish(() -> {
                probe.sample();
                probe.preview(TridentItem.THROW_THRESHOLD_TIME, .5, "The real trident must reach the overdraw midpoint");
                probe.checkSurvivalTrident(InteractionHand.MAIN_HAND, .5, Balance.CHARGE_MIN_DAMAGE[0] / 2);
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
            probe.at(TridentItem.THROW_THRESHOLD_TIME + Balance.CHARGE_EXTRA_TICKS[0], () -> probe.finish(() -> {
                probe.sample();
                probe.preview(TridentItem.THROW_THRESHOLD_TIME, 1, "Ten native ticks followed by twenty extra ticks must fill momentum");
                probe.checkSurvivalTrident(InteractionHand.OFF_HAND, 1, Balance.CHARGE_MIN_DAMAGE[0]);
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
                MinecraftForge.EVENT_BUS.addListener(net.minecraftforge.eventbus.api.EventPriority.NORMAL, false, PlayLevelSoundEvent.AtEntity.class, switchSlot);
                Projectile shot;
                try { shot = probe.releaseOne(); }
                finally { MinecraftForge.EVENT_BUS.unregister(switchSlot); }
                State state = State.of(probe.player);
                helper.assertTrue(probe.player.getInventory().selected == nextSlot && probe.player.getMainHandItem().isEmpty(),
                    "An actual hotbar switch must leave an empty hand before the launch scope closes");
                helper.assertTrue(shot instanceof ThrownTrident && !shot.getPersistentData().contains("conceptpowers_momentum")
                        && state.tag().getBoolean("pendingImpulse") && state.energy() == 100,
                    "Changing the selected slot must not pass the empty-hand survival throw exception");
            }));
        });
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
            player.useItemRemaining = weapon.getUseDuration() - elapsed;
            var event = new LivingEntityUseItemEvent.Tick(player, weapon, player.getUseItemRemainingTicks());
            MinecraftForge.EVENT_BUS.post(event);
            player.useItemRemaining = event.getDuration();
            ChargedProjectileService.keepArmedWhileDrawing(player);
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
            return created.get(0);
        }
        private void checkSurvivalTrident(InteractionHand hand, double expectedCharge, double expectedDamage) {
            helper.assertFalse(player.getAbilities().instabuild, "This regression requires survival inventory semantics");
            Projectile shot = releaseOne();
            helper.assertTrue(shot instanceof ThrownTrident, "Vanilla release must spawn a real trident");
            ThrownTrident trident = (ThrownTrident) shot;
            ItemStack recovered = ItemStack.of(trident.saveWithoutId(new CompoundTag()).getCompound("Trident"));
            helper.assertTrue(player.getItemInHand(hand).isEmpty() && trident.pickup == AbstractArrow.Pickup.ALLOWED
                    && recovered.is(Items.TRIDENT) && recovered.getDamageValue() == 1,
                "The single thrown trident must leave the hand and remain recoverable with one point of wear");
            State state = State.of(player);
            double price = Balance.STRONG_COST[0] + expectedCharge * Balance.CHARGE_EXTRA_MANA[0];
            helper.assertTrue(!state.tag().getBoolean("pendingImpulse") && Math.abs(state.energy() - (100 - price)) < 1e-7,
                "Throwing the last survival trident must consume V and pay for the actual charge once");
            CompoundTag payload = trident.getPersistentData().getCompound("conceptpowers_charged_projectile");
            helper.assertTrue(Math.abs(payload.getDouble("fraction") - expectedCharge) < 1e-7,
                "The released trident must carry the same overdraw as its native preparation");
            double actualDamage = ChargedProjectileService.minimumDirectDamage(trident);
            helper.assertTrue(Math.abs(actualDamage - expectedDamage) < 1e-7,
                "Expected a charged damage floor of " + expectedDamage + " at charge " + expectedCharge + ", got " + actualDamage);
            // Allow native throw dispersion while requiring the boost itself to match the selected mode.
            double normalSpeed = trident.getPersistentData().getCompound("conceptpowers_momentum").getDouble("reference");
            double expectedSpeed = normalSpeed + Balance.STRONG_DELTA[0] + Balance.CHARGE_DELTA_SPEED[0] * 1.4 * expectedCharge;
            helper.assertTrue(Math.abs(normalSpeed - TridentItem.SHOOT_POWER * 20) < 4
                    && Math.abs(trident.getDeltaMovement().length() * 20 - expectedSpeed) < .001,
                "The trident must receive the real momentum velocity on top of its native throw speed");
        }
        private List<Projectile> owned() {
            return helper.getLevel().getEntitiesOfClass(Projectile.class, player.getBoundingBox().inflate(12),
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
