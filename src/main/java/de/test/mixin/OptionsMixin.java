package de.test.mixin;

import de.test.MiscMods;
import de.test.Safe;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Bots schreiben options.txt nicht: Oft teilen sich alle Accounts ein Launcher-Profil, und der Hauptaccount bekaeme
 * sonst die Leistungswerte der Bots (Sichtweite 2, 10 FPS, kein Ton). require = 0: fehlt die Methode, startet das
 * Spiel trotzdem.
 */
@Mixin(Options.class)
public abstract class OptionsMixin {
    @Inject(method = "save()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$botKeepsOptions(CallbackInfo ci) {
        if (Safe.test("Bots", () -> !MiscMods.mayWriteOptions())) ci.cancel();
    }
}
