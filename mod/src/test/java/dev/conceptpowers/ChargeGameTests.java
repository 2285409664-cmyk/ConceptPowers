package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Test-only explicit shared-family/native-event integration, enabled by volley-gametest.init.gradle. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class ChargeGameTests {
    private ChargeGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void multishotPreviewFollowsThisPaidLoad(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, Items.CROSSBOW, true)) {
            probe.weapon.enchant(helper.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolderOrThrow(Enchantments.MULTISHOT), 1);
            State state = State.of(probe.player);
            double price = 3 * Balance.BOW_COST;
            state.tag().putDouble("energy", price);
            probe.begin();
            RestorationService.requestDrawPreview(probe.player, 1);
            helper.assertFalse(AbilitySnapshot.forPlayer(probe.player).contains("drawPreviewId"),
                "the first natural load must never be previewed as restored");
            probe.advanceTo(CrossbowItem.getChargeDuration(probe.weapon, probe.player));
            probe.release();
            RestorationService.tick(probe.player);
            helper.assertTrue(RestorationService.bowReady(probe.player), "a full natural load must prepare the crossbow");
            probe.energyEquals(price, "the first load is free");
            probe.weapon.use(helper.getLevel(), probe.player, InteractionHand.MAIN_HAND);

            probe.begin();
            RootServices.action(probe.player, Net.DRAW_PREVIEW, 2);
            CompoundTag unpaid = AbilitySnapshot.forPlayer(probe.player);
            helper.assertTrue(unpaid.getDouble("currentDrawCost") == price && !unpaid.contains("drawPreviewId"),
                "an empty multishot crossbow must quote all three arrows and wait for payment");
            probe.advanceTo(1);
            probe.energyEquals(0, "the restored multishot load must spend its full quote exactly once");
            RootServices.action(probe.player, Net.DRAW_PREVIEW, 2);
            helper.assertTrue(AbilitySnapshot.forPlayer(probe.player).getInt("drawPreviewId") == 2,
                "the paid load must remain visibly authorized even when payment exhausted energy");
            probe.energyEquals(0, "retrying the same preview request must never charge again");
            probe.release();
            probe.weapon.use(helper.getLevel(), probe.player, InteractionHand.MAIN_HAND);

            state.tag().putDouble("energy", 2 * Balance.BOW_COST);
            probe.begin();
            helper.assertFalse(AbilitySnapshot.forPlayer(probe.player).contains("drawPreviewId"),
                "a new draw of the same stack cannot inherit the last paid preview");
            RootServices.action(probe.player, Net.DRAW_PREVIEW, 3);
            probe.advanceTo(1);
            helper.assertFalse(AbilitySnapshot.forPlayer(probe.player).contains("drawPreviewId"),
                "two arrows of energy cannot authorize a three-arrow load");
            probe.energyEquals(2 * Balance.BOW_COST, "an unaffordable load should spend nothing");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void transparentReleaseRetainsNativeBowRule(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, TestItems.delegate, true)) {
            NativeWeaponCharge.Profile profile = NativeWeaponCharge.resolve(probe.weapon, probe.player).orElseThrow();
            helper.assertTrue(profile.arrowLoose() && profile.fullTicks(probe.weapon, probe.player) == 20,
                "an exact super release wrapper must retain vanilla's native twenty-tick ArrowLoose rule");
            double energy = probe.energy();
            List<Projectile> first = probe.fire(20);
            helper.assertTrue(first.size() == 1 && first.getFirst() instanceof AbstractArrow arrow && arrow.isCritArrow(),
                "the real inherited release must create a fully drawn vanilla arrow");
            helper.assertTrue(RestorationService.bowReady(probe.player), "a natural first full shot must prepare restoration");
            probe.energyEquals(energy, "the natural preparation must not spend ability energy");
            probe.begin();
            probe.advanceTo(2);
            CompoundTag preview = AbilitySnapshot.forPlayer(probe.player);
            helper.assertTrue(preview.getBoolean("currentDrawMayRestore")
                    && preview.getDouble("currentDrawCost") == Balance.BOW_COST && !preview.contains("drawPreviewId"),
                "a release bow must receive its server quote immediately without a loading handshake");
            probe.energyEquals(energy, "a release bow pays on firing, never on full-draw preview");
            List<Projectile> restored = probe.release();
            helper.assertTrue(restored.size() == 1 && restored.getFirst() instanceof AbstractArrow arrow && arrow.isCritArrow(),
                "the next short native release must receive full charge through the real ArrowLoose event");
            probe.energyEquals(energy - Balance.BOW_COST, "one restored vanilla release must pay exactly once");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void rawStateReleaseAndWeaponSwitch(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, TestItems.authoritative, true)) {
            helper.assertTrue(NativeWeaponCharge.resolve(probe.weapon, probe.player).isPresent(),
                "an explicitly registered shared family must validate its final-state predicate against raw native release");
            double energy = probe.energy();
            helper.assertTrue(probe.fire(20).isEmpty(), "the forty-tick native bow must not fire at twenty ticks");
            helper.assertFalse(RestorationService.bowReady(probe.player), "partial natural preparation cannot unlock restoration");
            helper.assertTrue(probe.fire(40).size() == 1, "the actual predicate must permit its first forty-tick shot");
            helper.assertTrue(RestorationService.bowReady(probe.player)
                    && RestorationService.fullDrawTicks(probe.player) == 40,
                "the completed first shot must preserve its native forty-tick rule");
            probe.energyEquals(energy, "partial and full natural shots must not spend restoration energy");
            helper.assertTrue(probe.fire(2).size() == 1,
                "Stop must restore native remaining time before the real raw release evaluates its predicate");
            probe.energyEquals(energy - Balance.BOW_COST, "the custom raw release must be charged exactly once");

            probe.equip(new ItemStack(Items.IRON_SWORD));
            probe.equip(probe.weapon);
            helper.assertFalse(RestorationService.bowReady(probe.player), "switching away and back must discard previous preparation");
            helper.assertTrue(probe.fire(2).isEmpty(), "returning to the old bow must not restore a short first draw");
            probe.energyEquals(energy - Balance.BOW_COST, "an unprepared short draw after switching must not be charged");
            helper.assertTrue(probe.fire(40).size() == 1 && RestorationService.bowReady(probe.player),
                "the returned bow must become ready only after a fresh complete native preparation");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void unrelatedUiStateCannotAuthorizeRestoration(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, TestItems.cosmetic, true)) {
            helper.assertTrue(NativeWeaponCharge.resolve(probe.weapon, probe.player).isEmpty(),
                "similarly named UI helpers unused by native release must remain unknown");
            double energy = probe.energy();
            helper.assertTrue(probe.fire(40).size() == 1, "an unknown native weapon must still execute its original release");
            helper.assertFalse(RestorationService.bowReady(probe.player), "a UI full-state getter cannot create preparation");
            probe.begin();
            probe.advanceTo(2);
            int nativeRemaining = probe.weapon.getUseDuration(probe.player) - 2;
            helper.assertTrue(probe.player.getUseItemRemainingTicks() == nativeRemaining,
                "unknown native use must not change its remaining-use counter");
            helper.assertTrue(probe.release().size() == 1, "the second unknown release must remain available natively");
            helper.assertTrue(probe.player.getPersistentData().getInt("chargeTestNativeRemaining") == nativeRemaining,
                "Stop must pass the original remaining time into the unknown weapon's real release");
            probe.energyEquals(energy, "unrecognized charge rules must never spend restoration energy");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void changedDurationRequiresFreshNaturalPreparation(GameTestHelper helper) {
        TestItems.dynamic.requiredTicks = 40;
        try (Probe probe = new Probe(helper, TestItems.dynamic, true)) {
            double energy = probe.energy();
            helper.assertTrue(probe.fire(40).size() == 1 && RestorationService.bowReady(probe.player),
                "the initial forty-tick native rule must become ready");
            TestItems.dynamic.requiredTicks = 30;
            probe.begin();
            probe.advanceTo(1);
            helper.assertFalse(RestorationService.currentDrawMayRestore(probe.player),
                "a changed per-item full-charge rule must invalidate the old restored-use permission");
            helper.assertFalse(RestorationService.bowReady(probe.player), "the old forty-tick readiness must not survive the change");
            helper.assertTrue(probe.player.getUseItemRemainingTicks() == probe.weapon.getUseDuration(probe.player) - 1,
                "the changed rule must leave this new draw on its natural timer");
            probe.energyEquals(energy, "invalidating stale preparation must not spend ability energy");
            probe.advanceTo(30);
            helper.assertTrue(probe.release().size() == 1 && RestorationService.fullDrawTicks(probe.player) == 30
                    && RestorationService.bowReady(probe.player),
                "a fresh full native draw must learn and prepare the changed thirty-tick rule");
            helper.assertTrue(probe.fire(2).size() == 1, "subsequent restoration must use the newly verified rule");
            probe.energyEquals(energy - Balance.BOW_COST, "only the subsequent restored draw may be charged");
        } finally {
            TestItems.dynamic.requiredTicks = 40;
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void enablingDuringDrawDoesNotPrepareOldUse(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, TestItems.toggleBoundary, false)) {
            double energy = probe.energy();
            probe.begin();
            probe.advanceTo(20);
            RestorationService.toggleAttack(probe.player);
            probe.advanceTo(40);
            helper.assertTrue(probe.release().size() == 1, "the already-started draw must still fire normally");
            helper.assertFalse(RestorationService.bowReady(probe.player),
                "turning restoration on midway cannot count the old use as first preparation");
            helper.assertTrue(probe.fire(2).isEmpty() && !RestorationService.bowReady(probe.player),
                "the next fresh but incomplete use must also remain unprepared");
            probe.energyEquals(energy, "old or partial first uses must not spend ability energy");
            helper.assertTrue(probe.fire(40).size() == 1 && RestorationService.bowReady(probe.player),
                "only a fresh complete use after the toggle may unlock restoration");
            helper.assertTrue(probe.fire(2).size() == 1, "the following short release may now be restored");
            probe.energyEquals(energy - Balance.BOW_COST, "the first eligible restored use must pay exactly once");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void stateOnlyRegistryApiLearnsSkippedBoundary(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, TestItems.registryState, true)) {
            helper.assertTrue(NativeWeaponCharge.resolve(probe.weapon, probe.player).isPresent(),
                "an explicitly registered shared family must support its release-linked state-only API with registry context");
            double energy = probe.energy();
            probe.begin();
            probe.sampleAt(18);
            probe.sampleAt(36);
            probe.sampleAt(42);
            helper.assertTrue(RestorationService.fullDrawTicks(probe.player) == 37,
                "skipping from elapsed 36 to 42 must locate the actual native boundary at 37, never assume twenty ticks");
            helper.assertTrue(probe.release().size() == 1 && RestorationService.bowReady(probe.player),
                "the first complete state-only native release must create its projectile and prepare restoration");
            probe.energyEquals(energy, "learning a skipped state-only boundary must not charge the natural shot");
            helper.assertTrue(probe.fire(2).size() == 1,
                "the following short draw must restore the verified thirty-seven-tick state");
            probe.energyEquals(energy - Balance.BOW_COST, "the state-only restored release must pay exactly once");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void unknownSecondaryStageKeepsNative(GameTestHelper helper) {
        TestItems.secondary.independentReady = false;
        try (Probe probe = new Probe(helper, TestItems.secondary, true)) {
            helper.assertTrue(NativeWeaponCharge.resolve(probe.weapon, probe.player).isEmpty(),
                "an unknown family's public predicate may be only a prerequisite, never proof of its independent final stage");
            double energy = probe.energy();
            probe.begin();
            probe.advanceTo(40);
            helper.assertTrue(probe.player.getUseItemRemainingTicks() == probe.weapon.getUseDuration(probe.player) - 40,
                "an unregistered family's native remaining-use timer must be left untouched");
            helper.assertTrue(probe.release().isEmpty(),
                "forty elapsed ticks must not bypass the unknown bow's independent native charge flag");
            helper.assertFalse(RestorationService.bowReady(probe.player),
                "meeting a necessary public threshold must not unlock restoration for an unknown secondary stage");
            probe.energyEquals(energy, "an unknown incomplete final stage must never spend restoration energy");

            TestItems.secondary.independentReady = true;
            helper.assertTrue(probe.fire(40).size() == 1,
                "once its independent flag is satisfied the unknown weapon must still fire under its own native rules");
            helper.assertFalse(RestorationService.bowReady(probe.player),
                "observing a successful unknown native shot must not silently register its family contract");
            helper.assertTrue(probe.fire(2).isEmpty(),
                "even after a native full shot the unknown family must retain its own minimum preparation time");
            probe.energyEquals(energy, "preserving unknown native preparation must never charge ability energy");
        } finally {
            TestItems.secondary.independentReady = false;
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void arrowLooseDomainHonorsNativeChargeModifiers(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, TestItems.eventDomain, true)) {
            NativeWeaponCharge.Profile profile = NativeWeaponCharge.resolve(probe.weapon, probe.player).orElseThrow();
            helper.assertTrue(profile.arrowLoose(), "an event-domain release must use ArrowLoose as its authoritative release domain");
            double energy = probe.energy();
            helper.assertTrue(probe.fire(40).isEmpty(),
                "the actual native event listener halves forty raw ticks to twenty, below the full-charge predicate");
            helper.assertFalse(RestorationService.bowReady(probe.player),
                "raw remaining time alone must not prepare a weapon whose event-domain shot was incomplete");
            helper.assertTrue(probe.fire(80).size() == 1 && RestorationService.bowReady(probe.player),
                "eighty raw ticks become forty event ticks and must complete the first true native preparation");
            probe.energyEquals(energy, "native event-domain preparation must not spend restoration energy");
            helper.assertTrue(probe.fire(2).size() == 1,
                "the next two-tick release must restore event charge after the modifier, not merely set raw remaining time");
            probe.energyEquals(energy - Balance.BOW_COST, "Stop and ArrowLoose together must charge only one restoration payment");
        }
        helper.succeed();
    }

    /** These registrations exist only in the opt-in test mod source set, never the release JAR. */
    @EventBusSubscriber(modid = "conceptpowers", bus = EventBusSubscriber.Bus.MOD)
    public static final class TestItems {
        private static DelegateBow delegate;
        private static AuthoritativeBow authoritative, dynamic, toggleBoundary;
        private static CosmeticBow cosmetic;
        private static StateOnlyRegistryBow registryState;
        private static EventDomainBow eventDomain;
        private static SecondaryStageBow secondary;

        @SubscribeEvent public static void register(RegisterEvent event) {
            event.register(Registries.ITEM, registration -> {
                registration.register(id("delegate"), delegate = new DelegateBow());
                registration.register(id("state"), authoritative = new AuthoritativeBow());
                registration.register(id("dynamic"), dynamic = new AuthoritativeBow());
                registration.register(id("toggle"), toggleBoundary = new AuthoritativeBow());
                registration.register(id("cosmetic"), cosmetic = new CosmeticBow());
                registration.register(id("registry_state"), registryState = new StateOnlyRegistryBow());
                registration.register(id("event_domain"), eventDomain = new EventDomainBow());
                registration.register(id("secondary"), secondary = new SecondaryStageBow());
                // The fixture author confirms that these families' predicates are their final
                // charge state and that native use time is their only preparation state.
                NativeWeaponCharge.registerPublicFamily(AuthoritativeBow.class);
                NativeWeaponCharge.registerPublicFamily(StateOnlyRegistryBow.class);
                NativeWeaponCharge.registerPublicFamily(EventDomainBow.class);
            });
        }
        private static ResourceLocation id(String suffix) {
            return ResourceLocation.fromNamespaceAndPath("conceptpowers", "test_charge_" + suffix);
        }
    }

    /** A real third-party-style event modifier, preceding restoration's LOWEST-priority handler. */
    @EventBusSubscriber(modid = "conceptpowers")
    public static final class TestGameEvents {
        @SubscribeEvent public static void modifyEventCharge(ArrowLooseEvent event) {
            if (event.getBow().getItem() == TestItems.eventDomain && event.getCharge() >= 0)
                event.setCharge(event.getCharge() / 2);
        }
    }

    public static final class DelegateBow extends BowItem {
        public DelegateBow() { super(new Item.Properties().durability(128)); }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            super.releaseUsing(stack, level, user, remaining);
        }
    }

    public static final class AuthoritativeBow extends BowItem {
        public int requiredTicks = 40;
        public AuthoritativeBow() { super(new Item.Properties().durability(128)); }
        public int getFullDrawTicks(ItemStack stack, LivingEntity user) { return requiredTicks; }
        public boolean isFullyDrawn(ItemStack stack, LivingEntity user, int elapsed) {
            return elapsed >= getFullDrawTicks(stack, user);
        }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            if (isFullyDrawn(stack, user, elapsed)) spawn(level, user);
        }
    }

    public static final class CosmeticBow extends BowItem {
        public CosmeticBow() { super(new Item.Properties().durability(128)); }
        public int getFullDrawTicks(ItemStack stack, LivingEntity user) { return 40; }
        public boolean isFullyDrawn(ItemStack stack, LivingEntity user, int elapsed) { return elapsed >= 40; }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            user.getPersistentData().putInt("chargeTestNativeRemaining", remaining);
            spawn(level, user);
        }
    }

    public static final class StateOnlyRegistryBow extends BowItem {
        public StateOnlyRegistryBow() { super(new Item.Properties().durability(128)); }
        public boolean isFullyCharged(ItemStack stack, HolderLookup.Provider provider, int elapsed) {
            return provider != null && elapsed >= 37;
        }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            if (!isFullyCharged(stack, user.registryAccess(), elapsed)) return;
            spawn(level, user);
        }
    }

    public static final class EventDomainBow extends BowItem {
        public EventDomainBow() { super(new Item.Properties().durability(128)); }
        public int getFullDrawTicks(ItemStack stack, LivingEntity user) { return 40; }
        public boolean isFullyDrawn(ItemStack stack, LivingEntity user, int elapsed) {
            return elapsed >= getFullDrawTicks(stack, user);
        }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            if (!(user instanceof net.minecraft.world.entity.player.Player player)) return;
            int elapsed = getUseDuration(stack, user) - remaining;
            elapsed = EventHooks.onArrowLoose(stack, level, player, elapsed, true);
            if (elapsed < 0) return;
            if (isFullyDrawn(stack, user, elapsed)) spawn(level, user);
        }
    }

    /** Deliberately does not opt into the shared-family contract: the public predicate is incomplete. */
    public static final class SecondaryStageBow extends BowItem {
        public boolean independentReady;
        public SecondaryStageBow() { super(new Item.Properties().durability(128)); }
        public int getFullDrawTicks(ItemStack stack, LivingEntity user) { return 40; }
        public boolean isFullyDrawn(ItemStack stack, LivingEntity user, int elapsed) {
            return elapsed >= getFullDrawTicks(stack, user);
        }
        @Override public void releaseUsing(ItemStack stack, Level level, LivingEntity user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            if (!isFullyDrawn(stack, user, elapsed)) return;
            if (!independentReady) return;
            spawn(level, user);
        }
    }

    private static void spawn(Level level, LivingEntity user) {
        if (level.isClientSide()) return;
        Snowball projectile = new Snowball(EntityType.SNOWBALL, level);
        projectile.setOwner(user);
        projectile.setPos(user.getEyePosition().add(0, 0, 1));
        projectile.setNoGravity(true);
        level.addFreshEntity(projectile);
    }

    private static final class Probe implements AutoCloseable {
        private final GameTestHelper helper;
        private final ServerPlayer player;
        private final ItemStack weapon;
        private int elapsed;

        private Probe(GameTestHelper helper, Item item, boolean enable) {
            this.helper = helper;
            helper.assertTrue(item != null, "the opt-in fixture bow must be registered on the mod event bus");
            weapon = new ItemStack(item);
            player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "charge-test"));
            player.setPos(helper.absoluteVec(new Vec3(3, 2, 3)));
            player.setNoGravity(true);
            player.setInvulnerable(true);
            player.setDeltaMovement(Vec3.ZERO);
            player.setYRot(0);
            player.setXRot(0);
            player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARROW, 64));
            CompoundTag state = State.of(player).tag();
            state.putInt("power", Power.RESTORATION.ordinal());
            state.putBoolean("attackRestore", false);
            state.putDouble("energy", 100);
            RestorationService.tick(player);
            if (enable) RestorationService.toggleAttack(player);
        }

        private double energy() { return State.of(player).energy(); }
        private void energyEquals(double expected, String message) {
            helper.assertTrue(Math.abs(energy() - expected) < 1e-7, message);
        }
        private void equip(ItemStack item) {
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, item);
            RestorationService.tick(player);
        }
        private void begin() {
            helper.assertFalse(player.isUsingItem(), "the previous native use must have ended");
            weapon.use(helper.getLevel(), player, InteractionHand.MAIN_HAND);
            helper.assertTrue(player.isUsingItem() && player.getUseItem() == weapon,
                "real BowItem.use must install the actual stack and emit its native Start event");
            elapsed = 0;
        }
        private void advanceTo(int target) {
            // FakePlayer is not added to the world's tick list. Advance the real native counter
            // and dispatch the same Tick events, retaining modifications made by other listeners.
            while (elapsed < target) {
                sampleAt(elapsed + 1);
            }
        }
        private void sampleAt(int target) {
            helper.assertTrue(target >= elapsed, "native observation samples must progress within the same use");
            elapsed = target;
            player.useItemRemaining = weapon.getUseDuration(player) - elapsed;
            var event = new LivingEntityUseItemEvent.Tick(player, weapon, player.getUseItemRemainingTicks());
            NeoForge.EVENT_BUS.post(event);
            player.useItemRemaining = event.getDuration();
        }
        private List<Projectile> release() {
            Set<UUID> before = new HashSet<>();
            owned().forEach(projectile -> before.add(projectile.getUUID()));
            // This invokes real Stop, ItemStack.releaseUsing and, for DelegateBow, ArrowLoose.
            player.releaseUsingItem();
            helper.assertFalse(player.isUsingItem(), "native release must stop using the weapon");
            List<Projectile> created = owned().stream().filter(projectile -> !before.contains(projectile.getUUID())).toList();
            created.forEach(projectile -> {
                projectile.setNoGravity(true);
                projectile.setDeltaMovement(Vec3.ZERO);
            });
            return created;
        }
        private List<Projectile> fire(int ticks) {
            begin();
            advanceTo(ticks);
            return release();
        }
        private List<Projectile> owned() {
            return helper.getLevel().getEntitiesOfClass(Projectile.class, helper.getBounds().inflate(8),
                projectile -> projectile.getOwner() == player);
        }
        @Override public void close() {
            player.stopUsingItem();
            State.of(player).tag().putInt("power", Power.NONE.ordinal());
            RestorationService.tick(player);
            ShotVolley.invalidate(player);
            owned().forEach(Projectile::discard);
            player.discard();
        }
    }
}
