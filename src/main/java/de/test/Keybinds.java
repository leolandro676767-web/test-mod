package de.test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.BooleanSupplier;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * Eigene Tasten fuer jedes Modul, direkt im Menue zugewiesen. Gedrueckt wird nur, wenn kein
 * Menue/Chat offen ist; danach zeigt eine kleine Einblendung oben, was passiert ist.
 * Eine Taste darf mehrere Module haben: dann schalten sie zusammen (ist eins aus, gehen alle an;
 * sind alle an, gehen alle aus), Aktionen ohne An/Aus laufen einfach mit.
 */
public final class Keybinds {
    private Keybinds() {
    }

    // Aktionen, die frueher in den Minecraft-Steuerungen standen (jetzt hier zuweisbar)
    static final String PANIC_NAME = "Alle Module aus / an";
    static final String STOP_NAME = "Stopp / Auto Walk";
    static final String SELECT_NAME = "Block w\u00e4hlen";
    static final String SORT_NAME = "Inventar sortieren";

    /** Modulname -> Tastencode (seit 26.3: SDL-Scancode, wie InputConstants.KEY_...). */
    static final Map<String, Integer> BINDS = new LinkedHashMap<>();

    /** Was eine Taste ausloest (wird vom Hauptmenue gefuellt). */
    record Action(BooleanSupplier state, Runnable run) {
    }

    static final Map<String, Action> ACTIONS = new LinkedHashMap<>();

    /** Module, deren Taste "halten" bedeutet: nur an, solange die Taste gedrueckt ist. */
    static final Set<String> HOLD = new java.util.LinkedHashSet<>();
    /** Module, die eine Halten-Taste gerade eingeschaltet hat (beim Loslassen wieder aus). */
    private static final Set<String> heldOn = new HashSet<>();

    private static final Set<Integer> held = new HashSet<>();

    /** Module, die "Alle aus" abgeschaltet hat und beim naechsten Druck wieder einschaltet. */
    static final Set<String> PANIC = new java.util.LinkedHashSet<>();

    // Einblendung
    private static String toastText = null;
    private static boolean toastOn;
    private static boolean toastHasState;
    private static long toastAt;

    public static void register() {
        HudElementRegistry.addFirst(Identifier.fromNamespaceAndPath("test", "keybind_toast"), Safe.hud("Anzeige", Keybinds::render));
    }

    // ---------- Speichern ----------

    /** Umbenannte Module: alter Name -> neuer Name (fuer alte Einstellungen und kopierte Texte). */
    static String current(String name) {
        if ("Item Highlight".equals(name)) return "Item Esp";
        if ("Kies-Farm".equals(name)) return "Rohstoff-Farm";
        return name;
    }

    static void load(Properties p) {
        PANIC.clear();
        String saved = p.getProperty("panicSaved", "");
        for (String n : saved.split("\\|")) {
            if (!n.isBlank()) PANIC.add(current(n));
        }
        BINDS.clear();
        HOLD.clear();
        for (String n : p.getProperty("bindHold", "").split("\\|")) {
            if (!n.isBlank()) HOLD.add(current(n));
        }
        for (String k : p.stringPropertyNames()) {
            if (!k.startsWith("bind.")) continue;
            try {
                int code = fromSaved(Integer.parseInt(p.getProperty(k).trim()));
                if (code > 0) BINDS.put(current(k.substring(5)), code);
            } catch (NumberFormatException e) {
                // kaputter Eintrag: ignorieren
            }
        }
        // Einmalig die alten Standardtasten uebernehmen (danach gilt, was man selbst einstellt)
        if (p.getProperty("bindDefaults") == null) {
            putDefault(PANIC_NAME, com.mojang.blaze3d.platform.InputConstants.KEY_J);
            putDefault(STOP_NAME, com.mojang.blaze3d.platform.InputConstants.KEY_G);
            putDefault(SELECT_NAME, com.mojang.blaze3d.platform.InputConstants.KEY_K);
        }
        // Spaeter dazugekommen (auch einmalig): Ende = alle Bot-Spiele beenden, falls Ende noch frei ist
        if (p.getProperty("bindBotQuit") == null) putDefault(Bots.QUIT_NAME, com.mojang.blaze3d.platform.InputConstants.KEY_END);
        // ebenso: Num 5 = Bot-Steuerung (Menue; bei laufender Fernsteuerung: aus)
        if (p.getProperty("bindBotPanel") == null) putDefault(Bots.PANEL_NAME, com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD5);
    }

    private static void putDefault(String name, int code) {
        if (!BINDS.containsKey(name) && !BINDS.containsValue(code)) BINDS.put(name, code);
    }

    static void save(Properties p) {
        p.setProperty("panicSaved", String.join("|", PANIC));
        p.setProperty("bindHold", String.join("|", HOLD));
        p.setProperty("bindDefaults", "1");
        p.setProperty("bindBotQuit", "1");
        p.setProperty("bindBotPanel", "1");
        for (var e : BINDS.entrySet()) p.setProperty("bind." + e.getKey(), Integer.toString(toSaved(e.getValue())));
    }

    // ---------- alte Tastencodes (bis 26.2: GLFW) ----------
    //
    // Seit 26.3 nutzt Minecraft SDL statt GLFW, die Tasten haben andere Nummern. Gespeichert wird weiter im alten
    // Format: so passen die Einstellungen in beiden Fassungen (26.2 und 26.3). Tasten ohne alte Nummer werden mit
    // SAVED_SDL + Code gespeichert.

    private static final int SAVED_SDL = 100_000;
    /** Paare: alter GLFW-Code, neuer SDL-Code. */
    private static final int[] GLFW_SDL = {
        32, 44, 39, 52, 44, 54, 45, 45, 46, 55, 47, 56, 48, 39, 49, 30, 50, 31, 51, 32, 52, 33, 53, 34, 54, 35,
        55, 36, 56, 37, 57, 38, 59, 51, 61, 46, 91, 47, 92, 49, 93, 48, 96, 53, 161, 100,
        256, 41, 257, 40, 258, 43, 259, 42, 260, 73, 261, 76, 262, 79, 263, 80, 264, 81, 265, 82, 266, 75, 267, 78,
        268, 74, 269, 77, 280, 57, 281, 71, 282, 83, 283, 70, 284, 72,
        320, 98, 321, 89, 322, 90, 323, 91, 324, 92, 325, 93, 326, 94, 327, 95, 328, 96, 329, 97,
        330, 99, 331, 84, 332, 85, 333, 86, 334, 87, 335, 88, 336, 103,
        340, 225, 341, 224, 342, 226, 343, 227, 344, 229, 345, 228, 346, 230, 347, 231, 348, 101
    };

    /** Alter GLFW-Code -> SDL-Code (-1 = unbekannt). */
    static int fromGlfw(int glfw) {
        if (glfw >= 65 && glfw <= 90) return glfw - 65 + 4;          // A-Z
        if (glfw >= 290 && glfw <= 301) return glfw - 290 + 58;      // F1-F12
        if (glfw >= 302 && glfw <= 313) return glfw - 302 + 104;     // F13-F24
        for (int i = 0; i < GLFW_SDL.length; i += 2) {
            if (GLFW_SDL[i] == glfw) return GLFW_SDL[i + 1];
        }
        return -1;
    }

    /** SDL-Code -> alter GLFW-Code (-1 = gibt es dort nicht). */
    static int toGlfw(int sdl) {
        if (sdl >= 4 && sdl <= 29) return sdl - 4 + 65;
        if (sdl >= 58 && sdl <= 69) return sdl - 58 + 290;
        if (sdl >= 104 && sdl <= 115) return sdl - 104 + 302;
        for (int i = 0; i < GLFW_SDL.length; i += 2) {
            if (GLFW_SDL[i + 1] == sdl) return GLFW_SDL[i];
        }
        return -1;
    }

    /** Gespeicherten Wert lesen (altes Format oder SAVED_SDL + Code). */
    static int fromSaved(int v) {
        if (v >= SAVED_SDL) return v - SAVED_SDL;
        return fromGlfw(v);
    }

    /** Zum Speichern: wenn moeglich der alte Code (passt auch in 26.2), sonst SAVED_SDL + Code. */
    static int toSaved(int sdl) {
        int g = toGlfw(sdl);
        return g > 0 ? g : SAVED_SDL + sdl;
    }

    /** Ist die Taste (SDL-Code) gerade gedrueckt? Ungueltige Codes sind nie gedrueckt. */
    static boolean down(int code) {
        if (code <= 0 || code >= 512) return false;
        try {
            return com.mojang.blaze3d.platform.InputConstants.isKeyDown(code);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---------- Tasten ----------

    static Integer get(String name) {
        return BINDS.get(name);
    }

    static void set(String name, int code) {
        // eine Taste darf mehrere Module haben (die anderen behalten sie)
        BINDS.put(name, code);
        TestConfig.save();
    }

    /** Alle Module und Aktionen auf dieser Taste. */
    static java.util.List<String> namesFor(int code) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (var e : BINDS.entrySet()) {
            if (e.getValue() == code) out.add(e.getKey());
        }
        return out;
    }

    /** Tasten mit mehr als einem Modul (Taste -> Module), sortiert nach Taste. */
    static Map<Integer, java.util.List<String>> shared() {
        Map<Integer, java.util.List<String>> out = new java.util.TreeMap<>();
        for (var e : BINDS.entrySet()) out.computeIfAbsent(e.getValue(), k -> new java.util.ArrayList<>()).add(e.getKey());
        out.values().removeIf(l -> l.size() < 2);
        return out;
    }

    /** "Fly + Speed + No Fall" (uebersetzt); ab vier Namen gekuerzt: "Fly + Speed (+3)". */
    static String joinNames(java.util.List<String> names) {
        int shown = names.size() > 3 ? 2 : names.size();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < shown; i++) {
            if (i > 0) sb.append(" + ");
            sb.append(Lang.t(names.get(i)));
        }
        if (names.size() > shown) sb.append(" (+").append(names.size() - shown).append(')');
        return sb.toString();
    }

    static void clear(String name) {
        HOLD.remove(name);
        if (BINDS.remove(name) != null) TestConfig.save();
    }

    /** Alle gerade gedrueckten Tasten (Tastatur). */
    static Set<Integer> pressedNow() {
        Set<Integer> out = new HashSet<>();
        long win = 1L;
        if (win == 0L) return out;
        for (int code = 1; code < 300; code++) {
            if (Keybinds.down(code)) out.add(code);
        }
        return out;
    }

    /** Im Tick: zugewiesene Tasten ausloesen (nur im Spiel, nicht in Menues oder im Chat). */
    static void tick(Minecraft mc) {
        if (BINDS.isEmpty()) return;
        long win = 1L;
        if (win == 0L || mc.player == null) return;
        boolean inGame = mc.gui.screen() == null;
        // Taste -> Module (eine Taste kann mehrere haben)
        Map<Integer, java.util.List<String>> byKey = new LinkedHashMap<>();
        for (var e : BINDS.entrySet()) byKey.computeIfAbsent(e.getValue(), k -> new java.util.ArrayList<>()).add(e.getKey());
        for (var e : byKey.entrySet()) {
            int code = e.getKey();
            if (!Keybinds.down(code)) {
                held.remove(code);
                for (String name : e.getValue()) releaseHold(name);
                continue;
            }
            if (!held.add(code)) continue; // nur beim Herunterdruecken
            press(mc, e.getValue(), inGame);
        }
    }

    /** Halten-Taste losgelassen: Modul wieder aus, wenn die Taste es eingeschaltet hat. */
    private static void releaseHold(String name) {
        if (!heldOn.remove(name)) return;
        Action a = ACTIONS.get(name);
        if (a != null && a.state() != null && a.state().getAsBoolean()) a.run().run();
    }

    /**
     * Eine Taste wurde gedrueckt: alle ihre Module zusammen schalten. Ist eins davon aus, gehen alle an;
     * sind alle an, gehen alle aus. Halten-Module sind nur an, solange die Taste gedrueckt ist.
     */
    static void press(Minecraft mc, java.util.List<String> names, boolean inGame) {
        if (ACTIONS.isEmpty()) TestScreen.registerActions();
        java.util.List<String> toggles = new java.util.ArrayList<>();
        java.util.List<String> shots = new java.util.ArrayList<>();
        for (String n : names) {
            // nur im Spiel - ausser „Inventar sortieren“: das geht nur im geoeffneten Inventar
            boolean sortHere = n.equals(SORT_NAME) && InvLayout.inInventory(mc);
            if (!inGame && !sortHere) continue;
            Action a = ACTIONS.get(n);
            if (a == null || !Levels.visible(n)) continue; // im gewaehlten Modus nicht dabei (Menue: Modus)
            if (a.state() == null) {
                shots.add(n);
            } else {
                toggles.add(n);
            }
        }
        if (toggles.isEmpty() && shots.isEmpty()) return;
        long before = toastAt;
        boolean turnOn = groupTurnsOn(toggles);
        boolean switched = false;
        for (String n : toggles) {
            Action a = ACTIONS.get(n);
            if (HOLD.contains(n)) {
                // halten: nur einschalten (und merken), ausschalten beim Loslassen
                if (!a.state().getAsBoolean()) {
                    a.run().run();
                    heldOn.add(n);
                }
                continue;
            }
            switched = true;
            if (a.state().getAsBoolean() != turnOn) a.run().run();
        }
        for (String n : shots) ACTIONS.get(n).run().run();
        if (toastAt != before) return; // eigene Meldung (z.B. "Alle aus") nicht ueberdecken
        java.util.List<String> all = new java.util.ArrayList<>(toggles);
        all.addAll(shots);
        if (all.size() == 1) {
            String n = all.get(0);
            if (!HOLD.contains(n) || ACTIONS.get(n).state() == null) toast(n, ACTIONS.get(n).state());
            return;
        }
        toastSub = "";
        toastText = joinNames(all);
        toastHasState = switched;
        toastOn = turnOn;
        toastAt = System.currentTimeMillis();
    }

    /** Gemeinsames Umschalten: an, sobald eins der (nicht gehaltenen) Module aus ist; sonst aus. */
    static boolean groupTurnsOn(java.util.List<String> toggles) {
        for (String n : toggles) {
            Action a = ACTIONS.get(n);
            if (a != null && a.state() != null && !HOLD.contains(n) && !a.state().getAsBoolean()) return true;
        }
        return false;
    }

    /**
     * Taste "Alle Module aus/an" (Standard J): schaltet alle eingeschalteten Module aus und merkt sie
     * sich; beim naechsten Druck gehen genau diese wieder an.
     */
    static void panic() {
        if (ACTIONS.isEmpty()) TestScreen.registerActions();
        if (PANIC.isEmpty()) {
            for (var e : ACTIONS.entrySet()) {
                Action a = e.getValue();
                if (a.state() == null || !a.state().getAsBoolean()) continue;
                // der Schutz selbst und die Freundesliste bleiben an, ein Bot bleibt mit dem Hauptaccount verbunden
                if (e.getKey().equals("Server-Schutz") || e.getKey().equals("Join-Schutz")
                        || e.getKey().equals("Freunde")
                        || Bots.bot && (e.getKey().equals("Swarm") || e.getKey().equals("Bots"))) {
                    continue;
                }
                a.run().run();
                if (!a.state().getAsBoolean()) PANIC.add(e.getKey());
            }
            Integer key = BINDS.get(PANIC_NAME);
            message(PANIC.isEmpty() ? "Kein Modul war an" : "Alle Module aus (" + PANIC.size() + ")",
                    PANIC.isEmpty() ? "" : (key != null ? keyName(key) : "Nochmal") + ": wieder an");
        } else {
            int n = 0;
            for (String name : PANIC) {
                Action a = ACTIONS.get(name);
                if (a == null || a.state() == null || a.state().getAsBoolean()) continue;
                a.run().run();
                n++;
            }
            PANIC.clear();
            message(n + (n == 1 ? " Modul" : " Module") + " wieder an", "");
        }
        TestConfig.save();
    }

    private static String toastSub = "";

    static void message(String text, String sub) {
        toastText = Lang.t(text);
        toastSub = Lang.t(sub);
        toastHasState = false;
        toastAt = System.currentTimeMillis();
    }

    private static void toast(String name, BooleanSupplier state) {
        toastSub = "";
        toastText = Lang.t(name);
        toastHasState = state != null;
        toastOn = state != null && state.getAsBoolean();
        toastAt = System.currentTimeMillis();
    }

    /** Lesbarer Name einer Taste. */
    static String keyName(int code) {
        return Lang.t(keyNameDe(code));
    }

    private static String keyNameDe(int code) {
        String n = null;
        try {
            n = com.mojang.blaze3d.platform.InputConstants.Type.KEYBOARD.getOrCreate(code).getDisplayName().getString();
        } catch (RuntimeException e) {
            // ohne Fenster kein Name
        }
        // einzelne Zeichen (Buchstaben, Ziffern, Satzzeichen) so, wie sie auf der Tastatur stehen
        if (n != null && n.codePointCount(0, n.length()) == 1) return n.toUpperCase(java.util.Locale.ROOT);
        if (code >= com.mojang.blaze3d.platform.InputConstants.KEY_F1 && code <= com.mojang.blaze3d.platform.InputConstants.KEY_F12) return "F" + (code - com.mojang.blaze3d.platform.InputConstants.KEY_F1 + 1);
        if (code >= com.mojang.blaze3d.platform.InputConstants.KEY_F13 && code <= com.mojang.blaze3d.platform.InputConstants.KEY_F24) return "F" + (code - com.mojang.blaze3d.platform.InputConstants.KEY_F13 + 13);
        if (code >= com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD1 && code <= com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD9) return "Num " + (code - com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD1 + 1);
        if (code == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPAD0) return "Num 0";
        return switch (code) {
            case com.mojang.blaze3d.platform.InputConstants.KEY_SPACE -> "Leertaste";
            case com.mojang.blaze3d.platform.InputConstants.KEY_RETURN -> "Enter";
            case com.mojang.blaze3d.platform.InputConstants.KEY_TAB -> "Tab";
            case com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE -> "Rücktaste";
            case com.mojang.blaze3d.platform.InputConstants.KEY_INSERT -> "Einfg";
            case com.mojang.blaze3d.platform.InputConstants.KEY_DELETE -> "Entf";
            case com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT -> "Rechts";
            case com.mojang.blaze3d.platform.InputConstants.KEY_LEFT -> "Links";
            case com.mojang.blaze3d.platform.InputConstants.KEY_DOWN -> "Runter";
            case com.mojang.blaze3d.platform.InputConstants.KEY_UP -> "Hoch";
            case com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP -> "Bild hoch";
            case com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN -> "Bild runter";
            case com.mojang.blaze3d.platform.InputConstants.KEY_HOME -> "Pos1";
            case com.mojang.blaze3d.platform.InputConstants.KEY_END -> "Ende";
            case com.mojang.blaze3d.platform.InputConstants.KEY_CAPSLOCK -> "Feststell";
            case com.mojang.blaze3d.platform.InputConstants.KEY_LSHIFT -> "Shift links";
            case com.mojang.blaze3d.platform.InputConstants.KEY_RSHIFT -> "Shift rechts";
            case com.mojang.blaze3d.platform.InputConstants.KEY_LCONTROL -> "Strg links";
            case com.mojang.blaze3d.platform.InputConstants.KEY_RCONTROL -> "Strg rechts";
            case com.mojang.blaze3d.platform.InputConstants.KEY_LALT -> "Alt";
            case com.mojang.blaze3d.platform.InputConstants.KEY_RALT -> "Alt Gr";
            case com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER -> "Num Enter";
            case com.mojang.blaze3d.platform.InputConstants.KEY_ADD -> "Num +";
            case 86 /* Num - */ -> "Num -";
            case com.mojang.blaze3d.platform.InputConstants.KEY_MULTIPLY -> "Num *";
            case 84 /* Num / */ -> "Num /";
            case 99 /* Num , */ -> "Num ,";
            case com.mojang.blaze3d.platform.InputConstants.KEY_PAUSE -> "Pause";
            case com.mojang.blaze3d.platform.InputConstants.KEY_PRINTSCREEN -> "Druck";
            case com.mojang.blaze3d.platform.InputConstants.KEY_SCROLLLOCK -> "Rollen";
            case com.mojang.blaze3d.platform.InputConstants.KEY_NUMLOCK -> "Num";
            default -> n != null && !n.isBlank() ? n : "Taste " + code;
        };
    }

    // ---------- Einblendung ----------

    /** Liste der aktiven Module: in einer Ecke oder frei verschoben (Einstellung unter "Design anpassen"). */
    private static void drawActiveList(GuiGraphicsExtractor g, Minecraft mc) {
        if (!Theme.hudList || mc.player == null || mc.gui.screen() instanceof TestScreen) return;
        if (ACTIONS.isEmpty()) TestScreen.registerActions();
        java.util.List<String> on = new java.util.ArrayList<>();
        for (var e : ACTIONS.entrySet()) {
            BooleanSupplier st = e.getValue().state();
            if (st != null && st.getAsBoolean()) on.add(Lang.t(e.getKey()));
        }
        if (on.isEmpty()) return;
        // laengste Namen zuerst: ergibt die typische Treppenform
        on.sort((a, b) -> mc.font.width(b) - mc.font.width(a));
        float scale = Theme.HUD_SCALES[Math.max(0, Math.min(Theme.HUD_SCALES.length - 1, Theme.hudListSize))];
        boolean right = Theme.hudCorner == 1 || Theme.hudCorner == 3;
        boolean bottom = Theme.hudCorner >= 2;
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        int maxRows = Math.max(1, (int) ((sh - 6) / (11 * scale)));
        int rows = Math.min(on.size(), maxRows);
        int widest = 0;
        for (int i = 0; i < rows; i++) widest = Math.max(widest, mc.font.width(on.get(i)) + 9 + 10);
        float listW = widest * scale;
        float listH = rows * 11 * scale;
        float[] at = HudPos.at(HudPos.LIST, right ? sw - 3f - listW : 3f, bottom ? sh - 3f - listH : 3f, listW, listH);
        if (HudPos.moved(HudPos.LIST)) {
            // frei verschoben: rechts im Bild rechtsbuendig, unten mit den kuerzesten Namen nach unten
            right = at[0] + listW / 2f > sw / 2f;
            bottom = at[1] + listH / 2f > sh / 2f;
        }
        float old = Ui.alpha;
        Ui.alpha = 1f;
        var pose = g.pose();
        pose.pushMatrix();
        // rechtsbuendig von der rechten Kante aus, sonst von links
        pose.translate(right ? at[0] + listW : at[0], at[1]);
        pose.scale(scale, scale);
        int accent = Theme.accent();
        int bar0 = Theme.headAt(0f);
        int bar1 = Theme.headAt(1f);
        for (int i = 0; i < rows; i++) {
            // unten: kuerzeste Namen nach unten, damit die Treppe zur Ecke hin schmal wird
            String name = on.get(bottom ? rows - 1 - i : i);
            int w = mc.font.width(name) + 9;
            int y = i * 11;
            int bar = Ui.lerp(bar0, bar1, rows <= 1 ? 0f : i / (float) (rows - 1));
            int tc = Ui.lerp(0xFFFFFFFF, accent, 0.25f);
            if (right) {
                Ui.gradientH(g, -w - 10, y, 0, y + 11, 0x00000000, 0xA0000000);
                Ui.fill(g, -2, y, 0, y + 11, bar);
                Ui.text(g, mc.font, name, -5 - mc.font.width(name), y + 2, tc, true);
            } else {
                Ui.gradientH(g, 0, y, w + 10, y + 11, 0xA0000000, 0x00000000);
                Ui.fill(g, 0, y, 2, y + 11, bar);
                Ui.text(g, mc.font, name, 5, y + 2, tc, true);
            }
        }
        pose.popMatrix();
        Ui.alpha = old;
    }

    private static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        drawActiveList(g, Minecraft.getInstance());
        Safe.run("Debris Miner", () -> DebrisMiner.renderHud(g, Minecraft.getInstance()));
        Safe.run("Tunnel Miner", () -> TunnelMiner.renderHud(g, Minecraft.getInstance()));
        Safe.run("Bots", () -> Bots.renderHud(g, Minecraft.getInstance()));
        if (toastText == null) return;
        long age = System.currentTimeMillis() - toastAt;
        if (age > 1600) {
            toastText = null;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        float in = Math.min(1f, age / 120f);
        float out = age > 1300 ? 1f - (age - 1300) / 300f : 1f;
        float a = Math.max(0f, Math.min(in, out));
        float old = Ui.alpha;
        Ui.alpha = a;
        String state = toastHasState ? Lang.t(toastOn ? "an" : "aus") : "";
        String sub = toastSub == null ? "" : toastSub;
        int nameW = mc.font.width(toastText);
        int stateW = state.isEmpty() ? 0 : mc.font.width(state) + 10 + 16 + 6;
        if (!sub.isEmpty()) stateW = mc.font.width(sub) + 12;
        int w = 12 + nameW + stateW + 12;
        int x = (mc.getWindow().getGuiScaledWidth() - w) / 2;
        int y = 8 + Math.round((1f - in) * -6f);
        Fx.shadow(g, x, y, w, 20);
        Ui.roundRect(g, x - 1, y - 1, w + 2, 22, 7, Theme.border());
        Ui.roundGradientH(g, x, y, w, 20, 6, Ui.lerp(Ui.PANEL, Theme.accent(), 0.18f), Ui.PANEL, true, true);
        Ui.text(g, mc.font, toastText, x + 12, y + 6, Ui.TEXT, true);
        if (!sub.isEmpty()) {
            Ui.text(g, mc.font, sub, x + 12 + nameW + 12, y + 6, Ui.MUTED, true);
        }
        if (!state.isEmpty()) {
            int sx = x + 12 + nameW + 10;
            Ui.switchPill(g, sx, y + 6, toastOn ? 1f : 0f);
            Ui.text(g, mc.font, state, sx + 22, y + 6, toastOn ? Theme.accent() : Ui.MUTED, true);
        }
        Ui.alpha = old;
    }
}
