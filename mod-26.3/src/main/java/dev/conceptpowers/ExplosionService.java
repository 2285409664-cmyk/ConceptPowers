package dev.conceptpowers;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.BlockPos;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class ExplosionService {
    private static final int ARROW_HOLD_DELAY = 8;
    private static final int ARROW_REPEAT_INTERVAL = 20;
    private static final int ARROW_DRILL_INTERVAL = 8;
    private record Airburst(Projectile carrier, Vec3 position, int strength) {}
    private record ImpactCast(ServerLevel level,ServerPlayer caster,Entity target,BlockPos block,int mode,int strength,Projectile carrier,ProjectileImpactEvent impact) {}
    private record PayloadContact(long tick, int mode, ProjectileImpactEvent impact) {
        boolean acceptedAt(long now) { return tick == now && !impact.isCanceled(); }
    }
    private static final java.util.Map<UUID, PayloadContact> PAYLOAD_CONTACTS = new java.util.HashMap<>();
    private static final java.util.ArrayDeque<ImpactCast> IMPACT_CASTS=new java.util.ArrayDeque<>();
    private record CountdownTarget(CompoundTag bomb,Vec3 position) {}
    private record BlastHit(Entity entity,float amount,double centerDistance) {}
    private record NearbyCountdown(CountdownTarget target,double distanceSquared) {}
    private static final java.util.Set<ServerLevel> COUNTDOWN_DIRTY=java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final java.util.Set<ServerPlayer> COUNTDOWN_VIEWERS=java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final String AIRBURST_VOLLEY = "instantBlastVolley";
    private static final int COUNTDOWN_LIMIT=64;
    static void clearServerState() {
        IMPACT_CASTS.clear();
        PAYLOAD_CONTACTS.clear();
        COUNTDOWN_DIRTY.clear();
        COUNTDOWN_VIEWERS.clear();
    }

    static boolean hasContactPreparation(State state, long now) {
        return ExplosionMode.canArmTarget(state.mode()) && state.tag().getLongOr("blastPendingUntil", 0L) > now;
    }

    public static void prepare(ServerPlayer p){
        State s = State.of(p);
        if (!ExplosionMode.canArmTarget(s.mode())) {
            RootServices.msg(p, "message.conceptpowers.explosion.self_sneak", Component.keybind("key.conceptpowers.cast"));
            return;
        }
        boolean active = hasContactPreparation(s, State.now(p));
        s.tag().putLong("blastPendingUntil",active?0:State.now(p)+200);
        if (active) RootServices.msg(p, "message.conceptpowers.explosion.prime_cancelled");
        else if (s.mode() == 0) RootServices.msg(p, "message.conceptpowers.explosion.primed_instant", Component.keybind("key.conceptpowers.cast"));
        else RootServices.msg(p, "message.conceptpowers.explosion.primed");
    }
    public static void cast(ServerPlayer p){
        State s=State.of(p);int k=s.strength(),mode=s.mode();
        if(mode==ExplosionMode.SELF_DESTRUCT){
            if(!p.isShiftKeyDown()){RootServices.msg(p,"message.conceptpowers.explosion.self_sneak", Component.keybind("key.conceptpowers.cast"));return;}
            if(!s.spend(Balance.BLAST_COST[mode][k])){RootServices.msg(p,"message.conceptpowers.energy.low");return;}
            blast(p.level(),p,p.getBoundingBox().getCenter(),mode,k,s.tag().getBooleanOr("terrain", false),true,p);
            var key=ResourceKey.create(Registries.DAMAGE_TYPE,Identifier.fromNamespaceAndPath(ConceptPowers.MODID,"self_destruct"));
            DamageSource lethal=new DamageSource(p.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(key),p);
            p.setHealth(0);
            if(!p.checkTotemDeathProtection(lethal))p.die(lethal);
            return;
        }
        if (!ExplosionMode.canArmTarget(mode)) return;
        if (!p.isShiftKeyDown()) {
            boolean projectileRoute = s.tag().getIntOr("route", 0) == 2;
            if (projectileRoute && arrowBlast(p, s, k, false)) return;
            if (airburst(p,s)) return;
            if (projectileRoute) {
                RootServices.msg(p, "message.conceptpowers.explosion.no_arrow");
                return;
            }
        }
        if (p.isShiftKeyDown() || s.tag().getIntOr("route", 0) == 0) {
            RootServices.msg(p,"message.conceptpowers.explosion.self_only");
            return;
        }
        HitResult hit = Targeting.hit(p);
        if (hit instanceof EntityHitResult contact) arm(p,contact.getEntity(),null,mode,k);
        else if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) arm(p,null,block.getBlockPos(),mode,k);
        else RootServices.msg(p,"message.conceptpowers.explosion.contact_required");
    }
    private static boolean arm(ServerPlayer p,Entity target,BlockPos block,int mode,int k){
        if (!p.isAlive() || p.isSpectator()) return false;
        State s=State.of(p);ServerLevel level=p.level();
        Entity anchor=MultipartTargets.root(target);
        if(anchor==p||!ExplosionMode.canArmTarget(mode)||target!=null&&anchor==null)return false;
        if (!mayHarm(p, anchor)) {
            RootServices.msg(p, "message.conceptpowers.explosion.protected_target");
            return false;
        }
        Vec3 pos=target!=null?target.getBoundingBox().getCenter():Vec3.atCenterOf(block);
        BombData data=BombData.get(level);int count=0;
        for(int i=0;i<data.bombs.size();i++){
            var n=data.bombs.getCompoundOrEmpty(i);
            if(p.getUUID().equals(n.read("owner", UUIDUtil.CODEC).orElse(null))){
                count++;
                if(anchor!=null&&anchor.getUUID().equals(n.read("target", UUIDUtil.CODEC).orElse(null)) || block!=null&&n.contains("block")&&n.getLongOr("block", 0L)==block.asLong()){
                    RootServices.msg(p,"message.conceptpowers.explosion.already_armed");return false;
                }
            }
        }
        if(mode>0 && count>=Balance.BOMB_LIMIT[s.tier()]){RootServices.msg(p,"message.conceptpowers.explosion.limit");return false;}
        if(!s.spend(Balance.BLAST_COST[mode][k])){RootServices.msg(p,"message.conceptpowers.energy.low");return false;}
        if(mode==0){blast(level,p,pos,mode,k,s.tag().getBooleanOr("terrain", false),false,target);return true;}
        var n=new CompoundTag();n.store("owner", UUIDUtil.CODEC, p.getUUID());n.putInt("mode",mode);n.putInt("strength",k);n.putBoolean("terrain",s.tag().getBooleanOr("terrain", false));
        n.putLong("due",State.now(p)+(mode==1?60:160));n.putDouble("x",pos.x);n.putDouble("y",pos.y);n.putDouble("z",pos.z);
        if(anchor!=null){
            // Multipart hitboxes are not indexed by UUID. Persist the real entity and retain
            // the struck part only as a position anchor; rendering also uses the real entity.
            n.store("target", UUIDUtil.CODEC, anchor.getUUID());n.putInt("entityId",anchor.getId());
            CompoundTag binding=MultipartTargets.capture(target);
            if(!binding.isEmpty())n.put("multipart",binding);
        }
        else {n.putLong("block",block.asLong());n.putInt("state",net.minecraft.world.level.block.Block.getId(level.getBlockState(block)));}
        data.bombs.add(n);data.setDirty();RootServices.msg(p,"message.conceptpowers.explosion.armed", mode == 1 ? 3 : 8);
        COUNTDOWN_DIRTY.add(level);
        return true;
    }
    private static boolean mayHarm(ServerPlayer caster, Entity entity) {
        if (!(entity instanceof ServerPlayer player) || caster == player) return true;
        // A delayed fuse can remain in a different world from its caster.
        return player.level().isPvpAllowed() && CombatPermissions.canAffectPlayer(caster, player);
    }

    private static Entity bombPositionTarget(CompoundTag bomb,Entity anchor){
        if(anchor==null)return null;
        // Read active alpha.16 records as well as the shared nested-part binding.
        if(!bomb.contains("multipart")&&bomb.contains("partIndex")){
            PartEntity<?>[] parts=anchor.getParts();int index=bomb.getIntOr("partIndex", 0);
            if(parts!=null&&index>=0&&index<parts.length){
                PartEntity<?> part=parts[index];
                if(part!=null&&part.getParent()==anchor&&part.getId()==bomb.getIntOr("partId", 0)&&MultipartTargets.activePart(part))
                    bomb.put("multipart",MultipartTargets.capture(part));
            }
            bomb.remove("partIndex");bomb.remove("partId");
        }
        return MultipartTargets.resolve(anchor,bomb.getCompoundOrEmpty("multipart"));
    }
    public static void tick(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator()) return;
        State s = State.of(p);
        var tag = s.tag();
        if (s.power() == Power.EXPLOSION && ExplosionMode.canArmTarget(s.mode()) && tag.getBooleanOr("castHeld", false)
                && tag.getIntOr("route", 0) == 2 && !p.isShiftKeyDown() && tag.contains("heldNetheriteVolley")) {
            arrowBlast(p, s, s.strength(), true);
        }
    }

    private static CompoundTag volleyMember(UUID id) {
        CompoundTag member = new CompoundTag();
        member.store("id", UUIDUtil.CODEC, id);
        return member;
    }

    static void rememberNetheriteVolley(ServerPlayer player, List<UUID> members, UUID lastSpawn) {
        if (members.isEmpty()) return;
        var state = State.of(player).tag();
        UUID latest = state.read("lastProjectile", UUIDUtil.CODEC).orElse(null);
        UUID lastValid = members.get(members.size() - 1);
        if (!lastValid.equals(latest)) {
            // A later spawn listener can cancel the last arrow after the targeting listener saw it.
            if (!lastSpawn.equals(latest)) return;
            state.store("lastProjectile", UUIDUtil.CODEC, lastValid);
        }
        if (members.size() == 1) return;
        ListTag group = new ListTag();
        for (UUID id : members) group.add(volleyMember(id));
        state.put("netheriteVolley", group);
    }

    private static NetheriteArrowEntity usableArrow(ServerPlayer p, UUID id, double rangeSquared) {
        return id != null && p.level().getEntity(id) instanceof NetheriteArrowEntity arrow
                && arrow.isAlive() && arrow.getOwner() == p && arrow.distanceToSqr(p) <= rangeSquared
                && NetheriteArrowItem.remaining(arrow) > 0 ? arrow : null;
    }

    static int selectedArrowCharges(ServerPlayer p) {
        State s = State.of(p);
        double rangeSquared = Math.pow(Balance.RANGE[s.tier()], 2);
        for (UUID id : latestMembers(s.tag(), "netheriteVolley")) {
            NetheriteArrowEntity arrow = usableArrow(p, id, rangeSquared);
            if (arrow != null) return NetheriteArrowItem.remaining(arrow);
        }
        return 0;
    }

    private static boolean arrowBlast(ServerPlayer p, State s, int k, boolean repeating) {
        var tag = s.tag();
        long now = State.now(p);
        double rangeSquared = Math.pow(Balance.RANGE[s.tier()], 2);
        ListTag held;
        if (repeating) {
            held = tag.getListOrEmpty("heldNetheriteVolley");
        } else {
            held = new ListTag();
            for (UUID id : latestMembers(tag, "netheriteVolley")) {
                if (usableArrow(p, id, rangeSquared) == null) continue;
                held.add(volleyMember(id));
            }
            if (held.isEmpty()) return false;
            if (tag.contains("lastArrowBlast") && tag.getLongOr("lastArrowBlast", 0L) == now) return true;
            tag.put("heldNetheriteVolley", held);
        }
        boolean terrain = tag.getBooleanOr("terrain", false);
        for (var it = held.iterator(); it.hasNext();) {
            if (!(it.next() instanceof CompoundTag member)) { it.remove(); continue; }
            UUID id = member.read("id", UUIDUtil.CODEC).orElse(null);
            NetheriteArrowEntity arrow = usableArrow(p, id, rangeSquared);
            if (arrow == null) { it.remove(); continue; }
            if (repeating && (now < member.getLongOr("drillAt", 0L)
                    || !arrow.readyForHeldBlast(terrain, now >= member.getLongOr("repeatAt", 0L)))) continue;
            // Sibling arrows can hit different walls on different ticks. Cool each physical arrow independently.
            member.putLong("drillAt", now + ARROW_DRILL_INTERVAL);
            member.putLong("repeatAt", now + (repeating ? ARROW_REPEAT_INTERVAL : ARROW_HOLD_DELAY));
            PayloadContact contact = PAYLOAD_CONTACTS.get(id);
            if (contact != null && contact.acceptedAt(now)) {
                tag.putLong("lastArrowBlast", now);
                continue;
            }
            if (!s.spend(Balance.BLAST_COST[0][k])) {
                tag.remove("heldNetheriteVolley");
                break;
            }
            Vec3 center = arrow.blastPosition(terrain);
            if (!NetheriteArrowItem.consumeBlast(arrow)) continue;
            var payload = arrow.getPersistentData();
            if (!repeating && payload.getIntOr("blastMode", 0) == 0) payload.remove("blastPayload");
            tag.putLong("lastArrowBlast", now);
            blast(p.level(), p, center, 0, k, terrain, false, arrow);
            if (terrain) arrow.resumeAfterBlast();
        }
        if (held.isEmpty()) tag.remove("heldNetheriteVolley");
        return true;
    }

    static void blast(ServerLevel level,ServerPlayer caster,Vec3 pos,int mode,int k,boolean terrain,boolean self,Entity visualTarget){
        double radius=Balance.BLAST_RADIUS[mode][k];
        BlockPos sourceBlock=BlockPos.containing(pos);
        Entity contact=visualTarget;
        visualTarget=MultipartTargets.root(visualTarget);
        // Carry only a visual snapshot through the native explosion packet. The
        // existing damage, terrain, protection events and sound remain authoritative.
        BlockState material=visualTarget instanceof NetheriteArrowEntity?Blocks.NETHERITE_BLOCK.defaultBlockState()
            :visualTarget instanceof AbstractArrow?Blocks.OAK_PLANKS.defaultBlockState():level.getBlockState(sourceBlock);
        BlastMaterialOptions particles=new BlastMaterialOptions(material,visualTarget==null?-1:visualTarget.getId(),(float)(1.5+radius*.25),k,mode);
        // Capture exposure before terrain changes and never damage freshly generated block drops.
        AbilityBlastCalculator calculator = new AbilityBlastCalculator(caster, sourceBlock, Balance.TERRAIN_RADIUS[mode][k]);
        for(Entity e:level.getEntities((Entity)null,new AABB(pos,pos).inflate(radius),e->e.isAlive()&&!(e instanceof AbstractArrow a&&NetheriteArrowItem.remaining(a)>0))){
            if(self&&e==caster)continue;
            if(e instanceof PartEntity<?> && !MultipartTargets.activePart(e))continue;
            // Use the nearest body point: tall entities do not lose damage because their origin is at their feet.
            AABB box=e.getBoundingBox();
            double dist=pos.distanceTo(new Vec3(Mth.clamp(pos.x,box.minX,box.maxX),Mth.clamp(pos.y,box.minY,box.maxY),Mth.clamp(pos.z,box.minZ,box.maxZ)));
            if(dist>=radius)continue;
            double falloff=Math.min(1,(1-dist/radius)/.75);
            float amount=(float)(Balance.BLAST_DAMAGE[mode][k]*falloff*exposure(level,pos,e,sourceBlock));
            if(amount>0)calculator.hits.add(new BlastHit(e,amount,pos.distanceToSqr(box.getCenter())));
        }
        boolean mayDestroy = terrain && caster != null && caster.level() == level;
        level.explode(caster,null,calculator,pos.x,pos.y,pos.z,(float)Balance.BLAST_TERRAIN[mode][k],false,mayDestroy?Level.ExplosionInteraction.TNT:Level.ExplosionInteraction.NONE,particles,particles,net.minecraft.util.random.WeightedList.of(),SoundEvents.GENERIC_EXPLODE);
        if (!calculator.detonated) return; // Honor a canceled ExplosionEvent.Start.
        java.util.Map<Entity,BlastHit> recipients=new java.util.LinkedHashMap<>();
        for(BlastHit hit:calculator.hits){
            Entity entity=hit.entity(),parent=MultipartTargets.root(entity);
            if (parent == null || !parent.isAlive() || !entity.isAlive()) continue;
            BlastHit previousHit=recipients.get(parent);
            if(previousHit==null||preferHit(hit,previousHit,contact))recipients.put(parent,hit);
        }
        for(var recipient:recipients.entrySet())if(recipient.getKey().isAlive() && mayHarm(caster, recipient.getKey())){
            BlastHit hit=recipient.getValue();
            if(hit.entity().isAlive())hit.entity().hurtServer(level, level.damageSources().explosion(caster,caster),hit.amount());
        }
        if(caster!=null)State.of(caster).used();
    }
    private static boolean preferHit(BlastHit candidate,BlastHit previous,Entity contact){
        boolean part=candidate.entity() instanceof PartEntity<?>,oldPart=previous.entity() instanceof PartEntity<?>;
        if(part!=oldPart)return part; // Preserve native weak-point and damage-forwarding rules.
        int amount=Float.compare(candidate.amount(),previous.amount());
        if(amount!=0)return amount>0;
        if((candidate.entity()==contact)!=(previous.entity()==contact))return candidate.entity()==contact;
        return candidate.centerDistance()<previous.centerDistance();
    }
    private static float exposure(ServerLevel level,Vec3 origin,Entity target,BlockPos sourceBlock){
        if(level.getBlockState(sourceBlock).getCollisionShape(level,sourceBlock).isEmpty())return net.minecraft.world.level.ServerExplosion.getSeenPercent(origin,target);
        return sampledExposure(level,origin,target,target.getBoundingBox(),sourceBlock);
    }
    static float sampledExposure(ServerLevel level,Vec3 origin,Entity target,AABB body,BlockPos sourceBlock){
        int visible=0;
        // Only the emitting block is transparent. Other terrain still shields entities, even with terrain damage off.
        for(int x=0;x<3;x++)for(int y=0;y<3;y++)for(int z=0;z<3;z++){
            Vec3 sample=new Vec3(Mth.lerp((x+.5)/3,body.minX,body.maxX),Mth.lerp((y+.5)/3,body.minY,body.maxY),Mth.lerp((z+.5)/3,body.minZ,body.maxZ));
            ClipContext ray=new ClipContext(sample,origin,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,target){
                @Override public VoxelShape getBlockShape(BlockState state,BlockGetter blocks,BlockPos at){return at.equals(sourceBlock)?Shapes.empty():super.getBlockShape(state,blocks,at);}
            };
            if(level.clip(ray).getType()==HitResult.Type.MISS)visible++;
        }
        return visible/27F;
    }
    public static final class AbilityBlastCalculator extends ExplosionDamageCalculator {
        private final ServerPlayer caster;
        private final BlockPos sourceBlock;
        private final double terrainRadius;
        private final List<BlastHit> hits = new ArrayList<>();
        private boolean detonated;

        private AbilityBlastCalculator(ServerPlayer caster, BlockPos sourceBlock, double terrainRadius) {
            this.caster = caster;
            this.sourceBlock = sourceBlock;
            this.terrainRadius = terrainRadius;
        }

        @Override
        public Optional<Float> getBlockExplosionResistance(Explosion explosion, BlockGetter blocks, BlockPos at,
                BlockState state, FluidState fluid) {
            Optional<Float> normal = super.getBlockExplosionResistance(explosion, blocks, at, state, fluid);
            // The emitting block does not shield itself. Strong and unbreakable blocks retain their resistance.
            if (at.equals(sourceBlock) && state.getDestroySpeed(blocks, at) >= 0 && fluid.isEmpty()
                    && normal.orElse(0F) <= explosion.radius() * 2) return Optional.of(0F);
            return normal;
        }

        private boolean mayDestroy(ServerExplosion explosion) {
            return explosion.getBlockInteraction() != Explosion.BlockInteraction.KEEP
                    && caster != null && caster.level() == explosion.level();
        }

        public void detonate(ServerExplosion explosion, List<BlockPos> blocks) {
            List<Entity> targets = new ArrayList<>(hits.size());
            for (BlastHit hit : hits) targets.add(hit.entity());
            if (!mayDestroy(explosion)) blocks.clear();
            EventHooks.onExplosionDetonate(explosion.level(), explosion, targets, blocks);

            // Respect every listener's final veto, including individual multipart hitboxes.
            var allowed = new HashSet<>(targets);
            hits.removeIf(hit -> !allowed.contains(hit.entity()) || hit.entity().ignoreExplosion(explosion));
            if (!mayDestroy(explosion)) {
                blocks.clear();
            } else {
                Vec3 center = explosion.center();
                blocks.removeIf(pos -> Vec3.atCenterOf(pos).distanceTo(center) > terrainRadius
                        || explosion.level().isEmptyBlock(pos) || caster.level() != explosion.level()
                        || !RootServices.canBreak(caster, pos));
            }
            detonated = true;
        }
    }
    @SubscribeEvent
    public void resistance(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || !event.getSource().is(DamageTypeTags.IS_EXPLOSION)) return;
        State state = State.of(player);
        if (state.power() != Power.EXPLOSION) return;

        // Native explosion sources resolve the causing player through TNT/projectile
        // ownership. Cancel before armor, absorption and the ordinary hurt timer apply.
        Entity owner = event.getSource().getEntity();
        if (owner != null && owner.getUUID().equals(player.getUUID())) {
            event.setCanceled(true);
            return;
        }
        event.setAmount(event.getAmount() * (float) (1 - Balance.BLAST_RESISTANCE[state.tier()]));
    }
    @SubscribeEvent public void serverTick(ServerTickEvent.Post event){
        long contactTick = event.getServer().overworld().getGameTime();
        PAYLOAD_CONTACTS.values().removeIf(contact -> contact.tick() != contactTick);
        // Resolve contact payloads after native projectile movement/collision has finished. Destroying the hit block
        // inside ProjectileImpactEvent makes AbstractArrow finish its tick using a stale collision and visibly jitter.
        while(!IMPACT_CASTS.isEmpty()){
            ImpactCast cast=IMPACT_CASTS.removeFirst();
            if(cast.level().getServer()!=event.getServer()||cast.impact().isCanceled())continue;
            CompoundTag payload = cast.carrier().getPersistentData();
            if (!payload.getBooleanOr("blastPayload", false)) continue;
            payload.remove("blastPayload"); // Only the first accepted collision uses this payload.
            if(cast.caster()!=null && cast.carrier().getOwner()==cast.caster() && cast.caster().isAlive()&&cast.caster().level()==cast.level()&&State.of(cast.caster()).power()==Power.EXPLOSION){
                boolean durable=cast.carrier() instanceof NetheriteArrowEntity;
                if(durable&&NetheriteArrowItem.remaining((AbstractArrow)cast.carrier())<=0)continue;
                if(arm(cast.caster(),cast.target(),cast.block(),cast.mode(),cast.strength())&&durable){
                    NetheriteArrowEntity arrow = (NetheriteArrowEntity)cast.carrier();
                    if (NetheriteArrowItem.consumeBlast(arrow) && cast.mode()==0 && !arrow.isRemoved()) arrow.resumeAfterBlast();
                }
            }
        }
        for(ServerLevel l:event.getServer().getAllLevels()){
            BombData d=BombData.get(l);long now=l.getServer().overworld().getGameTime();
            boolean syncCountdown=COUNTDOWN_DIRTY.remove(l)||now%5==0;
            java.util.List<CountdownTarget> countdowns=syncCountdown?new java.util.ArrayList<>():null;
            for(int i=d.bombs.size()-1;i>=0;i--){
                var n=d.bombs.getCompoundOrEmpty(i);Vec3 pos=new Vec3(n.getDoubleOr("x", 0.0),n.getDoubleOr("y", 0.0),n.getDoubleOr("z", 0.0));
                var targetId=n.read("target", UUIDUtil.CODEC).orElse(null);
                Entity target=targetId==null?null:l.getEntity(targetId);
                boolean invalid=n.contains("target")&&(target==null||!target.isAlive()||target.getId()!=n.getIntOr("entityId", 0));
                Entity positionTarget=bombPositionTarget(n,target);
                if(positionTarget!=null)pos=positionTarget.getBoundingBox().getCenter();
                BlockPos b=BlockPos.containing(pos);
                if(!l.hasChunkAt(b))invalid=true;
                if(!invalid&&n.contains("block")&&net.minecraft.world.level.block.Block.getId(l.getBlockState(BlockPos.of(n.getLongOr("block", 0L))))!=n.getIntOr("state", 0))invalid=true;
                if(invalid||now>=n.getLongOr("due", 0L)){
                    d.bombs.remove(i);d.setDirty();
                    if (!invalid) {
                        ServerPlayer caster = n.read("owner", UUIDUtil.CODEC).map(l.getServer().getPlayerList()::getPlayer).orElse(null);
                        // Permissions may have changed since the fuse was armed.
                        if (mayHarm(caster, target))
                            blast(l,caster,pos,n.getIntOr("mode", 0),n.getIntOr("strength", 0),n.getBooleanOr("terrain", false),false,positionTarget);
                    }
                }else if(syncCountdown)countdowns.add(new CountdownTarget(n,pos));
            }
            if(syncCountdown)syncCountdowns(l,countdowns,now);
        }
    }
    private static void syncCountdowns(ServerLevel level,java.util.List<CountdownTarget> targets,long now){
        var nearest=java.util.Comparator.comparingDouble(NearbyCountdown::distanceSquared)
            .thenComparingLong(item->item.target().bomb().getLongOr("due", 0L));
        for(ServerPlayer viewer:level.players()){
            // Keep only the nearest 64, without copying or sorting every bomb per viewer.
            var selected=new java.util.PriorityQueue<NearbyCountdown>(COUNTDOWN_LIMIT,nearest.reversed());
            for(CountdownTarget target:targets){
                double distance=viewer.position().distanceToSqr(target.position());
                if(!Double.isFinite(distance)||distance>64*64)continue;
                NearbyCountdown candidate=new NearbyCountdown(target,distance);
                if(selected.size()<COUNTDOWN_LIMIT)selected.add(candidate);
                else if(nearest.compare(candidate,selected.peek())<0){selected.poll();selected.add(candidate);}
            }
            if(selected.isEmpty()&&!COUNTDOWN_VIEWERS.remove(viewer))continue;
            var ordered=new java.util.ArrayList<>(selected);
            // If multiple casters armed the same target, the earliest fuse is first.
            ordered.sort(java.util.Comparator.comparingLong((NearbyCountdown item)->item.target().bomb().getLongOr("due", 0L))
                .thenComparingDouble(NearbyCountdown::distanceSquared));
            ListTag entries=new ListTag();
            for(NearbyCountdown item:ordered){
                CompoundTag bomb=item.target().bomb(),entry=new CompoundTag();
                var targetId=bomb.read("target", UUIDUtil.CODEC).orElse(null);
                if(targetId!=null){
                    entry.putInt("entityId",bomb.getIntOr("entityId", 0));
                    entry.store("entityUuid", UUIDUtil.CODEC, targetId);
                }else{
                    entry.putLong("block",bomb.getLongOr("block", 0L));
                    entry.putInt("state",bomb.getIntOr("state", 0));
                }
                int duration=bomb.getIntOr("mode", 0)==1?60:160;
                entry.putInt("duration",duration);
                entry.putInt("remaining",(int)Math.max(0,Math.min(duration,bomb.getLongOr("due", 0L)-now)));
                entries.add(entry);
            }
            CompoundTag snapshot=new CompoundTag();
            snapshot.putString("dimension",level.dimension().identifier().toString());
            snapshot.put("bombs",entries);
            Net.bombs(viewer,snapshot);
            if(!entries.isEmpty())COUNTDOWN_VIEWERS.add(viewer);
        }
    }
    // Keep the UUIDs even when the last member is already removed or out of range.
    private static List<UUID> latestMembers(CompoundTag playerData, String key) {
        UUID last = playerData.read("lastProjectile", UUIDUtil.CODEC).orElse(null);
        if (last == null) return List.of();
        ListTag members = playerData.getListOrEmpty(key);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < Math.min(members.size(), VolleyWindow.MAX_PROJECTILES); i++) {
            CompoundTag member = members.getCompoundOrEmpty(i);
            UUID id = member.read("id", UUIDUtil.CODEC).orElse(null);
            if (id != null) ids.add(id);
        }
        // A newly fired plain projectile supersedes the previous group. The singleton
        // also supports projectiles saved in worlds from before volley tracking.
        return !ids.isEmpty() && last.equals(ids.get(ids.size() - 1)) ? ids : List.of(last);
    }

    private static boolean airburst(ServerPlayer p, State state) {
        CompoundTag playerData = state.tag();
        List<UUID> ids = latestMembers(playerData, AIRBURST_VOLLEY);
        ServerLevel level = p.level();
        double range = Balance.RANGE[state.tier()];
        boolean found = false;
        List<Airburst> detonating = new ArrayList<>();
        long now = State.now(p);
        for (UUID id : ids) {
            // An impact already claimed this input's target. Do not fall back to a second direct cast.
            PayloadContact contact = PAYLOAD_CONTACTS.get(id);
            if (contact != null && contact.mode() == 0 && contact.acceptedAt(now)) {
                found = true;
                continue;
            }
            if (!(level.getEntity(id) instanceof Projectile carrier)
                || carrier.getOwner() != p || !RangedCompatibility.projectileActive(carrier)
                || carrier.distanceToSqr(p) > range * range) continue;
            CompoundTag tag = carrier.getPersistentData();
            if (!tag.getBooleanOr("blastPayload", false) || tag.getIntOr("blastMode", 0) != 0
                || !ownsPayload(p,tag)) continue;
            found = true;
            if (carrier instanceof NetheriteArrowEntity arrow && NetheriteArrowItem.remaining(arrow) == 0) {
                tag.remove("blastPayload");
                continue;
            }
            int strength = Mth.clamp(tag.getIntOr("blastStrength", 0), 0, Balance.BLAST_COST[0].length - 1);
            if (!state.spend(Balance.BLAST_COST[0][strength])) {
                RootServices.msg(p,"message.conceptpowers.energy.low");
                break;
            }
            tag.remove("blastPayload");
            detonating.add(new Airburst(carrier,carrier.position(),strength));
            if (carrier instanceof NetheriteArrowEntity arrow) NetheriteArrowItem.consumeBlast(arrow);
            else carrier.discard();
        }
        // Claim every paid payload before the first blast can trigger another projectile's effects.
        for (Airburst burst : detonating)
            blast(level,p,burst.position(),0,burst.strength(),playerData.getBooleanOr("terrain", false),false,burst.carrier());
        return found;
    }

    private static boolean ownsPayload(ServerPlayer player, CompoundTag payload) {
        UUID caster = payload.read("blastCaster", UUIDUtil.CODEC).orElse(null);
        return caster == null || player.getUUID().equals(caster);
    }

    /** Called once after the projectile's native launch initialization has completed. */
    public static void attachLaunch(ServerPlayer player,Projectile projectile,ShotVolley.Context shot){
        if (!ExplosionMode.canArmTarget(shot.mode()) || !shot.claim(projectile,"explosion")) return;
        CompoundTag tag=projectile.getPersistentData();
        tag.putBoolean("blastPayload",true);
        tag.putInt("blastMode",shot.mode());
        tag.putInt("blastStrength",shot.strength());
        tag.store("blastCaster", UUIDUtil.CODEC, player.getUUID());
        CompoundTag playerData = State.of(player).tag();
        if (shot.firstMember()) playerData.remove(AIRBURST_VOLLEY);
        if (shot.mode() == 0) {
            ListTag members = playerData.getListOrEmpty(AIRBURST_VOLLEY);
            members.add(volleyMember(projectile.getUUID()));
            playerData.put(AIRBURST_VOLLEY, members);
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true) public void impact(ProjectileImpactEvent e){
        Projectile carrier = e.getProjectile();
        if (!(carrier.level() instanceof ServerLevel level)) return;
        CompoundTag payload = carrier.getPersistentData();
        if (!payload.getBooleanOr("blastPayload", false)) return;
        ServerPlayer caster = carrier.getOwner() instanceof ServerPlayer player && level == player.level()
            && ownsPayload(player, payload)
            && carrier.distanceToSqr(player) <= Math.pow(Balance.RANGE[State.of(player).tier()], 2) ? player : null;
        int mode = payload.getIntOr("blastMode", 0);
        if (!ExplosionMode.canArmTarget(mode)) {
            payload.remove("blastPayload");
            return;
        }
        int strength = Mth.clamp(payload.getIntOr("blastStrength", 0), 0, Balance.BLAST_COST[mode].length - 1);
        HitResult hit = e.getRayTraceResult();
        if (hit.getType() == HitResult.Type.MISS) return;
        Entity entity = hit instanceof EntityHitResult target ? target.getEntity() : null;
        BlockPos block = hit instanceof BlockHitResult surface ? surface.getBlockPos().immutable() : null;
        if (entity == null && block == null) return;
        long now = level.getServer().overworld().getGameTime();
        PayloadContact prior = PAYLOAD_CONTACTS.get(carrier.getUUID());
        if (prior == null || !prior.acceptedAt(now))
            PAYLOAD_CONTACTS.put(carrier.getUUID(), new PayloadContact(now, mode, e));
        IMPACT_CASTS.addLast(new ImpactCast(level,caster,entity,block,mode,strength,carrier,e));
    }
    @SubscribeEvent public void melee(AttackEntityEvent e){
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        State s = State.of(p);
        if (s.power() != Power.EXPLOSION || !hasContactPreparation(s, State.now(p))) return;
        s.tag().remove("blastPendingUntil");
        arm(p, e.getTarget(), null, s.mode(), s.strength());
    }
}
