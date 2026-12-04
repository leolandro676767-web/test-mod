package de.test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Kies-Farm: baut Kies ab - oder jeden anderen gewaehlten Block, auch mehrere (mit allem vom Block-Bot: Werkzeug,
 * Essen, Monster, Lava, Ersticken, Fackeln), bis jeder Inventar-Platz ausser der Hotbar voll ist. Was beim Abbauen
 * herausfaellt, lernt er selbst (bei Stein z.B. Bruchstein); Nebenprodukte wie Feuerstein wirft er auf Wunsch weg.
 * Dann schickt er die Befehle zum Lager (Home-System), legt alles von der Einlager-Liste in leere Kisten (in jedem
 * Inventar-Platz bleibt 1 Stueck, damit dort nichts anderes landet), schickt die Befehle zurueck und macht weiter.
 * Jeder einmal gewaehlte Block kommt auf die Einlager-Liste: so legt er auch das von vorher ab, statt es wegzuwerfen.
 * Er hoert nie von selbst auf: haengt er fest, faengt er von vorne an (zur Not mit dem Befehl zurueck zum Kies);
 * findet er keinen Kies, graebt er unter der Erde weiter, bis er welchen findet.
 *
 * Teleport: erkannt am Positions-Paket des Servers (ClientPacketListenerMixin) oder an einem grossen Sprung bzw.
 * Welt-Wechsel. Ohne erkannten Teleport legt er nie etwas ab - er schickt die Befehle einfach wieder.
 */
public final class KiesFarm {
    private KiesFarm() {
    }

    // ---------- Einstellungen (Praefix "kf.") ----------

    static final String DEF_TO_STORAGE = "/delhome kies; /sethome kies; /home lager";
    static final String DEF_TO_FARM = "/home kies";

    static boolean enabled = false;              // nicht gespeichert: startet nie von selbst nach einem Neustart
    public static String toStorage = DEF_TO_STORAGE;   // mehrere Befehle mit ; getrennt
    public static String toFarm = DEF_TO_FARM;
    public static int cmdDelay = 2;                    // Sekunden zwischen zwei Befehlen
    public static int tpWait = 20;                     // Sekunden auf den Teleport warten
    public static int chestRange = 16;                 // Kisten im Lager in diesem Umkreis
    public static boolean keepOne = true;              // in jedem Inventar-Platz 1 Kies lassen
    public static boolean throwFlint = true;           // Nebenprodukte wegwerfen (bei Kies: Feuerstein)
    /** Was er abbaut (Standard Kies). Gespeichert als "kf.blocks" in TestConfig. */
    public static final Set<Block> farmBlocks = new LinkedHashSet<>(List.of(Blocks.GRAVEL));
    /**
     * Was er im Lager ablegt und nie wegwirft (dazu immer, was beim Abbauen gerade herausfaellt). Jeder gewaehlte
     * Block kommt automatisch dazu. Gespeichert als "kf.items" in TestConfig.
     */
    public static final Set<Item> depositItems = new LinkedHashSet<>(List.of(Items.GRAVEL));
    public static int stuckSeconds = 60;               // so lange ohne Fortschritt: von vorne
    public static int clickPause = 1;                  // Ticks zwischen zwei Klicks in der Kiste
    public static boolean rememberFull = true;         // volle/fremde Kisten fuer spaetere Fahrten merken

    // ---------- Zustand ----------

    private enum Phase { FARM, TO_STORAGE, WAIT_STORAGE, DEPOSIT, TO_FARM, WAIT_FARM, DEAD }

    private static Phase phase = Phase.FARM;
    private static boolean running;
    private static String status = "";
    private static int statusTicks;

    // Befehle und Teleport
    private static final List<String> cmds = new ArrayList<>();
    private static int cmdIndex;
    private static int cmdWait;
    private static Vec3 cmdFrom;
    private static String cmdDim = "";
    private static int tpTicks;
    private static int tpTries;
    private static int settleTicks;
    private static long tickCounter;          // eigene Zeitrechnung in Ticks (laeuft nur im Spiel)
    private static long cmdSentAt = -1;       // Tick des letzten gesendeten Befehls
    private static volatile long tpPacketAt = -1; // Tick des letzten Positions-Pakets vom Server
    private static boolean tpSaid;
    // muss der Teleport klappen? (vom Lager oder nach dem Tod: ja - sonst wuerde er dort graben)
    private static boolean mustTeleport = true;

    // Fortschritt (Neustart, wenn er haengt)
    private static int lastGravel = -1;
    private static Vec3 lastPos;
    private static long lastProgress;
    private static long lastGravelUp;
    private static int stuckCount;

    // Lager
    private static final Map<Long, Long> badChests = new HashMap<>(); // Position -> wann markiert
    private static final long BAD_MS = 30L * 60L * 1000L;
    private static BlockPos chest;
    private static BlockPos lastChest;        // zuletzt benutzte Kiste (hatte noch Platz)
    private static int chestTries;
    private static int openWait;
    private static int menuId = -1;
    private static int menuWait;
    private static int clickWait;
    private static int carryFrom = -1;
    private static int pendingKeep = -1;
    private static boolean closeAfter;
    private static int foreignTicks;
    private static long storageFullAt;
    private static boolean storageFullSaid;
    private static long arrivedAt;
    private static int searchWait;
    private static int tripStartGravel;

    // was beim Abbau der Farm-Bloecke herausfaellt (gelernt: Block -> Item -> Anzahl)
    private static final Map<Block, Map<Item, Integer>> drops = new HashMap<>();
    // gerade abbaubare Farm-Bloecke (ohne die, fuer die das noetige Werkzeug fehlt)
    private static final Set<Block> active = new LinkedHashSet<>();
    private static int activeCheck;
    private static int farmHash;
    private static String activeKey = "";
    private static boolean noBlockSaid;
    private static boolean noToolSaid;
    private static boolean otherFullSaid;
    private static long otherFullSince;
    // Abgleich der Block-Auswahl (neu gewaehlte Bloecke kommen auf die Einlager-Liste)
    private static final Set<Block> lastFarm = new HashSet<>();
    private static boolean farmSeen;
    // in dieser Sitzung schon von selbst auf die Liste gesetzt (nimmt man es heraus, kommt es nicht wieder)
    private static final Set<Item> offered = new HashSet<>();

    // nach dem Tod
    private static int deadTicks;
    private static int aliveTicks;

    // Statistik (seit dem Einschalten)
    private static long startedAt;
    private static long stored;
    private static int trips;
    private static int deaths;

    // =====================================================================================
    // Farm-Bloecke und was herausfaellt
    // =====================================================================================

    /** Aus Pickup: ein eigenes Item ist beim Abbau von source aufgetaucht. */
    static void learnDrop(Block source, ItemStack st) {
        if (source == null || st == null || st.isEmpty() || !farmBlocks.contains(source)) return;
        drops.computeIfAbsent(source, b -> new HashMap<>()).merge(st.getItem(), st.getCount(), Integer::sum);
        // das Haupt-Item (bei Stein Bruchstein) kommt auf die Einlager-Liste: wechselt man spaeter den Block, legt er
        // auch das noch ab, statt es als Gestein wegzuwerfen
        Item main = mainItem(source);
        if (main == st.getItem() && offered.add(main) && depositItems.add(main)) TestConfig.save();
    }

    /** Aus TestConfig (Einstellungen einer aelteren Version ohne Einlager-Liste): das bisher Gewaehlte eintragen. */
    static void seedDeposit() {
        for (Block b : farmBlocks) addDeposit(b.asItem());
    }

    private static boolean addDeposit(Item it) {
        return it != null && it != Items.AIR && depositItems.add(it);
    }

    /**
     * Jeden Tick: hat sich die Block-Auswahl geaendert? Neu gewaehlte Bloecke kommen auf die Einlager-Liste, bei
     * abgewaehlten das, was er von ihnen gelernt hat (z.B. Bruchstein). Der erste Stand nach dem Start zaehlt nicht
     * als Aenderung (was man von der Liste genommen hat, bleibt draussen).
     */
    static void noteChoice() {
        if (farmSeen && lastFarm.equals(farmBlocks)) return;
        boolean first = !farmSeen;
        farmSeen = true;
        boolean added = false;
        if (!first) {
            for (Block b : farmBlocks) {
                if (!lastFarm.contains(b)) added |= addDeposit(b.asItem());
            }
            for (Block b : lastFarm) {
                // was er von ihm gelernt hat - ausser man hat es in dieser Sitzung schon von der Liste genommen
                Item m = mainItem(b);
                if (!farmBlocks.contains(b) && m != null && offered.add(m)) added |= addDeposit(m);
            }
        }
        lastFarm.clear();
        lastFarm.addAll(farmBlocks);
        if (added) TestConfig.save();
    }

    /** Haupt-Item eines Farm-Blocks: was am meisten herausfaellt, vorher das Block-Item selbst. */
    static Item mainItem(Block b) {
        Map<Item, Integer> m = drops.get(b);
        Item best = null;
        int bestN = 0;
        if (m != null) {
            for (var e : m.entrySet()) {
                if (e.getValue() > bestN) {
                    bestN = e.getValue();
                    best = e.getKey();
                }
            }
        }
        if (best != null) return best;
        Item it = b.asItem();
        return it == Items.AIR ? null : it;
    }

    /** Das Haupt-Item eines Farm-Blocks oder der Block selbst (z.B. Kies, Sand, bei Stein Bruchstein und Stein)? */
    static boolean isMain(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        Item it = st.getItem();
        for (Block b : farmBlocks) {
            if (b.asItem() == it || mainItem(b) == it) return true;
        }
        return false;
    }

    /** Faellt gerade beim Abbauen heraus (fuer "Inventar voll" und das 1 Stueck pro Platz)? */
    private static boolean expected(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        Item it = st.getItem();
        for (Block b : active.isEmpty() ? farmBlocks : active) {
            if (mainItem(b) == it) return true;
        }
        return false;
    }

    /** Faellt beim Abbau eines Farm-Blocks heraus (Haupt-Item oder Nebenprodukt wie Feuerstein)? */
    static boolean isDrop(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        if (isMain(st)) return true;
        for (Block b : farmBlocks) {
            if (b.asItem() == st.getItem()) return true;
            Map<Item, Integer> m = drops.get(b);
            if (m != null && m.containsKey(st.getItem())) return true;
        }
        return false;
    }

    static boolean isByproduct(ItemStack st) {
        return isDrop(st) && !isMain(st);
    }

    /**
     * Behalten und einlagern: Haupt-Items, alles von der Einlager-Liste (auch von frueher gewaehlten Bloecken),
     * Nebenprodukte nur, wenn er sie nicht wegwerfen soll.
     */
    static boolean keep(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        return isMain(st) || listed(st) || !throwFlint && isDrop(st);
    }

    /** Auf der Einlager-Liste? Werkzeug, Waffen und Ruestung nie (die braucht er selbst). */
    private static boolean listed(ItemStack st) {
        return depositItems.contains(st.getItem()) && !st.isDamageableItem();
    }

    /** Darf in unserer Kiste liegen (alles, was er einlagert oder was beim Abbauen herausfaellt)? */
    private static boolean ours(ItemStack st) {
        return keep(st) || isDrop(st);
    }

    /**
     * Einsammeln im Farm-Modus (Pickup): was er farmt. Was nur auf der Einlager-Liste steht, nur, wenn es aus
     * einem Farm-Block kam (sonst liefe er z.B. jedem Bruchstein vom Graben hinterher).
     */
    static boolean collect(ItemStack st, Block source) {
        if (isMain(st) || !throwFlint && isDrop(st)) return true;
        return source != null && farmBlocks.contains(source) && st != null && !st.isEmpty() && listed(st);
    }

    /** "Kies" (nur ein Block und nichts anderes auf der Einlager-Liste), sonst "Stück". */
    static String itemName() {
        if (farmBlocks.size() == 1) {
            Block b = farmBlocks.iterator().next();
            Item it = mainItem(b);
            boolean only = true;
            for (Item d : depositItems) {
                if (d != it && d != b.asItem()) only = false;
            }
            if (it != null && only) return new ItemStack(it).getHoverName().getString();
        }
        return Lang.t("Stück");
    }

    /** Fuer den Knopf im Menue: "Kies" / "Sand, Roter Sand" / "5 Blöcke". */
    static String blocksLabel() {
        return TestClient.blocksName(farmBlocks);
    }

    /** Fuer den Knopf im Menue: "Kies, Sand" / "4 Items". */
    static String itemsLabel() {
        if (depositItems.isEmpty()) return Lang.t("nur, was herausfällt");
        if (depositItems.size() > 2) return fill(Lang.t("# Items"), Integer.toString(depositItems.size()));
        StringBuilder b = new StringBuilder();
        for (Item it : depositItems) {
            if (b.length() > 0) b.append(", ");
            b.append(new ItemStack(it).getHoverName().getString());
        }
        return b.toString();
    }

    /** Ist ein passendes, nicht fast kaputtes Werkzeug da (wenn der Block eins braucht, damit etwas herausfaellt)? */
    private static boolean harvestable(LocalPlayer p, Block b) {
        BlockState st = b.defaultBlockState();
        if (!st.requiresCorrectToolForDrops()) return true;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack it = inv.getItem(i);
            if (it.isEmpty() || !it.isCorrectToolForDrops(st)) continue;
            if (it.isDamageableItem() && it.getMaxDamage() - it.getDamageValue() <= 2) continue;
            return true;
        }
        return false;
    }

    /** Aus dem Block-Bot: ein Werkzeug ist kaputt - gleich neu pruefen, welche Bloecke noch gehen. */
    static void recheckTools() {
        activeCheck = 0;
    }

    /** Die gerade abbaubaren Farm-Bloecke neu bestimmen. true = es hat sich etwas geaendert. */
    private static boolean refreshActive(Minecraft mc, LocalPlayer p) {
        Set<Block> now = new LinkedHashSet<>();
        List<String> missing = new ArrayList<>();
        for (Block b : farmBlocks) {
            if (harvestable(p, b)) now.add(b);
            else missing.add(b.getName().getString());
        }
        if (!missing.isEmpty() && !noToolSaid) {
            noToolSaid = true;
            say(mc, Lang.t("Kein passendes Werkzeug für") + " " + String.join(", ", missing)
                    + " – " + Lang.t("lässt ihn aus, bis eins da ist"));
        }
        if (missing.isEmpty()) noToolSaid = false;
        StringBuilder key = new StringBuilder();
        for (Block b : now) key.append(b.getDescriptionId()).append(',');
        boolean changed = !key.toString().equals(activeKey);
        activeKey = key.toString();
        active.clear();
        active.addAll(now);
        return changed;
    }

    // =====================================================================================
    // An / Aus
    // =====================================================================================

    /** Menue und Taste. */
    static void toggle() {
        Minecraft mc = Minecraft.getInstance();
        enabled = !enabled;
        if (!enabled) {
            stop(mc, "Kies-Farm aus");
        }
        TestConfig.save();
    }

    /** Ein anderer Bot oder Modus startet: Kies-Farm still ausschalten. */
    static void off(Minecraft mc) {
        if (!enabled && !running) return;
        enabled = false;
        stop(mc, "Kies-Farm aus");
    }

    private static void begin(Minecraft mc) {
        running = true;
        phase = Phase.FARM;
        chest = null;
        stuckCount = 0;
        tpSaid = false;
        startedAt = System.currentTimeMillis();
        stored = 0;
        trips = 0;
        deaths = 0;
        Walker.noGrief = false;
        markProgress(mc.player);
        say(mc, "Kies-Farm an");
    }

    private static void stop(Minecraft mc, String message) {
        if (!running) return;
        running = false;
        TestClient.stopFarm(mc);
        Walker.noGrief = false;
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
        if (mc.player != null && containerOpen(mc)) mc.player.closeContainer();
        phase = Phase.FARM;
        chest = null;
        if (message != null) say(mc, message);
    }

    private static void say(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal("1912: " + Lang.t(text)));
    }

    private static void setStatus(Minecraft mc, String text) {
        status = text;
        if (++statusTicks >= 10) {
            statusTicks = 0;
            String line = Lang.t("Kies-Farm") + " · " + Lang.t(text);
            if (mc.player != null && (phase == Phase.TO_STORAGE || phase == Phase.WAIT_STORAGE || phase == Phase.DEPOSIT)) {
                line += " · " + progress(mc.player);
            }
            TestClient.showLine(mc, line);
        }
    }

    /** Aus ClientPacketListenerMixin (Haupt-Thread): der Server hat den Spieler versetzt. */
    public static void onTeleportPacket() {
        tpPacketAt = tickCounter;
    }

    // =====================================================================================
    // Tick
    // =====================================================================================

    /** Jeden Tick, vor dem Block-Bot. */
    static void tick(Minecraft mc) {
        noteChoice();
        if (!enabled) {
            if (running) stop(mc, null);
            return;
        }
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (p == null || level == null) return; // getrennt: geht nach dem Wiederverbinden weiter
        tickCounter++;
        if (!running) begin(mc);

        if (phase != Phase.DEAD && (p.isDeadOrDying() || mc.gui.screen() instanceof DeathScreen)) died(mc);

        switch (phase) {
            case FARM -> farm(mc, p);
            case TO_STORAGE, TO_FARM -> sendCommands(mc, p);
            case WAIT_STORAGE, WAIT_FARM -> waitTeleport(mc, p);
            case DEPOSIT -> deposit(mc, p, level);
            case DEAD -> dead(mc, p);
        }
    }

    // ---------- Farmen ----------

    private static void farm(Minecraft mc, LocalPlayer p) {
        if (farmBlocks.isEmpty()) {
            // nichts gewaehlt: nicht irgendetwas abbauen
            if (TestClient.farmMode) TestClient.stopFarm(mc);
            if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc); // essen, wehren, Lava auch beim Warten
            setStatus(mc, "Kein Block gewählt");
            if (!noBlockSaid) {
                noBlockSaid = true;
                say(mc, "Kies-Farm: erst einen Block wählen (im Kies-Farm-Menü)");
            }
            lastProgress = System.currentTimeMillis();
            return;
        }
        noBlockSaid = false;
        // welche Bloecke gehen gerade (Werkzeug)? Alle paar Sekunden und sofort, wenn sich die Auswahl aendert
        int h = farmBlocks.hashCode();
        if (h != farmHash) {
            farmHash = h;
            activeCheck = 0;
        }
        boolean changed = false;
        if (--activeCheck <= 0 || active.isEmpty() && !farmBlocks.isEmpty()) {
            activeCheck = 100;
            changed = refreshActive(mc, p);
        }
        for (Block b : active) {
            if (!farmBlocks.contains(b)) {
                changed = refreshActive(mc, p);
                break;
            }
        }
        if (active.isEmpty()) {
            if (TestClient.farmMode) TestClient.stopFarm(mc);
            if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc); // essen, wehren, Lava auch beim Warten
            setStatus(mc, "Wartet auf ein passendes Werkzeug");
            lastProgress = System.currentTimeMillis();
            if (full(p)) goStorage(mc, p, "Inventar voll – ab ins Lager");
            return;
        }
        // voll mit Sachen, die nicht ins Lager gehoeren (und nach einer Weile auch kein Gestein mehr zum Wegwerfen):
        // er kann nichts mehr aufheben - warten, bis Platz ist, statt endlos von vorne anzufangen
        long nowMs = System.currentTimeMillis();
        if (noRoom(p) && !full(p)) {
            if (otherFullSince == 0) otherFullSince = nowMs;
        } else {
            otherFullSince = 0;
            otherFullSaid = false;
        }
        if (otherFullSince != 0 && nowMs - otherFullSince > 15_000L) {
            if (TestClient.farmMode) TestClient.stopFarm(mc);
            if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc);
            setStatus(mc, "Inventar voll mit anderen Sachen");
            if (!otherFullSaid) {
                otherFullSaid = true;
                say(mc, "Kies-Farm: Das Inventar ist voll mit Sachen, die nicht auf der Einlager-Liste stehen – "
                        + "ausräumen oder im Kies-Farm-Menü bei „Einlagern“ dazunehmen");
            }
            lastProgress = nowMs;
            return;
        }
        if (!TestClient.areaActive || !TestClient.farmMode || changed) {
            TestClient.startFarm(mc, active);
            markProgress(p);
        }
        if (full(p)) {
            goStorage(mc, p, "Inventar voll – ab ins Lager");
            return;
        }
        if (++toolCheckTicks >= 200) {
            toolCheckTicks = 0;
            boolean fast = hasFastTool(p);
            if (!fast && !noShovelSaid) say(mc, "Kein schnelles Werkzeug mehr – baut mit der Hand weiter (langsam)");
            noShovelSaid = !fast;
        }
        watchdog(mc, p);
    }

    private static int toolCheckTicks;
    private static boolean noShovelSaid;

    /** Irgendwo im Inventar ein Werkzeug, das einen Farm-Block schneller abbaut als die Hand (nicht fast kaputt)? */
    private static boolean hasFastTool(LocalPlayer p) {
        var inv = p.getInventory();
        for (Block b : active) {
            BlockState g = b.defaultBlockState();
            for (int i = 0; i < 36; i++) {
                ItemStack st = inv.getItem(i);
                if (st.isEmpty() || st.getDestroySpeed(g) <= 1.0f) continue;
                if (st.isDamageableItem() && st.getMaxDamage() - st.getDamageValue() <= 2) continue;
                return true;
            }
        }
        return false;
    }

    private static void goStorage(Minecraft mc, LocalPlayer p, String message) {
        TestClient.stopFarm(mc);
        say(mc, message);
        startCommands(mc, p, toStorage, Phase.TO_STORAGE);
    }

    /**
     * Ab ins Lager? Jeder Inventar-Platz ausser der Hotbar belegt, jeder Stapel von dem, was gerade herausfaellt,
     * dort voll - und es gibt etwas einzulagern (auch z.B. Kies von vorher, wenn er inzwischen Sand abbaut).
     */
    static boolean full(LocalPlayer p) {
        if (!noRoom(p)) return false;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            if (keep(inv.getItem(i))) return true;
        }
        return false;
    }

    /** Kein Platz mehr fuer das, was beim Abbauen herausfaellt (Inventar ohne Hotbar)? */
    private static boolean noRoom(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) return false;
            if (expected(st) && st.getCount() < st.getMaxStackSize()) return false;
        }
        return true;
    }

    /** Was er einlagert (Haupt-Items, evtl. Nebenprodukte) im ganzen Inventar. */
    private static int gravel(LocalPlayer p) {
        var inv = p.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (keep(st)) n += st.getCount();
        }
        return n;
    }

    /** "812/1728": was er einlagert im Inventar (ohne Hotbar) / so viel passt dort hinein. */
    static String progress(LocalPlayer p) {
        var inv = p.getInventory();
        int have = 0;
        int room = 0;
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) {
                room += 64;
            } else if (keep(st)) {
                room += expected(st) ? st.getMaxStackSize() : st.getCount();
                have += st.getCount();
            }
        }
        return have + "/" + room;
    }

    private static void markProgress(LocalPlayer p) {
        lastProgress = System.currentTimeMillis();
        lastGravelUp = lastProgress;
        lastGravel = p != null ? gravel(p) : -1;
        lastPos = p != null ? p.position() : null;
    }

    /**
     * Kein neuer Kies und kaum bewegt? Dann von vorne. Passiert das mehrmals hintereinander, faehrt er mit dem
     * Befehl zurueck zum Kies (frische Stelle statt immer wieder dasselbe Loch).
     */
    private static void watchdog(Minecraft mc, LocalPlayer p) {
        long now = System.currentTimeMillis();
        int g = gravel(p);
        Vec3 pos = p.position();
        if (g > lastGravel) {
            stuckCount = 0;
            lastGravelUp = now;
        }
        if (g != lastGravel || lastPos == null || pos.distanceToSqr(lastPos) > 9.0) {
            lastGravel = g;
            lastPos = pos;
            lastProgress = now;
            // laeuft hin und her, findet aber nie Kies: auch das ist Feststecken (nur viel spaeter)
            if (now - lastGravelUp < Math.max(300, 5 * stuckSeconds) * 1000L) return;
        }
        if (now - lastProgress < Math.max(20, stuckSeconds) * 1000L && now - lastGravelUp < Math.max(300, 5 * stuckSeconds) * 1000L) {
            return;
        }
        markProgress(p);
        closeForeignScreen(mc, p);
        if (++stuckCount >= 3 && !cmdsOf(toFarm).isEmpty()) {
            stuckCount = 0;
            TestClient.stopFarm(mc);
            say(mc, "Hängt immer wieder fest – fährt zurück zum Kies-Home");
            startCommands(mc, p, toFarm, Phase.TO_FARM);
            mustTeleport = false;
            return;
        }
        say(mc, "Kommt nicht weiter – fängt von vorne an");
        TestClient.stopFarm(mc);
        Walker.reset();
        if (!active.isEmpty()) TestClient.startFarm(mc, active);
    }

    /** Ein vom Server geoeffnetes Fenster (Kiste, Menue) blockiert den Bot: zumachen. */
    private static void closeForeignScreen(Minecraft mc, LocalPlayer p) {
        if (containerOpen(mc)) p.closeContainer();
    }

    // ---------- Befehle und Teleport ----------

    private static String dim(Minecraft mc) {
        return mc.level != null ? mc.level.dimension().identifier().toString() : "";
    }

    private static List<String> cmdsOf(String raw) {
        return DebrisMiner.commands(raw == null ? "" : raw);
    }

    private static void startCommands(Minecraft mc, LocalPlayer p, String raw, Phase next) {
        cmds.clear();
        cmds.addAll(cmdsOf(raw));
        cmdIndex = 0;
        cmdWait = 10; // erst kurz stillstehen
        cmdFrom = p.position();
        cmdDim = dim(mc);
        cmdSentAt = -1;
        tpTicks = 0;
        settleTicks = 0;
        phase = next;
        mustTeleport = true;
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
    }

    private static void sendCommands(Minecraft mc, LocalPlayer p) {
        Walker.stop(mc);
        if (TestClient.minerGuard(mc, p)) return;
        TestClient.releaseKeys(mc);
        setStatus(mc, phase == Phase.TO_STORAGE ? "Fährt ins Lager" : "Fährt zurück zum Abbau");
        if (cmdWait > 0) {
            cmdWait--;
            return;
        }
        if (mc.gui.screen() != null && !(mc.gui.screen() instanceof DeathScreen)) {
            closeForeignScreen(mc, p); // offenes Fenster schluckt sonst den Befehl
            if (mc.gui.screen() != null) return;
        }
        if (cmdIndex < cmds.size()) {
            MiscMods.sendChat(mc, cmds.get(cmdIndex++));
            cmdSentAt = tickCounter;
            cmdWait = Math.max(1, cmdDelay) * 20;
            return;
        }
        phase = phase == Phase.TO_STORAGE ? Phase.WAIT_STORAGE : Phase.WAIT_FARM;
        tpTicks = 0;
        settleTicks = 0;
    }

    /** Ist der Teleport passiert? Welt gewechselt, weit weg, oder Positions-Paket nach dem Befehl und versetzt. */
    private static boolean teleported(Minecraft mc, LocalPlayer p) {
        if (cmds.isEmpty()) return true; // keine Befehle: Lager und Kies liegen am selben Ort
        if (!dim(mc).equals(cmdDim)) return true;
        double d2 = p.position().distanceToSqr(cmdFrom);
        if (d2 > 24 * 24) return true;
        return cmdSentAt >= 0 && tpPacketAt >= cmdSentAt && d2 > 2.5 * 2.5;
    }

    /** Stillstehen, bis der Teleport da ist, dann noch kurz auf die Chunks warten. Ohne Teleport: Befehle nochmal. */
    private static void waitTeleport(Minecraft mc, LocalPlayer p) {
        Walker.stop(mc);
        if (TestClient.minerGuard(mc, p)) return;
        TestClient.releaseKeys(mc);
        setStatus(mc, "Wartet auf den Teleport");
        tpTicks++;
        if (teleported(mc, p)) {
            if (++settleTicks < 30) return;
            tpTries = 0;
            tpSaid = false;
            if (phase == Phase.WAIT_STORAGE) {
                phase = Phase.DEPOSIT;
                chest = null;
                storageFullSaid = false;
                storageFullAt = 0;
                arrivedAt = System.currentTimeMillis();
                tripStartGravel = gravel(p);
                menuId = -1;
                openWait = 0;
                Walker.noGrief = true; // im Lager nichts abbauen und nichts setzen
                if (!rememberFull) badChests.clear();
            } else {
                phase = Phase.FARM;
                Walker.noGrief = false;
            }
            markProgress(p);
            return;
        }
        settleTicks = 0;
        if (tpTicks < Math.max(5, tpWait) * 20) return;
        if (phase == Phase.WAIT_FARM && !mustTeleport) {
            // war nur ein Neuanfang wegen Feststecken: dann eben hier weiter
            say(mc, "Kein Teleport erkannt – baut hier weiter");
            phase = Phase.FARM;
            Walker.noGrief = false;
            markProgress(p);
            return;
        }
        // kein Teleport: nie einfach weitermachen (sonst landet der Kies in fremden Kisten oder er graebt im
        // Lager bzw. am Spawn) - Befehle nochmal
        tpTries++;
        if (tpTries <= 2) {
            say(mc, "Kein Teleport – schickt die Befehle nochmal");
        } else if (!tpSaid) {
            tpSaid = true;
            say(mc, "Immer noch kein Teleport – versucht es weiter (Befehle im Kies-Farm-Menü prüfen)");
        }
        Phase back = phase == Phase.WAIT_STORAGE ? Phase.TO_STORAGE : Phase.TO_FARM;
        // beim erneuten Versuch nicht noch einmal das Home loeschen/setzen, nur noch den letzten Befehl
        // (der eigentliche Teleport) - sonst stimmt das Kies-Home nach mehreren Versuchen trotzdem
        String raw = back == Phase.TO_STORAGE ? toStorage : toFarm;
        Vec3 from = cmdFrom;
        String fromDim = cmdDim;
        startCommands(mc, p, raw, back);
        if (back == Phase.TO_STORAGE && cmds.size() > 1) {
            String last = cmds.get(cmds.size() - 1);
            cmds.clear();
            cmds.add(last);
        }
        cmdFrom = from; // Teleport-Erkennung bezieht sich weiter auf den Ort vor dem ersten Versuch
        cmdDim = fromDim;
        cmdWait = tpTries > 2 ? 60 * 20 : 10; // spaeter nur noch einmal pro Minute
    }

    // ---------- Lager ----------

    private static boolean containerOpen(Minecraft mc) {
        return mc.player != null && mc.gui.screen() instanceof AbstractContainerScreen<?> acs
                && acs.getMenu() != mc.player.inventoryMenu;
    }

    /**
     * So viele bleiben in diesem Platz: im Inventar 1 von dem, was gerade herausfaellt (damit dort nichts anderes
     * landet). Alles andere (z.B. Kies von vorher, wenn er jetzt Sand abbaut) kommt ganz in die Kiste.
     */
    private static int keepCount(int idx, ItemStack st) {
        return idx >= 9 && keepOne && expected(st) ? 1 : 0;
    }

    /** Noch etwas abzulegen? In der Hotbar alles, im Inventar alles bis auf 1 pro Platz. */
    private static boolean hasDeposit(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!keep(st)) continue;
            if (st.getCount() > keepCount(i, st)) return true;
        }
        return false;
    }

    private static void deposit(Minecraft mc, LocalPlayer p, Level level) {
        Screen sc = mc.gui.screen();
        if (sc instanceof AbstractContainerScreen<?> acs && acs.getMenu() != p.inventoryMenu) {
            AbstractContainerMenu menu = acs.getMenu();
            if (menu instanceof ChestMenu && chest != null && (menu.containerId == menuId || openWait > 0)) {
                foreignTicks = 0;
                setStatus(mc, "Lagert in die Kiste ein");
                depositIn(mc, p, level, menu);
            } else if (++foreignTicks > 40) {
                // nicht unsere Kiste (z.B. ein Menue vom Server): zumachen, sonst geht es nicht weiter
                foreignTicks = 0;
                p.closeContainer();
            }
            lastProgress = System.currentTimeMillis();
            return;
        }
        foreignTicks = 0;
        if (sc != null && !(sc instanceof DeathScreen)) return; // Chat oder ein Menue offen: warten
        if (TestClient.minerGuard(mc, p)) return;
        if (!hasDeposit(p)) {
            finishDeposit(mc, p);
            return;
        }
        long now = System.currentTimeMillis();
        if (chest == null) {
            if (searchWait > 0) {
                // ohne Kiste: nur jede Sekunde neu suchen (der Umkreis hat viele Bloecke)
                searchWait--;
                TestClient.releaseKeys(mc);
                lastProgress = now;
                return;
            }
            chest = findChest(level, p);
            chestTries = 0;
            openWait = 0;
            menuId = -1;
            if (chest == null) {
                searchWait = 20;
                TestClient.releaseKeys(mc);
                Walker.stop(mc);
                if (now - arrivedAt < 10_000L) {
                    setStatus(mc, "Sucht Kisten"); // nach dem Teleport kommen die Chunks erst nach und nach
                    return;
                }
                setStatus(mc, "Wartet auf Platz im Lager");
                if (!storageFullSaid) {
                    storageFullSaid = true;
                    storageFullAt = now;
                    say(mc, "Keine leere Kiste mehr im Lager – versucht es jede Minute wieder");
                } else if (now - storageFullAt > 60_000L) {
                    storageFullAt = now;
                    badChests.clear(); // vielleicht wurde inzwischen Platz gemacht
                }
                lastProgress = now; // Warten ist kein Feststecken
                return;
            }
            storageFullSaid = false;
            lastProgress = now; // jede Kiste bekommt ihre eigene Wartezeit
        }
        // hingehen (ohne etwas abzubauen oder zu setzen), dann oeffnen
        Vec3 c = Vec3.atCenterOf(chest);
        if (p.getEyePosition().distanceToSqr(c) > 4.0 * 4.0) {
            setStatus(mc, "Läuft zur Kiste");
            if (!Walker.isActive()) Walker.start(chest.getX(), chest.getY(), chest.getZ(), true);
            String done;
            try {
                done = Walker.tick(mc, level, p);
            } catch (RuntimeException | LinkageError e) {
                Safe.report("Laufen", e);
                done = "Fehler";
            }
            if (done != null) {
                Walker.stop(mc);
                if (!Walker.ARRIVED.equals(done) || p.getEyePosition().distanceToSqr(c) > 4.5 * 4.5) {
                    markBad(level, chest); // nicht erreichbar: naechste Kiste
                    chest = null;
                }
            }
            depositWatchdog(mc, p, level, now);
            return;
        }
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
        setStatus(mc, "Öffnet die Kiste");
        if (!(level.getBlockState(chest).getBlock() instanceof ChestBlock) && !(level.getBlockState(chest).getBlock() instanceof BarrelBlock)) {
            chest = null; // Kiste ist weg
            return;
        }
        if (openWait > 0) {
            if (--openWait == 0 && ++chestTries >= 3) {
                markBad(level, chest); // geht nicht auf (z.B. Block darueber, Katze darauf oder geschuetzt)
                chest = null;
            }
            depositWatchdog(mc, p, level, now);
            return;
        }
        if (p.isShiftKeyDown()) return; // geduckt wuerde er den Kies auf die Kiste setzen statt sie zu oeffnen
        if (Look.aim(p, c.x, c.y, c.z, 10.0f) && mc.gameMode != null) {
            Direction face = faceToward(p, c);
            Vec3 hitAt = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hitAt, face, chest, false));
            p.swing(InteractionHand.MAIN_HAND);
            openWait = 30;
            menuId = -1;
        }
        depositWatchdog(mc, p, level, now);
    }

    /** Im Lager: eine Kiste, die nicht klappt, nach der Wartezeit auslassen. */
    private static void depositWatchdog(Minecraft mc, LocalPlayer p, Level level, long now) {
        if (now - lastProgress < Math.max(20, stuckSeconds) * 1000L) return;
        lastProgress = now;
        say(mc, "Kommt an die Kiste nicht ran – nimmt die nächste");
        if (chest != null) markBad(level, chest);
        chest = null;
        Walker.stop(mc);
    }

    /** Alles abgelegt: Statistik, Meldung, zurueck zum Kies. */
    private static void finishDeposit(Minecraft mc, LocalPlayer p) {
        Walker.noGrief = false;
        int put = Math.max(0, tripStartGravel - gravel(p));
        stored += put;
        trips++;
        say(mc, fill(Lang.t("Fahrt #: # # eingelagert – zurück zum Abbau"), Integer.toString(trips),
                Integer.toString(put), itemName()));
        startCommands(mc, p, toFarm, Phase.TO_FARM);
    }

    /** Ersetzt die # im (uebersetzten) Text der Reihe nach. */
    private static String fill(String text, String... values) {
        String out = text;
        for (String v : values) {
            int i = out.indexOf('#');
            if (i < 0) break;
            out = out.substring(0, i) + v + out.substring(i + 1);
        }
        return out;
    }

    private static Direction faceToward(LocalPlayer p, Vec3 c) {
        Vec3 e = p.getEyePosition();
        double dx = e.x - c.x;
        double dy = e.y - c.y;
        double dz = e.z - c.z;
        if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > Math.abs(dz)) return dy > 0 ? Direction.UP : Direction.DOWN;
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? Direction.EAST : Direction.WEST;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static boolean isBad(BlockPos pos) {
        Long t = badChests.get(pos.asLong());
        if (t == null) return false;
        if (System.currentTimeMillis() - t > BAD_MS) {
            badChests.remove(pos.asLong());
            return false;
        }
        return true;
    }

    private static boolean isStorage(Block b) {
        return b instanceof ChestBlock || b instanceof BarrelBlock;
    }

    /** Naechste Kiste (oder Fass) im Umkreis, die noch nicht als voll oder fremd markiert ist. */
    private static BlockPos findChest(Level level, LocalPlayer p) {
        BlockPos c = p.blockPosition();
        int r = Math.max(4, Math.min(32, chestRange));
        // die zuletzt benutzte Kiste hatte noch Platz: erst die vollmachen
        if (lastChest != null && !isBad(lastChest) && lastChest.distManhattan(c) <= 3 * r
                && isStorage(level.getBlockState(lastChest).getBlock()) && openable(level, lastChest)) {
            return lastChest;
        }
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        Vec3 eye = p.getEyePosition();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -8; dy <= 8; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos q = c.offset(dx, dy, dz);
                    Block b = level.getBlockState(q).getBlock();
                    if (!isStorage(b) || isBad(q) || !openable(level, q)) continue;
                    double d = eye.distanceToSqr(Vec3.atCenterOf(q));
                    if (d < bestD) {
                        bestD = d;
                        best = q.immutable();
                    }
                }
            }
        }
        return best;
    }

    /** Eine Kiste mit festem Block darueber geht nicht auf (Faesser schon). */
    private static boolean openable(Level level, BlockPos q) {
        return !(level.getBlockState(q).getBlock() instanceof ChestBlock) || !level.getBlockState(q.above()).isSolidRender();
    }

    /** Kiste (bei Doppelkisten beide Haelften) auslassen. */
    private static void markBad(Level level, BlockPos pos) {
        if (pos == null) return;
        long now = System.currentTimeMillis();
        badChests.put(pos.asLong(), now);
        if (pos.equals(lastChest)) lastChest = null;
        if (level == null) return;
        BlockState st = level.getBlockState(pos);
        if (st.getBlock() instanceof ChestBlock && st.hasProperty(ChestBlock.TYPE) && st.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            badChests.put(pos.relative(ChestBlock.getConnectedDirection(st)).asLong(), now);
        }
    }

    private static void click(LocalPlayer p, AbstractContainerMenu menu, int slot, int button, String type) {
        PlayerMods.clickIn(p, menu.containerId, slot, button, type);
        clickWait = Math.max(0, Math.min(10, clickPause));
    }

    /** Platz fuer diese Sorte in der Kiste: erst ein angefangener Stapel davon, sonst ein leerer Platz. */
    private static Slot roomFor(AbstractContainerMenu menu, ItemStack want) {
        Slot empty = null;
        for (Slot s : menu.slots) {
            if (s.container instanceof Inventory || !s.mayPlace(want)) continue;
            ItemStack st = s.getItem();
            if (st.isEmpty()) {
                if (empty == null) empty = s;
            } else if (ItemStack.isSameItemSameComponents(st, want) && st.getCount() < st.getMaxStackSize()) {
                return s;
            }
        }
        return empty;
    }

    /**
     * In der offenen Kiste einlagern, ein Klick pro Schritt. Liegt etwas anderes darin als das, was er farmt, ist
     * es nicht unsere Kiste (es kommen nur leere Kisten oder solche mit genau diesen Sachen in Frage).
     */
    private static void depositIn(Minecraft mc, LocalPlayer p, Level level, AbstractContainerMenu menu) {
        if (menu.containerId != menuId) {
            menuId = menu.containerId;
            openWait = 0;
            menuWait = 5; // erst warten, bis der Inhalt angekommen ist
            carryFrom = -1;
            pendingKeep = -1;
            closeAfter = false;
            clickWait = 0;
            return;
        }
        if (menuWait > 0) {
            menuWait--;
            return;
        }
        if (clickWait > 0) {
            clickWait--;
            return;
        }
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            for (Slot s : menu.slots) {
                if (!(s.container instanceof Inventory) && s.hasItem() && !ours(s.getItem())) {
                    markBad(level, chest); // fremde Sachen drin: nicht unsere Kiste
                    chest = null;
                    p.closeContainer();
                    return;
                }
            }
        }
        if (!carried.isEmpty()) {
            if (!keep(carried)) {
                // sollte nie passieren: zurueck an den Platz oder in einen freien Inventar-Platz
                click(p, menu, carryFrom >= 0 ? carryFrom : freeInvSlot(menu, carried), 0, "PICKUP");
                carryFrom = -1;
                pendingKeep = -1;
                return;
            }
            if (pendingKeep >= 0) {
                click(p, menu, pendingKeep, 1, "PICKUP"); // 1 zuruecklegen, damit der Platz belegt bleibt
                pendingKeep = -1;
                return;
            }
            Slot to = roomFor(menu, carried);
            if (to != null) {
                click(p, menu, to.index, 0, "PICKUP");
                return;
            }
            // Kiste voll: den Rest zurueck an seinen Platz
            click(p, menu, carryFrom >= 0 ? carryFrom : freeInvSlot(menu, carried), 0, "PICKUP");
            carryFrom = -1;
            closeAfter = true;
            clickWait = Math.max(clickWait, 2);
            return;
        }
        if (closeAfter) {
            markBad(level, chest); // voll
            chest = null;
            p.closeContainer();
            return;
        }
        carryFrom = -1;
        for (Slot s : menu.slots) {
            if (!(s.container instanceof Inventory)) continue;
            int idx = s.getContainerSlot();
            ItemStack st = s.getItem();
            if (idx >= 36 || !keep(st)) continue;
            int keep = keepCount(idx, st);
            if (st.getCount() <= keep) continue;
            if (roomFor(menu, st) == null) {
                markBad(level, chest); // fuer diese Sorte kein Platz mehr: voll
                chest = null;
                p.closeContainer();
                return;
            }
            if (keep == 0) {
                click(p, menu, s.index, 0, "QUICK_MOVE");
                clickWait = Math.max(clickWait, 1);
                return;
            }
            // ganzen Stapel nehmen, 1 zuruecklegen, den Rest in die Kiste
            click(p, menu, s.index, 0, "PICKUP");
            carryFrom = s.index;
            pendingKeep = s.index;
            return;
        }
        // alles abgelegt: diese Kiste hat noch Platz - beim naechsten Mal zuerst sie
        lastChest = chest;
        p.closeContainer();
        chest = null;
    }

    /**
     * Platz im Spieler-Inventar dieses Menues (Menue-Nummer) fuer das Item in der Hand: ein angefangener Stapel
     * davon oder ein leerer Platz; sonst -999 (= daneben klicken, nur als allerletzter Ausweg).
     */
    private static int freeInvSlot(AbstractContainerMenu menu, ItemStack carried) {
        int empty = -999;
        for (Slot s : menu.slots) {
            if (!(s.container instanceof Inventory) || s.getContainerSlot() >= 36) continue;
            ItemStack st = s.getItem();
            if (ItemStack.isSameItemSameComponents(st, carried) && st.getCount() < st.getMaxStackSize()) return s.index;
            if (st.isEmpty() && empty == -999) empty = s.index;
        }
        return empty;
    }

    // ---------- Tod ----------

    /** Vom Block-Bot oder aus dem eigenen Tick: gestorben. */
    static void died(Minecraft mc) {
        if (!running || phase == Phase.DEAD) return;
        phase = Phase.DEAD;
        deadTicks = 0;
        aliveTicks = 0;
        deaths++;
        Walker.noGrief = false;
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
        if (TestClient.farmMode) TestClient.stopFarm(mc);
        LocalPlayer p = mc.player;
        String where = p != null ? " (" + p.getBlockX() + " " + p.getBlockY() + " " + p.getBlockZ() + ")" : "";
        say(mc, Lang.t("Gestorben – steht wieder auf und fährt zurück zum Abbau") + where);
    }

    private static void dead(Minecraft mc, LocalPlayer p) {
        setStatus(mc, "Steht wieder auf");
        if (mc.gui.screen() instanceof DeathScreen || p.isDeadOrDying()) {
            aliveTicks = 0;
            if (++deadTicks >= 40) {
                deadTicks = 0;
                p.respawn();
                if (mc.gui.screen() instanceof DeathScreen) mc.gui.setScreen(null);
            }
            return;
        }
        if (!p.isAlive()) return;
        if (++aliveTicks >= 40) startCommands(mc, p, toFarm, Phase.TO_FARM);
    }

    // =====================================================================================
    // Menue
    // =====================================================================================

    static String statusNote() {
        if (!enabled) return Lang.t("Aus");
        return Lang.t("Läuft") + ": " + Lang.t(status.isEmpty() ? "Baut ab" : status);
    }

    static String statsNote() {
        long min = running ? Math.max(0, (System.currentTimeMillis() - startedAt) / 60_000L) : 0;
        String time = min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
        return fill(Lang.t("Eingelagert: # # in # Fahrten · Tode: # · Läuft seit #"),
                Long.toString(stored), itemName(), Integer.toString(trips), Integer.toString(deaths), time);
    }

    /** Knopf "Jetzt ins Lager": nicht warten, bis das Inventar voll ist. */
    private static void storageNow() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (!enabled || p == null) return;
        if (!running) begin(mc);
        if (phase != Phase.FARM) return;
        goStorage(mc, p, "Fährt jetzt ins Lager");
    }

    static Screen screen(Screen parent) {
        return new ModuleScreen(parent, "Kies-Farm", f -> {
            noteChoice(); // gerade gewaehlte Bloecke gleich auf der Einlager-Liste zeigen
            f.description("Baut Kies ab (oder die gewählten Blöcke), bis jeder Inventar-Platz (außer der Hotbar) "
                    + "voll ist. Dann schickt er die Befehle zum Lager, lagert alles in leere Kisten ein, schickt die "
                    + "Befehle zurück und macht weiter. Er hört nie von selbst auf: Hängt er fest, fängt er von "
                    + "vorne an, findet er nichts, gräbt er unter der Erde weiter.");
            f.section("Abbauen und Einlagern");
            f.wideButton(Lang.t("Abbauen") + ": " + blocksLabel(), false,
                    () -> Minecraft.getInstance().gui.setScreen(new PickerScreen(Minecraft.getInstance().gui.screen(),
                            "Kies-Farm: Abbauen (mehrere möglich)", PickerScreen.Kind.BLOCK,
                            PickerScreen.ofSet(farmBlocks), null, null)));
            f.wideButton(Lang.t("Einlagern") + ": " + itemsLabel(), false,
                    () -> Minecraft.getInstance().gui.setScreen(new PickerScreen(Minecraft.getInstance().gui.screen(),
                            "Kies-Farm: Einlagern (mehrere möglich)", PickerScreen.Kind.ITEM,
                            PickerScreen.ofSet(depositItems), null, null)));
            f.toggle("Nebenprodukte wegwerfen (z.B. Feuerstein)", () -> throwFlint, v -> throwFlint = v, true);
            f.note("Abbauen: ein oder mehrere Blöcke (z.B. Kies und Sand). Braucht einer ein Werkzeug (z.B. eine "
                    + "Spitzhacke für Stein), baut er ihn nur ab, solange eins da ist.");
            f.note("Einlagern: Was er im Lager in die Kisten legt und nie wegwirft – dazu immer, was beim Abbauen "
                    + "herausfällt (bei Stein also Bruchstein, das lernt er selbst). Jeder Block, den du zum Abbauen "
                    + "wählst, kommt von selbst auf die Liste: So legt er auch das ab, was noch von vorher im "
                    + "Inventar ist. Was er nicht mehr mitnehmen soll, nimmst du dort heraus; Fundstücke wie Kohle "
                    + "kannst du dazunehmen.");
            f.section("Befehle");
            f.text("Zum Lager", () -> toStorage, v -> toStorage = v, DEF_TO_STORAGE, 256, () -> DEF_TO_STORAGE);
            f.text("Zurück zum Abbau", () -> toFarm, v -> toFarm = v, DEF_TO_FARM, 256, () -> DEF_TO_FARM);
            f.note("Mehrere Befehle mit ; trennen, sie gehen nacheinander raus. Beispiel zum Lager: altes Home "
                    + "löschen, neues Home setzen, zum Lager teleportieren.");
            f.slider("Pause zwischen Befehlen (Sekunden)", 1, 10, () -> cmdDelay, v -> cmdDelay = v, 2);
            f.slider("Auf den Teleport warten (Sekunden)", 5, 60, () -> tpWait, v -> tpWait = v, 20);
            f.note("Ohne erkannten Teleport legt er nie etwas ab: Er schickt dann den Teleport-Befehl noch einmal.");
            f.section("Lager");
            f.slider("Kisten suchen im Umkreis (Blöcke)", 4, 32, () -> chestRange, v -> chestRange = v, 16);
            f.toggle("In jedem Inventar-Platz 1 Stück lassen", () -> keepOne, v -> keepOne = v, true);
            f.toggle("Volle Kisten merken", () -> rememberFull, v -> rememberFull = v, true);
            f.slider("Pause zwischen Klicks in der Kiste (Ticks)", 0, 5, () -> clickPause, v -> clickPause = v, 1);
            f.note("Er legt nur in leere Kisten, Fässer oder Kisten, in denen nur Sachen von seiner Einlager-Liste "
                    + "liegen. Kisten mit anderen Sachen lässt er in Ruhe. Im Lager baut er nichts ab und setzt "
                    + "nichts. Volle Kisten öffnet er bei den nächsten Fahrten nicht noch einmal (30 Minuten lang).");
            f.section("Abbauen");
            f.slider("Von vorne, wenn er so lange hängt (Sekunden)", 20, 300, () -> stuckSeconds,
                    v -> stuckSeconds = v, 60);
            f.note("Nichts an Wasser, lieber unter der Erde, gräbt sich direkt zum nächsten Block. Hängt er "
                    + "dreimal hintereinander fest, fährt er mit dem Befehl zurück zum Abbau. Gestein wirft er "
                    + "weg, damit nur die Ausbeute ins Inventar kommt; bei Kies nimmt er eine Schaufel mit "
                    + "Behutsamkeit lieber als eine mit Glück (sonst gibt es mehr Feuerstein).");
            f.wideButton("Abbau-Einstellungen", false,
                    () -> Minecraft.getInstance().gui.setScreen(new BlockScreen(f, true)));
            f.wideButton("Jetzt ins Lager", false, KiesFarm::storageNow);
            f.note(KiesFarm::statusNote);
            f.note(KiesFarm::statsNote);
            f.footer(() -> enabled, v -> {
                if (v != enabled) toggle();
            });
        });
    }
}
