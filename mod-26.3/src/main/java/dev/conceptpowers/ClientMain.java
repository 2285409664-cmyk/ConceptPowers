package dev.conceptpowers;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.player.Player;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.*;
import net.minecraft.resources.Identifier;
import org.lwjgl.sdl.SDLMouse;
import java.nio.FloatBuffer;

@Mod(value=ConceptPowers.MODID,dist=Dist.CLIENT)
@EventBusSubscriber(modid=ConceptPowers.MODID,value=Dist.CLIENT)
public final class ClientMain {
    private static final KeyMapping.Category CONTROLS = new KeyMapping.Category(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "controls"));
    public static final KeyMapping CAST=new KeyMapping("key.conceptpowers.cast",InputConstants.Type.KEYBOARD,InputConstants.KEY_R,CONTROLS);
    public static final KeyMapping PREPARE=new KeyMapping("key.conceptpowers.prepare",InputConstants.Type.KEYBOARD,InputConstants.KEY_V,CONTROLS);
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
    public ClientMain(IEventBus bus){
        bus.addListener((RegisterKeyMappingsEvent e)->{e.registerCategory(CONTROLS);e.register(CAST);e.register(PREPARE);});
        bus.addListener((EntityRenderersEvent.RegisterRenderers e)->e.registerEntityRenderer(ModItems.NETHERITE_ARROW_ENTITY.get(),NetheriteArrowRenderer::new));
        bus.addListener(ClientOverlays::register);
        bus.addListener(MaterialBlastParticle::register);
        bus.addListener(BombSurfaceLayer::register);
    }
    static boolean selfDestructSelected() {
        return data.getIntOr("power", 0) == 1 && data.getIntOr("mode", 0) == ExplosionMode.SELF_DESTRUCT;
    }
    private static void enforceSelfDestructRoute() {
        if (selfDestructSelected() && data.getIntOr("route", 0) != 0) data.putInt("route", 0);
    }
    static void selectMode(int mode) {
        data.putInt("mode", mode);
        enforceSelfDestructRoute();
    }
    public static void accept(CompoundTag n){
        if(n==null)return;
        long nextCounter=n.getLongOr("meleeResetCounter", 0L);
        long nextEpoch=n.getLongOr("preparationEpoch", 0L);
        var mc=Minecraft.getInstance();
        if(mc.player!=null)MomentumService.receiveLightStep(mc.player,n.getIntOr("lightStepTicks", 0));
        if(mc.player!=null&&data.getBooleanOr("rocketActive", false)&&!n.getBooleanOr("rocketActive", false)){
            mc.player.getAbilities().mayfly=n.getBooleanOr("nativeMayfly", false);
            mc.player.getAbilities().flying=n.getBooleanOr("nativeFlying", false);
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
            return user.getPersistentData().getBooleanOr(NockedBowFrame.TRACKED_AMMO, false);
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

    public static void motion(Net.Motion packet){
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        var entity = level.getEntity(packet.id());
        if (entity == null || entity instanceof Player player
                && (!player.isAlive() || player.isSpectator())) return;
        entity.setDeltaMovement(packet.x(), packet.y(), packet.z());
        MomentumService.receiveInertia(entity, packet.inertiaTicks(), packet.selfDashTailTicks());
        MomentumService.receiveLightStep(entity, packet.lightStepTicks());
    }
    public static long snapshotAgeTicks(){return AbilityHud.snapshotAgeTicks();}
    static boolean down(KeyMapping mapping){
        var key = mapping.getKey();
        int value = key.getValue();
        if (key.getType() == InputConstants.Type.MOUSE) {
            if (value < 1 || value > 32) return false;
            int buttons = SDLMouse.SDL_GetMouseState((FloatBuffer)null, (FloatBuffer)null);
            return (buttons & (1 << (value - 1))) != 0;
        }
        return value > 0 && InputConstants.isKeyDown(value);
    }
    @SubscribeEvent public static void keyPress(InputEvent.Key e){
        if(e.getAction()!=InputConstants.PRESS)return;
        boolean cast=CAST.matches(e.getKeyEvent());
        if(cast){queuedRPress=true;lightPushCastPressed();}
        if(PREPARE.matches(e.getKeyEvent()))queuedVPress=true;
        var options=Minecraft.getInstance().options;
        if(options.keyJump.matches(e.getKeyEvent()))jumpPressed();
        if(!cast)lightPushMovementPressed(
            (options.keyUp.matches(e.getKeyEvent())?LightPushInput.FORWARD:0)
            |(options.keyDown.matches(e.getKeyEvent())?LightPushInput.BACK:0)
            |(options.keyLeft.matches(e.getKeyEvent())?LightPushInput.LEFT:0)
            |(options.keyRight.matches(e.getKeyEvent())?LightPushInput.RIGHT:0));
    }
    @SubscribeEvent public static void mousePress(InputEvent.MouseButton.Post e){
        if(e.getAction()!=InputConstants.PRESS)return;
        var button = InputConstants.Type.MOUSE.getOrCreate(e.getButton());
        boolean cast=CAST.matches(button);
        if(cast){queuedRPress=true;lightPushCastPressed();}
        if(PREPARE.matches(button))queuedVPress=true;
        var options=Minecraft.getInstance().options;
        if(options.keyJump.matches(button))jumpPressed();
        if(!cast)lightPushMovementPressed(
            (options.keyUp.matches(button)?LightPushInput.FORWARD:0)
            |(options.keyDown.matches(button)?LightPushInput.BACK:0)
            |(options.keyLeft.matches(button)?LightPushInput.LEFT:0)
            |(options.keyRight.matches(button)?LightPushInput.RIGHT:0));
    }
    @SubscribeEvent public static void screenOpening(ScreenEvent.Opening e){
        if(e.getNewScreen()!=null)cancelLightPush(true);
    }
    private static boolean canCollectLightPushInput(){
        var mc=Minecraft.getInstance();
        return mc.player!=null&&mc.level!=null&&mc.gui.screen()==null&&mc.player.isAlive()&&!mc.player.isSpectator()
            &&data.getIntOr("power", 0)==2&&data.getIntOr("mode", 0)==0
            &&(data.getIntOr("route", 0)==0||mc.player.isShiftKeyDown()||down(mc.options.keyShift));
    }
    private static boolean canPrepareLightPush(){
        return canCollectLightPushInput()&&Math.abs(Minecraft.getInstance().player.getXRot())<=70;
    }
    private static void rememberLightPushContext(){
        var mc=Minecraft.getInstance();
        lightPushPlayer=mc.player;lightPushLevel=mc.level;
        lightPushRoute=data.getIntOr("route", 0);lightPushStrength=data.getIntOr("strength", 0);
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
        if(!sameWorld||mc.player==null||mc.gui.screen()!=null||!mc.player.isAlive()||mc.player.isSpectator()
            ||data.getIntOr("power", 0)!=2||data.getIntOr("mode", 0)!=0||data.getIntOr("route", 0)!=lightPushRoute
            ||data.getIntOr("strength", 0)!=lightPushStrength)cancelLightPush(sameWorld);
        // Pitch and Shift select the action at R; neither changes an existing preparation.
    }
    private static void cancelLightPush(boolean notifyServer){
        boolean active=lightPushInput.active();
        lightPushInput.clear();lightPushPlayer=null;lightPushLevel=null;
        var mc=Minecraft.getInstance();
        if(active&&notifyServer&&mc.player!=null&&mc.getConnection()!=null)ClientNet.action(Net.LIGHT_CANCEL,0);
    }
    private static void sendLightPushDirection(){
        validateLightPush();
        if (!lightPushInput.active()) return;
        int direction=lightPushInput.takeDirection(heldMovementDirections());
        if(direction==0)return;
        lightPushPlayer=null;lightPushLevel=null;
        ClientNet.action(Net.LIGHT_MOVE,direction);
    }
    private static void jumpPressed(){
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.gui.screen()!=null||!data.getBooleanOr("rocketActive", false)){lastJumpPress=0;return;}
        long now=System.nanoTime();
        if(lastJumpPress!=0&&now-lastJumpPress<=350_000_000L){
            ClientNet.action(Net.ROCKET_HOVER,0);data.putBoolean("rocketHovering",!data.getBooleanOr("rocketHovering", false));lastJumpPress=0;
        }else lastJumpPress=now;
    }
    private static boolean heldStackChanged(ItemStack current,ItemStack previous){
        // Cataclysm updates its draw-animation component every tick; inventory sync can
        // replace that stack without a weapon swap. The server decides same-item swaps.
        return current!=previous&&!(RangedCompatibility.isCataclysmBow(current)&&current.getItem()==previous.getItem());
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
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
        if(heldStackChanged(mc.player.getMainHandItem(),previousMain)||mc.player.getInventory().getSelectedSlot()!=previousSlot
            ||heldStackChanged(mc.player.getOffhandItem(),previousOff)&&(NativeWeaponCharge.resolve(mc.player.getOffhandItem(),mc.player).isPresent()||NativeWeaponCharge.resolve(previousOff,mc.player).isPresent())){
            data.putBoolean("bowReady",false);visualUseEligible=false;
        }
        previousMain=mc.player.getMainHandItem();previousOff=mc.player.getOffhandItem();previousSlot=mc.player.getInventory().getSelectedSlot();
        if(data.getBooleanOr("rocketActive", false)){
            mc.player.getAbilities().mayfly=true;mc.player.getAbilities().flying=data.getBooleanOr("rocketHovering", false);
            mc.player.getAbilities().setFlyingSpeed(Math.max(.01F,data.getFloatOr("rocketFlightSpeed", 0F)));
            if(data.getBooleanOr("rocketHovering", false))mc.player.stopFallFlying();
        }else lastJumpPress=0;
        boolean r=down(CAST),v=down(PREPARE),use=down(mc.options.keyUse);
        // A complete short click may be queued and used by vanilla between our
        // physical-key polls. Release after that use packet even if no poll saw down.
        if(!use&&(lastUse||rocketUsed))ClientNet.action(Net.ROCKET_RELEASE,0);
        lastUse=use;
        boolean permitted=mc.gui.screen()==null||mc.gui.screen() instanceof PowerScreen;
        if(!permitted){if(lastR)ClientNet.action(Net.CAST_OFF,0);lastR=r;lastV=v;consumedV=true;return;}
        boolean pressedR=eventR||!lastR&&(r||clickedR),pressedV=eventV||!lastV&&(v||clickedV);
        if(pressedV){vStarted=System.nanoTime();consumedV=scrollUsed;}
        if(pressedR){
            if(v||pressedV){consumedV=true;ClientNet.action(Net.SECONDARY,0);if(mc.gui.screen() instanceof PowerScreen)mc.gui.setScreen(null);}
            else if(mc.gui.screen()==null)ClientNet.action(Net.CAST_ON,0);
        }
        if(!r&&(lastR||pressedR))ClientNet.action(Net.CAST_OFF,0);
        if(v&&!consumedV&&System.nanoTime()-vStarted>=180_000_000L&&mc.gui.screen()==null){
            consumedV=true;ClientNet.action(Net.CAST_OFF,0);mc.gui.setScreen(new PowerScreen());
        }
        if(!v&&(lastV||pressedV)){
            if(mc.gui.screen() instanceof PowerScreen)mc.gui.setScreen(null);
            else if(!consumedV)ClientNet.action(Net.PREPARE,0);
        }
        sendLightPushDirection();
        lastR=r;lastV=v;
    }
    @SubscribeEvent public static void scroll(InputEvent.MouseScrollingEvent e){
        var mc=Minecraft.getInstance();
        if(mc.player!=null&&down(PREPARE)&&mc.gui.screen()==null){
            consumedV=scrollConsumedV=true;int power=data.getIntOr("power", 0),max=power==1?4:power==3?3:2;
            if(power!=0&&power!=3){int mode=Math.floorMod(data.getIntOr("mode", 0)+(e.getScrollDeltaY()>0?1:-1),max);selectMode(mode);ClientNet.action(Net.MODE,mode);}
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
        if(action==Net.SECONDARY&&data.getIntOr("power", 0)==3)invalidateWeaponVisual();
    }
    private static void invalidateWeaponVisual(){
        var mc=Minecraft.getInstance();
        if(visualUseEligible&&mc.player!=null&&mc.level!=null&&mc.player.isUsingItem()
            &&!heldStackChanged(mc.player.getUseItem(),visualWeapon)){
            ItemStack item=mc.player.getUseItem();
            int natural=(int)Math.min(Integer.MAX_VALUE,Math.max(0,mc.level.getGameTime()-visualUseStartedAt));
            // Undo only this local full-draw preview; server preparation is independent.
            mc.player.useItemRemaining=Math.max(0,item.getUseDuration(mc.player)-natural);
            RangedCompatibility.setBowVisualUseTime(item,natural);
        }
        visualUseEligible=false;
        data.putBoolean("bowReady",false);data.putBoolean("currentDrawMayRestore",false);
    }
    @SubscribeEvent public static void beginWeaponVisual(LivingEntityUseItemEvent.Start e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()!=mc.player||!e.getEntity().level().isClientSide())return;
        // A draw that predates the toggle never inherits readiness from a later snapshot.
        visualUseEpoch=preparationEpoch;
        visualUseId=visualUseId==Integer.MAX_VALUE?1:visualUseId+1;
        visualUseStartedAt=mc.level.getGameTime();visualWeapon=e.getItem();
        boolean ready=data.getIntOr("power", 0)==3&&data.getBooleanOr("attackRestore", false)&&data.getBooleanOr("bowReady", false);
        var profile=ready?NativeWeaponCharge.resolve(e.getItem(),mc.player).orElse(null):null;
        visualUseEligible=profile!=null;
        visualLoad=visualUseEligible&&profile.mode()==NativeWeaponCharge.Mode.LOAD;
        if(visualLoad){
            nextPreviewRequestAt=Long.MIN_VALUE;
            int id=visualUseId;
            // Native prediction sends use after this Start listener returns. Queue behind that packet.
            mc.schedule(()->requestLoadPreview(id));
        }
    }
    private static void requestLoadPreview(int id){
        var mc=Minecraft.getInstance();
        if(!visualUseEligible||!visualLoad||visualUseId!=id||data.getIntOr("drawPreviewId", 0)==id
            ||mc.player==null||mc.level==null||!mc.player.isUsingItem()
            ||heldStackChanged(mc.player.getUseItem(),visualWeapon)||mc.level.getGameTime()<nextPreviewRequestAt)return;
        // Input can be throttled on a busy tick. Retry the same id without authorizing or paying twice.
        nextPreviewRequestAt=mc.level.getGameTime()+10;
        ClientNet.action(Net.DRAW_PREVIEW,id);
    }
    @SubscribeEvent public static void bowVisual(LivingEntityUseItemEvent.Tick e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()!=mc.player||!e.getEntity().level().isClientSide()||!visualUseEligible
            ||visualUseEpoch!=preparationEpoch||data.getIntOr("power", 0)!=3||!data.getBooleanOr("attackRestore", false)
            ||!data.getBooleanOr("bowReady", false)||heldStackChanged(e.getItem(),visualWeapon))return;
        if(visualLoad){
            requestLoadPreview(visualUseId);
            if(data.getIntOr("drawPreviewId", 0)!=visualUseId)return;
        }else if(!data.getBooleanOr("currentDrawMayRestore", false)||!data.contains("currentDrawCost")
            ||data.getDoubleOr("energy", 0D)+1e-7<data.getDoubleOr("currentDrawCost", 0D))return;
        // Only the server knows the threshold observed during this player's natural draw.
        if(!net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString()
            .equals(data.getStringOr("chargeWeapon", "")))return;
        int fullDraw=data.getIntOr("nativeFullDrawTicks", 0);
        if(!ChargeObservation.validDuration(fullDraw,e.getItem().getUseDuration(mc.player)))return;
        e.setDuration(Math.min(e.getDuration(),Math.max(0,e.getItem().getUseDuration(e.getEntity())-fullDraw)));
        RangedCompatibility.setBowVisualUseTime(e.getItem(),fullDraw);
    }
    @SubscribeEvent public static void emptySwing(PlayerInteractEvent.LeftClickEmpty e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()==mc.player&&e.getLevel().isClientSide()&&data.getIntOr("power", 0)==3&&data.getBooleanOr("attackRestore", false))
            ClientNet.action(Net.EMPTY_SWING,0);
    }
}
