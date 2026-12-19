package de.test;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Wegsuche wie bei Baritone (A*), ohne Minecraft-Klassen - dadurch auch ausserhalb des Spiels
 * testbar. Ein Knoten ist die Position der Fuesse. Bewegungen haben Kosten in Ticks; Abbauen und
 * Bauen sind teure Notloesungen, damit der Weg lieber aussen herum, ueber Stufen und durch Luecken
 * fuehrt, als sich durchzugraben.
 * <p>Die Suche laeuft in Haeppchen ({@link Search#step}), damit das Spiel nie haengt. Ist das Ziel zu
 * weit weg, liefert sie einen Teilweg bis zum naechstgelegenen Punkt; von dort wird weitergeplant.
 */
final class Pathfinder {
    private Pathfinder() {
    }

    // ---------- Welt (wird im Spiel aus den Bloecken gelesen, im Test aus einem Raster) ----------

    /** Block wurde nicht geladen (oder liegt ausserhalb der Welt). */
    static final int UNLOADED = 1;
    /** Kein Hindernis: Luft, Gras, Blumen, Fackeln ... */
    static final int PASS = 2;
    /** Wasser ohne festen Block. */
    static final int WATER = 4;
    /** Man kann darauf stehen (Oberkante zwischen halber und voller Hoehe). */
    static final int STAND = 8;
    /** Gefaehrlich zum Hineinlaufen: Lava, Feuer, Kaktus, Beerenstrauch, Spinnennetz, Pulverschnee. */
    static final int AVOID = 16;
    /** Gefaehrlich zum Draufstellen: Magma, Lagerfeuer. */
    static final int AVOID_FLOOR = 32;
    /** Darf abgebaut werden. */
    static final int BREAKABLE = 64;
    /** Faellt herunter, wenn darunter Platz ist (Sand, Kies). */
    static final int FALLING = 128;
    /** Enthaelt Fluessigkeit (Wasser oder Lava, auch in Bloecken). */
    static final int FLUID = 256;
    /** Lava (Quelle oder fliessend). */
    static final int LAVA = 512;
    /** Selbst gesetzt (Saeule, Bruecke): bleibt stehen - nur zum Runtergraben von der eigenen Saeule darf er weg. */
    static final int OWN = 1024;

    interface World {
        int cell(int x, int y, int z);

        /** Kann in der Naehe von (x,y,z) ueberhaupt Lava sein? false = sicher nicht (dann spart lavaRisk alles). */
        default boolean lavaPossible(int x, int y, int z) {
            return true;
        }

        /** Geschaetzte Ticks zum Abbauen mit dem besten Werkzeug (nur fuer BREAKABLE gefragt). */
        double breakTicks(int x, int y, int z);
    }

    // ---------- Einstellungen ----------

    static final class Options {
        /** Ziel ist ein Block zum Abbauen: man muss direkt daneben (Fuesse oder Kopf), darauf oder darunter stehen. */
        boolean mineGoal = false;
        /** Genau auf dem Zielfeld ankommen (nicht nur daneben). */
        boolean exactGoal = false;
        boolean allowBreak = true;
        boolean allowPlace = true;
        boolean placeAvailable = true; // Baubloecke in der Hotbar
        boolean allowParkour = true;
        int maxFall = 3;
        /** Grundkosten fuer einen abgebauten Block (Ticks); hoch = lieber aussen herum. */
        double breakPenalty = 40.0;
        int maxNodes = 60_000;
        /** Kanten, die beim Abfahren gescheitert sind (werden gemieden). */
        Set<Long> blockedEdges = Collections.emptySet();
    }

    // ---------- Kosten (in Ticks) ----------

    static final double INF = 1e9;
    static final double WALK = 20.0 / 4.317;        // 4.63 Ticks je Block
    static final double DIAG = WALK * Math.sqrt(2);
    static final double JUMP = 2.5;
    static final double WATER_EXTRA = WALK * 1.5;
    static final double PLACE = 20.0;
    static final double PILLAR = 30.0;
    /** Maximale Fallhoehe, wenn unten Wasser ist (Wasser faengt den Fall ab). */
    static final int MAX_WATER_FALL = 23;
    /** Zuschlag fuer einen Stand direkt neben Lava (ein Rutscher waere toedlich): lieber mit Abstand vorbei. */
    static final double LAVA_SIDE = WALK * 4;
    /** Lava nur schraeg daneben. */
    static final double LAVA_CORNER = WALK * 1.5;

    /**
     * Ist der Knoten (Fuesse bei x,y,z) am Ziel? Normal: auf dem Zielfeld oder direkt daneben, hoechstens
     * einen Block hoeher/tiefer. mineGoal: der Zielblock beruehrt das Feld der Fuesse oder des Kopfes -
     * dann hat er sicher eine freie Seite zum Spieler und ist in Reichweite. (Nicht darauf stehen: sonst
     * baut man sich den Boden unter den Fuessen weg.)
     */
    static boolean atGoal(int x, int y, int z, int gx, int gy, int gz, boolean mineGoal) {
        int dx = x - gx;
        int dy = y - gy;
        int dz = z - gz;
        if (!mineGoal) return dx * dx + dz * dz <= 1 && Math.abs(dy) <= 1;
        int side = Math.abs(dx) + Math.abs(dz);
        if (side == 1) return dy == 0 || dy == -1;    // neben Fuessen oder Kopf
        if (side == 0) return dy == -2;               // direkt darunter (Block ueber dem Kopf)
        return false;
    }

    /** Wie oben; exact = genau auf dem Zielfeld stehen. */
    static boolean atGoal(int x, int y, int z, int gx, int gy, int gz, boolean mineGoal, boolean exact) {
        if (exact && !mineGoal) return x == gx && y == gy && z == gz;
        return atGoal(x, y, z, gx, gy, gz, mineGoal);
    }

    static double fallCost(int n) {
        return n <= 0 ? 0 : 1.0 + 2.5 * n;
    }

    // ---------- Bewegungen ----------

    enum Move {
        WALK, DIAGONAL, ASCEND, DESCEND, FALL, PARKOUR, PILLAR, DOWN
    }

    /** Ein Schritt des Wegs: von (fx,fy,fz) nach (tx,ty,tz), dazu abzubauende/zu setzende Bloecke. */
    static final class Step {
        final int fx, fy, fz, tx, ty, tz;
        final Move move;
        /** Abzubauende Bloecke {x,y,z}, von oben nach unten. */
        final List<int[]> breaks = new ArrayList<>();
        /** Zu setzender Block {x,y,z} (Bruecke) oder null. */
        int[] place;

        Step(int fx, int fy, int fz, int tx, int ty, int tz, Move move) {
            this.fx = fx;
            this.fy = fy;
            this.fz = fz;
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
            this.move = move;
        }

        boolean hasActions() {
            return !breaks.isEmpty() || place != null || move == Move.PILLAR || move == Move.DOWN;
        }

        @Override
        public String toString() {
            return move + " " + fx + "," + fy + "," + fz + " -> " + tx + "," + ty + "," + tz
                    + (breaks.isEmpty() ? "" : " break" + breaks.size()) + (place == null ? "" : " place");
        }
    }

    static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    static long edgeKey(int fx, int fy, int fz, int tx, int ty, int tz) {
        return key(fx, fy, fz) * 31 + key(tx, ty, tz);
    }

    private static final int[][] CARDINAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONALS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    /**
     * Bewertet alle Schritte, die von einem Knoten aus moeglich sind. out bekommt die Ziele und
     * Kosten; mit detail != null werden fuer genau einen Schritt die Aktionen eingetragen.
     */
    static final class Mover {
        final World w;
        final Options o;
        /** Abbauen aus dem Wasser heraus dauert viel laenger. */
        private double breakFactor = 1.0;

        Mover(World w, Options o) {
            this.w = w;
            this.o = o;
        }

        private final Long2DoubleOpenHashMap lavaCache = new Long2DoubleOpenHashMap();

        {
            lavaCache.defaultReturnValue(-1.0);
        }

        /** Lava (auch fliessend) in dieser Zelle? */
        boolean lava(int x, int y, int z) {
            int c = w.cell(x, y, z);
            return (c & LAVA) != 0 || (c & AVOID) != 0 && (c & FLUID) != 0;
        }

        /**
         * Zuschlag fuer einen Stand mit den Fuessen bei (x,y,z) neben Lava: auf gleicher Hoehe, am Kopf, eine
         * Stufe tiefer oder in einem Loch daneben. 0 = keine Lava nah.
         */
        double lavaRisk(int x, int y, int z) {
            if (!w.lavaPossible(x, y, z)) return 0; // in der ganzen Gegend keine Lava: nichts zu pruefen
            long k = key(x, y, z);
            double cached = lavaCache.get(k);
            if (cached >= 0) return cached;
            double risk = 0;
            for (int[] d : CARDINAL) {
                int nx = x + d[0];
                int nz = z + d[1];
                boolean hole = has(nx, y - 1, nz, PASS)
                        && (lava(nx, y - 2, nz) || has(nx, y - 2, nz, PASS) && lava(nx, y - 3, nz));
                if (lava(nx, y, nz) || lava(nx, y + 1, nz) || lava(nx, y - 1, nz) || hole) {
                    risk = LAVA_SIDE;
                    break;
                }
            }
            if (risk == 0) {
                for (int[] d : DIAGONALS) {
                    if (lava(x + d[0], y, z + d[1]) || lava(x + d[0], y - 1, z + d[1])) {
                        risk = LAVA_CORNER;
                        break;
                    }
                }
            }
            lavaCache.put(k, risk);
            return risk;
        }

        private boolean has(int x, int y, int z, int flag) {
            return (w.cell(x, y, z) & flag) != 0;
        }

        /** Kann man bei (x,y,z) stehen? Fester Block darunter - oder an der Wasseroberflaeche schwimmen. */
        boolean floor(int x, int y, int z) {
            int c = w.cell(x, y - 1, z);
            if ((c & STAND) != 0 && (c & (AVOID_FLOOR | AVOID | UNLOADED)) == 0) return true;
            return swim(x, y, z);
        }

        /** Fester Boden (nicht nur schwimmend): nur davon aus kann man bauen und springen. */
        boolean solidFloor(int x, int y, int z) {
            int c = w.cell(x, y - 1, z);
            return (c & STAND) != 0 && (c & (AVOID_FLOOR | AVOID | UNLOADED)) == 0;
        }

        /** Schwimmen an der Oberflaeche: Fuesse im Wasser, Kopf in der Luft. */
        boolean swim(int x, int y, int z) {
            return (w.cell(x, y, z) & WATER) != 0 && (w.cell(x, y + 1, z) & PASS) != 0;
        }

        /** Laesst sich ein Block abbauen, ohne Fluessigkeit oder fallenden Sand freizulegen? */
        boolean canBreak(int x, int y, int z) {
            if (!o.allowBreak) return false;
            int c = w.cell(x, y, z);
            if ((c & BREAKABLE) == 0 || (c & (AVOID | UNLOADED)) != 0) return false;
            if (has(x, y + 1, z, FALLING | FLUID)) return false;
            return !has(x + 1, y, z, FLUID) && !has(x - 1, y, z, FLUID)
                    && !has(x, y, z + 1, FLUID) && !has(x, y, z - 1, FLUID);
        }

        /** Selbst gesetzter Block unter den Fuessen (eigene Saeule): zum Runtergraben darf er weg. */
        boolean canBreakOwn(int x, int y, int z) {
            if (!o.allowBreak) return false;
            int c = w.cell(x, y, z);
            if ((c & OWN) == 0 || (c & (AVOID | UNLOADED)) != 0) return false;
            if (has(x, y + 1, z, FALLING | FLUID)) return false;
            return !has(x + 1, y, z, FLUID) && !has(x - 1, y, z, FLUID)
                    && !has(x, y, z + 1, FLUID) && !has(x, y, z - 1, FLUID);
        }

        double breakCost(int x, int y, int z) {
            return o.breakPenalty + w.breakTicks(x, y, z) * breakFactor;
        }

        /**
         * Kosten, um durch einen Block zu gehen (0 = frei). feet: Fusshoehe (dort ist Wasser erlaubt).
         * breaks != null: abzubauenden Block eintragen.
         */
        double clear(int x, int y, int z, boolean feet, boolean mayBreak, List<int[]> breaks) {
            int c = w.cell(x, y, z);
            if ((c & (UNLOADED | AVOID)) != 0) return INF;
            if ((c & PASS) != 0) return 0;
            if ((c & WATER) != 0) return feet ? WATER_EXTRA : INF;
            if (mayBreak && canBreak(x, y, z)) {
                if (breaks != null) breaks.add(new int[] {x, y, z});
                return breakCost(x, y, z);
            }
            return INF;
        }

        /** Nur frei (ohne Abbauen), Wasser auf Fusshoehe erlaubt. */
        boolean open(int x, int y, int z, boolean feet) {
            int c = w.cell(x, y, z);
            if ((c & (UNLOADED | AVOID)) != 0) return false;
            return (c & PASS) != 0 || (feet && (c & WATER) != 0);
        }

        interface Sink {
            void add(int x, int y, int z, Move m, double cost);
        }

        /**
         * Alle Nachbarn eines Knotens. ownFloor: Boden unter dem Knoten ist fest (auch wenn er erst
         * gesetzt wird, z.B. nach einer Saeule).
         */
        void neighbours(int x, int y, int z, boolean ownFloor, Sink sink) {
            // neben Lava: Zuschlag (lieber mit Abstand vorbei), dorthin keine Spruenge und keine tiefen Faelle
            Sink out = (tx, ty, tz, m, cost) -> {
                double r = lavaRisk(tx, ty, tz);
                if (r > 0 && (m == Move.PARKOUR || m == Move.FALL && y - ty >= 2)) return;
                sink.add(tx, ty, tz, m, cost + r);
            };
            boolean inWater = has(x, y, z, WATER);
            breakFactor = inWater ? 5.0 : 1.0;
            for (int[] d : CARDINAL) {
                int dx = d[0];
                int dz = d[1];
                int tx = x + dx;
                int tz = z + dz;
                // geradeaus
                double c = walk(x, y, z, dx, dz, ownFloor, null);
                if (c < INF) out.add(tx, y, tz, Move.WALK, c);
                // eine Stufe hoch
                c = ascend(x, y, z, dx, dz, null);
                if (c < INF) out.add(tx, y + 1, tz, Move.ASCEND, c);
                // eine Stufe runter mit Abbauen (ohne Abbauen deckt FALL das ab)
                c = descendBreak(x, y, z, dx, dz, null);
                if (c < INF) out.add(tx, y - 1, tz, Move.DESCEND, c);
                // herunterfallen
                int n = fallDepth(x, y, z, dx, dz);
                if (n > 0) out.add(tx, y - n, tz, Move.FALL, WALK + fallCost(n) + (inWater ? WATER_EXTRA : 0));
                // ueber eine Luecke springen
                if (o.allowParkour && !inWater && ownFloor) {
                    for (int gap = 1; gap <= 2; gap++) {
                        c = parkour(x, y, z, dx, dz, gap);
                        if (c < INF) out.add(x + dx * (gap + 1), y, z + dz * (gap + 1), Move.PARKOUR, c);
                    }
                }
            }
            for (int[] d : DIAGONALS) {
                double c = diagonal(x, y, z, d[0], d[1]);
                if (c < INF) out.add(x + d[0], y, z + d[1], Move.DIAGONAL, c);
                int n = fallDepth(x, y, z, d[0], d[1]);
                if (n > 0 && corners(x, y, z, d[0], d[1])) {
                    out.add(x + d[0], y - n, z + d[1], Move.FALL, DIAG + fallCost(n));
                }
            }
            double c = pillar(x, y, z, ownFloor, null);
            if (c < INF) out.add(x, y + 1, z, Move.PILLAR, c);
            c = down(x, y, z, null);
            if (c < INF) out.add(x, y - 1, z, Move.DOWN, c);
        }

        double walk(int x, int y, int z, int dx, int dz, boolean ownFloor, Step detail) {
            int tx = x + dx;
            int tz = z + dz;
            List<int[]> br = detail != null ? detail.breaks : null;
            double cost = WALK;
            cost += clear(tx, y + 1, tz, false, true, br);
            if (cost >= INF) return INF;
            cost += clear(tx, y, tz, true, true, br);
            if (cost >= INF) return INF;
            if (!floor(tx, y, tz)) {
                // Luecke: Bruecke bauen (gegen den eigenen Boden)
                int f = w.cell(tx, y - 1, tz);
                boolean replaceable = (f & (PASS | WATER)) != 0 && (f & (AVOID | UNLOADED)) == 0;
                if (!o.allowPlace || !o.placeAvailable || !ownFloor || !replaceable) return INF;
                // nur wenn darunter nicht gleich die Tiefe/Lava wartet, falls etwas schiefgeht
                if (has(tx, y - 2, tz, AVOID)) return INF;
                if (detail != null) detail.place = new int[] {tx, y - 1, tz};
                cost += PLACE;
            }
            return cost;
        }

        boolean corners(int x, int y, int z, int dx, int dz) {
            return open(x + dx, y, z, true) && open(x + dx, y + 1, z, false)
                    && open(x, y, z + dz, true) && open(x, y + 1, z + dz, false);
        }

        double diagonal(int x, int y, int z, int dx, int dz) {
            int tx = x + dx;
            int tz = z + dz;
            if (!floor(tx, y, tz) || !open(tx, y, tz, true) || !open(tx, y + 1, tz, false)) return INF;
            if (!corners(x, y, z, dx, dz)) return INF;
            return DIAG + (has(tx, y, tz, WATER) ? WATER_EXTRA : 0);
        }

        double ascend(int x, int y, int z, int dx, int dz, Step detail) {
            int tx = x + dx;
            int tz = z + dz;
            int step = w.cell(tx, y, tz);
            if ((step & STAND) == 0 || (step & (AVOID_FLOOR | AVOID | UNLOADED)) != 0) return INF;
            List<int[]> br = detail != null ? detail.breaks : null;
            double cost = WALK + JUMP;
            cost += clear(x, y + 2, z, false, true, br);      // Platz zum Springen ueber dem Kopf
            if (cost >= INF) return INF;
            cost += clear(tx, y + 2, tz, false, true, br);    // Kopf oben
            if (cost >= INF) return INF;
            cost += clear(tx, y + 1, tz, true, true, br);     // Fuesse oben
            return cost;
        }

        double descendBreak(int x, int y, int z, int dx, int dz, Step detail) {
            int tx = x + dx;
            int tz = z + dz;
            if (!o.allowBreak) return INF;
            if (!open(tx, y - 1, tz, true) || !floor(tx, y - 1, tz)) return INF;
            List<int[]> br = new ArrayList<>();
            double cost = WALK + fallCost(1);
            cost += clear(tx, y + 1, tz, false, true, br);
            if (cost >= INF) return INF;
            cost += clear(tx, y, tz, true, true, br);
            if (cost >= INF || br.isEmpty()) return INF; // ohne Abbauen ist es ein normaler Fall
            if (detail != null) detail.breaks.addAll(br);
            return cost;
        }

        /** Wie tief faellt man, wenn man in diese Richtung von der Kante laeuft? 0 = kein Fall. */
        int fallDepth(int x, int y, int z, int dx, int dz) {
            int tx = x + dx;
            int tz = z + dz;
            if (!open(tx, y + 1, tz, false) || !open(tx, y, tz, true)) return 0;
            if (floor(tx, y, tz)) return 0; // kein Fall, normaler Schritt
            int max = Math.max(o.maxFall, MAX_WATER_FALL);
            for (int n = 1; n <= max; n++) {
                int c = w.cell(tx, y - n, tz);
                if ((c & (UNLOADED | AVOID)) != 0) return 0;
                if ((c & (PASS | WATER)) == 0) return 0; // fester Block auf Fusshoehe: das waere kein Fall
                if (n <= o.maxFall ? floor(tx, y - n, tz) : swim(tx, y - n, tz)) return n;
            }
            return 0;
        }

        double parkour(int x, int y, int z, int dx, int dz, int gap) {
            if (!open(x, y + 2, z, false)) return INF;
            for (int i = 1; i <= gap; i++) {
                int mx = x + dx * i;
                int mz = z + dz * i;
                if (!open(mx, y, mz, false) || !open(mx, y + 1, mz, false) || !open(mx, y + 2, mz, false)) return INF;
                if (floor(mx, y, mz)) return INF; // keine Luecke: normal laufen
                // Faellt man doch hinein, muss man sicher unten ankommen
                boolean safe = false;
                for (int n = 1; n <= o.maxFall + 1; n++) {
                    int c = w.cell(mx, y - n, mz);
                    if ((c & (UNLOADED | AVOID)) != 0) return INF;
                    if ((c & STAND) != 0) {
                        safe = (c & AVOID_FLOOR) == 0;
                        break;
                    }
                    if ((c & (PASS | WATER)) == 0) return INF;
                }
                if (!safe) return INF;
            }
            int tx = x + dx * (gap + 1);
            int tz = z + dz * (gap + 1);
            if (!floor(tx, y, tz) || !open(tx, y, tz, false) || !open(tx, y + 1, tz, false)) return INF;
            if (!open(tx, y + 2, tz, false)) return INF;
            return WALK * (gap + 1) + JUMP + gap * 2.0;
        }

        double pillar(int x, int y, int z, boolean ownFloor, Step detail) {
            if (!o.allowPlace || !o.placeAvailable || !ownFloor) return INF;
            if (!has(x, y, z, PASS)) return INF;
            double cost = PILLAR + clear(x, y + 2, z, false, true, detail != null ? detail.breaks : null);
            return cost;
        }

        double down(int x, int y, int z, Step detail) {
            // auch die eigene Saeule: sonst steht er ohne Baubloecke oben fest
            if (!o.allowBreak || !canBreak(x, y - 1, z) && !canBreakOwn(x, y - 1, z)) return INF;
            if (!floor(x, y - 1, z)) return INF; // darunter muss wieder fester Boden kommen
            if (detail != null) detail.breaks.add(new int[] {x, y - 1, z});
            return breakCost(x, y - 1, z) + fallCost(1);
        }

        /** Kosten eines bekannten Schritts neu berechnen (pruefen, ob er noch geht); fuellt die Aktionen. */
        double evaluate(Step s, boolean ownFloor) {
            int dx = Integer.signum(s.tx - s.fx);
            int dz = Integer.signum(s.tz - s.fz);
            breakFactor = has(s.fx, s.fy, s.fz, WATER) ? 5.0 : 1.0;
            s.breaks.clear();
            s.place = null;
            return switch (s.move) {
                case WALK -> walk(s.fx, s.fy, s.fz, dx, dz, ownFloor, s);
                case DIAGONAL -> diagonal(s.fx, s.fy, s.fz, dx, dz);
                case ASCEND -> ascend(s.fx, s.fy, s.fz, dx, dz, s);
                case DESCEND -> descendBreak(s.fx, s.fy, s.fz, dx, dz, s);
                case FALL -> {
                    int n = fallDepth(s.fx, s.fy, s.fz, dx, dz);
                    yield n == s.fy - s.ty && (dx == 0 || dz == 0 || corners(s.fx, s.fy, s.fz, dx, dz))
                            ? WALK + fallCost(n) : INF;
                }
                case PARKOUR -> parkour(s.fx, s.fy, s.fz, dx, dz,
                        Math.max(Math.abs(s.tx - s.fx), Math.abs(s.tz - s.fz)) - 1);
                case PILLAR -> pillar(s.fx, s.fy, s.fz, ownFloor, s);
                case DOWN -> down(s.fx, s.fy, s.fz, s);
            };
        }
    }

    // ---------- Suche ----------

    private static final class Node implements Comparable<Node> {
        final int x, y, z;
        double g;
        double f;
        double h;
        Node parent;
        Move move;
        boolean closed;
        boolean ownFloor; // Boden wird durch den Weg selbst gesetzt (Bruecke/Saeule)

        Node(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public int compareTo(Node o) {
            int c = Double.compare(f, o.f);
            return c != 0 ? c : Double.compare(h, o.h);
        }
    }

    /** Eine laufende Suche; {@link #step} so lange aufrufen, bis sie fertig ist. */
    static final class Search {
        private static final double WEIGHT = 1.25;

        final int sx, sy, sz, gx, gy, gz;
        private final Mover mover;
        private final Options opt;
        private final PriorityQueue<Node> open = new PriorityQueue<>();
        private final Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<>();
        private Node best;
        private int bestAt;
        private int expanded;
        private boolean done;
        private boolean reachedGoal;
        private List<Step> result;

        Search(World w, Options opt, int sx, int sy, int sz, int gx, int gy, int gz, boolean startFloorPlaced) {
            this.mover = new Mover(w, opt);
            this.opt = opt;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.gx = gx;
            this.gy = gy;
            this.gz = gz;
            Node s = new Node(sx, sy, sz);
            s.h = heuristic(sx, sy, sz);
            s.f = s.h * WEIGHT;
            s.ownFloor = startFloorPlaced || mover.solidFloor(sx, sy, sz);
            nodes.put(key(sx, sy, sz), s);
            open.add(s);
            best = s;
        }

        boolean isGoal(int x, int y, int z) {
            return atGoal(x, y, z, gx, gy, gz, opt.mineGoal, opt.exactGoal);
        }

        double heuristic(int x, int y, int z) {
            int dx = Math.abs(x - gx);
            int dz = Math.abs(z - gz);
            int dy = gy - y;
            double horiz = Math.min(dx, dz) * DIAG + Math.abs(dx - dz) * WALK;
            double vert = dy > 0 ? dy * JUMP : -dy * 1.0;
            return horiz + vert;
        }

        boolean done() {
            return done;
        }

        boolean reachedGoal() {
            return reachedGoal;
        }

        List<Step> result() {
            return result;
        }

        int expanded() {
            return expanded;
        }

        /** So viele Knoten wurden untersucht, ohne dem Ziel naeher zu kommen. */
        int sinceBest() {
            return expanded - bestAt;
        }

        /** Bis zu budget Knoten untersuchen. true = fertig (dann result() abfragen; leer = kein Weg). */
        boolean step(int budget) {
            if (done) return true;
            int limit = expanded + budget;
            while (!open.isEmpty() && expanded < limit) {
                Node n = open.poll();
                if (n.closed) continue;
                n.closed = true;
                expanded++;
                if (isGoal(n.x, n.y, n.z)) {
                    finish(n, true);
                    return true;
                }
                if (n.h < best.h || (n.h == best.h && n.g < best.g)) {
                    if (n.h < best.h - 0.5) bestAt = expanded;
                    best = n;
                }
                if (expanded >= opt.maxNodes) break;
                final Node from = n;
                mover.neighbours(n.x, n.y, n.z, n.ownFloor, (x, y, z, m, cost) -> {
                    if (!opt.blockedEdges.isEmpty()
                            && opt.blockedEdges.contains(edgeKey(from.x, from.y, from.z, x, y, z))) return;
                    double g = from.g + cost;
                    long k = key(x, y, z);
                    Node t = nodes.get(k);
                    if (t == null) {
                        t = new Node(x, y, z);
                        t.h = heuristic(x, y, z);
                        nodes.put(k, t);
                    } else if (t.closed || g >= t.g) {
                        return;
                    }
                    t.g = g;
                    t.f = g + t.h * WEIGHT;
                    t.parent = from;
                    t.move = m;
                    // Saeule und Bruecke setzen den Boden selbst; schwimmend gibt es keinen festen Boden
                    t.ownFloor = m == Move.PILLAR || (m == Move.WALK && !mover.floor(x, y, z))
                            || mover.solidFloor(x, y, z);
                    open.add(t);
                });
            }
            if (open.isEmpty() || expanded >= opt.maxNodes) {
                giveUp();
                return true;
            }
            return false;
        }

        /** Suche jetzt beenden (Zeit um): bester Teilweg oder leer. Gibt immer true zurueck. */
        boolean finishNow() {
            if (!done) giveUp();
            return true;
        }

        /** Ziel nicht erreicht: Teilweg zum naechstgelegenen Punkt (falls er wirklich naeher ist). */
        private void giveUp() {
            Node start = nodes.get(key(sx, sy, sz));
            if (best != start && best.h < start.h - WALK * 2) {
                finish(best, false);
            } else {
                result = new ArrayList<>();
                done = true;
            }
        }

        private void finish(Node end, boolean goal) {
            List<Step> steps = new ArrayList<>();
            for (Node n = end; n.parent != null; n = n.parent) {
                Node p = n.parent;
                Step s = new Step(p.x, p.y, p.z, n.x, n.y, n.z, n.move);
                mover.evaluate(s, p.ownFloor); // Aktionen (Abbauen/Bauen) eintragen
                steps.add(s);
            }
            Collections.reverse(steps);
            result = steps;
            reachedGoal = goal;
            done = true;
        }
    }
}

/**
 * Liest die Bloecke der Welt fuer die Wegsuche und merkt sich jeden Block fuer die Dauer einer Suche.
 * Uebersetzt Minecraft-Bloecke in die einfachen Eigenschaften von {@link Pathfinder}.
 */
final class PathWorld implements Pathfinder.World {
    /** Dauert das Abbauen laenger (in Ticks), gilt der Block als nicht abbaubar (z.B. Obsidian ohne Diamant). */
    private static final double MAX_BREAK_TICKS = 400.0;

    private static Set<Block> danger;
    private static Set<Block> hotFloor;

    private final Long2IntOpenHashMap cache = new Long2IntOpenHashMap();
    /** Chunks, die bei dieser Suche nicht geladen waren: bleiben fuer die ganze Suche "ungeladen". */
    private final LongOpenHashSet unloadedChunks = new LongOpenHashSet();
    /** Je Abschnitt (16x16x16): 1 = sicher ohne Lava, 2 = vielleicht mit (0 = noch nicht nachgesehen). */
    private final Long2ByteOpenHashMap lavaSections = new Long2ByteOpenHashMap();

    {
        cache.defaultReturnValue(-1);
    }
    private final IdentityHashMap<BlockState, Double> times = new IdentityHashMap<>();
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private Level level;
    private LocalPlayer player;
    private int refY;
    /** Die Suche ist an ungeladene Chunks gestossen (Ziel evtl. erst spaeter erreichbar). */
    boolean sawUnloaded;

    PathWorld(Level level, LocalPlayer player) {
        reset(level, player);
    }

    /** Fuer eine neue Suche bzw. einen neuen Tick: alles vergessen. */
    void reset(Level level, LocalPlayer player) {
        this.level = level;
        this.player = player;
        this.refY = player != null ? (int) Math.floor(player.getY()) : 0;
        cache.clear();
        unloadedChunks.clear();
        lavaSections.clear();
        times.clear();
        sawUnloaded = false;
    }

    /** Hoehe, um die herum gesucht wird (Void-Luft weit darueber/darunter ist der Weltrand, kein Chunk). */
    void setRefY(int y) {
        refY = y;
    }

    private static void initSets() {
        if (danger != null) return;
        danger = Set.of(Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.CACTUS, Blocks.SWEET_BERRY_BUSH, Blocks.COBWEB,
                Blocks.POWDER_SNOW, Blocks.WITHER_ROSE, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE,
                Blocks.LAVA_CAULDRON, Blocks.BUBBLE_COLUMN, Blocks.NETHER_PORTAL, Blocks.END_PORTAL,
                Blocks.END_GATEWAY, Blocks.TRIPWIRE);
        hotFloor = Set.of(Blocks.MAGMA_BLOCK, Blocks.POINTED_DRIPSTONE);
    }

    @Override
    public int cell(int x, int y, int z) {
        // Waehrend der Suche laedt das Spiel weiter Chunks nach. Damit die Suche ein stimmiges Bild
        // hat, bleibt ein Chunk, der einmal als ungeladen gesehen wurde, fuer diese Suche ungeladen.
        long chunk = ((long) (x >> 4) << 32) ^ ((z >> 4) & 0xFFFFFFFFL);
        if (!unloadedChunks.isEmpty() && unloadedChunks.contains(chunk)) {
            sawUnloaded = true;
            return Pathfinder.UNLOADED;
        }
        long k = Pathfinder.key(x, y, z);
        int c = cache.get(k);
        if (c < 0) {
            c = compute(x, y, z);
            cache.put(k, c);
        }
        if ((c & Pathfinder.UNLOADED) != 0) {
            sawUnloaded = true;
            if (Math.abs(y - refY) <= 48) unloadedChunks.add(chunk);
        }
        return c;
    }

    @Override
    public boolean lavaPossible(int x, int y, int z) {
        for (int sx = (x - 1) >> 4; sx <= (x + 1) >> 4; sx++) {
            for (int sz = (z - 1) >> 4; sz <= (z + 1) >> 4; sz++) {
                for (int sy = (y - 3) >> 4; sy <= (y + 1) >> 4; sy++) {
                    if (sectionMayHaveLava(sx, sy, sz)) return true;
                }
            }
        }
        return false;
    }

    /** Laut Palette des Abschnitts vielleicht Lava (oder ein gefaehrlicher Fluessigkeitsblock) darin? */
    private boolean sectionMayHaveLava(int sx, int sy, int sz) {
        long k = net.minecraft.core.SectionPos.asLong(sx, sy, sz);
        byte v = lavaSections.get(k);
        if (v == 0) {
            v = sectionLava(sx, sy, sz) ? (byte) 2 : (byte) 1;
            lavaSections.put(k, v);
        }
        return v == 2;
    }

    private boolean sectionLava(int sx, int sy, int sz) {
        if (level == null) return true;
        var ch = level.getChunkSource().getChunk(sx, sz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
        if (ch == null) return true; // nicht geladen: lieber genau pruefen
        int idx = ch.getSectionIndexFromSectionY(sy);
        var secs = ch.getSections();
        if (idx < 0 || idx >= secs.length) return false; // ausserhalb der Welt
        var s = secs[idx];
        if (s == null || s.hasOnlyAir()) return false;
        initSets();
        return s.maybeHas(st -> st.is(Blocks.LAVA) || !st.getFluidState().isEmpty() && danger.contains(st.getBlock()));
    }

    private int compute(int x, int y, int z) {
        if (level == null) return Pathfinder.UNLOADED;
        initSets();
        pos.set(x, y, z);
        BlockState bs = level.getBlockState(pos);
        // nicht geladene Chunks und alles ausserhalb der Welt liefern "Void-Luft"
        if (bs.is(Blocks.VOID_AIR)) return Pathfinder.UNLOADED;
        if (bs.isAir()) return Pathfinder.PASS;
        if (bs.is(Blocks.LAVA)) return Pathfinder.AVOID | Pathfinder.FLUID | Pathfinder.LAVA;

        Block b = bs.getBlock();
        boolean fluid = !bs.getFluidState().isEmpty();
        int c = fluid ? Pathfinder.FLUID : 0;
        if (danger.contains(b)) c |= Pathfinder.AVOID;
        if (hotFloor.contains(b)) c |= Pathfinder.AVOID_FLOOR;
        if (b instanceof FallingBlock) c |= Pathfinder.FALLING;
        // Tueren und Zauntore oeffnet der Walker selbst
        if (Walker.isOpenable(bs)) return c | Pathfinder.PASS;
        // Seerosen: man steht darauf (obwohl sie sehr flach sind)
        if (b == Blocks.LILY_PAD) return c | Pathfinder.STAND;

        VoxelShape shape = bs.getCollisionShape(level, pos);
        if (shape.isEmpty()) return c | (fluid ? Pathfinder.WATER : Pathfinder.PASS);
        double top = shape.max(Direction.Axis.Y);
        if (top < 0.49) {
            c |= Pathfinder.PASS;   // Teppich, duenner Schnee: einfach drueber laufen
        } else if (top <= 1.001) {
            c |= Pathfinder.STAND;  // volle Bloecke, Stufen, Truhen, Ackerboden ...
        }                           // hoeher (Zaun, Mauer): weder frei noch begehbar
        if ((c & Pathfinder.PASS) == 0 && !fluid && breakable(bs, b)) {
            // eigene Bruecken und Saeulen bleiben stehen (nur zum Runtergraben von der Saeule duerfen sie weg)
            c |= TestClient.isPlaced(BlockPos.asLong(x, y, z)) ? Pathfinder.OWN : Pathfinder.BREAKABLE;
        }
        return c;
    }

    private boolean breakable(BlockState bs, Block b) {
        if (bs.hasBlockEntity()) return false;                         // Kisten, Oefen, Schilder ...
        if (b == Blocks.ICE || b == Blocks.FROSTED_ICE) return false;  // wird zu Wasser
        float hardness = bs.getDestroySpeed(level, pos);
        if (hardness < 0.0f) return false;                             // Grundgestein, Barriere
        return ticksFor(bs, hardness) <= MAX_BREAK_TICKS;
    }

    private double ticksFor(BlockState bs, float hardness) {
        Double t = times.get(bs);
        if (t == null) {
            t = Walker.toolTicks(player, bs, hardness);
            times.put(bs, t);
        }
        return t;
    }

    @Override
    public double breakTicks(int x, int y, int z) {
        if (level == null) return MAX_BREAK_TICKS;
        pos.set(x, y, z);
        BlockState bs = level.getBlockState(pos);
        return ticksFor(bs, bs.getDestroySpeed(level, pos));
    }
}
