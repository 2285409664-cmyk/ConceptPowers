package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.conceptpowers.ShotVolley;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.neoforged.neoforge.common.CommonHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CommonHooks.class)
public abstract class ItemUseOnShotMixin {
    // Scope the item's virtual call. Placement and item-destroy notifications from the
    // surrounding loader hook can spawn unrelated projectiles with the same owner.
    @WrapOperation(method = "onPlaceItemIntoWorld", remap = false, at = @At(value = "INVOKE", remap = true,
            target = "Lnet/minecraft/world/item/Item;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"))
    private static InteractionResult conceptpowers$useOn(Item item, UseOnContext context,
            Operation<InteractionResult> original) {
        try (var scope = ShotVolley.enterSource(context.getItemInHand(), context.getPlayer())) {
            return original.call(item, context);
        }
    }
}
