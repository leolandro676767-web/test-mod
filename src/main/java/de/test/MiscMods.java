package de.test;

import java.util.List;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.item.ItemStack;

/**
 * Misc-Module (Kategorie "Misc"). "Offhand Crash" ist bewusst nicht enthalten - das ist ein
 * Absturz-Exploit gegen andere Clients/Server. Discord Presence, Notebot und Swarm liegen in
 * eigenen Klassen (DiscordIpc, Notebot, Swarm/SwarmNet).
 */
public final class MiscMods {
    private MiscMods() {
    }

    // ---------- Schalter + Einstellungen ----------

    public static boolean antiPacketKick = false;
    public static int antiPacketKickMax = 20;       // max. ausgehende Pakete pro Tick

    public static boolean autoReconnect = false;
    public static int autoReconnectDelay = 5;       // Sekunden
    public static int autoReconnectMax = 0;         // hoechstens so viele Versuche hintereinander, 0 = unbegrenzt
    public static boolean autoReconnectBackoff = false; // nach jedem Fehlversuch laenger warten
    public static int autoReconnectAfterLogout = 0; // Minuten nach einem Auto-Logout doch neu verbinden, 0 = nie

    public static boolean betterBeacons = false;
    public static int beaconPrimary = 4;     // Index in BEACON_NAMES (Staerke)
    public static int beaconSecondary = 1;   // 0 = keiner, 1 = Regeneration, 2 = Hauptwirkung verstaerken

    public static boolean betterChat = false;
    public static boolean betterChatDedup = true;   // gleiche Nachricht buendeln (x2, x3)
    public static boolean betterChatTime = false;   // Uhrzeit davor
    public static int betterChatWindow = 10;        // Sekunden, in denen Wiederholungen ausgeblendet werden
    public static boolean betterChatFriends = false; // Nachrichten von Freunden hervorheben
    public static String betterChatFilter = "";     // Woerter, mit Komma getrennt: solche Nachrichten ausblenden

    public static boolean bookBot = false;          // einmalig: schreibt das Buch und schaltet sich aus
    public static String bookBotText = "1912 Utilities";
    public static int bookBotPages = 50;
    public static boolean bookBotSign = false;
    public static String bookBotTitle = "1912";

    public static boolean discordPresence = false;
    public static String discordAppId = "";           // Application ID der eigenen Discord-Anwendung
    public static String discordText = "1912 Utilities"; // zweite Zeile
    public static boolean discordShowServer = false;

    public static boolean inventoryTweaks = false;

    public static boolean messageAura = false;
    public static int messageAuraChunks = 6;        // Reichweite in Chunks
    public static int messageAuraDelay = 60;        // Sekunden pro Spieler
    public static String messageAuraText = "Hi %name%!";
    public static int messageAuraWho = 0;            // 0 = alle, 1 = nur Freunde, 2 = keine Freunde
    static final String[] MESSAGE_AURA_WHO = {"Alle", "Nur Freunde", "Keine Freunde"};

    public static boolean notebot = false;
    public static int notebotSong = 0;
    public static int notebotTempo = 4;      // Ticks je Schritt
    public static int notebotTuneDelay = 2;  // Ticks zwischen zwei Stimm-Klicks
    public static boolean notebotLoop = false;

    public static boolean notifier = false;
    public static boolean notifyDurability = true;
    public static int notifyDurabilityAt = 10;      // Prozent
    public static boolean notifyTotem = true;
    public static boolean notifyHealth = false;
    public static int notifyHealthAt = 6;           // Lebenspunkte (2 = 1 Herz)
    public static boolean notifyFullInv = false;
    public static boolean notifyPlayers = false;    // Spieler (keine Freunde) kommen in Sichtweite

    public static boolean packetCanceller = false;
    public static boolean cancelSwing = false;
    public static boolean cancelInteract = false;
    public static boolean cancelAction = false;
    public static boolean cancelMove = false;

    public static boolean serverSpoof = false;
    public static String serverSpoofBrand = "vanilla";

    public static boolean soundBlocker = false;
    /** Teile von Geraeusch-Namen, mit Komma getrennt (z.B. "portal, ghast, thunder"). */
    public static String soundBlockList = "portal, thunder";

    public static boolean spam = false;
    public static int spamDelay = 5;                // Sekunden
    public static int spamJitter = 0;               // Prozent: jeder Abstand zufaellig so viel kuerzer oder laenger
    public static String spamText = "1912 Utilities";

    public static boolean serverGuard = false;

    // Join-Schutz: beim Betreten eines (neuen) Servers alle Module aus, wie mit der Taste J
    public static boolean joinGuard = true;
    public static int joinGuardMode = 0;            // 0 nur neue Server, 1 jeder Server
    public static String joinKnown = "";            // Server, auf denen man schon war (mit Komma getrennt)
    static final String[] JOIN_MODES = {"Nur auf neuen Servern", "Bei jedem Server"};
    /** Server-Adressen (Teile reichen), mit Komma getrennt, z.B. "hypixel, gommehd". */
    public static String serverGuardList = "hypixel, gommehd";

    public static boolean swarm = false;
    public static int swarmMode = 0;                // 0 = Auto, 1 = Host, 2 = Worker
    public static String swarmHost = "127.0.0.1";
    public static int swarmPort = 19120;
    public static boolean swarmLan = false;         // Host auch fuer andere PCs im Netzwerk
    public static boolean swarmMirror = true;       // Module des Hosts auf die Worker uebertragen
    static boolean swarmFollow = false;             // Worker laufen dem Host nach (nicht gespeichert)
    public static String swarmMessage = "";
    public static String swarmJoin = "";              // Server fuer "Alle auf den Server" (leer = mein Server)
    public static String swarmTpaCmd = "/tpa";
    public static String swarmAcceptCmd = "/tpaccept";
    public static boolean swarmAutoAccept = true;   // TPA der Worker als Host gleich selbst annehmen
    public static boolean tpaConfirm = true;        // TPA-Menue des Servers selbst bestaetigen (gruene Scheibe/Wolle)

    // ---------- Zustand ----------

    private static int packetsThisTick = 0;
    private static int reconnectTicks = 0;
    private static int reconnectTries = 0;          // Versuche seit der letzten Verbindung
    private static long holdSince = 0;              // seit wann holdReconnect gilt (ms)
    /** Nach einem Auto-Log (Debris Miner) nicht automatisch neu verbinden; gilt bis zur naechsten Verbindung. */
    static boolean holdReconnect = false;
    private static ServerData lastServer = null;
    private static int spamTicks = 0;
    private static int spamWait = -1;              // Ticks bis zur naechsten Nachricht (mit Zufall), -1 = neu wuerfeln
    private static int spamWaitDelay;               // fuer welche Einstellung spamWait gewuerfelt wurde
    private static int spamWaitJitter;
    private static int beaconSentFor = -1;
    private static String guardLastServer = null;   // Fenster-ID, fuer das schon bezahlt wurde

    static final String[] BEACON_NAMES = {"Tempo", "Eile", "Resistenz", "Sprungkraft", "St\u00e4rke"};
    static final String[] BEACON_SECOND = {"Keine", "Regeneration", "Hauptwirkung st\u00e4rker"};
    private static boolean discordWasOn = false;
    private static long discordStart = 0;
    private static int discordTicks = 0;
    private static boolean durabilityWarned = false;
    private static boolean lastHadTotem = false;
    private static String lastChat = "";
    private static long lastChatTime = 0;
    private static final java.util.Map<String, Integer> auraCooldown = new java.util.HashMap<>();

    /** Better Chat: Nachricht enthaelt ein Wort aus dem Filter? */
    private static boolean filtered(Component message) {
        if (!betterChat || betterChatFilter == null || betterChatFilter.isBlank()) return false;
        String text = message.getString().toLowerCase(java.util.Locale.ROOT);
        for (String part : betterChatFilter.toLowerCase(java.util.Locale.ROOT).split(",")) {
            String w = part.trim();
            if (!w.isEmpty() && text.contains(w)) return true;
        }
        return false;
    }

    /** Better Chat: Stern in der Freundesfarbe vor die Nachricht. */
    private static Component highlight(Component message) {
        int col = Friends.color() & 0xFFFFFF;
        return Component.literal("★ ").withStyle(s -> s.withColor(col)).append(message);
    }

    /** Kommt in einer Server-Nachricht ein Freund als ganzes Wort vor? */
    private static boolean mentionsFriend(Component message) {
        String text = message.getString().toLowerCase(java.util.Locale.ROOT);
        for (String name : Friends.all()) {
            String n = name.toLowerCase(java.util.Locale.ROOT);
            if (n.isEmpty()) continue;
            for (int i = text.indexOf(n); i >= 0; i = text.indexOf(n, i + 1)) {
                int end = i + n.length();
                boolean before = i == 0 || !nameChar(text.charAt(i - 1));
                boolean after = end >= text.length() || !nameChar(text.charAt(end));
                if (before && after) return true;
            }
        }
        return false;
    }

    /** Zeichen, die in Minecraft-Namen vorkommen (Buchstaben, Ziffern, Unterstrich). */
    private static boolean nameChar(char c) {
        return c == '_' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
    }

    /** Better Chat: dieselbe Nachricht innerhalb des Zeitfensters nur einmal zeigen. */
    private static boolean allowRepeat(Component message) {
        if (filtered(message)) return false;
        if (!betterChat || !betterChatDedup) return true;
        String text = message.getString();
        long now = System.currentTimeMillis();
        boolean repeat = text.equals(lastChat) && now - lastChatTime < betterChatWindow * 1000L;
        lastChat = text;
        lastChatTime = now;
        return !repeat;
    }

    public static void register() {
        // gesendete Befehle (eigene und von der Mod): nach /tpa & Co. ein Bestaetigungs-Menue des Servers selbst anklicken
        net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents.COMMAND.register(cmd ->
                Safe.run("TPA-Menü selbst bestätigen", () -> TpaConfirm.onCommand(cmd)));
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            if (!overlay) Swarm.onChat(message.getString());
            return !(!overlay && (Squad.onChat(message.getString()) || PearlPull.onChat(message.getString())))
                    && (overlay || allowRepeat(message));
        });
        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, params, time) -> {
            Swarm.onChat(message.getString());
            if (Squad.onChat(message.getString()) || PearlPull.onChat(message.getString())) return false;
            if (!allowRepeat(message)) return false;
            if (betterChat && betterChatFriends && sender != null && Friends.listed(sender.name())) {
                // Spieler-Nachrichten lassen sich nicht aendern: selbst hervorgehoben einfuegen, das Original weglassen
                try {
                    Minecraft.getInstance().gui.hud.getChat().addPlayerMessage(highlight(message),
                            signed != null ? signed.signature() : null, null);
                    return false;
                } catch (RuntimeException e) {
                    return true;
                }
            }
            return true;
        });
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> {
            if (overlay || !betterChat) return message;
            Component out = message;
            if (betterChatFriends && mentionsFriend(message)) out = highlight(out);
            if (betterChatTime) {
                String t = java.time.LocalTime.now().toString().substring(0, 5);
                out = Component.literal("§7[" + t + "] §r").append(out);
            }
            return out;
        });
    }

    /** Server Spoof: die Client-Marke beim Verbinden austauschen (vom ConnectionMixin). */
    /** Fuer Mixins: darf Minecraft options.txt schreiben? (Bots nicht, siehe Bots.mayWriteOptions) */
    public static boolean mayWriteOptions() {
        return Bots.mayWriteOptions();
    }

    // ---------- Grafikschnittstelle (26.4: "Standard" ist Vulkan, das ist noch experimentell) ----------

    /** Schon einmal auf OpenGL gestellt: danach bleibt deine eigene Wahl, auch Vulkan (gespeichert). */
    public static boolean gfxOpenGlDone = false;
    private static boolean gfxChecked;
    static final String[] GFX_NAMES = {"Standard", "OpenGL", "Vulkan"};

    /**
     * Einmal, sobald der Hauptaccount in einer Welt ist (Bots schreiben options.txt nicht): steht Minecraft noch auf
     * "Standard" oder Vulkan, auf OpenGL stellen. Vulkan hat mit mehreren Fenstern die Grafikkarte aufgehaengt.
     * Gilt ab dem naechsten Start, fuer alle Accounts im Profil.
     */
    static void gfxTick(Minecraft mc) {
        if (gfxChecked || mc.player == null) return;
        gfxChecked = true;
        if (gfxOpenGlDone || !mayWriteOptions()) return;
        gfxOpenGlDone = true;
        if (gfxIndex(mc) != 1) {
            setGfx(mc, 1);
            mc.player.sendSystemMessage(Lang.literal("§d1912: " + Lang.t("Grafik auf OpenGL umgestellt: Vulkan ist "
                    + "in Minecraft 26.4 noch experimentell und hat deine Grafikkarte aufgehängt. Gilt ab dem nächsten "
                    + "Start, auch für die Bots.")));
        }
        TestConfig.save();
    }

    /** Eingestellte Grafikschnittstelle: 0 = Standard, 1 = OpenGL, 2 = Vulkan. */
    static int gfxIndex(Minecraft mc) {
        return switch (mc.options.preferredGraphicsBackend().get()) {
            case OPENGL -> 1;
            case VULKAN -> 2;
            default -> 0;
        };
    }

    /** Grafikschnittstelle waehlen und options.txt speichern (wirkt ab dem naechsten Start). */
    static void setGfx(Minecraft mc, int i) {
        mc.options.preferredGraphicsBackend().set(i == 1 ? net.minecraft.client.PreferredGraphicsApi.OPENGL
                : i == 2 ? net.minecraft.client.PreferredGraphicsApi.VULKAN
                : net.minecraft.client.PreferredGraphicsApi.DEFAULT);
        mc.options.save();
    }

    /** Fuer Mixins: zeichnet dieser Bot gerade nichts (Fenster hinten)? */
    public static boolean botViewHidden() {
        return Bots.viewHidden(Minecraft.getInstance());
    }

    /** Fuer Mixins: Bot, dessen Fenster hinten oder minimiert ist: kein Bild an Windows abgeben. */
    public static boolean botNoFrame(boolean minimized) {
        return Bots.noFrame(Minecraft.getInstance(), minimized);
    }

    /**
     * Fuer Mixins: Angriffstaste gilt auch ohne gefangene Maus (Fenster hinten), wenn ein Bot oder die Rohstoff-Farm
     * sie haelt.
     */
    public static boolean backgroundAttack(Minecraft mc) {
        return (swarm && Bots.bot || TestClient.areaActive) && mc.options.keyAttack.isDown();
    }

    /** Fuer Mixins: laeuft dieses Spiel als Bot? */
    public static boolean botRunning() {
        return swarm && Bots.bot;
    }

    /** Fuer Mixins: statt Welt und Anzeigen den Hinweis des Bots zeichnen. */
    public static void drawBotHidden(net.minecraft.client.gui.GuiGraphicsExtractor g) {
        Bots.drawHidden(g);
    }

    /** Fuer Mixins: Ressourcenpaket des Servers ueberspringen? (Bots, siehe Bots.skipPack) */
    public static boolean skipPack() {
        return Bots.skipPack();
    }

    /** Fuer Mixins (Netzwerk-Thread): ein Paket wurde uebersprungen. */
    public static void packSkipped() {
        Bots.packSkipped();
    }

    public static Packet<?> transform(Packet<?> packet) {
        if (serverSpoof && packet instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket cp
                && cp.payload() instanceof net.minecraft.network.protocol.common.custom.BrandPayload) {
            String brand = serverSpoofBrand == null || serverSpoofBrand.isBlank() ? "vanilla" : serverSpoofBrand.strip();
            return new net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket(
                    new net.minecraft.network.protocol.common.custom.BrandPayload(brand));
        }
        return packet;
    }

    /** Book Bot: Buch und Feder in der Hand beschreiben (und optional signieren). */
    private static void runBookBot(Minecraft mc) {
        var p = mc.player;
        if (!p.getMainHandItem().is(net.minecraft.world.item.Items.WRITABLE_BOOK)) {
            p.sendSystemMessage(Lang.literal("\u00a7c1912: Book Bot - erst Buch und Feder in die Hand nehmen"));
            return;
        }
        String text = bookBotText == null || bookBotText.isBlank() ? "1912 Utilities" : bookBotText;
        if (text.length() > 1024) text = text.substring(0, 1024);
        java.util.List<String> pages = new java.util.ArrayList<>();
        for (int i = 0; i < Math.max(1, Math.min(100, bookBotPages)); i++) pages.add(text);
        java.util.Optional<String> title = java.util.Optional.empty();
        if (bookBotSign) {
            String t = bookBotTitle == null || bookBotTitle.isBlank() ? "1912" : bookBotTitle.strip();
            title = java.util.Optional.of(t.length() > 32 ? t.substring(0, 32) : t);
        }
        int slot = p.getInventory().getSelectedSlot();
        mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundEditBookPacket(slot, pages, title));
        p.sendSystemMessage(Lang.literal("\u00a7a1912: Book Bot - " + pages.size() + " Seiten geschrieben"
                + (bookBotSign ? " und signiert" : "")));
    }

    /** Vom ConnectionMixin ueber PlayerMods.onSend. true = Paket nicht senden. */
    public static boolean onSend(Packet<?> packet) {
        if (packetCanceller) {
            if (cancelSwing && packet instanceof net.minecraft.network.protocol.game.ServerboundPunchPacket) return true;
            if (cancelInteract && packet instanceof ServerboundInteractPacket) return true;
            if (cancelAction && packet instanceof ServerboundPlayerActionPacket) return true;
            if (cancelMove && packet instanceof ServerboundMovePlayerPacket) return true;
        }
        if (antiPacketKick) {
            if (packetsThisTick >= antiPacketKickMax && packet instanceof ServerboundMovePlayerPacket) return true;
            packetsThisTick++;
        }
        return false;
    }

    // ---------- Tick ----------

    public static void tick(Minecraft mc) {
        packetsThisTick = 0;
        if (mc.getCurrentServer() != null) lastServer = mc.getCurrentServer();

        holdReconnect = false; // wieder verbunden
        holdSince = 0;
        if (mc.player != null && mc.player.tickCount > 100) reconnectTries = 0; // Verbindung haelt
        if (autoReconnect) runAutoReconnect(mc);
        else reconnectTicks = 0;

        Notebot.tick(mc);
        Swarm.tick(mc);
        if (discordPresence) {
            runDiscord(mc);
        } else if (discordWasOn) {
            discordWasOn = false;
            DiscordIpc.stop();
        }
        if (mc.player == null) return;

        if (spam && mc.gui.screen() == null) {
            if (spamWait < 0 || spamWaitDelay != spamDelay || spamWaitJitter != spamJitter) nextSpamWait();
            if (++spamTicks >= spamWait) {
                spamTicks = 0;
                nextSpamWait();
                sendChat(mc, spamText);
            }
        } else if (!spam) {
            spamWait = -1;
        }
        if (notifier) runNotifier(mc);
        if (bookBot) {
            bookBot = false;
            if (mc.getConnection() != null) runBookBot(mc);
        }
        if (messageAura) runMessageAura(mc);
        if (betterBeacons) runBetterBeacons(mc);

    }

    /** Discord Presence: einmal pro Sekunde melden, was gerade angezeigt werden soll. */
    private static void runDiscord(Minecraft mc) {
        if (!discordWasOn) {
            discordWasOn = true;
            discordStart = System.currentTimeMillis();
            discordTicks = 0;
        }
        if (discordTicks++ % 20 != 0) return;
        String where;
        if (mc.level == null) {
            where = "Im Hauptmen\u00fc";
        } else if (mc.getCurrentServer() != null) {
            where = discordShowServer ? "Spielt auf " + mc.getCurrentServer().ip : "Spielt im Mehrspieler";
        } else {
            where = "Spielt im Einzelspieler";
        }
        DiscordIpc.update(discordAppId, where, discordText, discordStart);
    }

    /** true, wenn die Adresse auf der Schutz-Liste steht. */
    static boolean guarded(String address) {
        if (address == null) return false;
        String a = address.toLowerCase(java.util.Locale.ROOT);
        for (String part : serverGuardList.toLowerCase(java.util.Locale.ROOT).split(",")) {
            String t = part.trim();
            if (!t.isEmpty() && a.contains(t)) return true;
        }
        return false;
    }

    /**
     * Server-Schutz: beim Betreten eines Servers von der Liste alle Module ausschalten (wie die
     * J-Taste - mit J kommen sie zurueck, wenn man das wirklich will).
     */
    private static Object joinLastConnection;

    /**
     * Gleich nach dem Betreten einer Welt, noch vor den Modulen (aus TestClient): Server-Schutz und
     * Join-Schutz schalten bei Bedarf alle Module aus.
     */
    static void joinTick(Minecraft mc) {
        runServerGuard(mc);
        runJoinGuard(mc);
    }

    /** Adresse ohne Standard-Port, klein geschrieben. */
    static String serverKey(String ip) {
        String s = ip == null ? "" : ip.strip().toLowerCase(java.util.Locale.ROOT);
        if (s.endsWith(":25565")) s = s.substring(0, s.length() - 6);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s.replace(",", "");
    }

    static int knownServers() {
        int n = 0;
        for (String part : joinKnown.split(",")) {
            if (!part.isBlank()) n++;
        }
        return n;
    }

    private static void runJoinGuard(Minecraft mc) {
        var conn = mc.getConnection();
        if (conn == null || mc.player == null || mc.level == null) {
            joinLastConnection = null;
            return;
        }
        if (conn == joinLastConnection) return; // nur einmal pro Verbindung (auch bei Dimensionswechsel)
        joinLastConnection = conn;
        ServerData sd = mc.getCurrentServer();
        if (sd == null) return; // Einzelspieler
        String key = serverKey(sd.ip);
        if (key.isEmpty()) return;
        boolean known = false;
        for (String part : joinKnown.split(",")) {
            if (part.strip().equals(key)) {
                known = true;
                break;
            }
        }
        if (!known) {
            joinKnown = joinKnown.isBlank() ? key : joinKnown + "," + key; // auch merken, wenn der Schutz aus ist
            TestConfig.save();
        }
        if (!joinGuard || (joinGuardMode == 0 && known)) return;
        if (!Keybinds.PANIC.isEmpty()) return; // schon alles aus (z.B. vom Server-Schutz)
        Keybinds.panic();
        if (Keybinds.PANIC.isEmpty()) return; // es war nichts an
        Integer code = Keybinds.get(Keybinds.PANIC_NAME);
        String k = code != null ? Keybinds.keyName(code) : Lang.t(Keybinds.PANIC_NAME);
        mc.player.sendSystemMessage(Lang.literal("§e1912: " + Lang.t(known ? "Join-Schutz: alle Module aus. "
                : "Join-Schutz: neuer Server - alle Module aus. ") + Lang.t("Wieder an mit: ") + k));
    }

    private static void runServerGuard(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            guardLastServer = null;
            return;
        }
        String ip = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "";
        if (ip.equals(guardLastServer)) return;
        guardLastServer = ip;
        if (!serverGuard || !guarded(ip)) return;
        if (!Keybinds.PANIC.isEmpty()) return; // schon alles aus
        Keybinds.panic();
        mc.player.sendSystemMessage(Lang.literal("\u00a7e1912: Server-Schutz - auf " + ip
                + " wurden alle Module ausgeschaltet."));
    }

    private static net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> beaconEffect(int i) {
        return switch (i) {
            case 0 -> net.minecraft.world.effect.MobEffects.SPEED;
            case 1 -> net.minecraft.world.effect.MobEffects.HASTE;
            case 2 -> net.minecraft.world.effect.MobEffects.RESISTANCE;
            case 3 -> net.minecraft.world.effect.MobEffects.JUMP_BOOST;
            default -> net.minecraft.world.effect.MobEffects.STRENGTH;
        };
    }

    /**
     * Better Beacons: sobald im Leuchtfeuer-Fenster ein Bezahl-Item liegt, werden die gewaehlten
     * Wirkungen gesetzt - auch solche, die die Pyramide eigentlich noch nicht freischaltet.
     */
    private static void runBetterBeacons(Minecraft mc) {
        var p = mc.player;
        if (!(p.containerMenu instanceof net.minecraft.world.inventory.BeaconMenu menu)) {
            beaconSentFor = -1;
            return;
        }
        if (beaconSentFor == menu.containerId || !menu.getSlot(0).hasItem() || mc.getConnection() == null) return;
        beaconSentFor = menu.containerId;
        var primary = beaconEffect(beaconPrimary);
        java.util.Optional<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> second =
                beaconSecondary == 1 ? java.util.Optional.of(net.minecraft.world.effect.MobEffects.REGENERATION)
                        : beaconSecondary == 2 ? java.util.Optional.of(primary) : java.util.Optional.empty();
        mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundSetBeaconPacket(
                java.util.Optional.of(primary), second));
        p.sendSystemMessage(Lang.literal("\u00a7a1912: Leuchtfeuer gesetzt: " + Lang.t(BEACON_NAMES[Math.floorMod(beaconPrimary, 5)])
                + (beaconSecondary == 0 ? "" : " + " + BEACON_SECOND[beaconSecondary])));
    }

    /** Naechsten Abstand fuer Spam auswuerfeln. */
    private static void nextSpamWait() {
        spamWaitDelay = spamDelay;
        spamWaitJitter = spamJitter;
        spamWait = spamTicksFor(spamDelay, spamJitter, java.util.concurrent.ThreadLocalRandom.current().nextDouble());
    }

    /**
     * Ticks bis zur naechsten Spam-Nachricht: der Abstand (Sekunden), zufaellig um bis zu jitter Prozent kuerzer oder
     * laenger (r = Zufallszahl von 0 bis 1). Nie unter einer Sekunde.
     */
    static int spamTicksFor(int delaySec, int jitterPct, double r) {
        double base = Math.max(1, delaySec) * 20.0;
        double j = Math.max(0, Math.min(100, jitterPct)) / 100.0;
        double f = 1.0 + j * (2.0 * Math.max(0.0, Math.min(1.0, r)) - 1.0);
        return Math.max(20, (int) Math.round(base * f));
    }

    /** Hinweis unter den Reglern: in welchem Bereich die Abstaende liegen. */
    static String spamRangeNote() {
        if (spamJitter <= 0) return Lang.t("Immer genau der gleiche Abstand.");
        double lo = spamTicksFor(spamDelay, spamJitter, 0.0) / 20.0;
        double hi = spamTicksFor(spamDelay, spamJitter, 1.0) / 20.0;
        return Lang.t("Jede Nachricht kommt zufällig nach # bis # Sekunden.").replaceFirst("#", secs(lo))
                .replaceFirst("#", secs(hi));
    }

    /** "4,5" (auf Englisch "4.5"), ganze Zahlen ohne Komma. */
    private static String secs(double v) {
        String t = Math.abs(v - Math.round(v)) < 0.05 ? Long.toString(Math.round(v))
                : String.format(java.util.Locale.ROOT, "%.1f", v);
        return Lang.code().equals("en") ? t : t.replace('.', ',');
    }

    static void sendChat(Minecraft mc, String text) {
        if (mc.getConnection() == null || text == null || text.isBlank()) return;
        String msg = text.strip();
        if (msg.startsWith("/")) {
            mc.getConnection().sendCommand(msg.substring(1));
        } else {
            mc.getConnection().sendChat(msg);
        }
    }

    /** Ohne Welt (z.B. nach einem Rauswurf): nur Auto Reconnect. */
    public static void tickOffline(Minecraft mc) {
        Swarm.tick(mc); // Worker koennen auch aus dem Menue heraus einen Server betreten
        if (holdReconnect && holdSince == 0) holdSince = System.currentTimeMillis();
        boolean waited = holdReconnect && autoReconnectAfterLogout > 0
                && System.currentTimeMillis() - holdSince >= autoReconnectAfterLogout * 60_000L;
        if (autoReconnect && (!holdReconnect || waited)) runAutoReconnect(mc);
        else reconnectTicks = 0;
    }

    private static void runAutoReconnect(Minecraft mc) {
        Screen current = mc.gui.screen();
        if (!(current instanceof DisconnectedScreen)) {
            reconnectTicks = 0;
            return;
        }
        if (lastServer == null) return;
        if (autoReconnectMax > 0 && reconnectTries >= autoReconnectMax) return; // genug versucht
        int delay = autoReconnectDelay;
        // laenger warten mit jedem Versuch, hoechstens 5 Minuten (oder die eingestellte Zeit, wenn die laenger ist)
        if (autoReconnectBackoff) {
            delay = Math.min(Math.max(300, autoReconnectDelay), autoReconnectDelay * (1 + reconnectTries));
        }
        if (++reconnectTicks < delay * 20) return;
        reconnectTicks = 0;
        reconnectTries++;
        try {
            net.minecraft.client.gui.screens.ConnectScreen.startConnecting(
                    current, mc, net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(lastServer.ip),
                    lastServer, false, null);
        } catch (RuntimeException e) {
            System.err.println("[1912] Auto Reconnect fehlgeschlagen: " + e);
            autoReconnect = false;
        }
    }

    private static boolean healthWarned;
    private static boolean invWarned;
    private static java.util.Map<Integer, String> seenPlayers = new java.util.HashMap<>();
    private static Object seenLevel;

    private static void runNotifier(Minecraft mc) {
        var p = mc.player;
        if (notifyHealth) {
            if (p.getHealth() <= notifyHealthAt && p.isAlive()) {
                if (!healthWarned) {
                    healthWarned = true;
                    p.sendSystemMessage(Lang.literal("§c1912: " + Lang.t("Wenig Leben: ")
                            + String.format(java.util.Locale.ROOT, "%.1f", p.getHealth() / 2f).replace(".0", "")
                            + " ❤"));
                }
            } else if (p.getHealth() > notifyHealthAt + 2) {
                healthWarned = false;
            }
        }
        if (notifyFullInv) {
            boolean full = true;
            for (int i = 0; i < 36; i++) {
                if (p.getInventory().getItem(i).isEmpty()) {
                    full = false;
                    break;
                }
            }
            if (full && !invWarned) {
                invWarned = true;
                p.sendSystemMessage(Lang.literal("§e1912: " + Lang.t("Inventar voll")));
            } else if (!full) {
                invWarned = false;
            }
        }
        if (notifyPlayers) {
            java.util.Map<Integer, String> now = new java.util.HashMap<>();
            for (var o : mc.level.players()) {
                if (o == p || !PlayerMods.isRealPlayer(mc, o) || Friends.listed(o.getGameProfile().name())
                        || Bots.isCrew(o.getGameProfile().name())) {
                    continue;
                }
                now.put(o.getId(), o.getGameProfile().name());
                // erst nach einem Welt- oder Dimensionswechsel nicht gleich alle melden
                if (seenLevel == mc.level && !seenPlayers.containsKey(o.getId())) {
                    p.sendSystemMessage(Lang.literal("§e1912: " + Lang.t("Spieler in Sichtweite: ")
                            + o.getGameProfile().name() + " (" + Math.round(p.distanceTo(o)) + "m)"));
                }
            }
            seenPlayers = now;
            seenLevel = mc.level;
        } else {
            seenPlayers.clear();
            seenLevel = null;
        }
        if (notifyDurability) {
            ItemStack main = p.getMainHandItem();
            if (main.isDamageableItem()) {
                int left = main.getMaxDamage() - main.getDamageValue();
                int pct = left * 100 / main.getMaxDamage();
                if (pct <= notifyDurabilityAt && !durabilityWarned) {
                    durabilityWarned = true;
                    p.sendSystemMessage(Lang.literal("§e1912: Werkzeug fast kaputt (" + pct + "%)"));
                } else if (pct > notifyDurabilityAt) {
                    durabilityWarned = false;
                }
            }
        }
        if (notifyTotem) {
            boolean hasTotem = p.getOffhandItem().is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)
                    || p.getMainHandItem().is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING);
            if (lastHadTotem && !hasTotem) {
                p.sendSystemMessage(Lang.literal("§c1912: Totem verbraucht!"));
            }
            lastHadTotem = hasTotem;
        }
    }

    private static void runMessageAura(Minecraft mc) {
        for (var other : mc.level.players()) {
            if (other == mc.player) continue;
            if (other.distanceTo(mc.player) > messageAuraChunks * 16) continue;
            if (messageAuraWho == 1 && !Friends.is(other)) continue;
            if (messageAuraWho == 2 && Friends.is(other)) continue;
            String name = other.getName().getString();
            int cd = auraCooldown.getOrDefault(name, 0);
            if (cd > 0) {
                auraCooldown.put(name, cd - 1);
                continue;
            }
            auraCooldown.put(name, messageAuraDelay * 20);
            sendChat(mc, messageAuraText.replace("%name%", name));
            return; // einer pro Tick
        }
    }

    // ---------- Menues ----------

    public static Screen screen(String module, Screen parent) {
        return switch (module) {
            case "Anti Packet Kick" -> new ModuleScreen(parent, module, f -> {
                f.description("Begrenzt ausgehende Pakete, um „too many\npackets“-Kicks zu vermeiden.");
                f.section("Allgemein");
                f.slider("Max. Pakete/Tick", 5, 500, () -> antiPacketKickMax, v -> antiPacketKickMax = v, 20);
                f.footer(() -> antiPacketKick, v -> antiPacketKick = v);
            });
            case "Auto Reconnect" -> new ModuleScreen(parent, module, f -> {
                f.description("Verbindet nach einem Rauswurf automatisch\nneu zum letzten Server.");
                f.section("Allgemein");
                f.slider("Verzögerung (s)", 1, 600, () -> autoReconnectDelay, v -> autoReconnectDelay = v, 5);
                f.slider("Höchstens Versuche (0 = immer weiter)", 0, 1000, () -> autoReconnectMax,
                        v -> autoReconnectMax = v, 0);
                f.toggle("Nach jedem Fehlversuch länger warten", () -> autoReconnectBackoff,
                        v -> autoReconnectBackoff = v, false);
                f.slider("Nach Auto-Logout neu verbinden nach (Minuten, 0 = nie)", 0, 1440,
                        () -> autoReconnectAfterLogout, v -> autoReconnectAfterLogout = v, 0);
                f.note("Länger warten: beim 2. Versuch doppelt so lange, beim 3. dreimal so lange und so weiter "
                        + "(höchstens 5 Minuten). Auto-Logout und der Auto-Log der Miner verbinden sonst nie von "
                        + "selbst neu.");
                f.footer(() -> autoReconnect, v -> autoReconnect = v);
            });
            case "Better Beacons" -> new ModuleScreen(parent, module, f -> {
                f.description("W\u00e4hlt Leuchtfeuer-Wirkungen unabh\u00e4ngig von der Gr\u00f6\u00dfe der Pyramide.\nLeuchtfeuer \u00f6ffnen, Bezahl-Item (z.B. Eisenbarren) reinlegen - fertig.");
                f.section("Wirkungen");
                f.choice("Hauptwirkung", BEACON_NAMES, () -> beaconPrimary, v -> beaconPrimary = v, 4);
                f.choice("Zweite Wirkung", BEACON_SECOND, () -> beaconSecondary, v -> beaconSecondary = v, 1);
                f.note("Die zweite Wirkung gibt Minecraft nur bei voller Pyramide (4 Stufen).");
                f.footer(() -> betterBeacons, v -> betterBeacons = v);
            });
            case "Better Chat" -> new ModuleScreen(parent, module, f -> {
                f.description("Verbessert den Chat.");
                f.section("Allgemein");
                f.toggle("Uhrzeit davor", () -> betterChatTime, v -> betterChatTime = v, false);
                f.toggle("Wiederholungen ausblenden", () -> betterChatDedup, v -> betterChatDedup = v, true);
                f.slider("Zeitfenster (s)", 1, 600, () -> betterChatWindow, v -> betterChatWindow = v, 10);
                f.toggle("Nachrichten von Freunden hervorheben", () -> betterChatFriends, v -> betterChatFriends = v,
                        false);
                f.text("Ausblenden, wenn darin vorkommt", () -> betterChatFilter, v -> betterChatFilter = v, "", 200,
                        null);
                f.note("Freunde bekommen einen Stern in ihrer Farbe. Beim Filter mehrere Wörter mit Komma "
                        + "trennen - Groß- und Kleinschreibung ist egal.");
                f.footer(() -> betterChat, v -> betterChat = v);
            });
            case "Book Bot" -> new ModuleScreen(parent, module, f -> {
                f.description("Beschreibt Buch und Feder in deiner Hand\nund schaltet sich danach wieder aus.");
                f.section("Inhalt");
                f.text("Text je Seite", () -> bookBotText, v -> bookBotText = v, "1912 Utilities");
                f.slider("Seiten", 1, 100, () -> bookBotPages, v -> bookBotPages = v, 50);
                f.section("Signieren");
                f.toggle("Buch signieren", () -> bookBotSign, v -> bookBotSign = v, false);
                f.text("Titel", () -> bookBotTitle, v -> bookBotTitle = v, "1912");
                f.footer(() -> bookBot, v -> bookBot = v);
            });
            case "Discord Presence" -> new ModuleScreen(parent, module, f -> {
                f.description("Zeigt in Discord, dass du gerade spielst.\nDiscord muss auf diesem PC laufen.");
                f.section("Allgemein");
                f.text("App-ID", () -> discordAppId, v -> discordAppId = v, "");
                f.text("Zweite Zeile", () -> discordText, v -> discordText = v, "1912 Utilities");
                f.toggle("Server-Adresse zeigen", () -> discordShowServer, v -> discordShowServer = v, false);
                f.note(() -> "Status: " + Lang.t(DiscordIpc.status()));
                f.note("App-ID: auf discord.com/developers/applications eine Anwendung anlegen. Ihr Name "
                        + "erscheint in Discord als Spiel. Die Application ID dann hier eintragen.");
                f.footer(() -> discordPresence, v -> discordPresence = v);
            });
            case "Inventory Tweaks" -> new ModuleScreen(parent, module, f -> {
                f.description("Sortiert dein Inventar nach deiner eigenen Aufteilung\n"
                        + "(Schwert, Werkzeuge, Bl\u00f6cke, Perlen und mehr auf feste Pl\u00e4tze).");
                f.wideButton("Aufteilung festlegen", true, () -> Minecraft.getInstance().gui.setScreen(
                        new InvLayoutScreen(Minecraft.getInstance().gui.screen())));
                f.footer(() -> inventoryTweaks, v -> inventoryTweaks = v);
            });
            case "Message Aura" -> new ModuleScreen(parent, module, f -> {
                f.description("Schreibt Spielern in der Nähe automatisch.\n%name% wird ersetzt.");
                f.section("Allgemein");
                f.text("Text", () -> messageAuraText, v -> messageAuraText = v, "Hi %name%!");
                f.slider("Reichweite (Chunks)", 1, 64, () -> messageAuraChunks, v -> messageAuraChunks = v, 6);
                f.slider("Pause je Spieler (s)", 5, 3600, () -> messageAuraDelay, v -> messageAuraDelay = v, 60);
                f.choice("Wen anschreiben", MESSAGE_AURA_WHO, () -> messageAuraWho, v -> messageAuraWho = v, 0);
                f.footer(() -> messageAura, v -> messageAura = v);
            });
            case "Notebot" -> new ModuleScreen(parent, module, f -> {
                f.description("Spielt ein Lied auf Notenbl\u00f6cken in deiner N\u00e4he.\nStell dich so hin, dass du alle erreichst (ca. 4 Bl\u00f6cke).");
                f.section("Lied");
                f.choice("Lied", Notebot.SONG_NAMES, () -> notebotSong, v -> notebotSong = v, 0);
                f.slider("Tempo (Ticks je Note)", 1, 40, () -> notebotTempo, v -> notebotTempo = v, 4);
                f.toggle("Wiederholen", () -> notebotLoop, v -> notebotLoop = v, false);
                f.section("Stimmen");
                f.slider("Pause je Klick (Ticks)", 1, 40, () -> notebotTuneDelay, v -> notebotTuneDelay = v, 2);
                f.note("Eigene Datei: config/" + Notebot.FILE_NAME + " - Noten mit Leerzeichen: c d e f g a h, "
                        + "c2 = h\u00f6here Oktave, c# = Halbton, - = Pause, c+e+g = Akkord. "
                        + "Nicht im Kreativmodus. \u00dcber jedem Notenblock muss Luft sein.");
                f.footer(() -> notebot, v -> notebot = v);
            });
            case "Notifier" -> new ModuleScreen(parent, module, f -> {
                f.description("Meldet wichtige Ereignisse im Chat.");
                f.section("Allgemein");
                f.toggle("Haltbarkeit", () -> notifyDurability, v -> notifyDurability = v, true);
                f.slider("Warnen bei (%)", 1, 99, () -> notifyDurabilityAt, v -> notifyDurabilityAt = v, 10);
                f.toggle("Totem verbraucht", () -> notifyTotem, v -> notifyTotem = v, true);
                f.toggle("Wenig Leben", () -> notifyHealth, v -> notifyHealth = v, false);
                f.slider("Leben ≤ (2 = 1 Herz)", 2, 40, () -> notifyHealthAt, v -> notifyHealthAt = v, 6);
                f.toggle("Inventar voll", () -> notifyFullInv, v -> notifyFullInv = v, false);
                f.toggle("Spieler in Sichtweite (keine Freunde)", () -> notifyPlayers, v -> notifyPlayers = v, false);
                f.note("Freunde in Sichtweite meldet schon die Freundesliste (Menü → Freunde).");
                f.footer(() -> notifier, v -> notifier = v);
            });
            case "Packet Canceller" -> new ModuleScreen(parent, module, f -> {
                f.description("Blockiert gewählte ausgehende Pakete.\nVorsicht: kann dich vom Server trennen.");
                f.section("Blockieren");
                f.toggle("Schlagen (Swing)", () -> cancelSwing, v -> cancelSwing = v, false);
                f.toggle("Interagieren", () -> cancelInteract, v -> cancelInteract = v, false);
                f.toggle("Block-Aktion", () -> cancelAction, v -> cancelAction = v, false);
                f.toggle("Bewegung", () -> cancelMove, v -> cancelMove = v, false);
                f.footer(() -> packetCanceller, v -> packetCanceller = v);
            });
            case "Server Spoof" -> new ModuleScreen(parent, module, f -> {
                f.description("Meldet dem Server beim Verbinden eine\nandere Client-Marke (z.B. vanilla).\nGilt ab der n\u00e4chsten Verbindung.");
                f.section("Allgemein");
                f.text("Marke", () -> serverSpoofBrand, v -> serverSpoofBrand = v, "vanilla");
                f.footer(() -> serverSpoof, v -> serverSpoof = v);
            });
            case "Sound Blocker" -> new ModuleScreen(parent, module, f -> {
                f.description("Stummt Ger\u00e4usche, die der Server schickt\n(Mobs, Portale, Gewitter, Explosionen und mehr).");
                f.section("Allgemein");
                f.text("Ger\u00e4usche", () -> soundBlockList, v -> soundBlockList = v, "portal, thunder");
                f.note("Teile des Namens, mit Komma getrennt - z.B. ghast, portal, thunder, explode, villager.");
                f.footer(() -> soundBlocker, v -> soundBlocker = v);
            });
            case "Spam" -> new ModuleScreen(parent, module, f -> {
                f.description("Schreibt wiederholt eine Nachricht.\nBeginnt mit / für Befehle.");
                f.section("Allgemein");
                f.text("Text", () -> spamText, v -> spamText = v, "1912 Utilities");
                f.slider("Abstand (s)", 1, 3600, () -> spamDelay, v -> spamDelay = v, 5);
                f.slider("Zufällige Abweichung (%)", 0, 100, () -> spamJitter, v -> spamJitter = v, 0);
                f.note(MiscMods::spamRangeNote);
                f.footer(() -> spam, v -> spam = v);
            });
            case "Join-Schutz" -> new ModuleScreen(parent, module, f -> {
                f.description("Schaltet beim Betreten eines Servers alle Module aus - genau so, als hättest du die "
                        + "Taste „Alle Module aus / an“ (J) gedrückt. Mit J gehen sie wieder an.");
                f.choice("Wann", JOIN_MODES, () -> joinGuardMode, v -> joinGuardMode = v, 0);
                f.note(() -> "Bekannte Server: " + knownServers());
                f.wideButton("Bekannte Server vergessen", false, () -> {
                    joinKnown = "";
                    TestConfig.save();
                });
                f.note("Neu heißt: Auf diesem Server warst du mit 1912 Utilities noch nie. Nach einem Wechsel der "
                        + "Dimension oder Lobby passiert nichts. Freunde, Server-Schutz und Join-Schutz bleiben an.");
                f.footer(() -> joinGuard, v -> joinGuard = v);
            });
            case "Server-Schutz" -> new ModuleScreen(parent, module, f -> {
                f.description("Schaltet beim Betreten bestimmter Server automatisch alle Module aus - "
                        + "damit du dort nicht aus Versehen etwas anhast, das verboten ist.");
                f.section("Server");
                f.text("Adressen", () -> serverGuardList, v -> serverGuardList = v, "hypixel, gommehd");
                f.note("Teile der Adresse, mit Komma getrennt. Mit J holst du die Module zur\u00fcck.");
                f.footer(() -> serverGuard, v -> serverGuard = v);
            });
            case "Swarm" -> new ModuleScreen(parent, module, f -> {
                f.description("Steuert mehrere eigene Spiele gemeinsam: eines ist der Host,\ndie anderen verbinden sich als Worker und machen mit.");
                f.section("Verbindung");
                f.choice("Rolle", Swarm.MODES, () -> swarmMode, v -> swarmMode = v, 0);
                f.text("Host-Adresse", () -> swarmHost, v -> swarmHost = v, "127.0.0.1");
                f.number("Port", () -> swarmPort, v -> swarmPort = v, 19120);
                f.toggle("Auch andere PCs (LAN)", () -> swarmLan, v -> swarmLan = v, false);
                f.note(() -> "Status: " + Lang.t(SwarmNet.status()));
                f.note("Auto: das erste Spiel auf diesem PC wird Host, alle weiteren werden Worker.");
                f.section("Host steuert die Worker");
                f.toggle("Module spiegeln", () -> swarmMirror, v -> swarmMirror = v, true);
                f.toggle("Worker folgen mir", () -> swarmFollow, v -> {
                    if (v) Bots.followAllOn();
                    else Bots.followOff();
                }, false);
                f.text("Nachricht", () -> swarmMessage, v -> swarmMessage = v, "");
                f.wideButton("Nachricht von allen Workern senden", false, () -> swarmHint(Swarm.sayAll()));
                f.wideButton("Alle Worker zu mir holen", false, () -> swarmHint(Swarm.callAll(Minecraft.getInstance())));
                f.wideButton("Alle Worker stoppen", false, () -> {
                    Bots.followOff();
                    swarmHint(Swarm.stopAll());
                });
                f.section("Alle Worker auf einmal");
                f.note(() -> {
                    List<String> w = SwarmNet.workerNames();
                    return Lang.t("Verbunden:") + " " + (w.isEmpty() ? Lang.t("keine") : String.join(", ", w));
                });
                f.wideButton("Alle springen lassen", true, () -> swarmHint(Swarm.jumpAll()));
                f.wideButton(Bots.jumpShown() ? "Dauerspringen ausschalten" : "Dauerspringen einschalten", false, () -> {
                    swarmHint(Bots.jumpClick());
                    f.refresh();
                });
                f.text("Server-Adresse (leer = mein Server)", () -> swarmJoin, v -> swarmJoin = v, "", 255, () -> "");
                f.wideButton("Alle auf den Server schicken", false, () -> swarmHint(Swarm.joinAll(Minecraft.getInstance())));
                f.text("TPA-Befehl", () -> swarmTpaCmd, v -> swarmTpaCmd = v, "/tpa", 200, () -> "/tpa {main}");
                f.toggle("Ihre TPA automatisch annehmen", () -> swarmAutoAccept, v -> swarmAutoAccept = v, true);
                f.text("Annehmen-Befehl", () -> swarmAcceptCmd, v -> swarmAcceptCmd = v, "/tpaccept", 200,
                        () -> "/tpaccept {bot}");
                f.wideButton("Alle schicken mir eine TPA", false, () -> swarmHint(Swarm.tpaAll(Minecraft.getInstance())));
                f.note(Bots.TPA_NOTE);
                f.note("Springen geht bei allen Workern gleichzeitig. „Alle auf den Server schicken“ funktioniert auch, "
                        + "wenn ein Worker gerade im Menü oder auf einem anderen Server ist. Die TPA kommen nacheinander "
                        + "im Abstand von 2 Sekunden, weil viele Server nur eine offene Anfrage gleichzeitig kennen; "
                        + "angenommen wird nur kurz danach und nur von deinen Workern. Die drei Aktionen gibt es auch als "
                        + "Tasten: „Tasten zuweisen“ im Hauptmenü, dann auf einen der „Bots:“-Einträge klicken.");
                f.footer(() -> swarm, v -> swarm = v);
            });
            default -> null;
        };
    }

    private static final java.util.Map<Class<?>, java.lang.reflect.Field[]> SOUND_FIELDS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Sound Blocker: true = dieses Ger\u00e4usch-Paket nicht abspielen. Der Name des Ger\u00e4uschs wird aus
     * den Feldern des Pakets gelesen (unabh\u00e4ngig von deren genauen Namen).
     */
    public static boolean blockSound(Object packet) {
        if (!soundBlocker || packet == null || soundBlockList.isBlank()) return false;
        String text;
        try {
            java.lang.reflect.Field[] fields = SOUND_FIELDS.computeIfAbsent(packet.getClass(), c -> {
                List<java.lang.reflect.Field> out = new java.util.ArrayList<>();
                for (java.lang.reflect.Field fd : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(fd.getModifiers()) || fd.getType().isPrimitive()) continue;
                    try {
                        fd.setAccessible(true);
                        out.add(fd);
                    } catch (RuntimeException e) {
                        // Feld nicht lesbar: ueberspringen
                    }
                }
                return out.toArray(new java.lang.reflect.Field[0]);
            });
            StringBuilder sb = new StringBuilder();
            for (java.lang.reflect.Field fd : fields) sb.append(fd.get(packet)).append(' ');
            text = sb.toString().toLowerCase(java.util.Locale.ROOT);
        } catch (Exception | LinkageError e) {
            return false;
        }
        for (String part : soundBlockList.toLowerCase(java.util.Locale.ROOT).split(",")) {
            String t = part.trim();
            if (!t.isEmpty() && text.contains(t)) return true;
        }
        return false;
    }

    /** Zeigt eine Fehlermeldung eines Swarm-Knopfs im Chat (null = alles gut). */
    private static void swarmHint(String error) {
        var p = Minecraft.getInstance().player;
        if (error != null && p != null) p.sendSystemMessage(Lang.literal("\u00a7c1912: Swarm - " + Lang.t(error)));
    }

}

/**
 * 1912-Netz (verstecktes Modul, erst nach Eingabe des Codes 1912 sichtbar). Zeigt auf DEMSELBEN Server, wo andere
 * Spieler sind, die ebenfalls 1912 Utilities mit diesem Modul benutzen. Rein clientseitig, ohne fremden Server: Die
 * Clients erkennen sich, indem jeder seine Position ab und zu als kurze Chat-Nachricht mit einem Erkennungszeichen
 * sendet; die anderen 1912-Clients lesen das und blenden die Zeile aus dem eigenen Chat aus. Wer die Mod nicht hat,
 * sieht die Zeichen allerdings im Chat - deshalb ist "Meine Position senden" absichtlich getrennt und standardmaessig
 * aus. Serveruebergreifend geht es nicht, dafuer braeuchte es einen zentralen Server.
 */
final class Squad {
    private Squad() {
    }

    static final String CODE = "1912";
    private static final long TIMEOUT = 120_000L;      // so lange bleibt ein Spieler in der Liste, ohne neues Signal

    // gespeichert (public static, ueber "sq." in TestConfig)
    public static boolean unlocked = false;            // Code eingegeben
    public static boolean broadcast = true;            // eigene Position an die Freunde fluestern (sonst nur zuschauen)
    public static int interval = 30;                   // Sekunden zwischen zwei Sendungen
    public static boolean boxes = true;                // Kaesten um die anderen zeichnen
    public static String whisper = "/msg";             // Fluester-Befehl des Servers (z.B. /msg, /w, /tell)
    public static String tpaCmd = "/tpa";              // Teleport-Anfrage an einen Freund (du loest sie selbst aus)
    public static int tpaKey = com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD7;     // Hotkey fuer eine sofortige TPA (Standard Nummernblock 7)
    public static String tpaTarget = "";               // an wen der Hotkey die TPA schickt (leer = erster Freund online)
    public static boolean autoAccept = false;          // eingehende TPA von Freunden selbst annehmen (eigene Wahl)
    public static String acceptCmd = "/tpaccept";      // Befehl zum Annehmen

    private static boolean on = false;                 // Modul an (nicht gespeichert: startet nie von selbst)
    static String codeInput = "";                      // Eingabefeld fuer den Code
    private static long lastSend;
    private static String lastCoord = "";              // zuletzt gesendete Koordinaten (um das eigene Echo zu erkennen)
    private static long lastCoordAt;
    private static int sendTick;                       // Abstand zwischen zwei Fluester-Nachrichten
    private static final java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
    private static boolean tpaDown;                    // Hotkey war im letzten Tick gedrueckt (Flanke erkennen)
    private static int acceptIn;                       // in so vielen Ticks eine erkannte TPA annehmen (0 = nichts)
    private static long lastAccept;                    // zuletzt automatisch angenommen (Abstand halten)
    static boolean capturing;                          // wartet im Menue auf eine neue Hotkey-Taste

    /** Ein gesehener Spieler. */
    private record Member(int x, int y, int z, String dim, long time) {
    }

    private static final java.util.Map<String, Member> members = new java.util.concurrent.ConcurrentHashMap<>();

    static boolean isOn() {
        return on;
    }

    static void setOn(boolean v) {
        on = v && unlocked;
        if (!on) {
            members.clear();
            queue.clear();
        }
    }

    /** Welt verlassen oder Modul aus: Liste leeren. */
    static void reset() {
        members.clear();
        queue.clear();
        on = false;
    }

    private static String selfName(Minecraft mc) {
        return mc.player != null ? mc.player.getGameProfile().name() : "";
    }

    private static String dimPath(Minecraft mc) {
        return mc.level != null ? mc.level.dimension().identifier().getPath() : "";
    }

    /** Jeden Tick: alte Eintraege vergessen und (wenn eingeschaltet) die eigene Position senden. */
    static void tick(Minecraft mc) {
        if (!on || !unlocked) return;
        long now = System.currentTimeMillis();
        members.values().removeIf(m -> now - m.time() > TIMEOUT);
        hotkey(mc);
        if (acceptIn > 0 && --acceptIn == 0 && mc.player != null) {
            String cmd = acceptCmd == null || acceptCmd.isBlank() ? "/tpaccept" : acceptCmd.strip();
            if (!cmd.startsWith("/")) cmd = "/" + cmd;
            MiscMods.sendChat(mc, cmd);
            lastAccept = now;
        }
        // aufgestaute Fluester-Nachrichten einzeln abschicken (sonst meckert der Server wegen Spam)
        if (!queue.isEmpty()) {
            if (--sendTick > 0) return;
            sendTick = 8;
            MiscMods.sendChat(mc, queue.poll());
            return;
        }
        if (!broadcast || mc.player == null || mc.level == null || mc.getConnection() == null) return;
        if (now - lastSend < Math.max(10, interval) * 1000L) return;
        lastSend = now;
        net.minecraft.core.BlockPos b = mc.player.blockPosition();
        String dim = dimPath(mc);
        String tail = dim.equals("the_nether") ? " nether" : dim.equals("the_end") ? " end" : "";
        String coord = b.getX() + " " + b.getY() + " " + b.getZ(); // nackte Koordinaten: wie von Hand geteilt
        lastCoord = coord;
        lastCoordAt = System.currentTimeMillis();
        String cmd = whisperCmd();
        String self = selfName(mc);
        // nur an Freunde fluestern, die gerade online sind (sonst kaeme eine "Spieler nicht gefunden"-Meldung zurueck)
        for (String name : Friends.all()) {
            if (name.equalsIgnoreCase(self) || mc.getConnection().getPlayerInfo(name) == null) continue;
            queue.add(cmd + " " + name + " " + coord + tail);
        }
    }

    /** Der Fluester-Befehl mit fuehrendem Schraegstrich. */
    static String whisperCmd() {
        String cmd = whisper == null || whisper.isBlank() ? "/msg" : whisper.strip();
        return cmd.startsWith("/") ? cmd : "/" + cmd;
    }

    /**
     * Welcher Freund hat die Nachricht geschickt? Der Server packt den Absender in die Fluester-Zeile
     * ("Alex fluestert dir: ..."), also suchen wir darin einen Namen von der Freundesliste (nicht uns selbst).
     */
    static String senderOf(Minecraft mc, String raw) {
        String self = selfName(mc);
        String low = raw.toLowerCase(java.util.Locale.ROOT);
        String best = null;
        int bestAt = Integer.MAX_VALUE;
        for (String name : Friends.all()) {
            if (name.isBlank() || name.equalsIgnoreCase(self)) continue;
            int at = low.indexOf(name.toLowerCase(java.util.Locale.ROOT));
            if (at >= 0 && at < bestAt) {
                bestAt = at;
                best = name;
            }
        }
        return best;
    }

    /** Drei aufeinanderfolgende ganze Zahlen (x y z) in der Nachricht finden, sonst null. */
    private static int[] coordsIn(String raw) {
        String[] tok = raw.replace(",", " ").split("\s+");
        for (int i = 0; i + 2 < tok.length; i++) {
            try {
                int x = Integer.parseInt(tok[i]);
                int y = Integer.parseInt(tok[i + 1]);
                int z = Integer.parseInt(tok[i + 2]);
                if (y >= -64 && y <= 320) return new int[] {x, y, z}; // y plausibel: eher echte Koordinaten
            } catch (NumberFormatException ignored) {
                // keine Zahl: weiter
            }
        }
        return null;
    }

    /**
     * Eingehende Chat-Nachricht pruefen. true = es war ein 1912-Signal (Position uebernehmen und die Zeile aus dem
     * Chat ausblenden). Nur wenn das Modul an ist, damit sonst nichts ausgeblendet wird.
     */
    static boolean onChat(String raw) {
        if (!on || !unlocked || raw == null) return false;
        maybeAutoAccept(raw); // TPA eines Freundes evtl. selbst annehmen (versteckt die Zeile nicht)
        // eigenes Echo der gerade gesendeten Koordinaten: ausblenden, aber nicht als fremde Position werten
        if (!lastCoord.isEmpty() && System.currentTimeMillis() - lastCoordAt < 2500L && raw.contains(lastCoord)) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        String name = senderOf(mc, raw); // nur Fluester von einem Freund tragen eine Position
        if (name == null) return false;
        int[] c = coordsIn(raw);
        if (c == null) return false;
        String low = raw.toLowerCase(java.util.Locale.ROOT);
        String dim = low.contains("nether") ? "the_nether" : low.contains("end") ? "the_end" : "overworld";
        members.put(name, new Member(c[0], c[1], c[2], dim, System.currentTimeMillis()));
        return true; // die (wie Koordinaten aussehende) Zeile ausblenden
    }

    /** Kaesten und Namen der anderen 1912-Nutzer in derselben Dimension. */
    static void render(net.minecraft.client.gui.GuiGraphicsExtractor g, net.minecraft.client.DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (!on || !unlocked || !boxes || mc.player == null || mc.level == null || mc.gui.hud.isHidden()
                || members.isEmpty()) {
            return;
        }
        if (!Render3D.begin(mc, delta.getGameTimeDeltaPartialTick(true))) return;
        Ui.alpha = 1f;
        String dim = dimPath(mc);
        long now = System.currentTimeMillis();
        net.minecraft.world.phys.Vec3 eye = mc.player.getEyePosition();
        int drawn = 0;
        for (var e : members.entrySet()) {
            Member m = e.getValue();
            if (drawn >= 60 || !m.dim().equals(dim) || now - m.time() > TIMEOUT) continue;
            net.minecraft.world.phys.AABB bb = new net.minecraft.world.phys.AABB(m.x(), m.y(), m.z(), m.x() + 1,
                    m.y() + 2, m.z() + 1);
            Render3D.wire(g, bb, 0xFF42E6FF);
            int dist = (int) Math.sqrt(eye.distanceToSqr(m.x() + 0.5, m.y() + 1.0, m.z() + 0.5));
            Render3D.label(g, mc, new net.minecraft.world.phys.Vec3(m.x() + 0.5, m.y() + 2.2, m.z() + 0.5),
                    e.getKey() + "  " + dist + "m", 0xFF42E6FF, 0);
            drawn++;
        }
    }

    /** Sofort-TPA per Hotkey (nur im Spiel, nicht im Menue/Chat). */
    private static void hotkey(Minecraft mc) {
        long win = 1L;
        boolean down = win != 0L && mc.gui.screen() == null && mc.player != null
                && Keybinds.down(tpaKey);
        if (down && !tpaDown) sendTpa(mc);
        tpaDown = down;
    }

    /** TPA an das Hotkey-Ziel: an tpaTarget, wenn online, sonst an den ersten Freund, der online ist. */
    private static void sendTpa(Minecraft mc) {
        if (mc.getConnection() == null) return;
        String target = null;
        if (tpaTarget != null && !tpaTarget.isBlank() && mc.getConnection().getPlayerInfo(tpaTarget.strip()) != null) {
            target = tpaTarget.strip();
        } else {
            for (String name : Friends.all()) {
                if (mc.getConnection().getPlayerInfo(name) != null) {
                    target = name;
                    break;
                }
            }
        }
        if (target == null) {
            note(mc, Lang.t("1912: Kein Freund online für die TPA."));
            return;
        }
        tpa(target);
        note(mc, "§d1912: " + Lang.t("TPA an") + " " + target);
    }

    private static void note(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal(text));
    }

    /** Eingehende TPA eines Freundes (jemand will zu DIR) selbst annehmen, wenn eingeschaltet. */
    private static void maybeAutoAccept(String raw) {
        if (!autoAccept || acceptIn > 0 || System.currentTimeMillis() - lastAccept < 3000L) return;
        String low = raw.toLowerCase(java.util.Locale.ROOT);
        if (!low.contains("tpa") && !low.contains("teleport")) return;
        if (low.contains("here")) return; // "tpahere" zieht DICH weg - das nehmen wir nicht automatisch an
        for (String fr : Friends.all()) {
            if (!fr.isBlank() && low.contains(fr.toLowerCase(java.util.Locale.ROOT))) {
                acceptIn = 3; // gleich annehmen (kleine Verzoegerung, damit der Server die Anfrage sicher hat)
                return;
            }
        }
    }

    /** Normale Teleport-Anfrage an einen Freund (du loest sie aus, er muss sie annehmen). */
    private static void tpa(String name) {
        String cmd = tpaCmd == null || tpaCmd.isBlank() ? "/tpa" : tpaCmd.strip();
        if (!cmd.startsWith("/")) cmd = "/" + cmd;
        MiscMods.sendChat(Minecraft.getInstance(), cmd + " " + name);
    }

    private static void addWaypoint(String name, Member m) {
        String entry = name.replaceAll("[,;]", " ") + "," + m.x() + "," + m.y() + "," + m.z() + "," + m.dim();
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
        TestConfig.save();
    }

    static void setKey(int code) {
        tpaKey = code;
        TestConfig.save();
    }

    static Screen screen(Screen parent) {
        capturing = false;
        ModuleScreen.Builder b = f -> {
            if (!unlocked) {
                // sieht wie eine Info-Seite aus; erst der richtige Code schaltet das Modul frei
                f.description("1912 Utilities – Client-Mod für Minecraft 26.2.");
                f.section("Code");
                f.text("Code", () -> codeInput, v -> codeInput = v, "", 8, null);
                f.wideButton("OK", true, () -> {
                    if (CODE.equals(codeInput.trim())) {
                        unlocked = true;
                        TestConfig.save();
                    }
                    codeInput = "";
                    f.refresh();
                }, true);
                return;
            }
            f.description("Zeigt auf demselben Server, wo deine Freunde sind, die auch 1912 Utilities mit diesem Modul "
                    + "anhaben – ohne dass etwas im öffentlichen Chat steht. Läuft nur über diesen Server, "
                    + "serverübergreifend geht es nicht.");
            f.section("Teilen");
            f.toggle("Meine Position an Freunde senden", () -> broadcast, v -> broadcast = v, true);
            f.text("Flüster-Befehl", () -> whisper, v -> whisper = v, "/msg", 16, () -> "/msg");
            f.slider("Senden alle (Sekunden)", 10, 3600, () -> interval, v -> interval = v, 30);
            f.section("Hinreisen");
            f.text("TPA-Befehl", () -> tpaCmd, v -> tpaCmd = v, "/tpa", 16, () -> "/tpa");
            f.note("In der Liste unten gibt es pro Freund einen TPA-Knopf. Der schickt eine ganz normale "
                    + "Teleport-Anfrage (Standard /tpa), die dein Freund erst annehmen muss – nichts Verstecktes.");
            f.text("Hotkey-Ziel (leer = erster Freund online)", () -> tpaTarget, v -> tpaTarget = v, "", 16, () -> "");
            f.wideButton(capturing ? Lang.t("Taste drücken")
                    : Lang.t("Hotkey") + ": " + Keybinds.keyName(tpaKey), false, () -> {
                capturing = true;
                f.refresh();
            }, true);
            f.note("Hotkey: Drückst du diese Taste im Spiel, schickt dein Client sofort eine TPA an das Ziel (oder an "
                    + "den ersten Freund, der online ist). Standard ist Nummernblock 7. Gut, um schnell aus einer "
                    + "Gefahr zu einem Freund zu springen.");
            f.section("TPA automatisch annehmen");
            f.toggle("TPA von Freunden selbst annehmen", () -> autoAccept, v -> autoAccept = v, false);
            f.toggle("TPA-Menü selbst bestätigen", () -> MiscMods.tpaConfirm, v -> MiscMods.tpaConfirm = v, true);
            f.text("Annehmen-Befehl", () -> acceptCmd, v -> acceptCmd = v, "/tpaccept", 16, () -> "/tpaccept");
            f.note("Wenn an: Schickt dir ein Freund von der Liste eine TPA (jemand will zu DIR), nimmt dein Client "
                    + "sie sofort selbst an – praktisch, damit der andere ohne Verzögerung zu dir springen kann. Das "
                    + "ist deine eigene Einstellung auf deinem Client; „zu ihm ziehen“ (tpahere) wird nicht "
                    + "automatisch angenommen. Jeder, der das nutzen will, schaltet es bei sich ein.");
            f.note("Deine Position wird den Leuten auf deiner Freundesliste privat zugeflüstert (mit dem Befehl oben, "
                    + "Standard /msg). Bei beiden wird die eingehende Zeile ausgeblendet – ihr seht euch gegenseitig, "
                    + "ohne dass etwas im Chat auftaucht. Wichtig: Setz nur Freunde auf die Liste, die auch 1912 "
                    + "benutzen, sonst sehen die deine Flüster-Nachrichten. Server-Admins mit Socialspy könnten "
                    + "private Nachrichten mitlesen.");
            f.note(() -> fillInt(Lang.t("Freunde auf der Liste: #"), Friends.count()));
            f.section("Anzeige");
            f.toggle("Kästen um die anderen", () -> boxes, v -> boxes = v, true);
            f.section("Gesehen");
            long now = System.currentTimeMillis();
            var list = members.entrySet().stream()
                    .filter(e -> now - e.getValue().time() <= TIMEOUT)
                    .sorted(java.util.Comparator.comparingLong(e -> now - e.getValue().time()))
                    .limit(40).toList();
            if (list.isEmpty()) {
                f.note(on ? "Noch niemanden gesehen. Andere müssen dasselbe Modul anhaben und „Meine Position "
                        + "senden“ eingeschaltet haben." : "Modul unten einschalten.");
            }
            for (var e : list) {
                Member m = e.getValue();
                long sec = (now - m.time()) / 1000L;
                f.nameRow(e.getKey() + "  ·  " + m.x() + " " + m.y() + " " + m.z() + " (" + m.dim() + ")", 0xFF42E6FF,
                        "TPA", () -> tpa(e.getKey()), "Wegpunkt", () -> addWaypoint(e.getKey(), m));
                f.note(sec < 60 ? fillSec(sec) : (sec / 60) + " min");
            }
            f.wideButton("Code zurücksetzen (Modul wieder verstecken)", false, () -> {
                unlocked = false;
                setOn(false);
                broadcast = false;
                TestConfig.save();
                f.refresh();
            }, true);
            f.footer(Squad::isOn, Squad::setOn);
        };
        return new SquadScreen(parent, b);
    }

    private static String fillSec(long sec) {
        return Lang.t("zuletzt vor") + " " + sec + " s";
    }

    private static String fillInt(String text, int value) {
        int i = text.indexOf('#');
        return i < 0 ? text : text.substring(0, i) + value + text.substring(i + 1);
    }
}

/** Menue des 1912-Netzes - faengt beim Zuweisen des Hotkeys die naechste Taste ab. */
class SquadScreen extends ModuleScreen {
    SquadScreen(Screen parent, Builder builder) {
        super(parent, "1912 Utilities", builder);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (Squad.capturing) {
            if (event.key() != com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) Squad.setKey(event.key());
            Squad.capturing = false;
            refresh();
            return true;
        }
        return super.keyPressed(event);
    }
}

/**
 * Modul "Pearl Pull": Hotkey schickt extrem schnell ein Signal an einen Freund/zweiten Account; dessen Client oeffnet
 * dann sofort selbst eine vorher gesetzte Falltuer, um deine Stasis-Pearl auszuloesen (im Combat kann man sich nicht
 * teleportieren). Reine Zusammenarbeit zwischen euch: Der Puller schaltet es bei sich ein und setzt seine Falltuer,
 * ausgeloest wird nur von Leuten auf der Freundesliste.
 */
final class PearlPull {
    private PearlPull() {
    }

    public static boolean enabled = false;
    public static String target = "";                     // wem das Signal gilt (leer = erster Freund online)
    public static int pullKey = com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD8;  // Hotkey: Signal senden
    public static boolean receive = false;                // ich bin der Puller: auf Signal die Falltuer oeffnen
    public static int setKey = com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD9;   // Hotkey: anvisierte Falltuer uebernehmen
    public static boolean twice = false;                  // auf und gleich wieder zu
    public static boolean lookClick = true;               // einfach rechtsklicken auf das, worauf der Puller schaut
    public static String word = "komm";                   // Signal-Wort (sieht aus wie eine normale Nachricht)
    // gesetzte Falltuer
    public static boolean hasBlock = false;
    public static int bx;
    public static int by;
    public static int bz;
    public static String bdim = "";

    static int capture;                                   // 0 = nichts, 1 = Sende-Taste, 2 = Setz-Taste (Menue)
    private static boolean pullDown;
    private static boolean setDown;
    private static int actIn;                             // in so vielen Ticks die Falltuer bedienen
    private static int actLeft;                           // noch so oft (fuer "auf und zu")
    private static long lastAct;

    static void tick(Minecraft mc) {
        if (!enabled) return;
        long win = 1L;
        boolean inGame = win != 0L && mc.gui.screen() == null && mc.player != null;
        boolean pd = inGame && Keybinds.down(pullKey);
        if (pd && !pullDown) sendPull(mc);
        pullDown = pd;
        boolean sd = inGame && receive && Keybinds.down(setKey);
        if (sd && !setDown) setBlock(mc);
        setDown = sd;
        if (actIn > 0 && --actIn == 0) toggle(mc);
    }

    private static void note(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal(text));
    }

    /** Signal senden (so schnell wie moeglich: eine private Nachricht an den Freund). */
    private static void sendPull(Minecraft mc) {
        if (mc.getConnection() == null || mc.player == null) return;
        String t = target != null && !target.isBlank() && mc.getConnection().getPlayerInfo(target.strip()) != null
                ? target.strip() : firstFriend(mc);
        if (t == null) {
            note(mc, "§d1912: " + Lang.t("Kein Ziel für den Pearl-Pull."));
            return;
        }
        String w = word == null || word.isBlank() ? "komm" : word.strip();
        MiscMods.sendChat(mc, Squad.whisperCmd() + " " + t + " " + w);
        note(mc, "§d1912: " + Lang.t("Pearl-Pull an") + " " + t);
    }

    private static String firstFriend(Minecraft mc) {
        for (String name : Friends.all()) {
            if (mc.getConnection() != null && mc.getConnection().getPlayerInfo(name) != null) return name;
        }
        return null;
    }

    /** Beim Puller: die Falltuer uebernehmen, auf die er gerade schaut. */
    private static void setBlock(Minecraft mc) {
        net.minecraft.world.phys.HitResult hr = mc.hitResult;
        if (hr instanceof net.minecraft.world.phys.BlockHitResult bh
                && hr.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && mc.level != null) {
            net.minecraft.core.BlockPos pos = bh.getBlockPos();
            bx = pos.getX();
            by = pos.getY();
            bz = pos.getZ();
            bdim = mc.level.dimension().identifier().toString();
            hasBlock = true;
            TestConfig.save();
            note(mc, "§d1912: " + Lang.t("Falltür gesetzt:") + " " + bx + " " + by + " " + bz);
        } else {
            note(mc, "§d1912: " + Lang.t("Schau auf die Falltür und drück die Taste nochmal."));
        }
    }

    /** Eingehendes Signal pruefen: ist das Signal-Wort von einem Freund drin, Zeile ausblenden und ggf. ausloesen. */
    static boolean onChat(String raw) {
        if (!enabled || raw == null) return false;
        String w = (word == null || word.isBlank() ? "komm" : word.strip()).toLowerCase(java.util.Locale.ROOT);
        boolean hasWord = false;
        for (String t : raw.toLowerCase(java.util.Locale.ROOT).replace(",", " ").split("\\s+")) {
            if (t.equals(w)) {
                hasWord = true;
                break;
            }
        }
        if (!hasWord) return false;
        Minecraft mc = Minecraft.getInstance();
        String name = Squad.senderOf(mc, raw);
        if (name == null) return false; // nur von einem Freund
        if (receive && actIn == 0 && System.currentTimeMillis() - lastAct > 400L) {
            actIn = 1;
            actLeft = twice ? 2 : 1;
            lastAct = System.currentTimeMillis();
            note(mc, "§d1912: " + Lang.t("Pearl-Pull von") + " " + name + " – " + Lang.t("öffne Falltür"));
        }
        return true; // Signalzeile nie anzeigen (auch das eigene Echo nicht)
    }

    /** Die Falltuer bedienen (Rechtsklick). */
    private static void toggle(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null) return;
        // einfach rechtsklicken: genau das nehmen, worauf der Puller gerade schaut (wie die rechte Maustaste)
        if (lookClick && mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult look
                && mc.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            mc.gameMode.useItemOn(p, net.minecraft.world.InteractionHand.MAIN_HAND, look);
            TestClient.swingArm(p, net.minecraft.world.InteractionHand.MAIN_HAND);
            if (--actLeft > 0) actIn = 4;
            return;
        }
        if (!hasBlock) {
            if (lookClick) note(mc, "§d1912: " + Lang.t("Schau auf die Falltür (oder setz eine feste)."));
            return;
        }
        if (!bdim.equals(mc.level.dimension().identifier().toString())) return;
        net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(bx, by, bz);
        net.minecraft.world.phys.Vec3 c = net.minecraft.world.phys.Vec3.atCenterOf(pos);
        if (p.getEyePosition().distanceToSqr(c) > 6.0 * 6.0) {
            note(mc, "§d1912: " + Lang.t("Falltür zu weit weg."));
            return;
        }
        net.minecraft.core.Direction face = faceToward(p, c);
        Look.aimNow(p, c.x, c.y, c.z, 30.0f); // eilig: die Perle wartet nicht
        net.minecraft.world.phys.Vec3 hitAt = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5,
                face.getStepZ() * 0.5);
        mc.gameMode.useItemOn(p, net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.phys.BlockHitResult(hitAt, face, pos, false));
        TestClient.swingArm(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        if (--actLeft > 0) actIn = 4; // nochmal (auf und wieder zu)
    }

    private static net.minecraft.core.Direction faceToward(LocalPlayer p, net.minecraft.world.phys.Vec3 c) {
        net.minecraft.world.phys.Vec3 e = p.getEyePosition();
        double dx = e.x - c.x;
        double dy = e.y - c.y;
        double dz = e.z - c.z;
        if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > Math.abs(dz)) {
            return dy > 0 ? net.minecraft.core.Direction.UP : net.minecraft.core.Direction.DOWN;
        }
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? net.minecraft.core.Direction.EAST : net.minecraft.core.Direction.WEST;
        return dz > 0 ? net.minecraft.core.Direction.SOUTH : net.minecraft.core.Direction.NORTH;
    }

    static void setKey(int code) {
        if (capture == 1) pullKey = code;
        if (capture == 2) setKey = code;
        capture = 0;
        TestConfig.save();
    }

    static Screen screen(Screen parent) {
        capture = 0;
        ModuleScreen.Builder b = f -> {
            f.description("Hotkey schickt extrem schnell ein Signal an einen Freund (oder deinen zweiten Account). "
                    + "Dessen Client öffnet dann sofort eine vorher gesetzte Falltür, um deine Stasis-Pearl auszulösen "
                    + "– praktisch, weil man sich im Combat nicht teleportieren kann.");
            f.section("Senden");
            f.text("Ziel (Spieler, leer = erster Freund online)", () -> target, v -> target = v, "", 16, () -> "");
            f.wideButton(capture == 1 ? Lang.t("Taste drücken")
                    : Lang.t("Hotkey") + ": " + Keybinds.keyName(pullKey), false, () -> {
                capture = 1;
                f.refresh();
            }, true);
            f.text("Signal-Wort", () -> word, v -> word = v, "komm", 24, () -> "komm");
            f.note("Diese Taste im Spiel drücken schickt sofort das Signal-Wort per privater Nachricht an das Ziel. "
                    + "Das Wort sieht aus wie eine ganz normale Nachricht (z.B. „komm“) – nur dein Freund mit dem Modul "
                    + "erkennt es und blendet es aus.");
            f.section("Als Puller (Falltür öffnen)");
            f.toggle("Auf Signal von Freunden die Falltür öffnen", () -> receive, v -> receive = v, false);
            f.wideButton(capture == 2 ? Lang.t("Taste drücken")
                    : Lang.t("Falltür-setzen-Taste") + ": " + Keybinds.keyName(setKey), false, () -> {
                capture = 2;
                f.refresh();
            }, true);
            f.note(() -> hasBlock ? Lang.t("Falltür:") + " " + bx + " " + by + " " + bz : Lang.t("Keine Falltür gesetzt."));
            f.toggle("Einfach rechtsklicken (worauf ich schaue)", () -> lookClick, v -> lookClick = v, true);
            f.toggle("Auf und gleich wieder zu", () -> twice, v -> twice = v, false);
            f.wideButton("Falltür vergessen", false, () -> {
                hasBlock = false;
                TestConfig.save();
                f.refresh();
            }, true);
            f.note("„Einfach rechtsklicken“: Der Client klickt auf den Block, auf den du als Puller gerade schaust – "
                    + "am einfachsten, du stehst eh vor der Falltür und guckst drauf. Willst du stattdessen eine feste "
                    + "Falltür (falls du nicht draufschaust), schalt es aus, schau im Spiel drauf und drück die "
                    + "Setzen-Taste (Standard Num 9). Ausgelöst wird nur von Freunden auf deiner Liste, nichts steht "
                    + "im öffentlichen Chat.");
            f.footer(() -> enabled, v -> enabled = v);
        };
        return new PearlScreen(parent, b);
    }
}

/** Menue von Pearl Pull – faengt beim Zuweisen eines Hotkeys die naechste Taste ab. */
class PearlScreen extends ModuleScreen {
    PearlScreen(Screen parent, Builder builder) {
        super(parent, "Pearl Pull", builder);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (PearlPull.capture != 0) {
            if (event.key() != com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) PearlPull.setKey(event.key());
            PearlPull.capture = 0;
            refresh();
            return true;
        }
        return super.keyPressed(event);
    }
}
