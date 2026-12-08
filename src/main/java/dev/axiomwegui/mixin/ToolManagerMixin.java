package dev.axiomwegui.mixin;

import com.moulberry.axiom.tools.ToolManager;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.brush.WeBrushTool;
import dev.axiomwegui.tool.WeClickTool;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds the WorldEdit brush and click tools to Axiom's tool list, after Axiom's own tools. */
@Mixin(value = ToolManager.class, remap = false)
public abstract class ToolManagerMixin {
    @Inject(method = "initializeTools", at = @At("RETURN"), require = 0, remap = false)
    private static void axiomwegui$addTools(CallbackInfo ci) {
        List<com.moulberry.axiom.tools.Tool> tools = null;
        try {
            tools = ToolManager.getTools();
            if (tools != null && !tools.contains(WeBrushTool.INSTANCE)) {
                ToolManager.addTool(WeBrushTool.INSTANCE);
            }
            MixinPlugin.mark("tools");
        } catch (Throwable t) {
            MixinPlugin.degrade("tools", t);
        }
        try {
            if (tools != null && !tools.contains(WeClickTool.INSTANCE)) {
                ToolManager.addTool(WeClickTool.INSTANCE);
            }
            MixinPlugin.mark("clicktools");
        } catch (Throwable t) {
            MixinPlugin.degrade("clicktools", t);
        }
    }
}
