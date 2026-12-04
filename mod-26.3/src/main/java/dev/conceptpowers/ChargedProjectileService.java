package dev.conceptpowers;

import net.minecraft.core.UUIDUtil;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Paid native release-weapon overdraw, direct hits and terrain impacts. */
public final class ChargedProjectileService {
    private static final String KEY="conceptpowers_charged_projectile";
    private static final int AUTHORIZED_FLIGHT_TICKS=100;
    private static final double OVERDRAW_SPEED_MULTIPLIER = 1.4;
    // Observe native preparation even before V. State-only profiles must see the natural
    // partial -> full transition; beginning observation after full cannot identify it safely.
    private static final Map<UUID,NativeDraw> NATIVE_DRAWS=new HashMap<>();
    private static final Map<UUID,Draw> DRAWS=new HashMap<>();
    private static final ArrayDeque<Impact> IMPACTS=new ArrayDeque<>();
    private record NativeDraw(ItemStack bow,ServerLevel level,NativeWeaponCharge.Session charge) {}
    private record Draw(NativeDraw nativeDraw,long armedAt,int elapsedAtArm,int strength,boolean strong) {
        ItemStack bow(){return nativeDraw.bow();}
        NativeWeaponCharge.Session charge(){return nativeDraw.charge();}
    }
    /** Captured on release; ownership, expiry and actual member claims belong to ShotVolley. */
    public record Charge(ItemStack bow,int strength,boolean strong,double fraction) {}
    private record Impact(ChargedTerrainImpact contact, UUID caster, int strength, double fraction,
                          boolean strong, double minimumDamage, ProjectileImpactEvent sourceEvent) {}

    private static boolean momentum(ServerPlayer player){return player.isAlive()&&!player.isSpectator()&&State.of(player).power()==Power.MOMENTUM;}
    private static boolean armed(ServerPlayer player){
        State state=State.of(player);
        return momentum(player)&&state.tag().getBooleanOr("pendingImpulse", false)
            && (State.now(player)<=state.tag().getLongOr("pendingImpulseUntil", 0L)||DRAWS.containsKey(player.getUUID()));
    }
    private static boolean drawing(ServerPlayer player,Draw draw){
        return draw!=null&&drawing(player,draw.nativeDraw());
    }
    private static boolean drawing(ServerPlayer player,NativeDraw draw){
        return draw!=null&&player.level()==draw.level()&&player.isUsingItem()
            &&player.getUseItem()==draw.bow()&&NativeWeaponCharge.isReleaseWeapon(draw.bow(),player);
    }
    private static double fraction(ServerPlayer player,Draw draw,int strength){
        int full=draw.charge().fullTicks();
        if(full<=0)return 0;
        long heldSinceArm=Math.max(0,State.now(player)-draw.armedAt());
        int remainingPreparation=Math.max(0,full-draw.elapsedAtArm());
        return Mth.clamp((heldSinceArm-remainingPreparation)/(double)Math.max(1,Balance.CHARGE_EXTRA_TICKS[strength]),0,1);
    }
    private static double cost(int strength,boolean strong,double fraction){
        return (strong?Balance.STRONG_COST[strength]:Balance.LIGHT_COST[strength])
            +Balance.CHARGE_EXTRA_MANA[strength]*(strong?1:.6)*fraction;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void start(LivingEntityUseItemEvent.Start event){
        if(!(event.getEntity() instanceof ServerPlayer player))return;
        clearDraws(player.getUUID());
        if(!momentum(player)||event.getDuration()<=0)return;
        NativeWeaponCharge.Profile profile=NativeWeaponCharge.resolve(event.getItem(),player).orElse(null);
        if(profile==null||profile.mode()!=NativeWeaponCharge.Mode.RELEASE)return;
        NativeDraw nativeDraw=new NativeDraw(event.getItem(),player.level(),NativeWeaponCharge.begin(profile,null));
        NATIVE_DRAWS.put(player.getUUID(),nativeDraw);
        // Start precedes native use installation. Observe only on Tick (or a later V).
        if(armed(player))DRAWS.put(player.getUUID(),new Draw(nativeDraw,State.now(player),0,
            State.of(player).strength(),State.of(player).mode()==1));
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void observe(LivingEntityUseItemEvent.Tick event){
        if(!(event.getEntity() instanceof ServerPlayer player))return;
        if(!momentum(player)){clearDraws(player.getUUID());return;}
        NativeDraw draw=NATIVE_DRAWS.get(player.getUUID());
        if(drawing(player,draw)&&draw.bow()==event.getItem())
            draw.charge().observe(event.getItem(),player,event.getItem().getUseDuration(player)-event.getDuration());
    }

    /** Called synchronously by V, so cancel/re-arm/release within one tick cannot reuse an old clock. */
    public static void preparationChanged(ServerPlayer player){
        DRAWS.remove(player.getUUID());
        keepArmedWhileDrawing(player);
    }

    /** Call before expiring pendingImpulse. A valid active draw locks that one prepared shot until release. */
    public static boolean keepArmedWhileDrawing(ServerPlayer player){
        UUID id=player.getUUID();State state=State.of(player);
        if(!momentum(player)){clearDraws(id);return false;}
        if(!drawing(player,NATIVE_DRAWS.get(id)))NATIVE_DRAWS.remove(id);
        if(!state.tag().getBooleanOr("pendingImpulse", false)){DRAWS.remove(id);return false;}
        Draw draw=DRAWS.get(id);
        if(drawing(player,draw)){
            state.tag().putLong("pendingImpulseUntil",Math.max(state.tag().getLongOr("pendingImpulseUntil", 0L),State.now(player)+2));
            return true;
        }
        DRAWS.remove(id);
        // Reuse only this native use's observation. Time held before V pays for native
        // preparation, never for extra momentum, even if its threshold is learned later.
        if(player.isUsingItem()&&NativeWeaponCharge.isReleaseWeapon(player.getUseItem(),player)
            &&State.now(player)<=state.tag().getLongOr("pendingImpulseUntil", 0L)){
            NativeDraw nativeDraw=NATIVE_DRAWS.get(id);
            if(nativeDraw==null){
                NativeWeaponCharge.Profile profile=NativeWeaponCharge.resolve(player.getUseItem(),player).orElse(null);
                if(profile==null)return false;
                nativeDraw=new NativeDraw(player.getUseItem(),player.level(),NativeWeaponCharge.begin(profile,null));
                NATIVE_DRAWS.put(id,nativeDraw);
            }
            int elapsed=Math.max(0,player.getTicksUsingItem());
            nativeDraw.charge().observe(nativeDraw.bow(),player,elapsed);
            DRAWS.put(id,new Draw(nativeDraw,State.now(player),elapsed,state.strength(),state.mode()==1));
            state.tag().putLong("pendingImpulseUntil",Math.max(state.tag().getLongOr("pendingImpulseUntil", 0L),State.now(player)+2));
            return true;
        }
        return false;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void release(ArrowLooseEvent event){
        if(event.getEntity() instanceof ServerPlayer player&&event.hasAmmo()
            &&NativeWeaponCharge.resolve(event.getBow(),player).filter(p->p.mode()==NativeWeaponCharge.Mode.RELEASE&&p.arrowLoose()).isPresent())
            release(player,event.getBow(),event.getCharge());
    }

    /** Tridents and custom release profiles may bypass ArrowLoose. Stop still precedes native release. */
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void releaseCustomBow(LivingEntityUseItemEvent.Stop event){
        if(event.getEntity() instanceof ServerPlayer player&&NativeWeaponCharge.isReleaseWeapon(event.getItem(),player)
            &&NativeWeaponCharge.resolve(event.getItem(),player).filter(p->!p.arrowLoose()).isPresent())
            release(player,event.getItem(),event.getItem().getUseDuration(player)-event.getDuration());
    }

    private static void release(ServerPlayer player,ItemStack bow,int nativeTicks){
        NATIVE_DRAWS.remove(player.getUUID());
        if(!armed(player))return;
        Draw draw=DRAWS.remove(player.getUUID());
        if(draw==null||draw.bow()!=bow)return;
        draw.charge().observe(bow,player,nativeTicks);
        int full=draw.charge().fullTicks();
        if(full<=0||nativeTicks<=full||!draw.charge().fullyPrepared(bow,player,nativeTicks))return;
        int strength=draw.strength();
        // Real server time prevents restoration's shortened native draw counter granting free overdraw.
        double nativeFraction=Mth.clamp((nativeTicks-full)/(double)Math.max(1,Balance.CHARGE_EXTRA_TICKS[strength]),0,1);
        double charge=Math.min(nativeFraction,fraction(player,draw,strength));
        if(charge<=0)return;
        ShotVolley.setCharge(player,new Charge(draw.bow().copy(),strength,draw.strong(),charge));
        State.of(player).tag().putLong("pendingImpulseUntil",Math.max(State.of(player).tag().getLongOr("pendingImpulseUntil", 0L),State.now(player)+2));
    }

    /** Every admitted member pays the captured charge separately, including delayed members. */
    public static boolean consumeLaunch(ServerPlayer player,Projectile arrow,ShotVolley.Context context){
        Charge shot=context.charge();
        if(shot==null)return false;
        // A charge snapshot must never fall through to the cheaper ordinary impulse when
        // payment or source validation fails. ShotVolley already consumed the preparation.
        if(!momentum(player)||context.power()!=Power.MOMENTUM
            ||!RangedCompatibility.matchesShot(arrow,shot.bow()))return true;
        if(!context.claim(arrow,"momentum"))return true;
        if (!CombatPermissions.canMoveEntity(player, arrow)) {
            RootServices.msg(player, "message.conceptpowers.momentum.protected_rider");
            return true;
        }
        State state=State.of(player);
        if(!state.spend(cost(shot.strength(),shot.strong(),shot.fraction()))){
            RootServices.msg(player,"message.conceptpowers.momentum.charge_energy");return true;
        }
        Vec3 before=arrow.getDeltaMovement();
        Vec3 direction=RangedCompatibility.launchDirection(arrow,player);
        double reference=Math.max(20,before.length()*20);
        double base=shot.strong()?Balance.STRONG_DELTA[shot.strength()]:Balance.LIGHT_DELTA[shot.strength()];
        double modeScale = shot.strong() ? 1.0 : 0.6;
        double speedGain = shot.fraction() * modeScale * OVERDRAW_SPEED_MULTIPLIER;
        double desired = before.length() * 20 + base + Balance.CHARGE_DELTA_SPEED[shot.strength()] * speedGain;
        double speed=Math.min(Balance.CHARGE_SPEED_LIMIT,desired);
        Vec3 after=direction.scale(speed/20);
        long expires = State.now(player) + AUTHORIZED_FLIGHT_TICKS;
        MomentumService.authorizeChargedLaunch(player, arrow, shot.strength(), before, after, reference, expires);
        CompoundTag charge=new CompoundTag();
        charge.putDouble("fraction",shot.fraction());charge.putInt("strength",shot.strength());charge.putBoolean("strong",shot.strong());
        charge.store("caster", UUIDUtil.CODEC, player.getUUID());charge.putLong("expires",expires);
        double original=RangedCompatibility.baseDamage(arrow);
        if(RangedCompatibility.hasMutableDamage(arrow))charge.putDouble("originalBaseDamage",original);
        arrow.getPersistentData().put(KEY,charge);
        // Smoothstep puts the biggest gain in the middle of the paid overdraw.
        double fraction = shot.fraction();
        double damageFraction = fraction * fraction * (3 - 2 * fraction);
        double minimum = Balance.CHARGE_MIN_DAMAGE[shot.strength()] * modeScale * damageFraction;
        charge.putDouble("minimumDamage",minimum);
        if(RangedCompatibility.speedScaledDamage(arrow)){
            if(speed>1e-6)RangedCompatibility.setBaseDamage(arrow,Math.max(original,minimum/(speed/20)));
        }else if(RangedCompatibility.hasMutableDamage(arrow)){
            // Phantom arrows and cursed sandstorms use a fixed native hit value, not speed * baseDamage.
            double multiplier=Math.min(4,1+Math.max(0,speed-before.length()*20)/reference);
            RangedCompatibility.setBaseDamage(arrow,Math.max(original*multiplier,minimum));
        }
        MomentumService.setMotion(arrow, after);
        state.tag().putLong("lastImpulse",State.now(player));
        if(context.firstMember())RootServices.msg(player,"message.conceptpowers.momentum.charge", Math.round(shot.fraction() * 100), Math.round(speed));
        return true;
    }

    /** Skip the narrow pre-drill while this shot is waiting for its one broad native impact. */
    public static boolean waitingForImpact(Projectile arrow){
        if(!(arrow.level() instanceof ServerLevel level))return false;
        CompoundTag tag=arrow.getPersistentData().getCompoundOrEmpty(KEY);
        if(tag.isEmpty()||tag.getBooleanOr("spent", false)||tag.getBooleanOr("queued", false)
            ||tag.getLongOr("expires", 0L)<level.getServer().overworld().getGameTime())return false;
        // With no paid crater volume (notably tier one), keep the ordinary narrow
        // speed-based drill. A later native block hit can still deliver one surface hit.
        ChargedImpactCrater crater=ChargedImpactCrater.forCharge(Mth.clamp(tag.getIntOr("strength", 0),0,4),
            tag.getBooleanOr("strong", false),Mth.clamp(tag.getDoubleOr("fraction", 0.0),0,1));
        return crater.radius()>0&&crater.mouthBudget()>0;
    }

    /** The damage budget belongs to one paid shot, never to the recoverable arrow forever. */
    private static void restoreBaseDamage(Projectile arrow,CompoundTag tag){
        if(tag.contains("originalBaseDamage")){
            double original=tag.getDoubleOr("originalBaseDamage", 0.0);
            if(Double.isFinite(original)&&original>=0)RangedCompatibility.setBaseDamage(arrow,original);
            tag.remove("originalBaseDamage");
        }
        tag.putBoolean("spent",true);tag.putBoolean("queued",false);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public void expire(EntityTickEvent.Pre event){
        if(event.getEntity() instanceof Projectile arrow&&arrow.level() instanceof ServerLevel level){
            CompoundTag tag=arrow.getPersistentData().getCompoundOrEmpty(KEY);
            if(!tag.isEmpty()&&(tag.getBooleanOr("spent", false)||tag.getLongOr("expires", 0L)<level.getServer().overworld().getGameTime()))restoreBaseDamage(arrow,tag);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public void loaded(EntityJoinLevelEvent event){
        if(event.loadedFromDisk()&&event.getEntity() instanceof Projectile arrow&&event.getLevel() instanceof ServerLevel level){
            CompoundTag tag=arrow.getPersistentData().getCompoundOrEmpty(KEY);
            if(!tag.isEmpty()&&(tag.getBooleanOr("spent", false)||tag.getLongOr("expires", 0L)<level.getServer().overworld().getGameTime()))restoreBaseDamage(arrow,tag);
        }
    }

    public static boolean hasDamageBudget(Projectile arrow){
        return arrow.getPersistentData().getCompoundOrEmpty(KEY).contains("originalBaseDamage");
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void firstNativeHit(LivingIncomingDamageEvent event){
        if(event.getSource().getDirectEntity() instanceof Projectile arrow
            &&!event.getSource().is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)){
            CompoundTag tag=arrow.getPersistentData().getCompoundOrEmpty(KEY);
            if(!tag.isEmpty()&&!tag.getBooleanOr("spent", false)&&event.getAmount()>0)restoreBaseDamage(arrow,tag);
        }
    }

    /** First native direct hit for projectiles without an editable damage property. */
    public static double minimumDirectDamage(Projectile projectile) {
        CompoundTag tag=projectile.getPersistentData().getCompoundOrEmpty(KEY);
        return !tag.getBooleanOr("spent", false) && projectile.level() instanceof ServerLevel level
            && tag.getLongOr("expires", 0L)>=level.getServer().overworld().getGameTime()
            ? Math.max(0,tag.getDoubleOr("minimumDamage", 0.0)) : 0;
    }

    /** Small server-authoritative HUD summary, not a client-controlled charge value. */
    public static CompoundTag preview(ServerPlayer player){
        CompoundTag preview=new CompoundTag();
        if(!momentum(player))return preview;
        Draw draw=DRAWS.get(player.getUUID());
        boolean isDrawing=drawing(player,draw)&&armed(player);
        int strength=isDrawing?draw.strength():State.of(player).strength();boolean strong=isDrawing?draw.strong():State.of(player).mode()==1;
        double charge=isDrawing?fraction(player,draw,strength):0;
        preview.putBoolean("armed",armed(player));preview.putBoolean("drawing",isDrawing);preview.putBoolean("strong",strong);
        preview.putDouble("fraction",charge);preview.putInt("extraTicks",Balance.CHARGE_EXTRA_TICKS[strength]);
        preview.putInt("nativeFullTicks",isDrawing?draw.charge().fullTicks():-1);
        ItemStack bow=isDrawing?draw.bow():NativeWeaponCharge.isReleaseWeapon(player.getMainHandItem(),player)?player.getMainHandItem():player.getOffhandItem();
        int count=RangedCompatibility.volleySize(player,bow);
        preview.putInt("projectiles", count);
        preview.putDouble("mana",cost(strength,strong,charge)*count);preview.putInt("strength",strength+1);
        return preview;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public void impact(ProjectileImpactEvent event){
        Projectile arrow=event.getProjectile();
        if(!(arrow.level() instanceof ServerLevel level)
            ||!RangedCompatibility.projectileActive(arrow))return;
        if(event.getRayTraceResult() instanceof EntityHitResult&&!RangedCompatibility.acceptsEntityImpact(arrow))return;
        CompoundTag tag=arrow.getPersistentData().getCompoundOrEmpty(KEY);
        if(event.isCanceled()||tag.isEmpty()||tag.getBooleanOr("spent", false)||tag.getBooleanOr("queued", false)
            ||tag.getLongOr("expires", 0L)<level.getServer().overworld().getGameTime())return;
        UUID casterId=tag.read("caster", UUIDUtil.CODEC).orElse(null);
        if(casterId==null)return;
        var contact = ChargedTerrainImpact.capture(level, arrow, event.getRayTraceResult());
        if (contact == null) return;
        tag.putBoolean("queued", true);
        IMPACTS.addLast(new Impact(contact, casterId, Mth.clamp(tag.getIntOr("strength", 0), 0, 4),
                tag.getDoubleOr("fraction", 0.0), tag.getBooleanOr("strong", false), tag.getDoubleOr("minimumDamage", 0.0), event));
    }

    @SubscribeEvent
    public void trail(EntityTickEvent.Post event){
        if(!(event.getEntity() instanceof Projectile arrow)||!(arrow.level() instanceof ServerLevel level)||arrow.isRemoved())return;
        CompoundTag tag=arrow.getPersistentData().getCompoundOrEmpty(KEY);
        if(tag.isEmpty()||tag.getBooleanOr("spent", false)||tag.getLongOr("expires", 0L)<level.getServer().overworld().getGameTime()||arrow.getDeltaMovement().lengthSqr()<.01)return;
        double charge=tag.getDoubleOr("fraction", 0.0);
        if(arrow.tickCount%2!=0&&charge<.8)return;
        Vec3 velocity=arrow.getDeltaMovement();int samples=Math.min(8,Math.max(1,(int)Math.ceil(velocity.length())));
        for(int i=0;i<samples;i++){
            Vec3 at=arrow.position().subtract(velocity.scale(i/(double)samples));
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK,at.x,at.y,at.z,1,.015,.015,.015,0);
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void flush(ServerTickEvent.Post event){
        while(!IMPACTS.isEmpty()){
            Impact impact = IMPACTS.removeFirst();
            var contact = impact.contact();
            if (contact.level().getServer() != event.getServer()) continue;
            CompoundTag tag=contact.carrier().getPersistentData().getCompoundOrEmpty(KEY);tag.putBoolean("queued",false);
            // A later listener at the same priority can still cancel; retain the paid shot if so.
            if(impact.sourceEvent().isCanceled())continue;
            if (impact.sourceEvent().getRayTraceResult() instanceof EntityHitResult hit
                    && MomentumService.blocksPlayerHit(contact.carrier(), hit.getEntity())) continue;
            restoreBaseDamage(contact.carrier(),tag);
            ServerPlayer caster=event.getServer().getPlayerList().getPlayer(impact.caster());
            if(caster==null||caster.level()!=contact.level())continue;
            contact.resolve(caster, impact.strength(), impact.fraction(), impact.strong(), impact.minimumDamage(),
                    SoundEvents.GENERIC_EXPLODE.value());
        }
        DRAWS.entrySet().removeIf(entry->{
            ServerPlayer player=event.getServer().getPlayerList().getPlayer(entry.getKey());
            return player==null||!momentum(player)||!State.of(player).tag().getBooleanOr("pendingImpulse", false)||!drawing(player,entry.getValue());
        });
        NATIVE_DRAWS.entrySet().removeIf(entry->{
            ServerPlayer player=event.getServer().getPlayerList().getPlayer(entry.getKey());
            return player==null||!momentum(player)||!drawing(player,entry.getValue());
        });
    }

    static void clearDraws(UUID id){NATIVE_DRAWS.remove(id);DRAWS.remove(id);}
    @SubscribeEvent public void logout(PlayerEvent.PlayerLoggedOutEvent event){clearDraws(event.getEntity().getUUID());}
    @SubscribeEvent public void clone(PlayerEvent.Clone event){clearDraws(event.getEntity().getUUID());}
    @SubscribeEvent public void dimension(PlayerEvent.PlayerChangedDimensionEvent event){clearDraws(event.getEntity().getUUID());}
    @SubscribeEvent public void stopped(ServerStoppedEvent event){NATIVE_DRAWS.clear();DRAWS.clear();IMPACTS.clear();}
}
