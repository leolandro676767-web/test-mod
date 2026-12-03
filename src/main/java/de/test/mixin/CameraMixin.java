package de.test.mixin;

import de.test.Safe;
import de.test.RenderMods;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Camera Tweaks: Abstand in der 3rd-Person-Ansicht.
 * require = 0: trifft die Methode nicht, bleibt es wirkungslos.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    // 26.2: getMaxZoom rechnet mit float (vorher double) - mit der alten Signatur griff das nie
    @Inject(method = "getMaxZoom(F)F", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$maxZoom(float startingDistance, CallbackInfoReturnable<Float> cir) {
        if (Safe.test("Camera Tweaks", () -> RenderMods.cameraTweaks && RenderMods.cameraNoClip)) {
            cir.setReturnValue((float) RenderMods.cameraDistance);
        }
    }

}
