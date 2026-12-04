package dev.conceptpowers;

/** Preserves actual press ordering when several input events precede one client tick. */
final class LightPushInput {
    static final int FORWARD=1,BACK=2,LEFT=4,RIGHT=8;
    private boolean castQueued,waiting;
    private boolean directionHeldAtCast;
    private int direction;

    void castPressed(boolean eligibleSelfPush, int heldDirections){
        clear();
        // Eligibility excludes pitch: CAST_ON chooses the final pitch branch.
        castQueued=eligibleSelfPush;
        if (eligibleSelfPush && validDirection(heldDirections)) {
            direction = heldDirections;
            directionHeldAtCast = true;
        }
    }

    void castSent(boolean directional){
        castQueued=false;
        waiting=directional;
        if(!directional)clear();
    }

    void movementPressed(int heldDirections){
        if(!active() || directionHeldAtCast || !validDirection(heldDirections))return;
        // Adjacent presses can form a diagonal before the next tick. Preserve a
        // completed quick tap if its key was already released before another press.
        if(direction==0||(heldDirections&direction)==direction)direction=heldDirections;
    }

    int takeDirection(int heldNow){
        if(!waiting)return 0;
        int result = direction != 0 ? direction : heldNow;
        if(!validDirection(result))return 0;
        clear();
        return result;
    }

    boolean active(){return castQueued||waiting;}
    void clear(){castQueued=waiting=directionHeldAtCast=false;direction=0;}

    private static boolean validDirection(int mask){
        return (mask&~15)==0&&(((mask&FORWARD)!=0?1:0)-((mask&BACK)!=0?1:0)!=0
            ||((mask&LEFT)!=0?1:0)-((mask&RIGHT)!=0?1:0)!=0);
    }
}
