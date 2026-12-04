package dev.conceptpowers.mixin;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import dev.conceptpowers.ConceptPowers;
import dev.conceptpowers.NockedArrowProperties;
import dev.conceptpowers.NockedBowFrame;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.block.model.ItemOverride;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockModel.Deserializer.class)
public abstract class NockedBowModelMixin {
    @Inject(method = "getOverrides", at = @At("RETURN"))
    private void conceptpowers$addNockedArrows(JsonDeserializationContext context, JsonObject json,
            CallbackInfoReturnable<List<ItemOverride>> result) {
        // Insert after the matching native entry: subsequent overrides keep their normal priority.
        var entries = result.getReturnValue().listIterator();
        while (entries.hasNext()) {
            ItemOverride nativeEntry = entries.next();
            var model = nativeEntry.getModel();
            String overlay = NockedBowFrame.overlay(model.getNamespace(), model.getPath());
            if (overlay == null) continue;
            var predicates = new ArrayList<>(nativeEntry.getPredicates().toList());
            var property = NockedBowFrame.LOADED_CROSSBOW.equals(model.getPath())
                ? NockedArrowProperties.LOADED : NockedArrowProperties.NOCKED;
            predicates.add(new ItemOverride.Predicate(property, 1));
            entries.add(new ItemOverride(ResourceLocation.tryParse(ConceptPowers.MODID + ":" + overlay), predicates));
        }
    }
}
