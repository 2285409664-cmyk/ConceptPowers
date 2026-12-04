package dev.conceptpowers;

import com.mojang.serialization.Codec;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.RegistryObject;
import net.minecraftforge.registries.DeferredRegister;

/** Common registration contains no client classes and is safe on a dedicated server. */
public final class ModParticles {
    private static final DeferredRegister<ParticleType<?>> TYPES =
            DeferredRegister.create(Registries.PARTICLE_TYPE, ConceptPowers.MODID);

    public static final RegistryObject<ParticleType<BlastMaterialOptions>> MATERIAL_BLAST =
            TYPES.register("material_blast", MaterialBlastType::new);

    private static final class MaterialBlastType extends ParticleType<BlastMaterialOptions> {
        private MaterialBlastType() { super(true, BlastMaterialOptions.DESERIALIZER); }

        @Override
        public Codec<BlastMaterialOptions> codec() { return BlastMaterialOptions.CODEC; }
    }

    private ModParticles() {}

    public static void register(IEventBus bus) { TYPES.register(bus); }
}
