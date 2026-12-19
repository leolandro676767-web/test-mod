package de.test.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import de.test.CameraMods;
import de.test.MiscMods;
import de.test.PlayerMods;
import de.test.Safe;
import de.test.Walker;
import de.test.WorldMods;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Das Spiel bricht das Abbauen ab, sobald das Fenster nicht im Vordergrund ist (die Maus ist dann nicht "gefangen").
 * Waehrend der Walker einen Block auf dem Weg abbaut, die Rohstoff-Farm abbaut oder ein Bot (dessen Fenster ist nie
 * vorne) die Angriffstaste haelt, gilt sie deshalb als gedrueckt - so geht es auch im Hintergrund weiter.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @ModifyVariable(method = "continueAttack", at = @At("HEAD"), argsOnly = true, require = 0)
    private boolean test$walkerDig(boolean leftClick) {
        Minecraft mc = (Minecraft) (Object) this;
        return leftClick || Safe.test("Gehen", () -> (Walker.forceAttack() || MiscMods.backgroundAttack(mc))
                && mc.gui.screen() == null);
    }

    /**
     * Nuker, Auto Farm und Baum-Faeller bauen selbst ab (ohne dass man hinschaut). Ohne gedrueckte Maustaste
     * wuerde das Spiel jedes Abbauen sofort wieder abbrechen - solange eines davon abbaut, hier nichts tun.
     */
    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$moduleDig(boolean down, CallbackInfo ci) {
        if (Safe.test("Abbauen", WorldMods::digging)) ci.cancel();
    }

    /**
     * Nach dem normalen Zielen (26.2: pick ist hier): in Freecam vom Koerper aus zielen statt von der Kamera,
     * dann No Mining Trace (ein Wesen durch den Block dahinter ersetzen).
     */
    /**
     * Bot mit Fenster hinten oder minimiert: kein Bild an Windows abgeben (ohne Bild-Holen faellt auch das Abgeben weg).
     * Das Abgeben kann sonst den ganzen Bot ausbremsen, dann laeuft er nur noch ruckweise. Klickt man ins Fenster,
     * kommt das Bild sofort zurueck.
     */
    @WrapWithCondition(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V"), require = 0)
    private boolean test$botFrame(com.mojang.renderpearl.api.device.GpuSurface surface) {
        Minecraft mc = (Minecraft) (Object) this;
        return !Safe.test("Bots", () -> MiscMods.botNoFrame(mc.getWindow().isIconified()));
    }

    /** Bots: haengt ein Bild doch einmal, holt er bis zu 20 statt 10 Takte nach (sonst laeuft er langsamer). */
    @ModifyConstant(method = "runTick", constant = @Constant(intValue = 10), require = 0)
    private int test$botTicks(int cap) {
        return Safe.test("Bots", MiscMods::botRunning) ? 20 : cap;
    }

    @Inject(method = "pick(F)V", at = @At("TAIL"), require = 0)
    private void test$afterPick(float partialTicks, CallbackInfo ci) {
        Safe.run("Freecam", () -> CameraMods.afterPick((Minecraft) (Object) this, partialTicks));
        Safe.run("No Mining Trace", () -> PlayerMods.afterPick((Minecraft) (Object) this));
    }
}
