package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.game.ReceiveMessageEvent;
import meteordevelopment.meteorclient.events.game.SendMessageEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BlockListSetting;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.ThreadLocalRandom;

public class StripeBuilder extends Module {
    private static final double TAU = Math.PI * 2;
    private static final int MAX_BFS_NODES = 20000;
    private static final String PROTO = "SB1";
    private static final int CHUNK_CHARS = 120;
    private static final int SYNC_DEBOUNCE_TICKS = 20;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgWave = settings.createGroup("Wave");
    private final SettingGroup sgMovement = settings.createGroup("Movement");
    private final SettingGroup sgSync = settings.createGroup("Sync");

    // ---- General ----

    private final Setting<List<Block>> blocks = sgGeneral.add(new BlockListSetting.Builder()
        .name("blocks")
        .description("Blocks to use for successive stripes. Keep these blocks in your hotbar.")
        .defaultValue(Blocks.STONE, Blocks.COBBLESTONE)
        .filter(block -> !block.defaultBlockState().isAir())
        .build()
    );

    private final Setting<Integer> stripeWidth = sgGeneral.add(new IntSetting.Builder()
        .name("stripe-width")
        .description("Width of each stripe, in blocks.")
        .defaultValue(6)
        .range(1, 128)
        .sliderRange(1, 32)
        .build()
    );

    private final Setting<Double> reach = sgGeneral.add(new DoubleSetting.Builder()
        .name("reach")
        .description("Maximum distance from your eyes to a block this module will try to place.")
        .defaultValue(4.5)
        .range(1, 6)
        .sliderRange(1, 6)
        .build()
    );

    private final Setting<Orientation> orientation = sgGeneral.add(new EnumSetting.Builder<Orientation>()
        .name("orientation")
        .description("Horizontal and vertical are relative to your facing direction when enabled.")
        .defaultValue(Orientation.Vertical)
        .build()
    );

    private final Setting<Integer> randomEvery = sgGeneral.add(new IntSetting.Builder()
        .name("random-every")
        .description("In Random mode, choose a new stripe direction every this many stripe widths.")
        .defaultValue(4)
        .range(1, 32)
        .sliderRange(1, 16)
        .visible(() -> orientation.get() == Orientation.Random)
        .build()
    );

    private final Setting<BuildMode> mode = sgGeneral.add(new EnumSetting.Builder<BuildMode>()
        .name("mode")
        .description("Area fills within reach. Auto also walks the platform edge for you (Creative only).")
        .defaultValue(BuildMode.Area)
        .build()
    );

    private final Setting<Integer> blocksPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("blocks-per-tick")
        .description("Maximum blocks to place within reach per tick.")
        .defaultValue(8)
        .range(1, 8)
        .sliderRange(1, 8)
        .build()
    );

    private final Setting<Boolean> replaceBlocks = sgGeneral.add(new BoolSetting.Builder()
        .name("replace-blocks")
        .description("Breaks existing blocks at build height that don't match the pattern and replaces them (Creative only).")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> replacePerTick = sgGeneral.add(new IntSetting.Builder()
        .name("replace-per-tick")
        .description("Max existing blocks to swap per tick. Low = it keeps up placing, high = fast but can leave holes.")
        .defaultValue(2)
        .range(1, 8)
        .sliderRange(1, 8)
        .visible(replaceBlocks::get)
        .build()
    );

    // ---- Wave ----

    private final Setting<WaveShape> waveShape = sgWave.add(new EnumSetting.Builder<WaveShape>()
        .name("wave-shape")
        .description("Swirl = marbled flowing bands, Sine = smooth waves, Triangle = zigzag, Rings = wobbly rings.")
        .defaultValue(WaveShape.Swirl)
        .build()
    );

    private final Setting<Double> waveAmplitude = sgWave.add(new DoubleSetting.Builder()
        .name("wave-amplitude")
        .description("How far (in blocks) the stripe edges swing back and forth.")
        .defaultValue(4)
        .range(0, 64)
        .sliderRange(0, 16)
        .visible(() -> waveShape.get() == WaveShape.Sine
            || waveShape.get() == WaveShape.Triangle
            || waveShape.get() == WaveShape.Rings)
        .build()
    );

    private final Setting<Double> waveLength = sgWave.add(new DoubleSetting.Builder()
        .name("wave-length")
        .description("Distance (in blocks) for one full wave.")
        .defaultValue(24)
        .range(4, 256)
        .sliderRange(4, 96)
        .visible(() -> waveShape.get() == WaveShape.Sine || waveShape.get() == WaveShape.Triangle)
        .build()
    );

    private final Setting<Integer> ringLobes = sgWave.add(new IntSetting.Builder()
        .name("ring-lobes")
        .description("Number of wobbles around each ring.")
        .defaultValue(6)
        .range(1, 32)
        .sliderRange(1, 16)
        .visible(() -> waveShape.get() == WaveShape.Rings)
        .build()
    );

    private final Setting<Double> swirlScale = sgWave.add(new DoubleSetting.Builder()
        .name("swirl-scale")
        .description("Size of the swirls in blocks. Bigger = larger, lazier eddies.")
        .defaultValue(40)
        .range(8, 300)
        .sliderRange(8, 120)
        .visible(() -> waveShape.get() == WaveShape.Swirl)
        .build()
    );

    private final Setting<Double> swirlStrength = sgWave.add(new DoubleSetting.Builder()
        .name("swirl-strength")
        .description("How far the bands get pushed around, in blocks. Higher = more curls and loops.")
        .defaultValue(60)
        .range(0, 400)
        .sliderRange(0, 150)
        .visible(() -> waveShape.get() == WaveShape.Swirl)
        .build()
    );

    private final Setting<Double> swirlWarp = sgWave.add(new DoubleSetting.Builder()
        .name("swirl-warp")
        .description("How much the flow twists back on itself. 0 = plain noise, ~3 = marbled, higher = chaotic.")
        .defaultValue(3)
        .range(0, 8)
        .sliderRange(0, 6)
        .visible(() -> waveShape.get() == WaveShape.Swirl)
        .build()
    );

    // ---- Movement ----

    private final Setting<Double> movementSpeed = sgMovement.add(new DoubleSetting.Builder()
        .name("movement-speed")
        .description("Max movement speed in Auto mode.")
        .defaultValue(0.3)
        .range(0.05, 1)
        .sliderRange(0.05, 0.5)
        .build()
    );

    private final Setting<Integer> lookahead = sgMovement.add(new IntSetting.Builder()
        .name("lookahead")
        .description("How many path nodes ahead the player aims for. Higher = smoother, wider corner cutting.")
        .defaultValue(3)
        .range(0, 12)
        .sliderRange(0, 8)
        .build()
    );

    private final Setting<Double> smoothing = sgMovement.add(new DoubleSetting.Builder()
        .name("smoothing")
        .description("How quickly velocity follows the desired direction. 1 = instant, lower = smoother.")
        .defaultValue(0.35)
        .range(0.05, 1)
        .sliderRange(0.05, 1)
        .build()
    );

    private final Setting<Integer> pathRadius = sgMovement.add(new IntSetting.Builder()
        .name("path-radius")
        .description("How far (in blocks) from you the pathfinder searches for the next edge to build.")
        .defaultValue(64)
        .range(8, 100)
        .sliderRange(8, 100)
        .build()
    );

    private final Setting<Double> compactness = sgMovement.add(new DoubleSetting.Builder()
        .name("compactness")
        .description("How strongly it prefers edges close to the platform center. 0 = nearest edge to you (long lines), higher = rounder platform.")
        .defaultValue(4)
        .range(0, 20)
        .sliderRange(0, 10)
        .build()
    );

    // ---- Sync ----

    private final Setting<String> whisperCommand = sgSync.add(new StringSetting.Builder()
        .name("whisper-command")
        .description("Command used to send private messages on this server (without the slash), e.g. msg, w, tell.")
        .defaultValue("msg")
        .build()
    );

    private final Setting<Double> syncSpread = sgSync.add(new DoubleSetting.Builder()
        .name("sync-spread")
        .description("In Auto mode, how strongly each synced player prefers its own slice of the platform so you don't walk over the same spot. 0 = off.")
        .defaultValue(0.5)
        .range(0, 3)
        .sliderRange(0, 2)
        .build()
    );

    /** Everything that decides which block goes where. The leader's copy is sent to workers. */
    private record Pattern(long seed, int phaseMilli, int ox, int oy, int oz, int fx, int fz,
                           int shape, int orient, int stripe, int randomEvery,
                           int amp10, int len10, int lobes, int scale10, int strength10, int warp10,
                           List<Integer> blockIds) {
    }

    private BlockPos origin;
    private int forwardLaneX;
    private int forwardLaneZ;
    private int rightLaneX;
    private int rightLaneZ;
    private long orientationSeed;
    private double wavePhase;
    private BuildMode activeMode;

    private Pattern pattern;
    private List<Block> activeBlocks = new ArrayList<>();

    // pathing state
    private final List<BlockPos> path = new ArrayList<>();
    private final Set<BlockPos> blacklist = new HashSet<>();
    private BlockPos pathGoal;
    private int pathIndex;
    private int repathTimer;
    private int stuckTicks;

    private boolean gravityOverridden;
    private boolean originalNoGravity;

    // sync state: leader side
    private String leaderToken;
    private final List<String> workers = new ArrayList<>();
    private final Set<String> invited = new HashSet<>();
    private Pattern lastSent;
    private Pattern candidate;
    private int stableTicks;

    // sync state: worker side
    private String syncLeader;
    private String syncToken;
    private boolean workerReady;
    private List<Block> syncedBlocks = new ArrayList<>();
    private String[] pendingFields;
    private int pendingParts = -1;
    private final Map<Integer, String> pendingBlockParts = new HashMap<>();

    // sync state: both
    private int mySlot;
    private int slotTotal = 1;
    private String pendingInviteLeader;
    private String pendingInviteToken;

    public StripeBuilder() {
        super(AddonTemplate.BUILDER_CATEGORY, "stripe-builder", "Continuously extends a flat platform in alternating block stripes.");
    }

    @Override
    public void onActivate() {
        clearSyncState();
        activeMode = mode.get();
        restartLocalPattern();
    }

    @Override
    public void onDeactivate() {
        endSyncOnDisable();
        stopCreativeMovement();
        origin = null;
        resetPathing();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        if (isWorker()) {
            // Wait for the leader's pattern, never build our own while synced.
            if (!workerReady) return;
            activeBlocks = syncedBlocks;
        } else {
            if (origin == null) {
                origin = mc.player.blockPosition().below();
                captureStripeAxes();
            }
            activeBlocks = blocks.get();
            pattern = buildLocalPattern(activeBlocks);
            tickLeaderSync();
        }

        if (activeMode != mode.get()) {
            stopCreativeMovement();
            resetPathing();
            activeMode = mode.get();
        }

        if (mode.get() == BuildMode.Auto) {
            tickAuto(activeBlocks);
            return;
        }

        if (activeBlocks.isEmpty()) return;

        fillReachableArea(activeBlocks);
    }

    private void restartLocalPattern() {
        orientationSeed = ThreadLocalRandom.current().nextLong();
        wavePhase = ((orientationSeed >>> 8) & 0xFFFF) / 65535.0 * TAU;
        resetPathing();

        if (mc.player == null) {
            origin = null;
            return;
        }

        origin = mc.player.blockPosition().below();
        captureStripeAxes();
    }

    // ------------------------------------------------------------------
    // Sync: commands typed in chat (only while the module is enabled)
    //   !sync invite <player>   leader: invite a worker
    //   !sync remove <player>   leader: kick a worker
    //   !sync stop              leader: end the session
    //   !sync accept / decline  answer an invite
    //   !sync leave             worker: leave the session
    //   !sync resync            worker: ask the leader to send the pattern again
    //   !sync list              show who is synced
    // ------------------------------------------------------------------

    @EventHandler
    private void onSend(SendMessageEvent event) {
        String message = event.message.trim();
        if (!message.toLowerCase().startsWith("!sync")) return;

        event.cancel();
        handleCommand(message.substring(5).trim());
    }

    private void handleCommand(String args) {
        String[] a = args.isEmpty() ? new String[0] : args.split("\\s+");
        String cmd = a.length > 0 ? a[0].toLowerCase() : "help";
        String arg = a.length > 1 ? a[1] : null;

        switch (cmd) {
            case "invite" -> invite(arg);
            case "remove", "kick" -> removeWorker(arg);
            case "stop" -> stopLeading();
            case "accept" -> acceptInvite();
            case "decline" -> declineInvite();
            case "leave" -> leaveSync();
            case "resync" -> resync();
            case "list" -> listSync();
            default -> {
                info("!sync invite <player> | remove <player> | stop   (leader)");
                info("!sync accept | decline | leave | resync   (worker)");
                info("!sync list");
            }
        }
    }

    private void invite(String name) {
        if (name == null) {
            error("Usage: !sync invite <player>");
            return;
        }
        if (isWorker()) {
            error("Only the leader can invite players. Use !sync leave first if you want to lead.");
            return;
        }
        if (name.equalsIgnoreCase(myName())) {
            error("You can't invite yourself.");
            return;
        }

        if (leaderToken == null) leaderToken = Long.toString(ThreadLocalRandom.current().nextLong(2176782336L), 36);
        invited.add(name.toLowerCase());
        whisper(name, String.join("|", PROTO, "I", leaderToken, myName()));
        info("Invite sent to %s. They need stripe-builder enabled and must type !sync accept.", name);
    }

    private void removeWorker(String name) {
        if (isWorker()) {
            error("Only the leader can remove players.");
            return;
        }
        if (name == null) {
            error("Usage: !sync remove <player>");
            return;
        }

        String found = findWorker(name);
        if (found == null) {
            error("%s isn't synced with you.", name);
            return;
        }

        whisper(found, String.join("|", PROTO, "R", leaderToken));
        workers.remove(found);
        invited.remove(found.toLowerCase());
        info("Removed %s.", found);
        sendStateAll();
    }

    private void stopLeading() {
        if (leaderToken == null) {
            error("You aren't leading a sync session.");
            return;
        }

        for (String worker : workers) whisper(worker, String.join("|", PROTO, "R", leaderToken));
        clearSyncState();
        info("Sync session ended.");
    }

    private void acceptInvite() {
        if (pendingInviteLeader == null) {
            error("You have no pending invite.");
            return;
        }
        if (leaderToken != null) {
            error("You're leading a session. Use !sync stop first.");
            return;
        }

        syncLeader = pendingInviteLeader;
        syncToken = pendingInviteToken;
        pendingInviteLeader = null;
        pendingInviteToken = null;
        workerReady = false;
        stopCreativeMovement();
        resetPathing();

        whisper(syncLeader, String.join("|", PROTO, "A", syncToken, myName()));
        info("Joined %s's session. Waiting for their pattern...", syncLeader);
    }

    private void declineInvite() {
        if (pendingInviteLeader == null) {
            error("You have no pending invite.");
            return;
        }

        info("Declined invite from %s.", pendingInviteLeader);
        pendingInviteLeader = null;
        pendingInviteToken = null;
    }

    private void leaveSync() {
        if (!isWorker()) {
            error("You aren't a worker in any session.");
            return;
        }

        whisper(syncLeader, String.join("|", PROTO, "L", syncToken, myName()));
        info("Left %s's session. Building your own pattern from here.", syncLeader);
        clearSyncState();
        stopCreativeMovement();
        restartLocalPattern();
    }

    private void resync() {
        if (!isWorker()) {
            error("You aren't a worker in any session.");
            return;
        }

        whisper(syncLeader, String.join("|", PROTO, "A", syncToken, myName()));
        info("Asked %s to send the pattern again.", syncLeader);
    }

    private void listSync() {
        if (leaderToken != null) {
            info("You are the leader. Workers: %s", workers.isEmpty() ? "none yet" : String.join(", ", workers));
        } else if (isWorker()) {
            info("You are a worker for %s (%s).", syncLeader, workerReady ? "synced" : "waiting for pattern");
        } else {
            info("Not in a sync session.");
        }
    }

    // ------------------------------------------------------------------
    // Sync: incoming messages
    // ------------------------------------------------------------------

    @EventHandler
    private void onReceive(ReceiveMessageEvent event) {
        String text = event.getMessage().getString();
        int start = text.indexOf(PROTO + "|");
        if (start < 0) return;

        String payload = text.substring(start).split("\\s+")[0];
        String[] f = payload.split("\\|");
        if (f.length < 3) return;

        // It's one of ours, keep it out of the chat (this also hides the echo of our own whispers).
        event.cancel();

        try {
            switch (f[1]) {
                case "I" -> onInvite(f);
                case "A" -> onAccept(f);
                case "L" -> onLeave(f);
                case "R" -> onRemoved(f);
                case "S" -> onState(f);
                case "B" -> onBlocks(f);
                default -> { }
            }
        } catch (RuntimeException e) {
            // Malformed or forged payload, ignore it.
        }
    }

    private void onInvite(String[] f) {
        if (f.length < 4) return;
        String name = f[3];
        if (name.equalsIgnoreCase(myName())) return;
        if (isWorker() || leaderToken != null) return;

        pendingInviteToken = f[2];
        pendingInviteLeader = name;
        info("%s invited you to sync builds. Type !sync accept or !sync decline.", name);
    }

    private void onAccept(String[] f) {
        if (f.length < 4 || leaderToken == null || !leaderToken.equals(f[2])) return;

        String name = f[3];
        if (name.equalsIgnoreCase(myName()) || !invited.contains(name.toLowerCase())) return;

        String existing = findWorker(name);
        if (existing != null) {
            // Already in, they just want the pattern again.
            sendState(existing, workers.indexOf(existing) + 1, workers.size() + 1);
            return;
        }

        workers.add(name);
        info("%s joined your session.", name);
        sendStateAll();
    }

    private void onLeave(String[] f) {
        if (f.length < 4 || leaderToken == null || !leaderToken.equals(f[2])) return;

        String found = findWorker(f[3]);
        if (found == null) return;

        workers.remove(found);
        invited.remove(found.toLowerCase());
        info("%s left your session.", found);
        sendStateAll();
    }

    private void onRemoved(String[] f) {
        if (!isWorker() || !syncToken.equals(f[2])) return;

        info("%s ended your sync. Building your own pattern from here.", syncLeader);
        clearSyncState();
        stopCreativeMovement();
        restartLocalPattern();
    }

    private void onState(String[] f) {
        if (!isWorker() || !syncToken.equals(f[2]) || f.length < 23) return;

        pendingFields = f.clone();
        pendingParts = Integer.parseInt(f[22]);
        pendingBlockParts.clear();
        tryApplyState();
    }

    private void onBlocks(String[] f) {
        if (!isWorker() || !syncToken.equals(f[2]) || f.length < 5) return;

        pendingBlockParts.put(Integer.parseInt(f[3]), f[4]);
        tryApplyState();
    }

    private void tryApplyState() {
        if (pendingFields == null || pendingParts < 0 || pendingBlockParts.size() < pendingParts) return;

        String[] f = pendingFields;

        List<Integer> ids = new ArrayList<>();
        List<Block> decoded = new ArrayList<>();
        for (int i = 0; i < pendingParts; i++) {
            String part = pendingBlockParts.get(i);
            if (part == null) return;

            for (String token : part.split(",")) {
                if (token.isEmpty()) continue;
                int id = Integer.parseInt(token, 36);
                Block block = BuiltInRegistries.BLOCK.byId(id);
                if (block.defaultBlockState().isAir()) continue;

                ids.add(id);
                decoded.add(block);
            }
        }

        Pattern p = new Pattern(
            Long.parseLong(f[5], 36), Integer.parseInt(f[6]),
            Integer.parseInt(f[7]), Integer.parseInt(f[8]), Integer.parseInt(f[9]),
            Integer.parseInt(f[10]), Integer.parseInt(f[11]),
            Integer.parseInt(f[12]), Integer.parseInt(f[13]), Integer.parseInt(f[14]), Integer.parseInt(f[15]),
            Integer.parseInt(f[16]), Integer.parseInt(f[17]), Integer.parseInt(f[18]),
            Integer.parseInt(f[19]), Integer.parseInt(f[20]), Integer.parseInt(f[21]),
            ids
        );

        mySlot = Integer.parseInt(f[3]);
        slotTotal = Math.max(1, Integer.parseInt(f[4]));

        pattern = p;
        syncedBlocks = decoded;
        orientationSeed = p.seed();
        wavePhase = p.phaseMilli() / 1000.0;
        origin = new BlockPos(p.ox(), p.oy(), p.oz());
        forwardLaneX = p.fx();
        forwardLaneZ = p.fz();
        rightLaneX = p.fz();
        rightLaneZ = -p.fx();

        if (!workerReady) info("Synced with %s. Stand on the platform and keep the blocks in your hotbar.", syncLeader);
        workerReady = true;

        pendingFields = null;
        pendingParts = -1;
        pendingBlockParts.clear();
    }

    // ------------------------------------------------------------------
    // Sync: leader broadcasting
    // ------------------------------------------------------------------

    /** Sends the pattern to workers once the leader has stopped changing settings for a moment. */
    private void tickLeaderSync() {
        if (leaderToken == null || workers.isEmpty()) return;

        if (!pattern.equals(candidate)) {
            candidate = pattern;
            stableTicks = 0;
        } else if (!pattern.equals(lastSent) && ++stableTicks >= SYNC_DEBOUNCE_TICKS) {
            sendStateAll();
        }
    }

    private void sendStateAll() {
        mySlot = 0;
        slotTotal = workers.size() + 1;
        if (pattern == null) return;

        for (int i = 0; i < workers.size(); i++) sendState(workers.get(i), i + 1, slotTotal);
        lastSent = pattern;
    }

    private void sendState(String worker, int slot, int total) {
        Pattern p = pattern;
        if (p == null || leaderToken == null) return;

        List<String> parts = chunkIds(p.blockIds());
        String head = String.join("|", PROTO, "S", leaderToken,
            String.valueOf(slot), String.valueOf(total),
            Long.toString(p.seed(), 36), String.valueOf(p.phaseMilli()),
            String.valueOf(p.ox()), String.valueOf(p.oy()), String.valueOf(p.oz()),
            String.valueOf(p.fx()), String.valueOf(p.fz()),
            String.valueOf(p.shape()), String.valueOf(p.orient()),
            String.valueOf(p.stripe()), String.valueOf(p.randomEvery()),
            String.valueOf(p.amp10()), String.valueOf(p.len10()), String.valueOf(p.lobes()),
            String.valueOf(p.scale10()), String.valueOf(p.strength10()), String.valueOf(p.warp10()),
            String.valueOf(parts.size()));

        whisper(worker, head);
        for (int i = 0; i < parts.size(); i++) {
            whisper(worker, String.join("|", PROTO, "B", leaderToken, String.valueOf(i), parts.get(i)));
        }
    }

    private List<String> chunkIds(List<Integer> ids) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (int id : ids) {
            String token = Integer.toString(id, 36);
            if (current.length() > 0 && current.length() + token.length() + 1 > CHUNK_CHARS) {
                parts.add(current.toString());
                current.setLength(0);
            }
            if (current.length() > 0) current.append(',');
            current.append(token);
        }

        if (current.length() > 0) parts.add(current.toString());
        return parts;
    }

    // ------------------------------------------------------------------
    // Sync: helpers
    // ------------------------------------------------------------------

    private boolean isWorker() {
        return syncLeader != null;
    }

    private String myName() {
        return mc.player.getName().getString();
    }

    private String findWorker(String name) {
        for (String worker : workers) {
            if (worker.equalsIgnoreCase(name)) return worker;
        }
        return null;
    }

    private void whisper(String player, String text) {
        if (mc.player == null) return;

        String command = whisperCommand.get().trim().replaceFirst("^/+", "");
        mc.player.connection.sendCommand(command + " " + player + " " + text);
    }

    private void endSyncOnDisable() {
        if (mc.player != null) {
            if (leaderToken != null) {
                for (String worker : workers) whisper(worker, String.join("|", PROTO, "R", leaderToken));
            } else if (isWorker()) {
                whisper(syncLeader, String.join("|", PROTO, "L", syncToken, myName()));
            }
        }
        clearSyncState();
    }

    private void clearSyncState() {
        leaderToken = null;
        workers.clear();
        invited.clear();
        lastSent = null;
        candidate = null;
        stableTicks = 0;

        syncLeader = null;
        syncToken = null;
        workerReady = false;
        syncedBlocks = new ArrayList<>();
        pendingFields = null;
        pendingParts = -1;
        pendingBlockParts.clear();

        pendingInviteLeader = null;
        pendingInviteToken = null;
        mySlot = 0;
        slotTotal = 1;
    }

    private Pattern buildLocalPattern(List<Block> selected) {
        List<Integer> ids = new ArrayList<>(selected.size());
        for (Block block : selected) ids.add(BuiltInRegistries.BLOCK.getId(block));

        return new Pattern(
            orientationSeed, (int) Math.round(wavePhase * 1000),
            origin.getX(), origin.getY(), origin.getZ(),
            forwardLaneX, forwardLaneZ,
            waveShape.get().ordinal(), orientation.get().ordinal(), stripeWidth.get(), randomEvery.get(),
            q10(waveAmplitude.get()), q10(waveLength.get()), ringLobes.get(),
            q10(swirlScale.get()), q10(swirlStrength.get()), q10(swirlWarp.get()),
            ids
        );
    }

    private static int q10(double value) {
        return (int) Math.round(value * 10);
    }

    // ------------------------------------------------------------------
    // Area filling
    // ------------------------------------------------------------------

    private void fillReachableArea(List<Block> selectedBlocks) {
        if (selectedBlocks.isEmpty()) return;

        int radius = (int) Math.ceil(reach.get());
        BlockPos playerPos = mc.player.blockPosition();
        Vec3 eyePos = mc.player.getEyePosition();
        double reachSq = reach.get() * reach.get();
        List<BlockPos> candidates = new ArrayList<>();

        for (int x = playerPos.getX() - radius; x <= playerPos.getX() + radius; x++) {
            for (int z = playerPos.getZ() - radius; z <= playerPos.getZ() + radius; z++) {
                BlockPos target = new BlockPos(x, origin.getY(), z);
                if (Vec3.atCenterOf(target).distanceToSqr(eyePos) <= reachSq) {
                    candidates.add(target);
                }
            }
        }

        candidates.sort((a, b) -> Double.compare(
            Vec3.atCenterOf(a).distanceToSqr(eyePos),
            Vec3.atCenterOf(b).distanceToSqr(eyePos)
        ));

        // Phase 1: fill empty spots first so the platform always has support to place against.
        Set<BlockPos> attempted = new HashSet<>();
        int placed = 0;
        boolean placedInPass;
        do {
            placedInPass = false;
            for (BlockPos target : candidates) {
                if (attempted.contains(target) || !mc.level.getBlockState(target).canBeReplaced()) continue;
                if (!canPlaceBlock(target, selectedBlocks)) continue;
                if (placed >= blocksPerTick.get()) return;

                attempted.add(target);
                if (placeBlock(target, selectedBlocks, false)) {
                    placed++;
                    placedInPass = true;
                } else return;
            }
        } while (placedInPass && placed < blocksPerTick.get());

        // Phase 2: swap wrong blocks, a few at a time. Each one is broken and re-placed right away.
        if (!replaceBlocks.get()) return;

        int replaced = 0;
        for (BlockPos target : candidates) {
            if (replaced >= replacePerTick.get() || placed >= blocksPerTick.get()) return;
            if (attempted.contains(target) || !shouldReplace(target, selectedBlocks)) continue;

            attempted.add(target);
            if (!BlockUtils.breakBlock(target, true)) continue;

            replaced++;
            if (mc.level.getBlockState(target).canBeReplaced() && canPlaceBlock(target, selectedBlocks)) {
                if (placeBlock(target, selectedBlocks, false)) placed++;
            }
        }
    }

    /** True if there is a solid block here that doesn't match the pattern and should be swapped out. */
    private boolean shouldReplace(BlockPos target, List<Block> selectedBlocks) {
        if (!replaceBlocks.get() || selectedBlocks.isEmpty()) return false;
        if (mc.gameMode.getPlayerMode() != GameType.CREATIVE) return false;

        var state = mc.level.getBlockState(target);
        if (state.isAir() || state.canBeReplaced()) return false;
        if (state.getDestroySpeed(mc.level, target) < 0) return false; // bedrock etc.

        Block wanted = stripeBlock(target, selectedBlocks);
        if (state.getBlock() == wanted) return false;
        if (!findBlockItem(wanted).found()) return false;

        // Only break it if something solid will still be next to the gap to place against.
        return isSolid(target.below()) || isSolid(target.north()) || isSolid(target.south())
            || isSolid(target.east()) || isSolid(target.west());
    }

    private boolean isSolid(BlockPos pos) {
        var state = mc.level.getBlockState(pos);
        return !state.canBeReplaced() && !state.getCollisionShape(mc.level, pos).isEmpty();
    }

    // ------------------------------------------------------------------
    // Auto mode: simple Baritone-style frontier pathing
    // ------------------------------------------------------------------

    private void tickAuto(List<Block> selectedBlocks) {
        if (mc.gameMode.getPlayerMode() != GameType.CREATIVE) {
            error("Auto mode requires Creative mode.");
            toggle();
            return;
        }

        startCreativeMovement();

        if (selectedBlocks.isEmpty()) {
            steer(0, 0);
            return;
        }

        fillReachableArea(selectedBlocks);

        if (--repathTimer <= 0 || path.isEmpty()) computePath();

        followPath();
    }

    /** BFS over built blocks. Picks the edge closest to the platform center (weighted against walking distance). */
    private void computePath() {
        path.clear();
        pathIndex = 0;

        BlockPos start = new BlockPos(Mth.floor(mc.player.getX()), origin.getY(), Mth.floor(mc.player.getZ()));
        if (!walkable(start)) {
            pathGoal = null;
            repathTimer = 5;
            return;
        }

        int maxR = pathRadius.get();
        boolean goalValid = pathGoal != null && isFrontier(pathGoal);

        Deque<BlockPos> queue = new ArrayDeque<>();
        Map<BlockPos, BlockPos> parent = new HashMap<>();
        Map<BlockPos, Integer> depth = new HashMap<>();
        parent.put(start, start);
        depth.put(start, 0);
        queue.add(start);

        BlockPos found = null;
        double bestScore = Double.MAX_VALUE;
        int visited = 0;

        while (!queue.isEmpty() && visited++ < MAX_BFS_NODES) {
            BlockPos cur = queue.poll();

            if (goalValid) {
                // Sticky goal: stop as soon as we reach it.
                if (cur.equals(pathGoal)) {
                    found = cur;
                    break;
                }
            } else if (isFrontier(cur)) {
                double cx = cur.getX() - origin.getX();
                double cz = cur.getZ() - origin.getZ();
                double radius = Math.sqrt(cx * cx + cz * cz);
                double score = compactness.get() * radius + depth.get(cur) + sectorPenalty(cx, cz, radius);
                if (score < bestScore) {
                    bestScore = score;
                    found = cur;
                }
            }

            int d = depth.get(cur) + 1;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;

                    BlockPos next = cur.offset(dx, 0, dz);
                    if (parent.containsKey(next)) continue;
                    if (Math.abs(next.getX() - start.getX()) > maxR
                        || Math.abs(next.getZ() - start.getZ()) > maxR) continue;
                    if (!walkable(next)) continue;
                    if (dx != 0 && dz != 0
                        && (!walkable(cur.offset(dx, 0, 0)) || !walkable(cur.offset(0, 0, dz)))) continue;

                    parent.put(next, cur);
                    depth.put(next, d);
                    queue.add(next);
                }
            }
        }

        if (found == null) {
            pathGoal = null;
            repathTimer = 1;
            return;
        }

        pathGoal = found;
        for (BlockPos p = found; ; p = parent.get(p)) {
            path.add(p);
            if (p.equals(start)) break;
        }
        Collections.reverse(path);
        repathTimer = 10;
    }

    /** When synced, each player prefers its own slice of the platform so you don't all walk the same edge. */
    private double sectorPenalty(double cx, double cz, double radius) {
        if (slotTotal <= 1 || syncSpread.get() <= 0) return 0;

        double angle = StrictMath.atan2(cz, cx);
        double wanted = TAU * mySlot / slotTotal;
        double diff = Math.abs(((angle - wanted) % TAU + TAU + Math.PI) % TAU - Math.PI);
        return diff * Math.max(radius, 1) * syncSpread.get();
    }

    private void followPath() {
        if (path.isEmpty()) {
            steer(0, 0);
            return;
        }

        // Advance along the path as we pass nodes.
        while (pathIndex + 1 < path.size()
            && (horizontalDistSq(path.get(pathIndex)) < 0.36
            || horizontalDistSq(path.get(pathIndex + 1)) <= horizontalDistSq(path.get(pathIndex)))) {
            pathIndex++;
        }

        // Arrived at the goal: wait for the fill to finish, give up on it if it never does.
        BlockPos goal = path.get(path.size() - 1);
        if (horizontalDistSq(goal) < 0.25) {
            if (++stuckTicks > 20) {
                blacklist.add(goal);
                pathGoal = null;
                path.clear();
                stuckTicks = 0;
                repathTimer = 0;
            }
            steer(0, 0);
            return;
        }
        stuckTicks = 0;

        BlockPos aim = path.get(Math.min(pathIndex + lookahead.get(), path.size() - 1));
        Vec3 center = Vec3.atBottomCenterOf(aim);
        double dx = center.x - mc.player.getX();
        double dz = center.z - mc.player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);

        if (dist < 0.05) {
            steer(0, 0);
            return;
        }

        // Never ask for more speed than the distance left, which prevents overshoot jitter.
        double speed = Math.min(movementSpeed.get(), dist);
        steer(dx / dist * speed, dz / dist * speed);
    }

    private boolean walkable(BlockPos pos) {
        var state = mc.level.getBlockState(pos);
        if (state.canBeReplaced() || state.getCollisionShape(mc.level, pos).isEmpty()) return false;

        // Headroom so the path doesn't run through walls.
        return mc.level.getBlockState(pos.above()).getCollisionShape(mc.level, pos.above()).isEmpty()
            && mc.level.getBlockState(pos.above(2)).getCollisionShape(mc.level, pos.above(2)).isEmpty();
    }

    private boolean isFrontier(BlockPos pos) {
        if (blacklist.contains(pos)) return false;

        return needsWork(pos.east()) || needsWork(pos.west()) || needsWork(pos.south()) || needsWork(pos.north());
    }

    private boolean needsWork(BlockPos pos) {
        return mc.level.getBlockState(pos).canBeReplaced() || shouldReplace(pos, activeBlocks);
    }

    /** Smoothly blends current horizontal velocity toward the desired one and holds platform height. */
    private void steer(double desiredX, double desiredZ) {
        Vec3 velocity = mc.player.getDeltaMovement();
        double k = smoothing.get();
        double vx = velocity.x + (desiredX - velocity.x) * k;
        double vz = velocity.z + (desiredZ - velocity.z) * k;
        if (Math.abs(vx) < 1e-4) vx = 0;
        if (Math.abs(vz) < 1e-4) vz = 0;

        double holdY = origin.getY() + 1.0;
        double vy = Math.max(-0.2, Math.min(0.2, (holdY - mc.player.getY()) * 0.5));
        if (Math.abs(holdY - mc.player.getY()) < 0.02) vy = 0;

        mc.player.setDeltaMovement(vx, vy, vz);
    }

    private double horizontalDistSq(BlockPos cell) {
        double dx = cell.getX() + 0.5 - mc.player.getX();
        double dz = cell.getZ() + 0.5 - mc.player.getZ();
        return dx * dx + dz * dz;
    }

    private void resetPathing() {
        path.clear();
        blacklist.clear();
        pathGoal = null;
        pathIndex = 0;
        repathTimer = 0;
        stuckTicks = 0;
    }

    // ------------------------------------------------------------------
    // Placement + stripe/wave logic (reads only the shared Pattern, so synced players match exactly)
    // ------------------------------------------------------------------

    private boolean placeBlock(BlockPos target, List<Block> selectedBlocks, boolean rotate) {
        if (!canPlaceBlock(target, selectedBlocks)) return false;

        Block block = stripeBlock(target, selectedBlocks);
        FindItemResult item = findBlockItem(block);
        if (!item.found()) return false;

        return BlockUtils.place(target, item, rotate, 50, true, true);
    }

    private boolean canPlaceBlock(BlockPos target, List<Block> selectedBlocks) {
        if (selectedBlocks.isEmpty()
            || !mc.level.getBlockState(target).canBeReplaced()
            || BlockUtils.getPlaceSide(target) == null) return false;

        return findBlockItem(stripeBlock(target, selectedBlocks)).found();
    }

    private Block stripeBlock(BlockPos target, List<Block> selectedBlocks) {
        Pattern p = pattern;
        int dx = target.getX() - p.ox();
        int dz = target.getZ() - p.oz();
        double phase = p.phaseMilli() / 1000.0;

        int forwardX = p.fx();
        int forwardZ = p.fz();
        int rightX = forwardZ;
        int rightZ = -forwardX;

        boolean horizontal = switch (Orientation.values()[p.orient()]) {
            case Horizontal -> true;
            case Vertical -> false;
            case Random -> {
                int shell = Math.max(Math.abs(dx), Math.abs(dz));
                int region = Math.floorDiv(shell, p.stripe() * p.randomEvery());
                yield new SplittableRandom(p.seed() ^ region).nextBoolean();
            }
        };

        // "along" is the axis the stripes advance on, "across" runs parallel to the stripe edges.
        int alongX = horizontal ? forwardX : rightX;
        int alongZ = horizontal ? forwardZ : rightZ;
        int acrossX = horizontal ? rightX : forwardX;
        int acrossZ = horizontal ? rightZ : forwardZ;

        double along = dx * alongX + dz * alongZ;
        double across = dx * acrossX + dz * acrossZ;

        double amplitude = p.amp10() / 10.0;
        double length = p.len10() / 10.0;

        double offset = switch (WaveShape.values()[p.shape()]) {
            case None -> along;
            case Sine -> along + amplitude * StrictMath.sin(TAU * across / length + phase);
            case Triangle -> {
                double t = across / length + phase / TAU;
                double tri = 4 * Math.abs(t - Math.floor(t + 0.5)) - 1;
                yield along + amplitude * tri;
            }
            case Rings -> {
                double radius = Math.sqrt((double) dx * dx + (double) dz * dz);
                double angle = StrictMath.atan2(dz, dx);
                // Cap the wobble near the centre so stripes don't get squeezed to 1 block.
                double maxAmp = radius / p.lobes() * 0.6;
                double amp = Math.min(amplitude, maxAmp);
                yield radius + amp * StrictMath.sin(angle * p.lobes() + phase);
            }
            case Swirl -> {
                // Domain-warped noise: noise that feeds itself, which gives marbled, eddying flow.
                double s = 10.0 / p.scale10();
                double px = dx * s;
                double pz = dz * s;
                double w = p.warp10() / 10.0;

                double qx = fbm(px + 5.2, pz + 1.3);
                double qz = fbm(px + 9.7, pz + 8.3);
                double rx = fbm(px + w * qx + 1.7, pz + w * qz + 9.2);
                double rz = fbm(px + w * qx + 8.3, pz + w * qz + 2.8);
                double f = fbm(px + w * rx, pz + w * rz);

                yield along + (p.strength10() / 10.0) * (f - 0.5) * 2;
            }
        };

        int stripeIndex = (int) Math.floor(offset / p.stripe());
        return selectedBlocks.get(Math.floorMod(stripeIndex, selectedBlocks.size()));
    }

    // ------------------------------------------------------------------
    // Noise
    // ------------------------------------------------------------------

    private double hash01(int x, int z) {
        long h = pattern.seed() + x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private double valueNoise(double x, double z) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = fade(x - x0);
        double fz = fade(z - z0);

        double a = hash01(x0, z0);
        double b = hash01(x0 + 1, z0);
        double c = hash01(x0, z0 + 1);
        double d = hash01(x0 + 1, z0 + 1);

        return lerp(lerp(a, b, fx), lerp(c, d, fx), fz);
    }

    /** 3-octave fractal noise, returns roughly 0..1. */
    private double fbm(double x, double z) {
        double sum = 0;
        double amp = 0.5;
        double norm = 0;
        for (int i = 0; i < 3; i++) {
            sum += amp * valueNoise(x, z);
            norm += amp;
            x = x * 2.03 + 17.1;
            z = z * 2.03 + 31.7;
            amp *= 0.5;
        }
        return sum / norm;
    }

    private FindItemResult findBlockItem(Block block) {
        return InvUtils.findInHotbar(stack ->
            stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() == block
        );
    }

    private void captureStripeAxes() {
        double yaw = Math.toRadians(mc.player.getYRot());
        int forwardX;
        int forwardZ;
        if (Math.abs(Math.sin(yaw)) > Math.abs(Math.cos(yaw))) {
            forwardX = Math.sin(yaw) > 0 ? -1 : 1;
            forwardZ = 0;
        } else {
            forwardX = 0;
            forwardZ = Math.cos(yaw) > 0 ? 1 : -1;
        }

        forwardLaneX = forwardX;
        forwardLaneZ = forwardZ;
        rightLaneX = forwardZ;
        rightLaneZ = -forwardX;
    }

    private void startCreativeMovement() {
        if (gravityOverridden) return;

        originalNoGravity = mc.player.isNoGravity();
        mc.player.setNoGravity(true);
        gravityOverridden = true;
    }

    private void stopCreativeMovement() {
        if (!gravityOverridden) return;

        if (mc.player != null) {
            mc.player.setNoGravity(originalNoGravity);
            Vec3 velocity = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(0, velocity.y, 0);
        }

        gravityOverridden = false;
    }

    private enum BuildMode {
        Area,
        Auto
    }

    private enum Orientation {
        Horizontal,
        Vertical,
        Random
    }

    private enum WaveShape {
        None,
        Sine,
        Triangle,
        Rings,
        Swirl
    }
}