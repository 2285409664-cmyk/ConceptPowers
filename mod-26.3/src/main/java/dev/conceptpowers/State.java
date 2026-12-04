package dev.conceptpowers;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/** Persistent data lives on the player, not in an unbounded global player map. */
public final class State {
    public static final long RECOVERY_DELAY_TICKS = RecoveryCycle.DELAY_TICKS;
    private static final String RECOVERY_START = "recoveryStartedAt";
    private static final String RECOVERY_MIGRATED = "recoveryCycleV1";
    private final ServerPlayer player;
    private final CompoundTag data;
    private State(ServerPlayer p) {
        player=p;
        CompoundTag parent=p.getPersistentData();
        if(!parent.contains("conceptpowers")) {
            CompoundTag initial=new CompoundTag();
            initial.putDouble("energy",100);
            initial.putInt("strength",0);
            parent.put("conceptpowers",initial);
        }
        data=parent.getCompoundOrEmpty("conceptpowers");
        if(!data.getBooleanOr(RECOVERY_MIGRATED, false)) {
            long start=RecoveryCycle.migrate(now(p),data.contains("lastUse"),data.getLongOr("lastUse", 0L),tier()==4,energy(),cap());
            setRecoveryStart(start);
            data.putBoolean(RECOVERY_MIGRATED,true);
            data.remove("lastUse");
        }
        // Observing tier five also discards an earlier tier's countdown, so
        // switching back down cannot unexpectedly resurrect that old timer.
        if(tier()==4)data.remove(RECOVERY_START);
    }
    public static State of(ServerPlayer p) { return new State(p); }
    public static long now(ServerPlayer p) { return p.level().getServer().overworld().getGameTime(); }
    public CompoundTag tag() { return data; }
    public Power power() { return Power.values()[Mth.clamp(data.getIntOr("power", 0),0,3)]; }
    public int tier() {
        long xp=data.getLongOr("xp", 0L); int t=0;
        while(t<4 && xp>=Balance.XP[t+1]) t++;
        return t;
    }
    public int strength() { return Mth.clamp(data.getIntOr("strength", 0),0,tier()); }
    public int mode() { return data.getIntOr("mode", 0); }
    public double cap() { return Balance.CAPACITY[tier()]; }
    public double energy() { return Mth.clamp(data.getDoubleOr("energy", 0D),0,cap()); }
    public boolean spend(double cost) {
        if(!Double.isFinite(cost)||cost<0||energy()+1e-7<cost)return false;
        finishRecoveryIfFull();
        data.putDouble("energy",Math.max(0,energy()-cost)); used(); return true;
    }
    public void used() {
        finishRecoveryIfFull();
        setRecoveryStart(RecoveryCycle.begin(recoveryStart(),now(player),tier()==4));
    }
    private long recoveryStart() {
        return data.contains(RECOVERY_START)?data.getLongOr(RECOVERY_START, 0L):RecoveryCycle.IDLE;
    }
    private void setRecoveryStart(long start) {
        if(start==RecoveryCycle.IDLE)data.remove(RECOVERY_START);
        else data.putLong(RECOVERY_START,start);
    }
    private void finishRecoveryIfFull() {
        if(RecoveryCycle.finished(recoveryStart(),now(player),tier()==4,energy(),cap()))
            data.remove(RECOVERY_START);
    }
    public long recoveryWaitTicks() {
        return RecoveryCycle.waitTicks(recoveryStart(),now(player),tier()==4);
    }
    public boolean recovering() {
        return energy()<cap() && recoveryWaitTicks()==0;
    }
    public void tick() {
        long now=now(player);
        if(data.contains("regenTick")&&data.getLongOr("regenTick", 0L)==now)return;
        data.putLong("regenTick",now);
        data.putDouble("energy",RecoveryCycle.recover(recoveryStart(),now,tier()==4,energy(),cap(),Balance.REGEN[tier()]/20));
        finishRecoveryIfFull();
    }
    public void addXp(int points) {
        if(points>0)data.putLong("xp",Math.min(Long.MAX_VALUE-points,data.getLongOr("xp", 0L))+points);
    }
}
