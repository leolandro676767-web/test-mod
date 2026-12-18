package de.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Shop Scanner: liest Shop-Schilder (Zeile 1 Besitzer, Zeile 2 Anzahl, Zeile 3 Preise mit B = du kaufst und
 * S = du verkaufst, Zeile 4 Item) in allen geladenen Chunks, langsam Chunk fuer Chunk, und merkt sie sich pro
 * Server - auch wenn man weitergeht und nach dem Neustart. Fuer das gesuchte Item zeigt er den guenstigsten
 * Shop zum Kaufen und den teuersten zum Verkaufen (verglichen wird der Preis pro Stueck).
 * <p>Abgekuerzte Namen wie "DeepslDiamondOre" oder "DiamondLeggin#59" (so kuerzt das Shop-Plugin lange Namen)
 * werden dem richtigen Item zugeordnet; "#59" steht fuer ein besonderes Item (z.B. verzaubert).
 */
public final class ShopScanner {
    private ShopScanner() {
    }

    // =====================================================================================
    // Einstellungen (werden mit dem Praefix "sh." gespeichert)
    // =====================================================================================

    public static boolean enabled = false;
    /** Gesuchtes Item: "i:minecraft:diamond_boots" oder "n:schildname" (Name ohne echtes Item); leer = keins. */
    public static String target = "";
    public static int speed = 4;                // Chunks pro Tick
    public static int range = 0;                // Bloecke; 0 = alle gefundenen Shops
    public static boolean special = true;       // Items mit "#" (verzaubert, umbenannt) mitzaehlen
    public static boolean onlyChests = false;   // nur Schilder an Kisten, Faessern, Shulker-Kisten
    public static boolean remember = true;      // pro Server speichern
    public static boolean boxes = true;
    public static int marks = 3;                // je Seite so viele Shops markieren
    public static boolean labels = true;
    public static boolean tracer = true;
    public static boolean panel = true;
    public static int corner = 0; // Ecke, solange nicht frei verschoben (HudPos)
    public static boolean profitOnly = false;   // Suchfenster: nur Items, mit denen man Gewinn machen kann

    static final int C_BUY = 0xFF55FF7F;        // hier kaufen
    static final int C_SELL = 0xFFFFC23D;       // hier verkaufen
    static final int C_PIN = 0xFF4DD2FF;        // in der Liste angeklickter Shop
    static final int C_PROFIT = 0xFF9CFFC8;
    static final long NONE = Long.MIN_VALUE;

    private static final int MAX_PER_WORLD = 10_000;
    private static final long MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000;   // 30 Tage nicht gesehen: vergessen
    private static final long SAVE_EVERY_MS = 20_000L;
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("1912-shops.txt");
    private static final Object WRITE_LOCK = new Object();
    private static long writeSeq;          // jede Speicherung bekommt eine Nummer ...
    private static long writtenSeq;        // ... und eine aeltere ueberschreibt nie eine neuere

    // =====================================================================================
    // Daten
    // =====================================================================================

    /** Ein Shop-Schild. */
    static final class Shop {
        final long pos;
        String owner = "";
        int ownerColor = -1;      // Farbe von Zeile 1 (RGB), -1 = normal
        int amount;
        double buy = -1;          // B: so viel zahlst du fuer "amount" Stueck (-1 = kann man hier nicht kaufen)
        double sell = -1;         // S: so viel bekommst du fuer "amount" Stueck
        String name = "";         // Zeile 4 ohne "#..."
        String code = "";         // "#59" (besonderes Item) oder leer
        Item item;                // erkanntes Item (null = kein echtes Item)
        String key = "";          // "i:..." oder "n:..." (siehe target)
        long chest = NONE;        // Kiste, Fass oder Shulker-Kiste daneben
        long chest2 = NONE;       // zweite Haelfte einer Doppelkiste
        long seen;                // zuletzt gesehen (ms)
        double dist;              // Abstand zum Spieler (beim letzten Vergleich)

        Shop(long pos) {
            this.pos = pos;
        }

        double buyEach() {
            return buy < 0 ? -1 : buy / Math.max(1, amount);
        }

        double sellEach() {
            return sell < 0 ? -1 : sell / Math.max(1, amount);
        }

        boolean same(Shop o) {
            return owner.equals(o.owner) && ownerColor == o.ownerColor && amount == o.amount && buy == o.buy
                    && sell == o.sell && name.equals(o.name) && code.equals(o.code) && chest == o.chest
                    && chest2 == o.chest2;
        }
    }

    /** Alle gemerkten Shops: Welt (Server + Dimension) -> Schild-Position -> Shop. */
    private static final Map<String, Map<Long, Shop>> ALL = new HashMap<>();
    private static boolean diskLoaded;
    private static String world;                                  // aktuelle Welt (null = keine)
    private static Map<Long, Shop> shops = new HashMap<>();
    private static final Map<Long, Set<Long>> BY_CHUNK = new HashMap<>();
    /** Chunks, die bald (neu) durchsucht werden sollen -> ab wann (ms). */
    private static final Map<Long, Long> PENDING = new ConcurrentHashMap<>();

    // Rundgang: alle geladenen Chunks, die naechsten zuerst
    private static int[] spiral = new int[0];
    private static int spiralR = -1;
    private static int cursor;
    private static int passX;
    private static int passZ;
    private static boolean passActive;
    private static int passLoaded;     // in diesem Rundgang durchsuchte Chunks
    private static int lastLoaded;     // Chunks im letzten ganzen Rundgang
    private static int passes;         // ganze Rundgaenge in dieser Welt

    // Speichern
    private static boolean dirty;       // Shops neu, weg oder geaendert
    private static boolean seenDirty;   // nur "zuletzt gesehen" geaendert
    private static long lastSave;

    // Vergleich fuer das gesuchte Item
    static final class View {
        final String key;
        final Item item;
        final String title;
        final List<Shop> buy = new ArrayList<>();    // guenstigste zuerst
        final List<Shop> sell = new ArrayList<>();   // teuerste zuerst
        int total;
        Shop pBuy;     // hier billig kaufen ...
        Shop pSell;    // ... und hier teurer verkaufen (null = kein Gewinn moeglich)

        View(String key, Item item, String title) {
            this.key = key;
            this.item = item;
            this.title = title;
        }
    }

    private static View view;
    private static long viewAt;
    private static String profitLine = "";      // Feld ohne gewaehltes Item: bester Gewinn ringsum
    private static long profitAt;
    private static boolean viewDirty = true;
    /** In der Liste angeklickter Shop (Ziel mit Linie), NONE = keiner. */
    static long pinned = NONE;

    static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("test", "shop_scanner"),
                Safe.hud("Shop Scanner", ShopScanner::render));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> Safe.run("Shop Scanner", () -> save(true)));
    }

    /** Welt verlassen (Spieler weg): speichern, Rundgang vergessen. */
    static void reset() {
        if (world != null) leave();
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    private static long chunkOf(long pos) {
        return chunkKey(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4);
    }

    /** Vom Mixin: ein Chunk ist (neu) angekommen - gleich durchsuchen. */
    static void chunkLoaded(int cx, int cz) {
        if (enabled && PENDING.size() < 4096) PENDING.putIfAbsent(chunkKey(cx, cz), System.currentTimeMillis() + 100);
    }

    /**
     * Vom Mixin: ein Block hat sich geaendert (z.B. Schild abgebaut oder neu gesetzt). Etwas spaeter durchsuchen:
     * der Text eines neuen Schildes kommt erst nach dem Block.
     */
    static void blockChanged(BlockPos pos) {
        if (enabled && PENDING.size() < 4096) {
            PENDING.put(chunkKey(pos.getX() >> 4, pos.getZ() >> 4), System.currentTimeMillis() + 600);
        }
    }

    // =====================================================================================
    // Suchen
    // =====================================================================================

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        ClientLevel level = mc.level;
        if (p == null || level == null) return;
        if (!enabled) {
            if (world != null) leave();
            PENDING.clear();
            return;
        }
        ensureIndex(mc);
        String key = worldKey(mc, level);
        if (!key.equals(world)) enter(key);

        int budget = Math.max(1, Math.min(512, speed));
        int done = 0;
        // 1. neu angekommene oder geaenderte Chunks zuerst
        long now = System.currentTimeMillis();
        int looked = 0;
        for (var it = PENDING.entrySet().iterator(); it.hasNext() && done < budget * 2 && looked < 512; looked++) {
            var e = it.next();
            if (e.getValue() > now) continue;
            it.remove();
            long ck = e.getKey();
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            LevelChunk ch = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (ch == null) continue;
            scan(level, ch, cx, cz);
            done++;
        }
        // 2. Rundgang ueber alle geladenen Chunks, die naechsten zuerst
        int r = Math.max(2, Math.min(64, mc.options.getEffectiveRenderDistance() + 1));
        if (r != spiralR) {
            buildSpiral(r);
            passActive = false;
        }
        if (!passActive) startPass(p);
        int steps = 0;
        while (done < budget && steps < 4096) {
            if (cursor >= spiral.length / 2) {
                passes++;
                lastLoaded = passLoaded;
                startPass(p);
                break;
            }
            int cx = passX + spiral[2 * cursor];
            int cz = passZ + spiral[2 * cursor + 1];
            cursor++;
            steps++;
            LevelChunk ch = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (ch == null) continue;
            passLoaded++;
            scan(level, ch, cx, cz);
            done++;
        }
        // 3. Vergleich fuer das gesuchte Item (oft genug, damit die Abstaende stimmen)
        if (viewDirty || now - viewAt > 500) computeView(mc);
        if (view == null && panel && now - profitAt > 2000) {
            profitAt = now;
            Group best = null;
            for (Group g : groups()) {
                if (g.profit() && (best == null || g.gain > best.gain)) best = g;
            }
            profitLine = best == null ? "" : fill("Bester Gewinn: # (+% pro Stück)", best.name, money(best.gain));
        }
        // 4. Speichern
        save(false);
    }

    private static void buildSpiral(int r) {
        List<int[]> list = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz <= (r + 1) * (r + 1)) list.add(new int[] {dx, dz});
            }
        }
        list.sort(Comparator.comparingInt(a -> a[0] * a[0] + a[1] * a[1]));
        spiral = new int[list.size() * 2];
        for (int i = 0; i < list.size(); i++) {
            spiral[2 * i] = list.get(i)[0];
            spiral[2 * i + 1] = list.get(i)[1];
        }
        spiralR = r;
    }

    private static void startPass(LocalPlayer p) {
        passX = p.getBlockX() >> 4;
        passZ = p.getBlockZ() >> 4;
        cursor = 0;
        passLoaded = 0;
        passActive = true;
    }

    /** Einen Chunk durchsuchen: Shops darin neu eintragen, verschwundene vergessen. */
    private static void scan(ClientLevel level, LevelChunk ch, int cx, int cz) {
        long ck = chunkKey(cx, cz);
        long now = System.currentTimeMillis();
        Set<Long> found = null;
        for (Map.Entry<BlockPos, BlockEntity> e : ch.getBlockEntities().entrySet()) {
            if (!(e.getValue() instanceof SignBlockEntity sign)) continue;
            Shop s = read(level, sign, e.getKey(), now);
            if (s == null) continue;
            if (found == null) found = new HashSet<>();
            found.add(s.pos);
            Shop old = shops.get(s.pos);
            if (old == null || !old.same(s)) {
                shops.put(s.pos, s);
                dirty = true;
                viewDirty = true;
            } else {
                old.seen = now;
                seenDirty = true;
            }
        }
        Set<Long> before = BY_CHUNK.get(ck);
        if (before != null) {
            for (long l : before) {
                if (found != null && found.contains(l)) continue;
                if (shops.remove(l) != null) {
                    dirty = true;
                    viewDirty = true;
                }
                if (pinned == l) pinned = NONE;
            }
        }
        if (found == null) {
            BY_CHUNK.remove(ck);
        } else {
            BY_CHUNK.put(ck, found);
        }
        if (shops.size() > MAX_PER_WORLD + 500) trim(shops);
    }

    /** Ein Schild lesen (vorne, sonst hinten); null = kein Shop-Schild. */
    private static Shop read(ClientLevel level, SignBlockEntity sign, BlockPos pos, long now) {
        Shop s = parse(sign.getText(net.minecraft.world.level.block.entity.SignTextSlot.FRONT), pos);
        if (s == null) s = parse(sign.getText(net.minecraft.world.level.block.entity.SignTextSlot.BACK), pos);
        if (s == null) return null;
        findChest(level, pos, s);
        if (onlyChests && s.chest == NONE) return null;
        s.seen = now;
        identify(s);
        return s;
    }

    private static Shop parse(SignText text, BlockPos pos) {
        Component[] m = text.getMessages(false).toArray(new Component[0]);
        if (m == null || m.length < 4) return null;
        double[] pr = ShopText.prices(ShopText.clean(m[2].getString()));
        if (pr == null) return null;
        int amount = ShopText.amount(ShopText.clean(m[1].getString()));
        if (amount <= 0) return null;
        String line4 = ShopText.clean(m[3].getString());
        String name = ShopText.baseName(line4);
        if (ShopText.words(name).isEmpty()) return null;
        Shop s = new Shop(pos.asLong());
        s.owner = ShopText.clean(m[0].getString());
        s.ownerColor = colorOf(m[0]);
        s.amount = amount;
        s.buy = pr[0];
        s.sell = pr[1];
        s.name = name;
        s.code = ShopText.code(line4);
        return s;
    }

    /** Farbe des ersten sichtbaren Textes einer Zeile (auch alte Farbcodes mit §). */
    private static int colorOf(Component c) {
        try {
            Optional<Integer> v = c.<Integer>visit((style, part) -> {
                if (ShopText.clean(part).isEmpty()) return Optional.empty();
                TextColor tc = style.getColor();
                return Optional.of(tc != null ? tc.getValue() : -1);
            }, Style.EMPTY);
            int col = v.orElse(-1);
            if (col >= 0) return col & 0xFFFFFF;
            String raw = c.getString();
            for (int i = 0; i + 1 < raw.length(); i++) {
                if (raw.charAt(i) != '§') continue;
                ChatFormatting f = ChatFormatting.getByCode(Character.toLowerCase(raw.charAt(i + 1)));
                TextColor tc = f != null ? TextColor.fromLegacyFormat(f) : null;
                if (tc != null) return tc.getValue() & 0xFFFFFF;
            }
        } catch (RuntimeException e) {
            // ohne Farbe
        }
        return -1;
    }

    private static final Direction[] SIDES = {Direction.DOWN, Direction.UP, Direction.NORTH, Direction.EAST,
        Direction.SOUTH, Direction.WEST};

    /** Wie das Shop-Plugin: zuerst der Block, an dem das Schild haengt, dann alle Nachbarn. */
    private static void findChest(ClientLevel level, BlockPos pos, Shop s) {
        BlockState st = level.getBlockState(pos);
        List<BlockPos> order = new ArrayList<>(7);
        if (st.getBlock() instanceof WallSignBlock) order.add(pos.relative(st.getValue(WallSignBlock.FACING).getOpposite()));
        for (Direction d : SIDES) order.add(pos.relative(d));
        for (BlockPos q : order) {
            BlockState cs = level.getBlockState(q);
            Block b = cs.getBlock();
            if (b instanceof ChestBlock) {
                s.chest = q.asLong();
                if (cs.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                    s.chest2 = q.relative(ChestBlock.getConnectedDirection(cs)).asLong();
                }
                return;
            }
            if (b instanceof BarrelBlock || b instanceof ShulkerBoxBlock) {
                s.chest = q.asLong();
                return;
            }
        }
    }

    /** Item zuordnen und den Schluessel fuer die Suche setzen. */
    private static void identify(Shop s) {
        s.item = resolve(s.name);
        s.key = s.item != null ? "i:" + BuiltInRegistries.ITEM.getKey(s.item) : "n:" + ShopText.flat(s.name);
    }

    // =====================================================================================
    // Welt wechseln, speichern, laden
    // =====================================================================================

    private static String worldKey(Minecraft mc, ClientLevel level) {
        String server = "?";
        ServerData sd = mc.getCurrentServer();
        if (sd != null) {
            server = MiscMods.serverKey(sd.ip);
        } else if (mc.getSingleplayerServer() != null) {
            server = "sp/" + mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        String dim = level.dimension().identifier().getPath();
        return (server + "|" + dim).replace('\t', ' ').replace('\n', ' ');
    }

    private static void enter(String key) {
        if (world != null) leave();
        load();
        world = key;
        shops = ALL.computeIfAbsent(key, k -> new HashMap<>());
        BY_CHUNK.clear();
        for (Shop s : shops.values()) {
            identify(s);
            BY_CHUNK.computeIfAbsent(chunkOf(s.pos), k -> new HashSet<>()).add(s.pos);
        }
        PENDING.clear();
        passActive = false;
        passes = 0;
        passLoaded = 0;
        lastLoaded = 0;
        pinned = NONE;
        viewDirty = true;
    }

    private static void leave() {
        save(true);
        world = null;
        shops = new HashMap<>();
        BY_CHUNK.clear();
        PENDING.clear();
        passActive = false;
        view = null;
        pinned = NONE;
    }

    /** Gemerkte Shops dieser Welt vergessen und neu suchen. */
    static void forget() {
        shops.clear();
        BY_CHUNK.clear();
        passActive = false;
        passes = 0;
        pinned = NONE;
        dirty = true;
        viewDirty = true;
        save(true);
    }

    /** Neu suchen (z.B. nachdem eine Einstellung die Erkennung geaendert hat). */
    static void rescan() {
        shops.clear();
        BY_CHUNK.clear();
        passActive = false;
        passes = 0;
        dirty = true;
        viewDirty = true;
    }

    private static void trim(Map<Long, Shop> map) {
        if (map.size() <= MAX_PER_WORLD) return;
        List<Shop> list = new ArrayList<>(map.values());
        list.sort(Comparator.comparingLong(s -> s.seen));
        for (int i = 0; i < list.size() - MAX_PER_WORLD; i++) {
            Shop s = list.get(i);
            map.remove(s.pos);
            Set<Long> set = map == shops ? BY_CHUNK.get(chunkOf(s.pos)) : null;
            if (set != null) set.remove(s.pos);
        }
    }

    private static void load() {
        if (diskLoaded || !remember) return;
        diskLoaded = true;
        if (!Files.exists(FILE)) return;
        long now = System.currentTimeMillis();
        try {
            for (String line : Files.readAllLines(FILE, StandardCharsets.UTF_8)) {
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                String[] f = line.split("\t", -1);
                if (f.length < 14) continue;
                try {
                    Shop s = new Shop(BlockPos.asLong(Integer.parseInt(f[1]), Integer.parseInt(f[2]),
                            Integer.parseInt(f[3])));
                    s.owner = f[4];
                    s.ownerColor = Integer.parseInt(f[5]);
                    s.amount = Integer.parseInt(f[6]);
                    s.buy = Double.parseDouble(f[7]);
                    s.sell = Double.parseDouble(f[8]);
                    s.name = f[9];
                    s.code = f[10];
                    s.chest = Long.parseLong(f[11]);
                    s.chest2 = Long.parseLong(f[12]);
                    s.seen = Long.parseLong(f[13]);
                    if (s.amount <= 0 || now - s.seen > MAX_AGE_MS) continue;
                    ALL.computeIfAbsent(f[0], k -> new HashMap<>()).putIfAbsent(s.pos, s);
                } catch (RuntimeException e) {
                    // kaputte Zeile auslassen
                }
            }
        } catch (IOException | RuntimeException e) {
            Safe.report("Shop Scanner", e);
        }
    }

    /** Speichern: force = jetzt sofort (Welt verlassen, Spiel beenden), sonst hoechstens alle 20 Sekunden. */
    private static void save(boolean force) {
        if (!remember) return;
        if (!dirty && !(force && seenDirty)) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastSave < SAVE_EVERY_MS) return;
        if (!diskLoaded) load(); // sonst wuerden andere Server aus der Datei verloren gehen
        lastSave = now;
        dirty = false;
        seenDirty = false;
        StringBuilder sb = new StringBuilder();
        for (var w : ALL.entrySet()) {
            trim(w.getValue());
            for (Shop s : w.getValue().values()) {
                if (now - s.seen > MAX_AGE_MS) continue;
                sb.append(w.getKey()).append('\t').append(BlockPos.getX(s.pos)).append('\t')
                        .append(BlockPos.getY(s.pos)).append('\t').append(BlockPos.getZ(s.pos)).append('\t')
                        .append(tab(s.owner)).append('\t').append(s.ownerColor).append('\t').append(s.amount)
                        .append('\t').append(s.buy).append('\t').append(s.sell).append('\t').append(tab(s.name))
                        .append('\t').append(tab(s.code)).append('\t').append(s.chest).append('\t')
                        .append(s.chest2).append('\t').append(s.seen).append('\n');
            }
        }
        String text = sb.toString();
        long seq = ++writeSeq;
        if (force) {
            write(text, seq);
        } else {
            Thread t = new Thread(() -> write(text, seq), "shop-scanner");
            t.setDaemon(true);
            t.start();
        }
    }

    private static String tab(String s) {
        return s.replace('\t', ' ').replace('\n', ' ');
    }

    private static void write(String text, long seq) {
        synchronized (WRITE_LOCK) {
            if (seq < writtenSeq) return;
            writtenSeq = seq;
            try {
                Files.createDirectories(FILE.getParent());
                Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
                Files.writeString(tmp, text, StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException | RuntimeException e) {
                Safe.report("Shop Scanner", e);
            }
        }
    }

    // =====================================================================================
    // Item-Namen erkennen
    // =====================================================================================

    /** Ein Name, unter dem ein Item gefunden werden kann (englische ID oder Name in der Spielsprache). */
    private record Cand(Item item, String[] words, String flat, boolean local) {
    }

    /** Ein Item fuer die Suchliste: ID (ohne "minecraft:") und Name in der Spielsprache. */
    record ItemInfo(Item item, String id, String name, String idFlat, String nameFlat) {
    }

    private static List<Cand> index = List.of();
    private static List<ItemInfo> items = List.of();
    private static String indexLang;
    private static final Map<String, Item> RESOLVED = new HashMap<>();
    private static final Set<String> UNRESOLVED = new HashSet<>();

    private static void ensureIndex(Minecraft mc) {
        String lang = mc.options != null ? mc.options.languageCode : "";
        if (lang == null) lang = "";
        if (lang.equals(indexLang) && !index.isEmpty()) return;
        indexLang = lang;
        List<Cand> list = new ArrayList<>();
        List<ItemInfo> infos = new ArrayList<>();
        for (Item it : BuiltInRegistries.ITEM) {
            if (it == Items.AIR) continue;
            Identifier id = BuiltInRegistries.ITEM.getKey(it);
            String[] w = id.getPath().split("_");
            String flat = String.join("", w);
            list.add(new Cand(it, w, flat, false));
            String local;
            try {
                local = Component.translatable(it.getDescriptionId()).getString();
            } catch (RuntimeException e) {
                local = id.getPath();
            }
            List<String> lw = ShopText.words(local);
            String lflat = String.join("", lw);
            if (!lw.isEmpty() && !lflat.equals(flat)) list.add(new Cand(it, lw.toArray(new String[0]), lflat, true));
            String shownId = id.getNamespace().equals("minecraft") ? id.getPath() : id.toString();
            infos.add(new ItemInfo(it, shownId, local, flat, lflat));
        }
        infos.sort(Comparator.comparing(ItemInfo::name, String.CASE_INSENSITIVE_ORDER));
        index = list;
        items = infos;
        RESOLVED.clear();
        UNRESOLVED.clear();
        for (Shop s : shops.values()) identify(s);
        viewDirty = true;
    }

    /** Item zu einem Schild-Namen (auch abgekuerzt); null = kein echtes Item. */
    static Item resolve(String name) {
        List<String> w = ShopText.words(name);
        if (w.isEmpty()) return null;
        String key = String.join(" ", w);
        Item cached = RESOLVED.get(key);
        if (cached != null) return cached;
        if (UNRESOLVED.contains(key)) return null;
        if (index.isEmpty()) ensureIndex(Minecraft.getInstance());
        Item best = direct(name);
        if (best == null) {
            double bestScore = 0;
            boolean bestLocal = true;
            int bestLen = Integer.MAX_VALUE;
            for (Cand c : index) {
                double sc = ShopText.score(w, c.words());
                if (sc <= 0) continue;
                boolean better = sc > bestScore + 1e-9
                        || Math.abs(sc - bestScore) <= 1e-9 && (bestLocal && !c.local()
                        || bestLocal == c.local() && c.flat().length() < bestLen);
                if (better) {
                    best = c.item();
                    bestScore = sc;
                    bestLocal = c.local();
                    bestLen = c.flat().length();
                }
            }
            if (bestScore < 0.3) best = null;
        }
        if (RESOLVED.size() + UNRESOLVED.size() > 8000) {
            RESOLVED.clear();
            UNRESOLVED.clear();
        }
        if (best != null) {
            RESOLVED.put(key, best);
        } else {
            UNRESOLVED.add(key);
        }
        return best;
    }

    /** "minecraft:diamond_boots" oder "diamond_boots" direkt als ID. */
    private static Item direct(String name) {
        String lower = name.strip().toLowerCase(Locale.ROOT).replace(' ', '_');
        if (lower.isEmpty()) return null;
        try {
            Identifier id = Identifier.tryParse(lower.contains(":") ? lower : "minecraft:" + lower);
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                Item it = BuiltInRegistries.ITEM.getValue(id);
                return it == Items.AIR ? null : it;
            }
        } catch (RuntimeException e) {
            // kein gueltiger Name
        }
        return null;
    }

    /** Genau dieser Name (ID oder Name in der Spielsprache, ohne Abkuerzung)? */
    static Item exactItem(String text) {
        Item d = direct(text);
        if (d != null) return d;
        String f = ShopText.flat(text);
        if (f.isEmpty()) return null;
        for (ItemInfo i : items) {
            if (i.idFlat().equals(f) || i.nameFlat().equals(f)) return i.item();
        }
        return null;
    }

    static List<ItemInfo> allItems() {
        if (items.isEmpty()) ensureIndex(Minecraft.getInstance());
        return items;
    }

    static String itemName(Item it) {
        try {
            return Component.translatable(it.getDescriptionId()).getString();
        } catch (RuntimeException e) {
            return BuiltInRegistries.ITEM.getKey(it).getPath();
        }
    }

    // =====================================================================================
    // Vergleich
    // =====================================================================================

    static Item itemOf(String key) {
        if (key == null || !key.startsWith("i:")) return null;
        Identifier id = Identifier.tryParse(key.substring(2));
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return null;
        Item it = BuiltInRegistries.ITEM.getValue(id);
        return it == Items.AIR ? null : it;
    }

    static String titleOf(String key) {
        Item it = itemOf(key);
        if (it != null) return itemName(it);
        for (Shop s : shops.values()) {
            if (s.key.equals(key)) return s.name;
        }
        return key.length() > 2 ? key.substring(2) : key;
    }

    /** Gesuchtes Item waehlen (leer = keins). Schaltet den Scanner dabei ein. */
    static void select(String key) {
        target = key == null ? "" : key;
        pinned = NONE;
        if (!target.isEmpty()) enabled = true;
        viewDirty = true;
        computeView(Minecraft.getInstance());
        TestConfig.save();
    }

    static View view() {
        return view;
    }

    static void computeView(Minecraft mc) {
        viewAt = System.currentTimeMillis();
        viewDirty = false;
        if (target.isEmpty() || mc.player == null) {
            view = null;
            return;
        }
        double px = mc.player.getX();
        double pz = mc.player.getZ();
        View v = new View(target, itemOf(target), titleOf(target));
        for (Shop s : shops.values()) {
            if (!s.key.equals(target)) continue;
            if (!special && !s.code.isEmpty()) continue;
            s.dist = dist(s, px, pz);
            if (range > 0 && s.dist > range) continue;
            v.total++;
            if (s.buy >= 0) v.buy.add(s);
            if (s.sell >= 0) v.sell.add(s);
        }
        v.buy.sort(Comparator.comparingDouble(Shop::buyEach).thenComparingDouble(s -> s.dist));
        v.sell.sort(Comparator.comparingDouble((Shop s) -> -s.sellEach()).thenComparingDouble(s -> s.dist));
        List<Shop> all = new ArrayList<>(v.buy);
        for (Shop s : v.sell) {
            if (s.buy < 0) all.add(s);
        }
        Shop[] pair = bestPair(all);
        if (pair != null) {
            v.pBuy = pair[0];
            v.pSell = pair[1];
        }
        view = v;
    }

    /**
     * Bestes Gewinn-Paar eines Items: der guenstigste Shop zum Kaufen und der teuerste zum Verkaufen, pro Stueck
     * verglichen. Items mit #-Nummer (verzaubert, umbenannt) nur mit derselben Nummer. null = kein Gewinn.
     */
    static Shop[] bestPair(List<Shop> list) {
        Map<String, Shop[]> byCode = new HashMap<>();
        for (Shop s : list) {
            Shop[] p = byCode.computeIfAbsent(s.code, k -> new Shop[2]);
            double b = s.buyEach();
            double v = s.sellEach();
            if (b >= 0 && (p[0] == null || b < p[0].buyEach() || b == p[0].buyEach() && s.dist < p[0].dist)) p[0] = s;
            if (v >= 0 && (p[1] == null || v > p[1].sellEach() || v == p[1].sellEach() && s.dist < p[1].dist)) p[1] = s;
        }
        Shop[] best = null;
        double bestGain = 1e-9;
        for (Shop[] p : byCode.values()) {
            if (p[0] == null || p[1] == null) continue;
            double gain = p[1].sellEach() - p[0].buyEach();
            if (gain > bestGain) {
                bestGain = gain;
                best = p;
            }
        }
        return best;
    }

    static double gain(Shop[] pair) {
        return pair == null ? 0 : pair[1].sellEach() - pair[0].buyEach();
    }

    private static double dist(Shop s, double px, double pz) {
        double dx = BlockPos.getX(s.pos) + 0.5 - px;
        double dz = BlockPos.getZ(s.pos) + 0.5 - pz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Ein Item in der Suchliste: alle Shops mit diesem Item zusammengefasst. */
    static final class Group {
        final String key;
        final Item item;
        String name;
        String search = "";     // alle Namen klein und zusammengeschrieben (fuer die Suche)
        int count;
        double minBuy = -1;     // guenstigster Kauf pro Stueck
        double maxSell = -1;    // teuerster Verkauf pro Stueck
        final List<Shop> list = new ArrayList<>();
        Shop[] pair;            // Gewinn: hier kaufen [0], dort verkaufen [1]; null = keiner
        double gain;            // Gewinn pro Stueck

        Group(String key, Item item, String name) {
            this.key = key;
            this.item = item;
            this.name = name;
        }

        boolean profit() {
            return pair != null;
        }
    }

    /** Alle gefundenen Items dieser Welt (nach Name sortiert). */
    static List<Group> groups() {
        Map<String, Group> map = new LinkedHashMap<>();
        double px = 0;
        double pz = 0;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            px = mc.player.getX();
            pz = mc.player.getZ();
        }
        for (Shop s : shops.values()) {
            if (!special && !s.code.isEmpty()) continue;
            s.dist = dist(s, px, pz);
            if (range > 0 && s.dist > range) continue;
            Group g = map.get(s.key);
            if (g == null) {
                String id = s.item != null ? ShopText.flat(BuiltInRegistries.ITEM.getKey(s.item).getPath()) : "";
                g = new Group(s.key, s.item, s.item != null ? itemName(s.item) : s.name);
                g.search = ShopText.flat(g.name) + " " + id;
                map.put(s.key, g);
            }
            String raw = ShopText.flat(s.name);
            if (!g.search.contains(raw)) g.search += " " + raw;
            g.count++;
            double b = s.buyEach();
            double v = s.sellEach();
            if (b >= 0 && (g.minBuy < 0 || b < g.minBuy)) g.minBuy = b;
            if (v >= 0 && v > g.maxSell) g.maxSell = v;
            g.list.add(s);
        }
        List<Group> out = new ArrayList<>(map.values());
        for (Group g : out) {
            g.pair = bestPair(g.list);
            g.gain = gain(g.pair);
        }
        out.sort(Comparator.comparing((Group g) -> g.name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static Shop shop(long pos) {
        return shops.get(pos);
    }

    static boolean inWorld() {
        return world != null;
    }

    // =====================================================================================
    // Texte
    // =====================================================================================

    static String money(double v) {
        return ShopText.money(v, !"en".equals(Lang.code()));
    }

    /** "#" in einem uebersetzten Text durch einen Wert ersetzen (die Stelle ist je nach Sprache anders). */
    static String fill(String raw, Object a) {
        return Lang.t(raw).replace("#", String.valueOf(a));
    }

    static String fill(String raw, Object a, Object b) {
        return Lang.t(raw).replace("#", String.valueOf(a)).replace("%", String.valueOf(b));
    }

    /** "150 für 1" bzw. "105 für 64 (1,64 pro Stück)". */
    static String offer(Shop s, boolean buy) {
        double price = buy ? s.buy : s.sell;
        String t = fill("# für %", money(price), s.amount);
        if (s.amount != 1) t += " (" + fill("# pro Stück", money(price / s.amount)) + ")";
        return t;
    }

    /** "1 Shop" / "5 Shops". */
    static String shopCount(int n) {
        return n == 1 ? Lang.t("1 Shop") : fill("# Shops", n);
    }

    static String distance(double d) {
        if (d < 1000) return Math.round(d) + " m";
        return money(Math.round(d / 100.0) / 10.0) + " km";
    }

    /** "vor 3 Std." - leer, wenn das Schild gerade erst gesehen wurde. */
    static String ago(long seen) {
        long min = (System.currentTimeMillis() - seen) / 60_000L;
        if (min < 5) return "";
        // "#" steht fuer die Zahl (die Reihenfolge ist je nach Sprache anders)
        if (min < 60) return fill("vor # Min.", min);
        long h = min / 60;
        if (h < 48) return fill("vor # Std.", h);
        return fill("vor # Tagen", h / 24);
    }

    /** Sign-Farben sind fuer helles Holz gedacht: dunkle Farben aufhellen, damit man sie lesen kann. */
    static int readable(int rgb) {
        if (rgb < 0 || rgb == 0) return Ui.TEXT;
        int r = rgb >> 16 & 255;
        int g = rgb >> 8 & 255;
        int b = rgb & 255;
        double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        int c = 0xFF000000 | rgb;
        return lum < 0.45 ? Ui.lerp(c, 0xFFFFFFFF, 0.4f) : c;
    }

    static String scanText() {
        if (!enabled) return Lang.t("Sucht, sobald es an ist.");
        if (world == null) return Lang.t("Wartet auf die Welt.");
        if (passes == 0) return fill("Erster Rundgang: # Chunks durchsucht", passLoaded);
        return fill("Alles durchsucht (# Chunks), Runde %", lastLoaded, passes + 1);
    }

    /** Fuer das Menue. */
    static String status() {
        if (!enabled || world == null) return scanText();
        int unknown = 0;
        for (Shop s : shops.values()) {
            if (s.item == null) unknown++;
        }
        String s = fill("# Shops gefunden", shops.size());
        if (unknown > 0) s += " (" + fill("davon # ohne bekanntes Item", unknown) + ")";
        return s + "  ·  " + scanText();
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
            View v = view;
            if (v != null && Render3D.begin(mc, delta.getGameTimeDeltaPartialTick(true))) drawWorld(g, mc, v);
            if (panel && !HudPos.covered(mc)) drawPanel(g, mc, v);
        } finally {
            Ui.alpha = old;
        }
    }

    private static AABB box(Shop s) {
        if (s.chest == NONE) {
            int x = BlockPos.getX(s.pos);
            int y = BlockPos.getY(s.pos);
            int z = BlockPos.getZ(s.pos);
            return new AABB(x + 0.1, y + 0.1, z + 0.1, x + 0.9, y + 0.9, z + 0.9);
        }
        long a = s.chest;
        long b = s.chest2 != NONE ? s.chest2 : s.chest;
        double x1 = Math.min(BlockPos.getX(a), BlockPos.getX(b)) + 0.0625;
        double y1 = Math.min(BlockPos.getY(a), BlockPos.getY(b));
        double z1 = Math.min(BlockPos.getZ(a), BlockPos.getZ(b)) + 0.0625;
        double x2 = Math.max(BlockPos.getX(a), BlockPos.getX(b)) + 0.9375;
        double y2 = Math.max(BlockPos.getY(a), BlockPos.getY(b)) + 0.875;
        double z2 = Math.max(BlockPos.getZ(a), BlockPos.getZ(b)) + 0.9375;
        return new AABB(x1, y1, z1, x2, y2, z2);
    }

    private static void drawWorld(GuiGraphicsExtractor g, Minecraft mc, View v) {
        int n = Math.max(1, Math.min(100, marks));
        // von hinten nach vorn: der beste Shop wird zuletzt (oben drauf) gezeichnet
        for (int i = Math.min(n, v.sell.size()) - 1; i >= 0; i--) mark(g, mc, v.sell.get(i), false, i);
        for (int i = Math.min(n, v.buy.size()) - 1; i >= 0; i--) mark(g, mc, v.buy.get(i), true, i);
        if (tracer) {
            if (!v.buy.isEmpty()) Render3D.tracer(g, box(v.buy.get(0)).getCenter(), C_BUY);
            if (!v.sell.isEmpty()) Render3D.tracer(g, box(v.sell.get(0)).getCenter(), C_SELL);
        }
        Shop pin = pinned != NONE ? shops.get(pinned) : null;
        if (pin != null) {
            AABB bb = box(pin).inflate(0.06);
            Render3D.outline(g, bb, C_PIN, false);
            Render3D.tracer(g, bb.getCenter(), C_PIN);
            label(g, mc, bb, Lang.t("Ziel") + ": " + pin.owner + " · " + distance(dist(pin, mc.player.getX(),
                    mc.player.getZ())), C_PIN, -33);
        }
    }

    private static void mark(GuiGraphicsExtractor g, Minecraft mc, Shop s, boolean buy, int rank) {
        int base = buy ? C_BUY : C_SELL;
        int color = rank == 0 ? base : Ui.withA(base, 0x99);
        AABB bb = box(s);
        if (boxes) Render3D.outline(g, bb, color, false);
        if (!labels) return;
        String head = rank == 0 ? Lang.t(buy ? "Günstigster Kauf" : "Bester Verkauf") + ": "
                : Lang.t(buy ? "Kaufen" : "Verkaufen") + " #" + (rank + 1) + ": ";
        label(g, mc, bb, head + offer(s, buy), color, buy ? -22 : -11);
    }

    /** Text mittig ueber einem Kasten (ohne Uebersetzung - Namen bleiben, wie sie sind). */
    private static void label(GuiGraphicsExtractor g, Minecraft mc, AABB bb, String text, int color, int yOff) {
        Vec3 c = bb.getCenter();
        double[] p = Render3D.project(c.x, bb.maxY + 0.25, c.z);
        if (p[2] <= 0.05) return;
        int tw = mc.font.width(text);
        int x = (int) Math.round(p[0]) - tw / 2;
        int y = (int) Math.round(p[1]) + yOff;
        Ui.fill(g, x - 2, y - 1, x + tw + 2, y + 9, 0x90000000);
        g.text(mc.font, text, x, y, Ui.mul(0xFF000000 | color), true);
    }

    private static void drawPanel(GuiGraphicsExtractor g, Minecraft mc, View v) {
        var font = mc.font;
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        String title;
        if (v == null) {
            title = "Shop Scanner";
            lines.add(fill("# Shops gefunden", shops.size()));
            colors.add(Ui.TEXT);
            if (!profitLine.isEmpty()) {
                lines.add(profitLine);
                colors.add(C_PROFIT);
            }
            lines.add(Lang.t("Item eingeben: Menü → Shop Scanner"));
            colors.add(Ui.MUTED);
        } else {
            title = v.title;
            if (v.buy.isEmpty()) {
                lines.add(Lang.t("Kaufen: kein Shop gefunden"));
                colors.add(Ui.MUTED);
            } else {
                Shop b = v.buy.get(0);
                lines.add(Lang.t("Kaufen") + ": " + offer(b, true) + "  ·  " + b.owner + "  ·  " + distance(b.dist));
                colors.add(C_BUY);
            }
            if (v.sell.isEmpty()) {
                lines.add(Lang.t("Verkaufen: kein Shop gefunden"));
                colors.add(Ui.MUTED);
            } else {
                Shop s = v.sell.get(0);
                lines.add(Lang.t("Verkaufen") + ": " + offer(s, false) + "  ·  " + s.owner + "  ·  " + distance(s.dist));
                colors.add(C_SELL);
            }
            if (v.pBuy != null) {
                lines.add(fill("Gewinn möglich: +# pro Stück", money(v.pSell.sellEach() - v.pBuy.buyEach())));
                colors.add(C_PROFIT);
            }
            lines.add(shopCount(v.total) + "  ·  " + scanText());
            colors.add(Ui.MUTED);
        }
        boolean icon = v != null && v.item != null;
        int titleX = icon ? 24 : 6;
        int w = titleX + font.width(title) + 8;
        for (String l : lines) w = Math.max(w, font.width(l) + 12);
        int h = (icon ? 22 : 16) + lines.size() * 11 + 2;
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        w = Math.min(w, sw - 8);
        boolean right = corner == 1 || corner == 3;
        boolean bottom = corner >= 2;
        int off = Extras.infoOffset(mc, corner);
        if (off == 0 && corner == 1) off = Extras.baseTop(mc, 1);
        int x = right ? sw - 4 - w : 4;
        int y = bottom ? sh - 4 - h - off : 4 + off;
        float[] at = HudPos.at(HudPos.SHOP, x, y, w, h); // frei verschoben?
        x = Math.round(at[0]);
        y = Math.round(at[1]);
        Ui.roundRect(g, x, y, w, h, 4, 0xB0101018);
        Ui.fill(g, x + 2, y, x + w - 2, y + 1, v != null && !v.buy.isEmpty() ? C_BUY : Theme.accent());
        if (icon) {
            try {
                g.fakeItem(new ItemStack(v.item), x + 4, y + 3);
            } catch (RuntimeException e) {
                // ohne Bild
            }
        }
        g.text(font, title, x + titleX, y + (icon ? 7 : 4), Ui.mul(0xFFFFFFFF), true);
        int ly = y + (icon ? 22 : 16);
        for (int i = 0; i < lines.size(); i++) {
            g.text(font, lines.get(i), x + 6, ly + i * 11, Ui.mul(colors.get(i)), true);
        }
    }

    // =====================================================================================
    // Menue
    // =====================================================================================

    /** Taste "Shop-Suche": das Suchfenster oeffnen. */
    static void openSearch() {
        Minecraft mc = Minecraft.getInstance();
        mc.gui.setScreen(new ShopScreen(mc.gui.screen()));
    }

    static Screen settings(Screen parent) {
        return new ModuleScreen(parent, "Shop Scanner", f -> {
            f.description("Liest Shop-Schilder: Besitzer, Anzahl, Preis (B = du kaufst, S = du verkaufst) und Item. "
                    + "Für das gesuchte Item zeigt er den günstigsten Shop zum Kaufen und den teuersten zum "
                    + "Verkaufen. Verglichen wird immer der Preis pro Stück.");
            if (!(parent instanceof ShopScreen)) {
                f.wideButton("Item suchen", true, () -> Minecraft.getInstance().gui.setScreen(new ShopScreen(parent)));
            }
            f.section("Suchen");
            f.slider("Tempo (Chunks pro Tick)", 1, 128, () -> speed, v -> speed = v, 4);
            f.toggle("Nur Schilder an Kisten, Fässern und Shulker-Kisten", () -> onlyChests, v -> {
                onlyChests = v;
                rescan();
            }, false);
            f.toggle("Gefundene Shops pro Server merken", () -> remember, v -> remember = v, true);
            f.wideButton("Gemerkte Shops dieser Welt vergessen", false, ShopScanner::forget, true);
            f.section("Vergleich");
            f.slider("Reichweite (Blöcke, 0 = alle gefundenen)", 0, 50000, () -> range, v -> {
                range = v;
                viewDirty = true;
            }, 0);
            f.toggle("Items mit # mitzählen (verzaubert, umbenannt)", () -> special, v -> {
                special = v;
                viewDirty = true;
            }, true);
            f.section("Anzeige");
            f.toggle("Kästen um die besten Shops", () -> boxes, v -> boxes = v, true);
            f.slider("So viele Shops je Seite markieren", 1, 50, () -> marks, v -> marks = v, 3);
            f.toggle("Preis über den Shops", () -> labels, v -> labels = v, true);
            f.toggle("Linie zum günstigsten und zum teuersten Shop", () -> tracer, v -> tracer = v, true);
            f.toggle("Feld mit den besten Preisen", () -> panel, v -> panel = v, true);
            f.wideButton("Feld auf dem Bildschirm verschieben", false, () -> HudPos.edit(f), true);
            f.note("Grün = hier kaufen (günstigster zuerst), Gelb = hier verkaufen (teuerster zuerst). Angezeigt wird "
                    + "erst etwas, wenn du ein Item gewählt hast.");
            f.note("Weiter als deine Sichtweite schickt der Server keine Schilder. Shops, an denen du vorbeigekommen "
                    + "bist, bleiben aber gemerkt, auch nach einem Neustart.");
            f.note(ShopScanner::status);
            f.footer(() -> enabled, v -> enabled = v);
        });
    }
}

/**
 * Suchfenster des Shop Scanners: oben das Suchfeld, links die gefundenen Items (beim Tippen auch alle anderen
 * Items des Spiels), rechts die Shops fuer das gewaehlte Item - zum Kaufen die guenstigsten zuerst, zum
 * Verkaufen die teuersten zuerst. Ein Klick auf einen Shop markiert ihn mit einer Linie.
 */
final class ShopScreen extends Screen {
    private static final int ROW = 22;
    private static final int PAD = 10;
    private static final int LANE = 7;
    private static final int MID = 13;
    private static final int MAX_EXTRA = 150;   // beim Tippen hoechstens so viele Items ohne Shop

    /** Eine Zeile links: ein Item (mit oder ohne gefundene Shops). */
    private record Entry(String key, Item item, String name, int count, boolean profit, double gain) {
    }

    /** Eine Zeile rechts: Ueberschrift (rank -1), Hinweis (rank -2) oder ein Shop. */
    private record Row(ShopScanner.Shop shop, boolean buy, int rank, String text) {
        // rank: -1 Ueberschrift, -2 Hinweis, -3 Gewinn (kaufen hier, verkaufen dort), sonst Platz in der Liste
    }

    private final Screen parent;
    private final long openedAt = System.currentTimeMillis();
    private boolean closing;
    private boolean closed;
    private long closeAt;
    private EditBox searchBox;
    private String search = "";
    private List<ShopScanner.Group> groups = List.of();
    private final List<Entry> left = new ArrayList<>();
    private final List<Row> right = new ArrayList<>();
    private int scrollL;
    private int scrollR;
    private int rows;
    private int px;
    private int py;
    private int pw;
    private int ph;
    private int lx;
    private int rx;
    private int leftW;
    private int rightW;
    private int listY;
    private int capY;
    private int statusY;
    private int footY;
    private final List<Button> leftBtns = new ArrayList<>();
    private final List<Button> rightBtns = new ArrayList<>();
    private Button activeBtn;
    private Button profitBtn;
    private Button settingsBtn;
    private Button backBtn;
    private final Map<AbstractWidget, Integer> baseY = new LinkedHashMap<>();
    private final Map<Item, ItemStack> icons = new HashMap<>();
    private long refreshedAt;

    ShopScreen(Screen parent) {
        super(Component.literal("Shop Scanner"));
        this.parent = parent;
    }

    // ---------- Daten ----------

    private void refresh() {
        refreshedAt = System.currentTimeMillis();
        groups = ShopScanner.groups();
        String q = search.strip().toLowerCase(Locale.ROOT);
        String qf = ShopText.flat(search);
        left.clear();
        Set<String> keys = new HashSet<>();
        for (ShopScanner.Group g : groups) {
            if (ShopScanner.profitOnly && !g.profit()) continue;
            if (!q.isEmpty() && !g.name.toLowerCase(Locale.ROOT).contains(q) && (qf.isEmpty() || !g.search.contains(qf))) {
                continue;
            }
            left.add(new Entry(g.key, g.item, g.name, g.count, g.profit(), g.gain));
            keys.add(g.key);
        }
        // Gewinne: der groesste Gewinn pro Stueck zuerst
        if (ShopScanner.profitOnly) left.sort((a, b) -> Double.compare(b.gain(), a.gain()));
        if (!qf.isEmpty() && !ShopScanner.profitOnly) {
            // beim Tippen: auch Items, fuer die (noch) kein Shop gefunden wurde
            int extra = 0;
            for (ShopScanner.ItemInfo i : ShopScanner.allItems()) {
                if (extra >= MAX_EXTRA) break;
                String key = "i:" + BuiltInRegistries.ITEM.getKey(i.item());
                if (keys.contains(key)) continue;
                if (!i.name().toLowerCase(Locale.ROOT).contains(q) && !i.idFlat().contains(qf)
                        && !i.nameFlat().contains(qf)) {
                    continue;
                }
                left.add(new Entry(key, i.item(), i.name(), 0, false, 0));
                keys.add(key);
                extra++;
            }
        }
        rebuildRight();
        clampScroll();
    }

    private void rebuildRight() {
        right.clear();
        if (ShopScanner.target.isEmpty()) return;
        ShopScanner.View v = ShopScanner.view();
        if (v == null || !v.key.equals(ShopScanner.target)) {
            ShopScanner.computeView(this.minecraft);
            v = ShopScanner.view();
        }
        if (v == null) return;
        if (v.pBuy != null) right.add(new Row(null, true, -3, null));
        right.add(new Row(null, true, -1, Lang.t("Kaufen – günstigste zuerst") + " (" + v.buy.size() + ")"));
        if (v.buy.isEmpty()) right.add(new Row(null, true, -2, Lang.t("Noch kein Shop gefunden, der es verkauft")));
        for (int i = 0; i < v.buy.size(); i++) right.add(new Row(v.buy.get(i), true, i, null));
        right.add(new Row(null, false, -1, Lang.t("Verkaufen – teuerste zuerst") + " (" + v.sell.size() + ")"));
        if (v.sell.isEmpty()) right.add(new Row(null, false, -2, Lang.t("Noch kein Shop gefunden, der es ankauft")));
        for (int i = 0; i < v.sell.size(); i++) right.add(new Row(v.sell.get(i), false, i, null));
    }

    /** Genau ein Item eingetippt (Name, ID oder Name vom Schild)? Dann gleich auswaehlen. */
    private String exactKey(String s) {
        String f = ShopText.flat(s);
        if (f.isEmpty()) return null;
        for (ShopScanner.Group g : groups) {
            if (ShopText.flat(g.name).equals(f) || (" " + g.search + " ").contains(" " + f + " ")) return g.key;
        }
        Item it = ShopScanner.exactItem(s);
        return it != null ? "i:" + BuiltInRegistries.ITEM.getKey(it) : null;
    }

    private void onSearch(String s) {
        search = s;
        scrollL = 0;
        refresh();
        String exact = exactKey(s);
        if (exact != null && !exact.equals(ShopScanner.target)) choose(exact);
    }

    private void choose(String key) {
        ShopScanner.select(key);
        scrollR = 0;
        rebuildRight();
        clampScroll();
    }

    private void clampScroll() {
        scrollL = Math.max(0, Math.min(scrollL, Math.max(0, left.size() - rows)));
        scrollR = Math.max(0, Math.min(scrollR, Math.max(0, right.size() - rows)));
    }

    private Entry leftAt(int r) {
        int i = scrollL + r;
        return i >= 0 && i < left.size() ? left.get(i) : null;
    }

    private Row rightAt(int r) {
        int i = scrollR + r;
        return i >= 0 && i < right.size() ? right.get(i) : null;
    }

    // ---------- Aufbau ----------

    @Override
    protected void init() {
        GuiScale.apply();
        this.width = this.minecraft.getWindow().getGuiScaledWidth();
        this.height = this.minecraft.getWindow().getGuiScaledHeight();
        leftBtns.clear();
        rightBtns.clear();
        icons.clear();

        rows = Math.max(4, Math.min(11, (this.height - 160) / ROW));
        pw = Math.min(600, this.width - 12);
        int inner = pw - 2 * PAD;
        leftW = Math.round((inner - MID) * 0.42f);
        rightW = inner - MID - leftW;
        int searchRel = Ui.HEADER_H + 8;
        int statusRel = searchRel + 20 + 5;
        int capRel = statusRel + 12;
        int listRel = capRel + 12;
        int footRel = listRel + rows * ROW + 8;
        ph = footRel + 7 + 20 + 8;
        px = (this.width - pw) / 2;
        py = Math.max(4, (this.height - ph) / 2);
        lx = px + PAD;
        rx = lx + leftW + MID;
        statusY = py + statusRel;
        capY = py + capRel;
        listY = py + listRel;
        footY = py + footRel + 7;

        if (searchBox == null) {
            searchBox = new EditBox(this.font, 0, 0, inner, 20, Lang.literal("Suchen"));
            searchBox.setHint(Lang.literal("Item suchen, z.B. Diamond Boots"));
            searchBox.setMaxLength(40);
            searchBox.setValue(search);
            searchBox.setResponder(this::onSearch);
        }
        String pl = Lang.t("Nur Gewinne");
        int pbW = Math.max(80, Ui.buttonWidth(this.font, pl));
        profitBtn = addWidget(Button.builder(Component.literal(pl), b -> {
            ShopScanner.profitOnly = !ShopScanner.profitOnly;
            scrollL = 0;
            TestConfig.save();
            refresh();
        }).bounds(lx + inner - pbW, py + searchRel, pbW, 20).build());
        searchBox.setWidth(inner - pbW - 6);
        searchBox.setX(lx);
        searchBox.setY(py + searchRel);
        addWidget(searchBox); // gezeichnet wird es von uns selbst (ueber dem Panel)
        setInitialFocus(searchBox);

        for (int i = 0; i < rows; i++) {
            final int r = i;
            int y = listY + i * ROW;
            leftBtns.add(addWidget(Button.builder(Component.empty(), b -> {
                Entry e = leftAt(r);
                if (e == null) return;
                choose(e.key().equals(ShopScanner.target) ? "" : e.key()); // nochmal klicken = abwaehlen
            }).bounds(lx, y, leftW - LANE, ROW).build()));
            rightBtns.add(addWidget(Button.builder(Component.empty(), b -> {
                Row row = rightAt(r);
                if (row != null && row.rank() == -3) {
                    // Gewinn: erst zum Kaufen-Shop, beim zweiten Klick zum Verkaufen-Shop
                    ShopScanner.View v = ShopScanner.view();
                    if (v == null || v.pBuy == null) return;
                    ShopScanner.pinned = ShopScanner.pinned == v.pBuy.pos ? v.pSell.pos : v.pBuy.pos;
                    return;
                }
                if (row == null || row.shop() == null) return;
                ShopScanner.pinned = ShopScanner.pinned == row.shop().pos ? ShopScanner.NONE : row.shop().pos;
            }).bounds(rx, y, rightW - LANE, ROW).build()));
        }

        int activeW = 16 + 6 + this.font.width(Lang.t("Aktiv")) + 4;
        activeBtn = addWidget(Button.builder(Component.empty(), b -> {
            ShopScanner.enabled = !ShopScanner.enabled;
            TestConfig.save();
        }).bounds(lx, footY, activeW, 20).build());
        int backW = Math.max(72, Ui.buttonWidth(this.font, CommonComponents.GUI_BACK.getString()));
        backBtn = addWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(px + pw - PAD - backW, footY, backW, 20).build());
        String set = Lang.t("Einstellungen");
        int setW = Math.max(72, Ui.buttonWidth(this.font, set));
        settingsBtn = addWidget(Button.builder(Component.literal(set),
                b -> this.minecraft.gui.setScreen(ShopScanner.settings(this)))
                .bounds(px + pw - PAD - backW - 6 - setW, footY, setW, 20).build());

        baseY.clear();
        for (var c : this.children()) {
            if (c instanceof AbstractWidget w) baseY.put(w, w.getY());
        }
        refresh();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if ((event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER) && !left.isEmpty()) {
            choose(left.get(0).key()); // Enter: das oberste Item der Liste
            return true;
        }
        return super.keyPressed(event);
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int d = scrollY > 0 ? -3 : 3;
        if (mouseX < rx - MID / 2.0) {
            scrollL += d;
        } else {
            scrollR += d;
        }
        clampScroll();
        return true;
    }

    // ---------- Zeichnen ----------

    private ItemStack icon(Item it) {
        return icons.computeIfAbsent(it, Item::getDefaultInstance);
    }

    private void drawIcon(GuiGraphicsExtractor g, Item it, String name, int x, int y) {
        if (it != null) {
            try {
                g.fakeItem(icon(it), x, y);
                return;
            } catch (RuntimeException e) {
                // Ersatzkaestchen
            }
        }
        String ch = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        Ui.fill(g, x, y, x + 16, y + 16, 0xFF3A3450);
        g.text(this.font, ch, x + (16 - this.font.width(ch)) / 2, y + 4, Ui.mul(Ui.MUTED), true);
    }

    /** Text ohne Uebersetzung (Namen, fertige Zeilen); zu breit = verkleinert, nie abgeschnitten. */
    private void raw(GuiGraphicsExtractor g, String s, int x, int y, int max, int color) {
        int w = this.font.width(s);
        if (max <= 0 || w <= max) {
            g.text(this.font, s, x, y, Ui.mul(color), true);
            return;
        }
        float sc = max / (float) w;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y + (1f - sc) * 4f);
        pose.scale(sc, sc);
        g.text(this.font, s, 0, 0, Ui.mul(color), true);
        pose.popMatrix();
    }

    private void listBar(GuiGraphicsExtractor g, Object key, int x, int top, int total, int scroll, int mx, int my) {
        if (total <= rows) return;
        int trackY = top + 2;
        int trackH = rows * ROW - 6;
        int thumbH = Math.max(14, trackH * rows / total);
        int thumbY = trackY + Math.round((trackH - thumbH) * (scroll / (float) (total - rows)));
        boolean over = mx >= x - 2 && mx < x + LANE && my >= top && my < top + rows * ROW;
        Ui.scrollbar(g, x + 2, trackY, trackH, thumbY, thumbH, Ui.ease(key, 0, over ? 1f : 0f, 0.3f));
    }

    private void hint(GuiGraphicsExtractor g, String text, int x, int y, int w) {
        List<String> lines = Ui.wrap(this.font, Lang.t(text), w);
        for (int i = 0; i < lines.size(); i++) raw(g, lines.get(i), x, y + i * 10, w, Ui.withA(Ui.MUTED, 0xC0));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (System.currentTimeMillis() - refreshedAt > 1000) refresh();
        Ui.beginFrame();
        long nowMs = System.currentTimeMillis();
        float closeProgress = 0f;
        float t;
        if (closing) {
            closeProgress = Theme.animations ? Math.min(1f, (nowMs - closeAt) / 150f) : 1f;
            t = 1f - closeProgress;
        } else {
            t = Theme.animations ? Math.min(1f, (nowMs - openedAt) / 180f) : 1f;
        }
        float ease = 1f - (1f - t) * (1f - t);
        int d = Math.round((1f - ease) * 10f);
        float ga = Math.max(0.06f, ease);
        for (var e : baseY.entrySet()) e.getKey().setY(e.getValue() + d);
        searchBox.setAlpha(ga);
        super.extractRenderState(g, mouseX, mouseY, delta);

        Ui.alpha = 1f;
        Fx.backdrop(g, this.width, this.height, mouseX, mouseY);
        boolean icons = ga >= 0.85f;
        Ui.alpha = ga;
        Fx.panelGlow(g, px, py + d, pw, ph, ease);
        Ui.panel(g, this.font, px, py + d, pw, ph, this.title.getString(), 0);
        Fx.openFlash(g, px, py + d, pw, ph, ease);

        searchBox.extractRenderState(g, mouseX, mouseY, delta);
        Ui.field(g, searchBox);
        raw(g, ShopScanner.status(), lx + 2, statusY + d, pw - 2 * PAD - 4, Ui.MUTED);

        // Ueberschriften
        String leftCap = ShopScanner.profitOnly ? Lang.t("Mit Gewinn") + ": " + left.size()
                : search.isBlank() ? Lang.t("Gefundene Items") + ": " + left.size()
                : Lang.t("Treffer") + ": " + left.size();
        raw(g, leftCap, lx + 2, capY + d, leftW - LANE - 4, Ui.MUTED);
        String rightCap = ShopScanner.target.isEmpty() ? Lang.t("Shops")
                : ShopScanner.titleOf(ShopScanner.target);
        raw(g, rightCap, rx + 2, capY + d, rightW - LANE - 4, ShopScanner.target.isEmpty() ? Ui.MUTED : Theme.accent());
        int midX = lx + leftW + MID / 2;
        Ui.fill(g, midX, listY + d, midX + 1, listY + d + rows * ROW, Ui.HAIR);

        double ppx = this.minecraft.player != null ? this.minecraft.player.getX() : 0;
        double ppz = this.minecraft.player != null ? this.minecraft.player.getZ() : 0;
        for (int r = 0; r < rows; r++) {
            int y = listY + d + r * ROW;
            // links: Items
            Entry e = leftAt(r);
            Button lb = leftBtns.get(r);
            lb.active = e != null;
            if (e != null) {
                boolean sel = e.key().equals(ShopScanner.target);
                boolean over = mouseX >= lx && mouseX < lx + leftW - LANE && mouseY >= y && mouseY < y + ROW;
                float hv = Ui.ease(lb, 2, over ? 1f : 0f, 0.3f);
                if (sel) {
                    Ui.roundRect(g, lx, y, leftW - LANE, ROW - 1, 3, Ui.withA(Theme.accent(), 0x40));
                } else if (hv > 0.01f) {
                    Ui.roundRect(g, lx, y, leftW - LANE, ROW - 1, 3, Ui.withA(0xFFFFFF, Math.round(0x12 * hv)));
                }
                if (icons) drawIcon(g, e.item(), e.name(), lx + 4, y + 3);
                String cnt = ShopScanner.profitOnly ? "+" + ShopScanner.fill("# pro Stück", ShopScanner.money(e.gain()))
                        : e.count() == 0 ? Lang.t("kein Shop") : ShopScanner.shopCount(e.count());
                int cw = this.font.width(cnt);
                int cx = lx + leftW - LANE - 6 - cw;
                g.text(this.font, cnt, cx, y + 7, Ui.mul(e.profit() ? ShopScanner.C_PROFIT
                        : e.count() == 0 ? Ui.withA(Ui.MUTED, 0x90) : Ui.MUTED), true);
                raw(g, e.name(), lx + 26, y + 7, cx - 8 - (lx + 26),
                        sel ? Theme.accent() : e.count() == 0 ? Ui.MUTED : Ui.TEXT);
            }
            // rechts: Shops
            Row row = rightAt(r);
            Button rb = rightBtns.get(r);
            rb.active = row != null && (row.shop() != null || row.rank() == -3);
            if (row == null) continue;
            int rw = rightW - LANE;
            if (row.rank() == -3) {
                ShopScanner.View v = ShopScanner.view();
                if (v == null || v.pBuy == null) continue;
                boolean over = mouseX >= rx && mouseX < rx + rw && mouseY >= y && mouseY < y + ROW;
                Ui.roundRect(g, rx, y, rw, ROW - 1, 3, Ui.withA(ShopScanner.C_PROFIT, over ? 0x40 : 0x24));
                raw(g, ShopScanner.fill("Gewinn: +# pro Stück", ShopScanner.money(v.pSell.sellEach() - v.pBuy.buyEach())),
                        rx + 4, y + 2, rw - 8, ShopScanner.C_PROFIT);
                String a = (v.pBuy.owner.isEmpty() ? "?" : v.pBuy.owner) + " (" + ShopScanner.distance(
                        Math.hypot(BlockPos.getX(v.pBuy.pos) + 0.5 - ppx, BlockPos.getZ(v.pBuy.pos) + 0.5 - ppz)) + ")";
                String b2 = (v.pSell.owner.isEmpty() ? "?" : v.pSell.owner) + " (" + ShopScanner.distance(
                        Math.hypot(BlockPos.getX(v.pSell.pos) + 0.5 - ppx, BlockPos.getZ(v.pSell.pos) + 0.5 - ppz)) + ")";
                raw(g, ShopScanner.fill("kaufen bei # → verkaufen bei %", a, b2), rx + 4, y + 12, rw - 8,
                        Ui.withA(Ui.TEXT, 0xD0));
                continue;
            }
            if (row.shop() == null) {
                int col = row.rank() == -1 ? (row.buy() ? ShopScanner.C_BUY : ShopScanner.C_SELL) : Ui.MUTED;
                raw(g, row.text(), rx + 4, y + 8, rw - 8, col);
                if (row.rank() == -1) Ui.fill(g, rx + 4, y + 19, rx + rw - 4, y + 20, Ui.HAIR);
                continue;
            }
            ShopScanner.Shop s = row.shop();
            boolean over = mouseX >= rx && mouseX < rx + rw && mouseY >= y && mouseY < y + ROW;
            float hv = Ui.ease(rb, 2, over ? 1f : 0f, 0.3f);
            boolean pin = ShopScanner.pinned == s.pos;
            if (pin) {
                Ui.roundRect(g, rx, y, rw, ROW - 1, 3, Ui.withA(ShopScanner.C_PIN, 0x38));
            } else if (hv > 0.01f) {
                Ui.roundRect(g, rx, y, rw, ROW - 1, 3, Ui.withA(0xFFFFFF, Math.round(0x12 * hv)));
            }
            int side = row.buy() ? ShopScanner.C_BUY : ShopScanner.C_SELL;
            String dist = ShopScanner.distance(Math.hypot(BlockPos.getX(s.pos) + 0.5 - ppx, BlockPos.getZ(s.pos) + 0.5 - ppz));
            int dw = this.font.width(dist);
            g.text(this.font, dist, rx + rw - 6 - dw, y + 2, Ui.mul(Ui.MUTED), true);
            String price = (row.rank() + 1) + ".  " + ShopScanner.offer(s, row.buy());
            raw(g, price, rx + 4, y + 2, rw - 18 - dw, row.rank() == 0 ? side : Ui.lerp(side, Ui.TEXT, 0.35f));
            String owner = s.owner.isEmpty() ? "?" : s.owner;
            int ow = Math.min(this.font.width(owner), rw / 2);
            raw(g, owner, rx + 4, y + 12, ow, ShopScanner.readable(s.ownerColor));
            String more = BlockPos.getX(s.pos) + " " + BlockPos.getY(s.pos) + " " + BlockPos.getZ(s.pos)
                    + (s.code.isEmpty() ? "" : "  " + s.code);
            String ago = ShopScanner.ago(s.seen);
            if (!ago.isEmpty()) more += "  ·  " + ago;
            raw(g, more, rx + 4 + ow + 8, y + 12, rw - ow - 16, Ui.withA(Ui.MUTED, 0xD0));
        }
        if (left.isEmpty()) {
            String msg = ShopScanner.profitOnly
                    ? "Noch kein Item gefunden, das ein Shop günstiger verkauft, als ein anderer dafür zahlt."
                    : !search.isBlank() ? "Kein Item mit diesem Namen."
                    : !ShopScanner.enabled ? "Der Scanner ist aus. Schalte ihn unten mit „Aktiv“ ein oder wähle oben ein Item."
                    : "Noch keine Shops gefunden. Lauf an Shop-Schildern vorbei: gelesen wird alles in deiner Sichtweite.";
            hint(g, msg, lx + 4, listY + d + 6, leftW - LANE - 8);
        }
        if (ShopScanner.target.isEmpty()) {
            hint(g, ShopScanner.profitOnly
                    ? "Links stehen alle Items, die ein Shop in der Nähe günstiger verkauft, als ein anderer dafür zahlt (pro Stück verglichen). Klick eins an: oben steht dann, wo du kaufst und wo du verkaufst."
                    : "Wähle links ein Item oder tippe oben seinen Namen ein. Erst dann werden Shops markiert.",
                    rx + 4, listY + d + 6, rightW - LANE - 8);
        }
        listBar(g, "shopL", lx + leftW - LANE, listY + d, left.size(), scrollL, mouseX, mouseY);
        listBar(g, "shopR", rx + rightW - LANE, listY + d, right.size(), scrollR, mouseX, mouseY);

        // Fusszeile
        Ui.fill(g, px + PAD, footY + d - 7, px + pw - PAD, footY + d - 6, Ui.HAIR);
        boolean on = ShopScanner.enabled;
        boolean overA = mouseX >= activeBtn.getX() && mouseX < activeBtn.getX() + activeBtn.getWidth()
                && mouseY >= activeBtn.getY() && mouseY < activeBtn.getY() + 20;
        float hvA = Ui.ease(activeBtn, 0, overA ? 1f : 0f, 0.3f);
        float st = Ui.ease(activeBtn, 1, on ? 1f : 0f, 0.35f);
        Ui.switchPill(g, activeBtn.getX(), activeBtn.getY() + 6, st);
        Ui.text(g, this.font, "Aktiv", activeBtn.getX() + 22, activeBtn.getY() + 6,
                Ui.lerp(Ui.lerp(Ui.MUTED, Ui.TEXT_ON, st), 0xFFFFFFFF, hvA * 0.4f), true);
        Ui.button(g, this.font, settingsBtn, mouseX, mouseY, Ui.STYLE_NORMAL);
        Ui.button(g, this.font, profitBtn, mouseX, mouseY, ShopScanner.profitOnly ? Ui.STYLE_PRIMARY : Ui.STYLE_NORMAL);
        Ui.button(g, this.font, backBtn, mouseX, mouseY, Ui.STYLE_NORMAL);
        Ui.alpha = 1f;

        if (closing && closeProgress >= 1f) finishClose();
    }

    private void finishClose() {
        if (closed) return;
        closed = true;
        this.minecraft.gui.setScreen(parent);
    }

    public void tick() {
        if (closing && System.currentTimeMillis() - closeAt >= 150) finishClose();
    }

    public void removed() {
        TestConfig.save();
        GuiScale.restore();
    }

    @Override
    public void onClose() {
        TestConfig.save();
        if (!Theme.animations) {
            finishClose();
            return;
        }
        if (closing) return;
        closing = true;
        closeAt = System.currentTimeMillis();
    }
}

/**
 * Reine Textarbeit des Shop Scanners (ohne Minecraft): Schildzeilen lesen, abgekuerzte Namen vergleichen,
 * Preise schreiben.
 */
final class ShopText {
    private ShopText() {
    }

    /** Farbcodes (§x) entfernen, Leerzeichen zusammenfassen. */
    static String clean(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§') {
                i++;
                continue;
            }
            if (Character.isWhitespace(c) || c == ' ') {
                space = sb.length() > 0;
                continue;
            }
            if (space) {
                sb.append(' ');
                space = false;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** Anzahl aus Zeile 2; -1 = keine Zahl. */
    static int amount(String s) {
        String t = s.replace(" ", "");
        if (t.isEmpty() || t.length() > 9) return -1;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < '0' || c > '9') return -1;
        }
        int v = Integer.parseInt(t);
        return v > 0 ? v : -1;
    }

    private static final String[][] SIDE_WORDS = {
        {"verkaufen", "s"}, {"verkauf", "s"}, {"kaufen", "b"}, {"kauf", "b"}, {"sell", "s"}, {"buy", "b"},
        {"b", "b"}, {"s", "s"}, {"k", "b"}, {"v", "s"}};

    /**
     * Preise aus Zeile 3: {kaufen, verkaufen}, -1 = gibt es auf diesem Schild nicht; null = keine Preiszeile.
     * Erkannt wird "B 150", "S54", "S 120 : B150", "10 B : 5 S", "B Free", "B 1.5k".
     */
    static double[] prices(String line) {
        String u = line.toLowerCase(java.util.Locale.ROOT).strip();
        if (u.indexOf(':') < 0 && u.indexOf('|') < 0) {
            // ohne Trenner: "B 10 S 5" bzw. "10 B 5 S" - Trenner zwischen den beiden Angaben einfuegen
            if (!u.isEmpty() && Character.isLetter(u.charAt(0))) {
                u = u.replaceAll("([\\dkm])\\s+(?=(?:buy|sell|b|s|k|v)\\s*\\d)", "$1:");
            } else {
                u = u.replaceAll("(?<=\\d)(\\s*(?:buy|sell|b|s|k|v))\\s+(?=\\d)", "$1:");
            }
        }
        double buy = -1;
        double sell = -1;
        boolean any = false;
        for (String part : u.split("[:|]")) {
            String p = part.strip();
            if (p.isEmpty()) continue;
            String side = null;
            String num = null;
            for (String[] sw : SIDE_WORDS) {
                String w = sw[0];
                if (p.startsWith(w) && (p.length() == w.length() || !Character.isLetter(p.charAt(w.length())))) {
                    side = sw[1];
                    num = p.substring(w.length());
                    break;
                }
                if (p.endsWith(w) && p.length() > w.length()
                        && !Character.isLetter(p.charAt(p.length() - w.length() - 1))) {
                    side = sw[1];
                    num = p.substring(0, p.length() - w.length());
                    break;
                }
            }
            if (side == null) return null;
            double v = number(num);
            if (v < 0) return null;
            if (side.equals("b")) {
                if (buy >= 0) return null;
                buy = v;
            } else {
                if (sell >= 0) return null;
                sell = v;
            }
            any = true;
        }
        return any ? new double[] {buy, sell} : null;
    }

    /** Zahl wie "150", "1.5", "1,5", "1.000", "2k", "free"; -1 = keine Zahl. */
    static double number(String t) {
        String s = t.strip().replace(" ", "").replace("$", "").replace("€", "");
        if (s.equals("free") || s.equals("gratis") || s.equals("kostenlos")) return 0;
        double mul = 1;
        if (s.endsWith("k")) {
            mul = 1_000;
            s = s.substring(0, s.length() - 1);
        } else if (s.endsWith("m")) {
            mul = 1_000_000;
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty()) return -1;
        int dots = 0;
        int commas = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.') {
                dots++;
            } else if (c == ',') {
                commas++;
            } else if (c < '0' || c > '9') {
                return -1;
            }
        }
        if (dots > 0 && commas > 0) {
            // beide: das letzte Zeichen trennt die Nachkommastellen ("1.000,5" oder "1,000.5")
            char dec = s.lastIndexOf('.') > s.lastIndexOf(',') ? '.' : ',';
            char thou = dec == '.' ? ',' : '.';
            s = s.replace(String.valueOf(thou), "").replace(dec, '.');
        } else if (dots + commas > 1) {
            s = s.replace(".", "").replace(",", ""); // "1.000.000": nur Tausender-Punkte
        } else if (dots + commas == 1) {
            int sep = Math.max(s.indexOf('.'), s.indexOf(','));
            String head = s.substring(0, sep);
            // "1.000" / "2,500": genau drei Ziffern dahinter = Tausender (ausser "0.125")
            if (s.length() - sep - 1 == 3 && !head.isEmpty() && !head.equals("0") && head.length() <= 3) {
                s = head + s.substring(sep + 1);
            } else {
                s = s.replace(',', '.');
            }
        }
        if (s.startsWith(".") || s.endsWith(".")) return -1;
        try {
            double v = Double.parseDouble(s) * mul;
            return Double.isFinite(v) && v >= 0 ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Zeile 4 ohne "#..." (besondere Items haben dahinter eine Nummer). */
    static String baseName(String line4) {
        int i = line4.indexOf('#');
        return (i >= 0 ? line4.substring(0, i) : line4).strip();
    }

    static String code(String line4) {
        int i = line4.indexOf('#');
        return i >= 0 ? line4.substring(i).strip() : "";
    }

    /**
     * Zerlegt einen Namen in kleine Woerter: an Leerzeichen, _ und -, an Grossbuchstaben mitten im Wort
     * ("DeepslDiamondOre" = deepsl, diamond, ore) und zwischen Buchstaben und Ziffern.
     */
    static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        StringBuilder cur = new StringBuilder();
        char prev = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§') {
                i++;
                continue;
            }
            if (!Character.isLetterOrDigit(c)) {
                if (cur.length() > 0) out.add(cur.toString());
                cur.setLength(0);
                prev = 0;
                continue;
            }
            boolean split = cur.length() > 0 && (Character.isUpperCase(c) && Character.isLowerCase(prev)
                    || Character.isDigit(c) != Character.isDigit(prev));
            if (split) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            cur.append(Character.toLowerCase(c));
            prev = c;
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    static String flat(String s) {
        return String.join("", words(s));
    }

    /**
     * Wie gut passt ein (vielleicht abgekuerzter) Schild-Name zu den Woertern eines Items? 0 = gar nicht,
     * 1 = genau. Jedes Wort darf hinten gekuerzt sein, aber keins darf fehlen.
     */
    static double score(List<String> sign, String[] item) {
        int want = 0;
        for (String w : item) want += w.length();
        if (want == 0) return 0;
        if (sign.size() == item.length) {
            int have = 0;
            boolean ok = true;
            for (int i = 0; i < item.length; i++) {
                if (!item[i].startsWith(sign.get(i))) {
                    ok = false;
                    break;
                }
                have += sign.get(i).length();
            }
            if (ok) return have / (double) want;
        }
        // zusammengeschrieben oder anders getrennt: jedes Wort des Items liefert seinen Anfang
        String flat = String.join("", sign);
        if (flat.length() > want || flat.length() < item.length) return 0;
        if (chain(flat, 0, item, 0)) return 0.95 * flat.length() / want;
        return 0;
    }

    private static boolean chain(String s, int pos, String[] w, int wi) {
        if (wi == w.length) return pos == s.length();
        int left = s.length() - pos - (w.length - wi - 1); // fuer jedes weitere Wort bleibt mindestens 1 Zeichen
        int max = Math.min(w[wi].length(), left);
        for (int k = max; k >= 1; k--) {
            if (s.regionMatches(pos, w[wi], 0, k) && chain(s, pos + k, w, wi + 1)) return true;
        }
        return false;
    }

    /** Preis ohne unnoetige Nachkommastellen; comma = deutsches Komma. */
    static String money(double v, boolean comma) {
        if (v < 0) return "-";
        String s;
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            s = Long.toString(Math.round(v));
        } else {
            int digits = v >= 100 ? 1 : v >= 1 ? 2 : v >= 0.01 ? 3 : 5;
            s = String.format(java.util.Locale.ROOT, "%." + digits + "f", v);
            if (s.indexOf('.') >= 0) {
                while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
                if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
            }
        }
        return comma ? s.replace('.', ',') : s;
    }
}
