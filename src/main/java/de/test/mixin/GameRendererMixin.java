package de.test.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import de.test.MiscMods;
import de.test.Safe;
import de.test.RenderMods;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No Render (Hurt Cam) und "Bild aus" auf Bots. Das Zielen (No Mining Trace) steckt seit 26.2 in Minecraft.pick - siehe
 * MinecraftMixin.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    /** No Render: kein Wackeln der Kamera, wenn man getroffen wird. */
    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$hurtCam(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noHurtCam)) ci.cancel();
    }

    /**
     * Bot mit Fenster hinten: die Welt gar nicht erst vorbereiten. Der ganze Aufruf faellt weg (auch das, was andere
     * Mods daran haengen), so bleibt alles zueinander passend.
     */
    @WrapWithCondition(method = "extract", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/"
            + "LevelExtractor;extract(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V"), require = 0)
    private boolean test$extractWorld(LevelExtractor extractor, DeltaTracker delta, Camera camera, float partial) {
        return !Safe.test("Bots", MiscMods::botViewHidden);
    }

    /** Bot mit Fenster hinten: die Welt nicht zeichnen. */
    @WrapWithCondition(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V"), require = 0)
    private boolean test$renderWorld(GameRenderer self) {
        return !Safe.test("Bots", MiscMods::botViewHidden);
    }
}
