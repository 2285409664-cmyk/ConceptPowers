package dev.conceptpowers.mixin;

import dev.conceptpowers.ConceptPowers;
import dev.conceptpowers.ClientMain;
import dev.conceptpowers.NockedBowFrame;
import dev.conceptpowers.RangedCompatibility;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.ItemModel;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CuboidItemModelWrapper.Unbaked.class)
public abstract class NockedBowModelMixin {
    @Unique
    private Identifier conceptpowers$overlay() {
        var model = ((CuboidItemModelWrapper.Unbaked)(Object)this).model();
        String path = NockedBowFrame.overlay(model.getNamespace(), model.getPath());
        return path == null ? null : Identifier.fromNamespaceAndPath(ConceptPowers.MODID, path);
    }

    @Inject(method = "resolveDependencies", at = @At("RETURN"))
    private void conceptpowers$loadNockedFrame(ResolvableModel.Resolver resolver, CallbackInfo callback) {
        var overlay = conceptpowers$overlay();
        if (overlay != null) resolver.markDependency(overlay);
    }

    @Inject(method = "bake", at = @At("RETURN"), cancellable = true)
    private void conceptpowers$selectNockedFrame(ItemModel.BakingContext context, Matrix4fc transform,
            CallbackInfoReturnable<ItemModel> result) {
        var overlay = conceptpowers$overlay();
        if (overlay == null) return;
        var base = (CuboidItemModelWrapper.Unbaked)(Object)this;
        boolean loadedCrossbow = NockedBowFrame.LOADED_CROSSBOW.equals(base.model().getPath());
        var withArrow = new CuboidItemModelWrapper.Unbaked(overlay, base.transformation(), base.tints()).bake(context, transform);
        ItemModel nativeFrame = result.getReturnValue();
        result.setReturnValue((state, stack, resolver, display, level, owner, seed) -> {
            boolean netherite = loadedCrossbow ? RangedCompatibility.hasLoadedNetheriteArrow(stack)
                    : owner instanceof LivingEntity user && ClientMain.showsNetheriteNock(user, stack);
            var model = netherite ? withArrow : nativeFrame;
            model.update(state, stack, resolver, display, level, owner, seed);
        });
    }
}
