package dev.conceptpowers;

/** Server-authoritative v0.3 defaults. Speeds are blocks/second, never blocks/tick. */
public final class Balance {
    private Balance() {}
    public static final long[] XP = {0,500,4020,20000,200000};
    public static double NETHERITE_ARROW_SPEED = 1.35;
    public static final double[] CAPACITY = {100,200,500,1200,1000000};
    public static final double[] REGEN = {10,25,100,400,10000000};
    public static final double[] RANGE = {32,48,64,96,160};
    public static final double[] LIGHT_COST = {2,3,5,9,20}, LIGHT_DELTA = {12,16,20,25,30}, LIGHT_CAP = {18,24,30,36,44};
    public static final double[] STRONG_COST = {6,11,22,40,100}, STRONG_DELTA = {32,44,58,76,100}, STRONG_CAP = {42,58,76,100,130};
    public static final double[] IMPULSE_INTERVAL = {.3,.25,.2,.15,.1}, IMPACT_CAP = {5,7,10,14,20};
    public static double IMPACT_SLOPE = .20;
    public static final double[] IMPACT_PLAYER_REDUCTION = {.2,.3,.4,.5,.6}, DASH_FALL_REDUCTION = {.2,.3,.4,.5,.6};
    public static final int[] CHARGE_EXTRA_TICKS = {20,30,40,50,60};
    public static final double[] CHARGE_DELTA_SPEED = {30,50,80,130,200}, CHARGE_MIN_DAMAGE = {16.8,30.8,56,98,168};
    public static final double[] CHARGE_SHATTER_RADIUS = {0,1,2,3,4.5}, CHARGE_EXTRA_MANA = {8,16,32,64,160};
    public static final int[] CHARGE_SHATTER_BUDGET = {0,12,40,100,256};
    public static double CHARGE_SPEED_LIMIT = 300;
    public static final double[] FLIGHT_SPEED = {10,12,15,18,24};
    public static final double FLIGHT_COST_PER_SECOND = 6;
    public static final double[] HEALTH_FRACTION = {.9,.75,.6,.45,.3}, POSITION_RANGE = {64,128,256,512,2048};
    public static final double MELEE_COST = 5, BOW_COST = 8;
    public static double POSITION_BASE=20,POSITION_PER_BLOCK=.5,HUNGER_COST=40;
    public static final double[][] BLAST_COST = {{6,9,16,28,50},{16,26,50,100,180},{28,46,90,180,320},{80,160,400,1000,5000}};
    public static final double[][] BLAST_DAMAGE = {{11,16,23,32,45},{20,28,40,58,84},{32,46,68,100,144},{80,112,160,240,320}};
    public static final double[][] BLAST_RADIUS = {{3,3.5,4.25,5.25,6.5},{4,4.75,5.75,7,8.5},{5.5,6.5,8,10,12.5},{8,10,14,18,24}};
    public static final double[][] BLAST_TERRAIN = {{3,4,5.5,7.5,10},{4,5.5,7,9,12},{5.5,7,9,12,16},{7,9,12,15,20}};
    public static final double[][] TERRAIN_RADIUS = {{2,2.75,3.5,4.5,6},{3,4,5,6.5,8},{4.5,5.5,7,9,11},{6,8,10,13,16}};
    public static final double[] BLAST_RESISTANCE = {.2,.3,.4,.5,.6};
    public static final int[] BOMB_LIMIT = {3,5,8,12,24};
}
