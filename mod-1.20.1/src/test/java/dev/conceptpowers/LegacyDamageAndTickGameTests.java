package dev.conceptpowers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class LegacyDamageAndTickGameTests {
    @GameTest(template = "volley_empty")
    public static void legacyMobDamageWindow(GameTestHelper helper) {
        var pig = helper.spawn(EntityType.PIG, new BlockPos(2, 2, 2));
        var hit = pig.damageSources().generic();
        float initial = pig.getHealth();
        helper.assertTrue(pig.hurt(hit, 2) && pig.invulnerableTime == 17, "Mob receives seven protected ticks");
        helper.assertTrue(!pig.hurt(hit, 2) && pig.getHealth() == initial - 2, "Equal hit must be rejected");
        pig.invulnerableTime = 15;
        helper.assertTrue(pig.hurt(hit, 4) && pig.getHealth() == initial - 4, "Stronger hit must deal only the difference");
        helper.assertTrue(pig.invulnerableTime == 15, "Difference damage must not restart immunity");
        pig.invulnerableTime = 10;
        helper.assertTrue(pig.hurt(hit, 2) && pig.invulnerableTime == 17, "Next full hit starts a fresh window");
        helper.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void customCooldownAtAcceptedWrite(GameTestHelper helper) {
        var pig = helper.spawn(EntityType.PIG, new BlockPos(2, 2, 2));
        var hit = new LegacyIncomingDamage(pig, pig.damageSources().generic(), 2);
        MinecraftForge.EVENT_BUS.post(hit);
        // Another mixin can change the value at PUTFIELD after all incoming-event listeners have run.
        helper.assertTrue(hit.resolveInvulnerabilityTicks(30) == 24, "A custom twenty-tick effective window scales to fourteen");
        helper.assertTrue(hit.resolveInvulnerabilityTicks(8) == 8, "A counter already below threshold stays intact");

        var player = helper.makeMockSurvivalPlayer();
        var playerHit = new LegacyIncomingDamage(player, player.damageSources().generic(), 2);
        MinecraftForge.EVENT_BUS.post(playerHit);
        helper.assertTrue(playerHit.resolveInvulnerabilityTicks(30) == 30 && playerHit.resolveInvulnerabilityTicks(8) == 8,
            "Both long and short write values on players must pass through");
        helper.assertTrue(player.hurt(player.damageSources().generic(), 2) && player.invulnerableTime == 20,
            "A native survival-player hit retains the vanilla counter");

        var modifier = new CustomCooldown(pig);
        MinecraftForge.EVENT_BUS.register(modifier);
        try {
            helper.assertTrue(pig.hurt(pig.damageSources().generic(), 2) && pig.invulnerableTime == 24,
                "Native hurt must apply an earlier listener's custom duration at the accepted write");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(modifier);
            player.discard();
        }
        helper.succeed();
    }

    public static final class CustomCooldown {
        private final LivingEntity target;
        public CustomCooldown(LivingEntity target) { this.target = target; }

        @SubscribeEvent public void incoming(LegacyIncomingDamage event) {
            if (event.getEntity() == target) event.setInvulnerabilityTicks(30);
        }
    }

    @GameTest(template = "volley_empty")
    public static void bracketsRealArrowTick(GameTestHelper helper) {
        var arrow = helper.spawn(EntityType.ARROW, new BlockPos(2, 2, 2));
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(.25, 0, 0);
        var observer = new ArrowTickObserver(arrow);
        MinecraftForge.EVENT_BUS.register(observer);
        try {
            Vec3 start = arrow.position();
            helper.getLevel().tickNonPassenger(arrow);
            helper.assertTrue(start.equals(observer.before), "Pre-tick should see the arrow at its original position");
            helper.assertTrue(arrow.position().equals(observer.after) && !start.equals(observer.after),
                    "Post-tick should see the native arrow movement");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(observer);
            arrow.discard();
        }
        helper.succeed();
    }

    public static final class ArrowTickObserver {
        private final Arrow arrow;
        private Vec3 before, after;

        ArrowTickObserver(Arrow arrow) { this.arrow = arrow; }

        @SubscribeEvent public void before(LegacyEntityTick.Pre event) {
            if (event.getEntity() == arrow) before = arrow.position();
        }

        @SubscribeEvent public void after(LegacyEntityTick.Post event) {
            if (event.getEntity() == arrow) after = arrow.position();
        }
    }
}
