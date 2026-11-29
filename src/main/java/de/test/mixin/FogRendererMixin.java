package de.test.mixin;

import de.test.RenderMods;
import de.test.Safe;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No Render: Nebel weg - auch unter Wasser, in Lava und bei Blindheit. */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    @Inject(method = "setupFog", at = @At("RETURN"), require = 0)
    private void test$noFog(Camera camera, int renderDistanceInChunks, DeltaTracker deltaTracker,
            float darkenWorldAmount, ClientLevel level, CallbackInfoReturnable<FogData> cir) {
        if (!Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noFog)) return;
        FogData fog = cir.getReturnValue();
        if (fog == null) return;
        // Anfang und Ende weit hinter die Sichtweite legen: dann wird nichts mehr eingenebelt
        fog.environmentalStart = 1.0e6f;
        fog.environmentalEnd = 1.0e6f + 1f;
        fog.renderDistanceStart = 1.0e6f;
        fog.renderDistanceEnd = 1.0e6f + 1f;
    }
}
