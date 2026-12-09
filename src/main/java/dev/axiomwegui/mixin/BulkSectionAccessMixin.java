package dev.axiomwegui.mixin;

import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.journal.WorldCapture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.BulkSectionAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Anchors the sections a {@code BulkSectionAccess} hands out to their {@code SectionPos}, so
 * {@link LevelChunkSectionMixin} can turn the raw {@code LevelChunkSection.setBlockState} writes of
 * {@code OreFeature} &amp; friends (MC 26.3 bytecode: the feature mutates the section directly, never
 * through {@code Level.setBlock}) into journalable, client-visible changes while a capture runs
 * ({@code //feature}, {@code //structure}, click tools). Gated on {@code WorldCapture.isActive()};
 * no capture means one volatile read per call and nothing else.
 */
// The vanilla class is obfuscated on 1.20.1-1.21.11: there the mixin must be remapped by Loom
// (default `remap = true`, the names are baked into the built class), while the unobfuscated
// 26.x builds must not remap anything.
//? if >=26.1
@Mixin(value = BulkSectionAccess.class, remap = false)
//? else
//@Mixin(BulkSectionAccess.class)
public abstract class BulkSectionAccessMixin {
    //? if >=26.1 {
    @Inject(method = "getSection(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/chunk/LevelChunkSection;",
        at = @At("TAIL"), require = 0, remap = false)
    //?} else {
    //@Inject(method = "getSection(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/chunk/LevelChunkSection;",
    //    at = @At("TAIL"), require = 0)
    //?}
    private void axiomwegui$anchor(BlockPos pos, CallbackInfoReturnable<LevelChunkSection> cir) {
        if (!WorldCapture.isActive()) {
            return;
        }
        MixinPlugin.mark("journal");
        try {
            WorldCapture.noteSection(cir.getReturnValue(), pos);
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }
}
