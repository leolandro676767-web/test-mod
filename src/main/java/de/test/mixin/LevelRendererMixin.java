package de.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import de.test.RenderMods;
import de.test.Safe;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Block Selection: den Auswahlrahmen einfaerben oder verstecken. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "submitBlockOutline", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$hideOutline(PoseStack poseStack, SubmitNodeCollector collector, LevelRenderState state,
            CallbackInfo ci) {
        if (Safe.test("Block Selection", () -> RenderMods.blockSelection && RenderMods.blockSelMode == 2)) ci.cancel();
    }

    @ModifyVariable(method = "submitHitOutline", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private int test$outlineColor(int color) {
        // der dicke schwarze Rand bei hohem Kontrast bleibt, wie er ist
        if (color == 0xFF000000) return color;
        return Safe.map("Block Selection", color,
                () -> RenderMods.blockSelection && RenderMods.blockSelMode == 1 ? RenderMods.blockSelColor() : color);
    }
}
