package dev.axiomwegui.compat;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelHeightAccessor;

/**
 * Level bounds that read the same on every supported Minecraft version. {@code getMinY/getMaxY}
 * replaced {@code getMinBuildHeight/getMaxBuildHeight} in MC 1.21.4 (the maxY includes the top
 * buildable layer, the old getMaxBuildHeight pointed one past it - hence the -1).
 */
public final class McLevels {
    private McLevels() {
    }

    public static int minY(LevelHeightAccessor level) {
        //? if >=1.21.4
        return level.getMinY();
        //? else
        //return level.getMinBuildHeight();
    }

    public static int maxY(LevelHeightAccessor level) {
        //? if >=1.21.4
        return level.getMaxY();
        //? else
        //return level.getMaxBuildHeight() - 1;
    }

    /**
     * The server level behind a server player. {@code ServerPlayer.level()} returns
     * {@code ServerLevel} only from MC 1.21.8; older versions expose {@code serverLevel()}.
     */
    public static ServerLevel serverLevel(ServerPlayer player) {
        //? if >=1.21.8
        return player.level();
        //? else
        //return player.serverLevel();
    }
}
