package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class SelfDestructGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "self_destruct_routes"), SelfDestructGameTests::selfDestructRoutes);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "self_destruct_projectiles"), SelfDestructGameTests::selfDestructProjectiles);
        });
    }

    private static FakePlayer caster(GameTestHelper test) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "SelfBlastTest"));
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(1, 160, 1))));
        RootServices.action(player, Net.CHOOSE, Power.EXPLOSION.ordinal());
        State.of(player).tag().putBoolean("terrain", false);
        return player;
    }

    public static void selfDestructRoutes(GameTestHelper test) {
        var player = caster(test);
        player.setPos(player.position().add(0, 48, 0));
        var state = State.of(player);
        var target = test.spawn(EntityTypes.COW, 1, 2, 1);
        var explosions = new ExplosionService();
        double energy = state.energy();
        float health = player.getHealth();
        try {
            for (int route : new int[]{1, 2}) {
                RootServices.action(player, Net.MODE, 2);
                RootServices.action(player, Net.ROUTE, route);
                if (route == 2) RootServices.action(player, Net.CAST_ON, 0);
                RootServices.action(player, Net.PREPARE, 0);
                test.assertTrue(state.tag().getLongOr("blastPendingUntil", 0L) > State.now(player),
                    "The ordinary eight-second fuse must be ready before switching");
                RootServices.action(player, Net.MODE, 3);
                test.assertTrue(state.tag().getIntOr("route", -1) == 0,
                    "Selecting self-destruct must immediately select the caster");
                RootServices.action(player, Net.ROUTE, route);
                test.assertTrue(state.mode() == 3 && state.tag().getIntOr("route", -1) == 0,
                    "Self-destruct must normalize the old route and reject selecting it again");
                test.assertTrue(state.tag().getLongOr("blastPendingUntil", 0L) <= State.now(player),
                    "Selecting self-destruct must cancel the previous contact preparation");
                if (route == 2) {
                    player.setShiftKeyDown(true);
                    RootServices.action(player, Net.CAST_ON, 0);
                    test.assertTrue(state.energy() == energy && player.getHealth() == health,
                        "A held R from the previous mode must not become a new self-destruct press");
                    RootServices.action(player, Net.CAST_OFF, 0);
                    player.setShiftKeyDown(false);
                }
                RootServices.action(player, Net.PREPARE, 0);
                test.assertTrue(state.tag().getLongOr("blastPendingUntil", 0L) <= State.now(player),
                    "V in self-destruct must not prepare a contact or projectile");
                // Simulate an older save with a pending contact in self-destruct mode.
                state.tag().putLong("blastPendingUntil", State.now(player) + 200);
                explosions.melee(new AttackEntityEvent(player, target));
                state.tag().remove("blastPendingUntil");
                RootServices.action(player, Net.CAST_ON, 0);
                RootServices.action(player, Net.CAST_OFF, 0);
                test.assertTrue(state.energy() == energy && player.getHealth() == health,
                    "A menu change, melee hit or ordinary R press must not pay for an explosion");
            }
            state.tag().putInt("route", 2);
            state.tag().putLong("blastPendingUntil", State.now(player) + 200);
            new RootServices().login(new PlayerEvent.PlayerLoggedInEvent(player));
            test.assertTrue(state.tag().getIntOr("route", -1) == 0 && state.tag().getLongOr("blastPendingUntil", 0L) <= State.now(player),
                "Logging into an old self-destruct save must repair its route and pending contact");
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            player.setShiftKeyDown(true);
            RootServices.action(player, Net.CAST_ON, 0);
            test.assertTrue(player.getOffhandItem().isEmpty() && player.getHealth() == 1
                    && state.energy() == energy - Balance.BLAST_COST[3][0],
                "Sneak+R must spend exactly one self-destruct cost and trigger the caster's own totem");
            test.succeed();
        } finally {
            target.discard();
            player.discard();
        }
    }

    private static Snowball launch(GameTestHelper test, FakePlayer player, ItemStack source) {
        var ball = new Snowball(EntityTypes.SNOWBALL, test.getLevel());
        ball.setOwner(player);
        ball.setPos(player.getEyePosition().add(0, 2, 0));
        ball.setNoGravity(true);
        try (var scope = ShotVolley.enterSource(source, player)) {
            test.assertTrue(test.getLevel().addFreshEntity(ball), "The test projectile must spawn");
        }
        return ball;
    }

    public static void selfDestructProjectiles(GameTestHelper test) {
        var player = caster(test);
        var state = State.of(player);
        double energy = state.energy();
        var target = test.spawn(EntityTypes.COW, 1, 2, 1);
        target.setPos(player.position().add(2, 0, 0));
        target.setNoAi(true);
        target.setNoGravity(true);
        var source = new ItemStack(Items.SNOWBALL, 3);
        player.setItemInHand(InteractionHand.MAIN_HAND, source);
        RootServices.action(player, Net.ROUTE, 2);
        RootServices.action(player, Net.MODE, 2);
        RootServices.action(player, Net.PREPARE, 0);
        ShotVolley.beginExternal(player, source, new Event() {});
        var fired = launch(test, player, source);
        test.assertTrue(fired.getPersistentData().getBooleanOr("blastPayload", false)
                && fired.getPersistentData().getIntOr("blastMode", -1) == 2,
            "An eight-second projectile must carry its selected fuse at launch");
        RootServices.action(player, Net.MODE, 3);
        var late = launch(test, player, source);
        RootServices.action(player, Net.PREPARE, 0);
        ShotVolley.beginExternal(player, source, new Event() {});
        var fresh = launch(test, player, source);
        test.assertTrue(!late.getPersistentData().getBooleanOr("blastPayload", false) && !fresh.getPersistentData().getBooleanOr("blastPayload", false),
            "Neither a late volley sibling nor a new V shot may gain a payload in self-destruct");
        new ExplosionService().impact(new ProjectileImpactEvent(fired, new EntityHitResult(target)));
        test.runAfterDelay(3, () -> {
            var data = BombData.get(test.getLevel());
            try {
                int count = 0;
                for (var entry : data.bombs) {
                    if (!(entry instanceof CompoundTag bomb) || bomb.read("owner", net.minecraft.core.UUIDUtil.CODEC).filter(player.getUUID()::equals).isEmpty()) continue;
                    long remaining = bomb.getLongOr("due", 0L) - State.now(player);
                    test.assertTrue(bomb.getIntOr("mode", -1) == 2 && remaining > 150 && remaining <= 160,
                        "The projectile fired before the switch must retain its original eight-second fuse");
                    count++;
                }
                test.assertTrue(count == 1 && state.energy() == energy - Balance.BLAST_COST[2][0],
                    "Only the already-fired, normally armed projectile may place and pay for a bomb");
                test.succeed();
            } finally {
                fired.discard();
                late.discard();
                fresh.discard();
                target.discard();
                player.discard();
                ShotVolley.invalidate(player);
            }
        });
    }
}
