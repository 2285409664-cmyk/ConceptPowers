package dev.conceptpowers;

import java.util.function.Consumer;
import net.minecraft.world.item.component.TooltipDisplay;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/** Its fuel is independent of vanilla durability, anvils and experience mending. */
public final class RocketItem extends Item {
    public static final int BASE_TICKS = 60 * 20;
    public static final int MAX_TICKS = 480 * 20;
    static final String CAPACITY = "rocket_capacity";
    static final String FUEL = "rocket_fuel";
    static final String ID = "rocket_id";
    // Written only by the logical client. Keeping the flag here avoids a common
    // Item class referring to Minecraft or any other client-only class.
    private static boolean clientUseObserved;

    public RocketItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    public static int capacity(ItemStack stack) {
        CompoundTag tag = ItemData.get(stack);
        return tag.contains(CAPACITY) ? Mth.clamp(tag.getIntOr(CAPACITY, 0), 1, MAX_TICKS) : BASE_TICKS;
    }

    public static int remaining(ItemStack stack) {
        CompoundTag tag = ItemData.get(stack);
        int capacity = capacity(stack);
        return tag.contains(FUEL) ? Mth.clamp(tag.getIntOr(FUEL, 0), 0, capacity) : capacity;
    }

    public static boolean pristine(ItemStack stack) {
        return !stack.isEmpty() && stack.is(ModItems.CROSS_ROCKET.get()) && remaining(stack) == capacity(stack);
    }

    public static boolean consumeClientUseObserved() {
        boolean observed = clientUseObserved;
        clientUseObserved = false;
        return observed;
    }

    public static ItemStack full(int ticks) {
        ItemStack result = new ItemStack(ModItems.CROSS_ROCKET.get());
        CompoundTag tag = ItemData.get(result);
        int capacity = Mth.clamp(ticks, 1, MAX_TICKS);
        tag.putInt(CAPACITY, capacity);
        tag.putInt(FUEL, capacity);
        ItemData.put(result, tag);
        return result;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.OFF_HAND) {
            return InteractionResult.PASS;
        }
        // Do not intercept input before the ordinary main-hand/world interaction pipeline.
        if (player instanceof ServerPlayer serverPlayer) {
            RocketService.use(serverPlayer);
        } else if (level.isClientSide()) {
            clientUseObserved = true;
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        tooltip.accept(Component.translatable("tooltip.conceptpowers.rocket.fuel",
            String.format(Locale.ROOT, "%.1f", remaining(stack) / 20.0),
            String.format(Locale.ROOT, "%.1f", capacity(stack) / 20.0)));
        tooltip.accept(Component.translatable("tooltip.conceptpowers.rocket.use", Component.keybind("key.use")));
        tooltip.accept(pristine(stack)
            ? Component.translatable("tooltip.conceptpowers.rocket.pristine", MAX_TICKS / 20)
            : Component.translatable("tooltip.conceptpowers.rocket.used"));
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return remaining(stack) < capacity(stack);
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Mth.clamp(Math.round(13.0F * remaining(stack) / capacity(stack)), 0, 13);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return 0x57C79B;
    }
}
