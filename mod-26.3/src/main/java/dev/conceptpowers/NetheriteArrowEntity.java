package dev.conceptpowers;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import java.util.UUID;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** The actual pickup stack carries its spent charge count back to the inventory. */
public final class NetheriteArrowEntity extends AbstractArrow {
    private static final EntityDataAccessor<Integer> ATTACHED_ID=SynchedEntityData.defineId(NetheriteArrowEntity.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> OFFSET_X=SynchedEntityData.defineId(NetheriteArrowEntity.class,EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> OFFSET_Y=SynchedEntityData.defineId(NetheriteArrowEntity.class,EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> OFFSET_Z=SynchedEntityData.defineId(NetheriteArrowEntity.class,EntityDataSerializers.FLOAT);
    private @Nullable UUID attachedTarget;
    private CompoundTag attachedPart = new CompoundTag();
    private Vec3 partOffset = Vec3.ZERO;
    private static final byte RESUME_FLIGHT = 104;
    private BlockPos embeddedBlock;
    private Vec3 impactVelocity = Vec3.ZERO;
    private boolean triedEmbeddedBlock;
    private boolean clientEntityImpact;
    private boolean clientWasAttached;
    public NetheriteArrowEntity(EntityType<? extends NetheriteArrowEntity> type, Level level) {
        super(type, level);
    }

    public NetheriteArrowEntity(Level level, LivingEntity shooter, ItemStack ammo, @Nullable ItemStack weapon) {
        super(ModItems.NETHERITE_ARROW_ENTITY.get(), shooter, level, ammo, weapon);
        getPersistentData().putInt(NetheriteArrowItem.BLASTS, NetheriteArrowItem.remaining(ammo));
    }

    public NetheriteArrowEntity(Level level, double x, double y, double z, ItemStack ammo) {
        super(ModItems.NETHERITE_ARROW_ENTITY.get(), x, y, z, level, ammo, null);
        getPersistentData().putInt(NetheriteArrowItem.BLASTS, NetheriteArrowItem.remaining(ammo));
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder){
        super.defineSynchedData(builder);
        builder.define(ATTACHED_ID,-1);builder.define(OFFSET_X,0F);builder.define(OFFSET_Y,0F);builder.define(OFFSET_Z,0F);
    }

    @Override public void shoot(double x,double y,double z,float velocity,float inaccuracy){
        // Bow shootFromRotation, crossbows and dispensers all reach this one entry point.
        // Only the launch speed is scaled; the shooter's inherited motion is added afterwards.
        clientEntityImpact=false;
        super.shoot(x,y,z,(float)(velocity*Balance.NETHERITE_ARROW_SPEED),inaccuracy);
        if(!level().isClientSide())MomentumService.queueFullMotion(this);
    }

    @Override protected void onHitBlock(BlockHitResult hit) {
        if (!level().isClientSide()) {
            BlockPos block = hit.getBlockPos();
            if (!block.equals(embeddedBlock)) triedEmbeddedBlock = false;
            embeddedBlock = block.immutable();
            impactVelocity = getDeltaMovement();
        }
        super.onHitBlock(hit);
    }

    private boolean attachedToEntity() {
        return attachedTarget != null;
    }

    boolean readyForHeldBlast(boolean terrain, boolean periodicBlastDue) {
        if (!terrain || attachedToEntity()) return periodicBlastDue;
        if (isInGround()) {
            return embeddedBlock != null && !triedEmbeddedBlock
                && level().getWorldBorder().isWithinBounds(embeddedBlock) && !impactBlockIsClear();
        }
        if (!periodicBlastDue) return false;
        // If this movement step hits terrain, let the native impact supply the blast center.
        // Otherwise an airburst just outside the wall can consume a second charge on contact.
        Vec3 start = position();
        return level().clip(new ClipContext(start, start.add(getDeltaMovement()), ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, this)).getType() == HitResult.Type.MISS;
    }

    Vec3 blastPosition(boolean terrain) {
        return terrain && isInGround() && embeddedBlock != null
            ? Vec3.atCenterOf(embeddedBlock) : position();
    }

    private boolean impactBlockIsClear() {
        return level().getBlockState(embeddedBlock).getCollisionShape(level(), embeddedBlock, CollisionContext.of(this)).isEmpty();
    }

    void resumeAfterBlast() {
        if (isRemoved() || !isInGround() || attachedToEntity() || embeddedBlock == null) return;
        // A protected or blast-resistant block should cost at most one attempt per hold.
        triedEmbeddedBlock = true;
        if (!level().getWorldBorder().isWithinBounds(embeddedBlock) || !impactBlockIsClear()) return;
        setInGround(false);
        inGroundTime = 0;
        shakeTime = 0;
        setDeltaMovement(impactVelocity);
        needsSync = true;
        embeddedBlock = null;
        level().broadcastEntityEvent(this, RESUME_FLIGHT);
        MomentumService.queueFullMotion(this);
    }

    @Override public void handleEntityEvent(byte event) {
        if (event == RESUME_FLIGHT) {
            setInGround(false);
            inGroundTime = 0;
            shakeTime = 0;
        } else super.handleEntityEvent(event);
    }

    @Override
    protected void onHitEntity(EntityHitResult hit) {
        if (level().isClientSide()) {
            // Only the server decides whether to attach or bounce. End this tick's client piercing loop.
            clientEntityImpact = true;
            return;
        }
        if (attachedToEntity()) return;
        super.onHitEntity(hit);
        if (!isRemoved() && !attachedToEntity()) MomentumService.queueFullMotion(this);
    }

    /** Called after vanilla has completed an accepted entity hit, including enchantments and the impact sound. */
    public void attachAfterSuccessfulHit(EntityHitResult hit) {
        if (isRemoved()) return;
        Entity target = hit.getEntity();
        Entity parent=MultipartTargets.root(target);
        if(parent==null){
            // Stop at the contact point even when a mod supplies an invalid parent chain.
            setPos(hit.getLocation());releaseAttachment();needsSync=true;
            return;
        }
        attachedPart=MultipartTargets.capture(target);
        Entity anchor=MultipartTargets.resolve(parent,attachedPart);
        partOffset=hit.getLocation().subtract(anchor.position());
        attachedTarget=parent.getUUID();entityData.set(ATTACHED_ID,parent.getId());
        syncOffset(hit.getLocation().subtract(parent.position()));
        setPos(hit.getLocation());setDeltaMovement(Vec3.ZERO);setNoPhysics(true);setNoGravity(true);
        setCritArrow(false);setInGround(true);shakeTime=0;needsSync=true;
    }
    private void syncOffset(Vec3 offset){
        entityData.set(OFFSET_X,(float)offset.x);entityData.set(OFFSET_Y,(float)offset.y);entityData.set(OFFSET_Z,(float)offset.z);
    }
    private Vec3 syncedOffset(){return new Vec3(entityData.get(OFFSET_X),entityData.get(OFFSET_Y),entityData.get(OFFSET_Z));}
    private void releaseAttachment(){
        attachedTarget=null;attachedPart=new CompoundTag();partOffset=Vec3.ZERO;
        entityData.set(ATTACHED_ID,-1);setNoPhysics(false);setNoGravity(false);setInGround(false);setDeltaMovement(Vec3.ZERO);
    }

    @Override public byte getPierceLevel(){return clientEntityImpact||attachedTarget!=null||entityData.get(ATTACHED_ID)>=0?0:super.getPierceLevel();}

    @Override public void tick(){
        if(level().isClientSide()){
            clientEntityImpact = false;
            if(entityData.get(ATTACHED_ID)>=0){
                clientWasAttached=true;
            }else if(clientWasAttached){
                // Server released the same arrow after its target died/left. Undo the
                // local attachment flags, including the temporary piercing-loop guard.
                clientWasAttached=false;
                setNoPhysics(false);setNoGravity(false);setInGround(false);shakeTime=0;
            }
        }
        if(attachedTarget!=null||entityData.get(ATTACHED_ID)>=0){
            Entity target=level() instanceof ServerLevel server?attachedTarget==null?null:server.getEntity(attachedTarget):level().getEntity(entityData.get(ATTACHED_ID));
            if(target!=null&&target.isAlive()){
                baseTick();
                if(!level().isClientSide()){
                    boolean hadPart=!attachedPart.isEmpty();
                    Entity anchor=MultipartTargets.resolve(target,attachedPart);
                    if(hadPart&&anchor==target)partOffset=syncedOffset();
                    Vec3 position=anchor.position().add(partOffset);
                    entityData.set(ATTACHED_ID,target.getId());
                    // Clients need only the renderable parent and its current relative offset.
                    // Mod part UUIDs/IDs need not match across the network.
                    syncOffset(position.subtract(target.position()));
                    setPos(position);
                }else setPos(target.position().add(syncedOffset()));
                setDeltaMovement(Vec3.ZERO);
                setNoPhysics(true);setNoGravity(true);setInGround(true);shakeTime=0;inGroundTime++;
                if(!level().isClientSide())tickDespawn();
                return;
            }
            if(level().isClientSide()){baseTick();setDeltaMovement(Vec3.ZERO);return;}
            // A killed, removed or dimension-changing target releases the same physical arrow for pickup.
            releaseAttachment();
        }
        if(!level().isClientSide()&&tickCount<3)MomentumService.queueFullMotion(this);
        boolean wasEmbedded = isInGround();
        if (!wasEmbedded) embeddedBlock = null;
        super.tick();
        // Run after native impact processing. Native physics can otherwise overwrite the restored velocity.
        if (!wasEmbedded && isInGround() && embeddedBlock != null && getOwner() instanceof ServerPlayer owner) {
            ExplosionService.tick(owner);
        }
    }

    @Override public void addAdditionalSaveData(ValueOutput tag){
        super.addAdditionalSaveData(tag);
        if (embeddedBlock != null && isInGround() && !attachedToEntity()) {
            tag.putLong("DrillBlock", embeddedBlock.asLong());
            tag.putDouble("DrillVelocityX", impactVelocity.x);
            tag.putDouble("DrillVelocityY", impactVelocity.y);
            tag.putDouble("DrillVelocityZ", impactVelocity.z);
        }
        if(attachedTarget!=null){
            tag.store("AttachedTarget", net.minecraft.core.UUIDUtil.CODEC, attachedTarget);
            tag.putFloat("AttachX",entityData.get(OFFSET_X));tag.putFloat("AttachY",entityData.get(OFFSET_Y));tag.putFloat("AttachZ",entityData.get(OFFSET_Z));
            if(!attachedPart.isEmpty())tag.store("AttachedPart",CompoundTag.CODEC,attachedPart);
            tag.putDouble("PartX",partOffset.x);tag.putDouble("PartY",partOffset.y);tag.putDouble("PartZ",partOffset.z);
        }
    }

    @Override public void readAdditionalSaveData(ValueInput tag){
        super.readAdditionalSaveData(tag);
        if (tag.getLong("DrillBlock").isPresent()) {
            embeddedBlock = BlockPos.of(tag.getLongOr("DrillBlock", 0L));
            impactVelocity = new Vec3(tag.getDoubleOr("DrillVelocityX", 0.0),
                tag.getDoubleOr("DrillVelocityY", 0.0), tag.getDoubleOr("DrillVelocityZ", 0.0));
        }
        if(tag.read("AttachedTarget", net.minecraft.core.UUIDUtil.CODEC).isPresent()){
            attachedTarget=tag.read("AttachedTarget", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
            entityData.set(OFFSET_X,tag.getFloatOr("AttachX", 0F));entityData.set(OFFSET_Y,tag.getFloatOr("AttachY", 0F));entityData.set(OFFSET_Z,tag.getFloatOr("AttachZ", 0F));
            attachedPart=tag.read("AttachedPart",CompoundTag.CODEC).orElseGet(CompoundTag::new);
            Vec3 fallback = syncedOffset();
            partOffset = new Vec3(tag.getDoubleOr("PartX", fallback.x), tag.getDoubleOr("PartY", fallback.y), tag.getDoubleOr("PartZ", fallback.z));
        }
    }

    @Override
    protected ItemStack getDefaultPickupItem() {
        return new ItemStack(ModItems.NETHERITE_ARROW.get());
    }

    @Override
    protected ItemStack getPickupItem() {
        ItemStack pickup = super.getPickupItem();
        CompoundTag data = ItemData.get(pickup);
        int charges = NetheriteArrowItem.remaining(this);
        if (charges == NetheriteArrowItem.MAX_BLASTS) data.remove(NetheriteArrowItem.BLASTS);
        else data.putInt(NetheriteArrowItem.BLASTS, charges);
        ItemData.put(pickup, data);
        return pickup;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        return !source.is(DamageTypeTags.IS_EXPLOSION) && super.hurtServer(level, source, amount);
    }

    @Override
    public boolean ignoreExplosion(Explosion explosion) {
        return true;
    }
}
