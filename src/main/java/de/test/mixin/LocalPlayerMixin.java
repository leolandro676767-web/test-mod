package de.test.mixin;

import de.test.CameraMods;
import de.test.Safe;
import de.test.PlayerMods;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Portals: das Spiel schliesst Menues im Netherportal nicht mehr.
 * Freecam: der Koerper bleibt "gesteuert", obwohl die Kamera woanders ist - so bewegen ihn die Module weiter
 * (Bots, Auto Fish ...) und der Server bekommt die Bewegung.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
    @Inject(method = "handlePortalTransitionEffect", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$portal(boolean active, CallbackInfo ci) {
        if (Safe.test("Portals", () -> PlayerMods.portals)) ci.cancel();
    }

    @Inject(method = "isControlledCamera", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$freecamBody(CallbackInfoReturnable<Boolean> cir) {
        if (Safe.test("Freecam", CameraMods::driveBody)) cir.setReturnValue(true);
    }
}
