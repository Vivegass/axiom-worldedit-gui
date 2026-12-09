package dev.axiomwegui.compat;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Registry access that reads the same on every supported Minecraft version. MC 1.21.4 renamed
 * {@code RegistryAccess#registryOrThrow} to {@code lookupOrThrow}, and the block-state parser's
 * registry argument became a {@code HolderLookup} (which {@code Registry} implements directly from
 * 1.21.4 on; older versions pass {@code BuiltInRegistries.BLOCK.asLookup()}).
 */
public final class McRegistry {
    private McRegistry() {
    }

    /** The registry id of the biome at {@code pos}, as a string ("minecraft:plains"). */
    public static String biomeId(Level level, BlockPos pos) {
        //? if >=1.21.4
        return level.registryAccess().lookupOrThrow(Registries.BIOME).getKey(level.getBiome(pos).value()).toString();
        //? else
        //return level.registryAccess().registryOrThrow(Registries.BIOME).getKey(level.getBiome(pos).value()).toString();
    }

    /**
     * Parses a fully qualified block string ("minecraft:oak_log[axis=y]") into its state with the
     * vanilla block-state parser, whichever registry argument this Minecraft version takes.
     */
    public static BlockState parseBlockState(String input) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        //? if >=1.21.4
        return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, input, false).blockState();
        //? else
        //return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), input, false).blockState();
    }
}
