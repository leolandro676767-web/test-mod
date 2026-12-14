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
    private static int reportTicks;
    /** Host: Bots, deren erste Meldung schon ausgewertet ist (fuer "Neue Bots automatisch auf den Server"). */
    private static final Set<String> seenBots = new java.util.HashSet<>();

    /** Erlaubte Server-Adresse (Name oder IP, optional mit Port; mindestens ein Buchstabe oder eine Ziffer). */
    static final String ADDR = "(?=.*[A-Za-z0-9])[A-Za-z0-9._:\\-\\[\\]]{1,255}";

    // Host
    private static boolean jumpLoop;                 // Worker springen dauernd
    private static long acceptUntil;                 // bis dann TPA der Worker selbst annehmen
    private static final Set<String> acceptNames = new java.util.HashSet<>();
    private static int acceptIn;                     // in so vielen Ticks annehmen
    private static String acceptBot = "";            // von wem die TPA kam (fuer {bot} im Annehmen-Befehl)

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
                Bots.remote = false;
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
        if (mc.player == null || mc.level == null) {
            // nicht im Spiel (Titelbild, Serverliste): Worker koennen trotzdem einen Server betreten
            if (SwarmNet.hosting()) SwarmNet.INBOX.clear();
            else offlineTick(mc);
            return;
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

    private static void resetWorker() {
        releaseCtrl(Minecraft.getInstance());
        hostName = "";
        jumpNow = false;
        loopJump = false;
        pendingJoin = null;
        tpaLine = null;
        tpaIn = 0;
    }

    private static Map<String, Keybinds.Action> actions() {
        if (Keybinds.ACTIONS.isEmpty()) TestScreen.registerActions();
        return Keybinds.ACTIONS;
    }

    // ---------- Host ----------

    private static void hostTick(Minecraft mc) {
        boolean fresh = SwarmNet.takeNewWorker();
        if (fresh) {
            announceHost(mc);
            SwarmNet.broadcast(smoothLine()); // neue Bots bewegen sich gleich so wie eingestellt
            SwarmNet.broadcast(crewLine());   // und kennen gleich alle eigenen Accounts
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
                if (state == null || name.equals("Swarm") || name.equals("Bots")) continue;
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
        if (MiscMods.swarmFollow && ticks % 20 == 0) {
            BlockPos p = mc.player.blockPosition();
            if (lastFollow == null || lastFollow.distManhattan(p) > 2 || fresh) {
                lastFollow = p;
                SwarmNet.broadcast(to(Bots.followTarget, gotoLine(mc, p)));
            }
        }
        // TPA eines Workers annehmen (in onChat erkannt)
        if (acceptIn > 0 && --acceptIn == 0) {
            MiscMods.sendChat(mc, fill(template(MiscMods.swarmAcceptCmd, "/tpaccept"), mc.getUser().getName(), acceptBot));
        }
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
        if (name.equals("Rohstoff-Farm")) {
            List<String> lines = farmLines(ids(KiesFarm.farmBlocks, net.minecraft.core.registries.BuiltInRegistries.BLOCK),
                    ids(KiesFarm.depositItems, net.minecraft.core.registries.BuiltInRegistries.ITEM),
                    Bots.farmToStorage, Bots.farmToFarm, new int[] {KiesFarm.cmdDelay, KiesFarm.tpWait,
                        KiesFarm.chestRange, KiesFarm.stuckSeconds, KiesFarm.clickPause},
                    new boolean[] {KiesFarm.keepOne, KiesFarm.throwFlint, KiesFarm.rememberFull, KiesFarm.countStorage});
            for (String l : lines) send(to(only, l));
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
        send(to(only, "LEAVE"));
        return null;
    }

    /** Alle Bot-Spiele werden beendet. */
    static String quitAll() {
        String err = quitCheck();
        if (err != null) return err;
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

    /** Dauerspringen der Worker an/aus. */
    static String jumpLoopToggle() {
        if (!SwarmNet.hosting()) return "Nur der Host kann das";
        jumpLoop = !jumpLoop;
        send("JUMPLOOP " + (jumpLoop ? "on" : "off"));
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
        send(to(only, "JOIN " + addr));
        return null;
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
        return "SMOOTH " + (Bots.smoothMoves ? "1" : "0") + " " + Math.max(3, Math.min(40, Bots.smoothSpeed));
    }

    /** Host: geaenderte Einstellung gleich an alle Bots. */
    static void sendSmooth() {
        if (SwarmNet.hosting()) send(smoothLine());
    }

    /** "1 12" lesen: {an (0/1), Tempo}; null = kaputt. */
    static int[] parseSmooth(String rest) {
        String[] a = rest.trim().split(" ");
        if (a.length != 2 || !(a[0].equals("0") || a[0].equals("1"))) return null;
        Integer speed = clampedInt(a[1], 3, 40);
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
        send(to(only, "TPA " + cmd + " " + me + " " + String.join(",", names)));
        acceptNames.clear();
        for (String n : names) acceptNames.add(n.toLowerCase(Locale.ROOT));
        acceptUntil = System.currentTimeMillis() + 15_000L + names.size() * TPA_GAP_TICKS * 50L;
        return null;
    }

    /**
     * Host: eingehende TPA eines Workers erkennen und gleich annehmen (nur kurz nach "Alle schicken mir eine TPA" und
     * nur von den Workern). Blendet nichts aus.
     */
    static boolean onChat(String raw) {
        if (!MiscMods.swarm || !MiscMods.swarmAutoAccept || !SwarmNet.hosting() || raw == null) return false;
        if (System.currentTimeMillis() > acceptUntil || acceptNames.isEmpty() || acceptIn > 0) return false;
        String low = raw.toLowerCase(Locale.ROOT);
        if (!low.contains("tpa") && !low.contains("teleport")) return false;
        if (low.contains("here")) return false; // "tpahere" zieht den Host weg: nie automatisch
        for (String n : acceptNames) {
            if (low.contains(n)) {
                acceptNames.remove(n); // jeden Worker nur einmal
                acceptBot = n;
                for (String w : SwarmNet.workerNames()) {
                    if (w.equalsIgnoreCase(n)) acceptBot = w; // richtige Schreibweise
                }
                acceptIn = 3;
                break;
            }
        }
        return false;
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
            case "mode" -> KiesFarm.mode = KiesFarm.BLOCKS; // Bots suchen immer Bloecke in ihrer Naehe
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
            default -> applyFarmNumber(key, value);
        }
        farmDirty = true;
    }

    private static boolean farmDirty;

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
            boolean farming) {
    }

    /** Worker: dem Host melden, wie es ihm geht ("STATE 1 hp food x y z welt server" oder "STATE 0" im Menue). */
    private static void reportState(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            SwarmNet.report("STATE 0");
            return;
        }
        BlockPos b = p.blockPosition();
        int hp = (int) Math.min(2048, Math.ceil(Math.max(0f, p.getHealth())));
        SwarmNet.report("STATE 1 " + hp + " " + p.getFoodData().getFoodLevel() + " " + b.getX() + " " + b.getY() + " "
                + b.getZ() + " " + dimOf(mc) + " " + serverOf(mc) + " " + (farmRunning() ? "1" : "0"));
    }

    /** Liest eine Meldung; null = kaputt (dann wird sie ignoriert). */
    static BotState parseState(String raw, long time) {
        if (raw == null) return null;
        String[] a = raw.trim().split(" ");
        if (a.length == 1 && a[0].equals("0")) return new BotState(false, 0, 0, 0, 0, 0, "", "", time, false);
        if (a.length != 8 && a.length != 9 || !a[0].equals("1")) return null;
        if (a.length == 9 && !a[8].equals("0") && !a[8].equals("1")) return null;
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
                a.length == 9 && a[8].equals("1"));
    }

    /** Letzter gemeldeter Zustand eines Bots (null = noch keine Meldung). */
    static BotState state(String name) {
        SwarmNet.Report r = SwarmNet.workerReports().get(name);
        return r == null ? null : parseState(r.text(), r.time());
    }

    /** Eine Zeile fuer die Bot-Liste: Server, Leben, Hunger, Position. */
    static String describe(BotState st, long now) {
        if (st == null) return Lang.t("Noch keine Meldung");
        String late = now - st.time() > 10_000L ? " · " + Lang.t("antwortet nicht") : "";
        if (!st.online()) return Lang.t("Im Menü, auf keinem Server") + late;
        String srv = st.server().isEmpty() ? Lang.t("Einzelspieler") : st.server();
        String life = st.hp() <= 0 ? Lang.t("Tot")
                : (st.hp() % 2 == 0 ? Integer.toString(st.hp() / 2) : (st.hp() / 2) + ",5") + " ❤";
        String world = switch (st.dim()) {
            case "overworld" -> Lang.t("Oberwelt");
            case "the_nether" -> "Nether";
            case "the_end" -> "End";
            default -> st.dim();
        };
        return srv + " · " + life + " · " + Lang.t("Hunger") + " " + st.food() + "/20 · " + st.x() + " " + st.y() + " "
                + st.z() + " (" + world + ")" + (st.farming() ? " · " + Lang.t("farmt") : "") + late;
    }

    /**
     * Host: neue Bots, die noch auf keinem Server sind, einmal auf den Server schicken (nur die erste Meldung nach dem
     * Verbinden zaehlt - wer danach ausgeloggt wird, bleibt draussen).
     */
    private static void autoJoin(Minecraft mc) {
        String addr = Bots.autoJoin ? joinTarget(mc) : null;
        for (String n : autoJoinNames(SwarmNet.workerNames(), SwarmNet.workerReports(), Bots.autoJoin, addr)) {
            send(to(n, "JOIN " + addr));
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
        // springen: sobald er auf dem Boden steht (ein einzelner Sprung wartet hoechstens 2 Sekunden)
        if (jumpNow && ++jumpWait > 40) jumpNow = false;
        if ((jumpNow || loopJump) && p.onGround() && !p.isInWater() && !p.isPassenger()) {
            p.jumpFromGround();
            jumpNow = false;
        }
        // TPA zum Host (zeitversetzt)
        if (tpaLine != null && --tpaIn <= 0) {
            MiscMods.sendChat(mc, tpaLine);
            tpaLine = null;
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
            if (name.equals("Swarm") || name.equals("Bots")) return;
            Keybinds.Action a = actions().get(name);
            if (a == null || a.state() == null) return;
            if (a.state().getAsBoolean() != want) a.run().run();
        } else if (line.startsWith("GOTO ")) {
            String[] p = line.substring(5).trim().split(" ");
            if (p.length != 3 && p.length != 5) return;
            // andere Welt oder anderer Server: nicht loslaufen
            // (Host ohne Server, z.B. eine LAN-Welt: nur die Welt vergleichen)
            if (p.length == 5 && (!p[3].equals(dimOf(mc)) || !p[4].equals("-") && !sameServer(p[4], serverOf(mc)))) {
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
            if (TestClient.areaActive && TestClient.gx == x && TestClient.gy == y && TestClient.gz == z) return;
            if (TestClient.areaActive) TestClient.stopArea(mc, null);
            TestClient.gx = x;
            TestClient.gy = y;
            TestClient.gz = z;
            TestClient.startGoto(mc);
        } else if (line.equals("STOP")) {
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
            tpaLine = null;
            releaseCtrl(mc);
            Bots.left(); // ausgeloggt bleibt ausgeloggt: nicht von selbst neu verbinden
            mc.disconnectFromWorld(Lang.literal("1912: " + Lang.t("Vom Hauptaccount ausgeloggt")));
        } else if (line.equals("QUIT")) {
            mc.stop();
        } else if (line.equals("JUMP")) {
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
        }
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

    public static boolean bot = false;                // dieses Spiel ist ein Bot
    public static String mainName = "Ichim_1912";     // Hauptaccount: nur dessen Befehle gelten
    public static boolean botPerf = true;             // Bots im Leistungsmodus
    public static boolean keepOnline = true;          // Bot: wiederbeleben, neu verbinden, gegen AFK-Kicks
    public static boolean announce = true;            // Hauptaccount: melden, wenn Bots kommen oder gehen
    public static boolean autoJoin = true;            // Hauptaccount: neue Bots gleich auf den Server schicken
    public static int farmKind = 0;                   // welche Farm die Bots machen (Swarm.FARMS)
    public static String farmToStorage = KiesFarm.DEF_TO_STORAGE; // Rohstoff-Farm der Bots: Befehle zum Lager
    public static String farmToFarm = KiesFarm.DEF_TO_FARM;       // und zurueck zur Farm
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

    // echte Einstellungen vor dem Leistungsmodus (-1 = nichts gemerkt, also nicht aktiv)
    public static int origRender = -1;
    public static int origSim = -1;
    public static int origFps = -1;
    public static int origClouds = -1;
    public static int origParticles = -1;
    public static int origShadows = -1;
    public static int origSound = -1;
    public static int origInactive = -1;
    public static int origEntityDist = -1;
    public static int origPerf = -1;
    public static int origPause = -1;                // "Pause bei Fokusverlust" vorher (1 = an)

    /** Eintrag im Hauptmenue und Taste: alle Bot-Spiele beenden (Standardtaste: Ende). */
    static final String QUIT_NAME = "Bots: Alle Spiele beenden";
    /** Eintrag im Hauptmenue und Taste: Bot-Steuerung oeffnen (Standardtaste: Num 5). */
    static final String PANEL_NAME = "Bot-Steuerung";

    // Bot-Steuerung (nur fuer diese Sitzung, wird nicht gespeichert)
    static String target;                            // wen die Knoepfe steuern (null = alle Bots)
    static String followTarget;                      // wer mir folgt (null = alle)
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

    /** Rolle waehlen: Bot = Worker, Hauptaccount = Host; der Swarm geht dabei an. */
    static void setBot(boolean b) {
        bot = b;
        MiscMods.swarmMode = b ? SwarmNet.WORKER : SwarmNet.HOST;
        MiscMods.swarm = true;
    }

    static void tick(Minecraft mc) {
        boolean want = MiscMods.swarm && bot && botPerf;
        if (want) {
            if (bot && MiscMods.swarmMode != SwarmNet.WORKER) MiscMods.swarmMode = SwarmNet.WORKER; // Bot bleibt Bot
            if (origRender < 0) apply(mc);
            else if (++ticks % 200 == 0) low(mc); // falls etwas die Werte zurueckgestellt hat
        } else if (origRender >= 0) {
            restore(mc);
        }
        // weiche Bewegungen: auf Bots wie im Bots-Menue eingestellt, sonst das Modul "Weiche Bewegungen"
        boolean asBot = MiscMods.swarm && bot;
        Look.smooth = asBot ? smoothMoves : smoothSelf;
        Look.smoothSpeed = Math.max(3, Math.min(40, asBot ? smoothSpeed : smoothSelfSpeed));
        stayOnline(mc);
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
            if (PlayerMods.antiAfk || Movement.botMoving() || Swarm.remoteControlled() || ++afkTicks < AFK_TICKS) {
                return;
            }
            afkTicks = 0;
            p.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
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
        TestConfig.save();
    }

    /** Leistungsmodus: so wenig wie moeglich zeichnen und rechnen (nur was sich unterscheidet wird gesetzt). */
    private static void low(Minecraft mc) {
        var o = mc.options;
        boolean changed = false;
        changed |= set(o.renderDistance(), 2);
        changed |= set(o.simulationDistance(), 5);
        changed |= set(o.framerateLimit(), 10);
        changed |= set(o.cloudStatus(), net.minecraft.client.CloudStatus.OFF);
        changed |= set(o.particles(), net.minecraft.server.level.ParticleStatus.MINIMAL);
        changed |= set(o.entityShadows(), false);
        changed |= set(o.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER), 0.0);
        changed |= set(o.inactivityFpsLimit(), net.minecraft.client.InactivityFpsLimit.AFK);
        changed |= set(o.entityDistanceScaling(), 0.5);
        // kein Pausenmenue, wenn ein anderes Fenster vorne ist (Fernsteuerung und Klicks gehen sonst nicht)
        if (origPause < 0) origPause = o.pauseOnLostFocus ? 1 : 0;
        if (o.pauseOnLostFocus) {
            o.pauseOnLostFocus = false;
            changed = true;
        }
        RenderMods.perfMode = true;
        if (changed) o.save();
    }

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
            o.save();
        } catch (RuntimeException e) {
            // einzelne Werte gingen nicht zurueck: trotzdem nicht nochmal versuchen
        }
        origRender = origSim = origFps = origClouds = origParticles = origShadows = -1;
        origSound = origInactive = origEntityDist = origPerf = origPause = -1;
        TestConfig.save();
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
        } else if (remote) {
            remote = false;
            Swarm.remoteOff();
        }
    }

    private static void toggleFollow() {
        if (MiscMods.swarmFollow) {
            MiscMods.swarmFollow = false;
            panelSay(null, "Folgen aus");
            return;
        }
        followTarget = target;
        MiscMods.swarmFollow = true;
        Swarm.followNow();
        panelSay(null, "Die Bots folgen dir");
    }

    /** Rueckmeldung im Steuer-Menue (Fehler oder Erfolg), 5 Sekunden lang. */
    private static void panelSay(String error, String ok) {
        panelMsg = Lang.t(error != null ? error : ok);
        panelMsgAt = System.currentTimeMillis();
    }

    private static long quitClickAt;

    /** Spiel beenden im Steuer-Menue: zur Sicherheit zweimal klicken. */
    private static void panelQuit() {
        long now = System.currentTimeMillis();
        if (now - quitClickAt > QUIT_WINDOW_MS) {
            quitClickAt = now;
            panelSay(null, "Zum Beenden nochmal klicken");
            return;
        }
        quitClickAt = 0L;
        panelSay(Swarm.quit(target), "Wird beendet");
    }

    /** Statuszeile im Steuer-Menue. */
    private static String panelStatus(List<String> names) {
        if (panelMsg != null && System.currentTimeMillis() - panelMsgAt < 5000L) return panelMsg;
        if (names.isEmpty()) return Lang.t("Noch keine Bots verbunden.");
        if (target != null) return target + ": " + Swarm.describe(Swarm.state(target), System.currentTimeMillis());
        int online = 0;
        for (String n : names) {
            Swarm.BotState st = Swarm.state(n);
            if (st != null && st.online()) online++;
        }
        return names.size() + " " + Lang.t("Bots verbunden") + ", " + online + " " + Lang.t("auf einem Server");
    }

    /** Bot-Steuerung: kompaktes Menue, um alle oder einen Bot schnell zu steuern. */
    static net.minecraft.client.gui.screens.Screen controlScreen(net.minecraft.client.gui.screens.Screen parent) {
        return new BotsScreen(parent, PANEL_NAME, f -> {
            Minecraft mc = Minecraft.getInstance();
            f.description("Oben wählen, wen du steuerst, dann einen Knopf drücken. Mit der Fernsteuerung machen die "
                    + "Bots deine Bewegungen nach.");
            if (bot || !MiscMods.swarm || !SwarmNet.hosting()) {
                f.section("Bot-Steuerung");
                f.note(bot ? "Dieses Spiel ist ein Bot. Steuern geht nur vom Hauptaccount aus."
                        : "Erst im Bots-Menü „Bots“ einschalten, mit „Ich bin ein Bot“ aus.");
                f.wideButton("Bots-Menü öffnen", true, () -> mc.gui.setScreen(screen(f)), true);
                f.footer(null, null);
                return;
            }
            if (f instanceof BotsScreen bs) bs.listSig = listSignature();
            List<String> names = SwarmNet.workerNames();
            if (target != null && names.stream().noneMatch(n -> n.equalsIgnoreCase(target))) target = null;
            String[] opts = new String[names.size() + 1];
            opts[0] = "Alle Bots";
            for (int i = 0; i < names.size(); i++) opts[i + 1] = names.get(i);
            f.section("Ziel");
            f.choice("Steuert", opts, () -> target == null ? 0 : names.indexOf(target) + 1,
                    i -> target = i <= 0 || i > names.size() ? null : names.get(i - 1), 0);
            f.note(() -> panelStatus(names));
            f.section("Bewegen");
            f.buttonRow(new String[] {"Zu mir laufen", "Folgen", "Anhalten"}, new Runnable[] {
                () -> panelSay(Swarm.call(mc, target), "Die Bots laufen zu dir"),
                Bots::toggleFollow,
                () -> {
                    if (MiscMods.swarmFollow && java.util.Objects.equals(followTarget, target)) {
                        MiscMods.swarmFollow = false;
                    }
                    panelSay(Swarm.stop(target), "Angehalten");
                }
            }, new java.util.function.BooleanSupplier[] {null, () -> MiscMods.swarmFollow, null});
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
            f.note("Fernsteuerung: Die Bots laufen, springen, schleichen und schauen wie du. Im Spiel schaltet die "
                    + "Taste für dieses Menü sie wieder aus.");
            f.section("Server");
            f.buttonRow(new String[] {"Auf den Server", "TPA zu mir", "Ausloggen"}, new Runnable[] {
                () -> panelSay(Swarm.joinTo(mc, target), "Unterwegs auf den Server"),
                () -> panelSay(Swarm.tpaTo(mc, target), "TPA kommt gleich"),
                () -> panelSay(Swarm.leave(target), "Ausgeloggt")
            }, null);
            f.buttonRow(new String[] {"Spiel beenden"}, new Runnable[] {Bots::panelQuit}, null);
            f.section("Farmen");
            f.choice("Farm", Swarm.FARMS, () -> farmKind, v -> farmKind = v, 0);
            f.buttonRow(new String[] {"Farmen starten", "Farmen stoppen"}, new Runnable[] {
                () -> panelSay(Swarm.farmStart(target), "Die Bots farmen"),
                () -> panelSay(Swarm.farmStop(target), "Farmen gestoppt")
            }, new java.util.function.BooleanSupplier[] {() -> farming, null});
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
            f.wideButton("Alle Einstellungen (Bots-Menü)", false, () -> mc.gui.setScreen(screen(f)));
            f.footer(null, null);
        });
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
        Ui.roundRect(g, x, y, w, 14, 5, 0xB0000000);
        Ui.text(g, mc.font, text, x + 6, y + 3, Theme.accent(), true);
    }

    /** Modul "Weiche Bewegungen" (dieses Spiel): Drehtempo und was dazugehoert. */
    static net.minecraft.client.gui.screens.Screen smoothScreen(net.minecraft.client.gui.screens.Screen parent) {
        return new ModuleScreen(parent, "Weiche Bewegungen", f -> {
            f.description("Module, die deinen Blick drehen, drehen ihn weich: sanft anlaufen und vor dem Ziel weich "
                    + "abbremsen, statt in großen Sprüngen.");
            f.section("Allgemein");
            f.slider("Drehtempo (°/Tick)", 3, 30, () -> smoothSelfSpeed, v -> smoothSelfSpeed = v, 12);
            f.note("Kleiner = weicher, größer = schneller.");
            f.note("Gilt für Rohstoff-Farm, Tunnel Miner, Debris Miner, Bereich abbauen, Holz entrinden, Laufen und "
                    + "Folgen, Auto Fish, Rotation, Anti Afk und Auto Wasp.");
            f.note("Nicht für Kill Aura und Scaffold, und nie, wenn es eilt: raus aus der Lava, Auftauchen, weg vom "
                    + "Creeper, Pearl Pull.");
            f.note("Die Bots stellst du im Bots-Menü unter „Bewegungen“ ein.");
            f.footer(() -> smoothSelf, v -> smoothSelf = v);
        });
    }

    /** Name der Beenden-Taste ("keine", wenn sie entfernt wurde). */
    private static String quitKeyName() {
        Integer k = Keybinds.get(QUIT_NAME);
        return k == null ? Lang.t("keine") : Keybinds.keyName(k);
    }

    static net.minecraft.client.gui.screens.Screen screen(net.minecraft.client.gui.screens.Screen parent) {
        capturing = false;
        return new BotsScreen(parent, f -> {
            f.description("Steuert deine Zweitaccounts (Bots) vom Hauptaccount aus. Alles läuft nur über diesen PC "
                    + "(oder dein LAN), nicht über den Minecraft-Server.");
            f.section("Dieses Spiel");
            f.toggle("Ich bin ein Bot", () -> bot, v -> {
                setBot(v);
                f.refresh();
            }, false);
            f.text("Hauptaccount", () -> mainName, v -> mainName = v, "Ichim_1912", 16, () -> "Ichim_1912");
            if (bot) {
                f.toggle("Leistungsmodus", () -> botPerf, v -> botPerf = v, true);
                f.note("Leistungsmodus: Sichtweite 2, 10 FPS, keine Wolken, wenig Partikel, kein Ton. Deine echten "
                        + "Einstellungen werden gemerkt und beim Ausschalten zurückgestellt.");
                f.toggle("Weiche Bewegungen", () -> smoothMoves, v -> smoothMoves = v, true);
                f.slider("Drehtempo (°/Tick)", 3, 30, () -> smoothSpeed, v -> smoothSpeed = v, 12);
                f.toggle("Online bleiben", () -> keepOnline, v -> keepOnline = v, true);
                f.note("Online bleiben: Nach dem Tod gleich wiederbeleben, nach einem Rauswurf selbst neu verbinden "
                        + "(mit immer längeren Pausen, höchstens 8 Versuche) und alle 45 Sekunden kurz den Arm "
                        + "schwingen, damit der Server den Bot nicht wegen AFK rauswirft.");
                f.note(() -> {
                    String h = Swarm.hostName();
                    String main = mainName == null ? "" : mainName.strip();
                    if (!MiscMods.swarm) return Lang.t("Aus: unten einschalten.");
                    if (h.isEmpty()) return Lang.t("Wartet auf den Hauptaccount") + " " + main + ".";
                    if (!main.isEmpty() && !main.equalsIgnoreCase(h)) {
                        return Lang.t("Verbunden mit") + " " + h + " – " + Lang.t("das ist nicht der Hauptaccount, "
                                + "Befehle werden ignoriert.");
                    }
                    return Lang.t("Verbunden mit dem Hauptaccount") + " " + h + ".";
                });
                f.note("Der Bot gehorcht nur dem eingetragenen Hauptaccount und meldet ihm alle 2 Sekunden Server, "
                        + "Leben, Hunger und Position. Auf dem Hauptaccount muss „Bots“ an sein und „Ich bin ein Bot“ "
                        + "aus.");
            } else {
                Minecraft mc = Minecraft.getInstance();
                if (f instanceof BotsScreen bs) bs.listSig = listSignature();
                f.wideButton("Bot-Steuerung öffnen", true, () -> mc.gui.setScreen(controlScreen(f)), false);
                f.toggle("Melden, wenn Bots kommen oder gehen", () -> announce, v -> announce = v, true);
                f.section("Deine Bots");
                List<String> names = SwarmNet.workerNames();
                if (names.isEmpty()) {
                    f.note("Noch keine Bots verbunden. Auf jedem Zweitaccount „Bots“ öffnen und „Ich bin ein Bot“ "
                            + "einschalten.");
                }
                for (String n : names) {
                    Swarm.BotState st = Swarm.state(n);
                    if (st != null && st.online()) {
                        f.nameRow(n, 0xFF55FF55, "TPA", () -> hint(Swarm.tpaOne(mc, n)),
                                "Beenden", () -> hint(Swarm.quitOne(n)));
                    } else {
                        f.nameRow(n, 0xFFB4B4B4, "Auf den Server", () -> hint(Swarm.joinOne(mc, n)),
                                "Beenden", () -> hint(Swarm.quitOne(n)));
                    }
                    f.note(() -> Swarm.describe(Swarm.state(n), System.currentTimeMillis()));
                }
                f.section("Eigene Accounts");
                f.note(() -> {
                    List<String> c = crewList();
                    return c.isEmpty() ? Lang.t("Noch keine eigenen Accounts bekannt.")
                            : Lang.t("Erkannt:") + " " + String.join(", ", c);
                });
                f.note("Deine Bots und dein Hauptaccount lösen bei sich gegenseitig kein Auto-Logout aus, halten keine "
                        + "Miner an und werden nicht als Spieler in Sichtweite gemeldet. Erkannt wird das über die "
                        + "Verbindung auf deinem PC, ohne Chat-Nachricht, deshalb kann sich kein Fremder als Bot ausgeben.");
                f.wideButton("Liste leeren", false, () -> {
                    crew = "";
                    f.refresh();
                }, true);
                f.section("Alle Bots");
                f.wideButton("Alle ausloggen", true, () -> hint(Swarm.leaveAll()), true);
                f.wideButton("Alle Bot-Spiele beenden", false, () -> hint(Swarm.quitAll()), true);
                f.note("Ausloggen: Die Bots verlassen den Server, bleiben aber verbunden – mit „Alle auf den Server "
                        + "schicken“ kommen sie wieder. Beenden: Die Bot-Spiele werden ganz geschlossen.");
                f.section("Taste zum Beenden");
                f.wideButton(capturing ? Lang.t("Taste drücken (Entf = keine Taste)")
                        : Lang.t("Taste") + ": " + quitKeyName(), false, () -> {
                    capturing = true;
                    f.refresh();
                }, true);
                f.toggle("Zur Sicherheit zweimal drücken", () -> quitTwice, v -> quitTwice = v, true);
                f.note("Drückst du die Taste im Spiel (ohne offenes Menü), gehen alle Bot-Spiele zu. Ist „Zur "
                        + "Sicherheit zweimal drücken“ an, erst beim zweiten Druck innerhalb von 3 Sekunden. Standard ist "
                        + "die Ende-Taste.");
                f.section("Laufen und Springen");
                f.wideButton("Alle zu mir laufen", false, () -> hint(Swarm.callAll(mc)), true);
                f.toggle("Bots folgen mir", () -> MiscMods.swarmFollow, v -> {
                    MiscMods.swarmFollow = v;
                    if (v) {
                        followTarget = null; // hier immer alle
                        Swarm.followNow();
                    }
                }, false);
                f.wideButton("Alle anhalten", false, () -> hint(Swarm.stopAll()), true);
                f.note("Die Bots laufen selbst zu dir, aber nur, wenn sie auf demselben Server und in derselben Welt "
                        + "sind.");
                f.wideButton("Alle springen lassen", false, () -> hint(Swarm.jumpAll()), true);
                f.wideButton(Swarm.jumpLoop() ? "Dauerspringen ausschalten" : "Dauerspringen einschalten", false, () -> {
                    hint(Swarm.jumpLoopToggle());
                    f.refresh();
                }, true);
                f.section("Server und TPA");
                f.text("Server-Adresse (leer = mein Server)", () -> MiscMods.swarmJoin, v -> MiscMods.swarmJoin = v, "",
                        255, () -> "");
                f.wideButton("Alle auf den Server schicken", false, () -> hint(Swarm.joinAll(mc)), true);
                f.toggle("Neue Bots automatisch auf den Server schicken", () -> autoJoin, v -> autoJoin = v, true);
                f.note("Ein Bot, der sich neu verbindet und noch im Menü ist, kommt gleich auf den Server. Wer danach "
                        + "ausgeloggt wird, bleibt draußen.");
                f.toggle("Ihre TPA automatisch annehmen", () -> MiscMods.swarmAutoAccept,
                        v -> MiscMods.swarmAutoAccept = v, true);
                f.wideButton("Alle schicken mir eine TPA", false, () -> hint(Swarm.tpaAll(mc)), true);
                f.section("Farmen");
                f.choice("Farm", Swarm.FARMS, () -> farmKind, v -> farmKind = v, 0);
                f.wideButton("Alle Bots farmen lassen", true, () -> hint(Swarm.farmStart(null)), true);
                f.wideButton("Farmen stoppen", false, () -> hint(Swarm.farmStop(null)), true);
                f.note("Rohstoff-Farm: Die Bots bauen die Blöcke ab, die du in deiner Rohstoff-Farm unter „Blöcke "
                        + "suchen“ gewählt hast, und lagern mit den Befehlen unten ein. Jeder Bot braucht dafür sein "
                        + "eigenes Home „lager“ (z.B. per Schnellbefehl „/sethome lager“ an den Kisten). Die anderen "
                        + "Farmen laufen mit den Einstellungen des Bots.");
                f.section("Bewegungen");
                f.toggle("Weiche Bewegungen", () -> smoothMoves, v -> {
                    smoothMoves = v;
                    Swarm.sendSmooth();
                }, true);
                f.slider("Drehtempo (°/Tick)", 3, 30, () -> smoothSpeed, v -> {
                    smoothSpeed = v;
                    Swarm.sendSmooth();
                }, 12);
                f.note("Die Bots drehen sich beim Farmen und Laufen sanft, statt ruckartig zu springen: weich anlaufen, "
                        + "weich abbremsen. Kleiner = weicher, größer = schneller. Gilt sofort für alle Bots.");
                f.section("Befehl an alle");
                f.text("Befehl oder Nachricht", () -> MiscMods.swarmMessage, v -> MiscMods.swarmMessage = v, "", 256,
                        () -> "/spawn");
                f.wideButton("Alle senden das", false, () -> hint(Swarm.sayAll()), true);
                f.section("Befehle der Bots");
                f.text("Zum Lager", () -> farmToStorage, v -> farmToStorage = v, KiesFarm.DEF_TO_STORAGE, 256,
                        () -> KiesFarm.DEF_TO_STORAGE);
                f.text("Zurück zur Farm", () -> farmToFarm, v -> farmToFarm = v, KiesFarm.DEF_TO_FARM, 256,
                        () -> KiesFarm.DEF_TO_FARM);
                f.text("TPA-Befehl", () -> MiscMods.swarmTpaCmd, v -> MiscMods.swarmTpaCmd = v, "/tpa", 200,
                        () -> "/tpa {main}");
                f.text("Annehmen-Befehl", () -> MiscMods.swarmAcceptCmd, v -> MiscMods.swarmAcceptCmd = v, "/tpaccept",
                        200, () -> "/tpaccept {bot}");
                f.text("Schnellbefehl 1", () -> quick1, v -> quick1 = v, "/spawn", 256, () -> "/spawn");
                f.text("Schnellbefehl 2", () -> quick2, v -> quick2 = v, "/home", 256, () -> "/home");
                f.text("Schnellbefehl 3", () -> quick3, v -> quick3 = v, "/sethome lager", 256, () -> "/sethome lager");
                f.note("Platzhalter: {main} = dein Hauptaccount, {bot} = Name des Bots. Ohne {main} hängt der "
                        + "TPA-Befehl deinen Namen hinten an. Mehrere Befehle zum Lager oder zurück mit ; trennen. Die "
                        + "Schnellbefehle sind Knöpfe in der Bot-Steuerung.");
                f.note("Die Aktionen gibt es auch als Tasten: im Hauptmenü „Tasten zuweisen“, dann auf "
                        + "einen der „Bots:“-Einträge klicken.");
            }
            f.footer(() -> MiscMods.swarm, v -> MiscMods.swarm = v);
        });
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
        if (k == org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE || k == org.lwjgl.glfw.GLFW.GLFW_KEY_DELETE) {
            Keybinds.clear(Bots.QUIT_NAME);
        } else if (k != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            Keybinds.set(Bots.QUIT_NAME, k);
        }
        Bots.capturing = false; // Esc: abbrechen, Taste bleibt
        refresh();
        return true;
    }
}
