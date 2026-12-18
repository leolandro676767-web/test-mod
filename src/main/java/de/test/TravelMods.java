package de.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** Elytra-Autopilot, Elytra-Tausch, Todespunkt und Spieler folgen. */
public final class TravelMods {
    private TravelMods() {
    }

    // =====================================================================================
    // Einstellungen (werden mit dem Praefix "tv." gespeichert)
    // =====================================================================================

    // --- Elytra-Autopilot ---
    public static boolean autopilot = false;
    public static String apTarget = "";        // "X Z"
    public static int apHeight = 200;          // Flughoehe
    public static boolean apRockets = true;
    public static boolean apLand = true;

    // --- Elytra-Tausch ---
    public static boolean elytraSwap = false;
    public static int swapAt = 10;             // so viel Haltbarkeit ist noch uebrig

    // --- Todespunkt ---
    public static boolean deathPoint = false;
    public static boolean dpChat = true;
    public static boolean dpWaypoint = true;
    public static boolean dpOnlyLast = true;

    // --- Spieler folgen (an/aus wird nicht gespeichert: nach dem Neustart laeuft er nicht von selbst los) ---
    // Zu Koordinaten: selbst zu einem Ziel laufen (Wegsuche wie bei der Rohstoff-Farm)
    public static int goalX = 0;
    public static int goalY = 64;
    public static int goalZ = 0;

    static boolean follow = false;
    public static String followNames = "";     // wem er folgt (mehrere mit Komma: dem naechsten davon)
    public static int followDist = 3;          // so nah geht er heran (Bloecke)
    public static boolean followLook = true;   // im Stehen zum Spieler schauen
    public static boolean followGuard = true;  // im Stehen essen und sich wehren (wie die Rohstoff-Farm)

    static void reset() {
        if (apStage != 0) apStop(Minecraft.getInstance());
        swapWarned = false;
        fRunning = false; // getrennt: nach dem Wiederverbinden geht es weiter, solange es an ist
        fGoal = null;
    }

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null) {
            reset();
            return;
        }
        Safe.run("Todespunkt", () -> deathTick(mc, p));
        if (!p.isAlive()) return;
        Safe.run("Elytra-Tausch", () -> swapTick(mc, p));
        Safe.run("Elytra-Autopilot", () -> autopilotTick(mc, p));
    }

    private static boolean isElytra(ItemStack st) {
        return !st.isEmpty() && BuiltInRegistries.ITEM.getKey(st.getItem()).getPath().equals("elytra");
    }

    private static boolean isRocket(ItemStack st) {
        return !st.isEmpty() && BuiltInRegistries.ITEM.getKey(st.getItem()).getPath().equals("firework_rocket");
    }

    // =====================================================================================
    // Elytra-Autopilot
    // =====================================================================================

    private static int apStage;        // 0 aus, 1 starten, 2 fliegen, 3 landen
    private static int apTicks;
    private static int apRocketTimer;
    private static int apJump;

    /** "X Z" (auch mit Komma oder Y dazwischen: "X Y Z") -> {X, Z}; null = ungueltig. */
    static int[] parseTarget(String s) {
        if (s == null) return null;
        String[] parts = s.trim().replace(',', ' ').split("\\s+");
        try {
            if (parts.length == 2) return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
            if (parts.length == 3) return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[2])};
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    private static void apStop(Minecraft mc) {
        apStage = 0;
        if (mc.options != null) mc.options.keyJump.setDown(false);
    }

    private static void apFail(Minecraft mc, String why) {
        autopilot = false;
        apStop(mc);
        Keybinds.message(Lang.t("Elytra-Autopilot: ") + Lang.t(why), "");
    }

    private static int ground(Level level, double x, double z) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, Mth.floor(x), Mth.floor(z));
    }

    /** Blick hoechstens ein Stueck pro Tick drehen (sonst springt die Kamera). */
    private static void look(LocalPlayer p, float yaw, float pitch) {
        float dy = Mth.clamp(Mth.wrapDegrees(yaw - p.getYRot()), -15f, 15f);
        float dp = Mth.clamp(pitch - p.getXRot(), -8f, 8f);
        p.turn(dy / 0.15, dp / 0.15);
    }

    private static boolean useRocket(Minecraft mc, LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (!isRocket(inv.getItem(i))) continue;
            int prev = inv.getSelectedSlot();
            inv.setSelectedSlot(i);
            mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
            inv.setSelectedSlot(prev);
            return true;
        }
        return false;
    }

    private static boolean hasRocket(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (isRocket(inv.getItem(i))) return true;
        }
        return false;
    }

    private static void autopilotTick(Minecraft mc, LocalPlayer p) {
        if (!autopilot) {
            if (apStage != 0) apStop(mc);
            return;
        }
        int[] t = parseTarget(apTarget);
        if (t == null) {
            apFail(mc, "Ziel eingeben (X Z)");
            return;
        }
        if (!isElytra(p.getItemBySlot(EquipmentSlot.CHEST))) {
            apFail(mc, "keine Elytra angezogen");
            return;
        }
        if (p.isPassenger() || p.isSpectator()) return;
        Level level = mc.level;
        double dx = t[0] + 0.5 - p.getX();
        double dz = t[1] + 0.5 - p.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        if (apStage == 0) {
            apStage = p.isFallFlying() ? 2 : 1;
            apTicks = 0;
            apJump = 0;
        }
        apTicks++;
        if (apRocketTimer > 0) apRocketTimer--;

        if (apStage == 1) { // starten: springen, in der Luft noch einmal springen -> gleiten
            if (p.isFallFlying()) {
                mc.options.keyJump.setDown(false);
                apStage = 2;
                return;
            }
            if (apTicks > 20 * 8) {
                apFail(mc, "konnte nicht losfliegen (Platz nach oben?)");
                return;
            }
            mc.options.keyJump.setDown(apJump++ % 3 == 0);
            look(p, yaw, -20f);
            return;
        }

        if (apStage == 2) { // fliegen
            mc.options.keyJump.setDown(false);
            if (!p.isFallFlying()) {
                if (p.onGround() && dist < 40) {
                    arrived(mc);
                } else {
                    apStage = 1; // abgestuerzt oder gelandet: neu starten
                    apTicks = 0;
                }
                return;
            }
            Vec3 v = p.getDeltaMovement();
            double hs = Math.sqrt(v.x * v.x + v.z * v.z);
            double y = p.getY();
            int terrain = Math.max(ground(level, p.getX(), p.getZ()),
                    ground(level, p.getX() + v.x * 30, p.getZ() + v.z * 30));
            double want = Math.max(apHeight, terrain + 20);
            boolean rockets = apRockets && hasRocket(p);
            if (apLand && dist < Math.max(40, (y - terrain) * 1.3)) {
                apStage = 3;
                return;
            }
            float pitch;
            boolean rocket = false;
            if (y < terrain + 8) { // gleich unten: hochziehen
                pitch = -35f;
                rocket = rockets;
            } else if (y < want - 4) {
                pitch = rockets ? -30f : 3f; // ohne Raketen kann er nicht steigen, nur flach gleiten
                rocket = rockets && (hs < 1.4 || v.y < 0.2);
            } else if (y > want + 6) {
                pitch = 15f;
            } else {
                pitch = rockets ? 0f : 6f;
                rocket = rockets && hs < 1.0;
            }
            look(p, yaw, pitch);
            if (rocket && apRocketTimer <= 0 && useRocket(mc, p)) apRocketTimer = 40;
            return;
        }

        // landen
        if (!p.isFallFlying()) {
            if (p.onGround() || p.isInWater()) arrived(mc);
            else apStage = 1;
            return;
        }
        double above = p.getY() - ground(level, p.getX(), p.getZ());
        float pitch = dist > 6 ? (float) Mth.clamp(Math.toDegrees(Math.atan2(above, dist)), 10.0, 50.0) : 40f;
        if (above < 4) pitch = 5f; // flach aufsetzen
        look(p, yaw, pitch);
    }

    private static void arrived(Minecraft mc) {
        autopilot = false;
        apStop(mc);
        Keybinds.message(Lang.t("Elytra-Autopilot: angekommen"), "");
    }

    // =====================================================================================
    // Elytra-Tausch
    // =====================================================================================

    private static int swapCooldown;
    private static boolean swapWarned;

    private static void swapTick(Minecraft mc, LocalPlayer p) {
        if (!elytraSwap) return;
        if (swapCooldown > 0) {
            swapCooldown--;
            return;
        }
        ItemStack worn = p.getItemBySlot(EquipmentSlot.CHEST);
        if (!isElytra(worn) || !worn.isDamageableItem()) return;
        int left = worn.getMaxDamage() - worn.getDamageValue();
        if (left > swapAt) {
            swapWarned = false;
            return;
        }
        if (mc.gui.screen() != null || p.containerMenu != p.inventoryMenu) return;
        if (!p.inventoryMenu.getCarried().isEmpty()) return;
        var inv = p.getInventory();
        int best = -1;
        int bestLeft = swapAt;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!isElytra(st)) continue;
            int l = st.isDamageableItem() ? st.getMaxDamage() - st.getDamageValue() : 1000;
            if (l > bestLeft) {
                bestLeft = l;
                best = i;
            }
        }
        if (best < 0) {
            if (!swapWarned) {
                swapWarned = true;
                Keybinds.message(Lang.t("Elytra-Tausch: keine Ersatz-Elytra im Inventar"), "");
            }
            return;
        }
        int slot = best < 9 ? 36 + best : best; // Platz im Inventar-Menue (6 = Brust)
        PlayerMods.click(p, slot, 0, "PICKUP");
        PlayerMods.click(p, 6, 0, "PICKUP");
        PlayerMods.click(p, slot, 0, "PICKUP");
        swapCooldown = 20;
        Keybinds.message(Lang.t("Elytra getauscht"), "");
    }

    // =====================================================================================
    // Todespunkt
    // =====================================================================================

    private static boolean wasDead;

    private static void deathTick(Minecraft mc, LocalPlayer p) {
        boolean dead = p.isDeadOrDying();
        if (dead && !wasDead && deathPoint) {
            BlockPos b = p.blockPosition();
            String dim = mc.level.dimension() == Level.NETHER ? "Nether"
                    : mc.level.dimension() == Level.END ? "End" : "Oberwelt";
            String coords = b.getX() + " " + b.getY() + " " + b.getZ();
            if (dpChat) {
                p.sendSystemMessage(Lang.literal("§c1912: " + Lang.t("Gestorben bei ") + coords + " ("
                        + Lang.t(dim) + ")"));
            }
            if (dpWaypoint) addWaypoint(b, dim);
        }
        wasDead = dead;
    }

    private static void addWaypoint(BlockPos b, String dim) {
        String name = Lang.t("Todespunkt") + (dim.equals("Oberwelt") ? "" : " (" + Lang.t(dim) + ")");
        StringBuilder list = new StringBuilder();
        if (RenderMods.waypointList != null && !RenderMods.waypointList.isEmpty()) {
            for (String e : RenderMods.waypointList.split(";")) {
                if (dpOnlyLast && (e.startsWith(Lang.t("Todespunkt")) || e.startsWith("Todespunkt"))) continue;
                if (list.length() > 0) list.append(';');
                list.append(e);
            }
        }
        if (list.length() > 0) list.append(';');
        list.append(name.replaceAll("[,;]", " ")).append(',').append(b.getX()).append(',').append(b.getY())
                .append(',').append(b.getZ());
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (level != null) list.append(',').append(RenderMods.dimId(level));
        RenderMods.waypointList = list.toString();
        RenderMods.waypoints = true; // sonst sieht man ihn nicht
        TestConfig.save();
    }

    // =====================================================================================
    // Spieler folgen
    // =====================================================================================

    private static boolean fRunning;      // laeuft (der Walker gehoert gerade uns)
    private static String fName = "";     // dem er gerade folgt
    private static Vec3 fSeen;            // dort zuletzt gesehen
    private static String fDim = "";      // in dieser Welt
    private static boolean fLost;         // aus den Augen verloren (schon gemeldet)
    private static BlockPos fGoal;        // aktuelles Laufziel
    private static int fGoalTicks;        // seit dem letzten Neuplanen
    private static boolean fStanding = true;
    private static boolean fAtSeen;       // verloren und dort angekommen, wo er zuletzt war: dort warten
    private static boolean fGuardBusy;
    private static int fWait;
    private static int fFails;
    private static int fStatusTicks;
    private static boolean fNoNameSaid;
    private static String fState = "";

    /**
     * Menue und Taste: an/aus. Per Taste (kein Menue offen) und mit dem Fadenkreuz auf einem Spieler: diesem
     * Spieler folgen.
     */
    static void followToggle() {
        Minecraft mc = Minecraft.getInstance();
        if (follow) {
            followOff(mc, "Spieler folgen aus");
            return;
        }
        if (mc.gui.screen() == null && mc.crosshairPickEntity instanceof Player pl && pl != mc.player
                && !PlayerMods.isFake(pl)) {
            followNames = pl.getGameProfile().name();
        }
        // andere Bots aus: es kann immer nur einer laufen und den Spieler steuern
        KiesFarm.off(mc);
        WorldMods.stripOff(mc, null);
        DebrisMiner.stop(mc, null);
        TunnelMiner.stop(mc, null);
        if (TestClient.areaActive) TestClient.stopArea(mc, null);
        TestClient.walking = false;
        follow = true;
        fRunning = false;
        fGoal = null;
        fSeen = null;
        fName = "";
        fLost = false;
        fAtSeen = false;
        fStanding = true;
        fWait = 0;
        fFails = 0;
        fNoNameSaid = false;
        fState = "";
        TestConfig.save();
        if (!followNames.isBlank()) say(mc, Lang.t("Spieler folgen an") + ": " + String.join(", ", nameList()));
    }

    /** Ausschalten (message null: ohne Meldung). */
    static void followOff(Minecraft mc, String message) {
        boolean was = follow;
        follow = false;
        if (fRunning) Walker.stop(mc);
        if (fRunning && fGuardBusy) TestClient.releaseKeys(mc);
        fRunning = false;
        fGoal = null;
        fGuardBusy = false;
        fState = "";
        if (was && message != null) say(mc, message);
    }

    private static void say(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal("1912: " + Lang.t(text)));
    }

    /** Laeuft er gerade mit "Zu Koordinaten"? */
    static boolean goalOn() {
        return TestClient.areaActive && TestClient.gotoMode && TestClient.gotoBy == TestClient.BY_MODULE;
    }

    /** "Zu Koordinaten" an/aus: zum eingetragenen Ziel laufen oder anhalten. Angekommen, geht es von selbst aus. */
    static void goalToggle() {
        Minecraft mc = Minecraft.getInstance();
        if (goalOn()) {
            TestClient.stopArea(mc, "Gehen abgebrochen");
            return;
        }
        if (mc.player == null) return;
        TestClient.gx = goalX;
        TestClient.gy = goalY;
        TestClient.gz = goalZ;
        String err = TestClient.startGoto(mc);
        if (err != null) {
            say(mc, err);
            return;
        }
        TestClient.gotoBy = TestClient.BY_MODULE;
        say(mc, Lang.t("Läuft zu") + " " + goalX + " " + goalY + " " + goalZ);
    }

    /** Die eingetragenen Namen (klein geschrieben). */
    private static List<String> nameList() {
        List<String> out = new ArrayList<>();
        for (String n : followNames.split("[,;\\s]+")) {
            if (!n.isBlank()) out.add(n.trim());
        }
        return out;
    }

    /** Der naechste sichtbare Spieler mit einem der Namen, sonst null. */
    private static Player findTarget(Minecraft mc, LocalPlayer p, List<String> names) {
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player o : mc.level.players()) {
            if (o == p || !o.isAlive() || o.isSpectator() || PlayerMods.isFake(o)) continue;
            String n = o.getGameProfile().name();
            boolean match = false;
            for (String want : names) match |= want.equalsIgnoreCase(n);
            if (!match) continue;
            double d = o.distanceToSqr(p);
            if (d < bd) {
                bd = d;
                best = o;
            }
        }
        return best;
    }

    /** Laufziel: der Boden unter dem Spieler (springt oder fliegt er, nicht in die Luft planen). */
    private static BlockPos groundGoal(Level level, Vec3 at) {
        BlockPos feet = BlockPos.containing(at.x, at.y + 0.01, at.z);
        if (!level.getFluidState(feet).isEmpty()) return feet; // schwimmt: dorthin
        BlockPos.MutableBlockPos m = feet.mutable();
        for (int i = 0; i < 24 && m.getY() > level.getMinY(); i++) {
            BlockPos below = m.below();
            var bs = level.getBlockState(below);
            if (!bs.getCollisionShape(level, below).isEmpty() || !bs.getFluidState().isEmpty()) return m.immutable();
            m.move(net.minecraft.core.Direction.DOWN);
        }
        return feet;
    }

    /** Jeden Tick (vor den anderen Bots): hinterherlaufen, nah genug stehen bleiben, verloren: dorthin, wo er war. */
    static void followTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (!follow) {
            if (fRunning) followOff(mc, null);
            return;
        }
        if (p == null || level == null) return;
        // ein anderer Bot hat uebernommen: dann aus
        if (KiesFarm.enabled || DebrisMiner.isRunning() || TunnelMiner.isRunning() || TestClient.areaActive
                || TestClient.walking) {
            followOff(mc, "Spieler folgen aus – ein anderer Bot läuft");
            return;
        }
        fRunning = true;
        List<String> names = nameList();
        if (names.isEmpty()) {
            stand(mc, p, null);
            status(mc, Lang.t("Erst einen Spieler wählen"));
            if (!fNoNameSaid) {
                fNoNameSaid = true;
                say(mc, "Spieler folgen: erst einen Spieler wählen (im Menü von Spieler folgen)");
            }
            return;
        }
        fNoNameSaid = false;
        if (!p.isAlive()) {
            if (Walker.isActive()) Walker.stop(mc);
            fGoal = null;
            return; // tot: geht nach dem Wiederaufstehen weiter
        }
        if (mc.gui.screen() != null) {
            if (Walker.isActive()) Walker.release(mc); // Menue offen: stehen bleiben
            return;
        }
        Player t = findTarget(mc, p, names);
        String dim = level.dimension().identifier().toString();
        if (t != null) {
            fSeen = t.position();
            fDim = dim;
            fName = t.getGameProfile().name();
            fLost = false;
            fAtSeen = false;
        } else if (fSeen != null && !fLost) {
            fLost = true;
            say(mc, fName + " " + Lang.t("ist nicht mehr zu sehen – läuft dorthin, wo er zuletzt war"));
        }
        String who = t != null ? fName : fName.isEmpty() ? String.join(", ", names) : fName;
        if (t == null && (fSeen == null || !dim.equals(fDim))) {
            // nie gesehen (oder in einer anderen Welt): stehen bleiben und warten
            stand(mc, p, null);
            status(mc, who + " · " + Lang.t("Wartet, bis er auftaucht"));
            return;
        }
        Vec3 to = t != null ? t.position() : fSeen;
        double dist = p.position().distanceTo(to);
        double near = Math.max(1.5, followDist);
        boolean close = t != null ? dist <= near || fStanding && dist <= near + 1.5 : dist <= 2.0 || fAtSeen;
        if (close) {
            if (Walker.isActive() && Walker.inCriticalMove(p)) {
                walk(mc, level, p, t == null); // erst den Sprung (oder das Hochbauen) zu Ende
                return;
            }
            fStanding = true;
            stand(mc, p, t);
            status(mc, who + " · " + Lang.t(t != null ? "Steht bei ihm" : "Wartet, bis er auftaucht") + " · "
                    + Math.round(dist) + " m");
            return;
        }
        fStanding = false;
        if (fWait > 0) {
            fWait--; // kein Weg: kurz warten, dann neu planen
            stand(mc, p, t);
            status(mc, who + " · " + Lang.t("Wartet kurz") + " · " + Math.round(dist) + " m");
            return;
        }
        BlockPos g = groundGoal(level, to);
        fGoalTicks++;
        double tol = Math.max(2.0, dist * 0.25);
        if (!Walker.isActive() || fGoal == null) {
            Walker.start(g.getX(), g.getY(), g.getZ());
            fGoal = g;
            fGoalTicks = 0;
        } else if (fGoalTicks >= 10 && fGoal.distSqr(g) > tol * tol && !Walker.inCriticalMove(p) && !Walker.isDigging()) {
            Walker.retarget(g.getX(), g.getY(), g.getZ()); // er ist weitergelaufen: neu planen, ohne anzuhalten
            fGoal = g;
            fGoalTicks = 0;
        }
        if (fGuardBusy) {
            fGuardBusy = false;
            TestClient.releaseKeys(mc);
        }
        // nah dran: im Tempo des Spielers gehen statt zu sprinten (sonst holt er auf, bleibt stehen, faellt zurueck)
        Walker.noSprint = t != null && dist < near + 4.0;
        walk(mc, level, p, t == null);
        status(mc, who + " · " + Lang.t(t != null ? "Läuft hinterher" : "Läuft dorthin, wo er zuletzt war") + " · "
                + Math.round(dist) + " m");
    }

    /** Einen Tick laufen; lost = er ist nicht zu sehen (dann laeuft er dorthin, wo er zuletzt war). */
    private static void walk(Minecraft mc, Level level, LocalPlayer p, boolean lost) {
        String r;
        try {
            r = Walker.tick(mc, level, p);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Spieler folgen", e);
            r = "Fehler";
        }
        if (r == null) return;
        Walker.stop(mc);
        fGoal = null;
        if (Walker.ARRIVED.equals(r)) {
            fFails = 0;
            if (lost) {
                fAtSeen = true; // dort warten, bis er wieder auftaucht
            } else {
                fStanding = true;
            }
            return;
        }
        fWait = 20;
        if (++fFails == 1 || fFails % 15 == 0) say(mc, Lang.t(r) + " – " + Lang.t("versucht es gleich noch einmal"));
    }

    /** Stehen bleiben: essen und wehren (auf Wunsch), sonst zum Spieler schauen. */
    private static void stand(Minecraft mc, LocalPlayer p, Player t) {
        if (Walker.isActive()) Walker.stop(mc);
        fGoal = null;
        if (followGuard && TestClient.minerGuard(mc, p)) {
            fGuardBusy = true;
            return;
        }
        if (fGuardBusy) {
            fGuardBusy = false;
            TestClient.releaseKeys(mc); // nach dem Kampf oder Essen keine Taste haengen lassen
        }
        if (followLook && t != null) Look.aim(p, t.getX(), t.getEyeY(), t.getZ(), 2.0f);
    }

    private static void status(Minecraft mc, String text) {
        fState = text;
        if (++fStatusTicks < 10) return;
        fStatusTicks = 0;
        TestClient.showLine(mc, Lang.t("Spieler folgen") + " · " + text);
    }

    /** Fuer das Menue: was er gerade macht. */
    static String followNote() {
        if (!follow) return Lang.t("Aus");
        return Lang.t("Läuft") + ": " + (fState.isEmpty() ? Lang.t("Bereit") : fState);
    }

    /** Andere Spieler in Sichtweite, die naechsten zuerst (hoechstens 10). */
    private static List<Player> nearPlayers(Minecraft mc) {
        List<Player> out = new ArrayList<>();
        if (mc.player == null || mc.level == null) return out;
        for (Player o : mc.level.players()) {
            if (o == mc.player || PlayerMods.isFake(o) || o.isSpectator()) continue;
            out.add(o);
        }
        out.sort((a, b) -> Double.compare(a.distanceToSqr(mc.player), b.distanceToSqr(mc.player)));
        return out.size() > 10 ? new ArrayList<>(out.subList(0, 10)) : out;
    }

    /** Folgen-Knopf im Menue: diesem Spieler folgen und gleich los (Menue zu). */
    private static void followPlayer(Minecraft mc, String name) {
        followNames = name;
        if (follow) {
            fSeen = null;
            fName = "";
            fLost = false;
            fAtSeen = false;
            fGoal = null;
            TestConfig.save();
            say(mc, Lang.t("Spieler folgen an") + ": " + name);
        } else {
            followToggle();
        }
        mc.gui.setScreen(null);
    }

    // =====================================================================================
    // Einstellungen
    // =====================================================================================

    static Screen screen(String module, Screen parent) {
        return switch (module) {
            case "Elytra-Autopilot" -> new ModuleScreen(parent, module, f -> {
                f.description("Fliegt mit der Elytra selbst zu den Koordinaten: losfliegen, auf Höhe gehen, "
                        + "Raketen zünden und am Ziel landen.");
                f.text("Ziel (X Z)", () -> apTarget, v -> apTarget = v, "");
                f.slider("Flughöhe (Y)", 70, 1000, () -> apHeight, v -> apHeight = v, 200);
                f.toggle("Raketen benutzen", () -> apRockets, v -> apRockets = v, true);
                f.toggle("Am Ziel landen", () -> apLand, v -> apLand = v, true);
                f.note("Elytra anziehen, Raketen in die Hotbar, dann einschalten. Ohne Raketen kann er nur gleiten "
                        + "und kommt nicht weit. Über Bergen fliegt er automatisch höher. Ausschalten = sofort "
                        + "selbst steuern.");
                f.footer(() -> autopilot, v -> autopilot = v);
            });
            case "Elytra-Tausch" -> new ModuleScreen(parent, module, f -> {
                f.description("Zieht eine neue Elytra aus dem Inventar an, bevor die alte kaputtgeht - auch "
                        + "mitten im Flug.");
                f.slider("Tauschen bei (Haltbarkeit übrig)", 2, 400, () -> swapAt, v -> swapAt = v, 10);
                f.note("Eine Elytra hat neu 432 Haltbarkeit, im Flug verliert sie 1 pro Sekunde.");
                f.footer(() -> elytraSwap, v -> elytraSwap = v);
            });
            case "Todespunkt" -> new ModuleScreen(parent, module, f -> {
                f.description("Merkt sich, wo du gestorben bist - damit du deine Sachen wiederfindest.");
                f.toggle("Koordinaten in den Chat", () -> dpChat, v -> dpChat = v, true);
                f.toggle("Wegpunkt setzen", () -> dpWaypoint, v -> dpWaypoint = v, true);
                f.toggle("Nur den letzten behalten", () -> dpOnlyLast, v -> dpOnlyLast = v, true);
                f.note("Der Wegpunkt heißt „Todespunkt“ und steht bei den Waypoints. Die werden dafür "
                        + "eingeschaltet.");
                f.footer(() -> deathPoint, v -> deathPoint = v);
            });
            case "Zu Koordinaten" -> new ModuleScreen(parent, module, f -> {
                Minecraft mc = Minecraft.getInstance();
                f.description("Läuft selbst zu den eingetragenen Koordinaten – mit der Wegsuche: springt, schwimmt "
                        + "und baut nur ab oder setzt Blöcke, wenn du es unten erlaubst. Angekommen, schaltet es sich "
                        + "aus.");
                f.section("Ziel");
                f.coords("Ziel", () -> new int[] {goalX, goalY, goalZ}, v -> {
                    goalX = v[0];
                    goalY = v[1];
                    goalZ = v[2];
                });
                f.note(() -> goalOn() ? Walker.status(mc) : Lang.t("Bereit"));
                f.section("Laufen");
                f.toggle("Unterwegs Blöcke abbauen", () -> TestClient.autoMine, v -> TestClient.autoMine = v, true);
                f.toggle("Blöcke setzen", () -> Walker.allowPlace, v -> Walker.allowPlace = v, true);
                f.toggle("Über Lücken springen", () -> Walker.allowParkour, v -> Walker.allowParkour = v, true);
                f.toggle("Sprinten", () -> Walker.sprint, v -> Walker.sprint = v, true);
                f.slider("Max. Fallhöhe", 1, 64, () -> Walker.maxFall, v -> Walker.maxFall = v, 3);
                f.toggle("Weg anzeigen", () -> Walker.showPath, v -> Walker.showPath = v, true);
                f.toggle("Ziel hervorheben", () -> RenderMods.miningHighlight, v -> RenderMods.miningHighlight = v,
                        true);
                f.note("Diese Einstellungen gelten für alles, was läuft (auch Rohstoff-Farm und Spieler folgen). "
                        + "Die Taste „Stopp / Auto Walk“ hält ihn an.");
                f.footer(TravelMods::goalOn, v -> {
                    if (v != goalOn()) goalToggle();
                });
            });
            case "Spieler folgen" -> new ModuleScreen(parent, module, f -> {
                Minecraft mc = Minecraft.getInstance();
                f.description("Läuft einem Spieler hinterher, bis du es ausschaltest – mit der Wegsuche: springt, "
                        + "schwimmt und baut nur ab oder setzt Blöcke, wenn du es unten erlaubst. Ist er nah genug, "
                        + "bleibt er stehen.");
                f.section("Wem folgen");
                f.text("Spieler", () -> followNames, v -> followNames = v, "", 128, () -> "z.B. Notch");
                f.wideButton("Anvisierten Spieler nehmen", false, () -> {
                    if (mc.crosshairPickEntity instanceof Player pl && pl != mc.player) {
                        followNames = pl.getGameProfile().name();
                        TestConfig.save();
                        f.refresh();
                    } else {
                        say(mc, "Kein Spieler anvisiert");
                    }
                }, true);
                f.note(TravelMods::followNote);
                f.note("Mehrere Namen mit Komma trennen: Er folgt dem nächsten davon, den er sieht. Verliert er ihn "
                        + "aus den Augen, läuft er dorthin, wo er ihn zuletzt gesehen hat, und wartet dort. Per Taste "
                        + "mit dem Fadenkreuz auf einem Spieler eingeschaltet, folgt er diesem Spieler.");
                f.section("Spieler in der Nähe");
                List<Player> near = nearPlayers(mc);
                for (Player pl : near) {
                    String n = pl.getGameProfile().name();
                    long d = Math.round(pl.distanceTo(mc.player));
                    f.wideButton(Lang.t("Folgen") + ": " + n + " · " + d + " m", false, () -> followPlayer(mc, n), true);
                }
                if (near.isEmpty()) f.note("Gerade ist kein anderer Spieler in der Nähe.");
                f.section("Abstand");
                f.slider("Abstand (Blöcke)", 1, 64, () -> followDist, v -> followDist = v, 3);
                f.toggle("Zum Spieler schauen", () -> followLook, v -> followLook = v, true);
                f.toggle("Essen und gegen Monster wehren", () -> followGuard, v -> followGuard = v, true);
                f.note("Ist er nah genug, bleibt er stehen; geht der Spieler weiter, läuft er hinterher. Im Stehen "
                        + "isst er und wehrt sich wie die Rohstoff-Farm (einstellbar in ihren Abbau-Einstellungen).");
                f.section("Laufen");
                f.toggle("Unterwegs Blöcke abbauen", () -> TestClient.autoMine, v -> TestClient.autoMine = v, true);
                f.toggle("Blöcke setzen", () -> Walker.allowPlace, v -> Walker.allowPlace = v, true);
                f.toggle("Über Lücken springen", () -> Walker.allowParkour, v -> Walker.allowParkour = v, true);
                f.toggle("Sprinten", () -> Walker.sprint, v -> Walker.sprint = v, true);
                f.slider("Max. Fallhöhe", 1, 64, () -> Walker.maxFall, v -> Walker.maxFall = v, 3);
                f.toggle("Weg anzeigen", () -> Walker.showPath, v -> Walker.showPath = v, true);
                f.note("Diese Einstellungen gelten für alle Bots, die laufen (auch für die Rohstoff-Farm). Die "
                        + "Taste „Stopp / Auto Walk“ hält ihn an.");
                f.footer(() -> follow, v -> {
                    if (v != follow) followToggle();
                });
            });
            default -> null;
        };
    }
}
