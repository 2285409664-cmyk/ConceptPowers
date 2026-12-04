package dev.conceptpowers;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.RegistryObject;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraft.core.Position;
import net.minecraft.core.dispenser.AbstractProjectileDispenseBehavior;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraftforge.registries.DeferredRegister;

public final class ModItems {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, ConceptPowers.MODID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, ConceptPowers.MODID);
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS = DeferredRegister.create(Registries.RECIPE_SERIALIZER, ConceptPowers.MODID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ConceptPowers.MODID);

    public static final RegistryObject<RocketItem> CROSS_ROCKET = ITEMS.register("cross_rocket", () -> new RocketItem(new Item.Properties()));
    public static final RegistryObject<MemoryBottleItem> MEMORY_BOTTLE = ITEMS.register("memory_bottle", () -> new MemoryBottleItem(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<NetheriteArrowItem> NETHERITE_ARROW = ITEMS.register("netherite_arrow", () -> new NetheriteArrowItem(new Item.Properties()));
    public static final RegistryObject<EntityType<NetheriteArrowEntity>> NETHERITE_ARROW_ENTITY = ENTITIES.register("netherite_arrow", () -> EntityType.Builder
        .<NetheriteArrowEntity>of(NetheriteArrowEntity::new, MobCategory.MISC)
        .sized(0.5F, 0.5F).clientTrackingRange(4).updateInterval(20)
        .build(ConceptPowers.MODID + ":netherite_arrow"));
    public static final RegistryObject<RecipeSerializer<RocketMergeRecipe>> ROCKET_MERGE = SERIALIZERS.register("rocket_merge", () -> RocketMergeRecipe.SERIALIZER);
    public static final RegistryObject<CreativeModeTab> TAB = TABS.register("powers", () -> CreativeModeTab.builder()
        .title(Component.translatable("itemGroup.conceptpowers"))
        .icon(() -> new ItemStack(CROSS_ROCKET.get()))
        .displayItems((parameters, output) -> {
            output.accept(NETHERITE_ARROW.get());
            output.accept(CROSS_ROCKET.get());
            output.accept(RocketItem.full(RocketItem.MAX_TICKS));
            output.accept(MEMORY_BOTTLE.get());
        }).build());

    static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> DispenserBlock.registerBehavior(NETHERITE_ARROW.get(), new AbstractProjectileDispenseBehavior() {
            @Override
            protected Projectile getProjectile(Level level, Position position, ItemStack stack) {
                NetheriteArrowEntity arrow = new NetheriteArrowEntity(level, position.x(), position.y(), position.z(), stack.copyWithCount(1));
                arrow.pickup = AbstractArrow.Pickup.ALLOWED;
                return arrow;
            }
        }));
    }

    private ModItems() {}

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
        ENTITIES.register(bus);
        SERIALIZERS.register(bus);
        TABS.register(bus);
    }
}
