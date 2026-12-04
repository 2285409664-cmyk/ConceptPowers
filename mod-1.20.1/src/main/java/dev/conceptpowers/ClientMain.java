package dev.conceptpowers;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.player.Player;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;
import net.minecraftforge.client.event.*;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid=ConceptPowers.MODID,value=Dist.CLIENT)
public final class ClientMain {
    public static final KeyMapping CAST=new KeyMapping("key.conceptpowers.cast",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_R,"key.categories.conceptpowers");
    public static final KeyMapping PREPARE=new KeyMapping("key.conceptpowers.prepare",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_V,"key.categories.conceptpowers");
    public static CompoundTag data=new CompoundTag();
    private static boolean lastR,lastV,lastUse,consumedV;
    private static boolean queuedRPress,queuedVPress,scrollConsumedV;
    private static final LightPushInput lightPushInput=new LightPushInput();
    private static LocalPlayer lightPushPlayer;
    private static ClientLevel lightPushLevel;
    private static int lightPushRoute,lightPushStrength;
    private static boolean haveMeleeResetCounter;
    private static long meleeResetCounter,preparationEpoch,visualUseEpoch;
    private static boolean havePreparationEpoch,visualUseEligible;
    private static int visualUseId;
    private static boolean visualLoad;
    private static long nextPreviewRequestAt;
    private static long visualUseStartedAt;
    private static ItemStack visualWeapon=ItemStack.EMPTY;
    private static long vStarted;
    private static long lastJumpPress;
    private static ItemStack previousMain=ItemStack.EMPTY,previousOff=ItemStack.EMPTY;
    private static int previousSlot=-1;
    @EventBusSubscriber(modid = ConceptPowers.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        @SubscribeEvent public static void clientSetup(net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent event) {
            event.enqueueWork(NockedArrowProperties::register);
        }
        @SubscribeEvent public static void keys(RegisterKeyMappingsEvent event) {
            event.register(CAST);
            event.register(PREPARE);
        }
        @SubscribeEvent public static void renderer(EntityRenderersEvent.RegisterRenderers event) {
            event.registerEntityRenderer(ModItems.NETHERITE_ARROW_ENTITY.get(), NetheriteArrowRenderer::new);
        }
        @SubscribeEvent public static void overlays(RegisterGuiOverlaysEvent event) { ClientOverlays.register(event); }
        @SubscribeEvent public static void particles(RegisterParticleProvidersEvent event) { MaterialBlastParticle.register(event); }
        @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) { BombSurfaceLayer.register(event); }
    }
    static boolean selfDestructSelected() {
        return data.getInt("power") == 1 && data.getInt("mode") == ExplosionMode.SELF_DESTRUCT;
    }
    private static void enforceSelfDestructRoute() {
        if (selfDestructSelected() && data.getInt("route") != 0) data.putInt("route", 0);
    }
    static void selectMode(int mode) {
        data.putInt("mode", mode);
        enforceSelfDestructRoute();
    }
    public static void accept(CompoundTag n){
        if(n==null)return;
        long nextCounter=n.getLong("meleeResetCounter");
        long nextEpoch=n.getLong("preparationEpoch");
        var mc=Minecraft.getInstance();
        if(mc.player!=null)MomentumService.receiveLightStep(mc.player,n.getInt("lightStepTicks"));
        if(mc.player!=null&&data.getBoolean("rocketActive")&&!n.getBoolean("rocketActive")){
            mc.player.getAbilities().mayfly=n.getBoolean("nativeMayfly");
            mc.player.getAbilities().flying=n.getBoolean("nativeFlying");
        }
        boolean epochChanged=havePreparationEpoch&&nextEpoch!=preparationEpoch;
        if(epochChanged){
            invalidateWeaponVisual();
            if(mc.player!=null)mc.player.attackStrengthTicker=0;
        }
        preparationEpoch=nextEpoch;havePreparationEpoch=true;
        // The first snapshot establishes a baseline. Only a subsequent server-paid
        // reset may clear local attack preparation and Minecraft's miss delay.
        if(!epochChanged&&haveMeleeResetCounter&&nextCounter!=meleeResetCounter&&mc.player!=null){
            mc.player.attackStrengthTicker=1_000_000;
            mc.missTime=0;
        }
        meleeResetCounter=nextCounter;haveMeleeResetCounter=true;data=n;
        enforceSelfDestructRoute();
        validateLightPush();
        AbilityHud.acceptSnapshot();
    }
    public static boolean showsNetheriteNock(net.minecraft.world.entity.LivingEntity user, ItemStack weapon) {
        if (user == null || !user.isUsingItem() || user.getUseItem() != weapon) return false;
        if (user instanceof net.minecraft.client.player.RemotePlayer) {
            return user.getPersistentData().getBoolean(NockedBowFrame.TRACKED_AMMO);
        }
        return user.getProjectile(weapon).is(ModItems.NETHERITE_ARROW.get());
    }

    static void bowAmmo(Net.BowAmmo packet) {
        var level = Minecraft.getInstance().level;
        if (level != null && level.getEntity(packet.id()) instanceof net.minecraft.client.player.RemotePlayer archer)
            archer.getPersistentData().putBoolean(NockedBowFrame.TRACKED_AMMO, packet.netherite());
    }

    static void arrowFlight(Net.ArrowFlight packet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(packet.id()) instanceof AbstractArrow arrow)) return;
        ((ArrowFlightAccess)arrow).conceptpowers$setEmbedded(packet.embedded());
        arrow.setPos(packet.position());
        arrow.setOldPosAndRot();
        arrow.setDeltaMovement(packet.velocity());
    }

    public static void motion(int id,double x,double y,double z,int inertiaTicks,int lightStepTicks,int selfDashTailTicks){
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        var entity = level.getEntity(id);
        if (entity == null || entity instanceof Player player
                && (!player.isAlive() || player.isSpectator())) return;
        entity.setDeltaMovement(x, y, z);
        MomentumService.receiveInertia(entity, inertiaTicks, selfDashTailTicks);
        MomentumService.receiveLightStep(entity, lightStepTicks);
    }
    public static void rewoundVehicle(Net.RewoundVehicle packet) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        var root = level.getEntity(packet.id());
        if (root == null) return;
        // Remote boats and minecarts otherwise keep interpolating towards their pre-rewind destination.
        root.moveTo(packet.x(), packet.y(), packet.z(), packet.yaw(), packet.pitch());
        root.getSelfAndPassengers().forEach(member -> {
            var vehicle = member.getVehicle();
            if (vehicle != null) vehicle.positionRider(member);
            member.lerpMotion(0, 0, 0);
            member.lerpTo(member.getX(), member.getY(), member.getZ(), member.getYRot(), member.getXRot(), 0, true);
            member.setOldPosAndRot();
            member.fallDistance = 0;
        });
    }

    public static long snapshotAgeTicks(){return AbilityHud.snapshotAgeTicks();}
    static boolean down(KeyMapping mapping){
        var key=mapping.getKey();long window=Minecraft.getInstance().getWindow().getWindow();
        return key.getType()==InputConstants.Type.MOUSE?GLFW.glfwGetMouseButton(window,key.getValue())==GLFW.GLFW_PRESS
            :key.getValue()>=0&&InputConstants.isKeyDown(window,key.getValue());
    }
    @SubscribeEvent public static void keyPress(InputEvent.Key e){
        if(e.getAction()!=GLFW.GLFW_PRESS)return;
        boolean cast=CAST.matches(e.getKey(),e.getScanCode());
        if(cast){queuedRPress=true;lightPushCastPressed();}
        if(PREPARE.matches(e.getKey(),e.getScanCode()))queuedVPress=true;
        var options=Minecraft.getInstance().options;
        if(options.keyJump.matches(e.getKey(),e.getScanCode()))jumpPressed();
        if(!cast)lightPushMovementPressed(
            (options.keyUp.matches(e.getKey(),e.getScanCode())?LightPushInput.FORWARD:0)
            |(options.keyDown.matches(e.getKey(),e.getScanCode())?LightPushInput.BACK:0)
            |(options.keyLeft.matches(e.getKey(),e.getScanCode())?LightPushInput.LEFT:0)
            |(options.keyRight.matches(e.getKey(),e.getScanCode())?LightPushInput.RIGHT:0));
    }
    @SubscribeEvent public static void mousePress(InputEvent.MouseButton.Post e){
        if(e.getAction()!=GLFW.GLFW_PRESS)return;
        boolean cast=CAST.matchesMouse(e.getButton());
        if(cast){queuedRPress=true;lightPushCastPressed();}
        if(PREPARE.matchesMouse(e.getButton()))queuedVPress=true;
        var options=Minecraft.getInstance().options;
        if(options.keyJump.matchesMouse(e.getButton()))jumpPressed();
        if(!cast)lightPushMovementPressed(
            (options.keyUp.matchesMouse(e.getButton())?LightPushInput.FORWARD:0)
            |(options.keyDown.matchesMouse(e.getButton())?LightPushInput.BACK:0)
            |(options.keyLeft.matchesMouse(e.getButton())?LightPushInput.LEFT:0)
            |(options.keyRight.matchesMouse(e.getButton())?LightPushInput.RIGHT:0));
    }
    @SubscribeEvent public static void screenOpening(ScreenEvent.Opening e){
        if(e.getNewScreen()!=null)cancelLightPush(true);
    }
    private static boolean canCollectLightPushInput(){
        var mc=Minecraft.getInstance();
        return mc.player!=null&&mc.level!=null&&mc.screen==null&&mc.player.isAlive()&&!mc.player.isSpectator()
            &&data.getInt("power")==2&&data.getInt("mode")==0
            &&(data.getInt("route")==0||mc.player.isShiftKeyDown()||down(mc.options.keyShift));
    }
    private static boolean canPrepareLightPush(){
        return canCollectLightPushInput()&&Math.abs(Minecraft.getInstance().player.getXRot())<=70;
    }
    private static void rememberLightPushContext(){
        var mc=Minecraft.getInstance();
        lightPushPlayer=mc.player;lightPushLevel=mc.level;
        lightPushRoute=data.getInt("route");lightPushStrength=data.getInt("strength");
    }
    private static void lightPushCastPressed(){
        // Camera movement can cross 70 degrees between the native R event and
        // CAST_ON in the same tick. Capture held keys now; decide pitch at send.
        boolean eligible = canCollectLightPushInput();
        lightPushInput.castPressed(eligible, eligible ? heldMovementDirections() : 0);
        if(lightPushInput.active())rememberLightPushContext();
    }
    private static void lightPushMovementPressed(int pressedDirections){
        if(pressedDirections==0)return;
        validateLightPush();
        if(!lightPushInput.active())return;
        lightPushInput.movementPressed(heldMovementDirections() | pressedDirections);
    }
    private static int heldMovementDirections(){
        var options = Minecraft.getInstance().options;
        return (options.keyUp.isDown() ? LightPushInput.FORWARD : 0)
            | (options.keyDown.isDown() ? LightPushInput.BACK : 0)
            | (options.keyLeft.isDown() ? LightPushInput.LEFT : 0)
            | (options.keyRight.isDown() ? LightPushInput.RIGHT : 0);
    }
    private static void validateLightPush(){
        if(!lightPushInput.active())return;
        var mc=Minecraft.getInstance();
        boolean sameWorld=mc.player==lightPushPlayer&&mc.level==lightPushLevel;
        if(!sameWorld||mc.player==null||mc.screen!=null||!mc.player.isAlive()||mc.player.isSpectator()
            ||data.getInt("power")!=2||data.getInt("mode")!=0||data.getInt("route")!=lightPushRoute
            ||data.getInt("strength")!=lightPushStrength)cancelLightPush(sameWorld);
        // Pitch and Shift select the action at R; neither changes an existing preparation.
    }
    private static void cancelLightPush(boolean notifyServer){
        boolean active=lightPushInput.active();
        lightPushInput.clear();lightPushPlayer=null;lightPushLevel=null;
        var mc=Minecraft.getInstance();
        if(active&&notifyServer&&mc.player!=null&&mc.getConnection()!=null)Net.action(Net.LIGHT_CANCEL,0);
    }
    private static void sendLightPushDirection(){
        validateLightPush();
        if (!lightPushInput.active()) return;
        int direction=lightPushInput.takeDirection(heldMovementDirections());
        if(direction==0)return;
        lightPushPlayer=null;lightPushLevel=null;
        Net.action(Net.LIGHT_MOVE,direction);
    }
    private static void jumpPressed(){
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.screen!=null||!data.getBoolean("rocketActive")){lastJumpPress=0;return;}
        long now=System.nanoTime();
        if(lastJumpPress!=0&&now-lastJumpPress<=350_000_000L){
            Net.action(Net.ROCKET_HOVER,0);data.putBoolean("rocketHovering",!data.getBoolean("rocketHovering"));lastJumpPress=0;
        }else lastJumpPress=now;
    }
    private static boolean heldStackChanged(ItemStack current,ItemStack previous){
        // Cataclysm updates its draw-animation component every tick; inventory sync can
        // replace that stack without a weapon swap. The server decides same-item swaps.
        return current!=previous&&!(RangedCompatibility.isCataclysmBow(current)&&current.getItem()==previous.getItem());
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if (event.phase != TickEvent.Phase.END) return;
        boolean rocketUsed=RocketItem.consumeClientUseObserved();
        boolean eventR=queuedRPress,eventV=queuedVPress,scrollUsed=scrollConsumedV;
        queuedRPress=queuedVPress=scrollConsumedV=false;
        boolean clickedR=false,clickedV=false;
        while(CAST.consumeClick())clickedR=true;
        while(PREPARE.consumeClick())clickedV=true;
        var mc=Minecraft.getInstance();if(mc.player==null){
            cancelLightPush(false);
            lastR=lastV=lastUse=false;haveMeleeResetCounter=false;meleeResetCounter=0;
            havePreparationEpoch=visualUseEligible=false;preparationEpoch=visualUseEpoch=0;visualWeapon=ItemStack.EMPTY;
            previousMain=previousOff=ItemStack.EMPTY;previousSlot=-1;data=new CompoundTag();AbilityHud.clear();return;
        }
        validateLightPush();
        if(heldStackChanged(mc.player.getMainHandItem(),previousMain)||mc.player.getInventory().selected!=previousSlot
            ||heldStackChanged(mc.player.getOffhandItem(),previousOff)&&(NativeWeaponCharge.resolve(mc.player.getOffhandItem(),mc.player).isPresent()||NativeWeaponCharge.resolve(previousOff,mc.player).isPresent())){
            data.putBoolean("bowReady",false);visualUseEligible=false;
        }
        previousMain=mc.player.getMainHandItem();previousOff=mc.player.getOffhandItem();previousSlot=mc.player.getInventory().selected;
        if(data.getBoolean("rocketActive")){
            mc.player.getAbilities().mayfly=true;mc.player.getAbilities().flying=data.getBoolean("rocketHovering");
            mc.player.getAbilities().setFlyingSpeed(Math.max(.01F,data.getFloat("rocketFlightSpeed")));
            if(data.getBoolean("rocketHovering"))mc.player.stopFallFlying();
        }else lastJumpPress=0;
        boolean r=down(CAST),v=down(PREPARE),use=down(mc.options.keyUse);
        // A complete short click may be queued and used by vanilla between our
        // physical-key polls. Release after that use packet even if no poll saw down.
        if(!use&&(lastUse||rocketUsed))Net.action(Net.ROCKET_RELEASE,0);
        lastUse=use;
        boolean permitted=mc.screen==null||mc.screen instanceof PowerScreen;
        if(!permitted){if(lastR)Net.action(Net.CAST_OFF,0);lastR=r;lastV=v;consumedV=true;return;}
        boolean pressedR=eventR||!lastR&&(r||clickedR),pressedV=eventV||!lastV&&(v||clickedV);
        if(pressedV){vStarted=System.nanoTime();consumedV=scrollUsed;}
        if(pressedR){
            if(v||pressedV){consumedV=true;Net.action(Net.SECONDARY,0);if(mc.screen instanceof PowerScreen)mc.setScreen(null);}
            else if(mc.screen==null)Net.action(Net.CAST_ON,0);
        }
        if(!r&&(lastR||pressedR))Net.action(Net.CAST_OFF,0);
        if(v&&!consumedV&&System.nanoTime()-vStarted>=180_000_000L&&mc.screen==null){
            consumedV=true;Net.action(Net.CAST_OFF,0);mc.setScreen(new PowerScreen());
        }
        if(!v&&(lastV||pressedV)){
            if(mc.screen instanceof PowerScreen)mc.setScreen(null);
            else if(!consumedV)Net.action(Net.PREPARE,0);
        }
        sendLightPushDirection();
        lastR=r;lastV=v;
    }
    @SubscribeEvent public static void scroll(InputEvent.MouseScrollingEvent e){
        var mc=Minecraft.getInstance();
        if(mc.player!=null&&down(PREPARE)&&mc.screen==null){
            consumedV=scrollConsumedV=true;int power=data.getInt("power"),max=power==1?4:power==3?3:2;
            if(power!=0&&power!=3){int mode=Math.floorMod(data.getInt("mode")+(e.getScrollDelta()>0?1:-1),max);selectMode(mode);Net.action(Net.MODE,mode);}
            e.setCanceled(true);
        }
    }
    /** Both V+R and the menu use this path, before the authoritative toggle reply arrives. */
    public static void beforeAction(int action){
        if(action==Net.CAST_ON){
            lightPushInput.castSent(canPrepareLightPush());
            if(lightPushInput.active())rememberLightPushContext();
        }else if(action==Net.SECONDARY||action==Net.MODE||action==Net.ROUTE||action==Net.CHOOSE
            ||action==Net.STRENGTH||action==Net.PREPARE||action==Net.LIGHT_CANCEL)cancelLightPush(false);
        if(action==Net.SECONDARY&&data.getInt("power")==3)invalidateWeaponVisual();
    }
    private static void invalidateWeaponVisual(){
        var mc=Minecraft.getInstance();
        if(visualUseEligible&&mc.player!=null&&mc.level!=null&&mc.player.isUsingItem()
            &&!heldStackChanged(mc.player.getUseItem(),visualWeapon)){
            ItemStack item=mc.player.getUseItem();
            int natural=(int)Math.min(Integer.MAX_VALUE,Math.max(0,mc.level.getGameTime()-visualUseStartedAt));
            // Undo only this local full-draw preview; server preparation is independent.
            mc.player.useItemRemaining=Math.max(0,item.getUseDuration()-natural);
            RangedCompatibility.setBowVisualUseTime(item,natural);
        }
        visualUseEligible=false;
        data.putBoolean("bowReady",false);data.putBoolean("currentDrawMayRestore",false);
    }
    @SubscribeEvent public static void beginWeaponVisual(LivingEntityUseItemEvent.Start e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()!=mc.player||!e.getEntity().level().isClientSide)return;
        // A draw that predates the toggle never inherits readiness from a later snapshot.
        visualUseEpoch=preparationEpoch;
        visualUseId=visualUseId==Integer.MAX_VALUE?1:visualUseId+1;
        visualUseStartedAt=mc.level.getGameTime();visualWeapon=e.getItem();
        var profile=NativeWeaponCharge.resolve(e.getItem(),mc.player).orElse(null);
        visualUseEligible=data.getInt("power")==3&&data.getBoolean("attackRestore")
            &&data.getBoolean("bowReady")&&profile!=null;
        visualLoad=visualUseEligible&&profile.mode()==NativeWeaponCharge.Mode.LOAD;
        if(visualLoad){
            nextPreviewRequestAt=Long.MIN_VALUE;
            int id=visualUseId;
            // Native prediction sends use after this Start listener returns. Queue behind that packet.
            mc.tell(()->requestLoadPreview(id));
        }
    }
    private static void requestLoadPreview(int id){
        var mc=Minecraft.getInstance();
        if(!visualUseEligible||!visualLoad||visualUseId!=id||data.getInt("drawPreviewId")==id
            ||mc.player==null||mc.level==null||!mc.player.isUsingItem()
            ||heldStackChanged(mc.player.getUseItem(),visualWeapon)||mc.level.getGameTime()<nextPreviewRequestAt)return;
        // Input can be throttled on a busy tick. Retry the same id without authorizing or paying twice.
        nextPreviewRequestAt=mc.level.getGameTime()+10;
        Net.action(Net.DRAW_PREVIEW,id);
    }
    @SubscribeEvent public static void bowVisual(LivingEntityUseItemEvent.Tick e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()!=mc.player||!e.getEntity().level().isClientSide||!visualUseEligible
            ||visualUseEpoch!=preparationEpoch||data.getInt("power")!=3||!data.getBoolean("attackRestore")
            ||!data.getBoolean("bowReady")||heldStackChanged(e.getItem(),visualWeapon))return;
        if(visualLoad){
            requestLoadPreview(visualUseId);
            if(data.getInt("drawPreviewId")!=visualUseId)return;
        }else if(!data.getBoolean("currentDrawMayRestore")||!data.contains("currentDrawCost")
            ||data.getDouble("energy")+1e-7<data.getDouble("currentDrawCost"))return;
        // Only the server knows the threshold observed during this player's natural draw.
        if(!net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString()
            .equals(data.getString("chargeWeapon")))return;
        int fullDraw=data.getInt("nativeFullDrawTicks");
        if(!ChargeObservation.validDuration(fullDraw,e.getItem().getUseDuration()))return;
        e.setDuration(Math.min(e.getDuration(),Math.max(0,e.getItem().getUseDuration()-fullDraw)));
        RangedCompatibility.setBowVisualUseTime(e.getItem(),fullDraw);
    }
    @SubscribeEvent public static void emptySwing(PlayerInteractEvent.LeftClickEmpty e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()==mc.player&&e.getLevel().isClientSide&&data.getInt("power")==3&&data.getBoolean("attackRestore"))
            Net.action(Net.EMPTY_SWING,0);
    }
}
