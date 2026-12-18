package de.test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Base Finder: Spuren, dass hier lange jemand war. Pflanzen und Kristalle wachsen nur, solange ein Spieler in der
 * Naehe ist (der Chunk geladen ist) - voll ausgewachsenes Zuckerrohr, fertige Amethyst-Cluster in Geoden und
 * Seetang bis zur Wasseroberflaeche sind deshalb ein Hinweis auf eine Base in der Naehe.
 */
public final class BaseFinder {
    private BaseFinder() {
    }

    // =====================================================================================
    // Einstellungen (werden mit dem Praefix "bf." gespeichert)
    // =====================================================================================

    public static boolean enabled = false;
    public static int range = 6;               // Chunks
    public static boolean cane = true;
    public static boolean amethyst = true;
    public static boolean kelp = true;
    public static boolean boxes = true;
    public static boolean panel = true;
    public static int corner = 3; // Ecke, solange nicht frei verschoben (HudPos)
    public static boolean notify = true;
    public static int threshold = 12;          // so viele Spuren = "hier waren wohl Spieler"

    // --- Basen-Vergleich (eigenes Modul, der Code steht unten in BaseCompare) ---
    public static boolean cmp = false;                   // Bauwerke erfassen (an/aus)
    public static int cmpRange = 6;                      // Chunks um den Spieler
    public static int cmpMinBlocks = 60;                 // so viele Bau-Bloecke hat ein Bauwerk mindestens
    public static boolean cmpPlayerOnly = true;          // nur Bauwerke mit Bloecken, die nie von selbst entstehen
    /** Ab so viel Prozent Aehnlichkeit gilt ein Bauwerk als wahrscheinliche Kopie (Standard 85, sinnvoll 80-90). */
    public static int cmpThreshold = 85;
    public static boolean cmpRotate = true;              // auch gedrehte (90/180/270 Grad) und gespiegelte Kopien
    public static boolean cmpNotify = true;              // neue Kopien gleich im Chat melden
    public static boolean cmpBoxes = true;               // Rahmen um die erfassten Bauwerke
    public static boolean cmpCsv = true;                 // zusaetzlich zu JSON auch CSV schreiben
    public static boolean cmpAutoSave = true;            // neue Basen und Treffer gleich in den Zielordner schreiben
    /** Zielordner fuer den Export: relativ zum Minecraft-Ordner (z.B. "export_duplikate") oder ein ganzer Pfad. */
    public static String cmpFolder = BaseCompare.DEF_FOLDER;

    private static final int C_CANE = 0xFF5CFF7A;
    private static final int C_AMETHYST = 0xFFC77DFF;
    private static final int C_KELP = 0xFF3DD6C6;
    private static final int MAX_DRAW = 600;   // je Art hoechstens so viele Kaesten

    private static final ChunkScan SCAN = new ChunkScan(4000);
    private static final List<BlockPos> raw = new ArrayList<>();
    private static final List<AABB> caneFound = new ArrayList<>();
    private static final List<AABB> amethystFound = new ArrayList<>();
    private static final List<AABB> kelpFound = new ArrayList<>();
    private static int sortTick;
    private static int buds;                   // noch nicht fertige Amethyst-Knospen im Umkreis
    private static BlockPos notifiedAt;

    static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "base_finder"),
                Safe.hud("Base Finder", BaseFinder::render));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "base_compare"),
                Safe.hud("Basen-Vergleich", BaseCompare::render));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> Safe.run("Basen-Vergleich", BaseCompare::stopping));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "netz_1912"),
                Safe.hud("1912-Netz", Squad::render));
    }

    static void reset() {
        SCAN.clear(raw);
        caneFound.clear();
        amethystFound.clear();
        kelpFound.clear();
        notifiedAt = null;
    }

    private static boolean bud(Block b) {
        return b == Blocks.SMALL_AMETHYST_BUD || b == Blocks.MEDIUM_AMETHYST_BUD || b == Blocks.LARGE_AMETHYST_BUD;
    }

    private static String id(Block b) {
        return BuiltInRegistries.BLOCK.getKey(b).getPath();
    }

    /** Was die Suche ueberhaupt anschaut (Nachbarn prueft sie nicht - das passiert danach). */
    private static boolean candidate(BlockState s) {
        Block b = s.getBlock();
        return cane && b == Blocks.SUGAR_CANE || kelp && b == Blocks.KELP
                || amethyst && (b == Blocks.AMETHYST_CLUSTER || bud(b));
    }

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        ClientLevel level = mc.level;
        if (!enabled || p == null || level == null) {
            if (!raw.isEmpty() || !caneFound.isEmpty()) reset();
            return;
        }
        int r = Math.max(1, range) * 16;
        int key = (cane ? 1 : 0) | (amethyst ? 2 : 0) | (kelp ? 4 : 0);
        SCAN.tick(level, p.blockPosition(), r, 400, 400, false, BaseFinder::candidate, key, raw);
        if (++sortTick % 10 != 0) return;
        // Treffer pruefen und einteilen (alle halbe Sekunde reicht)
        caneFound.clear();
        amethystFound.clear();
        kelpFound.clear();
        buds = 0;
        for (BlockPos pos : raw) {
            BlockState s = level.getBlockState(pos);
            Block b = s.getBlock();
            if (bud(b)) {
                buds++;
            } else if (b == Blocks.AMETHYST_CLUSTER) {
                amethystFound.add(new AABB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1.0, pos.getY() + 1.0,
                        pos.getZ() + 1.0));
            } else if (b == Blocks.SUGAR_CANE) {
                // nur die Spitze einer Stange, die 3 Bloecke hoch ist (hoeher waechst Zuckerrohr nicht)
                if (level.getBlockState(pos.above()).is(Blocks.SUGAR_CANE)) continue;
                if (!level.getBlockState(pos.below()).is(Blocks.SUGAR_CANE)
                        || !level.getBlockState(pos.below(2)).is(Blocks.SUGAR_CANE)) {
                    continue;
                }
                caneFound.add(new AABB(pos.getX() + 0.2, pos.getY() - 2.0, pos.getZ() + 0.2, pos.getX() + 0.8,
                        pos.getY() + 1.0, pos.getZ() + 0.8));
            } else if (b == Blocks.KELP) {
                // Seetang, der bis an die Oberflaeche gewachsen ist (und nicht nur in flachem Wasser steht)
                if (!level.getBlockState(pos.above()).getFluidState().isEmpty()) continue;
                int len = 1;
                while (len < 30 && id(level.getBlockState(pos.below(len)).getBlock()).equals("kelp_plant")) len++;
                if (len < 6) continue;
                kelpFound.add(new AABB(pos.getX() + 0.15, pos.getY() - len + 1.0, pos.getZ() + 0.15,
                        pos.getX() + 0.85, pos.getY() + 1.0, pos.getZ() + 0.85));
            }
        }
        int score = score();
        if (notify && score >= Math.max(1, threshold)) {
            BlockPos here = p.blockPosition();
            if (notifiedAt == null || notifiedAt.distSqr(here) > (double) r * r) {
                notifiedAt = here;
                p.sendSystemMessage(Lang.literal("§d1912: " + Lang.t("Base Finder: viele Spuren in der Nähe")
                        + " (" + summary() + ") " + Lang.t("bei ") + here.getX() + " " + here.getZ()));
            }
        }
    }

    /**
     * Wie viele Spuren. Auch frische Geoden haben schon ein paar fertige Cluster - die zaehlen erst, wenn mehr
     * Cluster als Knospen da sind (dann ist dort lange etwas gewachsen).
     */
    private static int score() {
        int a = amethystFound.size() > buds ? amethystFound.size() : 0;
        return caneFound.size() + a + kelpFound.size();
    }

    private static String summary() {
        List<String> parts = new ArrayList<>();
        if (cane) parts.add(caneFound.size() + " " + Lang.t("Zuckerrohr"));
        if (amethyst) parts.add(amethystFound.size() + " " + Lang.t("Amethyst"));
        if (kelp) parts.add(kelpFound.size() + " " + Lang.t("Seetang"));
        return String.join(", ", parts);
    }

    /** Fuer das Menue: wie weit die Suche ist. */
    static String status() {
        return enabled ? SCAN.status(raw) : Lang.t("Sucht, sobald es an ist.");
    }

    // =====================================================================================
    // Anzeige
    // =====================================================================================

    private static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (!enabled || mc.player == null || mc.gui.hud.isHidden()) return;
        float old = Ui.alpha;
        Ui.alpha = 1f;
        try {
            if (boxes && Render3D.begin(mc, delta.getGameTimeDeltaPartialTick(true))) {
                draw(g, caneFound, C_CANE);
                draw(g, amethystFound, C_AMETHYST);
                draw(g, kelpFound, C_KELP);
            }
            if (panel && !HudPos.covered(mc)) drawPanel(g, mc);
        } finally {
            Ui.alpha = old;
        }
    }

    private static void draw(GuiGraphicsExtractor g, List<AABB> list, int color) {
        // die Liste ist nach Entfernung sortiert: die naechsten zuerst (Leistungs-Modus: weniger)
        int n = Math.min(list.size(), RenderMods.perfMode ? Render3D.PERF_MAX / 2 : MAX_DRAW);
        for (int i = 0; i < n; i++) Render3D.outline(g, list.get(i), color, false);
    }

    /** Das Feld mit den Zahlen und der Einschaetzung. */
    private static void drawPanel(GuiGraphicsExtractor g, Minecraft mc) {
        var font = mc.font;
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        if (cane) {
            lines.add(Lang.t("Zuckerrohr (3 hoch): ") + caneFound.size());
            colors.add(C_CANE);
        }
        if (amethyst) {
            lines.add(Lang.t("Amethyst-Cluster: ") + amethystFound.size() + Lang.t(" (Knospen: ") + buds + ")");
            colors.add(C_AMETHYST);
        }
        if (kelp) {
            lines.add(Lang.t("Seetang bis oben: ") + kelpFound.size());
            colors.add(C_KELP);
        }
        int score = score();
        int t = Math.max(1, threshold);
        String verdict = score >= t ? Lang.t("Hier waren wohl Spieler!")
                : score >= t / 2 ? Lang.t("Ein paar Spuren") : Lang.t("Kaum Spuren");
        int vColor = score >= t ? 0xFFFF6B81 : score >= t / 2 ? 0xFFFFD84D : 0xFF9AA0B0;
        String title = "Base Finder";
        int w = font.width(title) + 12;
        for (String l : lines) w = Math.max(w, font.width(l) + 20);
        w = Math.max(w, font.width(verdict) + 12);
        int h = 16 + lines.size() * 11 + 13;
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        boolean right = corner == 1 || corner == 3;
        boolean bottom = corner >= 2;
        int off = Extras.infoOffset(mc, corner);
        if (off == 0 && corner == 1) off = Extras.baseTop(mc, 1);
        int x = right ? sw - 4 - w : 4;
        int y = bottom ? sh - 4 - h - off : 4 + off;
        float[] at = HudPos.at(HudPos.BASE, x, y, w, h); // frei verschoben?
        x = Math.round(at[0]);
        y = Math.round(at[1]);
        Ui.roundRect(g, x, y, w, h, 4, 0xB0101018);
        Ui.fill(g, x + 2, y, x + w - 2, y + 1, vColor);
        Ui.text(g, font, title, x + 6, y + 4, 0xFFFFFFFF, true);
        for (int i = 0; i < lines.size(); i++) {
            int ly = y + 16 + i * 11;
            Ui.fill(g, x + 6, ly + 2, x + 11, ly + 7, colors.get(i));
            Ui.text(g, font, lines.get(i), x + 15, ly, 0xFFDDE3F0, true);
        }
        Ui.text(g, font, verdict, x + 6, y + 16 + lines.size() * 11 + 2, vColor, true);
    }

    // =====================================================================================
    // Einstellungen
    // =====================================================================================

    static Screen screen(Screen parent) {
        return new ModuleScreen(parent, "Base Finder", f -> {
            f.description("Zeigt Spuren, dass hier lange Spieler waren: Pflanzen und Kristalle wachsen nur, solange "
                    + "jemand in der Nähe ist. Viele davon = wahrscheinlich eine Base in der Nähe.");
            f.slider("Reichweite (Chunks)", 2, 32, () -> range, v -> range = v, 6);
            f.section("Spuren");
            f.toggle("Zuckerrohr, 3 Blöcke hoch (grün)", () -> cane, v -> cane = v, true);
            f.toggle("Amethyst-Cluster in Geoden (lila)", () -> amethyst, v -> amethyst = v, true);
            f.toggle("Seetang bis zur Oberfläche (türkis)", () -> kelp, v -> kelp = v, true);
            f.section("Anzeige");
            f.toggle("Kästen um die Spuren", () -> boxes, v -> boxes = v, true);
            f.toggle("Feld mit den Zahlen", () -> panel, v -> panel = v, true);
            f.wideButton("Feld auf dem Bildschirm verschieben", false, () -> HudPos.edit(f), true);
            f.toggle("Im Chat melden", () -> notify, v -> notify = v, true);
            f.slider("Ab so vielen Spuren melden", 3, 500, () -> threshold, v -> threshold = v, 12);
            f.note("Das sind Hinweise, keine Beweise: Zuckerrohr kann auch von selbst 3 hoch stehen, und frische "
                    + "Geoden haben schon ein paar Cluster (die zählen erst, wenn es mehr Cluster als Knospen sind). Erst "
                    + "viele Spuren auf einmal sagen wirklich etwas.");
            f.note(BaseFinder::status);
            f.footer(() -> enabled, v -> enabled = v);
        });
    }
}

/**
 * Basen-Vergleich: merkt sich Bauwerke (Basen) und findet wahrscheinliche Kopien und Duplikate.
 *
 * <p><b>1. Erfassen.</b> Eine Suche ({@link ChunkScan}) findet in den geladenen Chunks alle Bau-Bloecke (Bretter,
 * Treppen, Glas, Kisten, Fackeln und so weiter, siehe {@link #isBuildId}). Bau-Bloecke, die nur ein paar Bloecke
 * auseinanderliegen, gehoeren zum selben Bauwerk ({@link #cluster}). Jedes Bauwerk ab der Mindestgroesse, das ganz in
 * der Reichweite liegt, kommt mit allen Bloecken (Sorte und Position) ins Archiv ({@code config/1912_basen/SERVER.json})
 * und bleibt dort, auch wenn man laengst weg ist. "Nur Spieler-Bauten" laesst Doerfer und andere Bauwerke der Welt weg.
 *
 * <p><b>2. Vergleichen.</b> Alle Bauwerke im Archiv werden paarweise verglichen - egal, was gerade zu sehen ist. Der
 * Aehnlichkeitswert (0 bis 1, im Menue in Prozent) ist eine gewichtete Summe aus drei Teilwerten ({@link #score}):
 * <ul>
 * <li><b>Positionen (50 %)</b>: B wird auf A gelegt - auch gedreht (90/180/270 Grad), gespiegelt und verschoben; die
 * beste Lage zaehlt ({@link #positions}). Treffer = Bloecke, die an derselben Stelle dieselbe Sorte haben.
 * Wert = Treffer / (Bloecke von A + Bloecke von B - Treffer): 1 = deckungsgleich, 0 = nichts gemeinsam.</li>
 * <li><b>Bauteile (35 %)</b>: welche Sorten in welcher Menge, egal wo ({@link #parts}). Wert = Summe der kleineren
 * Anzahl je Sorte / Summe der groesseren Anzahl je Sorte.</li>
 * <li><b>Form (15 %)</b>: Breite und Laenge (gedreht egal), Hoehe und Anzahl der Bloecke im Verhaeltnis
 * ({@link #form}).</li>
 * </ul>
 * Beispiel: Positionen 0,90, Bauteile 0,95, Form 0,98 ergibt 0,50*0,90 + 0,35*0,95 + 0,15*0,98 = 0,93 = 93 %.
 * Ab dem Schwellenwert ({@link BaseFinder#cmpThreshold}, Standard 85 %) ist das spaeter erfasste der beiden eine
 * wahrscheinliche Kopie des frueher erfassten (Original), ab {@link #EXACT} (97 %) ein Duplikat (fast 1:1 gleich).
 *
 * <p><b>3. Speichern und Export.</b> Ist "Neue Basen automatisch speichern" an ({@link BaseFinder#cmpAutoSave}), werden
 * bei jeder neuen Base und jedem neuen Treffer {@code basen_SERVER.json} (alle Bauwerke mit Status) und
 * {@code duplikate_SERVER.json} (die Treffer) im Zielordner neu geschrieben, mit CSV auch als Tabellen
 * ({@link #autoSave}). "Jetzt alle vergleichen und exportieren" schreibt dasselbe zusaetzlich mit Datum und Uhrzeit im
 * Namen. Zielordner: {@link BaseFinder#cmpFolder}, Standard {@code export_duplikate} im Minecraft-Ordner.
 *
 * <p><b>Anpassen:</b> Schwellenwert und Zielordner stehen im Menue (Basen-Vergleich: "Schwellenwert (%)" und
 * "Zielordner"). Die Standardwerte stehen oben in {@link BaseFinder} ({@code cmpThreshold = 85},
 * {@code cmpFolder = DEF_FOLDER}), die Gewichte hier ({@link #W_POS}, {@link #W_PARTS}, {@link #W_FORM}).
 */
final class BaseCompare {
    private BaseCompare() {
    }

    // =====================================================================================
    // Gewichte und Grenzen
    // =====================================================================================

    /** Anteile am Aehnlichkeitswert (zusammen 1.0): Positionen, Bauteile, Form. */
    static final double W_POS = 0.50;
    static final double W_PARTS = 0.35;
    static final double W_FORM = 0.15;
    /** Ab diesem Wert ist ein Treffer ein Duplikat (fast 1:1 gleich, z.B. per Schematic eingefuegt), sonst eine Kopie. */
    static final double EXACT = 0.97;
    /** Standard-Zielordner fuer den Export (relativ zum Minecraft-Ordner). */
    static final String DEF_FOLDER = "export_duplikate";

    static final int MAX_BLOCKS = 50_000;  // groessere Bauwerke werden nicht erfasst
    static final int MAX_SPAN = 1024;      // so gross darf ein Bauwerk in jede Richtung sein (10 Bit je Achse)
    static final int COARSE = 256;         // so viele Bloecke beim groben Suchen der besten Lage
    static final int FINE = 2000;          // so viele beim genauen Nachsuchen
    static final int CELL_SHIFT = 2;       // Zellen 4x4x4: Bloecke in derselben oder einer Nachbarzelle gehoeren zusammen
    static final int EDGE = 6;             // so viel Platz rundherum muss mit durchsucht sein

    // =====================================================================================
    // Aehnlichkeit (ohne Minecraft: laesst sich fuer sich allein pruefen)
    // =====================================================================================

    /** Position innerhalb eines Bauwerks (je 0 bis 1023), gepackt in ein int. */
    static int pack(int rx, int ry, int rz) {
        return rx << 20 | ry << 10 | rz;
    }

    static int px(int p) {
        return p >>> 20 & 1023;
    }

    static int py(int p) {
        return p >>> 10 & 1023;
    }

    static int pz(int p) {
        return p & 1023;
    }

    /** Weltposition gepackt wie in ChunkScan.pack (x und z je 26 Bit, y 12 Bit). */
    static long wpack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    static int wx(long p) {
        return (int) (p >> 38);
    }

    static int wy(long p) {
        return (int) (p << 52 >> 52);
    }

    static int wz(long p) {
        return (int) (p << 26 >> 38);
    }

    /** Ein Bauwerk fuer den Vergleich: Positionen, Sorten als Zahlen, Anzahl je Sorte, Schwerpunkt. */
    static final class Shape {
        final int id;
        final String dim;
        final int x, y, z, sx, sy, sz;
        final long first;
        final int n;
        final int[] pos;
        final int[] type;
        final int[] kinds;     // vorkommende Sorten, aufsteigend
        final int[] counts;    // Anzahl je Sorte
        final double cx, cy, cz;

        Shape(int id, String dim, int x, int y, int z, int sx, int sy, int sz, long first, int[] pos, int[] type) {
            this.id = id;
            this.dim = dim;
            this.x = x;
            this.y = y;
            this.z = z;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.first = first;
            this.n = pos.length;
            this.pos = pos;
            this.type = type;
            Map<Integer, Integer> c = new HashMap<>();
            double ax = 0;
            double ay = 0;
            double az = 0;
            for (int i = 0; i < n; i++) {
                c.merge(type[i], 1, Integer::sum);
                ax += px(pos[i]);
                ay += py(pos[i]);
                az += pz(pos[i]);
            }
            kinds = c.keySet().stream().mapToInt(Integer::intValue).sorted().toArray();
            counts = new int[kinds.length];
            for (int i = 0; i < kinds.length; i++) counts[i] = c.get(kinds[i]);
            cx = n == 0 ? 0 : ax / n;
            cy = n == 0 ? 0 : ay / n;
            cz = n == 0 ? 0 : az / n;
        }
    }

    /** Ergebnis eines Vergleichs: Gesamtwert und Teilwerte (0 bis 1); wie B gedreht (Grad) und ob gespiegelt. */
    record Score(double total, double pos, double parts, double form, int rot, boolean mirror) {
    }

    /** Ein Treffer: copy ist das spaeter erfasste Bauwerk, original das frueher erfasste. */
    record Hit(Shape copy, Shape original, Score score) {
        /** Fast 1:1 gleich (Duplikat)? */
        boolean exact() {
            return score.total() >= EXACT;
        }

        /** Fuer "schon gemeldet": dasselbe Paar, egal in welcher Reihenfolge. */
        long pairKey() {
            return (long) Math.min(copy.id, original.id) << 32 | Math.max(copy.id, original.id);
        }
    }

    static double ratio(double p, double q) {
        return p <= 0 || q <= 0 ? 0 : Math.min(p, q) / Math.max(p, q);
    }

    /** Bauteile: Summe der kleineren Anzahl je Sorte / Summe der groesseren (gewichteter Jaccard-Index). */
    static double parts(Shape a, Shape b) {
        long min = 0;
        long max = 0;
        int i = 0;
        int j = 0;
        while (i < a.kinds.length || j < b.kinds.length) {
            if (j >= b.kinds.length || i < a.kinds.length && a.kinds[i] < b.kinds[j]) {
                max += a.counts[i++];
            } else if (i >= a.kinds.length || b.kinds[j] < a.kinds[i]) {
                max += b.counts[j++];
            } else {
                min += Math.min(a.counts[i], b.counts[j]);
                max += Math.max(a.counts[i], b.counts[j]);
                i++;
                j++;
            }
        }
        return max == 0 ? 0 : min / (double) max;
    }

    /** Form: Breite und Laenge (gedreht egal), Hoehe und Anzahl der Bloecke im Verhaeltnis, gemittelt. */
    static double form(Shape a, Shape b) {
        int a1 = Math.min(a.sx, a.sz);
        int a2 = Math.max(a.sx, a.sz);
        int b1 = Math.min(b.sx, b.sz);
        int b2 = Math.max(b.sx, b.sz);
        return (ratio(a1, b1) + ratio(a2, b2) + ratio(a.sy, b.sy) + ratio(a.n, b.n)) / 4.0;
    }

    /** Verschiebung oder Position (je -4096 bis 4095) als Schluessel. */
    static long key(int x, int y, int z) {
        return (long) (x + 4096) << 26 | (long) (y + 4096) << 13 | (z + 4096);
    }

    static int kx(long k) {
        return (int) (k >>> 26) - 4096;
    }

    static int ky(long k) {
        return (int) (k >>> 13 & 8191) - 4096;
    }

    static int kz(long k) {
        return (int) (k & 8191) - 4096;
    }

    /** Kleine Hash-Tabelle long -> int ohne Boxing. get = -1: nicht da. */
    static final class PosMap {
        private final long[] keys;
        private final int[] vals;
        private final boolean[] used;
        private final int mask;

        PosMap(int expected) {
            int cap = Integer.highestOneBit(Math.max(8, expected * 2) - 1) << 1;
            keys = new long[cap];
            vals = new int[cap];
            used = new boolean[cap];
            mask = cap - 1;
        }

        private static int hash(long k) {
            k ^= k >>> 33;
            k *= 0xff51afd7ed558ccdL;
            k ^= k >>> 33;
            return (int) k;
        }

        void put(long k, int v) {
            int i = hash(k) & mask;
            while (used[i] && keys[i] != k) i = (i + 1) & mask;
            used[i] = true;
            keys[i] = k;
            vals[i] = v;
        }

        int get(long k) {
            int i = hash(k) & mask;
            while (used[i]) {
                if (keys[i] == k) return vals[i];
                i = (i + 1) & mask;
            }
            return -1;
        }
    }

    /** Seltene Sorten, die in beiden vorkommen, und wo sie in A liegen (verraten die richtige Lage, siehe votes). */
    record Rare(int[] kinds, int[][] aPos, int[] bCount) {
    }

    static int indexOf(int[] arr, int v) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == v) return i;
        }
        return -1;
    }

    /** Bis zu 3 Sorten, die in beiden vorkommen - die seltensten (zusammen hoechstens 6000 Paare). */
    static Rare rare(Shape a, Shape b) {
        List<int[]> common = new ArrayList<>(); // {Sorte, Anzahl in A, Anzahl in B}
        int i = 0;
        int j = 0;
        while (i < a.kinds.length && j < b.kinds.length) {
            if (a.kinds[i] < b.kinds[j]) {
                i++;
            } else if (a.kinds[i] > b.kinds[j]) {
                j++;
            } else {
                common.add(new int[] {a.kinds[i], a.counts[i], b.counts[j]});
                i++;
                j++;
            }
        }
        common.sort(Comparator.comparingLong(c -> (long) c[1] * c[2]));
        List<int[]> pick = new ArrayList<>();
        long pairs = 0;
        for (int[] c : common) {
            long p = (long) c[1] * c[2];
            if (pick.size() >= 3 || pairs + p > 6000) break;
            pick.add(c);
            pairs += p;
        }
        int[] kinds = new int[pick.size()];
        int[][] aPos = new int[pick.size()][];
        int[] bCount = new int[pick.size()];
        for (int k = 0; k < kinds.length; k++) {
            kinds[k] = pick.get(k)[0];
            aPos[k] = new int[pick.get(k)[1]];
            bCount[k] = pick.get(k)[2];
        }
        int[] fill = new int[kinds.length];
        for (int n = 0; n < a.n; n++) {
            int k = indexOf(kinds, a.type[n]);
            if (k >= 0 && fill[k] < aPos[k].length) aPos[k][fill[k]++] = a.pos[n];
        }
        return new Rare(kinds, aPos, bCount);
    }

    /** Verschiebungen, die viele gleiche seltene Bloecke von A und B aufeinanderlegen (die besten max). */
    static long[] votes(Rare rare, int[][] bPos, int max) {
        if (rare.kinds().length == 0) return new long[0];
        Map<Long, Integer> votes = new HashMap<>();
        for (int k = 0; k < rare.kinds().length; k++) {
            for (int pa : rare.aPos()[k]) {
                for (int pb : bPos[k]) {
                    votes.merge(key(px(pa) - px(pb), py(pa) - py(pb), pz(pa) - pz(pb)), 1, Integer::sum);
                }
            }
        }
        return votes.entrySet().stream().sorted((e1, e2) -> Integer.compare(e2.getValue(), e1.getValue()))
                .limit(max).mapToLong(Map.Entry::getKey).toArray();
    }

    /** Wie viele Bloecke von A (jeder step-te) haben in B (um o verschoben) dieselbe Sorte an derselben Stelle? */
    static int count(Shape a, PosMap map, int ox, int oy, int oz, int step) {
        int m = 0;
        for (int i = 0; i < a.n; i += step) {
            int p = a.pos[i];
            if (map.get(key(px(p) - ox, py(p) - oy, pz(p) - oz)) == a.type[i]) m++;
        }
        return m;
    }

    /**
     * Positionen fuer eine Lage t von B (0 bis 3: um t*90 Grad gedreht, 4 bis 7: erst gespiegelt, dann gedreht). Die
     * beste Verschiebung wird gesucht: kleinste Ecken, groesste Ecken oder Schwerpunkte aufeinander (dazu bis 2 Bloecke
     * seitlich und 1 hoch/runter) und dort, wo gleiche seltene Bloecke aufeinanderliegen. Erst grob mit wenigen
     * Bloecken, dann genauer, am Ende mit allen. Wert = Treffer / (Bloecke von A + Bloecke von B - Treffer).
     */
    static double positions(Shape a, Shape b, int t, Rare rare) {
        if (a.n == 0 || b.n == 0) return 0;
        boolean swap = (t & 1) == 1;
        int bsx = swap ? b.sz : b.sx;
        int bsz = swap ? b.sx : b.sz;
        PosMap map = new PosMap(b.n);
        int[][] bPos = new int[rare.kinds().length][];
        for (int k = 0; k < bPos.length; k++) bPos[k] = new int[rare.bCount()[k]];
        int[] fill = new int[bPos.length];
        double cbx = 0;
        double cby = 0;
        double cbz = 0;
        for (int i = 0; i < b.n; i++) {
            int x = px(b.pos[i]);
            int y = py(b.pos[i]);
            int z = pz(b.pos[i]);
            if (t >= 4) x = b.sx - 1 - x; // spiegeln: links und rechts tauschen
            int nx;
            int nz;
            switch (t & 3) {
                case 1 -> {
                    nx = b.sz - 1 - z;
                    nz = x;
                }
                case 2 -> {
                    nx = b.sx - 1 - x;
                    nz = b.sz - 1 - z;
                }
                case 3 -> {
                    nx = z;
                    nz = b.sx - 1 - x;
                }
                default -> {
                    nx = x;
                    nz = z;
                }
            }
            map.put(key(nx, y, nz), b.type[i]);
            int k = indexOf(rare.kinds(), b.type[i]);
            if (k >= 0 && fill[k] < bPos[k].length) bPos[k][fill[k]++] = pack(nx, y, nz);
            cbx += nx;
            cby += y;
            cbz += nz;
        }
        List<int[]> starts = new ArrayList<>(); // {x, y, z, seitlich, hoch/runter}
        starts.add(new int[] {0, 0, 0, 2, 1});
        starts.add(new int[] {a.sx - bsx, a.sy - b.sy, a.sz - bsz, 2, 1});
        starts.add(new int[] {(int) Math.round(a.cx - cbx / b.n), (int) Math.round(a.cy - cby / b.n),
                (int) Math.round(a.cz - cbz / b.n), 2, 1});
        for (long v : votes(rare, bPos, 3)) starts.add(new int[] {kx(v), ky(v), kz(v), 1, 1});
        int coarse = Math.max(1, a.n / COARSE);
        Set<Long> tried = new HashSet<>();
        int best = -1;
        int bx = 0;
        int by = 0;
        int bz = 0;
        for (int[] s : starts) {
            for (int dx = -s[3]; dx <= s[3]; dx++) {
                for (int dy = -s[4]; dy <= s[4]; dy++) {
                    for (int dz = -s[3]; dz <= s[3]; dz++) {
                        int ox = s[0] + dx;
                        int oy = s[1] + dy;
                        int oz = s[2] + dz;
                        if (!tried.add(key(ox, oy, oz))) continue;
                        int m = count(a, map, ox, oy, oz, coarse);
                        if (m > best) {
                            best = m;
                            bx = ox;
                            by = oy;
                            bz = oz;
                        }
                    }
                }
            }
        }
        int fine = Math.max(1, a.n / FINE);
        if (fine < coarse) { // genauer nachsuchen rund um die beste grobe Lage
            int cx0 = bx;
            int cy0 = by;
            int cz0 = bz;
            best = -1;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int m = count(a, map, cx0 + dx, cy0 + dy, cz0 + dz, fine);
                        if (m > best) {
                            best = m;
                            bx = cx0 + dx;
                            by = cy0 + dy;
                            bz = cz0 + dz;
                        }
                    }
                }
            }
        }
        int m = count(a, map, bx, by, bz, 1); // fuer die beste Lage genau zaehlen (alle Bloecke)
        return m / (double) (a.n + b.n - m);
    }

    /**
     * Aehnlichkeit von zwei Bauwerken: 50 % Positionen + 35 % Bauteile + 15 % Form. Kann der Wert need gar nicht
     * erreichen, wird nicht weiter gerechnet (null): die Positionen koennen hoechstens kleinere Anzahl / groessere
     * Anzahl ergeben.
     */
    static Score score(Shape a, Shape b, boolean turn, double need) {
        double parts = parts(a, b);
        double form = form(a, b);
        if (W_POS * ratio(a.n, b.n) + W_PARTS * parts + W_FORM * form < need) return null;
        Rare rare = rare(a, b);
        double best = -1;
        int bestT = 0;
        for (int t = 0; t < (turn ? 8 : 1); t++) {
            double p = positions(a, b, t, rare);
            if (p > best) {
                best = p;
                bestT = t;
            }
            if (best >= 0.999) break; // deckungsgleich: besser geht es nicht
        }
        return new Score(W_POS * best + W_PARTS * parts + W_FORM * form, best, parts, form, (bestT & 3) * 90,
                bestT >= 4);
    }

    /** Ein Paar vergleichen; ab need ein Treffer (das frueher erfasste ist das Original), sonst null. */
    static Hit pair(Shape a, Shape b, boolean turn, double need) {
        Score s = score(a, b, turn, need);
        if (s == null || s.total() < need) return null;
        boolean aOlder = a.first < b.first || a.first == b.first && a.id < b.id;
        return new Hit(aOlder ? b : a, aOlder ? a : b, s);
    }

    /** Alle Paare vergleichen. Treffer ab need, die aehnlichsten zuerst. progress bekommt "Prozent fertig". */
    static List<Hit> compareAll(List<Shape> all, double need, boolean turn, IntConsumer progress) {
        List<Hit> hits = new ArrayList<>();
        long total = Math.max(1L, (long) all.size() * (all.size() - 1) / 2);
        long done = 0;
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                Hit h = pair(all.get(i), all.get(j), turn, need);
                if (h != null) hits.add(h);
                if (++done % 16 == 0 && progress != null) progress.accept((int) (done * 100 / total));
            }
        }
        hits.sort((h1, h2) -> Double.compare(h2.score().total(), h1.score().total()));
        return hits;
    }

    /** Ein zusammenhaengendes Bauwerk aus der Suche (Positionen wie wpack), noch ohne Sorten. */
    record Cluster(long[] pts, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean edge) {
    }

    /**
     * Bau-Bloecke zu Bauwerken zusammenfassen (laeuft im Hintergrund, nur mit Positionen): Zellen von 4x4x4 Bloecken,
     * Bloecke in derselben oder einer benachbarten Zelle gehoeren zusammen. Zurueck: Bauwerke ab min Bloecken. edge:
     * das Bauwerk reicht (mit etwas Abstand) ueber den Kreis mit radius um (cx, cz) hinaus - dort wurde nicht gesucht,
     * es fehlt also vielleicht ein Teil.
     */
    static List<Cluster> cluster(long[] pts, int min, int cx, int cz, int radius) {
        Map<Long, Integer> cellIndex = new HashMap<>();
        List<Long> cells = new ArrayList<>();
        int[] cellOf = new int[pts.length];
        for (int i = 0; i < pts.length; i++) {
            long c = wpack(wx(pts[i]) >> CELL_SHIFT, wy(pts[i]) >> CELL_SHIFT, wz(pts[i]) >> CELL_SHIFT);
            Integer idx = cellIndex.get(c);
            if (idx == null) {
                idx = cells.size();
                cellIndex.put(c, idx);
                cells.add(c);
            }
            cellOf[i] = idx;
        }
        int[] parent = new int[cells.size()];
        for (int i = 0; i < parent.length; i++) parent[i] = i;
        for (int ci = 0; ci < cells.size(); ci++) {
            long c = cells.get(ci);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        Integer o = cellIndex.get(wpack(wx(c) + dx, wy(c) + dy, wz(c) + dz));
                        if (o != null) union(parent, ci, o);
                    }
                }
            }
        }
        int[] rootOf = new int[pts.length];
        int[] size = new int[cells.size()];
        for (int i = 0; i < pts.length; i++) {
            rootOf[i] = find(parent, cellOf[i]);
            size[rootOf[i]]++;
        }
        long[][] groups = new long[cells.size()][];
        int[] fill = new int[cells.size()];
        for (int i = 0; i < pts.length; i++) {
            int r = rootOf[i];
            if (size[r] < min || size[r] > MAX_BLOCKS) continue;
            if (groups[r] == null) groups[r] = new long[size[r]];
            groups[r][fill[r]++] = pts[i];
        }
        List<Cluster> out = new ArrayList<>();
        long r2 = (long) radius * radius;
        for (long[] g : groups) {
            if (g == null) continue;
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (long v : g) {
                minX = Math.min(minX, wx(v));
                minY = Math.min(minY, wy(v));
                minZ = Math.min(minZ, wz(v));
                maxX = Math.max(maxX, wx(v));
                maxY = Math.max(maxY, wy(v));
                maxZ = Math.max(maxZ, wz(v));
            }
            if (maxX - minX >= MAX_SPAN || maxY - minY >= MAX_SPAN || maxZ - minZ >= MAX_SPAN) continue;
            long fx = Math.max(Math.abs((long) minX - EDGE - cx), Math.abs((long) maxX + EDGE - cx));
            long fz = Math.max(Math.abs((long) minZ - EDGE - cz), Math.abs((long) maxZ + EDGE - cz));
            out.add(new Cluster(g, minX, minY, minZ, maxX, maxY, maxZ, fx * fx + fz * fz > r2));
        }
        return out;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) parent[Math.max(ra, rb)] = Math.min(ra, rb);
    }

    // ---- Ende des Teils ohne Minecraft ----

    // =====================================================================================
    // Archiv-Eintrag
    // =====================================================================================

    /** Ein Bauwerk im Archiv. Unveraenderlich (bis auf "zuletzt gesehen"): eine neue Erfassung ersetzt es. */
    static final class Base {
        final int id;
        final String dim;              // z.B. "overworld"
        final int x, y, z;             // kleinste Ecke in der Welt
        final int sx, sy, sz;          // Groesse (Breite, Hoehe, Laenge)
        final long first;              // zuerst erfasst (ms): von zwei aehnlichen ist das frueher erfasste das Original
        volatile long last;            // zuletzt gesehen (ms)
        final String[] palette;        // Block-IDs, z.B. "minecraft:oak_planks"
        final int[] pos;               // Positionen relativ zur kleinsten Ecke, gepackt (siehe pack)
        final int[] type;              // Index in palette
        Shape shape;                   // fuer den Vergleich, einmal ausgerechnet (nur im Spiel-Thread)

        Base(int id, String dim, int x, int y, int z, int sx, int sy, int sz, long first, long last,
                String[] palette, int[] pos, int[] type) {
            this.id = id;
            this.dim = dim;
            this.x = x;
            this.y = y;
            this.z = z;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.first = first;
            this.last = last;
            this.palette = palette;
            this.pos = pos;
            this.type = type;
        }

        int n() {
            return pos.length;
        }

        Base renumbered(int newId, long newFirst) {
            return new Base(newId, dim, x, y, z, sx, sy, sz, newFirst, last, palette, pos, type);
        }

        /** Ueberlappen sich die Rahmen (in derselben Dimension)? */
        boolean overlaps(Base o) {
            return dim.equals(o.dim) && x < o.x + o.sx && o.x < x + sx && y < o.y + o.sy && o.y < y + sy
                    && z < o.z + o.sz && o.z < z + sz;
        }
    }

    // =====================================================================================
    // Bau-Bloecke
    // =====================================================================================

    /** Woran man gebaute Sachen erkennt (Teil der Block-ID). */
    private static final String[] BUILD_KEYS = {"planks", "_slab", "_stairs", "fence", "_door", "trapdoor", "glass",
            "wool", "carpet", "concrete", "glazed_terracotta", "bricks", "polished_", "smooth_", "chiseled_", "cut_",
            "stripped_", "cobblestone", "_bed", "lantern", "torch", "bookshelf", "lectern", "barrel", "chest",
            "shulker_box", "furnace", "smoker", "crafting_table", "anvil", "enchanting_table", "brewing_stand", "beacon",
            "hopper", "dispenser", "dropper", "observer", "piston", "repeater", "comparator", "rail", "_sign", "banner",
            "bell", "campfire", "loom", "stonecutter", "grindstone", "smithing_table", "cartography_table",
            "fletching_table", "composter", "cauldron", "flower_pot", "ladder", "scaffolding", "iron_bars", "chain",
            "quartz_block", "quartz_pillar", "lever", "_button", "pressure_plate", "end_rod", "hay_block", "target",
            "note_block", "jukebox", "respawn_anchor", "lodestone", "decorated_pot", "crafter", "_wall", "copper_grate",
            "copper_bulb", "candle"};
    /** Entsteht von selbst (oder steht in Festungen und Hoehlen herum): zaehlt nicht. */
    private static final String[] NOT_BUILD = {"ore", "infested", "coral", "torchflower", "smooth_basalt",
            "nether_brick", "moss", "spawner", "sculk"};
    /** Entsteht nie von selbst: ein Bauwerk mit einem davon hat sicher ein Spieler gebaut ("Nur Spieler-Bauten"). */
    private static final String[] PLAYER_KEYS = {"concrete", "shulker_box", "ender_chest", "beacon", "enchanting_table",
            "anvil", "hopper", "observer", "comparator", "crafter", "respawn_anchor", "lodestone", "note_block",
            "jukebox", "target", "quartz"};
    private static Set<Block> build;
    private static Set<Block> playerMade;

    /** Block-ID (ohne "minecraft:") von etwas, das Spieler bauen? */
    static boolean isBuildId(String path) {
        for (String k : NOT_BUILD) {
            if (path.contains(k)) return false;
        }
        for (String k : BUILD_KEYS) {
            if (path.contains(k)) return true;
        }
        return false;
    }

    private static void sets() {
        if (build != null) return;
        Set<Block> b = new HashSet<>();
        Set<Block> pm = new HashSet<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
            if (!isBuildId(path)) continue;
            b.add(block);
            for (String k : PLAYER_KEYS) {
                if (path.contains(k)) pm.add(block);
            }
        }
        playerMade = pm;
        build = b;
    }

    static boolean buildBlock(BlockState s) {
        sets();
        return build.contains(s.getBlock());
    }

    // =====================================================================================
    // Zustand
    // =====================================================================================

    /** Ordner des Archivs: config/1912_basen (je Server eine Datei). */
    private static Path archive() {
        return FabricLoader.getInstance().getConfigDir().resolve("1912_basen");
    }

    private static final Object ARCHIVE_LOCK = new Object();
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    /** Die Ergebnisliste der Suche braucht es hier nicht (siehe ChunkScan.hits) - daher nur 1 Platz. */
    private static final ChunkScan SCAN = new ChunkScan(1);
    private static final List<BlockPos> unused = new ArrayList<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "basen_vergleich");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    /** Ergebnisse aus dem Hintergrund, die im Spiel-Thread ankommen sollen (Chat, Listen, Archiv). */
    private static final ConcurrentLinkedQueue<Runnable> MAIN = new ConcurrentLinkedQueue<>();

    private static String server;                     // dessen Archiv ist geladen
    private static final List<Base> bases = new ArrayList<>();
    private static int nextId = 1;
    private static boolean dirty;
    private static long dirtyAt;
    private static boolean scanning;
    private static int ticks;
    private static volatile boolean clustering;
    private static long lastSum;
    private static BlockPos lastCenter;
    private static ClientLevel jobLevel;
    private static final ArrayDeque<Cluster> jobs = new ArrayDeque<>();
    private static final Map<String, Boolean> rejected = new HashMap<>();     // schon gelesen, nichts fuers Archiv (true: ohne Spieler-Bloecke)
    private static final Map<String, Integer> TYPE_IDS = new HashMap<>();     // Block-ID -> Zahl (fuer den Vergleich)
    private static final Set<Long> notified = new HashSet<>();                // schon gemeldete Paare
    private static int roundArchived;                 // letzte Runde: im Archiv
    private static int roundEdge;                     // noch nicht ganz in der Reichweite
    private static int roundNatural;                  // ohne Spieler-Bloecke

    private static volatile boolean comparing;
    private static volatile int progress;
    private static boolean autoDone;                  // nach dem Betreten einmal still verglichen
    private static List<Hit> hits = new ArrayList<>(); // bekannte Treffer: letzter Vergleich und neue seitdem
    private static int lastCount;
    private static long lastAt;
    private static String lastFiles = "";
    private static long confirmUntil;
    private static WeakReference<ModuleScreen> open = new WeakReference<>(null);

    // automatisch speichern: Dateien ohne Datum im Zielordner, immer auf dem neuesten Stand
    private static long autoDue;              // ab dann speichern (0 = nichts zu tun)
    private static long autoFirst;            // seit wann etwas wartet (spaetestens nach 15 Sekunden speichern)
    private static long autoAt;               // zuletzt gespeichert
    private static int autoBases;
    private static int autoHits;
    private static Path autoDir;              // dorthin zuletzt gespeichert
    private static String autoError;          // letzter Fehler (null = keiner)
    private static int autoTicks;

    private static int range() {
        return Math.max(2, Math.min(64, BaseFinder.cmpRange));
    }

    private static int minBlocks() {
        return Math.max(10, BaseFinder.cmpMinBlocks);
    }

    private static double threshold() {
        return Math.max(50, Math.min(100, BaseFinder.cmpThreshold)) / 100.0;
    }

    // =====================================================================================
    // Tick: erfassen
    // =====================================================================================

    /** Jeden Tick (auch wenn das Modul aus ist: Ergebnisse abholen, speichern). */
    static void tick(Minecraft mc) {
        Runnable r;
        while ((r = MAIN.poll()) != null) r.run();
        LocalPlayer p = mc.player;
        ClientLevel level = mc.level;
        if (p == null || level == null) {
            offline();
            return;
        }
        String key = serverKey(mc);
        if (!key.equals(server)) enter(key);
        if (dirty && System.currentTimeMillis() - dirtyAt > 10_000L) save();
        if (autoDue != 0 && System.currentTimeMillis() >= autoDue) autoSave(false);
        // Zielordner geaendert (und das Menue zu): die Dateien gleich auch dort anlegen
        if (++autoTicks % 20 == 0 && BaseFinder.cmpAutoSave && autoDir != null && autoDue == 0
                && mc.gui.screen() == null && !folder().equals(autoDir)) {
            markAuto();
        }
        if (!BaseFinder.cmp) {
            if (scanning) {
                scanning = false;
                SCAN.clear(unused);
                jobs.clear();
                lastCenter = null;
            }
            return;
        }
        scanning = true;
        // einmal je Server: alles Gespeicherte still vergleichen (fuer die Trefferliste und die Farben der Rahmen)
        if (!autoDone && !comparing && bases.size() >= 2) {
            autoDone = true;
            compare(false);
        }
        int radius = range() * 16;
        BlockPos center = p.blockPosition();
        SCAN.tick(level, center, radius, 400, 400, false, BaseCompare::buildBlock, "basen", unused);
        snapshotTick(level);
        // alle 2 Sekunden: die gefundenen Bau-Bloecke zu Bauwerken zusammenfassen (im Hintergrund)
        if (++ticks % 40 != 0 || clustering || !jobs.isEmpty()) return;
        long[] pts = SCAN.hits(center, radius);
        int min = minBlocks();
        // geaendert? (Bloecke, Fortschritt der Suche - ein Bauwerk am Rand wird fertig -, Einstellungen)
        long sum = pts.length * 0x9E3779B97F4A7C15L + min * 31L + (BaseFinder.cmpPlayerOnly ? 7 : 0)
                + SCAN.scannedChunks() * 1_000_003L + SCAN.loadedChunks() * 7919L;
        for (long v : pts) sum += mix(v); // unabhaengig von der Reihenfolge
        boolean moved = lastCenter == null || lastCenter.distManhattan(center) >= 8;
        if (sum == lastSum && !moved) return; // nichts Neues
        lastSum = sum;
        lastCenter = center;
        String forServer = server;
        int cx = center.getX();
        int cz = center.getZ();
        clustering = true;
        WORKER.execute(() -> {
            try {
                List<Cluster> found = cluster(pts, min, cx, cz, radius);
                MAIN.add(() -> {
                    if (!forServer.equals(server) || Minecraft.getInstance().level != level) return;
                    roundArchived = 0;
                    roundEdge = 0;
                    roundNatural = 0;
                    jobLevel = level;
                    jobs.addAll(found);
                });
            } catch (RuntimeException | LinkageError e) {
                Safe.report("Basen-Vergleich", e);
            } finally {
                clustering = false;
            }
        });
    }

    private static long mix(long v) {
        v ^= v >>> 33;
        v *= 0xff51afd7ed558ccdL;
        v ^= v >>> 33;
        v *= 0xc4ceb9fe1a85ec53L;
        return v ^ v >>> 33;
    }

    /** Getrennt: Archiv speichern und vergessen. */
    static void offline() {
        if (server == null) return;
        if (dirty) save();
        if (autoDue != 0) autoSave(false); // noch nicht gespeicherte neue Basen
        server = null;
        bases.clear();
        jobs.clear();
        rejected.clear();
        SCAN.clear(unused);
        scanning = false;
        lastCenter = null;
        hits = new ArrayList<>();
    }

    private static String serverKey(Minecraft mc) {
        ServerData sd = mc.getCurrentServer();
        if (sd != null) return MiscMods.serverKey(sd.ip);
        if (mc.getSingleplayerServer() != null) return "sp_" + mc.getSingleplayerServer().getWorldData().getLevelName();
        return "unbekannt";
    }

    /** Fuer Dateinamen: nur Buchstaben, Ziffern, Punkt, Minus und Unterstrich (alles andere wird zu _). */
    private static String safe(String s) {
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            boolean ok = ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9' || ch == '.'
                    || ch == '-' || ch == '_';
            sb.append(ok ? ch : '_');
        }
        return sb.length() == 0 ? "server" : sb.toString();
    }

    /** Bauwerke ins Archiv: die Bloecke lesen (nur im Spiel-Thread), hoechstens etwa 2 ms pro Tick. */
    private static void snapshotTick(ClientLevel level) {
        if (jobLevel != level) {
            jobs.clear(); // aus einer anderen Dimension
            return;
        }
        long until = System.nanoTime() + 2_000_000L;
        while (!jobs.isEmpty() && System.nanoTime() < until) snapshot(level, jobs.poll());
    }

    /** Alle Chunks rund um das Bauwerk (mit etwas Abstand) geladen und durchsucht? */
    private static boolean scanned(Cluster c) {
        for (int cx = (c.minX() - EDGE) >> 4; cx <= (c.maxX() + EDGE) >> 4; cx++) {
            for (int cz = (c.minZ() - EDGE) >> 4; cz <= (c.maxZ() + EDGE) >> 4; cz++) {
                if (!SCAN.scanned(cx, cz)) return false;
            }
        }
        return true;
    }

    /** Ein Bauwerk lesen (Sorte und Position jedes Bau-Blocks) und ins Archiv. */
    private static void snapshot(ClientLevel level, Cluster c) {
        String dim = level.dimension().identifier().getPath();
        int sx = c.maxX() - c.minX() + 1;
        int sy = c.maxY() - c.minY() + 1;
        int sz = c.maxZ() - c.minZ() + 1;
        long now = System.currentTimeMillis();
        // schon so im Archiv (gleicher Rahmen, gleiche Anzahl)? Dann nur "zuletzt gesehen"
        for (Base o : bases) {
            if (o.dim.equals(dim) && o.x == c.minX() && o.y == c.minY() && o.z == c.minZ() && o.sx == sx && o.sy == sy
                    && o.sz == sz && Math.abs(o.n() - c.pts().length) <= 2) {
                if (now - o.last > 600_000L) {
                    dirty = true; // alle 10 Minuten reicht fuers Speichern
                    dirtyAt = now;
                }
                o.last = now;
                roundArchived++;
                return;
            }
        }
        boolean edge = c.edge() || !scanned(c);
        // passt nie ganz in die Reichweite: dann eben teilweise (das groesste Bild bleibt)
        boolean huge = Math.hypot(sx + 2.0 * EDGE, sz + 2.0 * EDGE) > 1.8 * range() * 16;
        if (edge && !huge) {
            roundEdge++;
            return;
        }
        String seen = dim + ',' + c.minX() + ',' + c.minY() + ',' + c.minZ() + ',' + sx + ',' + sy + ',' + sz + ','
                + c.pts().length + ',' + minBlocks() + ',' + BaseFinder.cmpPlayerOnly;
        Boolean was = rejected.get(seen);
        if (was != null) {
            if (was) roundNatural++;
            return;
        }
        sets();
        Map<String, Integer> pal = new LinkedHashMap<>();
        int[] pos = new int[c.pts().length];
        int[] type = new int[c.pts().length];
        int k = 0;
        boolean player = false;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (long v : c.pts()) {
            m.set(wx(v), wy(v), wz(v));
            BlockState st = level.getBlockState(m);
            if (!build.contains(st.getBlock())) continue; // inzwischen abgebaut
            player |= playerMade.contains(st.getBlock());
            String id = BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
            pos[k] = pack(wx(v) - c.minX(), wy(v) - c.minY(), wz(v) - c.minZ());
            type[k] = pal.computeIfAbsent(id, s -> pal.size());
            k++;
        }
        boolean small = k < minBlocks() || pal.size() < 3; // zu klein oder fast nur eine Sorte
        boolean natural = !small && BaseFinder.cmpPlayerOnly && !player;
        if (small || natural) {
            if (rejected.size() > 4000) rejected.clear();
            rejected.put(seen, natural);
            if (natural) roundNatural++;
            return;
        }
        record(new Base(0, dim, c.minX(), c.minY(), c.minZ(), sx, sy, sz, now, now,
                pal.keySet().toArray(new String[0]), Arrays.copyOf(pos, k), Arrays.copyOf(type, k)), edge);
        roundArchived++;
    }

    /**
     * Ins Archiv. Ist dasselbe Bauwerk schon drin (viele Bloecke an denselben Stellen), wird es ersetzt - Nummer und
     * "zuerst gesehen" bleiben. partial: nur ein Teil war zu sehen - dann ersetzt es nur ein kleineres Bild.
     */
    private static void record(Base nb, boolean partial) {
        List<Base> same = new ArrayList<>();
        for (Base o : bases) {
            if (o.overlaps(nb) && sameStructure(o, nb)) same.add(o);
        }
        Base stored;
        if (same.isEmpty()) {
            stored = nb.renumbered(nextId++, nb.first);
            bases.add(stored);
        } else {
            Base keep = same.get(0);
            long first = keep.first;
            int most = 0;
            for (Base o : same) {
                if (o.id < keep.id) keep = o;
                first = Math.min(first, o.first);
                most = Math.max(most, o.n());
            }
            if (partial && nb.n() <= most) {
                for (Base o : same) o.last = nb.last;
                return;
            }
            stored = nb.renumbered(keep.id, first);
            bases.removeAll(same);
            bases.add(stored);
            for (Base o : same) dropHits(o.id); // gilt nicht mehr - wird gleich neu geprueft
        }
        dirty = true;
        dirtyAt = System.currentTimeMillis();
        markAuto();
        checkNew(stored);
    }

    /** Dasselbe Bauwerk (neu erfasst)? Ein Drittel der Bloecke an denselben Stellen oder fast derselbe Rahmen. */
    private static boolean sameStructure(Base o, Base nb) {
        PosMap map = new PosMap(o.n());
        for (int i = 0; i < o.n(); i++) map.put(world(o, i), 1);
        int shared = 0;
        for (int i = 0; i < nb.n(); i++) {
            if (map.get(world(nb, i)) == 1) shared++;
        }
        if (shared * 3L >= Math.min(o.n(), nb.n())) return true;
        long inter = (long) overlap(o.x, o.sx, nb.x, nb.sx) * overlap(o.y, o.sy, nb.y, nb.sy)
                * overlap(o.z, o.sz, nb.z, nb.sz);
        long union = (long) o.sx * o.sy * o.sz + (long) nb.sx * nb.sy * nb.sz - inter;
        return inter * 10 >= union * 6;
    }

    private static long world(Base b, int i) {
        int p = b.pos[i];
        return wpack(b.x + px(p), b.y + py(p), b.z + pz(p));
    }

    private static int overlap(int a, int la, int b, int lb) {
        return Math.max(0, Math.min(a + la, b + lb) - Math.max(a, b));
    }

    /** Fuer den Vergleich: Sorten als Zahlen (dieselbe Block-ID hat in allen Bauwerken dieselbe Zahl). */
    private static Shape shape(Base b) {
        if (b.shape != null) return b.shape;
        int[] map = new int[b.palette.length];
        for (int i = 0; i < map.length; i++) map[i] = TYPE_IDS.computeIfAbsent(b.palette[i], s -> TYPE_IDS.size());
        int[] t = new int[b.n()];
        for (int i = 0; i < t.length; i++) t[i] = map[b.type[i]];
        b.shape = new Shape(b.id, b.dim, b.x, b.y, b.z, b.sx, b.sy, b.sz, b.first, b.pos, t);
        return b.shape;
    }

    private static boolean present(int id) {
        for (Base b : bases) {
            if (b.id == id) return true;
        }
        return false;
    }

    private static void addHit(Hit h) {
        hits.removeIf(o -> o.pairKey() == h.pairKey());
        hits.add(h);
        hits.sort((h1, h2) -> Double.compare(h2.score().total(), h1.score().total()));
    }

    private static void dropHits(int id) {
        hits.removeIf(h -> h.copy().id == id || h.original().id == id);
    }

    /** Ein neu erfasstes Bauwerk gleich mit allen anderen vergleichen (im Hintergrund). */
    private static void checkNew(Base nb) {
        Shape s = shape(nb);
        List<Shape> others = new ArrayList<>();
        for (Base o : bases) {
            if (o.id != nb.id) others.add(shape(o));
        }
        if (others.isEmpty()) return;
        double need = threshold();
        boolean turn = BaseFinder.cmpRotate;
        String srv = server;
        WORKER.execute(() -> {
            try {
                List<Hit> found = new ArrayList<>();
                for (Shape o : others) {
                    Hit h = pair(s, o, turn, need);
                    if (h != null) found.add(h);
                }
                if (!found.isEmpty()) MAIN.add(() -> newHits(srv, found));
            } catch (RuntimeException | LinkageError e) {
                Safe.report("Basen-Vergleich", e);
            }
        });
    }

    /** Neue Treffer in die Liste; der beste neue im Chat (wenn eingeschaltet). */
    private static void newHits(String srv, List<Hit> found) {
        if (!srv.equals(server)) return;
        Hit best = null;
        for (Hit h : found) {
            if (!present(h.copy().id) || !present(h.original().id)) continue; // inzwischen zusammengelegt
            addHit(h);
            markAuto();
            if (notified.add(h.pairKey()) && (best == null || h.score().total() > best.score().total())) best = h;
        }
        if (best != null && BaseFinder.cmpNotify) announce(best);
        refreshMenu();
    }

    private static void announce(Hit h) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        String text = fill(Lang.t(h.exact() ? "# bei # ist ein Duplikat von #" : "# bei # ist wahrscheinlich eine Kopie von #"),
                "#" + h.copy().id, where(h.copy()), "#" + h.original().id);
        mc.player.sendSystemMessage(Lang.literal("§d1912: " + Lang.t("Basen-Vergleich") + ": " + text + " ("
                + pct(h.score().total()) + ")"));
    }

    /** Ist das Menue offen: neu aufbauen (neue Zahlen und Treffer). */
    private static void refreshMenu() {
        ModuleScreen f = open.get();
        if (f != null && Minecraft.getInstance().gui.screen() == f) f.refresh();
    }

    // =====================================================================================
    // Vergleichen und exportieren
    // =====================================================================================

    /**
     * Alle Bauwerke dieses Servers paarweise vergleichen (im Hintergrund). export: Dateien schreiben und im Chat
     * zusammenfassen; sonst nur die Trefferliste auffrischen.
     */
    static void compare(boolean export) {
        if (comparing || server == null) return;
        List<Shape> all = new ArrayList<>();
        Map<Integer, Base> byId = new HashMap<>();
        for (Base b : bases) {
            all.add(shape(b));
            byId.put(b.id, b);
        }
        double need = threshold();
        boolean turn = BaseFinder.cmpRotate;
        boolean csv = BaseFinder.cmpCsv;
        Path dir = folder();
        String srv = server;
        comparing = true;
        progress = 0;
        WORKER.execute(() -> {
            List<Hit> found = null;
            String files = "";
            String error = null;
            try {
                found = compareAll(all, need, turn, v -> progress = v);
                if (export) {
                    files = export(dir, safe(srv) + "_" + LocalDateTime.now().format(FILE_TIME), srv, all, byId, found,
                            need, turn, csv);
                }
            } catch (java.io.IOException e) {
                error = e.toString();
            } catch (RuntimeException | LinkageError e) {
                Safe.report("Basen-Vergleich", e);
                error = e.toString();
            }
            List<Hit> res = found;
            String f = files;
            String err = error;
            MAIN.add(() -> {
                comparing = false;
                if (!srv.equals(server)) return;
                if (res != null) {
                    hits = new ArrayList<>(res);
                    for (Hit h : res) notified.add(h.pairKey());
                    lastCount = all.size();
                    lastAt = System.currentTimeMillis();
                    markAuto();
                }
                if (export) {
                    lastFiles = err == null ? f : Lang.t("Export fehlgeschlagen:") + " " + err;
                    summary(res == null ? List.of() : res, all.size(), lastFiles, err == null);
                }
                refreshMenu();
            });
        });
    }

    /** Zielordner: relativ zum Minecraft-Ordner oder ein ganzer Pfad. */
    static Path folder() {
        Path game = FabricLoader.getInstance().getGameDir();
        String f = BaseFinder.cmpFolder == null || BaseFinder.cmpFolder.isBlank() ? DEF_FOLDER
                : BaseFinder.cmpFolder.strip();
        try {
            Path p = Path.of(f);
            return p.isAbsolute() ? p : game.resolve(p).normalize();
        } catch (RuntimeException e) {
            return game.resolve(DEF_FOLDER);
        }
    }

    private static void summary(List<Hit> found, int count, String files, boolean ok) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mc.player.sendSystemMessage(Lang.literal("§d1912: " + Lang.t("Basen-Vergleich") + ": "
                + fill(Lang.t("# Bauwerke verglichen, # wahrscheinliche Kopien oder Duplikate"), count, found.size())));
        for (int i = 0; i < Math.min(5, found.size()); i++) {
            mc.player.sendSystemMessage(Lang.literal("§7 " + title(found.get(i)) + " \u00b7 " + where(found.get(i).copy())
                    + " / " + where(found.get(i).original())));
        }
        if (found.size() > 5) {
            mc.player.sendSystemMessage(Lang.literal("§7 " + fill(Lang.t("und # weitere (im Menü und in der Datei)"),
                    found.size() - 5)));
        }
        if (!files.isEmpty()) {
            mc.player.sendSystemMessage(Lang.literal((ok ? "§7 " + Lang.t("Gespeichert:") + " " : "§c ") + files));
        }
    }

    /** "#12 Kopie von #3 · 92,4 %" */
    static String title(Hit h) {
        return "#" + h.copy().id + " " + Lang.t(h.exact() ? "Duplikat von" : "Kopie von") + " #" + h.original().id
                + " \u00b7 " + pct(h.score().total());
    }

    /** Mitte des Bauwerks: "120 64 -340". */
    static String where(Shape s) {
        return (s.x + s.sx / 2) + " " + (s.y + s.sy / 2) + " " + (s.z + s.sz / 2);
    }

    /** "92,4 %" (auf Englisch "92.4 %"). */
    static String pct(double v) {
        String t = String.format(Locale.ROOT, "%.1f", v * 100.0);
        return (Lang.code().equals("en") ? t : t.replace('.', ',')) + " %";
    }

    /** Ersetzt die # im (uebersetzten) Text der Reihe nach durch die Werte. */
    private static String fill(String text, Object... values) {
        StringBuilder sb = new StringBuilder();
        int vi = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '#' && vi < values.length) {
                sb.append(values[vi++]);
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static String turnText(Score s) {
        if (s.rot() == 0 && !s.mirror()) return "";
        String t = s.rot() != 0 ? fill(Lang.t("Gedreht um #°"), s.rot()) : "";
        if (s.mirror()) t += (t.isEmpty() ? "" : ", ") + Lang.t("Gespiegelt");
        return t;
    }

    /**
     * Ergebnisse in den Zielordner schreiben (im Hintergrund). name ist der Teil des Dateinamens: beim Knopf SERVER_ZEIT
     * (jedes Mal neue Dateien), beim automatischen Speichern nur SERVER (immer dieselben Dateien, immer auf dem neuesten
     * Stand). Es entstehen duplikate_NAME.json (die Treffer mit Teilwerten) und basen_NAME.json (alle Bauwerke mit
     * Status Original, Kopie oder Duplikat), mit csv dasselbe noch als Tabellen. Zurueck: die Dateinamen.
     */
    static String export(Path dir, String name, String srv, List<Shape> all, Map<Integer, Base> byId, List<Hit> found,
            double need, boolean turn, boolean csv) throws java.io.IOException {
        List<String> written = new ArrayList<>();
        Files.createDirectories(dir);
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        String created = time(System.currentTimeMillis());
        // Status jedes Bauwerks: der beste Treffer als Kopie (die Liste ist absteigend sortiert) oder Original
        Map<Integer, Hit> asCopy = new HashMap<>();
        Set<Integer> asOriginal = new HashSet<>();
        for (Hit h : found) {
            asCopy.putIfAbsent(h.copy().id, h);
            asOriginal.add(h.original().id);
        }

        // 1. die Treffer
        JsonObject root = new JsonObject();
        root.addProperty("erstellt", created);
        root.addProperty("server", srv);
        root.addProperty("schwellenwert_prozent", Math.round(need * 100));
        root.addProperty("duplikat_ab_prozent", Math.round(EXACT * 100));
        root.addProperty("gedrehte_und_gespiegelte_erkennen", turn);
        root.addProperty("bauwerke_im_archiv", all.size());
        root.addProperty("verglichene_paare", (long) all.size() * (all.size() - 1) / 2);
        JsonObject w = new JsonObject();
        w.addProperty("positionen", W_POS);
        w.addProperty("bauteile", W_PARTS);
        w.addProperty("form", W_FORM);
        root.add("gewichtung", w);
        root.addProperty("anzahl_treffer", found.size());
        JsonArray arr = new JsonArray();
        for (Hit h : found) {
            JsonObject o = new JsonObject();
            o.addProperty("aehnlichkeit_prozent", round1(h.score().total() * 100));
            o.addProperty("art", h.exact() ? "Duplikat" : "Kopie");
            o.add("kopie", baseJson(h.copy(), byId.get(h.copy().id)));
            o.add("original", baseJson(h.original(), byId.get(h.original().id)));
            JsonObject parts = new JsonObject();
            parts.addProperty("positionen", round1(h.score().pos() * 100));
            parts.addProperty("bauteile", round1(h.score().parts() * 100));
            parts.addProperty("form", round1(h.score().form() * 100));
            o.add("teilwerte_prozent", parts);
            o.addProperty("drehung_grad", h.score().rot());
            o.addProperty("gespiegelt", h.score().mirror());
            arr.add(o);
        }
        root.add("treffer", arr);
        writeFile(dir, "duplikate_" + name + ".json", gson.toJson(root), written);

        // 2. alle Bauwerke
        JsonObject list = new JsonObject();
        list.addProperty("erstellt", created);
        list.addProperty("server", srv);
        list.addProperty("anzahl_bauwerke", all.size());
        JsonArray ba = new JsonArray();
        for (Shape s : all) {
            JsonObject o = baseJson(s, byId.get(s.id));
            Hit h = asCopy.get(s.id);
            o.addProperty("status", status(s.id, asCopy, asOriginal));
            if (h != null) {
                o.addProperty("vergleich_mit_nr", h.original().id);
                o.addProperty("aehnlichkeit_prozent", round1(h.score().total() * 100));
            }
            ba.add(o);
        }
        list.add("bauwerke", ba);
        writeFile(dir, "basen_" + name + ".json", gson.toJson(list), written);
        if (!csv) return String.join(", ", written);

        // 3. die Treffer als Tabelle (Semikolon und Komma: so oeffnet ein deutsches Excel sie direkt)
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append(String.join(";", "aehnlichkeit_prozent", "art", "kopie_nr", "kopie_dimension", "kopie_x", "kopie_y",
                "kopie_z", "kopie_bloecke", "original_nr", "original_dimension", "original_x", "original_y",
                "original_z", "original_bloecke", "positionen_prozent", "bauteile_prozent", "form_prozent",
                "drehung_grad", "gespiegelt")).append("\r\n");
        for (Hit h : found) {
            Shape c = h.copy();
            Shape o = h.original();
            sb.append(String.join(";", num(h.score().total() * 100), h.exact() ? "Duplikat" : "Kopie",
                    String.valueOf(c.id), c.dim, String.valueOf(c.x + c.sx / 2), String.valueOf(c.y + c.sy / 2),
                    String.valueOf(c.z + c.sz / 2), String.valueOf(c.n), String.valueOf(o.id), o.dim,
                    String.valueOf(o.x + o.sx / 2), String.valueOf(o.y + o.sy / 2), String.valueOf(o.z + o.sz / 2),
                    String.valueOf(o.n), num(h.score().pos() * 100), num(h.score().parts() * 100),
                    num(h.score().form() * 100), String.valueOf(h.score().rot()), h.score().mirror() ? "ja" : "nein"))
                    .append("\r\n");
        }
        writeFile(dir, "duplikate_" + name + ".csv", sb.toString(), written);

        // 4. alle Bauwerke als Tabelle
        StringBuilder lb = new StringBuilder("\uFEFF");
        lb.append(String.join(";", "nr", "dimension", "x", "y", "z", "breite", "hoehe", "laenge", "bloecke", "sorten",
                "zuerst_gesehen", "zuletzt_gesehen", "status", "vergleich_mit_nr", "aehnlichkeit_prozent",
                "haeufigste_bloecke")).append("\r\n");
        for (Shape s : all) {
            Base b = byId.get(s.id);
            Hit h = asCopy.get(s.id);
            lb.append(String.join(";", String.valueOf(s.id), s.dim, String.valueOf(s.x + s.sx / 2),
                    String.valueOf(s.y + s.sy / 2), String.valueOf(s.z + s.sz / 2), String.valueOf(s.sx),
                    String.valueOf(s.sy), String.valueOf(s.sz), String.valueOf(s.n), String.valueOf(s.kinds.length),
                    time(s.first), b != null ? time(b.last) : "", status(s.id, asCopy, asOriginal),
                    h != null ? String.valueOf(h.original().id) : "", h != null ? num(h.score().total() * 100) : "",
                    b != null ? top(b, 3) : "")).append("\r\n");
        }
        writeFile(dir, "basen_" + name + ".csv", lb.toString(), written);
        return String.join(", ", written);
    }

    /** "Duplikat", "Kopie", "Original" oder leer (kein Treffer). */
    private static String status(int id, Map<Integer, Hit> asCopy, Set<Integer> asOriginal) {
        Hit h = asCopy.get(id);
        return h != null ? (h.exact() ? "Duplikat" : "Kopie") : asOriginal.contains(id) ? "Original" : "";
    }

    /** Erst unter anderem Namen schreiben, dann umbenennen: wer die Datei gerade liest, sieht nie eine halbe. */
    private static void writeFile(Path dir, String file, String text, List<String> written) throws java.io.IOException {
        Path tmp = Files.createTempFile(dir, "basen", ".tmp");
        try {
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, dir.resolve(file), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.io.IOException e) {
                Files.move(tmp, dir.resolve(file), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
        written.add(file);
    }

    // =====================================================================================
    // Automatisch speichern
    // =====================================================================================

    /** Etwas Neues (Base oder Treffer): nach ein paar ruhigen Sekunden speichern, spaetestens nach 15 Sekunden. */
    static void markAuto() {
        if (!BaseFinder.cmpAutoSave || server == null) return;
        long now = System.currentTimeMillis();
        if (autoDue == 0) autoFirst = now;
        autoDue = Math.min(now + 3000L, autoFirst + 15_000L);
    }

    /**
     * basen_SERVER und duplikate_SERVER im Zielordner neu schreiben: alle Bauwerke und die bekannten Treffer (vom
     * letzten Vergleich und von den neuen Basen seitdem). sync: sofort hier (Minecraft wird beendet).
     */
    private static void autoSave(boolean sync) {
        autoDue = 0;
        if (server == null || !BaseFinder.cmpAutoSave) return;
        List<Shape> all = new ArrayList<>();
        Map<Integer, Base> byId = new HashMap<>();
        for (Base b : bases) {
            all.add(shape(b));
            byId.put(b.id, b);
        }
        List<Hit> found = new ArrayList<>(hits);
        double need = threshold();
        boolean turn = BaseFinder.cmpRotate;
        boolean csv = BaseFinder.cmpCsv;
        Path dir = folder();
        String srv = server;
        Runnable job = () -> {
            String error = null;
            try {
                export(dir, safe(srv), srv, all, byId, found, need, turn, csv);
            } catch (java.io.IOException | RuntimeException e) {
                error = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            String err = error;
            MAIN.add(() -> autoResult(srv, dir, all.size(), found.size(), err));
        };
        if (sync) {
            job.run();
        } else {
            WORKER.execute(job);
        }
    }

    private static void autoResult(String srv, Path dir, int count, int found, String error) {
        if (!srv.equals(server)) return;
        autoError = error;
        autoDir = dir;
        if (error == null) {
            autoAt = System.currentTimeMillis();
            autoBases = count;
            autoHits = found;
        } else if (autoDue == 0 && BaseFinder.cmpAutoSave) {
            autoFirst = System.currentTimeMillis(); // z.B. Datei gerade in Excel offen: in 30 Sekunden nochmal
            autoDue = autoFirst + 30_000L;
        }
    }

    static String autoStatus() {
        if (!BaseFinder.cmpAutoSave) return Lang.t("Automatisch speichern ist aus.");
        if (server == null) return Lang.t("Nicht im Spiel.");
        if (autoError != null) {
            return Lang.t("Automatisch speichern ging nicht, gleich nächster Versuch (ist eine Datei in Excel offen?):")
                    + " " + autoError;
        }
        if (autoDue != 0) return Lang.t("Speichert gleich.");
        if (autoAt == 0) return Lang.t("Seit dem Betreten noch nichts Neues zu speichern.");
        long sec = Math.max(0, (System.currentTimeMillis() - autoAt) / 1000L);
        String ago = sec < 120 ? fill(Lang.t("vor # s"), sec) : fill(Lang.t("vor # min"), sec / 60);
        return fill(Lang.t("Automatisch gespeichert #: # Bauwerke, # Treffer."), ago, autoBases, autoHits);
    }

    private static JsonObject baseJson(Shape s, Base b) {
        JsonObject o = new JsonObject();
        o.addProperty("nr", s.id);
        o.addProperty("dimension", s.dim);
        o.addProperty("x", s.x + s.sx / 2);
        o.addProperty("y", s.y + s.sy / 2);
        o.addProperty("z", s.z + s.sz / 2);
        o.addProperty("breite", s.sx);
        o.addProperty("hoehe", s.sy);
        o.addProperty("laenge", s.sz);
        o.addProperty("bloecke", s.n);
        o.addProperty("sorten", s.kinds.length);
        o.addProperty("zuerst_gesehen", time(s.first));
        if (b != null) {
            o.addProperty("zuletzt_gesehen", time(b.last));
            o.addProperty("haeufigste_bloecke", top(b, 5));
        }
        return o;
    }

    /** Die haeufigsten Bloecke eines Bauwerks: "oak_planks 412, glass 120, torch 30". */
    private static String top(Base b, int max) {
        int[] c = new int[b.palette.length];
        for (int t : b.type) c[t]++;
        Integer[] idx = new Integer[c.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (p, q) -> Integer.compare(c[q], c[p]));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(max, idx.length); i++) {
            if (sb.length() > 0) sb.append(", ");
            String id = b.palette[idx[i]];
            sb.append(id.substring(id.indexOf(':') + 1)).append(' ').append(c[idx[i]]);
        }
        return sb.toString();
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    /** Zahl mit Komma (deutsches Excel). */
    private static String num(double v) {
        return String.format(Locale.ROOT, "%.1f", v).replace('.', ',');
    }

    private static String time(long ms) {
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault());
        return t.format(DAY) + " " + t.format(CLOCK);
    }

    // =====================================================================================
    // Archiv laden und speichern (config/1912_basen/SERVER.json)
    // =====================================================================================

    private static void enter(String key) {
        offline();
        server = key;
        nextId = 1;
        notified.clear();
        hits = new ArrayList<>();
        lastFiles = "";
        lastAt = 0;
        autoDone = false;
        dirty = false;
        autoDue = 0;
        autoAt = 0;
        autoDir = null;
        autoError = null;
        Path f = archive().resolve(safe(key) + ".json");
        if (!Files.exists(f)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            nextId = root.has("naechste_nr") ? root.get("naechste_nr").getAsInt() : 1;
            for (JsonElement e : root.getAsJsonArray("bauwerke")) {
                JsonObject o = e.getAsJsonObject();
                JsonArray pa = o.getAsJsonArray("palette");
                String[] pal = new String[pa.size()];
                for (int i = 0; i < pal.length; i++) pal[i] = pa.get(i).getAsString();
                ByteBuffer buf = ByteBuffer.wrap(Base64.getDecoder().decode(o.get("daten").getAsString()));
                int n = buf.remaining() / 6;
                int[] pos = new int[n];
                int[] type = new int[n];
                for (int i = 0; i < n; i++) {
                    pos[i] = buf.getInt();
                    type[i] = Math.min(buf.getShort() & 0xFFFF, pal.length - 1);
                }
                Base b = new Base(o.get("nr").getAsInt(), o.get("dim").getAsString(), o.get("x").getAsInt(),
                        o.get("y").getAsInt(), o.get("z").getAsInt(), o.get("breite").getAsInt(),
                        o.get("hoehe").getAsInt(), o.get("laenge").getAsInt(), o.get("zuerst").getAsLong(),
                        o.get("zuletzt").getAsLong(), pal, pos, type);
                if (b.n() == 0 || pal.length == 0) continue;
                bases.add(b);
                nextId = Math.max(nextId, b.id + 1);
            }
        } catch (java.io.IOException | RuntimeException e) {
            Safe.report("Basen-Vergleich", e);
            // kaputte Datei beiseitelegen, damit sie nicht ueberschrieben wird; mit leerem Archiv weiter
            bases.clear();
            nextId = 1;
            try {
                Files.move(f, f.resolveSibling(f.getFileName() + ".kaputt-" + System.currentTimeMillis()));
            } catch (java.io.IOException | RuntimeException ignored) {
                // dann bleibt sie eben liegen
            }
        }
    }

    /** Im Hintergrund speichern (die Bauwerke sind unveraenderlich, die Liste wird kopiert). */
    private static void save() {
        dirty = false;
        if (server == null) return;
        List<Base> copy = new ArrayList<>(bases);
        int next = nextId;
        String srv = server;
        WORKER.execute(() -> {
            try {
                write(srv, copy, next);
            } catch (java.io.IOException | RuntimeException e) {
                Safe.report("Basen-Vergleich", e);
            }
        });
    }

    /** Minecraft wird beendet: sofort speichern. */
    static void stopping() {
        if (autoDue != 0) autoSave(true);
        if (!dirty || server == null) return;
        dirty = false;
        try {
            write(server, new ArrayList<>(bases), nextId);
        } catch (java.io.IOException | RuntimeException e) {
            Safe.report("Basen-Vergleich", e);
        }
    }

    private static void write(String srv, List<Base> list, int next) throws java.io.IOException {
        JsonObject root = new JsonObject();
        root.addProperty("server", srv);
        root.addProperty("naechste_nr", next);
        JsonArray arr = new JsonArray();
        for (Base b : list) {
            JsonObject o = new JsonObject();
            o.addProperty("nr", b.id);
            o.addProperty("dim", b.dim);
            o.addProperty("x", b.x);
            o.addProperty("y", b.y);
            o.addProperty("z", b.z);
            o.addProperty("breite", b.sx);
            o.addProperty("hoehe", b.sy);
            o.addProperty("laenge", b.sz);
            o.addProperty("zuerst", b.first);
            o.addProperty("zuletzt", b.last);
            JsonArray pa = new JsonArray();
            for (String s : b.palette) pa.add(s);
            o.add("palette", pa);
            ByteBuffer buf = ByteBuffer.allocate(b.n() * 6); // je Block 4 Byte Position und 2 Byte Sorte
            for (int i = 0; i < b.n(); i++) {
                buf.putInt(b.pos[i]);
                buf.putShort((short) b.type[i]);
            }
            o.addProperty("daten", Base64.getEncoder().encodeToString(buf.array()));
            arr.add(o);
        }
        root.add("bauwerke", arr);
        String text = new Gson().toJson(root);
        synchronized (ARCHIVE_LOCK) {
            Files.createDirectories(archive());
            Path f = archive().resolve(safe(srv) + ".json");
            Path tmp = Files.createTempFile(archive(), "basen", ".tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.io.IOException e) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /** Knopf: Archiv dieses Servers leeren. */
    private static void clearArchive() {
        bases.clear();
        nextId = 1;
        notified.clear();
        hits = new ArrayList<>();
        jobs.clear();
        rejected.clear();
        lastCenter = null;
        lastAt = 0;
        dirty = true;
        dirtyAt = 0; // gleich speichern
        markAuto();
    }

    // =====================================================================================
    // Anzeige: Rahmen um die erfassten Bauwerke
    // =====================================================================================

    private static final int C_EXACT = 0xFFFF5A5A;    // Duplikat: rot
    private static final int C_COPY = 0xFFFFA24D;     // Kopie: orange
    private static final int C_ORIGINAL = 0xFF5AE07A; // Original: gruen
    private static final int C_PLAIN = 0xFF5AB4FF;    // ohne Treffer: blau

    static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (!BaseFinder.cmp || !BaseFinder.cmpBoxes || mc.player == null || mc.level == null || mc.gui.hud.isHidden()
                || bases.isEmpty()) {
            return;
        }
        float oldAlpha = Ui.alpha;
        Ui.alpha = 1f;
        try {
            if (Render3D.begin(mc, delta.getGameTimeDeltaPartialTick(true))) drawBoxes(g, mc);
        } finally {
            Ui.alpha = oldAlpha;
        }
    }

    private static void drawBoxes(GuiGraphicsExtractor g, Minecraft mc) {
        String dim = mc.level.dimension().identifier().getPath();
        Map<Integer, Hit> asCopy = new HashMap<>();
        Set<Integer> asOriginal = new HashSet<>();
        for (Hit h : hits) {
            asCopy.putIfAbsent(h.copy().id, h);
            asOriginal.add(h.original().id);
        }
        Vec3 eye = mc.player.getEyePosition();
        int drawn = 0;
        for (Base b : bases) {
            if (drawn >= 40 || !b.dim.equals(dim)) continue;
            double cx = b.x + b.sx / 2.0;
            double cy = b.y + b.sy / 2.0;
            double cz = b.z + b.sz / 2.0;
            if (eye.distanceToSqr(cx, cy, cz) > 224.0 * 224.0) continue;
            Hit h = asCopy.get(b.id);
            int color = h != null ? (h.exact() ? C_EXACT : C_COPY) : asOriginal.contains(b.id) ? C_ORIGINAL : C_PLAIN;
            Render3D.wire(g, new AABB(b.x, b.y, b.z, b.x + b.sx, b.y + b.sy, b.z + b.sz), color);
            String label = h != null ? title(h) : asOriginal.contains(b.id) ? "#" + b.id + " " + Lang.t("Original")
                    : "#" + b.id;
            Render3D.label(g, mc, new Vec3(cx, b.y + b.sy + 0.6, cz), label, color, 0);
            drawn++;
        }
    }

    // =====================================================================================
    // Menue
    // =====================================================================================

    /** Wegpunkt setzen (gleichnamigen ersetzen). */
    private static void addWaypoint(String name, Shape s) {
        String entry = name.replaceAll("[,;]", " ") + "," + (s.x + s.sx / 2) + "," + (s.y + s.sy) + ","
                + (s.z + s.sz / 2) + "," + s.dim;
        StringBuilder list = new StringBuilder();
        if (RenderMods.waypointList != null && !RenderMods.waypointList.isEmpty()) {
            for (String e : RenderMods.waypointList.split(";")) {
                if (e.isBlank() || e.startsWith(name + ",")) continue;
                if (list.length() > 0) list.append(';');
                list.append(e);
            }
        }
        if (list.length() > 0) list.append(';');
        list.append(entry);
        RenderMods.waypointList = list.toString();
        RenderMods.waypoints = true;
    }

    static String status() {
        if (server == null) return Lang.t("Nicht im Spiel.");
        String s = fill(Lang.t("Im Archiv: # Bauwerke"), bases.size());
        if (!BaseFinder.cmp) return s + " \u00b7 " + Lang.t("Erfassen ist aus.");
        s += " \u00b7 " + fill(Lang.t("Durchsucht: # von # Chunks"), SCAN.scannedChunks(), SCAN.loadedChunks());
        s += " \u00b7 " + fill(Lang.t("hier: # erfasst"), roundArchived);
        if (roundEdge > 0) s += ", " + fill(Lang.t("# noch nicht ganz in Reichweite"), roundEdge);
        if (roundNatural > 0) s += ", " + fill(Lang.t("# ohne Spieler-Blöcke"), roundNatural);
        return s;
    }

    static String resultNote() {
        if (comparing) return fill(Lang.t("Vergleicht gerade (# %)."), progress);
        if (lastAt == 0) return hits.isEmpty() ? Lang.t("Noch nicht verglichen.")
                : fill(Lang.t("Noch nicht alle verglichen, bisher # Treffer bei neuen Bauwerken."), hits.size());
        long min = (System.currentTimeMillis() - lastAt) / 60_000L;
        return fill(Lang.t("Zuletzt vor # min: # Bauwerke verglichen, # Treffer."), min, lastCount, hits.size());
    }

    static Screen screen(Screen parent) {
        return new ModuleScreen(parent, "Basen-Vergleich", f -> {
            open = new WeakReference<>(f);
            f.description("Merkt sich Bauwerke (Basen) in deiner Nähe und vergleicht alle miteinander, auch längst "
                    + "verlassene. Was einem anderen mindestens zum Schwellenwert gleicht, ist eine wahrscheinliche "
                    + "Kopie, ab 97 % ein Duplikat. Neue Basen und Treffer werden auf Wunsch automatisch als JSON und "
                    + "CSV in einen eigenen Ordner gespeichert.");
            f.section("Erfassen");
            f.slider("Reichweite (Chunks)", 2, 32, () -> BaseFinder.cmpRange, v -> BaseFinder.cmpRange = v, 6);
            f.slider("Mindestgröße (Bau-Blöcke)", 20, 5000, () -> BaseFinder.cmpMinBlocks,
                    v -> BaseFinder.cmpMinBlocks = v, 60);
            f.toggle("Nur Spieler-Bauten", () -> BaseFinder.cmpPlayerOnly, v -> BaseFinder.cmpPlayerOnly = v, true);
            f.note("Nur Spieler-Bauten: nur Bauwerke mit mindestens einem Block, der nie von selbst entsteht "
                    + "(Trichter, Shulker-Kiste, Ender-Truhe, Zaubertisch, Amboss, Leuchtfeuer, Beton, Quarz, "
                    + "Beobachter, Komparator und ähnliche). Aus: auch Dörfer, Minenschächte und andere Bauwerke der "
                    + "Welt. Deren Häuser sind untereinander oft gleich und würden als Kopien gemeldet.");
            f.note("Als Bau-Blöcke zählen Bretter, Stufen, Treppen, Glas, Wolle, Beton, Ziegel, Bruchstein, Kisten, "
                    + "Öfen, Betten, Fackeln, Laternen, Zäune, Türen, Schienen und ähnliche, aber nicht Erde, Stein "
                    + "und Baumstämme. Was nur ein paar Blöcke auseinanderliegt, gehört zu einem Bauwerk. Erfasst wird "
                    + "es, sobald es ganz in der Reichweite liegt.");
            f.note(BaseCompare::status);
            boolean confirm = System.currentTimeMillis() < confirmUntil;
            f.wideButton(confirm ? "Wirklich leeren? Nochmal klicken" : "Archiv dieses Servers leeren", false, () -> {
                if (System.currentTimeMillis() < confirmUntil) {
                    clearArchive();
                    confirmUntil = 0;
                } else {
                    confirmUntil = System.currentTimeMillis() + 5000L;
                }
                f.refresh();
            }, true);

            f.section("Vergleich");
            f.slider("Schwellenwert (%)", 60, 100, () -> BaseFinder.cmpThreshold, v -> BaseFinder.cmpThreshold = v, 85);
            f.toggle("Gedrehte und gespiegelte Kopien erkennen", () -> BaseFinder.cmpRotate,
                    v -> BaseFinder.cmpRotate = v, true);
            f.toggle("Neue Kopien im Chat melden", () -> BaseFinder.cmpNotify, v -> BaseFinder.cmpNotify = v, true);
            f.wideButton("Jetzt alle vergleichen und exportieren", true, () -> {
                compare(true);
                f.refresh();
            }, true);
            f.note("So wird gerechnet: 50 % Positionen (die beiden Bauwerke werden aufeinandergelegt, auch gedreht, "
                    + "gespiegelt und verschoben, und es zählt, wie viele Blöcke an derselben Stelle dieselbe Sorte "
                    + "haben), 35 % Bauteile (welche Blöcke in welcher Menge) und 15 % Form (Breite, Länge, Höhe, "
                    + "Anzahl). Ab dem Schwellenwert ist das später erfasste eine Kopie des früher erfassten "
                    + "(Original), ab 97 % ein Duplikat. 80 bis 90 % ist sinnvoll: tiefer meldet auch nur ähnliche "
                    + "Häuser, höher nur fast genaue Kopien.");
            f.note(BaseCompare::resultNote);

            f.section("Export");
            f.text("Zielordner", () -> BaseFinder.cmpFolder, v -> BaseFinder.cmpFolder = v, DEF_FOLDER, 200,
                    () -> DEF_FOLDER);
            f.toggle("Auch CSV (für Excel)", () -> BaseFinder.cmpCsv, v -> BaseFinder.cmpCsv = v, true);
            f.toggle("Neue Basen automatisch speichern", () -> BaseFinder.cmpAutoSave, v -> {
                BaseFinder.cmpAutoSave = v;
                if (v) markAuto();
            }, true);
            f.note(BaseCompare::autoStatus);
            f.note(() -> Lang.t("Ordner:") + " " + folder());
            f.note("Automatisch: Sobald eine neue Base erfasst wird oder ein neuer Treffer dazukommt, werden "
                    + "basen_SERVER.json (alle Bauwerke mit Status) und duplikate_SERVER.json (die Treffer) gleich neu "
                    + "geschrieben, mit CSV auch als .csv. Diese Dateien sind immer auf dem neuesten Stand. Der Knopf "
                    + "„Jetzt alle vergleichen und exportieren“ legt zusätzlich dieselben Dateien mit Datum und Uhrzeit "
                    + "im Namen an, die nie überschrieben werden.");
            f.note("Ein Name wie export_duplikate liegt im Minecraft-Ordner, ein ganzer Pfad (z.B. C:\\Basen) geht "
                    + "auch.");
            f.wideButton("Ordner öffnen", false, () -> {
                try {
                    Files.createDirectories(folder());
                    com.mojang.blaze3d.Blaze3D.openPath(folder());
                } catch (java.io.IOException | RuntimeException e) {
                    Safe.report("Basen-Vergleich", e);
                }
            }, true);
            if (!lastFiles.isEmpty()) f.note(() -> Lang.t("Zuletzt gespeichert:") + " " + lastFiles);

            f.section("Anzeige");
            f.toggle("Rahmen um die Bauwerke", () -> BaseFinder.cmpBoxes, v -> BaseFinder.cmpBoxes = v, true);
            f.note("Rot = Duplikat, orange = Kopie, grün = Original, blau = ohne Treffer. Über jedem Rahmen steht "
                    + "die Nummer.");

            f.section("Treffer");
            List<Hit> list = hits;
            if (list.isEmpty()) {
                f.note(comparing ? "Vergleicht gerade." : lastAt == 0
                        ? "Noch nicht verglichen: oben auf „Jetzt alle vergleichen und exportieren“ klicken."
                        : "Keine wahrscheinlichen Kopien oder Duplikate.");
            }
            for (int i = 0; i < Math.min(30, list.size()); i++) {
                Hit h = list.get(i);
                f.nameRow(title(h), h.exact() ? C_EXACT : C_COPY, "Wegpunkte", () -> {
                    addWaypoint(Lang.t("Kopie") + " #" + h.copy().id, h.copy());
                    addWaypoint(Lang.t("Original") + " #" + h.original().id, h.original());
                });
                String turned = turnText(h.score());
                f.note(Lang.t("Kopie bei") + " " + where(h.copy()) + " (" + h.copy().dim + ") \u00b7 "
                        + Lang.t("Original bei") + " " + where(h.original()) + " (" + h.original().dim + ") \u00b7 "
                        + Lang.t("Positionen") + " " + pct(h.score().pos()) + " \u00b7 " + Lang.t("Bauteile") + " "
                        + pct(h.score().parts()) + " \u00b7 " + Lang.t("Form") + " " + pct(h.score().form())
                        + (turned.isEmpty() ? "" : " \u00b7 " + turned));
            }
            if (list.size() > 30) f.note(fill(Lang.t("und # weitere (in der Export-Datei)"), list.size() - 30));
            f.footer(() -> BaseFinder.cmp, v -> BaseFinder.cmp = v);
        });
    }
}
