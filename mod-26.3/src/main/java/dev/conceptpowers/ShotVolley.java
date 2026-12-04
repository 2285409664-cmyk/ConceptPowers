package dev.conceptpowers;

import net.minecraft.core.UUIDUtil;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.minecraft.util.TriState;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * A wrapped item or spell call identifies its own projectiles even when they spawn at the target.
 * Outside that call, attribution requires a nearby launch and an unambiguous action window.
 */
public final class ShotVolley {
    private static final int MAX_CANDIDATES = 4096, MAX_OWNER_CANDIDATES = 8;
    private static final double SOURCE_RADIUS_SQUARED = 16;
    private static final Map<UUID, Context> ACTIVE = new HashMap<>();
    private static final Map<UUID, Candidate> CANDIDATES = new LinkedHashMap<>();
    private static final DelayedShotGuard RETIRED = new DelayedShotGuard();
    private static final ThreadLocal<Deque<Source>> SOURCES = ThreadLocal.withInitial(ArrayDeque::new);
    private static long serial;
    private static EntityTickEvent.Pre ticking;
    private static final class Source {
        final ServerPlayer owner;
        final ItemStack stack;
        Context context;
        final List<UUID> candidates = new ArrayList<>();
        List<EntityJoinLevelEvent> netheriteJoins;
        Source(ServerPlayer owner, ItemStack stack) {
            this.owner = owner;
            this.stack = stack;
            bind(ACTIVE.get(owner.getUUID()));
        }
        void bind(Context action) {
            if (action != null && action.owner == owner && action.source == stack) context = action;
        }
    }
    private record BirthSource(Context context, Vec3 origin, Source exact) {
        boolean acceptsPosition(Projectile projectile) {
            return exact != null || projectile.position().distanceToSqr(origin) <= SOURCE_RADIUS_SQUARED;
        }
    }
    private record Candidate(Projectile projectile, EntityJoinLevelEvent join, long born, List<BirthSource> sources) {}

    public interface SourceScope extends AutoCloseable { @Override void close(); }

    /** Wrapped native item calls supply an actual invocation boundary, not a same-tick guess. */
    public static SourceScope enterSource(ItemStack stack, LivingEntity user) {
        if (!(user instanceof ServerPlayer player)) return () -> {};
        Source source = new Source(player, stack);
        Deque<Source> scopes = SOURCES.get(); scopes.push(source);
        return () -> {
            try {
                // Finalize after native shoot/setOwner, before a second click can replace this action.
                for (UUID id : source.candidates) {
                    Candidate candidate = CANDIDATES.get(id);
                    if (candidate != null) resolve(candidate.projectile, false);
                }
                if (source.netheriteJoins != null && source.netheriteJoins.size() > 1) {
                    List<UUID> members = new ArrayList<>();
                    for (var join : source.netheriteJoins) {
                        var arrow = (NetheriteArrowEntity) join.getEntity();
                        if (!join.isCanceled() && arrow.isAlive() && arrow.getOwner() == player)
                            members.add(arrow.getUUID());
                    }
                    UUID lastSpawn = source.netheriteJoins.get(source.netheriteJoins.size() - 1).getEntity().getUUID();
                    ExplosionService.rememberNetheriteVolley(player, members, lastSpawn);
                }
            } finally {
                scopes.removeFirstOccurrence(source);
                if (scopes.isEmpty()) SOURCES.remove();
            }
        };
    }
    private static Source sourceFor(Context context) {
        Source source = SOURCES.get().peek();
        return source != null && source.context == context ? source : null;
    }

    /** An ability snapshot belongs to this action, never to the player's next V press. */
    public static final class Context {
        private final ServerPlayer owner;
        private final Level level;
        private final ItemStack source, weapon;
        private final InteractionHand hand;
        private final int slot;
        private final VolleyWindow.Session window;
        private final List<Event> events = new ArrayList<>();
        private Power power;
        private int mode, strength;
        private boolean armed, using, committed;
        private CompoundTag record = new CompoundTag();
        private ChargedProjectileService.Charge charge;
        private Source looseSource;
        private Context(ServerPlayer owner, ItemStack source, Event event) {
            this.owner = owner; level = owner.level(); this.source = source;
            weapon = source.copy(); slot = owner.getInventory().getSelectedSlot();
            hand = source == owner.getOffhandItem() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            window = new VolleyWindow.Session(++serial, State.now(owner));
            events.add(event); capture();
        }
        private void capture() {
            if (committed) return;
            State state = State.of(owner); CompoundTag tag = state.tag();
            power = state.power(); mode = state.mode(); strength = state.strength();
            long now = State.now(owner);
            armed = switch (power) {
                case EXPLOSION -> ExplosionService.hasContactPreparation(state, now);
                case MOMENTUM -> tag.getBooleanOr("pendingImpulse", false) && tag.getLongOr("pendingImpulseUntil", 0L) >= now;
                case RESTORATION -> tag.getCompound("restorePending").isPresent()
                    && tag.getCompoundOrEmpty("restorePending").getLongOr("expires", 0L) > now;
                default -> false;
            };
            record = power == Power.RESTORATION && armed ? tag.getCompoundOrEmpty("restorePending").copy() : new CompoundTag();
        }
        public Power power() { return power; }
        public int mode() { return mode; }
        public int strength() { return strength; }
        public ItemStack weapon() { return weapon; }
        public CompoundTag recordPayload() { return record.copy(); }
        public ChargedProjectileService.Charge charge() { return charge; }
        public boolean firstMember() { return window.size() == 1; }
        public void close() { window.close(); }
        public boolean claim(Projectile projectile, String channel) {
            return window.claim(projectile.getUUID(), channel, State.now(owner));
        }
        private boolean holdsSource(Source birthScope) {
            if (hand == InteractionHand.MAIN_HAND && slot != owner.getInventory().getSelectedSlot()) return false;
            ItemStack held = owner.getItemInHand(hand);
            if (held == source) return true;
            if (!held.isEmpty()) return false;
            // Some throws shrink the stack to zero. A survival trident instead removes
            // the entire stack after spawning. Accept that empty hand only while
            // finalizing a projectile born in the very same native call.
            return source.isEmpty() || birthScope != null && birthScope == sourceFor(this);
        }
        private boolean permitted() {
            for (Event event : events) {
                if (event instanceof ICancellableEvent cancelled && cancelled.isCanceled()) return false;
                if (event instanceof PlayerInteractEvent.RightClickBlock click && click.getUseItem() == TriState.FALSE) return false;
                if (event instanceof PlayerInteractEvent.LeftClickBlock click && click.getUseItem() == TriState.FALSE) return false;
                if (event instanceof ArrowLooseEvent loose && (!loose.hasAmmo() || loose.getCharge() < 0)) return false;
            }
            return true;
        }
        private boolean valid() {
            return valid(null);
        }
        private boolean valid(Source birthScope) {
            return ACTIVE.get(owner.getUUID()) == this && owner.isAlive() && !owner.isSpectator()
                && owner.level() == level && holdsSource(birthScope) && State.of(owner).power() == power
                && permitted() && window.valid(State.now(owner));
        }
        private boolean available() {
            if (!armed) return false;
            if (committed) return true;
            State state = State.of(owner); CompoundTag tag = state.tag(); long now = State.now(owner);
            return switch (power) {
                case EXPLOSION -> ExplosionService.hasContactPreparation(state, now);
                case MOMENTUM -> tag.getBooleanOr("pendingImpulse", false) && tag.getLongOr("pendingImpulseUntil", 0L) >= now;
                case RESTORATION -> tag.getCompound("restorePending").isPresent()
                    && record.equals(tag.getCompoundOrEmpty("restorePending")) && record.getLongOr("expires", 0L) > now;
                default -> false;
            };
        }
        private void commit() {
            if (committed) return;
            CompoundTag tag = State.of(owner).tag();
            switch (power) {
                case EXPLOSION -> tag.remove("blastPendingUntil");
                case MOMENTUM -> tag.putBoolean("pendingImpulse", false);
                case RESTORATION -> tag.remove("restorePending");
                default -> { }
            }
            committed = true;
        }
        private void release(Event event) {
            if (!events.contains(event)) events.add(event);
            using = false;
            // Stop -> ArrowLoose is one action; duplicate notifications cannot extend it.
            if (!window.released()) { capture(); window.release(State.now(owner)); }
        }
    }

    public static void invalidate(ServerPlayer player) {
        Context old = ACTIVE.remove(player.getUUID());
        if (old != null) {
            // A not-yet-born callback can outlive even an unempowered previous action.
            RETIRED.retire(player.getUUID(), old.window.expiresAt());
            old.close();
        }
    }
    private static Context begin(ServerPlayer player, ItemStack stack, Event event) {
        invalidate(player);
        if (stack.isEmpty() || !player.isAlive() || player.isSpectator()) return null;
        Context context = new Context(player, stack, event);
        ACTIVE.put(player.getUUID(), context);
        // Some native calls (e.g. melee and spell casts) open before their action event.
        Source scope = SOURCES.get().peek();
        if (scope != null) scope.bind(context);
        return context;
    }
    private static Context current(ServerPlayer player) {
        Context context = ACTIVE.get(player.getUUID());
        return context != null && context.valid() ? context : null;
    }
    /** A framework calls this at its real cast boundary, without enumerating individual weapons. */
    public static void beginExternal(ServerPlayer player, ItemStack source, Event event) {
        Context context = current(player);
        // The cast may complete a right-click/use already tracked during its preparation.
        if (context == null || context.source != source || context.committed || context.window.released())
            context = begin(player, source, event);
        if (context != null) context.release(event);
    }
    public static void setCharge(ServerPlayer player, ChargedProjectileService.Charge charge) {
        Context context = current(player);
        if (context != null && !context.committed && context.armed && context.power == Power.MOMENTUM)
            context.charge = charge;
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void start(LivingEntityUseItemEvent.Start event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (NativeWeaponCharge.isLoadWeapon(event.getItem(), player)) {
            invalidate(player); return;
        }
        Context context = current(player);
        if (context == null || context.committed || context.source != event.getItem() || context.window.startTick() != State.now(player))
            context = begin(player, event.getItem(), event);
        else context.events.add(event);
        if (context != null) context.using = true;
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void useTick(LivingEntityUseItemEvent.Tick event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Context context = current(player);
        if (context != null && context.using && context.source == event.getItem()) context.window.refresh(State.now(player));
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void stop(LivingEntityUseItemEvent.Stop event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (NativeWeaponCharge.isLoadWeapon(event.getItem(), player)) {
            invalidate(player); return;
        }
        Context context = current(player);
        if (context == null || context.source != event.getItem() || context.window.released())
            context = begin(player, event.getItem(), event);
        if (context != null) context.release(event);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void finish(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Context context = current(player);
        // Finish follows finishUsingItem; Start already reserved synchronous spawn candidates.
        if (context != null && context.using && context.weapon.getItem() == event.getItem().getItem()) context.release(event);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void loose(ArrowLooseEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!event.hasAmmo() || event.getCharge() < 0) { invalidate(player); return; }
        Context context = current(player);
        Source scope = context == null ? null : sourceFor(context);
        boolean notified = context != null && context.events.stream().anyMatch(e -> e instanceof ArrowLooseEvent);
        if (context == null || context.source != event.getBow()
                || (context.committed || notified) && (scope == null || context.looseSource != scope))
            context = begin(player, event.getBow(), event);
        if (context != null) { context.release(event); context.looseSource = sourceFor(context); }
    }
    private static void interaction(ServerPlayer player, ItemStack stack, Event event, boolean right) {
        if (right && NativeWeaponCharge.isLoadWeapon(stack, player)
                && stack.getItem() instanceof CrossbowItem && !CrossbowItem.isCharged(stack)) { invalidate(player); return; }
        Context context = current(player);
        if (event instanceof PlayerInteractEvent.RightClickItem && context != null && !context.committed
                && context.source == stack && context.window.startTick() == State.now(player)
                && context.events.stream().noneMatch(e -> e instanceof PlayerInteractEvent.RightClickItem)
                && !context.events.isEmpty() && context.events.getLast() instanceof PlayerInteractEvent.RightClickBlock) {
            context.events.add(event); return;
        }
        begin(player, stack, event);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void rightClick(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player) interaction(player, event.getItemStack(), event, true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void rightBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player) interaction(player, event.getItemStack(), event, true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void attack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) interaction(player, player.getWeaponItem(), event, false);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void leftBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getAction() == PlayerInteractEvent.LeftClickBlock.Action.START)
            interaction(player, event.getItemStack(), event, false);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void join(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || event.getLevel().isClientSide() || event.isCanceled()
                || !(event.getEntity() instanceof Projectile projectile) || projectile.tickCount != 0) return;
        if (ticking != null && !ticking.isCanceled() && ticking.getEntity() instanceof Projectile) return;
        // Native item calls delimit even an unprimed crossbow volley. Same-tick clicks are separate sources.
        Source source = SOURCES.get().peek();
        Entity owner = projectile.getOwner();
        if (projectile instanceof NetheriteArrowEntity && source != null && source.owner == owner) {
            if (source.netheriteJoins == null) source.netheriteJoins = new ArrayList<>();
            if (source.netheriteJoins.size() < VolleyWindow.MAX_PROJECTILES) source.netheriteJoins.add(event);
        }
        if (CANDIDATES.size() >= MAX_CANDIDATES) return;
        List<BirthSource> sources = new ArrayList<>();
        if (source != null) {
            // Never let a different player's window claim a spawn inside this call,
            // including when the mod assigns the real owner after adding the projectile.
            if (owner != null && owner != source.owner) return;
            addSource(sources, source.context, projectile, source);
        } else if (owner instanceof ServerPlayer player) {
            addSource(sources, ACTIVE.get(player.getUUID()), projectile, null);
        } else if (owner == null) {
            // Freeze references and the shooter's position at birth, never at a later V/shot.
            for (Context context : ACTIVE.values()) {
                addSource(sources, context, projectile, null);
                if (sources.size() > MAX_OWNER_CANDIDATES) return;
            }
        }
        if (sources.isEmpty()) return;
        var candidate = new Candidate(projectile, event, event.getLevel().getServer().overworld().getGameTime(), List.copyOf(sources));
        if (CANDIDATES.putIfAbsent(projectile.getUUID(), candidate) == null && source != null)
            source.candidates.add(projectile.getUUID());
    }
    private static void addSource(List<BirthSource> sources, Context context, Projectile projectile, Source exact) {
        if (context == null || context.level != projectile.level() || !context.armed
                || !context.valid(exact) || !context.available()) return;
        if (exact == null && RETIRED.ambiguous(context.owner.getUUID(), State.now(context.owner))) return;
        var birth = new BirthSource(context, context.owner.getEyePosition(), exact);
        // A known owner can be set before the mod places the projectile at its launch position.
        if (projectile.getOwner() != null || birth.acceptsPosition(projectile)) sources.add(birth);
    }
    private static void resolve(Projectile projectile, boolean firstTick) {
        Candidate candidate = CANDIDATES.get(projectile.getUUID());
        if (candidate == null) return;
        long now = projectile.level().getServer().overworld().getGameTime();
        if (candidate.join.isCanceled() || projectile.isRemoved() || projectile.tickCount > 1 || now > candidate.born + 2) {
            CANDIDATES.remove(projectile.getUUID()); return;
        }
        if (!(projectile.getOwner() instanceof ServerPlayer player)) {
            if (firstTick) CANDIDATES.remove(projectile.getUUID());
            return;
        }
        CANDIDATES.remove(projectile.getUUID());
        for (BirthSource birth : candidate.sources) {
            Context context = birth.context;
            if (context.owner != player || context.level != projectile.level() || !context.valid(birth.exact) || !context.available()
                    || !birth.acceptsPosition(projectile)
                    || !RangedCompatibility.matchesShot(projectile, context.weapon)) continue;
            if (!context.window.admit(projectile.getUUID(), State.now(player))) return;
            context.commit(); State.of(player).tag().store("lastProjectile", UUIDUtil.CODEC, projectile.getUUID());
            switch (context.power) {
                case EXPLOSION -> ExplosionService.attachLaunch(player, projectile, context);
                case MOMENTUM -> MomentumService.attachLaunch(player, projectile, context);
                case RESTORATION -> RestorationService.attachLaunch(player, projectile, context);
                default -> { }
            }
            return;
        }
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void beforeTick(EntityTickEvent.Pre event) {
        if (event.getEntity().level().isClientSide()) return;
        if (event.getEntity() instanceof Projectile projectile) resolve(projectile, true);
        ticking = event;
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void afterTick(EntityTickEvent.Post event) {
        if (event.getEntity().level().isClientSide()) return;
        if (ticking != null && ticking.getEntity() == event.getEntity()) ticking = null;
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void impact(ProjectileImpactEvent event) {
        if (!event.getProjectile().level().isClientSide()) resolve(event.getProjectile(), true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void playerTick(PlayerTickEvent.Pre event) {
        if (event.getEntity() instanceof ServerPlayer) ticking = null;
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void tickStart(ServerTickEvent.Pre event) { ticking = null; }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void tickEnd(ServerTickEvent.Post event) {
        ticking = null;
        RETIRED.expire(event.getServer().overworld().getGameTime());
        for (Candidate candidate : List.copyOf(CANDIDATES.values())) resolve(candidate.projectile, false);
        ACTIVE.entrySet().removeIf(entry -> {
            Context context = entry.getValue();
            if (!context.valid()) {
                RETIRED.retire(context.owner.getUUID(), context.window.expiresAt()); context.close(); return true;
            }
            if (context.using && (!context.owner.isUsingItem() || context.owner.getUseItem() != context.source)) {
                context.using = false; context.window.release(State.now(context.owner));
            }
            return false;
        });
    }
    @SubscribeEvent public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) invalidate(player);
    }
    @SubscribeEvent public void clone(PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer player) invalidate(player);
    }
    @SubscribeEvent public void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) invalidate(player);
    }
    @SubscribeEvent public void stopped(ServerStoppedEvent event) {
        ACTIVE.values().forEach(Context::close); ACTIVE.clear(); CANDIDATES.clear(); RETIRED.clear(); SOURCES.remove(); ticking = null;
    }
}
