package dev.axiomwegui.mixin;

import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.selection.SelectionSync;
import dev.axiomwegui.we.Singleplayer;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A WorldEdit command typed in chat also works on the current Axiom selection. */
// The vanilla class is obfuscated on 1.20.1-1.21.11: there the mixin must be remapped by Loom
// (default `remap = true`, the names are baked into the built class), while the unobfuscated
// 26.x builds must not remap anything.
//? if >=26.1
@Mixin(value = ClientPacketListener.class, remap = false)
//? else
//@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    //? if >=26.1
    @Inject(method = "sendCommand", at = @At("HEAD"), require = 0, remap = false)
    //? else
    //@Inject(method = "sendCommand", at = @At("HEAD"), require = 0)
    private void axiomwegui$publishSelection(String command, CallbackInfo ci) {
        MixinPlugin.mark("commands");
        if (Singleplayer.active()) {
            Singleplayer.rememberLocalPlayer();
            SelectionSync.publish();
        }
    }
}
