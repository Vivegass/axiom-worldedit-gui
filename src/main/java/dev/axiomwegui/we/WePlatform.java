package dev.axiomwegui.we;

import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.fabric.FabricAdapter;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.item.ItemType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

/**
 * The only place that names the WorldEdit adapter classes. WorldEdit 7.4.3+ (MC 26.x) turned
 * {@code FabricAdapter} into an instance ({@code FabricAdapter.get()} with
 * {@code fromNativePlayer/toNativeItem/toNativeBlockState/fromNativeBlockState}); 7.2.x-7.4.2 keep
 * static {@code adapt(...)}/{@code adaptPlayer(...)} methods. Every cross-boundary conversion goes
 * through here, so the rest of the addon never branches on the adapter.
 */
public final class WePlatform {
    private WePlatform() {
    }

    /** The WorldEdit actor for a server player. */
    public static Player player(ServerPlayer serverPlayer) {
        //? if >=26.1
        return FabricAdapter.get().fromNativePlayer(serverPlayer);
        //? else
        //return FabricAdapter.adaptPlayer(serverPlayer);
    }

    /** The Minecraft item for a WorldEdit item type. */
    public static Item item(ItemType type) {
        //? if >=26.1
        return FabricAdapter.get().toNativeItem(type);
        //? else
        //return FabricAdapter.adapt(type);
    }

    /** The Minecraft block state for a WorldEdit block state. */
    public static net.minecraft.world.level.block.state.BlockState blockState(BlockState state) {
        //? if >=26.1
        return FabricAdapter.get().toNativeBlockState(state);
        //? else
        //return FabricAdapter.adapt(state);
    }

    /** The WorldEdit block state for a Minecraft block state. */
    public static BlockState weState(net.minecraft.world.level.block.state.BlockState state) {
        //? if >=26.1
        return FabricAdapter.get().fromNativeBlockState(state);
        //? else
        //return FabricAdapter.adapt(state);
    }

    /**
     * Whether the {@code //brush} command binds the brush to the item it reads from the main hand
     * (WorldEdit 7.2.15, MC 1.20.1): there the addon must swap a dummy tool item into the hand and
     * capture the brush from the session once the command is done. WorldEdit 7.3+ (MC 1.21.1+) hands
     * the brush over through {@code LocalSession.forceBrush}, which the addon intercepts before any
     * binding, so the hand is never touched (the 0.3.0-proven 26.3 path).
     */
    public static boolean brushBindsToItem() {
        //? if <1.21.1 {
        //return true;
        //?} else {
        return false;
        //?}
    }

    /**
     * Whether the placement-target override is available: WorldEdit gained the session
     * {@code Placement} record in 7.3 (MC 1.21.1). On WorldEdit 7.2.15 (MC 1.20.1) the target
     * selector stays disabled in the UI instead of silently acting at the player.
     */
    public static boolean placementTargetSupported() {
        //? if >=1.21.1
        return true;
        //? else
        //return false;
    }
}
