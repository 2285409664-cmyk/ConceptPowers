package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MemoryBottleGameTests {
    @GameTest(template = "volley_empty")
    public static void namedBottleSurvivesRejectedLaunchAndMissAfterReload(GameTestHelper test) {
        var level = test.getLevel();
        var caster = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BottleThrower"));
        var bound = test.spawn(EntityType.COW, 1, 2, 1);
        var wrong = test.spawn(EntityType.PIG, 2, 2, 1);
        caster.setPos(bound.position());
        level.addNewPlayer(caster);
        State.of(caster).tag().putInt("power", Power.RESTORATION.ordinal());
        State.of(caster).tag().putDouble("energy", 100);
        RestorationService.recordTarget(caster, bound);
        var snapshot = State.of(caster).tag().getCompound("records")
            .getList(bound.getStringUUID(), Tag.TAG_COMPOUND).getCompound(0);
        var data = new CompoundTag();
        data.put(RestorationService.BOTTLE_RECORD, snapshot.copy());
        data.putString("other_mod", "keep my item data");
        var hand = InteractionHand.OFF_HAND;
        var original = new ItemStack(ModItems.MEMORY_BOTTLE.get(), 2);
        ItemData.put(original, data);
        original.set(DataComponents.CUSTOM_NAME, Component.literal("For Clover"));
        original.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        caster.setItemInHand(hand, original.copy());
        float savedHealth = bound.getHealth();
        bound.setHealth(savedHealth - 1);
        try {
            int[] attempts = {0};
            Consumer<EntityJoinLevelEvent> deny = event -> {
                if (event.getEntity() instanceof Snowball ball && ball.getOwner() == caster) {
                    attempts[0]++;
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, deny);
            try {
                var rejected = caster.getItemInHand(hand).use(level, caster, hand);
                test.assertTrue(attempts[0] == 1 && !rejected.getResult().consumesAction()
                        && balls(caster).isEmpty() && ItemStack.matches(original, caster.getItemInHand(hand)),
                    "A rejected throw must leave both complete bottles in the same hand");
            } finally {
                NeoForge.EVENT_BUS.unregister(deny);
            }
            var expected = original.copyWithCount(1);
            caster.getItemInHand(hand).use(level, caster, hand);
            var balls = balls(caster);
            test.assertTrue(balls.size() == 1 && ItemStack.matches(expected, caster.getItemInHand(hand)),
                "One accepted throw must spawn one projectile and consume one bottle from the hand");
            var thrown = balls.getFirst();
            CompoundTag persisted = thrown.saveWithoutId(new CompoundTag());
            thrown.discard();
            var reloaded = new Snowball(EntityType.SNOWBALL, level);
            reloaded.load(persisted);
            test.assertTrue(level.addFreshEntity(reloaded) && reloaded.getOwner() == caster,
                "The projectile must reload with its original owner");
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(reloaded, new EntityHitResult(wrong)));
            var returns = drops(caster, bound.getUUID());
            test.assertTrue(reloaded.isRemoved() && returns.size() == 1
                    && ItemStack.matches(expected, returns.getFirst().getItem()),
                "A missed bottle must return exactly one copy including its name, memory and other components");
            test.assertTrue(bound.getHealth() == savedHealth - 1 && State.of(caster).energy() == 100,
                "The wrong target must not trigger the saved effect or its cost");

            // Use the returned bottle itself to verify its saved record still works.
            caster.setItemInHand(InteractionHand.MAIN_HAND, returns.getFirst().getItem().copy());
            returns.getFirst().discard();
            caster.getMainHandItem().use(level, caster, InteractionHand.MAIN_HAND);
            var retry = balls(caster).getFirst();
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(retry, new EntityHitResult(bound)));
            test.assertTrue(bound.getHealth() == savedHealth && State.of(caster).energy() < 100
                    && retry.isRemoved() && caster.getMainHandItem().isEmpty() && drops(caster, bound.getUUID()).isEmpty(),
                "The returned bottle must restore its bound target once and leave no extra drop");
        } finally {
            balls(caster).forEach(Snowball::discard);
            drops(caster, bound.getUUID()).forEach(ItemEntity::discard);
            caster.discard();
            bound.discard();
            wrong.discard();
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void legacyThrownRecordReturnsFilledBottle(GameTestHelper test) {
        var level = test.getLevel();
        var ball = new Snowball(EntityType.SNOWBALL, level);
        ball.setPos(test.absoluteVec(new Vec3(1, 3, 1)));
        var memory = new CompoundTag();
        memory.putUUID("target", UUID.randomUUID());
        var data = new CompoundTag();
        data.put("memory", memory);
        ball.getPersistentData().put("conceptpowersMemory", data.copy());
        var wrong = test.spawn(EntityType.PIG, 1, 2, 1);
        try {
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(ball, new EntityHitResult(wrong)));
            var items = level.getEntitiesOfClass(ItemEntity.class, ball.getBoundingBox().inflate(1),
                entity -> entity.getItem().is(ModItems.MEMORY_BOTTLE.get()) && ItemData.get(entity.getItem()).equals(data));
            test.assertTrue(items.size() == 1 && items.getFirst().getItem().getCount() == 1,
                "A legacy projectile with only the persisted memory must return one filled bottle");
            items.getFirst().discard();
        } finally {
            ball.discard();
            wrong.discard();
        }
        test.succeed();
    }

    private static List<Snowball> balls(FakePlayer caster) {
        return caster.level().getEntitiesOfClass(Snowball.class, caster.getBoundingBox().inflate(4),
            ball -> ball.getOwner() == caster);
    }

    private static List<ItemEntity> drops(FakePlayer caster, UUID target) {
        return caster.level().getEntitiesOfClass(ItemEntity.class, caster.getBoundingBox().inflate(4), item -> {
            if (!item.getItem().is(ModItems.MEMORY_BOTTLE.get())) return false;
            var memory = ItemData.get(item.getItem()).getCompound(RestorationService.BOTTLE_RECORD);
            return memory.hasUUID("target") && target.equals(memory.getUUID("target"));
        });
    }
}
