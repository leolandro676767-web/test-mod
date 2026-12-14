package de.test.mixin;

import de.test.RenderMods;
import net.minecraft.client.ClientClockManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Time Changer: Seit 26.2 gibt es keine Tageszeit am Level mehr, Himmel und Licht lesen die "Uhren" ueber
 * ClientClockManager (seit 26.3 ueber dessen ClientClockInstance). Hier wird nur die Uhrzeit ersetzt, der Tag
 * (Mondphase) bleibt vom Server.
 */
@Mixin(ClientClockManager.ClientClockInstance.class)
public abstract class ClockMixin {
    @Inject(method = "totalTicks", at = @At("RETURN"), cancellable = true, require = 0)
    private void test$time(CallbackInfoReturnable<Long> cir) {
        if (!RenderMods.timeChanger) return;
        try {
            cir.setReturnValue(RenderMods.changedClock(cir.getReturnValue()));
        } catch (RuntimeException ignored) {
            // nur Optik
        }
    }
}
