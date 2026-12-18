package de.test;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * Items einsammeln - fuer alle Bots, die etwas abbauen (Bloecke suchen, Bereich abbauen, Tunnel Miner,
 * Debris Miner).
 * <p>
 * Eingesammelt werden nur "eigene" Items: solche, die kurz nach einem eigenen Abbau direkt an diesem Block
 * auftauchen. Nicht, was andere Spieler fallen lassen, und nicht, was ein Bot selbst weggeworfen hat (z.B.
 * Gestein) - sonst hebt er es gleich wieder auf.
 */
public final class Pickup {
    private Pickup() {
    }

    /** Was ein Bot einsammeln moechte. */
    static final class Want {
        int radius = 8;            // Bloecke um den Spieler (waagerecht)
        int minAge = 10;           // so viele Ticks muss das Item schon liegen (erst landen lassen)
        int dirX;                  // != 0 / dirZ != 0: nur, was neben oder hinter ihm liegt
        int dirZ;                  //   (was voraus liegt, nimmt er beim Weitergehen sowieso mit)
        double minY = -1.0e9;      // nur Items zwischen diesen Hoehen
        double maxY = 1.0e9;
        BiPredicate<ItemStack, Block> ok = (st, source) -> true; // source = Block, aus dem es kam
        boolean any;               // alles, was dort liegt (nach dem Tod: die eigenen Sachen), nicht nur Abgebautes
        int height = -1;           // so weit nach oben und unten suchen (-1 = halber Umkreis, mindestens 3)
        BlockPos center;           // um diese Stelle suchen, das Naechste zuerst (null = um den Spieler)
        int maxTicks = 20 * 60;    // so lange insgesamt, dann alles Uebrige aufgeben
        int itemMaxTicks = 20 * 20; // so lange fuer ein einzelnes Item
    }

    private record Break(double x, double y, double z, int tick, Block block) {
    }

    private record Throw(Item item, double x, double y, double z, int tick) {
    }

    private static final class Seen {
        final int first;
        final Block source;        // null = kein eigenes Item
        int last;

        Seen(int first, Block source) {
            this.first = first;
            this.source = source;
            this.last = first;
        }
    }

    private static final int BREAK_TICKS = 60;             // so lange nach dem Abbau zaehlt ein neues Item
    private static final double BREAK_DIST2 = 2.8 * 2.8;   // 3x3-Spitzhacke: auch die Ecken drumherum
    private static final int THROW_TICKS = 40;
    private static final double THROW_DIST2 = 7.0 * 7.0;
    private static final double SCAN = 24.0;

    private static int now;
    private static int lastBreak = -100000;
    private static final ArrayDeque<Break> breaks = new ArrayDeque<>();
    private static final ArrayDeque<Throw> throwsDone = new ArrayDeque<>();
    private static final Map<Integer, Seen> seen = new HashMap<>();
    private static final Set<Integer> ignored = new HashSet<>();

    // beim Einsammeln
    private static int itemId = -1;
    private static BlockPos goal;
    private static int itemTicks;
    private static int waitTicks;
    private static int arrivedTicks;
    private static boolean nudging;        // geht gerade ohne Walker direkt auf ein Item zu
    private static int sessionTicks;
    private static boolean walking;        // der Walker laeuft gerade fuer uns
    static int collected;                  // fuer die Anzeige / Tests

    // =====================================================================================
    // Merken: Abbau, Wegwerfen, neue Items
    // =====================================================================================

    /** Vom Mixin (MultiPlayerGameMode.destroyBlock): man hat gerade selbst einen Block abgebaut. */
    public static void noteBreak(BlockPos pos, Block block) {
        breaks.addLast(new Break(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, now, block));
        lastBreak = now;
        while (breaks.size() > 512) breaks.removeFirst();
    }

    /** Man wirft gerade etwas weg: die Items davon spaeter nicht wieder einsammeln. */
    static void noteThrow(LocalPlayer p, Item item) {
        if (p == null || item == null) return;
        throwsDone.addLast(new Throw(item, p.getX(), p.getY() + 1.5, p.getZ(), now));
        while (throwsDone.size() > 64) throwsDone.removeFirst();
    }

    /** Jeden Tick (vor den Bots): neue Items in der Naehe einordnen. */
    static void tick(Minecraft mc) {
        now++;
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (p == null || level == null) {
            clearAll();
            return;
        }
        Loot.track(mc, p);
        // tot: was jetzt herausfaellt, ist sein Inventar - nie etwas Abgebautes
        if (p.isDeadOrDying()) breaks.clear();
        while (!breaks.isEmpty() && now - breaks.peekFirst().tick() > BREAK_TICKS) breaks.removeFirst();
        while (!throwsDone.isEmpty() && now - throwsDone.peekFirst().tick() > THROW_TICKS) throwsDone.removeFirst();
        if ((now & 255) == 0) forgetOld();
        boolean bot = TestClient.areaActive || DebrisMiner.isRunning() || TunnelMiner.isRunning();
        if (!bot && now - lastBreak > BREAK_TICKS) return;
        for (Entity e : level.getEntities(p, p.getBoundingBox().inflate(SCAN, SCAN, SCAN))) {
            if (!(e instanceof ItemEntity ie)) continue;
            Seen s = seen.get(ie.getId());
            if (s == null) {
                seen.put(ie.getId(), classify(ie));
            } else {
                s.last = now;
            }
        }
    }

    /** Neues Item: eigenes (kam aus einem eigenen Abbau), weggeworfenes oder fremdes? */
    private static Seen classify(ItemEntity ie) {
        double x = ie.getX();
        double y = ie.getY();
        double z = ie.getZ();
        Item item = ie.getItem().getItem();
        for (Throw t : throwsDone) {
            if (t.item() == item && d2(x, y, z, t.x(), t.y(), t.z()) <= THROW_DIST2) return new Seen(now, null);
        }
        Break best = null;
        double bd = BREAK_DIST2;
        for (Break b : breaks) {
            double d = d2(x, y, z, b.x(), b.y(), b.z());
            if (d <= bd) {
                bd = d;
                best = b;
            }
        }
        if (best != null && TestClient.farmMode) KiesFarm.learnDrop(best.block(), ie.getItem());
        return new Seen(now, best == null ? null : best.block());
    }

    /** Lava am Item: im Block, darunter oder daneben. */
    private static boolean nearLava(Level level, BlockPos pos) {
        for (BlockPos n : new BlockPos[] {pos, pos.below(), pos.north(), pos.south(), pos.east(), pos.west()}) {
            if (level.getFluidState(n).is(net.minecraft.tags.FluidTags.LAVA)) return true;
        }
        return false;
    }

    private static double d2(double ax, double ay, double az, double bx, double by, double bz) {
        double dx = ax - bx;
        double dy = ay - by;
        double dz = az - bz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static void forgetOld() {
        for (Iterator<Map.Entry<Integer, Seen>> it = seen.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, Seen> en = it.next();
            if (now - en.getValue().last > 1200) {
                ignored.remove(en.getKey());
                it.remove();
            }
        }
    }

    private static void clearAll() {
        breaks.clear();
        throwsDone.clear();
        seen.clear();
        ignored.clear();
        itemId = -1;
        goal = null;
        walking = false;
    }

    /** Ein eigenes Item (aus einem eigenen Abbau), das nicht schon aufgegeben wurde? */
    static boolean isOwn(ItemEntity ie) {
        Seen s = seen.get(ie.getId());
        return s != null && s.source != null && !ignored.contains(ie.getId());
    }

    /** Aufgegebene Items um eine Stelle wieder erlauben (zweiter Versuch). true = es lagen welche dort. */
    private static boolean retryNear(Minecraft mc, LocalPlayer p, BlockPos c, int r, int h) {
        if (mc.level == null || c == null) return false;
        boolean any = false;
        for (Entity e : mc.level.getEntities(p, new net.minecraft.world.phys.AABB(c).inflate(r, h, r))) {
            if (e instanceof ItemEntity ie && ie.isAlive() && ignored.remove(ie.getId())) any = true;
        }
        return any;
    }

    /** Dieses Item nicht mehr holen (z.B. unerreichbar). */
    static void ignore(ItemEntity ie) {
        ignored.add(ie.getId());
    }

    /** Passt das Item noch ins Inventar (freier Platz oder ein Stapel, der nicht voll ist)? */
    static boolean canTake(LocalPlayer p, ItemStack st) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) return true;
            if (s.is(st.getItem()) && s.getCount() < s.getMaxStackSize()) return true;
        }
        return false;
    }

    // =====================================================================================
    // Einsammeln
    // =====================================================================================

    /** Liegt etwas zum Einsammeln herum? */
    static boolean has(Minecraft mc, LocalPlayer p, Want w) {
        return next(mc, p, w) != null;
    }

    /** Vor dem ersten collect(): neu anfangen. */
    static void begin() {
        sessionTicks = 0;
        itemId = -1;
        goal = null;
        walking = false;
    }

    /** Aufhoeren (z.B. Bot gestoppt): laeuft der Walker fuer uns, anhalten. */
    static void stop(Minecraft mc) {
        if (walking) Walker.stop(mc);
        unNudge(mc);
        walking = false;
        goal = null;
        itemId = -1;
    }

    /** Ein Tick Einsammeln. true = noch dabei; false = nichts (mehr) da, der Bot macht weiter. */
    static boolean collect(Minecraft mc, Level level, LocalPlayer p, Want w) {
        if (++sessionTicks > w.maxTicks) {
            // eine Minute ohne Ende: alles, was noch da liegt, aufgeben
            for (int i = 0; i < 64; i++) {
                ItemEntity ie = next(mc, p, w);
                if (ie == null) break;
                ignored.add(ie.getId());
            }
            stop(mc);
            return false;
        }
        // um eine feste Stelle: beim gewaehlten Item bleiben, solange es noch da ist
        ItemEntity ie = w.center != null ? stillWanted(mc, p) : null;
        if (ie == null) ie = next(mc, p, w);
        if (ie == null) {
            stop(mc);
            return false;
        }
        if (ie.getId() != itemId) {
            itemId = ie.getId();
            itemTicks = 0;
            waitTicks = 0;
            arrivedTicks = 0;
            goal = null;
        }
        if (++itemTicks > w.itemMaxTicks) {
            skip(mc, ie);
            return true;
        }
        if (inPickupRange(p, ie)) {
            // gleich hebt Minecraft es auf - stehen bleiben
            if (walking) {
                Walker.stop(mc);
                walking = false;
            }
            if (++waitTicks > 40) skip(mc, ie);
            return true;
        }
        waitTicks = 0;
        BlockPos spot = standSpot(level, p, ie);
        if (!walking || !spot.equals(goal)) {
            if (walking && Walker.inCriticalMove(p)) {
                tickWalker(mc, level, p, ie); // nicht mitten im Sprung oder beim Hochbauen umplanen
                return true;
            }
            if (!walking && spot.equals(goal)) {
                // angekommen, aber nicht aufgehoben (liegt doch zu weit weg?)
                if (w.center != null && arrivedTicks < 30) {
                    arrivedTicks++;
                    nudge(mc, p, ie); // nach dem Tod: direkt draufzu (z.B. liegt es eine Stufe tiefer)
                    return true;
                }
                unNudge(mc);
                if (++arrivedTicks > 40) skip(mc, ie);
                return true;
            }
            unNudge(mc);
            Walker.startDigExact(spot.getX(), spot.getY(), spot.getZ());
            goal = spot;
            walking = true;
        }
        tickWalker(mc, level, p, ie);
        return true;
    }

    private static void tickWalker(Minecraft mc, Level level, LocalPlayer p, ItemEntity ie) {
        String r;
        try {
            r = Walker.tick(mc, level, p);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Einsammeln", e);
            r = "Fehler";
        }
        if (r == null) return;
        Walker.stop(mc);
        walking = false;
        if (!Walker.ARRIVED.equals(r)) skip(mc, ie); // kein Weg dorthin
    }

    private static void skip(Minecraft mc, ItemEntity ie) {
        ignored.add(ie.getId());
        unNudge(mc);
        itemId = -1;
        goal = null;
        if (walking) {
            Walker.stop(mc);
            walking = false;
        }
    }

    /** Ohne Walker direkt auf das Item zu (nur ein paar Ticks, wenn der Walker "da" meldet, es aber nicht reicht). */
    private static void nudge(Minecraft mc, LocalPlayer p, ItemEntity ie) {
        double dx = ie.getX() - p.getX();
        double dz = ie.getZ() - p.getZ();
        boolean go = dx * dx + dz * dz > 0.04;
        if (go) p.setYRot((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        Look.setKey(mc.options.keyUp, go);
        nudging = true;
    }

    private static void unNudge(Minecraft mc) {
        if (!nudging) return;
        nudging = false;
        if (mc != null && mc.options != null) Look.setKey(mc.options.keyUp, false);
    }

    /** Das Item, zu dem er schon unterwegs ist, solange es noch da ist und ins Inventar passt; sonst null. */
    private static ItemEntity stillWanted(Minecraft mc, LocalPlayer p) {
        if (itemId < 0 || mc.level == null || ignored.contains(itemId)) return null;
        Entity e = mc.level.getEntity(itemId);
        if (!(e instanceof ItemEntity ie) || !ie.isAlive() || ie.getItem().isEmpty()) return null;
        return canTake(p, ie.getItem()) ? ie : null;
    }

    /** Naechstes eigenes Item, das noch geholt werden soll, sonst null. */
    private static ItemEntity next(Minecraft mc, LocalPlayer p, Want w) {
        if (mc.level == null) return null;
        double r = Math.max(2, w.radius);
        ItemEntity best = null;
        double bd = Double.MAX_VALUE;
        double h = w.height > 0 ? w.height : Math.max(3.0, r / 2.0);
        // Mitte: der Spieler oder eine feste Stelle (nach dem Tod: dort zuerst, nicht der eigene Grabe-Abfall)
        double cx = w.center != null ? w.center.getX() + 0.5 : p.getX();
        double cy = w.center != null ? w.center.getY() : p.getY();
        double cz = w.center != null ? w.center.getZ() + 0.5 : p.getZ();
        net.minecraft.world.phys.AABB box = w.center != null
                ? new net.minecraft.world.phys.AABB(w.center).inflate(r, h, r) : p.getBoundingBox().inflate(r, h, r);
        for (Entity e : mc.level.getEntities(p, box)) {
            if (!(e instanceof ItemEntity ie) || !ie.isAlive()) continue;
            Seen s = seen.get(ie.getId());
            if (ignored.contains(ie.getId())) continue;
            if (w.any) {
                if ((s == null ? ie.tickCount : now - s.first) < w.minAge) continue;
            } else if (s == null || s.source == null || now - s.first < w.minAge) {
                continue;
            }
            if (ie.getY() < w.minY || ie.getY() > w.maxY) continue;
            double dx = ie.getX() - cx;
            double dz = ie.getZ() - cz;
            if (dx * dx + dz * dz > r * r) continue;
            if ((w.dirX != 0 || w.dirZ != 0) && dx * w.dirX + dz * w.dirZ > 0.5) continue;
            ItemStack st = ie.getItem();
            if (st.isEmpty() || !canTake(p, st) || !w.ok.test(st, s == null ? null : s.source)) continue;
            if (nearLava(mc.level, ie.blockPosition())) continue; // verbrennt eh - und daneben ist es gefaehrlich
            double dy = ie.getY() - cy;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < bd) {
                bd = d;
                best = ie;
            }
        }
        return best;
    }

    /** Hebt Minecraft das Item schon auf, wenn er hier stehen bleibt? */
    private static boolean inPickupRange(LocalPlayer p, ItemEntity ie) {
        return p.getBoundingBox().inflate(1.0, 0.5, 1.0).intersects(ie.getBoundingBox());
    }

    /**
     * Wo er stehen muss, um das Item aufzuheben: im selben Feld, bis zu zwei Bloecke darunter (Item auf einer
     * Kante) oder direkt daneben. Sonst das Feld des Items selbst (der Walker graebt sich hin).
     */
    private static BlockPos standSpot(Level level, LocalPlayer p, ItemEntity ie) {
        BlockPos ip = BlockPos.containing(ie.getX(), ie.getY() + 0.1, ie.getZ());
        int[][] cols = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (int dy = 0; dy >= -2; dy--) {
            for (int[] c : cols) {
                BlockPos s = ip.offset(c[0], dy, c[1]);
                double rel = ie.getY() - s.getY();
                if (rel < -0.6 || rel > 2.2) continue; // so hoch reicht das Aufheben nicht
                double ox = ie.getX() - (s.getX() + 0.5);
                double oz = ie.getZ() - (s.getZ() + 0.5);
                if (Math.abs(ox) > 1.35 || Math.abs(oz) > 1.35) continue;
                if (!standable(level, s)) continue;
                double dx = s.getX() + 0.5 - p.getX();
                double dz = s.getZ() + 0.5 - p.getZ();
                double dyy = s.getY() - p.getY();
                double d = dx * dx + dyy * dyy + dz * dz + (c[0] != 0 || c[1] != 0 ? 1.5 : 0.0) - dy * 1.0;
                if (d < bd) {
                    bd = d;
                    best = s;
                }
            }
        }
        return best != null ? best : ip;
    }

    private static boolean standable(Level level, BlockPos s) {
        return passable(level, s) && passable(level, s.above()) && !passable(level, s.below())
                && level.getFluidState(s).isEmpty() && level.getFluidState(s.above()).isEmpty();
    }

    private static boolean passable(Level level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    // =====================================================================================
    // Nach dem Tod: zur Todesstelle laufen und alles einsammeln, was dort liegt
    // =====================================================================================

    /** Fuer Bots (Rohstoff-Farm und Bots-Menue): die Sachen liegen 5 Minuten, er holt sie, solange es sich lohnt. */
    static final class Loot {
        private Loot() {
        }

        static final int MAX_DIST = 10_000;          // so weit laeuft er hoechstens zurueck
        private static final int NEAR = 160;         // so nah ist die Gegend geladen: nur dann altern die Sachen
        private static final long MAX_NEAR_MS = 270_000L; // geladen verschwinden sie nach 5 Minuten

        static BlockPos spot;               // wo er gestorben ist (null = nichts zu holen)
        static String dim = "";
        static long at;
        static long nearMs;                 // so lange war er seitdem in der Naehe (tot oder lebend)
        private static long lastTrack;
        private static int stage;           // 0 = nichts, 1 = laeuft hin, 2 = sammelt ein
        private static int ticks;
        private static int walkLimit;       // Ticks fuer den Hinweg, je nach Strecke
        private static boolean asked;       // Weg zur Stelle schon angefragt
        private static int passes;          // weitere Versuche fuer liegen Gebliebenes

        /** Welt ohne "minecraft:" (die Farm und das Bots-Menue schreiben sie verschieden). */
        static String norm(String d) {
            if (d == null) return "";
            int c = d.indexOf(':');
            return c < 0 ? d : d.substring(c + 1);
        }

        private static long hdist2(BlockPos a, BlockPos b) {
            long dx = a.getX() - b.getX();
            long dz = a.getZ() - b.getZ();
            return dx * dx + dz * dz;
        }

        /** Gestorben: Stelle merken. */
        static void died(BlockPos pos, String d) {
            spot = pos;
            dim = norm(d);
            at = System.currentTimeMillis();
            nearMs = 0L;
            stage = 0;
        }

        /**
         * Jeden Tick: Ist er in der Naehe der Stelle, ist die Gegend geladen und die Sachen altern. Weit weg ist sie
         * nicht geladen, dann bleiben sie liegen (ausser jemand anderes ist dort).
         */
        static void track(Minecraft mc, LocalPlayer p) {
            long now = System.currentTimeMillis();
            long dt = lastTrack == 0L ? 0L : Math.min(1000L, Math.max(0L, now - lastTrack));
            lastTrack = now;
            if (spot == null || mc.level == null || p == null) return;
            if (!dim.equals(norm(mc.level.dimension().identifier().toString()))) return;
            if (hdist2(p.blockPosition(), spot) <= (long) NEAR * NEAR) nearMs += dt;
        }

        /** Lohnt der Weg? Gleiche Welt, hoechstens 10.000 Bloecke weit, und die Sachen liegen wohl noch. */
        static boolean worth(BlockPos me, String d) {
            if (spot == null || me == null || !dim.equals(norm(d)) || nearMs > MAX_NEAR_MS) return false;
            return hdist2(me, spot) <= (long) MAX_DIST * MAX_DIST;
        }

        /** Hinlaufen beginnen; false = lohnt nicht (dann ist die Stelle vergessen). */
        static boolean start(Minecraft mc, LocalPlayer p, String d) {
            if (!worth(p.blockPosition(), d)) {
                spot = null;
                stage = 0;
                return false;
            }
            stage = 1;
            ticks = 0;
            // eine Minute plus 3 Bloecke pro Sekunde (mit Umwegen), bei 10.000 Bloecken also knapp eine Stunde
            walkLimit = 20 * (60 + (int) (Math.sqrt(hdist2(p.blockPosition(), spot)) / 3.0));
            asked = false;
            passes = 0;
            return true;
        }

        static boolean active() {
            return stage != 0;
        }

        static boolean collecting() {
            return stage == 2;
        }

        /** Ein Tick: true = noch dabei, false = fertig (oder aufgegeben). */
        static boolean tick(Minecraft mc, LocalPlayer p) {
            if (stage == 0 || spot == null || mc.level == null) {
                stage = 0;
                return false;
            }
            if (++ticks > (stage == 1 ? walkLimit : 20 * 180)) {
                end(mc); // Hinweg zu lang oder drei Minuten Einsammeln ohne Ende: aufgeben
                return false;
            }
            if (stage == 1) return walk(mc, p);
            Want w = new Want();
            w.any = true;
            w.center = spot;        // zuerst, was an der Todesstelle liegt
            w.radius = 10;
            w.height = 24;          // auch unten in einem Loch (gestorben beim Abbauen)
            w.minAge = 0;
            w.maxTicks = 20 * 150;  // ohne Werkzeug dauert das Hinuntergraben
            w.itemMaxTicks = 20 * 60;
            if (collect(mc, mc.level, p, w)) return true;
            // liegt noch etwas da (z.B. knapp nicht aufgehoben)? Von der neuen Stelle aus noch einmal
            if (++passes <= 2 && retryNear(mc, p, spot, w.radius, w.height)) {
                begin();
                return true;
            }
            end(mc);
            return false;
        }

        private static boolean walk(Minecraft mc, LocalPlayer p) {
            boolean going = TestClient.areaActive && TestClient.gotoMode;
            if (KiesFarm.hnear(p, spot, 4)) {
                // darueber oder daneben: den Rest (auch tief hinunter) graebt er sich beim Einsammeln hin
                if (going && TestClient.gotoBy == TestClient.BY_LOOT) TestClient.stopArea(mc, null);
                return gather();
            }
            if (going) return true;
            String r = TestClient.gotoResult;
            if (asked && r != null) {
                TestClient.gotoResult = null;
                if (KiesFarm.hnear(p, spot, 12)) return gather(); // nah genug (kein Weg ganz bis hin)
                end(mc); // kein Weg dorthin
                return false;
            }
            if (TestClient.minerGuard(mc, p)) return true; // erst essen, wehren, Lava
            asked = true;
            TestClient.gotoResult = null;
            if (TestClient.beginGotoTo(mc, spot.getX(), spot.getY(), spot.getZ()) != null) {
                end(mc);
                return false;
            }
            TestClient.gotoBy = TestClient.BY_LOOT;
            return true;
        }

        private static boolean gather() {
            stage = 2;
            ticks = 0;
            begin();
            return true;
        }

        private static void end(Minecraft mc) {
            if (stage == 2) Pickup.stop(mc);
            stage = 0;
            spot = null;
        }

        /** Abbrechen (Bot gestoppt, folgt, farmt). */
        static void stop(Minecraft mc) {
            if (stage == 1 && TestClient.areaActive && TestClient.gotoMode && TestClient.gotoBy == TestClient.BY_LOOT) {
                TestClient.stopArea(mc, null);
            }
            end(mc);
        }
    }
}
