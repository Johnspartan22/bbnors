package org.bbnors.api.sim;

import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.CollisionMap;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.InterfaceLayout;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.MenuEntry;
import org.bbnors.api.model.MenuModel;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.PlayerStats;
import org.bbnors.api.model.Skill;
import org.bbnors.api.model.Tile;
import org.bbnors.api.model.Widget;
import org.bbnors.api.path.GridPathFinder;
import org.bbnors.core.geom.Rect;
import org.bbnors.core.geom.Vec2;
import org.bbnors.core.random.Rng;
import org.bbnors.core.time.Clock;
import org.bbnors.engine.camera.CameraModel;
import org.bbnors.engine.camera.SimulatedCamera;
import org.bbnors.engine.input.InputBackend;
import org.bbnors.engine.input.MouseButton;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * A small, self-contained game world implementing both {@link GameClient} (what scripts read)
 * and {@link InputBackend} (what the engine writes). It is the reference adapter, the
 * integration-test fixture and the demo target, and it has nothing to do with any real client.
 *
 * <p>World: a 40×30 tile region with a fence, a bank booth, a cluster of trees that deplete and
 * respawn, and wandering chickens. The local player walks one tile per 600 ms tick along A*
 * paths. Rendering is a rotated, anisotropic top-down projection (34 px/tile across, 20 px/tile
 * ahead), so the camera yaw genuinely affects what is on screen. There is a minimap, a 28-slot
 * inventory, a bank interface and an OSRS-style right-click menu (opens at the cursor, closes
 * when the cursor leaves it).
 *
 * <p>All state is guarded by {@code this}. Entities are live views.
 */
public final class SimulatedGame implements GameClient, InputBackend {

    public static final int BASE_X = 3200;
    public static final int BASE_Y = 3200;
    public static final int WIDTH = 40;
    public static final int HEIGHT = 30;
    public static final long TICK_NANOS = 600_000_000L;

    public static final int LOGS = 1511;
    public static final int AXE = 1351;
    public static final int FEATHER = 314;

    private static final Rect VIEWPORT = new Rect(4, 4, 512, 334);
    private static final Rect MINIMAP = new Rect(555, 10, 144, 144);
    private static final Rect INVENTORY = new Rect(553, 205, 180, 260);
    private static final Rect BANK_UI = new Rect(20, 20, 480, 300);
    private static final double SCALE_X = 34;
    private static final double SCALE_Y = 20;
    private static final double MM_SCALE = 4;
    private static final int MENU_WIDTH = 140;
    private static final int MENU_HEADER = 19;
    private static final int MENU_ROW = 15;

    private final Rng rng;
    private final SimulatedCamera camera;
    private final GridPathFinder pathFinder = new GridPathFinder(64);
    private final Layout layout = new Layout();
    private final Menu menu = new Menu();
    private final Set<Long> blocked = new HashSet<>();

    private int tick;
    private final SimPlayer player;
    private final List<SimNpc> npcs = new ArrayList<>();
    private final List<SimObject> objects = new ArrayList<>();
    private final List<SimGroundItem> ground = new ArrayList<>();
    private final Item[] inventory = new Item[28];
    private final List<Item> bank = new ArrayList<>();
    private final List<Item> equipment = new ArrayList<>();
    private boolean bankOpen;

    private int mouseX;
    private int mouseY;
    private boolean menuOpen;
    private Rect menuRect;
    private List<MenuEntry> menuEntries = List.of();
    private List<Runnable> menuActions = List.of();

    // statistics for tests / demos
    private int logsChopped;
    private int itemsBanked;
    private int misclicks;
    private Consumer<String> messages = m -> { };

    // stats + chat (2026-12-01)
    private static final int CHAT_LIMIT = 100;
    private final int[] realLevel = new int[Skill.count()];
    private final int[] boostedLevel = new int[Skill.count()];
    private final int[] experience = new int[Skill.count()];
    private int runEnergy = 100;
    private int poisonValue;
    private final ArrayDeque<ChatMessage> chat = new ArrayDeque<>();
    private long chatSeq;

    public SimulatedGame(Clock clock, long seed) {
        this.rng = new Rng(seed);
        this.camera = new SimulatedCamera(clock, 0, 300, 1.0);
        this.player = new SimPlayer(new Tile(BASE_X + 8, BASE_Y + 8));
        initStats();
        buildWorld();
        buildServices();
    }

    /** Registers the 600 ms game tick on a scheduler (typically {@link SimulationClock#scheduler()}). */
    public void attach(org.bbnors.engine.timing.TaskScheduler scheduler) {
        scheduler.scheduleAtFixedRate(TICK_NANOS, TICK_NANOS, this::advanceTick);
    }

    private void buildWorld() {
        // fence along y = BASE_Y + 14 with a 3-tile gap at x = 18..20
        for (int x = 0; x < 30; x++) {
            if (x < 18 || x > 20) {
                blocked.add(key(BASE_X + x, BASE_Y + 14));
            }
        }
        objects.add(new SimObject(10_355, "Bank booth", new Tile(BASE_X + 5, BASE_Y + 5), List.of("Bank", "Examine"), 34, 30, 10));
        int[][] trees = {{14, 20}, {17, 22}, {21, 19}, {24, 23}, {12, 24}, {19, 26}};
        for (int[] t : trees) {
            objects.add(new SimObject(1276, "Tree", new Tile(BASE_X + t[0], BASE_Y + t[1]), List.of("Chop down", "Examine"), 36, 54, 22));
        }
        for (SimObject o : objects) {
            blocked.add(key(o.tile.x(), o.tile.y()));
        }
        for (int i = 0; i < 4; i++) {
            npcs.add(new SimNpc(i, new Tile(BASE_X + 9 + i * 2, BASE_Y + 10)));
        }
        inventory[0] = item(AXE, "Bronze axe", 1, 0);
    }

    private static long key(int x, int y) {
        return ((long) x << 32) | (y & 0xffffffffL);
    }

    private static Item item(int id, String name, int qty, int slot) {
        List<String> actions = id == AXE || PICKAXE_IDS.contains(id) ? List.of("Wield", "Use", "Drop", "Examine") : List.of("Use", "Drop", "Examine");
        return new Item(id, name, qty, slot, actions);
    }

    public void setMessageListener(Consumer<String> l) {
        messages = l;
    }

    // ------------------------------------------------------------------ stats + chat

    private void initStats() {
        for (Skill sk : Skill.values()) {
            int xp = sk == Skill.HITPOINTS ? 1154 : 0;   // a fresh account: 10 HP, everything else 1
            experience[sk.ordinal()] = xp;
            realLevel[sk.ordinal()] = levelForXp(xp);
            boostedLevel[sk.ordinal()] = realLevel[sk.ordinal()];
        }
    }

    /** OSRS level for an XP amount (1..99). */
    public static int levelForXp(int xp) {
        int level = 1;
        double points = 0;
        for (int lvl = 1; lvl < 99; lvl++) {
            points += Math.floor(lvl + 300 * Math.pow(2, lvl / 7.0));
            if ((int) Math.floor(points / 4) > xp) break;
            level = lvl + 1;
        }
        return level;
    }

    private void gainXp(Skill sk, int amount) {
        int i = sk.ordinal();
        int oldReal = realLevel[i];
        experience[i] += amount;
        realLevel[i] = levelForXp(experience[i]);
        boostedLevel[i] += realLevel[i] - oldReal;  // a level-up raises the current level too
        if (realLevel[i] > oldReal) levelUp(sk, realLevel[i]);
    }

    /**
     * As in OSRS: a level-up shows the level-up box in the chatbox and interrupts the current
     * skilling action (production stops, chopping stops). Clicking on or continuing clears it.
     */
    private void levelUp(Skill sk, int level) {
        gameMessage("Congratulations, you've just advanced your " + sk.displayName() + " level. You are now level " + level + ".");
        closeChatInterfaces();
        SimWidget root = new SimWidget(GROUP_LEVEL_UP, 0).bounds(CHATBOX_RECT);
        root.add(new SimWidget(GROUP_LEVEL_UP, LEVEL_UP_TEXT)
                .text("Congratulations, you just advanced a " + sk.displayName() + " level.<br>Your " + sk.displayName() + " level is now " + level + ".")
                .bounds(chat(100, 20, 320, 40)));
        root.add(new SimWidget(GROUP_LEVEL_UP, LEVEL_UP_CONTINUE).text("<col=0000ff>Click here to continue</col>")
                .bounds(chat(170, 100, 170, 16)).click("Continue", this::continueChat));
        openGroups.put(GROUP_LEVEL_UP, root);
        continueHandler = () -> { };
        levelUpInterrupt = true;   // applied at the end of this tick, after the action that levelled
    }

    private boolean levelUpInterrupt;

    private void applyLevelUpInterrupt() {
        if (!levelUpInterrupt) return;
        levelUpInterrupt = false;
        makingRemaining = 0;
        player.chopping = null;
        player.animation = -1;
    }

    /** Records a game message in the chat history and forwards it to the message listener. */
    private void gameMessage(String text) {
        chat.addLast(new ChatMessage(++chatSeq, tick, ChatMessage.Type.GAME, "", text));
        while (chat.size() > CHAT_LIMIT) examineSeqs.remove(chat.removeFirst().seq());
        messages.accept(text);
    }

    /** Seqs of buffered messages that answered an "Examine" (as RuneLite's examine message types do). */
    private final java.util.Set<Long> examineSeqs = new java.util.HashSet<>();
    private boolean marksExamine = true;

    private void examineMessage(String text) {
        gameMessage(text);
        examineSeqs.add(chatSeq);
    }

    @Override
    public synchronized boolean marksExamineMessages() {
        return marksExamine;
    }

    @Override
    public synchronized boolean isExamineMessage(ChatMessage m) {
        return marksExamine && m != null && examineSeqs.contains(m.seq());
    }

    /** Pretend to be a client that cannot tell examine answers from other game messages (tests). */
    public synchronized void setMarksExamineMessages(boolean marks) {
        marksExamine = marks;
    }

    @Override
    public synchronized PlayerStats stats() {
        PlayerStats.Builder b = PlayerStats.builder().tick(tick).runEnergy(runEnergy).runEnabled(true)
                .specialPercent(100).world(301).poisonValue(poisonValue);
        for (Skill sk : Skill.values()) {
            int i = sk.ordinal();
            b.skill(sk, realLevel[i], boostedLevel[i], experience[i]);
        }
        return b.build();
    }

    @Override
    public synchronized List<ChatMessage> chatMessages() {
        return List.copyOf(chat);
    }

    /** Sets a skill's base XP (level follows) and current level (tests: boosts, drains, damage). */
    public synchronized void setSkill(Skill sk, int xp, int boosted) {
        experience[sk.ordinal()] = xp;
        realLevel[sk.ordinal()] = levelForXp(xp);
        boostedLevel[sk.ordinal()] = boosted;
    }

    /** Deals {@code amount} damage to the local player (HP floors at 0). */
    public synchronized void damage(int amount) {
        int i = Skill.HITPOINTS.ordinal();
        boostedLevel[i] = Math.max(0, boostedLevel[i] - amount);
    }

    /** Sets the poison varp value (see {@link PlayerStats#poisonValue()}). */
    public synchronized void setPoison(int value) {
        poisonValue = value;
    }

    public synchronized void setRunEnergy(int value) {
        runEnergy = value;
    }

    /** Injects a chat line (tests). */
    public synchronized void addGameMessage(String text) {
        gameMessage(text);
    }

    /** Injects any chat line, e.g. public chat from another player (tests: noise must not count as a reaction). */
    public synchronized void addChatMessage(ChatMessage.Type type, String sender, String text) {
        chat.addLast(new ChatMessage(++chatSeq, tick, type, sender, text));
        while (chat.size() > CHAT_LIMIT) chat.removeFirst();
    }

    private int droppedKeys;

    /** The next {@code n} typed characters are lost, like a missed keystroke (tests). */
    public synchronized void dropKeystrokes(int n) {
        droppedKeys = n;
    }

    private int ignoreServerResponses;
    private Runnable onLeftPress;
    private final java.util.ArrayDeque<Integer> productionYields = new java.util.ArrayDeque<>();
    private int failNextProductions;

    /** The next production actions yield these amounts instead of the usual 15 (variable yields; tests). */
    public synchronized void setProductionYields(int... yields) {
        productionYields.clear();
        for (int y : yields) productionYields.add(y);
    }

    /** The next {@code n} production actions use up their materials and make nothing (burnt / failed; tests). */
    public synchronized void failNextProductions(int n) {
        failNextProductions = n;
    }

    /** Stops the current production silently, as being attacked or clicked away would (tests). */
    public synchronized void interruptProduction() {
        makingRemaining = 0;
        player.animation = -1;
    }
    private int leftPressesUntilHook;

    /**
     * Runs {@code r} on the {@code nth} left press from now (1 = the next one), on the same tick
     * and before the press is handled: e.g. an earlier action's late answer arriving just as a
     * new click is made (tests).
     */
    public synchronized void onLeftPress(int nth, Runnable r) {
        leftPressesUntilHook = nth;
        onLeftPress = r;
    }

    /** The next batch of server responses is lost: the click is taken but the game never answers (tests). */
    public synchronized void ignoreNextServerResponse() {
        ignoreServerResponses++;
    }

    /** Shows the level-up box for {@code sk} as if a previous action had just levelled it (tests). */
    public synchronized void showLevelUp(Skill sk) {
        levelUp(sk, realLevel[sk.ordinal()]);
    }

    /** Shows (ratio 0..1) or hides (-1) the local player's health bar, as when being hit (tests). */
    public synchronized void setPlayerHealthBar(double ratio) {
        player.healthBar = ratio;
    }

    /** Sets the local player's animation directly (tests: an animation already running before an action). */
    public synchronized void setPlayerAnimation(int animation) {
        player.animation = animation;
    }

    // ------------------------------------------------------------------ tick

    /** Advances the world by one game tick. */
    public synchronized void advanceTick() {
        tick++;
        if (!pending.isEmpty()) {
            List<Runnable> run = new ArrayList<>(pending);
            pending.clear();
            if (ignoreServerResponses > 0) {
                ignoreServerResponses--;   // the server never answers this batch (test hook)
            } else {
                run.forEach(Runnable::run);
            }
        }
        player.step();
        stepProduction();
        applyLevelUpInterrupt();
        for (SimNpc n : npcs) {
            n.step();
        }
        for (SimObject o : objects) {
            if (o.depletedUntil > 0 && tick >= o.depletedUntil) {
                o.depletedUntil = 0;
            }
        }
        ground.removeIf(g -> tick - g.spawnTick > 200);
    }

    // ------------------------------------------------------------------ projection

    private double theta() {
        return camera.yaw() * 2 * Math.PI / camera.yawRange();
    }

    private Vec2 project(double dx, double dy, Vec2 center, double sx, double sy) {
        double t = theta();
        double c = Math.cos(t);
        double s = Math.sin(t);
        double rx = dx * c - dy * s;
        double ry = dx * s + dy * c;
        return new Vec2(center.x() + rx * sx, center.y() - ry * sy);
    }

    private Tile unproject(double px, double py, Vec2 center, double sx, double sy) {
        double rx = (px - center.x()) / sx;
        double ry = (center.y() - py) / sy;
        double t = theta();
        double c = Math.cos(t);
        double s = Math.sin(t);
        double dx = c * rx + s * ry;
        double dy = -s * rx + c * ry;
        Tile me = player.tile;
        return new Tile(me.x() + (int) Math.round(dx), me.y() + (int) Math.round(dy));
    }

    @Override
    public synchronized Vec2 tileToScreen(Tile t) {
        Vec2 p = project(t.x() - player.tile.x(), t.y() - player.tile.y(), VIEWPORT.center(), SCALE_X, SCALE_Y);
        return VIEWPORT.contains(p) ? p : null;
    }

    @Override
    public synchronized Vec2 tileToMinimap(Tile t) {
        Vec2 p = project(t.x() - player.tile.x(), t.y() - player.tile.y(), MINIMAP.center(), MM_SCALE, MM_SCALE);
        return p.distance(MINIMAP.center()) <= MINIMAP.width() / 2 - 2 ? p : null;
    }

    private Rect boundsAt(Tile t, double w, double h, double lift) {
        if (bankOpen) {
            return null;
        }
        Vec2 p = tileToScreen(t);
        if (p == null) {
            return null;
        }
        Rect r = Rect.centered(p.add(new Vec2(0, -lift)), w, h);
        return VIEWPORT.contains(new Vec2(r.x(), r.y())) && VIEWPORT.contains(new Vec2(r.x() + r.width(), r.y() + r.height())) ? r : null;
    }

    // ------------------------------------------------------------------ GameClient

    @Override public boolean loggedIn() { return true; }
    @Override public synchronized int tick() { return tick; }
    @Override public Player localPlayer() { return player; }
    @Override public synchronized List<Npc> npcs() {
        List<Npc> out = new ArrayList<>(npcs);
        out.addAll(serviceNpcs);   // service NPCs never step: no rng use, existing runs unchanged
        return out;
    }
    @Override public List<Player> players() { return List.of(player); }
    @Override public synchronized List<GameObject> objects() { return List.copyOf(objects); }
    @Override public synchronized List<GroundItem> groundItems() { return List.copyOf(ground); }
    @Override public int inventoryCapacity() { return 28; }
    @Override public synchronized List<Item> equipment() { return List.copyOf(equipment); }
    @Override public synchronized boolean bankOpen() { return bankOpen; }
    @Override public synchronized List<Item> bank() { return List.copyOf(bank); }
    @Override public MenuModel menu() { return menu; }
    @Override public InterfaceLayout layout() { return layout; }
    @Override public CameraModel camera() { return camera; }

    @Override
    public synchronized List<Item> inventory() {
        List<Item> out = new ArrayList<>();
        for (Item i : inventory) {
            if (i != null) {
                out.add(bankOpen ? new Item(i.id(), i.name(), i.quantity(), i.slot(), List.of("Deposit-1", "Deposit-All"), i.noted(), i.stackable()) : i);
            }
        }
        return out;
    }

    @Override
    public synchronized Optional<Widget> widget(int group, int child) {
        if (group == 12 && bankOpen) {
            if (child == 1) return Optional.of(new Widget(12, 1, "Deposit inventory", layout.bankDepositInventory(), true, List.of()));
            if (child == 2) return Optional.of(new Widget(12, 2, "Close", layout.bankClose(), true, List.of()));
        }
        return Optional.empty();
    }

    @Override
    public CollisionMap collision() {
        return (x, y, plane) -> {
            if (x < BASE_X || y < BASE_Y || x >= BASE_X + WIDTH || y >= BASE_Y + HEIGHT || plane != 0) {
                return false;
            }
            synchronized (SimulatedGame.this) {
                return !blocked.contains(key(x, y));
            }
        };
    }

    // ------------------------------------------------------------------ input

    @Override
    public synchronized void mouseMove(int x, int y) {
        mouseX = x;
        mouseY = y;
        camera.mouseMove(x, y);
        if (menuOpen && !menuRect.inset(-10).contains(new Vec2(x, y))) {
            closeMenu();
        }
    }

    @Override
    public synchronized void mousePress(MouseButton button) {
        camera.mousePress(button);
        Vec2 p = new Vec2(mouseX, mouseY);
        if (button == MouseButton.LEFT) {
            if (onLeftPress != null && --leftPressesUntilHook <= 0) {
                Runnable hook = onLeftPress;
                onLeftPress = null;
                hook.run();   // same tick as the press, before the click is handled
            }
            int selBefore = selectedSlot;
            if (menuOpen) {
                for (int i = 0; i < menuEntries.size(); i++) {
                    if (menuEntries.get(i).bounds().contains(p)) {
                        Runnable r = menuActions.get(i);
                        closeMenu();
                        r.run();
                        consumeSelection(selBefore);
                        return;
                    }
                }
                closeMenu();
                return;
            }
            List<Option> opts = optionsAt(p);
            if (opts.isEmpty()) {
                misclicks++;
            } else {
                opts.get(0).run().run();
            }
            consumeSelection(selBefore);
        } else if (button == MouseButton.RIGHT) {
            openMenu(p);
        }
    }

    /** A click while an item is selected uses it (or cancels it): the selection is gone afterwards. */
    private void consumeSelection(int selBefore) {
        if (selBefore >= 0 && selectedSlot == selBefore) selectedSlot = -1;
    }

    @Override
    public synchronized void mouseRelease(MouseButton button) {
        camera.mouseRelease(button);
    }

    @Override
    public void mouseWheel(int notches) {
    }

    @Override
    public synchronized void keyPress(int keyCode, char keyChar) {
        camera.keyPress(keyCode, keyChar);
        char c = keyChar != java.awt.event.KeyEvent.CHAR_UNDEFINED ? keyChar
                : (keyCode >= java.awt.event.KeyEvent.VK_0 && keyCode <= java.awt.event.KeyEvent.VK_9 ? (char) keyCode : 0);
        if (inputOpen) {
            if (c >= '0' && c <= '9' && droppedKeys > 0) {
                droppedKeys--;
                return;
            }
            if (c >= '0' && c <= '9' && inputText.length() < 10) inputText.append(c);
            else if (keyCode == java.awt.event.KeyEvent.VK_BACK_SPACE && inputText.length() > 0) inputText.setLength(inputText.length() - 1);
            else if (keyCode == java.awt.event.KeyEvent.VK_ENTER) submitInput();
            return;
        }
        if (keyCode == java.awt.event.KeyEvent.VK_SPACE && continueHandler != null) {
            continueChat();
        } else if (c >= '1' && c <= '9' && c - '1' < optionHandlers.size()) {
            chooseOption(optionHandlers.get(c - '1'));
        }
    }

    @Override
    public synchronized void keyRelease(int keyCode, char keyChar) {
        camera.keyRelease(keyCode, keyChar);
    }

    // ------------------------------------------------------------------ menu / click resolution

    private record Option(String name, String target, Runnable run) { }

    private List<Option> optionsAt(Vec2 p) {
        List<Option> out = new ArrayList<>();
        if (bankOpen && BANK_UI.contains(p)) {
            if (layout.bankDepositInventory().contains(p)) {
                out.add(new Option("Deposit inventory", "", this::depositInventory));
            } else if (layout.bankClose().contains(p)) {
                out.add(new Option("Close", "", () -> bankOpen = false));
            } else {
                for (int i = 0; i < bank.size(); i++) {
                    if (layout.bankSlot(i).contains(p)) {
                        Item it = bank.get(i);
                        out.add(new Option("Withdraw-1", it.name(), () -> withdraw(it.id(), 1)));
                        out.add(new Option("Withdraw-All", it.name(), () -> withdraw(it.id(), Integer.MAX_VALUE)));
                    }
                }
            }
            return out;
        }
        SimWidget hitWidget = interfaceHit(p);
        if (hitWidget != null) {
            addWidgetOptions(hitWidget, out);
            return out;
        }
        if (modalOpen() && MODAL.contains(p)) {
            return out;   // dead area of an open shop / tanner window
        }
        if (inputOpen && CHATBOX_RECT.contains(p)) {
            return out;
        }
        if (INVENTORY.contains(p)) {
            for (int s = 0; s < 28; s++) {
                if (inventory[s] != null && layout.inventorySlot(s).contains(p)) {
                    Item it = inventory[s];
                    int slot = s;
                    if (bankOpen) {
                        out.add(new Option("Deposit-1", it.name(), () -> deposit(it.id(), 1)));
                        out.add(new Option("Deposit-All", it.name(), () -> deposit(it.id(), Integer.MAX_VALUE)));
                    } else if (selectedSlot >= 0 && inventory[selectedSlot] != null) {
                        Item sel = inventory[selectedSlot];
                        int src = selectedSlot;
                        // Clicking the selected item itself just clears the selection.
                        out.add(new Option("Use", sel.name() + " -> " + it.name(), slot == src ? () -> { } : () -> useItemOnItem(src, slot)));
                    } else {
                        for (String a : it.actions()) {
                            out.add(new Option(a, it.name(), () -> itemAction(slot, a)));
                        }
                    }
                }
            }
            return out;
        }
        if (MINIMAP.contains(p)) {
            if (p.distance(MINIMAP.center()) <= MINIMAP.width() / 2) {
                Tile t = unproject(p.x(), p.y(), MINIMAP.center(), MM_SCALE, MM_SCALE);
                out.add(new Option("Walk here", "", () -> {
                    closeTransient();
                    player.walkTo(t, null);
                }));
            }
            return out;
        }
        if (!VIEWPORT.contains(p) || bankOpen || modalOpen()) {
            return out;
        }
        // entities: nearer to the camera (larger screen y) are on top
        List<SimEntity> hits = new ArrayList<>();
        for (SimNpc n : npcs) if (n.boundsUnlocked() != null && n.boundsUnlocked().contains(p)) hits.add(n);
        for (SimObject o : objects) if (o.boundsUnlocked() != null && o.boundsUnlocked().contains(p)) hits.add(o);
        for (SimGroundItem g : ground) if (g.boundsUnlocked() != null && g.boundsUnlocked().contains(p)) hits.add(g);
        for (ServiceNpc n : serviceNpcs) if (n.boundsUnlocked() != null && n.boundsUnlocked().contains(p)) hits.add(n);
        hits.sort((a, b) -> Double.compare(b.boundsUnlocked().center().y(), a.boundsUnlocked().center().y()));
        if (selectedSlot >= 0 && inventory[selectedSlot] != null) {
            String sel = inventory[selectedSlot].name();
            int src = selectedSlot;
            for (SimEntity e : hits) {
                if (!(e instanceof SimGroundItem)) out.add(new Option("Use", sel + " -> " + e.name, () -> useItemOnEntity(src, e)));
            }
        } else {
            for (SimEntity e : hits) {
                for (String a : e.actionsUnlocked()) {
                    if (!a.equals("Examine")) {
                        out.add(new Option(a, e.name, () -> entityAction(e, a)));
                    }
                }
            }
        }
        Tile t = unproject(p.x(), p.y(), VIEWPORT.center(), SCALE_X, SCALE_Y);
        out.add(new Option("Walk here", "", () -> {
            if (!pending.isEmpty() || !openGroups.isEmpty()) closeTransient();
            player.walkTo(t, null);
        }));
        return out;
    }

    private void openMenu(Vec2 p) {
        List<Option> opts = new ArrayList<>(optionsAt(p));
        opts.add(new Option("Cancel", "", () -> { }));
        double x = Math.max(0, Math.min(765 - MENU_WIDTH, p.x() - MENU_WIDTH / 2.0));
        double y = Math.max(0, p.y() - 2);
        menuRect = new Rect(x, y, MENU_WIDTH, MENU_HEADER + MENU_ROW * opts.size());
        List<MenuEntry> named = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (int i = 0; i < opts.size(); i++) {
            named.add(new MenuEntry(opts.get(i).name(), opts.get(i).target(), new Rect(x, y + MENU_HEADER + i * MENU_ROW, MENU_WIDTH, MENU_ROW)));
            actions.add(opts.get(i).run());
        }
        menuEntries = named;
        menuActions = actions;
        menuOpen = true;
    }

    private void closeMenu() {
        menuOpen = false;
        menuEntries = List.of();
        menuActions = List.of();
        menuRect = null;
    }

    private final class Menu implements MenuModel {
        @Override
        public boolean isOpen() {
            synchronized (SimulatedGame.this) {
                return menuOpen;
            }
        }

        @Override
        public List<MenuEntry> entries() {
            synchronized (SimulatedGame.this) {
                return List.copyOf(menuEntries);
            }
        }

        @Override
        public Optional<MenuEntry> hovered() {
            synchronized (SimulatedGame.this) {
                if (menuOpen) return Optional.empty();
                List<Option> o = optionsAt(new Vec2(mouseX, mouseY));
                return o.isEmpty() ? Optional.empty() : Optional.of(new MenuEntry(o.get(0).name(), o.get(0).target(), null));
            }
        }
    }

    // ------------------------------------------------------------------ actions

    private void entityAction(SimEntity e, String action) {
        switch (action) {
            case "Chop down" -> player.walkTo(e.tile, () -> player.startChopping((SimObject) e));
            case "Mine" -> player.walkTo(e.tile, () -> player.startMining((SimRock) e));
            case "Deposit" -> player.walkTo(e.tile, this::showDepositBox);
            case "Bank" -> player.walkTo(e.tile, () -> bankOpen = true);
            case "Open" -> {
                if (e instanceof SimDoor door) player.walkTo(e.tile, () -> openDoor(door));
                else gameMessage("Nothing interesting happens.");
            }
            case "Attack" -> player.walkTo(e.tile, () -> player.startAttacking((SimNpc) e));
            case "Take" -> player.walkTo(e.tile, () -> take((SimGroundItem) e));
            case "Talk-to" -> {
                closeTransient();
                player.walkTo(e.tile, () -> talkTo(e));
            }
            case "Trade" -> {
                closeTransient();
                player.walkTo(e.tile, () -> trade(e));
            }
            default -> gameMessage("Nothing interesting happens.");
        }
    }

    private void itemAction(int slot, String action) {
        Item it = inventory[slot];
        if (it == null) return;
        switch (action) {
            case "Drop" -> {
                inventory[slot] = null;
                ground.add(new SimGroundItem(it.id(), it.name(), it.quantity(), player.tile, tick));
            }
            case "Use" -> selectedSlot = slot;
            // The server answers an examine on the next tick, marked as an examine response.
            case "Examine" -> pending.add(() -> examineMessage(examineText(it)));
            case "Wield" -> {
                inventory[slot] = null;
                equipment.removeIf(e -> e.slot() == 3);
                equipment.add(new Item(it.id(), it.name(), 1, 3, List.of("Remove")));
            }
            default -> gameMessage("Nothing interesting happens.");
        }
    }

    private boolean addItem(int id, String name, int qty) {
        for (int s = 0; s < 28; s++) {
            if (inventory[s] == null) {
                inventory[s] = item(id, name, qty, s);
                return true;
            }
        }
        return false;
    }

    private int freeSlots() {
        int n = 0;
        for (Item i : inventory) if (i == null) n++;
        return n;
    }

    private void deposit(int id, int amount) {
        int left = amount;
        for (int s = 0; s < 28 && left > 0; s++) {
            if (inventory[s] != null && inventory[s].id() == id) {
                Item it = inventory[s];
                inventory[s] = null;
                left -= it.quantity();
                bankAdd(it);
            }
        }
    }

    private void depositInventory() {
        for (int s = 0; s < 28; s++) {
            if (inventory[s] != null) {
                bankAdd(inventory[s]);
                inventory[s] = null;
            }
        }
    }

    private void bankAdd(Item it) {
        itemsBanked += it.quantity();
        for (int i = 0; i < bank.size(); i++) {
            Item b = bank.get(i);
            if (b.id() == it.id()) {
                bank.set(i, new Item(b.id(), b.name(), b.quantity() + it.quantity(), i, List.of("Withdraw-1", "Withdraw-All")));
                return;
            }
        }
        bank.add(new Item(it.id(), it.name(), it.quantity(), bank.size(), List.of("Withdraw-1", "Withdraw-All")));
    }

    private void withdraw(int id, int amount) {
        for (int i = 0; i < bank.size(); i++) {
            Item b = bank.get(i);
            if (b.id() != id) continue;
            int n = Math.min(Math.min(amount, b.quantity()), freeSlots());
            for (int k = 0; k < n; k++) addItem(b.id(), b.name(), 1);
            int rest = b.quantity() - n;
            if (rest > 0) {
                bank.set(i, new Item(b.id(), b.name(), rest, i, b.actions()));
            } else {
                bank.remove(i);
                for (int j = i; j < bank.size(); j++) {
                    Item x = bank.get(j);
                    bank.set(j, new Item(x.id(), x.name(), x.quantity(), j, x.actions()));
                }
            }
            return;
        }
    }

    private void take(SimGroundItem g) {
        if (ground.contains(g) && addItem(g.id, g.name, g.quantity)) {
            ground.remove(g);
        }
    }

    private boolean hasAxe() {
        for (Item i : inventory) if (i != null && i.id() == AXE) return true;
        return equipment.stream().anyMatch(e -> e.id() == AXE);
    }

    // ------------------------------------------------------------------ statistics

    public synchronized int logsChopped() { return logsChopped; }
    public synchronized int itemsBanked() { return itemsBanked; }
    public synchronized int misclicks() { return misclicks; }
    public synchronized Vec2 mousePosition() { return new Vec2(mouseX, mouseY); }

    /** Teleports the player (tests). */
    public synchronized void setPlayerTile(Tile t) {
        player.tile = t;
        player.path.clear();
    }

    // ------------------------------------------------------------------ entities

    // ================================================================== interfaces, dialogue, services (2026-12-02)
    //
    // Mirrors how the real client behaves so the API's waits are exercised: client-side things
    // (selecting an item, typing into the input, choosing a Make-X quantity) happen at once;
    // server responses (the next dialogue line, an interface opening, items changing) happen on
    // the next game tick. Group / component numbers follow OSRS (they are the sim's own constants;
    // the API only sees them through knownGroup / knownComponent).

    public static final int GROUP_BANK = 12;
    public static final int GROUP_INVENTORY = 149;
    public static final int GROUP_CHATBOX = 162;
    public static final int GROUP_PLAYER_CHAT = 217;
    public static final int GROUP_OPTIONS = 219;
    public static final int GROUP_NPC_CHAT = 231;
    public static final int GROUP_MAKE_X = 270;
    public static final int GROUP_SHOP = 300;
    public static final int GROUP_TANNING = 324;
    public static final int GROUP_LEVEL_UP = 233;
    private static final int LEVEL_UP_TEXT = 1, LEVEL_UP_CONTINUE = 2;

    public static final int COINS = 995;
    public static final int COWHIDE = 1739;
    public static final int LEATHER = 1741;
    public static final int HARD_LEATHER = 1743;
    public static final int IRON_ORE = 440;
    public static final int IRON_ORE_NOTED = 441;
    public static final int KNIFE = 946;
    public static final int ARROW_SHAFT = 52;
    public static final int BRONZE_PICKAXE = 1265;

    private static final int CHAT_NAME = 4, CHAT_CONTINUE = 5, CHAT_TEXT = 6;
    private static final int OPTIONS_LIST = 1;
    private static final int MES_LAYER = 0x27, MES_TEXT = 0x2b, MES_INPUT = 0x3a;
    private static final Rect CHATBOX_RECT = new Rect(7, 345, 506, 130);
    private static final int MODAL_X = 60, MODAL_Y = 30;
    private static final Rect MODAL = new Rect(MODAL_X, MODAL_Y, 400, 280);
    /** Bronze, iron, steel, mithril, adamant, rune pickaxe: wieldable. */
    private static final Set<Integer> PICKAXE_IDS = Set.of(1265, 1267, 1269, 1273, 1271, 1275);

    /** Open interfaces (other than the always-open chatbox / inventory / bank), group -> root. */
    private final java.util.Map<Integer, SimWidget> openGroups = new java.util.LinkedHashMap<>();
    /** Server responses to run at the start of the next tick. */
    private final List<Runnable> pending = new ArrayList<>();
    private final List<ServiceNpc> serviceNpcs = new ArrayList<>();
    private int selectedSlot = -1;
    private boolean inputOpen;
    private String inputPrompt = "";
    private final StringBuilder inputText = new StringBuilder();
    private java.util.function.IntConsumer inputHandler;
    private boolean inputServerSide;
    private Runnable continueHandler;
    private List<Runnable> optionHandlers = List.of();
    private int makeXQuantity = 1;
    private int makingRemaining;
    private int makingCooldown;
    private String makingWhat = "";

    private void buildServices() {
        serviceNpcs.add(new ServiceNpc(2320, "Tanner", new Tile(BASE_X + 32, BASE_Y + 6), List.of("Talk-to", "Trade", "Examine")));
        serviceNpcs.add(new ServiceNpc(1614, "Phials", new Tile(BASE_X + 35, BASE_Y + 6), List.of("Talk-to", "Examine")));
        serviceNpcs.add(new ServiceNpc(2813, "Shop keeper", new Tile(BASE_X + 38, BASE_Y + 6), List.of("Talk-to", "Trade", "Examine")));
    }

    // ------------------------------------------------------------------ GameClient: interfaces

    @Override
    public synchronized Set<Integer> openInterfaces() {
        Set<Integer> s = new HashSet<>(openGroups.keySet());
        s.add(GROUP_CHATBOX);
        s.add(GROUP_INVENTORY);
        if (bankOpen) s.add(GROUP_BANK);
        return s;
    }

    @Override
    public synchronized Optional<org.bbnors.api.model.InterfaceTree> interfaceTree(int group) {
        SimWidget root;
        if (group == GROUP_CHATBOX) root = chatboxRoot();
        else if (group == GROUP_INVENTORY) root = inventoryRoot();
        else if (group == GROUP_BANK && bankOpen) root = bankRoot();
        else root = openGroups.get(group);
        if (root == null) return Optional.empty();
        return Optional.of(new org.bbnors.api.model.InterfaceTree(group, tick, List.of(root.toNode(-1, false))));
    }

    @Override
    public int knownGroup(org.bbnors.api.model.KnownInterface kind) {
        return switch (kind) {
            case DIALOGUE_NPC -> GROUP_NPC_CHAT;
            case DIALOGUE_PLAYER -> GROUP_PLAYER_CHAT;
            case DIALOGUE_OPTIONS -> GROUP_OPTIONS;
            case LEVEL_UP -> GROUP_LEVEL_UP;
            case CHATBOX -> GROUP_CHATBOX;
            case MAKE_X -> GROUP_MAKE_X;
            case TANNING -> GROUP_TANNING;
            case SHOP -> GROUP_SHOP;
            case BANK -> GROUP_BANK;
            case DEPOSIT_BOX -> GROUP_DEPOSIT_BOX;
            case INVENTORY -> GROUP_INVENTORY;
            default -> -1;   // sprite / message / level-up / anvil boxes are not simulated
        };
    }

    @Override
    public int knownComponent(org.bbnors.api.model.KnownComponent c) {
        return switch (c) {
            case NPC_NAME -> pack(GROUP_NPC_CHAT, CHAT_NAME);
            case NPC_TEXT -> pack(GROUP_NPC_CHAT, CHAT_TEXT);
            case NPC_CONTINUE -> pack(GROUP_NPC_CHAT, CHAT_CONTINUE);
            case PLAYER_NAME -> pack(GROUP_PLAYER_CHAT, CHAT_NAME);
            case PLAYER_TEXT -> pack(GROUP_PLAYER_CHAT, CHAT_TEXT);
            case PLAYER_CONTINUE -> pack(GROUP_PLAYER_CHAT, CHAT_CONTINUE);
            case OPTIONS_LIST -> pack(GROUP_OPTIONS, OPTIONS_LIST);
            case LEVEL_UP_TEXT -> pack(GROUP_LEVEL_UP, LEVEL_UP_TEXT);
            case LEVEL_UP_CONTINUE -> pack(GROUP_LEVEL_UP, LEVEL_UP_CONTINUE);
            case INPUT_LAYER -> pack(GROUP_CHATBOX, MES_LAYER);
            case INPUT_PROMPT -> pack(GROUP_CHATBOX, MES_TEXT);
            case INPUT_TEXT -> pack(GROUP_CHATBOX, MES_INPUT);
            default -> -1;
        };
    }

    @Override
    public synchronized Optional<Item> selectedItem() {
        return selectedSlot >= 0 && inventory[selectedSlot] != null ? Optional.of(inventory[selectedSlot]) : Optional.empty();
    }

    @Override
    public synchronized boolean selectionActive() {
        return selectedSlot >= 0;
    }

    private static int pack(int group, int child) {
        return org.bbnors.api.model.WidgetNode.pack(group, child);
    }

    // ------------------------------------------------------------------ test hooks

    /** Puts an item in the inventory (stacks if stackable). Returns false if there is no room. */
    public synchronized boolean giveItem(int id, String name, int qty, boolean noted, boolean stackable) {
        if (stackable) {
            for (int s = 0; s < 28; s++) {
                Item i = inventory[s];
                if (i != null && i.id() == id) {
                    inventory[s] = new Item(id, name, i.quantity() + qty, s, i.actions(), noted, true);
                    return true;
                }
            }
            for (int s = 0; s < 28; s++) {
                if (inventory[s] == null) {
                    inventory[s] = new Item(id, name, qty, s, List.of("Use", "Drop", "Examine"), noted, true);
                    return true;
                }
            }
            return false;
        }
        for (int n = 0; n < qty; n++) {
            boolean placed = false;
            for (int s = 0; s < 28 && !placed; s++) {
                if (inventory[s] == null) {
                    inventory[s] = new Item(id, name, 1, s, List.of("Use", "Drop", "Examine"), false, false);
                    placed = true;
                }
            }
            if (!placed) return false;
        }
        return true;
    }

    /** Empties the inventory (tests that need exact free-slot counts). */
    public synchronized void clearInventory() {
        java.util.Arrays.fill(inventory, null);
        selectedSlot = -1;
    }

    /** Opens an NPC dialogue line directly (tests). */
    public synchronized void showNpcDialogue(String npc, String text) {
        npcChat(npc, text, () -> { });
    }

    /** Opens the tanning interface directly (tests). */
    public synchronized void openTanning() {
        showTanning();
    }

    // ------------------------------------------------------------------ interface helpers

    private boolean modalOpen() {
        return openGroups.containsKey(GROUP_TANNING) || openGroups.containsKey(GROUP_SHOP) || openGroups.containsKey(GROUP_DEPOSIT_BOX);
    }

    private SimWidget interfaceHit(Vec2 p) {
        SimWidget best = null;
        for (SimWidget root : openGroups.values()) {
            SimWidget w = root.hit(p, false);
            if (w != null) best = w;
        }
        if (inputOpen) return null;   // the input layer covers the chatbox
        return best;
    }

    private void addWidgetOptions(SimWidget w, List<Option> out) {
        if (!w.ops.isEmpty()) {
            String target = org.bbnors.api.model.WidgetNode.plain(w.name);
            for (java.util.Map.Entry<String, Runnable> e : w.ops.entrySet()) out.add(new Option(e.getKey(), target, e.getValue()));
        } else if (w.onClick != null) {
            out.add(new Option(w.clickVerb, "", w.onClick));
        }
    }

    /** The server answers next tick: the current chat line stays up until then, then is replaced. */
    private void later(Runnable r) {
        pending.add(() -> {
            closeChatInterfaces();
            r.run();
        });
    }

    private void closeChatInterfaces() {
        openGroups.remove(GROUP_NPC_CHAT);
        openGroups.remove(GROUP_PLAYER_CHAT);
        openGroups.remove(GROUP_OPTIONS);
        openGroups.remove(GROUP_MAKE_X);
        openGroups.remove(GROUP_LEVEL_UP);
        continueHandler = null;
        optionHandlers = List.of();
    }

    /** Moving or clicking the world closes dialogues and interfaces and stops production (as in game). */
    private void closeTransient() {
        closeChatInterfaces();
        openGroups.remove(GROUP_TANNING);
        openGroups.remove(GROUP_SHOP);
        openGroups.remove(GROUP_DEPOSIT_BOX);
        inputOpen = false;
        makingRemaining = 0;
    }

    private Rect chat(double dx, double dy, double w, double h) {
        return new Rect(CHATBOX_RECT.x() + dx, CHATBOX_RECT.y() + dy, w, h);
    }

    private void npcChat(String npc, String text, Runnable next) {
        chatLine(GROUP_NPC_CHAT, npc, text, next);
    }

    private void playerChat(String text, Runnable next) {
        chatLine(GROUP_PLAYER_CHAT, player.name, text, next);
    }

    private void chatLine(int group, String speaker, String text, Runnable next) {
        closeChatInterfaces();
        SimWidget root = new SimWidget(group, 0).bounds(CHATBOX_RECT);
        root.add(new SimWidget(group, CHAT_NAME).text("<col=800000>" + speaker + "</col>").bounds(chat(120, 8, 300, 16)));
        root.add(new SimWidget(group, CHAT_CONTINUE).text("<col=0000ff>Click here to continue</col>").bounds(chat(170, 100, 170, 16))
                .click("Continue", () -> continueChat()));
        root.add(new SimWidget(group, CHAT_TEXT).text(text).bounds(chat(120, 30, 300, 60)));
        openGroups.put(group, root);
        continueHandler = next;
    }

    private void continueChat() {
        Runnable next = continueHandler;
        if (next == null) return;
        continueHandler = null;   // one response per line, even if clicked twice
        later(next);
    }

    private void showOptions(String title, List<String> labels, List<Runnable> handlers) {
        closeChatInterfaces();
        SimWidget root = new SimWidget(GROUP_OPTIONS, 0).bounds(CHATBOX_RECT);
        SimWidget list = new SimWidget(GROUP_OPTIONS, OPTIONS_LIST).bounds(CHATBOX_RECT);
        list.add(new SimWidget(GROUP_OPTIONS, OPTIONS_LIST, 0).text("<col=800000>" + title + "</col>").bounds(chat(150, 6, 200, 16)));
        for (int i = 0; i < labels.size(); i++) {
            Runnable h = handlers.get(i);
            list.add(new SimWidget(GROUP_OPTIONS, OPTIONS_LIST, i + 1).text(labels.get(i)).bounds(chat(100, 26 + i * 20, 300, 16))
                    .click("Continue", () -> chooseOption(h)));
        }
        root.add(list);
        openGroups.put(GROUP_OPTIONS, root);
        optionHandlers = List.copyOf(handlers);
    }

    private void chooseOption(Runnable h) {
        if (optionHandlers.isEmpty()) return;
        optionHandlers = List.of();
        later(h);
    }

    /** Shows "Enter amount:". Client-side handlers run on Enter; server-side ones next tick. */
    private void openInput(String prompt, java.util.function.IntConsumer handler, boolean serverSide) {
        inputOpen = true;
        inputPrompt = prompt;
        inputText.setLength(0);
        inputHandler = handler;
        inputServerSide = serverSide;
    }

    private void submitInput() {
        inputOpen = false;
        if (inputText.length() == 0) return;
        int v = (int) Math.min(Integer.MAX_VALUE, Long.parseLong(inputText.toString()));
        java.util.function.IntConsumer h = inputHandler;
        if (inputServerSide) pending.add(() -> h.accept(v));
        else h.accept(v);
    }

    private SimWidget chatboxRoot() {
        SimWidget root = new SimWidget(GROUP_CHATBOX, 0).bounds(CHATBOX_RECT);
        SimWidget layer = new SimWidget(GROUP_CHATBOX, MES_LAYER).bounds(CHATBOX_RECT).hidden(!inputOpen);
        layer.add(new SimWidget(GROUP_CHATBOX, MES_TEXT).text(inputPrompt).bounds(chat(150, 30, 200, 16)));
        layer.add(new SimWidget(GROUP_CHATBOX, MES_INPUT).text(inputText + "*").bounds(chat(150, 50, 200, 16)));
        root.add(layer);
        return root;
    }

    private SimWidget inventoryRoot() {
        SimWidget root = new SimWidget(GROUP_INVENTORY, 0).bounds(INVENTORY);
        for (int s = 0; s < 28; s++) {
            Item i = inventory[s];
            SimWidget w = new SimWidget(GROUP_INVENTORY, 0, s).bounds(layout.inventorySlot(s));
            if (i != null) w.item(i.id(), i.quantity()).name("<col=ff9040>" + i.name() + "</col>");
            root.add(w);
        }
        return root;
    }

    private SimWidget bankRoot() {
        SimWidget root = new SimWidget(GROUP_BANK, 0).bounds(BANK_UI);
        root.add(new SimWidget(GROUP_BANK, 1).text("Deposit inventory").bounds(layout.bankDepositInventory()).click("Deposit inventory", this::depositInventory));
        root.add(new SimWidget(GROUP_BANK, 2).text("Close").bounds(layout.bankClose()).click("Close", () -> bankOpen = false));
        return root;
    }

    // ------------------------------------------------------------------ items: selection, use, examine

    private int count(int id) {
        int n = 0;
        for (Item i : inventory) if (i != null && i.id() == id) n += i.quantity();
        return n;
    }

    /** Removes {@code qty} of item {@code id} (from stacks or single slots). */
    private void remove(int id, int qty) {
        for (int s = 0; s < 28 && qty > 0; s++) {
            Item i = inventory[s];
            if (i == null || i.id() != id) continue;
            int take = Math.min(qty, i.quantity());
            qty -= take;
            inventory[s] = i.quantity() - take <= 0 ? null
                    : new Item(i.id(), i.name(), i.quantity() - take, s, i.actions(), i.noted(), i.stackable());
            if (inventory[s] == null && selectedSlot == s) selectedSlot = -1;
        }
    }

    private static String examineText(Item i) {
        if (i.noted()) return "Swap this note at any bank for the equivalent item.";
        return switch (i.id()) {
            case KNIFE -> "A dangerous looking knife.";
            case LOGS -> "Logs cut from a tree.";
            case COINS -> "Lovely money!";
            case AXE -> "A woodcutter's axe.";
            default -> "It's " + (i.name().matches("(?i)^[aeiou].*") ? "an " : "a ") + i.name().toLowerCase() + ".";
        };
    }

    private void useItemOnItem(int src, int dst) {
        Item a = inventory[src], b = inventory[dst];
        if (a == null || b == null) return;
        boolean knifeLogs = (a.id() == KNIFE && b.id() == LOGS) || (a.id() == LOGS && b.id() == KNIFE);
        pending.add(() -> {
            if (knifeLogs) {
                openMakeX("What would you like to make?", List.of("Arrow shafts", "Shortbow (u)"),
                        List.of(this::makeArrowShafts, q -> gameMessage("You need a Fletching level of 5 to make that.")));
            } else {
                gameMessage("Nothing interesting happens.");
            }
        });
    }

    private void useItemOnEntity(int slot, SimEntity e) {
        Item it = inventory[slot];
        if (it == null) return;
        closeTransient();
        player.walkTo(e.tile, () -> {
            Item cur = inventory[slot];
            if (cur == null || cur.id() != it.id()) return;
            if (e instanceof ServiceNpc && e.name.equals("Phials") && cur.noted()) {
                phialsOptions(cur);
            } else {
                gameMessage("Nothing interesting happens.");
            }
        });
    }

    // ------------------------------------------------------------------ Make-X (fletching)

    private void openMakeX(String title, List<String> products, List<java.util.function.IntConsumer> makers) {
        closeChatInterfaces();
        SimWidget root = new SimWidget(GROUP_MAKE_X, 0).bounds(CHATBOX_RECT);
        root.add(new SimWidget(GROUP_MAKE_X, 5).text(title).bounds(chat(150, 4, 220, 16)));
        int[][] q = {{7, 1}, {8, 5}, {9, 10}, {11, -1}, {12, Integer.MAX_VALUE}};
        String[] qLabel = {"1", "5", "10", "X", "All"};
        for (int i = 0; i < q.length; i++) {
            int amount = q[i][1];
            Runnable set = amount == -1 ? () -> openInput("Enter amount:", v -> makeXQuantity = v, false) : () -> makeXQuantity = amount;
            root.add(new SimWidget(GROUP_MAKE_X, q[i][0]).text(qLabel[i]).bounds(chat(300 + i * 40, 26, 34, 20)).click("Select", set));
        }
        for (int i = 0; i < products.size(); i++) {
            java.util.function.IntConsumer maker = makers.get(i);
            root.add(new SimWidget(GROUP_MAKE_X, 15 + i).name("<col=ff9040>" + products.get(i) + "</col>")
                    .item(i == 0 ? ARROW_SHAFT : 50, 1).bounds(chat(20 + i * 120, 55, 100, 65))
                    .op("Make", () -> {
                        int amount = makeXQuantity;
                        openGroups.remove(GROUP_MAKE_X);
                        pending.add(() -> maker.accept(amount));
                    }));
        }
        openGroups.put(GROUP_MAKE_X, root);
    }

    private void makeArrowShafts(int amount) {
        makingWhat = "Arrow shafts";
        makingRemaining = amount;
        makingCooldown = 1;
        player.animation = 1248;
    }

    private void stepProduction() {
        if (makingRemaining <= 0) return;
        if (--makingCooldown > 0) return;
        if (count(LOGS) == 0) {
            makingRemaining = 0;
            player.animation = -1;
            gameMessage("You have run out of logs.");
            return;
        }
        remove(LOGS, 1);
        if (failNextProductions > 0) {
            failNextProductions--;   // materials used up, nothing made (like a burnt fish)
            gameMessage("You slip and ruin the wood.");
        } else {
            int yield = productionYields.isEmpty() ? 15 : productionYields.poll();
            giveItem(ARROW_SHAFT, "Arrow shaft", yield, false, true);
            gameMessage("You carefully cut the wood into " + yield + " arrow shafts.");
        }
        gainXp(Skill.FLETCHING, 5);
        makingRemaining--;
        makingCooldown = 2;
        if (makingRemaining == 0 || count(LOGS) == 0) player.animation = -1;
    }

    /** What the sim is producing right now ("" when idle). */
    public synchronized String producing() {
        return makingRemaining > 0 ? makingWhat : "";
    }

    // ------------------------------------------------------------------ service NPCs

    private void talkTo(SimEntity e) {
        switch (e.name) {
            case "Tanner" -> npcChat("Tanner", "Greetings friend. I am a manufacturer of leather.", this::tannerOptions);
            case "Phials" -> npcChat("Phials", "Hello there. Use your banknotes on me and I'll exchange them for 5 coins each.", () -> { });
            case "Shop keeper" -> npcChat("Shop keeper", "Can I help you at all?", () -> showOptions("Select an Option",
                    List.of("Yes please. What are you selling?", "No thanks."),
                    List.of(this::showShop, () -> playerChat("No thanks.", () -> { }))));
            default -> gameMessage("Nothing interesting happens.");
        }
    }

    private void tannerOptions() {
        showOptions("Select an Option", List.of("Can I buy some leather then?", "Leather is rather weak stuff."),
                List.of(() -> playerChat("Can I buy some leather then?", () -> npcChat("Tanner",
                                "I make leather from animal hides. Bring me some cowhides and one gold coin per hide.", this::showTanning)),
                        () -> playerChat("Leather is rather weak stuff.", () -> npcChat("Tanner",
                                "Normal leather may be quite weak, but it's very cheap.", () -> { }))));
    }

    private void trade(SimEntity e) {
        switch (e.name) {
            case "Tanner" -> showTanning();
            case "Shop keeper" -> showShop();
            default -> gameMessage("Nothing interesting happens.");
        }
    }

    // ---- tanner

    private void showTanning() {
        closeChatInterfaces();
        SimWidget root = new SimWidget(GROUP_TANNING, 0).bounds(MODAL);
        root.add(new SimWidget(GROUP_TANNING, 0x5b).bounds(new Rect(MODAL.x() + MODAL.width() - 26, MODAL.y() + 4, 22, 22))
                .op("Close", () -> openGroups.remove(GROUP_TANNING)));
        String[] names = {"Soft leather", "Hard leather"};
        int[] cost = {1, 3};
        int[] product = {LEATHER, HARD_LEATHER};
        for (int i = 0; i < 2; i++) {
            Rect b = new Rect(MODAL.x() + 30 + i * 130, MODAL.y() + 60, 110, 90);
            int type = i;
            SimWidget button = new SimWidget(GROUP_TANNING, 0x5c + i).bounds(b);
            for (String q : new String[]{"1", "5", "X", "All"}) {
                int n = q.equals("All") ? Integer.MAX_VALUE : q.equals("X") ? -1 : Integer.parseInt(q);
                button.op("Tan " + q, n == -1
                        ? () -> openInput("Enter amount:", v -> tan(type, v, names[type], cost[type], product[type]), true)
                        : () -> pending.add(() -> tan(type, n, names[type], cost[type], product[type])));
            }
            root.add(button);
            root.add(new SimWidget(GROUP_TANNING, 0x6c + i).text(names[i]).bounds(new Rect(b.x() + 10, b.y() + 60, 90, 14)));
            root.add(new SimWidget(GROUP_TANNING, 0x74 + i).text(cost[i] + " coins").bounds(new Rect(b.x() + 10, b.y() + b.height() + 6, 90, 14)));
        }
        openGroups.put(GROUP_TANNING, root);
    }

    private void tan(int type, int wanted, String name, int cost, int productId) {
        int hides = count(COWHIDE);
        if (hides == 0) {
            gameMessage("You don't have any hides to tan.");
            return;
        }
        int affordable = count(COINS) / cost;
        int n = Math.min(Math.min(wanted, hides), affordable);
        if (n <= 0) {
            gameMessage("You don't have enough coins to tan that many hides.");
            return;
        }
        remove(COINS, n * cost);
        for (int s = 0, done = 0; s < 28 && done < n; s++) {
            if (inventory[s] != null && inventory[s].id() == COWHIDE) {
                inventory[s] = new Item(productId, name.equals("Soft leather") ? "Leather" : "Hard leather", 1, s, List.of("Use", "Drop", "Examine"));
                done++;
            }
        }
        openGroups.remove(GROUP_TANNING);
        gameMessage("The tanner tans " + n + " cowhide" + (n == 1 ? "" : "s") + " for you.");
    }

    // ---- note exchanger

    private void phialsOptions(Item note) {
        int notes = count(note.id());
        showOptions("Select an Option",
                List.of("Exchange '" + note.name() + "': 5 coins", "Exchange 5: 25 coins", "Exchange All: " + notes * 5 + " coins",
                        "Exchange X", "Cancel"),
                List.of(() -> exchange(note, 1), () -> exchange(note, 5), () -> exchange(note, Integer.MAX_VALUE),
                        () -> openInput("Enter amount:", v -> exchange(note, v), true), () -> { }));
    }

    private void exchange(Item note, int wanted) {
        int notes = count(note.id());
        if (notes == 0) return;
        if (freeSlots() == 0) {
            gameMessage("You don't have enough inventory space.");
            return;
        }
        if (count(COINS) < 5) {
            gameMessage("You don't have enough coins.");
            return;
        }
        int n = Math.min(Math.min(wanted, notes), Math.min(freeSlots(), count(COINS) / 5));
        remove(COINS, n * 5);
        remove(note.id(), n);
        int unnoted = note.id() - 1;   // the sim's notes are id + 1, like OSRS
        for (int i = 0; i < n; i++) giveItem(unnoted, note.name(), 1, false, false);
        gameMessage("Phials exchanges " + n + " banknote" + (n == 1 ? "" : "s") + " for you.");
    }

    // ---- shop

    private final int[] shopStock = {5, 10};

    private void showShop() {
        closeChatInterfaces();
        SimWidget root = new SimWidget(GROUP_SHOP, 0).bounds(MODAL);
        root.add(new SimWidget(GROUP_SHOP, 1).text("General Store").bounds(new Rect(MODAL.x() + 140, MODAL.y() + 6, 120, 16)));
        root.add(new SimWidget(GROUP_SHOP, 11).bounds(new Rect(MODAL.x() + MODAL.width() - 26, MODAL.y() + 4, 22, 22))
                .op("Close", () -> openGroups.remove(GROUP_SHOP)));
        SimWidget items = new SimWidget(GROUP_SHOP, 16).bounds(new Rect(MODAL.x() + 20, MODAL.y() + 40, 360, 200));
        int[] ids = {BRONZE_PICKAXE, KNIFE};
        String[] names = {"Bronze pickaxe", "Knife"};
        int[] price = {1, 6};
        for (int i = 0; i < ids.length; i++) {
            int k = i;
            SimWidget w = new SimWidget(GROUP_SHOP, 16, i).item(ids[i], shopStock[i]).name("<col=ff9040>" + names[i] + "</col>")
                    .bounds(new Rect(MODAL.x() + 30 + i * 50, MODAL.y() + 50, 36, 32));
            w.op("Value", () -> pending.add(() -> gameMessage(names[k] + ": currently costs " + price[k] + " coins.")));
            for (int n : new int[]{1, 5, 10}) {
                w.op("Buy " + n, () -> pending.add(() -> buy(k, ids[k], names[k], price[k], n)));
            }
            items.add(w);
        }
        root.add(items);
        openGroups.put(GROUP_SHOP, root);
    }

    private void buy(int k, int id, String name, int price, int wanted) {
        if (freeSlots() == 0) {
            gameMessage("You don't have enough inventory space.");
            return;
        }
        if (count(COINS) < price) {
            gameMessage("You don't have enough coins.");
            return;
        }
        int n = Math.min(Math.min(wanted, shopStock[k]), Math.min(freeSlots(), count(COINS) / price));
        remove(COINS, n * price);
        giveItem(id, name, n, false, false);
        shopStock[k] -= n;
        if (openGroups.containsKey(GROUP_SHOP)) showShop();   // refresh stock numbers
    }

    private final class ServiceNpc extends SimEntity implements Npc {
        final List<String> acts;

        ServiceNpc(int id, String name, Tile tile, List<String> acts) {
            super(id, name, tile);
            this.acts = acts;
        }

        @Override List<String> actionsUnlocked() { return acts; }
        @Override Rect boundsUnlocked() { return boundsAt(tile, 26, 44, 18); }
        @Override public int animation() { return -1; }
        @Override public boolean moving() { return false; }
        @Override public double health() { return -1; }
    }

    private abstract class SimEntity implements org.bbnors.api.model.Entity {
        final int id;
        final String name;
        Tile tile;

        SimEntity(int id, String name, Tile tile) {
            this.id = id;
            this.name = name;
            this.tile = tile;
        }

        abstract Rect boundsUnlocked();

        abstract List<String> actionsUnlocked();

        @Override public int id() { return id; }
        @Override public String name() { synchronized (SimulatedGame.this) { return displayName(); } }
        String displayName() { return name; }
        @Override public Tile tile() { synchronized (SimulatedGame.this) { return tile; } }
        @Override public List<String> actions() { synchronized (SimulatedGame.this) { return actionsUnlocked(); } }
        @Override public Rect screenBounds() { synchronized (SimulatedGame.this) { return boundsUnlocked(); } }
        @Override public boolean valid() { return true; }
    }

    /** A door, gate or trapdoor (tests). A blocking one closes its tile until opened. */
    private final class SimDoor extends SimObject {
        final boolean blocks;
        boolean opened;

        SimDoor(String name, Tile tile, boolean blocks) {
            super(blocks ? 1530 : 1568, name, tile, List.of("Open", "Examine"), 30, 40, 0);
            this.blocks = blocks;
        }

        /** Live, like RuneLite: an opened door is replaced by another object. */
        @Override public boolean valid() { synchronized (SimulatedGame.this) { return !opened; } }
    }

    private void openDoor(SimDoor door) {
        door.opened = true;
        objects.remove(door);
        if (door.blocks) blocked.remove(key(door.tile.x(), door.tile.y()));
        doorsOpened.add(door.name + "@" + (door.tile.x() - BASE_X) + "," + (door.tile.y() - BASE_Y));
    }

    private final List<String> doorsOpened = new ArrayList<>();

    /**
     * Adds a mineable rock, e.g. {@code addRock("Copper rocks", tile, 436, "Copper ore")} (tests).
     * One ore per rock, then it shows as "Rocks" for 8 ticks, as in OSRS. Needs a pickaxe
     * ({@link #BRONZE_PICKAXE} or any item named "... pickaxe", in the inventory or wielded);
     * "Broken pickaxe (...)" does not count.
     */
    public synchronized void addRock(String name, Tile tile, int oreId, String oreName) {
        objects.add(new SimRock(name, tile, oreId, oreName));
        blocked.add(key(tile.x(), tile.y()));
    }

    private boolean hasPickaxe() {
        for (Item i : inventory) if (i != null && usablePickaxe(i)) return true;
        return equipment.stream().anyMatch(SimulatedGame::usablePickaxe);
    }

    private static boolean usablePickaxe(Item i) {
        return !i.name().startsWith("Broken") && (i.id() == BRONZE_PICKAXE || i.name().endsWith(" pickaxe"));
    }

    /** Puts items straight into the bank (tests: e.g. a spare pickaxe). */
    public synchronized void addToBank(int id, String name, int quantity) {
        int banked = itemsBanked;
        bankAdd(new Item(id, name, quantity, 0, List.of()));
        itemsBanked = banked;
    }

    public static final int GROUP_DEPOSIT_BOX = 192;
    private static final Rect DEPOSIT_INV_BUTTON = new Rect(MODAL_X + 300, MODAL_Y + 240, 80, 26);

    /** Adds a "Bank deposit box" (option "Deposit") on {@code tile} (tests). */
    public synchronized void addDepositBox(Tile tile) {
        objects.add(new SimObject(10_529, "Bank deposit box", tile, List.of("Deposit", "Examine"), 30, 30, 3));
        blocked.add(key(tile.x(), tile.y()));
    }

    /** The deposit box window: the inventory as item components with Deposit-N ops, plus buttons. */
    private void showDepositBox() {
        closeChatInterfaces();
        SimWidget root = new SimWidget(GROUP_DEPOSIT_BOX, 0).bounds(MODAL);
        root.add(new SimWidget(GROUP_DEPOSIT_BOX, 1).text("The Bank of Gielinor - Deposit Box")
                .bounds(new Rect(MODAL_X + 100, MODAL_Y + 6, 200, 16)));
        root.add(new SimWidget(GROUP_DEPOSIT_BOX, 2).bounds(new Rect(MODAL_X + MODAL.width() - 26, MODAL_Y + 4, 22, 22))
                .op("Close", () -> openGroups.remove(GROUP_DEPOSIT_BOX)));
        SimWidget items = new SimWidget(GROUP_DEPOSIT_BOX, 24).bounds(new Rect(MODAL_X + 20, MODAL_Y + 30, 360, 200));
        for (int s = 0; s < 28; s++) {
            Item it = inventory[s];
            SimWidget w = new SimWidget(GROUP_DEPOSIT_BOX, 24, s)
                    .bounds(new Rect(MODAL_X + 30 + (s % 7) * 48, MODAL_Y + 40 + (s / 7) * 44, 36, 32));
            if (it != null) {
                w.item(it.id(), it.quantity()).name("<col=ff9040>" + it.name() + "</col>");
                for (int n : new int[]{1, 5, 10}) {
                    w.op("Deposit-" + n, () -> pending.add(() -> { deposit(it.id(), n); refreshDepositBox(); }));
                }
                w.op("Deposit-All", () -> pending.add(() -> { deposit(it.id(), Integer.MAX_VALUE); refreshDepositBox(); }));
            }
            items.add(w);
        }
        root.add(items);
        root.add(new SimWidget(GROUP_DEPOSIT_BOX, 31).bounds(DEPOSIT_INV_BUTTON)
                .op("Deposit inventory", () -> pending.add(() -> { depositInventory(); refreshDepositBox(); })));
        openGroups.put(GROUP_DEPOSIT_BOX, root);
    }

    private void refreshDepositBox() {
        if (openGroups.containsKey(GROUP_DEPOSIT_BOX)) showDepositBox();
    }

    private final class SimRock extends SimObject {
        final int oreId;
        final String oreName;

        SimRock(String name, Tile tile, int oreId, String oreName) {
            super(11_161, name, tile, List.of("Mine", "Prospect", "Examine"), 34, 26, 4);
            this.oreId = oreId;
            this.oreName = oreName;
        }

        /** A mined rock is a different object ("Rocks", id 11391) until it respawns. */
        @Override public int id() { synchronized (SimulatedGame.this) { return depleted() ? 11_391 : id; } }
        @Override String displayName() { return depleted() ? "Rocks" : name; }
        @Override public boolean valid() { synchronized (SimulatedGame.this) { return !depleted(); } }
    }
    private final Set<Long> refuseReach = new HashSet<>();

    /**
     * The game answers "I can't reach that!" for anything at {@code tile}, even though the
     * collision map shows a way: as when the client's map and the server disagree (tests).
     */
    public synchronized void refuseReach(Tile tile) {
        refuseReach.add(key(tile.x(), tile.y()));
    }

    /** Adds a closed door or gate that blocks {@code tile} until opened (tests). */
    public synchronized void addDoor(String name, Tile tile) {
        objects.add(new SimDoor(name, tile, true));
        blocked.add(key(tile.x(), tile.y()));
    }

    /** Adds something openable that does not block the way, e.g. a "Trapdoor" (tests). */
    public synchronized void addDecoyDoor(String name, Tile tile) {
        objects.add(new SimDoor(name, tile, false));
    }

    /** Blocks or frees a tile, to build fences and pens (tests). */
    public synchronized void setBlocked(Tile tile, boolean isBlocked) {
        if (isBlocked) blocked.add(key(tile.x(), tile.y()));
        else blocked.remove(key(tile.x(), tile.y()));
    }

    /** Doors opened so far, as "name@x,y" relative to the sim's base (tests). */
    public synchronized List<String> doorsOpened() {
        return List.copyOf(doorsOpened);
    }

    private class SimObject extends SimEntity implements GameObject {
        final List<String> actions;
        final double w;
        final double h;
        final double lift;
        int depletedUntil;

        SimObject(int id, String name, Tile tile, List<String> actions, double w, double h, double lift) {
            super(id, name, tile);
            this.actions = actions;
            this.w = w;
            this.h = h;
            this.lift = lift;
        }

        boolean depleted() {
            return depletedUntil > 0;
        }

        /** A felled tree is a different object (a stump, id 1342) until it grows back, as in OSRS. */
        @Override public int id() { synchronized (SimulatedGame.this) { return depleted() && id == 1276 ? 1342 : id; } }
        @Override String displayName() { return depleted() ? "Tree stump" : name; }
        @Override List<String> actionsUnlocked() { return depleted() ? List.of("Examine") : actions; }
        @Override Rect boundsUnlocked() { return boundsAt(tile, depleted() ? w * 0.7 : w, depleted() ? h * 0.4 : h, depleted() ? lift * 0.3 : lift); }

        @Override
        public String name() {
            synchronized (SimulatedGame.this) {
                return displayName();
            }
        }
    }

    private final class SimGroundItem extends SimEntity implements GroundItem {
        final int quantity;
        final int spawnTick;

        SimGroundItem(int id, String name, int quantity, Tile tile, int spawnTick) {
            super(id, name, tile);
            this.quantity = quantity;
            this.spawnTick = spawnTick;
        }

        @Override List<String> actionsUnlocked() { return List.of("Take", "Examine"); }
        @Override Rect boundsUnlocked() { return boundsAt(tile, 16, 12, 0); }
        @Override public int quantity() { return quantity; }
        @Override public boolean valid() { synchronized (SimulatedGame.this) { return ground.contains(this); } }
    }

    private final class SimNpc extends SimEntity implements Npc {
        final Tile home;
        final int index;
        int deadUntil;
        int hp = 3;

        SimNpc(int index, Tile home) {
            super(2692, "Chicken", home);
            this.home = home;
            this.index = index;
        }

        @Override public int index() { return index; }

        void step() {
            if (deadUntil > 0) {
                if (tick >= deadUntil) {
                    deadUntil = 0;
                    hp = 3;
                    tile = home;
                }
                return;
            }
            if (rng.chance(0.2)) {
                int dx = rng.nextInt(3) - 1;
                int dy = rng.nextInt(3) - 1;
                Tile n = tile.translate(dx, dy);
                if (n.steps(home) <= 3 && collision().canMove(tile.x(), tile.y(), 0, dx, dy) && !n.equals(player.tile)) {
                    tile = n;
                }
            }
        }

        @Override List<String> actionsUnlocked() { return deadUntil > 0 ? List.of() : List.of("Attack", "Examine"); }
        @Override Rect boundsUnlocked() { return deadUntil > 0 ? null : boundsAt(tile, 24, 30, 12); }
        @Override public int animation() { return -1; }
        @Override public boolean moving() { return false; }
        @Override public double health() { synchronized (SimulatedGame.this) { return hp / 3.0; } }
        @Override public boolean valid() { synchronized (SimulatedGame.this) { return deadUntil == 0; } }
    }

    private final class SimPlayer extends SimEntity implements Player {
        final java.util.ArrayDeque<Tile> path = new java.util.ArrayDeque<>();
        Runnable onArrive;
        SimObject chopping;
        SimRock mining;
        SimNpc fighting;
        int animation = -1;
        double healthBar = -1;

        SimPlayer(Tile t) {
            super(-1, "You", t);
        }

        void walkTo(Tile target, Runnable arrive) {
            chopping = null;
            mining = null;
            fighting = null;
            animation = -1;
            path.clear();
            List<Tile> p = arrive != null ? pathFinder.findAdjacent(collision(), tile, target) : pathFinder.find(collision(), tile, target);
            boolean refused = arrive != null && refuseReach.contains(key(target.x(), target.y()));
            if (refused || p.isEmpty() && !(arrive != null && Math.abs(tile.x() - target.x()) + Math.abs(tile.y() - target.y()) <= 1)) {
                onArrive = null;
                // As in OSRS: an object or NPC that cannot be walked up to gets this answer.
                if (arrive != null) pending.add(() -> gameMessage("I can't reach that!"));
                return;
            }
            path.addAll(p);
            onArrive = arrive;
            if (path.isEmpty() && arrive != null) {
                // Already there: the server still answers on the next tick, never the click's own
                // (Phase 4.1: the API relies on that to ignore stale evidence).
                onArrive = null;
                pending.add(arrive);
            }
        }

        void step() {
            if (!path.isEmpty()) {
                tile = path.poll();
                if (path.isEmpty() && onArrive != null) {
                    Runnable r = onArrive;
                    onArrive = null;
                    r.run();
                }
                return;
            }
            if (chopping != null) {
                if (chopping.depleted() || freeSlots() == 0 || !hasAxe()) {
                    chopping = null;
                    animation = -1;
                } else if (rng.chance(0.3)) {
                    addItem(LOGS, "Logs", 1);
                    logsChopped++;
                    gameMessage("You get some logs.");
                    gainXp(Skill.WOODCUTTING, 25);
                    if (rng.chance(0.25)) {
                        chopping.depletedUntil = tick + 12;
                    }
                }
            }
            if (mining != null) {
                if (mining.depleted() || freeSlots() == 0 || !hasPickaxe()) {
                    mining = null;
                    animation = -1;
                } else if (rng.chance(0.35)) {
                    // As in OSRS: copper, tin, iron... give one ore and the rock depletes.
                    addItem(mining.oreId, mining.oreName, 1);
                    gameMessage("You manage to mine some " + mining.oreName.toLowerCase(java.util.Locale.ROOT).replace(" ore", "") + ".");
                    gainXp(Skill.MINING, 17);
                    mining.depletedUntil = tick + 8;
                    mining = null;
                    animation = -1;
                }
            }
            if (fighting != null) {
                if (fighting.deadUntil > 0) {
                    fighting = null;
                    animation = -1;
                } else if (rng.chance(0.6) && --fighting.hp <= 0) {
                    fighting.deadUntil = tick + 15;
                    ground.add(new SimGroundItem(FEATHER, "Feather", 5, fighting.tile, tick));
                    fighting = null;
                    animation = -1;
                }
            }
        }

        void startChopping(SimObject tree) {
            if (!hasAxe()) {
                gameMessage("You need an axe to chop down this tree.");
                return;
            }
            if (!tree.depleted() && freeSlots() > 0) {
                chopping = tree;
                animation = 879;
            }
        }

        void startMining(SimRock rock) {
            if (!hasPickaxe()) {
                gameMessage("You need a pickaxe to mine this rock. You do not have a pickaxe which you have the Mining level to use.");
                return;
            }
            if (!rock.depleted() && freeSlots() > 0) {
                mining = rock;
                animation = 625;
            }
        }

        void startAttacking(SimNpc n) {
            if (n.deadUntil == 0) {
                fighting = n;
                animation = 422;
            }
        }

        @Override List<String> actionsUnlocked() { return List.of(); }
        @Override Rect boundsUnlocked() { return boundsAt(tile, 24, 40, 16); }
        @Override public int animation() { synchronized (SimulatedGame.this) { return animation; } }
        @Override public boolean moving() { synchronized (SimulatedGame.this) { return !path.isEmpty(); } }
        @Override public double health() { synchronized (SimulatedGame.this) { return healthBar; } }
    }

    private final class Layout implements InterfaceLayout {
        @Override public Rect viewport() { return VIEWPORT; }
        @Override public Rect inventorySlot(int slot) { return new Rect(563 + (slot % 4) * 42, 213 + (slot / 4) * 36, 36, 32); }
        @Override public Rect bankSlot(int index) { return new Rect(40 + (index % 8) * 48, 60 + (index / 8) * 40, 40, 34); }
        @Override public Rect bankDepositInventory() { return new Rect(420, 290, 40, 26); }
        @Override public Rect bankClose() { return new Rect(476, 24, 22, 22); }
        @Override public Rect minimap() { return MINIMAP; }
    }
}
