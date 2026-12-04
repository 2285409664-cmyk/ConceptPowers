package dev.conceptpowers;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleGroup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterParticleProvidersEvent;
import net.minecraftforge.client.extensions.common.IClientBlockExtensions;
import net.minecraftforge.client.model.data.ModelData;
import org.joml.Vector3f;

/** A stationary burst of source-texture patches that crack into smaller grains. */
@OnlyIn(Dist.CLIENT)
public final class MaterialBlastParticle extends Particle {
    // One particle owns an entire burst. Both the geometry and texture batches are bounded.
    private static final ParticleGroup GROUP = new ParticleGroup(24);
    private static final Map<ResourceLocation, ParticleRenderType> ENTITY_TEXTURES = new HashMap<>();
    private static WeakReference<ClientLevel> textureLevel = new WeakReference<>(null);
    private final Material material;
    private final Shard[] shards;
    private final float extent;

    private record Material(ParticleRenderType renderType, float u0, float v0, float u1, float v1,
                            float red, float green, float blue) {}
    private record Shard(float x, float y, float z, float halfSize, float u, float v,
                         float turn, float dissolveAt, float shade, float[] grainOrder) {}

    public static void register(RegisterParticleProvidersEvent event) {
        event.registerSpecial(ModParticles.MATERIAL_BLAST.get(), (options, level, x, y, z, vx, vy, vz) ->
                new MaterialBlastParticle(level, x, y, z, options));
    }

    private MaterialBlastParticle(ClientLevel level, double x, double y, double z, BlastMaterialOptions options) {
        super(level, x, y, z);
        hasPhysics = false;
        lifetime = 12 + options.strength() + options.mode() * 2;
        extent = options.size() * .5F;
        setBoundingBox(new AABB(x, y, z, x, y, z).inflate(extent + .75));
        material = sourceMaterial(level, BlockPos.containing(x, y, z), options);
        int count = 24 + options.strength() * 6 + options.mode() * 4;
        // Respect the visual-density preference without changing the gameplay radius.
        count = Math.max(12, count >> Minecraft.getInstance().options.particles().get().getId());
        shards = new Shard[count];
        for (int i = 0; i < count; i++) {
            float azimuth = random.nextFloat() * Mth.TWO_PI;
            float vertical = random.nextFloat() * 2 - 1;
            float radial = Mth.sqrt(1 - vertical * vertical);
            float distance = extent * (.2F + .65F * (float)Math.cbrt(random.nextFloat()));
            float[] grains = new float[9];
            for (int g = 0; g < grains.length; g++) grains[g] = random.nextFloat();
            shards[i] = new Shard(Mth.cos(azimuth) * radial * distance, vertical * distance,
                    Mth.sin(azimuth) * radial * distance,
                    options.size() * (.055F + random.nextFloat() * .045F),
                    random.nextFloat() * .75F, random.nextFloat() * .75F,
                    random.nextFloat() * Mth.TWO_PI, .12F + random.nextFloat() * .24F,
                    .74F + random.nextFloat() * .26F, grains);
        }
    }

    private static Material sourceMaterial(ClientLevel level, BlockPos pos, BlastMaterialOptions options) {
        Minecraft mc = Minecraft.getInstance();
        Entity entity = options.entityId() < 0 ? null : level.getEntity(options.entityId());
        BlockState state = entity instanceof FallingBlockEntity falling ? falling.getBlockState() : options.state();
        if (entity instanceof ItemEntity item && !item.getItem().isEmpty()) {
            TextureAtlasSprite sprite = mc.getItemRenderer().getModel(item.getItem(), level, null, 0)
                    .getParticleIcon(ModelData.EMPTY);
            return atlasMaterial(sprite, 0xFFFFFF);
        }
        // Arrow textures have large unused transparent areas; their fallback block material
        // supplies readable metal/wood chips. Living targets use their actual renderer skin.
        if (entity != null && !(entity instanceof AbstractArrow) && !(entity instanceof FallingBlockEntity)) {
            var renderer = mc.getEntityRenderDispatcher().getRenderer(entity);
            ResourceLocation texture = renderer == null ? null : renderer.getTextureLocation(entity);
            if (texture != null && !texture.equals(TextureAtlas.LOCATION_BLOCKS)) {
                ParticleRenderType type = entityRenderType(level, texture);
                if (type != null) return new Material(type, 0, 0, 1, 1, 1, 1, 1);
            }
        }
        TextureAtlasSprite sprite = mc.getBlockRenderer().getBlockModelShaper().getParticleIcon(state);
        int tint = IClientBlockExtensions.of(state).areBreakingParticlesTinted(state, level, pos)
                ? mc.getBlockColors().getColor(state, level, pos, 0) : 0xFFFFFF;
        return atlasMaterial(sprite, tint);
    }

    private static Material atlasMaterial(TextureAtlasSprite sprite, int color) {
        return new Material(ParticleRenderType.TERRAIN_SHEET, sprite.getU0(), sprite.getV0(),
                sprite.getU1(), sprite.getV1(), (color >> 16 & 255) / 255F,
                (color >> 8 & 255) / 255F, (color & 255) / 255F);
    }

    private static ParticleRenderType entityRenderType(ClientLevel level, ResourceLocation texture) {
        if (textureLevel.get() != level) {
            ENTITY_TEXTURES.clear();
            textureLevel = new WeakReference<>(level);
        }
        ParticleRenderType existing = ENTITY_TEXTURES.get(texture);
        if (existing != null) return existing;
        // Never create a new render-type key per explosion: ParticleEngine retains its queues.
        if (ENTITY_TEXTURES.size() >= 64) return null;
        ParticleRenderType created = new ParticleRenderType() {
            @Override public void begin(BufferBuilder builder, TextureManager textures) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(true);
                RenderSystem.setShader(GameRenderer::getParticleShader);
                RenderSystem.setShaderTexture(0, texture);
                builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
            }

            @Override public void end(Tesselator tesselator) {
                tesselator.end();
            }
        };
        ENTITY_TEXTURES.put(texture, created);
        return created;
    }

    @Override public void tick() {
        // In particular, do not apply the vanilla particle's random movement or growing scale.
        if (++age >= lifetime) remove();
    }

    @Override public void render(VertexConsumer vertices, Camera camera, float partialTick) {
        float progress = Mth.clamp((age + partialTick) / lifetime, 0, 1);
        Vec3 origin = new Vec3(x, y, z).subtract(camera.getPosition());
        Vector3f right = new Vector3f(1, 0, 0).rotate(camera.rotation());
        Vector3f up = new Vector3f(0, 1, 0).rotate(camera.rotation());
        int light = age < 3 ? 0xF000F0 : getLightColor(partialTick);
        for (Shard shard : shards) {
            float crumble = Mth.clamp((progress - shard.dissolveAt()) / (1 - shard.dissolveAt()), 0, 1);
            float cosine = Mth.cos(shard.turn()), sine = Mth.sin(shard.turn());
            float rx = right.x * cosine + up.x * sine, ry = right.y * cosine + up.y * sine, rz = right.z * cosine + up.z * sine;
            float ux = up.x * cosine - right.x * sine, uy = up.y * cosine - right.y * sine, uz = up.z * cosine - right.z * sine;
            // Gentle downward settling only; fragment centres never travel outward.
            float cx = (float)origin.x + shard.x(), cy = (float)origin.y + shard.y() - .12F * crumble * crumble;
            float cz = (float)origin.z + shard.z();
            for (int grain = 0; grain < 9; grain++) {
                float end = .25F + shard.grainOrder()[grain] * .75F;
                float opacity = .92F * Mth.clamp((end - crumble) / .20F, 0, 1);
                if (opacity <= .01F) continue;
                int col = grain % 3, row = grain / 3;
                float gap = .02F + crumble * .12F;
                float left = -1 + (col + gap) * 2 / 3, bottom = -1 + (row + gap) * 2 / 3;
                float rightEdge = -1 + (col + 1 - gap) * 2 / 3, top = -1 + (row + 1 - gap) * 2 / 3;
                float u0 = Mth.lerp(shard.u() + col / 12F, material.u0(), material.u1());
                float u1 = Mth.lerp(shard.u() + (col + 1) / 12F, material.u0(), material.u1());
                float v0 = Mth.lerp(shard.v() + (2 - row) / 12F, material.v0(), material.v1());
                float v1 = Mth.lerp(shard.v() + (3 - row) / 12F, material.v0(), material.v1());
                float shade = shard.shade() * (1 - crumble * .32F);
                vertex(vertices, cx, cy, cz, rx, ry, rz, ux, uy, uz, rightEdge * shard.halfSize(), bottom * shard.halfSize(), u1, v1, shade, opacity, light);
                vertex(vertices, cx, cy, cz, rx, ry, rz, ux, uy, uz, rightEdge * shard.halfSize(), top * shard.halfSize(), u1, v0, shade, opacity, light);
                vertex(vertices, cx, cy, cz, rx, ry, rz, ux, uy, uz, left * shard.halfSize(), top * shard.halfSize(), u0, v0, shade, opacity, light);
                vertex(vertices, cx, cy, cz, rx, ry, rz, ux, uy, uz, left * shard.halfSize(), bottom * shard.halfSize(), u0, v1, shade, opacity, light);
            }
        }
    }

    private void vertex(VertexConsumer vertices, float x, float y, float z,
                        float rx, float ry, float rz, float ux, float uy, float uz,
                        float dx, float dy, float u, float v, float shade, float opacity, int light) {
        vertices.vertex(x + rx * dx + ux * dy, y + ry * dx + uy * dy, z + rz * dx + uz * dy)
                .uv(u, v).color(material.red() * shade, material.green() * shade, material.blue() * shade, opacity)
                .uv2(light).endVertex();
    }

    @Override public ParticleRenderType getRenderType() { return material.renderType(); }
    @Override public Optional<ParticleGroup> getParticleGroup() { return Optional.of(GROUP); }
}
