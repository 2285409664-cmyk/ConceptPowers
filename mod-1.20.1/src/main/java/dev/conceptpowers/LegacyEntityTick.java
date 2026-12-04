package dev.conceptpowers;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityEvent;

/** Run gameplay observers around the actual native entity update, including riders. */
public abstract class LegacyEntityTick extends EntityEvent {
    private LegacyEntityTick(Entity entity) {
        super(entity);
    }

    public static final class Pre extends LegacyEntityTick {
        public Pre(Entity entity) { super(entity); }
    }

    public static final class Post extends LegacyEntityTick {
        public Post(Entity entity) { super(entity); }
    }

    public static void tick(Entity entity, Operation<Void> original) {
        MinecraftForge.EVENT_BUS.post(new Pre(entity));
        try {
            original.call(entity);
        } finally {
            MinecraftForge.EVENT_BUS.post(new Post(entity));
        }
    }
}
