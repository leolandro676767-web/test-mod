package de.test.mixin;

import de.test.RenderMods;
import net.minecraft.client.ClientClockManager;
import net.minecraft.core.Holder;
import net.minecraft.world.clock.WorldClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Time Changer: Seit 26.2 gibt es keine Tageszeit am Level mehr, Himmel und Licht lesen die "Uhren" ueber
 * ClientClockManager. Hier wird nur die Uhrzeit ersetzt, der Tag (Mondphase) bleibt vom Server.
 */
@Mixin(ClientClockManager.class)
public abstract class ClockMixin {
    @Inject(method = "getTotalTicks", at = @At("RETURN"), cancellable = true, require = 0)
    private void test$time(Holder<WorldClock> definition, CallbackInfoReturnable<Long> cir) {
        if (!RenderMods.timeChanger) return;
        try {
            cir.setReturnValue(RenderMods.changedClock(cir.getReturnValue()));
        } catch (RuntimeException ignored) {
            // nur Optik
        }
    }
}
