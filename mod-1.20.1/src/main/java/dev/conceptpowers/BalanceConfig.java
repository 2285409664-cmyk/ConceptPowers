package dev.conceptpowers;

import net.minecraftforge.fml.loading.FMLPaths;

public final class BalanceConfig {
    private BalanceConfig() {}

    public static void load() {
        BalanceFile.load(FMLPaths.CONFIGDIR.get());
    }
}
