package dev.axiomwegui.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block state updates that read the same on every supported Minecraft version. MC 1.21.4 gave
 * {@code BlockState.updateShape} two extra leading parameters (a {@code LevelReader} and a
 * {@code ScheduledTickAccess}); before that the shape update is
 * {@code updateShape(direction, neighbourState, level, pos, neighbourPos)}.
 */
public final class McBlocks {
    private McBlocks() {
    }

    public static BlockState updateShape(BlockState state, Level level, BlockPos pos, Direction direction,
                                         BlockPos neighbourPos, BlockState neighbourState, RandomSource random) {
        //? if >=1.21.4
        return state.updateShape(level, level, pos, direction, neighbourPos, neighbourState, random);
        //? else
        //return state.updateShape(direction, neighbourState, level, pos, neighbourPos);
    }
}
