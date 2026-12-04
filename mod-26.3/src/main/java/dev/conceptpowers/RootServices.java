package dev.conceptpowers;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerXpEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

public final class RootServices {
    private static void releaseCast(CompoundTag state) {
        state.putBoolean("castHeld", false);
        stopArrowRepeat(state);
    }

    private static void stopArrowRepeat(CompoundTag state) {
        state.remove("heldArrowId");
        state.remove("heldNetheriteVolley");
        state.remove("arrowRepeatAt");
    }

    private static void enforceSelfDestructRoute(ServerPlayer player, State state) {
        if (state.power() != Power.EXPLOSION || state.mode() != ExplosionMode.SELF_DESTRUCT) return;
        state.tag().putInt("route", 0);
        state.tag().remove("blastPendingUntil");
        ShotVolley.invalidate(player);
    }

    /** Input and projectile selections belong to the current player session/body. */
    private static void clearPendingActions(CompoundTag state) {
        releaseCast(state);
        state.putBoolean("attackRestore", false);
        state.remove("blastPendingUntil");
        state.remove("pendingImpulse");
        state.remove("pendingImpulseUntil");
        state.remove("restorePending");
        state.remove("lastProjectile");
        state.remove("netheriteVolley");
        state.remove("instantBlastVolley");
    }

    private static void setPower(ServerPlayer p,int id){
        RocketService.clear(p);
        ShotVolley.invalidate(p);
        MomentumService.cancelSelfLight(p);
        MomentumService.clearLightStep(p);
        var n=State.of(p).tag();
        n.putInt("power",id);n.putInt("mode",id==2?1:0);n.putInt("route",id==1?1:0);
        clearPendingActions(n);
        n.remove("records");
        n.remove("restoreTarget");n.remove("restoreTargetName");
    }
    public static void msg(ServerPlayer player, String key, Object... args) {
        player.sendOverlayMessage(Component.translatable(key, args));
    }
    public static boolean canBreak(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.level();
        return level.hasChunkAt(pos) && canBreak(level, player, pos, level.getBlockState(pos));
    }

    static boolean canBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState expected) {
        if (expected.isAir() || !canModify(level, player, pos, expected)) return false;
        if (NeoForge.EVENT_BUS.post(new BreakBlockEvent(level, pos, expected, player)).isCanceled()) return false;
        // A synchronous listener can replace the block or move the player into another world.
        return canModify(level, player, pos, expected);
    }

    private static boolean canModify(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState expected) {
        return player != null && player.level() == level && !player.isRemoved() && !player.isSpectator()
            && player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE
            && level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos)
            && level.mayInteract(player, pos) && level.getBlockState(pos) == expected;
    }

    public static void action(ServerPlayer p,int action,int value){
        if (!p.isAlive() || p.isSpectator()) {
            if (action == Net.CAST_OFF) releaseCast(State.of(p).tag());
            return;
        }
        State s=State.of(p);
        if(action==Net.ROCKET_RELEASE){RocketService.releaseRightClick(p);return;}
        if(action==Net.ROCKET_HOVER){RocketService.toggleHover(p);return;}
        if(action==Net.EMPTY_SWING){RestorationService.emptySwing(p);return;}
        if(action==Net.DRAW_PREVIEW){RestorationService.requestDrawPreview(p,value);return;}
        if(action==Net.CHOOSE){
            if(s.power()!=Power.NONE)return;
            setPower(p,Mth.clamp(value,1,3));
            Net.sync(p);return;
        }
        if(s.power()==Power.NONE){msg(p,"message.conceptpowers.choose", Component.keybind("key.conceptpowers.prepare"));return;}
        switch(action){
            case Net.CAST_ON -> {
                if (s.power() == Power.EXPLOSION && s.tag().getBooleanOr("castHeld", false)) return;
                s.tag().putBoolean("castHeld",true);
                switch(s.power()){
                    case EXPLOSION -> ExplosionService.cast(p);
                    case MOMENTUM -> MomentumService.cast(p);
                    case RESTORATION -> RestorationService.cast(p);
                }
            }
            case Net.CAST_OFF -> releaseCast(s.tag());
            case Net.LIGHT_MOVE -> MomentumService.moveSelfLight(p,value);
            case Net.LIGHT_CANCEL -> MomentumService.cancelSelfLight(p);
            case Net.PREPARE -> {
                ShotVolley.invalidate(p);
                switch(s.power()){
                    case EXPLOSION -> ExplosionService.prepare(p);
                    case MOMENTUM -> MomentumService.prepare(p);
                    case RESTORATION -> RestorationService.record(p);
                }
            }
            case Net.SECONDARY -> {
                switch(s.power()){
                    case EXPLOSION -> {s.tag().putBoolean("terrain",!s.tag().getBooleanOr("terrain", false));msg(p,s.tag().getBooleanOr("terrain", false) ? "message.conceptpowers.explosion.terrain_enabled" : "message.conceptpowers.explosion.terrain_disabled");}
                    case MOMENTUM -> MomentumService.brake(p);
                    case RESTORATION -> RestorationService.toggleAttack(p);
                }
            }
            case Net.MODE -> {
                MomentumService.cancelSelfLight(p);
                int mode=Mth.clamp(value,0,s.power()==Power.EXPLOSION?ExplosionMode.SELF_DESTRUCT:s.power()==Power.RESTORATION?2:1);
                if (s.power() == Power.EXPLOSION) {
                    // A held cast from the previous mode must get a key-up before it can self-destruct.
                    if (mode == ExplosionMode.SELF_DESTRUCT) stopArrowRepeat(s.tag());
                    else releaseCast(s.tag());
                }
                if(s.power()==Power.RESTORATION)RestorationService.setCategory(p,mode);
                else {
                    s.tag().putInt("mode",mode);
                    enforceSelfDestructRoute(p, s);
                }
            }
            case Net.STRENGTH -> {MomentumService.cancelSelfLight(p);s.tag().putInt("strength",Mth.clamp(value,0,s.tier()));}
            case Net.ROUTE -> {
                if (s.power() == Power.EXPLOSION && s.mode() == ExplosionMode.SELF_DESTRUCT) break;
                if (s.power() == Power.EXPLOSION) releaseCast(s.tag());
                MomentumService.cancelSelfLight(p);
                s.tag().putInt("route", Mth.clamp(value, 0, 2));
            }
        }
        Net.sync(p);
    }
    @SubscribeEvent public void tick(PlayerTickEvent.Post e){
        if(e.getEntity() instanceof ServerPlayer p){
            updateNockedArrow(p);
            State s=State.of(p);s.tick();
            if(p.isAlive() && !p.isSpectator()){
                ExplosionService.tick(p);MomentumService.tick(p);RestorationService.tick(p);RocketService.tick(p);
            } else {
                clearPendingActions(s.tag());
                ShotVolley.invalidate(p);
                ChargedProjectileService.clearDraws(p.getUUID());
                RestorationService.clearPreparation(p);
                RocketService.clear(p);
                MomentumService.cancelPlayerMotion(p);
            }
            if (p.tickCount % 20 == 0) MemoryBottleReturns.claim(p);
            Net.flush(p, p.tickCount % 5 == 0);
            ActionIntake.nextTick(p);
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public void xp(PlayerXpEvent.XpChange e){
        if(!e.isCanceled()&&e.getEntity() instanceof ServerPlayer p && e.getAmount()>0)State.of(p).addXp(e.getAmount());
    }
    @SubscribeEvent public void clone(PlayerEvent.Clone e){
        if(e.getEntity() instanceof ServerPlayer p){
            CompoundTag original = e.getOriginal().getPersistentData().getCompoundOrEmpty("conceptpowers");
            CompoundTag n = new CompoundTag();
            for (String key : original.keySet()) {
                if (!e.isWasDeath() || !key.equals("records")) n.put(key, original.get(key).copy());
            }
            clearPendingActions(n);
            if (e.isWasDeath()) {
                n.remove("restoreTarget");
                n.remove("restoreTargetName");
            }
            p.getPersistentData().put("conceptpowers",n);
            RocketService.clear(p);
        }
    }
    private final java.util.Set<ServerPlayer> nockedNetherite =
        java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private void updateNockedArrow(ServerPlayer player) {
        var weapon = player.getUseItem();
        boolean netherite = false;
        if (!weapon.isEmpty()) {
            var animation = weapon.getUseAnimation();
            boolean drawing = weapon.getItem() instanceof BowItem || weapon.getItem() instanceof CrossbowItem
                    || animation == ItemUseAnimation.BOW || animation == ItemUseAnimation.CROSSBOW;
            netherite = drawing && player.getProjectile(weapon).is(ModItems.NETHERITE_ARROW.get());
        }
        boolean changed = netherite ? nockedNetherite.add(player) : nockedNetherite.remove(player);
        if (changed) Net.bowAmmo(player, null, netherite);
    }

    @SubscribeEvent public void trackBow(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer archer
                && nockedNetherite.contains(archer)) Net.bowAmmo(archer, viewer, true);
    }

    @SubscribeEvent public void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            State state = State.of(p);
            releaseCast(state.tag());
            enforceSelfDestructRoute(p, state);
            MemoryBottleReturns.claim(p);
            Net.flush(p, true);
        }
    }
    @SubscribeEvent public void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            releaseCast(State.of(p).tag());
            RocketService.clear(p);
        }
    }
    @SubscribeEvent public void changedDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) releaseCast(State.of(p).tag());
    }
    @SubscribeEvent public void stopped(ServerStoppedEvent e) {
        ExplosionService.clearServerState();
        RestorationService.clearServerState();
        RocketService.clearServerState();
    }

    @SubscribeEvent public void commands(RegisterCommandsEvent e){
        e.getDispatcher().register(Commands.literal("conceptpowers").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
            .then(Commands.literal("power").then(Commands.argument("id",IntegerArgumentType.integer(0,3)).executes(c->{var p=c.getSource().getPlayerOrException();setPower(p,IntegerArgumentType.getInteger(c,"id"));Net.sync(p);return 1;})))
            .then(Commands.literal("tier").then(Commands.argument("level",IntegerArgumentType.integer(1,5)).executes(c->{var p=c.getSource().getPlayerOrException();var s=State.of(p);s.tag().putLong("xp",Balance.XP[IntegerArgumentType.getInteger(c,"level")-1]);s.tag().putInt("strength",s.tier());Net.sync(p);return 1;})))
            .then(Commands.literal("refill").executes(c->{var p=c.getSource().getPlayerOrException();var s=State.of(p);s.tag().putDouble("energy",s.cap());Net.sync(p);return 1;})));
    }
}
