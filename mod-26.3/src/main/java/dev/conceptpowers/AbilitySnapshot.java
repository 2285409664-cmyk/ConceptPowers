package dev.conceptpowers;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

/** The HUD and quick menu read the same server snapshot on both supported game versions. */
final class AbilitySnapshot {
    private AbilitySnapshot() {}
    static CompoundTag forPlayer(ServerPlayer p) {
        State s=State.of(p);CompoundTag n=new CompoundTag();
        n.putInt("power",s.power().ordinal());n.putInt("tier",s.tier());n.putInt("mode",s.mode());n.putInt("strength",s.strength());
        n.putInt("route",s.tag().getIntOr("route", 0));n.putDouble("energy",s.energy());n.putDouble("cap",s.cap());
        n.putInt("lightStepTicks",MomentumService.remainingLightStep(p));
        n.putLong("xp",s.tag().getLongOr("xp", 0L));n.putLong("wait",s.recoveryWaitTicks());
        // Use the server's configured thresholds; client defaults may be different.
        int tier=s.tier();
        n.putLong("tierXpStart",Balance.XP[tier]);
        n.putLong("tierXpNext",tier<Balance.XP.length-1?Balance.XP[tier+1]:-1);
        n.putLong("waitTotal",State.RECOVERY_DELAY_TICKS);n.putBoolean("recovering",s.recovering());
        n.putBoolean("terrain",s.tag().getBooleanOr("terrain", false));n.putBoolean("attackRestore",s.tag().getBooleanOr("attackRestore", false));
        WeaponReadiness weapon = WeaponRestorationService.view(p);
        n.putBoolean("bowReady",weapon.bowReady());
        n.putLong("preparationEpoch",weapon.epoch());
        n.putInt("nativeFullDrawTicks",weapon.fullDrawTicks());
        n.putString("chargeWeapon",weapon.weaponId());
        if(weapon.canRestoreDraw()){
            n.putBoolean("currentDrawMayRestore",true);
            n.putDouble("currentDrawCost",weapon.drawCost());
            if(weapon.paidPreviewId()>0)n.putInt("drawPreviewId",weapon.paidPreviewId());
        }
        n.putLong("meleeResetCounter",s.tag().getLongOr("meleeResetCounter", 0L));
        n.putBoolean("rocketActive",RocketService.isActive(p));
        n.putBoolean("rocketHovering",RocketService.isHovering(p));
        n.putFloat("rocketFlightSpeed",RocketService.flyingSpeed(p));
        n.putBoolean("nativeMayfly",p.getAbilities().mayfly);n.putBoolean("nativeFlying",p.getAbilities().flying);
        n.putBoolean("hasRecords",RestorationService.hasRecords(p));
        if(s.power()==Power.EXPLOSION)n.putInt("arrowBlasts",ExplosionService.selectedArrowCharges(p));
        if(s.power()==Power.RESTORATION){
            n.put("restorePreview",RestorationService.preview(p));
            n.put("positionMarkers",RestorationService.positionMarkers(p));
        }
        if(s.power()==Power.MOMENTUM){
            n.put("chargePreview",ChargedProjectileService.preview(p));
            n.putBoolean("selfLightPending",MomentumService.selfLightPending(p));
            n.putInt("lightAirRemaining",MomentumService.lightAirRemaining(p));
            n.putInt("lightAirLimit",MomentumService.lightAirLimit(p));
        }
        return n;
    }
}
