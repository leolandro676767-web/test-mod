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
 * Rohstoff-Farm (frueher Kies-Farm, dazu Block-Bot, Bereich und Koordinaten): ein Modul mit drei Modi.
 * "Bloecke suchen" baut die gewaehlten Bloecke in der Naehe ab, z.B. Kies, Sand, Holz oder Erze (mit allem vom
 * Abbauen: Werkzeug, Essen, Monster, Lava, Ersticken, Fackeln); findet er nichts, graebt er unter der Erde weiter.
 * "Bereich" baut alles zwischen zwei Ecken ab und schaltet sich aus, wenn alles abgebaut und eingelagert ist.
 * "Zu Koordinaten" laeuft nur hin (stirbt er, steht er wieder auf und laeuft weiter).
 * Beim Abbauen geht es, bis jeder Inventar-Platz ausser der Hotbar voll ist. Beim Start zaehlt er auf Wunsch
 * zuerst alle Kisten im Lager, ein kleines Fenster zeigt die Zaehler. Was beim Abbauen herausfaellt, lernt er
 * selbst (bei Stein z.B. Bruchstein); Nebenprodukte wie Feuerstein wirft er auf Wunsch weg.
 * Dann schickt er die Befehle zum Lager (Home-System), legt alles von der Einlager-Liste in leere Kisten (beim
 * Bloecke-Suchen bleibt in jedem Inventar-Platz 1 Stueck, damit dort nichts anderes landet), schickt die Befehle
 * zurueck und macht weiter. Jeder einmal gewaehlte Block kommt auf die Einlager-Liste: so legt er auch das von
 * vorher ab, statt es wegzuwerfen. Haengt er fest, faengt er von vorne an.
 *
 * Teleport: erkannt am Positions-Paket des Servers (ClientPacketListenerMixin) oder an einem grossen Sprung bzw.
 * Welt-Wechsel. Ohne erkannten Teleport legt er nie etwas ab - er schickt die Befehle einfach wieder.
 */
public final class KiesFarm {
    private KiesFarm() {
    }

    // ---------- Einstellungen (Praefix "kf.") ----------

    static final String DEF_TO_STORAGE = "/delhome farm; /sethome farm; /home lager";
    static final String DEF_TO_FARM = "/home farm";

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
    public static boolean hud = true;                  // kleines Fenster im Bild (Zaehler)
    public static int hudCorner = 3;                   // 0 oben links, 1 oben rechts, 2 unten links, 3 unten rechts
    public static boolean countStorage = true;         // beim Start zuerst alle Kisten im Lager durchzaehlen
    /** Insgesamt gefarmt (ueber alle Sitzungen), gespeichert als "kf.total" in TestConfig. */
    static long totalFarmed;

    // Modi
    static final int BLOCKS = 0;
    static final int AREA = 1;
    static final int GOTO = 2;
    static final String[] MODES = {"Blöcke suchen", "Bereich", "Zu Koordinaten"};
    public static int mode = BLOCKS;
    public static boolean throwStone = false;          // Bereich: Gestein und Erde wegwerfen statt einlagern
    /** Bereich: was beim Abbauen herausgefallen ist (gelernt). Gespeichert als "kf.area" in TestConfig. */
    static final Set<Item> areaItems = new LinkedHashSet<>();

    // ---------- Zustand ----------

    private enum Phase { FARM, TO_STORAGE, WAIT_STORAGE, SCAN, DEPOSIT, DROP, TO_FARM, WAIT_FARM, DEAD, COLLECT }

    // ---------- Bots: statt ins Lager per TPA zum Hauptaccount und dort abwerfen ----------

    static final int UNLOAD_STORAGE = 0;
    static final int UNLOAD_DROP = 1;
    /** Abgeben: ins Lager (Kisten) oder zum Hauptaccount teleportieren und abwerfen. Setzt der Hauptaccount. */
    public static int unload = UNLOAD_STORAGE;
    /** TPA-Befehl fuers Abgeben (Vorlage wie im Bots-Menue, siehe Swarm.tpaChat). */
    public static String dropTpa = "/tpa";
    // Weg zum Lager: 0 = mit Befehlen (Teleport), 1 = laufen (fuer Server ohne /home und /tpa)
    public static int travel = 0;
    public static int storeX = 0;                       // Lager-Platz zum Hinlaufen
    public static int storeY = 64;
    public static int storeZ = 0;
    public static String storeDim = "";                // Welt des Lager-Platzes ("" = noch nicht eingetragen)
    static final String[] TRAVELS = {"Mit Befehlen", "Laufen"};
    private static int dropTicks;
    private static boolean dropTrip;          // diese Fahrt geht zum Hauptaccount (nicht ins Lager)

    /** Abwerfen statt einlagern: nur als Bot und nur, wenn der Hauptaccount bekannt ist. */
    static boolean dropping() {
        return unload == UNLOAD_DROP && Bots.bot && dropTarget() != null;
    }

    /** Befehle fuer die Abgabe-Fahrt: normal die Lager-Befehle, beim Abwerfen mit der TPA statt des Lager-Teleports. */
    static String storageCmds() {
        if (!dropping()) return toStorage;
        return dropCommands(toStorage, Swarm.tpaChat(dropTpa, dropTarget(), selfName()));
    }

    private static String selfName() {
        Minecraft mc = Minecraft.getInstance();
        return mc == null ? "" : mc.getUser().getName();
    }

    /**
     * Lager-Befehle ohne den letzten (das ist der Teleport ins Lager) und dafuer die TPA. Aus
     * "/delhome farm; /sethome farm; /home lager" wird "/delhome farm; /sethome farm; /tpa Ichim_1912": das Home
     * "farm" stimmt also weiter, und "Zurueck zur Farm" bringt ihn nach dem Abwerfen wieder hin.
     */
    static String dropCommands(String storage, String tpaLine) {
        List<String> c = new ArrayList<>(cmdsOf(storage));
        if (!c.isEmpty()) c.remove(c.size() - 1);
        c.add(tpaLine);
        return String.join("; ", c);
    }

    /** An wen abgeben: der verbundene Hauptaccount, sonst der eingetragene. */
    private static String dropTarget() {
        String h = Swarm.hostName();
        if (SwarmNet.validName(h)) return h;
        String m = Bots.mainName == null ? "" : Bots.mainName.strip();
        return SwarmNet.validName(m) ? m : null;
    }

    /** Beim Hauptaccount: nacheinander die gefarmten Sachen abwerfen, dann zurueck zum Abbau. */
    private static void drop(Minecraft mc, LocalPlayer p) {
        Walker.stop(mc);
        if (TestClient.minerGuard(mc, p)) return;
        TestClient.releaseKeys(mc);
        setStatus(mc, "Gibt die Sachen ab");
        if (containerOpen(mc)) {
            closeForeignScreen(mc, p); // eine offene Kiste o.ae. wuerde die Klicks ins Inventar schlucken
            return;
        }
        if (dropTicks++ == 0) tripStartGravel = gravel(p);
        // erst zum Hauptaccount drehen (waagrecht: dann fliegt alles rund 3 Bloecke weit, also vor ihn)
        if (!faceTarget(mc, p) && dropTicks < 20) return;
        if (dropTicks % 3 != 0) return; // ruhig nacheinander, nicht alles in einem Tick
        int slot = nextDropSlot(p);
        if (slot < 0 || dropTicks > 60 * 20) {
            finishDrop(mc, p);
            return;
        }
        throwSlot(mc, p, slot);
    }

    /** Menue-Platz (9-35 Inventar, 36-44 Hotbar) in den Inventar-Platz umrechnen (Hotbar = 0-8). */
    static int invIndex(int menuSlot) {
        return menuSlot >= 36 ? menuSlot - 36 : menuSlot;
    }

    /**
     * Naechster Platz zum Abwerfen: dasselbe, was er sonst einlagert (mit "1 Stück lassen" bleibt dort eines).
     * Ruestung, Zweithand und Werkbank-Felder nie. -1 = alles abgegeben.
     */
    private static int nextDropSlot(LocalPlayer p) {
        var slots = p.inventoryMenu.slots;
        for (int i = 9; i < Math.min(45, slots.size()); i++) {
            ItemStack st = slots.get(i).getItem();
            if (!st.isEmpty() && keep(st) && st.getCount() > keepCount(p, invIndex(i), st)) return i;
        }
        return -1;
    }

    /** Einen Platz abwerfen: ganz (wie Strg+Q) oder, wenn eines bleiben soll, alles bis auf eines. */
    private static void throwSlot(Minecraft mc, LocalPlayer p, int slot) {
        if (mc.gameMode == null) return;
        int id = p.inventoryMenu.containerId;
        ItemStack st = p.inventoryMenu.slots.get(slot).getItem();
        if (keepCount(p, invIndex(slot), st) <= 0) {
            mc.gameMode.handleContainerInput(id, slot, 1, net.minecraft.world.inventory.ContainerInput.THROW, p);
            return;
        }
        // aufnehmen, eines zuruecklegen, den Rest nach vorne werfen
        mc.gameMode.handleContainerInput(id, slot, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, p);
        mc.gameMode.handleContainerInput(id, slot, 1, net.minecraft.world.inventory.ContainerInput.PICKUP, p);
        mc.gameMode.handleContainerInput(id, -999, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, p);
    }

    /** Waagrecht zum Hauptaccount drehen. true = ausgerichtet (oder er ist nicht zu sehen). */
    private static boolean faceTarget(Minecraft mc, LocalPlayer p) {
        String target = dropTarget();
        if (target == null || mc.level == null) return true;
        for (var o : mc.level.players()) {
            if (o == p || !o.getGameProfile().name().equalsIgnoreCase(target)) continue;
            double dx = o.getX() - p.getX();
            double dz = o.getZ() - p.getZ();
            if (dx * dx + dz * dz < 1.0) {
                // steht direkt auf ihm: einfach geradeaus werfen
                return Look.turnNow(p, p.getYRot(), 0.0f, 30.0f, 25.0f, 3.0f);
            }
            return Look.aimNow(p, o.getX(), p.getEyeY(), o.getZ(), 3.0f);
        }
        return true;
    }

    /** Alles abgeworfen: Statistik, Meldung, zurueck zum Abbau (wie nach dem Einlagern). */
    private static void finishDrop(Minecraft mc, LocalPlayer p) {
        int put = Math.max(0, tripStartGravel - gravel(p));
        stored += put;
        trips++;
        countTrip = false;
        dropTrip = false;
        if (finalTrip) {
            finish(mc, fill(Lang.t("Bereich fertig, # # abgegeben – Rohstoff-Farm aus"), Integer.toString(put),
                    itemName()));
            return;
        }
        say(mc, fill(Lang.t("Fahrt #: # # abgegeben – zurück zum Abbau"), Integer.toString(trips),
                Integer.toString(put), itemName()));
        TestConfig.save();
        startCommands(mc, p, toFarm, Phase.TO_FARM);
    }

    private static Phase phase = Phase.FARM;
    private static boolean running;
    private static int runMode = BLOCKS;      // der Modus, mit dem er gestartet wurde

    // Bereich
    private static boolean areaDone;          // alles abgebaut: noch den Rest einlagern, dann aus
    private static String areaDoneMsg = "";
    private static boolean finalTrip;         // diese Fahrt ins Lager ist die letzte
    private static Block toolBlock;           // wartet auf ein Werkzeug fuer diesen Block (nur fast kaputte da)
    private static boolean toolWaitSaid;

    // Zu Koordinaten
    private static int gotoWait;
    private static int gotoFails;
    private static BlockPos gotoAt;
    private static String status = "";
    private static long statusSince;                    // seit wann dieser Stand gilt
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
    // zu Fuss statt mit Befehlen
    private static boolean walkTrip;                    // diese Fahrt wird gelaufen
    private static BlockPos walkGoal;                   // wohin (beim Abgeben: laufend der Hauptaccount)
    private static BlockPos returnPos;                  // dort hat er vor der Fahrt abgebaut
    private static String returnDim = "";
    private static BlockPos collectFrom;                // von hier zu den Sachen gelaufen (danach zurueck)
    private static BlockPos baseAt;                     // dort hat er zuletzt eingelagert (in der Naehe: vorsichtig)
    private static int walkWait;
    private static int walkFails;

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
    private static long farmed;               // in dieser Sitzung aufgehoben
    private static boolean countTrip;         // diese Fahrt ins Lager war nur zum Zaehlen (beim Start)
    // Lagerbestand: je Kiste (Doppelkiste einmal) die Zahl der Sachen von der Einlager-Liste
    private static final Map<Long, Integer> stock = new HashMap<>();
    private static boolean stockKnown;
    private static boolean rescanWanted;
    private static boolean scanning;
    private static boolean scanCollected;
    private static final List<BlockPos> scanList = new ArrayList<>();
    private static BlockPos scanPos;
    private static int scanTotal;
    private static int scanDone;
    private static int scanTries;
    private static int scanOpenWait;
    private static int scanMenu = -1;
    private static int scanWait;
    private static long stored;
    private static int trips;
    private static int deaths;

    // =====================================================================================
    // Farm-Bloecke und was herausfaellt
    // =====================================================================================

    /** Der Modus, der gerade laeuft (sonst der eingestellte). */
    static int curMode() {
        return Math.floorMod(running ? runMode : mode, 3);
    }

    /** Aus Pickup: ein eigenes Item ist beim Abbau von source aufgetaucht. */
    static void learnDrop(Block source, ItemStack st) {
        // Werkzeug, Waffen und Ruestung faellt nie aus einem Block (z.B. beim Tod neben dem Abbau)
        if (source == null || st == null || st.isEmpty() || st.isDamageableItem()) return;
        if (curMode() == AREA) {
            // Bereich: alles, was beim Abbauen herausfaellt, wird eingelagert
            if (areaItems.add(st.getItem())) TestConfig.save();
            return;
        }
        Block fb = farmBlock(source);
        if (fb == null) return;
        drops.computeIfAbsent(fb, b -> new HashMap<>()).merge(st.getItem(), st.getCount(), Integer::sum);
        // das Haupt-Item (bei Stein Bruchstein) kommt auf die Einlager-Liste: wechselt man spaeter den Block, legt er
        // auch das noch ab, statt es als Gestein wegzuwerfen
        Item main = mainItem(fb);
        if (main == st.getItem() && offered.add(main) && depositItems.add(main)) TestConfig.save();
    }

    /** Der gewaehlte Block zu einem abgebauten: er selbst oder (Erze) die andere Variante, sonst null. */
    static Block farmBlock(Block b) {
        if (b == null) return null;
        if (farmBlocks.contains(b)) return b;
        if (!TestClient.minerVariant) return null;
        Block alt = TestClient.oreVariant(b);
        return alt != null && farmBlocks.contains(alt) ? alt : null;
    }

    /** Das Block-Item eines Farm-Blocks oder seiner Erz-Variante (z.B. mit Behutsamkeit abgebaut)? */
    private static boolean blockItem(Block b, Item it) {
        if (b.asItem() == it) return true;
        Block alt = TestClient.minerVariant ? TestClient.oreVariant(b) : null;
        return alt != null && alt.asItem() == it;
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
            if (blockItem(b, it) || mainItem(b) == it) return true;
        }
        return false;
    }

    /** Faellt gerade beim Abbauen heraus (fuer "Inventar voll" und das 1 Stueck pro Platz)? */
    private static boolean expected(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        if (curMode() == AREA) return areaItem(st);
        Item it = st.getItem();
        for (Block b : active.isEmpty() ? farmBlocks : active) {
            if (mainItem(b) == it) return true;
        }
        return false;
    }

    /** Faellt beim Abbau eines Farm-Blocks heraus (Haupt-Item oder Nebenprodukt wie Feuerstein)? */
    static boolean isDrop(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        if (curMode() == AREA) return areaItems.contains(st.getItem());
        if (isMain(st)) return true;
        for (Block b : farmBlocks) {
            if (blockItem(b, st.getItem())) return true;
            Map<Item, Integer> m = drops.get(b);
            if (m != null && m.containsKey(st.getItem())) return true;
        }
        return false;
    }

    static boolean isByproduct(ItemStack st) {
        return curMode() != AREA && isDrop(st) && !isMain(st);
    }

    /** Bereich: ist beim Abbauen herausgefallen (keine Fackeln: die braucht er selbst). */
    private static boolean areaItem(ItemStack st) {
        return areaItems.contains(st.getItem()) && !st.isDamageableItem() && !st.is(Items.TORCH)
                && !st.is(Items.SOUL_TORCH);
    }

    /**
     * Behalten und einlagern: Haupt-Items, alles von der Einlager-Liste (auch von frueher gewaehlten Bloecken),
     * Nebenprodukte nur, wenn er sie nicht wegwerfen soll. Im Bereich alles, was herausgefallen ist (Gestein und
     * Erde nur, wenn er sie nicht wegwerfen soll).
     */
    static boolean keep(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        if (curMode() == AREA) return listed(st) || areaItem(st) && !(throwStone && TestClient.isStone(st));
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
        if (curMode() == AREA) return keep(st);
        if (isMain(st) || !throwFlint && isDrop(st)) return true;
        return source != null && farmBlock(source) != null && st != null && !st.isEmpty() && listed(st);
    }

    /** "Kies" (nur ein Block und nichts anderes auf der Einlager-Liste), sonst "Stück". */
    static String itemName() {
        if (curMode() == BLOCKS && farmBlocks.size() == 1) {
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
            if (TestClient.worn(it)) continue; // fast kaputt: wird weggelegt, nicht benutzt
            return true;
        }
        return false;
    }

    /** Aus dem Abbauen: ein Werkzeug ist kaputt - gleich neu pruefen, welche Bloecke noch gehen. */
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
            stop(mc, "Rohstoff-Farm aus");
        }
        TestConfig.save();
    }

    /** Ein anderer Bot oder Modus startet: Rohstoff-Farm still ausschalten. */
    static void off(Minecraft mc) {
        if (!enabled && !running) return;
        enabled = false;
        stop(mc, "Rohstoff-Farm aus");
    }

    private static void begin(Minecraft mc) {
        running = true;
        runMode = Math.floorMod(mode, 3);
        phase = Phase.FARM;
        areaDone = false;
        finalTrip = false;
        dropTrip = false;
        toolBlock = null;
        gotoWait = 0;
        gotoFails = 0;
        gotoAt = null;
        TestClient.gotoResult = null;
        chest = null;
        stuckCount = 0;
        tpSaid = false;
        startedAt = System.currentTimeMillis();
        stored = 0;
        farmed = 0;
        trips = 0;
        deaths = 0;
        stock.clear();
        stockKnown = false;
        scanning = false;
        countTrip = false;
        Walker.noGrief = false;
        markProgress(mc.player);
        if (runMode == GOTO) {
            say(mc, fill(Lang.t("Rohstoff-Farm an: läuft zu # # #"), Integer.toString(TestClient.gx),
                    Integer.toString(TestClient.gy), Integer.toString(TestClient.gz)));
            return;
        }
        if (runMode == AREA) {
            String error = TestClient.checkArea();
            if (error != null) {
                finish(mc, Lang.t("Rohstoff-Farm") + ": " + Lang.t(error));
                return;
            }
            TestClient.newArea();
        }
        say(mc, Lang.t("Rohstoff-Farm an") + " · " + Lang.t(MODES[runMode]));
        // im Bereich erst zaehlen, wenn er weiss, was dort herausfaellt (sonst beim ersten Einlagern)
        if (countStorage && !dropping() && mc.player != null && (runMode == BLOCKS || !areaItems.isEmpty())) {
            // erst ins Lager und alle Kisten durchschauen, damit gleich angezeigt werden kann, wie viel dort liegt
            countTrip = true;
            say(mc, "Zählt zuerst das Lager");
            startCommands(mc, mc.player, storageCmds(), Phase.TO_STORAGE);
        }
    }

    /** Fertig (Bereich abgebaut, angekommen) oder es geht nicht: ausschalten, mit Meldung. */
    private static void finish(Minecraft mc, String message) {
        enabled = false;
        stop(mc, message);
        TestConfig.save();
    }

    private static void stop(Minecraft mc, String message) {
        if (!running) return;
        running = false;
        areaDone = false;
        finalTrip = false;
        dropTrip = false;
        toolBlock = null;
        TestClient.stopBot(mc);
        Walker.noGrief = false;
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
        if (mc.player != null && containerOpen(mc)) mc.player.closeContainer();
        walkTrip = false;
        Pickup.Loot.stop(mc); // Sachen holen gehoert zur Farm
        collectFrom = null;
        phase = Phase.FARM;
        chest = null;
        scanning = false;
        scanPos = null;
        if (message != null) say(mc, message);
    }

    private static void say(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal("1912: " + Lang.t(text)));
    }

    private static void setStatus(Minecraft mc, String text) {
        if (!text.equals(status)) statusSince = System.currentTimeMillis();
        status = text;
        if (++statusTicks >= 10) {
            statusTicks = 0;
            String line = Lang.t("Rohstoff-Farm") + " · " + Lang.t(text);
            if (mc.player != null && (phase == Phase.TO_STORAGE || phase == Phase.WAIT_STORAGE || phase == Phase.DEPOSIT
                    || phase == Phase.DROP)) {
                line += " · " + progress(mc.player);
            }
            TestClient.showLine(mc, line);
        }
    }

    /** Aus ClientPacketListenerMixin (Haupt-Thread): der Server hat den Spieler versetzt. */
    public static void onTeleportPacket() {
        tpPacketAt = tickCounter;
        StorageTrip.tpPacketAt = System.currentTimeMillis(); // auch fuer die Lager-Fahrt von Debris/Tunnel Miner
    }

    // =====================================================================================
    // Tick
    // =====================================================================================

    /** Jeden Tick, vor dem Abbauen (TestClient.runArea). */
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
        if (running && Math.floorMod(mode, 3) != runMode) stop(mc, null); // Modus gewechselt: neu anfangen
        if (!running) begin(mc);
        if (!running) return; // ging nicht (z.B. Bereich zu gross)

        if (phase != Phase.DEAD && (p.isDeadOrDying() || mc.gui.screen() instanceof DeathScreen)) died(mc);

        switch (phase) {
            case FARM -> farm(mc, p);
            case TO_STORAGE, TO_FARM -> {
                if (walkTrip) walkTrip(mc, p);
                else sendCommands(mc, p);
            }
            case WAIT_STORAGE, WAIT_FARM -> waitTeleport(mc, p);
            case SCAN -> scan(mc, p, level);
            case DEPOSIT -> deposit(mc, p, level);
            case DROP -> drop(mc, p);
            case DEAD -> dead(mc, p);
            case COLLECT -> collect(mc, p);
        }
    }

    // ---------- Farmen ----------

    private static void farm(Minecraft mc, LocalPlayer p) {
        if (runMode == GOTO) {
            walkTo(mc, p);
            return;
        }
        if (runMode == AREA) {
            area(mc, p);
            return;
        }
        if (farmBlocks.isEmpty()) {
            // nichts gewaehlt: nicht irgendetwas abbauen
            if (TestClient.farmMode) TestClient.stopFarm(mc);
            if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc); // essen, wehren, Lava auch beim Warten
            setStatus(mc, "Kein Block gewählt");
            if (!noBlockSaid) {
                noBlockSaid = true;
                say(mc, "Rohstoff-Farm: erst einen Block wählen (im Rohstoff-Farm-Menü)");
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
        if (otherFull(mc, p)) return;
        if (!TestClient.areaActive || !TestClient.farmMode || !TestClient.blockMode || changed) {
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

    /**
     * Voll mit Sachen, die nicht ins Lager gehoeren (und nach einer Weile auch kein Gestein mehr zum Wegwerfen):
     * er kann nichts mehr aufheben - warten, bis Platz ist, statt endlos von vorne anzufangen. true = wartet.
     */
    private static boolean otherFull(Minecraft mc, LocalPlayer p) {
        long nowMs = System.currentTimeMillis();
        if (noRoom(p) && !full(p)) {
            if (otherFullSince == 0) otherFullSince = nowMs;
        } else {
            otherFullSince = 0;
            otherFullSaid = false;
        }
        if (otherFullSince == 0 || nowMs - otherFullSince <= 15_000L) return false;
        if (TestClient.farmMode) TestClient.stopFarm(mc);
        if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc);
        setStatus(mc, "Inventar voll mit anderen Sachen");
        if (!otherFullSaid) {
            otherFullSaid = true;
            say(mc, "Rohstoff-Farm: Das Inventar ist voll mit Sachen, die nicht auf der Einlager-Liste stehen – "
                    + "ausräumen oder im Rohstoff-Farm-Menü bei „Einlagern“ dazunehmen");
        }
        lastProgress = nowMs;
        return true;
    }

    // ---------- Bereich ----------

    /** Bereich: alles zwischen den Ecken abbauen; ist alles weg, den Rest einlagern und ausschalten. */
    private static void area(Minecraft mc, LocalPlayer p) {
        if (areaDone) {
            if (hasDeposit(p)) {
                finalTrip = true;
                TestClient.stopFarm(mc);
                say(mc, Lang.t(areaDoneMsg) + " – " + Lang.t("bringt den Rest ins Lager"));
                startCommands(mc, p, storageCmds(), Phase.TO_STORAGE);
            } else {
                finish(mc, Lang.t(areaDoneMsg) + " – " + Lang.t("Rohstoff-Farm aus"));
            }
            return;
        }
        if (toolBlock != null) {
            if (harvestable(p, toolBlock)) {
                toolBlock = null; // wieder ein Werkzeug da: weiter
            } else {
                if (TestClient.farmMode) TestClient.stopFarm(mc);
                if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc);
                setStatus(mc, "Wartet auf ein passendes Werkzeug");
                if (!toolWaitSaid) {
                    toolWaitSaid = true;
                    say(mc, Lang.t("Kein passendes Werkzeug für") + " " + toolBlock.getName().getString() + " – "
                            + Lang.t("wartet, bis eins da ist"));
                }
                lastProgress = System.currentTimeMillis();
                if (full(p)) goStorage(mc, p, "Inventar voll – ab ins Lager");
                return;
            }
        }
        if (otherFull(mc, p)) return;
        boolean mining = TestClient.areaActive && TestClient.farmMode && !TestClient.blockMode && !TestClient.gotoMode;
        if (mining && TestClient.areaChanged()) {
            TestClient.stopFarm(mc); // Ecken im Menue geaendert: mit dem neuen Bereich weiter
            mining = false;
        }
        if (!mining) {
            String error = TestClient.startFarmArea(mc);
            if (error != null) {
                finish(mc, Lang.t("Rohstoff-Farm") + ": " + Lang.t(error));
                return;
            }
            markProgress(p);
        }
        if (full(p)) {
            goStorage(mc, p, "Inventar voll – ab ins Lager");
            return;
        }
        watchdog(mc, p);
    }

    /** Aus dem Abbauen: im Bereich ist nichts mehr abzubauen (message: "Bereich fertig ..."). */
    static void areaFinished(Minecraft mc, String message) {
        if (!running || runMode != AREA) return;
        areaDone = true;
        areaDoneMsg = message == null ? "Bereich fertig" : message;
    }

    /** Aus dem Abbauen (Bereich): fuer diesen Block sind nur noch fast kaputte Werkzeuge da - warten. */
    static void waitTool(Block b) {
        toolBlock = b;
        toolWaitSaid = false;
    }

    /** Aus dem Abbauen: ein Block ist abgebaut (Fortschritt, auch wenn nichts davon eingelagert wird). */
    static void minedOne() {
        long now = System.currentTimeMillis();
        lastProgress = now;
        lastGravelUp = now;
        stuckCount = 0;
    }

    // ---------- Zu Koordinaten ----------

    /** Mit der Wegsuche zum Ziel; angekommen ist Schluss. Klappt es nicht, nach kurzer Pause noch einmal. */
    private static void walkTo(Minecraft mc, LocalPlayer p) {
        BlockPos target = new BlockPos(TestClient.gx, TestClient.gy, TestClient.gz);
        if (TestClient.areaActive && TestClient.gotoMode) {
            if (!target.equals(gotoAt)) TestClient.stopArea(mc, null); // Ziel im Menue geaendert: neu starten
            return; // laeuft (TestClient.runGoto)
        }
        String result = TestClient.gotoResult;
        TestClient.gotoResult = null;
        if (result != null && target.equals(gotoAt)) {
            if (Walker.ARRIVED.equals(result)) {
                finish(mc, fill(Lang.t("Angekommen bei # # # – Rohstoff-Farm aus"), Integer.toString(target.getX()),
                        Integer.toString(target.getY()), Integer.toString(target.getZ())));
                return;
            }
            gotoFails++;
            gotoWait = 100;
            if (gotoFails == 1 || gotoFails % 10 == 0) {
                say(mc, Lang.t(result) + " – " + Lang.t("versucht es gleich noch einmal"));
            }
        }
        if (gotoWait > 0) {
            gotoWait--;
            if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc);
            setStatus(mc, "Wartet kurz");
            return;
        }
        gotoAt = target;
        if (TestClient.beginGoto(mc) != null) gotoWait = 100;
    }

    /** Irgendwo im Inventar ein Werkzeug, das einen Farm-Block schneller abbaut als die Hand (nicht fast kaputt)? */
    private static boolean hasFastTool(LocalPlayer p) {
        var inv = p.getInventory();
        for (Block b : active) {
            BlockState g = b.defaultBlockState();
            for (int i = 0; i < 36; i++) {
                ItemStack st = inv.getItem(i);
                if (st.isEmpty() || st.getDestroySpeed(g) <= 1.0f) continue;
                if (TestClient.worn(st)) continue;
                return true;
            }
        }
        return false;
    }

    private static void goStorage(Minecraft mc, LocalPlayer p, String message) {
        TestClient.stopFarm(mc);
        say(mc, dropping() ? "Fährt zum Hauptaccount und gibt alles ab" : message);
        startCommands(mc, p, storageCmds(), Phase.TO_STORAGE);
    }

    /**
     * Ab ins Lager? Jeder Inventar-Platz ausser der Hotbar belegt, jeder Stapel von dem, was gerade herausfaellt,
     * dort voll - und es gibt etwas einzulagern (auch z.B. Kies von vorher, wenn er inzwischen Sand abbaut).
     */
    static boolean full(LocalPlayer p) {
        // nur, wenn es etwas einzulagern gibt (ohne den Stapel Baubloecke und das 1 Stueck pro Platz) - sonst
        // fuhr er mit einem Inventar voller Bruchstein ins Lager, lagerte nichts ein und kam wieder
        return noRoom(p) && hasDeposit(p);
    }

    /**
     * Ein Stapel Baubloecke (der groesste, z.B. Bruchstein oder Erde) bleibt immer im Inventar: damit baut er
     * Bruecken und Saeulen, ohne sie steht er sonst in Loechern und auf Saeulen fest. Platz (0-35) oder -1.
     */
    static int buildReserve(LocalPlayer p) {
        var inv = p.getInventory();
        int best = -1;
        int bestN = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!(st.getItem() instanceof net.minecraft.world.item.BlockItem bi)
                    || !TestClient.isBuildBlock(bi.getBlock())) {
                continue;
            }
            if (st.getCount() > bestN) {
                bestN = st.getCount();
                best = i;
            }
        }
        return best;
    }

    /**
     * Kein Platz mehr fuer das, was beim Abbauen herausfaellt (Inventar ohne Hotbar)? Im Bereich (viele Sorten):
     * sobald kein Platz mehr frei ist.
     */
    private static boolean noRoom(LocalPlayer p) {
        var inv = p.getInventory();
        boolean area = curMode() == AREA;
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) return false;
            if (!area && expected(st) && st.getCount() < st.getMaxStackSize()) return false;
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
        if (++stuckCount >= 3 && runMode == BLOCKS && !walking() && !cmdsOf(toFarm).isEmpty()) {
            stuckCount = 0;
            TestClient.stopFarm(mc);
            say(mc, "Hängt immer wieder fest – fährt zurück zum Farm-Home");
            startCommands(mc, p, toFarm, Phase.TO_FARM);
            mustTeleport = false;
            return;
        }
        say(mc, "Kommt nicht weiter – fängt von vorne an");
        TestClient.stopFarm(mc);
        Walker.reset();
        if (runMode == AREA) {
            TestClient.startFarmArea(mc);
        } else if (!active.isEmpty()) {
            TestClient.restartFarm(mc, active);
        }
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
        if (walking()) {
            startWalk(mc, p, next);
            return;
        }
        walkTrip = false;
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
        // Abwerfen beim Hauptaccount: ihm ueber die Verbindung auf dem PC sagen, dass gleich eine TPA kommt
        dropTrip = next == Phase.TO_STORAGE && dropping();
        if (dropTrip) SwarmNet.report("TPAME");
    }

    private static void sendCommands(Minecraft mc, LocalPlayer p) {
        Walker.stop(mc);
        if (TestClient.minerGuard(mc, p)) return;
        TestClient.releaseKeys(mc);
        setStatus(mc, phase != Phase.TO_STORAGE ? "Fährt zurück zum Abbau"
                : dropTrip ? "Fährt zum Hauptaccount" : "Fährt ins Lager");
        if (cmdWait > 0) {
            cmdWait--;
            return;
        }
        if (mc.gui.screen() != null && !(mc.gui.screen() instanceof DeathScreen)) {
            // offenes Fenster schluckt sonst den Befehl (ein TPA-Menue klickt TpaConfirm gleich selbst an)
            if (!TpaConfirm.busy()) closeForeignScreen(mc, p);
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
            arrived(mc, p, phase == Phase.WAIT_STORAGE);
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
            say(mc, "Immer noch kein Teleport – versucht es weiter (Befehle im Rohstoff-Farm-Menü prüfen)");
        }
        Phase back = phase == Phase.WAIT_STORAGE ? Phase.TO_STORAGE : Phase.TO_FARM;
        // beim erneuten Versuch nicht noch einmal das Home loeschen/setzen, nur noch den letzten Befehl
        // (der eigentliche Teleport) - sonst stimmt das Kies-Home nach mehreren Versuchen trotzdem
        String raw = back == Phase.TO_STORAGE ? storageCmds() : toFarm;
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

    /** Angekommen (Teleport oder zu Fuss): im Lager einlagern bzw. beim Hauptaccount abwerfen, sonst weiter abbauen. */
    private static void arrived(Minecraft mc, LocalPlayer p, boolean storage) {
        walkTrip = false;
        if (storage) baseAt = p.blockPosition();
        if (storage && dropTrip) {
            phase = Phase.DROP; // beim Hauptaccount: abwerfen
            dropTicks = 0;
            markProgress(p);
            return;
        }
        if (storage) {
            Walker.noGrief = true; // im Lager nichts abbauen und nichts setzen
            if (!rememberFull) badChests.clear();
            // erst alle Kisten durchzaehlen (beim ersten Mal und auf Wunsch), dann einlagern
            if ((countStorage && !stockKnown || rescanWanted) && mc.level != null) {
                startScan(mc, p, mc.level);
            } else {
                enterDeposit(p);
            }
        } else if (!startCollect(mc, p)) {
            phase = Phase.FARM;
            Walker.noGrief = false;
            status = ""; // "Baut ab" statt noch "Läuft zurück zum Abbau"
        }
        markProgress(p);
    }

    // ---------- Zu Fuss (Server ohne /home und /tpa) ----------

    /** Laeuft er zum Lager, statt Befehle zu schicken? */
    static boolean walking() {
        return travel == 1;
    }

    /** Welt fuer den Lager-Platz (wie beim Laufen verglichen). */
    static String dimOf(Minecraft mc) {
        return dim(mc);
    }

    /** Fahrt zu Fuss beginnen: zum Lager (oder zum Hauptaccount) und danach zurueck dorthin, wo er abgebaut hat. */
    private static void startWalk(Minecraft mc, LocalPlayer p, Phase next) {
        walkTrip = true;
        walkFails = 0;
        walkWait = 10; // erst kurz stillstehen
        phase = next;
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
        dropTrip = next == Phase.TO_STORAGE && dropping();
        if (next == Phase.TO_STORAGE) {
            returnPos = p.blockPosition();
            returnDim = dim(mc);
            walkGoal = dropTrip ? null : storeDim.isEmpty() ? null : new BlockPos(storeX, storeY, storeZ);
            if (!dropTrip && walkGoal == null) {
                finish(mc, "Erst den Lager-Platz eintragen („Hier“ an den Kisten) – Rohstoff-Farm aus");
            }
        } else {
            walkGoal = returnPos;
        }
        gotoAt = null;
        TestClient.gotoResult = null;
    }

    /** Fahrt zu Fuss: mit der Wegsuche hin. Angekommen geht es weiter wie nach einem Teleport. */
    private static void walkTrip(Minecraft mc, LocalPlayer p) {
        boolean storage = phase == Phase.TO_STORAGE;
        boolean toMain = storage && dropTrip;
        BlockPos goal = toMain ? dropGoal(mc, p) : walkGoal;
        boolean going = TestClient.areaActive && TestClient.gotoMode;
        setStatus(mc, !storage ? "Läuft zurück zum Abbau" : toMain ? "Läuft zum Hauptaccount" : "Läuft ins Lager");
        if (goal == null) {
            if (going) TestClient.stopArea(mc, null);
            if (toMain) {
                if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc);
                setStatus(mc, "Wartet auf die Position des Hauptaccounts");
                return;
            }
            arrived(mc, p, storage); // kein Ziel (z.B. noch nirgends abgebaut): gleich hier weiter
            return;
        }
        String want = toMain ? "" : storage ? storeDim : returnDim;
        if (!want.isEmpty() && !want.equals(dim(mc))) {
            if (going) TestClient.stopArea(mc, null);
            finish(mc, storage ? "Der Lager-Platz ist in einer anderen Welt – dorthin kann er nicht laufen"
                    : "Der Abbau ist in einer anderen Welt – dorthin kann er nicht laufen");
            return;
        }
        int reach = toMain ? 3 : 2;
        // zurueck zum Abbau: steht er ueber seinem Loch, ist er da (hinunter kaeme er oft nur fallend)
        if (near(p, goal, reach) || !storage && hnear(p, goal, 2)) {
            if (going) TestClient.stopArea(mc, null);
            arrived(mc, p, storage);
            return;
        }
        // beim Lager und beim Hauptaccount nichts abbauen und nichts setzen (sonst graebt er sich durch die Basis)
        BlockPos base = storage ? goal : baseAt;
        boolean careful = base != null && near(p, base, chestRange + 12);
        if (going) {
            if (careful != Walker.noGrief || gotoAt == null || goal.distManhattan(gotoAt) > 3) {
                Walker.noGrief = careful;
                gotoAt = goal; // neu planen (Hauptaccount weitergelaufen oder jetzt in der Naehe der Basis)
                Walker.retarget(goal.getX(), goal.getY(), goal.getZ());
            }
            return;
        }
        String result = TestClient.gotoResult;
        TestClient.gotoResult = null;
        if (result != null && gotoAt != null) {
            if (Walker.ARRIVED.equals(result) && near(p, goal, reach + 2)) {
                arrived(mc, p, storage);
                return;
            }
            if (!storage && hnear(p, goal, 6)) {
                arrived(mc, p, false); // kein Weg hinunter in sein Loch: hier weiter abbauen
                return;
            }
            walkFails++;
            walkWait = 100;
            if (walkFails == 1 || walkFails % 10 == 0) {
                say(mc, Lang.t(result) + " – " + Lang.t("versucht es gleich noch einmal"));
            }
        }
        if (walkWait > 0) {
            walkWait--;
            if (!TestClient.minerGuard(mc, p)) TestClient.releaseKeys(mc);
            return;
        }
        if (TestClient.minerGuard(mc, p)) return;
        Walker.noGrief = careful;
        gotoAt = goal;
        if (TestClient.beginGotoTo(mc, goal.getX(), goal.getY(), goal.getZ()) != null) walkWait = 100;
    }

    /** Waagrecht hoechstens r Bloecke weg (egal wie hoch oder tief)? */
    static boolean hnear(LocalPlayer p, BlockPos goal, int r) {
        BlockPos b = p.blockPosition();
        long dx = b.getX() - goal.getX();
        long dz = b.getZ() - goal.getZ();
        return dx * dx + dz * dz <= (long) r * r;
    }

    /** Waagrecht hoechstens r Bloecke weg (und nicht viel hoeher oder tiefer)? */
    static boolean near(LocalPlayer p, BlockPos goal, int r) {
        BlockPos b = p.blockPosition();
        long dx = b.getX() - goal.getX();
        long dz = b.getZ() - goal.getZ();
        return dx * dx + dz * dz <= (long) r * r && Math.abs(b.getY() - goal.getY()) <= 4;
    }

    /** Beim Abgeben zu Fuss: der Hauptaccount (sichtbar genau, sonst seine zuletzt gemeldete Stelle), null = unbekannt. */
    private static BlockPos dropGoal(Minecraft mc, LocalPlayer p) {
        String target = dropTarget();
        if (target != null && mc.level != null) {
            for (var o : mc.level.players()) {
                if (o != p && o.getGameProfile().name().equalsIgnoreCase(target)) return o.blockPosition();
            }
        }
        return Swarm.hostSpot(mc);
    }

    // ---------- Lager ----------

    /** Im Lager angekommen (oder fertig gezaehlt): jetzt einlagern. */
    private static void enterDeposit(LocalPlayer p) {
        phase = Phase.DEPOSIT;
        chest = null;
        storageFullSaid = false;
        storageFullAt = 0;
        arrivedAt = System.currentTimeMillis();
        tripStartGravel = gravel(p);
        menuId = -1;
        openWait = 0;
    }

    // ---------- Lager zaehlen ----------

    /** Kennung einer Kiste: bei Doppelkisten fuer beide Haelften dieselbe. */
    private static long canon(Level level, BlockPos q) {
        BlockState st = level.getBlockState(q);
        if (st.getBlock() instanceof ChestBlock && st.hasProperty(ChestBlock.TYPE) && st.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            long other = q.relative(ChestBlock.getConnectedDirection(st)).asLong();
            return Math.min(q.asLong(), other);
        }
        return q.asLong();
    }

    /** Wie viel von der Einlager-Liste in der offenen Kiste liegt. */
    private static int countOurs(AbstractContainerMenu menu) {
        int n = 0;
        for (Slot s : menu.slots) {
            if (s.container instanceof Inventory) continue;
            ItemStack st = s.getItem();
            if (keep(st)) n += st.getCount();
        }
        return n;
    }

    /** Beim Einlagern: was jetzt in dieser Kiste liegt, fuer den Lagerbestand merken. */
    private static void noteStock(Level level, BlockPos pos, AbstractContainerMenu menu) {
        if (pos != null && level != null) stock.put(canon(level, pos), countOurs(menu));
    }

    static long stockTotal() {
        long n = 0;
        for (int v : stock.values()) n += v;
        return n;
    }

    /**
     * Alle Kisten und Faesser im Umkreis (Doppelkisten einmal) in eine kurze Reihenfolge bringen - immer die
     * naechste vom letzten Platz aus - und dann der Reihe nach oeffnen und zaehlen.
     */
    private static void startScan(Minecraft mc, LocalPlayer p, Level level) {
        scanList.clear();
        stock.clear();
        scanCollected = false;
        scanWait = 0;
        scanTotal = 0;
        scanDone = 0;
        scanPos = null;
        scanning = true;
        stockKnown = false;
        rescanWanted = false;
        phase = Phase.SCAN;
        arrivedAt = System.currentTimeMillis();
        lastProgress = arrivedAt;
    }

    /** Alle Kisten im Umkreis einsammeln und in eine kurze Reihenfolge bringen. */
    private static void collectScan(LocalPlayer p, Level level) {
        scanList.clear();
        BlockPos c = p.blockPosition();
        int r = Math.max(4, Math.min(64, chestRange));
        Set<Long> seen = new HashSet<>();
        List<BlockPos> all = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -8; dy <= 8; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos q = c.offset(dx, dy, dz);
                    if (!isStorage(level.getBlockState(q).getBlock()) || !openable(level, q)) continue;
                    if (seen.add(canon(level, q))) all.add(q.immutable());
                }
            }
        }
        BlockPos at = c;
        while (!all.isEmpty()) {
            int best = 0;
            double bestD = Double.MAX_VALUE;
            for (int i = 0; i < all.size(); i++) {
                double d = all.get(i).distSqr(at);
                if (d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
            at = all.remove(best);
            scanList.add(at);
        }
        scanTotal = scanList.size();
    }

    /** Die Kisten der Reihe nach: hingehen, oeffnen, zaehlen, schliessen. Danach einlagern. */
    private static void scan(Minecraft mc, LocalPlayer p, Level level) {
        long now = System.currentTimeMillis();
        Screen sc = mc.gui.screen();
        if (sc instanceof AbstractContainerScreen<?> acs && acs.getMenu() != p.inventoryMenu) {
            AbstractContainerMenu menu = acs.getMenu();
            if (menu instanceof ChestMenu && scanPos != null) {
                foreignTicks = 0;
                if (menu.containerId != scanMenu) {
                    scanMenu = menu.containerId;
                    scanOpenWait = 0;
                    scanWait = 5; // erst warten, bis der Inhalt angekommen ist
                    return;
                }
                if (scanWait > 0) {
                    scanWait--;
                    return;
                }
                stock.put(canon(level, scanPos), countOurs(menu));
                scanDone++;
                scanPos = null;
                p.closeContainer();
                lastProgress = now;
            } else if (++foreignTicks > 40) {
                foreignTicks = 0;
                p.closeContainer();
            }
            return;
        }
        foreignTicks = 0;
        if (sc != null && !(sc instanceof DeathScreen)) return; // Chat oder ein Menue offen: warten
        if (TestClient.minerGuard(mc, p)) return;
        if (!scanCollected) {
            // nach dem Teleport kommen die Chunks erst nach und nach: kurz warten, ohne Kisten bis 10 s weiter suchen
            TestClient.releaseKeys(mc);
            setStatus(mc, "Sucht Kisten");
            lastProgress = now;
            if (now - arrivedAt < 3000L || ++scanWait % 20 != 1) return;
            collectScan(p, level);
            if (scanList.isEmpty() && now - arrivedAt < 10_000L) return;
            scanCollected = true;
            scanWait = 0;
        }
        if (scanPos == null) {
            if (scanList.isEmpty()) {
                finishScan(mc, p);
                return;
            }
            scanPos = scanList.remove(0);
            scanTries = 0;
            scanOpenWait = 0;
            scanMenu = -1;
            lastProgress = now;
        }
        setStatus(mc, fill(Lang.t("Zählt das Lager (#/#)"), Integer.toString(scanDone + 1), Integer.toString(scanTotal)));
        if (!isStorage(level.getBlockState(scanPos).getBlock())) {
            scanPos = null; // weg: auslassen
            return;
        }
        if (now - lastProgress > 20_000L) {
            scanPos = null; // kommt nicht hin oder sie geht nicht auf: auslassen
            Walker.stop(mc);
            return;
        }
        Vec3 c = Vec3.atCenterOf(scanPos);
        if (p.getEyePosition().distanceToSqr(c) > 4.0 * 4.0) {
            if (!Walker.isActive()) Walker.start(scanPos.getX(), scanPos.getY(), scanPos.getZ(), true);
            String done;
            try {
                done = Walker.tick(mc, level, p);
            } catch (RuntimeException | LinkageError e) {
                Safe.report("Laufen", e);
                done = "Fehler";
            }
            if (done != null) {
                Walker.stop(mc);
                if (!Walker.ARRIVED.equals(done) || p.getEyePosition().distanceToSqr(c) > 4.5 * 4.5) scanPos = null;
            }
            return;
        }
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
        if (scanOpenWait > 0) {
            if (--scanOpenWait == 0 && ++scanTries >= 3) scanPos = null; // geht nicht auf: auslassen
            return;
        }
        if (p.isShiftKeyDown()) return;
        if (Look.aim(p, c.x, c.y, c.z, 10.0f) && mc.gameMode != null) {
            Direction face = faceToward(p, c);
            Vec3 hitAt = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hitAt, face, scanPos, false));
            TestClient.swingArm(p, InteractionHand.MAIN_HAND);
            scanOpenWait = 30;
            scanMenu = -1;
        }
    }

    private static void finishScan(Minecraft mc, LocalPlayer p) {
        scanning = false;
        stockKnown = true;
        say(mc, fill(Lang.t("Lager gezählt: # # in # Kisten"), InfoHud.num(stockTotal()), itemName(),
                Integer.toString(stock.size())));
        enterDeposit(p);
        markProgress(p);
    }

    private static boolean containerOpen(Minecraft mc) {
        return mc.player != null && mc.gui.screen() instanceof AbstractContainerScreen<?> acs
                && acs.getMenu() != mc.player.inventoryMenu;
    }

    /**
     * So viele bleiben in diesem Platz: im Inventar 1 von dem, was gerade herausfaellt (damit dort nichts anderes
     * landet). Alles andere (z.B. Kies von vorher, wenn er jetzt Sand abbaut) kommt ganz in die Kiste.
     */
    private static int keepCount(LocalPlayer p, int idx, ItemStack st) {
        if (idx == buildReserve(p)) return st.getCount(); // Baubloecke fuer Bruecken und Saeulen bleiben da
        return idx >= 9 && keepOne && curMode() != AREA && expected(st) ? 1 : 0;
    }

    /** Noch etwas abzulegen? In der Hotbar alles, im Inventar alles bis auf 1 pro Platz. */
    private static boolean hasDeposit(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!keep(st)) continue;
            if (st.getCount() > keepCount(p, i, st)) return true;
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
            TestClient.swingArm(p, InteractionHand.MAIN_HAND);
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
        if (finalTrip) {
            // Bereich fertig und alles eingelagert: Schluss
            trips++;
            finish(mc, fill(Lang.t("Bereich fertig, # # eingelagert – Rohstoff-Farm aus"), Integer.toString(put),
                    itemName()));
            return;
        }
        if (countTrip && put == 0) {
            say(mc, "Lager gezählt – fährt zum Abbau");
        } else {
            trips++;
            say(mc, fill(Lang.t("Fahrt #: # # eingelagert – zurück zum Abbau"), Integer.toString(trips),
                    Integer.toString(put), itemName()));
        }
        countTrip = false;
        TestConfig.save(); // "Insgesamt gefarmt" nicht verlieren
        startCommands(mc, p, toFarm, Phase.TO_FARM);
    }

    // ---------- Zaehler und Anzeige ----------

    /** Aus dem Mixin (Haupt-Thread): der Spieler hat ein Item aufgehoben. Beim Abbauen zaehlt es als gefarmt. */
    public static void onPickup(ItemStack stack, int amount) {
        if (!running || runMode == GOTO || phase != Phase.FARM || amount <= 0 || !keep(stack)) return;
        farmed += amount;
        totalFarmed += amount;
    }

    static boolean hudVisible() {
        return enabled && hud;
    }

    static String hudTitle() {
        int m = curMode();
        return Lang.t("Rohstoff-Farm") + " · " + (m == BLOCKS ? blocksLabel() : Lang.t(MODES[m]));
    }

    /** Zeilen fuer das kleine Fenster: {Beschriftung, Wert}. */
    static List<String[]> hudLines(LocalPlayer p) {
        List<String[]> l = new ArrayList<>();
        long ms = running ? Math.max(0, System.currentTimeMillis() - startedAt) : 0;
        if (curMode() == GOTO) {
            int x = TestClient.gx;
            int y = TestClient.gy;
            int z = TestClient.gz;
            l.add(new String[] {Lang.t("Ziel"), x + " " + y + " " + z});
            if (p != null) {
                long d = Math.round(Math.sqrt(p.distanceToSqr(x + 0.5, y, z + 0.5)));
                l.add(new String[] {Lang.t("Entfernung"), InfoHud.num(d)});
            }
            l.add(new String[] {Lang.t("Läuft seit"), duration(ms)});
            return l;
        }
        l.add(new String[] {Lang.t("Gefarmt"), InfoHud.num(farmed)});
        l.add(new String[] {Lang.t("Läuft seit"), duration(ms)});
        l.add(new String[] {Lang.t("Insgesamt"), InfoHud.num(totalFarmed)});
        l.add(new String[] {Lang.t("Im Inventar"), InfoHud.num(p != null ? gravel(p) : 0)});
        l.add(new String[] {Lang.t("Im Lager"), stockText()});
        if (curMode() == AREA) {
            l.add(new String[] {Lang.t("Noch abzubauen"),
                    TestClient.areaLeft >= 0 && running ? InfoHud.num(TestClient.areaLeft) : "–"});
        }
        if (ms >= 60_000L) l.add(new String[] {Lang.t("Pro Stunde"), InfoHud.num(farmed * 3_600_000L / ms)});
        return l;
    }

    private static String stockText() {
        if (scanning) return fill(Lang.t("zählt #/#"), Integer.toString(scanDone), Integer.toString(scanTotal));
        if (stockKnown) return InfoHud.num(stockTotal());
        if (!countStorage) return "–";
        return curMode() == AREA && areaItems.isEmpty() ? Lang.t("beim ersten Einlagern") : Lang.t("noch nicht gezählt");
    }

    /** "0:42" bzw. "1:05:42". */
    private static String duration(long ms) {
        long s = ms / 1000;
        long h = s / 3600;
        long m = (s / 60) % 60;
        long sec = s % 60;
        return h > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, sec)
                : String.format(java.util.Locale.ROOT, "%d:%02d", m, sec);
    }

    /** Knopf "Lager jetzt zaehlen": beim naechsten Mal im Lager alles durchzaehlen - laeuft er, gleich hinfahren. */
    private static void recount() {
        rescanWanted = true;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (enabled && running && phase == Phase.FARM && p != null && runMode != GOTO && !areaDone) {
            countTrip = true;
            goStorage(mc, p, "Fährt ins Lager und zählt alle Kisten");
        }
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
        int r = Math.max(4, Math.min(64, chestRange));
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
        clickWait = Math.max(0, Math.min(200, clickPause));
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
                    noteStock(level, chest, menu);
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
            noteStock(level, chest, menu);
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
            int keep = keepCount(p, idx, st);
            if (st.getCount() <= keep) continue;
            if (roomFor(menu, st) == null) {
                noteStock(level, chest, menu);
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
        noteStock(level, chest, menu);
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

    // ---------- Warnungen und Sachen von der Todesstelle ----------

    /** Fuer die Warnung beim Hauptaccount: zweimal hintereinander ohne Fortschritt, oder zu Fuss kein Weg. */
    static boolean stuckFlag() {
        return running && (stuckCount >= 2 || walkTrip && walkFails >= 3);
    }

    /** Fuer die Warnung beim Hauptaccount: wartet schon 20 Sekunden auf ein passendes Werkzeug. */
    static boolean toolFlag() {
        return running && phase == Phase.FARM && "Wartet auf ein passendes Werkzeug".equals(status)
                && System.currentTimeMillis() - statusSince > 20_000L;
    }

    /** Fuer die Warnung beim Hauptaccount: im Lager ist keine Kiste mit Platz. */
    static boolean fullFlag() {
        return running && phase == Phase.DEPOSIT && storageFullSaid;
    }

    /** Zurueck am Abbau: liegen noch Sachen von einem Tod in der Naehe? Dann erst die holen. */
    private static boolean startCollect(Minecraft mc, LocalPlayer p) {
        if (!Bots.collectAfterDeath || Pickup.Loot.spot == null || !Pickup.Loot.start(mc, p, dim(mc))) return false;
        phase = Phase.COLLECT;
        collectFrom = p.blockPosition();
        say(mc, "Holt seine Sachen von der Todesstelle");
        return true;
    }

    private static void collect(Minecraft mc, LocalPlayer p) {
        markProgress(p); // Hinlaufen und Einsammeln ist kein Feststecken
        setStatus(mc, Pickup.Loot.collecting() ? "Sammelt seine Sachen ein" : "Läuft zu seinen Sachen");
        if (Pickup.Loot.tick(mc, p)) return;
        BlockPos from = collectFrom;
        collectFrom = null;
        if (from != null && !hnear(p, from, 16)) {
            // weiter weg: zurueck zum Abbau (zu Fuss oder mit den Befehlen der Farm)
            if (walking()) {
                returnPos = from;
                returnDim = dim(mc);
                startWalk(mc, p, Phase.TO_FARM);
            } else {
                startCommands(mc, p, toFarm, Phase.TO_FARM);
            }
            return;
        }
        phase = Phase.FARM;
        Walker.noGrief = false;
        status = "";
        markProgress(p);
    }

    // ---------- Tod ----------

    /** Vom Abbauen oder aus dem eigenen Tick: gestorben. */
    static void died(Minecraft mc) {
        if (!running || phase == Phase.DEAD) return;
        // die Sachen liegen jetzt dort: nach dem Aufstehen holen (Bots-Menue: "Nach dem Tod die Sachen holen")
        if (runMode != GOTO && mc.player != null) Pickup.Loot.died(mc.player.blockPosition(), dim(mc));
        if (walking() && phase == Phase.FARM && mc.player != null) {
            returnPos = mc.player.blockPosition(); // nach dem Aufstehen dorthin zuruecklaufen
            returnDim = dim(mc);
        }
        walkTrip = false;
        phase = Phase.DEAD;
        deadTicks = 0;
        aliveTicks = 0;
        deaths++;
        if (scanning) rescanWanted = true; // beim naechsten Mal im Lager von vorne zaehlen
        scanning = false;
        scanPos = null;
        Walker.noGrief = false;
        Walker.stop(mc);
        TestClient.releaseKeys(mc);
        TestClient.stopBot(mc);
        LocalPlayer p = mc.player;
        String where = p != null ? " (" + p.getBlockX() + " " + p.getBlockY() + " " + p.getBlockZ() + ")" : "";
        say(mc, Lang.t(runMode == GOTO ? "Gestorben – steht wieder auf und läuft weiter"
                : "Gestorben – steht wieder auf und fährt zurück zum Abbau") + where);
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
        if (++aliveTicks < 40) return;
        if (runMode == GOTO) {
            phase = Phase.FARM; // einfach wieder hinlaufen
            gotoAt = null;
            markProgress(p);
        } else {
            startCommands(mc, p, toFarm, Phase.TO_FARM);
        }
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
        if (curMode() == GOTO) return Lang.t("Läuft seit") + " " + time;
        return fill(Lang.t("Eingelagert: # # in # Fahrten · Tode: # · Läuft seit #"),
                Long.toString(stored), itemName(), Integer.toString(trips), Integer.toString(deaths), time);
    }

    /** Knopf "Jetzt ins Lager": nicht warten, bis das Inventar voll ist. */
    private static void storageNow() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (!enabled || p == null) return;
        if (!running) begin(mc);
        if (!running || phase != Phase.FARM || runMode == GOTO || areaDone) return;
        goStorage(mc, p, "Fährt jetzt ins Lager");
    }

    static Screen screen(Screen parent) {
        return new ModuleScreen(parent, "Rohstoff-Farm", f -> {
            noteChoice(); // gerade gewaehlte Bloecke gleich auf der Einlager-Liste zeigen
            Minecraft mc = Minecraft.getInstance();
            int m = Math.floorMod(mode, 3);
            f.description("Abbauen und einlagern in einem Modul: „Blöcke suchen“ baut die gewählten Blöcke in der "
                    + "Nähe ab (z.B. Kies, Sand, Holz oder Erze), „Bereich“ alles zwischen zwei Ecken, „Zu "
                    + "Koordinaten“ läuft nur hin. Ist das Inventar voll, schickt er die Befehle zum Lager, lagert "
                    + "alles in Kisten ein, schickt die Befehle zurück und macht weiter. Hängt er fest, fängt er von "
                    + "vorne an.");
            f.section("Was er macht");
            f.choice("Modus", MODES, () -> Math.floorMod(mode, 3), v -> mode = v, BLOCKS);
            if (m == BLOCKS) {
                f.wideButton(Lang.t("Abbauen") + ": " + blocksLabel(), false,
                        () -> mc.gui.setScreen(new PickerScreen(mc.gui.screen(),
                                "Rohstoff-Farm: Abbauen (mehrere möglich)", PickerScreen.Kind.BLOCK,
                                PickerScreen.ofSet(farmBlocks), null, null)), true);
                f.wideButton("Anvisierten Block dazunehmen", false, () -> {
                    // der Block, auf den man vor dem Oeffnen des Menues geschaut hat
                    if (TestClient.lookedAt(mc, farmBlocks, "Rohstoff-Farm", false)) f.refresh();
                }, true);
                f.toggle("Erze auch als Tiefenschiefer-Erz (und umgekehrt)", () -> TestClient.minerVariant,
                        v -> TestClient.minerVariant = v, true);
                f.slider("Reichweite (Chunks)", 1, 32, () -> TestClient.searchChunks, v -> TestClient.searchChunks = v, 6);
                f.slider("Höhe (Blöcke)", 2, 384, () -> TestClient.searchHeight, v -> TestClient.searchHeight = v, 12);
                f.note("Er baut alle gewählten Blöcke ab, den nächsten zuerst – lieber unter der Erde und nichts an "
                        + "Wasser. Braucht einer ein Werkzeug (z.B. eine Spitzhacke für Stein), baut er ihn nur ab, "
                        + "solange eins da ist. Findet er nichts mehr, gräbt er unter der Erde weiter, bis er wieder "
                        + "etwas findet.");
            } else if (m == AREA) {
                f.coords("Ecke 1", () -> new int[] {TestClient.ax1, TestClient.ay1, TestClient.az1}, v -> {
                    TestClient.ax1 = v[0];
                    TestClient.ay1 = v[1];
                    TestClient.az1 = v[2];
                });
                f.coords("Ecke 2", () -> new int[] {TestClient.ax2, TestClient.ay2, TestClient.az2}, v -> {
                    TestClient.ax2 = v[0];
                    TestClient.ay2 = v[1];
                    TestClient.az2 = v[2];
                });
                f.note(() -> {
                    long dx = Math.abs((long) TestClient.ax2 - TestClient.ax1) + 1;
                    long dy = Math.abs((long) TestClient.ay2 - TestClient.ay1) + 1;
                    long dz = Math.abs((long) TestClient.az2 - TestClient.az1) + 1;
                    return Lang.t("Größe: ") + dx + " x " + dy + " x " + dz + " = " + (dx * dy * dz)
                            + Lang.t(" Blöcke (max. 500000)");
                });
                f.toggle("Von oben nach unten (Schicht für Schicht)", () -> TestClient.areaTopDown,
                        v -> TestClient.areaTopDown = v, true);
                f.toggle("Gestein und Erde wegwerfen", () -> throwStone, v -> throwStone = v, false);
                f.toggle("Bereichsrahmen", () -> RenderMods.miningShowArea, v -> RenderMods.miningShowArea = v, true);
                f.note("Baut alles zwischen den beiden Ecken ab und lagert ein, was herausfällt. Ist alles abgebaut, "
                        + "bringt er den Rest ins Lager und schaltet sich aus. Ist ein Teil zu weit weg, läuft er "
                        + "erst hin. Kisten, Fässer und andere Behälter baut er nie ab. „Gestein und Erde wegwerfen“: "
                        + "Bruchstein, Erde, Kies und Co. wirft er weg, statt sie einzulagern (außer sie stehen auf der "
                        + "Einlager-Liste).");
            } else {
                f.coords("Ziel", () -> new int[] {TestClient.gx, TestClient.gy, TestClient.gz}, v -> {
                    TestClient.gx = v[0];
                    TestClient.gy = v[1];
                    TestClient.gz = v[2];
                });
                f.toggle("Unterwegs Blöcke abbauen", () -> TestClient.autoMine, v -> TestClient.autoMine = v, true);
                f.toggle("Ziel hervorheben", () -> RenderMods.miningHighlight, v -> RenderMods.miningHighlight = v,
                        true);
                f.note(() -> enabled && TestClient.gotoMode ? Walker.status(mc) : Lang.t("Bereit"));
                f.note("Sucht den besten Weg zum Ziel: läuft gerade Strecken am Stück, springt auf Stufen und über "
                        + "Lücken, schwimmt und baut nur ab, wenn es nicht anders geht. Angekommen, schaltet er sich "
                        + "aus. Stirbt er, steht er wieder auf und läuft weiter. „Unterwegs Blöcke abbauen“ gilt "
                        + "auch für Auto Walk.");
            }
            if (m != GOTO) {
                f.section("Einlagern");
                f.wideButton(Lang.t("Einlagern") + ": " + itemsLabel(), false,
                        () -> mc.gui.setScreen(new PickerScreen(mc.gui.screen(),
                                "Rohstoff-Farm: Einlagern (mehrere möglich)", PickerScreen.Kind.ITEM,
                                PickerScreen.ofSet(depositItems), null, null)), true);
                if (m == BLOCKS) {
                    f.toggle("Nebenprodukte wegwerfen (z.B. Feuerstein)", () -> throwFlint, v -> throwFlint = v, true);
                    f.note("Einlagern: Was er im Lager in die Kisten legt und nie wegwirft – dazu immer, was beim "
                            + "Abbauen herausfällt (bei Stein also Bruchstein, das lernt er selbst). Jeder Block, den "
                            + "du zum Abbauen wählst, kommt von selbst auf die Liste: So legt er auch das ab, was noch "
                            + "von vorher im Inventar ist. Was er nicht mehr mitnehmen soll, nimmst du dort heraus; "
                            + "Fundstücke wie Kohle kannst du dazunehmen.");
                } else {
                    f.note("Im Bereich lagert er alles ein, was beim Abbauen herausfällt (das lernt er selbst), "
                            + "dazu alles von der Einlager-Liste. Werkzeug, Waffen, Rüstung und Fackeln nie.");
                }
                f.section("Weg zum Lager");
                f.choice("Weg", TRAVELS, () -> travel, v -> travel = v, 0);
                if (travel == 1) {
                    f.coords("Lager-Platz", () -> new int[] {storeX, storeY, storeZ}, v -> {
                        storeX = v[0];
                        storeY = v[1];
                        storeZ = v[2];
                        storeDim = dim(mc);
                    });
                    f.note("Für Server ohne /home und /tpa: Ist das Inventar voll, läuft er zum Lager-Platz, lagert "
                            + "ein und läuft zurück dorthin, wo er abgebaut hat. Stell dich an die Kisten und drück "
                            + "„Hier“. Rund ums Lager baut er nichts ab und setzt nichts.");
                } else {
                    f.text("Zum Lager", () -> toStorage, v -> toStorage = v, DEF_TO_STORAGE, 256, () -> DEF_TO_STORAGE);
                    f.text("Zurück zum Abbau", () -> toFarm, v -> toFarm = v, DEF_TO_FARM, 256, () -> DEF_TO_FARM);
                    f.note("Mehrere Befehle mit ; trennen, sie gehen nacheinander raus. Beispiel zum Lager: altes Home "
                            + "löschen, neues Home setzen, zum Lager teleportieren.");
                    f.slider("Pause zwischen Befehlen (Sekunden)", 1, 120, () -> cmdDelay, v -> cmdDelay = v, 2);
                    f.slider("Auf den Teleport warten (Sekunden)", 5, 600, () -> tpWait, v -> tpWait = v, 20);
                    f.note("Ohne erkannten Teleport legt er nie etwas ab: Er schickt dann den Teleport-Befehl noch "
                            + "einmal.");
                }
                f.section("Lager");
                f.slider("Kisten suchen im Umkreis (Blöcke)", 4, 64, () -> chestRange, v -> chestRange = v, 16);
                if (m == BLOCKS) {
                    f.toggle("In jedem Inventar-Platz 1 Stück lassen", () -> keepOne, v -> keepOne = v, true);
                }
                f.toggle("Volle Kisten merken", () -> rememberFull, v -> rememberFull = v, true);
                f.slider("Pause zwischen Klicks in der Kiste (Ticks)", 0, 40, () -> clickPause, v -> clickPause = v, 1);
                f.note("Er legt nur in leere Kisten, Fässer oder Kisten, in denen nur Sachen von seiner Einlager-Liste "
                        + "liegen. Kisten mit anderen Sachen lässt er in Ruhe. Im Lager baut er nichts ab und setzt "
                        + "nichts. Volle Kisten öffnet er bei den nächsten Fahrten nicht noch einmal (30 Minuten lang).");
                f.section("Abbauen");
                f.slider("Von vorne, wenn er so lange hängt (Sekunden)", 20, 3600, () -> stuckSeconds,
                        v -> stuckSeconds = v, 60);
                f.note(m == BLOCKS
                        ? "Gräbt sich direkt zum nächsten Block. Hängt er dreimal hintereinander fest, fährt er mit "
                                + "dem Befehl zurück zum Abbau. Gestein wirft er weg, damit nur die Ausbeute ins "
                                + "Inventar kommt; bei Kies nimmt er eine Schaufel mit Behutsamkeit lieber als eine mit "
                                + "Glück (sonst gibt es mehr Feuerstein)."
                        : "Gibt es für einen Block nur noch fast kaputte Werkzeuge, wartet er, bis wieder eins da ist. "
                                + "Hat er gar kein passendes (z.B. Obsidian ohne Diamant-Spitzhacke), lässt er den "
                                + "Block aus.");
                f.wideButton("Abbau-Einstellungen", false, () -> mc.gui.setScreen(new BlockScreen(f)), true);
            }
            f.section("Laufen");
            f.toggle("Blöcke setzen", () -> Walker.allowPlace, v -> Walker.allowPlace = v, true);
            f.toggle("Über Lücken springen", () -> Walker.allowParkour, v -> Walker.allowParkour = v, true);
            f.toggle("Sprinten", () -> Walker.sprint, v -> Walker.sprint = v, true);
            f.toggle("Fester Blickwinkel beim Graben", () -> Walker.fixedDig, v -> Walker.fixedDig = v, true);
            f.toggle("Immer in diesem Winkel bleiben", () -> Walker.fixedStrict, v -> Walker.fixedStrict = v, false);
            f.note("Fester Blickwinkel: Muss er unterwegs Kopf- und Fußblock vor sich abbauen, schaut er etwa 32° "
                    + "nach unten geradeaus und nimmt beide, ohne die Maus zu bewegen. „Immer in diesem Winkel "
                    + "bleiben“: auch beim Laufen bleibt der Blick so. Die Blöcke, die er farmt, schaut er weiter "
                    + "einzeln an, sonst kommt er nicht an sie heran.");
            f.slider("Max. Fallhöhe", 1, 64, () -> Walker.maxFall, v -> Walker.maxFall = v, 3);
            f.toggle("Weg anzeigen", () -> Walker.showPath, v -> Walker.showPath = v, true);
            f.toggle("Von der Seite zuschauen (Free Look)", () -> RenderMods.freeLook, v -> {
                RenderMods.freeLook = v;
                if (v) RenderMods.freecam = false;
            }, false);
            f.section(m == GOTO ? "Anzeige" : "Anzeige und Lager zählen");
            f.toggle("Fenster im Bild", () -> hud, v -> hud = v, true);
            f.wideButton("Fenster auf dem Bildschirm verschieben", false, () -> HudPos.edit(f), true);
            if (m == GOTO) {
                f.note("Das Fenster zeigt das Ziel, wie weit es noch ist und wie lange er schon läuft.");
            } else {
                f.toggle("Lager zählen", () -> countStorage, v -> countStorage = v, true);
                f.note(m == AREA
                        ? "Das Fenster zeigt, wie viel er in dieser Runde gefarmt hat, wie lange er schon läuft, wie "
                                + "viel insgesamt (über alle Runden), wie viel gerade im Inventar und im Lager liegt und "
                                + "wie viel im Bereich noch abzubauen ist."
                        : "Das Fenster zeigt, wie viel er in dieser Runde gefarmt hat, wie lange er schon läuft, wie "
                                + "viel insgesamt (über alle Runden), wie viel gerade im Inventar und wie viel im Lager "
                                + "liegt.");
                f.note("„Lager zählen“: Beim Start fährt er zuerst ins Lager und schaut alle Kisten und Fässer durch "
                        + "(im Bereich beim allerersten Mal erst bei der ersten Fahrt ins Lager, wenn er weiß, was dort "
                        + "herausfällt). Danach zählt er bei jeder Kiste mit, in die er einlagert. Starte die Farm "
                        + "deshalb dort, wo abgebaut werden soll.");
                f.wideButton("Lager jetzt neu zählen", false, KiesFarm::recount, true);
                f.wideButton("„Insgesamt“ auf 0 setzen", false, () -> {
                    totalFarmed = 0;
                    TestConfig.save();
                }, true);
                f.wideButton("Jetzt ins Lager", false, KiesFarm::storageNow, true);
            }
            f.note(KiesFarm::statusNote);
            f.note(KiesFarm::statsNote);
            f.footer(() -> enabled, v -> {
                if (v != enabled) toggle();
            });
        });
    }
}

/**
 * Lager-Fahrt per Home-Befehl - dasselbe wie bei der Rohstoff-Farm, fuer den Debris Miner und den Tunnel Miner:
 * Befehle ins Lager schicken (z.B. Home am Abbau setzen und ins Lager), auf den Teleport warten, alles Gewuenschte
 * in leere Kisten oder Kisten mit genau diesen Sachen legen, Befehle zurueck schicken, auf den Teleport warten.
 * Ein Objekt pro Bot. tick() gibt null zurueck, solange es laeuft, OK, wenn er wieder am Abbau ist, sonst den Grund,
 * warum es nicht geht.
 */
final class StorageTrip {
    static final String OK = "ok";

    private enum Step { TO_STORAGE, WAIT_STORAGE, DEPOSIT, TO_MINE, WAIT_MINE }

    private static final long BAD_MS = 10 * 60_000L;   // volle/fremde Kiste so lange auslassen
    /** Zeit (ms) des letzten Positions-Pakets vom Server (Teleport-Erkennung, aus ClientPacketListenerMixin). */
    static volatile long tpPacketAt = -1;

    private Step step;
    private boolean active;
    private String toStorage = "";
    private String toMine = "";
    private int cmdDelay = 2;
    private int tpWait = 20;
    private int range = 16;
    private java.util.function.Predicate<ItemStack> what = st -> false;

    // Befehle und Teleport
    private final List<String> cmds = new ArrayList<>();
    private int cmdIndex;
    private int cmdWait;
    private Vec3 cmdFrom;
    private String cmdDim = "";
    private long cmdSentAt = -1;
    private int tpTicks;
    private int settleTicks;
    private int tpTries;

    // Kisten
    private final Map<Long, Long> bad = new HashMap<>();
    private BlockPos chest;
    private BlockPos lastChest;
    private int openWait;
    private int chestTries;
    private int menuId = -1;
    private int menuWait;
    private int clickWait;
    private int foreignTicks;
    private int searchWait;
    private long arrivedAt;
    private long lastProgress;
    private int before;

    /** In dieser Fahrt eingelagert (Anzahl Items) und in allen Fahrten zusammen. */
    int stored;
    int storedTotal;
    int trips;
    String status = "";

    boolean active() {
        return active;
    }

    /** Ins Lager und zurueck. */
    void begin(Minecraft mc, LocalPlayer p, String toStorage, String toMine, int cmdDelay, int tpWait, int range,
            java.util.function.Predicate<ItemStack> what) {
        this.toStorage = toStorage == null ? "" : toStorage;
        this.toMine = toMine == null ? "" : toMine;
        this.cmdDelay = cmdDelay;
        this.tpWait = tpWait;
        this.range = range;
        this.what = what;
        active = true;
        stored = 0;
        tpTries = 0;
        commands(mc, p, this.toStorage, Step.TO_STORAGE);
    }

    /** Nur zurueck zum Abbau (z.B. nach dem Tod). */
    void back(Minecraft mc, LocalPlayer p, String toMine, int cmdDelay, int tpWait) {
        this.toMine = toMine == null ? "" : toMine;
        this.cmdDelay = cmdDelay;
        this.tpWait = tpWait;
        active = true;
        tpTries = 0;
        commands(mc, p, this.toMine, Step.TO_MINE);
    }

    void stop(Minecraft mc) {
        if (!active) return;
        active = false;
        Walker.noGrief = false;
        if (Walker.isActive()) Walker.stop(mc);
        LocalPlayer p = mc.player;
        if (p != null && p.containerMenu != p.inventoryMenu) p.closeContainer();
        chest = null;
    }

    private void commands(Minecraft mc, LocalPlayer p, String raw, Step next) {
        cmds.clear();
        cmds.addAll(DebrisMiner.commands(raw));
        cmdIndex = 0;
        cmdWait = 10; // erst kurz stillstehen
        cmdFrom = p.position();
        cmdDim = dim(mc);
        cmdSentAt = -1;
        tpTicks = 0;
        settleTicks = 0;
        step = next;
        if (Walker.isActive()) Walker.stop(mc);
    }

    private static String dim(Minecraft mc) {
        return mc.level != null ? mc.level.dimension().identifier().toString() : "";
    }

    String tick(Minecraft mc, LocalPlayer p, Level level) {
        if (!active) return OK;
        String r;
        switch (step) {
            case TO_STORAGE, TO_MINE -> r = send(mc, p);
            case WAIT_STORAGE, WAIT_MINE -> r = waitTeleport(mc, p);
            default -> r = deposit(mc, p, level);
        }
        if (r != null) {
            Walker.noGrief = false;
            active = false;
        }
        return r;
    }

    private String send(Minecraft mc, LocalPlayer p) {
        TestClient.releaseKeys(mc);
        status = step == Step.TO_STORAGE ? "Fährt ins Lager" : "Fährt zurück zum Abbau";
        if (cmdWait > 0) {
            cmdWait--;
            return null;
        }
        if (mc.gui.screen() != null && !(mc.gui.screen() instanceof DeathScreen)) {
            if (p.containerMenu != p.inventoryMenu) p.closeContainer(); // offenes Fenster schluckt den Befehl
            return null;
        }
        if (cmdIndex < cmds.size()) {
            MiscMods.sendChat(mc, cmds.get(cmdIndex++));
            cmdSentAt = System.currentTimeMillis();
            cmdWait = Math.max(1, cmdDelay) * 20;
            return null;
        }
        step = step == Step.TO_STORAGE ? Step.WAIT_STORAGE : Step.WAIT_MINE;
        tpTicks = 0;
        settleTicks = 0;
        return null;
    }

    /** Welt gewechselt, weit weg, oder Positions-Paket nach dem Befehl und versetzt. Ohne Befehle: gleich da. */
    private boolean teleported(Minecraft mc, LocalPlayer p) {
        if (cmds.isEmpty()) return true;
        if (!dim(mc).equals(cmdDim)) return true;
        double d2 = p.position().distanceToSqr(cmdFrom);
        if (d2 > 24 * 24) return true;
        return cmdSentAt >= 0 && tpPacketAt >= cmdSentAt && d2 > 2.5 * 2.5;
    }

    private String waitTeleport(Minecraft mc, LocalPlayer p) {
        TestClient.releaseKeys(mc);
        status = "Wartet auf den Teleport";
        tpTicks++;
        if (teleported(mc, p)) {
            if (++settleTicks < 30) return null; // Chunks laden lassen
            tpTries = 0;
            if (step == Step.WAIT_MINE) return OK;
            Walker.noGrief = true; // im Lager nichts abbauen und nichts setzen
            step = Step.DEPOSIT;
            chest = null;
            arrivedAt = System.currentTimeMillis();
            lastProgress = arrivedAt;
            before = count(p);
            menuId = -1;
            openWait = 0;
            return null;
        }
        settleTicks = 0;
        if (tpTicks < Math.max(5, tpWait) * 20) return null;
        // kein Teleport: nie einfach weitermachen (sonst landen die Sachen in fremden Kisten) - Befehle nochmal
        if (++tpTries > 3) return "Kein Teleport erkannt (Befehle prüfen)";
        say(mc, "Kein Teleport – schickt die Befehle nochmal");
        boolean storage = step == Step.WAIT_STORAGE;
        Vec3 from = cmdFrom;
        String fromDim = cmdDim;
        commands(mc, p, storage ? toStorage : toMine, storage ? Step.TO_STORAGE : Step.TO_MINE);
        if (storage && cmds.size() > 1) { // Home nicht noch einmal loeschen/setzen, nur der eigentliche Teleport
            String last = cmds.get(cmds.size() - 1);
            cmds.clear();
            cmds.add(last);
        }
        cmdFrom = from;
        cmdDim = fromDim;
        return null;
    }

    private static void say(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal("1912: " + Lang.t(text)));
    }

    // ---------- Einlagern ----------

    private int count(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (!st.isEmpty() && what.test(st)) n += st.getCount();
        }
        return n;
    }

    private boolean hasDeposit(LocalPlayer p) {
        return count(p) > 0;
    }

    private String deposit(Minecraft mc, LocalPlayer p, Level level) {
        Screen sc = mc.gui.screen();
        long now = System.currentTimeMillis();
        if (sc instanceof AbstractContainerScreen<?> acs && acs.getMenu() != p.inventoryMenu) {
            AbstractContainerMenu menu = acs.getMenu();
            if (menu instanceof ChestMenu && chest != null && (menu.containerId == menuId || openWait > 0)) {
                foreignTicks = 0;
                status = "Lagert in die Kiste ein";
                depositIn(p, level, menu);
            } else if (++foreignTicks > 40) {
                foreignTicks = 0;
                p.closeContainer(); // nicht unsere Kiste (z.B. ein Menue vom Server)
            }
            lastProgress = now;
            return null;
        }
        foreignTicks = 0;
        if (sc != null && !(sc instanceof DeathScreen)) return null; // Chat o.ae. offen: warten
        if (!hasDeposit(p)) {
            stored = Math.max(0, before - count(p));
            storedTotal += stored;
            trips++;
            say(mc, Lang.t("Lager-Fahrt fertig, eingelagert:") + " " + stored);
            Walker.noGrief = false;
            if (Walker.isActive()) Walker.stop(mc);
            commands(mc, p, toMine, Step.TO_MINE);
            return null;
        }
        if (chest == null) {
            if (searchWait > 0) {
                searchWait--;
                TestClient.releaseKeys(mc);
                return null;
            }
            chest = findChest(level, p);
            chestTries = 0;
            openWait = 0;
            menuId = -1;
            if (chest == null) {
                searchWait = 20;
                TestClient.releaseKeys(mc);
                if (Walker.isActive()) Walker.stop(mc);
                status = "Sucht Kisten";
                // nach dem Teleport kommen die Chunks erst nach und nach; nach einer Minute: kein Platz
                return now - arrivedAt > 60_000L ? "Keine freie Kiste im Lager" : null;
            }
            lastProgress = now;
        }
        Vec3 c = Vec3.atCenterOf(chest);
        if (p.getEyePosition().distanceToSqr(c) > 4.0 * 4.0) {
            status = "Läuft zur Kiste";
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
            watchdog(mc, level, now);
            return null;
        }
        if (Walker.isActive()) Walker.stop(mc);
        TestClient.releaseKeys(mc);
        status = "Öffnet die Kiste";
        if (!isStorage(level.getBlockState(chest).getBlock())) {
            chest = null; // Kiste ist weg
            return null;
        }
        if (openWait > 0) {
            if (--openWait == 0 && ++chestTries >= 3) {
                markBad(level, chest); // geht nicht auf
                chest = null;
            }
            watchdog(mc, level, now);
            return null;
        }
        if (p.isShiftKeyDown()) return null; // geduckt wuerde er etwas auf die Kiste setzen
        if (Look.aim(p, c.x, c.y, c.z, 10.0f) && mc.gameMode != null) {
            Direction face = faceToward(p, c);
            Vec3 hitAt = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hitAt, face, chest, false));
            TestClient.swingArm(p, InteractionHand.MAIN_HAND);
            openWait = 30;
            menuId = -1;
        }
        watchdog(mc, level, now);
        return null;
    }

    /** Eine Kiste, die nicht klappt, nach 30 Sekunden auslassen. */
    private void watchdog(Minecraft mc, Level level, long now) {
        if (now - lastProgress < 30_000L) return;
        lastProgress = now;
        say(mc, "Kommt an die Kiste nicht ran – nimmt die nächste");
        if (chest != null) markBad(level, chest);
        chest = null;
        if (Walker.isActive()) Walker.stop(mc);
    }

    /** In der offenen Kiste einlagern, ein Klick pro Schritt. Fremde Sachen darin: nicht unsere Kiste. */
    private void depositIn(LocalPlayer p, Level level, AbstractContainerMenu menu) {
        if (menu.containerId != menuId) {
            menuId = menu.containerId;
            openWait = 0;
            menuWait = 5; // erst warten, bis der Inhalt angekommen ist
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
        if (!menu.getCarried().isEmpty()) { // sollte nie passieren: zurueck ins Inventar
            PlayerMods.clickIn(p, menu.containerId, freeInvSlot(menu, menu.getCarried()), 0, "PICKUP");
            clickWait = 2;
            return;
        }
        for (Slot s : menu.slots) {
            if (!(s.container instanceof Inventory) && s.hasItem() && !what.test(s.getItem())) {
                markBad(level, chest); // fremde Sachen drin
                chest = null;
                p.closeContainer();
                return;
            }
        }
        for (Slot s : menu.slots) {
            if (!(s.container instanceof Inventory) || s.getContainerSlot() >= 36) continue;
            ItemStack st = s.getItem();
            if (st.isEmpty() || !what.test(st)) continue;
            if (roomFor(menu, st) == null) {
                markBad(level, chest); // voll
                chest = null;
                p.closeContainer();
                return;
            }
            PlayerMods.clickIn(p, menu.containerId, s.index, 0, "QUICK_MOVE");
            clickWait = 2;
            return;
        }
        lastChest = chest; // hatte noch Platz: beim naechsten Mal zuerst sie
        chest = null;
        p.closeContainer();
    }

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

    private static Direction faceToward(LocalPlayer p, Vec3 c) {
        Vec3 e = p.getEyePosition();
        double dx = e.x - c.x;
        double dy = e.y - c.y;
        double dz = e.z - c.z;
        if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > Math.abs(dz)) return dy > 0 ? Direction.UP : Direction.DOWN;
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? Direction.EAST : Direction.WEST;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static boolean isStorage(Block b) {
        return b instanceof ChestBlock || b instanceof BarrelBlock;
    }

    private boolean isBad(BlockPos pos) {
        Long t = bad.get(pos.asLong());
        if (t == null) return false;
        if (System.currentTimeMillis() - t > BAD_MS) {
            bad.remove(pos.asLong());
            return false;
        }
        return true;
    }

    private void markBad(Level level, BlockPos pos) {
        if (pos == null) return;
        long now = System.currentTimeMillis();
        bad.put(pos.asLong(), now);
        if (pos.equals(lastChest)) lastChest = null;
        BlockState st = level.getBlockState(pos);
        if (st.getBlock() instanceof ChestBlock && st.hasProperty(ChestBlock.TYPE)
                && st.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            bad.put(pos.relative(ChestBlock.getConnectedDirection(st)).asLong(), now);
        }
    }

    private static boolean openable(Level level, BlockPos q) {
        return !(level.getBlockState(q).getBlock() instanceof ChestBlock) || !level.getBlockState(q.above()).isSolidRender();
    }

    /** Naechste Kiste (oder Fass) im Umkreis, die nicht als voll oder fremd markiert ist. */
    private BlockPos findChest(Level level, LocalPlayer p) {
        BlockPos c = p.blockPosition();
        int r = Math.max(4, Math.min(64, range));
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
                    if (!isStorage(level.getBlockState(q).getBlock()) || isBad(q) || !openable(level, q)) continue;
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
}
