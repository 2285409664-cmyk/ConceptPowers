package dev.conceptpowers;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ConceptPowers.MODID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, ConceptPowers.MODID);
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS = DeferredRegister.create(Registries.RECIPE_SERIALIZER, ConceptPowers.MODID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ConceptPowers.MODID);

    public static final DeferredItem<RocketItem> CROSS_ROCKET = ITEMS.registerItem("cross_rocket", RocketItem::new, new Item.Properties().stacksTo(1));
    public static final DeferredItem<MemoryBottleItem> MEMORY_BOTTLE = ITEMS.registerItem("memory_bottle", MemoryBottleItem::new, new Item.Properties().stacksTo(16));
    public static final DeferredItem<NetheriteArrowItem> NETHERITE_ARROW = ITEMS.registerItem("netherite_arrow", NetheriteArrowItem::new, new Item.Properties());
    public static final DeferredHolder<EntityType<?>, EntityType<NetheriteArrowEntity>> NETHERITE_ARROW_ENTITY = ENTITIES.register("netherite_arrow", () -> EntityType.Builder
        .<NetheriteArrowEntity>of(NetheriteArrowEntity::new, MobCategory.MISC)
        .sized(0.5F, 0.5F).clientTrackingRange(4).updateInterval(20)
        .build(ConceptPowers.MODID + ":netherite_arrow"));
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<RocketMergeRecipe>> ROCKET_MERGE = SERIALIZERS.register("rocket_merge", () -> RocketMergeRecipe.SERIALIZER);
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("powers", () -> CreativeModeTab.builder()
        .title(Component.translatable("itemGroup.conceptpowers"))
        .icon(() -> new ItemStack(CROSS_ROCKET.get()))
        .displayItems((parameters, output) -> {
            output.accept(NETHERITE_ARROW.get());
            output.accept(CROSS_ROCKET.get());
            output.accept(RocketItem.full(RocketItem.MAX_TICKS));
            output.accept(MEMORY_BOTTLE.get());
        }).build());

    private ModItems() {}

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
        ENTITIES.register(bus);
        SERIALIZERS.register(bus);
        TABS.register(bus);
    }
}
