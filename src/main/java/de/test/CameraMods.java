package de.test;

import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import org.lwjgl.glfw.GLFW;

/**
 * Freecam und Free Look, ohne Kamera-Mixins.
 * <p>Freecam: Die Kamera bekommt eine eigene, unsichtbare Figur ({@code setCameraEntity}). Die Maus
 * dreht weiterhin den Spieler; jede Drehung wird sofort auf die Kamera-Figur uebertragen und der
 * Spieler zurueckgedreht. Der Koerper hoert nicht auf deine Tasten (die bewegen die Kamera), aber alle
 * Module steuern ihn weiter: was sie in einem Tick an Tasten druecken und wie sie ihn drehen, gilt fuer den
 * Koerper (der Mixin laesst ihn dafuer "gesteuert" bleiben, so geht auch die Bewegung an den Server). So kann
 * man Auto Fish, der Rohstoff-Farm oder dem Debris Miner von aussen zuschauen. Ohne Modul steht er einfach still.
 * <p>Free Look: Der Spieler bleibt die Kamera und dreht sich frei; nur fuer die Dauer seiner
 * Bewegungsberechnung (zwischen Tick-Anfang und -Ende) wird die eigentliche Laufrichtung eingesetzt.
 * Standardmaessig schaltet Free Look in die 3rd-Person-Ansicht und schaut schraeg von der Seite zu;
 * die Kamera folgt dabei weich der Laufrichtung. Was waehrend des Ticks die Laufrichtung aendert
 * (z.B. "Zu Koordinaten gehen"), bleibt erhalten - so kann man dem Laufen und Bauen zuschauen.
 */
public final class CameraMods {
    private CameraMods() {
    }

    private static final int OFF = 0;
    private static final int FREECAM = 1;
    private static final int FREELOOK = 2;

    private static RemotePlayer cam;
    private static int mode = OFF;
    private static float camYaw;
    private static float camPitch;
    private static float bodyYaw;
    private static float bodyPitch;
    private static float walkYaw;   // Free Look: Laufrichtung des Koerpers
    private static float walkPitch;
    private static float lookYaw;   // Free Look: Blickrichtung der Kamera
    private static float lookPitch;
    private static float heading;   // Free Look: geglaettete Bewegungsrichtung (Kamera folgt ihr)
    private static float rel;       // Free Look: Kamerawinkel relativ zur Bewegungsrichtung
    private static long lastFrame;
    private static CameraType prevCamera; // Ansicht vor Free Look (wird danach wiederhergestellt)
    private static int camIds;
    /** Freecam: diese Tasten gehoeren dem Koerper - und damit nur den Modulen, nicht deiner Tastatur. */
    private static KeyMapping[] bodyKeys;
    /** Was die Module im letzten Tick gedrueckt haben (gilt fuer den Koerper im naechsten Tick). */
    private static boolean[] intent = new boolean[0];

    public static boolean active() {
        return mode != OFF;
    }

    /** Fuer den Mixin: in Freecam bleibt der Koerper "gesteuert" (Module bewegen ihn, der Server sieht es). */
    public static boolean driveBody() {
        return mode == FREECAM && cam != null;
    }

    private static KeyMapping[] bodyKeys(Minecraft mc) {
        if (bodyKeys == null) {
            var o = mc.options;
            bodyKeys = new KeyMapping[] {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift,
                    o.keySprint, o.keyAttack, o.keyUse};
            intent = new boolean[bodyKeys.length];
        }
        return bodyKeys;
    }

    // ---------- Start / Stopp ----------

    private static void start(Minecraft mc, LocalPlayer p, int newMode) {
        if (newMode == FREELOOK) {
            walkYaw = p.getYRot();
            walkPitch = p.getXRot();
            heading = walkYaw;
            prevCamera = null;
            if (RenderMods.freeLookThird) {
                // schraeg von der Seite: Kamera seitlich hinter dem Spieler, leicht von oben
                rel = RenderMods.freeLookAngle;
                lookYaw = walkYaw + rel;
                lookPitch = Math.max(-90f, Math.min(90f, RenderMods.freeLookPitch));
                prevCamera = mc.options.getCameraType();
                if (prevCamera != CameraType.THIRD_PERSON_BACK) {
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                } else {
                    prevCamera = null; // war schon so: nichts zurueckzustellen
                }
            } else {
                rel = 0f;
                lookYaw = walkYaw;
                lookPitch = walkPitch;
            }
            lastFrame = System.nanoTime();
            setRot(p, lookYaw, lookPitch); // Bild sofort aus dem neuen Winkel
            mode = FREELOOK;
            return;
        }
        try {
            cam = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "1912-Kamera"));
        } catch (RuntimeException e) {
            p.sendSystemMessage(Lang.literal(
                    "§c1912: Kamera konnte nicht erstellt werden"));
            RenderMods.freecam = false;
            RenderMods.freeLook = false;
            return;
        }
        // Eine eigene Kennung (ID) geben: andere Mods (z.B. die Animationen vom NoRisk Client) fragen die
        // ID der Kamera-Figur ab, und ohne ID stuerzt das Spiel dann ab. Negativ, damit sie nie mit
        // einem echten Wesen auf dem Server zusammenfaellt.
        cam.setId(-1912000 - (++camIds % 1000));
        cam.copyPosition(p);
        cam.xo = p.getX();
        cam.yo = p.getY();
        cam.zo = p.getZ();
        bodyYaw = p.getYRot();
        bodyPitch = p.getXRot();
        camYaw = bodyYaw;
        camPitch = bodyPitch;
        applyCamRotation();
        bodyKeys(mc);
        java.util.Arrays.fill(intent, false); // bis ein Modul etwas drueckt, steht der Koerper
        mode = newMode;
        mc.setCameraEntity(cam);
    }

    private static void stop(Minecraft mc) {
        if (mode == FREELOOK) {
            // wieder in Laufrichtung schauen (sonst dreht sich der Spieler auf den Kamerawinkel)
            LocalPlayer p = mc.player;
            if (p != null) setRot(p, walkYaw, walkPitch);
            if (prevCamera != null && mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK) {
                mc.options.setCameraType(prevCamera);
            }
            prevCamera = null;
            mode = OFF;
            return;
        }
        if (mc.player != null) mc.setCameraEntity(mc.player);
        releaseKeys(mc);
        cam = null;
        mode = OFF;
    }

    /** Beim Verlassen der Welt alles zuruecksetzen (Freecam soll nach dem Beitreten nicht sofort an sein). */
    private static void reset() {
        if (mode == FREELOOK && prevCamera != null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK) mc.options.setCameraType(prevCamera);
        }
        prevCamera = null;
        cam = null;
        mode = OFF;
        RenderMods.freecam = false;
        RenderMods.freeLook = false;
        if (intent.length > 0) java.util.Arrays.fill(intent, false);
    }

    // ---------- Drehung (pro Frame und pro Tick) ----------

    /** Maus-Drehung des Spielers auf die Kamera uebertragen und den Spieler zurueckdrehen. */
    private static void transferRotation(LocalPlayer p) {
        float dy = p.getYRot() - bodyYaw;
        float dp = p.getXRot() - bodyPitch;
        if (dy != 0f || dp != 0f) {
            camYaw += dy;
            camPitch = Math.max(-90f, Math.min(90f, camPitch + dp));
            p.setYRot(bodyYaw);
            p.setXRot(bodyPitch);
            p.yRotO = bodyYaw;
            p.xRotO = bodyPitch;
        }
        applyCamRotation();
    }

    private static void applyCamRotation() {
        if (cam == null) return;
        cam.setYRot(camYaw);
        cam.setXRot(camPitch);
        cam.yRotO = camYaw;
        cam.xRotO = camPitch;
        // Die Kamera schaut entlang der Kopfdrehung und mischt dabei alten und neuen Wert. Der alte
        // Wert muss mitgesetzt werden, sonst pendelt das Bild 20-mal pro Sekunde zwischen beiden.
        cam.setYHeadRot(camYaw);
        cam.yHeadRotO = camYaw;
        cam.yBodyRot = camYaw;
        cam.yBodyRotO = camYaw;
    }

    /** Jeden Frame aus dem HUD-Zeichnen aufgerufen: sorgt fuer fluessiges Umsehen. */
    public static void frame(Minecraft mc) {
        if (mode == FREELOOK && mc.player != null) {
            long now = System.nanoTime();
            double dt = Math.min(0.1, (now - lastFrame) / 1e9);
            lastFrame = now;
            takeMouse(mc.player);
            if (RenderMods.freeLookFollow && RenderMods.freeLookThird) {
                // weich hinter der Laufrichtung herschwenken (ca. eine halbe Sekunde)
                float target = heading + rel;
                float diff = wrap(target - lookYaw);
                lookYaw += diff * (float) (1.0 - Math.exp(-dt * 4.0));
            }
            setRot(mc.player, lookYaw, lookPitch);
            return;
        }
        if (mode != FREECAM || mc.player == null || cam == null) return;
        transferRotation(mc.player);
    }

    /** Free Look: Mausbewegung seit dem letzten Mal uebernehmen (sie dreht die Kamera um den Spieler). */
    private static void takeMouse(LocalPlayer p) {
        float dy = wrap(p.getYRot() - lookYaw);
        float dp = p.getXRot() - lookPitch;
        if (dy != 0f) {
            lookYaw += dy;
            rel = wrap(rel + dy);
        }
        if (dp != 0f) lookPitch = Math.max(-90f, Math.min(90f, lookPitch + dp));
    }

    private static void setRot(LocalPlayer p, float yaw, float pitch) {
        p.setYRot(yaw);
        p.yRotO = yaw;
        p.setXRot(pitch);
        p.xRotO = pitch;
    }

    private static float wrap(float a) {
        a %= 360f;
        if (a >= 180f) a -= 360f;
        if (a < -180f) a += 360f;
        return a;
    }

    // ---------- Ticks ----------

    /** Tick-Anfang: Modus wechseln, Drehung uebertragen, in Freecam den Koerper stillhalten. */
    public static void startTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            if (mode != OFF) reset();
            return;
        }
        // (Freecam muss nicht mehr auf den Boden warten: der Koerper faellt und bewegt sich ganz normal weiter)
        int want = RenderMods.freecam ? FREECAM : RenderMods.freeLook ? FREELOOK : OFF;
        if (want != mode) {
            if (mode != OFF) stop(mc);
            if (want != OFF) start(mc, p, want);
        }
        if (mode == FREELOOK) {
            // Blickrichtung merken, fuer Bewegung, Abbauen und Bauen die Laufrichtung einsetzen
            takeMouse(p);
            setRot(p, walkYaw, walkPitch);
            // Fadenkreuz aus Sicht des Koerpers: abgebaut wird, wo der Spieler hinschaut, nicht die Kamera
            HitResult hit = p.pick(4.5, 1.0f, false);
            if (hit != null) mc.hitResult = hit;
            return;
        }
        if (mode == OFF || cam == null) return;
        // Jemand anderes (z.B. Zuschauer-Modus) hat die Kamera uebernommen
        if (mc.getCameraEntity() != cam) {
            mode = OFF;
            cam = null;
            RenderMods.freecam = false;
            RenderMods.freeLook = false;
            return;
        }
        transferRotation(p);
        if (mode == FREECAM) {
            // Deine Tasten bewegen nur die Kamera: fuer den Koerper gilt, was die Module im letzten Tick
            // gedrueckt haben (deine Tastendruecke dazwischen werden damit ueberschrieben)
            KeyMapping[] keys = bodyKeys(mc);
            for (int i = 0; i < keys.length; i++) Look.setKey(keys[i], intent[i]);
            if (RenderMods.freecamBlockClicks) {
                while (mc.options.keyAttack.consumeClick()) {
                    // Klicks verwerfen
                }
                while (mc.options.keyUse.consumeClick()) {
                    // Klicks verwerfen
                }
            }
        }
    }

    /**
     * Free Look, ganz am Ende des Ticks (nach allen Modulen, auch nach "Zu Koordinaten gehen"):
     * die neue Laufrichtung merken und fuer das Bild wieder die Kamera-Blickrichtung einsetzen.
     */
    public static void afterTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (driveBody() && p != null) {
            // Was die Module in diesem Tick gedrueckt haben, gilt fuer den Koerper im naechsten Tick; ihre
            // Drehung gehoert dem Koerper (nicht der Kamera) und ist die neue Ausgangslage fuer die Maus
            KeyMapping[] keys = bodyKeys(mc);
            for (int i = 0; i < keys.length; i++) intent[i] = keys[i].isDown();
            bodyYaw = p.getYRot();
            bodyPitch = p.getXRot();
            return;
        }
        if (mode != FREELOOK || p == null) return;
        walkYaw = p.getYRot();
        walkPitch = p.getXRot();
        // Bewegungsrichtung (rueckwaerts Bruecke bauen zaehlt als vorwaerts): der Kamera-Schwenk folgt ihr
        double mx = p.getX() - p.xo;
        double mz = p.getZ() - p.zo;
        if (mx * mx + mz * mz > 0.03 * 0.03) {
            float raw = (float) (Math.toDegrees(Math.atan2(mz, mx)) - 90.0);
            heading += wrap(raw - heading) * 0.25f;
        }
        setRot(p, lookYaw, lookPitch);
    }

    /**
     * Freecam, nach dem Zielen des Spiels (vom Mixin, jedes Bild und jeden Tick): gezielt, abgebaut und
     * benutzt wird, wohin der Koerper schaut - nicht die Kamera. Sonst wuerden die Module ins Leere greifen.
     */
    public static void afterPick(Minecraft mc, float partialTicks) {
        LocalPlayer p = mc.player;
        if (!driveBody() || p == null) return;
        HitResult hit = p.raycastHitResult(partialTicks, p);
        mc.hitResult = hit;
        mc.crosshairPickEntity = hit instanceof EntityHitResult eh ? eh.getEntity() : null;
    }

    /** Tick-Ende: Kamera bewegen (Freecam). */
    public static void endTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (mode != FREECAM || cam == null || p == null) return;
        cam.xo = cam.getX();
        cam.yo = cam.getY();
        cam.zo = cam.getZ();
        if (mc.gui.screen() != null) return;
        long win = GLFW.glfwGetCurrentContext();
        if (win == 0L) return;
        double f = (down(mc.options.keyUp, win) ? 1 : 0) - (down(mc.options.keyDown, win) ? 1 : 0);
        double s = (down(mc.options.keyLeft, win) ? 1 : 0) - (down(mc.options.keyRight, win) ? 1 : 0);
        double u = (down(mc.options.keyJump, win) ? 1 : 0) - (down(mc.options.keyShift, win) ? 1 : 0);
        double speed = RenderMods.freecamSpeed / 20.0 * (down(mc.options.keySprint, win) ? 2.0 : 1.0);
        double len = Math.sqrt(f * f + s * s);
        if (len > 1e-6) {
            f /= len;
            s /= len;
        }
        double yaw = Math.toRadians(camYaw);
        double dx = (-Math.sin(yaw) * f + Math.cos(yaw) * s) * speed;
        double dz = (Math.cos(yaw) * f + Math.sin(yaw) * s) * speed;
        double dy = u * speed;
        cam.setPos(cam.getX() + dx, cam.getY() + dy, cam.getZ() + dz);
    }

    // ---------- Tasten ----------

    /** Physischer Tastenzustand (unabhaengig davon, was das Spiel gerade fuer die Taste haelt). */
    static boolean down(KeyMapping k, long win) {
        InputConstants.Key key = InputConstants.getKey(k.saveString());
        if (key.getType() != InputConstants.Type.KEYSYM) return false;
        int code = key.getValue();
        return code >= 0 && GLFW.glfwGetKey(win, code) == GLFW.GLFW_PRESS;
    }

    private static void releaseKeys(Minecraft mc) {
        KeyMapping[] keys = {mc.options.keyUp, mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight,
                mc.options.keyJump, mc.options.keyShift, mc.options.keySprint};
        for (KeyMapping k : keys) k.setDown(false);
    }
}
