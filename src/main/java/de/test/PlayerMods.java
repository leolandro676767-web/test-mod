package de.test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Spieler-Module (Kategorie "Player"). Was ohne Eingriff ins Spiel nicht geht, laeuft ueber
 * Mixins (de.test.mixin) oder Reflection - seit 26.1 ist Minecraft nicht mehr verschleiert,
 * die Feldnamen stimmen also zur Laufzeit.
 */
public final class PlayerMods {
    private PlayerMods() {
    }

    // ---------- Schalter + Einstellungen (public static = wird automatisch gespeichert) ----------

    public static boolean airPlace = false;
    public static int airPlaceRange = 4;

    public static boolean antiAfk = false;
    public static int antiAfkInterval = 15;     // Sekunden
    public static boolean antiAfkJump = true;
    public static boolean antiAfkSwing = true;
    public static boolean antiAfkTurn = true;

    public static boolean antiHunger = false;
    public static boolean antiHungerSprint = true;
    public static boolean antiHungerGround = true;

    public static boolean autoEat = false;
    public static int autoEatHunger = 14;       // essen, wenn Hunger <= Wert (20 = voll)
    public static boolean autoEatGapples = false;
    public static int autoEatHealth = 0;        // auch essen bei Leben <= Wert (fuer Regeneration), 0 = aus
    public static boolean autoEatNoCombat = false; // nicht im Kampf essen

    public static boolean autoFish = false;
    public static int autoFishDelay = 10;       // Ticks bis zum neuen Auswerfen
    public static boolean autoFishSwap = true;  // fast kaputte Angel gegen eine andere tauschen

    public static boolean autoGap = false;
    public static int autoGapHealth = 10;       // Lebenspunkte (2 = 1 Herz)
    public static int autoGapOrder = 0;         // 0 verzauberte zuerst, 1 normale zuerst
    public static boolean autoGapFire = false;  // beim Brennen einen verzauberten Goldapfel (Feuerschutz)
    public static final String[] GAP_ORDER = {"Verzauberte zuerst", "Normale zuerst"};

    public static boolean autoMend = false;
    public static int autoMendBelow = 100;     // nur Items unter dieser Haltbarkeit (%)
    public static boolean autoMendHotbar = true;

    public static boolean autoReplenish = false;
    public static int autoReplenishMin = 8;
    public static boolean autoReplenishOffhand = false; // auch die zweite Hand auffuellen

    public static boolean autoRespawn = false;
    public static int autoRespawnDelay = 10;    // Ticks
    public static String autoRespawnCommand = "";  // danach senden, z.B. /home

    public static boolean autoTool = false;
    public static boolean autoToolSwitchBack = true;
    public static boolean autoToolSave = true;  // fast kaputte Werkzeuge nicht benutzen
    public static int autoToolSilk = 0;         // Behutsamkeit: 0 nie, 1 Glas und Eis, 2 auch Erze
    public static boolean autoToolWebSword = false; // Spinnweben mit dem Schwert (Faden statt Netz)
    public static final String[] TOOL_SILK = {"Nie", "Glas und Eis", "Glas, Eis und Erze"};

    public static boolean chestSwap = false;    // einmalig: tauscht und schaltet sich wieder aus
    public static int chestSwapTarget = 0;
    public static final String[] CHEST_TARGETS = {"Wechseln", "Elytra", "Brustpanzer"};

    public static boolean expThrower = false;
    public static int expThrowerDelay = 2;      // Ticks zwischen zwei Wuerfen

    public static boolean fakePlayer = false;
    public static String fakeName = "FakePlayer";
    public static boolean fakeCopyInv = true;
    public static int fakeHealth = 20;

    public static boolean fastUse = false;
    public static int fastUseDelay = 0;

    public static boolean ghostHand = false;
    public static int ghostHandRange = 4;


    public static boolean middleClickExtra = false;
    public static int middleClickMode = 0;
    public static final String[] MIDDLE_MODES = {"Enderperle", "Feuerwerk", "XP-Flasche"};

    public static boolean multitask = false;
    public static boolean multitaskMine = true;
    public static boolean multitaskAttack = true;

    public static boolean nameProtect = false;
    public static String nameProtectAlias = "Ich";

    public static boolean noInteract = false;
    public static final Set<Block> noInteractBlocks = new LinkedHashSet<>();
    public static final Set<EntityType<?>> noInteractEntities = new LinkedHashSet<>();

    public static boolean noMiningTrace = false;
    public static boolean noMiningTraceTools = true; // nur mit Werkzeug in der Hand

    public static boolean noRotate = false;
    public static boolean noRotateYaw = true;
    public static boolean noRotatePitch = true;

    public static boolean noStatusEffects = false;
    public static boolean nseBlindness = true;
    public static boolean nseDarkness = true;
    public static boolean nseNausea = true;
    public static boolean nseLevitation = false;
    public static boolean nseSlowness = false;
    public static boolean nseMiningFatigue = false;

    public static boolean portals = false;

    public static boolean potionSaver = false;

    public static boolean reach = false;
    public static int reachBlocks = 5;
    public static int reachEntities = 4;

    public static boolean rotation = false;
    public static int rotYawMode = 0;
    public static final String[] YAW_MODES = {"Aus", "Fest", "Einrasten 45°"};
    public static int rotYaw = 0;
    public static int rotPitchMode = 0;
    public static final String[] PITCH_MODES = {"Aus", "Fest"};
    public static int rotPitch = 0;

    public static boolean speedMine = false;
    public static int speedMinePercent = 130;

    // ---------- Registrierung (einmal beim Start) ----------

    public static void register() {
        // No Interact: Rechtsklick auf gewaehlte Bloecke / Wesen verhindern
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (noInteract && level.isClientSide()
                    && noInteractBlocks.contains(level.getBlockState(hit.getBlockPos()).getBlock())) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (noInteract && level.isClientSide() && noInteractEntities.contains(entity.getType())) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
        // Name Protect: eigenen Namen in Chat- und Systemnachrichten ersetzen
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> protect(message));
        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, params, time) -> {
            if (!nameProtect || !containsOwnName(message)) return true;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return true;
            mc.player.sendSystemMessage(protect(message));
            return false;
        });
    }

    // ---------- Name Protect ----------

    private static String ownName() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.getName().getString() : mc.getUser().getName();
    }

    private static boolean containsOwnName(Component c) {
        String name = ownName();
        return name != null && !name.isEmpty() && c.getString().contains(name);
    }

    /** Ersetzt den eigenen Namen und behaelt dabei Farben und Formatierung. */
    public static Component protect(Component message) {
        if (!nameProtect || !containsOwnName(message)) return message;
        String name = ownName();
        MutableComponent out = Component.empty();
        message.visit((Style style, String part) -> {
            out.append(Component.literal(part.replace(name, nameProtectAlias)).setStyle(style));
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    // ---------- Pakete (vom ConnectionMixin fuer jedes ausgehende Paket) ----------

    private static boolean bypass = false;

    /** true = Original-Paket nicht senden. */
    public static boolean onSend(Packet<?> packet) {
        if (bypass) return false;
        Packet<?> out = packet;
        if (antiHunger) {
            if (antiHungerSprint && packet instanceof ServerboundPlayerCommandPacket cmd
                    && cmd.getAction() == ServerboundPlayerCommandPacket.Action.START_SPRINTING) {
                return true;
            }
            if (antiHungerGround) out = spoofAir(out);
        }
        if (potionSaver && holdForPotions(out)) return true;
        if (MiscMods.onSend(out)) return true;
        if (out != packet) {
            sendRaw(out);
            return true;
        }
        return false;
    }

    /** Sendet ein Paket an allen Abfang-Regeln vorbei. */
    public static void sendRaw(Packet<?> packet) {
        ClientPacketListener conn = Minecraft.getInstance().getConnection();
        if (conn == null) return;
        bypass = true;
        try {
            conn.send(packet);
        } finally {
            bypass = false;
        }
    }

    /** Anti Hunger: "am Boden" weglassen, solange man wirklich steht (nicht beim Landen nach einem Fall). */
    private static Packet<?> spoofAir(Packet<?> packet) {
        if (!(packet instanceof ServerboundMovePlayerPacket m) || !m.isOnGround()) return packet;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || p.fallDistance > 0 || p.isUsingItem() || p.isInWater()) return packet;
        boolean hc = m.horizontalCollision();
        if (m.hasPosition() && m.hasRotation()) {
            return new ServerboundMovePlayerPacket.PosRot(m.getX(0), m.getY(0), m.getZ(0),
                    m.getYRot(0), m.getXRot(0), false, hc);
        }
        if (m.hasPosition()) return new ServerboundMovePlayerPacket.Pos(m.getX(0), m.getY(0), m.getZ(0), false, hc);
        if (m.hasRotation()) return new ServerboundMovePlayerPacket.Rot(m.getYRot(0), m.getXRot(0), false, hc);
        return new ServerboundMovePlayerPacket.StatusOnly(false, hc);
    }

    /** Potion Saver: im Stillstand keine Bewegungspakete senden (wirkt nur auf manchen Servern). */
    private static boolean holdForPotions(Packet<?> packet) {
        if (!(packet instanceof ServerboundMovePlayerPacket m) || m.hasPosition()) return false;
        LocalPlayer p = Minecraft.getInstance().player;
        return p != null && !p.getActiveEffects().isEmpty() && p.getDeltaMovement().horizontalDistanceSqr() < 1e-4;
    }

    // ---------- Reflection-Helfer (Namen stimmen seit 26.1 zur Laufzeit) ----------

    private static Field field(Class<?> c, String name) {
        try {
            Field f = c.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("[1912] Feld nicht gefunden: " + c.getSimpleName() + "." + name);
            return null;
        }
    }

    private static Field rightClickDelayField;
    private static Field destroyDelayField;
    private static Field destroyProgressField;
    private static Field isDestroyingField;
    private static boolean fieldsLoaded = false;

    private static void loadFields() {
        if (fieldsLoaded) return;
        fieldsLoaded = true;
        rightClickDelayField = field(Minecraft.class, "rightClickDelay");
        destroyDelayField = field(MultiPlayerGameMode.class, "destroyDelay");
        destroyProgressField = field(MultiPlayerGameMode.class, "destroyProgress");
        isDestroyingField = field(MultiPlayerGameMode.class, "isDestroying");
    }

    // ---------- Inventar-Klicks (gleicher Weg wie AutoDrop) ----------

    private static Method clickMethod;
    private static Class<?> clickEnum;
    private static boolean clickLoaded = false;

    static boolean click(LocalPlayer p, int menuSlot, int button, String type) {
        return clickIn(p, p.inventoryMenu.containerId, menuSlot, button, type);
    }

    /** Klick in einem beliebigen offenen Menue (z.B. Shulker-Kiste), containerId = dessen Nummer. */
    /** Einsammeln: was hier weggeworfen wird, soll kein Bot gleich wieder aufheben. */
    static void noteThrow(LocalPlayer p, int menuSlot) {
        var slots = p.containerMenu.slots;
        if (menuSlot >= 0 && menuSlot < slots.size()) Pickup.noteThrow(p, slots.get(menuSlot).getItem().getItem());
    }

    static boolean clickIn(LocalPlayer p, int containerId, int menuSlot, int button, String type) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode == null) return false;
        if (!clickLoaded) {
            clickLoaded = true;
            for (Method m : MultiPlayerGameMode.class.getMethods()) {
                Class<?>[] t = m.getParameterTypes();
                if (t.length == 5 && t[0] == int.class && t[1] == int.class && t[2] == int.class && t[3].isEnum()
                        && t[4].isAssignableFrom(LocalPlayer.class)) {
                    clickMethod = m;
                    clickEnum = t[3];
                    break;
                }
            }
        }
        if (clickMethod == null) return false;
        if ("THROW".equals(type)) noteThrow(p, menuSlot);
        try {
            for (Object c : clickEnum.getEnumConstants()) {
                if (((Enum<?>) c).name().equals(type)) {
                    clickMethod.invoke(mc.gameMode, containerId, menuSlot, button, c, p);
                    return true;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("[1912] Inventar-Klick fehlgeschlagen: " + e);
        }
        return false;
    }

    /** Legt den Stapel aus Inv-Slot 'from' auf 'to' (0..35). Fuer Inventory Tweaks. */
    public static void publicClick(LocalPlayer p, int from, int to) {
        click(p, menuSlot(from), 0, "PICKUP");
        click(p, menuSlot(to), 0, "PICKUP");
        if (!p.inventoryMenu.getCarried().isEmpty()) click(p, menuSlot(from), 0, "PICKUP");
    }

    /** Inventar-Index (0-8 Hotbar, 9-35 Rest) -> Menue-Slot im Spieler-Inventar. */
    private static int menuSlot(int invIndex) {
        return invIndex < 9 ? 36 + invIndex : invIndex;
    }

    private static int findHotbar(LocalPlayer p, Predicate<ItemStack> test) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (test.test(inv.getItem(i))) return i;
        }
        return -1;
    }

    /** Benutzt ein Item aus der Hotbar, ohne die Auswahl dauerhaft zu aendern. */
    private static boolean useFromHotbar(Minecraft mc, LocalPlayer p, Predicate<ItemStack> test) {
        int slot = findHotbar(p, test);
        if (slot < 0 || mc.gameMode == null) return false;
        var inv = p.getInventory();
        int prev = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        inv.setSelectedSlot(prev);
        return true;
    }

    // ---------- Zustand ----------

    private static final Random RNG = new Random();
    private static boolean useWasDown = false;
    private static boolean attackWasDown = false;
    private static int afkTicks = 0;
    private static boolean afkJumpPressed = false;

    private static boolean eating = false;
    private static int eatPrevSlot = -1;
    private static int eatTicks = 0;

    private static int fishCooldown = -1;
    private static int respawnTicks = 0;
    private static int toolPrevSlot = -1;
    private static int expTicks = 0;
    private static RemotePlayer fake = null;

    /** Ist das der eigene Fake Player (kein echter Spieler)? */
    static boolean isFake(Object e) {
        return e != null && e == fake;
    }

    /**
     * Ein echter Mitspieler: nicht unser Fake Player und in der Tab-Liste. Server-NPCs (Haendler an der Spawn)
     * und Anticheat-Bots stehen dort meist nicht - sonst wuerde z.B. Auto-Logout bei jedem NPC trennen.
     */
    static boolean isRealPlayer(Minecraft mc, net.minecraft.world.entity.player.Player pl) {
        if (pl == null || isFake(pl) || pl.getId() < 0 || mc.getConnection() == null) return false;
        return mc.getConnection().getPlayerInfo(pl.getUUID()) != null;
    }


    private static float lastProgress = -1f;
    private static boolean reachApplied = false;

    // ---------- Tick-Anfang (vor Tasten und Spieler-Bewegung) ----------

    public static void startTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null) return;
        loadFields();

        // Mittelklick auf einen Spieler: Freund an/aus (dann kein Middle Click Extra fuer diesen Klick)
        boolean friendClick = Friends.tickMiddleClick(mc, p);
        if (middleClickExtra) {
            while (mc.options.keyPickItem.consumeClick()) {
                if (!friendClick) runMiddleClick(mc, p);
            }
        }
        if (fastUse && rightClickDelayField != null) {
            try {
                if (rightClickDelayField.getInt(mc) > fastUseDelay) rightClickDelayField.setInt(mc, fastUseDelay);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Feld nicht nutzbar: Fast Use wirkt dann nicht
            }
        }
        if (autoTool) runAutoTool(mc, p);
        if (noStatusEffects) runNoStatusEffects(p);
    }

    // ---------- Tick-Ende ----------

    public static void endTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null) {
            fake = null;
            return;
        }
        boolean screen = mc.gui.screen() != null;
        boolean useDown = !screen && mc.options.keyUse.isDown();
        boolean usePressed = useDown && !useWasDown;
        boolean attackDown = !screen && mc.options.keyAttack.isDown();
        boolean attackPressed = attackDown && !attackWasDown;

        if (autoRespawn) runAutoRespawn(mc, p);
        runReach(p);
        runFakePlayer(mc, p);
        if (rotation) runRotation(p);

        if (!screen) {
            if (usePressed) {
                if (airPlace && runAirPlace(mc, p)) {
                    // erledigt
                } else if (ghostHand) {
                    runGhostHand(mc, p);
                }
            }
            if (autoEat || autoGap) runEating(mc, p);
            if (autoFish) runAutoFish(mc, p);
            if (expThrower) runExpThrower(mc, p);
            if (multitask) runMultitask(mc, p, attackDown, attackPressed);
            if (antiAfk) runAntiAfk(mc, p);
            if (autoReplenish) runAutoReplenish(p);
            if (autoMend) runAutoMend(p);
            if (chestSwap) {
                runChestSwap(p);
                chestSwap = false;
            }
        }
        if (speedMine) runSpeedMine(mc);
        else lastProgress = -1f;

        useWasDown = useDown;
        attackWasDown = attackDown;
    }

    // ---------- Module ----------

    private static boolean runAirPlace(Minecraft mc, LocalPlayer p) {
        if (!(p.getMainHandItem().getItem() instanceof BlockItem)) return false;
        if (mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS) return false;
        Vec3 at = p.getEyePosition().add(p.getLookAngle().scale(airPlaceRange));
        BlockPos pos = BlockPos.containing(at);
        if (!mc.level.getBlockState(pos).canBeReplaced()) return false;
        mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        p.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    /** Ghost Hand: Kisten usw. durch Waende oeffnen. */
    private static void runGhostHand(Minecraft mc, LocalPlayer p) {
        if (p.getMainHandItem().getItem() instanceof BlockItem) return;
        BlockPos direct = mc.hitResult instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK
                ? bh.getBlockPos() : null;
        if (direct != null && mc.level.getBlockEntity(direct) != null) return; // normal erreichbar
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle();
        for (double d = 0.5; d <= ghostHandRange + 0.5; d += 0.1) {
            BlockPos pos = BlockPos.containing(eye.add(look.scale(d)));
            if (pos.equals(direct) || mc.level.getBlockEntity(pos) == null) continue;
            mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
            p.swing(InteractionHand.MAIN_HAND);
            return;
        }
    }

    private static void runAntiAfk(Minecraft mc, LocalPlayer p) {
        if (afkJumpPressed) {
            mc.options.keyJump.setDown(false);
            afkJumpPressed = false;
        }
        if (++afkTicks < antiAfkInterval * 20) return;
        afkTicks = 0;
        if (antiAfkJump && p.onGround()) {
            mc.options.keyJump.setDown(true);
            afkJumpPressed = true;
        }
        if (antiAfkSwing) p.swing(InteractionHand.MAIN_HAND);
        if (antiAfkTurn) p.setYRot(p.getYRot() + (RNG.nextFloat() * 60f - 30f));
    }

    // --- Essen (Auto Eat + Auto Gap) ---

    static boolean badFood(ItemStack st) {
        Item it = st.getItem();
        return it == Items.ROTTEN_FLESH || it == Items.SPIDER_EYE || it == Items.POISONOUS_POTATO
                || it == Items.PUFFERFISH || it == Items.CHORUS_FRUIT || it == Items.SUSPICIOUS_STEW;
    }

    private static boolean isGapple(ItemStack st) {
        return st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    /** Zuletzt geschlagen (tickCount); fuer „nicht im Kampf essen“. */
    private static int lastAttackTick = -1000;

    static void markAttack(net.minecraft.world.entity.player.Player player) {
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player) lastAttackTick = player.tickCount;
    }

    private static int lastHurtTick = -1000;

    /** Kampf = in den letzten 5 Sekunden geschlagen oder getroffen worden. */
    private static boolean inCombat(LocalPlayer p) {
        if (p.hurtTime > 0) lastHurtTick = p.tickCount;
        if (lastAttackTick > p.tickCount) lastAttackTick = -1000; // neue Welt
        if (lastHurtTick > p.tickCount) lastHurtTick = -1000;
        return p.tickCount - lastAttackTick < 100 || p.tickCount - lastHurtTick < 100;
    }

    /** gapple: 0 = Essen, 1 = Goldapfel nach Einstellung, 2 = nur verzauberter Goldapfel. */
    private static int bestFoodSlot(LocalPlayer p, int gapple) {
        var inv = p.getInventory();
        int best = -1;
        int bestScore = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            int score;
            if (gapple > 0) {
                if (!isGapple(st)) continue;
                boolean ench = st.is(Items.ENCHANTED_GOLDEN_APPLE);
                if (gapple == 2 && !ench) continue;
                score = ench == (autoGapOrder == 0) ? 2 : 1;
            } else {
                FoodProperties food = st.get(DataComponents.FOOD);
                if (food == null || badFood(st)) continue;
                if (isGapple(st) && !autoEatGapples) continue;
                score = food.nutrition();
            }
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private static void runEating(Minecraft mc, LocalPlayer p) {
        var inv = p.getInventory();
        if (eating) {
            eatTicks++;
            boolean done = eatTicks > 5 && !p.isUsingItem();
            if (done || eatTicks > 100) {
                mc.options.keyUse.setDown(false);
                if (eatPrevSlot >= 0) inv.setSelectedSlot(eatPrevSlot);
                eating = false;
                eatPrevSlot = -1;
            } else {
                mc.options.keyUse.setDown(true);
            }
            return;
        }
        boolean fight = inCombat(p);
        if (p.isUsingItem() || p.isCreative()) return;
        int slot = -1;
        if (autoGap && p.getHealth() <= autoGapHealth) slot = bestFoodSlot(p, 1);
        if (slot < 0 && autoGap && autoGapFire && p.isOnFire() && !p.hasEffect(MobEffects.FIRE_RESISTANCE)) {
            slot = bestFoodSlot(p, 2);
        }
        if (slot < 0 && autoEat && !(autoEatNoCombat && fight)) {
            int food = p.getFoodData().getFoodLevel();
            boolean hungry = food <= autoEatHunger;
            boolean heal = autoEatHealth > 0 && p.getHealth() <= autoEatHealth && food < 20;
            if (hungry || heal) slot = bestFoodSlot(p, 0);
        }
        if (slot < 0) return;
        eatPrevSlot = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        mc.options.keyUse.setDown(true);
        eating = true;
        eatTicks = 0;
    }

    private static boolean fishWarned;

    /** Angel hat nur noch wenige Einsaetze? */
    private static boolean rodLow(ItemStack st) {
        return st.isDamageableItem() && st.getMaxDamage() - st.getDamageValue() <= 5;
    }

    /** Legt eine andere, heile Angel in die Hand. false = keine da. */
    private static boolean swapRod(LocalPlayer p) {
        var inv = p.getInventory();
        int sel = inv.getSelectedSlot();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (i == sel || !st.is(Items.FISHING_ROD) || rodLow(st)) continue;
            if (i < 9) {
                inv.setSelectedSlot(i);
            } else {
                click(p, menuSlot(i), sel, "SWAP");
            }
            return true;
        }
        return false;
    }

    private static void runAutoFish(Minecraft mc, LocalPlayer p) {
        if (!p.getMainHandItem().is(Items.FISHING_ROD)) return;
        FishingHook hook = p.fishing;
        if (hook == null) {
            if (fishCooldown > 0 && --fishCooldown == 0) {
                if (autoFishSwap && rodLow(p.getMainHandItem())) {
                    if (swapRod(p)) {
                        fishCooldown = 3; // kurz warten, dann mit der neuen Angel auswerfen
                    } else {
                        fishCooldown = -1; // lieber aufhoeren, als die Angel kaputt zu machen
                        if (!fishWarned) {
                            fishWarned = true;
                            p.sendSystemMessage(Lang.literal("§e1912: "
                                    + Lang.t("Auto Fish: Die Angel ist fast kaputt und es gibt keine andere.")));
                        }
                    }
                    return;
                }
                fishWarned = false;
                mc.gameMode.useItem(p, InteractionHand.MAIN_HAND); // neu auswerfen
                fishCooldown = -1;
            }
            return;
        }
        // Biss: der Schwimmer wird ruckartig nach unten gezogen
        Vec3 v = hook.getDeltaMovement();
        if (hook.isInWater() && v.y < -0.12 && Math.abs(v.x) < 0.05 && Math.abs(v.z) < 0.05) {
            mc.gameMode.useItem(p, InteractionHand.MAIN_HAND); // einholen
            fishCooldown = Math.max(1, autoFishDelay);
        }
    }

    private static boolean hasMending(ItemStack st) {
        for (var holder : st.getEnchantments().keySet()) {
            if (holder.is(Enchantments.MENDING)) return true;
        }
        return false;
    }

    /** Auto Mend: beschaedigte Mending-Items in die zweite Hand, damit XP sie repariert. */
    private static void runAutoMend(LocalPlayer p) {
        var inv = p.getInventory();
        ItemStack off = p.getOffhandItem();
        if (!off.isEmpty() && (!off.isDamaged() || !hasMending(off))) return;
        if (!off.isEmpty() && off.isDamaged()) return; // wird gerade repariert
        for (int i = autoMendHotbar ? 0 : 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isDamaged() || !hasMending(st)) continue;
            int left = (st.getMaxDamage() - st.getDamageValue()) * 100 / Math.max(1, st.getMaxDamage());
            if (left >= autoMendBelow) continue;
            click(p, menuSlot(i), 40, "SWAP");
            return;
        }
    }

    private static void runAutoReplenish(LocalPlayer p) {
        var inv = p.getInventory();
        for (int h = 0; h < 9; h++) {
            ItemStack hot = inv.getItem(h);
            if (hot.isEmpty() || !hot.isStackable() || hot.getCount() > autoReplenishMin) continue;
            for (int i = 9; i < 36; i++) {
                ItemStack st = inv.getItem(i);
                if (st.isEmpty() || !ItemStack.isSameItemSameComponents(st, hot)) continue;
                // aufnehmen, auf den Hotbar-Stapel legen, Rest zuruecklegen
                click(p, menuSlot(i), 0, "PICKUP");
                click(p, menuSlot(h), 0, "PICKUP");
                if (!p.inventoryMenu.getCarried().isEmpty()) click(p, menuSlot(i), 0, "PICKUP");
                return; // ein Nachfuellen pro Tick reicht
            }
        }
        // zweite Hand (Menue-Slot 45), nur aus dem Inventar, nicht aus der Hotbar
        ItemStack off = p.getOffhandItem();
        if (!autoReplenishOffhand || off.isEmpty() || !off.isStackable() || off.getCount() > autoReplenishMin) return;
        for (int i = 9; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || !ItemStack.isSameItemSameComponents(st, off)) continue;
            click(p, menuSlot(i), 0, "PICKUP");
            click(p, 45, 0, "PICKUP");
            if (!p.inventoryMenu.getCarried().isEmpty()) click(p, menuSlot(i), 0, "PICKUP");
            return;
        }
    }

    private static int respawnCmdWait = 0;

    private static void runAutoRespawn(Minecraft mc, LocalPlayer p) {
        if (!(mc.gui.screen() instanceof DeathScreen)) {
            respawnTicks = 0;
            // Befehl erst, wenn man wieder in der Welt steht
            if (respawnCmdWait > 0 && p.isAlive() && --respawnCmdWait == 0) {
                MiscMods.sendChat(mc, autoRespawnCommand);
            }
            return;
        }
        respawnCmdWait = 0;
        if (++respawnTicks < autoRespawnDelay) return;
        respawnTicks = 0;
        p.respawn();
        mc.gui.setScreen(null);
        if (!autoRespawnCommand.isBlank()) respawnCmdWait = 40; // 2 Sekunden nach dem Wiederbeleben
    }

    private static boolean hasSilk(ItemStack st) {
        for (var holder : st.getEnchantments().keySet()) {
            if (holder.is(Enchantments.SILK_TOUCH)) return true;
        }
        return false;
    }

    /** Bloecke, fuer die Behutsamkeit gewuenscht ist (nach Einstellung). */
    private static boolean silkBlock(BlockState state) {
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (path.contains("glass") || path.equals("ice") || path.endsWith("_ice")) return true;
        return autoToolSilk >= 2 && path.endsWith("_ore");
    }

    /** Werkzeug fuer Sonderfaelle (Behutsamkeit, Schwert fuer Spinnweben); -1 = wie immer das schnellste. */
    private static int specialTool(LocalPlayer p, BlockState state) {
        var inv = p.getInventory();
        if (autoToolWebSword && state.is(net.minecraft.world.level.block.Blocks.COBWEB)) {
            for (int i = 0; i < 9; i++) {
                ItemStack st = inv.getItem(i);
                if (usableTool(st) && BuiltInRegistries.ITEM.getKey(st.getItem()).getPath().endsWith("_sword")) {
                    return i;
                }
            }
        }
        if (autoToolSilk > 0 && silkBlock(state)) {
            int bestSlot = -1;
            float best = -1f;
            for (int i = 0; i < 9; i++) {
                ItemStack st = inv.getItem(i);
                if (!usableTool(st) || !hasSilk(st)) continue;
                if (state.requiresCorrectToolForDrops() && !st.isCorrectToolForDrops(state)) continue;
                float s = st.getDestroySpeed(state);
                if (s > best) {
                    best = s;
                    bestSlot = i;
                }
            }
            return bestSlot;
        }
        return -1;
    }

    private static boolean usableTool(ItemStack st) {
        return !autoToolSave || !st.isDamageableItem() || st.getMaxDamage() - st.getDamageValue() > 10;
    }

    private static void runAutoTool(Minecraft mc, LocalPlayer p) {
        var inv = p.getInventory();
        boolean mining = mc.gui.screen() == null && mc.options.keyAttack.isDown()
                && mc.hitResult instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK;
        if (!mining) {
            if (autoToolSwitchBack && toolPrevSlot >= 0) {
                inv.setSelectedSlot(toolPrevSlot);
                toolPrevSlot = -1;
            }
            return;
        }
        if (p.isCreative()) return;
        BlockState state = mc.level.getBlockState(((BlockHitResult) mc.hitResult).getBlockPos());
        int cur = inv.getSelectedSlot();
        float best = usableTool(inv.getItem(cur)) ? inv.getItem(cur).getDestroySpeed(state) : 0f;
        int bestSlot = cur;
        int special = specialTool(p, state);
        if (special >= 0) {
            bestSlot = special;
        } else {
            for (int i = 0; i < 9; i++) {
                ItemStack st = inv.getItem(i);
                if (!usableTool(st)) continue;
                float s = st.getDestroySpeed(state);
                if (s > best + 0.01f) {
                    best = s;
                    bestSlot = i;
                }
            }
        }
        if (bestSlot != cur) {
            if (toolPrevSlot < 0) toolPrevSlot = cur;
            inv.setSelectedSlot(bestSlot);
        }
    }

    private static final String[] CHEST_ORDER = {"netherite", "diamond", "iron", "copper", "golden", "chainmail", "leather"};

    private static int chestRank(ItemStack st) {
        String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
        if (!path.endsWith("_chestplate")) return -1;
        for (int i = 0; i < CHEST_ORDER.length; i++) {
            if (path.startsWith(CHEST_ORDER[i])) return CHEST_ORDER.length - i;
        }
        return 0;
    }

    /** Chest Swap: Elytra <-> bester Brustpanzer (Menue-Slot 6 = Brust). */
    private static void runChestSwap(LocalPlayer p) {
        var inv = p.getInventory();
        ItemStack worn = p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
        boolean wantElytra = chestSwapTarget == 1 || (chestSwapTarget == 0 && !worn.is(Items.ELYTRA));
        if (chestSwapTarget == 1 && worn.is(Items.ELYTRA)) return;   // schon an
        if (chestSwapTarget == 2 && chestRank(worn) >= 0) return;    // schon an
        int found = -1;
        int bestRank = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (wantElytra) {
                if (st.is(Items.ELYTRA)) {
                    found = i;
                    break;
                }
            } else {
                int r = chestRank(st);
                if (r > bestRank) {
                    bestRank = r;
                    found = i;
                }
            }
        }
        if (found < 0) {
            p.sendSystemMessage(Lang.literal("1912: Chest Swap - nichts zum Tauschen gefunden"));
            return;
        }
        click(p, menuSlot(found), 0, "PICKUP");
        click(p, 6, 0, "PICKUP");
        click(p, menuSlot(found), 0, "PICKUP");
    }

    private static void runExpThrower(Minecraft mc, LocalPlayer p) {
        if (++expTicks < expThrowerDelay) return;
        expTicks = 0;
        float pitch = p.getXRot();
        p.setXRot(90f); // nach unten werfen, damit die Kugeln bei einem landen
        useFromHotbar(mc, p, st -> st.is(Items.EXPERIENCE_BOTTLE));
        p.setXRot(pitch);
    }

    private static void runFakePlayer(Minecraft mc, LocalPlayer p) {
        // Dimension gewechselt: der alte Fake Player ist mit der alten Welt weg. Nicht ueber seine ID
        // entfernen - in der neuen Welt koennte ein anderes Wesen dieselbe ID haben.
        if (fake != null && fake.level() != mc.level) fake = null;
        if (fakePlayer && fake == null) {
            try {
                String name = fakeName == null || fakeName.isBlank() ? "FakePlayer" : fakeName.strip();
                fake = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), name));
                fake.copyPosition(p);
                fake.setYHeadRot(p.getYHeadRot());
                if (fakeCopyInv) fake.getInventory().replaceWith(p.getInventory());
                fake.setHealth(Math.max(1, Math.min(20, fakeHealth)));
                mc.level.addEntity(fake);
            } catch (RuntimeException e) {
                fake = null;
                fakePlayer = false;
                p.sendSystemMessage(Lang.literal("1912: Fake Player konnte nicht erstellt werden"));
            }
        } else if (!fakePlayer && fake != null) {
            mc.level.removeEntity(fake.getId(), Entity.RemovalReason.DISCARDED);
            fake = null;
        }
    }

    private static void runMiddleClick(Minecraft mc, LocalPlayer p) {
        Item want = switch (middleClickMode) {
            case 1 -> Items.FIREWORK_ROCKET;
            case 2 -> Items.EXPERIENCE_BOTTLE;
            default -> Items.ENDER_PEARL;
        };
        useFromHotbar(mc, p, st -> st.is(want));
    }

    /** Multitask: abbauen und angreifen, waehrend man isst oder blockt. */
    private static void runMultitask(Minecraft mc, LocalPlayer p, boolean attackDown, boolean attackPressed) {
        if (!p.isUsingItem() || !attackDown) return;
        HitResult hit = mc.hitResult;
        if (multitaskMine && hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) {
            mc.gameMode.continueDestroyBlock(bh.getBlockPos(), bh.getDirection());
            p.swing(InteractionHand.MAIN_HAND);
        } else if (multitaskAttack && attackPressed && hit instanceof EntityHitResult eh
                && !Friends.protect(eh.getEntity())) {
            mc.gameMode.attack(p, eh.getEntity());
            p.swing(InteractionHand.MAIN_HAND);
        }
    }

    private static void runNoStatusEffects(LocalPlayer p) {
        if (nseBlindness) p.removeEffect(MobEffects.BLINDNESS);
        if (nseDarkness) p.removeEffect(MobEffects.DARKNESS);
        if (nseNausea) p.removeEffect(MobEffects.NAUSEA);
        if (nseLevitation) p.removeEffect(MobEffects.LEVITATION);
        if (nseSlowness) p.removeEffect(MobEffects.SLOWNESS);
        if (nseMiningFatigue) p.removeEffect(MobEffects.MINING_FATIGUE);
    }

    private static void runReach(LocalPlayer p) {
        AttributeInstance blocks = p.getAttribute(Attributes.BLOCK_INTERACTION_RANGE);
        AttributeInstance entities = p.getAttribute(Attributes.ENTITY_INTERACTION_RANGE);
        if (blocks == null || entities == null) return;
        if (reach) {
            if (blocks.getBaseValue() != reachBlocks) blocks.setBaseValue(reachBlocks);
            if (entities.getBaseValue() != reachEntities) entities.setBaseValue(reachEntities);
            reachApplied = true;
        } else if (reachApplied) {
            blocks.setBaseValue(4.5);
            entities.setBaseValue(3.0);
            reachApplied = false;
        }
    }

    private static void runRotation(LocalPlayer p) {
        if (rotYawMode == 1) {
            p.setYRot(rotYaw);
        } else if (rotYawMode == 2) {
            p.setYRot(Math.round(p.getYRot() / 45f) * 45f);
        }
        if (rotPitchMode == 1) p.setXRot(rotPitch);
    }

    private static void runSpeedMine(Minecraft mc) {
        if (destroyProgressField == null || isDestroyingField == null) return;
        try {
            if (!isDestroyingField.getBoolean(mc.gameMode)) {
                lastProgress = -1f;
                return;
            }
            float cur = destroyProgressField.getFloat(mc.gameMode);
            if (lastProgress >= 0f && cur > lastProgress) {
                float boosted = cur + (cur - lastProgress) * (speedMinePercent / 100f - 1f);
                cur = Math.min(boosted, 1f);
                destroyProgressField.setFloat(mc.gameMode, cur);
            }
            lastProgress = cur;
        } catch (ReflectiveOperationException | RuntimeException e) {
            lastProgress = -1f;
        }
    }

    /** No Mining Trace: vom GameRendererMixin nach dem Zielen aufgerufen. */
    public static void afterPick(Minecraft mc) {
        if (!noMiningTrace || mc.player == null || !(mc.hitResult instanceof EntityHitResult)) return;
        if (noMiningTraceTools && mc.player.getMainHandItem().getDestroySpeed(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()) <= 1f) {
            return;
        }
        double range = mc.player.blockInteractionRange();
        HitResult block = mc.player.pick(range, 1f, false);
        if (block.getType() == HitResult.Type.BLOCK) mc.hitResult = block;
    }

    // ---------- Einstellungs-Menues (stehen in PlayerScreens.java) ----------

    public static Screen screen(String module, Screen parent) {
        return PlayerScreens.screen(module, parent);
    }
}
