package de.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import de.test.CameraMods;
import de.test.RenderMods;
import de.test.Safe;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Render: Feuer und Wasser vor den Augen weglassen. Freecam: kein Block vor dem Bild. */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectMixin {
    /**
     * Freecam: Steckt die Kamera in einem Block, nicht dessen Textur vors ganze Bild legen. Seit 26.4 prueft Minecraft
     * dafuer die Kamera statt des Kopfes, ohne das saehe man beim Durchfliegen nur noch den Block.
     */
    @Inject(method = "submit", at = @At("HEAD"), require = 0)
    private void test$freecamWall(float partialTicks, SubmitNodeCollector collector, PlayerRenderState player,
            CameraRenderState camera, boolean hideGui, CallbackInfo ci) {
        if (player != null && Safe.test("Freecam", CameraMods::driveBody)) player.blockOverlay = null;
    }

    @Inject(method = "submitFire", at = @At("HEAD"), cancellable = true, require = 0)
    private static void test$fire(PoseStack poseStack, SubmitNodeCollector collector, TextureAtlasSprite sprite,
            CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noFire)) ci.cancel();
    }

    @Inject(method = "submitWater", at = @At("HEAD"), cancellable = true, require = 0)
    private static void test$water(CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noWaterOverlay)) ci.cancel();
    }
}
