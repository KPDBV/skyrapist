package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.stash.BotCore;
import com.example.addon.stash.Containers;
import com.example.addon.stash.Discord;
import com.example.addon.stash.Marker;
import com.example.addon.stash.MarkerEditor;
import com.example.addon.stash.Persist;
import com.example.addon.stash.SmelterData;
import com.example.addon.stash.Tasks;
import meteordevelopment.meteorclient.events.meteor.KeyInputEvent;
import meteordevelopment.meteorclient.events.meteor.MouseClickEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.ItemListSetting;
import meteordevelopment.meteorclient.settings.KeybindSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringListSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.misc.input.KeyAction;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CraftingTableBlock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Takes items from your start chest, smelts them in your furnaces, optionally crafts
 * the result into something else, and puts the finished items in your finish chest.
 * Everything it knows is saved, so it continues after a restart.
 */
public class AutoSmelter extends Module {
    private static final String START = "start";
    private static final String FINISH = "finish";
    private static final String FUEL = "fuel";
    private static final String FURNACE = "furnace";
    private static final String CRAFT = "craft";

    private enum HighlightMode {Off, Start, Finish, Fuel, Furnace, Crafting}

    /** input > output | pattern. cells = positions of the ingredient in the pattern. */
    private record CraftRule(String in, String out, int cols, int rows, List<int[]> cells) {
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgHighlight = settings.createGroup("Highlighting");
    private final SettingGroup sgSmelting = settings.createGroup("Smelting");
    private final SettingGroup sgCrafting = settings.createGroup("Crafting & Routing");

    // ---- General ----

    private final Setting<Boolean> paused = sgGeneral.add(new BoolSetting.Builder()
        .name("paused")
        .description("Stop the bot. Highlighting still works.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> notifyProblems = sgGeneral.add(new BoolSetting.Builder()
        .name("discord-problems")
        .description("Post to Discord when something is wrong (no items, no fuel, finish chest full). Uses the Discord settings below.")
        .defaultValue(true)
        .build()
    );

    // ---- Highlighting ----

    private final Setting<HighlightMode> mode = sgHighlight.add(new EnumSetting.Builder<HighlightMode>()
        .name("highlight-mode")
        .description("Start = chests with the items to smelt. Finish = where finished items go. Fuel = optional fuel chest. Furnace = your furnaces. Crafting = a crafting table. Left click to add, left click again to remove, Z to undo. The bot is paused while this is not Off.")
        .defaultValue(HighlightMode.Off)
        .build()
    );

    private final Setting<Keybind> cycleKey = sgHighlight.add(new KeybindSetting.Builder()
        .name("cycle-mode-key")
        .description("Press to switch highlight mode.")
        .defaultValue(Keybind.none())
        .action(this::cycleMode)
        .build()
    );

    private final Setting<SettingColor> startColor = sgHighlight.add(new ColorSetting.Builder()
        .name("start-color").description("Color of start chests.")
        .defaultValue(new SettingColor(0, 170, 255, 60)).build());

    private final Setting<SettingColor> finishColor = sgHighlight.add(new ColorSetting.Builder()
        .name("finish-color").description("Color of finish chests.")
        .defaultValue(new SettingColor(80, 255, 80, 60)).build());

    private final Setting<SettingColor> fuelColor = sgHighlight.add(new ColorSetting.Builder()
        .name("fuel-color").description("Color of the fuel chest.")
        .defaultValue(new SettingColor(255, 170, 0, 60)).build());

    private final Setting<SettingColor> furnaceColor = sgHighlight.add(new ColorSetting.Builder()
        .name("furnace-color").description("Color of furnaces.")
        .defaultValue(new SettingColor(255, 70, 70, 60)).build());

    private final Setting<SettingColor> craftColor = sgHighlight.add(new ColorSetting.Builder()
        .name("crafting-color").description("Color of the crafting table.")
        .defaultValue(new SettingColor(255, 255, 80, 60)).build());

    // ---- Smelting ----

    private final Setting<List<Item>> smeltItems = sgSmelting.add(new ItemListSetting.Builder()
        .name("items-to-smelt")
        .description("Whitelist: only these items are taken from the start chests and smelted.")
        .defaultValue(Items.RAW_IRON, Items.RAW_GOLD, Items.RAW_COPPER, Items.COBBLESTONE, Items.SAND)
        .build()
    );

    private final Setting<List<Item>> fuelItems = sgSmelting.add(new ItemListSetting.Builder()
        .name("fuel-items")
        .description("Whitelist of fuel. Taken from the fuel chest, or from the start chests if you have no fuel chest.")
        .defaultValue(Items.COAL, Items.CHARCOAL)
        .build()
    );

    private final Setting<Integer> batchSize = sgSmelting.add(new IntSetting.Builder()
        .name("items-per-furnace")
        .description("How many items to put in each furnace each round.")
        .defaultValue(64)
        .range(1, 64)
        .sliderRange(1, 64)
        .build()
    );

    private final Setting<Integer> reserveSlots = sgSmelting.add(new IntSetting.Builder()
        .name("free-slots-to-keep")
        .description("Keep this many inventory slots empty.")
        .defaultValue(4)
        .range(0, 20)
        .sliderRange(0, 10)
        .build()
    );

    private final Setting<Integer> safetySeconds = sgSmelting.add(new IntSetting.Builder()
        .name("extra-wait-seconds")
        .description("Extra seconds to wait after the estimated smelting time before collecting.")
        .defaultValue(5)
        .range(0, 120)
        .sliderRange(0, 60)
        .build()
    );

    private final Setting<Integer> idleRetrySeconds = sgSmelting.add(new IntSetting.Builder()
        .name("retry-when-empty-seconds")
        .description("When the start chests have nothing to smelt, look again after this many seconds.")
        .defaultValue(60)
        .range(5, 3600)
        .sliderRange(5, 600)
        .build()
    );

    // ---- Crafting & routing ----

    private final Setting<List<String>> craftRuleLines = sgCrafting.add(new StringListSetting.Builder()
        .name("craft-rules")
        .description("After smelting, craft the result into something else. One rule per line: input > output | pattern. x = the item, / = next row. Example: minecraft:stone > minecraft:stone_bricks | xx/xx. Patterns bigger than 2x2 need a crafting table highlighted.")
        .defaultValue(new ArrayList<>())
        .build()
    );

    private final Setting<List<String>> routeLines = sgCrafting.add(new StringListSetting.Builder()
        .name("finish-routes")
        .description("Which finish chest an item goes to. One per line: item = chest number. Example: minecraft:stone_bricks = 2. Items without a rule go to finish chest #1.")
        .defaultValue(new ArrayList<>())
        .build()
    );

    // Shared tools, declared after the settings above so the GUI groups are in a nice order.
    private final BotCore core = new BotCore(this);

    // ---- State ----

    private SmelterData d = new SmelterData();
    private boolean loaded;
    private String loadedKey = "";
    private boolean dirtySave;
    private int saveTimer;
    private Tasks.Seq job;
    private boolean forceCollect;
    private long lastReadyWarn;
    private final Map<String, Long> notifyUntil = new HashMap<>();

    public AutoSmelter() {
        super(AddonTemplate.BUILDER_CATEGORY, "auto-smelter", "Takes items from a chest, smelts them in your furnaces, optionally crafts them, and stores the result.");
    }

    @Override
    public void onActivate() {
        loaded = false;
        loadedKey = "";
    }

    @Override
    public void onDeactivate() {
        saveNow();
        resetJob();
    }

    @Override
    public String getInfoString() {
        if (!loaded) return null;
        return mode.get() == HighlightMode.Off ? d.phase.toLowerCase() : "highlighting";
    }

    private void cycleMode() {
        HighlightMode[] all = HighlightMode.values();
        HighlightMode next = all[(mode.get().ordinal() + 1) % all.length];
        mode.set(next);
        info("Highlight mode: %s", next);
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    @EventHandler
    private void onMouse(MouseClickEvent event) {
        if (core.onMouse(event.button(), event.action == KeyAction.Press)) event.cancel();
    }

    @EventHandler
    private void onKey(KeyInputEvent event) {
        if (core.onKey(event.key(), event.action == KeyAction.Press)) event.cancel();
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        core.render3D(event);
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        core.render2D(event);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        core.tick();
        if (mc.player.isDeadOrDying()) return;

        if (!loaded || mc.player.tickCount % 20 == 0) ensureLoaded();
        if (!loaded) return;

        String kind = switch (mode.get()) {
            case Start -> START;
            case Finish -> FINISH;
            case Fuel -> FUEL;
            case Furnace -> FURNACE;
            case Crafting -> CRAFT;
            case Off -> null;
        };
        core.syncEditor(kind);

        if (kind != null || paused.get()) {
            if (job != null) resetJob();
            return;
        }

        if (dirtySave && ++saveTimer >= 100) saveNow();

        if (job != null) {
            if (job.tick() != Tasks.Status.RUNNING) job = null;
            return;
        }

        if (System.currentTimeMillis() < d.blockedUntil) return;
        if (!ready()) return;

        switch (d.phase) {
            case "LOAD" -> job = load();
            case "WAIT" -> job = waitSeq();
            case "COLLECT" -> job = collect(forceCollect);
            case "PROCESS" -> job = process();
            default -> job = supply();
        }
    }

    // ------------------------------------------------------------------
    // Loading and saving
    // ------------------------------------------------------------------

    private void ensureLoaded() {
        String key = Persist.serverKey();
        if (loaded && key.equals(loadedKey)) return;

        d = Persist.load("smelter.json", SmelterData.class, SmelterData::new);
        loaded = true;
        loadedKey = key;

        core.setupEditor(kinds(), d.markers, this::onMarkersChanged);
        resetJob();

        // After a restart, pick up where we were.
        if (inventoryHasProducts()) {
            d.phase = "PROCESS";
        } else if (anyLoaded()) {
            d.phase = "COLLECT";
            forceCollect = true;
        } else {
            d.phase = "SUPPLY";
        }

        info("Loaded %d furnaces, %d start chests, %d finish chests for %s. Continuing at: %s.",
            d.markers.of(FURNACE).size(), d.markers.of(START).size(), d.markers.of(FINISH).size(), key, d.phase);
    }

    private void saveNow() {
        if (!loaded || !loadedKey.equals(Persist.serverKey())) return;

        Persist.save("smelter.json", d);
        dirtySave = false;
        saveTimer = 0;
    }

    private void resetJob() {
        job = null;
        core.stop();
    }

    private List<MarkerEditor.Kind> kinds() {
        return List.of(
            new MarkerEditor.Kind(START, "START", true, startColor::get, Containers::isStorage),
            new MarkerEditor.Kind(FINISH, "FINISH", true, finishColor::get, Containers::isStorage),
            new MarkerEditor.Kind(FUEL, "FUEL", false, fuelColor::get, Containers::isStorage),
            new MarkerEditor.Kind(FURNACE, "FURNACE", true, furnaceColor::get, state -> state.getBlock() instanceof AbstractFurnaceBlock),
            new MarkerEditor.Kind(CRAFT, "CRAFTING", false, craftColor::get, state -> state.getBlock() instanceof CraftingTableBlock)
        );
    }

    private void onMarkersChanged() {
        Set<String> keep = new HashSet<>();
        for (Marker marker : d.markers.of(FURNACE)) keep.add(marker.key());
        d.furnaces.keySet().retainAll(keep);
        saveNow();
    }

    private List<Marker> markers(String kind) {
        String dim = Containers.dim();
        List<Marker> list = new ArrayList<>();
        for (Marker marker : d.markers.of(kind)) {
            if (marker.dim.equals(dim)) list.add(marker);
        }
        return list;
    }

    private boolean ready() {
        String missing = null;
        if (markers(FURNACE).isEmpty()) missing = "a furnace";
        else if (markers(START).isEmpty()) missing = "a start chest";
        else if (markers(FINISH).isEmpty()) missing = "a finish chest";

        if (missing == null) return true;

        long now = System.currentTimeMillis();
        if (now - lastReadyWarn > 30_000) {
            lastReadyWarn = now;
            warning("Highlight %s first (use highlight-mode).", missing);
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private SmelterData.FurnaceRecord fr(Marker furnace) {
        return d.furnaces.computeIfAbsent(furnace.key(), k -> new SmelterData.FurnaceRecord());
    }

    private List<Marker> freeFurnaces() {
        List<Marker> free = new ArrayList<>();
        for (Marker furnace : markers(FURNACE)) {
            if (!fr(furnace).loaded) free.add(furnace);
        }
        return free;
    }

    private boolean anyLoaded() {
        for (Marker furnace : markers(FURNACE)) {
            if (fr(furnace).loaded) return true;
        }
        return false;
    }

    private Set<String> smeltIds() {
        Set<String> ids = new HashSet<>();
        for (Item item : smeltItems.get()) ids.add(Containers.id(item));
        return ids;
    }

    private Set<String> fuelIds() {
        Set<String> ids = new HashSet<>();
        for (Item item : fuelItems.get()) ids.add(Containers.id(item));
        return ids;
    }

    private int countOf(Set<String> ids) {
        int total = 0;
        for (String id : ids) total += Containers.count(id);
        return total;
    }

    private String firstInInventory(Set<String> ids) {
        Inventory inventory = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty() && ids.contains(Containers.id(stack))) return Containers.id(stack);
        }
        return null;
    }

    private boolean inventoryHasProducts() {
        Inventory inventory = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty() && d.products.contains(Containers.id(stack))) return true;
        }
        return false;
    }

    private static double itemsPerFuel(String id) {
        return switch (Containers.path(id)) {
            case "coal", "charcoal" -> 8;
            case "coal_block" -> 80;
            case "blaze_rod" -> 12;
            case "lava_bucket" -> 100;
            case "dried_kelp_block" -> 20;
            case "stick" -> 0.5;
            default -> 1.5;
        };
    }

    /** How long one item takes: blast furnaces and smokers are twice as fast. */
    private long perItemMs(Marker furnace) {
        Block block = mc.level.getBlockState(furnace.pos()).getBlock();
        return block == Blocks.BLAST_FURNACE || block == Blocks.SMOKER ? 5000 : 10000;
    }

    private void notifyDiscord(String title, String description) {
        if (!notifyProblems.get() || !core.discordReady()) return;

        long now = System.currentTimeMillis();
        if (notifyUntil.getOrDefault(title, 0L) > now) return;
        notifyUntil.put(title, now + core.cooldown.get() * 1000L);

        Discord.Embed embed = new Discord.Embed();
        embed.title = title;
        embed.description = description;
        embed.color = 0xE67E22;
        Discord.send(core.token.get(), core.channel.get(), null, embed, null,
            error -> mc.execute(() -> warning("Discord: %s", error)));
    }

    private void markDirty() {
        dirtySave = true;
    }

    // ------------------------------------------------------------------
    // Phase 1: SUPPLY. Take items (and fuel) from the start chests.
    // ------------------------------------------------------------------

    private Tasks.Seq supply() {
        List<Marker> free = freeFurnaces();
        if (free.isEmpty()) {
            d.phase = "WAIT";
            markDirty();
            return null;
        }

        int wanted = free.size() * batchSize.get();
        if (countOf(smeltIds()) >= wanted) {
            d.phase = "LOAD";
            markDirty();
            return null;
        }

        Tasks.Seq seq = new Tasks.Seq("supply");
        seq.add(supplyStep(seq, wanted, new HashSet<>()));
        seq.add(fuelStep(seq, wanted));
        seq.add(core.tasks.run(this::afterSupply));
        return seq;
    }

    private Tasks.Step supplyStep(Tasks.Seq seq, int wanted, Set<String> tried) {
        return core.tasks.run(() -> {
            if (countOf(smeltIds()) >= wanted || Containers.freeSlots() <= reserveSlots.get()) return;

            Marker chest = nextStartChest(tried);
            if (chest == null) return;

            tried.add(chest.key());
            Tasks.Seq visit = core.tasks.visit("take items", chest.pos(), null,
                () -> takeSupplyClicks(chest, wanted), null);
            visit.optional();
            seq.next(visit, supplyStep(seq, wanted, tried));
        });
    }

    private Marker nextStartChest(Set<String> tried) {
        long now = System.currentTimeMillis();
        Marker best = null;
        double bestDistance = Double.MAX_VALUE;

        for (Marker chest : markers(START)) {
            if (tried.contains(chest.key())) continue;
            if (d.emptyUntil.getOrDefault(chest.key(), 0L) > now) continue;

            double distance = mc.player.distanceToSqr(chest.x, chest.y, chest.z);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = chest;
            }
        }
        return best;
    }

    private int fuelWanted(int smeltCount) {
        return (int) Math.ceil(smeltCount / 8.0) + 1;
    }

    private List<Containers.Click> takeSupplyClicks(Marker chest, int wanted) {
        AbstractContainerMenu menu = Containers.menu();
        int size = Containers.containerSize(menu);
        Set<String> smelt = smeltIds();
        Set<String> fuel = fuelIds();

        int have = countOf(smelt);
        int stacksLeft = Containers.freeSlots() - reserveSlots.get();
        boolean takeFuel = markers(FUEL).isEmpty();
        int fuelNeed = takeFuel ? fuelWanted(wanted) - countOf(fuel) : 0;

        List<Containers.Click> clicks = new ArrayList<>();
        boolean found = false;

        for (int i = 0; i < size && stacksLeft > 0; i++) {
            Slot slot = menu.getSlot(i);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) continue;

            String id = Containers.id(stack);
            if (smelt.contains(id) && have < wanted) {
                int n = Math.min(wanted - have, stack.getCount());
                List<Containers.Click> part = Containers.take(menu, slot, n);
                if (part.isEmpty()) break;
                clicks.addAll(part);
                have += n;
                stacksLeft--;
                found = true;
            } else if (takeFuel && fuel.contains(id) && fuelNeed > 0) {
                int n = Math.min(fuelNeed, stack.getCount());
                List<Containers.Click> part = Containers.take(menu, slot, n);
                if (part.isEmpty()) break;
                clicks.addAll(part);
                fuelNeed -= n;
                stacksLeft--;
            }
        }

        if (!found) {
            d.emptyUntil.put(chest.key(), System.currentTimeMillis() + idleRetrySeconds.get() * 1000L);
            markDirty();
        }
        return clicks;
    }

    private Tasks.Step fuelStep(Tasks.Seq seq, int wanted) {
        return core.tasks.run(() -> {
            List<Marker> chests = markers(FUEL);
            if (chests.isEmpty()) return;
            if (countOf(fuelIds()) >= fuelWanted(wanted)) return;

            Marker chest = chests.get(0);
            Tasks.Seq visit = core.tasks.visit("take fuel", chest.pos(), null, () -> {
                AbstractContainerMenu menu = Containers.menu();
                int size = Containers.containerSize(menu);
                Set<String> fuel = fuelIds();
                int need = fuelWanted(wanted) - countOf(fuel);

                List<Containers.Click> clicks = new ArrayList<>();
                for (int i = 0; i < size && need > 0; i++) {
                    Slot slot = menu.getSlot(i);
                    ItemStack stack = slot.getItem();
                    if (stack.isEmpty() || !fuel.contains(Containers.id(stack))) continue;

                    int n = Math.min(need, stack.getCount());
                    List<Containers.Click> part = Containers.take(menu, slot, n);
                    if (part.isEmpty()) break;
                    clicks.addAll(part);
                    need -= n;
                }
                return clicks;
            }, null);
            visit.optional();
            seq.next(visit);
        });
    }

    private void afterSupply() {
        if (countOf(smeltIds()) > 0) {
            d.phase = "LOAD";
        } else {
            if (anyLoaded()) {
                d.phase = "WAIT";
            } else {
                d.phase = "SUPPLY";
                d.blockedUntil = System.currentTimeMillis() + idleRetrySeconds.get() * 1000L;
                notifyDiscord("Nothing to smelt", "The start chests have none of the whitelisted items. Waiting for more.");
            }
        }
        markDirty();
    }

    // ------------------------------------------------------------------
    // Phase 2: LOAD. Put items and fuel in the free furnaces.
    // ------------------------------------------------------------------

    private Tasks.Seq load() {
        Tasks.Seq seq = new Tasks.Seq("load furnaces");

        for (Marker furnace : freeFurnaces()) {
            Tasks.Seq visit = core.tasks.visit("load furnace", furnace.pos(), null,
                () -> loadClicks(), () -> updateFurnace(furnace));
            visit.optional();
            seq.add(visit);
        }

        seq.add(core.tasks.run(() -> {
            if (anyLoaded()) {
                d.phase = "WAIT";
            } else {
                d.phase = "SUPPLY";
                d.blockedUntil = System.currentTimeMillis() + idleRetrySeconds.get() * 1000L;
            }
            markDirty();
        }));
        return seq;
    }

    private List<Containers.Click> loadClicks() {
        AbstractContainerMenu menu = Containers.menu();
        List<Containers.Click> clicks = new ArrayList<>();
        if (Containers.containerSize(menu) < 3) return clicks;

        // Empty the output slot first.
        ItemStack output = menu.getSlot(2).getItem();
        if (!output.isEmpty()) {
            d.products.add(Containers.id(output));
            d.smeltedTotal += output.getCount();
            clicks.add(Containers.shift(2));
        }

        ItemStack input = menu.getSlot(0).getItem();
        String item = input.isEmpty() ? firstInInventory(smeltIds()) : Containers.id(input);
        int total = input.isEmpty() ? 0 : input.getCount();

        if (item != null) {
            int space = Math.max(0, 64 - total);
            int amount = Math.min(Math.min(batchSize.get(), space), Containers.count(item));

            int left = amount;
            for (Slot slot : Containers.playerSlots(menu)) {
                if (left <= 0) break;

                ItemStack stack = slot.getItem();
                if (stack.isEmpty() || !Containers.id(stack).equals(item)) continue;

                int n = Math.min(left, stack.getCount());
                clicks.addAll(Containers.transfer(slot.index, 0, n, stack.getCount()));
                left -= n;
            }
            total += amount - left;
        }

        addFuelClicks(menu, clicks, total);
        return clicks;
    }

    /** Makes sure the fuel slot has enough fuel for this many items. */
    private void addFuelClicks(AbstractContainerMenu menu, List<Containers.Click> clicks, int itemsToSmelt) {
        if (itemsToSmelt <= 0) return;

        ItemStack fuel = menu.getSlot(1).getItem();
        String fuelId = fuel.isEmpty() ? firstInInventory(fuelIds()) : Containers.id(fuel);
        if (fuelId == null) {
            if (fuel.isEmpty()) notifyDiscord("Out of fuel", "A furnace needs fuel but the bot has none. Fill the fuel chest or start chest with coal.");
            return;
        }

        double perFuel = itemsPerFuel(fuelId);
        double have = fuel.isEmpty() ? 0 : fuel.getCount() * perFuel;
        int need = (int) Math.ceil(Math.max(0, itemsToSmelt - have) / perFuel);
        need = Math.min(need, 64 - (fuel.isEmpty() ? 0 : fuel.getCount()));

        int left = need;
        for (Slot slot : Containers.playerSlots(menu)) {
            if (left <= 0) break;

            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !Containers.id(stack).equals(fuelId)) continue;

            int n = Math.min(left, stack.getCount());
            clicks.addAll(Containers.transfer(slot.index, 1, n, stack.getCount()));
            left -= n;
        }
    }

    /** Remember what is in the furnace now and when it should be done. */
    private void updateFurnace(Marker furnace) {
        AbstractContainerMenu menu = Containers.menu();
        if (Containers.containerSize(menu) < 3) return;

        SmelterData.FurnaceRecord record = fr(furnace);
        ItemStack input = menu.getSlot(0).getItem();

        if (input.isEmpty()) {
            record.loaded = false;
            record.item = null;
            record.count = 0;
        } else {
            long now = System.currentTimeMillis();
            record.loaded = true;
            record.item = Containers.id(input);
            record.count = input.getCount();
            record.loadedAt = now;
            record.readyAt = now + record.count * perItemMs(furnace) + safetySeconds.get() * 1000L;
        }
        markDirty();
    }

    // ------------------------------------------------------------------
    // Phase 3: WAIT until the first furnace should be done.
    // ------------------------------------------------------------------

    private Tasks.Seq waitSeq() {
        long ready = Long.MAX_VALUE;
        for (Marker furnace : markers(FURNACE)) {
            SmelterData.FurnaceRecord record = fr(furnace);
            if (record.loaded) ready = Math.min(ready, record.readyAt);
        }

        if (ready == Long.MAX_VALUE) {
            d.phase = "SUPPLY";
            markDirty();
            return null;
        }

        long until = ready;
        Tasks.Seq seq = new Tasks.Seq("waiting for furnaces");
        seq.add(core.tasks.step(() -> System.currentTimeMillis() >= until ? Tasks.Status.DONE : Tasks.Status.RUNNING));
        seq.add(core.tasks.run(() -> {
            d.phase = "COLLECT";
            markDirty();
        }));
        return seq;
    }

    // ------------------------------------------------------------------
    // Phase 4: COLLECT the finished items.
    // ------------------------------------------------------------------

    private Tasks.Seq collect(boolean everyFurnace) {
        long now = System.currentTimeMillis();
        Tasks.Seq seq = new Tasks.Seq("collect");

        for (Marker furnace : markers(FURNACE)) {
            SmelterData.FurnaceRecord record = fr(furnace);
            if (!record.loaded) continue;
            if (!everyFurnace && now < record.readyAt) continue;

            Tasks.Seq visit = core.tasks.visit("collect furnace", furnace.pos(), null,
                () -> collectClicks(), () -> updateFurnace(furnace));
            visit.optional();
            seq.add(visit);
        }

        seq.add(core.tasks.run(() -> {
            forceCollect = false;

            if (inventoryHasProducts()) d.phase = "PROCESS";
            else d.phase = anyLoaded() ? "WAIT" : "SUPPLY";

            info("Smelted so far: %d items.", d.smeltedTotal);
            markDirty();
        }));
        return seq;
    }

    private List<Containers.Click> collectClicks() {
        AbstractContainerMenu menu = Containers.menu();
        List<Containers.Click> clicks = new ArrayList<>();
        if (Containers.containerSize(menu) < 3) return clicks;

        ItemStack output = menu.getSlot(2).getItem();
        if (!output.isEmpty()) {
            d.products.add(Containers.id(output));
            d.smeltedTotal += output.getCount();
            clicks.add(Containers.shift(2));
        }

        // Still smelting but out of fuel? Add some.
        ItemStack input = menu.getSlot(0).getItem();
        if (!input.isEmpty()) addFuelClicks(menu, clicks, input.getCount());
        return clicks;
    }

    // ------------------------------------------------------------------
    // Phase 5: PROCESS. Craft, then put the products in the finish chests.
    // ------------------------------------------------------------------

    private Tasks.Seq process() {
        Tasks.Seq seq = new Tasks.Seq("process");

        for (CraftRule rule : craftRules()) {
            if (!d.products.contains(rule.in())) continue;
            if (Containers.count(rule.in()) >= rule.cells().size()) seq.add(craftSeq(rule));
        }

        seq.add(core.tasks.run(() -> planDelivery(seq)));
        seq.add(core.tasks.run(this::afterProcess));
        return seq;
    }

    private List<CraftRule> craftRules() {
        List<CraftRule> rules = new ArrayList<>();

        for (String line : craftRuleLines.get()) {
            try {
                String[] parts = line.split("\\|", 2);
                String pattern = parts.length > 1 ? parts[1].trim() : "xx/xx";

                String[] sides = parts[0].split(">", 2);
                if (sides.length < 2) continue;

                String in = Containers.withNamespace(sides[0].trim());
                String out = Containers.withNamespace(sides[1].trim());

                String[] rows = pattern.split("/");
                if (rows.length > 3) continue;

                int cols = 0;
                List<int[]> cells = new ArrayList<>();
                for (int r = 0; r < rows.length; r++) {
                    cols = Math.max(cols, rows[r].length());
                    for (int c = 0; c < rows[r].length(); c++) {
                        if (Character.toLowerCase(rows[r].charAt(c)) == 'x') cells.add(new int[]{r, c});
                    }
                }

                if (cols > 3 || cells.isEmpty()) continue;
                rules.add(new CraftRule(in, out, cols, rows.length, cells));
            } catch (RuntimeException ignored) {
                // Bad line, skip it.
            }
        }
        return rules;
    }

    private Map<String, Integer> routes() {
        Map<String, Integer> map = new HashMap<>();

        for (String line : routeLines.get()) {
            String[] parts = line.split("=", 2);
            if (parts.length < 2) continue;

            try {
                map.put(Containers.withNamespace(parts[0].trim()), Integer.parseInt(parts[1].trim()));
            } catch (NumberFormatException ignored) {
                // Bad line, skip it.
            }
        }
        return map;
    }

    private Tasks.Seq craftSeq(CraftRule rule) {
        Tasks tasks = core.tasks;
        boolean needsTable = rule.cols() > 2 || rule.rows() > 2;
        int gridWidth = needsTable ? 3 : 2;

        Tasks.Seq seq = new Tasks.Seq("craft " + Containers.pretty(rule.out()));
        seq.optional();
        seq.onFail(() -> {
            if (mc.player != null && Containers.isOpen()) mc.player.closeContainer();
        });

        if (needsTable) {
            List<Marker> tables = markers(CRAFT);
            if (tables.isEmpty()) {
                notifyDiscord("No crafting table", "The rule for " + Containers.pretty(rule.out()) + " needs a crafting table. Highlight one with highlight-mode Crafting.");
                return seq;
            }

            BlockPos table = tables.get(0).pos();
            seq.add(tasks.goNear(table), tasks.open(table), tasks.wait(4));
            seq.add(craftLoop(seq, rule, gridWidth));
            seq.add(tasks.wait(2), tasks.close());
        } else {
            seq.add(craftLoop(seq, rule, gridWidth));
        }

        seq.add(tasks.run(() -> {
            d.products.add(rule.out());
            markDirty();
        }));
        return seq;
    }

    /** Craft one stack at a time until there is not enough left. */
    private Tasks.Step craftLoop(Tasks.Seq seq, CraftRule rule, int gridWidth) {
        return core.tasks.run(() -> {
            int source = findCraftSource(rule);
            if (source < 0) return;

            seq.next(
                core.tasks.clicks(() -> craftRound(rule, gridWidth, source)),
                core.tasks.wait(3),
                craftLoop(seq, rule, gridWidth)
            );
        });
    }

    private int findCraftSource(CraftRule rule) {
        AbstractContainerMenu menu = mc.player.containerMenu;

        for (Slot slot : Containers.playerSlots(menu)) {
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && Containers.id(stack).equals(rule.in()) && stack.getCount() >= rule.cells().size()) {
                return slot.index;
            }
        }
        return -1;
    }

    /** Pick up a stack, drag it evenly over the pattern cells, put the rest back, and take the result. */
    private List<Containers.Click> craftRound(CraftRule rule, int gridWidth, int source) {
        List<Containers.Click> clicks = new ArrayList<>();

        clicks.add(Containers.pick(source));
        clicks.add(new Containers.Click(-999, 0, ContainerInput.QUICK_CRAFT));
        for (int[] cell : rule.cells()) {
            clicks.add(new Containers.Click(1 + cell[0] * gridWidth + cell[1], 1, ContainerInput.QUICK_CRAFT));
        }
        clicks.add(new Containers.Click(-999, 2, ContainerInput.QUICK_CRAFT));
        clicks.add(Containers.pick(source));
        clicks.add(Containers.shift(0));

        return clicks;
    }

    /** Make one visit to each finish chest that has something waiting for it. */
    private void planDelivery(Tasks.Seq seq) {
        List<Marker> finish = markers(FINISH);
        if (finish.isEmpty()) return;

        Map<String, Integer> routes = routes();
        Map<Integer, Set<String>> groups = new TreeMap<>();

        Inventory inventory = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;

            String id = Containers.id(stack);
            if (!d.products.contains(id)) continue;

            int index = Math.max(0, Math.min(finish.size() - 1, routes.getOrDefault(id, 1) - 1));
            groups.computeIfAbsent(index, k -> new HashSet<>()).add(id);
        }

        List<Tasks.Step> visits = new ArrayList<>();
        for (Map.Entry<Integer, Set<String>> entry : groups.entrySet()) {
            Marker chest = finish.get(entry.getKey());
            Set<String> ids = entry.getValue();

            Tasks.Seq visit = core.tasks.visit("deliver to finish #" + (entry.getKey() + 1), chest.pos(), null,
                () -> Containers.shiftAll(Containers.menu(), stack -> ids.contains(Containers.id(stack)), true), null);
            visit.optional();
            visits.add(visit);
        }

        seq.next(visits.toArray(new Tasks.Step[0]));
    }

    private void afterProcess() {
        if (inventoryHasProducts()) {
            // The finish chest is full or we couldn't reach it. Try again in a minute.
            d.phase = "PROCESS";
            d.blockedUntil = System.currentTimeMillis() + 60_000;
            notifyDiscord("Finish chest full?", "The bot still carries finished items but couldn't put them away. Check the finish chests.");
        } else {
            d.phase = freeFurnaces().isEmpty() ? "WAIT" : "SUPPLY";
        }
        markDirty();
    }
}
