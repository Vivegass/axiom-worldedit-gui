package dev.axiomwegui.we;

import com.sk89q.worldedit.world.biome.BiomeType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/**
 * WorldEdit registry ids on Minecraft's side. {@code Keyed#id()} (the short form every WorldEdit
 * 7.3+ type answers to) does not exist in 7.2.15, so the universal {@code getId()} is used at the
 * call sites; only the Minecraft key construction branches here: {@code ResourceLocation} was
 * renamed {@code Identifier} in MC 1.21.11, and {@code ResourceLocation.parse} appeared in 1.20.5
 * (1.20.1 only has the constructor).
 */
public final class WeIds {
    private WeIds() {
    }

    /** The Minecraft registry key of a WorldEdit biome type. */
    public static ResourceKey<Biome> biomeKey(BiomeType biome) {
        String name = biome.getId();
        //? if >=1.21.11 {
        return ResourceKey.create(Registries.BIOME, net.minecraft.resources.Identifier.parse(name));
        //?} else if >=1.20.5 {
        //return ResourceKey.create(Registries.BIOME, net.minecraft.resources.ResourceLocation.parse(name));
        //?} else {
        //return ResourceKey.create(Registries.BIOME, new net.minecraft.resources.ResourceLocation(name));
        //?}
    }
}
