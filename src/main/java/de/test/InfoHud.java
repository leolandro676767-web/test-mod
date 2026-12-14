package de.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Info-Anzeige: kleines Feld mit Koordinaten (auch umgerechnet fuer Nether/Oberwelt), Richtung, FPS, Ping,
 * TPS des Servers, Geschwindigkeit, Uhrzeit, Ruestung und Totems. Jede Zeile einzeln abschaltbar.
 */
public final class InfoHud {
    private InfoHud() {
    }

    // ---------- Einstellungen (gespeichert ueber TestConfig, Praefix "ih.") ----------

    public static boolean enabled = false;
    public static int corner = 1;                  // 0 oben links, 1 oben rechts, 2 unten links, 3 unten rechts
    public static int size = 1;                    // Index in Theme.HUD_SCALES
    public static boolean coords = true;
    public static boolean otherDim = true;         // Nether-/Oberwelt-Koordinaten
    public static boolean direction = true;
    public static boolean fps = true;
    public static boolean ping = true;
    public static boolean tps = true;
    public static boolean speed = true;
    public static boolean time = false;
    public static boolean armor = true;
    public static boolean totems = true;

    static final String[] CORNERS = {"Oben links", "Oben rechts", "Unten links", "Unten rechts"};

    // ---------- Messwerte ----------

    private static int frames;
    private static long frameSecond;
    private static int fpsNow;
    private static double lastX = Double.NaN;
    private static double lastZ;
    private static double speedNow;
    private static int pingNow = -1;
    private static int pingTimer;
    // Zeitpunkte der letzten Zeit-Pakete (der Server schickt eins pro 20 Server-Ticks)
    private static final long[] timePackets = new long[8];
    private static int timeCount;
    private static volatile Class<?> timeClass;

    public static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "info_hud"),
                Safe.hud("Info-Anzeige", InfoHud::render));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "fish_hud"),
                Safe.hud("Auto Fish", InfoHud::renderFish));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "farm_hud"),
                Safe.hud("Rohstoff-Farm", InfoHud::renderFarm));
    }

    // In diesem Bild schon belegte Ecken (Info-Anzeige, Auto Fish, Rohstoff-Farm): die naechste Box in derselben
    // Ecke kommt darunter (oben) bzw. darueber (unten)
    private static final boolean[] cornerUsed = new boolean[4];
    private static final float[] cornerTop = new float[4];
    private static final float[] cornerBottom = new float[4];

    /** 12345 -> "12.345" (Deutsch, Spanisch), "12 345" (Franzoesisch), "12,345" (Englisch). */
    static String num(long v) {
        String code = Lang.code();
        char sep = "fr".equals(code) ? ' ' : "en".equals(code) ? ',' : '.';
        String digits = Long.toString(Math.abs(v));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) b.append(sep);
            b.append(digits.charAt(i));
        }
        return v < 0 ? "-" + b : b.toString();
    }

    /** Aus dem Netzwerk-Thread (ConnectionMixin): jedes ankommende Paket. */
    public static void onPacket(Object packet) {
        if (packet == null) return;
        Class<?> c = packet.getClass();
        if (timeClass == null) {
            if (!c.getSimpleName().equals("ClientboundSetTimePacket")) return;
            timeClass = c;
        } else if (c != timeClass) {
            return;
        }
        synchronized (timePackets) {
            timePackets[timeCount % timePackets.length] = System.nanoTime();
            timeCount++;
        }
    }

    /** Geschaetzte TPS des Servers; -1 = noch unbekannt. */
    static double serverTps() {
        synchronized (timePackets) {
            int n = Math.min(timeCount, timePackets.length);
            if (n < 2) return -1;
            long newest = timePackets[(timeCount - 1) % timePackets.length];
            long oldest = timePackets[(timeCount - n) % timePackets.length];
            if (System.nanoTime() - newest > 5_000_000_000L) return 0; // seit 5 s nichts: Server haengt
            double seconds = (newest - oldest) / 1.0e9;
            if (seconds <= 0) return -1;
            return Math.min(20.0, 20.0 * (n - 1) / seconds);
        }
    }

    /** Jeden Tick: Geschwindigkeit und Ping. */
    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null) {
            lastX = Double.NaN;
            synchronized (timePackets) {
                timeCount = 0;
            }
            return;
        }
        if (!Double.isNaN(lastX)) {
            double dx = p.getX() - lastX;
            double dz = p.getZ() - lastZ;
            double now = Math.sqrt(dx * dx + dz * dz) * 20.0;
            speedNow = now > 100 ? 0 : speedNow * 0.7 + now * 0.3; // Teleport nicht mitzaehlen
        }
        lastX = p.getX();
        lastZ = p.getZ();
        if (--pingTimer <= 0) {
            pingTimer = 20;
            pingNow = -1;
            var conn = mc.getConnection();
            var info = conn != null ? conn.getPlayerInfo(p.getUUID()) : null;
            if (info != null) pingNow = info.getLatency();
        }
    }

    // ---------- Zeichnen ----------

    private static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        long sec = System.currentTimeMillis() / 1000;
        frames++;
        if (sec != frameSecond) {
            fpsNow = frames;
            frames = 0;
            frameSecond = sec;
        }
        java.util.Arrays.fill(cornerUsed, false);
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (!enabled || p == null || mc.level == null || mc.gui.screen() instanceof TestScreen) return;
        var bp = p.blockPosition();

        List<String[]> lines = new ArrayList<>();
        if (coords) {
            lines.add(new String[] {"XYZ", String.format(Locale.ROOT, "%d  %d  %d", bp.getX(), bp.getY(),
                    bp.getZ())});
        }
        if (otherDim) {
            if (mc.level.dimension() == Level.NETHER) {
                lines.add(new String[] {Lang.t("Oberwelt"), (bp.getX() * 8) + "  " + (bp.getZ() * 8)});
            } else if (mc.level.dimension() == Level.OVERWORLD) {
                lines.add(new String[] {Lang.t("Nether"), Math.floorDiv(bp.getX(), 8) + "  "
                        + Math.floorDiv(bp.getZ(), 8)});
            }
        }
        if (direction) lines.add(new String[] {Lang.t("Richtung"), facing(p.getYRot())});
        if (fps) {
            lines.add(new String[] {"FPS", Integer.toString(FpsSpoof.enabled ? FpsSpoof.shown(fpsNow) : fpsNow)});
        }
        if (ping && pingNow >= 0) lines.add(new String[] {"Ping", pingNow + " ms"});
        if (tps) {
            double t = serverTps();
            if (t >= 0) lines.add(new String[] {"TPS", String.format(Locale.ROOT, "%.1f", t)});
        }
        if (speed) lines.add(new String[] {Lang.t("Tempo"), String.format(Locale.ROOT, "%.1f b/s", speedNow)});
        if (time) {
            String clock = clock(mc.level);
            if (clock != null) lines.add(new String[] {Lang.t("Uhrzeit"), clock});
        }
        if (armor) {
            String a = armorText(p);
            if (!a.isEmpty()) lines.add(new String[] {Lang.t("Rüstung"), a});
        }
        if (totems) lines.add(new String[] {"Totems", Integer.toString(Survival.totems(p))});
        if (lines.isEmpty()) return;

        var font = mc.font;
        int labelW = 0;
        int valueW = 0;
        for (String[] l : lines) {
            labelW = Math.max(labelW, font.width(l[0]));
            valueW = Math.max(valueW, font.width(l[1]));
        }
        int w = 8 + labelW + 8 + valueW + 8;
        int h = 6 + lines.size() * 11 + 3;
        float scale = Theme.HUD_SCALES[Math.max(0, Math.min(Theme.HUD_SCALES.length - 1, size))];
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        boolean right = corner == 1 || corner == 3;
        boolean bottom = corner >= 2;
        int off = Extras.infoOffset(mc, corner); // Minimap / Tasten-Anzeige in derselben Ecke
        float x = right ? sw - 3 - w * scale : 3;
        float y = bottom ? sh - 3 - h * scale - off : 3 + off;
        if (!right && !bottom && Theme.hudList && Theme.hudCorner == 0) y += 2; // neben der Modul-Liste
        int cc = Math.max(0, Math.min(3, corner));
        cornerUsed[cc] = true;
        cornerTop[cc] = y;
        cornerBottom[cc] = y + h * scale;

        float old = Ui.alpha;
        Ui.alpha = 1f;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(scale, scale);
        try {
            Ui.roundRect(g, 0, 0, w, h, 5, 0xB0101018);
            Ui.fill(g, 3, 0, w - 3, 1, 0xFF000000 | Theme.accent());
            int ly = 5;
            for (String[] l : lines) {
                // Werte enthalten Zahlen und Namen - nie durch die Uebersetzung schicken
                g.text(font, l[0], 8, ly, Ui.mul(Ui.MUTED), true);
                g.text(font, l[1], w - 8 - font.width(l[1]), ly, Ui.mul(0xFFFFFFFF), true);
                ly += 11;
            }
        } finally {
            pose.popMatrix();
            Ui.alpha = old;
        }
    }

    /** Auto Fish: Faenge, davon Fische, Wuerfe und Faenge pro Stunde - eigene kleine Box. */
    private static void renderFish(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gui.screen() instanceof TestScreen || !PlayerMods.fishHudVisible(p)) {
            return;
        }
        List<String[]> lines = new ArrayList<>();
        lines.add(new String[] {Lang.t("Gefangen"), Integer.toString(PlayerMods.fishCatches)});
        lines.add(new String[] {Lang.t("Davon Fische"), Integer.toString(PlayerMods.fishFish)});
        lines.add(new String[] {Lang.t("Würfe"), Integer.toString(PlayerMods.fishCasts)});
        if (PlayerMods.fishActiveTicks >= 1200) {
            double perHour = PlayerMods.fishCatches * 72000.0 / PlayerMods.fishActiveTicks;
            lines.add(new String[] {Lang.t("Pro Stunde"), String.format(Locale.ROOT, "%.0f", perHour)});
        }
        box(g, mc, "Auto Fish", lines, PlayerMods.autoFishHudCorner);
    }

    /** Rohstoff-Farm: gefarmt, Laufzeit, insgesamt, im Inventar, im Lager - eigene kleine Box. */
    private static void renderFarm(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gui.screen() instanceof TestScreen || !KiesFarm.hudVisible()) return;
        box(g, mc, KiesFarm.hudTitle(), KiesFarm.hudLines(p), KiesFarm.hudCorner);
    }

    /**
     * Kleine Box mit Titel und Zeilen {Beschriftung, Wert} in einer Ecke. Steht dort schon eine Box (Info-Anzeige,
     * Auto Fish), kommt sie darunter bzw. darueber.
     */
    private static void box(GuiGraphicsExtractor g, Minecraft mc, String title, List<String[]> lines, int corner) {
        var font = mc.font;
        int labelW = 0;
        int valueW = 0;
        for (String[] l : lines) {
            labelW = Math.max(labelW, font.width(l[0]));
            valueW = Math.max(valueW, font.width(l[1]));
        }
        int w = Math.max(8 + font.width(title) + 8, 8 + labelW + 8 + valueW + 8);
        int h = 5 + 12 + lines.size() * 11 + 3;
        float scale = Theme.HUD_SCALES[Math.max(0, Math.min(Theme.HUD_SCALES.length - 1, size))];
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        int c = Math.max(0, Math.min(3, corner));
        boolean right = c == 1 || c == 3;
        boolean bottom = c >= 2;
        int off = Extras.infoOffset(mc, c);
        float x = right ? sw - 3 - w * scale : 3;
        float y = bottom ? sh - 3 - h * scale - off : 3 + off;
        if (!right && !bottom && Theme.hudList && Theme.hudCorner == 0) y += 2;
        if (cornerUsed[c]) y = bottom ? cornerTop[c] - 3 - h * scale : cornerBottom[c] + 3; // dort steht schon eine Box
        if (cornerUsed[c]) {
            cornerTop[c] = Math.min(cornerTop[c], y);
            cornerBottom[c] = Math.max(cornerBottom[c], y + h * scale);
        } else {
            cornerUsed[c] = true;
            cornerTop[c] = y;
            cornerBottom[c] = y + h * scale;
        }

        float old = Ui.alpha;
        Ui.alpha = 1f;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(scale, scale);
        try {
            Ui.roundRect(g, 0, 0, w, h, 5, 0xB0101018);
            Ui.fill(g, 3, 0, w - 3, 1, 0xFF000000 | Theme.accent());
            g.text(font, title, 8, 5, Ui.mul(0xFF000000 | Theme.accent()), true);
            int ly = 5 + 12;
            for (String[] l : lines) {
                // Werte enthalten Zahlen und Namen - nie durch die Uebersetzung schicken
                g.text(font, l[0], 8, ly, Ui.mul(Ui.MUTED), true);
                g.text(font, l[1], w - 8 - font.width(l[1]), ly, Ui.mul(0xFFFFFFFF), true);
                ly += 11;
            }
        } finally {
            pose.popMatrix();
            Ui.alpha = old;
        }
    }

    private static String facing(float yaw) {
        float y = ((yaw % 360) + 360) % 360;
        String name;
        if (y < 45 || y >= 315) {
            name = Lang.t("Süden") + " +Z";
        } else if (y < 135) {
            name = Lang.t("Westen") + " -X";
        } else if (y < 225) {
            name = Lang.t("Norden") + " -Z";
        } else {
            name = Lang.t("Osten") + " +X";
        }
        return name;
    }

    /** Ruestung: Haltbarkeit in Prozent je Teil (Kopf bis Fuesse). */
    private static String armorText(LocalPlayer p) {
        StringBuilder sb = new StringBuilder();
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (EquipmentSlot s : slots) {
            ItemStack st = p.getItemBySlot(s);
            if (st.isEmpty() || st.getMaxDamage() <= 0) continue;
            int pct = (st.getMaxDamage() - st.getDamageValue()) * 100 / st.getMaxDamage();
            String c = pct > 50 ? "§a" : pct > 20 ? "§e" : "§c";
            if (sb.length() > 0) sb.append("§f ");
            sb.append(c).append(pct).append('%');
        }
        return sb.toString();
    }

    /**
     * Uhrzeit im Spiel (06:00 = Sonnenaufgang). Seit 26.2 laeuft die Zeit ueber "Uhren" je Dimension;
     * Nether und End haben keine Tages-Uhr - dann faellt die Zeile weg.
     */
    private static String clock(Level level) {
        try {
            if (level.dimensionType().defaultClock().isEmpty()) return null;
            long t = level.getDefaultClockTime();
            long d = Math.floorMod(t + 6000, 24000);
            return String.format(Locale.ROOT, "%02d:%02d", d / 1000, d % 1000 * 60 / 1000);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---------- Menue ----------

    static Screen screen(Screen parent) {
        return new Form(Component.literal("Info-Anzeige"), parent) {
            @Override
            protected void build() {
                description("Kleines Feld im Bild mit den wichtigsten Werten. Jede Zeile lässt sich einzeln abschalten.");
                section("Platz");
                choice("Ecke", CORNERS, () -> corner, v -> corner = v, 1);
                choice("Größe", Theme.HUD_SIZE_NAMES, () -> size, v -> size = v, 1);
                section("Zeilen");
                toggle("Koordinaten", () -> coords, v -> coords = v, true);
                toggle("Nether-/Oberwelt-Koordinaten", () -> otherDim, v -> otherDim = v, true);
                toggle("Richtung", () -> direction, v -> direction = v, true);
                toggle("FPS", () -> fps, v -> fps = v, true);
                toggle("Ping", () -> ping, v -> ping = v, true);
                toggle("TPS des Servers", () -> tps, v -> tps = v, true);
                toggle("Tempo", () -> speed, v -> speed = v, true);
                toggle("Uhrzeit im Spiel", () -> time, v -> time = v, false);
                toggle("Rüstung (Haltbarkeit)", () -> armor, v -> armor = v, true);
                toggle("Totems", () -> totems, v -> totems = v, true);
                note("TPS zeigt, wie schnell der Server läuft (20 = normal, weniger = Server laggt). "
                        + "Nether-Koordinaten: im Nether siehst du, wo du in der Oberwelt rauskommst, und umgekehrt.");
                footer(() -> enabled, v -> enabled = v);
            }
        };
    }
}

/** Modul "FPS": zeigt beschoenigte FPS (immer prozentual mehr), aber bei starkem Einbruch die echten und beim Haenger 0. */
final class FpsSpoof {
    private FpsSpoof() {
    }

    public static boolean enabled = false;
    public static int boost = 40;   // so viel Prozent mehr als die echten FPS
    public static int drop = 40;    // echte zeigen, wenn die FPS um mehr als so viel Prozent unter den Schnitt fallen

    private static double avg = -1;
    private static long lastNanos;

    /** Angezeigter FPS-Wert, berechnet aus dem echten. */
    static int shown(int real) {
        long now = System.nanoTime();
        long gap = lastNanos == 0 ? 0 : now - lastNanos;
        lastNanos = now;
        if (gap > 500_000_000L) { // ueber 0,5 s kein Bild: Spiel haengt
            avg = real;
            return 0;
        }
        if (avg < 0) avg = real;
        double limit = avg * (1.0 - Math.max(5, Math.min(100, drop)) / 100.0);
        boolean bigDrop = real < limit; // starker, ploetzlicher Einbruch
        avg += (real - avg) * 0.1;      // gleitender Schnitt der echten FPS
        if (bigDrop) return real;
        return (int) Math.round(real * (1.0 + Math.max(0, boost) / 100.0));
    }

    static void reset() {
        avg = -1;
        lastNanos = 0;
    }

    static Screen screen(Screen parent) {
        return new ModuleScreen(parent, "FPS", f -> {
            f.description("Zeigt beschönigte FPS an – immer prozentual mehr, als du wirklich hast. Bei einem starken, "
                    + "plötzlichen Einbruch zeigt es kurz die echten FPS, und wenn das Spiel hängt, 0. Der Wert passt "
                    + "sich immer deinen echten FPS an.");
            f.slider("Mehr FPS (%)", 0, 300, () -> boost, v -> boost = v, 40);
            f.slider("Echte zeigen bei Einbruch über (%)", 10, 90, () -> drop, v -> drop = v, 40);
            f.note("Die FPS-Zahl in der Info-Anzeige wird dann beschönigt. Dafür muss in „Info-Anzeige“ die Zeile "
                    + "„FPS“ an sein (ist standardmäßig an).");
            f.footer(() -> enabled, v -> enabled = v);
        });
    }
}
