package dev.conceptpowers;

/** Standalone regression scenarios for the native homing / finite paid-speed boundary. */
public final class GuidedMomentumChecks {
    public static void main(String[] args) {
        // A paid phantom turns towards +Y. Compensation may change magnitude, never that new direction.
        GuidedMomentum.Result turn=GuidedMomentum.compensate(10,4,3,0,6,false);
        near(turn.y()/turn.x(),.75,"native homing direction");
        check(speed(turn)<=10&&turn.grant()<=6,"no speed or grant above the current paid frame");

        // A wall already reduced a formerly 15-block/tick shot to 6 and spent all but 3 paid speed.
        GuidedMomentum.Result wall=GuidedMomentum.compensate(6,3.8,0,0,3,false);
        check(speed(wall)<6&&wall.grant()<=3,"wall cost is never refilled from the original launch");
        GuidedMomentum.Result next=GuidedMomentum.compensate(speed(wall),speed(wall)*.625,0,0,wall.grant(),false);
        check(next.grant()<=wall.grant()&&speed(next)<=speed(wall),"repeated compensation cannot regenerate wall budget");

        GuidedMomentum.Result lost=GuidedMomentum.compensate(10,9.9,0,0,6,false);
        near(lost.x(),9.9,"losing a target preserves native air drag rather than resetting speed");
        GuidedMomentum.Result stopped=GuidedMomentum.compensate(10,0,0,0,6,true);
        near(speed(stopped),0,"an impact cannot restart a stopped projectile");
        GuidedMomentum.Result exhausted=GuidedMomentum.compensate(6,3.8,0,0,0,false);
        near(exhausted.x(),3.8,"spent authorization has no compensation");
        GuidedMomentum.Result sand=GuidedMomentum.compensate(10,0,0,9,6,true);
        near(sand.z(),9.6,"only the paid portion of sandstorm damping is replaced");
        GuidedMomentum.Result accelerated=GuidedMomentum.compensate(10,12,0,0,6,true);
        near(accelerated.x(),12,"native acceleration is preserved");
        check(accelerated.grant()<=6,"native acceleration does not mint terrain budget");
        GuidedMomentum.Result reflected=GuidedMomentum.compensate(5,-3,0,0,2,false);
        check(reflected.x()<0&&reflected.grant()<=2,"a later reflected flight retains its new direction and reduced budget");
        System.out.println("Guided momentum checks passed");
    }
    private static double speed(GuidedMomentum.Result v){return Math.sqrt(v.x()*v.x()+v.y()*v.y()+v.z()*v.z());}
    private static void near(double value,double expected,String message){check(Math.abs(value-expected)<1e-8,message);}
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}
