package dev.conceptpowers;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleLimit;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.ItemSupplier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A stationary burst of source-texture patches that crack into smaller grains. */
public final class MaterialBlastParticle extends SingleQuadParticle {
    // One particle owns an entire burst. Both the geometry and texture batches are bounded.
    private static final ParticleLimit GROUP = new ParticleLimit(24);
    private static final Map<Identifier, Layer> ENTITY_TEXTURES = new HashMap<>();
    private static WeakReference<ClientLevel> textureLevel = new WeakReference<>(null);
    private final Material material;
    private final Shard[] shards;
    private final float extent;

    private record Material(TextureAtlasSprite sprite, Layer layer, float u0, float v0, float u1, float v1,
                            float red, float green, float blue) {}
    private record Shard(float x, float y, float z, float halfSize, float u, float v,
                         float turn, float dissolveAt, float shade, float[] grainOrder) {}

    public static void register(RegisterParticleProvidersEvent event) {
        event.registerSpecial(ModParticles.MATERIAL_BLAST.get(), (options, level, x, y, z, vx, vy, vz, random) ->
                new MaterialBlastParticle(level, x, y, z, options,
                        sourceMaterial(level, BlockPos.containing(x, y, z), options, random)));
    }

    private MaterialBlastParticle(ClientLevel level, double x, double y, double z, BlastMaterialOptions options, Material material) {
        super(level, x, y, z, material.sprite());
        hasPhysics = false;
        lifetime = 12 + options.strength() + options.mode() * 2;
        extent = options.size() * .5F;
        this.material = material;
        setBoundingBox(new AABB(x, y, z, x, y, z).inflate(extent + .75));
        int count = 24 + options.strength() * 6 + options.mode() * 4;
        // Respect the visual-density preference without changing the gameplay radius.
        count = Math.max(12, count >> Minecraft.getInstance().options.particles().get().ordinal());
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

    private static Material sourceMaterial(ClientLevel level, BlockPos pos, BlastMaterialOptions options, RandomSource random) {
        Minecraft mc = Minecraft.getInstance();
        Entity entity = options.entityId() < 0 ? null : level.getEntity(options.entityId());
        BlockState state = entity instanceof FallingBlockEntity falling ? falling.getBlockState() : options.state();
        TextureAtlasSprite block = mc.getModelManager().getBlockStateModelSet().getParticleMaterial(state).sprite();
        ItemStack visibleItem = entity instanceof ItemEntity item ? item.getItem()
                : entity instanceof ItemSupplier carrier ? carrier.getItem() : ItemStack.EMPTY;
        if (!visibleItem.isEmpty()) {
            var itemModel = new ItemStackRenderState();
            mc.getItemModelResolver().updateForNonLiving(itemModel, visibleItem, ItemDisplayContext.GROUND, entity);
            var picked = itemModel.pickParticleMaterial(random);
            if (picked != null) return atlasMaterial(picked.sprite(), 0xFFFFFF);
        }
        if (entity != null) {
            var dispatcher = mc.getEntityRenderDispatcher();
            var renderer = dispatcher.getRenderer(entity);
            if (renderer instanceof LivingEntityRenderer<?, ?, ?> livingRenderer
                    && dispatcher.extractEntity(entity, 1) instanceof LivingEntityRenderState renderState) {
                Identifier texture = skin(livingRenderer, renderState);
                Layer layer = skinLayer(level, texture);
                if (layer != null) return new Material(block, layer, 0, 0, 1, 1, 1, 1, 1);
            }
        }
        var tint = mc.getBlockColors().getTintSource(state, 0);
        return atlasMaterial(block, tint == null ? 0xFFFFFF : tint.colorAsTerrainParticle(state, level, pos));
    }

    // The dispatcher extracted this state through the same renderer.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Identifier skin(LivingEntityRenderer renderer, LivingEntityRenderState state) {
        return renderer.getTextureLocation(state);
    }

    private static Material atlasMaterial(TextureAtlasSprite sprite, int tint) {
        Layer layer = sprite.atlasLocation().equals(Layer.TRANSLUCENT_ITEMS.textureAtlasLocation())
                ? Layer.TRANSLUCENT_ITEMS : Layer.TRANSLUCENT_TERRAIN;
        return new Material(sprite, layer, sprite.getU0(), sprite.getV0(), sprite.getU1(), sprite.getV1(),
                (tint >> 16 & 255) / 255F, (tint >> 8 & 255) / 255F, (tint & 255) / 255F);
    }

    private static Layer skinLayer(ClientLevel level, Identifier texture) {
        if (texture == null) return null;
        if (textureLevel.get() != level) {
            ENTITY_TEXTURES.clear();
            textureLevel = new WeakReference<>(level);
        }
        Layer cached = ENTITY_TEXTURES.get(texture);
        if (cached != null || ENTITY_TEXTURES.size() >= 64) return cached;
        Layer template = Layer.TRANSLUCENT;
        Layer created = new Layer(true, texture, template.pipeline(), template.oitPipelineSet());
        ENTITY_TEXTURES.put(texture, created);
        return created;
    }

    @Override public void tick() {
        // In particular, do not apply the vanilla particle's random movement or growing scale.
        if (++age >= lifetime) remove();
    }

    @Override public void extract(QuadParticleRenderState output, Camera camera, float partialTick) {
        float progress = Mth.clamp((age + partialTick) / lifetime, 0, 1);
        Vec3 origin = new Vec3(x, y, z).subtract(camera.position());
        Vector3f right = new Vector3f(1, 0, 0).rotate(camera.rotation());
        Vector3f up = new Vector3f(0, 1, 0).rotate(camera.rotation());
        int light = age < 3 ? 0xF000F0 : getLightCoords(partialTick);
        Quaternionf rotation = new Quaternionf();
        for (Shard shard : shards) {
            rotation.set(camera.rotation()).rotateZ(shard.turn());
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
                float dx = (left + rightEdge) * .5F * shard.halfSize();
                float dy = (bottom + top) * .5F * shard.halfSize();
                float halfSize = (rightEdge - left) * .5F * shard.halfSize();
                int color = ARGB.colorFromFloat(opacity, material.red() * shade, material.green() * shade, material.blue() * shade);
                output.add(material.layer(), cx + rx * dx + ux * dy, cy + ry * dx + uy * dy, cz + rz * dx + uz * dy,
                        rotation.x, rotation.y, rotation.z, rotation.w, halfSize, u0, u1, v0, v1, color, light);
            }
        }
    }

    @Override protected Layer getLayer() { return material.layer(); }
    @Override public Optional<ParticleLimit> getParticleLimit() { return Optional.of(GROUP); }
}
