package dev.conceptpowers;

import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(ConceptPowers.MODID)
public final class ConceptPowers {
    public static final String MODID="conceptpowers";
    public ConceptPowers() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        BalanceConfig.load();
        ModItems.register(bus);
        ModParticles.register(bus);
        Net.register();
        bus.addListener(ModItems::commonSetup);
        MinecraftForge.EVENT_BUS.register(new RootServices());
        MinecraftForge.EVENT_BUS.register(new ExplosionService());
        MinecraftForge.EVENT_BUS.register(new ShotVolley());
        MinecraftForge.EVENT_BUS.register(new ChargedProjectileService());
        MinecraftForge.EVENT_BUS.register(new MomentumService());
        MinecraftForge.EVENT_BUS.register(new RestorationService());
        MinecraftForge.EVENT_BUS.register(new WeaponRestorationService());
        MinecraftForge.EVENT_BUS.register(new CombatInvulnerabilityService());
        OptionalSpellBridge.register();
    }
}
