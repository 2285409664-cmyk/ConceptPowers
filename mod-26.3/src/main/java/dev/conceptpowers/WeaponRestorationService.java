package dev.conceptpowers;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;

/** Equipment observations, native weapon events and paid cooldown restoration. */
public final class WeaponRestorationService {
    private static final String ATTACK = "attackRestore";
    private static final Map<UUID, Preparation> PREPARATION = new HashMap<>();

    static void clearServerState() {
        PREPARATION.clear();
    }

    static void clear(UUID playerId) {
        PREPARATION.remove(playerId);
    }

    public static void toggleAttack(ServerPlayer player) {
        if (!RestorationService.enabled(player)) return;
        CompoundTag tag = State.of(player).tag();
        boolean value = !tag.getBooleanOr(ATTACK, false);
        tag.putBoolean(ATTACK, value);
        updatePreparation(player);
        RootServices.msg(player, value
            ? "message.conceptpowers.restoration.weapon_on"
            : "message.conceptpowers.restoration.weapon_off");
    }

    private static Preparation updatePreparation(ServerPlayer player) {
        Preparation prep = PREPARATION.computeIfAbsent(player.getUUID(), ignored -> new Preparation());
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        int slot = player.getInventory().getSelectedSlot();
        boolean offhandBowChanged = prep.off != off
            && (NativeWeaponCharge.resolve(prep.off, player).isPresent()
                || NativeWeaponCharge.resolve(off, player).isPresent());
        boolean toggled = prep.gate.setEnabled(State.of(player).tag().getBooleanOr(ATTACK, false));
        if (prep.main != main || offhandBowChanged || prep.slot != slot) {
            prep.main = main;
            prep.slot = slot;
            prep.gate.invalidate();
            toggled = true;
        }
        if (toggled) {
            prep.useItem = null;
            prep.useProfile = null;
            prep.pendingLoad = null;
            prep.readyWeapon = null;
            prep.useCharge = prep.readyCharge = null;
            prep.resetAfterAttack = false;
            player.resetAttackStrengthTicker();
        }
        prep.off = off;
        return prep;
    }

    public static void tick(ServerPlayer player) {
        if (!RestorationService.enabled(player)) {
            PREPARATION.remove(player.getUUID());
            return;
        }
        Preparation prep = updatePreparation(player);
        if (prep.pendingLoad != null) {
            // Stop runs before native releaseUsing; observe actual loaded ammunition afterwards.
            if (prep.pendingLoadEpoch == prep.gate.epoch() && CrossbowItem.isCharged(prep.pendingLoad)
                && prep.useCharge != null && !prep.useCharge.wasRestored()
                && prep.gate.finishNaturalUse(true)) {
                prep.readyWeapon = prep.pendingLoad;
                prep.readyCharge = prep.useCharge;
                Net.sync(player);
            }
            prep.pendingLoad = null;
            prep.gate.endUse();
            prep.useItem = null;
            prep.useProfile = null;
            prep.useCharge = null;
        }
        if (prep.resetAfterAttack && State.of(player).tag().getBooleanOr(ATTACK, false)) {
            player.attackStrengthTicker = 1_000_000;
            prep.resetAfterAttack = false;
        }
    }

    /** Read the last observed preparation. Only gameplay events and ticks may advance its epoch. */
    static WeaponReadiness view(ServerPlayer player) {
        Preparation prep = RestorationService.enabled(player) ? PREPARATION.get(player.getUUID()) : null;
        if (prep == null) return WeaponReadiness.empty(0);
        long epoch = prep.gate.epoch();
        // Between an equipment change and its next observation, never advertise the old weapon.
        if (prep.main != player.getMainHandItem() || prep.off != player.getOffhandItem()
            || prep.slot != player.getInventory().getSelectedSlot()
            || prep.gate.enabled() != State.of(player).tag().getBooleanOr(ATTACK, false)) return WeaponReadiness.empty(epoch);
        NativeWeaponCharge.Session charge = prep.useCharge != null ? prep.useCharge : prep.readyCharge;
        ItemStack weapon = prep.useItem != null ? prep.useItem : prep.readyWeapon;
        String id = weapon == null || weapon.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(weapon.getItem()).toString();
        boolean canRestore = currentDrawMayRestore(player, prep);
        return new WeaponReadiness(epoch, prep.gate.rangedReady(), prep.gate.meleeReady(),
            charge == null ? -1 : charge.fullTicks(), id, canRestore,
            canRestore ? prep.previewCost : 0,
            canRestore && prep.gate.restoredUse() ? prep.previewId : 0);
    }

    private static boolean currentDrawMayRestore(ServerPlayer player, Preparation prep) {
        return prep.useItem != null && prep.useItem == player.getUseItem() && prep.gate.mayRestoreUse();
    }

    static void requestDrawPreview(ServerPlayer player, int id) {
        if (id <= 0 || !RestorationService.enabled(player)) return;
        Preparation prep = updatePreparation(player);
        if (currentDrawMayRestore(player, prep) && prep.useProfile.mode() == NativeWeaponCharge.Mode.LOAD
            && prep.previewId == 0) {
            prep.previewId = id;
            Net.sync(player);
        }
    }

    private static double drawCost(ServerPlayer player, Preparation prep) {
        return Balance.BOW_COST * RangedCompatibility.volleySize(player, prep.useItem);
    }

    /** Vanilla reports an empty left-click only on the client; the shared action packet invokes this. */
    public static void emptySwing(ServerPlayer player) {
        if (!RestorationService.enabled(player)) return;
        Preparation prep = updatePreparation(player);
        if (prep.gate.meleeAttack(player.getAttackStrengthScale(0.5F) >= 1) && resetMelee(player, prep)) return;
        // Match the ordinary empty-swing cooldown if no paid restoration was performed.
        player.resetAttackStrengthTicker();
    }

    private static boolean resetMelee(ServerPlayer player, Preparation prep) {
        if (!attackPay(player, Balance.MELEE_COST)) return false;
        player.attackStrengthTicker = 1_000_000;
        prep.resetAfterAttack = true;
        CompoundTag tag = State.of(player).tag();
        tag.putLong("meleeResetCounter", tag.getLongOr("meleeResetCounter", 0L) + 1);
        Net.sync(player);
        return true;
    }

    static void melee(ServerPlayer player) {
        Preparation prep = updatePreparation(player);
        if (prep.gate.meleeAttack(player.getAttackStrengthScale(0.5F) >= 1)) resetMelee(player, prep);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void weaponUseStart(LivingEntityUseItemEvent.Start event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !RestorationService.enabled(player)) return;
        Preparation prep = updatePreparation(player);
        // Start fires before LivingEntity installs getUseItem(); use the actual event stack.
        ItemStack weapon = event.getItem();
        NativeWeaponCharge.Profile profile = NativeWeaponCharge.resolve(weapon, player).orElse(null);
        prep.gate.endUse();
        prep.useItem = null;
        prep.useProfile = null;
        prep.pendingLoad = null;
        prep.useCharge = null;
        if (profile == null || event.getDuration() <= 0) return;
        // A ready main-hand bow does not prepare a second bow in the other hand.
        if (prep.readyWeapon != null && prep.readyWeapon != weapon) {
            prep.gate.invalidate();
            prep.readyWeapon = null;
            prep.useCharge = prep.readyCharge = null;
            prep.resetAfterAttack = false;
            player.resetAttackStrengthTicker();
        }
        prep.useItem = weapon;
        prep.useProfile = profile;
        prep.useCharge = NativeWeaponCharge.begin(profile, prep.readyCharge);
        prep.useSynced = false;
        prep.previewId = 0;
        prep.gate.beginUse();
        if (prep.gate.mayRestoreUse()) prep.previewCost = drawCost(player, prep);
        Net.sync(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void weaponUseTick(LivingEntityUseItemEvent.Tick event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !RestorationService.enabled(player)) return;
        Preparation prep = updatePreparation(player);
        if (!matchesUse(prep, event.getItem())) return;
        observeUse(player, prep, event.getItem(), event.getItem().getUseDuration(player) - event.getDuration());
        if (prep.gate.needsRestore()) prep.previewCost = drawCost(player, prep);
        if (!prep.useSynced) {
            prep.useSynced = true;
            Net.sync(player);
        }
        if (!prep.gate.needsRestore() || prep.useCharge.fullTicks() <= 0
            || prep.useProfile.mode() != NativeWeaponCharge.Mode.LOAD || event.getDuration() <= 0) return;
        // Loading and firing are different uses. One restoration payment per loading session.
        if (restorePreparedUse(player, prep, event.getItem())) event.setDuration(player.getUseItemRemainingTicks());
    }

    private static void observeUse(ServerPlayer player, Preparation prep, ItemStack weapon, int elapsed) {
        if (prep.useCharge == null || prep.useCharge.wasRestored()) return;
        int old = prep.useCharge.fullTicks();
        prep.useCharge.observe(weapon, player, elapsed);
        if (prep.gate.mayRestoreUse() && !prep.useCharge.sameRule(prep.readyCharge)) {
            // Changed attributes, charge stage or an unreadable interface require a new natural preparation.
            prep.gate.invalidate(); prep.gate.beginUse();
            prep.readyCharge = null; prep.readyWeapon = null;
            prep.resetAfterAttack = false; player.resetAttackStrengthTicker();
            prep.useSynced = false;
        }
        if (old != prep.useCharge.fullTicks()) prep.useSynced = false;
    }

    private static boolean restorePreparedUse(ServerPlayer player, Preparation prep, ItemStack weapon) {
        double cost = drawCost(player, prep);
        if (State.of(player).energy() + 1e-7 < cost) { attackPay(player, cost); return false; }
        int before = player.getUseItemRemainingTicks();
        if (prep.useCharge == null || !prep.useCharge.restore(weapon, player)) return false;
        if (!attackPay(player, cost)) { player.useItemRemaining = before; return false; }
        prep.previewCost = cost; // Keep the actual price for this paid load, even with zero energy left.
        prep.gate.markRestored();
        Net.sync(player);
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void bow(ArrowLooseEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !RestorationService.enabled(player)
            || !event.hasAmmo() || event.getCharge() < 0) return;
        Preparation prep = updatePreparation(player);
        if (!matchesUse(prep, event.getBow()) || !prep.useProfile.arrowLoose()
            || prep.useProfile.mode() != NativeWeaponCharge.Mode.RELEASE) return;
        if (prepareWeaponRelease(player, prep, event.getBow(), event.getCharge()))
            event.setCharge(Math.max(prep.useCharge.fullTicks(), event.getCharge()));
        endUse(prep);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void bowWithoutArrowEvent(LivingEntityUseItemEvent.Stop event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !RestorationService.enabled(player)) return;
        Preparation prep = updatePreparation(player);
        if (!matchesUse(prep, event.getItem())) return;
        NativeWeaponCharge.Profile profile = prep.useProfile;
        // ArrowLoose runs inside native releaseUsing after Stop; it owns that release's payment.
        if (profile.mode() == NativeWeaponCharge.Mode.RELEASE && profile.arrowLoose()) return;
        int elapsed = event.getItem().getUseDuration(player) - event.getDuration();
        observeUse(player, prep, event.getItem(), elapsed);
        if (profile.mode() == NativeWeaponCharge.Mode.LOAD) {
            if (!prep.gate.mayRestoreUse() && prep.gate.eligibleUse()
                && prep.useCharge.fullyPrepared(event.getItem(), player, elapsed)) {
                prep.pendingLoad = event.getItem();
                prep.pendingLoadEpoch = prep.gate.epoch();
                return;
            }
            // A press and release between ticks may still need its one paid native preparation.
            if (prep.gate.needsRestore()) prepareWeaponRelease(player, prep, event.getItem(), elapsed);
        } else {
            prepareWeaponRelease(player, prep, event.getItem(), elapsed);
        }
        endUse(prep);
    }

    private static boolean matchesUse(Preparation prep, ItemStack weapon) {
        return prep.useItem == weapon && prep.useProfile != null && prep.gate.eligibleUse();
    }

    private static void endUse(Preparation prep) {
        prep.gate.endUse();
        prep.useItem = null;
        prep.useProfile = null;
        prep.useCharge = null;
    }

    private static boolean prepareWeaponRelease(ServerPlayer player, Preparation prep, ItemStack weapon, int elapsed) {
        NativeWeaponCharge.Profile profile = prep.useProfile;
        if (profile == null || !prep.gate.eligibleUse()) return false;
        observeUse(player, prep, weapon, elapsed);
        if (prep.gate.needsRestore()) return restorePreparedUse(player, prep, weapon);
        if (prep.gate.finishNaturalUse(!prep.useCharge.wasRestored() && prep.useCharge.fullyPrepared(weapon, player, elapsed))) {
            prep.readyWeapon = weapon;
            prep.readyCharge = prep.useCharge;
            Net.sync(player);
        }
        return prep.gate.restoredUse();
    }

    private static boolean attackPay(ServerPlayer player, double cost) {
        if (State.of(player).spend(cost)) return true;
        State.of(player).tag().putBoolean(ATTACK, false);
        updatePreparation(player);
        RootServices.msg(player, "message.conceptpowers.restoration.weapon_depleted");
        Net.sync(player);
        return false;
    }

    private static final class Preparation {
        private ItemStack main;
        private ItemStack off;
        private int slot = -1;
        private final WeaponPreparation gate = new WeaponPreparation();
        private ItemStack useItem;
        private NativeWeaponCharge.Profile useProfile;
        private NativeWeaponCharge.Session useCharge, readyCharge;
        private boolean useSynced;
        private int previewId;
        private double previewCost;
        private ItemStack readyWeapon;
        private ItemStack pendingLoad;
        private long pendingLoadEpoch;
        private boolean resetAfterAttack;
    }
}
