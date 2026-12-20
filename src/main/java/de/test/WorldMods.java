package de.test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.BlastFurnaceMenu;
import net.minecraft.world.inventory.SmokerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Auto Farm, Nuker, Chest Stealer, Baum-Fäller, Auto Light, Bonemeal Aura, Tier-Automatik, Villager Roller,
 * Auto Smelt, Auto Sign und Holz entrinden.
 */
public final class WorldMods {
    private WorldMods() {
    }

    // =====================================================================================
    // Einstellungen (werden mit dem Praefix "wo." gespeichert)
    // =====================================================================================

    // --- Auto Farm ---
    public static boolean farm = false;
    public static int farmRadius = 4;
    public static int farmPerTick = 3;
    public static boolean farmReplant = true;
    public static boolean farmFillEmpty = false;   // auch Ackerboden bepflanzen, auf dem vorher nichts war
    public static boolean farmMelons = true;
    public static boolean farmCane = true;
    public static boolean farmWart = true;
    public static boolean farmCocoa = true;
    public static boolean farmBerries = true;
    public static boolean farmCollect = false;
    public static boolean farmPauseStranger = false;

    // --- Pause bei Fremden (Nuker, Auto Farm, Baum-Faeller) ---
    public static int strangerRange = 32;          // Bloecke

    // --- Nuker ---
    public static boolean nuker = false;
    public static int nukerRadius = 4;
    public static int nukerMode = 0;               // 0 alles, 1 nur sofort abbaubare, 2 nur ausgewaehlte
    public static int nukerPerTick = 4;
    public static boolean nukerKeepFloor = true;
    public static boolean nukerTopDown = true;
    public static boolean nukerTool = true;
    public static boolean nukerPauseStranger = false;
    public static final Set<Block> nukerBlocks = new LinkedHashSet<>();

    // --- Chest Stealer ---
    public static boolean stealer = false;
    public static int stealDelay = 2;              // Ticks zwischen zwei Griffen
    public static boolean stealRandom = true;
    public static boolean stealClose = true;
    public static boolean stealOnlyChests = true;
    public static int stealMode = 0;               // 0 herausnehmen, 1 einlagern
    public static int stealFilter = 0;             // 0 alle, 1 nur ausgewaehlte, 2 alle ausser ausgewaehlten
    public static final Set<net.minecraft.world.item.Item> stealItems = new LinkedHashSet<>();
    public static final String[] STEAL_MODES = {"Herausnehmen", "Einlagern"};
    public static final String[] STEAL_FILTERS = {"Alle", "Nur ausgewählte", "Alle außer ausgewählten"};

    // --- Baum-Faeller ---
    public static boolean tree = false;
    public static boolean treeOnlyNatural = true;
    public static boolean treeStep = true;
    public static boolean treeCollect = true;
    public static boolean treePlant = true;
    public static boolean treeTool = true;
    public static boolean treePauseStranger = false;

    // --- Auto Light ---
    public static boolean autoLight = false;
    public static int lightRadius = 4;
    public static int lightDelay = 5;              // Ticks zwischen zwei Fackeln
    public static boolean lightOutside = false;
    public static int lightLevel = 0;              // Fackel, wenn das Blocklicht hoechstens so hell ist

    // --- Bonemeal Aura ---
    public static boolean bonemeal = false;
    public static int bmRadius = 4;
    public static int bmDelay = 2;
    public static boolean bmOnlyCrops = true;

    // --- Tier-Automatik ---
    public static boolean animals = false;
    public static boolean anBreed = true;
    public static boolean anShear = true;

    // --- Villager Roller ---
    public static boolean roller = false;
    public static String rollWish = "mending";     // Verzauberungen, mit Komma getrennt
    public static int rollMaxPrice = 64;           // Smaragde
    public static boolean rollMaxLevel = true;     // nur die hoechste Stufe

    // --- Auto Smelt ---
    public static boolean smelt = false;
    public static boolean smeltOres = true;
    public static boolean smeltFood = true;
    public static boolean smeltOther = false;      // Sand, Bruchstein, Ton ...
    public static boolean smeltOnlyCoal = true;
    public static int smeltDelay = 2;
    public static boolean smeltClose = false;

    // --- Auto Sign ---
    public static boolean autoSign = false;
    public static String sign1 = "";
    public static String sign2 = "";
    public static String sign3 = "";
    public static String sign4 = "";
    public static boolean signOnlyEmpty = true;

    // --- Holz entrinden (an/aus wird nicht gespeichert: nach dem Neustart laeuft er nicht von selbst los) ---
    static boolean strip = false;
    public static int stripRange = 16;             // Kisten in diesem Umkreis um den Arbeitsplatz
    /** Nur diese Holzsorten entrinden (leer = alle). Gespeichert als "wo.stripItems". */
    public static final Set<net.minecraft.world.item.Item> stripItems = new LinkedHashSet<>();

    static final String[] NUKER_MODES = {"Alles", "Nur sofort abbaubare", "Nur ausgewählte Blöcke"};

    private static final Random RNG = new Random();

    static void reset() {
        if (strip) {
            // getrennt: nach dem Wiederverbinden von vorne (die Kiste ist zu, der Weg weg)
            sp = SP.NEXT;
            sMenu = -1;
            sStep = 0;
        }
        dig = null;
        toolPrev = -1;
        treeLogs.clear();
        treeStage = 0;
        stealMenu = -1;
        plantAt.clear();
    }

    /** Laeuft schon ein Bot, der selbst laeuft und abbaut? Dann machen wir nichts. */
    private static boolean otherBot() {
        boolean ours = farmCollecting || treeStage == 2 || treeStage == 3; // da laufen wir selbst
        return DebrisMiner.isRunning() || TunnelMiner.isRunning() || TestClient.areaActive || TravelMods.follow
                || strip || Walker.isActive() && !ours;
    }

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null || !p.isAlive()) {
            if (strip && p != null && mc.level != null && !p.isAlive()) stripOff(mc, "Gestorben – Holz entrinden aus");
            reset();
            return;
        }
        Safe.run("Holz entrinden", () -> stripTick(mc, p));
        Safe.run("Chest Stealer", () -> stealTick(mc, p));
        Safe.run("Auto Smelt", () -> smeltTick(mc, p));
        Safe.run("Auto Sign", () -> signTick(mc, p));
        boolean[] rolling = {false};
        Safe.run("Villager Roller", () -> rolling[0] = rollerTick(mc, p));
        if (rolling[0]) return; // der Roller braucht Hand und Blick fuer sich
        if (mc.gui.screen() != null || p.isSpectator() || otherBot()) {
            stopDig(mc, p);
            return;
        }
        // Pause, solange ein Spieler in der Naehe ist, der kein Freund ist
        boolean stranger = (tree && treePauseStranger || farm && farmPauseStranger || nuker && nukerPauseStranger)
                && TestClient.strangerNear(mc, strangerRange) != null;
        boolean treeWait = stranger && treePauseStranger;
        boolean farmWait = stranger && farmPauseStranger;
        boolean nukerWait = stranger && nukerPauseStranger;
        if (dig != null && (owner == TREE && treeWait || owner == FARM && farmWait || owner == NUKER && nukerWait)) {
            stopDig(mc, p);
        }
        // beim Pausieren auch das Laufen beenden, sonst blieben die Lauftasten gedrueckt
        if (farmWait && farmCollecting) {
            Pickup.stop(mc);
            farmCollecting = false;
        }
        if (treeWait && treeStage != 0) {
            if (treeStage == 2 || treeStage == 3) {
                Pickup.stop(mc);
                Walker.stop(mc);
            }
            treeLogs.clear();
            treeStage = 0;
        }
        if (stranger && !strangerShown) {
            strangerShown = true;
            Keybinds.message("Pause: Spieler in der Nähe", "");
        } else if (!stranger) {
            strangerShown = false;
        }
        // nur ein Modul baut gleichzeitig ab: erst der Baum, dann das Feld, dann der Nuker
        if (!treeWait) Safe.run("Baum-Fäller", () -> treeTick(mc, p));
        if (owner == TREE && dig != null || treeStage != 0) return;
        if (!farmWait) Safe.run("Auto Farm", () -> farmTick(mc, p));
        if (owner == FARM && dig != null) return;
        if (!nukerWait) Safe.run("Nuker", () -> nukerTick(mc, p));
        if (dig != null) return; // beim Abbauen nicht dazwischen den Platz wechseln
        restoreTool(p);
        Safe.run("Auto Light", () -> lightTick(mc, p));
        Safe.run("Bonemeal Aura", () -> bonemealTick(mc, p));
        Safe.run("Tier-Automatik", () -> animalTick(mc, p));
    }

    // =====================================================================================
    // Abbauen (gemeinsam fuer Baum, Feld und Nuker)
    // =====================================================================================

    private static boolean strangerShown;

    private static final int TREE = 1;
    private static final int FARM = 2;
    private static final int NUKER = 3;
    private static final int ROLLER = 4;

    private static BlockPos dig;      // Block, der gerade abgebaut wird
    private static int owner;
    private static int digTicks;
    private static int toolPrev = -1;

    /** Baut gerade eines der Module ab? Dann soll das Spiel das Abbauen nicht selbst abbrechen. */
    public static boolean digging() {
        return dig != null;
    }

    /** Ein Tick Abbauen. true = der Block ist weg (oder aufgegeben). */
    private static boolean dig(Minecraft mc, LocalPlayer p, BlockPos pos, int who, boolean tool) {
        Level level = mc.level;
        BlockState s = level.getBlockState(pos);
        if (s.isAir() || s.getDestroySpeed(level, pos) < 0) {
            if (pos.equals(dig)) dig = null;
            return true;
        }
        if (!pos.equals(dig)) {
            dig = pos;
            digTicks = 0;
        }
        owner = who;
        if (++digTicks > 20 * 20) { // 20 Sekunden ohne Erfolg: aufgeben
            stopDig(mc, p);
            return true;
        }
        if (tool && !p.isCreative()) selectTool(p, s);
        Vec3 c = Vec3.atCenterOf(pos);
        Vec3 eye = p.getEyePosition();
        double dx = eye.x - c.x;
        double dy = eye.y - c.y;
        double dz = eye.z - c.z;
        Direction face = Math.abs(dx) >= Math.abs(dy) && Math.abs(dx) >= Math.abs(dz)
                ? (dx > 0 ? Direction.EAST : Direction.WEST)
                : Math.abs(dy) >= Math.abs(dz) ? (dy > 0 ? Direction.UP : Direction.DOWN)
                : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        Combat.sendRotation(mc, p, Combat.rotationTo(p, c));
        if (mc.gameMode.continueDestroyBlock(pos, face)) TestClient.swingArm(p, InteractionHand.MAIN_HAND);
        if (level.getBlockState(pos).isAir()) {
            dig = null;
            return true;
        }
        return false;
    }

    private static void stopDig(Minecraft mc, LocalPlayer p) {
        if (dig != null && mc.gameMode != null && mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
        dig = null;
        restoreTool(p);
    }

    private static boolean instant(Level level, LocalPlayer p, BlockPos pos, BlockState s) {
        return p.isCreative() || s.getDestroyProgress(p, level, pos) >= 1.0f;
    }

    private static boolean inReach(LocalPlayer p, BlockPos pos) {
        return p.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) <= p.blockInteractionRange();
    }

    /** Bestes Werkzeug aus der Hotbar nehmen (wie Auto Tool); beim Aufhoeren wieder zurueck. */
    private static void selectTool(LocalPlayer p, BlockState s) {
        var inv = p.getInventory();
        int cur = inv.getSelectedSlot();
        float best = inv.getItem(cur).getDestroySpeed(s);
        int bestSlot = cur;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isDamageableItem() && st.getMaxDamage() - st.getDamageValue() <= 5) continue; // nicht kaputt machen
            float sp = st.getDestroySpeed(s);
            if (sp > best + 0.01f) {
                best = sp;
                bestSlot = i;
            }
        }
        if (bestSlot == cur) return;
        if (toolPrev < 0) toolPrev = cur;
        inv.setSelectedSlot(bestSlot);
    }

    private static void restoreTool(LocalPlayer p) {
        if (toolPrev < 0) return;
        p.getInventory().setSelectedSlot(toolPrev);
        toolPrev = -1;
    }

    private static String id(Block b) {
        return BuiltInRegistries.BLOCK.getKey(b).getPath();
    }

    private static String itemId(ItemStack st) {
        return BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
    }

    private static int hotbarSlot(LocalPlayer p, java.util.function.Predicate<ItemStack> test) {
        var inv = p.getInventory();
        int sel = inv.getSelectedSlot();
        if (test.test(inv.getItem(sel))) return sel;
        for (int i = 0; i < 9; i++) {
            if (test.test(inv.getItem(i))) return i;
        }
        return -1;
    }

    /** Benutzt ein Item aus der Hotbar auf die Oberseite von 'on' (Saat, Setzling). */
    private static void plantOn(Minecraft mc, LocalPlayer p, BlockPos on, int slot) {
        Vec3 hit = new Vec3(on.getX() + 0.5, on.getY() + 1.0, on.getZ() + 0.5);
        Combat.sendRotation(mc, p, Combat.rotationTo(p, hit));
        var inv = p.getInventory();
        int prev = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, on, false));
        TestClient.swingArm(p, InteractionHand.MAIN_HAND);
        inv.setSelectedSlot(prev);
    }

    // =====================================================================================
    // Auto Farm
    // =====================================================================================

    /** Wo geerntet wurde -> welche Saat dort wieder hin soll. */
    private static final Map<BlockPos, String> plantAt = new HashMap<>();
    private static boolean farmCollecting;

    private static String seedFor(Block b) {
        return switch (id(b)) {
            case "wheat" -> "wheat_seeds";
            case "carrots" -> "carrot";
            case "potatoes" -> "potato";
            case "beetroots" -> "beetroot_seeds";
            case "torchflower_crop" -> "torchflower_seeds";
            case "nether_wart" -> "nether_wart";
            default -> null;
        };
    }

    private static boolean isSeed(ItemStack st) {
        if (st.isEmpty()) return false;
        String i = itemId(st);
        return i.equals("wheat_seeds") || i.equals("carrot") || i.equals("potato") || i.equals("beetroot_seeds");
    }

    /** Reif zum Abbauen? (Beeren werden gepflueckt, nicht abgebaut - siehe berryRipe) */
    private static boolean ripe(Level level, BlockPos pos, BlockState s) {
        Block b = s.getBlock();
        if (b instanceof CropBlock cb) return cb.isMaxAge(s);
        String i = id(b);
        switch (i) {
            case "nether_wart":
                return farmWart && s.hasProperty(BlockStateProperties.AGE_3) && s.getValue(BlockStateProperties.AGE_3) >= 3;
            case "cocoa":
                return farmCocoa && s.hasProperty(BlockStateProperties.AGE_2) && s.getValue(BlockStateProperties.AGE_2) >= 2;
            case "melon":
            case "pumpkin":
                return farmMelons && attachedStem(level, pos); // nur gewachsene, keine gebauten Kuerbisse
            case "sugar_cane":
                return farmCane && level.getBlockState(pos.below()).is(Blocks.SUGAR_CANE); // unterster bleibt
            default:
                return false;
        }
    }

    private static boolean attachedStem(Level level, BlockPos pos) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            String i = id(level.getBlockState(pos.relative(d)).getBlock());
            if (i.equals("attached_melon_stem") || i.equals("attached_pumpkin_stem")) return true;
        }
        return false;
    }

    private static boolean berryRipe(BlockState s) {
        return farmBerries && id(s.getBlock()).equals("sweet_berry_bush")
                && s.hasProperty(BlockStateProperties.AGE_3) && s.getValue(BlockStateProperties.AGE_3) >= 2;
    }

    private static void farmTick(Minecraft mc, LocalPlayer p) {
        if (!farm) {
            if (owner == FARM && dig != null) stopDig(mc, p);
            if (farmCollecting) {
                Pickup.stop(mc);
                farmCollecting = false;
            }
            return;
        }
        Level level = mc.level;
        if (farmCollecting) {
            if (Pickup.collect(mc, level, p, farmWant())) return;
            farmCollecting = false;
        }
        // angefangenen Block (Melone, Kuerbis) erst fertig abbauen
        if (owner == FARM && dig != null) {
            if (!inReach(p, dig)) stopDig(mc, p);
            else if (!dig(mc, p, dig, FARM, true)) return;
        }
        List<BlockPos> ripe = new ArrayList<>();
        List<BlockPos> berries = new ArrayList<>();
        BlockPos c = p.blockPosition();
        int r = Math.max(1, farmRadius);
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                for (int y = -3; y <= 4; y++) {
                    BlockPos pos = c.offset(x, y, z);
                    BlockState s = level.getBlockState(pos);
                    if (s.isAir()) continue;
                    if (!inReach(p, pos)) continue;
                    if (ripe(level, pos, s)) ripe.add(pos);
                    else if (berryRipe(s)) berries.add(pos);
                }
            }
        }
        Vec3 eye = p.getEyePosition();
        ripe.sort(Comparator.comparingDouble(pos -> eye.distanceToSqr(Vec3.atCenterOf(pos))));
        int done = 0;
        for (BlockPos pos : ripe) {
            if (done >= Math.max(1, farmPerTick)) break;
            BlockState s = level.getBlockState(pos);
            String seed = seedFor(s.getBlock());
            if (!instant(level, p, pos, s)) {
                if (done > 0) break;
                dig(mc, p, pos, FARM, true); // Melone/Kuerbis: dauert ein paar Ticks
                return;
            }
            if (dig(mc, p, pos, FARM, false)) {
                done++;
                if (seed != null) plantAt.put(pos.immutable(), seed);
            }
        }
        for (BlockPos pos : berries) {
            if (done >= Math.max(1, farmPerTick)) break;
            if (itemId(p.getMainHandItem()).equals("bone_meal")) break; // sonst duengt er nur
            Vec3 hit = Vec3.atCenterOf(pos);
            Combat.sendRotation(mc, p, Combat.rotationTo(p, hit));
            mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, pos, false));
            TestClient.swingArm(p, InteractionHand.MAIN_HAND);
            done++;
        }
        if (farmReplant) done += replant(mc, p, done);
        if (done == 0 && farmCollect && !Walker.isActive()) {
            Pickup.Want w = farmWant();
            if (Pickup.has(mc, p, w)) {
                Pickup.begin();
                farmCollecting = true;
            }
        }
    }

    private static Pickup.Want farmWant() {
        Pickup.Want w = new Pickup.Want();
        w.radius = Math.max(2, farmRadius + 2);
        return w;
    }

    private static int replant(Minecraft mc, LocalPlayer p, int done) {
        Level level = mc.level;
        int n = 0;
        // 1) wo gerade geerntet wurde: dieselbe Saat wieder hin
        var it = plantAt.entrySet().iterator();
        while (it.hasNext() && done + n < Math.max(1, farmPerTick)) {
            var e = it.next();
            BlockPos pos = e.getKey();
            if (pos.distSqr(p.blockPosition()) > 16 * 16) {
                it.remove(); // weit weg gegangen
                continue;
            }
            if (!level.getBlockState(pos).isAir()) {
                if (!level.getBlockState(pos).canBeReplaced()) it.remove(); // schon wieder etwas drauf
                continue;
            }
            BlockPos below = pos.below();
            if (!inReach(p, below)) continue;
            String seed = e.getValue();
            boolean soil = seed.equals("nether_wart") ? level.getBlockState(below).is(Blocks.SOUL_SAND)
                    : level.getBlockState(below).is(Blocks.FARMLAND);
            if (!soil) {
                it.remove();
                continue;
            }
            int slot = hotbarSlot(p, st -> !st.isEmpty() && itemId(st).equals(seed));
            if (slot < 0) continue;
            plantOn(mc, p, below, slot);
            it.remove();
            n++;
        }
        // 2) leerer Ackerboden: irgendeine Saat aus der Hotbar
        if (!farmFillEmpty || done + n >= Math.max(1, farmPerTick)) return n;
        int slot = hotbarSlot(p, WorldMods::isSeed);
        if (slot < 0) return n;
        BlockPos c = p.blockPosition();
        int r = Math.max(1, farmRadius);
        for (int x = -r; x <= r && done + n < Math.max(1, farmPerTick); x++) {
            for (int z = -r; z <= r && done + n < Math.max(1, farmPerTick); z++) {
                for (int y = -3; y <= 2; y++) {
                    BlockPos soil = c.offset(x, y, z);
                    if (!level.getBlockState(soil).is(Blocks.FARMLAND)) continue;
                    if (!level.getBlockState(soil.above()).isAir() || !inReach(p, soil)) continue;
                    plantOn(mc, p, soil, slot);
                    n++;
                    break;
                }
            }
        }
        return n;
    }

    // =====================================================================================
    // Nuker
    // =====================================================================================

    private static boolean nukeable(Level level, LocalPlayer p, BlockPos pos, BlockState s) {
        if (s.isAir() || !s.getFluidState().isEmpty() && s.canBeReplaced()) return false;
        if (s.getDestroySpeed(level, pos) < 0) return false; // Grundgestein & Co.
        if (s.hasBlockEntity() && nukerMode != 2) return false; // Truhen usw. nur, wenn ausdruecklich gewaehlt
        return switch (nukerMode) {
            case 1 -> instant(level, p, pos, s);
            case 2 -> nukerBlocks.contains(s.getBlock());
            default -> true;
        };
    }

    private static void nukerTick(Minecraft mc, LocalPlayer p) {
        if (!nuker) {
            if (owner == NUKER && dig != null) stopDig(mc, p);
            return;
        }
        Level level = mc.level;
        if (owner == NUKER && dig != null) {
            BlockState s = level.getBlockState(dig);
            if (inReach(p, dig) && nukeable(level, p, dig, s)) {
                if (!dig(mc, p, dig, NUKER, nukerTool)) return;
            } else {
                stopDig(mc, p);
            }
        }
        BlockPos c = p.blockPosition();
        int r = Math.max(1, nukerRadius);
        int floorY = c.getY();
        List<BlockPos> list = new ArrayList<>();
        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r + 1; y++) {
                for (int z = -r; z <= r; z++) {
                    BlockPos pos = c.offset(x, y, z);
                    if (nukerKeepFloor && pos.getY() < floorY) continue;
                    if (!inReach(p, pos)) continue;
                    if (nukeable(level, p, pos, level.getBlockState(pos))) list.add(pos);
                }
            }
        }
        if (list.isEmpty()) return;
        Vec3 eye = p.getEyePosition();
        Comparator<BlockPos> near = Comparator.comparingDouble(pos -> eye.distanceToSqr(Vec3.atCenterOf(pos)));
        list.sort(nukerTopDown ? Comparator.<BlockPos>comparingInt(pos -> -pos.getY()).thenComparing(near) : near);
        int done = 0;
        for (BlockPos pos : list) {
            if (done >= Math.max(1, nukerPerTick)) break;
            BlockState s = level.getBlockState(pos);
            if (!instant(level, p, pos, s)) {
                if (done > 0) break;
                dig(mc, p, pos, NUKER, nukerTool);
                return;
            }
            if (dig(mc, p, pos, NUKER, false)) done++;
        }
    }

    // =====================================================================================
    // Chest Stealer
    // =====================================================================================

    private static int stealMenu = -1;
    private static int stealWait;
    private static int stealTaken;
    private static boolean stealFullWarned;

    private static void stealTick(Minecraft mc, LocalPlayer p) {
        Screen screen = mc.gui.screen();
        if (!stealer || strip || !(screen instanceof AbstractContainerScreen<?> acs)) {
            stealMenu = -1; // Holz entrinden raeumt die Kisten selbst
            return;
        }
        AbstractContainerMenu menu = acs.getMenu();
        if (menu == p.inventoryMenu) return;
        boolean chest = menu instanceof ChestMenu || menu instanceof ShulkerBoxMenu;
        if (stealOnlyChests && !chest) return;
        if (menu.containerId != stealMenu) {
            stealMenu = menu.containerId;
            stealWait = 3 + stealDelay; // erst warten, bis der Inhalt angekommen ist
            stealTaken = 0;
            stealFullWarned = false;
        }
        if (stealWait > 0) {
            stealWait--;
            return;
        }
        if (!menu.getCarried().isEmpty()) return; // haelt etwas am Mauszeiger
        boolean store = stealMode == 1;
        Slot next = null;
        boolean full = false; // etwas Passendes da, aber kein Platz dafuer
        for (Slot s : menu.slots) {
            boolean mine = s.container instanceof Inventory;
            if (mine != store || !s.hasItem() || !stealWanted(s.getItem())) continue;
            // beim Einlagern bleibt die Hotbar, wie sie ist
            if (store && s.getContainerSlot() < 9) continue;
            // passt es nicht (z.B. eine Shulker-Kiste in eine Shulker-Kiste), das naechste nehmen
            if (store ? !containerRoom(menu, s.getItem()) : !hasRoom(p, s.getItem())) {
                full = true;
                continue;
            }
            next = s;
            break;
        }
        if (next == null) {
            if (full) {
                if (!stealFullWarned) {
                    stealFullWarned = true;
                    Keybinds.message(store ? "Chest Stealer: Truhe voll" : "Chest Stealer: Inventar voll", "");
                }
                return;
            }
            if (stealClose && stealTaken > 0) p.closeContainer();
            stealTaken = 0;
            return;
        }
        mc.gameMode.handleContainerInput(menu.containerId, next.index, 0, ContainerInput.QUICK_MOVE, p);
        stealTaken++;
        stealWait = stealDelay + (stealRandom && stealDelay > 0 ? RNG.nextInt(2) : 0);
    }

    /** Passt dieses Item zum Filter des Chest Stealers? */
    private static boolean stealWanted(ItemStack st) {
        if (stealFilter == 0) return true;
        boolean listed = stealItems.contains(st.getItem());
        return stealFilter == 1 ? listed : !listed;
    }

    /** Ist im Behaelter (nicht im eigenen Inventar) noch Platz fuer dieses Item? */
    private static boolean containerRoom(AbstractContainerMenu menu, ItemStack want) {
        for (Slot s : menu.slots) {
            if (s.container instanceof Inventory || !s.mayPlace(want)) continue;
            ItemStack st = s.getItem();
            if (st.isEmpty()) return true;
            if (ItemStack.isSameItemSameComponents(st, want) && st.getCount() < s.getMaxStackSize(st)) return true;
        }
        return false;
    }

    private static boolean hasRoom(LocalPlayer p, ItemStack want) {
        var inv = p.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) return true;
            if (ItemStack.isSameItemSameComponents(st, want) && st.getCount() < st.getMaxStackSize()) return true;
        }
        return false;
    }

    // =====================================================================================
    // Baum-Faeller
    // =====================================================================================

    private static final List<BlockPos> treeLogs = new ArrayList<>();
    private static BlockPos treeOrigin;
    private static int treeStage;          // 0 nichts, 1 faellen, 2 unter den Stamm gehen, 3 einsammeln
    private static boolean treeStepped;
    private static int treeIdle;

    /** Vom MultiPlayerGameModeMixin, bevor ein Block abgebaut wird (er ist noch da). */
    public static void onBreak(BlockPos pos, BlockState state) {
        if (!tree || treeStage != 0 || !state.is(BlockTags.LOGS)) return;
        if (pos.equals(dig)) return; // das waren wir selbst (Nuker usw.)
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || otherBot()) return;
        List<BlockPos> logs = connectedLogs(mc.level, pos);
        if (logs.isEmpty()) return;
        if (treeOnlyNatural && !natural(mc.level, pos, logs)) return; // Holzhaus? Lieber nicht.
        treeLogs.clear();
        treeLogs.addAll(logs);
        treeOrigin = pos.immutable();
        treeStage = 1;
        treeStepped = false;
        treeIdle = 0;
    }

    /** Alle Staemme, die mit diesem verbunden sind (auch schraeg), ohne ihn selbst. */
    private static List<BlockPos> connectedLogs(Level level, BlockPos start) {
        List<BlockPos> out = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        seen.add(start);
        todo.add(start);
        while (!todo.isEmpty() && out.size() < 256) {
            BlockPos cur = todo.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos n = cur.offset(dx, dy, dz);
                        if (seen.contains(n)) continue;
                        seen.add(n);
                        if (Math.abs(n.getX() - start.getX()) > 8 || Math.abs(n.getZ() - start.getZ()) > 8) continue;
                        if (n.getY() < start.getY() - 1 || n.getY() > start.getY() + 40) continue;
                        if (!level.getBlockState(n).is(BlockTags.LOGS)) continue;
                        out.add(n);
                        todo.add(n);
                    }
                }
            }
        }
        return out;
    }

    /** Ein echter Baum hat natuerliche (nicht gesetzte) Blaetter am Stamm. */
    private static boolean natural(Level level, BlockPos start, List<BlockPos> logs) {
        List<BlockPos> all = new ArrayList<>(logs);
        all.add(start);
        for (BlockPos l : all) {
            for (Direction d : Direction.values()) {
                BlockState s = level.getBlockState(l.relative(d));
                if (s.is(BlockTags.LEAVES) && s.hasProperty(BlockStateProperties.PERSISTENT)
                        && !s.getValue(BlockStateProperties.PERSISTENT)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void treeTick(Minecraft mc, LocalPlayer p) {
        if (!tree) {
            if (treeStage != 0) {
                if (owner == TREE && dig != null) stopDig(mc, p);
                if (treeStage == 2 || treeStage == 3) {
                    Pickup.stop(mc);
                    Walker.stop(mc);
                }
                treeLogs.clear();
                treeStage = 0;
            }
            return;
        }
        if (treeStage == 0) return;
        Level level = mc.level;
        treeLogs.removeIf(pos -> !level.getBlockState(pos).is(BlockTags.LOGS));

        if (treeStage == 2) { // unter den Stamm gehen, um hoehere Staemme zu erreichen
            String r = Walker.tick(mc, level, p);
            if (r == null && ++treeIdle < 20 * 15) return;
            Walker.stop(mc);
            treeStage = 1;
        }
        if (treeStage == 1) {
            if (owner == TREE && dig != null) {
                if (!inReach(p, dig)) stopDig(mc, p);
                else if (!dig(mc, p, dig, TREE, treeTool)) return;
            }
            Vec3 eye = p.getEyePosition();
            BlockPos next = null;
            double best = Double.MAX_VALUE;
            for (BlockPos pos : treeLogs) {
                if (!inReach(p, pos)) continue;
                double d = eye.distanceToSqr(Vec3.atCenterOf(pos));
                if (d < best) {
                    best = d;
                    next = pos;
                }
            }
            if (next != null) {
                dig(mc, p, next, TREE, treeTool);
                return;
            }
            if (!treeLogs.isEmpty() && treeStep && !treeStepped && standable(level, treeOrigin)) {
                treeStepped = true;
                treeIdle = 0;
                Walker.startDigExact(treeOrigin.getX(), treeOrigin.getY(), treeOrigin.getZ());
                treeStage = 2;
                return;
            }
            // fertig (oder der Rest ist zu hoch)
            restoreTool(p);
            if (!treeLogs.isEmpty()) {
                p.sendSystemMessage(Lang.literal("§e1912: " + Lang.t("Baum-Fäller: ") + treeLogs.size()
                        + Lang.t(" Stämme waren zu hoch")));
            }
            treeLogs.clear();
            if (treeCollect) {
                Pickup.begin();
                treeStage = 3;
            } else {
                plantSapling(mc, p);
                treeStage = 0;
            }
            return;
        }
        if (treeStage == 3) {
            Pickup.Want w = new Pickup.Want();
            w.radius = 10;
            if (Pickup.collect(mc, level, p, w)) return;
            plantSapling(mc, p);
            treeStage = 0;
        }
    }

    private static boolean standable(Level level, BlockPos pos) {
        return level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                && !level.getBlockState(pos.below()).isAir();
    }

    private static void plantSapling(Minecraft mc, LocalPlayer p) {
        if (!treePlant || treeOrigin == null) return;
        Level level = mc.level;
        BlockPos below = treeOrigin.below();
        if (!level.getBlockState(treeOrigin).isAir() || !level.getBlockState(below).is(BlockTags.DIRT)) return;
        if (!inReach(p, below)) return;
        int slot = hotbarSlot(p, st -> !st.isEmpty() && (itemId(st).endsWith("_sapling") || itemId(st).endsWith("_propagule")));
        if (slot < 0) return;
        plantOn(mc, p, below, slot);
    }

    // =====================================================================================
    // Auto Light
    // =====================================================================================

    private static int lightTimer;
    private static boolean lightWarned;

    private static boolean isTorch(ItemStack st) {
        if (st.isEmpty()) return false;
        String i = itemId(st);
        return i.equals("torch") || i.equals("soul_torch") || i.equals("copper_torch");
    }

    private static void lightTick(Minecraft mc, LocalPlayer p) {
        if (!autoLight) {
            lightWarned = false;
            return;
        }
        if (lightTimer > 0) {
            lightTimer--;
            return;
        }
        int slot = hotbarSlot(p, WorldMods::isTorch);
        if (slot < 0) {
            if (!lightWarned) {
                lightWarned = true;
                Keybinds.message(Lang.t("Auto Light: keine Fackeln in der Hotbar"), "");
            }
            return;
        }
        lightWarned = false;
        Level level = mc.level;
        BlockPos c = p.blockPosition();
        int r = Math.max(1, lightRadius);
        Vec3 eye = p.getEyePosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                for (int y = -2; y <= 2; y++) {
                    BlockPos pos = c.offset(x, y, z);
                    // Monster koennen hier entstehen: Luft (2 hoch) auf festem Boden, kein Blocklicht
                    if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()) continue;
                    BlockPos floor = pos.below();
                    BlockState fs = level.getBlockState(floor);
                    if (!fs.isFaceSturdy(level, floor, Direction.UP) || fs.is(Blocks.BEDROCK)) continue;
                    if (level.getBrightness(LightLayer.BLOCK, pos) > Math.max(0, lightLevel)) continue;
                    if (!lightOutside && level.getBrightness(LightLayer.SKY, pos) > 7) continue;
                    if (!inReach(p, floor)) continue;
                    double d = eye.distanceToSqr(Vec3.atCenterOf(pos));
                    if (d < bestD) {
                        bestD = d;
                        best = floor;
                    }
                }
            }
        }
        if (best == null) return;
        plantOn(mc, p, best, slot); // Fackel oben auf den Boden
        lightTimer = Math.max(1, lightDelay); // das Licht muss sich erst ausbreiten
    }

    // =====================================================================================
    // Bonemeal Aura
    // =====================================================================================

    private static int bmTimer;

    private static boolean cropLike(Block b) {
        if (b instanceof CropBlock) return true;
        String i = id(b);
        return i.endsWith("_sapling") || i.endsWith("_propagule") || i.equals("melon_stem") || i.equals("pumpkin_stem")
                || i.equals("sweet_berry_bush") || i.equals("cocoa") || i.equals("pitcher_crop");
    }

    private static void bonemealTick(Minecraft mc, LocalPlayer p) {
        if (!bonemeal) return;
        if (bmTimer > 0) {
            bmTimer--;
            return;
        }
        int slot = hotbarSlot(p, st -> !st.isEmpty() && itemId(st).equals("bone_meal"));
        if (slot < 0) return;
        Level level = mc.level;
        BlockPos c = p.blockPosition();
        int r = Math.max(1, bmRadius);
        Vec3 eye = p.getEyePosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                for (int y = -2; y <= 3; y++) {
                    BlockPos pos = c.offset(x, y, z);
                    BlockState s = level.getBlockState(pos);
                    if (!(s.getBlock() instanceof BonemealableBlock bb)) continue;
                    if (bmOnlyCrops && !cropLike(s.getBlock())) continue;
                    if (!bb.isValidBonemealTarget(level, pos, s, net.minecraft.world.level.block.BonemealSource.INTERACTION)
                    || !inReach(p, pos)) continue;
                    double d = eye.distanceToSqr(Vec3.atCenterOf(pos));
                    if (d < bestD) {
                        bestD = d;
                        best = pos;
                    }
                }
            }
        }
        if (best == null) return;
        Vec3 hit = Vec3.atCenterOf(best);
        Combat.sendRotation(mc, p, Combat.rotationTo(p, hit));
        var inv = p.getInventory();
        int prev = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, best, false));
        TestClient.swingArm(p, InteractionHand.MAIN_HAND);
        inv.setSelectedSlot(prev);
        bmTimer = Math.max(0, bmDelay);
    }

    // =====================================================================================
    // Tier-Automatik
    // =====================================================================================

    /** Welches Tier wann zuletzt dran war (Tick) - das Spiel verraet nicht, ob es schon verliebt ist. */
    private static final Map<Integer, Integer> anDone = new HashMap<>();
    private static int anNow;
    private static int anTimer;

    private static void animalTick(Minecraft mc, LocalPlayer p) {
        anNow++;
        if (!animals) return;
        if (anTimer > 0) {
            anTimer--;
            return;
        }
        if (anNow % 200 == 0) anDone.values().removeIf(t -> anNow - t > 6000);
        double r = p.entityInteractionRange();
        Vec3 eye = p.getEyePosition();
        for (Entity e : mc.level.getEntities(p, p.getBoundingBox().inflate(r + 1.0))) {
            if (!(e instanceof Animal a) || !a.isAlive()) continue;
            if (Combat.distance(eye, a.getBoundingBox()) > r) continue;
            Integer last = anDone.get(a.getId());
            if (anShear && a instanceof Shearable sh && sh.readyForShearing()
                    && (last == null || anNow - last > 40)) {
                int slot = hotbarSlot(p, st -> !st.isEmpty() && itemId(st).equals("shears"));
                if (slot >= 0) {
                    interact(mc, p, a, slot);
                    anDone.put(a.getId(), anNow);
                    anTimer = 4;
                    return;
                }
            }
            // vermehren: erwachsen und seit 5 Minuten nicht gefuettert (so lange kann es eh nicht)
            if (anBreed && !a.isBaby() && (last == null || anNow - last > 6000)) {
                int slot = hotbarSlot(p, a::isFood);
                if (slot >= 0) {
                    interact(mc, p, a, slot);
                    anDone.put(a.getId(), anNow);
                    anTimer = 4;
                    return;
                }
            }
        }
    }

    private static void interact(Minecraft mc, LocalPlayer p, Entity e, int slot) {
        Vec3 c = e.getBoundingBox().getCenter();
        Combat.sendRotation(mc, p, Combat.rotationTo(p, c));
        var inv = p.getInventory();
        int prev = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        mc.gameMode.interact(p, e, new EntityHitResult(e, c), InteractionHand.MAIN_HAND);
        TestClient.swingArm(p, InteractionHand.MAIN_HAND);
        inv.setSelectedSlot(prev);
    }

    // =====================================================================================
    // Villager Roller
    // =====================================================================================

    private static int rollStage;          // 0 aus, 1 auf Beruf warten, 2 Handel oeffnen, 3 Angebote lesen,
    private static int rollTicks;          // 4 Pult abbauen, 5 auf Berufsverlust warten, 6 Pult setzen
    private static int rollTries;
    private static Villager rollVillager;
    private static BlockPos rollLectern;

    private static boolean rollFail(Minecraft mc, LocalPlayer p, String why) {
        roller = false;
        if (owner == ROLLER && dig != null) stopDig(mc, p);
        rollStage = 0;
        Keybinds.message(Lang.t("Villager Roller: ") + Lang.t(why), "");
        return false;
    }

    private static boolean hasJob(Villager v, net.minecraft.resources.ResourceKey<VillagerProfession> job) {
        return v.getVillagerData().profession().is(job);
    }

    /** true = der Roller arbeitet gerade (dann macht der Rest von WorldMods nichts). */
    private static boolean rollerTick(Minecraft mc, LocalPlayer p) {
        if (!roller) {
            if (rollStage != 0) {
                if (owner == ROLLER && dig != null) stopDig(mc, p);
                rollStage = 0;
            }
            return false;
        }
        Level level = mc.level;
        if (rollStage == 0) {
            rollVillager = null;
            rollLectern = null;
            double best = 6 * 6;
            for (Entity e : level.getEntities(p, p.getBoundingBox().inflate(6))) {
                if (e instanceof Villager v && !v.isBaby() && p.distanceToSqr(v) < best) {
                    best = p.distanceToSqr(v);
                    rollVillager = v;
                }
            }
            BlockPos c = p.blockPosition();
            double bestL = Double.MAX_VALUE;
            for (int x = -5; x <= 5; x++) {
                for (int y = -3; y <= 3; y++) {
                    for (int z = -5; z <= 5; z++) {
                        BlockPos pos = c.offset(x, y, z);
                        if (!id(level.getBlockState(pos).getBlock()).equals("lectern") || !inReach(p, pos)) continue;
                        double d = p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos));
                        if (d < bestL) {
                            bestL = d;
                            rollLectern = pos.immutable();
                        }
                    }
                }
            }
            if (rollVillager == null || rollLectern == null) {
                return rollFail(mc, p, "stell dich neben einen Dorfbewohner und ein Lesepult");
            }
            rollStage = 1;
            rollTicks = 0;
            rollTries = 0;
        }
        if (!rollVillager.isAlive() || rollVillager.isRemoved()) return rollFail(mc, p, "der Dorfbewohner ist weg");
        rollTicks++;
        Screen screen = mc.gui.screen();
        switch (rollStage) {
            case 1 -> { // warten, bis er Bibliothekar ist
                if (hasJob(rollVillager, VillagerProfession.LIBRARIAN)) {
                    rollStage = 2;
                    rollTicks = 0;
                } else if (rollTicks > 20 * 30) {
                    return rollFail(mc, p, "er nimmt das Lesepult nicht (steht es nah genug?)");
                }
            }
            case 2 -> { // Handel oeffnen
                if (screen instanceof MerchantScreen) {
                    rollStage = 3;
                    rollTicks = 0;
                } else if (screen == null && rollTicks % 20 == 1) {
                    interact(mc, p, rollVillager, p.getInventory().getSelectedSlot());
                } else if (rollTicks > 20 * 6) {
                    return rollFail(mc, p, "der Handel geht nicht auf");
                }
            }
            case 3 -> { // Angebote lesen
                if (!(screen instanceof MerchantScreen ms)) {
                    rollStage = 2;
                    rollTicks = 0;
                    return true;
                }
                var offers = ms.getMenu().getOffers();
                if (offers.isEmpty()) {
                    if (rollTicks > 40) return rollFail(mc, p, "keine Angebote angekommen");
                    return true;
                }
                for (MerchantOffer o : offers) {
                    String found = offerMatch(o);
                    if (found != null) {
                        roller = false;
                        rollStage = 0;
                        Keybinds.message(Lang.t("Gefunden: ") + found, "");
                        p.sendSystemMessage(Lang.literal("§a1912: " + Lang.t("Villager Roller: gefunden nach ")
                                + (rollTries + 1) + Lang.t(" Versuchen: ") + found));
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 1.0f, 0.25f));
                        return false;
                    }
                }
                rollTries++;
                p.closeContainer();
                rollStage = 4;
                rollTicks = 0;
            }
            case 4 -> { // Lesepult abbauen
                if (screen != null) return true;
                if (!inReach(p, rollLectern)) return rollFail(mc, p, "das Lesepult ist zu weit weg");
                if (dig(mc, p, rollLectern, ROLLER, true)) {
                    restoreTool(p);
                    rollStage = 5;
                    rollTicks = 0;
                }
            }
            case 5 -> { // warten, bis er den Beruf verliert
                if (hasJob(rollVillager, VillagerProfession.NONE)) {
                    rollStage = 6;
                    rollTicks = 0;
                } else if (rollTicks > 20 * 20) {
                    return rollFail(mc, p, "er behält seinen Beruf (hat schon gehandelt oder hat ein anderes Pult)");
                }
            }
            default -> { // Lesepult wieder hinstellen
                if (id(level.getBlockState(rollLectern).getBlock()).equals("lectern")) {
                    rollStage = 1;
                    rollTicks = 0;
                    return true;
                }
                int slot = hotbarSlot(p, st -> !st.isEmpty() && itemId(st).equals("lectern"));
                if (slot < 0) {
                    // das abgebaute Pult liegt vielleicht noch am Boden: kurz warten
                    if (rollTicks > 20 * 4) return rollFail(mc, p, "kein Lesepult in der Hotbar");
                    return true;
                }
                if (level.getBlockState(rollLectern).canBeReplaced() && rollTicks % 5 == 1) {
                    CombatMods.placeBlock(mc, p, rollLectern, slot);
                }
                if (rollTicks > 20 * 5) return rollFail(mc, p, "das Lesepult lässt sich nicht hinstellen");
            }
        }
        return true;
    }

    /** Passt das Angebot (Buch mit gewuenschter Verzauberung, nicht zu teuer)? Text fuer die Meldung oder null. */
    private static String offerMatch(MerchantOffer o) {
        ItemStack res = o.getResult();
        if (res.isEmpty() || !itemId(res).equals("enchanted_book")) return null;
        ItemEnchantments ench = res.get(DataComponents.STORED_ENCHANTMENTS);
        if (ench == null) return null;
        int price = o.getCostA().getCount();
        if (price > rollMaxPrice) return null;
        for (var en : ench.entrySet()) {
            Holder<Enchantment> h = en.getKey();
            int lvl = en.getIntValue();
            String key = h.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
            String name = h.value().description().getString();
            if (!wished(key, name)) continue;
            if (rollMaxLevel && lvl < h.value().getMaxLevel()) continue;
            return name + " " + lvl + " (" + price + " " + Lang.t("Smaragde") + ")";
        }
        return null;
    }

    private static boolean wished(String key, String name) {
        String k = key.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        String n = name.toLowerCase(java.util.Locale.ROOT);
        for (String w : rollWish.split(",")) {
            String t = w.trim().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
            if (t.isEmpty()) continue;
            if (k.equals(t) || n.equals(t) || k.contains(t) || n.contains(t)) return true;
        }
        return false;
    }

    // =====================================================================================
    // Auto Smelt
    // =====================================================================================

    private static final Set<String> ORES = Set.of("raw_iron", "raw_gold", "raw_copper", "iron_ore", "gold_ore",
            "copper_ore", "deepslate_iron_ore", "deepslate_gold_ore", "deepslate_copper_ore", "nether_gold_ore",
            "ancient_debris");
    private static final Set<String> FOOD = Set.of("beef", "porkchop", "chicken", "mutton", "rabbit", "cod",
            "salmon", "potato", "kelp");
    private static final Set<String> OTHER = Set.of("sand", "red_sand", "cobblestone", "cobbled_deepslate",
            "clay_ball", "clay", "netherrack", "cactus", "wet_sponge", "stone");
    private static final Set<String> COAL = Set.of("coal", "charcoal", "coal_block", "blaze_rod", "dried_kelp_block");

    private static int smeltMenu = -1;
    private static int smeltWait;
    private static int smeltDone;

    /** kind: 0 Ofen, 1 Schmelzofen (nur Erze), 2 Raeucherofen (nur Essen). */
    private static boolean smeltable(ItemStack st, int kind) {
        if (st.isEmpty()) return false;
        String i = itemId(st);
        if (kind == 1) return ORES.contains(i);
        if (kind == 2) return FOOD.contains(i);
        return smeltOres && ORES.contains(i) || smeltFood && FOOD.contains(i) || smeltOther && OTHER.contains(i);
    }

    private static boolean fuel(Minecraft mc, ItemStack st) {
        if (st.isEmpty()) return false;
        String i = itemId(st);
        if (COAL.contains(i)) return true;
        if (smeltOnlyCoal || st.isDamageableItem() || i.contains("bucket")) return false;
        // Holzstaemme werden lieber zu Holzkohle (die schiebt das Spiel in den oberen Platz)
        if (i.endsWith("_log") || i.endsWith("_wood") || i.endsWith("_stem") || i.endsWith("_hyphae")) return false;
        return st.has(net.minecraft.core.component.DataComponents.COOKING_FUEL);
    }

    private static void smeltTick(Minecraft mc, LocalPlayer p) {
        Screen screen = mc.gui.screen();
        if (!smelt || !(screen instanceof AbstractContainerScreen<?> acs)
                || !(acs.getMenu() instanceof AbstractFurnaceMenu menu)) {
            smeltMenu = -1;
            return;
        }
        if (menu.containerId != smeltMenu) {
            smeltMenu = menu.containerId;
            smeltWait = 3 + smeltDelay; // erst warten, bis der Inhalt angekommen ist
            smeltDone = 0;
        }
        if (smeltWait > 0) {
            smeltWait--;
            return;
        }
        if (!menu.getCarried().isEmpty() || menu.slots.size() < 3) return;
        int kind = menu instanceof BlastFurnaceMenu ? 1 : menu instanceof SmokerMenu ? 2 : 0;
        Slot in = menu.slots.get(AbstractFurnaceMenu.INGREDIENT_SLOT);
        Slot fuelSlot = menu.slots.get(AbstractFurnaceMenu.FUEL_SLOT);
        Slot out = menu.slots.get(AbstractFurnaceMenu.RESULT_SLOT);
        // 1) Fertiges herausnehmen
        if (out.hasItem() && hasRoom(p, out.getItem())) {
            smeltClick(mc, p, menu, out);
            return;
        }
        // 2) Brennstoff nachlegen
        ItemStack f = fuelSlot.getItem();
        if (f.isEmpty() || f.getCount() < f.getMaxStackSize()) {
            for (Slot s : menu.slots) {
                if (!(s.container instanceof Inventory) || !s.hasItem() || !fuel(mc, s.getItem())) continue;
                if (!f.isEmpty() && !ItemStack.isSameItemSameComponents(s.getItem(), f)) continue;
                smeltClick(mc, p, menu, s);
                return;
            }
        }
        // 3) Zutaten nachlegen
        ItemStack i = in.getItem();
        if (i.isEmpty() || i.getCount() < i.getMaxStackSize()) {
            for (Slot s : menu.slots) {
                if (!(s.container instanceof Inventory) || !s.hasItem() || !smeltable(s.getItem(), kind)) continue;
                if (!i.isEmpty() && !ItemStack.isSameItemSameComponents(s.getItem(), i)) continue;
                smeltClick(mc, p, menu, s);
                return;
            }
        }
        if (smeltClose && smeltDone > 0) {
            smeltDone = 0;
            p.closeContainer();
        }
    }

    private static void smeltClick(Minecraft mc, LocalPlayer p, AbstractContainerMenu menu, Slot s) {
        mc.gameMode.handleContainerInput(menu.containerId, s.index, 0, ContainerInput.QUICK_MOVE, p);
        smeltDone++;
        smeltWait = Math.max(0, smeltDelay);
    }

    // =====================================================================================
    // Auto Sign
    // =====================================================================================

    private static Screen signDone;

    private static void signTick(Minecraft mc, LocalPlayer p) {
        Screen screen = mc.gui.screen();
        if (!autoSign || !(screen instanceof AbstractSignEditScreen) || screen == signDone) return;
        signDone = screen;
        String[] lines = ((de.test.mixin.SignEditAccessor) screen).test$messages();
        if (lines == null || lines.length < 4) return;
        if (signOnlyEmpty) {
            for (String l : lines) {
                if (l != null && !l.isEmpty()) return; // schon beschrieben: selbst bearbeiten lassen
            }
        }
        String[] want = {sign1, sign2, sign3, sign4};
        boolean any = false;
        for (String w : want) any |= w != null && !w.isEmpty();
        if (!any) return; // nichts eingestellt
        for (int i = 0; i < 4; i++) lines[i] = want[i] == null ? "" : want[i];
        screen.onClose(); // beim Schliessen geht der Text an den Server
    }

    // =====================================================================================
    // Einstellungen
    // =====================================================================================

    /** Gemeinsame Zeilen „Pause bei Fremden“ fuer Nuker, Auto Farm und Baum-Faeller. */
    private static void strangerRows(ModuleScreen f, java.util.function.BooleanSupplier get,
            java.util.function.Consumer<Boolean> set) {
        f.section("Fremde Spieler");
        f.toggle("Pause, wenn ein Spieler in der Nähe ist, der kein Freund ist", get, set, false);
        f.slider("Abstand (Blöcke)", 8, 1024, () -> strangerRange, v -> strangerRange = v, 32);
        f.note("Freunde (Menü → Freunde) zählen nicht. Der Abstand gilt für Nuker, Auto Farm und Baum-Fäller "
                + "zusammen.");
    }

    // =====================================================================================
    // Holz entrinden: Staemme aus den Kisten nehmen, mit der Axt entrinden, zurueck in die Kisten
    // =====================================================================================

    private enum SP { NEXT, TO_HOME, WORK, COLLECT, TO_CHEST, IN_CHEST }

    private static SP sp = SP.NEXT;
    private static boolean sDeposit;          // TO_CHEST/IN_CHEST: einlagern statt herausnehmen
    private static boolean sFinish;           // aufhoeren: erst alles zurueck in die Kisten, dann aus
    private static String sFinishMsg = "";
    private static BlockPos sHome;            // Arbeitsplatz (wo er eingeschaltet wurde)
    private static String sDim = "";
    private static BlockPos sChest;           // Kiste, zu der er gerade geht bzw. die offen ist
    private static BlockPos sSource;          // aus dieser Kiste hat er zuletzt Holz genommen
    private static final Set<Long> sDone = new HashSet<>();   // kein Holz mehr drin (oder nicht erreichbar)
    private static final Set<Long> sFull = new HashSet<>();   // beim Einlagern voll
    private static int sMenu = -1;
    private static int sWait;
    private static int sOpenWait;
    private static int sOpenTries;
    private static long sSince;
    private static int sTook;
    private static BlockPos sSpot;            // hier stellt er die Staemme ab
    private static final Set<Long> sBadSpots = new HashSet<>();
    private static int sStep;                 // 0 abstellen, 1 entrinden, 2 abbauen, 10/11 auf den Server warten
    private static int sStepTicks;
    private static int sTries;
    private static int sOutBefore = -1;       // entrindetes Holz im Inventar beim letzten Pruefen
    private static int sCycles;               // seitdem abgebaute Staemme (kommt wirklich etwas an?)
    private static int sLastSlot = -1;        // letzter Klick in der Kiste: hat er etwas bewegt?
    private static int sLastCount;
    private static int sSame;
    private static int sCollectTicks;
    private static int sForeign;
    private static long sTotal;               // seit dem Einschalten entrindet
    private static int sRound;                // in dieser Runde
    private static int sRounds;
    private static int sSelected = -1;        // ausgewaehlter Hotbar-Platz beim Einschalten
    private static int sStatusTicks;
    private static String sState = "";
    private static final Pickup.Want S_WANT = new Pickup.Want();

    /** Die entrindete Sorte zu einem Item (z.B. Eichenstamm: entrindeter Eichenstamm), sonst null. */
    static net.minecraft.world.item.Item strippedOf(net.minecraft.world.item.Item it) {
        net.minecraft.resources.Identifier id = BuiltInRegistries.ITEM.getKey(it);
        if (id == null || id.getPath().startsWith("stripped_")) return null;
        net.minecraft.resources.Identifier sid =
                net.minecraft.resources.Identifier.fromNamespaceAndPath(id.getNamespace(), "stripped_" + id.getPath());
        if (!BuiltInRegistries.ITEM.containsKey(sid)) return null;
        net.minecraft.world.item.Item out = BuiltInRegistries.ITEM.getValue(sid);
        return out == net.minecraft.world.item.Items.AIR ? null : out;
    }

    /** Holz zum Entrinden (Stamm, Holz, Stiel, Bambusblock) einer der gewaehlten Sorten (leere Liste = alle)? */
    static boolean strippable(ItemStack st) {
        if (st == null || st.isEmpty() || !(st.getItem() instanceof net.minecraft.world.item.BlockItem)) return false;
        if (!stripItems.isEmpty() && !stripItems.contains(st.getItem())) return false;
        return strippedOf(st.getItem()) != null;
    }

    /** Entrindetes Holz einer der gewaehlten Sorten: das kommt zurueck in die Kisten. */
    static boolean stripOutput(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        net.minecraft.resources.Identifier id = BuiltInRegistries.ITEM.getKey(st.getItem());
        if (id == null || !id.getPath().startsWith("stripped_")) return false;
        net.minecraft.resources.Identifier base =
                net.minecraft.resources.Identifier.fromNamespaceAndPath(id.getNamespace(), id.getPath().substring(9));
        if (!BuiltInRegistries.ITEM.containsKey(base)) return false;
        return stripItems.isEmpty() || stripItems.contains(BuiltInRegistries.ITEM.getValue(base));
    }

    private static boolean strippedBlock(BlockState st) {
        return BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath().startsWith("stripped_");
    }

    private static boolean strippableBlock(BlockState st) {
        return strippable(new ItemStack(st.getBlock().asItem()));
    }

    private static int countInv(LocalPlayer p, java.util.function.Predicate<ItemStack> f) {
        var inv = p.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (f.test(st)) n += st.getCount();
        }
        return n;
    }

    private static boolean isAxe(ItemStack st) {
        return !st.isEmpty() && st.is(net.minecraft.tags.ItemTags.AXES);
    }

    private static boolean usableAxe(ItemStack st) {
        return isAxe(st) && !TestClient.worn(st);
    }

    private static boolean hasAxe(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            if (usableAxe(inv.getItem(i))) return true;
        }
        return false;
    }

    /** Hotbar-Platz, den er belegen darf: frei, sonst etwas Unwichtiges (nie die Axt avoid). -1 = keiner. */
    private static int spareSlot(LocalPlayer p, int avoid) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (i != avoid && inv.getItem(i).isEmpty()) return i;
        }
        for (int i = 8; i >= 0; i--) {
            if (i == avoid) continue;
            ItemStack st = inv.getItem(i);
            if (stripOutput(st)) return i; // entrindetes Holz darf ins Inventar
        }
        for (int i = 8; i >= 0; i--) {
            if (i == avoid) continue;
            ItemStack st = inv.getItem(i);
            boolean needed = st.isDamageableItem() || st.get(DataComponents.FOOD) != null
                    || st.is(net.minecraft.world.item.Items.TORCH) || strippable(st);
            if (!needed) return i;
        }
        return -1;
    }

    /** Beste brauchbare Axt in der Hotbar; liegt nur im Inventar eine, holt er sie (-2). -1 = keine. */
    private static int axeSlot(LocalPlayer p) {
        var inv = p.getInventory();
        BlockState log = Blocks.OAK_LOG.defaultBlockState();
        int best = -1;
        float bestSpeed = 0f;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (!usableAxe(st)) continue;
            float sp = st.getDestroySpeed(log);
            if (best < 0 || sp > bestSpeed) {
                best = i;
                bestSpeed = sp;
            }
        }
        if (best >= 0) return best;
        for (int i = 9; i < 36; i++) {
            if (!usableAxe(inv.getItem(i))) continue;
            int to = spareSlot(p, -1);
            if (to < 0) to = inv.getSelectedSlot();
            PlayerMods.click(p, i, to, "SWAP");
            return -2;
        }
        return -1;
    }

    /**
     * Hotbar-Platz mit Holz zum Entrinden; liegt keins in der Hotbar, holt er eins (-2). -1 = keins mehr, -3 = Holz
     * da, aber kein Platz in der Hotbar.
     */
    private static int logSlot(LocalPlayer p, int axe) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (strippable(inv.getItem(i))) return i;
        }
        for (int i = 9; i < 36; i++) {
            if (!strippable(inv.getItem(i))) continue;
            int to = spareSlot(p, axe);
            if (to < 0) return -3; // Holz da, aber kein Platz in der Hotbar
            PlayerMods.click(p, i, to, "SWAP");
            return -2;
        }
        return -1;
    }

    private static boolean isStorageBlock(Block b) {
        return b instanceof net.minecraft.world.level.block.ChestBlock
                || b instanceof net.minecraft.world.level.block.BarrelBlock;
    }

    /** Kennung einer Kiste: bei Doppelkisten fuer beide Haelften dieselbe. */
    private static long chestKey(Level level, BlockPos q) {
        BlockState st = level.getBlockState(q);
        if (st.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && st.hasProperty(net.minecraft.world.level.block.ChestBlock.TYPE)
                && st.getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                        != net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
            long other = q.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(st)).asLong();
            return Math.min(q.asLong(), other);
        }
        return q.asLong();
    }

    /** Alle Kisten und Faesser im Umkreis des Arbeitsplatzes (Doppelkisten einmal), die aufgehen. */
    private static List<BlockPos> chests(Level level) {
        List<BlockPos> out = new ArrayList<>();
        if (sHome == null) return out;
        int r = Math.max(4, Math.min(64, stripRange));
        Set<Long> seen = new HashSet<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    m.set(sHome.getX() + dx, sHome.getY() + dy, sHome.getZ() + dz);
                    BlockState st = level.getBlockState(m);
                    if (!isStorageBlock(st.getBlock())) continue;
                    // eine Kiste mit festem Block darueber geht nicht auf (Faesser schon)
                    if (st.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                            && level.getBlockState(m.above()).isSolidRender()) {
                        continue;
                    }
                    if (seen.add(chestKey(level, m))) out.add(m.immutable());
                }
            }
        }
        return out;
    }

    /** Naechste Kiste: zum Herausnehmen eine, die noch nicht fertig ist; zum Einlagern eine, die nicht voll ist. */
    private static BlockPos nearestChest(Level level, LocalPlayer p, boolean deposit) {
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos c : chests(level)) {
            long k = chestKey(level, c);
            if (deposit ? sFull.contains(k) : sDone.contains(k)) continue;
            double d = p.distanceToSqr(Vec3.atCenterOf(c));
            if (d < bd) {
                bd = d;
                best = c;
            }
        }
        return best;
    }

    /** Die gewaehlten Holzsorten als Bloecke (fuer die Beschriftung). */
    private static Set<Block> stripBlocks() {
        Set<Block> out = new LinkedHashSet<>();
        for (net.minecraft.world.item.Item it : stripItems) {
            if (it instanceof net.minecraft.world.item.BlockItem bi) out.add(bi.getBlock());
        }
        return out;
    }

    /** Freier Platz neben dem Spieler zum Abstellen: Luft, darunter fest, nicht auf einer Kiste, kein Wesen drin. */
    private static boolean spotOk(Level level, LocalPlayer p, BlockPos q) {
        BlockState st = level.getBlockState(q);
        if (!st.isAir() && !(st.canBeReplaced() && st.getFluidState().isEmpty())) return false;
        if (!st.getFluidState().isEmpty()) return false;
        BlockPos below = q.below();
        BlockState b = level.getBlockState(below);
        if (!b.isFaceSturdy(level, below, Direction.UP) || isStorageBlock(b.getBlock())) return false;
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(q);
        if (box.intersects(p.getBoundingBox())) return false;
        if (!level.getEntities(p, box, e -> !(e instanceof net.minecraft.world.entity.item.ItemEntity)
                && !e.isSpectator()).isEmpty()) {
            return false;
        }
        return p.getEyePosition().distanceToSqr(Vec3.atCenterOf(q)) <= 4.0 * 4.0;
    }

    private static BlockPos findSpot(Level level, LocalPlayer p) {
        BlockPos feet = BlockPos.containing(p.getX(), p.getY() + 0.01, p.getZ());
        Direction look = p.getDirection();
        Direction[] dirs = {look, look.getClockWise(), look.getCounterClockWise(), look.getOpposite()};
        for (int dy = 0; dy <= 1; dy++) {
            for (Direction d : dirs) {
                BlockPos q = feet.relative(d).above(dy);
                if (!sBadSpots.contains(q.asLong()) && spotOk(level, p, q)) return q;
            }
        }
        return null;
    }

    private static void stripSay(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Lang.literal("1912: " + Lang.t(text)));
    }

    private static String num(String text, long... values) {
        String out = text;
        for (long v : values) {
            int i = out.indexOf('#');
            if (i < 0) break;
            out = out.substring(0, i) + v + out.substring(i + 1);
        }
        return out;
    }

    /** Menue und Taste: an/aus. */
    static void stripToggle() {
        Minecraft mc = Minecraft.getInstance();
        if (strip) {
            stripOff(mc, num(Lang.t("Holz entrinden aus (# Stämme entrindet)"), sTotal));
            return;
        }
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (p == null || level == null) return;
        // andere Bots aus: es kann immer nur einer den Spieler steuern
        KiesFarm.off(mc);
        DebrisMiner.stop(mc, null);
        TunnelMiner.stop(mc, null);
        TravelMods.followOff(mc, null);
        if (TestClient.areaActive) TestClient.stopArea(mc, null);
        TestClient.walking = false;
        if (!hasAxe(p)) {
            stripSay(mc, "Holz entrinden: Keine Axt im Inventar (fast kaputte nimmt er nicht)");
            return;
        }
        sHome = p.blockPosition();
        sBadSpots.clear();
        if (findSpot(level, p) == null) {
            stripSay(mc, "Holz entrinden: Kein freier Platz neben dir zum Abstellen der Stämme – stell dich auf "
                    + "einen freien Platz neben den Kisten");
            return;
        }
        strip = true;
        sDim = level.dimension().identifier().toString();
        sp = SP.NEXT;
        sFinish = false;
        sFinishMsg = "";
        sChest = null;
        sSource = null;
        sDone.clear();
        sFull.clear();
        sMenu = -1;
        sSpot = null;
        sStep = 0;
        sTries = 0;
        sOutBefore = -1;
        sCycles = 0;
        sTotal = 0;
        sRound = 0;
        sRounds = 0;
        sState = "";
        sSelected = p.getInventory().getSelectedSlot();
        Walker.noGrief = true; // bei den Kisten nichts abbauen und nichts setzen
        stripSay(mc, num(Lang.t("Holz entrinden an: # Kisten im Umkreis"), chests(level).size()));
    }

    /** Ausschalten (message null: ohne Meldung): Kiste zu, Tasten los, Hotbar-Platz wie vorher. */
    static void stripOff(Minecraft mc, String message) {
        if (!strip) return;
        strip = false;
        LocalPlayer p = mc.player;
        if (p != null) {
            if (mc.gameMode != null && mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
            if (mc.gui.screen() instanceof AbstractContainerScreen<?> acs && acs.getMenu() != p.inventoryMenu
                    && acs.getMenu().containerId == sMenu) {
                p.closeContainer();
            }
            if (sSelected >= 0 && sSelected < 9) p.getInventory().setSelectedSlot(sSelected);
        }
        if (sp == SP.COLLECT) Pickup.stop(mc);
        Walker.stop(mc);
        Walker.noGrief = false;
        mc.options.keyShift.setDown(false);
        mc.options.keyAttack.setDown(false);
        Look.releaseSneak();
        sp = SP.NEXT;
        sMenu = -1;
        sState = "";
        if (message != null) stripSay(mc, message);
    }

    /** Es geht nicht weiter: erst alles (auch nicht entrindetes Holz) zurueck in die Kisten, dann aus. */
    private static void stripFinish(Minecraft mc, String message) {
        if (!sFinish) stripSay(mc, message + " – " + Lang.t("legt alles zurück und hört auf"));
        sFinish = true;
        sFinishMsg = message;
        if (mc.gameMode != null && mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
        mc.options.keyShift.setDown(false);
        Look.releaseSneak();
        sp = SP.NEXT;
    }

    private static void stripStatus(Minecraft mc, String text) {
        sState = text;
        if (++sStatusTicks < 10) return;
        sStatusTicks = 0;
        TestClient.showLine(mc, Lang.t("Holz entrinden") + " · " + text + " · " + num(Lang.t("# fertig"), sTotal));
    }

    /** Fuer das Menue: was er gerade macht. */
    static String stripNote() {
        if (!strip) return Lang.t("Aus");
        return Lang.t("Läuft") + ": " + (sState.isEmpty() ? Lang.t("Bereit") : sState) + " · "
                + num(Lang.t("# Stämme entrindet"), sTotal) + " · " + num(Lang.t("Kisten fertig: #"), sDone.size());
    }

    /** Jeden Tick (vor den anderen Bots). */
    private static void stripTick(Minecraft mc, LocalPlayer p) {
        if (!strip) return;
        Level level = mc.level;
        // ein anderer Bot hat uebernommen: dann aus
        if (KiesFarm.enabled || DebrisMiner.isRunning() || TunnelMiner.isRunning() || TravelMods.follow
                || TestClient.areaActive || TestClient.walking) {
            stripOff(mc, "Holz entrinden aus – ein anderer Bot läuft");
            return;
        }
        if (!level.dimension().identifier().toString().equals(sDim) || sHome == null) {
            stripOff(mc, "Holz entrinden aus – du bist woanders");
            return;
        }
        Screen sc = mc.gui.screen();
        boolean ourMenu = sc instanceof AbstractContainerScreen<?> acs && acs.getMenu() != p.inventoryMenu
                && sp == SP.IN_CHEST;
        if (sc != null && !ourMenu && sp != SP.TO_CHEST) {
            // ein Menue ist offen (Inventar, Chat, 1912-Menue): kurz Pause
            if (Walker.isActive()) Walker.release(mc);
            mc.options.keyShift.setDown(false);
            mc.options.keyAttack.setDown(false);
            return;
        }
        switch (sp) {
            case NEXT -> stripNext(mc, p, level);
            case TO_HOME -> stripToHome(mc, p, level);
            case WORK -> stripWork(mc, p, level);
            case COLLECT -> stripCollect(mc, p, level);
            case TO_CHEST -> stripToChest(mc, p, level);
            case IN_CHEST -> stripInChest(mc, p, level);
        }
    }

    /** Was als Naechstes: Holz da = entrinden, entrindetes da = einlagern, sonst Holz aus der naechsten Kiste. */
    private static void stripNext(Minecraft mc, LocalPlayer p, Level level) {
        mc.options.keyShift.setDown(false);
        boolean logs = countInv(p, WorldMods::strippable) > 0;
        boolean out = countInv(p, WorldMods::stripOutput) > 0;
        if (logs && !sFinish) {
            sp = p.blockPosition().distManhattan(sHome) <= 1 && findSpot(level, p) != null ? SP.WORK : SP.TO_HOME;
            sSince = System.currentTimeMillis();
            sStep = 0;
            sSpot = null;
            sOutBefore = -1; // neue Runde: die Pruefung "kommt etwas an?" beginnt von vorne
            sCycles = 0;
            if (sp == SP.TO_HOME) Walker.startDigExact(sHome.getX(), sHome.getY(), sHome.getZ());
            return;
        }
        if (out || sFinish && logs) {
            BlockPos c = sSource != null && !sFull.contains(chestKey(level, sSource))
                    && isStorageBlock(level.getBlockState(sSource).getBlock()) ? sSource : nearestChest(level, p, true);
            if (c == null) {
                stripOff(mc, "Holz entrinden aus – in den Kisten ist kein Platz mehr");
                return;
            }
            if (sRound > 0) {
                sRounds++;
                stripSay(mc, num(Lang.t("Runde #: # Stämme entrindet – zurück in die Kiste"), sRounds, sRound));
                sRound = 0;
            }
            sDeposit = true;
            goChest(c);
            return;
        }
        if (sFinish) {
            stripOff(mc, sFinishMsg.isEmpty() ? null : num(Lang.t("Holz entrinden aus (# Stämme entrindet)"), sTotal));
            return;
        }
        BlockPos c = nearestChest(level, p, false);
        if (c == null) {
            stripOff(mc, num(Lang.t("Fertig: # Stämme entrindet – in den Kisten ist kein Holz zum Entrinden mehr"),
                    sTotal));
            return;
        }
        sDeposit = false;
        goChest(c);
    }

    private static void goChest(BlockPos c) {
        sChest = c;
        sp = SP.TO_CHEST;
        sSince = System.currentTimeMillis();
        sOpenWait = 0;
        sOpenTries = 0;
        sMenu = -1;
        Walker.start(c.getX(), c.getY(), c.getZ(), true);
    }

    private static void stripToHome(Minecraft mc, LocalPlayer p, Level level) {
        stripStatus(mc, Lang.t("Geht zum Arbeitsplatz"));
        if (p.blockPosition().equals(sHome) || p.blockPosition().distManhattan(sHome) <= 1 && findSpot(level, p) != null) {
            Walker.stop(mc);
            sp = SP.WORK;
            return;
        }
        if (!Walker.isActive()) Walker.startDigExact(sHome.getX(), sHome.getY(), sHome.getZ());
        String r;
        try {
            r = Walker.tick(mc, level, p);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Holz entrinden", e);
            r = "Fehler";
        }
        if (r != null) {
            Walker.stop(mc);
            if (findSpot(level, p) != null) {
                sp = SP.WORK;
            } else {
                stripFinish(mc, Lang.t("Kommt nicht zurück zum Arbeitsplatz"));
            }
        } else if (System.currentTimeMillis() - sSince > 60_000L) {
            Walker.stop(mc);
            stripFinish(mc, Lang.t("Kommt nicht zurück zum Arbeitsplatz"));
        }
    }

    /** Ein Stamm nach dem anderen: abstellen, entrinden (Rechtsklick mit der Axt), abbauen. Geduckt (Schild). */
    private static void stripWork(Minecraft mc, LocalPlayer p, Level level) {
        // geduckt: sonst blockt ein Schild in der zweiten Hand das Entrinden, und nichts oeffnet sich aus Versehen
        mc.options.keyShift.setDown(true);
        if (!p.isShiftKeyDown() || p.isUsingItem()) return; // erst ducken; isst gerade (Auto Eat): warten
        if (sWait > 0) {
            sWait--;
            return;
        }
        if (sSpot == null) {
            sSpot = findSpot(level, p);
            if (sSpot == null) {
                if (p.blockPosition().equals(sHome)) {
                    stripFinish(mc, Lang.t("Kein freier Platz mehr zum Abstellen der Stämme"));
                } else {
                    mc.options.keyShift.setDown(false);
                    sp = SP.TO_HOME;
                    sSince = System.currentTimeMillis();
                    Walker.startDigExact(sHome.getX(), sHome.getY(), sHome.getZ());
                }
                return;
            }
            sStep = 0;
            sTries = 0;
        }
        BlockState at = level.getBlockState(sSpot);
        Vec3 c = Vec3.atCenterOf(sSpot);
        switch (sStep) {
            case 0 -> { // abstellen
                if (strippedBlock(at)) {
                    sStep = 2; // steht noch von vorher: abbauen
                    return;
                }
                if (strippableBlock(at)) {
                    sStep = 1;
                    return;
                }
                if (!spotOk(level, p, sSpot)) {
                    sSpot = null;
                    return;
                }
                int axe = axeSlot(p);
                if (axe == -2) {
                    sWait = 3;
                    return;
                }
                if (axe < 0) {
                    stripFinish(mc, Lang.t("Keine brauchbare Axt mehr (fast kaputte nimmt er nicht)"));
                    return;
                }
                int log = logSlot(p, axe);
                if (log == -2) {
                    sWait = 3;
                    return;
                }
                if (log == -3) {
                    stripFinish(mc, Lang.t("Kein freier Platz in der Hotbar für das Holz"));
                    return;
                }
                if (log < 0) {
                    // alles entrindet: was noch herumliegt einsammeln, dann einlagern
                    mc.options.keyShift.setDown(false);
                    sp = SP.COLLECT;
                    sCollectTicks = 0;
                    return;
                }
                // kommt wirklich entrindetes Holz an? Sonst setzt der Server nichts (geschuetzter Bereich)
                int outNow = countInv(p, WorldMods::stripOutput);
                if (sOutBefore < 0 || outNow > sOutBefore) {
                    sOutBefore = outNow;
                    sCycles = 0;
                } else if (sCycles >= 8) {
                    stripFinish(mc, Lang.t("Hier kann er keine Blöcke setzen (geschützt?)"));
                    return;
                }
                BlockPos below = sSpot.below();
                Vec3 top = new Vec3(below.getX() + 0.5, below.getY() + 1.0, below.getZ() + 0.5);
                if (!Look.aim(p, top.x, top.y, top.z, 6.0f)) return;
                p.getInventory().setSelectedSlot(log);
                mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(top, Direction.UP, below, false));
                TestClient.swingArm(p, InteractionHand.MAIN_HAND);
                sStep = 10;
                sStepTicks = 0;
                sTries++;
            }
            case 10 -> { // wartet, bis der Stamm steht
                if (strippableBlock(at)) {
                    sStep = 1;
                    sTries = 0;
                } else if (++sStepTicks > 10) {
                    sStep = 0;
                    if (sTries >= 3) {
                        sBadSpots.add(sSpot.asLong()); // hier geht es nicht: anderer Platz
                        sSpot = null;
                        sTries = 0;
                        if (sBadSpots.size() >= 8) stripFinish(mc, Lang.t("Hier kann er keine Blöcke setzen (geschützt?)"));
                    }
                }
            }
            case 1 -> { // entrinden: Rechtsklick mit der Axt
                if (strippedBlock(at)) {
                    sStep = 2;
                    return;
                }
                if (!strippableBlock(at)) {
                    sStep = 0;
                    return;
                }
                int axe = axeSlot(p);
                if (axe == -2) {
                    sWait = 3;
                    return;
                }
                if (axe < 0) {
                    stripFinish(mc, Lang.t("Keine brauchbare Axt mehr (fast kaputte nimmt er nicht)"));
                    return;
                }
                Direction face = faceTo(p, c);
                Vec3 hit = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
                if (!Look.aim(p, hit.x, hit.y, hit.z, 6.0f)) return;
                p.getInventory().setSelectedSlot(axe);
                mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, sSpot, false));
                TestClient.swingArm(p, InteractionHand.MAIN_HAND);
                sStep = 11;
                sStepTicks = 0;
                sTries++;
            }
            case 11 -> { // wartet, bis er entrindet ist
                if (strippedBlock(at)) {
                    sStep = 2;
                    sTries = 0;
                    sStepTicks = 0;
                } else if (at.isAir()) {
                    sStep = 0;
                } else if (++sStepTicks > 10) {
                    sStep = 1;
                    if (sTries >= 3) stripFinish(mc, Lang.t("Das Entrinden klappt hier nicht"));
                }
            }
            case 2 -> { // abbauen
                if (at.isAir()) {
                    if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
                    sTotal++;
                    sRound++;
                    sCycles++;
                    sStep = 0;
                    sTries = 0;
                    return;
                }
                int axe = axeSlot(p);
                if (axe == -2) {
                    sWait = 3;
                    return;
                }
                if (axe < 0) {
                    stripFinish(mc, Lang.t("Keine brauchbare Axt mehr (fast kaputte nimmt er nicht)"));
                    return;
                }
                Direction face = faceTo(p, c);
                Vec3 hit = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
                boolean aimed = Look.aim(p, hit.x, hit.y, hit.z, 8.0f);
                if (p.getInventory().getSelectedSlot() != axe) p.getInventory().setSelectedSlot(axe);
                if (aimed && mc.gameMode.continueDestroyBlock(sSpot, face)) TestClient.swingArm(p, InteractionHand.MAIN_HAND);
                if (++sStepTicks > 400) stripFinish(mc, Lang.t("Kann den Stamm nicht abbauen"));
            }
            default -> sStep = 0;
        }
        stripStatus(mc, Lang.t("Entrindet die Stämme"));
    }

    private static Direction faceTo(LocalPlayer p, Vec3 c) {
        Vec3 e = p.getEyePosition();
        double dx = e.x - c.x;
        double dy = e.y - c.y;
        double dz = e.z - c.z;
        if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > Math.abs(dz)) return dy > 0 ? Direction.UP : Direction.DOWN;
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? Direction.EAST : Direction.WEST;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /** Was beim Abbauen nicht gleich aufgehoben wurde, einsammeln (nur entrindetes Holz). */
    private static void stripCollect(Minecraft mc, LocalPlayer p, Level level) {
        stripStatus(mc, Lang.t("Sammelt ein"));
        mc.options.keyShift.setDown(false);
        if (++sCollectTicks < 25) return; // erst aufheben lassen (die Items fliegen kurz)
        if (sCollectTicks == 25) {
            S_WANT.radius = 5;
            S_WANT.minAge = 10;
            S_WANT.ok = (st, source) -> stripOutput(st);
            Pickup.begin();
        }
        boolean more;
        try {
            more = Pickup.collect(mc, level, p, S_WANT);
        } catch (RuntimeException | LinkageError e) {
            Safe.report("Holz entrinden", e);
            more = false;
        }
        if (more && sCollectTicks < 25 + 20 * 15) return;
        Pickup.stop(mc);
        sp = SP.NEXT;
    }

    private static void stripToChest(Minecraft mc, LocalPlayer p, Level level) {
        stripStatus(mc, Lang.t(sDeposit ? "Bringt das Holz zur Kiste" : "Holt Holz aus einer Kiste"));
        if (!isStorageBlock(level.getBlockState(sChest).getBlock())) {
            Walker.stop(mc);
            sp = SP.NEXT; // Kiste ist weg
            return;
        }
        Screen sc = mc.gui.screen();
        if (sc instanceof AbstractContainerScreen<?> acs && acs.getMenu() != p.inventoryMenu) {
            // aufgegangen
            Walker.stop(mc);
            sMenu = acs.getMenu().containerId;
            sWait = 5; // erst warten, bis der Inhalt angekommen ist
            sTook = 0;
            sForeign = 0;
            sLastSlot = -1;
            sSame = 0;
            sp = SP.IN_CHEST;
            return;
        }
        if (sc != null) {
            if (Walker.isActive()) Walker.release(mc);
            return; // anderes Menue offen: warten
        }
        long now = System.currentTimeMillis();
        if (now - sSince > 30_000L) {
            // kommt nicht hin oder sie geht nicht auf: auslassen
            Walker.stop(mc);
            long k = chestKey(level, sChest);
            if (sDeposit) sFull.add(k);
            else sDone.add(k);
            stripSay(mc, "Holz entrinden: Kommt an eine Kiste nicht ran – lässt sie aus");
            sp = SP.NEXT;
            return;
        }
        Vec3 c = Vec3.atCenterOf(sChest);
        if (p.getEyePosition().distanceToSqr(c) > 4.0 * 4.0) {
            if (!Walker.isActive()) Walker.start(sChest.getX(), sChest.getY(), sChest.getZ(), true);
            String r;
            try {
                r = Walker.tick(mc, level, p);
            } catch (RuntimeException | LinkageError e) {
                Safe.report("Holz entrinden", e);
                r = "Fehler";
            }
            if (r != null) Walker.stop(mc);
            return;
        }
        Walker.stop(mc);
        mc.options.keyShift.setDown(false);
        Look.releaseSneak();
        if (p.isShiftKeyDown()) return; // geduckt wuerde er den Stamm auf die Kiste setzen statt sie zu oeffnen
        if (sOpenWait > 0) {
            if (--sOpenWait == 0 && ++sOpenTries >= 3) {
                long k = chestKey(level, sChest);
                if (sDeposit) sFull.add(k);
                else sDone.add(k);
                sp = SP.NEXT; // geht nicht auf (z.B. geschuetzt): auslassen
            }
            return;
        }
        if (!Look.aim(p, c.x, c.y, c.z, 10.0f)) return;
        Direction face = faceTo(p, c);
        Vec3 hit = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, sChest, false));
        TestClient.swingArm(p, InteractionHand.MAIN_HAND);
        sOpenWait = 30;
    }

    /** Platz in der Kiste fuer diese Sorte: ein angefangener Stapel davon oder ein leerer Platz. */
    private static Slot stripRoom(AbstractContainerMenu menu, ItemStack want) {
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

    private static void stripInChest(Minecraft mc, LocalPlayer p, Level level) {
        Screen sc = mc.gui.screen();
        if (!(sc instanceof AbstractContainerScreen<?> acs) || acs.getMenu() == p.inventoryMenu) {
            sp = SP.NEXT; // zu (z.B. vom Server)
            return;
        }
        AbstractContainerMenu menu = acs.getMenu();
        if (menu.containerId != sMenu || !(menu instanceof ChestMenu)) {
            if (++sForeign > 40) p.closeContainer(); // nicht unsere Kiste: zumachen
            return;
        }
        stripStatus(mc, Lang.t(sDeposit ? "Legt das Holz zurück" : "Nimmt Holz heraus"));
        if (sWait > 0) {
            sWait--;
            return;
        }
        if (!menu.getCarried().isEmpty()) return;
        long key = chestKey(level, sChest);
        // hat der letzte Klick etwas bewegt? Dreimal nicht: diese Kiste lassen (voll bzw. fertig)
        if (sLastSlot >= 0 && sLastSlot < menu.slots.size()) {
            ItemStack last = menu.slots.get(sLastSlot).getItem();
            if (!last.isEmpty() && last.getCount() == sLastCount) {
                if (++sSame >= 3) {
                    if (sDeposit) sFull.add(key);
                    else sDone.add(key);
                    sLastSlot = -1;
                    sSame = 0;
                    if (sTook > 0) sSource = sChest;
                    p.closeContainer();
                    sMenu = -1;
                    sp = SP.NEXT;
                    return;
                }
            } else {
                sSame = 0;
            }
        }
        if (sDeposit) {
            for (Slot s : menu.slots) {
                if (!(s.container instanceof Inventory) || s.getContainerSlot() >= 36) continue;
                ItemStack st = s.getItem();
                if (!(stripOutput(st) || sFinish && strippable(st))) continue;
                if (stripRoom(menu, st) == null) {
                    sFull.add(key); // voll: die naechste Kiste
                    p.closeContainer();
                    sp = SP.NEXT;
                    return;
                }
                PlayerMods.clickIn(p, menu.containerId, s.index, 0, "QUICK_MOVE");
                sLastSlot = s.index;
                sLastCount = st.getCount();
                sWait = 1;
                return;
            }
            p.closeContainer();
            sMenu = -1;
            sLastSlot = -1;
            sp = SP.NEXT;
            return;
        }
        // herausnehmen: immer ein Inventar voll; fuer jede Holzsorte bleibt ein Platz frei (dort landet das entrindete)
        boolean left = false;
        boolean noRoom = false;
        for (Slot s : menu.slots) {
            if (s.container instanceof Inventory) continue;
            ItemStack st = s.getItem();
            if (!strippable(st)) continue;
            left = true;
            int free = 0;
            Set<net.minecraft.world.item.Item> types = new HashSet<>();
            var inv = p.getInventory();
            for (int i = 0; i < 36; i++) {
                ItemStack it = inv.getItem(i);
                if (it.isEmpty()) free++;
                else if (strippable(it)) types.add(it.getItem());
            }
            int need = types.size() + (types.contains(st.getItem()) ? 0 : 1);
            if (free - 1 < need) {
                noRoom = true;
                break;
            }
            PlayerMods.clickIn(p, menu.containerId, s.index, 0, "QUICK_MOVE");
            sLastSlot = s.index;
            sLastCount = st.getCount();
            sTook += st.getCount();
            sWait = 1;
            return;
        }
        if (!left) sDone.add(key); // kein Holz mehr drin
        if (sTook > 0) sSource = sChest;
        p.closeContainer();
        sMenu = -1;
        sLastSlot = -1;
        if (noRoom && sTook == 0 && countInv(p, WorldMods::strippable) == 0) {
            stripOff(mc, "Holz entrinden aus – kein Platz im Inventar (mach ein paar Plätze frei)");
            return;
        }
        sp = SP.NEXT;
    }

    static Screen screen(String module, Screen parent) {
        return switch (module) {
            case "Auto Farm" -> new ModuleScreen(parent, module, f -> {
                f.description("Erntet alles Reife um dich herum und pflanzt gleich wieder neu.");
                f.slider("Umkreis (Blöcke)", 1, 16, () -> farmRadius, v -> farmRadius = v, 4);
                f.slider("Pro Tick", 1, 40, () -> farmPerTick, v -> farmPerTick = v, 3);
                f.section("Pflanzen");
                f.toggle("Wieder einpflanzen", () -> farmReplant, v -> farmReplant = v, true);
                f.toggle("Auch leeren Ackerboden bepflanzen", () -> farmFillEmpty, v -> farmFillEmpty = v, false);
                f.toggle("Melonen und Kürbisse", () -> farmMelons, v -> farmMelons = v, true);
                f.toggle("Zuckerrohr (unterstes bleibt)", () -> farmCane, v -> farmCane = v, true);
                f.toggle("Netherwarzen", () -> farmWart, v -> farmWart = v, true);
                f.toggle("Kakao", () -> farmCocoa, v -> farmCocoa = v, true);
                f.toggle("Süßbeeren pflücken", () -> farmBerries, v -> farmBerries = v, true);
                f.section("Einsammeln");
                f.toggle("Ernte einsammeln (läuft hin)", () -> farmCollect, v -> farmCollect = v, false);
                strangerRows(f, () -> farmPauseStranger, v -> farmPauseStranger = v);
                f.note("Die Saat muss in der Hotbar sein. Weizen, Karotten, Kartoffeln, Rote Bete, Fackellilien und "
                        + "Netherwarzen pflanzt er dorthin, wo er sie geerntet hat.");
                f.footer(() -> farm, v -> farm = v);
            });
            case "Nuker" -> new ModuleScreen(parent, module, f -> {
                f.description("Baut alle Blöcke um dich herum ab, so weit du reichst.");
                f.choice("Was", NUKER_MODES, () -> nukerMode, v -> nukerMode = v, 0);
                f.wideButton("Blöcke wählen (" + nukerBlocks.size() + ")", false,
                        () -> Minecraft.getInstance().gui.setScreen(new PickerScreen(Minecraft.getInstance().gui.screen(),
                                "Nuker: Blöcke", PickerScreen.Kind.BLOCK, PickerScreen.ofSet(nukerBlocks), null, null)));
                f.slider("Umkreis (Blöcke)", 1, 16, () -> nukerRadius, v -> nukerRadius = v, 4);
                f.slider("Sofort abbaubare pro Tick", 1, 100, () -> nukerPerTick, v -> nukerPerTick = v, 4);
                f.toggle("Nichts unter deinen Füßen", () -> nukerKeepFloor, v -> nukerKeepFloor = v, true);
                f.toggle("Von oben nach unten", () -> nukerTopDown, v -> nukerTopDown = v, true);
                f.toggle("Bestes Werkzeug nehmen", () -> nukerTool, v -> nukerTool = v, true);
                strangerRows(f, () -> nukerPauseStranger, v -> nukerPauseStranger = v);
                f.note("„Nur ausgewählte Blöcke“ nimmt die Liste unter „Blöcke wählen“. Truhen und andere Blöcke "
                        + "mit Inhalt baut er sonst nie ab, Grundgestein sowieso nicht.");
                f.footer(() -> nuker, v -> nuker = v);
            });
            case "Chest Stealer" -> new ModuleScreen(parent, module, f -> {
                f.description("Nimmt beim Öffnen einer Truhe automatisch alles heraus - oder lagert alles ein.");
                f.choice("Modus", STEAL_MODES, () -> stealMode, v -> stealMode = v, 0);
                f.choice("Welche Items", STEAL_FILTERS, () -> stealFilter, v -> stealFilter = v, 0);
                f.wideButton("Items wählen (" + stealItems.size() + ")", false,
                        () -> Minecraft.getInstance().gui.setScreen(new PickerScreen(Minecraft.getInstance().gui.screen(),
                                "Chest Stealer: Items", PickerScreen.Kind.ITEM, PickerScreen.ofSet(stealItems), null,
                                null)));
                f.slider("Pause zwischen zwei Griffen (Ticks)", 0, 100, () -> stealDelay, v -> stealDelay = v, 2);
                f.toggle("Etwas zufällig (wirkt menschlicher)", () -> stealRandom, v -> stealRandom = v, true);
                f.toggle("Danach schließen", () -> stealClose, v -> stealClose = v, true);
                f.toggle("Nur Truhen, Fässer und Shulker-Kisten", () -> stealOnlyChests, v -> stealOnlyChests = v, true);
                f.note("Ist dein Inventar (oder beim Einlagern die Truhe) voll, hört er auf. Beim Einlagern bleibt "
                        + "deine Hotbar, wie sie ist. Ohne „Nur Truhen, Fässer und Shulker-Kisten“ nimmt er auch Öfen, "
                        + "Trichter und Werfer.");
                f.footer(() -> stealer, v -> stealer = v);
            });
            case "Baum-Fäller" -> new ModuleScreen(parent, module, f -> {
                f.description("Bau einen Stamm ab - er fällt den ganzen Baum, sammelt das Holz ein und pflanzt "
                        + "einen Setzling.");
                f.toggle("Nur echte Bäume (mit Blättern)", () -> treeOnlyNatural, v -> treeOnlyNatural = v, true);
                f.toggle("Unter den Stamm stellen (für hohe Bäume)", () -> treeStep, v -> treeStep = v, true);
                f.toggle("Holz einsammeln", () -> treeCollect, v -> treeCollect = v, true);
                f.toggle("Setzling pflanzen", () -> treePlant, v -> treePlant = v, true);
                f.toggle("Beste Axt nehmen", () -> treeTool, v -> treeTool = v, true);
                strangerRows(f, () -> treePauseStranger, v -> treePauseStranger = v);
                f.note("Er kommt nur so hoch, wie du reichst - bei großen Fichten und Dschungelbäumen bleibt oben "
                        + "etwas stehen. „Nur echte Bäume“ schützt Holzhäuser.");
                f.footer(() -> tree, v -> tree = v);
            });
            case "Auto Light" -> new ModuleScreen(parent, module, f -> {
                f.description("Setzt Fackeln überall dort, wo es so dunkel ist, dass Monster entstehen können.");
                f.slider("Umkreis (Blöcke)", 1, 16, () -> lightRadius, v -> lightRadius = v, 4);
                f.slider("Pause zwischen zwei Fackeln (Ticks)", 1, 200, () -> lightDelay, v -> lightDelay = v, 5);
                f.toggle("Auch draußen (nachts)", () -> lightOutside, v -> lightOutside = v, false);
                f.slider("Fackel bis Lichtstufe", 0, 15, () -> lightLevel, v -> lightLevel = v, 0);
                f.note("Fackeln müssen in der Hotbar sein. Bei Lichtstufe 0 setzt er nur dort eine, wo noch gar kein "
                        + "Licht ist - so reichen wenige Fackeln für eine ganze Höhle, und Monster entstehen nur dort. "
                        + "Höher = mehr Fackeln, zum Beispiel für hellere Gänge.");
                f.footer(() -> autoLight, v -> autoLight = v);
            });
            case "Bonemeal Aura" -> new ModuleScreen(parent, module, f -> {
                f.description("Düngt Pflanzen und Setzlinge um dich herum mit Knochenmehl aus der Hotbar.");
                f.slider("Umkreis (Blöcke)", 1, 16, () -> bmRadius, v -> bmRadius = v, 4);
                f.slider("Pause (Ticks)", 0, 100, () -> bmDelay, v -> bmDelay = v, 2);
                f.toggle("Nur Felder, Setzlinge und Beeren", () -> bmOnlyCrops, v -> bmOnlyCrops = v, true);
                f.note("Ohne „Nur Felder“ düngt er auch Gras - dann wachsen dort überall Blumen.");
                f.footer(() -> bonemeal, v -> bonemeal = v);
            });
            case "Tier-Automatik" -> new ModuleScreen(parent, module, f -> {
                f.description("Füttert Tiere in Reichweite, damit sie Junge bekommen, und schert Schafe.");
                f.toggle("Vermehren", () -> anBreed, v -> anBreed = v, true);
                f.toggle("Schafe scheren", () -> anShear, v -> anShear = v, true);
                f.note("Das passende Futter (z. B. Weizen, Karotten oder Samen) und die Schere müssen in der Hotbar "
                        + "sein. Jedes Tier füttert er höchstens alle 5 Minuten - öfter geht es im Spiel auch nicht.");
                f.footer(() -> animals, v -> animals = v);
            });
            case "Villager Roller" -> new ModuleScreen(parent, module, f -> {
                f.description("Baut das Lesepult ab und wieder hin, bis der Bibliothekar das Buch anbietet, das du "
                        + "willst. Dann hört er auf und spielt einen Ton.");
                f.text("Verzauberungen (mit Komma)", () -> rollWish, v -> rollWish = v, "mending");
                f.slider("Höchstens (Smaragde)", 5, 64, () -> rollMaxPrice, v -> rollMaxPrice = v, 64);
                f.toggle("Nur die höchste Stufe", () -> rollMaxLevel, v -> rollMaxLevel = v, true);
                f.note("Stell dich neben einen Dorfbewohner ohne Beruf (oder einen Bibliothekar, mit dem noch "
                        + "keiner gehandelt hat) und sein Lesepult, ein zweites Lesepult in der Hotbar schadet nicht. "
                        + "Namen auf Englisch (mending, unbreaking, efficiency) oder so, wie sie im Spiel heißen.");
                f.footer(() -> roller, v -> roller = v);
            });
            case "Auto Smelt" -> new ModuleScreen(parent, module, f -> {
                f.description("Füllt Öfen beim Öffnen mit Brennstoff und Zutaten aus deinem Inventar und nimmt das "
                        + "Fertige heraus.");
                f.toggle("Erze und Rohmetall", () -> smeltOres, v -> smeltOres = v, true);
                f.toggle("Essen", () -> smeltFood, v -> smeltFood = v, true);
                f.toggle("Sand, Bruchstein, Ton und Co.", () -> smeltOther, v -> smeltOther = v, false);
                f.toggle("Nur Kohle als Brennstoff", () -> smeltOnlyCoal, v -> smeltOnlyCoal = v, true);
                f.slider("Pause zwischen zwei Griffen (Ticks)", 0, 100, () -> smeltDelay, v -> smeltDelay = v, 2);
                f.toggle("Danach schließen", () -> smeltClose, v -> smeltClose = v, false);
                f.note("Der Schmelzofen bekommt nur Erze, der Räucherofen nur Essen. Ohne „Nur Kohle“ verbrennt er "
                        + "auch Bretter und Stöcke, aber nie Werkzeuge oder Eimer.");
                f.footer(() -> smelt, v -> smelt = v);
            });
            case "Holz entrinden" -> new ModuleScreen(parent, module, f -> {
                f.description("Nimmt Stämme aus den Kisten in der Nähe, entrindet sie mit der Axt und legt sie wieder "
                        + "zurück – immer ein Inventar voll, bis in keiner Kiste mehr Holz zum Entrinden liegt.");
                f.slider("Kisten im Umkreis (Blöcke)", 4, 64, () -> stripRange, v -> stripRange = v, 16);
                f.wideButton(Lang.t("Holzsorten") + ": " + (stripItems.isEmpty() ? Lang.t("alle")
                        : TestClient.blocksName(stripBlocks())), false,
                        () -> Minecraft.getInstance().gui.setScreen(new PickerScreen(Minecraft.getInstance().gui.screen(),
                                "Holz entrinden: Holzsorten (leer = alle)", PickerScreen.Kind.ITEM,
                                PickerScreen.ofSet(stripItems), null, null)), true);
                f.note("So geht's: Stell dich auf einen freien Platz neben den Kisten und schalte es ein. Er stellt "
                        + "jeden Stamm neben sich ab, entrindet ihn mit der Axt, baut ihn wieder ab und sammelt ihn "
                        + "ein. Danach legt er das entrindete Holz in die Kiste zurück, aus der es kam, und holt das "
                        + "nächste Inventar voll.");
                f.note("Er braucht eine Axt im Inventar (fast kaputte nimmt er nicht). Jeder Stamm kostet die Axt "
                        + "2 Haltbarkeit. Ist keine brauchbare mehr da, legt er alles zurück und hört auf. Holz, das "
                        + "du selbst dabeihast, entrindet er mit. Beim Arbeiten duckt er sich (sonst würde ein Schild in der "
                        + "zweiten Hand das Entrinden verhindern).");
                f.note(WorldMods::stripNote);
                f.footer(() -> strip, v -> {
                    if (v != strip) stripToggle();
                });
            });
            case "Auto Sign" -> new ModuleScreen(parent, module, f -> {
                f.description("Schreibt beim Aufstellen eines Schilds sofort deinen Text drauf.");
                f.text("Zeile 1", () -> sign1, v -> sign1 = v, "");
                f.text("Zeile 2", () -> sign2, v -> sign2 = v, "");
                f.text("Zeile 3", () -> sign3, v -> sign3 = v, "");
                f.text("Zeile 4", () -> sign4, v -> sign4 = v, "");
                f.toggle("Nur leere Schilder", () -> signOnlyEmpty, v -> signOnlyEmpty = v, true);
                f.note("Pro Zeile passen etwa 15 Zeichen. Sind alle Zeilen leer, kannst du ganz normal schreiben.");
                f.footer(() -> autoSign, v -> autoSign = v);
            });
            default -> null;
        };
    }
}
