package de.test.mixin;

import de.test.Extras;
import de.test.MiscMods;
import de.test.RenderMods;
import net.minecraft.resources.Identifier;
import de.test.Safe;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Eigenes Fadenkreuz: ist es an, zeichnen wir statt Minecraft. Auf Bots mit Fenster hinten: gar keine Anzeigen. */
@Mixin(Hud.class)
public abstract class HudMixin {
    /** Bot mit Fenster hinten: statt aller Anzeigen nur ein ruhiges Bild mit Hinweis. */
    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$botHidden(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
        if (!Safe.test("Bots", MiscMods::botViewHidden)) return;
        Safe.run("Bots", () -> MiscMods.drawBotHidden(graphics));
        ci.cancel();
    }

    @Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$crosshair(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
        if (Safe.test("Fadenkreuz", () -> Extras.drawCrosshair(graphics))) ci.cancel();
    }

    /** No Render: den Kuerbis-Rand (geschnitzter Kuerbis auf dem Kopf) nicht zeichnen. */
    @Inject(method = "extractTextureOverlay", at = @At("HEAD"), cancellable = true, require = 0)
    private void test$pumpkin(GuiGraphicsExtractor graphics, Identifier texture, float alpha, CallbackInfo ci) {
        if (Safe.test("No Render", () -> RenderMods.noRender && RenderMods.noPumpkin
                && texture.getPath().contains("pumpkinblur"))) {
            ci.cancel();
        }
    }
}
