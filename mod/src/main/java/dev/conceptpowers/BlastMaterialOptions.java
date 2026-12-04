package dev.conceptpowers;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Visual-only snapshot captured before the emitting block or entity can disappear. */
public record BlastMaterialOptions(BlockState state, int entityId, float size, int strength, int mode)
        implements ParticleOptions {
    public static final MapCodec<BlastMaterialOptions> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            BlockState.CODEC.fieldOf("state").forGetter(BlastMaterialOptions::state),
            Codec.intRange(-1, Integer.MAX_VALUE).fieldOf("entity_id").forGetter(BlastMaterialOptions::entityId),
            Codec.floatRange(1, 6).fieldOf("size").forGetter(BlastMaterialOptions::size),
            Codec.intRange(0, 4).fieldOf("strength").forGetter(BlastMaterialOptions::strength),
            Codec.intRange(0, 3).fieldOf("mode").forGetter(BlastMaterialOptions::mode)
    ).apply(instance, BlastMaterialOptions::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, BlastMaterialOptions> STREAM_CODEC = StreamCodec.of(
            (buffer, options) -> {
                buffer.writeVarInt(Block.getId(options.state));
                buffer.writeVarInt(options.entityId);
                buffer.writeFloat(options.size);
                buffer.writeVarInt(options.strength);
                buffer.writeVarInt(options.mode);
            },
            buffer -> new BlastMaterialOptions(Block.stateById(buffer.readVarInt()), buffer.readVarInt(),
                    buffer.readFloat(), buffer.readVarInt(), buffer.readVarInt()));

    public BlastMaterialOptions {
        if (state == null || state.isAir()) state = Blocks.STONE.defaultBlockState();
        entityId = Math.max(-1, entityId);
        size = Float.isFinite(size) ? Math.max(1, Math.min(6, size)) : 1;
        strength = Math.max(0, Math.min(4, strength));
        mode = Math.max(0, Math.min(3, mode));
    }

    @Override
    public ParticleType<BlastMaterialOptions> getType() {
        return ModParticles.MATERIAL_BLAST.get();
    }
}
