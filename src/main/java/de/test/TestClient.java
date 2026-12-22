package de.test;

import java.util.ArrayList;
import java.util.Comparator;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.LightLayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public class TestClient implements ClientModInitializer {
    public static boolean walking = false;
    public static boolean sprint = false;
    public static boolean sprintJump = false;
    public static boolean autoMine = true;
    public static boolean autoLogout = true;
    public static int logoutHearts = 2;          // Auto-Logout bei so vielen Herzen (oder weniger)
    public static boolean logoutOnHealth = true; // ... bei wenig Leben
    public static boolean logoutPlayers = false; // ... wenn ein fremder Spieler (kein Freund) in der Naehe ist
    public static int logoutPlayerRange = 64;    // Bloecke, 0 = egal wie weit (alle, die das Spiel sieht)

    // AutoClicker: schlaegt im Takt des Tool-Cooldowns, mit zufaelligem Abstand
    public static boolean autoClicker = false;
    public static int clickerRandom = 20;        // Prozent des Cooldowns
    public static boolean clickerHold = true;    // nur bei gedrueckter Angriffstaste
    public static boolean clickerEarly = false;  // auch vor vollem Cooldown schlagen
    private static double clickerFactor = 0.0;   // gewuerfelter Faktor fuer den naechsten Schlag
    private static int clickerReadyTicks = 0;
    private static final java.util.Random CLICK_RNG = new java.util.Random();

    // AutoDrop: gewaehlte Items werden automatisch aus dem Inventar gedroppt
    public static boolean autoDrop = false;
    public static final Set<Item> dropItems = new LinkedHashSet<>();
    /** AutoDrop geht nach der Item-ID; an = auch umbenannte Items mit dieser ID, aus = umbenannte behalten. */
    public static boolean dropRenamed = true;
    private static int dropCooldown = 0;
    private static boolean dropFailedWarned = false;
    private static Method clickMethod = null;
    private static Object throwConstant = null;
    private static boolean clickLookupDone = false;

    // Bereichs-Modus
    public static boolean areaActive = false;

    // Koordinaten-Modus: zu einem festen Punkt laufen (nutzt areaActive als "aktiv"-Flag)
    public static boolean gotoMode = false;

    /** Aktuelles Abbau-/Laufziel (fuer die Anzeige), sonst null. */
    public static BlockPos miningTarget() {
        if (!areaActive) return null;
        return gotoMode ? new BlockPos(gx, gy, gz) : areaTarget;
    }

    /** Grenzen des aktiven Bereichs {minX, minY, minZ, maxX, maxY, maxZ}, sonst null. */
    public static int[] miningBounds() {
        if (!areaActive || gotoMode) return null;
        return new int[] {minX, minY, minZ, maxX, maxY, maxZ};
    }
    public static int gx = 0, gy = 64, gz = 0;

    // Rohstoff-Farm "Bloecke suchen": die gewaehlten Bloecke in der Naehe suchen, hinlaufen und abbauen
    public static boolean blockMode = false;
    public static int searchChunks = 6;   // Bloecke suchen: Suchradius waagerecht (in Chunks)
    public static int searchHeight = 12;  // Bloecke suchen: Suchradius vertikal
    public static int blockCollectRadius = 8;      // Items einsammeln in diesem Umkreis (Bloecke)
    // Rohstoff-Farm "Bereich": alles zwischen zwei Ecken
    public static int ax1 = 0, ay1 = 0, az1 = 0, ax2 = 0, ay2 = 0, az2 = 0;
    /** Bereich: Schicht fuer Schicht von oben nach unten abbauen (sonst den naechsten Block zuerst). */
    public static boolean areaTopDown = true;
    /** Bereich aufteilen (Bots): dieser ist Nummer shareIndex von shareCount, jeder bekommt einen Streifen. */
    static int shareIndex = 0, shareCount = 1;
    private static boolean shareDone;                  // eigener Streifen fertig: hilft im ganzen Bereich
    private static int layerTop = Integer.MIN_VALUE;   // oberste Schicht, an der gerade gearbeitet wird
    private static int sMinX, sMaxX, sMinZ, sMaxZ;     // eigener Streifen
    /** Bereich: so viele Bloecke sind noch abzubauen (-1 = noch nicht gezaehlt). */
    static int areaLeft = -1;
    private static int areaCountTicks;
    private static int areaWalkTicks;
    private static int areaWalkPause;
    private static String areaKey = "";
    // Bereich: Chunks, in denen nichts mehr zu tun ist, und was in jedem Chunk noch steht (fuer die Anzeige)
    private static final Set<Long> doneChunks = new HashSet<>();
    private static final java.util.Map<Long, Integer> chunkLeft = new java.util.HashMap<>();
    private static final Set<Block> noToolSaid = new HashSet<>();
    /** Koordinaten: wie das letzte Gehen ausging (Walker.ARRIVED oder ein Fehler), fuer die Rohstoff-Farm. */
    static String gotoResult;
    /** Swarm "Folgen": beim Ankommen nichts in den Chat schreiben (sonst jede Sekunde "Ziel erreicht"). */
    static boolean quietGoto;
    /** Wer das Laufen zu Koordinaten gestartet hat: 0 sonst (z.B. Rohstoff-Farm), BY_MODULE, BY_SWARM. */
    static int gotoBy;
    static final int BY_MODULE = 1;
    static final int BY_SWARM = 2;
    static final int BY_LOOT = 3;                 // nach dem Tod zu den Sachen (Pickup.Loot)
    private static String lastLine = "";            // was die Statuszeile zuletzt gezeigt hat
    private static long lastLineAt;

    /** Was die Statuszeile gerade zeigt ("" = nichts in den letzten 3 Sekunden), fuer die Anzeige beim Hauptaccount. */
    static String recentLine(long now) {
        return now - lastLineAt <= 3000L ? lastLine : "";
    }
    private static final long MAX_AREA_VOLUME = 500_000L;
    private static int minX, minY, minZ, maxX, maxY, maxZ;
    private static BlockPos areaTarget = null;
    /** Ziel, zu dem der Walker gerade laeuft (Bereich/Block-Modus). */
    private static BlockPos walkTarget = null;
    private static int mineTicks = 0;
    private static boolean retried = false;
    private static boolean collecting = false;
    private static final Pickup.Want WANT = new Pickup.Want();
    // selbst platzierte Bloecke (Bruecken/Saeulen): werden nicht wieder abgebaut
    private static final Set<Long> placed = new HashSet<>();

    /** Wurde der Block (BlockPos.asLong) von uns selbst gesetzt? */
    static boolean isPlaced(long pos) {
        return placed.contains(pos);
    }

    /** Eigene gesetzte Bloecke vergessen: die Wegsuche darf sie dann wieder abbauen (Debris Miner). */
    static void forgetPlaced() {
        placed.clear();
    }
    private static boolean noBlocksWarned = false;
    private static double[] reachPoint = null;
    // nicht erreichbar (nur fuer die Wegsuche gesperrt, werden aber mitgenommen, wenn sie spaeter in Reichweite sind)
    private static final Set<Long> skipped = new HashSet<>();
    // neben Lava: werden nie abgebaut (sonst liefe die Lava heraus)
    private static final Set<Long> unsafe = new HashSet<>();
    // so oft schon abgebaut (kommt ein Block immer wieder, ist der Bereich geschuetzt)
    private static final java.util.Map<Long, Integer> minedCount = new java.util.HashMap<>();

    // Schlauer abbauen (Block-Modus und Bereich)
    public static boolean minerTool = true;     // bestes Werkzeug der Hotbar nehmen
    public static boolean minerToolSave = true; // fast kaputte Werkzeuge weglegen, bevor sie kaputtgehen
    public static int minerToolPercent = 5;     // ab so viel Prozent Rest-Haltbarkeit (mindestens 3 Nutzungen)
    public static boolean minerDefend = true;   // Monster in Reichweite zuerst schlagen
    public static boolean minerEat = true;      // essen, wenn er Hunger hat (Auto Eat geht vor)
    public static boolean minerTorches = true;  // im Dunkeln Fackeln setzen (weniger Monster)
    public static boolean minerVariant = true;  // Erz auch in der Tiefenschiefer-Variante (und umgekehrt)
    private static int torchCooldown = 0;
    private static int invCooldown = 0;
    public static boolean minerStatus = true;   // Statuszeile ueber der Hotbar
    private static String minerAction = "";
    private static int statusTicks = 0;
    private static int airTicks = 0;            // so lange schon in der Luft, ohne abzubauen
    private static int scanWait = 0;            // wartet auf die Blocksuche
    private static int fakeOres = 0;            // Ziele, die beim Hinlaufen verschwunden sind (Anti-Xray)
    // Rohstoff-Farm: Abbauen fuer die Farm (Bloecke suchen: hoert nie auf, erkundet statt zu stoppen und meidet
    // Wasser; Bereich: meldet der Farm, wenn alles abgebaut ist)
    static boolean farmMode = false;
    private static BlockPos exploreGoal = null;
    private static int exploreDir = 0;
    private static int exploreFails = 0;
    // Blocksuche fuer den Block-Modus: ganze geladene Chunks, im Hintergrund, die naechsten zuerst
    private static final ChunkScan MINE_SCAN = new ChunkScan(3000);
    private static final List<BlockPos> mineFound = new ArrayList<>();
    private static BlockPos lastSafe = null;    // letzter sicherer Stand (Flucht aus Lava)
    private static BlockPos lastMined = null;   // zuletzt abgebaut (die Ader geht vor)
    private static int escapeTicks = 0;
    private static boolean fighting = false;
    private static boolean minerEating = false;
    private static int minerEatTicks = 0;
    private static int minerEatFood = 0;        // Hunger beim Anfangen (hat das Essen geklappt?)
    private static int eatCooldown = 0;
    private static int aimTicks = 0;            // so lange zielt er schon, ohne den Block zu treffen
    // lassen sich nicht abbauen (ueberall gesperrt)
    private static final Set<Long> hopeless = new HashSet<>();
    // Hindernisse auf dem Weg, die sich nicht abbauen lassen
    private static final Set<Long> badObstacles = new HashSet<>();

    // Verhindert Logout-Schleife: erst wieder aktiv, wenn die Gesundheit
    // nach einem Auto-Logout ueber der Schwelle war.
    private static boolean logoutArmed = true;

    /**
     * Naechster Spieler in Reichweite (Bloecke, 0 = alle, die das Spiel sieht), der kein Freund ist (die
     * Freundesliste zaehlt immer). Fuer Auto-Logout und die Pause von Nuker, Auto Farm und Baum-Faeller.
     * NPCs und Bots, die nicht in der Tab-Liste stehen, zaehlen nicht.
     */
    static Player strangerNear(Minecraft mc, int range) {
        LocalPlayer self = mc.player;
        Player best = null;
        double bestD = Double.MAX_VALUE;
        for (Player o : mc.level.players()) {
            if (o == self || !PlayerMods.isRealPlayer(mc, o) || !o.isAlive()) continue;
            if (Friends.listed(o.getGameProfile().name()) || Bots.isCrew(o.getGameProfile().name())) continue;
            double d = o.distanceTo(self);
            if (range > 0 && d > range) continue;
            if (d < bestD) {
                bestD = d;
                best = o;
            }
        }
        return best;
    }

    /** Die einzige Taste in den Minecraft-Steuerungen: oeffnet das 1912-Menue. Alles andere wird im Menue zugewiesen. */
    public static KeyMapping guiKey;

    /** Wann diese Version gebaut wurde (steht unten rechts im 1912-Menü). */
    static String buildStamp() {
        try {
            return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("test")
                    .map(c -> c.getMetadata().getCustomValue("test:build"))
                    .map(v -> v.getAsString()).orElse("?");
        } catch (RuntimeException e) {
            return "?";
        }
    }

    private enum Phase { WALK, MINE, RETURN }

    private static Phase phase = Phase.WALK;
    private static float savedYaw = 0.0f;
    private static float savedPitch = 0.0f;
    private static boolean applied = false;

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category =
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("test", "main"));

        // Nur das Menue steht in den Minecraft-Steuerungen. Laufen/Stopp (G), Block waehlen (K),
        // Alle Module aus/an (J) und alle Module bekommen ihre Tasten im 1912-Menue ("Tasten zuweisen").
        guiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.test.gui", InputConstants.Type.KEYBOARD, com.mojang.blaze3d.platform.InputConstants.KEY_H, category));
        Esp.register();
        KillAura.register();
        InfoHud.register();
        Extras.register();
        CombatMods.register();
        HudMods.register();
        InvLayout.registerButton();
        BaseFinder.register();
        ShopScanner.register();
        Keybinds.register();

        TestConfig.load();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> TestConfig.save());
        PlayerMods.register();
        RenderMods.register();
        MiscMods.register();
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            Safe.run("Bewegung", () -> Movement2.startTick(mc));
            Safe.run("Bewegung", () -> Movement.startTick(mc));
            Safe.run("Spieler", () -> PlayerMods.startTick(mc));
            Safe.run("Freecam", () -> CameraMods.startTick(mc));
            Safe.run("Auto Totem", () -> Survival.totemTick(mc)); // vor dem Bewegungs-Paket, wie ein Tastendruck
            Safe.run("Bots", () -> Swarm.startTick(mc)); // zuletzt: Fernsteuerung hat das letzte Wort
        });
        ClientTickEvents.END_CLIENT_TICK.register(TestClient::onTick);
        // Free Look erst ganz zum Schluss: alle Module (auch das Laufen) haben die Laufrichtung gesetzt
        ClientTickEvents.END_CLIENT_TICK.register(mc -> Safe.run("Freecam", () -> CameraMods.afterTick(mc)));
    }

    // ---------- AutoClicker ----------

    public static void rollClickerFactor() {
        double p = Math.max(0, Math.min(100, clickerRandom)) / 100.0;
        // spaeter: 0..+p, mit "frueher": -p..+p
        clickerFactor = clickerEarly ? (CLICK_RNG.nextDouble() * 2.0 - 1.0) * p : CLICK_RNG.nextDouble() * p;
    }

    private static void runAutoClicker(Minecraft mc) {
        if (!autoClicker || areaActive) return;
        if (mc.player == null || mc.gameMode == null || mc.level == null) return;
        if (mc.gui.screen() != null || mc.player.isSpectator() || mc.player.isUsingItem()) return;
        if (clickerHold && !mc.options.keyAttack.isDown()) return;

        // Nur Lebewesen im Fadenkreuz (keine Rahmen, Boote usw.)
        if (!(mc.hitResult instanceof EntityHitResult ehr) || ehr.getType() != HitResult.Type.ENTITY) return;
        Entity target = ehr.getEntity();
        if (!(target instanceof LivingEntity) || !target.isAlive()) return;
        if (Friends.protect(target)) return; // Freunde nie angreifen

        float scale = mc.player.getAttackStrengthScale(0.0f);
        if (clickerFactor < 0) {
            // frueher schlagen: schon bei z.B. 85 % Cooldown
            if (scale < 1.0f + clickerFactor) return;
        } else {
            // voller Cooldown, danach noch eine zufaellige Wartezeit (Anteil der Cooldown-Dauer)
            if (scale < 1.0f) {
                clickerReadyTicks = 0;
                return;
            }
            float delay = mc.player.getCurrentItemAttackStrengthDelay();
            if (clickerReadyTicks++ < delay * clickerFactor) return;
        }

        mc.gameMode.attack(mc.player, target);
        TestClient.swingArm(mc.player, InteractionHand.MAIN_HAND);
        clickerReadyTicks = 0;
        rollClickerFactor();
    }

    // ---------- AutoDrop ----------

    /**
     * Sucht die Methode zum Inventar-Klick per Signatur (int, int, int, Enum, Player) und die
     * Konstante THROW. Per Reflection, weil Mojang die Namen zwischen Versionen aendert
     * (ClickType -> ContainerInput).
     */
    private static boolean initClick() {
        if (clickLookupDone) return clickMethod != null;
        clickLookupDone = true;
        for (Method m : MultiPlayerGameMode.class.getMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length != 5 || p[0] != int.class || p[1] != int.class || p[2] != int.class) continue;
            if (!p[3].isEnum() || !p[4].isAssignableFrom(net.minecraft.client.player.LocalPlayer.class)) continue;
            for (Object c : p[3].getEnumConstants()) {
                if (((Enum<?>) c).name().equals("THROW")) {
                    clickMethod = m;
                    throwConstant = c;
                    return true;
                }
            }
        }
        return false;
    }

    /** Wirft den ganzen Stapel im angegebenen Slot des Spieler-Inventars (Menue-Slot-Nummer) aus. */
    private static boolean dropMenuSlot(Minecraft mc, int menuSlot) {
        if (!initClick()) return false;
        try {
            PlayerMods.noteThrow(mc.player, menuSlot);
            clickMethod.invoke(mc.gameMode, 0, menuSlot, 1, throwConstant, mc.player);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("[1912] AutoDrop fehlgeschlagen: " + e);
            clickMethod = null;
            return false;
        }
    }

    /**
     * Arm schwingen wie bei einem Linksklick. Seit 26.3 schickt swing() selbst nichts mehr an den Server: die
     * Animation laeuft hier, der Server bekommt (wie bei Minecraft selbst) ein Punch-Paket.
     */
    static void swingArm(net.minecraft.client.player.LocalPlayer p, InteractionHand hand) {
        if (p == null) return;
        p.swing(hand, p.getItemInHand(hand).getAttackAnimation(), false);
        if (p.connection != null) p.connection.send(net.minecraft.network.protocol.game.ServerboundPunchPacket.INSTANCE);
    }

    /** Umbenannt (Amboss) oder vom Server mit eigenem Namen versehen? */
    static boolean renamed(ItemStack st) {
        if (st.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)) return true;
        return st.getComponentsPatch().split().added().has(net.minecraft.core.component.DataComponents.ITEM_NAME);
    }

    private static void runAutoDrop(Minecraft mc) {
        if (!autoDrop || dropItems.isEmpty()) return;
        if (mc.player == null || mc.gameMode == null || mc.gui.screen() != null) return;
        if (dropCooldown > 0) {
            dropCooldown--;
            return;
        }
        var inv = mc.player.getInventory();
        // Inventar-Index 0-8 = Hotbar (Menue-Slot 36-44), 9-35 = Hauptinventar (Menue-Slot 9-35)
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || !dropItems.contains(st.getItem())) continue;
            if (!dropRenamed && renamed(st)) continue; // Schalter aus: umbenannte Items behalten
            if (dropMenuSlot(mc, i < 9 ? 36 + i : i)) {
                dropCooldown = 2;
            } else {
                autoDrop = false;
                if (!dropFailedWarned) {
                    dropFailedWarned = true;
                    mc.player.sendSystemMessage(Lang.literal(
                            "1912: AutoDrop konnte nicht ausgef\u00fchrt werden und wurde ausgeschaltet"));
                }
            }
            return;
        }
    }

    // ---------- Rohstoff-Farm "Bereich" und Koordinaten: Start ----------

    /** Sind die Ecken des Bereichs brauchbar? Fehlermeldung oder null. */
    static String checkArea() {
        if (ax1 == 0 && ay1 == 0 && az1 == 0 && ax2 == 0 && ay2 == 0 && az2 == 0) {
            return "Erst die zwei Ecken des Bereichs setzen (Knopf „Hier“)";
        }
        long volume = (long) (Math.abs((long) ax2 - ax1) + 1) * (Math.abs((long) ay2 - ay1) + 1)
                * (Math.abs((long) az2 - az1) + 1);
        if (volume > MAX_AREA_VOLUME) return "Zu gro\u00df (max. 500000 Bl\u00f6cke)";
        return null;
    }

    /**
     * Streifen i von n eines Bereichs von min bis max (beide eingeschlossen): {von, bis}. Ist er schmaler als die Zahl
     * der Bots, wird nicht geteilt.
     */
    static int[] shareRange(int min, int max, int i, int n) {
        int len = max - min + 1;
        if (n <= 1 || len < n) return new int[] {min, max};
        int k = Math.floorMod(i, n);
        return new int[] {min + (int) ((long) len * k / n), min + (int) ((long) len * (k + 1) / n) - 1};
    }

    /** Eigenen Streifen festlegen: geteilt wird entlang der laengeren Seite. */
    private static void computeShare() {
        sMinX = minX;
        sMaxX = maxX;
        sMinZ = minZ;
        sMaxZ = maxZ;
        if (maxX - minX >= maxZ - minZ) {
            int[] r = shareRange(minX, maxX, shareIndex, shareCount);
            sMinX = r[0];
            sMaxX = r[1];
        } else {
            int[] r = shareRange(minZ, maxZ, shareIndex, shareCount);
            sMinZ = r[0];
            sMaxZ = r[1];
        }
    }

    /** Wo er gerade sucht: im eigenen Streifen oder (allein, Streifen fertig) im ganzen Bereich. {x0, x1, z0, z1} */
    private static int[] areaXZ() {
        return shareCount > 1 && !shareDone ? new int[] {sMinX, sMaxX, sMinZ, sMaxZ}
                : new int[] {minX, maxX, minZ, maxZ};
    }

    /** Hoehen, in denen er gerade abbaut: die oberste offene Schicht und die darunter (sonst alle). {y0, y1} */
    private static int[] areaYBand() {
        if (!areaTopDown || layerTop == Integer.MIN_VALUE) return new int[] {minY, maxY};
        return new int[] {Math.max(minY, layerTop - 1), Math.min(maxY, layerTop)};
    }

    /** Hoechste Schicht ab fromY abwaerts, in der im Suchbereich noch etwas abzubauen ist (sonst MIN_VALUE). */
    private static int nextTop(Level level, int[] xz, int fromY) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int y = Math.min(fromY, maxY); y >= minY; y--) {
            for (int x = xz[0]; x <= xz[1]; x++) {
                for (int z = xz[2]; z <= xz[3]; z++) {
                    m.set(x, y, z);
                    long key = m.asLong();
                    if (skipped.contains(key) || hopeless.contains(key) || unsafe.contains(key)) continue;
                    if (isWanted(level, m)) return y;
                }
            }
        }
        return Integer.MIN_VALUE;
    }

    /** Wurden die Ecken geaendert, seit der Bereich gestartet wurde? */
    static boolean areaChanged() {
        return !areaKey.equals(Math.min(ax1, ax2) + "," + Math.min(ay1, ay2) + "," + Math.min(az1, az2) + ","
                + Math.max(ax1, ax2) + "," + Math.max(ay1, ay2) + "," + Math.max(az1, az2));
    }

    /** Rohstoff-Farm: neuer Durchgang durch den Bereich (alles noch einmal anschauen). */
    static void newArea() {
        areaKey = "";
        doneChunks.clear();
        chunkLeft.clear();
        hopeless.clear();
        areaLeft = -1;
    }

    /**
     * Rohstoff-Farm "Bereich": alles zwischen den beiden Ecken abbauen (die Farm bleibt an). Nach einer Fahrt ins
     * Lager geht es mit demselben Bereich weiter: was schon fertig ist, schaut er nicht noch einmal an.
     */
    static String startFarmArea(Minecraft mc) {
        if (mc.player == null || mc.level == null) return "Nicht im Spiel";
        String error = checkArea();
        if (error != null) return error;
        if (areaChanged()) newArea();
        minX = Math.min(ax1, ax2);
        maxX = Math.max(ax1, ax2);
        minY = Math.min(ay1, ay2);
        maxY = Math.max(ay1, ay2);
        minZ = Math.min(az1, az2);
        maxZ = Math.max(az1, az2);
        areaKey = minX + "," + minY + "," + minZ + "," + maxX + "," + maxY + "," + maxZ;
        computeShare();
        shareDone = false;
        layerTop = areaTopDown ? maxY : Integer.MIN_VALUE; // gleich oben anfangen, auch mit dem, was in Reichweite ist
        DebrisMiner.stop(mc, null);
        TunnelMiner.stop(mc, null);
        Walker.reset();
        resetMiner();
        walkTarget = null;
        blockMode = false;
        gotoMode = false;
        farmMode = true;
        targetSet.clear();
        exploreGoal = null;
        skipped.clear();
        badObstacles.clear();
        placed.clear();
        noToolSaid.clear();
        noBlocksWarned = false;
        retried = false;
        collecting = false;
        setTarget(null);
        walking = false;
        phase = Phase.WALK;
        applied = true;
        areaActive = true;
        areaCountTicks = 39; // gleich zaehlen
        areaWalkTicks = 0;
        return null;
    }

    /** Startet den Koordinaten-Modus (z.B. vom Swarm): die Rohstoff-Farm geht dabei aus. Fehler oder null. */
    public static String startGoto(Minecraft mc) {
        if (mc.player == null || mc.level == null) return "Nicht im Spiel";
        KiesFarm.off(mc);
        TravelMods.followOff(mc, null);
        WorldMods.stripOff(mc, null);
        TestConfig.save();
        return beginGoto(mc);
    }

    /** Wie beginGoto, aber zu x/y/z, ohne das eingetragene Ziel (gx/gy/gz) zu aendern. Fehler oder null. */
    static String beginGotoTo(Minecraft mc, int x, int y, int z) {
        int ox = gx;
        int oy = gy;
        int oz = gz;
        gx = x;
        gy = y;
        gz = z;
        try {
            return beginGoto(mc);
        } finally {
            gx = ox;
            gy = oy;
            gz = oz;
        }
    }

    /** Zu den Koordinaten gx/gy/gz laufen (Rohstoff-Farm "Zu Koordinaten" und Swarm). Fehler oder null. */
    static String beginGoto(Minecraft mc) {
        if (mc.player == null || mc.level == null) return "Nicht im Spiel";
        DebrisMiner.stop(mc, null);
        TunnelMiner.stop(mc, null);
        farmMode = false;
        targetSet.clear();
        exploreGoal = null;
        blockMode = false;
        gotoMode = true;
        gotoResult = null;
        quietGoto = false;
        gotoBy = 0;
        skipped.clear();
        hopeless.clear();
        badObstacles.clear();
        placed.clear();
        noBlocksWarned = false;
        retried = false;
        collecting = false;
        setTarget(new BlockPos(gx, gy, gz));
        walking = false;
        phase = Phase.WALK;
        applied = true;
        areaActive = true;
        Walker.start(gx, gy, gz);
        return null;
    }

    /** Taste "Stopp / Auto Walk" (Standard G): laufendes Gehen/Abbauen stoppen, sonst Auto Walk an/aus. */
    static void stopOrWalk(Minecraft mc) {
        if (TravelMods.follow) {
            TravelMods.followToggle();
            return;
        }
        if (WorldMods.strip) {
            WorldMods.stripToggle();
            return;
        }
        if (DebrisMiner.isRunning()) {
            DebrisMiner.stop(mc, "Debris Miner aus");
            return;
        }
        if (TunnelMiner.isRunning()) {
            TunnelMiner.stop(mc, "Tunnel Miner aus");
            return;
        }
        if (KiesFarm.enabled) {
            KiesFarm.toggle();
            return;
        }
        if (areaActive) {
            stopArea(mc, gotoMode ? "Gehen abgebrochen" : blockMode ? "Abbau gestoppt" : "Bereich abgebrochen");
            return;
        }
        walking = !walking;
        if (mc.player != null) {
            mc.player.sendSystemMessage(Lang.literal("1912: Auto Walk " + Lang.t(walking ? "AN" : "AUS")));
        }
    }

    /**
     * Taste "Block waehlen": den anvisierten Block zu den Bloecken der Rohstoff-Farm dazunehmen - oder, wenn er
     * schon gewaehlt ist, wieder herausnehmen.
     */
    public static boolean selectLookedAt(Minecraft mc) {
        return lookedAt(mc, KiesFarm.farmBlocks, "Rohstoff-Farm", true);
    }

    /**
     * Den anvisierten Block (vor dem Oeffnen des Menues) in eine Block-Auswahl aufnehmen.
     * toggle: ist er schon drin, kommt er wieder heraus. true = Auswahl geaendert.
     */
    static boolean lookedAt(Minecraft mc, Set<Block> set, String who, boolean toggle) {
        if (mc.player == null || mc.level == null) return false;
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            mc.player.sendSystemMessage(Lang.literal("1912: Kein Block anvisiert"));
            return false;
        }
        Block picked = mc.level.getBlockState(hit.getBlockPos()).getBlock();
        String head = "1912: " + Lang.t(who) + " · ";
        if (set.contains(picked)) {
            if (!toggle) {
                mc.player.sendSystemMessage(Lang.literal(head + Lang.t("schon gewählt:") + " ").append(picked.getName()));
                return false;
            }
            set.remove(picked);
            TestConfig.save();
            mc.player.sendSystemMessage(Lang.literal(head + Lang.t("Block entfernt:") + " ").append(picked.getName())
                    .append(Lang.literal(" (" + blocksName(set) + ")")));
            return true;
        }
        set.add(picked);
        TestConfig.save();
        mc.player.sendSystemMessage(Lang.literal(head + Lang.t("Block dazu:") + " ").append(picked.getName())
                .append(Lang.literal(" (" + blocksName(set) + ")")));
        return true;
    }

    /** "Kies" / "Sand, Roter Sand" / "5 Blöcke" / "keiner": fuer Knoepfe und Meldungen. */
    static String blocksName(java.util.Collection<Block> set) {
        if (set.isEmpty()) return Lang.t("keiner");
        if (set.size() > 2) return Lang.t("# Blöcke").replace("#", Integer.toString(set.size()));
        StringBuilder b = new StringBuilder();
        for (Block bl : set) {
            if (b.length() > 0) b.append(", ");
            b.append(bl.getName().getString());
        }
        return b.toString();
    }

    /**
     * Was "Bloecke suchen" gerade sucht: die Bloecke der Rohstoff-Farm (ohne die, fuer die das Werkzeug fehlt),
     * Erze auf Wunsch auch in der anderen Variante.
     */
    static final Set<Block> targetSet = new LinkedHashSet<>();

    // ---------- Geschuetztes Gebiet: abgebaute Bloecke kommen wieder ----------

    private static int protectedHits;
    private static boolean protectedSaid;

    /** Ein Block kam zum dritten Mal wieder. Bei zwei solchen Bloecken: Bescheid sagen (einmal je Farm-Start). */
    private static void protectedHit(Minecraft mc) {
        if (++protectedHits == 2 && !protectedSaid) {
            protectedSaid = true;
            say(mc, "Abgebaute Blöcke kommen immer wieder – hier darf er wohl nicht abbauen (geschütztes Gebiet? "
                    + "Bot dort berechtigen, z.B. /trust, oder woanders farmen)");
        }
    }

    /** Farm baut gerade in einem geschuetzten Gebiet (Bloecke kommen immer wieder)? */
    static boolean protectedArea() {
        return farmMode && protectedHits >= 2;
    }

    /**
     * Neuanfang wegen Feststecken: wie startFarm, aber was sich nicht abbauen liess, bleibt ausgelassen (sonst
     * versucht er alle 20 Sekunden wieder dieselben geschuetzten Bloecke).
     */
    static void restartFarm(Minecraft mc, Set<Block> blocks) {
        java.util.List<Long> keep = new java.util.ArrayList<>(hopeless);
        java.util.Map<Long, Integer> counts = new java.util.HashMap<>(minedCount);
        int hits = protectedHits;
        boolean said = protectedSaid;
        startFarm(mc, blocks);
        hopeless.addAll(keep);
        minedCount.putAll(counts);
        protectedHits = hits;
        protectedSaid = said;
    }

    /** Was die Hintergrund-Suche zuletzt gefunden hat, die naechsten zuerst (nur lesen). */
    static List<BlockPos> foundBlocks() {
        return mineFound;
    }

    /** Rohstoff-Farm: "Bloecke suchen" mit diesen Bloecken starten (gefunden oder erkundet wird im Lauf). */
    static void startFarm(Minecraft mc, Set<Block> blocks) {
        if (mc.player == null || mc.level == null || blocks.isEmpty()) return;
        targetSet.clear();
        for (Block b : blocks) {
            targetSet.add(b);
            Block alt = minerVariant ? oreVariant(b) : null;
            if (alt != null) targetSet.add(alt);
        }
        DebrisMiner.stop(mc, null);
        TunnelMiner.stop(mc, null);
        Walker.reset();
        resetMiner();
        walkTarget = null;
        skipped.clear();
        hopeless.clear();
        badObstacles.clear();
        placed.clear();
        noBlocksWarned = false;
        retried = false;
        collecting = false;
        protectedHits = 0;
        protectedSaid = false;
        setTarget(null);
        walking = false;
        gotoMode = false;
        blockMode = true;
        farmMode = true;
        exploreGoal = null;
        exploreFails = 0;
        exploreDir = mc.player.getDirection().get2DDataValue();
        updateBounds(mc.player);
        phase = Phase.WALK;
        applied = true;
        areaActive = true;
    }

    /** Rohstoff-Farm: Abbauen anhalten (ohne Meldung). */
    static void stopFarm(Minecraft mc) {
        if (farmMode) {
            if (areaActive) stopArea(mc, null);
            targetSet.clear();
        }
        farmMode = false;
        exploreGoal = null;
    }

    /** Rohstoff-Farm: was sie gerade laufen hat (Abbauen oder Gehen) anhalten, ohne Meldung. */
    static void stopBot(Minecraft mc) {
        stopFarm(mc);
        if (areaActive) stopArea(mc, null);
    }

    /** Suchbereich folgt dem Spieler. */
    private static void updateBounds(Entity p) {
        BlockPos c = p.blockPosition();
        int searchRadius = searchChunks * 16;
        minX = c.getX() - searchRadius;
        maxX = c.getX() + searchRadius;
        minY = c.getY() - searchHeight;
        maxY = c.getY() + searchHeight;
        minZ = c.getZ() - searchRadius;
        maxZ = c.getZ() + searchRadius;
    }

    /**
     * Abbaubar und (beim Bloecke-Suchen) vom gewaehlten Typ. Im Bereich nie Behaelter (Kisten, Faesser, Oefen ...):
     * sonst wuerde er z.B. das eigene Lager abbauen, wenn es im Bereich liegt.
     */
    private static boolean isWanted(Level level, BlockPos pos) {
        if (placed.contains(pos.asLong())) return false;
        if (!isMineable(level, pos)) return false;
        if (!blockMode) return !(level.getBlockEntity(pos) instanceof net.minecraft.world.Container);
        return targetSet.contains(level.getBlockState(pos).getBlock());
    }

    public static void stopArea(Minecraft mc, String message) {
        if (minerEating) mc.options.keyUse.setDown(false);
        minerEating = false;
        fighting = false;
        if (collecting) Pickup.stop(mc);
        collecting = false;
        Walker.stop(mc);
        areaActive = false;
        blockMode = false;
        gotoMode = false;
        setTarget(null);
        releaseAll(mc);
        applied = false;
        if (mc.player != null && message != null) {
            mc.player.sendSystemMessage(Lang.literal("1912: " + Lang.t(message)));
        }
    }

    // ---------- Tick ----------

    private static void onTick(Minecraft mc) {
        Safe.run("Men\u00fc-Gr\u00f6\u00dfe", () -> GuiScale.check(mc));
        Safe.run("Tasten", () -> Keybinds.tick(mc));
        Safe.run("ESP", () -> Esp.tick(mc));
        Safe.run("Freunde", () -> Friends.tick(mc));
        Safe.run("Einsammeln", () -> Pickup.tick(mc));
        Safe.run("Modus", () -> Levels.tick(mc));
        while (guiKey.consumeClick()) {
            mc.gui.setScreen(new TestScreen(mc.gui.screen()));
        }

        Entity player = mc.player;
        Level level = mc.level;
        if (player != null && level != null) {
            // gleich nach dem Betreten, noch bevor ein Modul etwas tut
            Safe.run("Join-Schutz", () -> MiscMods.joinTick(mc));
        }
        if (player == null || level == null) {
            DebrisMiner.reset();
            TunnelMiner.reset();
            KillAura.reset();
            CombatMods.reset();
            WorldMods.reset();
            TravelMods.reset();
            BaseFinder.reset();
            Safe.run("Basen-Vergleich", BaseCompare::offline);
            Safe.run("1912-Netz", Squad::reset);
            Safe.run("Shop Scanner", ShopScanner::reset);
            Safe.run("Misc", () -> MiscMods.tickOffline(mc));
            Walker.reset();
            collecting = false;
            walking = false;
            areaActive = false;
            blockMode = false;
            gotoMode = false;
            phase = Phase.WALK;
            applied = false;
            return;
        }

        float health = mc.player.getHealth();
        float logoutHealth = Math.max(1, Math.min(1000, logoutHearts)) * 2.0f;
        if (health > logoutHealth) {
            logoutArmed = true;
        }
        Player stranger = autoLogout && logoutPlayers && mc.player.tickCount > 20 ? strangerNear(mc, logoutPlayerRange) : null;
        boolean lowHealth = autoLogout && logoutOnHealth && logoutArmed && health > 0.0f && health <= logoutHealth;
        if (lowHealth || stranger != null) {
            TunnelMiner.stop(mc, null);
            DebrisMiner.stop(mc, null);
            logoutArmed = false;
            Walker.stop(mc);
            walking = false;
            areaActive = false;
            blockMode = false;
            gotoMode = false;
            phase = Phase.WALK;
            applied = false;
            releaseAll(mc);
            var connection = mc.getConnection();
            if (connection != null) {
                MiscMods.holdReconnect = true; // nicht gleich wieder verbinden
                String reason = stranger != null
                        ? Lang.t("Auto-Logout – Spieler in der Nähe: ") + stranger.getName().getString()
                        : Lang.t("Auto-Logout bei ") + Math.max(1, Math.min(1000, logoutHearts)) + Lang.t(" Herzen");
                connection.getConnection().disconnect(Lang.literal("1912: " + reason));
            }
            return;
        }

        runAutoDrop(mc);
        runAutoClicker(mc);
        Safe.run("Auto Armor", () -> Survival.tick(mc));
        Safe.run("Info-Anzeige", () -> InfoHud.tick(mc));
        Safe.run("Extras", () -> Extras.tick(mc));
        Safe.run("Kill Aura", () -> KillAura.tick(mc));
        Safe.run("Kampf", () -> CombatMods.tick(mc));
        Safe.run("Welt", () -> WorldMods.tick(mc));
        Safe.run("Reisen", () -> TravelMods.tick(mc));
        Safe.run("Spieler folgen", () -> TravelMods.followTick(mc)); // vor den anderen Bots
        Safe.run("Base Finder", () -> BaseFinder.tick(mc));
        Safe.run("Basen-Vergleich", () -> BaseCompare.tick(mc));
        Safe.run("1912-Netz", () -> Squad.tick(mc));
        Safe.run("Pearl Pull", () -> PearlPull.tick(mc));
        Safe.run("Grafik", () -> MiscMods.gfxTick(mc));
        Safe.run("Shop Scanner", () -> ShopScanner.tick(mc));
        Safe.run("Bewegung", () -> Movement.endTick(mc));
        Safe.run("Bewegung", () -> Movement2.endTick(mc));
        Safe.run("Spieler", () -> PlayerMods.endTick(mc));
        Safe.run("Render", () -> RenderMods.tick(mc));
        Safe.run("Misc", () -> MiscMods.tick(mc));
        Safe.run("Inventar", () -> InvLayout.tick(mc));
        Safe.run("Freecam", () -> CameraMods.endTick(mc));

        Safe.run("Rohstoff-Farm", () -> KiesFarm.tick(mc));
        Safe.run("Debris Miner", () -> DebrisMiner.tickCommands(mc));
        if (DebrisMiner.isRunning()) {
            Safe.run("Debris Miner", () -> DebrisMiner.tick(mc));
            return;
        }
        if (TunnelMiner.isRunning()) {
            Safe.run("Tunnel Miner", () -> TunnelMiner.tick(mc));
            return;
        }
        if (areaActive) {
            runArea(mc, level, player);
            return;
        }

        // nach "In Lava": die naechsten Ticks rausspringen (zurueck zum letzten sicheren Stand)
        if (lavaRescue > 0) {
            lavaRescue--;
            if (mc.player == null || !emergency(mc, mc.player)) lavaRescue = 0;
            return;
        }
        boolean active = walking && mc.gui.screen() == null;
        if (!active) {
            if (applied) {
                releaseAll(mc);
                applied = false;
            }
            phase = Phase.WALK;
            return;
        }
        applied = true;
        if (mc.player != null) trackSafe(level, mc.player);
        // Lava: drin oder voraus (auch unten in einem Loch) - sofort anhalten statt hineinzulaufen
        if (player.isInLava() || phase == Phase.WALK && lavaAhead(level, player, player.getYRot())) {
            boolean in = player.isInLava();
            walking = false;
            releaseAll(mc);
            applied = false;
            phase = Phase.WALK;
            say(mc, in ? "In Lava – Laufen gestoppt, springt raus" : "Lava voraus – Laufen gestoppt");
            if (in) lavaRescue = 100;
            return;
        }

        switch (phase) {
            case WALK -> {
                BlockPos obstacle = autoMine
                        ? findObstacle(level, player, player.getYRot()) : null;
                if (obstacle != null && lavaNear(level, obstacle)) {
                    // hinter dem Block ist Lava: abbauen hiesse sie herauslaufen lassen
                    walking = false;
                    releaseAll(mc);
                    applied = false;
                    say(mc, "Lava hinter dem Block – Laufen gestoppt");
                    return;
                }
                if (obstacle != null) {
                    savedYaw = player.getYRot();
                    savedPitch = player.getXRot();
                    phase = Phase.MINE;
                    stopMove(mc);
                } else {
                    pressMove(mc);
                }
            }
            case MINE -> {
                stopMove(mc);
                BlockPos target = autoMine ? findObstacle(level, player, savedYaw) : null;
                if (target == null) {
                    mc.options.keyAttack.setDown(false);
                    phase = Phase.RETURN;
                } else {
                    boolean aimed = aimAt(player, target);
                    mc.options.keyAttack.setDown(aimed);
                }
            }
            case RETURN -> {
                stopMove(mc);
                mc.options.keyAttack.setDown(false);
                if (rotateTo(player, savedYaw, savedPitch, 1.5f)) {
                    phase = Phase.WALK;
                }
            }
        }
    }

    // ---------- Bereichs-Modus: Ablauf ----------

    private static final double REACH = 4.3;
    private static final double REACH_SQ = REACH * REACH;
    // Block-Mittelpunkt hoechstens so weit weg, damit irgendein Punkt des Blocks noch in Reichweite sein kann
    private static final double CULL_SQ = (REACH + 0.9) * (REACH + 0.9);
    private static final int MAX_MINE_TICKS = 600;

    private static final int[][] DIRS = {
            {0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final double[][] FACE_POINTS = {
            {0.5, 0.95, 0.5}, {0.5, 0.05, 0.5}, {0.95, 0.5, 0.5},
            {0.05, 0.5, 0.5}, {0.5, 0.5, 0.95}, {0.5, 0.5, 0.05}};
    private static void setTarget(BlockPos pos) {
        areaTarget = pos;
        mineTicks = 0;
        aimTicks = 0;
    }

    /**
     * Ziel ueber ihm nicht erreichbar (z.B. weiter oben im Baum): die gefundenen Bloecke genau darueber auch auslassen,
     * statt fuer jeden einzeln vergeblich einen Weg zu suchen. Beim zweiten Durchgang kommen sie wieder dran.
     */
    private static void skipAbove(Entity p) {
        if (areaTarget == null || p == null || areaTarget.getY() <= p.getBlockY() + 1) return;
        for (BlockPos q : mineFound) {
            if (q.getX() == areaTarget.getX() && q.getZ() == areaTarget.getZ() && q.getY() > areaTarget.getY()) {
                skipped.add(q.asLong());
            }
        }
    }

    private static void skipTarget(Minecraft mc) {
        if (areaTarget != null) skipped.add(areaTarget.asLong());
        setTarget(null);
        releaseAll(mc);
    }

    private static String finishMessage(Level level) {
        Set<Long> left = new HashSet<>();
        for (long l : skipped) {
            if (isWanted(level, BlockPos.of(l))) left.add(l);
        }
        for (long l : hopeless) {
            if (isWanted(level, BlockPos.of(l))) left.add(l);
        }
        int lava = 0;
        for (long l : unsafe) {
            if (isWanted(level, BlockPos.of(l))) lava++;
        }
        String lavaNote = lava > 0 ? " (" + lava + " neben Lava ausgelassen)" : "";
        if (left.isEmpty()) return "Bereich fertig" + lavaNote;
        return "Bereich fertig (" + left.size() + " Bl\u00f6cke nicht erreichbar)" + lavaNote;
    }

    /** Koordinaten-Modus: Wegsuche und Ablaufen uebernimmt {@link Walker} (wie Baritone). */
    private static void runGoto(Minecraft mc, Level level, Entity player) {
        applied = true;
        if (mc.gui.screen() != null || mc.player == null) {
            releaseAll(mc); // Menue offen: stehen bleiben
            Walker.release(mc);
            return;
        }
        String done;
        try {
            done = Walker.tick(mc, level, mc.player);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Gehen", e);
            done = "Gehen abgebrochen (Fehler)";
        }
        if (done != null) {
            gotoResult = done;
            stopArea(mc, KiesFarm.enabled || quietGoto ? null : done); // Farm meldet selbst, Folgen bleibt leise
        }
    }

    /**
     * Bereich abbauen / Bloecke suchen: was in Reichweite und sichtbar ist, wird abgebaut. Sonst laeuft
     * der Spieler mit der Wegsuche ({@link Walker}, wie bei "Zu Koordinaten gehen") zum naechsten Block -
     * springt, schwimmt, baut Bruecken und graebt sich nur durch, wo es noetig ist.
     */
    private static void runArea(Minecraft mc, Level level, Entity player) {
        if (gotoMode) {
            runGoto(mc, level, player);
            return;
        }
        applied = true;
        if (mc.player != null && mc.player.isDeadOrDying() && farmMode) {
            KiesFarm.died(mc);
            stopFarm(mc);
            return;
        }
        if (mc.player != null && mc.player.isDeadOrDying()) {
            LocalPlayer dead = mc.player;
            stopArea(mc, "Gestorben bei " + dead.getBlockX() + " " + dead.getBlockY() + " " + dead.getBlockZ()
                    + " \u2013 Abbau gestoppt");
            return;
        }
        if (mc.gui.screen() != null || mc.player == null) {
            releaseAll(mc); // Menue offen: stehen bleiben
            if (minerEating) mc.options.keyUse.setDown(false);
            minerEating = false;
            Walker.release(mc);
            return;
        }
        LocalPlayer lp = mc.player;
        if (blockMode) updateBounds(player);
        if (eatCooldown > 0) eatCooldown--;
        showStatus(mc);
        scanTick(level, lp);
        if (!blockMode) countArea(level);

        // Notfall, Monster und Hunger gehen vor
        trackSafe(level, lp);
        if (emergency(mc, lp)) {
            minerAction = "Flüchtet";
            return;
        }
        if (minerEating) {
            minerAction = "Isst";
            eatTick(mc, lp);
            return;
        }
        if (!(Walker.isActive() && Walker.inCriticalMove(lp))) {
            if (minerDefend && defend(mc, lp)) {
                minerAction = "Kämpft";
                return;
            }
            fighting = false;
            // Hunger, aber nichts zu essen in der Hotbar: aus dem Inventar holen (auch fuer Auto Eat)
            if ((minerEat || PlayerMods.autoEat) && invCooldown == 0 && hungry(lp) && fetchFood(lp)) {
                invCooldown = 4;
                return;
            }
            if (minerEat && !PlayerMods.autoEat && eatCooldown == 0 && needFood(lp)) {
                minerAction = "Isst";
                startEat(mc, lp);
                return;
            }
            if (lp.isUsingItem()) {
                // isst gerade (Auto Eat): nicht dazwischenfunken
                minerAction = "Isst";
                mc.options.keyAttack.setDown(false);
                stopMove(mc);
                return;
            }
        }

        if (!(Walker.isActive() && Walker.inCriticalMove(lp))) {
            if (putAwayWorn(mc, lp)) return;
            if (inventoryTick(mc, lp)) return;
            if (buildToHotbar(mc, lp)) return;
            if (minerTorches && mineTicks == 0 && --torchCooldown <= 0) {
                torchCooldown = placeTorch(mc, level, lp) ? 40 : 10;
            }
        }

        if (areaTarget != null && !isWanted(level, areaTarget)) {
            if (mineTicks > 0) {
                // abgebaut: die Nachbarn (gleiche Ader) kommen als naechstes dran
                lastMined = areaTarget;
                if (farmMode) KiesFarm.minedOne();
                // Kies/Sand darueber rutscht nach: der Block "kommt wieder", ist aber nicht geschuetzt
                boolean refill = level.getBlockState(areaTarget.above()).getBlock() instanceof FallingBlock
                        || !level.getEntitiesOfClass(net.minecraft.world.entity.item.FallingBlockEntity.class,
                                new net.minecraft.world.phys.AABB(areaTarget).expandTowards(0, 3, 0)).isEmpty();
                if (!refill) {
                    int n = minedCount.merge(areaTarget.asLong(), 1, Integer::sum);
                    if (n >= 3) {
                        hopeless.add(areaTarget.asLong()); // kommt immer wieder: geschuetzter Bereich
                        if (n == 3 && farmMode) protectedHit(mc);
                    }
                } else {
                    // wie ein Spieler: auf der Stelle bleiben, bis der naechste Kies nachgerutscht ist
                    refillPos = areaTarget;
                    refillWait = 12;
                }
            } else if (blockMode && walkTarget != null && areaTarget.equals(walkTarget)
                    && !level.getBlockState(areaTarget).isAir()) {
                // beim Hinlaufen zu Stein geworden: falsches Erz vom Anti-Xray des Servers
                if (++fakeOres == 3) say(mc, "Der Server zeigt wohl falsche Erze (Anti-Xray) \u2013 er nimmt jetzt zuerst freiliegende");
            }
            setTarget(null);
        }
        if (areaTarget != null && lavaNear(level, areaTarget)) {
            unsafe.add(areaTarget.asLong());
            skipTarget(mc);
        }

        // Kies/Sand rutscht gerade nach: kurz warten und dieselbe Stelle weiter abbauen (statt hin und her zu drehen)
        if (refillWait > 0 && areaTarget == null && !collecting && refillPos != null) {
            if (isWanted(level, refillPos) && !lavaNear(level, refillPos)) {
                refillWait = 0;
                setTarget(refillPos);
            } else if (level.getBlockState(refillPos).isAir()) {
                refillWait--;
                minerAction = "Baut ab";
                mc.options.keyAttack.setDown(false);
                stopMove(mc);
                return;
            } else {
                refillWait = 0;
            }
        }

        // 0. Gerade beim Einsammeln: erst fertig machen
        if (collecting) {
            minerAction = "Sammelt ein";
            mc.options.keyAttack.setDown(false);
            boolean more;
            try {
                more = Pickup.collect(mc, level, mc.player, want());
            } catch (RuntimeException | LinkageError e) {
                Safe.report("Einsammeln", e);
                Pickup.stop(mc);
                more = false;
            }
            if (more) return;
            collecting = false;
            walkTarget = null;
        }

        // 1. Ist das aktuelle Ziel in Reichweite? Sonst den naechsten erreichbaren Block suchen.
        double[] point = areaTarget != null && safeHere(level, lp, areaTarget)
                ? visiblePoint(level, player, areaTarget) : null;
        if (point == null) {
            BlockPos near = nearestReachable(level, player);
            if (near != null) {
                if (!near.equals(areaTarget)) setTarget(near);
                point = reachPoint;
            }
        }

        // Mitten im Springen, Hochbauen oder Brueckenbauen nicht unterbrechen
        if (point != null && Walker.isActive() && Walker.inCriticalMove(mc.player)) {
            walkOn(mc, level);
            return;
        }

        // 2. Abbauen
        if (point != null) {
            if (Walker.isActive()) {
                Walker.stop(mc);
                walkTarget = null;
            }
            stopMove(mc);
            minerAction = "Baut ab";
            if (toolCheck(mc, lp, level, areaTarget)) return;
            pickTool(lp, level, areaTarget);
            boolean aimed = aimFast(lp, point[0], point[1], point[2], 12.0f);
            // in der Luft baut man fuenfmal langsamer ab: erst landen (aber nicht ewig warten, z.B. in Spinnweben)
            boolean grounded = lp.onGround() || lp.isInWater() || lp.isInLava() || lp.onClimbable()
                    || lp.getAbilities().flying;
            if (!grounded && ++airTicks < 20) {
                mc.options.keyAttack.setDown(false);
                return;
            }
            if (grounded) airTicks = 0;
            // nur zuschlagen, wenn das Fadenkreuz wirklich auf dem Block ist (sonst trifft er im Drehen den Boden)
            boolean onTarget = aimed && crosshairOn(mc, areaTarget);
            mc.options.keyAttack.setDown(onTarget);
            if (onTarget) {
                aimTicks = 0;
                mineTicks++;
                BlockState bs = level.getBlockState(areaTarget);
                double expect = bestTicks(lp, bs, bs.getDestroySpeed(level, areaTarget));
                if (mineTicks > Math.min(MAX_MINE_TICKS, expect * 2.0 + 60.0)) {
                    // laesst sich nicht abbauen - nicht noch einmal versuchen
                    hopeless.add(areaTarget.asLong());
                    skipTarget(mc);
                }
            } else if (++aimTicks > 40) {
                // trifft ihn nicht (etwas anderes ist im Weg) - spaeter noch einmal
                skipTarget(mc);
            }
            return;
        }
        mc.options.keyAttack.setDown(false);

        // 3. Nichts mehr in Reichweite: erst die Items einsammeln, die herumliegen (nicht mitten im Sprung)
        if (farmMode && !(Walker.isActive() && Walker.inCriticalMove(mc.player))
                && Pickup.has(mc, mc.player, want())) {
            if (Walker.isActive()) Walker.stop(mc);
            walkTarget = null;
            stopMove(mc);
            Pickup.begin();
            collecting = true;
            return;
        }

        // 3b. Naechsten Block im Bereich als Laufziel waehlen.
        if (areaTarget == null) {
            if (!blockMode && areaWalkTicks > 0) {
                // laeuft zu einem noch nicht geladenen Teil des Bereichs: nur ab und zu neu suchen
                areaWalkTicks--;
                if (toArea(mc, level, lp)) return;
            }
            BlockPos t = nearestOverall(level, player);
            if (t == null && !skipped.isEmpty() && !retried && (!blockMode || MINE_SCAN.complete())) {
                // zweiter Durchgang: vieles ist jetzt abgebaut und dadurch erreichbar
                retried = true;
                skipped.clear();
                t = nearestOverall(level, player);
            }
            if (t == null) {
                if (blockMode && !MINE_SCAN.complete() && ++scanWait < 200) {
                    minerAction = "Sucht";
                    stopMove(mc);
                    return;
                }
                if (blockMode) {
                    explore(mc, level, lp); // hoert nie auf: weitergraben, bis er wieder etwas findet
                    return;
                }
                // Bereich: alles Geladene ist fertig - fehlt noch ein Teil (zu weit weg), erst dorthin
                markLoadedDone(level);
                if (toArea(mc, level, lp)) {
                    areaWalkTicks = 20;
                    return;
                }
                String msg = finishMessage(level);
                stopArea(mc, farmMode ? null : msg);
                if (farmMode) KiesFarm.areaFinished(mc, msg);
                return;
            }
            scanWait = 0;
            areaWalkTicks = 0;
            if (exploreGoal != null) {
                Walker.stop(mc);
                exploreGoal = null;
            }
            setTarget(t);
        }

        // 4. Hinlaufen mit der Wegsuche
        minerAction = "Läuft hin";
        if (!Walker.isActive() || !areaTarget.equals(walkTarget)) {
            Walker.start(areaTarget.getX(), areaTarget.getY(), areaTarget.getZ(), true);
            walkTarget = areaTarget;
        }
        walkOn(mc, level);
    }

    /** Was die Rohstoff-Farm einsammelt: ihre Sachen - und Baubloecke, solange er weniger als einen Stapel hat. */
    private static Pickup.Want want() {
        WANT.radius = blockCollectRadius;
        WANT.minAge = 10;
        LocalPlayer p = Minecraft.getInstance().player;
        boolean low = farmMode && p != null && buildCount(p) < 64;
        WANT.ok = !farmMode ? (st, source) -> true : low ? FARM_OR_BUILD : KiesFarm::collect;
        return WANT;
    }

    private static final java.util.function.BiPredicate<ItemStack, Block> FARM_OR_BUILD =
            (st, source) -> KiesFarm.collect(st, source) || isBuildItem(st);

    /** Ein Baublock (Bruchstein, Erde, Netherrack ...)? */
    static boolean isBuildItem(ItemStack st) {
        return !st.isEmpty() && st.getItem() instanceof BlockItem bi && isBuildBlock(bi.getBlock());
    }

    /** So viele Baubloecke hat er (ganzes Inventar). */
    static int buildCount(LocalPlayer p) {
        var inv = p.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (isBuildItem(st)) n += st.getCount();
        }
        return n;
    }

    /**
     * Baubloecke nur im Inventar, keine in der Hotbar? Dann einen Stapel in die Hotbar holen: Bruecken und Saeulen
     * baut er nur mit Bloecken aus der Hotbar (sonst steht er in Loechern fest). true = geklickt (Tick vorbei).
     */
    private static boolean buildToHotbar(Minecraft mc, LocalPlayer p) {
        if (invCooldown > 0 || p.isUsingItem() || findBuildSlot(mc) >= 0) return false;
        var inv = p.getInventory();
        int best = -1;
        int bestN = 0;
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (isBuildItem(st) && st.getCount() > bestN) {
                bestN = st.getCount();
                best = i;
            }
        }
        if (best < 0) return false;
        int to = spareHotbarSlot(p);
        if (to < 0) return false;
        PlayerMods.click(p, best, to, "SWAP");
        invCooldown = 4;
        return true;
    }

    // ---------- Rohstoff-Farm "Bereich": Teile, die nicht geladen sind ----------

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    /** Alles, was gerade geladen ist, ist fertig (bis auf Bloecke, an die er nicht herankommt). */
    private static void markLoadedDone(Level level) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (level.hasChunk(cx, cz)) doneChunks.add(chunkKey(cx, cz));
            }
        }
    }

    /** Naechster noch nicht geladener (und nicht fertiger) Chunk des Bereichs als Laufziel, sonst null. */
    private static BlockPos unloadedArea(Level level, Entity p) {
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        int[] xz = areaXZ();
        for (int cx = xz[0] >> 4; cx <= xz[1] >> 4; cx++) {
            for (int cz = xz[2] >> 4; cz <= xz[3] >> 4; cz++) {
                if (level.hasChunk(cx, cz) || doneChunks.contains(chunkKey(cx, cz))) continue;
                int x = Ui.clamp(cx * 16 + 8, xz[0], xz[1]);
                int z = Ui.clamp(cz * 16 + 8, xz[2], xz[3]);
                double dx = x + 0.5 - p.getX();
                double dz = z + 0.5 - p.getZ();
                double d = dx * dx + dz * dz;
                if (d < bd) {
                    bd = d;
                    best = new BlockPos(x, Ui.clamp(p.getBlockY(), minY, maxY), z);
                }
            }
        }
        return best;
    }

    /**
     * Bereich: ein Teil ist (noch) nicht geladen, weil er zu weit weg ist - erst hinlaufen, statt den Bereich fuer
     * fertig zu halten. true = laeuft hin.
     */
    private static boolean toArea(Minecraft mc, Level level, LocalPlayer lp) {
        BlockPos goal = unloadedArea(level, lp);
        if (goal == null) return false;
        minerAction = "Läuft zum Bereich";
        if (areaWalkPause > 0) {
            areaWalkPause--;
            stopMove(mc);
            return true;
        }
        if (!Walker.isActive() || !goal.equals(walkTarget)) {
            Walker.startDig(goal.getX(), goal.getY(), goal.getZ());
            walkTarget = goal;
            retried = false; // dort darf er noch einmal alles versuchen
        }
        String done;
        try {
            done = Walker.tick(mc, level, lp);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Laufen", e);
            done = "Fehler";
        }
        if (done != null) {
            Walker.stop(mc);
            walkTarget = null;
            if (!Walker.ARRIVED.equals(done)) areaWalkPause = 40; // kein Weg: kurz warten, dann neu planen
        }
        return true;
    }

    /** Bereich: alle 2 Sekunden zaehlen, wie viel noch abzubauen ist (Chunks, die gerade geladen sind). */
    private static void countArea(Level level) {
        if (++areaCountTicks < 40) return;
        areaCountTicks = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) continue;
                int n = 0;
                int x1 = Math.min(maxX, (cx << 4) + 15);
                int z1 = Math.min(maxZ, (cz << 4) + 15);
                for (int x = Math.max(minX, cx << 4); x <= x1; x++) {
                    for (int z = Math.max(minZ, cz << 4); z <= z1; z++) {
                        for (int y = minY; y <= maxY; y++) {
                            m.set(x, y, z);
                            if (isWanted(level, m)) n++;
                        }
                    }
                }
                chunkLeft.put(chunkKey(cx, cz), n);
            }
        }
        int sum = 0;
        for (int v : chunkLeft.values()) sum += v;
        areaLeft = sum;
    }

    /** Einen Tick mit dem Walker laufen; klappt es nicht (kein Weg, angekommen und nichts zu sehen): naechster Block. */
    private static void walkOn(Minecraft mc, Level level) {
        String done;
        try {
            done = Walker.tick(mc, level, mc.player);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Laufen", e);
            done = "Fehler";
        }
        if (done != null) {
            Walker.stop(mc);
            walkTarget = null;
            // angekommen und der Block ist zu sehen: im naechsten Tick wird er abgebaut
            boolean arrived = Walker.ARRIVED.equals(done) && areaTarget != null
                    && visiblePoint(level, mc.player, areaTarget) != null && safeHere(level, mc.player, areaTarget);
            if (!arrived) {
                skipAbove(mc.player); // kommt er nicht hin, dann auch nicht an die Bloecke genau darueber
                skipTarget(mc); // wird spaeter noch einmal versucht, wenn ringsum abgebaut ist
            }
        }
    }

    // ---------- Schlauer abbauen: Sicherheit ----------

    private static void resetMiner() {
        unsafe.clear();
        minedCount.clear();
        lastSafe = null;
        lastMined = null;
        escapeTicks = 0;
        fighting = false;
        minerEating = false;
        minerEatTicks = 0;
        eatCooldown = 0;
        aimTicks = 0;
        torchCooldown = 0;
        invCooldown = 0;
        minerAction = "";
        statusTicks = 0;
        airTicks = 0;
        scanWait = 0;
        fakeOres = 0;
        refillPos = null;
        refillWait = 0;
        wallTicks = 0;
        MINE_SCAN.restart();
        mineFound.clear();
    }

    /**
     * Lava im Block, darueber, daneben oder darunter? Dann liefe sie nach dem Abbauen heraus - oder unter dem
     * Block waere hinterher ein Loch in die Lava, in das er beim Einsammeln fallen koennte.
     */
    private static boolean lavaNear(Level level, BlockPos pos) {
        if (level.getBlockState(pos).is(Blocks.LAVA)) return true;
        for (BlockPos n : new BlockPos[] {pos.above(), pos.below(), pos.north(), pos.south(), pos.east(), pos.west()}) {
            if (level.getBlockState(n).is(Blocks.LAVA)) return true;
        }
        return false;
    }

    /** Boden, auf dem man nicht landen will. */
    private static boolean harmfulFloor(BlockState bs) {
        return bs.is(Blocks.LAVA) || bs.is(Blocks.MAGMA_BLOCK) || bs.is(Blocks.CAMPFIRE) || bs.is(Blocks.SOUL_CAMPFIRE)
                || bs.is(Blocks.FIRE) || bs.is(Blocks.SOUL_FIRE) || bs.is(Blocks.POWDER_SNOW) || bs.is(Blocks.CACTUS)
                || bs.is(Blocks.POINTED_DRIPSTONE) || bs.is(Blocks.SWEET_BERRY_BUSH);
    }

    /**
     * Kann er den Block von hier aus gefahrlos abbauen? Nicht den Boden unter den Fuessen (ausser es kommt
     * gleich wieder sicherer Boden) und nichts ueber dem Kopf, auf dem Sand oder Kies liegt.
     */
    static boolean safeHere(Level level, LocalPlayer p, BlockPos pos) {
        if (p == null) return true;
        var bb = p.getBoundingBox();
        boolean column = pos.getX() >= Mth.floor(bb.minX + 0.001) && pos.getX() <= Mth.floor(bb.maxX - 0.001)
                && pos.getZ() >= Mth.floor(bb.minZ + 0.001) && pos.getZ() <= Mth.floor(bb.maxZ - 0.001);
        if (!column) return true;
        int floorY = Mth.floor(p.getY() - 0.05);
        if (pos.getY() == floorY) {
            BlockPos below = pos.below();
            BlockState bs = level.getBlockState(below);
            if (bs.getCollisionShape(level, below).isEmpty()) return false; // darunter Loch: er fiele tief
            return !harmfulFloor(bs);
        }
        if (pos.getY() >= Mth.floor(p.getY()) + 2) {
            return !(level.getBlockState(pos.above()).getBlock() instanceof FallingBlock);
        }
        return true;
    }

    /** Letzten sicheren Stand merken (fester Boden, keine Lava, kein Feuer). */
    private static void trackSafe(Level level, LocalPlayer p) {
        if (!p.onGround() || p.isInLava() || p.isOnFire() || p.isInWater()) return;
        BlockPos below = BlockPos.containing(p.getX(), p.getY() - 0.05, p.getZ());
        if (harmfulFloor(level.getBlockState(below))) return;
        lastSafe = p.blockPosition();
    }

    private static int wallTicks;
    private static BlockPos refillPos;
    private static int refillWait;

    /**
     * Kopf steckt in einem Block (z.B. Kies oder Sand ist draufgefallen): sofort freigraben, bevor er erstickt.
     * true = beschaeftigt.
     */
    private static boolean suffocating(Minecraft mc, LocalPlayer p) {
        Level level = mc.level;
        if (level == null || !p.isInWall()) {
            if (wallTicks > 0) {
                wallTicks = 0;
                mc.options.keyAttack.setDown(false);
            }
            return false;
        }
        Vec3 eyeV = p.getEyePosition();
        BlockPos eye = BlockPos.containing(eyeV);
        BlockPos wall = null;
        double w = p.getBbWidth() * 0.4;
        for (BlockPos q : BlockPos.betweenClosed(BlockPos.containing(eyeV.x - w, eyeV.y, eyeV.z - w),
                BlockPos.containing(eyeV.x + w, eyeV.y, eyeV.z + w))) {
            BlockState bs = level.getBlockState(q);
            if (!bs.isAir() && bs.isSuffocating(level, q) && bs.getDestroySpeed(level, q) >= 0) {
                wall = q.immutable();
                if (q.equals(eye)) break;
            }
        }
        if (wall == null) return false; // nur Grundgestein o.ae.: da hilft kein Graben
        if (Walker.isActive()) {
            Walker.stop(mc);
            walkTarget = null;
        }
        if (collecting) {
            Pickup.stop(mc);
            collecting = false;
        }
        stopMove(mc);
        pickTool(p, level, wall);
        if (wallTicks++ == 0) say(mc, "Steckt im Block – gräbt sich frei");
        // im Block selbst trifft das Fadenkreuz in jede Richtung genau diesen Block, sonst hinschauen
        boolean aimed = wall.equals(eye) || aimFast(p, wall.getX() + 0.5, wall.getY() + 0.5, wall.getZ() + 0.5, 15.0f);
        mc.options.keyAttack.setDown(aimed);
        return true;
    }

    /** In Lava: springen und zurueck zum letzten sicheren Platz. Unter Wasser ohne Luft: auftauchen. */
    private static boolean emergency(Minecraft mc, LocalPlayer p) {
        if (suffocating(mc, p)) return true;
        boolean lava = p.isInLava();
        boolean drowning = !lava && p.isUnderWater() && p.getAirSupply() < 90;
        if (!lava && !drowning) {
            if (escapeTicks > 0) {
                escapeTicks = 0;
                releaseAll(mc);
                setTarget(null);
            }
            return false;
        }
        if (Walker.isActive()) {
            Walker.stop(mc);
            walkTarget = null;
        }
        if (collecting) {
            Pickup.stop(mc);
            collecting = false;
        }
        mc.options.keyAttack.setDown(false);
        escapeTicks++;
        mc.options.keyJump.setDown(true);
        if (drowning) {
            mc.options.keyUp.setDown(false);
            Look.turnNow(p, p.getYRot(), -60.0f, 60.0f, 30.0f, 0.0f); // eilig: auftauchen
            if (escapeTicks == 1) say(mc, "Kaum noch Luft – taucht auf");
            return true;
        }
        // zurueck zum letzten sicheren Stand; liegt der genau darueber (senkrecht hineingefallen), zum Rand daneben
        BlockPos goal = lastSafe;
        if (goal == null || Math.abs(goal.getX() + 0.5 - p.getX()) < 0.6 && Math.abs(goal.getZ() + 0.5 - p.getZ()) < 0.6) {
            BlockPos exit = mc.level != null ? Walker.lavaExit(mc.level, p) : null;
            if (exit != null) goal = exit;
        }
        if (goal != null) {
            float yaw = Look.yawOf(goal.getX() + 0.5 - p.getX(), goal.getZ() + 0.5 - p.getZ());
            Look.turnNow(p, yaw, 0.0f, 60.0f, 30.0f, 0.0f); // eilig: raus aus der Lava
            mc.options.keyUp.setDown(true);
            mc.options.keySprint.setDown(false);
        }
        if (escapeTicks == 1) say(mc, "In Lava – springt zurück");
        return true;
    }

    private static void say(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal("1912: " + Lang.t(text)));
    }

    // ---------- Schlauer abbauen: Monster ----------

    /** Monster in Schlagweite? Dann erst das Monster, danach geht es weiter. true = beschaeftigt. */
    private static boolean defend(Minecraft mc, LocalPlayer p) {
        if (mc.level == null || mc.gameMode == null) return false;
        Vec3 eye = p.getEyePosition();
        LivingEntity target = null;
        double best = 3.0;
        Creeper hiss = null;
        double hissD = 5.0;
        for (Entity e : mc.level.getEntities(p, p.getBoundingBox().inflate(6.0))) {
            if (!(e instanceof LivingEntity le) || !le.isAlive() || le.getHealth() <= 0) continue;
            if (le.getType().getCategory() != MobCategory.MONSTER) continue;
            // Zombie-Piglins, Endermen und Piglins nur, wenn sie schon angreifen (sonst kommt die ganze Gruppe)
            if (Combat.isNeutralMonster(le) && !(le instanceof Mob m && m.isAggressive())) continue;
            double d = Combat.distance(eye, le.getBoundingBox());
            if (le instanceof Creeper cr && cr.getSwelling(1.0f) > 0.05f && d < hissD) {
                hiss = cr;
                hissD = d;
            }
            if (d > best || !p.hasLineOfSight(le)) continue;
            best = d;
            target = le;
        }
        // zischender Creeper, den er gerade nicht schlagen kann: zurueckweichen
        if (hiss != null && (target != hiss || p.getAttackStrengthScale(0.5f) < 0.9f) && backOff(mc, p, hiss)) {
            if (!fighting && Walker.isActive()) {
                Walker.stop(mc);
                walkTarget = null;
            }
            fighting = true;
            return true;
        }
        if (target == null) return false;
        if (!fighting) {
            fighting = true;
            if (Walker.isActive()) {
                Walker.stop(mc);
                walkTarget = null;
            }
        }
        mc.options.keyAttack.setDown(false);
        stopMove(mc);
        int weapon = -1;
        int score = -1;
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack w = inv.getItem(i);
            int s = worn(w) ? -1 : Combat.weaponScore(w); // fast kaputte Waffen nicht (gehen sonst kaputt)
            if (s > score) {
                score = s;
                weapon = i;
            }
        }
        if (weapon >= 0) inv.setSelectedSlot(weapon);
        Vec3 c = target.getBoundingBox().getCenter();
        boolean aimed = Look.aim(p, c.x, c.y, c.z, 15.0f);
        if (aimed && p.getAttackStrengthScale(0.5f) >= 0.9f) {
            mc.gameMode.attack(p, target);
            TestClient.swingArm(p, InteractionHand.MAIN_HAND);
        }
        return true;
    }

    // ---------- Schlauer abbauen: Essen ----------

    private static int minerFoodSlot(LocalPlayer p) {
        var inv = p.getInventory();
        int best = -1;
        int bestN = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (!goodFood(st)) continue;
            int n = st.get(DataComponents.FOOD).nutrition();
            if (n > bestN) {
                bestN = n;
                best = i;
            }
        }
        return best;
    }

    /** Hunger (oder wenig Leben, das ohne volles Essen nicht wiederkommt) und etwas zu essen in der Hotbar? */
    private static boolean needFood(LocalPlayer p) {
        if (p.isCreative()) return false;
        int food = p.getFoodData().getFoodLevel();
        boolean hungry = food <= 14 || food < 20 && p.getHealth() <= 10.0f;
        return hungry && minerFoodSlot(p) >= 0;
    }

    private static void startEat(Minecraft mc, LocalPlayer p) {
        int slot = minerFoodSlot(p);
        if (slot < 0) return;
        if (Walker.isActive()) {
            Walker.stop(mc);
            walkTarget = null;
        }
        releaseAll(mc);
        p.getInventory().setSelectedSlot(slot);
        minerEating = true;
        minerEatTicks = 0;
        minerEatFood = p.getFoodData().getFoodLevel();
        mc.options.keyUse.setDown(true);
    }

    private static void eatTick(Minecraft mc, LocalPlayer p) {
        minerEatTicks++;
        mc.options.keyAttack.setDown(false);
        stopMove(mc);
        mc.options.keyUse.setDown(true);
        if (minerEatTicks > 5 && !p.isUsingItem() || minerEatTicks > 100) {
            mc.options.keyUse.setDown(false);
            minerEating = false;
            // hat nicht geklappt (z.B. der Server laesst es nicht zu): eine Weile nicht nochmal versuchen
            if (p.getFoodData().getFoodLevel() <= minerEatFood) eatCooldown = 400;
        }
    }

    // ---------- Schlauer abbauen: schneller ----------

    /** Ist das Fadenkreuz auf genau diesem Block? */
    private static boolean crosshairOn(Minecraft mc, BlockPos target) {
        return mc.hitResult instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK
                && bh.getBlockPos().equals(target);
    }

    /** Ticks zum Abbauen mit diesem Gegenstand (fast kaputte Werkzeuge zaehlen nicht). */
    private static double ticksWith(ItemStack st, BlockState bs, float hardness) {
        if (hardness < 0.0f) return 1e6;
        if (hardness == 0.0f) return 1.0;
        if (worn(st)) return 1e6;
        float speed = st.getDestroySpeed(bs);
        boolean right = !bs.requiresCorrectToolForDrops() || st.isCorrectToolForDrops(bs);
        return Math.ceil(hardness * (right ? 30.0 : 100.0) / Math.max(0.1f, speed));
    }

    /** Geschaetzte Ticks mit dem besten Werkzeug der Hotbar. */
    private static double bestTicks(LocalPlayer p, BlockState bs, float hardness) {
        var inv = p.getInventory();
        double best = ticksWith(ItemStack.EMPTY, bs, hardness);
        for (int i = 0; i < 9; i++) best = Math.min(best, ticksWith(inv.getItem(i), bs, hardness));
        return best;
    }

    /** Das schnellste Werkzeug der Hotbar fuer diesen Block in die Hand nehmen. */
    private static void pickTool(LocalPlayer p, Level level, BlockPos pos) {
        if (!minerTool || p.isUsingItem()) return;
        BlockState bs = level.getBlockState(pos);
        float hardness = bs.getDestroySpeed(level, pos);
        if (hardness <= 0.0f) return; // geht mit allem sofort
        var inv = p.getInventory();
        int cur = inv.getSelectedSlot();
        int best = cur;
        double bestT = ticksWith(inv.getItem(cur), bs, hardness) + gravelBias(inv.getItem(cur), bs);
        for (int i = 0; i < 9; i++) {
            double t = ticksWith(inv.getItem(i), bs, hardness) + gravelBias(inv.getItem(i), bs);
            if (t < bestT - 0.5) {
                best = i;
                bestT = t;
            }
        }
        if (best != cur) inv.setSelectedSlot(best);
    }

    /** Kies: mit Behutsamkeit immer Kies, mit Glueck mehr Feuerstein - als kleiner Zuschlag auf die Abbauzeit. */
    private static double gravelBias(ItemStack st, BlockState bs) {
        if (st.isEmpty() || !bs.is(Blocks.GRAVEL)) return 0.0;
        double bias = 0.0;
        for (var h : st.getEnchantments().keySet()) {
            if (h.is(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH)) bias -= 0.75;
            if (h.is(net.minecraft.world.item.enchantment.Enchantments.FORTUNE)) bias += 2.0 * st.getEnchantments().getLevel(h);
        }
        return bias;
    }

    /**
     * Reihenfolge in Reichweite: wenig drehen und nah dran; Nachbarn des zuletzt abgebauten Blocks (gleiche
     * Ader) zuerst. So dreht er sich nicht staendig hin und her.
     */
    private static double mineCost(Entity p, BlockPos pos) {
        double dx = pos.getX() + 0.5 - p.getX();
        double dy = pos.getY() + 0.5 - p.getEyeY();
        double dz = pos.getZ() + 0.5 - p.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        double dist = Math.sqrt(h * h + dy * dy);
        float yaw = h < 0.25 ? p.getYRot() : Look.yawOf(dx, dz);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
        double turn = Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) + Math.abs(pitch - p.getXRot());
        double cost = dist + turn / 45.0;
        if (lastMined != null && lastMined.distManhattan(pos) == 1) cost -= 1.5;
        return cost;
    }

    // ---------- Schlauer abbauen: Runde 2 ----------

    /** Zum gewaehlten Erz die Tiefenschiefer-Variante (und umgekehrt), sonst null. Nur fuer Erze. */
    static Block oreVariant(Block b) {
        if (b == null) return null;
        try {
            Identifier id = BuiltInRegistries.BLOCK.getKey(b);
            String path = id.getPath();
            if (!path.endsWith("_ore")) return null;
            String alt = path.startsWith("deepslate_") ? path.substring("deepslate_".length()) : "deepslate_" + path;
            Identifier aid = Identifier.fromNamespaceAndPath(id.getNamespace(), alt);
            if (!BuiltInRegistries.BLOCK.containsKey(aid)) return null;
            Block other = BuiltInRegistries.BLOCK.getValue(aid);
            return other == Blocks.AIR || other == b ? null : other;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Wie ein Spieler zielen, nur zuegiger als beim Laufen. */
    private static boolean aimFast(LocalPlayer p, double x, double y, double z, float tol) {
        double dx = x - p.getX();
        double dy = y - p.getEyeY();
        double dz = z - p.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = h < 0.25 ? p.getYRot() : Look.yawOf(dx, dz);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
        return Look.turn(p, yaw, pitch, 60.0f, 45.0f, tol);
    }

    /** Einen Block vom Creeper weg, wenn dort sicherer Boden ist. false = geht nicht (dann lieber schlagen). */
    private static boolean backOff(Minecraft mc, LocalPlayer p, Creeper c) {
        Level level = mc.level;
        if (level == null || !p.onGround()) return false;
        double dx = p.getX() - c.getX();
        double dz = p.getZ() - c.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.01) return false;
        dx /= len;
        dz /= len;
        BlockPos to = BlockPos.containing(p.getX() + dx * 1.2, p.getY() + 0.05, p.getZ() + dz * 1.2);
        BlockPos below = to.below();
        boolean free = level.getBlockState(to).getCollisionShape(level, to).isEmpty()
                && level.getBlockState(to.above()).getCollisionShape(level, to.above()).isEmpty()
                && !level.getBlockState(to).is(Blocks.LAVA);
        BlockState floor = level.getBlockState(below);
        if (!free || floor.getCollisionShape(level, below).isEmpty() || harmfulFloor(floor)) return false;
        // mit Schwung kaeme er weiter als einen Block: dort darf keine Lava sein
        float away = Look.yawOf(dx, dz);
        if (lavaAhead(level, p, away)) return false;
        mc.options.keyAttack.setDown(false);
        Look.turnNow(p, away, 10.0f, 60.0f, 30.0f, 0.0f); // eilig: weg vom Creeper
        mc.options.keyUp.setDown(true);
        mc.options.keySprint.setDown(true);
        mc.options.keyJump.setDown(false);
        return true;
    }

    private static final Set<String> MINER_JUNK = Set.of("cobblestone", "cobbled_deepslate", "stone", "deepslate",
            "netherrack", "dirt", "coarse_dirt", "rooted_dirt", "gravel", "andesite", "diorite", "granite", "tuff",
            "calcite", "basalt", "smooth_basalt", "dripstone_block", "blackstone");

    /** Gestein, das weg kann - aber nie das, was er gerade sammelt. */
    private static boolean isMinerJunk(ItemStack st) {
        if (st.isEmpty()) return false;
        Item it = st.getItem();
        if (farmMode) {
            if (KiesFarm.keep(st)) return false;                         // das, was er farmt
            if (KiesFarm.isByproduct(st)) return KiesFarm.throwFlint;    // z.B. Feuerstein bei Kies
        }
        for (Block b : targetSet) {
            if (it == b.asItem()) return false;                          // das, was er sucht
        }
        if (it == Items.COBBLESTONE && targetSet.contains(Blocks.STONE)) return false;
        if (it == Items.COBBLED_DEEPSLATE && targetSet.contains(Blocks.DEEPSLATE)) return false;
        return MINER_JUNK.contains(BuiltInRegistries.ITEM.getKey(it).getPath());
    }

    /** Gestein oder Erde (Bruchstein, Erde, Kies, Granit ...)? Fuer "Gestein und Erde wegwerfen". */
    static boolean isStone(ItemStack st) {
        return !st.isEmpty() && MINER_JUNK.contains(BuiltInRegistries.ITEM.getKey(st.getItem()).getPath());
    }

    /** Gestein wegwerfen (einen Stapel Baubloecke fuer Bruecken behaelt er). true = Tick vorbei. */
    private static boolean inventoryTick(Minecraft mc, LocalPlayer p) {
        if (invCooldown > 0) {
            invCooldown--;
            return false;
        }
        if (!farmMode) return false;
        // Gestein wegwerfen: beim Bloecke-Suchen immer, im Bereich nur mit "Gestein und Erde wegwerfen"
        if (blockMode || KiesFarm.throwStone) {
            var inv = p.getInventory();
            int build = 0;
            for (int i = 0; i < 36; i++) {
                ItemStack st = inv.getItem(i);
                if (st.getItem() instanceof BlockItem bi && isBuildBlock(bi.getBlock())) build += st.getCount();
            }
            int sel = inv.getSelectedSlot();
            for (int i = 35; i >= 0; i--) {
                ItemStack st = inv.getItem(i);
                if (i == sel || !isMinerJunk(st)) continue;
                boolean isBuild = st.getItem() instanceof BlockItem bi && isBuildBlock(bi.getBlock());
                if (isBuild && build - st.getCount() < 64) continue;
                PlayerMods.click(p, i < 9 ? 36 + i : i, 1, "THROW");
                invCooldown = 4;
                return false;
            }
        }
        invCooldown = 20; // ist das Inventar voll, faehrt die Rohstoff-Farm ins Lager
        return false;
    }

    /** Im Dunkeln (unter der Erde) eine Fackel zu den eigenen Fuessen stellen. true = gesetzt. */
    private static boolean placeTorch(Minecraft mc, Level level, LocalPlayer p) {
        if (mc.gameMode == null || !p.onGround() || p.isUsingItem()) return false;
        BlockPos feet = BlockPos.containing(p.getX(), p.getY() + 0.05, p.getZ());
        if (level.getBrightness(LightLayer.BLOCK, feet) > 1 || level.getBrightness(LightLayer.SKY, feet) > 7) return false;
        if (!level.getBlockState(feet).isAir()) return false;
        BlockPos below = feet.below();
        if (!level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)) return false;
        var inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(Items.TORCH) || st.is(Items.SOUL_TORCH)) {
                slot = i;
                break;
            }
        }
        if (slot < 0) return false;
        int prev = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        BlockHitResult hit = new BlockHitResult(new Vec3(below.getX() + 0.5, below.getY() + 1.0, below.getZ() + 0.5),
                Direction.UP, below, false);
        mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
        TestClient.swingArm(p, InteractionHand.MAIN_HAND);
        inv.setSelectedSlot(prev);
        placed.add(feet.asLong()); // die Fackel nicht wieder abbauen
        return true;
    }

    /**
     * Fast kaputt? Mit "Fast kaputte Werkzeuge weglegen" an der eingestellten Grenze (mindestens 3 Nutzungen
     * Rest), sonst erst ganz am Ende (2 Nutzungen) - kaputt geht es so nie.
     */
    static boolean worn(ItemStack st) {
        if (st == null || !st.isDamageableItem()) return false;
        int max = Math.max(1, st.getMaxDamage());
        int left = max - st.getDamageValue();
        if (!minerToolSave) return left <= 2;
        return left <= Math.max(3, max * minerToolPercent / 100);
    }

    /** Darf damit abgebaut werden (fuer den Walker auf dem Weg)? */
    static boolean toolUsable(ItemStack st) {
        return !worn(st);
    }

    /** Werkzeug oder Waffe (womit er abbaut oder kaempft)? Angeln, Boegen usw. nicht. */
    static boolean isTool(ItemStack st) {
        return !st.isEmpty() && st.isDamageableItem()
                && (st.get(DataComponents.TOOL) != null || st.get(DataComponents.WEAPON) != null);
    }

    /**
     * Fast kaputte Werkzeuge weglegen: ein Werkzeug an der Grenze aus der Hotbar ins Inventar legen. Dort nimmt
     * er es nicht mehr (auch nicht beim Nachholen), so geht es nicht kaputt und laesst sich spaeter reparieren.
     * Ist das Inventar voll, tauscht es mit etwas Unwichtigem (z.B. Kies). true = geklickt (Tick vorbei).
     */
    private static boolean putAwayWorn(Minecraft mc, LocalPlayer p) {
        if (!minerToolSave || invCooldown > 0 || p.isUsingItem() || mc.gameMode == null) return false;
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (!isTool(st) || !worn(st)) continue;
            int to = putAwaySlot(p);
            if (to < 0) return false; // nirgends Platz: bleibt liegen, benutzt wird es trotzdem nicht
            int max = st.getMaxDamage();
            int left = max - st.getDamageValue();
            String name = st.getHoverName().getString();
            mc.options.keyAttack.setDown(false);
            PlayerMods.click(p, to, i, "SWAP");
            invCooldown = 4;
            say(mc, Lang.t("Werkzeug fast kaputt – weggelegt:") + " " + name + " (" + left + "/" + max + ")");
            return true;
        }
        return false;
    }

    /** Platz im Inventar (ohne Hotbar) fuer ein weggelegtes Werkzeug: leer, sonst etwas Unwichtiges. -1 = keiner. */
    private static int putAwaySlot(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 9; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) return i;
        }
        for (int i = 35; i >= 9; i--) {
            ItemStack st = inv.getItem(i);
            boolean needed = st.isDamageableItem() || st.get(DataComponents.FOOD) != null
                    || st.is(Items.TOTEM_OF_UNDYING) || st.is(Items.TORCH) || st.is(Items.SOUL_TORCH);
            if (!needed) return i; // z.B. Kies oder Gestein: kommt dafuer in die Hotbar
        }
        return -1;
    }

    /**
     * Passendes Werkzeug da? Liegt ein besseres im Inventar als in der Hotbar, holt er es in die Hotbar.
     * Braucht der Block ein Werkzeug (z.B. Erz eine Spitzhacke) und es gibt keins: Bloecke suchen laesst ihn aus,
     * im Bereich wartet die Farm auf ein Werkzeug (nur fast kaputte da) oder laesst den Block aus (gar keins).
     * true = Tick vorbei.
     */
    private static boolean toolCheck(Minecraft mc, LocalPlayer p, Level level, BlockPos pos) {
        if (!minerTool || p.isUsingItem() || invCooldown > 0) return false;
        BlockState bs = level.getBlockState(pos);
        float hardness = bs.getDestroySpeed(level, pos);
        if (hardness <= 0.0f) return false;
        var inv = p.getInventory();
        double hot = bestTicks(p, bs, hardness);
        int bestInv = -1;
        double bestInvT = hot;
        for (int i = 9; i < 36; i++) {
            double t = ticksWith(inv.getItem(i), bs, hardness);
            if (t < bestInvT * 0.7 - 1.0) {
                bestInvT = t;
                bestInv = i;
            }
        }
        if (bestInv >= 0) {
            int to = spareHotbarSlot(p);
            if (to < 0) to = inv.getSelectedSlot();
            PlayerMods.click(p, bestInv, to, "SWAP");
            invCooldown = 4;
            return true;
        }
        if (farmMode && bs.requiresCorrectToolForDrops()) {
            boolean any = false;
            for (int i = 0; i < 36 && !any; i++) {
                ItemStack st = inv.getItem(i);
                any = !st.isEmpty() && !worn(st) && st.isCorrectToolForDrops(bs);
            }
            if (any) return false;
            if (blockMode) {
                // Bloecke suchen: diesen Block auslassen, bis wieder ein Werkzeug da ist (die Farm laeuft weiter)
                KiesFarm.recheckTools();
                stopArea(mc, null);
                return true;
            }
            boolean wornOnly = false;
            for (int i = 0; i < 36 && !wornOnly; i++) {
                ItemStack st = inv.getItem(i);
                wornOnly = !st.isEmpty() && worn(st) && st.isCorrectToolForDrops(bs);
            }
            if (wornOnly) {
                // Bereich: das Werkzeug ist nur fast kaputt (weggelegt) - die Farm wartet, bis wieder eins da ist
                KiesFarm.waitTool(bs.getBlock());
                stopArea(mc, null);
                return true;
            }
            // Bereich: so ein Werkzeug hat er gar nicht (z.B. Obsidian ohne Diamant-Spitzhacke) - auslassen
            if (noToolSaid.add(bs.getBlock())) {
                say(mc, Lang.t("Kein passendes Werkzeug für") + " " + bs.getBlock().getName().getString() + " – "
                        + Lang.t("lässt ihn aus"));
            }
            hopeless.add(pos.asLong());
            skipTarget(mc);
            return true;
        }
        return false;
    }

    // ---------- Schlauer abbauen: Runde 3 ----------

    /** Block-Modus: im Hintergrund alle geladenen Chunks nach dem Block durchsuchen (die naechsten zuerst). */
    private static void scanTick(Level level, LocalPlayer p) {
        if (!blockMode || targetSet.isEmpty() || !(level instanceof ClientLevel cl)) return;
        // alle gewaehlten Bloecke auf einmal (feste Kopie: die Suche laeuft im Hintergrund weiter)
        Set<Block> set = Set.copyOf(targetSet);
        ChunkScan.StateTest test = st -> set.contains(st.getBlock());
        StringBuilder k = new StringBuilder(farmMode ? "farm" : "block");
        for (Block f : targetSet) k.append('|').append(BuiltInRegistries.BLOCK.getKey(f));
        String key = k.toString();
        MINE_SCAN.tick(cl, p.blockPosition(), searchChunks * 16, searchHeight, searchHeight, false, test, key,
                mineFound);
    }

    /**
     * Naechstes Ziel aus der Hintergrund-Suche. Senkrecht zaehlt mehr (Graben nach oben/unten dauert), und
     * verschuettete Bloecke kommen nach den freiliegenden (bei Anti-Xray deutlich spaeter).
     */
    private static BlockPos nearestFromScan(Level level, Entity p) {
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        double buried = fakeOres >= 3 ? 12.0 : 3.0;
        for (BlockPos pos : mineFound) {
            double dist = Math.sqrt(Look.eyeDist2(p, pos));
            if (dist - 1.0 > bestScore) break; // die Liste ist nach Abstand sortiert
            long key = pos.asLong();
            if (skipped.contains(key) || hopeless.contains(key) || unsafe.contains(key)) continue;
            if (!isWanted(level, pos)) continue;
            if (lavaNear(level, pos) || farmMode && fluidNear(level, pos)) {
                unsafe.add(key);
                continue;
            }
            double score = dist + 0.5 * Math.abs(pos.getY() + 0.5 - p.getY());
            if (!exposed(level, pos)) score += buried;
            if (farmMode && level.canSeeSky(pos.above())) score += 24.0; // lieber unter der Erde (Monster)
            if (score < bestScore) {
                bestScore = score;
                best = pos;
            }
        }
        return best;
    }

    /** Statuszeile ueber der Hotbar: was er gerade macht und wie viele Bloecke er noch kennt. */
    private static void showStatus(Minecraft mc) {
        if (!minerStatus || minerAction.isEmpty() || ++statusTicks < 10) return;
        statusTicks = 0;
        String text = Lang.t("Rohstoff-Farm") + " · " + Lang.t(minerAction);
        if (blockMode && !mineFound.isEmpty()) {
            text += " · " + Lang.t("# in der Nähe").replace("#", Integer.toString(mineFound.size()));
        }
        if (!blockMode && areaLeft >= 0) {
            text += " · " + Lang.t("noch #").replace("#", InfoHud.num(areaLeft));
        }
        if (farmMode && mc.player != null) text += " · " + KiesFarm.progress(mc.player);
        showLine(mc, text);
    }

    /** Text ueber der Hotbar (auch fuer die Rohstoff-Farm). */
    static void showLine(Minecraft mc, String text) {
        lastLine = text == null ? "" : text;
        lastLineAt = System.currentTimeMillis();
        if (!minerStatus) return;
        try {
            mc.gui.hud.setOverlayMessage(Lang.literal(text), false);
        } catch (RuntimeException e) {
            minerStatus = false; // dann eben ohne Statuszeile
        }
    }

    /** Gutes Essen (kein verdorbenes, keine goldenen Aepfel - die sind fuer Notfaelle)? */
    private static boolean goodFood(ItemStack st) {
        if (st.isEmpty() || PlayerMods.badFood(st)) return false;
        if (st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE)) return false;
        return st.get(DataComponents.FOOD) != null;
    }

    /** Bald essen? (fuer das Bereitlegen etwas frueher als fuer das Essen selbst) */
    private static boolean hungry(LocalPlayer p) {
        if (p.isCreative()) return false;
        int food = p.getFoodData().getFoodLevel();
        int limit = Math.max(16, PlayerMods.autoEat ? PlayerMods.autoEatHunger : 14);
        return food <= limit || food < 20 && p.getHealth() <= 10.0f;
    }

    /** Hotbar-Platz, den man belegen darf: frei, sonst einer ohne Werkzeug, Waffe, Essen, Fackeln, Baubloecke. */
    private static int spareHotbarSlot(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).isEmpty()) return i;
        }
        for (int i = 8; i >= 0; i--) {
            ItemStack st = inv.getItem(i);
            boolean keep = st.isDamageableItem() || Combat.isWeapon(st) || st.get(DataComponents.FOOD) != null
                    || st.is(Items.TORCH) || st.is(Items.SOUL_TORCH)
                    || st.getItem() instanceof BlockItem bi && isBuildBlock(bi.getBlock());
            if (!keep) return i;
        }
        return -1;
    }

    /** Kein Essen in der Hotbar, aber im Inventar: das nahrhafteste in die Hotbar holen. true = geholt. */
    private static boolean fetchFood(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (goodFood(inv.getItem(i))) return false; // schon da
        }
        int best = -1;
        int bestN = -1;
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!goodFood(st)) continue;
            int n = st.get(DataComponents.FOOD).nutrition();
            if (n > bestN) {
                bestN = n;
                best = i;
            }
        }
        if (best < 0) return false;
        int to = spareHotbarSlot(p);
        for (int i = 8; i >= 0 && to < 0; i--) {
            // Hotbar voll mit wichtigen Sachen: dann lieber einen Stapel Bausteine ins Inventar
            if (inv.getItem(i).getItem() instanceof BlockItem && i != inv.getSelectedSlot()) to = i;
        }
        if (to < 0) return false;
        PlayerMods.click(p, best, to, "SWAP");
        return true;
    }

    // ---------- Rohstoff-Farm ----------

    /** Wasser (oder andere Fluessigkeit) im Block, darueber oder daneben: dort nicht abbauen. */
    private static boolean fluidNear(Level level, BlockPos pos) {
        if (!level.getFluidState(pos).isEmpty()) return true;
        for (BlockPos n : new BlockPos[] {pos.above(), pos.north(), pos.south(), pos.east(), pos.west()}) {
            if (!level.getFluidState(n).isEmpty()) return true;
        }
        return false;
    }

    /**
     * Bloecke suchen, nichts in Sicht: weitergraben statt aufhoeren. 40 Bloecke geradeaus (unter der Erde, an
     * der Oberflaeche erst etwas nach unten); klappt es nicht, die naechste Richtung, nach mehreren
     * Fehlschlaegen eine zufaellige. Sobald die Suche Kies findet, geht es dorthin.
     */
    private static void explore(Minecraft mc, Level level, LocalPlayer lp) {
        minerAction = "Erkundet";
        if (exploreGoal == null || !Walker.isActive()) {
            int[][] dirs = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}}; // wie Direction.get2DDataValue: S, W, N, O
            if (exploreFails >= 4) {
                exploreDir = CLICK_RNG.nextInt(4);
                exploreFails = 0;
            }
            BlockPos f = lp.blockPosition();
            int y = f.getY();
            if (level.canSeeSky(f)) y = Math.max(level.getMinY() + 8, y - 12); // runter, weg von den Monstern
            exploreGoal = new BlockPos(f.getX() + dirs[exploreDir & 3][0] * 40, y, f.getZ() + dirs[exploreDir & 3][1] * 40);
            Walker.startDig(exploreGoal.getX(), exploreGoal.getY(), exploreGoal.getZ());
            walkTarget = null;
        }
        String done;
        try {
            done = Walker.tick(mc, level, lp);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Laufen", e);
            done = "Fehler";
        }
        if (done != null) {
            Walker.stop(mc);
            if (!Walker.ARRIVED.equals(done)) {
                exploreFails++;
                exploreDir = (exploreDir + 1) & 3;
            }
            exploreGoal = null;
            // von der neuen Stelle aus alles noch einmal versuchen
            skipped.clear();
            retried = false;
        }
    }

    /**
     * Fuer die Rohstoff-Farm ausserhalb des Abbauens (Befehle, Teleport, Lager): Lava, Monster und Hunger wie beim
     * Abbauen. true = beschaeftigt (der Tick ist vorbei).
     */
    static boolean minerGuard(Minecraft mc, LocalPlayer lp) {
        Level level = mc.level;
        if (level == null) return false;
        if (eatCooldown > 0) eatCooldown--;
        trackSafe(level, lp);
        if (emergency(mc, lp)) return true;
        if (minerEating) {
            eatTick(mc, lp);
            return true;
        }
        if (minerDefend && defend(mc, lp)) return true;
        fighting = false;
        if ((minerEat || PlayerMods.autoEat) && invCooldown == 0 && hungry(lp) && fetchFood(lp)) {
            invCooldown = 4;
            return true;
        }
        if (invCooldown > 0) invCooldown--;
        if (minerEat && !PlayerMods.autoEat && eatCooldown == 0 && needFood(lp)) {
            startEat(mc, lp);
            return true;
        }
        return lp.isUsingItem();
    }

    /** Alle Tasten los (fuer die Rohstoff-Farm). */
    static void releaseKeys(Minecraft mc) {
        if (minerEating) mc.options.keyUse.setDown(false);
        minerEating = false;
        releaseAll(mc);
    }

    // ---------- Bauen (Bruecken und Saeulen) ----------

    /** Nur guenstige Bloecke zum Bauen verwenden, keine wertvollen. */
    static boolean isBuildBlock(Block b) {
        return b == Blocks.COBBLESTONE || b == Blocks.DIRT || b == Blocks.NETHERRACK
                || b == Blocks.COBBLED_DEEPSLATE || b == Blocks.STONE || b == Blocks.ANDESITE
                || b == Blocks.DIORITE || b == Blocks.GRANITE || b == Blocks.TUFF
                || b == Blocks.DEEPSLATE || b == Blocks.BLACKSTONE;
    }

    /** Hotbar-Slot mit einem Baublock oder -1. */
    static int findBuildSlot(Minecraft mc) {
        if (mc.player == null) return -1;
        var inv = mc.player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.getItem() instanceof BlockItem bi && isBuildBlock(bi.getBlock())) {
                return i;
            }
        }
        return -1;
    }

    /** Platziert einen Baublock an placePos, indem gegen 'against' geklickt wird. */
    static boolean placeBlock(Minecraft mc, BlockPos against, Direction face, Vec3 hitVec, BlockPos placePos) {
        if (mc.player == null || mc.gameMode == null) return false;
        int slot = findBuildSlot(mc);
        if (slot < 0) {
            if (!noBlocksWarned) {
                noBlocksWarned = true;
                mc.player.sendSystemMessage(Lang.literal(
                        "1912: Keine Baubl\u00f6cke (z.B. Bruchstein) in der Hotbar"));
            }
            return false;
        }
        var inv = mc.player.getInventory();
        int prev = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        BlockHitResult hit = new BlockHitResult(hitVec, face, against, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        TestClient.swingArm(mc.player, InteractionHand.MAIN_HAND);
        inv.setSelectedSlot(prev);
        placed.add(placePos.asLong());
        return true;
    }

    /** Naechster Block in Reichweite, den man wirklich sehen kann (setzt reachPoint). */
    private static BlockPos nearestReachable(Level level, Entity p) {
        reachPoint = null;
        BlockPos c = p.blockPosition();
        LocalPlayer lp = p instanceof LocalPlayer l ? l : null;
        int r = 5;
        List<BlockPos> candidates = new ArrayList<>();
        java.util.Map<BlockPos, Double> cost = new java.util.HashMap<>();
        int[] xz = blockMode ? new int[] {minX, maxX, minZ, maxZ} : areaXZ();
        int[] yb = blockMode ? new int[] {minY, maxY} : areaYBand();
        for (int x = Math.max(xz[0], c.getX() - r); x <= Math.min(xz[1], c.getX() + r); x++) {
            for (int y = Math.max(yb[0], c.getY() - 4); y <= Math.min(yb[1], c.getY() + 6); y++) {
                for (int z = Math.max(xz[2], c.getZ() - r); z <= Math.min(xz[3], c.getZ() + r); z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    long key = pos.asLong();
                    if (hopeless.contains(key) || unsafe.contains(key)) continue;
                    if (!isWanted(level, pos)) continue;
                    if (Look.eyeDist2(p, pos) > CULL_SQ) continue;
                    if (lavaNear(level, pos) || blockMode && fluidNear(level, pos)) {
                        unsafe.add(key);
                        continue;
                    }
                    if (lp != null && !safeHere(level, lp, pos)) continue;
                    candidates.add(pos);
                    cost.put(pos, mineCost(p, pos));
                }
            }
        }
        // wenig drehen, nah dran, und die Ader (Nachbarn des letzten Blocks) zuerst
        candidates.sort(Comparator.comparingDouble(cost::get));
        for (BlockPos pos : candidates) {
            double[] pt = visiblePoint(level, p, pos);
            if (pt != null) {
                reachPoint = pt;
                return pos;
            }
        }
        return null;
    }

    /**
     * Naechster abbaubarer Block im ganzen Bereich (zum Hinlaufen). Gesucht wird in Ringen von innen nach
     * aussen; sobald ein Ring weiter weg ist als der beste Fund, ist Schluss - so bleibt das auch bei einem
     * Radius von mehreren Chunks schnell.
     */
    private static BlockPos nearestOverall(Level level, Entity p) {
        // Bloecke suchen: aus der Hintergrund-Suche
        if (blockMode) return nearestFromScan(level, p);
        int[] xz = areaXZ();
        BlockPos best;
        if (areaTopDown) {
            // Schicht fuer Schicht: erst wenn oben nichts mehr geht, eine Schicht tiefer
            if (layerTop == Integer.MIN_VALUE || layerTop > maxY) layerTop = maxY;
            for (int guard = 0; guard < 4; guard++) {
                best = ringSearch(level, p, xz, Math.max(minY, layerTop - 1), layerTop);
                if (best != null) return best;
                int t = nextTop(level, xz, layerTop - 2);
                if (t == Integer.MIN_VALUE) break;
                layerTop = t;
            }
        }
        best = ringSearch(level, p, xz, minY, maxY);
        if (best != null) return best;
        if (shareCount > 1 && !shareDone && unloadedArea(level, p) == null) {
            shareDone = true; // eigener Streifen fertig: den anderen helfen
            layerTop = areaTopDown ? maxY : Integer.MIN_VALUE;
            return nearestOverall(level, p);
        }
        return null;
    }

    /**
     * Ringsuche im Rechteck xz (x0, x1, z0, z1) zwischen den Hoehen y0 und y1. Gesucht wird in Ringen von innen nach
     * aussen; sobald ein Ring weiter weg ist als der beste Fund, ist Schluss.
     */
    private static BlockPos ringSearch(Level level, Entity p, int[] xz, int y0, int y1) {
        int bMinX = xz[0], bMaxX = xz[1], bMinZ = xz[2], bMaxZ = xz[3];
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        BlockPos c = p.blockPosition();
        int cx = Math.max(bMinX, Math.min(bMaxX, c.getX()));
        int cz = Math.max(bMinZ, Math.min(bMaxZ, c.getZ()));
        int off = Math.max(Math.abs(c.getX() - cx), Math.abs(c.getZ() - cz)); // Spieler ausserhalb des Bereichs
        int maxD = Math.max(Math.max(cx - bMinX, bMaxX - cx), Math.max(cz - bMinZ, bMaxZ - cz));
        for (int d = 0; d <= maxD; d++) {
            // alles in diesem Ring ist mindestens (d - off - 0,5) Bloecke weit weg
            if (best != null && d - off - 0.5 > bestScore) break;
            for (int x = cx - d; x <= cx + d; x++) {
                if (x < bMinX || x > bMaxX) continue;
                boolean edge = x == cx - d || x == cx + d;
                int step = edge ? 1 : Math.max(1, 2 * d);
                for (int z = cz - d; z <= cz + d; z += step) {
                    if (z < bMinZ || z > bMaxZ) continue;
                    for (int y = y0; y <= y1; y++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        double score = Math.sqrt(Look.eyeDist2(p, pos));
                        if (score >= bestScore) continue;
                        long key = pos.asLong();
                        if (skipped.contains(key) || hopeless.contains(key) || unsafe.contains(key)) continue;
                        if (!isWanted(level, pos)) continue;
                        if (lavaNear(level, pos)) {
                            unsafe.add(key);
                            continue;
                        }
                        // freiliegende Bloecke bevorzugen: verschuettete sind erst nach den Nachbarn dran
                        if (!exposed(level, pos)) score += fakeOres >= 3 ? 12.0 : 3.0;
                        if (score < bestScore) {
                            bestScore = score;
                            best = pos;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Hat der Block mindestens eine freie Seite? */
    private static boolean exposed(Level level, BlockPos b) {
        for (int[] d : DIRS) {
            BlockPos n = b.offset(d[0], d[1], d[2]);
            if (level.getBlockState(n).getCollisionShape(level, n).isEmpty()) return true;
        }
        return false;
    }

    /**
     * Sucht einen Punkt auf dem Block, der in Reichweite liegt und auf den man direkt sehen kann.
     * Es wird nicht nur die Mitte geprueft, sondern auch die freiliegenden Seitenflaechen -
     * so sind auch Bloecke erreichbar, die nur teilweise sichtbar sind.
     */
    static double[] visiblePoint(Level level, Entity p, BlockPos b) {
        boolean[] open = new boolean[6];
        boolean any = false;
        for (int i = 0; i < 6; i++) {
            BlockPos n = b.offset(DIRS[i][0], DIRS[i][1], DIRS[i][2]);
            open[i] = level.getBlockState(n).getCollisionShape(level, n).isEmpty();
            any |= open[i];
        }
        if (!any) return null; // ringsum zu, also nicht sichtbar

        double ex = p.getX();
        double ey = p.getEyeY();
        double ez = p.getZ();
        for (int i = -1; i < 6; i++) {
            if (i >= 0 && !open[i]) continue;
            double px = b.getX() + (i < 0 ? 0.5 : FACE_POINTS[i][0]);
            double py = b.getY() + (i < 0 ? 0.5 : FACE_POINTS[i][1]);
            double pz = b.getZ() + (i < 0 ? 0.5 : FACE_POINTS[i][2]);
            double dx = px - ex;
            double dy = py - ey;
            double dz = pz - ez;
            if (dx * dx + dy * dy + dz * dz > REACH_SQ) continue;
            if (clipHits(level, p, px, py, pz, b)) {
                return new double[] {px, py, pz};
            }
        }
        return null;
    }

    private static boolean clipHits(Level level, Entity p, double x, double y, double z, BlockPos target) {
        var from = p.getEyePosition();
        var to = new Vec3(x, y, z);
        var hit = level.clip(new ClipContext(
                from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        return hit.getBlockPos().equals(target);
    }

    // ---------- Bewegung und Zielen ----------

    private static void pressMove(Minecraft mc) {
        mc.options.keyUp.setDown(true);
        mc.options.keySprint.setDown(sprint || sprintJump);
        mc.options.keyJump.setDown(sprintJump);
        if (autoMine) mc.options.keyAttack.setDown(false);
    }

    private static void stopMove(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    private static void releaseAll(Minecraft mc) {
        stopMove(mc);
        mc.options.keyAttack.setDown(false);
    }

    private static final double[][] OBSTACLE_PROBES = {
            {0.9, 0.0}, {0.6, 0.0}, {0.9, 0.25}, {0.9, -0.25}};

    /** Block, der in Laufrichtung (Kopf- oder Fusshoehe, auch an den Koerperkanten) im Weg ist. */
    private static int lavaRescue;

    /** Lava vor den Fuessen (bis 2,5 Bloecke voraus, beim Sprinten 3,5), auch unten in einem Loch? */
    private static boolean lavaAhead(Level level, Entity p, float yaw) {
        double rad = Math.toRadians(yaw);
        double fx = -Math.sin(rad);
        double fz = Math.cos(rad);
        double reach = sprint || sprintJump ? 3.5 : 2.5;
        int fy = Mth.floor(p.getY() + 0.1);
        for (double d = 0.5; d <= reach; d += 0.5) {
            int bx = Mth.floor(p.getX() + fx * d);
            int bz = Mth.floor(p.getZ() + fz * d);
            // Kopf, Fuesse und alles darunter bis zum ersten festen Block
            for (int y = fy + 1; y >= fy - 6; y--) {
                BlockPos q = new BlockPos(bx, y, bz);
                if (level.getFluidState(q).is(net.minecraft.tags.FluidTags.LAVA)) return true;
                if (y <= fy && !level.getBlockState(q).getCollisionShape(level, q).isEmpty()) break;
            }
        }
        return false;
    }

    private static BlockPos findObstacle(Level level, Entity p, float yaw) {
        double rad = Math.toRadians(yaw);
        double fx = -Math.sin(rad);
        double fz = Math.cos(rad);
        double lx = Math.cos(rad);
        double lz = Math.sin(rad);
        for (double[] probe : OBSTACLE_PROBES) {
            double x = p.getX() + fx * probe[0] + lx * probe[1];
            double z = p.getZ() + fz * probe[0] + lz * probe[1];
            BlockPos head = BlockPos.containing(x, p.getY() + 1.1, z);
            BlockPos feet = BlockPos.containing(x, p.getY() + 0.1, z);
            if (isObstacle(level, head)) return head;
            if (isObstacle(level, feet)) return feet;
        }
        return null;
    }

    private static boolean isObstacle(Level level, BlockPos pos) {
        return isMineable(level, pos) && !badObstacles.contains(pos.asLong())
                && !placed.contains(pos.asLong());
    }

    private static boolean isMineable(Level level, BlockPos pos) {
        var bs = level.getBlockState(pos);
        if (bs.isAir()) return false;
        if (bs.getCollisionShape(level, pos).isEmpty()) return false;
        return bs.getDestroySpeed(level, pos) >= 0.0f;
    }

    private static boolean aimAt(Entity p, BlockPos target) {
        return aimAt(p, target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5);
    }

    private static boolean aimAt(Entity p, double x, double y, double z) {
        double dx = x - p.getX();
        double dy = y - p.getEyeY();
        double dz = z - p.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        // Blickt man fast senkrecht, ist die Drehrichtung egal - sonst dreht man sich im Kreis
        float targetYaw = horiz < 0.1
                ? p.getYRot()
                : (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float targetPitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));
        return rotateTo(p, targetYaw, targetPitch, 4.0f);
    }

    private static boolean rotateTo(Entity p, float targetYaw, float targetPitch, float tolerance) {
        return rotateTo(p, targetYaw, targetPitch, tolerance, 12.0f, 8.0f, 0.3f);
    }

    private static boolean rotateTo(Entity p, float targetYaw, float targetPitch, float tolerance,
                                    float maxYawStep, float maxPitchStep, float factor) {
        if (Look.smooth && p instanceof LocalPlayer lp) {
            return Look.turn(lp, targetYaw, targetPitch, maxYawStep, maxPitchStep, tolerance); // weiche Bewegungen
        }
        float yaw = p.getYRot();
        float pitch = p.getXRot();
        float dy = Mth.wrapDegrees(targetYaw - yaw);
        float dp = targetPitch - pitch;
        yaw += Math.abs(dy) < 1.0f ? dy : Ui.clamp(dy * factor, -maxYawStep, maxYawStep);
        pitch += Math.abs(dp) < 1.0f ? dp : Ui.clamp(dp * factor, -maxPitchStep, maxPitchStep);
        p.setYRot(yaw);
        p.setXRot(Ui.clamp(pitch, -90.0f, 90.0f));
        return Math.abs(dy) < tolerance && Math.abs(dp) < tolerance;
    }
}
