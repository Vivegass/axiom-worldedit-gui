package dev.axiomwegui.compat;

import net.minecraft.nbt.CompoundTag;

/**
 * Reads vanilla {@link CompoundTag}s the way every supported Minecraft version understands.
 * The typed-or-fallback getters ({@code getStringOr} and friends) only exist on MC 1.21.8+;
 * older versions read through {@code contains(key, type)} plus the plain getters, which return
 * their type's default for a missing or wrongly typed key - so the type check supplies the
 * fallback. NBT type ids are stable: 1 byte, 3 int, 8 string, 10 compound.
 */
public final class McNbt {
    private McNbt() {
    }

    public static String stringOr(CompoundTag tag, String key, String fallback) {
        //? if >=1.21.8
        return tag.getStringOr(key, fallback);
        //? else
        //return tag.contains(key, 8) ? tag.getString(key) : fallback;
    }

    public static boolean booleanOr(CompoundTag tag, String key, boolean fallback) {
        //? if >=1.21.8
        return tag.getBooleanOr(key, fallback);
        //? else
        //return tag.contains(key, 1) ? tag.getBoolean(key) : fallback;
    }

    public static int intOr(CompoundTag tag, String key, int fallback) {
        //? if >=1.21.8
        return tag.getIntOr(key, fallback);
        //? else
        //return tag.contains(key, 3) ? tag.getInt(key) : fallback;
    }

    public static CompoundTag compoundOrEmpty(CompoundTag tag, String key) {
        //? if >=1.21.8
        return tag.getCompoundOrEmpty(key);
        //? else
        //return tag.contains(key, 10) ? tag.getCompound(key) : new CompoundTag();
    }
}
