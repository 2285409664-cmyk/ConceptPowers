package dev.conceptpowers;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(ConceptPowers.MODID)
public final class ConceptPowers {
    public static final String MODID="conceptpowers";
    public ConceptPowers(IEventBus bus) {
        BalanceConfig.load();
        ModItems.register(bus);
        ModParticles.register(bus);
        bus.addListener(Net::register);
        NeoForge.EVENT_BUS.register(new RootServices());
        NeoForge.EVENT_BUS.register(new ExplosionService());
        NeoForge.EVENT_BUS.register(new ShotVolley());
        NeoForge.EVENT_BUS.register(new ChargedProjectileService());
        NeoForge.EVENT_BUS.register(new MomentumService());
        NeoForge.EVENT_BUS.register(new RestorationService());
        NeoForge.EVENT_BUS.register(new WeaponRestorationService());
        NeoForge.EVENT_BUS.register(new CombatInvulnerabilityService());
        OptionalSpellBridge.register();
    }
}
