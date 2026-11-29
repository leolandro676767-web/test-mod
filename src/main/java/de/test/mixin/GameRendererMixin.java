package de.test.mixin;

import de.test.Safe;
import de.test.PlayerMods;
import de.test.RenderMods;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Mining Trace: nach dem normalen Zielen ein Wesen durch den Block dahinter ersetzen. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "pick(F)V", at = @At("TAIL"), require = 0)
    private void test$afterPick(float partialTick, CallbackInfo ci) {
        Safe.run("No Mining Trace", () -> PlayerMods.afterPick(Minecraft.getInstance()));
    }

    /** No Render: kein Wackeln der Kamera, wenn man getroffen wird. */
    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$hurtCam(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noHurtCam)) ci.cancel();
    }
}
