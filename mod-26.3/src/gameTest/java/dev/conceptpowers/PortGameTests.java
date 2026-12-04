package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class PortGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(id("restoration"), PortGameTests::restoration);
            registry.register(id("momentum"), PortGameTests::momentum);
            registry.register(id("explosion"), PortGameTests::explosion);
            registry.register(id("recipes"), PortGameTests::recipes);
            registry.register(id("combat"), PortGameTests::combat);
        });
    }

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(ConceptPowers.MODID, name);
    }

    private static FakePlayer player(GameTestHelper test, Power power) {
        FakePlayer player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "PortTest"));
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(1, 2, 1))));
        RootServices.action(player, Net.CHOOSE, power.ordinal());
        return player;
    }

    private static void restoration(GameTestHelper test) {
        FakePlayer player = player(test, Power.RESTORATION);
        RootServices.action(player, Net.PREPARE, 0);
        var stack = State.of(player).tag().getCompoundOrEmpty("records").getListOrEmpty(player.getStringUUID());
        var saved = stack.getCompoundOrEmpty(0);
        // Emulate a pre-update save and append through the normal input path.
        for (int i = 1; i < 100; i++) stack.add(saved.copy());
        RootServices.action(player, Net.PREPARE, 0);
        test.assertTrue(RestorationService.preview(player).getIntOr("count", 0) == 101, "All 101 records must remain on the stack");
        player.setHealth(4.0F);
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(player.getHealth() == player.getMaxHealth(), "R must restore saved health");
        test.assertTrue(RestorationService.preview(player).getIntOr("count", 0) == 100, "R must consume exactly one record");
        test.assertTrue(State.of(player).energy() < State.of(player).cap(), "Restoring health must cost energy");
        // Two slots of the 128-record burst have already been used; the imported history used none.
        for (int i = 0; i < 127; i++) RootServices.action(player, Net.PREPARE, 0);
        test.assertTrue(stack.size() == 226, "the remaining 126 slots must be usable alongside older records");
        test.runAfterDelay(1, () -> {
            RootServices.action(player, Net.PREPARE, 0);
            test.assertTrue(stack.size() == 226, "one tick must not refill a whole slot");
        });
        test.runAfterDelay(2, () -> {
            RootServices.action(player, Net.PREPARE, 0);
            RootServices.action(player, Net.PREPARE, 0);
            test.assertTrue(stack.size() == 227, "exactly one slot refills after two ticks");
            test.succeed();
        });
    }

    private static void momentum(GameTestHelper test) {
        FakePlayer player = player(test, Power.MOMENTUM);
        RootServices.action(player, Net.MODE, 0);
        player.setOnGround(true);
        player.setXRot(0);
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(MomentumService.selfLightPending(player), "Horizontal self-push must wait for movement input");
        RootServices.action(player, Net.LIGHT_MOVE, LightPushInput.FORWARD);
        test.assertTrue(player.getDeltaMovement().horizontalDistance() > 0.1, "Movement must apply the impulse");
        test.assertTrue(State.of(player).energy() < State.of(player).cap(), "Light push must cost energy");
        test.succeed();
    }

    private static void explosion(GameTestHelper test) {
        FakePlayer player = player(test, Power.EXPLOSION);
        RootServices.action(player, Net.PREPARE, 0);
        test.assertTrue(State.of(player).tag().getLongOr("blastPendingUntil", 0L) > State.now(player), "V must prime the next contact");
        ItemStack stack = new ItemStack(ModItems.NETHERITE_ARROW.get());
        var arrow = ModItems.NETHERITE_ARROW.get().createArrow(test.getLevel(), stack, player, null);
        for (int i = 0; i < 10; i++) {
            test.assertTrue(NetheriteArrowItem.remaining(arrow) == 10 - i, "Each detonation spends one charge");
            test.assertTrue(NetheriteArrowItem.consumeBlast(arrow), "A charged arrow must detonate");
        }
        test.assertTrue(arrow.isRemoved() && !NetheriteArrowItem.consumeBlast(arrow), "Arrow must be spent after ten uses");
        test.succeed();
    }

    private static void combat(GameTestHelper test) {
        var player = player(test, Power.RESTORATION);
        var bow = new ItemStack(Items.BOW);
        var profile = NativeWeaponCharge.resolve(bow, player).orElseThrow();
        test.assertTrue(profile.fullTicks(bow, player) == BowItem.MAX_DRAW_DURATION,
            "The native bow must use its own full draw time");
        var mob = test.spawn(EntityTypes.ZOMBIE, 0, 2, 0);
        mob.hurtServer(test.getLevel(), mob.damageSources().generic(), 1F);
        test.assertTrue(mob.damageCooldownTime == 17, "A mob's first hit must leave seven protected ticks");
        test.succeed();
    }

    private static void recipes(GameTestHelper test) {
        var recipes = test.getLevel().getServer().getRecipeManager();
        for (String name : List.of("cross_rocket", "netherite_arrow", "memory_bottle", "rocket_merge"))
            test.assertTrue(recipes.byKey(ResourceKey.create(Registries.RECIPE, id(name))).isPresent(), "Missing recipe " + name);
        int fuel = RocketItem.BASE_TICKS;
        var input = CraftingInput.of(2, 1, List.of(RocketItem.full(fuel), RocketItem.full(fuel)));
        var match = recipes.getRecipeFor(RecipeType.CRAFTING, input, test.getLevel()).orElseThrow();
        test.assertTrue(RocketItem.remaining(match.value().assemble(input)) == 2 * fuel, "Fresh rocket fuel should add up");
        test.succeed();
    }
}
