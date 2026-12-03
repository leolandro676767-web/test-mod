package de.test.mixin;

import de.test.Safe;
import de.test.RenderMods;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Render (Hurt Cam). Das Zielen (No Mining Trace) steckt seit 26.2 in Minecraft.pick - siehe MinecraftMixin. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    /** No Render: kein Wackeln der Kamera, wenn man getroffen wird. */
    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$hurtCam(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noHurtCam)) ci.cancel();
    }
}
