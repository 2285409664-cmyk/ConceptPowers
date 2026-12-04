package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class RestorationBudgetGameTests {
    @GameTest(template = "arrow_lane", timeoutTicks = 20)
    public static void recordingBudgetPreservesHistoryAndRefills(GameTestHelper test) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "record-budget"));
        RootServices.action(player, Net.CHOOSE, Power.RESTORATION.ordinal());
        for (int i = 0; i < 128; i++) RootServices.action(player, Net.PREPARE, 0);
        var stack = State.of(player).tag().getCompound("records").getList(player.getStringUUID(), Tag.TAG_COMPOUND);
        test.assertTrue(stack.size() == 128, "a burst can store two 64-contact volleys worth of equal-health records");
        RootServices.action(player, Net.PREPARE, 0);
        test.assertTrue(stack.size() == 128, "a full budget must preserve the saved history");
        test.runAfterDelay(1, () -> {
            RootServices.action(player, Net.PREPARE, 0);
            test.assertTrue(stack.size() == 128, "one tick must not refill a whole slot");
        });
        test.runAfterDelay(2, () -> {
            RootServices.action(player, Net.PREPARE, 0);
            RootServices.action(player, Net.PREPARE, 0);
            test.assertTrue(stack.size() == 129, "exactly one new record is accepted after two ticks");
            test.succeed();
        });
    }
}
