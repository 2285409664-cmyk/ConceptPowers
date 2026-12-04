package dev.conceptpowers;

import com.mojang.serialization.Codec;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.registries.BuiltInRegistries;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Visual-only snapshot captured before the emitting block or entity can disappear. */
public record BlastMaterialOptions(BlockState state, int entityId, float size, int strength, int mode)
        implements ParticleOptions {
    public static final Codec<BlastMaterialOptions> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockState.CODEC.fieldOf("state").forGetter(BlastMaterialOptions::state),
            Codec.intRange(-1, Integer.MAX_VALUE).fieldOf("entity_id").forGetter(BlastMaterialOptions::entityId),
            Codec.floatRange(1, 6).fieldOf("size").forGetter(BlastMaterialOptions::size),
            Codec.intRange(0, 4).fieldOf("strength").forGetter(BlastMaterialOptions::strength),
            Codec.intRange(0, 3).fieldOf("mode").forGetter(BlastMaterialOptions::mode)
    ).apply(instance, BlastMaterialOptions::new));

    public static final ParticleOptions.Deserializer<BlastMaterialOptions> DESERIALIZER = new ParticleOptions.Deserializer<>() {
        @Override
        public BlastMaterialOptions fromNetwork(ParticleType<BlastMaterialOptions> type, FriendlyByteBuf buffer) {
            return new BlastMaterialOptions(Block.stateById(buffer.readVarInt()), buffer.readVarInt(),
                    buffer.readFloat(), buffer.readVarInt(), buffer.readVarInt());
        }

        @Override
        public BlastMaterialOptions fromCommand(ParticleType<BlastMaterialOptions> type, StringReader reader)
                throws CommandSyntaxException {
            reader.expect(' ');
            BlockState state = Block.stateById(reader.readInt());
            reader.expect(' ');
            int entityId = reader.readInt();
            reader.expect(' ');
            float size = reader.readFloat();
            reader.expect(' ');
            int strength = reader.readInt();
            reader.expect(' ');
            return new BlastMaterialOptions(state, entityId, size, strength, reader.readInt());
        }
    };

    @Override
    public void writeToNetwork(FriendlyByteBuf buffer) {
        buffer.writeVarInt(Block.getId(state));
        buffer.writeVarInt(entityId);
        buffer.writeFloat(size);
        buffer.writeVarInt(strength);
        buffer.writeVarInt(mode);
    }

    @Override
    public String writeToString() {
        return BuiltInRegistries.PARTICLE_TYPE.getKey(getType()) + " " + Block.getId(state) + " " +
                entityId + " " + size + " " + strength + " " + mode;
    }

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
