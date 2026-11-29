package de.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import de.test.RenderMods;
import de.test.Safe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Render: Feuer und Wasser vor den Augen weglassen. */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectMixin {
    @Inject(method = "submitFire", at = @At("HEAD"), cancellable = true, require = 0)
    private static void test$fire(PoseStack poseStack, SubmitNodeCollector collector, TextureAtlasSprite sprite,
            CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noFire)) ci.cancel();
    }

    @Inject(method = "submitWater", at = @At("HEAD"), cancellable = true, require = 0)
    private static void test$water(Minecraft minecraft, PoseStack poseStack, SubmitNodeCollector collector,
            CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noWaterOverlay)) ci.cancel();
    }
}
