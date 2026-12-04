package dev.conceptpowers;

/** Input ordering checks independent of GLFW, Minecraft and a running server. */
public final class LightPushInputChecks {
    public static void main(String[] args){
        var input=new LightPushInput();
        int forward = LightPushInput.FORWARD;
        int back = LightPushInput.BACK;
        int left = LightPushInput.LEFT;
        int right = LightPushInput.RIGHT;

        for (int i = 0; i < 2; i++) {
            input.castPressed(true, forward);
            require(input.takeDirection(0) == 0, "held movement must wait until CAST_ON is sent");
            input.castSent(true);
            require(input.takeDirection(forward) == forward, "each new R works while W remains held");
            require(input.takeDirection(forward) == 0 && !input.active(), "one R with held W produces one push");
        }

        input.castPressed(true, forward | left);
        input.castSent(true);
        require(input.takeDirection(0) == (forward | left), "releasing keys after R preserves the held diagonal");

        input.castPressed(true, forward);
        input.movementPressed(forward | right);
        input.castSent(true);
        require(input.takeDirection(0) == forward, "a same-tick strafe after R cannot change the held direction");

        input.castSent(true);
        require(input.takeDirection(back | left) == (back | left), "tick-detected casts use the held movement keys");

        input.castPressed(true, forward | back);
        input.castSent(true);
        require(input.takeDirection(forward | back) == 0 && input.active(), "opposed held keys leave the cast waiting");
        require(input.takeDirection(forward) == forward, "releasing S from W+S selects still-held W");

        input.castPressed(true, right);
        input.castSent(false);
        require(input.takeDirection(right) == 0 && !input.active(), "steep aim discards held movement");

        input.castPressed(true, 0);
        input.movementPressed(1);
        require(input.takeDirection(0)==0,"movement must not be sent before CAST_ON");
        input.castSent(true);
        require(input.takeDirection(0)==1,"R then W in one tick retains the new press");

        // The R event collects eligible self-push input even at a steep pitch.
        // Only the later CAST_ON commits the final pitch branch.
        input.castPressed(true, 0);
        input.movementPressed(8);
        input.castSent(true);
        require(input.takeDirection(0)==8,"steep R then shallow CAST_ON retains same-tick movement");
        input.castPressed(true, 0);
        input.movementPressed(8);
        input.castSent(false);
        require(input.takeDirection(0)==0&&!input.active(),"a final steep CAST_ON discards candidate movement");

        input.castPressed(true, 0);
        input.movementPressed(1);
        input.clear();
        input.movementPressed(8);
        input.castSent(true);
        require(input.takeDirection(0)==0,"world or mode cancellation rejects movement from the old candidate");
        input.clear();

        input.castPressed(true, 0);
        input.movementPressed(1);
        input.movementPressed(1|8);
        input.castSent(true);
        require(input.takeDirection(0)==9,"adjacent simultaneous key presses form a diagonal");

        input.castSent(true);
        input.movementPressed(1);
        input.movementPressed(4);
        require(input.takeDirection(0)==1,"a completed quick tap is retained until dispatch");

        input.castSent(true);
        input.movementPressed(1|2);
        input.movementPressed(4|8);
        input.movementPressed(16);
        require(input.takeDirection(0)==0&&input.active(),"opposed and invalid inputs do not consume preparation");
        input.movementPressed(8);
        require(input.takeDirection(0)==8,"a later valid direction can use that preparation");

        input.castSent(true);
        input.movementPressed(1);
        input.castPressed(true, 0);
        input.castSent(true);
        require(input.takeDirection(0)==0,"new R cannot reuse an older direction");
        input.movementPressed(2);
        input.castSent(false);
        require(!input.active()&&input.takeDirection(0)==0,"non-directional actions discard prepared movement");

        input.castPressed(true, 0);
        input.movementPressed(4);
        input.clear();
        input.castSent(true);
        require(input.takeDirection(0)==0,"cancellation clears queued input as well as preparation");
        input.clear();
        require(!input.active(),"cancellation clears sent preparation");
        System.out.println("LightPushInputChecks passed");
    }
    private static void require(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
    }
}
