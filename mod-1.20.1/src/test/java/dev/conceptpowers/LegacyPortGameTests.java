package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class LegacyPortGameTests {
    @GameTest(template = "volley_empty")
    public static void recipesAndRocketData(GameTestHelper helper) {
        var recipes = helper.getLevel().getRecipeManager();
        for (String id : List.of("cross_rocket", "memory_bottle", "netherite_arrow", "rocket_merge")) {
            helper.assertTrue(recipes.byKey(new ResourceLocation("conceptpowers", id)).isPresent(), "Missing recipe " + id);
        }
        ItemStack rocket = RocketItem.full(6000);
        rocket.setHoverName(Component.literal("Launch #2"));
        CompoundTag fuel = ItemData.get(rocket);
        fuel.putInt(RocketItem.FUEL, 3500);
        ItemData.put(rocket, fuel);
        ItemStack loaded = ItemStack.of(rocket.save(new CompoundTag()));
        helper.assertTrue(RocketItem.remaining(loaded) == 3500 && RocketItem.capacity(loaded) == 6000, "Fuel persistence");
        helper.assertTrue(!RocketItem.pristine(loaded) && loaded.getHoverName().getString().equals("Launch #2"), "Used rocket and custom name");
        List<Component> help = new ArrayList<>();
        loaded.getItem().appendHoverText(loaded, helper.getLevel(), help, TooltipFlag.Default.NORMAL);
        helper.assertTrue(help.stream().allMatch(line -> line.getContents() instanceof TranslatableContents)
                && help.size() >= 3, "Rocket tooltip should be translated by the receiving client");
        helper.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void arrowChargesSurvivePickupAndSave(GameTestHelper helper) {
        var level = helper.getLevel();
        var shooter = helper.spawn(EntityType.SKELETON, new BlockPos(2, 2, 2));
        ItemStack ammo = new ItemStack(ModItems.NETHERITE_ARROW.get());
        var arrow = (NetheriteArrowEntity) ModItems.NETHERITE_ARROW.get().createArrow(level, ammo, shooter);
        helper.assertTrue(NetheriteArrowItem.remaining(arrow) == 10, "New arrow charges");
        for (int i = 0; i < 3; i++) helper.assertTrue(NetheriteArrowItem.consumeBlast(arrow), "Detonation " + i);
        CompoundTag saved = new CompoundTag();
        arrow.saveWithoutId(saved);
        var reloaded = new NetheriteArrowEntity(ModItems.NETHERITE_ARROW_ENTITY.get(), level);
        reloaded.load(saved);
        helper.assertTrue(NetheriteArrowItem.remaining(reloaded.getPickupItem()) == 7, "Reloaded arrow pickup charges");
        helper.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void recordAndDrinkAfterSavingBottle(GameTestHelper helper) {
        var player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "BottleTest"));
        State.of(player).tag().putInt("power", Power.RESTORATION.ordinal());
        player.setHealth(18);
        RestorationService.record(player);
        helper.assertTrue(RestorationService.preview(player).getInt("count") == 1, "Record health");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.MEMORY_BOTTLE.get()));
        RestorationService.record(player);
        ItemStack bottle = player.getInventory().items.stream().filter(stack -> stack.is(ModItems.MEMORY_BOTTLE.get())
                && ItemData.get(stack).contains(RestorationService.BOTTLE_RECORD)).findFirst().orElseThrow();
        player.setHealth(12);
        ItemStack loaded = ItemStack.of(bottle.save(new CompoundTag()));
        loaded.finishUsingItem(helper.getLevel(), player);
        helper.assertTrue(player.getHealth() == 18 && State.of(player).energy() < State.of(player).cap(),
                "Drink restores original health and spends energy");
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 90)
    public static void delayedBlastUsesTranslatedFuseMessage(GameTestHelper helper) {
        class Recipient extends FakePlayer {
            Component latest = Component.empty();
            Recipient() { super(helper.getLevel(), new GameProfile(UUID.randomUUID(), "BlastTest")); }
            @Override public void displayClientMessage(Component message, boolean actionBar) { latest = message; }
        }
        Recipient caster = new Recipient();
        State state = State.of(caster);
        state.tag().putInt("power", Power.EXPLOSION.ordinal());
        state.tag().putInt("mode", 1);
        var target = helper.spawn(EntityType.IRON_GOLEM, new BlockPos(3, 2, 3));
        target.setNoAi(true);
        target.setNoGravity(true);
        float original = target.getHealth();
        ExplosionService.prepare(caster);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(
                new net.minecraftforge.event.entity.player.AttackEntityEvent(caster, target));
        helper.assertTrue(caster.latest.getContents() instanceof TranslatableContents contents
                    && contents.getKey().equals("message.conceptpowers.explosion.armed")
                    && contents.getArgs().length == 1 && contents.getArgs()[0].equals(3),
                "Server must send the fuse translation key and duration to the client");
        helper.runAfterDelay(30, () -> helper.assertTrue(target.getHealth() == original, "Fuse ended too early"));
        helper.runAfterDelay(65, () -> {
            helper.assertTrue(target.getHealth() < original, "Delayed blast must hurt the target");
            helper.succeed();
        });
    }

    @GameTest(template = "volley_empty")
    public static void directionalPushConsumesOneCast(GameTestHelper helper) {
        var player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "MomentumTest"));
        State state = State.of(player);
        state.tag().putInt("power", Power.MOMENTUM.ordinal());
        player.setYRot(0);
        player.setXRot(0);
        MomentumService.cast(player);
        helper.assertTrue(MomentumService.selfLightPending(player), "Horizontal push should wait for movement input");
        MomentumService.moveSelfLight(player, 1);
        double energy = state.energy();
        helper.assertTrue(player.getDeltaMovement().z > 0 && energy < state.cap(), "Forward push and energy cost");
        MomentumService.moveSelfLight(player, 1);
        helper.assertTrue(!MomentumService.selfLightPending(player) && state.energy() == energy, "One push per cast");
        helper.succeed();
    }
}
