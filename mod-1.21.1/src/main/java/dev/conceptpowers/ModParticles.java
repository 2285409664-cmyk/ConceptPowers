package dev.conceptpowers;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Common registration contains no client classes and is safe on a dedicated server. */
public final class ModParticles {
    private static final DeferredRegister<ParticleType<?>> TYPES =
            DeferredRegister.create(Registries.PARTICLE_TYPE, ConceptPowers.MODID);

    public static final DeferredHolder<ParticleType<?>, ParticleType<BlastMaterialOptions>> MATERIAL_BLAST =
            TYPES.register("material_blast", () -> new ParticleType<BlastMaterialOptions>(true) {
                @Override
                public MapCodec<BlastMaterialOptions> codec() { return BlastMaterialOptions.CODEC; }

                @Override
                public StreamCodec<? super RegistryFriendlyByteBuf, BlastMaterialOptions> streamCodec() {
                    return BlastMaterialOptions.STREAM_CODEC;
                }
            });

    private ModParticles() {}

    public static void register(IEventBus bus) { TYPES.register(bus); }
}
