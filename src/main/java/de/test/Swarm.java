package de.test;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

/**
 * Swarm: mehrere eigene Spiele gemeinsam steuern. Der Host schickt Befehle, die Worker fuehren
 * sie aus: Module an/aus (spiegeln), zum Host laufen, stoppen, eine Chat-Nachricht senden,
 * springen, einen Server betreten und dem Host eine TPA schicken.
 * Rolle "Auto": das erste Spiel auf dem PC wird Host, alle weiteren werden Worker.
 * Die Verbindung laeuft nur ueber diesen PC (oder, wenn eingeschaltet, das LAN) - nicht ueber den Minecraft-Server.
 */
final class Swarm {
    private Swarm() {
    }

    static final String[] MODES = {"Auto", "Host", "Worker"};

    /** Abstand zwischen den TPA-Anfragen der Worker (viele Server kennen nur eine offene Anfrage auf einmal). */
    private static final int TPA_GAP_TICKS = 40;

    private static boolean wasOn;
    private static String signature = "";
    private static final Map<String, Boolean> lastStates = new HashMap<>();
    private static int ticks;
    private static BlockPos lastFollow;
    private static boolean lastFollowFly;
    private static int reportTicks;
    /** Host: Bots, deren erste Meldung schon ausgewertet ist (fuer "Neue Bots automatisch auf den Server"). */
    private static final Set<String> seenBots = new java.util.HashSet<>();

    /** Erlaubte Server-Adresse (Name oder IP, optional mit Port; mindestens ein Buchstabe oder eine Ziffer). */
    static final String ADDR = "(?=.*[A-Za-z0-9])[A-Za-z0-9._:\\-\\[\\]]{1,255}";

    // Host
    private static boolean jumpLoop;                 // Worker springen dauernd
    private static long acceptUntil;                 // bis dann TPA der Worker selbst annehmen
    private static final Set<String> acceptNames = new java.util.HashSet<>();
    private static int acceptIn;                     // in so vielen Ticks die naechste annehmen
    /** Erkannte TPA der Worker, die noch angenommen werden (eine nach der anderen, keine geht verloren). */
    private static final java.util.ArrayDeque<String> acceptQueue = new java.util.ArrayDeque<>();
    private static final int ACCEPT_GAP_TICKS = 10;  // Abstand zwischen zwei Annahmen

    private static final Set<String> lastBots = new java.util.HashSet<>(); // fuer "Bot X ist da/weg"

    // Worker
    private static String hostName = "";            // Name des Hosts (kommt mit "HOST name")
    private static boolean jumpNow;
    private static int jumpWait;
    private static boolean loopJump;
    private static String pendingJoin;               // diesen Server betreten, sobald nicht mehr im Spiel
    private static int joinWait;
    private static String tpaLine;                   // diese TPA ...
    private static int tpaIn;                        // ... in so vielen Ticks schicken
    // nach der TPA still halten, bis der Teleport da ist (viele Server brechen ihn bei jeder Bewegung ab)
    static final long TPA_HOLD_MS = 45_000L;         // hoechstens so lange warten
    static final long TPA_RETRY_MS = 20_000L;        // ohne Teleport: dann nochmal fragen
    static final int TPA_MAX_SENDS = 3;              // insgesamt hoechstens so oft
    static final int HOLD_KEEP = 0;
    static final int HOLD_DONE = 1;
    static final int HOLD_GIVE_UP = 2;
    static final int HOLD_AGAIN = 3;
    private static long tpaHoldUntil;                // 0 = keine TPA unterwegs
    private static long tpaSentAt;                   // wann sie zuletzt rausging (0 = noch nicht)
    private static int tpaSends;
    private static boolean tpaAgain;                 // Host nimmt selbst an: ohne Teleport nochmal fragen
    private static String tpaLast;                   // die zuletzt geschickte TPA
    private static net.minecraft.world.phys.Vec3 tpaFrom; // wo er dabei stand
    private static String tpaDim = "";
    private static Object tpaLevel;                  // die Welt dabei (Serverwechsel = neue Welt)
    // was der Bot gerade wirklich macht (fuer die Anzeige beim Hauptaccount und auf dem eigenen Bild)
    private static boolean followMode;               // der Host laesst ihn folgen (bis UNFOLLOW, STOP, Host weg)
    private static String followBlock = "";          // warum die letzte Folgen-Zeile nicht ging ("" = ging)
    private static BlockPos followAt;                // letztes Folgen-Ziel
    private static long tpaResultAt;                 // wann das letzte Warten auf den Teleport endete
    private static boolean tpaArrived;               // ... und ob er angekommen ist
    private static String lastAct = "";              // zuletzt gemeldet
    private static BlockPos hostPos;                 // wo der Host zuletzt stand (HOSTPOS)
    private static String hostPosDim = "";
    private static String hostPosServer = "-";
    private static long hostPosAt;
    private static int actWait;
    // Tod: wann (fuer die Warnung beim Hauptaccount), danach die Sachen von der Todesstelle holen
    private static boolean wasDead;
    private static long diedAt;
    private static int lootWait;
    private static boolean lootOn;                   // laeuft gerade zu seinen Sachen oder sammelt sie ein
    // Ausbeute beim Farmen: nur, was dazukommt (Einlagern zaehlt nicht ab)
    private static boolean yieldOn;
    private static long yieldItems;
    private static long yieldTicks;
    private static int yieldLast;
    private static int yieldWait;
    // im Flug folgen ("GOTO ... F"): Flight an, hinfliegen, danach landen
    private static boolean flyFollow;
    private static boolean flyLanding;
    private static boolean flyOwn;                   // Flight hat er dafuer selbst angemacht
    private static BlockPos flyTarget;
    private static int flyLandTicks;
    private static final boolean[] flyKeys = new boolean[3]; // vor, hoch, runter
    private static final double FLY_ABOVE = 2.0;     // so hoch ueber dem Hauptaccount schwebt er

    static void tick(Minecraft mc) {
        Bots.tick(mc); // Leistungsmodus der Bots an/aus (auch wenn der Swarm gerade aus ist)
        if (!MiscMods.swarm) {
            if (wasOn) {
                SwarmNet.stop();
                wasOn = false;
                signature = "";
                lastStates.clear();
                lastFollow = null;
                seenBots.clear();
                joinQueue.clear();
                Bots.remote = false;
                // Folgen endet mit dem Modul (sonst laufen die Bots beim naechsten Einschalten gleich wieder los)
                MiscMods.swarmFollow = false;
                Bots.followTarget = null;
                Bots.followSkip.clear();
                acceptQueue.clear();
                acceptIn = 0;
                resetWorker();
            }
            return;
        }
        SwarmNet.myName = mc.getUser().getName();
        String sig = MiscMods.swarmMode + "|" + MiscMods.swarmHost + "|" + MiscMods.swarmPort + "|" + MiscMods.swarmLan;
        if (!wasOn || !sig.equals(signature)) {
            SwarmNet.start(Math.max(0, Math.min(2, MiscMods.swarmMode)), MiscMods.swarmHost, MiscMods.swarmPort,
                    MiscMods.swarmLan);
            wasOn = true;
            signature = sig;
            lastStates.clear();
            lastFollow = null;
        }
        // Host sagt regelmaessig, wer er ist (Bots gehorchen nur ihrem Hauptaccount)
        if (SwarmNet.hosting() && ++ticks % 100 == 0) announceHost(mc);
        // Worker melden dem Host alle 2 Sekunden, wie es ihnen geht (auch aus dem Menue heraus)
        if (!SwarmNet.hosting() && ++reportTicks % 40 == 0) reportState(mc);
        if (SwarmNet.hosting()) joinQueueTick(mc);
        else joinQueue.clear();
        if (mc.player == null || mc.level == null) {
            // nicht im Spiel (Titelbild, Serverliste): Worker koennen trotzdem einen Server betreten
            if (SwarmNet.hosting()) SwarmNet.INBOX.clear();
            else offlineTick(mc);
            return;
        }
        // Host weg (oder dieses Spiel ist jetzt selbst Host): nicht weiter hinterherlaufen
        if (SwarmNet.hosting() || !SwarmNet.linked()) {
            stopFollowWalk(mc);
            followMode = false;
        }
        if (SwarmNet.hosting()) hostTick(mc);
        else workerTick(mc);
    }

    /** Host: "HOST name" an alle (vor jedem Befehl und regelmaessig). */
    private static void announceHost(Minecraft mc) {
        String me = mc.getUser().getName();
        if (SwarmNet.validName(me)) SwarmNet.broadcast("HOST " + me);
    }

    /** Host: Befehl an alle, mit dem eigenen Namen davor. */
    private static void send(String line) {
        announceHost(Minecraft.getInstance());
        SwarmNet.broadcast(line);
    }

    // Fernsteuerung auf dem Worker
    private static boolean ctrlOn;
    private static long ctrlAt;
    private static final boolean[] ctrlKeys = new boolean[9];
    private static float ctrlYaw;
    private static float ctrlPitch;

    /** "CTRL 101000000 90.0 -12.5" lesen; null = kaputt. [0..8] = Tasten (1 = gedrueckt), dazu Blick. */
    static float[] parseCtrl(String rest) {
        String[] a = rest.trim().split(" ");
        if (a.length != 3 || !a[0].matches("[01]{9}")) return null;
        float yaw;
        float pitch;
        try {
            yaw = Float.parseFloat(a[1]);
            pitch = Float.parseFloat(a[2]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return null;
        float[] out = new float[11];
        for (int i = 0; i < 9; i++) out[i] = a[0].charAt(i) == '1' ? 1f : 0f;
        out[9] = yaw;
        out[10] = Math.max(-90f, Math.min(90f, pitch));
        return out;
    }

    /** Worker: Tasten und Blick vom Host uebernehmen, solange Steuerzeilen kommen. */
    private static void applyCtrl(Minecraft mc, LocalPlayer p) {
        if (!ctrlOn) return;
        if (System.currentTimeMillis() - ctrlAt > 1500L) {
            releaseCtrl(mc); // Host weg oder Fernsteuerung aus: stehen bleiben
            return;
        }
        var o = mc.options;
        Look.setKey(o.keyUp, ctrlKeys[0]);
        Look.setKey(o.keyDown, ctrlKeys[1]);
        Look.setKey(o.keyLeft, ctrlKeys[2]);
        Look.setKey(o.keyRight, ctrlKeys[3]);
        Look.setKey(o.keyJump, ctrlKeys[4]);
        Look.setKey(o.keyShift, ctrlKeys[5]);
        Look.setKey(o.keySprint, ctrlKeys[6]);
        Look.setKey(o.keyAttack, ctrlKeys[7]);
        Look.setKey(o.keyUse, ctrlKeys[8]);
        if (ctrlKeys[6] && ctrlKeys[0] && !p.isSprinting()) p.setSprinting(true);
        p.setYRot(ctrlYaw);
        p.setXRot(ctrlPitch);
    }

    /** Alle ferngesteuerten Tasten loslassen. */
    private static void releaseCtrl(Minecraft mc) {
        if (!ctrlOn) return;
        ctrlOn = false;
        if (mc == null || mc.options == null) return;
        var o = mc.options;
        for (var k : new net.minecraft.client.KeyMapping[] {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump,
                o.keyShift, o.keySprint, o.keyAttack, o.keyUse}) {
            Look.setKey(k, false);
        }
    }

    /** Wird der Bot gerade ferngesteuert? */
    static boolean remoteControlled() {
        return ctrlOn;
    }

    /**
     * Am Anfang jedes Ticks (bevor Minecraft die Tasten liest): ferngesteuerte Tasten nochmal setzen. So gewinnt die
     * Fernsteuerung, auch wenn ein anderes Modul am Ende des letzten Ticks die Vorwaerts-Taste losgelassen hat.
     */
    static void startTick(Minecraft mc) {
        if (mc.player == null || mc.level == null) return;
        if (ctrlOn) applyCtrl(mc, mc.player);
        else if (flyFollow || flyLanding) applyFlyKeys(mc); // im Flug: die Tasten auch hier halten
    }

    private static void resetWorker() {
        releaseCtrl(Minecraft.getInstance());
        hostName = "";
        jumpNow = false;
        loopJump = false;
        pendingJoin = null;
        tpaLine = null;
        tpaIn = 0;
        endTpaHold();
        tpaResultAt = 0L;
        followMode = false;
        stopFollowWalk(Minecraft.getInstance()); // Swarm aus: nicht weiter hinterherlaufen
        if (flyFollow || flyLanding) setFlyKeys(Minecraft.getInstance(), false, false, false);
        flyFollow = false;
        flyLanding = false;
        flyOwn = false; // Flight bleibt an, falls er gerade in der Luft ist (sonst faellt er)
        if (lootOn) Pickup.Loot.stop(Minecraft.getInstance());
        lootOn = false;
        yieldOn = false;
    }

    private static Map<String, Keybinds.Action> actions() {
        if (Keybinds.ACTIONS.isEmpty()) TestScreen.registerActions();
        return Keybinds.ACTIONS;
    }

    // ---------- Host ----------

    private static void hostTick(Minecraft mc) {
        for (String n; (n = SwarmNet.TPA_ASKS.poll()) != null;) expectTpa(n);
        boolean fresh = SwarmNet.takeNewWorker();
        if (fresh) {
            announceHost(mc);
            SwarmNet.broadcast(smoothLine()); // neue Bots bewegen sich gleich so wie eingestellt
            SwarmNet.broadcast(crewLine());   // und kennen gleich alle eigenen Accounts
            SwarmNet.broadcast(packLine());   // und wissen, ob sie das Ressourcenpaket laden
            SwarmNet.broadcast(perfLine());   // und wie sparsam sie sein sollen
            SwarmNet.broadcast(collectLine()); // und ob sie nach dem Tod ihre Sachen holen
        }
        if (fresh && jumpLoop) SwarmNet.broadcast("JUMPLOOP on"); // neue Worker springen gleich mit
        if (ticks % 20 == 0) {
            reportBots(mc);
            autoJoin(mc);
            // eigene Accounts merken und allen Bots sagen (auch nach einem Neustart sofort bekannt)
            List<String> mine = new java.util.ArrayList<>(SwarmNet.workerNames());
            mine.add(mc.getUser().getName());
            if (Bots.addCrew(mine)) {
                TestConfig.save();
                SwarmNet.broadcast(crewLine());
            }
        }
        if (MiscMods.swarmMirror) {
            for (var e : actions().entrySet()) {
                String name = e.getKey();
                var state = e.getValue().state();
                // Swarm/Bots nie, "Zu Koordinaten" auch nicht (jeder Bot haette ein anderes altes Ziel)
                if (state == null || name.equals("Swarm") || name.equals("Bots") || name.equals("Zu Koordinaten")) continue;
                if (Bots.farming && java.util.Arrays.asList(FARMS).contains(name)) continue; // Bots farmen gerade
                boolean now = state.getAsBoolean();
                Boolean before = lastStates.put(name, now);
                // Aenderungen sofort weitergeben; neue Worker bekommen einmal den ganzen Stand
                if (fresh || (before != null && before != now)) {
                    SwarmNet.broadcast("MODULE " + (now ? "on" : "off") + " " + name);
                }
            }
        } else {
            lastStates.clear();
        }
        boolean fly = Bots.followFly;
        if (MiscMods.swarmFollow && !Bots.remote && ticks % (fly ? 5 : 20) == 0) {
            BlockPos p = mc.player.blockPosition();
            if (lastFollow == null || lastFollow.distManhattan(p) > (fly ? 1 : 2) || fresh || fly != lastFollowFly) {
                lastFollow = p;
                lastFollowFly = fly;
                // "f" = vom Folgen: leise und ohne Anhalten, "F" = hinterherfliegen
                String line = gotoLine(mc, p) + (fly ? " F" : " f");
                List<String> who = Bots.followers(SwarmNet.workerNames());
                if (who == null) {
                    SwarmNet.broadcast(line);
                } else {
                    for (String n : who) SwarmNet.broadcast(to(n, line));
                }
            }
        }
        // eigene Position fuer Bots, die zu Fuss zum Abgeben kommen (Server ohne TPA)
        if (ticks % 40 == 0 && SwarmNet.workerCount() > 0) {
            BlockPos hp = mc.player.blockPosition();
            SwarmNet.broadcast("HOSTPOS " + hp.getX() + " " + hp.getY() + " " + hp.getZ() + " " + dimOf(mc) + " "
                    + serverOf(mc));
        }
        // TPA der Worker annehmen (in onChat erkannt), eine nach der anderen
        String bot = acceptTick();
        if (bot != null) {
            MiscMods.sendChat(mc, fill(template(MiscMods.swarmAcceptCmd, "/tpaccept"), mc.getUser().getName(), bot));
        }
        Bots.warnTick(mc);
        if (Bots.remote) remoteTick(mc);
    }

    // ---------- Fernsteuerung: die Bots machen nach, was der Host tut ----------

    private static String lastCtrl = "";
    private static int ctrlBeat;

    /**
     * Host: eigene Bewegung weitergeben ("CTRL vhlrjsxau yaw pitch": vor, zurueck, links, rechts, springen,
     * schleichen, sprinten, schlagen, benutzen). Bei jeder Aenderung und sonst alle 5 Ticks (die Bots lassen
     * los, wenn 1,5 Sekunden nichts kommt). Im Menue oder Chat stehen die Bots.
     */
    private static void remoteTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null) return;
        var o = mc.options;
        boolean free = mc.gui.screen() == null;
        boolean clicks = free && Bots.remoteClicks;
        String line = ctrlLine(free && o.keyUp.isDown(), free && o.keyDown.isDown(), free && o.keyLeft.isDown(),
                free && o.keyRight.isDown(), free && o.keyJump.isDown(), free && o.keyShift.isDown(),
                free && p.isSprinting(), clicks && o.keyAttack.isDown(), clicks && o.keyUse.isDown(),
                p.getYRot(), p.getXRot());
        if (line.equals(lastCtrl) && ++ctrlBeat < 5) return;
        ctrlBeat = 0;
        lastCtrl = line;
        SwarmNet.broadcast(to(Bots.remoteTarget, line));
    }

    /** Eine Steuerzeile bauen (Blickrichtung auf eine Nachkommastelle). */
    static String ctrlLine(boolean fwd, boolean back, boolean left, boolean right, boolean jump, boolean sneak,
            boolean sprint, boolean attack, boolean use, float yaw, float pitch) {
        boolean[] k = {fwd, back, left, right, jump, sneak, sprint, attack, use};
        StringBuilder sb = new StringBuilder("CTRL ");
        for (boolean b : k) sb.append(b ? '1' : '0');
        float y = yaw % 360f;
        if (y > 180f) y -= 360f;
        if (y < -180f) y += 360f;
        return sb.append(' ').append(String.format(Locale.ROOT, "%.1f %.1f", y, pitch)).toString();
    }

    /** Fernsteuerung aus: die Bots lassen alle Tasten los. */
    static void remoteOff() {
        lastCtrl = "";
        ctrlBeat = 0;
        if (SwarmNet.hosting()) SwarmNet.broadcast("CTRL off");
    }

    /** Host: im Chat melden, welche Bots neu da oder weg sind. */
    private static void reportBots(Minecraft mc) {
        Set<String> now = new java.util.LinkedHashSet<>(SwarmNet.workerNames());
        if (Bots.announce && mc.player != null) {
            for (String n : now) {
                if (!lastBots.contains(n)) {
                    mc.player.sendSystemMessage(Lang.literal("\u00a7a1912: " + Lang.t("Bot ist da:") + " " + n
                            + " \u00a77(" + now.size() + ")"));
                }
            }
            for (String n : lastBots) {
                if (!now.contains(n)) {
                    mc.player.sendSystemMessage(Lang.literal("\u00a7c1912: " + Lang.t("Bot ist weg:") + " " + n
                            + " \u00a77(" + now.size() + ")"));
                }
            }
        }
        lastBots.clear();
        lastBots.addAll(now);
    }

    /** Alle Bots loggen sich vom Server aus (bleiben aber verbunden und koennen wieder geschickt werden). */
    static String leaveAll() {
        return leave(null);
    }

    /** Farm-Module, die die Bots laufen lassen koennen (Namen wie im Menue). */
    static final String[] FARMS = {"Rohstoff-Farm", "Tunnel Miner", "Debris Miner", "Baum-F\u00e4ller", "Auto Farm"};

    static String farmName(int kind) {
        return FARMS[Math.max(0, Math.min(FARMS.length - 1, kind))];
    }

    /**
     * Bots farmen lassen (only = null: alle). Bei der Rohstoff-Farm bekommen sie deine Blockauswahl ("Bloecke
     * suchen") und die Befehle aus dem Bots-Menue, die anderen Farmen laufen mit den Einstellungen des Bots.
     */
    static String farmStart(String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        if (SwarmNet.workerCount() == 0) return "Keine Bots verbunden";
        String name = farmName(Bots.farmKind);
        if (name.equals("Rohstoff-Farm") && Bots.farmTravel == 1 && Bots.farmUnload == 0 && Bots.farmStoreDim.isEmpty()) {
            return "Erst den Lager-Platz eintragen („Hier“ an den Kisten)";
        }
        if (name.equals("Rohstoff-Farm")) {
            // eigene Auswahl fuer die Bots, sonst wie die eigene Rohstoff-Farm
            boolean own = !Bots.farmBlocks.isEmpty();
            java.util.Set<net.minecraft.world.level.block.Block> blocks = own ? Bots.farmBlocks : KiesFarm.farmBlocks;
            List<String> lines = farmLines(ids(blocks, net.minecraft.core.registries.BuiltInRegistries.BLOCK),
                    ids(own ? botItems(blocks) : KiesFarm.depositItems,
                            net.minecraft.core.registries.BuiltInRegistries.ITEM),
                    Bots.farmToStorage, Bots.farmToFarm, new int[] {KiesFarm.cmdDelay, KiesFarm.tpWait,
                        KiesFarm.chestRange, KiesFarm.stuckSeconds, KiesFarm.clickPause},
                    new boolean[] {KiesFarm.keepOne, KiesFarm.throwFlint, KiesFarm.rememberFull, KiesFarm.countStorage});
            lines.add("FARMCFG unload " + Math.floorMod(Bots.farmUnload, 2));
            lines.add("FARMCFG travel " + Math.floorMod(Bots.farmTravel, 2));
            lines.add("FARMCFG store " + (Bots.farmStoreDim.isEmpty() ? "-" : Bots.farmStoreX + " " + Bots.farmStoreY
                    + " " + Bots.farmStoreZ + " " + Bots.farmStoreDim));
            lines.add("FARMCFG tpa " + enc(template(MiscMods.swarmTpaCmd, "/tpa")));
            if (Bots.farmWhat == 1) {
                String err = Bots.areaError();
                if (err != null) return err;
                lines.add("FARMCFG mode 1");
                lines.add("FARMCFG area " + Bots.areaX1 + " " + Bots.areaY1 + " " + Bots.areaZ1 + " " + Bots.areaX2
                        + " " + Bots.areaY2 + " " + Bots.areaZ2);
                lines.add("FARMCFG topdown " + (TestClient.areaTopDown ? "1" : "0"));
            }
            for (String l : lines) send(to(only, l));
            if (Bots.farmWhat == 1) {
                // jeder Bot bekommt seinen eigenen Streifen des Bereichs
                List<String> names = SwarmNet.workerNames();
                for (int i = 0; i < names.size(); i++) {
                    if (only == null || only.equals(names.get(i))) {
                        send(to(names.get(i), "FARMCFG share " + i + " " + names.size()));
                    }
                }
            }
        }
        send(to(only, "MODULE on " + name));
        Bots.farming = true;
        return null;
    }

    /** Farmen stoppen: alle Farm-Module aus (only = null: bei allen Bots). */
    static String farmStop(String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        for (String f : FARMS) send(to(only, "MODULE off " + f));
        if (only == null) Bots.farming = false;
        return null;
    }

    /** Was die Bots abgeben: die Bloecke selbst und, was du davon schon abgebaut hast (z.B. Bruchstein bei Stein). */
    static java.util.Set<net.minecraft.world.item.Item> botItems(java.util.Collection<net.minecraft.world.level.block.Block> blocks) {
        java.util.Set<net.minecraft.world.item.Item> out = new java.util.LinkedHashSet<>();
        for (var b : blocks) {
            var it = b.asItem();
            if (it != net.minecraft.world.item.Items.AIR) out.add(it);
            var m = KiesFarm.mainItem(b);
            if (m != null && m != net.minecraft.world.item.Items.AIR) out.add(m);
        }
        return out;
    }

    private static <T> List<String> ids(java.util.Collection<T> values, net.minecraft.core.Registry<T> registry) {
        List<String> out = new java.util.ArrayList<>();
        for (T v : values) {
            var id = registry.getKey(v);
            if (id != null) out.add(id.toString());
        }
        return out;
    }

    /** Ganzzahl-Einstellungen der Rohstoff-Farm, die mitgehen (Reihenfolge wie in farmLines), mit erlaubtem Bereich. */
    static final String[] FARM_INTS = {"cmdDelay", "tpWait", "chestRange", "stuckSeconds", "clickPause"};
    static final int[][] FARM_INT_RANGE = {{0, 60}, {1, 600}, {1, 64}, {5, 3600}, {0, 200}};
    static final String[] FARM_BOOLS = {"keepOne", "throwFlint", "rememberFull", "countStorage"};

    /**
     * Steuerzeilen fuer die Rohstoff-Farm der Bots ("FARMCFG schluessel wert"). Lange Listen werden auf mehrere
     * Zeilen verteilt ("blocks" setzt neu, "blocks+" haengt an), damit keine Zeile zu lang wird.
     */
    static List<String> farmLines(List<String> blocks, List<String> items, String toStorage, String toFarm,
            int[] ints, boolean[] bools) {
        List<String> out = new java.util.ArrayList<>();
        out.add("FARMCFG mode 0");
        listLines(out, "blocks", blocks);
        listLines(out, "items", items);
        out.add("FARMCFG storage " + enc(toStorage == null ? "" : toStorage));
        out.add("FARMCFG back " + enc(toFarm == null ? "" : toFarm));
        for (int i = 0; i < FARM_INTS.length && i < ints.length; i++) out.add("FARMCFG " + FARM_INTS[i] + " " + ints[i]);
        for (int i = 0; i < FARM_BOOLS.length && i < bools.length; i++) {
            out.add("FARMCFG " + FARM_BOOLS[i] + " " + (bools[i] ? "1" : "0"));
        }
        return out;
    }

    private static void listLines(List<String> out, String key, List<String> ids) {
        StringBuilder part = new StringBuilder();
        boolean first = true;
        for (String id : ids) {
            if (part.length() > 0 && part.length() + id.length() + 1 > 400) {
                out.add("FARMCFG " + key + (first ? " " : "+ ") + part);
                first = false;
                part.setLength(0);
            }
            if (part.length() > 0) part.append(',');
            part.append(id);
        }
        if (part.length() > 0 || first) out.add("FARMCFG " + key + (first ? " " : "+ ") + part);
    }

    /** Ausloggen: alle (only = null) oder ein Bot. */
    static String leave(String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        if (only == null) joinQueue.clear();
        else joinQueue.keySet().removeIf(only::equalsIgnoreCase); // nicht gleich wieder hinschicken
        Bots.expectGone(only);
        send(to(only, "LEAVE"));
        return null;
    }

    /** Alle Bot-Spiele werden beendet. */
    static String quitAll() {
        String err = quitCheck();
        if (err != null) return err;
        Bots.expectGone(null);
        send("QUIT");
        return null;
    }

    /** Kann "Alle Bot-Spiele beenden" gerade etwas tun? null = ja, sonst der Grund. */
    static String quitCheck() {
        if (!MiscMods.swarm) return "Erst „Bots“ einschalten";
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        if (SwarmNet.workerCount() == 0) return "Keine Bots verbunden";
        return null;
    }

    /** Knopf: alle Worker laufen zur aktuellen Position des Hosts. */
    static String callAll(Minecraft mc) {
        return call(mc, null);
    }

    /** Zu mir laufen: alle (only = null) oder ein Bot. */
    static String call(Minecraft mc, String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        if (mc.player == null) return "Nicht im Spiel";
        send(to(only, gotoLine(mc, mc.player.blockPosition())));
        return null;
    }

    static String stopAll() {
        return stop(null);
    }

    /** Anhalten: alle (only = null) oder ein Bot. */
    static String stop(String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        send(to(only, "STOP"));
        return null;
    }

    static String sayAll() {
        return say(null);
    }

    /** Nachricht oder Befehl senden: alle (only = null) oder ein Bot. */
    static String say(String only) {
        return sayText(only, MiscMods.swarmMessage);
    }

    /** Diesen Text senden lassen (Schnellbefehle); {main} und {bot} setzt jeder Bot selbst ein. */
    static String sayText(String only, String text) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        if (text == null || text.isBlank()) return "Erst eine Nachricht eintragen";
        send(to(only, "SAY " + text.replace('\r', ' ').replace('\n', ' ').strip()));
        return null;
    }

    /** Alle Worker springen einmal - gleichzeitig. */
    static String jumpAll() {
        return jump(null);
    }

    /** Einmal springen: alle (only = null) oder ein Bot. */
    static String jump(String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        send(to(only, "JUMP"));
        return null;
    }

    /** Spiel beenden: alle (only = null, mit den Pruefungen von quitAll) oder ein Bot. */
    static String quit(String only) {
        return only == null ? quitAll() : quitOne(only);
    }

    /** Auf den Server: alle (only = null) oder ein Bot. */
    static String joinTo(Minecraft mc, String only) {
        return join(mc, only);
    }

    /** TPA zu mir: alle (only = null) oder ein Bot. */
    static String tpaTo(Minecraft mc, String only) {
        return tpa(mc, only);
    }

    static boolean jumpLoop() {
        return jumpLoop;
    }

    /** Dauerspringen der Worker an oder aus. */
    static String jumpLoopSet(boolean on) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        jumpLoop = on;
        send("JUMPLOOP " + (on ? "on" : "off"));
        return null;
    }

    /** Alle Worker betreten einen Server: die eingetragene Adresse, sonst den Server, auf dem der Host gerade ist. */
    static String joinAll(Minecraft mc) {
        return join(mc, null);
    }

    /** Nur dieser eine Bot betritt den Server. */
    static String joinOne(Minecraft mc, String name) {
        return join(mc, name);
    }

    private static String join(Minecraft mc, String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        String addr = joinTarget(mc);
        if (addr == null) {
            boolean typed = MiscMods.swarmJoin != null && !MiscMods.swarmJoin.isBlank();
            return typed ? "Server-Adresse ungültig" : "Erst eine Server-Adresse eintragen";
        }
        if (only != null) {
            queueJoin(only, addr);
            return null;
        }
        int added = 0;
        for (String n : SwarmNet.workerNames()) {
            BotState st = state(n);
            if (st != null && st.online() && sameServer(addr, st.server())) continue; // schon dort
            queueJoin(n, addr);
            added++;
        }
        return added == 0 ? "Alle Bots sind schon dort" : null;
    }

    // ---------- nacheinander auf den Server (sonst wirft der Server sie wegen zu vieler Verbindungen raus) ----------

    private static final Map<String, String> joinQueue = new java.util.LinkedHashMap<>(); // Bot -> Server
    private static long lastJoinAt;                  // wann zuletzt jemand von diesem PC einen Server betreten hat
    private static boolean hostWasIn;

    /** Bot in die Warteschlange stellen (schon drin: neue Adresse, Platz bleibt). */
    static void queueJoin(String name, String addr) {
        joinQueue.put(name, addr);
    }

    /** Platz in der Warteschlange (1 = als Naechstes), 0 = wartet nicht. */
    static int queuePos(String name) {
        int i = 1;
        for (String n : joinQueue.keySet()) {
            if (n.equalsIgnoreCase(name)) return i;
            i++;
        }
        return 0;
    }

    static int queued() {
        return joinQueue.size();
    }

    /**
     * Wer ist jetzt dran? Nimmt Bots heraus, die nicht mehr verbunden sind. null = keiner (leer, oder seit dem letzten
     * Betreten sind noch keine gapSec Sekunden vergangen).
     */
    static String nextJoin(Map<String, String> queue, List<String> connected, long now, long last, int gapSec) {
        queue.keySet().removeIf(n -> connected.stream().noneMatch(n::equalsIgnoreCase));
        if (queue.isEmpty() || now - last < Math.max(0, gapSec) * 1000L) return null;
        return queue.keySet().iterator().next();
    }

    private static void joinQueueTick(Minecraft mc) {
        long now = System.currentTimeMillis();
        boolean in = mc.player != null && mc.level != null;
        if (in && !hostWasIn) lastJoinAt = now; // das eigene Betreten zaehlt mit
        hostWasIn = in;
        if (joinQueue.isEmpty()) return;
        String n = nextJoin(joinQueue, SwarmNet.workerNames(), now, lastJoinAt, Bots.joinGap);
        if (n == null) return;
        Bots.expectGone(n); // Serverwechsel: kurz getrennt
        send(to(n, "JOIN " + joinQueue.remove(n)));
        lastJoinAt = now;
    }

    /** "PERF b r": Bild aus, solange das Fenster hinten ist (b), und RAM sparen (r), je 1 oder 0. */
    static String perfLine() {
        return "PERF " + (Bots.hideView ? 1 : 0) + " " + (Bots.ramSaver ? 1 : 0);
    }

    static void sendPerf() {
        if (SwarmNet.hosting()) send(perfLine());
    }

    /** "COLLECT 1": Bots holen nach dem Tod ihre Sachen (0 = nicht). */
    static String collectLine() {
        return "COLLECT " + (Bots.collectAfterDeath ? 1 : 0);
    }

    static void sendCollect() {
        if (SwarmNet.hosting()) send(collectLine());
    }

    /** Worker: Einstellung vom Hauptaccount uebernehmen. */
    static void applyCollect(String rest) {
        String v = rest.trim();
        if (!v.equals("0") && !v.equals("1")) return;
        if (Bots.collectAfterDeath == v.equals("1")) return;
        Bots.collectAfterDeath = v.equals("1");
        TestConfig.save();
    }

    /** Worker: Einstellung vom Hauptaccount uebernehmen. */
    static void applyPerf(String rest) {
        String[] a = rest.trim().split(" ");
        if (a.length != 2 || !a[0].matches("[01]") || !a[1].matches("[01]")) return;
        boolean v = a[0].equals("1");
        boolean r = a[1].equals("1");
        if (v == Bots.hideView && r == Bots.ramSaver) return;
        Bots.hideView = v;
        Bots.ramSaver = r;
        TestConfig.save();
    }

    /** "PACK n": wie die Bots das Ressourcenpaket des Servers behandeln (Bots.packMode). */
    static String packLine() {
        return "PACK " + Math.max(0, Math.min(2, Bots.packMode));
    }

    /** Host: geaenderte Einstellung gleich an alle Bots. */
    static void sendPack() {
        if (SwarmNet.hosting()) send(packLine());
    }

    /** Worker: Einstellung vom Hauptaccount uebernehmen (und speichern). */
    private static void applyPack(String rest) {
        Integer v = clampedInt(rest, 0, 2);
        if (v == null || v == Bots.packMode) return;
        Bots.packMode = v;
        TestConfig.save();
    }

    /** Ziel fuer "auf den Server": die eingetragene Adresse, sonst der Server, auf dem der Host ist (null = keins). */
    static String joinTarget(Minecraft mc) {
        String addr = MiscMods.swarmJoin == null ? "" : MiscMods.swarmJoin.strip();
        if (addr.isEmpty()) addr = serverOf(mc); // "-" (kein Server) ist keine gueltige Adresse
        return addr.matches(ADDR) ? addr : null;
    }

    /** Nur dieses eine Bot-Spiel beenden. */
    static String quitOne(String name) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        Bots.expectGone(name);
        send(to(name, "QUIT"));
        return null;
    }

    /** "CREW a,b,c": alle eigenen Accounts (Hauptaccount und Bots) fuer die Bots. */
    static String crewLine() {
        return "CREW " + String.join(",", Bots.crewList());
    }

    /** Worker: eigene Accounts vom Hauptaccount uebernehmen (und merken). */
    private static void applyCrew(String rest) {
        if (Bots.addCrew(java.util.Arrays.asList(rest.trim().split(",")))) TestConfig.save();
    }

    /** "SMOOTH an tempo": weiche Bewegungen der Bots vom Hauptaccount aus. */
    static String smoothLine() {
        return "SMOOTH " + (Bots.smoothMoves ? "1" : "0") + " " + Math.max(3, Math.min(180, Bots.smoothSpeed));
    }

    /** Host: geaenderte Einstellung gleich an alle Bots. */
    static void sendSmooth() {
        if (SwarmNet.hosting()) send(smoothLine());
    }

    /** "1 12" lesen: {an (0/1), Tempo}; null = kaputt. */
    static int[] parseSmooth(String rest) {
        String[] a = rest.trim().split(" ");
        if (a.length != 2 || !(a[0].equals("0") || a[0].equals("1"))) return null;
        Integer speed = clampedInt(a[1], 3, 180);
        return speed == null ? null : new int[] {a[0].equals("1") ? 1 : 0, speed};
    }

    /** Worker: weiche Bewegungen uebernehmen (und speichern). */
    private static void applySmooth(String rest) {
        int[] v = parseSmooth(rest);
        if (v == null) return;
        if (Bots.smoothMoves == (v[0] == 1) && Bots.smoothSpeed == v[1]) return;
        Bots.smoothMoves = v[0] == 1;
        Bots.smoothSpeed = v[1];
        TestConfig.save();
    }

    /** Beim Einschalten von "Folgen": gleich die aktuelle Position schicken, nicht erst nach 2 Bloecken. */
    static void followNow() {
        lastFollow = null;
    }

    /** Befehl fuer alle (only = null) oder nur fuer einen Bot ("@Name BEFEHL"). */
    private static String to(String only, String line) {
        return only == null ? line : "@" + only + " " + line;
    }

    /** Alle Worker schicken dem Host eine TPA - nacheinander; der Host nimmt sie auf Wunsch selbst an. */
    static String tpaAll(Minecraft mc) {
        return tpa(mc, null);
    }

    /** Nur dieser eine Bot schickt dem Host eine TPA. */
    static String tpaOne(Minecraft mc, String name) {
        return tpa(mc, name);
    }

    private static String tpa(Minecraft mc, String only) {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        if (mc.player == null) return "Nicht im Spiel";
        String me = mc.getUser().getName();
        if (!SwarmNet.validName(me)) return "Eigener Name unbekannt";
        List<String> names = only == null ? SwarmNet.workerNames() : List.of(only);
        if (names.isEmpty()) return "Keine Worker verbunden";
        String cmd = enc(template(MiscMods.swarmTpaCmd, "/tpa"));
        // "auto": der Host nimmt selbst an, dann fragen die Bots ohne Teleport nach einer Weile nochmal
        send(to(only, "TPA " + cmd + " " + me + " " + String.join(",", names)
                + (MiscMods.swarmAutoAccept ? " auto" : "")));
        expectAll(names, System.currentTimeMillis());
        return null;
    }

    /** Diese Bots schicken gleich eine TPA: so lange annehmen, bis alle durch sind (eine laufende Runde bleibt). */
    static void expectAll(List<String> names, long now) {
        if (now > acceptUntil) acceptNames.clear();
        for (String n : names) acceptNames.add(n.toLowerCase(Locale.ROOT));
        acceptUntil = Math.max(acceptUntil, now + 20_000L + names.size() * TPA_GAP_TICKS * 50L);
    }

    /** Wird die TPA dieses Bots gerade erwartet? */
    static boolean expecting(String name, long now) {
        return name != null && now <= acceptUntil && acceptNames.contains(name.toLowerCase(Locale.ROOT));
    }

    /** Ein Bot kommt zum Abgeben (Rohstoff-Farm "Zu mir") oder fragt nochmal: seine TPA 30 Sekunden lang annehmen. */
    static void expectTpa(String name) {
        if (!SwarmNet.validName(name)) return;
        long now = System.currentTimeMillis();
        if (now > acceptUntil) acceptNames.clear();
        acceptNames.add(name.toLowerCase(Locale.ROOT));
        acceptUntil = Math.max(acceptUntil, now + 30_000L);
    }

    /**
     * Host: eingehende TPA eines Workers erkennen und annehmen (nur kurz nach "TPA zu mir" und nur von den Workern).
     * Kommen mehrere schnell hintereinander, werden alle nacheinander angenommen. Blendet nichts aus.
     */
    static boolean onChat(String raw) {
        if (!MiscMods.swarm || !MiscMods.swarmAutoAccept || !SwarmNet.hosting() || raw == null) return false;
        String n = tpaFrom(raw, acceptNames, System.currentTimeMillis() > acceptUntil);
        if (n == null) return false;
        acceptNames.remove(n); // jeden Worker nur einmal (fragt er nochmal, meldet er das vorher)
        String bot = n;
        for (String w : SwarmNet.workerNames()) {
            if (w.equalsIgnoreCase(n)) bot = w; // richtige Schreibweise
        }
        TpaConfirm.arm(); // manche Server zeigen beim Empfaenger ein Menue zum Annehmen
        queueAccept(bot);
        return false;
    }

    /** Welcher erwartete Bot (Namen klein geschrieben) in dieser Chatzeile eine TPA schickt; null = keiner. */
    static String tpaFrom(String raw, Set<String> names, boolean expired) {
        if (raw == null || expired || names.isEmpty()) return null;
        String low = raw.toLowerCase(Locale.ROOT);
        if (!low.contains("tpa") && !low.contains("teleport")) return null;
        if (low.contains("here")) return null; // "tpahere" zieht den Host weg: nie automatisch
        String best = null;
        for (String n : names) {
            if (low.contains(n) && (best == null || n.length() > best.length())) best = n; // laengster Name gewinnt
        }
        return best;
    }

    /** Host: eine erkannte TPA zum Annehmen vormerken (kurz warten, damit der Server sie sicher hat). */
    static void queueAccept(String bot) {
        acceptQueue.add(bot);
        if (acceptIn <= 0) acceptIn = 3;
    }

    /** Host, jeden Tick: wessen TPA jetzt angenommen wird (null = gerade keine). */
    static String acceptTick() {
        if (acceptIn <= 0 || --acceptIn > 0) return null;
        String bot = acceptQueue.poll();
        if (!acceptQueue.isEmpty()) acceptIn = ACCEPT_GAP_TICKS;
        return bot;
    }

    /** Host: dieser Bot (null = alle) hoert auf zu folgen und bleibt sofort stehen. */
    static void unfollow(String only) {
        if (SwarmNet.hosting()) send(to(only, "UNFOLLOW"));
    }

    /**
     * Frei einstellbarer Befehl: eine Zeile mit Schraegstrich vorne, hoechstens 200 Zeichen; leer = der Standard.
     * Platzhalter siehe {@link #fill}.
     */
    static String template(String raw, String def) {
        String c = raw == null ? "" : raw.replace('\r', ' ').replace('\n', ' ').strip();
        if (c.isEmpty()) return def;
        if (!c.startsWith("/")) c = "/" + c;
        return c.length() > 200 ? c.substring(0, 200) : c;
    }

    /** Platzhalter einsetzen: {main} = Hauptaccount, {bot} = Name des Bots. */
    static String fill(String text, String main, String bot) {
        return text.replace("{main}", main == null ? "" : main).replace("{bot}", bot == null ? "" : bot);
    }

    /** TPA-Zeile, die ein Bot schickt: mit {main} genau so, sonst wie frueher "/tpa Hauptaccount". */
    static String tpaChat(String template, String main, String bot) {
        String t = template(template, "/tpa");
        return t.contains("{main}") ? fill(t, main, bot) : fill(t, main, bot) + " " + main;
    }

    /** Text fuer eine Steuerzeile verpacken (Leerzeichen, ; und Umlaute bleiben erhalten). */
    static String enc(String s) {
        return java.net.URLEncoder.encode(s == null ? "" : s, java.nio.charset.StandardCharsets.UTF_8);
    }

    static String dec(String s) {
        try {
            return java.net.URLDecoder.decode(s, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** "GOTO x y z welt server": Worker in einer anderen Welt oder auf einem anderen Server laufen nicht los. */
    private static String gotoLine(Minecraft mc, BlockPos p) {
        return "GOTO " + p.getX() + " " + p.getY() + " " + p.getZ() + " " + dimOf(mc) + " " + serverOf(mc);
    }

    /** Welt dieses Spiels (overworld, the_nether, the_end, ...). */
    static String dimOf(Minecraft mc) {
        String d = mc.level == null ? "" : mc.level.dimension().identifier().getPath();
        return d.matches("[a-z0-9_./-]{1,40}") ? d : "other";
    }

    /** Server, auf dem dieses Spiel gerade ist ("-" = keiner). */
    static String serverOf(Minecraft mc) {
        ServerData cur = mc.getCurrentServer();
        String ip = cur == null || cur.ip == null ? "" : cur.ip.strip();
        return ip.matches(ADDR) ? ip : "-";
    }

    /** Derselbe Server? Gross/klein und der Standard-Port :25565 zaehlen nicht. */
    static boolean sameServer(String a, String b) {
        return norm(a).equals(norm(b));
    }

    private static String norm(String s) {
        String t = s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
        if (t.endsWith(":25565")) t = t.substring(0, t.length() - 6);
        if (t.endsWith(".")) t = t.substring(0, t.length() - 1);
        return t;
    }

    // ---------- Rohstoff-Farm der Bots (Worker) ----------

    /** Eine Farm-Einstellung vom Host uebernehmen; Unbekanntes und Kaputtes wird ignoriert. */
    static void applyFarmCfg(String key, String value) {
        switch (key) {
            case "mode" -> KiesFarm.mode = value.equals("1") ? KiesFarm.AREA : KiesFarm.BLOCKS; // 1 = Bereich
            case "area" -> applyArea(value);
            case "topdown" -> {
                if (value.equals("0") || value.equals("1")) TestClient.areaTopDown = value.equals("1");
            }
            case "share" -> applyShare(value);
            case "blocks", "blocks+" -> applyIds(value, net.minecraft.core.registries.BuiltInRegistries.BLOCK,
                    KiesFarm.farmBlocks, key.equals("blocks"));
            case "items", "items+" -> applyIds(value, net.minecraft.core.registries.BuiltInRegistries.ITEM,
                    KiesFarm.depositItems, key.equals("items"));
            case "storage" -> {
                String v = cleanCmds(dec(value));
                if (v != null) KiesFarm.toStorage = v;
            }
            case "back" -> {
                String v = cleanCmds(dec(value));
                if (v != null) KiesFarm.toFarm = v;
            }
            case "unload" -> {
                if (value.equals("0") || value.equals("1")) {
                    KiesFarm.unload = value.equals("1") ? KiesFarm.UNLOAD_DROP : KiesFarm.UNLOAD_STORAGE;
                }
            }
            case "travel" -> {
                if (value.equals("0") || value.equals("1")) KiesFarm.travel = value.equals("1") ? 1 : 0;
            }
            case "store" -> applyStore(value);
            case "tpa" -> {
                String v = dec(value);
                // ein einziger Befehl (ein ; wuerde ihn in mehrere teilen)
                if (v != null) KiesFarm.dropTpa = template(v.replace(';', ' '), "/tpa");
            }
            default -> applyFarmNumber(key, value);
        }
        farmDirty = true;
    }

    private static boolean farmDirty;

    /** "x1 y1 z1 x2 y2 z2" vom Host: der Bereich, den die Bots abbauen. */
    static void applyArea(String value) {
        String[] v = value.trim().split(" ");
        if (v.length != 6) return;
        int[] n = new int[6];
        try {
            for (int i = 0; i < 6; i++) {
                n[i] = Integer.parseInt(v[i]);
                boolean y = i == 1 || i == 4;
                if (Math.abs(n[i]) > (y ? 4096 : 30_000_000)) return;
            }
        } catch (NumberFormatException e) {
            return;
        }
        TestClient.ax1 = n[0];
        TestClient.ay1 = n[1];
        TestClient.az1 = n[2];
        TestClient.ax2 = n[3];
        TestClient.ay2 = n[4];
        TestClient.az2 = n[5];
    }

    /** "i n" vom Host: dieser Bot ist Nummer i von n und baut zuerst seinen eigenen Streifen ab. */
    static void applyShare(String value) {
        String[] v = value.trim().split(" ");
        if (v.length != 2) return;
        try {
            int i = Integer.parseInt(v[0]);
            int n = Integer.parseInt(v[1]);
            if (n < 1 || n > 64 || i < 0 || i >= n) return;
            TestClient.shareIndex = i;
            TestClient.shareCount = n;
        } catch (NumberFormatException e) {
            // kaputte Zeile: nichts aendern
        }
    }

    /** "x y z welt" vom Host (oder "-" = kein Lager-Platz): dorthin laufen die Bots zum Einlagern. */
    static void applyStore(String value) {
        if (value == null || value.equals("-")) {
            KiesFarm.storeDim = "";
            return;
        }
        String[] v = value.trim().split(" ");
        if (v.length != 4 || !v[3].matches("[a-z0-9_.:/-]{1,60}")) return;
        try {
            int x = Integer.parseInt(v[0]);
            int y = Integer.parseInt(v[1]);
            int z = Integer.parseInt(v[2]);
            if (Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000 || Math.abs(y) > 4096) return;
            KiesFarm.storeX = x;
            KiesFarm.storeY = y;
            KiesFarm.storeZ = z;
            KiesFarm.storeDim = v[3];
        } catch (NumberFormatException e) {
            // kaputte Zeile: nichts aendern
        }
    }

    private static void applyFarmNumber(String key, String value) {
        for (int i = 0; i < FARM_INTS.length; i++) {
            if (!FARM_INTS[i].equals(key)) continue;
            Integer v = clampedInt(value, FARM_INT_RANGE[i][0], FARM_INT_RANGE[i][1]);
            if (v == null) return;
            switch (i) {
                case 0 -> KiesFarm.cmdDelay = v;
                case 1 -> KiesFarm.tpWait = v;
                case 2 -> KiesFarm.chestRange = v;
                case 3 -> KiesFarm.stuckSeconds = v;
                default -> KiesFarm.clickPause = v;
            }
            return;
        }
        for (int i = 0; i < FARM_BOOLS.length; i++) {
            if (!FARM_BOOLS[i].equals(key) || !(value.equals("0") || value.equals("1"))) continue;
            boolean b = value.equals("1");
            switch (i) {
                case 0 -> KiesFarm.keepOne = b;
                case 1 -> KiesFarm.throwFlint = b;
                case 2 -> KiesFarm.rememberFull = b;
                default -> KiesFarm.countStorage = b;
            }
            return;
        }
    }

    /** Zahl im erlaubten Bereich (sonst null). */
    static Integer clampedInt(String value, int min, int max) {
        try {
            int v = Integer.parseInt(value.trim());
            return v < min || v > max ? null : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Befehle fuer die Farm: eine Zeile, hoechstens 512 Zeichen, mindestens ein Befehl mit "/" (sonst null). */
    static String cleanCmds(String raw) {
        if (raw == null) return null;
        String c = raw.replace('\r', ' ').replace('\n', ' ').strip();
        if (c.length() > 512 || !c.startsWith("/")) return null;
        return c;
    }

    private static <T> void applyIds(String value, net.minecraft.core.Registry<T> registry, java.util.Set<T> into,
            boolean reset) {
        java.util.Set<T> got = new java.util.LinkedHashSet<>();
        for (String part : value.split(",")) {
            var id = net.minecraft.resources.Identifier.tryParse(part.trim());
            if (id != null && registry.containsKey(id)) got.add(registry.getValue(id));
        }
        if (reset && got.isEmpty()) return; // nichts Gueltiges: eigene Auswahl behalten
        if (reset) into.clear();
        into.addAll(got);
    }

    /** Worker: nach geaenderten Farm-Einstellungen einmal speichern. */
    private static void saveFarm() {
        if (!farmDirty) return;
        farmDirty = false;
        TestConfig.save();
    }

    /** Laeuft auf diesem Spiel gerade eine der Bot-Farmen? */
    private static boolean farmRunning() {
        for (String f : FARMS) {
            Keybinds.Action a = actions().get(f);
            if (a != null && a.state() != null && a.state().getAsBoolean()) return true;
        }
        return false;
    }

    // ---------- Bot-Zustand (Worker meldet, Host zeigt an) ----------

    /** Zustand eines Bots, wie er ihn selbst meldet. hp in halben Herzen, food 0 bis 20. */
    record BotState(boolean online, int hp, int food, int x, int y, int z, String dim, String server, long time,
            boolean farming, int memUsed, int memTotal, String act, String detail, boolean jumpLoop, String flags,
            long got, int gotSecs) {
    }

    /** Arbeitsspeicher dieses Spiels: "belegt/reserviert" in MB (reserviert = was Windows dafuer hergibt). */
    static String memField() {
        Runtime rt = Runtime.getRuntime();
        long total = rt.totalMemory() >> 20;
        long used = (rt.totalMemory() - rt.freeMemory()) >> 20;
        return used + "/" + total;
    }

    /** "800/2300" lesen: {belegt, reserviert} in MB; null = kaputt. */
    static int[] parseMem(String s) {
        if (s == null || !s.matches("\\d{1,7}/\\d{1,7}")) return null;
        String[] p = s.split("/");
        int used = Integer.parseInt(p[0]);
        int total = Integer.parseInt(p[1]);
        return used > total ? null : new int[] {used, total};
    }

    /** MB als GB mit einer Stelle ("2,3"). */
    static String gb(long mb) {
        return String.format(java.util.Locale.GERMANY, "%.1f", mb / 1024.0);
    }

    /** Worker: dem Host melden, wie es ihm geht ("STATE 1 hp food x y z welt server" oder "STATE 0" im Menue). */
    private static void reportState(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            // "k" = vom Server getrennt (Rauswurf, Verbindung weg): der Hauptaccount warnt
            boolean kicked = mc.gui.screen() instanceof net.minecraft.client.gui.screens.DisconnectedScreen;
            SwarmNet.report("STATE 0 " + memField() + (kicked ? " k" : ""));
            return;
        }
        BlockPos b = p.blockPosition();
        int hp = (int) Math.min(2048, Math.ceil(Math.max(0f, p.getHealth())));
        long now = System.currentTimeMillis();
        String act = actToken(now);
        String detail = activityDetail(mc, activityCode(now), now);
        if (detail.length() > 100) detail = detail.substring(0, 100);
        lastAct = act;
        SwarmNet.report("STATE 1 " + hp + " " + p.getFoodData().getFoodLevel() + " " + b.getX() + " " + b.getY() + " "
                + b.getZ() + " " + dimOf(mc) + " " + serverOf(mc) + " " + (farmRunning() ? "1" : "0") + " "
                + memField() + " " + act + " " + (detail.isEmpty() ? "-" : enc(detail)) + " " + yieldField());
    }

    /** Liest eine Meldung; null = kaputt (dann wird sie ignoriert). */
    static BotState parseState(String raw, long time) {
        if (raw == null) return null;
        String[] a = raw.trim().split(" ");
        if (a[0].equals("0") && a.length <= 3) {
            // im Menue: RAM und "k" = vom Server getrennt
            boolean kick = a.length >= 2 && a[a.length - 1].equals("k");
            if (a.length == 3 && !kick) return null;
            int[] m = a.length >= 2 && !a[1].equals("k") ? parseMem(a[1]) : null;
            return new BotState(false, 0, 0, 0, 0, 0, "", "", time, false, m == null ? -1 : m[0], m == null ? -1 : m[1],
                    "", "", false, kick ? "k" : "", 0L, -1);
        }
        if (a.length < 8 || a.length > 13 || !a[0].equals("1")) return null;
        if (a.length >= 9 && !a[8].equals("0") && !a[8].equals("1")) return null;
        int[] mem = a.length >= 10 ? parseMem(a[9]) : null; // kaputt = unbekannt
        // was er gerade macht: Kennwort (".j" = Dauerspringen an) und ein paar Worte dazu
        String act = "";
        String flags = "";
        if (a.length >= 11) {
            if (!a[10].matches("[a-z_]{1,12}(\\.[a-z]{1,8})?")) return null;
            int dot = a[10].indexOf('.');
            act = dot < 0 ? a[10] : a[10].substring(0, dot);
            // j = springt, t = gerade gestorben, s = steckt fest, v = Lager voll
            flags = dot < 0 ? "" : a[10].substring(dot + 1);
        }
        String detail = "";
        if (a.length >= 12 && !a[11].equals("-")) {
            String d = dec(a[11]);
            detail = d == null ? "" : d.length() > 120 ? d.substring(0, 120) : d;
        }
        // Ausbeute beim Farmen: "Items/Sekunden"
        long got = 0L;
        int gotSecs = -1;
        if (a.length == 13 && !a[12].equals("-")) {
            if (!a[12].matches("\\d{1,9}/\\d{1,8}")) return null;
            int sl = a[12].indexOf('/');
            got = Long.parseLong(a[12].substring(0, sl));
            gotSecs = Integer.parseInt(a[12].substring(sl + 1));
        }
        int[] v = new int[5];
        try {
            for (int i = 0; i < 5; i++) v[i] = Integer.parseInt(a[i + 1]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (v[0] < 0 || v[0] > 2048 || v[1] < 0 || v[1] > 20) return null;
        if (Math.abs(v[2]) > 30_000_000 || Math.abs(v[4]) > 30_000_000 || Math.abs(v[3]) > 4096) return null;
        if (!a[6].matches("[a-z0-9_./-]{1,40}")) return null;
        if (!a[7].equals("-") && !a[7].matches(ADDR)) return null;
        return new BotState(true, v[0], v[1], v[2], v[3], v[4], a[6], a[7].equals("-") ? "" : a[7], time,
                a.length >= 9 && a[8].equals("1"), mem == null ? -1 : mem[0], mem == null ? -1 : mem[1], act, detail,
                flags.indexOf('j') >= 0, flags, got, gotSecs);
    }

    /** Letzter gemeldeter Zustand eines Bots (null = noch keine Meldung). */
    static BotState state(String name) {
        SwarmNet.Report r = SwarmNet.workerReports().get(name);
        return r == null ? null : parseState(r.text(), r.time());
    }

    /** "overworld" -> "Oberwelt", "the_nether" -> "Nether" (andere Welten wie gemeldet). */
    static String worldName(String dim) {
        return switch (dim) {
            case "overworld" -> Lang.t("Oberwelt");
            case "the_nether" -> "Nether";
            case "the_end" -> "End";
            default -> dim;
        };
    }

    /** Eine Zeile fuer die Bot-Liste: Server, Leben, Hunger, Position. */
    static String describe(BotState st, long now) {
        if (st == null) return Lang.t("Noch keine Meldung");
        String late = now - st.time() > 10_000L ? " · " + Lang.t("antwortet nicht") : "";
        String ram = st.memTotal() < 0 ? "" : " · RAM " + gb(st.memUsed()) + "/" + gb(st.memTotal()) + " GB";
        if (!st.online()) return Lang.t("Im Menü, auf keinem Server") + ram + late;
        String srv = st.server().isEmpty() ? Lang.t("Einzelspieler") : st.server();
        String life = st.hp() <= 0 ? Lang.t("Tot")
                : (st.hp() % 2 == 0 ? Integer.toString(st.hp() / 2) : (st.hp() / 2) + ",5") + " ❤";
        String world = worldName(st.dim());
        return srv + " · " + life + " · " + Lang.t("Hunger") + " " + st.food() + "/20 · " + st.x() + " " + st.y() + " "
                + st.z() + " (" + world + ")" + (st.farming() ? " · " + Lang.t("farmt") : "") + ram + late;
    }

    /**
     * Host: neue Bots, die noch auf keinem Server sind, einmal auf den Server schicken (nur die erste Meldung nach dem
     * Verbinden zaehlt - wer danach ausgeloggt wird, bleibt draussen).
     */
    private static void autoJoin(Minecraft mc) {
        String addr = Bots.autoJoin ? joinTarget(mc) : null;
        for (String n : autoJoinNames(SwarmNet.workerNames(), SwarmNet.workerReports(), Bots.autoJoin, addr)) {
            queueJoin(n, addr); // nacheinander, siehe joinQueueTick
        }
    }

    /** Welche Bots jetzt auf den Server sollen. Merkt sich, wessen erste Meldung schon ausgewertet ist. */
    static List<String> autoJoinNames(List<String> names, Map<String, SwarmNet.Report> reports, boolean on,
            String addr) {
        Set<String> connected = new java.util.HashSet<>();
        for (String n : names) connected.add(n.toLowerCase(Locale.ROOT));
        seenBots.retainAll(connected); // wer neu verbindet, zaehlt wieder als neu
        if (on && addr == null) return List.of(); // erst, wenn es ein Ziel gibt (z.B. Host auf einem Server)
        List<String> out = new java.util.ArrayList<>();
        for (var e : reports.entrySet()) {
            BotState st = parseState(e.getValue().text(), e.getValue().time());
            if (st == null || !seenBots.add(e.getKey().toLowerCase(Locale.ROOT))) continue;
            if (on && !st.online()) out.add(e.getKey());
        }
        return out;
    }

    // ---------- Worker ----------

    /**
     * Darf dieser Worker die Zeile ausfuehren? "HOST name" merkt sich den Host. Ist das Spiel ein Bot mit eingetragenem
     * Hauptaccount, gelten nur Befehle von genau diesem Host (ein anderes Spiel, das versehentlich Host ist, wird
     * ignoriert).
     */
    private static boolean accept(String line) {
        if (line.startsWith("HOST ")) {
            String n = line.substring(5).trim();
            if (SwarmNet.validName(n)) hostName = n;
            return false;
        }
        if (!Bots.bot) return true;
        String main = Bots.mainName == null ? "" : Bots.mainName.strip();
        return main.isEmpty() || main.equalsIgnoreCase(hostName);
    }

    /** Name des Hosts, mit dem dieser Worker verbunden ist ("" = noch keiner gemeldet). */
    static String hostName() {
        return hostName;
    }

    private static void workerTick(Minecraft mc) {
        for (int i = 0; i < 20; i++) {
            String line = SwarmNet.INBOX.poll();
            if (line == null) break;
            if (!accept(line)) continue;
            line = forMe(line, mc.getUser().getName());
            if (line == null) continue;
            try {
                run(mc, line);
            } catch (RuntimeException e) {
                // ein kaputter Befehl darf das Spiel nicht stoeren
            }
        }
        saveFarm();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return; // gerade ausgeloggt
        applyCtrl(mc, p);
        flyTick(mc, p);
        lootTick(mc, p);
        yieldTick(p);
        // springen: sobald er auf dem Boden steht (ein einzelner Sprung wartet hoechstens 2 Sekunden).
        // Nicht, solange er auf den Teleport wartet (Springen bricht ihn auf vielen Servern ab).
        if (jumpNow && ++jumpWait > 40) jumpNow = false;
        if ((jumpNow || loopJump) && !tpaHolding() && p.onGround() && !p.isInWater() && !p.isPassenger()) {
            p.jumpFromGround();
            jumpNow = false;
        }
        // TPA zum Host (zeitversetzt), danach still halten, bis der Teleport da ist
        if (tpaLine != null && --tpaIn <= 0) {
            MiscMods.sendChat(mc, tpaLine);
            tpaLast = tpaLine;
            tpaLine = null;
            tpaSentAt = System.currentTimeMillis();
            tpaSends++;
            tpaFrom = p.position();
            tpaDim = dimOf(mc);
            tpaLevel = mc.level;
        }
        tpaHoldTick(mc, p);
        // aendert sich, was er macht, gleich melden (die Anzeige beim Hauptaccount soll stimmen)
        if (++actWait >= 10) {
            actWait = 0;
            if (!actToken(System.currentTimeMillis()).equals(lastAct)) reportState(mc);
        }
        // Server wechseln: erst trennen, dann (offline) verbinden
        if (pendingJoin != null) mc.disconnectFromWorld(Lang.literal("1912: Swarm - Serverwechsel"));
    }

    /** Nicht im Spiel: nur "Server betreten" und "Spiel beenden" ausfuehren, den Rest verwerfen. */
    private static void offlineTick(Minecraft mc) {
        ctrlOn = false; // ohne Welt gibt es nichts zu steuern
        for (int i = 0; i < 20; i++) {
            String line = SwarmNet.INBOX.poll();
            if (line == null) break;
            if (!accept(line)) continue;
            line = forMe(line, mc.getUser().getName());
            if (line == null) continue;
            if (line.startsWith("SMOOTH ")) {
                applySmooth(line.substring(7));
                continue;
            }
            if (line.startsWith("CREW ")) {
                applyCrew(line.substring(5));
                continue;
            }
            if (line.startsWith("PACK ")) {
                applyPack(line.substring(5));
                continue;
            }
            if (line.startsWith("PERF ")) {
                applyPerf(line.substring(5));
                continue;
            }
            if (line.startsWith("COLLECT ")) {
                applyCollect(line.substring(8));
                continue;
            }
            if (line.startsWith("JOIN ")) {
                String addr = line.substring(5).trim();
                if (!addr.matches(ADDR)) continue;
                pendingJoin = addr;
                joinWait = 0;
                Bots.joining(addr);
            } else if (line.equals("QUIT")) {
                mc.stop();
                return;
            }
        }
        if (pendingJoin == null) return;
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.ConnectScreen) {
            pendingJoin = null; // verbindet schon
            return;
        }
        if (++joinWait < 20) return; // kurz warten, bis das Trennen fertig ist
        String addr = pendingJoin;
        pendingJoin = null;
        connect(mc, addr);
    }

    /** Einen Server betreten (aus dem Menue heraus). */
    static void connect(Minecraft mc, String addr) {
        try {
            ServerData data = new ServerData("Swarm", addr, ServerData.Type.OTHER);
            // Ressourcenpaket ohne Nachfrage annehmen (sonst wartet jeder Bot auf einen Klick)
            data.setResourcePackStatus(ServerData.ServerPackStatus.ENABLED);
            net.minecraft.client.gui.screens.ConnectScreen.startConnecting(
                    new net.minecraft.client.gui.screens.TitleScreen(), mc,
                    net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(addr), data, false, null);
        } catch (RuntimeException e) {
            System.err.println("[1912] Swarm: Server betreten fehlgeschlagen: " + e);
        }
    }

    /** "@Name BEFEHL" gilt nur fuer einen Bot: fuer mich der Befehl ohne "@Name", fuer andere null. */
    static String forMe(String line, String me) {
        if (!line.startsWith("@")) return line;
        int sp = line.indexOf(' ');
        if (sp < 2 || me == null) return null;
        return line.substring(1, sp).equalsIgnoreCase(me) ? line.substring(sp + 1) : null;
    }

    private static void run(Minecraft mc, String line) {
        if (line.startsWith("MODULE ")) {
            String rest = line.substring(7);
            int sp = rest.indexOf(' ');
            if (sp < 0) return;
            boolean want = rest.substring(0, sp).equals("on");
            String name = rest.substring(sp + 1);
            if (name.equals("Swarm") || name.equals("Bots") || name.equals("Zu Koordinaten")) return;
            Keybinds.Action a = actions().get(name);
            if (a == null || a.state() == null) return;
            if (want && java.util.Arrays.asList(FARMS).contains(name)) cancelTpa(); // Farmen ist ausdruecklich gewollt
            if (a.state().getAsBoolean() != want) a.run().run();
        } else if (line.startsWith("GOTO ")) {
            if (ctrlOn) return; // ferngesteuert: das Laufen wuerde die Tasten ueberschreiben
            String[] p = line.substring(5).trim().split(" ");
            boolean fly = p.length == 6 && p[5].equals("F"); // vom Folgen im Flug
            boolean follow = fly || p.length == 6 && p[5].equals("f"); // vom Folgen: leise, ohne anzuhalten
            if (p.length != 3 && p.length != 5 && !follow) return;
            if (follow) followMode = true;
            if (follow && tpaHolding()) return; // wartet auf den Teleport: jede Bewegung bricht ihn ab
            // andere Welt oder anderer Server: nicht loslaufen
            // (Host ohne Server, z.B. eine LAN-Welt: nur die Welt vergleichen)
            if (p.length >= 5 && (!p[3].equals(dimOf(mc)) || !p[4].equals("-") && !sameServer(p[4], serverOf(mc)))) {
                if (follow) {
                    followBlock = !p[3].equals(dimOf(mc)) ? "Andere Welt als der Hauptaccount"
                            : "Anderer Server als der Hauptaccount";
                }
                return;
            }
            int x;
            int y;
            int z;
            try {
                x = Integer.parseInt(p[0]);
                y = Integer.parseInt(p[1]);
                z = Integer.parseInt(p[2]);
            } catch (NumberFormatException e) {
                return; // kaputte Zeile vom Host: ignorieren
            }
            if (!follow) cancelTpa(); // "Zu mir laufen" ist ausdruecklich gewollt
            if (follow) {
                followBlock = "";
                followAt = new BlockPos(x, y, z);
            }
            if (fly) {
                flyTo(mc, new BlockPos(x, y, z));
                return;
            }
            if (flyFollow || flyLanding) {
                if (follow && flyFollow) landFly(mc); // wieder zu Fuss: erst landen, dann laufen
                return; // fliegt schon zu dir (oder landet gerade)
            }
            walkTo(mc, x, y, z, follow);
        } else if (line.startsWith("HOSTPOS ")) {
            String[] h = line.substring(8).trim().split(" ");
            if (h.length != 5) return;
            try {
                hostPos = new BlockPos(Integer.parseInt(h[0]), Integer.parseInt(h[1]), Integer.parseInt(h[2]));
            } catch (NumberFormatException e) {
                return;
            }
            hostPosDim = h[3];
            hostPosServer = h[4];
            hostPosAt = System.currentTimeMillis();
        } else if (line.equals("UNFOLLOW")) {
            followMode = false;
            followBlock = "";
            stopFollowWalk(mc);
        } else if (line.equals("STOP")) {
            followMode = false;
            if (TestClient.areaActive) TestClient.stopArea(mc, "Swarm: gestoppt");
            loopJump = false;
            releaseCtrl(mc);
        } else if (line.startsWith("CTRL ")) {
            String rest = line.substring(5).trim();
            if (rest.equals("off")) {
                releaseCtrl(mc);
                return;
            }
            float[] c = parseCtrl(rest);
            if (c == null) return;
            boolean anyKey = false;
            for (int i = 0; i < 9; i++) anyKey |= c[i] > 0.5f;
            if (anyKey) cancelTpa(); // du steuerst ihn selbst
            if (!ctrlOn) {
                // Fernsteuerung beginnt: eigenes Laufen beenden, Pausenmenue schliessen (sonst kein Klicken)
                if (TestClient.areaActive) TestClient.stopArea(mc, "Swarm: Fernsteuerung");
                if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.PauseScreen) mc.gui.setScreen(null);
            }
            for (int i = 0; i < 9; i++) ctrlKeys[i] = c[i] > 0.5f;
            ctrlYaw = c[9];
            ctrlPitch = c[10];
            ctrlOn = true;
            ctrlAt = System.currentTimeMillis();
        } else if (line.startsWith("SMOOTH ")) {
            applySmooth(line.substring(7));
        } else if (line.startsWith("CREW ")) {
            applyCrew(line.substring(5));
        } else if (line.startsWith("PACK ")) {
            applyPack(line.substring(5));
        } else if (line.startsWith("PERF ")) {
            applyPerf(line.substring(5));
        } else if (line.startsWith("COLLECT ")) {
            applyCollect(line.substring(8));
        } else if (line.startsWith("FARMCFG ")) {
            String[] a = line.substring(8).split(" ", 2);
            if (a.length == 2) applyFarmCfg(a[0], a[1].trim());
        } else if (line.startsWith("SAY ")) {
            String text = fill(line.substring(4), hostName, mc.getUser().getName());
            if (text.length() > 256) text = text.substring(0, 256);
            MiscMods.sendChat(mc, text);
        } else if (line.equals("LEAVE")) {
            pendingJoin = null;
            loopJump = false;
            followMode = false;
            cancelTpa();
            releaseCtrl(mc);
            Bots.left(); // ausgeloggt bleibt ausgeloggt: nicht von selbst neu verbinden
            mc.disconnectFromWorld(Lang.literal("1912: " + Lang.t("Vom Hauptaccount ausgeloggt")));
        } else if (line.equals("QUIT")) {
            mc.stop();
        } else if (line.equals("JUMP")) {
            cancelTpa(); // ausdruecklich gewollt
            jumpNow = true;
            jumpWait = 0;
        } else if (line.startsWith("JUMPLOOP ")) {
            loopJump = line.endsWith(" on");
        } else if (line.startsWith("JOIN ")) {
            String addr = line.substring(5).trim();
            if (!addr.matches(ADDR)) return;
            Bots.joining(addr);
            ServerData cur = mc.getCurrentServer();
            if (cur != null && sameServer(addr, cur.ip)) return; // schon dort
            cancelTpa();
            pendingJoin = addr;
            joinWait = 0;
        } else if (line.startsWith("TPA ")) {
            // "TPA /tpa HostName worker1,worker2,..." - jeder Worker wartet seinen Platz in der Liste ab
            String[] a = line.substring(4).trim().split(" ");
            if (a.length < 2 || !SwarmNet.validName(a[1])) return;
            String cmd = dec(a[0]);
            if (cmd == null) return;
            int idx = 0;
            if (a.length >= 3) {
                String me = mc.getUser().getName();
                String[] list = a[2].split(",");
                for (int i = 0; i < list.length; i++) {
                    if (list[i].equalsIgnoreCase(me)) idx = i;
                }
            }
            tpaLine = tpaChat(cmd, a[1], mc.getUser().getName());
            tpaIn = 1 + idx * TPA_GAP_TICKS;
            tpaAgain = a.length >= 4 && a[3].equals("auto");
            startTpaHold(mc);
        }
    }

    // ---------- Worker: TPA zum Host und Folgen ----------

    /** Worker: gleich geht die TPA raus. Alles anhalten, was ihn bewegt (sonst bricht der Server den Teleport ab). */
    private static void startTpaHold(Minecraft mc) {
        tpaHoldUntil = System.currentTimeMillis() + TPA_HOLD_MS;
        tpaSentAt = 0L;
        tpaSends = 0;
        tpaResultAt = 0L;
        jumpNow = false;
        releaseCtrl(mc);
        LocalPlayer p = mc.player;
        if (p == null) return;
        for (String f : FARMS) {
            Keybinds.Action a = actions().get(f);
            if (a != null && a.state() != null && a.state().getAsBoolean()) a.run().run();
        }
        TravelMods.followOff(mc, null);
        WorldMods.stripOff(mc, null);
        DebrisMiner.stop(mc, null);
        TunnelMiner.stop(mc, null);
        if (TestClient.areaActive) TestClient.stopArea(mc, null);
        TestClient.walking = false; // Auto Walk
        TestClient.releaseKeys(mc);
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> s
                && s.getMenu() != p.inventoryMenu) {
            p.closeContainer(); // offene Kiste vom Farmen zu
        }
    }

    /** Wartet dieser Bot gerade auf seinen Teleport (dann nicht laufen und nicht springen)? */
    static boolean tpaHolding() {
        return tpaHoldUntil != 0L && System.currentTimeMillis() <= tpaHoldUntil;
    }

    /** Warten auf den Teleport beenden (angekommen oder aufgegeben). */
    private static void endTpaHold() {
        tpaHoldUntil = 0L;
        tpaSentAt = 0L;
        tpaSends = 0;
    }

    /** Ein anderer Befehl ist ausdruecklich gewollt: eine noch offene TPA gar nicht erst schicken. */
    private static void cancelTpa() {
        tpaLine = null;
        tpaResultAt = 0L;
        endTpaHold();
    }

    /** Worker, jeden Tick: angekommen? Sonst weiter warten oder nach einer Weile nochmal fragen. */
    private static void tpaHoldTick(Minecraft mc, LocalPlayer p) {
        if (tpaHoldUntil == 0L) return;
        long now = System.currentTimeMillis();
        int step = holdStep(now, tpaHoldUntil, tpaSentAt, tpaSentAt > 0L && teleported(mc, p), tpaAgain, tpaSends,
                tpaLine != null);
        if (step == HOLD_DONE || step == HOLD_GIVE_UP) {
            endTpaHold();
            tpaArrived = step == HOLD_DONE; // fuer die Anzeige: angekommen oder kein Teleport
            tpaResultAt = now;
        } else if (step == HOLD_AGAIN && tpaLast != null) {
            SwarmNet.report("TPAME"); // der Host nimmt auch diese an
            tpaLine = tpaLast;
            tpaIn = 10; // kurz danach: dann kennt der Host sie schon
            tpaHoldUntil = Math.max(tpaHoldUntil, now + TPA_RETRY_MS + 5_000L);
        }
    }

    /**
     * Was beim Warten auf den Teleport jetzt passiert: weiter warten, angekommen, aufgeben oder nochmal fragen
     * (nur, wenn der Host selbst annimmt, die letzte Anfrage lange genug her ist und nicht schon zu oft gefragt).
     */
    static int holdStep(long now, long holdUntil, long sentAt, boolean moved, boolean again, int sends,
            boolean queued) {
        if (sentAt > 0L && moved) return HOLD_DONE;
        if (now > holdUntil) return HOLD_GIVE_UP;
        if (again && !queued && sentAt > 0L && now - sentAt > TPA_RETRY_MS && sends < TPA_MAX_SENDS) return HOLD_AGAIN;
        return HOLD_KEEP;
    }

    /** Seit der TPA versetzt worden? */
    private static boolean teleported(Minecraft mc, LocalPlayer p) {
        double d2 = tpaFrom == null ? Double.MAX_VALUE : p.position().distanceToSqr(tpaFrom);
        return movedByTeleport(mc.level == tpaLevel, dimOf(mc).equals(tpaDim), d2, StorageTrip.tpPacketAt >= tpaSentAt);
    }

    /** Versetzt: andere Welt, weit weg, oder ein Positions-Paket vom Server nach der Anfrage und ein Stueck weiter. */
    static boolean movedByTeleport(boolean sameLevel, boolean sameDim, double d2, boolean packetAfter) {
        if (!sameLevel || !sameDim) return true;
        return d2 > 24 * 24 || packetAfter && d2 > 1.0; // er steht still: schon 1 Block heisst versetzt
    }

    /** Worker: zu x/y/z laufen. Beim Folgen nur das Ziel verschieben, wenn er schon laeuft (kein Ruckeln). */
    private static void walkTo(Minecraft mc, int x, int y, int z, boolean follow) {
        boolean going = TestClient.areaActive && TestClient.gotoMode;
        if (going && TestClient.gx == x && TestClient.gy == y && TestClient.gz == z) return;
        if (follow && going && TestClient.quietGoto && Walker.isActive() && mc.player != null
                && !Walker.inCriticalMove(mc.player) && !Walker.isDigging()) {
            TestClient.gx = x;
            TestClient.gy = y;
            TestClient.gz = z;
            Walker.retarget(x, y, z);
            return;
        }
        if (TestClient.areaActive) TestClient.stopArea(mc, null);
        TestClient.gx = x;
        TestClient.gy = y;
        TestClient.gz = z;
        // nur speichern, wenn dabei wirklich etwas ausgeht (beim Folgen kommt jede Sekunde ein neues Ziel)
        if (KiesFarm.enabled || TravelMods.follow || WorldMods.strip) TestClient.startGoto(mc);
        else TestClient.beginGoto(mc);
        TestClient.quietGoto = follow;
        TestClient.gotoBy = TestClient.BY_SWARM;
    }

    /** Was er gerade wirklich macht (Kennwort, siehe Bots.actLabel). Vorrang hat, was ihn festhaelt oder bewegt. */
    static String activityCode(long now) {
        if (lootOn && !tpaHolding() && !ctrlOn && !followMode) return "sammelt"; // holt seine Sachen
        boolean going = TestClient.areaActive && TestClient.gotoMode && !TestClient.quietGoto;
        boolean call = going && TestClient.gotoBy == TestClient.BY_SWARM; // "Zu mir laufen" vom Hauptaccount
        return pickActivity(tpaHolding(), ctrlOn, followMode, !followBlock.isEmpty(), call, farmRunning(),
                going && !call, TravelMods.follow, TestClient.walking, tpaResultAt > 0L ? now - tpaResultAt : -1L,
                tpaArrived, loopJump);
    }

    /** Vorrang: was ihn festhaelt oder bewegt, dann das Ergebnis der letzten TPA, sonst springt oder steht er. */
    static String pickActivity(boolean tpaHold, boolean remote, boolean follow, boolean followBlocked, boolean walking,
            boolean farm, boolean goal, boolean playerFollow, boolean autoWalk, long tpaResultAge, boolean arrived,
            boolean jumpLoop) {
        if (tpaHold) return "tpa";
        if (remote) return "fern";
        if (follow) return followBlocked ? "folgt_nicht" : "folgt";
        if (walking) return "laeuft";
        if (farm) return "farm";
        if (goal) return "ziel";
        if (playerFollow) return "spieler";
        if (autoWalk) return "walk";
        if (tpaResultAge >= 0L && tpaResultAge < (arrived ? 8_000L : 60_000L)) return arrived ? "tpa_ok" : "tpa_fail";
        if (jumpLoop) return "springt";
        return "steht";
    }

    /**
     * Kennwort fuer die Meldung, dahinter nach einem Punkt: j = Dauerspringen, t = gerade gestorben, s = steckt fest,
     * v = Lager voll, w = kein passendes Werkzeug (alle ausser j warnen beim Hauptaccount).
     */
    static String actToken(long now) {
        String f = (loopJump ? "j" : "") + (diedAt > 0L && now - diedAt < 15_000L ? "t" : "")
                + (KiesFarm.stuckFlag() ? "s" : "") + (KiesFarm.fullFlag() ? "v" : "") + (KiesFarm.toolFlag() ? "w" : "")
                + (Bots.slowFlag() ? "z" : "") + (TestClient.protectedArea() ? "p" : "");
        return activityCode(now) + (f.isEmpty() ? "" : "." + f);
    }

    /** Ein paar Worte dazu (schon uebersetzt): wie lange, warum nicht, was die Farm gerade tut. */
    static String activityDetail(Minecraft mc, String code, long now) {
        LocalPlayer p = mc.player;
        return switch (code) {
            case "tpa" -> tpaSentAt == 0L ? Lang.t("schickt gleich die TPA")
                    : Lang.t("TPA geschickt vor # s").replace("#", Long.toString((now - tpaSentAt) / 1000L));
            case "folgt_nicht" -> Lang.t(followBlock);
            case "folgt" -> {
                if (flyFollow) {
                    yield p != null && flyTarget != null && p.blockPosition().distManhattan(flyTarget) <= 6
                            ? Lang.t("schwebt bei dir") : Lang.t("fliegt hinterher");
                }
                if (TestClient.areaActive && TestClient.gotoMode) yield Lang.t("läuft hinterher");
                String r = TestClient.gotoResult;
                if (r != null && !Walker.ARRIVED.equals(r)) yield Lang.t(r); // kommt nicht hin
                yield p != null && followAt != null && p.blockPosition().distManhattan(followAt) <= 6
                        ? Lang.t("steht bei dir") : "";
            }
            case "laeuft", "ziel" -> p == null ? "" : Lang.t("noch #").replace("#", p.blockPosition()
                    .distManhattan(new BlockPos(TestClient.gx, TestClient.gy, TestClient.gz)) + " m");
            case "farm" -> TunnelMiner.isRunning() ? Lang.t("Tunnel Miner") + " · " + TunnelMiner.status()
                    : DebrisMiner.isRunning() ? Lang.t("Debris Miner") + " · " + DebrisMiner.status()
                    : TestClient.recentLine(now);
            case "spieler" -> TestClient.recentLine(now);
            case "sammelt" -> p == null || Pickup.Loot.spot == null ? ""
                    : Pickup.Loot.collecting() ? Lang.t("sammelt ein")
                    : Lang.t("noch #").replace("#", p.blockPosition().distManhattan(Pickup.Loot.spot) + " m");
            default -> "";
        };
    }

    // ---------- im Flug folgen ----------

    /** Fliegt er gerade hinterher oder landet danach? (Anti-AFK wartet so lange) */
    static boolean flyActive() {
        return flyFollow || flyLanding;
    }

    /** Worker: dem Hauptaccount hinterherfliegen. Beim ersten Mal gehen Laufen und Farmen aus. */
    private static void flyTo(Minecraft mc, BlockPos target) {
        flyTarget = target;
        if (flyFollow) return;
        flyFollow = true;
        flyLanding = false;
        if (TestClient.areaActive) TestClient.stopArea(mc, null);
        if (KiesFarm.enabled) KiesFarm.off(mc);
        if (TravelMods.follow) TravelMods.followOff(mc, null);
        if (WorldMods.strip) WorldMods.stripOff(mc, null);
        DebrisMiner.stop(mc, null);
        TunnelMiner.stop(mc, null);
        TestClient.walking = false; // Auto Walk wuerde sonst vorwaerts druecken
    }

    /** Worker: nicht mehr hinterherfliegen. Hat er Flight dafuer angemacht, landet er und macht es wieder aus. */
    private static void landFly(Minecraft mc) {
        flyFollow = false;
        flyLanding = flyOwn;
        flyLandTicks = 0;
        setFlyKeys(mc, false, false, false);
    }

    /** Worker, jeden Tick: hinterherfliegen oder nach dem Folgen landen. */
    private static void flyTick(Minecraft mc, LocalPlayer p) {
        if (flyFollow && !followMode) landFly(mc); // Folgen aus (UNFOLLOW, STOP, Host weg)
        if (flyFollow) {
            if (!Movement2.flight) {
                Movement2.flight = true;
                flyOwn = true;
            }
            if (TestClient.areaActive) TestClient.stopArea(mc, null); // Laufen wuerde Flight ausschalten
            if (ctrlOn) return; // ferngesteuert: die Fernsteuerung hat die Tasten
            if (tpaHolding() || !followBlock.isEmpty() || flyTarget == null || p.isPassenger()) {
                setFlyKeys(mc, false, false, false); // in der Luft warten
                return;
            }
            double dx = flyTarget.getX() + 0.5 - p.getX();
            double dz = flyTarget.getZ() + 0.5 - p.getZ();
            double dy = flyTarget.getY() + FLY_ABOVE - p.getY();
            boolean fwd = dx * dx + dz * dz > 2.5 * 2.5;
            boolean up = dy > 0.7 || fwd && p.horizontalCollision; // vor einer Wand: drueber
            boolean down = !up && dy < -0.7;
            if (fwd) {
                float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
                if (Look.smooth) Look.turn(p, yaw, p.getXRot(), 30f, 0f, 0f);
                else p.setYRot(yaw);
            }
            setFlyKeys(mc, fwd, up, down);
            return;
        }
        if (!flyLanding) return;
        if (lavaBelow(mc, p)) {
            // unter ihm ist Lava: nicht landen, Flight bleibt an (lieber schweben als hineinfallen)
            flyLanding = false;
            flyOwn = false;
            setFlyKeys(mc, false, false, false);
            return;
        }
        boolean landed = p.onGround() || p.isInWater() || p.isPassenger();
        if (landed || ++flyLandTicks > 400) {
            flyLanding = false;
            setFlyKeys(mc, false, false, false);
            if (landed && flyOwn) Movement2.flight = false; // nie mitten in der Luft ausschalten
            flyOwn = false;
            return;
        }
        setFlyKeys(mc, false, false, true); // runter
    }

    /** Lava unter ihm (bis 8 Bloecke tief, bevor fester Boden kommt)? */
    private static boolean lavaBelow(Minecraft mc, LocalPlayer p) {
        if (mc.level == null) return false;
        BlockPos b = p.blockPosition();
        for (int i = 0; i <= 8; i++) {
            BlockPos q = b.below(i);
            if (mc.level.getFluidState(q).is(net.minecraft.tags.FluidTags.LAVA)) return true;
            if (i > 0 && !mc.level.getBlockState(q).getCollisionShape(mc.level, q).isEmpty()) return false;
        }
        return false;
    }

    private static void setFlyKeys(Minecraft mc, boolean fwd, boolean up, boolean down) {
        flyKeys[0] = fwd;
        flyKeys[1] = up;
        flyKeys[2] = down;
        applyFlyKeys(mc);
    }

    private static void applyFlyKeys(Minecraft mc) {
        if (mc == null || mc.options == null) return;
        Look.setKey(mc.options.keyUp, flyKeys[0]);
        Look.setKey(mc.options.keyJump, flyKeys[1]);
        Look.setKey(mc.options.keyShift, flyKeys[2]);
    }

    // ---------- nach dem Tod ----------

    /**
     * Worker: gestorben? Merken (fuer die Warnung beim Hauptaccount) und nach dem Aufstehen die Sachen von der
     * Todesstelle holen. Die Rohstoff-Farm macht das selbst; beim Folgen, Fernsteuern und Farmen nicht.
     */
    private static void lootTick(Minecraft mc, LocalPlayer p) {
        boolean dead = p.isDeadOrDying() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen;
        if (dead) {
            if (!wasDead) {
                diedAt = System.currentTimeMillis();
                if (!KiesFarm.enabled) Pickup.Loot.died(p.blockPosition(), dimOf(mc));
            }
            wasDead = true;
            lootWait = 0;
            if (lootOn) {
                lootOn = false;
                Pickup.Loot.stop(mc);
            }
            return;
        }
        wasDead = false;
        boolean busy = KiesFarm.enabled || followMode || ctrlOn || tpaHolding() || farmRunning() || TravelMods.follow
                || TestClient.walking;
        if (lootOn) {
            if (busy || !Bots.collectAfterDeath) {
                lootOn = false;
                Pickup.Loot.stop(mc);
            } else if (!Pickup.Loot.tick(mc, p)) {
                lootOn = false;
            }
            return;
        }
        if (Pickup.Loot.spot != null && busy && !KiesFarm.enabled
                && System.currentTimeMillis() - Pickup.Loot.at > 120_000L) {
            Pickup.Loot.spot = null; // war beim Aufstehen beschaeftigt: nicht viel spaeter noch weit zurueck
        }
        if (Pickup.Loot.spot == null || !Bots.collectAfterDeath || busy || ++lootWait < 40) return;
        if (TestClient.areaActive) {
            Pickup.Loot.spot = null; // laeuft schon woandershin (z.B. Zu Koordinaten)
            return;
        }
        lootOn = Pickup.Loot.start(mc, p, dimOf(mc));
    }

    // ---------- Ausbeute ----------

    /** Worker, jede Sekunde beim Farmen: was neu ins Inventar kam (Einlagern und Abwerfen zaehlen nicht ab). */
    private static void yieldTick(LocalPlayer p) {
        if (!farmRunning()) {
            yieldOn = false;
            return;
        }
        if (++yieldWait < 20) return;
        yieldWait = 0;
        int n = yieldCount(p);
        if (!yieldOn) {
            yieldOn = true;
            yieldItems = 0L;
            yieldTicks = 0L;
        } else {
            // nach dem Tod sammelt er seine eigenen Sachen wieder ein: das ist keine Ausbeute
            if (!Pickup.Loot.active() && !p.isDeadOrDying()) yieldItems += Math.max(0, n - yieldLast);
            yieldTicks += 20;
        }
        yieldLast = n;
    }

    /** Was als Ausbeute zaehlt: bei der Rohstoff-Farm ihre Einlager-Liste, sonst alles ausser Werkzeug und Ruestung. */
    private static int yieldCount(LocalPlayer p) {
        var inv = p.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) {
            net.minecraft.world.item.ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            if (KiesFarm.enabled ? KiesFarm.keep(st) : !st.isDamageableItem()) n += st.getCount();
        }
        return n;
    }

    /** "Items/Sekunden" fuer die Meldung, "-" = farmt gerade nicht. */
    private static String yieldField() {
        return yieldOn ? Math.min(999_999_999L, yieldItems) + "/" + Math.min(99_999_999L, yieldTicks / 20) : "-";
    }

    /** Wo der Hauptaccount gerade steht (frisch gemeldet, gleiche Welt und gleicher Server), sonst null. */
    static BlockPos hostSpot(Minecraft mc) {
        if (hostPos == null || System.currentTimeMillis() - hostPosAt > 10_000L) return null;
        if (!hostPosDim.equals(dimOf(mc))) return null;
        if (!hostPosServer.equals("-") && !sameServer(hostPosServer, serverOf(mc))) return null;
        return hostPos;
    }

    /** Worker: ein Laufen vom Folgen beenden (Folgen aus oder Host weg). Andere Wege laufen weiter. */
    private static void stopFollowWalk(Minecraft mc) {
        if (mc == null || mc.player == null || !TestClient.areaActive || !TestClient.gotoMode || !TestClient.quietGoto) {
            return;
        }
        TestClient.stopArea(mc, null);
    }
}

/**
 * Bots: eigenes Menue fuer Zweitaccounts, aufgebaut auf dem Swarm. "Ich bin ein Bot" macht dieses Spiel zum Worker,
 * schaltet den Leistungsmodus an (Sichtweite, FPS, Partikel, Ton runter - die echten Werte werden gemerkt und beim
 * Ausschalten zurueckgestellt), haelt den Bot online (wiederbeleben, nach Rauswurf neu verbinden, gegen AFK-Kicks) und
 * gehorcht nur dem eingetragenen Hauptaccount, dem er alle 2 Sekunden Server, Leben, Hunger und Position meldet.
 * Der Hauptaccount ist der Host und steuert alle Bots oder einzelne: ausloggen, beenden, springen, laufen, auf einen
 * Server schicken, TPA, Befehl an alle.
 */
final class Bots {
    private Bots() {
    }

    static boolean bot = false;                       // dieses Spiel ist ein Bot (je Account, siehe roles)
    /** Gemerkte Rolle je Account ("Name:1" = Bot, "Name:0" = Hauptaccount): oft teilen sich alle ein Profil. */
    public static String roles = "";
    static boolean legacyBot;                         // alter gemeinsamer Wert "bo.bot" (vor den Rollen je Account)
    private static boolean roleDone;                  // Rolle fuer diese Sitzung bestimmt
    public static int packMode = 1;                   // Server-Ressourcenpaket: 0 = laden, 1 = auf Bots nicht, 2 = nie
    static final String[] PACK_MODES = {"Laden", "Auf Bots überspringen", "Immer überspringen"};
    public static int joinGap = 6;                    // Hauptaccount: Sekunden zwischen zwei Bots beim Betreten
    /** Eingebauter Hauptaccount: gilt, solange kein anderer eingetragen ist (im Menue steht dann "Standard"). */
    static final String DEFAULT_MAIN = "Ichim_1912";
    public static String mainName = DEFAULT_MAIN;     // Hauptaccount: nur dessen Befehle gelten
    public static boolean botPerf = true;             // Bots im Leistungsmodus
    public static boolean keepOnline = true;          // Bot: wiederbeleben, neu verbinden, gegen AFK-Kicks
    public static boolean ramSaver = true;            // Bot: ungenutzten Arbeitsspeicher an Windows zurueckgeben
    public static boolean hideView = true;            // Bot: nichts zeichnen, solange sein Fenster nicht vorne ist
    public static boolean hud = true;                 // Hauptaccount: Bot-Liste im HUD
    public static int hudCorner = 1;                  // ihre Ecke (0 oben links, 1 oben rechts, 2 unten links, 3 unten rechts)
    public static boolean warn = true;                // Hauptaccount: warnen, wenn ein Bot Probleme hat
    public static boolean warnSound = true;           // ... mit Ton
    public static boolean collectAfterDeath = true;   // Bots holen nach dem Tod ihre Sachen
    public static boolean followFly = false;          // beim Folgen fliegen (Flight)
    public static String webhook = "";                // Hauptaccount: Warnungen auch an diesen Discord-Webhook
    private static int ramTicks;
    private static int ramDue = 400;                  // erstes Aufraeumen 20 Sekunden nach dem Start
    private static boolean wasInWorld;
    private static boolean jvmTuned;
    private static String oldMinFree;
    private static String oldMaxFree;
    public static boolean announce = true;            // Hauptaccount: melden, wenn Bots kommen oder gehen
    public static boolean autoJoin = true;            // Hauptaccount: neue Bots gleich auf den Server schicken
    public static int farmKind = 0;                   // welche Farm die Bots machen (Swarm.FARMS)
    public static String farmToStorage = KiesFarm.DEF_TO_STORAGE; // Rohstoff-Farm der Bots: Befehle zum Lager
    public static String farmToFarm = KiesFarm.DEF_TO_FARM;       // und zurueck zur Farm
    public static int farmUnload = 0;                 // Rohstoff-Farm der Bots: 0 = ins Lager, 1 = zu mir und abwerfen
    public static int farmTravel = 0;                 // 0 = mit Befehlen, 1 = laufen (Server ohne /home und /tpa)
    public static int farmStoreX = 0;                 // Lager-Platz der Bots (zum Hinlaufen)
    public static int farmStoreY = 64;
    public static int farmStoreZ = 0;
    public static String farmStoreDim = "";           // "" = noch nicht eingetragen
    /** Was die Bots bei der Rohstoff-Farm abbauen (leer = wie die eigene Rohstoff-Farm). */
    public static final java.util.Set<net.minecraft.world.level.block.Block> farmBlocks = new java.util.LinkedHashSet<>();
    static final String[] UNLOADS = {"Ins Lager", "Zu mir und abwerfen"};
    public static int farmWhat = 0;                   // Rohstoff-Farm der Bots: 0 = bestimmte Bloecke, 1 = Bereich
    public static int areaX1 = 0;                     // Bereich der Bots: zwei Ecken
    public static int areaY1 = 64;
    public static int areaZ1 = 0;
    public static int areaX2 = 0;
    public static int areaY2 = 64;
    public static int areaZ2 = 0;
    static final String[] WHATS = {"Bestimmte Blöcke", "Einen Bereich"};

    /** Was die Bots abbauen: bestimmte Bloecke (Auswahl) oder alles in einem Bereich. */
    private static void farmWhatRows(ModuleScreen f, Minecraft mc) {
        f.choice("Was abbauen", WHATS, () -> farmWhat, v -> farmWhat = v, 0);
        if (farmWhat == 0) {
            f.wideButton(Lang.t("Abbauen") + ": " + farmBlocksLabel(), false, () -> pickFarmBlocks(mc), true);
            return;
        }
        f.coords("Ecke 1", () -> new int[] {areaX1, areaY1, areaZ1}, v -> {
            areaX1 = v[0];
            areaY1 = v[1];
            areaZ1 = v[2];
        });
        f.coords("Ecke 2", () -> new int[] {areaX2, areaY2, areaZ2}, v -> {
            areaX2 = v[0];
            areaY2 = v[1];
            areaZ2 = v[2];
        });
        f.note(() -> Lang.t("Größe: ") + (Math.abs((long) areaX2 - areaX1) + 1) + " x "
                + (Math.abs((long) areaY2 - areaY1) + 1) + " x " + (Math.abs((long) areaZ2 - areaZ1) + 1) + " = "
                + areaVolume() + Lang.t(" Blöcke (max. 500000)"));
        f.toggle("Von oben nach unten (Schicht für Schicht)", () -> TestClient.areaTopDown,
                v -> TestClient.areaTopDown = v, true);
        f.note("Jeder Bot bekommt einen eigenen Streifen des Bereichs. Wer mit seinem fertig ist, hilft den anderen. "
                + "Kisten und andere Behälter bauen sie nie ab.");
    }

    static long areaVolume() {
        return (Math.abs((long) areaX2 - areaX1) + 1) * (Math.abs((long) areaY2 - areaY1) + 1)
                * (Math.abs((long) areaZ2 - areaZ1) + 1);
    }

    /** Fehler beim Bereich der Bots oder null. */
    static String areaError() {
        if (areaX1 == areaX2 && areaY1 == areaY2 && areaZ1 == areaZ2) {
            return "Erst die zwei Ecken des Bereichs setzen (Knopf „Hier“)";
        }
        if (areaVolume() > 500_000L) return "Zu groß (max. 500000 Blöcke)";
        return null;
    }

    /** Rohstoff-Farm der Bots: wie sie ins Lager kommen (Befehle oder laufen) und wo das Lager ist. */
    private static void farmWayRows(ModuleScreen f, Minecraft mc) {
        f.choice("Weg", KiesFarm.TRAVELS, () -> farmTravel, v -> farmTravel = v, 0);
        if (farmTravel == 1 && farmUnload == 0) {
            f.coords("Lager-Platz", () -> new int[] {farmStoreX, farmStoreY, farmStoreZ}, v -> {
                farmStoreX = v[0];
                farmStoreY = v[1];
                farmStoreZ = v[2];
                farmStoreDim = KiesFarm.dimOf(mc);
            });
        }
    }

    static String farmBlocksLabel() {
        return farmBlocks.isEmpty() ? Lang.t("wie deine Rohstoff-Farm") : TestClient.blocksName(farmBlocks);
    }

    /** Auswahl, was alle Bots abbauen. */
    static void pickFarmBlocks(Minecraft mc) {
        mc.gui.setScreen(new PickerScreen(mc.gui.screen(), Lang.t("Bots: Abbauen (mehrere möglich)"),
                PickerScreen.Kind.BLOCK, PickerScreen.ofSet(farmBlocks), null, null));
    }
    public static String quick1 = "/spawn";           // Schnellbefehle in der Bot-Steuerung
    public static String quick2 = "/home";
    public static String quick3 = "/sethome lager";
    static boolean farming;                           // Host: die Bots farmen gerade (nicht gespeichert)
    public static boolean smoothMoves = true;         // Bots drehen sich beim Farmen und Laufen weich
    public static int smoothSpeed = 12;               // Drehtempo der Bots (Grad pro Tick)
    /** Eigene Accounts (Hauptaccount und Bots), durch Kommas getrennt: zaehlen nie als fremde Spieler. */
    public static String crew = "";
    static final int CREW_MAX = 30;
    public static boolean smoothSelf = true;          // Modul "Weiche Bewegungen" fuer dieses Spiel (kein Bot)
    public static int smoothSelfSpeed = 12;           // dessen Drehtempo

    // echte Einstellungen vor dem Leistungsmodus (-1 = nichts gemerkt, also nicht aktiv). Nur im Speicher: in der
    // geteilten Datei wuerde der Hauptaccount sonst die Werte eines Bots zurueckstellen.
    static int origRender = -1;
    static int origSim = -1;
    static int origFps = -1;
    static int origClouds = -1;
    static int origParticles = -1;
    static int origShadows = -1;
    static int origSound = -1;
    static int origInactive = -1;
    static int origEntityDist = -1;
    static int origPerf = -1;
    static int origPause = -1;                // "Pause bei Fokusverlust" vorher (1 = an)

    /** Eintrag im Hauptmenue und Taste: alle Bot-Spiele beenden (Standardtaste: Ende). */
    static final String QUIT_NAME = "Bots: Alle Spiele beenden";
    /** Eintrag im Hauptmenue und Taste: Bot-Steuerung oeffnen (Standardtaste: Num 5). */
    static final String PANEL_NAME = "Bot-Steuerung";

    // Bot-Steuerung (nur fuer diese Sitzung, wird nicht gespeichert)
    static String target;                            // wen die Knoepfe steuern (null = alle Bots)
    static String followTarget;                      // wer mir folgt (null = alle)
    static final String TPA_NOTE = "TPA: Die Bots bleiben stehen, bis der Teleport da ist.";
    /** Beim Folgen aller: diese Bots (klein geschrieben) folgen gerade nicht. */
    static final Set<String> followSkip = new java.util.HashSet<>();
    static boolean remote;                           // Fernsteuerung an: Bots machen meine Bewegungen nach
    static String remoteTarget;                      // wer ferngesteuert wird (null = alle)
    public static boolean remoteClicks = false;      // auch Schlagen und Benutzen mitmachen (gespeichert)
    private static String panelMsg;                  // Rueckmeldung im Steuer-Menue
    private static long panelMsgAt;
    public static boolean quitTwice = true;          // Taste zur Sicherheit zweimal druecken
    private static final long QUIT_WINDOW_MS = 3000L;
    private static long quitArmed;                   // bis dann zaehlt der zweite Druck
    static boolean capturing;                        // Menue wartet auf die neue Taste

    private static int ticks;

    // Online bleiben (nur auf dem Bot)
    private static final int REJOIN_TRIES = 8;       // so oft hintereinander neu verbinden, dann aufgeben
    private static final int AFK_TICKS = 45 * 20;    // alle 45 Sekunden kurz bewegen
    private static String lastIp;                    // Server, auf den der Bot gehoert (null = keiner)
    private static int rejoinTicks;
    private static int rejoinTries;
    private static int deadTicks;
    private static int afkTicks;
    private static boolean afkTurned;
    private static float afkTurnTo = Float.NaN;
    private static float afkBaseYaw;

    // ---------- eigene Accounts ----------

    /** Die bekannten eigenen Accounts (ohne doppelte, gueltige Namen). */
    static List<String> crewList() {
        List<String> out = new java.util.ArrayList<>();
        for (String s : (crew == null ? "" : crew).split(",")) {
            String n = s.strip();
            if (SwarmNet.validName(n) && out.stream().noneMatch(x -> x.equalsIgnoreCase(n))) out.add(n);
        }
        return out;
    }

    /** Namen dazunehmen (neueste behalten, hoechstens CREW_MAX). true = es kam jemand dazu. */
    static boolean addCrew(java.util.Collection<String> names) {
        List<String> list = crewList();
        boolean added = false;
        for (String n : names) {
            if (n == null || !SwarmNet.validName(n.strip())) continue;
            String name = n.strip();
            if (list.stream().anyMatch(x -> x.equalsIgnoreCase(name))) continue;
            list.add(name);
            added = true;
        }
        while (list.size() > CREW_MAX) list.remove(0);
        if (added) crew = String.join(",", list);
        return added;
    }

    /**
     * Ist das einer der eigenen Accounts? Dann loest er kein Auto-Logout aus, haelt keine Miner an und wird nicht
     * als "Spieler in Sichtweite" gemeldet. Bekannt sind: der Hauptaccount (auf Bots), alle Bots, die sich je beim
     * Hauptaccount gemeldet haben (gemerkt, auch wenn der Hauptaccount gerade aus ist), und die gerade verbundenen.
     */
    static boolean isCrew(String name) {
        if (name == null || name.isEmpty()) return false;
        if (bot && mainName != null && mainName.strip().equalsIgnoreCase(name)) return true;
        for (String n : crewList()) {
            if (n.equalsIgnoreCase(name)) return true;
        }
        if (SwarmNet.hosting()) {
            for (String n : SwarmNet.workerNames()) {
                if (n.equalsIgnoreCase(name)) return true;
            }
        }
        return false;
    }

    /** Rolle waehlen: Bot = Worker, Hauptaccount = Host; der Swarm geht dabei an. Wird je Account gemerkt. */
    static void setBot(boolean b) {
        bot = b;
        MiscMods.swarmMode = b ? SwarmNet.WORKER : SwarmNet.HOST;
        MiscMods.swarm = true;
        roleDone = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        roles = withRole(roles, mc.getUser().getName(), b ? 1 : 0);
        TestConfig.save();
    }

    // ---------- Hauptaccount ----------

    /** Ist der eingebaute Hauptaccount eingestellt? Dann zeigt das Menue nur "Standard" statt des Namens. */
    static boolean mainIsDefault() {
        return mainName != null && mainName.strip().equalsIgnoreCase(DEFAULT_MAIN);
    }

    /** Fuer das Textfeld: leer (grau "Standard"), solange der eingebaute Hauptaccount gilt. */
    static String mainField() {
        return mainIsDefault() || mainName == null ? "" : mainName.strip();
    }

    /** Aus dem Textfeld: leer = Standard (der eingebaute Hauptaccount bleibt gespeichert). */
    static void setMainField(String v) {
        String s = v == null ? "" : v.strip();
        mainName = s.isEmpty() ? DEFAULT_MAIN : s;
    }

    /** Verbunden mit dem eingetragenen Hauptaccount? */
    private static boolean isMain(String name) {
        String m = mainName == null ? "" : mainName.strip();
        return !m.isEmpty() && m.equalsIgnoreCase(name);
    }

    // ---------- Rolle je Account ----------

    /** Gemerkte Rolle eines Accounts: 1 = Bot, 0 = Hauptaccount, -1 = nichts gemerkt. */
    static int savedRole(String roles, String name) {
        if (roles == null || name == null) return -1;
        for (String part : roles.split(",")) {
            int c = part.lastIndexOf(':');
            if (c <= 0 || !part.substring(0, c).strip().equalsIgnoreCase(name.strip())) continue;
            String v = part.substring(c + 1).strip();
            return v.equals("1") ? 1 : v.equals("0") ? 0 : -1;
        }
        return -1;
    }

    /** roles mit dieser Rolle fuer name (-1 = Eintrag entfernen); kaputte und doppelte Eintraege fallen weg. */
    static String withRole(String roles, String name, int role) {
        List<String> out = new java.util.ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        String me = name == null ? "" : name.strip();
        for (String part : (roles == null ? "" : roles).split(",")) {
            int c = part.lastIndexOf(':');
            if (c <= 0) continue;
            String n = part.substring(0, c).strip();
            String v = part.substring(c + 1).strip();
            if (!SwarmNet.validName(n) || !(v.equals("0") || v.equals("1")) || n.equalsIgnoreCase(me)) continue;
            if (seen.add(n.toLowerCase(Locale.ROOT))) out.add(n + ":" + v);
        }
        if (role >= 0 && SwarmNet.validName(me)) out.add(me + ":" + role);
        while (out.size() > CREW_MAX) out.remove(0);
        return String.join(",", out);
    }

    /**
     * Rolle aus der Bot-Einrichtung: Steht der Hauptaccount in der Liste der eigenen Accounts (dazu mindestens ein
     * weiterer), ist er der Host und jeder andere bekannte Account ein Bot. 1 = Bot, 0 = Hauptaccount, -1 = unbekannt.
     */
    static int setupRole(String name, String main, List<String> crew) {
        String m = main == null ? "" : main.strip();
        if (name == null || m.isEmpty() || crew.size() < 2) return -1;
        if (crew.stream().noneMatch(m::equalsIgnoreCase)) return -1;
        if (m.equalsIgnoreCase(name.strip())) return 0;
        return crew.stream().anyMatch(name.strip()::equalsIgnoreCase) ? 1 : -1;
    }

    /** Rolle eines Accounts: gemerkt, sonst aus der Einrichtung, sonst der alte gemeinsame Wert (true = Bot). */
    static int roleOf(String name, String roles, String main, List<String> crew, boolean legacy) {
        int r = savedRole(roles, name);
        if (r >= 0) return r;
        r = setupRole(name, main, crew);
        if (r >= 0) return r;
        return legacy ? 1 : -1;
    }

    /**
     * Beim Start: ist dieses Spiel ein Bot oder der Hauptaccount? So muss man nicht in jedem Spiel neu "Ich bin ein Bot"
     * klicken, auch wenn sich alle Accounts eine Einstellungsdatei teilen.
     */
    static void resolveRole(String me) {
        if (roleDone || me == null || me.isBlank()) return;
        roleDone = true;
        int r = roleOf(me, roles, mainName, crewList(), legacyBot);
        bot = r == 1;
        if (r >= 0) {
            MiscMods.swarm = true;
            MiscMods.swarmMode = r == 1 ? SwarmNet.WORKER : SwarmNet.HOST;
        }
        System.out.println("[1912] Bots: " + me + " = " + (r == 1 ? "Bot" : r == 0 ? "Hauptaccount" : "kein Bot"));
    }

    /** Beim Speichern: in der Datei nur die eigene Rolle aendern (andere Spiele haben ihre vielleicht neu gemerkt). */
    static String rolesForSave(String onDisk, String me) {
        if (onDisk == null) return roles;
        int mine = savedRole(roles, me);
        roles = mine < 0 ? onDisk : withRole(onDisk, me, mine);
        return roles;
    }

    /**
     * Beim Speichern in die geteilte Datei: Was nur fuer dieses Spiel als Bot gilt, bleibt draussen (sonst startet der
     * Hauptaccount im Leistungsmodus oder als Worker).
     */
    static void keepShared(java.util.Properties now, java.util.Properties seen) {
        if (perfActive()) now.setProperty("rm.perfMode", Boolean.toString(origPerf == 1));
        if (!bot || seen == null) return;
        for (String k : new String[] {"mm.swarm", "mm.swarmMode"}) {
            String v = seen.getProperty(k);
            if (v != null) now.setProperty(k, v);
        }
        // Flight macht der Bot beim Folgen selbst an: nicht in die Datei (sonst fliegt der Hauptaccount beim Start)
        String fl = seen.getProperty("flight");
        if (fl != null) now.setProperty("flight", fl);
        else now.remove("flight");
        // die Rohstoff-Farm stellt beim Bot der Hauptaccount ein: nicht in die Datei (die gehoert dem Hauptaccount)
        for (String k : now.stringPropertyNames()) {
            if (!k.startsWith("kf.")) continue;
            String v = seen.getProperty(k);
            if (v != null) now.setProperty(k, v);
            else now.remove(k);
        }
    }

    /** Ist der Leistungsmodus gerade an (echte Werte gemerkt)? */
    static boolean perfActive() {
        return origRender >= 0;
    }

    /**
     * Darf Minecraft gerade options.txt schreiben? Bots nicht: Alle Accounts teilen sich oft ein Profil, und der
     * Hauptaccount bekaeme sonst Sichtweite 2, 10 FPS und keinen Ton.
     */
    static boolean mayWriteOptions() {
        return !((MiscMods.swarm && bot) || perfActive());
    }

    /** Server-Ressourcenpaket gar nicht erst laden (spart auf Bots das lange Neuladen aller Texturen)? */
    static boolean skipPack() {
        return packMode == 2 || (packMode == 1 && MiscMods.swarm && bot);
    }

    private static volatile boolean packSkipped;

    /** Vom Netzwerk-Thread: ein Paket wurde uebersprungen (Hinweis kommt im Spiel). */
    static void packSkipped() {
        packSkipped = true;
    }

    static void tick(Minecraft mc) {
        if (!roleDone) resolveRole(mc.getUser().getName());
        boolean want = MiscMods.swarm && bot && botPerf;
        if (want) {
            if (bot && MiscMods.swarmMode != SwarmNet.WORKER) MiscMods.swarmMode = SwarmNet.WORKER; // Bot bleibt Bot
            if (origRender < 0) apply(mc);
            else if (++ticks % 200 == 0) low(mc); // falls etwas die Werte zurueckgestellt hat
        } else if (origRender >= 0) {
            restore(mc);
        } else if (!(MiscMods.swarm && bot)) {
            fixSharedOptions(mc);
        }
        if (packSkipped && mc.player != null) {
            packSkipped = false;
            mc.player.sendSystemMessage(Lang.literal("§71912: " + Lang.t("Server-Ressourcenpaket übersprungen")));
        }
        if (fixedNote && mc.player != null) {
            fixedNote = false;
            mc.player.sendSystemMessage(Lang.literal("§e1912: " + Lang.t(
                    "Bot-Werte aus deinen Minecraft-Einstellungen entfernt: Sichtweite 12, 120 FPS, Ton an.")));
        }
        TpaConfirm.tick(mc);
        taktTick(mc);
        // RAM sparen: Java soll freien Speicher an Windows zurueckgeben (sonst fuellen 6 Spiele den RAM und Windows
        // lagert auf die SSD aus, dann stocken alle Bots). Kurz nach dem Start, nach dem Betreten, dann alle 90 Sekunden.
        boolean saving = MiscMods.swarm && bot && ramSaver;
        if (saving && !jvmTuned) tuneJvm(true);
        else if (!saving && jvmTuned) tuneJvm(false);
        boolean inWorld = mc.level != null;
        if (saving && inWorld && !wasInWorld) ramTicks = Math.max(ramTicks, ramDue - 600); // nach dem Laden der Welt
        wasInWorld = inWorld;
        if (saving && mc.isGameLoadFinished() && ++ramTicks >= ramDue) {
            ramTicks = 0;
            ramDue = 1800;
            freeRam();
        }
        // weiche Bewegungen: auf Bots wie im Bots-Menue eingestellt, sonst das Modul "Weiche Bewegungen"
        boolean asBot = MiscMods.swarm && bot;
        Look.smooth = asBot ? smoothMoves : smoothSelf;
        Look.smoothSpeed = Math.max(3, Math.min(180, asBot ? smoothSpeed : smoothSelfSpeed));
        stayOnline(mc);
    }

    /**
     * Aufraeumen, wenn viel reservierter Speicher ungenutzt ist: Nach einer vollen Speicherbereinigung gibt Java den
     * Rest an Windows zurueck (wie weit, haengt vom Launcher ab: ein festes Minimum bleibt immer reserviert).
     */
    static boolean shouldFreeRam(long usedBytes, long totalBytes) {
        return totalBytes > (768L << 20) && usedBytes < totalBytes * 0.7;
    }

    private static void freeRam() {
        Runtime rt = Runtime.getRuntime();
        long total = rt.totalMemory();
        if (!shouldFreeRam(total - rt.freeMemory(), total)) return;
        gcNow();
        // ZGC und Shenandoah: Ziel knapp ueber dem, was wirklich gebraucht wird (die geben Speicher dann frueher ab)
        if (concurrentGc()) setVm("SoftMaxHeapSize", Long.toString(softMax(rt.totalMemory() - rt.freeMemory(),
                rt.maxMemory())));
    }

    /** Speicher aufraeumen. Ueber den Diagnose-Befehl klappt das auch, wenn der Launcher System.gc() abgeschaltet hat. */
    private static void gcNow() {
        try {
            java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(
                    new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "gcRun", null, null);
        } catch (Exception | LinkageError e) {
            System.gc();
        }
    }

    /**
     * Java soll nach dem Aufraeumen nur noch wenig Reserve behalten (Standard: bis zu 70 Prozent frei). Beim Ausschalten
     * kommen die alten Werte zurueck.
     */
    private static void tuneJvm(boolean on) {
        jvmTuned = on;
        if (on) {
            oldMinFree = getVm("MinHeapFreeRatio");
            oldMaxFree = getVm("MaxHeapFreeRatio");
            setVm("MinHeapFreeRatio", "10"); // erst das Minimum, sonst lehnt Java das Maximum ab
            setVm("MaxHeapFreeRatio", "25");
        } else {
            if (oldMaxFree != null) setVm("MaxHeapFreeRatio", oldMaxFree);
            if (oldMinFree != null) setVm("MinHeapFreeRatio", oldMinFree);
        }
    }

    private static String getVm(String name) {
        try {
            return java.lang.management.ManagementFactory.getPlatformMXBean(
                    com.sun.management.HotSpotDiagnosticMXBean.class).getVMOption(name).getValue();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static void setVm(String name, String value) {
        try {
            java.lang.management.ManagementFactory.getPlatformMXBean(
                    com.sun.management.HotSpotDiagnosticMXBean.class).setVMOption(name, value);
        } catch (RuntimeException | LinkageError e) {
            // nicht jede Java-Version kennt jede Einstellung
        }
    }

    /** Laeuft ZGC oder Shenandoah (die geben Speicher nach SoftMaxHeapSize ab statt nach den Prozent-Werten)? */
    private static boolean concurrentGc() {
        for (var gc : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            String n = gc.getName();
            if (n.contains("ZGC") || n.contains("Shenandoah")) return true;
        }
        return false;
    }

    /** Weiches Ziel fuer ZGC/Shenandoah: anderthalbmal das Belegte, mindestens 768 MB, hoechstens das Maximum. */
    static long softMax(long usedBytes, long maxBytes) {
        long want = Math.max(768L << 20, usedBytes + usedBytes / 2);
        return maxBytes > 0 ? Math.min(maxBytes, want) : want;
    }

    // ---------- Bild aus ----------

    /**
     * Zeichnet dieser Bot gerade nichts? Nur solange sein Fenster nicht vorne ist: klickt man hinein, kommt das Bild
     * sofort zurueck. Welt und Anzeigen fallen weg, Menues (z.B. eine Kiste beim Abgeben) bleiben.
     */
    static boolean viewHidden(Minecraft mc) {
        return MiscMods.swarm && bot && hideView && mc.level != null && mc.isGameLoadFinished()
                && !mc.isWindowActive();
    }

    /** Kein Bild an Windows abgeben: Bot mit Fenster hinten (Bild aus) oder minimiert. */
    static boolean noFrame(Minecraft mc, boolean minimized) {
        return MiscMods.swarm && bot && mc.level != null && mc.isGameLoadFinished() && (minimized || viewHidden(mc));
    }

    // ---------- Takt: wie fluessig der Bot laeuft ----------

    private static long taktStart;
    private static int taktTicks;
    private static long lastTickAt;
    private static long maxGap;          // laengste Pause zwischen zwei Takten im Messfenster (ms)
    static int tps = 20;                 // zuletzt gemessen: Takte pro Sekunde (normal 20)
    private static long slowSince;       // seit wann er zu langsam laeuft (0 = laeuft normal)
    private static long taktLogAt;

    /** Jeden Takt (nur als Bot in einer Welt): Takte pro Sekunde messen, ab und zu ins Log schreiben. */
    static void taktTick(Minecraft mc) {
        long now = System.currentTimeMillis();
        if (!(MiscMods.swarm && bot) || mc.level == null) {
            taktStart = 0L;
            lastTickAt = 0L;
            slowSince = 0L;
            tps = 20;
            return;
        }
        if (lastTickAt > 0L) maxGap = Math.max(maxGap, now - lastTickAt);
        lastTickAt = now;
        if (taktStart == 0L) {
            taktStart = now;
            taktTicks = 0;
            maxGap = 0L;
        }
        taktTicks++;
        long span = now - taktStart;
        if (span < 5000L) return;
        tps = (int) Math.round(taktTicks * 1000.0 / span);
        slowSince = tps >= 15 ? 0L : slowSince > 0L ? slowSince : now;
        if (now - taktLogAt >= 60_000L || tps < 15 && now - taktLogAt >= 15_000L) {
            taktLogAt = now;
            Runtime rt = Runtime.getRuntime();
            System.out.println("[1912] Bot-Takt " + mc.getUser().getName() + ": " + tps + " Takte/s, " + mc.getFps()
                    + " Bilder/s, laengste Pause " + maxGap + " ms, RAM " + ((rt.totalMemory() - rt.freeMemory()) >> 20)
                    + "/" + (rt.maxMemory() >> 20) + " MB");
        }
        taktStart = now;
        taktTicks = 0;
        maxGap = 0L;
    }

    /** Laeuft der Bot seit 10 Sekunden zu langsam (unter 15 Takten pro Sekunde)? */
    static boolean slowFlag() {
        return slowSince > 0L && System.currentTimeMillis() - slowSince >= 10_000L;
    }

    /** Statt Welt und Anzeigen: ein ruhiges Bild mit einem Hinweis. */
    static void drawHidden(net.minecraft.client.gui.GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        float old = Ui.alpha;
        Ui.alpha = 1f;
        try {
            int w = mc.getWindow().getGuiScaledWidth();
            int h = mc.getWindow().getGuiScaledHeight();
            Ui.fill(g, 0, 0, w, h, 0xFF101015);
            var font = mc.font;
            String title = Lang.t("Bot läuft, Bild aus");
            String sub = Lang.t("Spart Arbeitsspeicher und Grafikkarte. Zum Anzeigen ins Fenster klicken.");
            String ram = "RAM " + ownRam() + " · " + Lang.t("# Takte pro Sekunde").replace("#", Integer.toString(tps));
            long now = System.currentTimeMillis();
            String code = Swarm.activityCode(now);
            String detail = Swarm.activityDetail(mc, code, now);
            String doing = Lang.t("Macht gerade:") + " " + Lang.t(actLabel(code)) + (detail.isEmpty() ? "" : " · " + detail);
            int y = h / 2 - 22;
            Ui.text(g, font, title, (w - font.width(title)) / 2, y, 0xFFFFFFFF, true);
            Ui.fitPlain(g, font, doing, Math.max(4, (w - font.width(doing)) / 2), y + 13, w - 8, actColor(code), true);
            Ui.fitText(g, font, sub, Math.max(4, (w - font.width(sub)) / 2), y + 26, w - 8, Ui.MUTED, true);
            Ui.text(g, font, ram, (w - font.width(ram)) / 2, y + 39, Ui.MUTED, true);
        } finally {
            Ui.alpha = old;
        }
    }

    // ---------- RAM des Launchers ----------

    /** Was der Launcher jedem Spiel gibt: {Maximum, fest reserviert} in MB (fest = -Xms, 0 = nicht gesetzt). */
    static long[] launcherRam() {
        long fixed = 0;
        try {
            for (String a : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                long v = -1;
                if (a.startsWith("-Xms")) v = parseSize(a.substring(4));
                else if (a.startsWith("-XX:InitialHeapSize=")) v = parseSize(a.substring(20));
                else if (a.startsWith("-XX:MinHeapSize=")) v = parseSize(a.substring(16));
                if (v > 0) fixed = Math.max(fixed, v >> 20);
            }
        } catch (RuntimeException | LinkageError e) {
            // unbekannt
        }
        return new long[] {Runtime.getRuntime().maxMemory() >> 20, fixed};
    }

    /** "4G", "4096m", "4294967296" -> Bytes (-1 = kaputt). */
    static long parseSize(String s) {
        if (s == null || s.isEmpty()) return -1;
        char u = Character.toLowerCase(s.charAt(s.length() - 1));
        long mul = u == 'k' ? 1L << 10 : u == 'm' ? 1L << 20 : u == 'g' ? 1L << 30 : u == 't' ? 1L << 40 : 1;
        String n = Character.isDigit(u) ? s : s.substring(0, s.length() - 1);
        try {
            return Long.parseLong(n) * mul;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Hinweis im Bots-Menue: wie viel RAM der Launcher jedem Spiel erlaubt und ob er einen Teil fest reserviert. */
    static String launcherRamNote() {
        long[] r = launcherRam();
        if (r[1] >= 1536) {
            return Lang.t("Der Launcher reserviert jedem Spiel fest # GB. Diesen Teil gibt Java nie ab: im Launcher den Mindest-RAM senken.")
                    .replaceFirst("#", Swarm.gb(r[1]));
        }
        return Lang.t("Jedes Spiel darf bis # GB nutzen (Einstellung im Launcher).").replaceFirst("#", Swarm.gb(r[0]));
    }

    /** RAM aller Bots zusammen und dieses Spiels (fuer das Bots-Menue). */
    static String ramSummary() {
        long bots = 0;
        int known = 0;
        for (String n : SwarmNet.workerNames()) {
            Swarm.BotState st = Swarm.state(n);
            if (st != null && st.memTotal() >= 0) {
                bots += st.memTotal();
                known++;
            }
        }
        String own = Lang.t("dieses Spiel") + " " + Swarm.gb(Runtime.getRuntime().totalMemory() >> 20) + " GB";
        return known == 0 ? "RAM: " + own
                : "RAM: " + Lang.t("Bots zusammen") + " " + Swarm.gb(bots) + " GB · " + own;
    }

    /** Bot: nach dem Tod wiederbeleben, nach einem Rauswurf neu verbinden, gegen AFK-Kicks ab und zu bewegen. */
    private static void stayOnline(Minecraft mc) {
        if (!(MiscMods.swarm && bot && keepOnline)) {
            rejoinTicks = 0;
            deadTicks = 0;
            afkTicks = 0;
            return;
        }
        LocalPlayer p = mc.player;
        if (p != null && mc.level != null) {
            ServerData cur = mc.getCurrentServer();
            if (cur != null && cur.ip != null && cur.ip.strip().matches(Swarm.ADDR)) lastIp = cur.ip.strip();
            if (p.tickCount > 200) rejoinTries = 0; // Verbindung haelt
            rejoinTicks = 0;
            if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen) {
                // eigenes Auto Respawn an: das macht es schon
                if (!PlayerMods.autoRespawn && ++deadTicks >= 20) {
                    deadTicks = 0;
                    p.respawn();
                    mc.gui.setScreen(null);
                }
                return;
            }
            deadTicks = 0;
            // Anti-AFK-Dreher: sofort oder (weiche Bewegungen) ueber ein paar Ticks
            if (!Float.isNaN(afkTurnTo)) {
                if (!Look.smooth) {
                    p.setYRot(afkTurnTo);
                    afkTurnTo = Float.NaN;
                } else if (Look.turn(p, afkTurnTo, p.getXRot(), 20f, 0f, 0.3f)) {
                    afkTurnTo = Float.NaN;
                }
            }
            // eigenes Anti Afk an oder der Bot laeuft gerade: nichts tun
            if (PlayerMods.antiAfk || Movement.botMoving() || Swarm.remoteControlled() || Swarm.flyActive()
                    || ++afkTicks < AFK_TICKS) {
                return;
            }
            afkTicks = 0;
            TestClient.swingArm(p, net.minecraft.world.InteractionHand.MAIN_HAND);
            if (!afkTurned) afkBaseYaw = p.getYRot();
            afkTurnTo = afkTurned ? afkBaseYaw : afkBaseYaw + 12f;
            afkTurned = !afkTurned;
            return;
        }
        // nicht im Spiel: nur nach einem Rauswurf oder Verbindungsabbruch neu verbinden (eigenes Auto Reconnect hat
        // Vorrang). Nach einem Auto-Logout (Gefahr: fremder Spieler, wenig Leben) bleibt der Bot draussen.
        if (MiscMods.autoReconnect || MiscMods.holdReconnect || lastIp == null
                || !(mc.gui.screen() instanceof net.minecraft.client.gui.screens.DisconnectedScreen)) {
            rejoinTicks = 0;
            return;
        }
        if (rejoinTries >= REJOIN_TRIES) return; // genug versucht
        if (++rejoinTicks < rejoinDelay(rejoinTries) * 20) return;
        rejoinTicks = 0;
        rejoinTries++;
        Swarm.connect(mc, lastIp);
    }

    /** Wartezeit vor dem naechsten Versuch: 10, 20, 40, 80, 160, dann 300 Sekunden. */
    static int rejoinDelay(int tries) {
        return Math.min(300, 10 << Math.min(5, Math.max(0, tries)));
    }

    /** Der Hauptaccount schickt den Bot auf einen Server: dorthin auch wieder verbinden. */
    static void joining(String addr) {
        lastIp = addr;
        rejoinTries = 0;
        rejoinTicks = 0;
    }

    /** Vom Hauptaccount ausgeloggt: nicht von selbst wieder verbinden. */
    static void left() {
        lastIp = null;
        rejoinTicks = 0;
    }

    /** Aendert sich, wenn ein Bot kommt, geht, einen Server betritt oder verlaesst (dann baut die Liste neu auf). */
    static String listSignature() {
        StringBuilder sb = new StringBuilder();
        for (String n : SwarmNet.workerNames()) {
            Swarm.BotState st = Swarm.state(n);
            sb.append(n).append(st != null && st.online() ? '+' : '-').append(',');
        }
        return sb.toString();
    }

    private static void apply(Minecraft mc) {
        var o = mc.options;
        origRender = o.renderDistance().get();
        origSim = o.simulationDistance().get();
        origFps = o.framerateLimit().get();
        origClouds = o.cloudStatus().get().ordinal();
        origParticles = o.particles().get().ordinal();
        origShadows = o.entityShadows().get() ? 1 : 0;
        origSound = (int) Math.round(o.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).get() * 100);
        origInactive = o.inactivityFpsLimit().get().ordinal();
        origEntityDist = (int) Math.round(o.entityDistanceScaling().get() * 100);
        origPerf = RenderMods.perfMode ? 1 : 0;
        low(mc);
    }

    /**
     * Leistungsmodus: so wenig wie moeglich zeichnen und rechnen (nur was sich unterscheidet wird gesetzt). Nur im
     * Speicher: options.txt schreibt ein Bot nie (siehe mayWriteOptions).
     */
    private static void low(Minecraft mc) {
        var o = mc.options;
        set(o.renderDistance(), 2);
        set(o.simulationDistance(), 5);
        set(o.framerateLimit(), 10);
        set(o.cloudStatus(), net.minecraft.client.CloudStatus.OFF);
        set(o.particles(), net.minecraft.server.level.ParticleStatus.MINIMAL);
        set(o.entityShadows(), false);
        set(o.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER), 0.0);
        set(o.inactivityFpsLimit(), net.minecraft.client.InactivityFpsLimit.AFK);
        set(o.entityDistanceScaling(), 0.5);
        // kein Pausenmenue, wenn ein anderes Fenster vorne ist (Fernsteuerung und Klicks gehen sonst nicht)
        if (origPause < 0) origPause = o.pauseOnLostFocus ? 1 : 0;
        o.pauseOnLostFocus = false;
        RenderMods.perfMode = true;
    }

    private static boolean optionsChecked;

    /** Sehen die Einstellungen wie der Leistungsmodus der Bots aus (Sichtweite 2 und Simulation 5, so stellt das kein Mensch ein)? */
    static boolean looksLikeBotOptions(int render, int sim, int fps) {
        return render == 2 && sim == 5;
    }

    /**
     * Kein Bot: Hat ein Bot frueher seine Leistungswerte in die geteilte options.txt geschrieben, einmal die
     * Standardwerte zurueckholen (Sichtweite 12, 120 FPS, Ton an) und Bescheid geben.
     */
    private static void fixSharedOptions(Minecraft mc) {
        if (optionsChecked || !mc.isGameLoadFinished()) return;
        optionsChecked = true;
        var o = mc.options;
        if (!looksLikeBotOptions(o.renderDistance().get(), o.simulationDistance().get(), o.framerateLimit().get())) {
            return;
        }
        set(o.renderDistance(), 12);
        set(o.simulationDistance(), 12);
        if (o.framerateLimit().get() <= 10) set(o.framerateLimit(), 120);
        var master = o.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER);
        if (master.get() <= 0.0) set(master, 1.0);
        if (o.entityDistanceScaling().get() < 0.75) set(o.entityDistanceScaling(), 1.0);
        o.pauseOnLostFocus = true;
        o.save();
        fixedNote = true;
        System.out.println("[1912] Bots: alte Bot-Werte in options.txt zurueckgesetzt");
    }

    private static boolean fixedNote;

    private static void restore(Minecraft mc) {
        var o = mc.options;
        try {
            if (origRender >= 0) set(o.renderDistance(), origRender);
            if (origSim >= 0) set(o.simulationDistance(), origSim);
            if (origFps >= 0) set(o.framerateLimit(), origFps);
            var clouds = net.minecraft.client.CloudStatus.values();
            if (origClouds >= 0 && origClouds < clouds.length) set(o.cloudStatus(), clouds[origClouds]);
            var parts = net.minecraft.server.level.ParticleStatus.values();
            if (origParticles >= 0 && origParticles < parts.length) set(o.particles(), parts[origParticles]);
            if (origShadows >= 0) set(o.entityShadows(), origShadows == 1);
            if (origSound >= 0) {
                set(o.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER), origSound / 100.0);
            }
            var inact = net.minecraft.client.InactivityFpsLimit.values();
            if (origInactive >= 0 && origInactive < inact.length) set(o.inactivityFpsLimit(), inact[origInactive]);
            if (origEntityDist >= 0) set(o.entityDistanceScaling(), origEntityDist / 100.0);
            if (origPerf >= 0) RenderMods.perfMode = origPerf == 1;
            if (origPause >= 0) o.pauseOnLostFocus = origPause == 1;
        } catch (RuntimeException e) {
            // einzelne Werte gingen nicht zurueck: trotzdem nicht nochmal versuchen
        }
        // nicht speichern: options.txt hat die echten Werte noch (der Bot hat sie nie geschrieben)
        origRender = origSim = origFps = origClouds = origParticles = origShadows = -1;
        origSound = origInactive = origEntityDist = origPerf = origPause = -1;
    }

    /** Setzt eine Option nur, wenn sie anders ist. true = geaendert. */
    private static <T> boolean set(net.minecraft.client.OptionInstance<T> opt, T value) {
        if (java.util.Objects.equals(opt.get(), value)) return false;
        opt.set(value);
        return true;
    }

    private static void hint(String error) {
        var p = Minecraft.getInstance().player;
        if (error != null && p != null) p.sendSystemMessage(Lang.literal("§c1912: Bots - " + Lang.t(error)));
    }

    /**
     * "Alle Bot-Spiele beenden" per Taste oder Eintrag im Hauptmenue. Tasten loesen nur ohne offenes Menue aus: dann
     * zur Sicherheit erst beim zweiten Druck innerhalb von 3 Sekunden (abschaltbar). Ein Klick im Menue beendet sofort.
     */
    static void quitAction(Minecraft mc) {
        boolean byKey = mc.gui.screen() == null;
        String err = Swarm.quitCheck();
        if (err != null) {
            quitArmed = 0L;
            if (byKey) Keybinds.message(err, "");
            else hint(err);
            return;
        }
        if (!quitConfirmed(byKey, System.currentTimeMillis())) {
            Keybinds.message("Alle Bot-Spiele beenden?", "Zum Bestätigen nochmal drücken");
            return;
        }
        int n = SwarmNet.workerCount();
        hint(Swarm.quitAll());
        if (byKey) Keybinds.message("Bot-Spiele werden beendet: " + n, "");
    }

    /** Zweimal druecken: true = jetzt beenden; false = erster Druck, der zweite zaehlt dann 3 Sekunden lang. */
    static boolean quitConfirmed(boolean byKey, long now) {
        if (byKey && quitTwice && now > quitArmed) {
            quitArmed = now + QUIT_WINDOW_MS;
            return false;
        }
        quitArmed = 0L;
        return true;
    }

    // ---------- Bot-Steuerung ----------

    /** Taste/Eintrag "Bot-Steuerung": laeuft im Spiel die Fernsteuerung, beendet die Taste sie, sonst Menue auf. */
    static void panelAction(Minecraft mc) {
        if (remote && mc.gui.screen() == null) {
            setRemote(false);
            Keybinds.message("Fernsteuerung aus", "");
            return;
        }
        mc.gui.setScreen(controlScreen(mc.gui.screen()));
    }

    /** Fernsteuerung an (fuer das gewaehlte Ziel) oder aus (die Bots lassen alles los). */
    static void setRemote(boolean on) {
        if (on) {
            remoteTarget = target;
            remote = true;
            if (MiscMods.swarmFollow) {
                followOff(); // Folgen schickt Laufbefehle und stoert die Fernsteuerung
                Swarm.stopAll();
            }
        } else if (remote) {
            remote = false;
            Swarm.remoteOff();
        }
    }

    private static void toggleFollow() {
        if (target == null ? MiscMods.swarmFollow : following(target)) {
            followOneOff(target, SwarmNet.workerNames());
            panelSay(null, "Folgen aus");
            return;
        }
        followOneOn(target, SwarmNet.workerNames());
        panelSay(null, target == null ? "Die Bots folgen dir" : target + ": " + Lang.t("folgt dir"));
    }

    /** Folgt dieser Bot gerade? */
    static boolean following(String n) {
        if (!MiscMods.swarmFollow || n == null) return false;
        return followTarget != null ? followTarget.equalsIgnoreCase(n) : !followSkip.contains(n.toLowerCase(Locale.ROOT));
    }

    /** Wem die Folgen-Zeilen gehen: null = allen (ein Rundruf), sonst genau diesen Bots. */
    static List<String> followers(List<String> workers) {
        if (followTarget != null) return List.of(followTarget);
        if (followSkip.isEmpty()) return null;
        List<String> out = new java.util.ArrayList<>();
        for (String n : workers) {
            if (!followSkip.contains(n.toLowerCase(Locale.ROOT))) out.add(n);
        }
        return out;
    }

    /** Alle Bots folgen. */
    static void followAllOn() {
        followTarget = null;
        followSkip.clear();
        MiscMods.swarmFollow = true;
        Swarm.followNow();
    }

    /** Dieser Bot folgt (null = alle); die anderen machen weiter wie bisher. */
    static void followOneOn(String n, List<String> workers) {
        if (n == null) {
            followAllOn();
            return;
        }
        if (MiscMods.swarmFollow && followTarget == null) {
            followSkip.remove(n.toLowerCase(Locale.ROOT));
        } else if (MiscMods.swarmFollow && !followTarget.equalsIgnoreCase(n)) {
            // ein zweiter Bot: alle folgen, ausser denen, die vorher nicht gefolgt sind
            followSkip.clear();
            for (String w : workers) {
                if (!w.equalsIgnoreCase(n) && !w.equalsIgnoreCase(followTarget)) followSkip.add(w.toLowerCase(Locale.ROOT));
            }
            followTarget = null;
        } else {
            followTarget = n;
            followSkip.clear();
            MiscMods.swarmFollow = true;
        }
        Swarm.followNow();
    }

    /** Dieser Bot hoert auf zu folgen und bleibt stehen (null = alle). Folgt keiner mehr, ist Folgen ganz aus. */
    static void followOneOff(String n, List<String> workers) {
        if (n == null) {
            followOff();
            return;
        }
        Swarm.unfollow(n);
        if (!following(n)) return;
        if (followTarget != null) {
            followOff();
            return;
        }
        followSkip.add(n.toLowerCase(Locale.ROOT));
        boolean any = false;
        for (String w : workers) any |= following(w);
        if (!any) followOff();
    }

    /** Folgen ganz aus: alle bleiben sofort stehen (auch, wenn es hier schon aus war). */
    static void followOff() {
        MiscMods.swarmFollow = false;
        followTarget = null;
        followSkip.clear();
        Swarm.followNow();
        Swarm.unfollow(null);
    }

    /** Rueckmeldung im Steuer-Menue (Fehler oder Erfolg), 5 Sekunden lang. */
    private static void panelSay(String error, String ok) {
        panelMsg = Lang.t(error != null ? error : ok);
        panelMsgAt = System.currentTimeMillis();
        Form.toast(panelMsg, error != null);
    }

    private static long quitClickAt;

    /** Spiel beenden im Steuer-Menue: der erste Klick fragt nach ("Sicher?"), der zweite beendet. */
    private static void panelQuit() {
        if (!panelQuitArmed()) {
            quitClickAt = System.currentTimeMillis();
            return;
        }
        quitClickAt = 0L;
        panelSay(Swarm.quit(target), "Wird beendet");
    }

    static boolean panelQuitArmed() {
        return System.currentTimeMillis() - quitClickAt <= QUIT_WINDOW_MS;
    }

    /** Bot-Steuerung: kompaktes Menue, um alle oder einen Bot schnell zu steuern. */
    static net.minecraft.client.gui.screens.Screen controlScreen(net.minecraft.client.gui.screens.Screen parent) {
        return new BotsScreen(parent, PANEL_NAME, f -> {
            Minecraft mc = Minecraft.getInstance();
            if (bot || !MiscMods.swarm || !SwarmNet.hosting()) {
                if (f instanceof BotsScreen bs) bs.listSig = null;
                f.customRow(42, y -> (g, ox, oy, mx, my) -> noControlCard(g, ox + f.contentX(), oy + y,
                        f.contentWidth()));
                f.wideButton("Bots-Menü öffnen", true, () -> mc.gui.setScreen(screen(f)), false);
                f.footer(null, null);
                return;
            }
            f.wantWidth(360);
            if (f instanceof BotsScreen bs && !f.measuringPass()) bs.listSig = listSignature();
            List<String> names = SwarmNet.workerNames();
            if (target != null && names.stream().noneMatch(n -> n.equalsIgnoreCase(target))) target = null;
            // Ziel: ein Klick auf "Alle Bots" oder einen Namen
            String[] labels = new String[names.size() + 1];
            labels[0] = Lang.t("Alle Bots");
            for (int i = 0; i < names.size(); i++) labels[i + 1] = names.get(i);
            f.chips(labels,
                    i -> i == 0 ? 0 : STATUS_COLOR[cardStatus(Swarm.state(names.get(i - 1)), System.currentTimeMillis())],
                    i -> i == 0 ? target == null : names.get(i - 1).equalsIgnoreCase(target),
                    i -> {
                        String now = i <= 0 || i > names.size() ? null : names.get(i - 1);
                        if (java.util.Objects.equals(now, target)) return;
                        target = now;
                        f.refresh(); // Karte darunter passt sich an
                    });
            // was das Ziel gerade macht
            Object hover = new Object();
            String shown = target;
            f.customRow(shown == null ? 42 : 52, y -> (g, ox, oy, mx, my) -> {
                if (shown == null) {
                    summaryCard(g, ox + f.contentX(), oy + y, f.contentWidth());
                } else {
                    drawCard(g, shown, ox + f.contentX(), oy + y, f.contentWidth(), 46, mx, my, hover);
                }
            });
            f.section("Bewegen");
            f.buttonRow(new String[] {"Zu mir laufen", "Folgen", "Anhalten"}, new Runnable[] {
                () -> panelSay(Swarm.call(mc, target), "Die Bots laufen zu dir"),
                Bots::toggleFollow,
                () -> {
                    followOneOff(target, SwarmNet.workerNames()); // Anhalten heisst auch: nicht mehr folgen
                    panelSay(Swarm.stop(target), "Angehalten");
                }
            }, new java.util.function.BooleanSupplier[] {null,
                () -> target == null ? MiscMods.swarmFollow : following(target), null});
            f.toggle("Beim Folgen fliegen", () -> followFly, v -> followFly = v, false);
            f.buttonRow(new String[] {"Springen", "Fernsteuerung"}, new Runnable[] {
                () -> panelSay(Swarm.jump(target), "Gesprungen"),
                () -> {
                    if (remote) {
                        setRemote(false);
                        panelSay(null, "Fernsteuerung aus");
                        return;
                    }
                    setRemote(true);
                    mc.gui.setScreen(null); // Menue zu, damit du laufen kannst
                    Integer k = Keybinds.get(PANEL_NAME);
                    Keybinds.message("Fernsteuerung an", k == null ? "" : Keybinds.keyName(k) + ": "
                            + Lang.t("wieder aus"));
                }
            }, new java.util.function.BooleanSupplier[] {null, () -> remote});
            f.toggle("Auch Klicks mitmachen (Schlagen, Benutzen)", () -> remoteClicks, v -> remoteClicks = v, false);
            f.note("Fernsteuerung: Die Bots machen deine Bewegungen nach. Die Taste für dieses Menü schaltet sie "
                    + "wieder aus.");
            f.section("Server");
            f.buttonRow(new String[] {"Auf den Server", "TPA zu mir", "Ausloggen"}, new Runnable[] {
                () -> panelSay(Swarm.joinTo(mc, target),
                        target == null ? "Die Bots kommen nacheinander auf den Server" : "Unterwegs auf den Server"),
                () -> panelSay(Swarm.tpaTo(mc, target), "TPA kommt gleich"),
                () -> panelSay(Swarm.leave(target), "Ausgeloggt")
            }, null);
            f.buttonRowStyled(List.of(() -> panelQuitArmed() ? "Sicher?" : "Spiel beenden"),
                    new Runnable[] {Bots::panelQuit},
                    new java.util.function.IntSupplier[] {() -> panelQuitArmed() ? Ui.STYLE_PRIMARY : Ui.STYLE_NORMAL});
            f.section("Farmen");
            f.choice("Farm", Swarm.FARMS, () -> farmKind, v -> farmKind = v, 0);
            if (farmKind == 0) {
                farmWhatRows(f, mc);
                f.choice("Abgeben", UNLOADS, () -> farmUnload, v -> farmUnload = v, 0);
                farmWayRows(f, mc);
            }
            f.buttonRow(new String[] {"Farmen starten", "Farmen stoppen"}, new Runnable[] {
                () -> {
                    if (target == null) farmClicked(true);
                    panelSay(Swarm.farmStart(target), "Die Bots farmen");
                },
                () -> {
                    if (target == null) farmClicked(false);
                    panelSay(Swarm.farmStop(target), "Farmen gestoppt");
                }
            }, new java.util.function.BooleanSupplier[] {
                () -> target == null ? farmShown() : farmingBot(target), null});
            f.section("Befehl");
            f.text("Befehl oder Nachricht", () -> MiscMods.swarmMessage, v -> MiscMods.swarmMessage = v, "", 256,
                    () -> "/spawn");
            f.buttonRow(new String[] {"Senden"}, new Runnable[] {() -> panelSay(Swarm.say(target), "Gesendet")}, null);
            // Schnellbefehle: die Knoepfe tragen den Befehl als Namen (einstellbar im Bots-Menue)
            List<String> quick = new java.util.ArrayList<>();
            for (String q : new String[] {quick1, quick2, quick3}) {
                if (q != null && !q.isBlank()) quick.add(q.strip());
            }
            if (!quick.isEmpty()) {
                Runnable[] run = new Runnable[quick.size()];
                for (int i = 0; i < run.length; i++) {
                    String q = quick.get(i);
                    run[i] = () -> panelSay(Swarm.sayText(target, q), "Gesendet");
                }
                f.buttonRow(quick.toArray(new String[0]), run, null);
            }
            f.wideButton("Alle Einstellungen (Bots-Menü)", false, () -> mc.gui.setScreen(screen(f)), true);
            f.footer(null, null);
        });
    }

    /** Oben in der Steuerung, wenn hier nichts zu steuern ist (Bot, aus oder startet gerade). */
    private static void noControlCard(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, int w) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        int color;
        String title;
        String sub;
        if (bot) {
            color = Ui.WARN_YELLOW;
            title = Lang.t("Dieses Spiel ist ein Bot");
            sub = Lang.t("Steuern geht nur vom Hauptaccount aus.");
        } else if (!MiscMods.swarm) {
            color = Ui.BAD_RED;
            title = Lang.t("Bots sind aus");
            sub = Lang.t("Im Bots-Menü unten „Aktiv“ einschalten.");
        } else {
            color = Ui.WARN_YELLOW;
            title = Lang.t("Bots starten");
            sub = Lang.t(SwarmNet.status());
        }
        Ui.card(g, x, y, w, 34, color, 0f);
        Ui.dot(g, x + 12, y + 11, color);
        Ui.fitPlain(g, font, title, x + 21, y + 7, w - 29, 0xFFFFFFFF, true);
        Ui.fitPlain(g, font, sub, x + 21, y + 20, w - 29, Ui.MUTED, true);
    }

    /** Kleine Anzeige oben, solange die Fernsteuerung laeuft. */
    static void renderHud(net.minecraft.client.gui.GuiGraphicsExtractor g, Minecraft mc) {
        if (!remote || !MiscMods.swarm || mc.player == null) return;
        Integer k = Keybinds.get(PANEL_NAME);
        String text = Lang.t("Fernsteuerung an") + " · " + (remoteTarget == null ? Lang.t("alle Bots") : remoteTarget)
                + (k == null ? "" : " · " + Keybinds.keyName(k) + ": " + Lang.t("wieder aus"));
        int w = mc.font.width(text) + 12;
        int x = (mc.getWindow().getGuiScaledWidth() - w) / 2;
        int y = 34;
        float[] at = HudPos.at(HudPos.REMOTE, x, y, w, 14); // frei verschoben?
        x = Math.round(at[0]);
        y = Math.round(at[1]);
        Ui.roundRect(g, x, y, w, 14, 5, 0xB0000000);
        Ui.text(g, mc.font, text, x + 6, y + 3, Theme.accent(), true);
    }

    /** Modul "Weiche Bewegungen" (dieses Spiel): Drehtempo und was dazugehoert. */
    static net.minecraft.client.gui.screens.Screen smoothScreen(net.minecraft.client.gui.screens.Screen parent) {
        return new ModuleScreen(parent, "Weiche Bewegungen", f -> {
            f.description("Module, die deinen Blick drehen, drehen ihn weich: sanft anlaufen und vor dem Ziel weich "
                    + "abbremsen, statt in großen Sprüngen.");
            f.section("Allgemein");
            f.slider("Drehtempo (°/Tick)", 3, 180, () -> smoothSelfSpeed, v -> smoothSelfSpeed = v, 12);
            f.note("Kleiner = weicher, größer = schneller.");
            f.note("Gilt für Rohstoff-Farm, Tunnel Miner, Debris Miner, Bereich abbauen, Holz entrinden, Laufen und "
                    + "Folgen, Auto Fish, Rotation, Anti Afk und Auto Wasp.");
            f.note("Nicht für Kill Aura und Scaffold, und nie, wenn es eilt: raus aus der Lava, Auftauchen, weg vom "
                    + "Creeper, Pearl Pull.");
            f.note("Die Bots stellst du im Bots-Menü unter „Einstellungen“ ein.");
            f.footer(() -> smoothSelf, v -> smoothSelf = v);
        });
    }

    /** Name der Beenden-Taste ("keine", wenn sie entfernt wurde). */
    private static String quitKeyName() {
        Integer k = Keybinds.get(QUIT_NAME);
        return k == null ? Lang.t("keine") : Keybinds.keyName(k);
    }

    // ---------- Bots-Menue ----------

    /** Gewaehlter Reiter im Bots-Menue (0 Bots, 1 Farmen, 2 Befehle, 3 Einstellungen), wird gemerkt. */
    public static int tab = 0;
    static final String[] TABS = {"Bots", "Farmen", "Befehle", "Einstellungen"};
    private static final String[][] TAB_ICONS = {Ui.ICON_BOTS, Ui.ICON_FARM, Ui.ICON_CMD, Ui.ICON_GEAR};
    static final int CARD_H = 64;
    /** Status einer Bot-Karte: 0 keine Meldung, 1 auf dem Server, 2 im Menue, 3 antwortet nicht. */
    static final String[] STATUS_TEXT = {"Keine Meldung", "Auf dem Server", "Im Menü", "Antwortet nicht"};
    private static final int[] STATUS_COLOR = {0xFF9A93AE, Ui.OK_GREEN, Ui.WARN_YELLOW, Ui.BAD_RED};
    private static final Map<String, Long> quitAsk = new java.util.HashMap<>();
    private static long quitAllAsk;

    /** Knopf in einer Bot-Karte: Beschriftung und Stil werden laufend gelesen. */
    private record Btn(java.util.function.Supplier<String> label, java.util.function.IntSupplier style,
            Runnable action) {
        static Btn of(String label, Runnable action) {
            return new Btn(() -> label, () -> Ui.STYLE_NORMAL, action);
        }
    }

    static int cardStatus(Swarm.BotState st, long now) {
        if (st == null) return 0;
        if (now - st.time() > 10_000L) return 3;
        return st.online() ? 1 : 2;
    }

    /** Zweite Zeile einer Bot-Karte: wo er gerade ist. */
    static String whereText(Swarm.BotState st) {
        if (st == null) return Lang.t("Wartet auf die erste Meldung");
        if (!st.online()) return Lang.t("Im Menü, auf keinem Server");
        String srv = st.server().isEmpty() ? Lang.t("Einzelspieler") : st.server();
        return srv + " · " + Swarm.worldName(st.dim()) + " · " + st.x() + " " + st.y() + " " + st.z();
    }

    /** Leben in Herzen: 19 -> "9,5". */
    static String hearts(int hp) {
        if (hp <= 0) return Lang.t("Tot");
        return hp % 2 == 0 ? Integer.toString(hp / 2) : (hp / 2) + ",5";
    }

    /** Erster Klick auf "Beenden" fragt nach ("Sicher?"), der zweite innerhalb von 3 Sekunden beendet. */
    static boolean quitArmed(String name, long now) {
        Long at = quitAsk.get(name.toLowerCase(Locale.ROOT));
        return at != null && now - at <= QUIT_WINDOW_MS;
    }

    private static void quitClick(String name) {
        long now = System.currentTimeMillis();
        String key = name.toLowerCase(Locale.ROOT);
        if (!quitArmed(name, now)) {
            quitAsk.put(key, now);
            return;
        }
        quitAsk.remove(key);
        panelSay(Swarm.quitOne(name), name + ": " + Lang.t("wird beendet"));
    }

    static boolean quitAllArmed() {
        return System.currentTimeMillis() - quitAllAsk <= QUIT_WINDOW_MS;
    }

    private static void quitAllClick() {
        if (!quitAllArmed()) {
            quitAllAsk = System.currentTimeMillis();
            return;
        }
        quitAllAsk = 0L;
        panelSay(Swarm.quitAll(), "Bot-Spiele werden beendet");
    }

    private static boolean farmingBot(String name) {
        Swarm.BotState st = Swarm.state(name);
        return st != null && st.farming();
    }

    // Knoepfe fuer alle zeigen, was die Bots melden. Kurz nach einem Klick zaehlt der Klick (bis die Meldung da ist).
    private static long farmWantUntil;
    private static boolean farmWant;
    private static long jumpWantUntil;
    private static boolean jumpWant;

    /** Farmen gerade alle Bots, die auf einem Server sind? */
    static boolean farmShown() {
        if (System.currentTimeMillis() < farmWantUntil) return farmWant;
        int online = 0;
        for (String n : SwarmNet.workerNames()) {
            Swarm.BotState st = Swarm.state(n);
            if (st == null || !st.online()) continue;
            online++;
            if (!st.farming()) return false;
        }
        return online > 0;
    }

    private static void farmClicked(boolean on) {
        farmWant = on;
        farmWantUntil = System.currentTimeMillis() + 3000L;
    }

    /** Springt gerade mindestens ein Bot dauernd? */
    static boolean jumpShown() {
        if (System.currentTimeMillis() < jumpWantUntil) return jumpWant;
        for (String n : SwarmNet.workerNames()) {
            Swarm.BotState st = Swarm.state(n);
            if (st != null && st.online() && st.jumpLoop()) return true;
        }
        return false;
    }

    /** Dauerspringen so schalten, wie es gerade nicht angezeigt wird. */
    static String jumpClick() {
        boolean on = !jumpShown();
        jumpWant = on;
        jumpWantUntil = System.currentTimeMillis() + 3000L;
        return Swarm.jumpLoopSet(on);
    }

    /** Kurzes Wort fuer das, was ein Bot gerade wirklich macht (aus seiner eigenen Meldung). */
    static String actLabel(String act) {
        return switch (act == null ? "" : act) {
            case "folgt" -> "folgt dir";
            case "folgt_nicht" -> "folgt nicht";
            case "laeuft" -> "läuft zu dir";
            case "ziel" -> "läuft zum Ziel";
            case "farm" -> "farmt";
            case "tpa" -> "wartet auf TPA";
            case "tpa_ok" -> "angekommen";
            case "tpa_fail" -> "kein Teleport";
            case "fern" -> "ferngesteuert";
            case "spieler" -> "folgt einem Spieler";
            case "walk" -> "Auto Walk";
            case "springt" -> "springt";
            case "sammelt" -> "holt seine Sachen";
            case "steht" -> "steht";
            default -> "";
        };
    }

    /** Farbe dazu: wartet gelb, Problem rot, angekommen gruen, steht grau, sonst die Akzentfarbe. */
    static int actColor(String act) {
        return switch (act == null ? "" : act) {
            case "tpa" -> Ui.WARN_YELLOW;
            case "tpa_fail", "folgt_nicht" -> Ui.BAD_RED;
            case "tpa_ok" -> Ui.OK_GREEN;
            case "steht" -> Ui.MUTED;
            default -> Theme.accent();
        };
    }

    // ---------- Bot-Liste im HUD und Ausbeute ----------

    /** Bot-Liste im HUD: nur beim Hauptaccount und nur mit verbundenen Bots. */
    static boolean hudVisible() {
        return hud && MiscMods.swarm && SwarmNet.hosting() && SwarmNet.workerCount() > 0;
    }

    /** Je Bot eine Zeile {Name, was er gerade macht} und ihre Farbe; zuletzt die Ausbeute aller zusammen. */
    static List<String[]> hudLines(List<Integer> colors) {
        List<String[]> lines = new java.util.ArrayList<>();
        long now = System.currentTimeMillis();
        long sum = 0;
        int farming = 0;
        for (String n : SwarmNet.workerNames()) {
            Swarm.BotState st = Swarm.state(n);
            int status = cardStatus(st, now);
            String act = status == 1 ? actLabel(st.act()) : "";
            String v;
            int c;
            if (act.isEmpty()) {
                v = Lang.t(STATUS_TEXT[status]);
                c = STATUS_COLOR[status];
            } else {
                v = Lang.t(act);
                c = actColor(st.act());
                long r = perHour(st);
                String doing = r <= 0 && "farm".equals(st.act()) ? farmAction(st.detail()) : "";
                if (!doing.isEmpty()) {
                    v += " · " + doing; // bringt (noch) nichts: lieber zeigen, was er gerade macht
                } else if (r >= 0) {
                    v += " · " + InfoHud.num(r) + "/h";
                }
                if (r >= 0) {
                    sum += r;
                    farming++;
                }
            }
            lines.add(new String[] {n, v});
            colors.add(c);
        }
        if (farming > 1) {
            lines.add(new String[] {Lang.t("Zusammen"), InfoHud.num(sum) + "/h"});
            colors.add(0xFFFFFFFF);
        }
        return lines;
    }

    /** Aus der Statuszeile der Farm ("Rohstoff-Farm · Läuft hin · 12 in der Nähe ..."): nur, was er gerade tut. */
    static String farmAction(String detail) {
        if (detail == null || detail.isBlank()) return "";
        String[] parts = detail.split(" · ");
        int i = parts.length > 1 && parts[0].trim().equals(Lang.t("Rohstoff-Farm")) ? 1 : 0;
        String a = parts[i].trim();
        return a.length() > 28 ? a.substring(0, 28) : a;
    }

    /** Gefarmte Items pro Stunde, -1 = unbekannt (farmt nicht oder noch keine Minute). */
    static long perHour(Swarm.BotState st) {
        if (st == null || !st.online() || !st.farming() || st.gotSecs() < 60) return -1;
        return st.got() * 3600L / st.gotSecs();
    }

    // ---------- Warnungen (Hauptaccount) ----------

    private static final Map<String, String> watch = new java.util.HashMap<>();   // Name -> zuletzt gesehene Probleme
    private static final Map<String, Long> warnedAt = new java.util.HashMap<>();  // "Name|Art" -> wann gewarnt
    private static final Map<String, Long> goneOk = new java.util.HashMap<>();    // Name ("" = alle) -> erwartet bis
    private static int warnWait;

    /** Host: dieser Bot (null = alle) geht gleich absichtlich (Ausloggen, Beenden, Serverwechsel). */
    static void expectGone(String name) {
        goneOk.put(name == null ? "" : name.toLowerCase(Locale.ROOT), System.currentTimeMillis() + 60_000L);
    }

    static boolean goneExpected(String name, long now) {
        Long all = goneOk.get("");
        Long one = goneOk.get(name.toLowerCase(Locale.ROOT));
        return all != null && all > now || one != null && one > now;
    }

    /**
     * Probleme, die man an der Meldung sieht: t = gestorben, s = steckt fest, v = Lager voll, w = kein Werkzeug,
     * k = vom Server getrennt, l = antwortet nicht.
     */
    static String watchFlags(Swarm.BotState st, long now) {
        if (st == null) return "";
        StringBuilder b = new StringBuilder();
        for (char c : new char[] {'t', 's', 'v', 'w', 'k', 'z', 'p'}) {
            if (st.flags().indexOf(c) >= 0) b.append(c);
        }
        if (cardStatus(st, now) == 3) b.append('l');
        return b.toString();
    }

    /** Was in now dazugekommen ist (je Buchstabe). */
    static String newFlags(String before, String now) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < now.length(); i++) {
            if (before.indexOf(now.charAt(i)) < 0) b.append(now.charAt(i));
        }
        return b.toString();
    }

    /** Text einer Warnung (uebersetzt); g = Verbindung zum Bot weg. */
    static String warnText(char kind, String name) {
        String t = switch (kind) {
            case 't' -> "# ist gestorben";
            case 's' -> "# steckt fest";
            case 'v' -> "Lager voll: # findet keine Kiste mit Platz";
            case 'w' -> "# hat kein passendes Werkzeug";
            case 'z' -> "# läuft gerade sehr langsam (PC ausgelastet?)";
            case 'p' -> "# darf hier wohl nicht abbauen (geschütztes Gebiet?)";
            case 'k' -> "# wurde vom Server getrennt";
            case 'l' -> "# antwortet nicht mehr";
            default -> "Verbindung zu # verloren";
        };
        return Lang.t(t).replace("#", name);
    }

    /** Host, jeden Tick: neue Probleme der Bots melden (Chat, Hinweis, Ton), je Bot und Art hoechstens jede Minute. */
    static void warnTick(Minecraft mc) {
        if (!warn || !MiscMods.swarm || !SwarmNet.hosting()) {
            watch.clear();
            return;
        }
        if (++warnWait < 10) return;
        warnWait = 0;
        long now = System.currentTimeMillis();
        List<String> names = SwarmNet.workerNames();
        for (String n : names) {
            String f = watchFlags(Swarm.state(n), now);
            String before = watch.put(n, f);
            if (before == null) continue; // gerade erst dazugekommen: nur merken
            String fresh = newFlags(before, f);
            for (int i = 0; i < fresh.length(); i++) {
                char k = fresh.charAt(i);
                if (k == 'k' && goneExpected(n, now)) continue; // Serverwechsel oder ausgeloggt
                warnOnce(mc, n, k, now);
            }
        }
        for (var it = watch.keySet().iterator(); it.hasNext();) {
            String n = it.next();
            if (names.contains(n)) continue;
            it.remove();
            if (!goneExpected(n, now)) warnOnce(mc, n, 'g', now);
        }
        goneOk.values().removeIf(t -> t <= now);
    }

    private static void warnOnce(Minecraft mc, String name, char kind, long now) {
        String key = name + "|" + kind;
        Long last = warnedAt.get(key);
        if (last != null && now - last < 60_000L) return;
        warnedAt.put(key, now);
        String text = warnText(kind, name);
        // "Bot ist weg" steht dann schon im Chat (Melden, wenn Bots kommen oder gehen): nur Hinweis und Ton
        boolean chat = kind != 'g' || !announce;
        if (chat && mc.player != null) mc.player.sendSystemMessage(Lang.literal("§e1912: ⚠ " + text));
        Keybinds.message("⚠ " + text, "Bots");
        if (warnSound) {
            mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                    net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING, 0.6f, 0.25f));
        }
        webhookSend("⚠ " + text, null); // auch an Discord, wenn ein Webhook eingetragen ist
    }

    // ---------- Warnungen an Discord (Webhook) ----------

    private static java.util.concurrent.ExecutorService hookPool;
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> hookQueue =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final java.util.concurrent.atomic.AtomicBoolean hookPending =
            new java.util.concurrent.atomic.AtomicBoolean();

    /** Nur echte Discord-Webhook-Adressen: dorthin und nirgends sonst wird gesendet. */
    static boolean webhookValid(String url) {
        return url != null && url.trim().matches("https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api/(?:v\\d{1,2}/)?"
                + "webhooks/\\d{5,30}/[A-Za-z0-9_-]{20,120}");
    }

    /** Text als JSON-Zeichenkette (mit Anfuehrungszeichen). */
    static String jsonString(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }

    /** Die Nachricht fuer Discord: ohne Erwaehnungen (niemand wird angepingt), Absender "1912 Bots". */
    static String webhookBody(String text) {
        String t = text.length() > 1900 ? text.substring(0, 1900) : text;
        t = t.replaceAll("([\\\\*_~`|>])", "\\\\$1"); // Namen wie a__b nicht als Formatierung lesen
        return "{\"username\":\"1912 Bots\",\"allowed_mentions\":{\"parse\":[]},\"content\":" + jsonString(t) + "}";
    }

    /** JSON per POST senden; Antwort-Code (wirft bei Netzfehlern). */
    static int postJson(String url, byte[] body) throws java.io.IOException {
        var c = (java.net.HttpURLConnection) java.net.URI.create(url).toURL().openConnection();
        try {
            c.setRequestMethod("POST");
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("User-Agent", "1912-Utilities");
            try (var o = c.getOutputStream()) {
                o.write(body);
            }
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }

    /** Senden mit bis zu zwei neuen Versuchen, wenn Discord "zu viele" meldet (429); -1 = nicht erreichbar. */
    private static int postRetry(String url, String text) {
        byte[] body = webhookBody(text).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (int i = 0; ; i++) {
            int code;
            try {
                code = postJson(url, body);
            } catch (java.io.IOException | RuntimeException e) {
                code = -1;
            }
            if (code != 429 || i >= 2) return code;
            try {
                Thread.sleep(2500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return code;
            }
        }
    }

    /** Was in kurzer Zeit zusammenkommt (z.B. alle Bots auf einmal getrennt), geht als eine Nachricht raus. */
    static java.util.List<String> joinLines(java.util.List<String> lines, int max) {
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (String s : lines) {
            if (b.length() > 0 && b.length() + 1 + s.length() > max) {
                out.add(b.toString());
                b.setLength(0);
            }
            if (b.length() > 0) b.append('\n');
            b.append(s);
        }
        if (b.length() > 0) out.add(b.toString());
        return out;
    }

    private static void flushHooks(String url) {
        try {
            Thread.sleep(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        hookPending.set(false);
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String s; (s = hookQueue.poll()) != null; ) lines.add(s);
        for (String msg : joinLines(lines, 1900)) postRetry(url, msg);
    }

    /**
     * Im Hintergrund an den eingetragenen Webhook senden. done (darf null sein) bekommt im Spiel-Thread null, wenn es
     * geklappt hat, sonst den Grund. Ohne done (Warnungen) wird kurz gesammelt und gebuendelt gesendet.
     */
    static void webhookSend(String text, java.util.function.Consumer<String> done) {
        String url = webhook == null ? "" : webhook.trim();
        if (url.isEmpty() && done == null) return;
        if (!webhookValid(url)) {
            if (done != null) done.accept(Lang.t("Keine gültige Discord-Webhook-Adresse"));
            return;
        }
        if (hookPool == null) {
            hookPool = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "1912 Discord");
                t.setDaemon(true);
                return t;
            });
        }
        if (done == null) {
            hookQueue.add(text);
            if (hookPending.compareAndSet(false, true)) hookPool.execute(() -> flushHooks(url));
            return;
        }
        hookPool.execute(() -> {
            int c = postRetry(url, text);
            Minecraft.getInstance().execute(() -> done.accept(c >= 200 && c < 300 ? null
                    : c < 0 ? Lang.t("Discord nicht erreichbar")
                    : Lang.t("Discord antwortet mit Fehler #").replace("#", Integer.toString(c))));
        });
    }

    private static void toggleFarm(String name) {
        if (farmingBot(name)) {
            panelSay(Swarm.farmStop(name), name + ": " + Lang.t("Farmen gestoppt"));
        } else {
            panelSay(Swarm.farmStart(name), name + ": " + Lang.t("farmt"));
        }
    }

    /** RAM dieses Spiels: "1,2/3,0 GB". */
    private static String ownRam() {
        Runtime rt = Runtime.getRuntime();
        long total = rt.totalMemory() >> 20;
        long used = (rt.totalMemory() - rt.freeMemory()) >> 20;
        return Swarm.gb(used) + "/" + Swarm.gb(total) + " GB";
    }

    static net.minecraft.client.gui.screens.Screen screen(net.minecraft.client.gui.screens.Screen parent) {
        capturing = false;
        return new BotsScreen(parent, f -> {
            if (bot) {
                botView(f);
            } else {
                hostView(f);
            }
            f.footer(() -> MiscMods.swarm, v -> MiscMods.swarm = v);
        });
    }

    // ---------- Ansicht auf einem Bot ----------

    private static void botView(ModuleScreen f) {
        if (f instanceof BotsScreen bs) bs.listSig = null;
        f.customRow(42, y -> (g, ox, oy, mx, my) -> botStatusCard(g, ox + f.contentX(), oy + y, f.contentWidth()));
        f.section("Dieses Spiel");
        f.toggle("Ich bin ein Bot", () -> bot, v -> {
            setBot(v);
            f.refresh();
        }, false);
        f.text("Hauptaccount", Bots::mainField, Bots::setMainField, "", 16, () -> "Standard"); // Hinweis wird uebersetzt
        f.section("Bot");
        f.toggle("Leistungsmodus", () -> botPerf, v -> botPerf = v, true);
        f.toggle("Online bleiben", () -> keepOnline, v -> keepOnline = v, true);
        f.toggle("RAM sparen", () -> ramSaver, v -> ramSaver = v, true);
        f.toggle("Bild aus, wenn das Fenster hinten ist", () -> hideView, v -> hideView = v, true);
        f.toggle("TPA-Menü selbst bestätigen", () -> MiscMods.tpaConfirm, v -> MiscMods.tpaConfirm = v, true);
        f.section("Bewegungen");
        f.toggle("Weiche Bewegungen", () -> smoothMoves, v -> smoothMoves = v, true);
        f.slider("Drehtempo (°/Tick)", 3, 180, () -> smoothSpeed, v -> smoothSpeed = v, 12);
        f.sectionClosed("Was das macht");
        f.note("Leistungsmodus: Sichtweite 2, 10 FPS, kein Ton. Beim Ausschalten kommt alles zurück.");
        f.note("Bild aus: Ist das Fenster hinten, zeichnet der Bot nichts. Klickst du hinein, ist das Bild sofort da.");
        f.note("RAM sparen: räumt regelmäßig auf und gibt freien Speicher an Windows zurück.");
        f.note(() -> Lang.t(packMode == 0 ? "Das Ressourcenpaket des Servers lädt dieser Bot wie gewohnt."
                : "Das Ressourcenpaket des Servers lädt ein Bot nicht. Das spart das lange Neuladen."));
        f.note("Dieses Spiel merkt sich, dass es ein Bot ist, und startet beim nächsten Mal gleich so.");
        f.note("Online bleiben: wiederbeleben, nach einem Rauswurf neu verbinden, nicht wegen AFK fliegen.");
        f.note("Der Bot gehorcht nur dem Hauptaccount und meldet ihm alle 2 Sekunden, wie es ihm geht.");
    }

    /** Oben auf dem Bot: mit wem er verbunden ist. */
    private static void botStatusCard(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, int w) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        String h = Swarm.hostName();
        String main = mainName == null ? "" : mainName.strip();
        int color;
        String title;
        String sub;
        if (!MiscMods.swarm) {
            color = Ui.BAD_RED;
            title = Lang.t("Bot ist aus");
            sub = Lang.t("Unten „Aktiv“ einschalten.");
        } else if (h.isEmpty()) {
            color = Ui.WARN_YELLOW;
            title = Lang.t("Wartet auf") + " " + (main.isEmpty() || mainIsDefault() ? Lang.t("den Hauptaccount") : main);
            sub = Lang.t("Dort muss „Bots“ an sein und „Ich bin ein Bot“ aus.");
        } else if (!main.isEmpty() && !main.equalsIgnoreCase(h)) {
            color = Ui.BAD_RED;
            title = Lang.t("Verbunden mit") + " " + h;
            sub = Lang.t("Das ist nicht dein Hauptaccount: Befehle werden ignoriert.");
        } else {
            color = Ui.OK_GREEN;
            // beim eigenen Hauptaccount keinen Namen zeigen
            title = isMain(h) ? Lang.t("Verbunden mit dem Hauptaccount") : Lang.t("Verbunden mit") + " " + h;
            sub = Lang.t("Macht gerade:") + " " + Lang.t(actLabel(Swarm.activityCode(System.currentTimeMillis())))
                    + " · RAM " + ownRam();
        }
        Ui.card(g, x, y, w, 34, color, 0f);
        Ui.dot(g, x + 12, y + 11, color);
        Ui.fitPlain(g, font, title, x + 21, y + 7, w - 29, 0xFFFFFFFF, true);
        Ui.fitPlain(g, font, sub, x + 21, y + 20, w - 29, Ui.MUTED, true);
    }

    // ---------- Ansicht auf dem Hauptaccount ----------

    private static void hostView(ModuleScreen f) {
        Minecraft mc = Minecraft.getInstance();
        f.forceSearch();
        f.wantWidth(360);
        // bei der Suche alle Reiter durchsuchen; beim Messen alle messen (gleiche Breite fuer jeden Reiter)
        boolean all = f.searching() || f.measuringPass();
        tab = Math.floorMod(tab, TABS.length);
        if (f instanceof BotsScreen bs && !f.measuringPass()) bs.listSig = all || tab <= 1 ? listSignature() : null;
        f.tabs(TABS, TAB_ICONS, () -> tab, v -> tab = v);
        if (all || tab == 0) botsTab(f, mc);
        if (all || tab == 1) farmTab(f, mc);
        if (all || tab == 2) commandsTab(f);
        if (all || tab == 3) settingsTab(f);
    }

    private static void botsTab(ModuleScreen f, Minecraft mc) {
        f.customRow(42, y -> (g, ox, oy, mx, my) -> summaryCard(g, ox + f.contentX(), oy + y, f.contentWidth()));
        List<String> names = SwarmNet.workerNames();
        f.section("Deine Bots");
        if (names.isEmpty()) {
            f.note("Auf jedem Zweitaccount dieses Menü öffnen und dort „Dieses Spiel ist ein Bot“ klicken.");
            f.wideButton("Dieses Spiel ist ein Bot", false, () -> {
                setBot(true);
                f.refresh();
            }, true);
        }
        for (String n : names) botCard(f, mc, n);
        if (names.isEmpty()) return; // ohne Bots keine Knoepfe fuer alle
        f.section("Alle Bots");
        f.buttonRow(new String[] {"Zu mir laufen", "Folgen", "Anhalten"}, new Runnable[] {
            () -> panelSay(Swarm.callAll(mc), "Die Bots laufen zu dir"),
            () -> {
                if (MiscMods.swarmFollow) {
                    followOff();
                    panelSay(null, "Folgen aus");
                    return;
                }
                followAllOn();
                panelSay(null, "Die Bots folgen dir");
            },
            () -> {
                followOff();
                panelSay(Swarm.stopAll(), "Angehalten");
            }
        }, new java.util.function.BooleanSupplier[] {null, () -> MiscMods.swarmFollow, null});
        f.toggle("Beim Folgen fliegen", () -> followFly, v -> followFly = v, false);
        f.buttonRow(new String[] {"TPA zu mir", "Auf den Server", "Ausloggen"}, new Runnable[] {
            () -> panelSay(Swarm.tpaAll(mc), "TPA kommt gleich"),
            () -> panelSay(Swarm.joinAll(mc), "Die Bots kommen nacheinander auf den Server"),
            () -> panelSay(Swarm.leaveAll(), "Ausgeloggt")
        }, null);
        f.note(TPA_NOTE);
        f.note("Beim Folgen fliegen: Die Bots schalten Flight an und fliegen dir hinterher. Hörst du auf, landen sie "
                + "und Flight geht wieder aus.");
        List<java.util.function.Supplier<String>> last = List.of(() -> "Springen", () -> "Dauerspringen",
                () -> quitAllArmed() ? "Sicher?" : "Alle beenden");
        f.buttonRowStyled(last, new Runnable[] {
            () -> panelSay(Swarm.jumpAll(), "Gesprungen"),
            () -> panelSay(jumpClick(), jumpShown() ? "Dauerspringen an" : "Dauerspringen aus"),
            Bots::quitAllClick
        }, new java.util.function.IntSupplier[] {
            () -> Ui.STYLE_NORMAL,
            () -> jumpShown() ? Ui.STYLE_ON : Ui.STYLE_NORMAL,
            () -> quitAllArmed() ? Ui.STYLE_PRIMARY : Ui.STYLE_NORMAL});
        f.wideButton("Bot-Steuerung öffnen", true, () -> mc.gui.setScreen(controlScreen(f)), true);
    }

    /** Oben im Reiter "Bots": wie viele da sind, was sie machen, RAM zusammen. */
    private static void summaryCard(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, int w) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        List<String> names = SwarmNet.workerNames();
        long now = System.currentTimeMillis();
        int online = 0;
        int farm = 0;
        int late = 0;
        int follow = 0;
        int tpa = 0;
        long ram = 0;
        long rate = 0;
        for (String n : names) {
            Swarm.BotState st = Swarm.state(n);
            if (st == null) continue;
            if (cardStatus(st, now) == 3) late++;
            if (st.online()) online++;
            if (st.farming()) farm++;
            if (st.memTotal() > 0) ram += st.memTotal();
            if (cardStatus(st, now) == 1 && "folgt".equals(st.act())) follow++;
            if (cardStatus(st, now) == 1 && "tpa".equals(st.act())) tpa++;
            long r = cardStatus(st, now) == 1 ? perHour(st) : -1;
            if (r > 0) rate += r;
        }
        boolean on = MiscMods.swarm && SwarmNet.hosting();
        int color = !on ? Ui.BAD_RED : names.isEmpty() || late > 0 ? Ui.WARN_YELLOW : Ui.OK_GREEN;
        Ui.card(g, x, y, w, 34, color, 0f);
        Ui.dot(g, x + 12, y + 11, color);
        int right = x + w - 7;
        if (on && ram > 0) right -= Ui.pillRight(g, font, "RAM " + Swarm.gb(ram) + " GB", right, y + 5, 0xFF7FB8FF) + 4;
        String title;
        String sub;
        if (!MiscMods.swarm) {
            title = Lang.t("Bots sind aus");
            sub = Lang.t("Unten „Aktiv“ einschalten.");
        } else if (!on) {
            title = Lang.t("Bots starten");
            sub = Lang.t(SwarmNet.status());
        } else if (names.isEmpty()) {
            title = Lang.t("Noch keine Bots verbunden");
            sub = Lang.t("Zweitaccounts melden sich über deinen PC an.");
        } else {
            title = names.size() == 1 ? Lang.t("1 Bot verbunden")
                    : Lang.t("# Bots verbunden").replace("#", Integer.toString(names.size()));
            sub = online + " " + Lang.t("auf einem Server");
            if (farm > 0) sub += " · " + farm + " " + Lang.t(farm == 1 ? "farmt" : "farmen");
            if (follow > 0) sub += " · " + follow + " " + Lang.t(follow == 1 ? "folgt dir" : "folgen dir");
            if (tpa > 0) sub += " · " + tpa + " " + Lang.t(tpa == 1 ? "wartet auf TPA" : "warten auf TPA");
            if (rate > 0) sub += " · " + Lang.t("zusammen") + " " + InfoHud.num(rate) + "/h";
            int wait = Swarm.queued();
            if (wait > 0) sub += " · " + wait + " " + Lang.t(wait == 1 ? "wartet auf den Server" : "warten auf den Server");
            if (late > 0) sub += " · " + late + " " + Lang.t(late == 1 ? "antwortet nicht" : "antworten nicht");
        }
        Ui.fitPlain(g, font, title, x + 21, y + 7, right - x - 25, 0xFFFFFFFF, true);
        Ui.fitPlain(g, font, sub, x + 21, y + 20, w - 29, Ui.MUTED, true);
    }

    /** Eine Karte je Bot: Status, wo er ist, Leben, Hunger, RAM und seine eigenen Knoepfe. */
    private static void botCard(ModuleScreen f, Minecraft mc, String n) {
        int x0 = f.contentX();
        int w = f.contentWidth();
        Swarm.BotState st0 = Swarm.state(n);
        boolean online = st0 != null && st0.online();
        Object hover = new Object();
        f.customRow(CARD_H + 6, y -> (g, ox, oy, mx, my) -> drawCard(g, n, ox + x0, oy + y, w, CARD_H, mx, my, hover),
                y -> {
            List<Btn> bs = new java.util.ArrayList<>();
            if (online) {
                bs.add(Btn.of("TPA", () -> panelSay(Swarm.tpaOne(mc, n), n + ": " + Lang.t("TPA kommt gleich"))));
                bs.add(Btn.of("Zu mir", () -> panelSay(Swarm.call(mc, n), n + ": " + Lang.t("läuft zu dir"))));
                bs.add(new Btn(() -> "Farmen", () -> farmingBot(n) ? Ui.STYLE_ON : Ui.STYLE_NORMAL,
                        () -> toggleFarm(n)));
                bs.add(Btn.of("Ausloggen", () -> panelSay(Swarm.leave(n), n + ": " + Lang.t("ausgeloggt"))));
            } else {
                bs.add(Btn.of("Auf den Server",
                        () -> panelSay(Swarm.joinOne(mc, n), n + ": " + Lang.t("unterwegs auf den Server"))));
            }
            bs.add(Btn.of("Steuern", () -> {
                target = n;
                mc.gui.setScreen(controlScreen(f));
            }));
            bs.add(new Btn(() -> quitArmed(n, System.currentTimeMillis()) ? "Sicher?" : "Beenden",
                    () -> quitArmed(n, System.currentTimeMillis()) ? Ui.STYLE_PRIMARY : Ui.STYLE_NORMAL,
                    () -> quitClick(n)));
            int inner = w - 16;
            int k = bs.size();
            int bw = (inner - (k - 1) * 4) / k;
            for (int i = 0; i < k; i++) {
                int bwi = i == k - 1 ? inner - (k - 1) * (bw + 4) : bw;
                Btn b = bs.get(i);
                f.rowButton(x0 + 8 + i * (bw + 4), y + CARD_H - 22, bwi, 16, b.label(), b.style(), b.action());
            }
        });
    }

    private static void drawCard(net.minecraft.client.gui.GuiGraphicsExtractor g, String n, int x, int y, int w, int h,
            int mx, int my, Object hover) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        long now = System.currentTimeMillis();
        Swarm.BotState st = Swarm.state(n);
        int status = cardStatus(st, now);
        int color = STATUS_COLOR[status];
        boolean over = mx >= x && mx < x + w && my >= y && my < y + h;
        float hv = Ui.ease(hover, 0, over ? 1f : 0f, 0.25f);
        Ui.card(g, x, y, w, h, color, hv);
        Ui.dot(g, x + 12, y + 10, color);
        int right = x + w - 7;
        // auf dem Server: was er gerade wirklich macht (meldet er selbst), sonst, wo er ist
        String act = status == 1 ? actLabel(st.act()) : "";
        long rate = status == 1 ? perHour(st) : -1;
        if (!act.isEmpty() && rate >= 0) act = Lang.t(act) + " · " + InfoHud.num(rate) + "/h"; // Ausbeute beim Farmen
        if (!act.isEmpty()) {
            right -= Ui.pillRight(g, font, act, right, y + 4, actColor(st.act())) + 4;
        } else {
            right -= Ui.pillRight(g, font, STATUS_TEXT[status], right, y + 4, color) + 4;
            if (st != null && st.farming()) right -= Ui.pillRight(g, font, "farmt", right, y + 4, Theme.accent()) + 4;
        }
        Ui.fitPlain(g, font, n, x + 21, y + 6, right - x - 25, 0xFFFFFFFF, true);
        int pos = Swarm.queuePos(n);
        String where = pos > 0 && (st == null || !st.online())
                ? Lang.t("Kommt gleich auf den Server (Platz #)").replace("#", Integer.toString(pos)) : whereText(st);
        if (status == 1 && !st.detail().isEmpty()) where = st.detail() + " · " + where;
        Ui.fitPlain(g, font, where, x + 21, y + 19, w - 29, Ui.MUTED, true);
        int sy = y + 31;
        int sx = x + 21;
        int col = (w - 29 - 20) / 3;
        if (st != null && st.online()) {
            stat(g, font, Ui.ICON_HEART, 0xFFFF5A64, sx, sy, col, st.hp() / 20f, hearts(st.hp()));
            stat(g, font, Ui.ICON_FOOD, 0xFFE8A050, sx + col + 10, sy, col, st.food() / 20f,
                    Integer.toString(st.food()));
        }
        if (st != null && st.memTotal() > 0) {
            int rx = st.online() ? sx + 2 * (col + 10) : sx;
            stat(g, font, Ui.ICON_RAM, 0xFF7FB8FF, rx, sy, col, st.memUsed() / (float) st.memTotal(),
                    Swarm.gb(st.memUsed()) + "/" + Swarm.gb(st.memTotal()) + " GB");
        }
    }

    /** Ein Wert mit Bildchen, Balken und Zahl (z.B. Leben). */
    private static void stat(net.minecraft.client.gui.GuiGraphicsExtractor g, net.minecraft.client.gui.Font font,
            String[] icon, int color, int x, int y, int w, float frac, String value) {
        Ui.pattern(g, icon, x, y, 7, 8, color);
        int vw = font.width(value);
        int barW = Math.max(12, w - 11 - vw - 5);
        Ui.bar(g, x + 11, y + 2, barW, 4, frac, color);
        Ui.fitPlain(g, font, value, x + 11 + barW + 5, y, vw, Ui.TEXT, true);
    }

    private static void farmTab(ModuleScreen f, Minecraft mc) {
        f.section("Farm");
        f.choice("Farm", Swarm.FARMS, () -> farmKind, v -> farmKind = v, 0);
        if (farmKind == 0) {
            farmWhatRows(f, mc);
            f.choice("Abgeben", UNLOADS, () -> farmUnload, v -> farmUnload = v, 0);
            farmWayRows(f, mc);
        }
        f.buttonRow(new String[] {"Alle farmen lassen", "Farmen stoppen"}, new Runnable[] {
            () -> {
                farmClicked(true);
                panelSay(Swarm.farmStart(null), "Die Bots farmen");
            },
            () -> {
                farmClicked(false);
                panelSay(Swarm.farmStop(null), "Farmen gestoppt");
            }
        }, new java.util.function.BooleanSupplier[] {Bots::farmShown, null});
        // einzelne Bots: Klick auf den Namen startet oder stoppt nur ihn (leuchtet, solange er farmt)
        List<String> names = SwarmNet.workerNames();
        if (!names.isEmpty()) {
            f.chips(names.toArray(new String[0]),
                    i -> STATUS_COLOR[cardStatus(Swarm.state(names.get(i)), System.currentTimeMillis())],
                    i -> farmingBot(names.get(i)), i -> toggleFarm(names.get(i)));
        }
        if (!names.isEmpty()) f.note("Klick auf einen Namen: nur dieser Bot fängt an oder hört auf.");
        if (farmKind != 0) {
            f.note("Die Bots farmen mit ihren eigenen Einstellungen.");
        } else if (farmTravel == 1) {
            f.note(farmUnload == 1
                    ? "Ist das Inventar voll, läuft der Bot zu dir, wirft alles vor dir ab und läuft zurück."
                    : "Ist das Inventar voll, läuft der Bot zum Lager-Platz, lagert ein und läuft zurück. Stell dich "
                            + "an die Kisten und drück „Hier“.");
        } else if (farmUnload == 1) {
            f.note("Ist das Inventar voll, kommt der Bot per TPA zu dir, wirft alles vor dir ab und fährt mit "
                    + "„Zurück zur Farm“ wieder hin.");
        } else {
            f.note("Ist das Inventar voll, lagert der Bot mit „Zum Lager“ ein. Jeder Bot braucht dafür sein eigenes "
                    + "Home „lager“ an den Kisten.");
        }
        if (farmKind == 0 && farmTravel == 0) {
            f.section("Befehle der Farm");
            f.text("Zum Lager", () -> farmToStorage, v -> farmToStorage = v, KiesFarm.DEF_TO_STORAGE, 256,
                    () -> KiesFarm.DEF_TO_STORAGE);
            f.text("Zurück zur Farm", () -> farmToFarm, v -> farmToFarm = v, KiesFarm.DEF_TO_FARM, 256,
                    () -> KiesFarm.DEF_TO_FARM);
            f.note("Mehrere Befehle mit ; trennen. Bei „Zu mir“ ersetzt die TPA den letzten Befehl zum Lager.");
        }
    }

    private static void commandsTab(ModuleScreen f) {
        f.section("An alle senden");
        f.text("Befehl oder Nachricht", () -> MiscMods.swarmMessage, v -> MiscMods.swarmMessage = v, "", 256,
                () -> "/spawn");
        f.buttonRow(new String[] {"An alle senden"}, new Runnable[] {() -> panelSay(Swarm.sayAll(), "Gesendet")}, null);
        f.section("Schnellbefehle");
        f.text("Schnellbefehl 1", () -> quick1, v -> quick1 = v, "/spawn", 256, () -> "/spawn");
        f.text("Schnellbefehl 2", () -> quick2, v -> quick2 = v, "/home", 256, () -> "/home");
        f.text("Schnellbefehl 3", () -> quick3, v -> quick3 = v, "/sethome lager", 256, () -> "/sethome lager");
        f.note("Erscheinen als Knöpfe in der Bot-Steuerung.");
        f.section("TPA");
        f.text("TPA-Befehl", () -> MiscMods.swarmTpaCmd, v -> MiscMods.swarmTpaCmd = v, "/tpa", 200,
                () -> "/tpa {main}");
        f.text("Annehmen-Befehl", () -> MiscMods.swarmAcceptCmd, v -> MiscMods.swarmAcceptCmd = v, "/tpaccept",
                200, () -> "/tpaccept {bot}");
        f.toggle("Ihre TPA automatisch annehmen", () -> MiscMods.swarmAutoAccept, v -> MiscMods.swarmAutoAccept = v,
                true);
        f.toggle("TPA-Menü selbst bestätigen", () -> MiscMods.tpaConfirm, v -> MiscMods.tpaConfirm = v, true);
        f.note("{main} = dein Hauptaccount, {bot} = Name des Bots. Öffnet der Server ein Menü, klickt die Mod die "
                + "grüne Scheibe oder Wolle an.");
    }

    private static void settingsTab(ModuleScreen f) {
        f.section("Dieses Spiel");
        f.toggle("Ich bin ein Bot", () -> bot, v -> {
            setBot(v);
            f.refresh();
        }, false);
        f.text("Hauptaccount", Bots::mainField, Bots::setMainField, "", 16, () -> "Standard"); // Hinweis wird uebersetzt
        f.section("Server");
        f.text("Server-Adresse (leer = mein Server)", () -> MiscMods.swarmJoin, v -> MiscMods.swarmJoin = v, "", 255,
                () -> "");
        f.toggle("Neue Bots automatisch auf den Server schicken", () -> autoJoin, v -> autoJoin = v, true);
        f.toggle("Melden, wenn Bots kommen oder gehen", () -> announce, v -> announce = v, true);
        f.section("Anzeige und Warnungen");
        f.toggle("Bot-Liste im HUD", () -> hud, v -> hud = v, true);
        f.toggle("Warnen, wenn ein Bot Probleme hat", () -> warn, v -> warn = v, true);
        f.toggle("Mit Ton", () -> warnSound, v -> warnSound = v, true);
        f.toggle("Nach dem Tod die Sachen holen", () -> collectAfterDeath, v -> {
            collectAfterDeath = v;
            Swarm.sendCollect();
        }, true);
        f.note("Bot-Liste: was jeder Bot gerade macht und wie viel er pro Stunde farmt. Verschieben wie die anderen Anzeigen.");
        f.note("Warnung, wenn ein Bot stirbt, feststeckt, kein Werkzeug oder keinen Platz im Lager hat, vom Server fliegt, "
                + "nicht mehr antwortet oder sehr langsam läuft.");
        f.note("Nach dem Tod läuft der Bot zur Todesstelle (bis 10.000 Blöcke weit) und sammelt seine Sachen ein.");
        f.text("Discord-Webhook", () -> webhook, v -> webhook = v.trim(), "", 200,
                () -> Lang.t("Webhook-Adresse aus Discord einfügen"));
        f.wideButton("Test an Discord senden", false, () -> webhookSend(Lang.t("1912: Test, so kommen die Bot-Warnungen an"),
                r -> Form.toast(r == null ? Lang.t("An Discord gesendet") : r, r != null)), true);
        f.note("Mit Webhook gehen die Warnungen auch an Discord. Anlegen in Discord: Servereinstellungen, Integrationen, "
                + "Webhooks, neuer Webhook, dann die Webhook-URL kopieren und hier einfügen. Damit das Handy klingelt, "
                + "den Kanal in Discord auf Alle Nachrichten stellen.");
        f.section("Leistung der Bots");
        f.toggle("Bild aus, wenn ihr Fenster hinten ist", () -> hideView, v -> {
            hideView = v;
            Swarm.sendPerf();
        }, true);
        f.toggle("RAM sparen", () -> ramSaver, v -> {
            ramSaver = v;
            Swarm.sendPerf();
        }, true);
        f.note("Bild aus: Welt und Anzeigen werden nicht gezeichnet. Klickst du in das Fenster, ist alles sofort wieder da.");
        f.note("RAM sparen: Jeder Bot räumt regelmäßig auf und gibt freien Speicher an Windows zurück.");
        f.note(Bots::launcherRamNote);
        f.section("Schneller Start");
        f.choice("Ressourcenpaket des Servers", PACK_MODES, () -> packMode, v -> {
            packMode = v;
            Swarm.sendPack();
        }, 1);
        f.slider("Abstand beim Betreten (Sek.)", 0, 300, () -> joinGap, v -> joinGap = v, 6);
        f.note("Ohne das Paket lädt ein Bot nach dem Betreten nichts neu und fragt auch nicht nach.");
        f.note("Die Bots betreten den Server nacheinander. Sonst wirft er sie wegen zu vieler Verbindungen raus.");
        f.note("Jeder Account merkt sich, ob er ein Bot ist. Nach dem Start musst du nichts mehr auswählen.");
        f.note("Bots speichern keine Minecraft-Einstellungen. So behält dein Hauptaccount seine eigenen.");
        f.section("Bewegungen");
        f.toggle("Weiche Bewegungen", () -> smoothMoves, v -> {
            smoothMoves = v;
            Swarm.sendSmooth();
        }, true);
        f.slider("Drehtempo (°/Tick)", 3, 180, () -> smoothSpeed, v -> {
            smoothSpeed = v;
            Swarm.sendSmooth();
        }, 12);
        f.section("Taste zum Beenden");
        f.wideButton(capturing ? Lang.t("Taste drücken (Entf = keine Taste)")
                : Lang.t("Taste") + ": " + quitKeyName(), false, () -> {
            capturing = true;
            f.refresh();
        }, true);
        f.toggle("Zur Sicherheit zweimal drücken", () -> quitTwice, v -> quitTwice = v, true);
        f.note("Schließt alle Bot-Spiele, wenn gerade kein Menü offen ist.");
        f.sectionClosed("Eigene Accounts");
        f.note(() -> {
            List<String> c = crewList();
            return c.isEmpty() ? Lang.t("Noch keine eigenen Accounts bekannt.")
                    : Lang.t("Erkannt:") + " " + String.join(", ", c);
        });
        f.note("Lösen bei dir kein Auto-Logout aus und halten keine Miner an.");
        f.wideButton("Liste leeren", false, () -> {
            crew = "";
            f.refresh();
        }, true);
        f.sectionClosed("Tipps");
        f.note("RAM: Gib im Launcher jedem Bot etwa 2 GB. Bei 16 GB passen meist dein Hauptaccount und 3 Bots.");
        f.note("Tasten: Im Hauptmenü „Tasten zuweisen“, dann einen „Bots:“-Eintrag anklicken.");
        f.note("Alles läuft nur über deinen PC (oder dein LAN), nicht über den Minecraft-Server.");
    }
}

/** Bots-Menue: faengt beim Zuweisen der Beenden-Taste die naechste Taste ab (Entf/Ruecktaste = keine Taste). */
class BotsScreen extends ModuleScreen {
    String listSig; // Stand der Bot-Liste beim letzten Aufbau

    BotsScreen(net.minecraft.client.gui.screens.Screen parent, Builder builder) {
        this(parent, "Bots", builder);
    }

    BotsScreen(net.minecraft.client.gui.screens.Screen parent, String title, Builder builder) {
        super(parent, title, builder);
    }

    /** Kommt ein Bot dazu, geht weg oder wechselt zwischen Menue und Server: Liste neu aufbauen. */
    @Override
    public void tick() {
        super.tick();
        if (Bots.bot || Bots.capturing || listSig == null) return;
        String now = Bots.listSignature();
        if (now.equals(listSig)) return;
        if (getFocused() instanceof net.minecraft.client.gui.components.EditBox) return; // nicht beim Tippen stoeren
        listSig = now;
        refresh();
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (!Bots.capturing) {
            // die Taste der Bot-Steuerung schliesst das Menue wieder (nicht beim Tippen in ein Feld)
            Integer pk = Keybinds.get(Bots.PANEL_NAME);
            if (pk != null && event.key() == pk && !(getFocused() instanceof net.minecraft.client.gui.components.EditBox)) {
                onClose();
                return true;
            }
            return super.keyPressed(event);
        }
        int k = event.key();
        if (k == com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE || k == com.mojang.blaze3d.platform.InputConstants.KEY_DELETE) {
            Keybinds.clear(Bots.QUIT_NAME);
        } else if (k != com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
            Keybinds.set(Bots.QUIT_NAME, k);
        }
        Bots.capturing = false; // Esc: abbrechen, Taste bleibt
        refresh();
        return true;
    }
}

/**
 * TPA-Menue bestaetigen: Manche Server oeffnen nach /tpa (oder /tpaccept) ein Kisten-Menue, in dem man erst auf eine
 * gruene Glasscheibe oder gruene Wolle klicken muss. Kurz nach so einem Befehl klickt die Mod das selbst an - nur in
 * diesem kurzen Zeitfenster, damit sie nie in einem Shop oder einer Kiste etwas anklickt.
 */
final class TpaConfirm {
    private TpaConfirm() {
    }

    static final long WINDOW_MS = 5000L;              // so lange nach dem Befehl
    static final int MAX_CLICKS = 3;                  // hoechstens so oft (falls der erste Klick nichts tut)
    private static long armedUntil;
    private static int clickedMenu = -1;
    private static int waitTicks;
    private static int clicks;
    private static final java.util.Set<Integer> tried = new java.util.HashSet<>();

    /** Ein Befehl wurde gesendet (ohne "/"). TPA-Befehle oeffnen das kurze Fenster. */
    static void onCommand(String cmd) {
        if (isTpaCommand(cmd, MiscMods.swarmTpaCmd, MiscMods.swarmAcceptCmd)) arm();
    }

    /** Gerade im Zeitfenster nach einer TPA (dann ein offenes Menue nicht von anderen Modulen schliessen lassen). */
    static boolean busy() {
        return armedUntil != 0L && System.currentTimeMillis() <= armedUntil;
    }

    /** Fenster oeffnen (auch, wenn gerade eine TPA eines Bots angekommen ist). */
    static void arm() {
        if (!MiscMods.tpaConfirm) return;
        armedUntil = System.currentTimeMillis() + WINDOW_MS;
        clickedMenu = -1;
        waitTicks = 0;
        clicks = 0;
        tried.clear();
    }

    /** /tpa, /tpahere, /tpaccept, /tpask, /tpyes, /call und die eingestellten TPA- und Annehmen-Befehle (nie Ablehnen). */
    static boolean isTpaCommand(String cmd, String tpaTemplate, String acceptTemplate) {
        if (cmd == null) return false;
        String w = firstWord(cmd);
        if (w.isEmpty() || w.contains("deny") || w.startsWith("tpno") || w.contains("cancel")) return false;
        if (w.startsWith("tpa") || w.startsWith("tpy") || w.equals("call")) return true;
        return w.equals(firstWord(tpaTemplate)) || w.equals(firstWord(acceptTemplate));
    }

    private static String firstWord(String s) {
        if (s == null) return "";
        String t = s.strip();
        if (t.startsWith("/")) t = t.substring(1);
        int sp = t.indexOf(' ');
        String w = (sp < 0 ? t : t.substring(0, sp)).toLowerCase(java.util.Locale.ROOT);
        int colon = w.indexOf(':'); // "essentials:tpa" -> "tpa"
        return colon >= 0 ? w.substring(colon + 1) : w;
    }

    /** Gruen oder hellgruen: Glasscheibe, Glas, Wolle, Beton, Keramik, Teppich, Farbstoff (dazu Smaragd). */
    static boolean isConfirmItem(String itemPath) {
        if (itemPath == null) return false;
        if (itemPath.equals("emerald") || itemPath.equals("emerald_block")) return true;
        if (!itemPath.startsWith("green_") && !itemPath.startsWith("lime_")) return false;
        String rest = itemPath.substring(itemPath.indexOf('_') + 1);
        return rest.equals("stained_glass_pane") || rest.equals("stained_glass") || rest.equals("wool")
                || rest.equals("concrete") || rest.equals("concrete_powder") || rest.equals("terracotta")
                || rest.equals("glazed_terracotta") || rest.equals("carpet") || rest.equals("dye");
    }

    /** Wie gut passt das zum Bestaetigen? Woerter wie "Bestaetigen"/"Ja" zaehlen mehr, "Abbrechen"/"Nein" schliessen aus. */
    static int score(String itemPath, String name) {
        if (!isConfirmItem(itemPath)) return Integer.MIN_VALUE;
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        for (String bad : new String[] {"abbrech", "ablehn", "nein", "cancel", "deny", "decline", "zurück", "back"}) {
            if (n.contains(bad)) return Integer.MIN_VALUE;
        }
        int s = itemPath.startsWith("emerald") ? 0 : 1; // Scheiben und Wolle sind das Uebliche
        for (String good : new String[] {"bestätig", "bestaetig", "annehm", "akzept", "senden", "schicken", "confirm",
                "accept", "send", "yes", "ja", "teleport", "tpa"}) {
            if (n.contains(good)) s += 10;
        }
        return s;
    }

    /** Bester Platz zum Anklicken; -1 = keiner. paths/names je Platz (null = leer oder Spieler-Inventar). */
    static int pick(String[] paths, String[] names, java.util.Set<Integer> skip) {
        int best = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < paths.length; i++) {
            if (paths[i] == null || skip.contains(i)) continue;
            int sc = score(paths[i], names[i]);
            if (sc > bestScore) {
                best = i;
                bestScore = sc;
            }
        }
        return bestScore == Integer.MIN_VALUE ? -1 : best;
    }

    /** Jeden Tick: offenes Kisten-Menue im Zeitfenster pruefen und den gruenen Knopf anklicken. */
    static void tick(Minecraft mc) {
        if (armedUntil == 0L) return;
        if (!MiscMods.tpaConfirm || System.currentTimeMillis() > armedUntil || mc.player == null
                || mc.gameMode == null) {
            armedUntil = 0L;
            return;
        }
        var screen = mc.gui.screen();
        if (!(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> scr)) {
            if (clicks > 0) armedUntil = 0L; // nach dem Klick zu: erledigt
            return;
        }
        var menu = scr.getMenu();
        if (menu == mc.player.inventoryMenu) return;
        if (menu.containerId == clickedMenu && ++waitTicks < 10) return; // dem Server Zeit lassen
        var slots = menu.slots;
        String[] paths = new String[slots.size()];
        String[] names = new String[slots.size()];
        for (int i = 0; i < slots.size(); i++) {
            var sl = slots.get(i);
            if (sl.container == mc.player.getInventory() || sl.getItem().isEmpty()) continue;
            paths[i] = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(sl.getItem().getItem()).getPath();
            names[i] = sl.getItem().getHoverName().getString();
        }
        int idx = pick(paths, names, tried);
        if (idx < 0) return; // Inhalt kommt evtl. erst noch
        mc.gameMode.handleContainerInput(menu.containerId, slots.get(idx).index, 0,
                net.minecraft.world.inventory.ContainerInput.PICKUP, mc.player);
        tried.add(idx);
        clickedMenu = menu.containerId;
        waitTicks = 0;
        if (++clicks >= MAX_CLICKS) armedUntil = System.currentTimeMillis() + 500L; // noch kurz schauen, dann Schluss
    }
}
