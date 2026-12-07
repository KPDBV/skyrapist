package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.stash.BotCore;
import com.example.addon.stash.Containers;
import com.example.addon.stash.Discord;
import com.example.addon.stash.Marker;
import com.example.addon.stash.MarkerEditor;
import com.example.addon.stash.Persist;
import com.example.addon.stash.StashData;
import com.example.addon.stash.Tasks;
import meteordevelopment.meteorclient.events.game.ReceiveMessageEvent;
import meteordevelopment.meteorclient.events.meteor.KeyInputEvent;
import meteordevelopment.meteorclient.events.meteor.MouseClickEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.KeybindSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringListSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.misc.input.KeyAction;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The chest guy. Scans every highlighted stash chest (and the shulkers inside),
 * remembers it on disk, and brings items to the drop off chest when a whitelisted
 * player whispers "need: 100x dirt". Reports intruders and deaths to Discord.
 */
public class StashBot extends Module {
    private static final String STASH = "stash";
    private static final String DROP = "dropoff";

    private static final Map<String, String> ALIASES = Map.of(
        "cobble", "cobblestone",
        "dias", "diamond",
        "gapple", "golden_apple",
        "pearl", "ender_pearl",
        "pearls", "ender_pearl",
        "xp", "experience_bottle",
        "bottle_o_enchanting", "experience_bottle"
    );

    private static final Pattern ALL_OF = Pattern.compile("^all\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern QTY_FIRST = Pattern.compile("^(\\d+)\\s*x?\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern QTY_LAST = Pattern.compile("^(.+?)\\s+x?\\s*(\\d+)$", Pattern.CASE_INSENSITIVE);

    private enum HighlightMode {Off, Stash, DropOff}

    private enum DropChoice {First, Nearest}

    private enum ShulkerMode {Extract, DeliverBox}

    private record Source(Marker marker, String item, boolean shulker) {
    }

    /** State of the order that is being worked on. */
    private static final class OrderJob {
        final StashData.OrderRecord order;
        final Set<String> bad = new HashSet<>();
        final Map<String, Integer> boxed = new HashMap<>();
        Tasks.Seq seq;
        Marker shulkerHome;
        int trip = 1;

        OrderJob(StashData.OrderRecord order) {
            this.order = order;
        }
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgHighlight = settings.createGroup("Highlighting");
    private final SettingGroup sgOrders = settings.createGroup("Orders");
    private final SettingGroup sgScan = settings.createGroup("Scanning");
    private final SettingGroup sgAlerts = settings.createGroup("Alerts");

    // ---- General ----

    private final Setting<List<String>> whitelist = sgGeneral.add(new StringListSetting.Builder()
        .name("whitelist")
        .description("Minecraft names that may send orders and use the bot. Everyone else is ignored (and reported if they open the stash).")
        .defaultValue(new ArrayList<>())
        .build()
    );

    private final Setting<Boolean> paused = sgGeneral.add(new BoolSetting.Builder()
        .name("paused")
        .description("Stop the bot from doing anything. Highlighting still works.")
        .defaultValue(false)
        .build()
    );

    // ---- Highlighting ----

    private final Setting<HighlightMode> mode = sgHighlight.add(new EnumSetting.Builder<HighlightMode>()
        .name("highlight-mode")
        .description("Stash = left click chests to add them (numbered). DropOff = left click the drop off chest. Press Z to undo the last one. The bot is paused while this is not Off.")
        .defaultValue(HighlightMode.Off)
        .build()
    );

    private final Setting<Keybind> cycleKey = sgHighlight.add(new KeybindSetting.Builder()
        .name("cycle-mode-key")
        .description("Press to switch highlight mode: Off, Stash, DropOff.")
        .defaultValue(Keybind.none())
        .action(this::cycleMode)
        .build()
    );

    private final Setting<SettingColor> stashColor = sgHighlight.add(new ColorSetting.Builder()
        .name("stash-color")
        .description("Color of stash chests.")
        .defaultValue(new SettingColor(0, 170, 255, 60))
        .build()
    );

    private final Setting<SettingColor> dropColor = sgHighlight.add(new ColorSetting.Builder()
        .name("dropoff-color")
        .description("Color of the drop off chest.")
        .defaultValue(new SettingColor(80, 255, 80, 60))
        .build()
    );

    // ---- Orders ----

    private final Setting<List<String>> whisperRegexes = sgOrders.add(new StringListSetting.Builder()
        .name("whisper-patterns")
        .description("How a private message looks on your server. Each pattern needs the groups (?<name>...) for the sender and (?<msg>...) for the text. Add one if orders are not detected.")
        .defaultValue(new ArrayList<>(List.of(
            "(?i)^(?<name>\\w{3,16}) whispers(?: to you)?:? (?<msg>.+)$",
            "(?i)^\\[(?<name>\\w{3,16}) -> me\\] (?<msg>.+)$",
            "(?i)^(?<name>\\w{3,16}) (?:->|\u00bb) me:? (?<msg>.+)$",
            "(?i)^From (?<name>\\w{3,16}):? (?<msg>.+)$"
        )))
        .build()
    );

    private final Setting<Boolean> replies = sgOrders.add(new BoolSetting.Builder()
        .name("reply-to-players")
        .description("Whisper back to the player (order accepted, done, out of stock...).")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> replyBlocked = sgOrders.add(new BoolSetting.Builder()
        .name("reply-to-blocked")
        .description("Tell players who are not whitelisted that they can't use the bot. Off = ignore them silently.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> maxOrderSize = sgOrders.add(new IntSetting.Builder()
        .name("max-order-size")
        .description("Largest amount of one item in a single order.")
        .defaultValue(2304)
        .range(1, 100000)
        .sliderRange(1, 5000)
        .build()
    );

    private final Setting<Boolean> partialOrders = sgOrders.add(new BoolSetting.Builder()
        .name("partial-orders")
        .description("If there is less in stock than asked, send what there is. Off = reject the order.")
        .defaultValue(true)
        .build()
    );

    private final Setting<DropChoice> dropChoice = sgOrders.add(new EnumSetting.Builder<DropChoice>()
        .name("dropoff-choice")
        .description("Which drop off chest to use when you marked more than one.")
        .defaultValue(DropChoice.Nearest)
        .build()
    );

    private final Setting<Integer> maxTrips = sgOrders.add(new IntSetting.Builder()
        .name("max-trips")
        .description("How many times the bot may go back and forth for one order (inventory full).")
        .defaultValue(6)
        .range(1, 50)
        .sliderRange(1, 20)
        .build()
    );

    private final Setting<Integer> reserveSlots = sgOrders.add(new IntSetting.Builder()
        .name("free-slots-to-keep")
        .description("Keep this many inventory slots empty while collecting.")
        .defaultValue(1)
        .range(0, 20)
        .sliderRange(0, 10)
        .build()
    );

    private final Setting<ShulkerMode> shulkerMode = sgOrders.add(new EnumSetting.Builder<ShulkerMode>()
        .name("shulker-mode")
        .description("Extract = place the shulker, take the items out, break it and put it back. DeliverBox = bring the whole shulker box to the drop off chest.")
        .defaultValue(ShulkerMode.Extract)
        .build()
    );

    // ---- Scanning ----

    private final Setting<Boolean> scanDirtyFirst = sgScan.add(new BoolSetting.Builder()
        .name("scan-changed-chests-first")
        .description("Before an order, look again at chests that somebody opened, so new items are known.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> rescanOnOpen = sgScan.add(new BoolSetting.Builder()
        .name("rescan-when-opened")
        .description("When a player opens and closes a stash chest, the bot goes and scans it again.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> rescanMinutes = sgScan.add(new IntSetting.Builder()
        .name("rescan-every-minutes")
        .description("Scan every chest again after this many minutes, even if nothing was seen. 0 = off.")
        .defaultValue(0)
        .range(0, 1440)
        .sliderRange(0, 120)
        .build()
    );

    // ---- Alerts ----

    private final Setting<Boolean> alertWhitelisted = sgAlerts.add(new BoolSetting.Builder()
        .name("alert-whitelisted-opens")
        .description("Also post to Discord when a whitelisted player opens a stash chest.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> alertDeaths = sgAlerts.add(new BoolSetting.Builder()
        .name("alert-deaths")
        .description("Post to Discord when the bot is killed by a player that is not whitelisted.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> alertAllDeaths = sgAlerts.add(new BoolSetting.Builder()
        .name("alert-all-deaths")
        .description("Post every death, even from mobs, falling, or whitelisted players.")
        .defaultValue(false)
        .visible(alertDeaths::get)
        .build()
    );

    private final Setting<Boolean> autoRespawn = sgAlerts.add(new BoolSetting.Builder()
        .name("auto-respawn")
        .description("Respawn automatically after dying (after the Discord alert is sent).")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> alertBlocked = sgAlerts.add(new BoolSetting.Builder()
        .name("alert-blocked-orders")
        .description("Post to Discord when a player who is not whitelisted tries to order.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> orderLog = sgAlerts.add(new BoolSetting.Builder()
        .name("log-orders")
        .description("Post finished orders to Discord (no screenshot).")
        .defaultValue(false)
        .build()
    );

    // Shared tools. Declared after the settings above so the GUI groups are in a nice order.
    private final BotCore core = new BotCore(this);

    // ---- State ----

    private StashData data = new StashData();
    private boolean loaded;
    private String loadedKey = "";
    private boolean dirtySave;
    private int saveTimer;
    private Tasks.Seq job;

    private final Map<BlockPos, Marker> posIndex = new HashMap<>();
    private final Map<String, Integer> openCounts = new HashMap<>();
    private final Map<String, Long> alertUntil = new HashMap<>();
    private long deathUntil;
    private int respawnTimer;
    private BlockPos lastPos = BlockPos.ZERO;
    private String lastDim = "";

    public StashBot() {
        super(AddonTemplate.BUILDER_CATEGORY, "stash-bot", "Scans your stash and brings items to a drop off chest when whitelisted players ask for them.");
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
        if (job != null) return job.name();
        return mode.get() == HighlightMode.Off ? "idle" : "highlighting";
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
    private void onPacket(PacketEvent.Receive event) {
        // Packets arrive on the network thread, so copy what we need and continue on the game thread.
        if (event.packet instanceof ClientboundBlockEventPacket packet) {
            BlockPos pos = packet.getPos();
            int viewers = packet.getB0() == 1 ? packet.getB1() : -1;
            if (viewers >= 0) mc.execute(() -> onViewersChanged(pos, viewers));
        } else if (event.packet instanceof ClientboundBlockUpdatePacket packet) {
            BlockState state = packet.getBlockState();
            if (state.getBlock() instanceof BarrelBlock && state.hasProperty(BarrelBlock.OPEN)) {
                BlockPos pos = packet.getPos();
                int viewers = state.getValue(BarrelBlock.OPEN) ? 1 : 0;
                mc.execute(() -> onViewersChanged(pos, viewers));
            }
        }
    }

    @EventHandler
    private void onMessage(ReceiveMessageEvent event) {
        if (mc.player == null) return;

        String text = event.getMessage().getString();
        if (handleWhisper(text)) return;
        checkDeathMessage(text);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        core.tick();
        handleDeathScreen();
        if (mc.player.isDeadOrDying()) return;

        lastPos = mc.player.blockPosition();
        if (!loaded || mc.player.tickCount % 20 == 0) ensureLoaded();
        if (!loaded) return;

        if (mc.player.tickCount % 100 == 0) {
            lastDim = Containers.dim();
            rebuildIndex();
        }

        String kind = switch (mode.get()) {
            case Stash -> STASH;
            case DropOff -> DROP;
            case Off -> null;
        };
        core.syncEditor(kind);

        // Editing markers or paused: the bot does nothing.
        if (kind != null || paused.get()) {
            if (job != null) resetJob();
            return;
        }

        if (dirtySave && ++saveTimer >= 100) saveNow();

        if (job != null) {
            if (job.tick() != Tasks.Status.RUNNING) job = null;
            return;
        }

        pickNextJob();
    }

    // ------------------------------------------------------------------
    // Loading and saving
    // ------------------------------------------------------------------

    private void ensureLoaded() {
        String key = Persist.serverKey();
        if (loaded && key.equals(loadedKey)) return;

        data = Persist.load("stashbot.json", StashData.class, StashData::new);
        for (StashData.OrderRecord order : data.orders) {
            if ("active".equals(order.status)) order.status = "pending";
        }

        loaded = true;
        loadedKey = key;
        lastDim = Containers.dim();

        core.setupEditor(kinds(), data.markers, this::onMarkersChanged);
        resetJob();
        openCounts.clear();
        rebuildIndex();

        int waiting = (int) data.orders.stream().filter(o -> "pending".equals(o.status)).count();
        info("Loaded %d stash chests and %d waiting orders for %s.", data.markers.of(STASH).size(), waiting, key);
    }

    private void saveNow() {
        if (!loaded || !loadedKey.equals(Persist.serverKey())) return;

        // Keep the order history short.
        while (data.orders.size() > 40) {
            boolean removed = false;
            for (int i = 0; i < data.orders.size(); i++) {
                String status = data.orders.get(i).status;
                if (!status.equals("pending") && !status.equals("active")) {
                    data.orders.remove(i);
                    removed = true;
                    break;
                }
            }
            if (!removed) break;
        }

        Persist.save("stashbot.json", data);
        dirtySave = false;
        saveTimer = 0;
    }

    private void resetJob() {
        job = null;
        core.stop();

        if (data != null) {
            for (StashData.OrderRecord order : data.orders) {
                if ("active".equals(order.status)) order.status = "pending";
            }
        }
    }

    private List<MarkerEditor.Kind> kinds() {
        return List.of(
            new MarkerEditor.Kind(STASH, "", true, stashColor::get, Containers::isStorage),
            new MarkerEditor.Kind(DROP, "DROP OFF", false, dropColor::get, Containers::isStorage)
        );
    }

    private void onMarkersChanged() {
        rebuildIndex();
        saveNow();
    }

    private void rebuildIndex() {
        if (mc.level == null) return;

        posIndex.clear();
        Set<String> keep = new HashSet<>();
        String dim = Containers.dim();

        for (Marker marker : data.markers.of(STASH)) {
            keep.add(marker.key());
            data.chests.computeIfAbsent(marker.key(), k -> new StashData.ChestRecord());

            if (!marker.dim.equals(dim)) continue;
            for (BlockPos part : Containers.parts(mc.level, marker.pos())) posIndex.put(part, marker);
        }

        data.chests.keySet().retainAll(keep);
    }

    private List<Marker> stashMarkers() {
        String dim = Containers.dim();
        List<Marker> list = new ArrayList<>();
        for (Marker marker : data.markers.of(STASH)) {
            if (marker.dim.equals(dim)) list.add(marker);
        }
        return list;
    }

    private StashData.ChestRecord rec(Marker marker) {
        return data.chests.computeIfAbsent(marker.key(), k -> new StashData.ChestRecord());
    }

    private int chestNumber(Marker marker) {
        return data.markers.of(STASH).indexOf(marker) + 1;
    }

    // ------------------------------------------------------------------
    // Choosing what to do
    // ------------------------------------------------------------------

    private void pickNextJob() {
        long now = System.currentTimeMillis();

        Marker dirty = scanTarget(now, false);
        StashData.OrderRecord order = nextPending();

        if (dirty != null && (scanDirtyFirst.get() || order == null)) {
            job = scanSeq(dirty);
            return;
        }

        if (order != null) {
            startOrder(order);
            return;
        }

        Marker due = scanTarget(now, true);
        if (due != null) job = scanSeq(due);
    }

    private StashData.OrderRecord nextPending() {
        for (StashData.OrderRecord order : data.orders) {
            if ("pending".equals(order.status)) return order;
        }
        return null;
    }

    /** The nearest chest that needs a scan. */
    private Marker scanTarget(long now, boolean includeTimed) {
        Marker best = null;
        double bestDistance = Double.MAX_VALUE;

        for (Marker marker : stashMarkers()) {
            StashData.ChestRecord rec = rec(marker);
            if (rec.retryAfter > now) continue;

            boolean due = rec.dirty;
            if (!due && includeTimed && rescanMinutes.get() > 0 && now - rec.lastScan > rescanMinutes.get() * 60_000L) due = true;
            if (!due) continue;

            double d = mc.player.distanceToSqr(marker.x, marker.y, marker.z);
            if (d < bestDistance) {
                bestDistance = d;
                best = marker;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------
    // Scanning
    // ------------------------------------------------------------------

    private Tasks.Seq scanSeq(Marker marker) {
        StashData.ChestRecord rec = rec(marker);

        Tasks.Seq seq = core.tasks.visit("scan #" + chestNumber(marker), marker.pos(),
            () -> recordFromMenu(marker), null, null);

        seq.onFail(() -> {
            // Couldn't reach or open it. Try again in a minute.
            rec.retryAfter = System.currentTimeMillis() + 60_000;
            dirtySave = true;
        });
        return seq;
    }

    /** Reads the open chest and saves what is inside (and inside shulker boxes). */
    private void recordFromMenu(Marker marker) {
        AbstractContainerMenu menu = Containers.menu();
        int size = Containers.containerSize(menu);

        StashData.ChestRecord rec = rec(marker);
        rec.slots.clear();

        for (int i = 0; i < size; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (stack.isEmpty()) continue;

            StashData.SlotRecord slot = new StashData.SlotRecord();
            slot.slot = i;
            slot.item = Containers.id(stack);
            slot.count = stack.getCount();
            if (Containers.isShulker(stack)) slot.inside = Containers.shulkerContents(stack);
            rec.slots.add(slot);
        }

        rec.lastScan = System.currentTimeMillis();
        rec.dirty = false;
        rec.retryAfter = 0;
        dirtySave = true;
    }

    // ------------------------------------------------------------------
    // Chest events: who opened my chest?
    // ------------------------------------------------------------------

    private void onViewersChanged(BlockPos pos, int viewers) {
        if (!loaded || mc.level == null) return;

        Marker marker = posIndex.get(pos);
        if (marker == null) return;

        String key = marker.key();
        int before = openCounts.getOrDefault(key, 0);
        openCounts.put(key, viewers);

        if (before == 0 && viewers > 0) onChestOpened(marker);
        else if (before > 0 && viewers == 0) onChestClosed(marker);
    }

    private void onChestClosed(Marker marker) {
        if (core.tasks.isInteracting(marker.pos())) return;

        // Somebody used the chest, so what we know about it may be old.
        if (rescanOnOpen.get()) {
            rec(marker).dirty = true;
            dirtySave = true;
        }
    }

    private void onChestOpened(Marker marker) {
        if (core.tasks.isInteracting(marker.pos())) return;

        Vec3 center = Vec3.atCenterOf(marker.pos());
        Player nearest = null;
        double best = 100;

        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;

            double d = player.distanceToSqr(center);
            if (d < best) {
                best = d;
                nearest = player;
            }
        }

        String who = nearest != null ? nearest.getName().getString() : null;
        if (who == null) {
            // Nobody else in view and we are close: it was probably us.
            if (mc.player.distanceToSqr(center) < 100) return;
            who = "Unknown (nobody in view)";
        }

        boolean allowed = nearest != null && whitelisted(who);
        if (allowed && !alertWhitelisted.get()) return;

        long now = System.currentTimeMillis();
        String cooldownKey = who + "|" + marker.key();
        if (alertUntil.getOrDefault(cooldownKey, 0L) > now) return;
        alertUntil.put(cooldownKey, now + core.cooldown.get() * 1000L);

        Discord.Embed embed = new Discord.Embed();
        embed.title = allowed ? "Stash chest opened" : "\ud83d\udea8 STASH CHEST OPENED BY NON-WHITELISTED PLAYER";
        embed.description = "**" + who + "** opened **stash chest #" + chestNumber(marker) + "**";
        embed.color = allowed ? 0x3498DB : 0xE74C3C;
        embed.thumbnail = Discord.skin(who);
        embed.field("Player", who, true);
        embed.field("Chest", "#" + chestNumber(marker), true);
        embed.field("Whitelisted", allowed ? "yes" : "NO", true);
        embed.field("Position", marker.x + ", " + marker.y + ", " + marker.z, true);
        embed.field("Dimension", dimName(marker.dim), true);

        core.alert(embed, nearest);
        if (!allowed) warning("%s opened stash chest #%d!", who, chestNumber(marker));
    }

    private static String dimName(String dim) {
        int slash = dim.lastIndexOf('/');
        String name = slash >= 0 ? dim.substring(slash + 1) : dim;
        return name.replace("]", "").trim();
    }

    private boolean whitelisted(String name) {
        for (String entry : whitelist.get()) {
            if (entry.trim().equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Death
    // ------------------------------------------------------------------

    private void handleDeathScreen() {
        if (!(mc.gui.screen() instanceof DeathScreen)) {
            respawnTimer = 0;
            return;
        }

        if (autoRespawn.get() && ++respawnTimer >= 60) {
            respawnTimer = 0;
            mc.player.respawn();
            resetJob();
        }
    }

    private void checkDeathMessage(String text) {
        if (!alertDeaths.get()) return;

        String me = Pattern.quote(core.botName());
        String start = "^(?:\\[[^\\]]*\\]\\s*)*" + me + " ";

        Matcher byWho = Pattern.compile(start + ".*\\bby (\\w{3,16}).*$").matcher(text);
        if (byWho.matches()) {
            onDeath(byWho.group(1));
            return;
        }

        Matcher generic = Pattern.compile(start + "(?:was|got|died|drowned|burned|blew|fell|hit|starved|suffocated|tried|walked|withered|experienced|went|discovered|froze).*$").matcher(text);
        if (generic.matches()) onDeath(null);
    }

    private void onDeath(String killer) {
        long now = System.currentTimeMillis();
        if (now < deathUntil) return;
        deathUntil = now + 10_000;

        boolean allowed = killer != null && whitelisted(killer);
        if (killer == null && !alertAllDeaths.get()) return;
        if (allowed && !alertAllDeaths.get()) return;

        Discord.Embed embed = new Discord.Embed();
        embed.title = "\u2620 THE BOT WAS KILLED";
        embed.description = killer != null ? "Killed by **" + killer + "**" : "The bot died (no player named).";
        embed.color = 0x992D22;
        embed.thumbnail = Discord.skin(killer);
        embed.field("Killer", killer != null ? killer : "unknown", true);
        embed.field("Whitelisted", allowed ? "yes" : (killer != null ? "NO" : "-"), true);
        embed.field("Position", lastPos.getX() + ", " + lastPos.getY() + ", " + lastPos.getZ(), true);
        embed.field("Dimension", dimName(lastDim), true);

        // Wait for the death screen so the screenshot shows it.
        core.later(30, () -> core.alert(embed, null));
        warning("The bot was killed%s.", killer != null ? " by " + killer : "");
    }

    // ------------------------------------------------------------------
    // Orders: whispers
    // ------------------------------------------------------------------

    private boolean handleWhisper(String text) {
        for (String regex : whisperRegexes.get()) {
            Matcher matcher;
            try {
                matcher = Pattern.compile(regex).matcher(text);
                if (!matcher.matches()) continue;

                String name = matcher.group("name");
                String message = matcher.group("msg").trim();
                onWhisper(name, message);
                return true;
            } catch (IllegalArgumentException ignored) {
                // A bad pattern in the settings, skip it.
            }
        }
        return false;
    }

    private void onWhisper(String name, String message) {
        if (!loaded || name.equalsIgnoreCase(core.botName())) return;

        String lower = message.toLowerCase();

        if (!whitelisted(name)) {
            if (replyBlocked.get()) reply(name, "You are not allowed to use this bot.");

            if (alertBlocked.get() && lower.startsWith("need")) {
                Discord.Embed embed = new Discord.Embed();
                embed.title = "Order from a non-whitelisted player";
                embed.description = "**" + name + "** tried: `" + message + "`";
                embed.color = 0xE67E22;
                embed.thumbnail = Discord.skin(name);
                logToDiscord(embed);
            }
            return;
        }

        if (lower.startsWith("need")) {
            handleNeed(name, message.substring(4).replaceFirst("^:?\\s*", ""));
        } else if (lower.startsWith("stock") || lower.startsWith("find")) {
            handleStock(name, message.replaceFirst("(?i)^(stock|find):?\\s*", ""));
        } else if (lower.equals("cancel")) {
            int cancelled = 0;
            for (StashData.OrderRecord order : data.orders) {
                if (order.player.equalsIgnoreCase(name) && "pending".equals(order.status)) {
                    order.status = "cancelled";
                    cancelled++;
                }
            }
            saveNow();
            reply(name, cancelled + " order(s) cancelled.");
        } else if (lower.equals("status")) {
            long waiting = data.orders.stream().filter(o -> "pending".equals(o.status)).count();
            reply(name, waiting + " order(s) waiting" + (job != null ? ", working now." : "."));
        } else {
            reply(name, "Use: need: 100x dirt | stock: dirt | status | cancel");
        }
    }

    private void handleNeed(String player, String text) {
        Map<String, Integer> wanted = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();

        for (String rawPart : text.split("[,;]|\\band\\b")) {
            String part = rawPart.trim();
            if (part.isEmpty()) continue;

            String itemText = part;
            int count = 1;

            Matcher all = ALL_OF.matcher(part);
            Matcher first = QTY_FIRST.matcher(part);
            Matcher last = QTY_LAST.matcher(part);
            if (all.matches()) {
                itemText = all.group(1);
                count = -1;
            } else if (first.matches()) {
                count = parseCount(first.group(1));
                itemText = first.group(2);
            } else if (last.matches()) {
                itemText = last.group(1);
                count = parseCount(last.group(2));
            }

            String id = resolveItem(itemText);
            if (id == null) {
                problems.add("I don't know \"" + itemText.trim() + "\"");
                continue;
            }

            int stock = stockOf(id);
            if (stock <= 0) {
                problems.add("no " + Containers.pretty(id) + " in the stash");
                continue;
            }

            if (count < 0) count = stock;
            if (count > stock) {
                if (!partialOrders.get()) {
                    problems.add("only " + stock + "x " + Containers.pretty(id) + " in stock");
                    continue;
                }
                problems.add("only " + stock + "x " + Containers.pretty(id) + " in stock");
                count = stock;
            }

            wanted.merge(id, Math.min(count, maxOrderSize.get()), Integer::sum);
        }

        if (wanted.isEmpty()) {
            reply(player, problems.isEmpty() ? "Use: need: 100x dirt" : String.join("; ", problems) + ".");
            return;
        }

        StashData.OrderRecord order = new StashData.OrderRecord();
        order.id = String.valueOf(++data.orderCounter);
        order.player = player;
        order.time = System.currentTimeMillis();
        for (Map.Entry<String, Integer> entry : wanted.entrySet()) {
            order.items.add(entry.getKey());
            order.counts.add(entry.getValue());
        }
        data.orders.add(order);
        saveNow();

        long ahead = data.orders.stream().filter(o -> o != order && ("pending".equals(o.status) || "active".equals(o.status))).count();
        StringBuilder summary = new StringBuilder();
        for (int i = 0; i < order.items.size(); i++) {
            if (i > 0) summary.append(", ");
            summary.append(order.counts.get(i)).append("x ").append(Containers.pretty(order.items.get(i)));
        }

        String text2 = "Order #" + order.id + " accepted: " + summary + (ahead > 0 ? " (" + ahead + " ahead of you)" : "");
        if (!problems.isEmpty()) text2 += ". Note: " + String.join("; ", problems);
        reply(player, text2);
    }

    private void handleStock(String player, String text) {
        String id = resolveItem(text);
        if (id == null) {
            reply(player, "I don't know \"" + text.trim() + "\".");
            return;
        }

        int stock = stockOf(id);
        if (stock <= 0) {
            reply(player, "No " + Containers.pretty(id) + " in the stash.");
            return;
        }

        StringBuilder where = new StringBuilder();
        for (Marker marker : stashMarkers()) {
            StashData.ChestRecord rec = data.chests.get(marker.key());
            if (rec == null) continue;

            boolean has = false;
            for (StashData.SlotRecord slot : rec.slots) {
                if (id.equals(slot.item) || slot.inside.getOrDefault(id, 0) > 0) has = true;
            }
            if (has) where.append(where.length() > 0 ? ", #" : "#").append(chestNumber(marker));
        }

        reply(player, Containers.pretty(id) + ": " + stock + " in stash (chest " + where + ").");
    }

    private static int parseCount(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private void reply(String player, String text) {
        if (replies.get()) core.whisper(player, text);
    }

    private void logToDiscord(Discord.Embed embed) {
        if (!core.discordReady()) return;

        Discord.send(core.token.get(), core.channel.get(), null, embed, null,
            error -> mc.execute(() -> warning("Discord: %s", error)));
    }

    // ------------------------------------------------------------------
    // Stock
    // ------------------------------------------------------------------

    private int stockOf(String id) {
        int total = 0;
        for (StashData.ChestRecord rec : data.chests.values()) {
            for (StashData.SlotRecord slot : rec.slots) {
                if (id.equals(slot.item)) total += slot.count;
                total += slot.inside.getOrDefault(id, 0);
            }
        }
        return total;
    }

    private Set<String> knownItems() {
        Set<String> known = new HashSet<>();
        for (StashData.ChestRecord rec : data.chests.values()) {
            for (StashData.SlotRecord slot : rec.slots) {
                known.add(slot.item);
                known.addAll(slot.inside.keySet());
            }
        }
        return known;
    }

    /** Turns what a player typed ("diamonds", "oak log") into an item id. Null if unknown. */
    private String resolveItem(String raw) {
        String q = raw.toLowerCase().trim().replaceAll("\\s+", "_").replace("minecraft:", "");
        q = ALIASES.getOrDefault(q, q);

        List<String> variants = new ArrayList<>();
        variants.add(q);
        if (q.endsWith("ies")) variants.add(q.substring(0, q.length() - 3) + "y");
        if (q.endsWith("es")) variants.add(q.substring(0, q.length() - 2));
        if (q.endsWith("s")) variants.add(q.substring(0, q.length() - 1));

        Set<String> known = knownItems();

        for (String variant : variants) {
            for (String id : known) {
                if (Containers.path(id).equals(variant)) return id;
            }
        }

        String best = null;
        for (String variant : variants) {
            for (String id : known) {
                if (Containers.path(id).contains(variant) && (best == null || id.length() < best.length())) best = id;
            }
        }
        if (best != null) return best;

        for (String variant : variants) {
            for (Item item : BuiltInRegistries.ITEM) {
                String id = Containers.id(item);
                if (Containers.path(id).equals(variant)) return id;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Orders: doing the work
    // ------------------------------------------------------------------

    private void startOrder(StashData.OrderRecord order) {
        order.status = "active";
        saveNow();

        OrderJob j = new OrderJob(order);
        Tasks.Seq seq = new Tasks.Seq("order #" + order.id);
        j.seq = seq;

        seq.add(pickupStep(j));
        seq.onFail(() -> finishOrder(j, "Something went wrong."));
        job = seq;

        info("Starting order #%s for %s.", order.id, order.player);
    }

    private int need(OrderJob j, String item) {
        int index = j.order.items.indexOf(item);
        if (index < 0) return 0;

        return j.order.counts.get(index)
            - j.order.delivered.getOrDefault(item, 0)
            - Containers.count(item)
            - j.boxed.getOrDefault(item, 0);
    }

    private boolean anyNeed(OrderJob j) {
        for (String item : j.order.items) {
            if (need(j, item) > 0) return true;
        }
        return false;
    }

    private Source nextSource(OrderJob j) {
        List<Marker> markers = stashMarkers();

        for (String item : j.order.items) {
            if (need(j, item) <= 0) continue;

            for (Marker marker : markers) {
                if (j.bad.contains(marker.key())) continue;
                StashData.ChestRecord rec = data.chests.get(marker.key());
                if (rec == null) continue;

                for (StashData.SlotRecord slot : rec.slots) {
                    if (item.equals(slot.item) && slot.count > 0) return new Source(marker, item, false);
                }
            }

            for (Marker marker : markers) {
                if (j.bad.contains(marker.key())) continue;
                StashData.ChestRecord rec = data.chests.get(marker.key());
                if (rec == null) continue;

                for (StashData.SlotRecord slot : rec.slots) {
                    if (slot.inside.getOrDefault(item, 0) > 0) return new Source(marker, item, true);
                }
            }
        }
        return null;
    }

    /** Collect from the next chest, then plan again. When nothing is left (or the inventory is full) deliver. */
    private Tasks.Step pickupStep(OrderJob j) {
        return core.tasks.run(() -> {
            Source source = Containers.freeSlots() > reserveSlots.get() ? nextSource(j) : null;

            if (source == null) {
                j.seq.next(deliverStep(j));
            } else if (source.shulker()) {
                j.seq.next(shulkerSeq(j, source), pickupStep(j));
            } else {
                j.seq.next(takeSeq(j, source), pickupStep(j));
            }
        });
    }

    private Tasks.Seq takeSeq(OrderJob j, Source source) {
        int[] before = {0};
        String chestKey = source.marker().key();

        Tasks.Seq seq = core.tasks.visit("take " + Containers.pretty(source.item()), source.marker().pos(), null,
            () -> {
                before[0] = Containers.count(source.item());
                return takeClicks(j, source.item());
            },
            () -> {
                recordFromMenu(source.marker());
                if (Containers.count(source.item()) <= before[0]) j.bad.add(chestKey);
            });

        seq.onFail(() -> j.bad.add(chestKey));
        seq.optional();
        return seq;
    }

    /** Clicks that move what is still needed of one item from the open container to the inventory. */
    private List<Containers.Click> takeClicks(OrderJob j, String item) {
        AbstractContainerMenu menu = Containers.menu();
        int size = Containers.containerSize(menu);
        int needed = need(j, item);
        int stacksLeft = Containers.freeSlots() - reserveSlots.get();

        List<Containers.Click> clicks = new ArrayList<>();
        for (int i = 0; i < size && needed > 0 && stacksLeft > 0; i++) {
            Slot slot = menu.getSlot(i);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !Containers.id(stack).equals(item)) continue;

            int n = Math.min(needed, stack.getCount());
            List<Containers.Click> part = Containers.take(menu, slot, n);
            if (part.isEmpty()) break;

            clicks.addAll(part);
            needed -= n;
            stacksLeft--;
        }
        return clicks;
    }

    // ---- shulker boxes ----

    private Tasks.Seq shulkerSeq(OrderJob j, Source source) {
        Marker home = source.marker();
        String item = source.item();
        int[] boxCount = {0};

        Tasks.Seq seq = new Tasks.Seq("shulker");
        seq.optional();
        seq.onFail(() -> j.bad.add(home.key()));

        seq.add(core.tasks.visit("grab shulker", home.pos(), null,
            () -> grabShulkerClicks(item, boxCount),
            () -> recordFromMenu(home)));

        seq.add(core.tasks.step(() -> {
            if (boxCount[0] <= 0) return Tasks.Status.FAIL;
            j.shulkerHome = home;
            return Tasks.Status.DONE;
        }));

        if (shulkerMode.get() == ShulkerMode.DeliverBox) {
            seq.add(core.tasks.run(() -> j.boxed.merge(item, boxCount[0], Integer::sum)));
        } else {
            seq.add(extractSeq(j, item, home));
            seq.add(returnShulkerSeq(j));
        }
        return seq;
    }

    private List<Containers.Click> grabShulkerClicks(String item, int[] boxCount) {
        AbstractContainerMenu menu = Containers.menu();
        int size = Containers.containerSize(menu);

        for (int i = 0; i < size; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (!Containers.isShulker(stack)) continue;

            int inside = Containers.shulkerContents(stack).getOrDefault(item, 0);
            if (inside > 0) {
                boxCount[0] = inside;
                return List.of(Containers.shift(i));
            }
        }
        return List.of();
    }

    /** Place the shulker on the floor, take the items out, break it and pick it up again. */
    private Tasks.Seq extractSeq(OrderJob j, String item, Marker home) {
        Tasks tasks = core.tasks;
        BlockPos[] spot = {null};

        Tasks.Seq seq = new Tasks.Seq("extract");
        seq.optional();
        seq.onFail(() -> {
            j.bad.add(home.key());
            if (mc.player != null && Containers.isOpen()) mc.player.closeContainer();
        });

        seq.add(tasks.step(() -> {
            spot[0] = findPlaceSpot();
            return spot[0] == null ? Tasks.Status.FAIL : Tasks.Status.DONE;
        }));
        seq.add(tasks.step(() -> equipShulker() ? Tasks.Status.DONE : Tasks.Status.FAIL));
        seq.add(tasks.wait(3));
        seq.add(tasks.run(() -> placeShulker(spot[0])));
        seq.add(tasks.wait(5));
        seq.add(tasks.run(() -> seq.next(
            tasks.open(spot[0]),
            tasks.wait(4),
            tasks.clicks(() -> takeClicks(j, item)),
            tasks.wait(2),
            tasks.close(),
            breakStep(spot),
            tasks.wait(30),
            tasks.step(() -> Containers.countShulkers() > 0 ? Tasks.Status.DONE : Tasks.Status.FAIL)
        )));
        return seq;
    }

    private Tasks.Seq returnShulkerSeq(OrderJob j) {
        Tasks.Seq seq = new Tasks.Seq("return shulker");
        seq.optional();

        seq.add(core.tasks.run(() -> {
            if (j.shulkerHome == null || Containers.countShulkers() == 0) return;

            Marker home = j.shulkerHome;
            seq.next(core.tasks.visit("return shulker", home.pos(), null,
                () -> Containers.shiftAll(Containers.menu(), Containers::isShulker, true),
                () -> recordFromMenu(home)));
        }));
        return seq;
    }

    private Tasks.Step breakStep(BlockPos[] spot) {
        int[] ticks = {0};
        return () -> {
            if (mc.level.getBlockState(spot[0]).isAir()) return Tasks.Status.DONE;

            BlockUtils.breakBlock(spot[0], true);
            return ++ticks[0] > 300 ? Tasks.Status.FAIL : Tasks.Status.RUNNING;
        };
    }

    private BlockPos findPlaceSpot() {
        BlockPos base = mc.player.blockPosition();

        for (int r = 1; r <= 2; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx == 0 && dz == 0) continue;

                    BlockPos pos = base.offset(dx, 0, dz);
                    BlockPos below = pos.below();
                    boolean free = mc.level.getBlockState(pos).canBeReplaced() && mc.level.getBlockState(pos.above()).canBeReplaced();
                    boolean floor = !mc.level.getBlockState(below).getCollisionShape(mc.level, below).isEmpty();
                    if (free && floor) return pos;
                }
            }
        }
        return null;
    }

    private boolean equipShulker() {
        Inventory inventory = mc.player.getInventory();

        for (int i = 0; i < 9; i++) {
            if (Containers.isShulker(inventory.getItem(i))) {
                InvUtils.swap(i, false);
                return true;
            }
        }

        for (int i = 9; i < 36; i++) {
            if (Containers.isShulker(inventory.getItem(i))) {
                mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, i, 8, ContainerInput.SWAP, mc.player);
                InvUtils.swap(8, false);
                return true;
            }
        }
        return false;
    }

    private void placeShulker(BlockPos spot) {
        BlockPos below = spot.below();
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(below).add(0, 0.5, 0), Direction.UP, below, false);

        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getInteractAnimation(), false);
    }

    // ---- delivering ----

    private boolean carrying(OrderJob j) {
        for (String item : j.order.items) {
            if (Containers.count(item) > 0) return true;
        }
        return shulkerMode.get() == ShulkerMode.DeliverBox && !j.boxed.isEmpty() && Containers.countShulkers() > 0;
    }

    private BlockPos pickDropoff() {
        String dim = Containers.dim();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;

        for (Marker marker : data.markers.of(DROP)) {
            if (!marker.dim.equals(dim)) continue;
            if (dropChoice.get() == DropChoice.First) return marker.pos();

            double d = mc.player.distanceToSqr(marker.x, marker.y, marker.z);
            if (d < bestDistance) {
                bestDistance = d;
                best = marker.pos();
            }
        }
        return best;
    }

    private Tasks.Step deliverStep(OrderJob j) {
        return core.tasks.run(() -> {
            if (!carrying(j)) {
                j.seq.next(afterDeliverStep(j));
                return;
            }

            BlockPos drop = pickDropoff();
            if (drop == null) {
                error("No drop off chest is highlighted! Use highlight-mode DropOff.");
                j.seq.next(core.tasks.step(() -> Tasks.Status.FAIL));
                return;
            }

            Map<String, Integer> before = new HashMap<>();
            Tasks.Seq visit = core.tasks.visit("deliver", drop, null,
                () -> {
                    for (String item : j.order.items) before.put(item, Containers.count(item));
                    return depositClicks(j);
                },
                () -> afterDeposit(j, before));

            j.seq.next(visit, afterDeliverStep(j));
        });
    }

    private List<Containers.Click> depositClicks(OrderJob j) {
        boolean boxes = shulkerMode.get() == ShulkerMode.DeliverBox;

        return Containers.shiftAll(Containers.menu(),
            stack -> j.order.items.contains(Containers.id(stack)) || (boxes && Containers.isShulker(stack)),
            true);
    }

    private void afterDeposit(OrderJob j, Map<String, Integer> before) {
        for (String item : j.order.items) {
            int moved = before.getOrDefault(item, 0) - Containers.count(item);
            if (moved > 0) j.order.delivered.merge(item, moved, Integer::sum);
        }

        for (Map.Entry<String, Integer> entry : j.boxed.entrySet()) {
            j.order.delivered.merge(entry.getKey(), entry.getValue(), Integer::sum);
        }
        j.boxed.clear();
        saveNow();
    }

    private Tasks.Step afterDeliverStep(OrderJob j) {
        return core.tasks.run(() -> {
            if (anyNeed(j) && j.trip < maxTrips.get() && nextSource(j) != null) {
                j.trip++;
                j.seq.next(pickupStep(j));
            } else {
                finishOrder(j, null);
            }
        });
    }

    private void finishOrder(OrderJob j, String failNote) {
        StashData.OrderRecord order = j.order;
        if (!"active".equals(order.status)) return;

        boolean all = true;
        StringBuilder got = new StringBuilder();
        for (int i = 0; i < order.items.size(); i++) {
            String item = order.items.get(i);
            int want = order.counts.get(i);
            int have = order.delivered.getOrDefault(item, 0);
            if (have < want) all = false;

            if (i > 0) got.append(", ");
            got.append(have).append("/").append(want).append("x ").append(Containers.pretty(item));
        }

        order.status = all ? "done" : (failNote != null ? "failed" : "partial");

        String text;
        if (all) text = "Done! " + got + " are in the drop off chest.";
        else text = (failNote != null ? failNote + " " : "Out of stock for the rest. ") + "Delivered " + got + ".";

        reply(order.player, text);
        info("Order #%s for %s: %s", order.id, order.player, order.status);
        saveNow();

        if (orderLog.get()) {
            Discord.Embed embed = new Discord.Embed();
            embed.title = "Order #" + order.id + " " + order.status;
            embed.description = "**" + order.player + "**: " + got;
            embed.color = all ? 0x2ECC71 : 0xE67E22;
            embed.thumbnail = Discord.skin(order.player);
            logToDiscord(embed);
        }
    }
}
