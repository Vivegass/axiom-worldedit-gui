package dev.axiomwegui.tool;

/**
 * An immutable snapshot of one inspected block, made on the integrated-server thread and consumed on the
 * client thread (HUD toast, clipboard and Tool Options).
 *
 * @param blockState    the block with its properties, e.g. {@code minecraft:oak_stairs[facing=north,...]}
 * @param position      the clicked coordinates as {@code x y z}
 * @param biome         the biome id at the block, e.g. {@code minecraft:plains}
 * @param blockLight    the block light level at the block
 * @param skyLight      the sky light level at the block
 * @param blockEntity   the block entity type id, or "" when the block has none
 * @param capturedAt    when the snapshot was taken (client-clock millis; shown for a few seconds)
 */
public record BlockInfo(String blockState, String position, String biome, int blockLight, int skyLight,
                        String blockEntity, long capturedAt) {
}
