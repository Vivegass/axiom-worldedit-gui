package dev.axiomwegui.we;

import com.sk89q.worldedit.world.World;
import net.minecraft.server.level.ServerLevel;

/**
 * The only place that names WorldEdit's platform world classes. WorldEdit 7.4.3+ (MC 26.x) calls
 * its Fabric world {@code coremc.internal.CoreMcWorld}; 7.2.x-7.4.2 call it
 * {@code fabric.FabricWorld}. Both expose the native level behind {@code getWorld()}; the old
 * versions type it as {@code Level}, so the server level is checked with an instanceof.
 */
public final class WeWorlds {
    private WeWorlds() {
    }

    /** The server level behind a WorldEdit world, or null for a non-Minecraft world. */
    public static ServerLevel serverLevel(World world) {
        //? if >=26.1 {
        return world instanceof com.sk89q.worldedit.coremc.internal.CoreMcWorld level ? level.getWorld() : null;
        //?} else {
        //return world instanceof com.sk89q.worldedit.fabric.FabricWorld fabric
        //    && fabric.getWorld() instanceof ServerLevel level ? level : null;
        //?}
    }
}
