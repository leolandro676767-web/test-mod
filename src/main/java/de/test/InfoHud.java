package de.test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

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
    public static int corner = 1;                  // Ecke, solange nicht frei verschoben (0 oben links ... 3 unten rechts)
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
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "bots_hud"),
                Safe.hud("Bot-Liste", InfoHud::renderBots));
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
        if (!right && !bottom && Theme.hudList && Theme.hudCorner == 0 && !HudPos.moved(HudPos.LIST)) y += 2;
        float[] at = HudPos.at(HudPos.INFO, x, y, w * scale, h * scale); // frei verschoben oder wie bisher
        x = at[0];
        y = at[1];
        if (!HudPos.moved(HudPos.INFO)) { // nur in der Ecke: weitere Boxen dort weichen aus
            int cc = Math.max(0, Math.min(3, corner));
            cornerUsed[cc] = true;
            cornerTop[cc] = y;
            cornerBottom[cc] = y + h * scale;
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
        box(g, mc, "Auto Fish", lines, PlayerMods.autoFishHudCorner, HudPos.FISH);
    }

    /** Rohstoff-Farm: gefarmt, Laufzeit, insgesamt, im Inventar, im Lager - eigene kleine Box. */
    private static void renderFarm(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gui.screen() instanceof TestScreen || !KiesFarm.hudVisible()) return;
        box(g, mc, KiesFarm.hudTitle(), KiesFarm.hudLines(p), KiesFarm.hudCorner, HudPos.FARM);
    }

    /** Bot-Liste (Hauptaccount): je Bot, was er gerade macht und wie viel er farmt - eigene kleine Box. */
    private static void renderBots(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gui.screen() instanceof TestScreen || !Bots.hudVisible()) return;
        List<Integer> colors = new ArrayList<>();
        List<String[]> lines = Bots.hudLines(colors);
        if (lines.isEmpty()) return;
        int[] c = new int[colors.size()];
        for (int i = 0; i < c.length; i++) c[i] = colors.get(i);
        box(g, mc, "Bots", lines, c, Bots.hudCorner, HudPos.BOTS);
    }

    /**
     * Kleine Box mit Titel und Zeilen {Beschriftung, Wert}: frei verschoben oder in einer Ecke. Steht dort schon eine
     * Box (Info-Anzeige, Auto Fish), kommt sie darunter bzw. darueber.
     */
    private static void box(GuiGraphicsExtractor g, Minecraft mc, String title, List<String[]> lines, int corner,
            HudPos.Spot spot) {
        box(g, mc, title, lines, null, corner, spot);
    }

    /** Wie oben, die Werte in eigenen Farben (null = weiss). */
    private static void box(GuiGraphicsExtractor g, Minecraft mc, String title, List<String[]> lines, int[] colors,
            int corner, HudPos.Spot spot) {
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
        if (!right && !bottom && Theme.hudList && Theme.hudCorner == 0 && !HudPos.moved(HudPos.LIST)) y += 2;
        boolean free = HudPos.moved(spot);
        if (!free && cornerUsed[c]) y = bottom ? cornerTop[c] - 3 - h * scale : cornerBottom[c] + 3; // dort steht schon eine
        float[] at = HudPos.at(spot, x, y, w * scale, h * scale);
        x = at[0];
        y = at[1];
        if (free) {
            // eigener Platz: keine Ecke belegen
        } else if (cornerUsed[c]) {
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
            for (int i = 0; i < lines.size(); i++) {
                String[] l = lines.get(i);
                int vc = colors != null && i < colors.length ? 0xFF000000 | colors[i] : 0xFFFFFFFF;
                // Werte enthalten Zahlen und Namen - nie durch die Uebersetzung schicken
                g.text(font, l[0], 8, ly, Ui.mul(Ui.MUTED), true);
                g.text(font, l[1], w - 8 - font.width(l[1]), ly, Ui.mul(vc), true);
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
                wideButton("Auf dem Bildschirm verschieben", false, () -> HudPos.edit(this), true);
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
            f.slider("Mehr FPS (%)", 0, 2000, () -> boost, v -> boost = v, 40);
            f.slider("Echte zeigen bei Einbruch über (%)", 10, 100, () -> drop, v -> drop = v, 40);
            f.note("Die FPS-Zahl in der Info-Anzeige wird dann beschönigt. Dafür muss in „Info-Anzeige“ die Zeile "
                    + "„FPS“ an sein (ist standardmäßig an).");
            f.footer(() -> enabled, v -> enabled = v);
        });
    }
}

/**
 * Frei verschiebbare Anzeigen (Info-Anzeige, Minimap, Radar und so weiter). Jede hat einen Platz als Anteil des freien
 * Platzes in Promille (0 = ganz links bzw. oben, 1000 = ganz rechts bzw. unten): so bleibt sie bei jeder Fenstergroesse
 * im Bild. Wurde eine Anzeige nie verschoben, steht sie wie bisher. Verschoben wird im Editor mit der Maus.
 */
final class HudPos {
    private HudPos() {
    }

    /** Gespeichert (Praefix "hp."), z.B. "info=1000,0;map=500,980". */
    public static String places = "";

    static final int MARGIN = 2;          // Abstand zum Bildrand
    static final int SNAP = 5;            // so nah an Rand oder Mitte rastet die Anzeige ein
    static final long LIVE_MS = 400L;     // so lange gilt eine Anzeige nach dem letzten Zeichnen als sichtbar
    private static final Map<String, int[]> SAVED = new LinkedHashMap<>();
    private static String parsedFrom;

    /** Eine Anzeige: Name im Editor, ob ihr Modul an ist, Ersatzgroesse und Ersatzplatz (solange nie gezeichnet). */
    static final class Spot {
        final String id;
        final String name;
        final BooleanSupplier on;
        final int defW;
        final int defH;
        final IntSupplier corner;         // bisherige Ecke (0 bis 3), null = fester Platz (defPx, defPy)
        final int defPx;
        final int defPy;
        float x;                          // zuletzt gezeichnet: links oben und Groesse
        float y;
        float w;
        float h;
        long drawnAt;

        Spot(String id, String name, BooleanSupplier on, int defW, int defH, IntSupplier corner, int defPx, int defPy) {
            this.id = id;
            this.name = name;
            this.on = on;
            this.defW = defW;
            this.defH = defH;
            this.corner = corner;
            this.defPx = defPx;
            this.defPy = defPy;
        }
    }

    static final Spot INFO = new Spot("info", "Info-Anzeige", () -> InfoHud.enabled, 110, 90, () -> InfoHud.corner, 0, 0);
    static final Spot LIST = new Spot("list", "Aktive Module", () -> Theme.hudList, 90, 60, () -> Theme.hudCorner, 0, 0);
    static final Spot MAP = new Spot("map", "Minimap", () -> Extras.minimap, 70, 80, () -> Extras.mapCorner, 0, 0);
    static final Spot KEYS = new Spot("keys", "Tasten-Anzeige", () -> Extras.keys, 66, 80, () -> Extras.keysCorner, 0, 0);
    static final Spot RADAR = new Spot("radar", "Spieler-Radar", () -> HudMods.radar, 110, 40, () -> HudMods.radarCorner,
            0, 0);
    static final Spot BASE = new Spot("base", "Base Finder", () -> BaseFinder.enabled && BaseFinder.panel, 130, 60,
            () -> BaseFinder.corner, 0, 0);
    static final Spot SHOP = new Spot("shop", "Shop Scanner", () -> ShopScanner.enabled && ShopScanner.panel, 130, 60,
            () -> ShopScanner.corner, 0, 0);
    static final Spot FARM = new Spot("farm", "Rohstoff-Farm", () -> KiesFarm.enabled && KiesFarm.hud, 120, 75,
            () -> KiesFarm.hudCorner, 0, 0);
    static final Spot FISH = new Spot("fish", "Auto Fish", () -> PlayerMods.autoFish && PlayerMods.autoFishHud, 110, 65,
            () -> PlayerMods.autoFishHudCorner, 0, 0);
    static final Spot AURA = new Spot("aura", "Kill Aura: Ziel", () -> KillAura.enabled && KillAura.targetInfo, 90, 26,
            null, 500, 620);
    static final Spot DEBRIS = new Spot("debris", "Debris Miner", () -> DebrisMiner.isRunning() && DebrisMiner.showStatus,
            180, 26, null, 500, 780);
    static final Spot TUNNEL = new Spot("tunnel", "Tunnel Miner", () -> TunnelMiner.isRunning() && TunnelMiner.showStatus,
            180, 26, null, 500, 780);
    static final Spot REMOTE = new Spot("remote", "Bot-Fernsteuerung", () -> Bots.remote && MiscMods.swarm, 220, 14,
            null, 500, 120);
    static final Spot BOTS = new Spot("bots", "Bot-Liste", () -> Bots.hud && MiscMods.swarm && SwarmNet.hosting(), 130,
            60, () -> Bots.hudCorner, 0, 0);

    static final List<Spot> ALL = List.of(INFO, LIST, MAP, KEYS, RADAR, BASE, SHOP, FARM, FISH, AURA, DEBRIS, TUNNEL,
            REMOTE, BOTS);

    // ---------- gespeicherte Plaetze ----------

    /** "info=1000,0;map=500,980" lesen: kaputte Teile fallen weg, Werte bleiben zwischen 0 und 1000. */
    static Map<String, int[]> parse(String s) {
        Map<String, int[]> out = new LinkedHashMap<>();
        if (s == null) return out;
        for (String part : s.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String id = part.substring(0, eq).strip();
            String[] v = part.substring(eq + 1).split(",");
            if (!id.matches("[a-z]{1,16}") || v.length != 2) continue;
            try {
                out.put(id, new int[] {clamp(Integer.parseInt(v[0].strip())), clamp(Integer.parseInt(v[1].strip()))});
            } catch (NumberFormatException ignored) {
                // kaputter Eintrag: weglassen
            }
        }
        return out;
    }

    static String format(Map<String, int[]> m) {
        StringBuilder b = new StringBuilder();
        for (var e : m.entrySet()) {
            if (b.length() > 0) b.append(';');
            b.append(e.getKey()).append('=').append(e.getValue()[0]).append(',').append(e.getValue()[1]);
        }
        return b.toString();
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(1000, v));
    }

    private static void sync() {
        String now = places == null ? "" : places;
        if (now.equals(parsedFrom)) return;
        SAVED.clear();
        SAVED.putAll(parse(now));
        parsedFrom = now;
    }

    /** Eigener Platz {x, y} in Promille, null = nie verschoben. */
    static int[] get(Spot s) {
        sync();
        return SAVED.get(s.id);
    }

    static boolean moved(Spot s) {
        return get(s) != null;
    }

    static void set(Spot s, int px, int py) {
        sync();
        SAVED.put(s.id, new int[] {clamp(px), clamp(py)});
        places = format(SAVED);
        parsedFrom = places;
    }

    /** Zurueck an den alten Platz (wie vor dem Verschieben). */
    static void reset(Spot s) {
        sync();
        SAVED.remove(s.id);
        places = format(SAVED);
        parsedFrom = places;
    }

    static void resetAll() {
        SAVED.clear();
        places = "";
        parsedFrom = places;
    }

    // ---------- Umrechnen ----------

    /** Promille des freien Platzes -> Bildpunkt (links bzw. oben). */
    static float toPx(int permille, float size, int screen) {
        float free = screen - size - 2 * MARGIN;
        if (free <= 0) return MARGIN;
        return MARGIN + free * clamp(permille) / 1000f;
    }

    /** Bildpunkt (links bzw. oben) -> Promille des freien Platzes. */
    static int toPermille(float px, float size, int screen) {
        float free = screen - size - 2 * MARGIN;
        if (free <= 0) return 0;
        return Math.round(Math.max(0f, Math.min(1f, (px - MARGIN) / free)) * 1000f);
    }

    /** Beim Ziehen: im Bild halten, an Raendern und der Bildmitte einrasten. {x, y, Mitte waagrecht, Mitte senkrecht} */
    static float[] snap(float x, float y, float w, float h, int sw, int sh) {
        float maxX = Math.max(MARGIN, sw - w - MARGIN);
        float maxY = Math.max(MARGIN, sh - h - MARGIN);
        x = Math.max(MARGIN, Math.min(maxX, x));
        y = Math.max(MARGIN, Math.min(maxY, y));
        float cx = (sw - w) / 2f;
        float cy = (sh - h) / 2f;
        boolean midX = Math.abs(x - cx) <= SNAP;
        boolean midY = Math.abs(y - cy) <= SNAP;
        if (midX) {
            x = cx;
        } else if (x - MARGIN <= SNAP) {
            x = MARGIN;
        } else if (maxX - x <= SNAP) {
            x = maxX;
        }
        if (midY) {
            y = cy;
        } else if (y - MARGIN <= SNAP) {
            y = MARGIN;
        } else if (maxY - y <= SNAP) {
            y = maxY;
        }
        return new float[] {x, y, midX ? 1f : 0f, midY ? 1f : 0f};
    }

    // ---------- fuer die Anzeigen ----------

    /**
     * Wohin die Anzeige kommt (links oben): an ihren eigenen Platz, sonst dorthin, wo sie bisher stand (autoX, autoY).
     * Merkt sich Platz und Groesse fuer den Editor.
     */
    static float[] at(Spot s, float autoX, float autoY, float w, float h) {
        Minecraft mc = Minecraft.getInstance();
        int[] p = get(s);
        float x = autoX;
        float y = autoY;
        if (p != null) {
            x = toPx(p[0], w, mc.getWindow().getGuiScaledWidth());
            y = toPx(p[1], h, mc.getWindow().getGuiScaledHeight());
        }
        s.x = x;
        s.y = y;
        s.w = w;
        s.h = h;
        s.drawnAt = System.currentTimeMillis();
        return new float[] {x, y};
    }

    /** Steht ein Fenster ueber dem Spiel, hinter dem die Anzeige verschwindet? Im Editor nicht. */
    static boolean covered(Minecraft mc) {
        return mc.gui.screen() != null && !(mc.gui.screen() instanceof HudEditScreen);
    }

    /** Den Editor oeffnen. */
    static void edit(Screen parent) {
        Minecraft.getInstance().gui.setScreen(new HudEditScreen(parent));
    }

    /** Wo der Editor die Anzeige zeigt {x, y, w, h}; null = ausgeschaltet und gerade nicht im Bild. */
    static float[] rect(Spot s, int sw, int sh, long now) {
        if (now - s.drawnAt < LIVE_MS) return new float[] {s.x, s.y, s.w, s.h};
        if (!s.on.getAsBoolean()) return null;
        boolean seen = s.w > 0 && s.h > 0; // schon einmal gezeichnet: Groesse von damals
        float w = seen ? s.w : s.defW;
        float h = seen ? s.h : s.defH;
        int[] p = get(s);
        if (p != null) return new float[] {toPx(p[0], w, sw), toPx(p[1], h, sh), w, h};
        if (seen) return new float[] {s.x, s.y, w, h}; // zuletzt hier gezeichnet
        int px = s.defPx;
        int py = s.defPy;
        if (s.corner != null) {
            int c = s.corner.getAsInt();
            px = c == 1 || c == 3 ? 1000 : 0;
            py = c >= 2 ? 1000 : 0;
        }
        return new float[] {toPx(px, w, sw), toPx(py, h, sh), w, h};
    }
}

/** Anzeigen frei verschieben: mit der Maus ziehen, Rechtsklick = zurueck an den alten Platz, Esc = fertig. */
class HudEditScreen extends Screen {
    private final Screen parent;
    private HudPos.Spot drag;
    private float dragW;
    private float dragH;
    private double offX;
    private double offY;
    private boolean midX;
    private boolean midY;
    private net.minecraft.client.gui.components.Button resetAll;
    private net.minecraft.client.gui.components.Button done;

    HudEditScreen(Screen parent) {
        super(Component.literal(Lang.t("Anzeigen verschieben")));
        this.parent = parent;
    }

    @Override
    protected void init() {
        String r = Lang.t("Alle zurücksetzen");
        String d = Lang.t("Fertig");
        int w1 = Math.max(96, this.font.width(r) + 16);
        int w2 = Math.max(72, this.font.width(d) + 16);
        int x = this.width / 2 - (w1 + 6 + w2) / 2;
        int y = this.height / 2 + 34; // unter dem Fadenkreuz: dort steht selten eine Anzeige
        resetAll = addWidget(net.minecraft.client.gui.components.Button.builder(Component.literal(r), b -> {
            HudPos.resetAll();
            TestConfig.save();
        }).bounds(x, y, w1, 20).build());
        done = addWidget(net.minecraft.client.gui.components.Button.builder(Component.literal(d), b -> onClose())
                .bounds(x + w1 + 6, y, w2, 20).build());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Kein Abdunkeln: die Anzeigen sollen zu sehen sein (ohne Welt der normale Hintergrund). */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (this.minecraft.level == null) super.extractBackground(g, mouseX, mouseY, delta);
    }

    /** Anzeige unter der Maus (null = keine). Liegen mehrere uebereinander, die kleinste: die grosse greift man daneben. */
    private HudPos.Spot spotAt(double mx, double my, long now) {
        HudPos.Spot best = null;
        float bestArea = Float.MAX_VALUE;
        for (HudPos.Spot s : HudPos.ALL) {
            float[] r = HudPos.rect(s, this.width, this.height, now);
            if (r == null) continue;
            float pad = r[2] < 12 || r[3] < 12 ? 3 : 0; // kleine Anzeigen leichter treffen
            boolean in = mx >= r[0] - pad && mx < r[0] + r[2] + pad && my >= r[1] - pad && my < r[1] + r[3] + pad;
            if (in && r[2] * r[3] < bestArea) {
                best = s;
                bestArea = r[2] * r[3];
            }
        }
        return best;
    }

    private static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        Ui.fill(g, x, y, x + w, y + 1, color);
        Ui.fill(g, x, y + h - 1, x + w, y + h, color);
        Ui.fill(g, x, y + 1, x + 1, y + h - 1, color);
        Ui.fill(g, x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        float oldAlpha = Ui.alpha;
        Ui.alpha = 1f;
        try {
            long now = System.currentTimeMillis();
            int accent = 0xFF000000 | Theme.accent();
            if (drag != null && midX) Ui.fill(g, this.width / 2, 0, this.width / 2 + 1, this.height, 0x90FFFFFF);
            if (drag != null && midY) Ui.fill(g, 0, this.height / 2, this.width, this.height / 2 + 1, 0x90FFFFFF);
            HudPos.Spot hot = drag != null ? drag : spotAt(mouseX, mouseY, now);
            for (HudPos.Spot s : HudPos.ALL) {
                float[] r = HudPos.rect(s, this.width, this.height, now);
                if (r == null) continue;
                int x = Math.round(r[0]);
                int y = Math.round(r[1]);
                int w = Math.max(4, Math.round(r[2]));
                int h = Math.max(4, Math.round(r[3]));
                boolean live = now - s.drawnAt < HudPos.LIVE_MS;
                if (!live) Ui.fill(g, x, y, x + w, y + h, 0x70000000); // gerade leer: Platzhalter
                if (s == hot) Ui.fill(g, x, y, x + w, y + h, 0x30FFFFFF);
                frame(g, x - 1, y - 1, w + 2, h + 2, s == hot ? accent : 0xB0FFFFFF);
                String name = Lang.t(s.name);
                int nw = this.font.width(name);
                if (!live && w >= nw + 6 && h >= 12) { // Platzhalter: Name in die Mitte
                    Ui.text(g, this.font, name, x + (w - nw) / 2, y + (h - 8) / 2, 0xFFE0E0E8, true);
                } else if (!live || s == hot) { // sonst nur, wenn die Maus darauf zeigt (die Anzeige sieht man ja)
                    int tx = Math.max(2, Math.min(this.width - nw - 2, x));
                    int ty = y >= 12 ? y - 11 : y + h + 3;
                    Ui.text(g, this.font, name, tx, ty, 0xFFFFFFFF, true);
                }
            }
            String hint = Lang.t("Anzeigen mit der Maus ziehen. Rechtsklick: zurück an den alten Platz.");
            int hw = this.font.width(hint) + 16;
            int hy = done.getY() - 20;
            Ui.roundRect(g, this.width / 2 - hw / 2, hy, hw, 15, 5, 0xC8000000);
            Ui.text(g, this.font, hint, this.width / 2 - this.font.width(hint) / 2, hy + 4, 0xFFFFFFFF, true);
            Ui.button(g, this.font, resetAll, mouseX, mouseY, Ui.STYLE_NORMAL);
            Ui.button(g, this.font, done, mouseX, mouseY, Ui.STYLE_PRIMARY);
        } finally {
            Ui.alpha = oldAlpha;
        }
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true; // Knoepfe
        long now = System.currentTimeMillis();
        HudPos.Spot s = spotAt(event.x(), event.y(), now);
        if (s == null) return false;
        if (event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT) {
            HudPos.reset(s);
            TestConfig.save();
            return true;
        }
        if (event.button() != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return false;
        float[] r = HudPos.rect(s, this.width, this.height, now);
        if (r == null) return false;
        drag = s;
        dragW = r[2];
        dragH = r[3];
        offX = event.x() - r[0];
        offY = event.y() - r[1];
        return true;
    }

    @Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        if (drag == null) return super.mouseDragged(event, dx, dy);
        float[] p = HudPos.snap((float) (event.x() - offX), (float) (event.y() - offY), dragW, dragH, this.width,
                this.height);
        midX = p[2] > 0;
        midY = p[3] > 0;
        HudPos.set(drag, HudPos.toPermille(p[0], dragW, this.width), HudPos.toPermille(p[1], dragH, this.height));
        return true;
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        if (drag == null) return super.mouseReleased(event);
        drag = null;
        midX = false;
        midY = false;
        TestConfig.save();
        return true;
    }

    @Override
    public void onClose() {
        TestConfig.save();
        this.minecraft.gui.setScreen(parent);
    }
}
