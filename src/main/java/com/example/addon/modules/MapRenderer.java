package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.world.TickRate;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * Flies you at the sky limit in Creative along a route that covers a big square,
 * so the server sends you every chunk and Xaero's map can draw them.
 */
public class MapRenderer extends Module {
    private static final double TAU = Math.PI * 2;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgMovement = settings.createGroup("Movement");
    private final SettingGroup sgLag = settings.createGroup("Lag Pause");

    // ---- General ----

    private final Setting<RoutePattern> pattern = sgGeneral.add(new EnumSetting.Builder<RoutePattern>()
        .name("pattern")
        .description("Zigzag = straight lanes up and down. Spiral = round spiral (covers a circle). CubicSpiral = square spiral with corners (covers the whole square).")
        .defaultValue(RoutePattern.Zigzag)
        .build()
    );

    private final Setting<Integer> mapSize = sgGeneral.add(new IntSetting.Builder()
        .name("map-size")
        .description("Side of the square to explore, in blocks. 10000 = 10k x 10k, 1000000 = 1 million x 1 million.")
        .defaultValue(10000)
        .range(256, 2000000)
        .sliderRange(1000, 1000000)
        .build()
    );

    private final Setting<CenterMode> center = sgGeneral.add(new EnumSetting.Builder<CenterMode>()
        .name("center")
        .description("Player = the square is centered where you enable the module. Origin = centered on 0, 0.")
        .defaultValue(CenterMode.Player)
        .build()
    );

    private final Setting<ZigzagAxis> zigzagAxis = sgGeneral.add(new EnumSetting.Builder<ZigzagAxis>()
        .name("zigzag-direction")
        .description("NorthSouth = lanes go top to bottom on the map. EastWest = lanes go left to right.")
        .defaultValue(ZigzagAxis.NorthSouth)
        .visible(() -> pattern.get() == RoutePattern.Zigzag)
        .build()
    );

    private final Setting<AltitudeMode> altitude = sgGeneral.add(new EnumSetting.Builder<AltitudeMode>()
        .name("altitude")
        .description("SkyLimit = top of the dimension. Current = stay at the height where you turned it on. Custom = use fly-height. It never flies you down below your own height in SkyLimit mode.")
        .defaultValue(AltitudeMode.SkyLimit)
        .build()
    );

    private final Setting<Integer> flyHeight = sgGeneral.add(new IntSetting.Builder()
        .name("fly-height")
        .description("Height to fly at in Custom altitude mode.")
        .defaultValue(250)
        .range(-64, 2000)
        .sliderRange(0, 400)
        .visible(() -> altitude.get() == AltitudeMode.Custom)
        .build()
    );

    private final Setting<Double> coverage = sgGeneral.add(new DoubleSetting.Builder()
        .name("coverage")
        .description("Distance between lanes as a part of the loaded-chunk width. 1 = lanes touch, lower = more overlap (safer, slower).")
        .defaultValue(0.9)
        .range(0.3, 1)
        .sliderRange(0.5, 1)
        .build()
    );

    private final Setting<Integer> chunkRadius = sgGeneral.add(new IntSetting.Builder()
        .name("chunk-radius")
        .description("How many chunks around you the server sends. 0 = detect automatically.")
        .defaultValue(0)
        .range(0, 64)
        .sliderRange(0, 32)
        .build()
    );

    private final Setting<Boolean> faceDirection = sgGeneral.add(new BoolSetting.Builder()
        .name("face-direction")
        .description("Slowly turn your camera toward where you are flying.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> debug = sgGeneral.add(new BoolSetting.Builder()
        .name("debug")
        .description("Print what the module is doing every 2 seconds. Turn on if something doesn't work.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> resume = sgGeneral.add(new BoolSetting.Builder()
        .name("resume")
        .description("If you turn it off and on again with the same settings, continue where you stopped.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> progressMessages = sgGeneral.add(new BoolSetting.Builder()
        .name("progress-messages")
        .description("Print progress in chat every minute.")
        .defaultValue(true)
        .build()
    );

    // ---- Movement ----

    private final Setting<Double> speed = sgMovement.add(new DoubleSetting.Builder()
        .name("speed")
        .description("Flying speed in blocks per tick (1 = 20 blocks per second). Too fast can get you kicked or outrun the chunk loading.")
        .defaultValue(1)
        .range(0.1, 5)
        .sliderRange(0.1, 3)
        .build()
    );

    private final Setting<Double> smoothing = sgMovement.add(new DoubleSetting.Builder()
        .name("smoothing")
        .description("How quickly speed follows the wanted direction. 1 = instant, lower = smoother turns.")
        .defaultValue(0.2)
        .range(0.05, 1)
        .sliderRange(0.05, 1)
        .build()
    );

    private final Setting<Double> arrivalRadius = sgMovement.add(new DoubleSetting.Builder()
        .name("arrival-radius")
        .description("How close (in blocks) to a waypoint counts as reached. Bigger = rounder corners.")
        .defaultValue(8)
        .range(1, 64)
        .sliderRange(1, 32)
        .build()
    );

    // ---- Lag pause ----

    private final Setting<Boolean> lagPause = sgLag.add(new BoolSetting.Builder()
        .name("lag-pause")
        .description("Stop flying while the server lags or chunks are not loaded yet.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> minTps = sgLag.add(new DoubleSetting.Builder()
        .name("min-tps")
        .description("Pause when the server TPS goes below this.")
        .defaultValue(15)
        .range(1, 20)
        .sliderRange(5, 20)
        .visible(lagPause::get)
        .build()
    );

    private final Setting<Double> stallSeconds = sgLag.add(new DoubleSetting.Builder()
        .name("stall-seconds")
        .description("Pause when the server sends no time update for this many seconds.")
        .defaultValue(2)
        .range(0.5, 30)
        .sliderRange(0.5, 10)
        .visible(lagPause::get)
        .build()
    );

    private final Setting<Boolean> waitForChunks = sgLag.add(new BoolSetting.Builder()
        .name("wait-for-chunks")
        .description("Stop when the chunk in front of you is not loaded yet, and go on when it arrives.")
        .defaultValue(true)
        .visible(lagPause::get)
        .build()
    );

    private final Setting<Integer> chunkMargin = sgLag.add(new IntSetting.Builder()
        .name("chunk-margin")
        .description("How many chunks before the edge of your view distance it checks. Higher = waits earlier.")
        .defaultValue(2)
        .range(0, 16)
        .sliderRange(0, 8)
        .visible(() -> lagPause.get() && waitForChunks.get())
        .build()
    );

    private final Setting<Boolean> adaptiveSpeed = sgLag.add(new BoolSetting.Builder()
        .name("adaptive-speed")
        .description("Slow down smoothly when chunks in front of you are loading late, instead of stopping suddenly.")
        .defaultValue(true)
        .visible(() -> lagPause.get() && waitForChunks.get())
        .build()
    );

    private final Setting<Integer> maxWait = sgLag.add(new IntSetting.Builder()
        .name("max-wait-seconds")
        .description("Give up waiting for one chunk after this many seconds and keep going.")
        .defaultValue(15)
        .range(1, 120)
        .sliderRange(1, 60)
        .visible(() -> lagPause.get() && waitForChunks.get())
        .build()
    );

    // ---- State ----

    private Route route;
    private double[] target;
    private long consumed;
    private int waitTicks;
    private int graceTicks;
    private int pausedTicks;
    private boolean pauseAnnounced;
    private long lastProgressMs;
    private long startMs;
    private double holdY;
    private boolean paused;
    private double speedScale = 1;
    private int climbTicks;
    private double climbStartY;
    private boolean gravityOverridden;
    private boolean originalNoGravity;

    private String savedSignature;
    private long savedIndex;
    private double savedCenterX;
    private double savedCenterZ;

    public MapRenderer() {
        super(AddonTemplate.BUILDER_CATEGORY, "map-renderer", "Flies a route at the sky limit so the server sends every chunk to your map mod.");
    }

    @Override
    public void onActivate() {
        route = null;
        target = null;
        consumed = 0;
        waitTicks = 0;
        graceTicks = 0;
        pausedTicks = 0;
        pauseAnnounced = false;
        lastProgressMs = System.currentTimeMillis();
        startMs = lastProgressMs;
        paused = false;
        speedScale = 1;
        climbTicks = 0;

        if (mc.player == null || mc.level == null) {
            toggle();
            return;
        }

        holdY = mc.player.getY();

        // No gravity, so we can never fall or "walk" even if the fly flag gets reset.
        originalNoGravity = mc.player.isNoGravity();
        mc.player.setNoGravity(true);
        gravityOverridden = true;

        double spacing = laneSpacing();
        String signature = pattern.get() + "|" + mapSize.get() + "|" + center.get() + "|" + zigzagAxis.get()
            + "|" + Math.round(spacing);

        double cx;
        double cz;
        long skip = 0;
        boolean resumed = resume.get() && signature.equals(savedSignature);

        if (resumed) {
            cx = savedCenterX;
            cz = savedCenterZ;
            skip = savedIndex;
        } else {
            cx = center.get() == CenterMode.Origin ? 0 : Math.floor(mc.player.getX());
            cz = center.get() == CenterMode.Origin ? 0 : Math.floor(mc.player.getZ());
            savedSignature = signature;
            savedCenterX = cx;
            savedCenterZ = cz;
            savedIndex = 0;
        }

        route = createRoute(cx, cz, spacing);
        for (long i = 0; i < skip; i++) {
            if (route.next() == null) break;
            consumed++;
        }

        double size = mapSize.get();
        double length = switch (pattern.get()) {
            case Zigzag -> Math.ceil(size / spacing) * (size + spacing);
            case Spiral -> Math.PI * (size / 2) * (size / 2) / spacing;
            case CubicSpiral -> size * size / spacing;
        };
        double hours = length / (speed.get() * 20) / 3600;

        info("%s %dx%d around %d, %d. Lane spacing %d blocks.",
            resumed ? "Resuming" : "Starting", mapSize.get(), mapSize.get(), (int) cx, (int) cz, Math.round(spacing));
        info("About %.1f hours at the current speed (more if the server lags).", hours);
        if (pattern.get() == RoutePattern.Spiral) info("Spiral covers a circle. Use CubicSpiral to cover the whole square.");
    }

    @Override
    public void onDeactivate() {
        if (route != null && savedSignature != null) savedIndex = Math.max(0, consumed - 1);

        if (mc.player != null) {
            mc.player.setDeltaMovement(0, 0, 0);
            if (gravityOverridden) mc.player.setNoGravity(originalNoGravity);
        }
        gravityOverridden = false;
        paused = false;

        route = null;
        target = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null || route == null) return;

        if (mc.gameMode.getPlayerMode() != GameType.CREATIVE) {
            error("Map Renderer needs Creative mode.");
            toggle();
            return;
        }

        if (graceTicks > 0) graceTicks--;
        if (!ensureFlying()) return;

        double px = mc.player.getX();
        double pz = mc.player.getZ();
        double py = mc.player.getY();

        // 1. Climb to the sky limit before we move sideways.
        double targetY = targetHeight();
        double dy = targetY - py;
        double climbSpeed = Mth.clamp(speed.get(), 0.5, 1.5);
        double desiredVy = Math.abs(dy) < 0.05 ? 0 : Mth.clamp(dy * 0.25, -climbSpeed, climbSpeed);
        boolean climbing = Math.abs(dy) > 2;

        if (climbing) {
            if (climbIsBlocked(py)) return;
        } else {
            climbTicks = 0;
        }

        // 2. Pick the waypoint we are flying to.
        if (target == null) {
            target = nextWaypoint();
            if (target == null) {
                finish();
                return;
            }
        }

        double radius = Math.max(arrivalRadius.get(), speed.get() * 4);
        for (int guard = 0; guard < 8; guard++) {
            double ddx = target[0] - px;
            double ddz = target[1] - pz;
            if (Math.sqrt(ddx * ddx + ddz * ddz) > radius) break;

            target = nextWaypoint();
            if (target == null) {
                finish();
                return;
            }
        }

        double dx = target[0] - px;
        double dz = target[1] - pz;
        double dist = Math.sqrt(dx * dx + dz * dz);
        double dirX = dist > 1e-6 ? dx / dist : 0;
        double dirZ = dist > 1e-6 ? dz / dist : 0;

        if (debug.get() && mc.player.tickCount % 40 == 0) {
            info("y=%.1f/%d vy=%.2f flying=%s noGravity=%s pos=%d,%d target=%d,%d climbing=%s",
                py, (int) targetY, mc.player.getDeltaMovement().y,
                mc.player.getAbilities().flying, mc.player.isNoGravity(),
                (int) px, (int) pz, (int) target[0], (int) target[1], climbing);
        }

        // 3. Lag pause: hold still and wait.
        String reason = climbing ? null : pauseReason(dirX, dirZ);
        paused = reason != null;
        if (reason != null) {
            pausedTicks++;
            if (pausedTicks == 40) {
                pauseAnnounced = true;
                info("Paused: %s.", reason);
            }
            move(0, desiredVy, 0);
            return;
        }

        if (pauseAnnounced) info("Resumed.");
        pauseAnnounced = false;
        pausedTicks = 0;

        // 4. Fly toward the waypoint.
        double flySpeed = climbing ? 0 : Math.min(speed.get() * speedScale, dist);
        move(dirX * flySpeed, desiredVy, dirZ * flySpeed);

        if (faceDirection.get() && !climbing && dist > 1) {
            float yaw = (float) Math.toDegrees(Math.atan2(-dirX, dirZ));
            mc.player.setYRot(Mth.rotLerp(0.1f, mc.player.getYRot(), yaw));
        }

        // 5. Progress message with time left.
        if (progressMessages.get() && System.currentTimeMillis() - lastProgressMs > 60000) {
            lastProgressMs = System.currentTimeMillis();

            double done = route.progress();
            String eta = "";
            if (done > 0.001) {
                double elapsed = (lastProgressMs - startMs) / 1000.0;
                double left = elapsed * (1 - done) / done / 3600;
                eta = String.format(", about %.1f h left", left);
            }
            info("Progress: %.1f%% (at %d, %d)%s", done * 100, (int) px, (int) pz, eta);
        }
    }

    /** Makes sure we are really flying. Sends the fly state to the server too, or it would treat us as walking. */
    private boolean ensureFlying() {
        var abilities = mc.player.getAbilities();
        if (!abilities.mayfly) {
            error("You are not allowed to fly here.");
            toggle();
            return false;
        }

        if (!abilities.flying) {
            abilities.flying = true;
            mc.player.onUpdateAbilities();
        }
        return true;
    }

    /** Detects a roof above you while climbing (cave, nether roof, building). */
    private boolean climbIsBlocked(double py) {
        if (serverLagReason() != null) return false;

        if (climbTicks == 0) climbStartY = py;
        if (++climbTicks < 40) return false;

        climbTicks = 0;
        if (Math.abs(py - climbStartY) >= 0.5) return false;

        error("Something blocks you above. Go to open sky first, then turn it on again.");
        toggle();
        return true;
    }

    private void finish() {
        info("Finished! The whole area has been flown over.");
        savedSignature = null;
        savedIndex = 0;
        toggle();
    }

    private double[] nextWaypoint() {
        double[] next = route.next();
        if (next != null) consumed++;
        return next;
    }

    /** Smoothly blends the current velocity toward the wanted one. */
    private void move(double wantX, double wantY, double wantZ) {
        Vec3 velocity = mc.player.getDeltaMovement();
        double k = smoothing.get();
        double vx = velocity.x + (wantX - velocity.x) * k;
        double vy = velocity.y + (wantY - velocity.y) * 0.5;
        double vz = velocity.z + (wantZ - velocity.z) * k;
        if (Math.abs(vx) < 1e-4) vx = 0;
        if (Math.abs(vz) < 1e-4) vz = 0;
        if (Math.abs(vy) < 1e-4) vy = 0;

        mc.player.setDeltaMovement(vx, vy, vz);
    }

    // ------------------------------------------------------------------
    // Lag pause
    // ------------------------------------------------------------------

    private String serverLagReason() {
        TickRate rate = TickRate.INSTANCE;
        if (rate.getTimeSinceLastTick() > stallSeconds.get()) return "server is not answering";
        if (rate.getTickRate() > 0 && rate.getTickRate() < minTps.get()) return String.format("server TPS is low (%.1f)", rate.getTickRate());
        return null;
    }

    private String pauseReason(double dirX, double dirZ) {
        speedScale = 1;
        if (!lagPause.get()) return null;

        String lag = serverLagReason();
        if (lag != null) return lag;

        if (waitForChunks.get() && graceTicks <= 0) {
            int radius = currentChunkRadius();
            int safe = Math.max(1, radius - chunkMargin.get());

            // Walk along our heading and find the first chunk that is not loaded.
            int firstMissing = -1;
            for (int i = 1; i <= radius; i++) {
                int chunkX = Mth.floor(mc.player.getX() + dirX * i * 16.0) >> 4;
                int chunkZ = Mth.floor(mc.player.getZ() + dirZ * i * 16.0) >> 4;
                if (!mc.level.getChunkSource().hasChunk(chunkX, chunkZ)) {
                    firstMissing = i;
                    break;
                }
            }

            if (firstMissing != -1) {
                if (firstMissing <= safe) {
                    if (++waitTicks > maxWait.get() * 20) {
                        // This chunk never comes (server limit, world edge...). Move on for a bit.
                        waitTicks = 0;
                        graceTicks = 100;
                        return null;
                    }
                    return "waiting for chunks to load";
                }

                if (adaptiveSpeed.get()) {
                    speedScale = Mth.clamp((firstMissing - safe) / (double) Math.max(1, radius - safe), 0.15, 1.0);
                }
            }
        }

        waitTicks = 0;
        return null;
    }

    /** Shows in the module list: pattern, percent and if it is paused. */
    @Override
    public String getInfoString() {
        if (route == null) return null;
        return String.format("%s %.0f%%%s", pattern.get(), route.progress() * 100, paused ? " paused" : "");
    }

    // ------------------------------------------------------------------
    // Route setup
    // ------------------------------------------------------------------

    private int currentChunkRadius() {
        if (chunkRadius.get() > 0) return chunkRadius.get();
        return Math.max(2, mc.options.getEffectiveRenderDistance());
    }

    private double laneSpacing() {
        return Math.max(32, 2.0 * currentChunkRadius() * 16 * coverage.get());
    }

    private double targetHeight() {
        switch (altitude.get()) {
            case Current:
                return holdY;
            case Custom:
                return flyHeight.get();
            default:
                var dimension = mc.level.dimensionType();
                double top = dimension.minY() + dimension.height() - 1;

                // Never pull the player down. If we are already higher, just stay there.
                return Math.max(top, mc.player.getY());
        }
    }

    private Route createRoute(double cx, double cz, double spacing) {
        double half = mapSize.get() / 2.0;

        return switch (pattern.get()) {
            case Zigzag -> new ZigzagRoute(cx, cz, half, spacing, zigzagAxis.get() == ZigzagAxis.NorthSouth);
            case Spiral -> new RoundSpiralRoute(cx, cz, half, spacing);
            case CubicSpiral -> new CubicSpiralRoute(cx, cz, half, spacing);
        };
    }

    // ------------------------------------------------------------------
    // Routes. Waypoints are made one at a time, so a 1 million block map costs no memory.
    // ------------------------------------------------------------------

    private interface Route {
        /** Next waypoint as {x, z}, or null when the route is done. */
        double[] next();

        /** 0 to 1 */
        double progress();
    }

    /** Straight lanes: top to bottom, then bottom to top, and so on. */
    private static final class ZigzagRoute implements Route {
        private final double cx;
        private final double cz;
        private final double half;
        private final double spacing;
        private final boolean northSouth;
        private final long lanes;
        private long index;

        ZigzagRoute(double cx, double cz, double half, double spacing, boolean northSouth) {
            this.cx = cx;
            this.cz = cz;
            this.half = half;
            this.spacing = spacing;
            this.northSouth = northSouth;
            this.lanes = Math.max(1, (long) Math.ceil(2 * half / spacing));
        }

        @Override
        public double[] next() {
            long lane = index / 2;
            if (lane >= lanes) return null;

            boolean laneEnd = index % 2 == 1;
            boolean reversed = lane % 2 == 1;
            double along = (laneEnd != reversed) ? half : -half;
            double across = Math.min(-half + spacing / 2 + lane * spacing, Math.max(half - spacing / 2, 0));
            index++;

            return northSouth ? new double[]{cx + across, cz + along} : new double[]{cx + along, cz + across};
        }

        @Override
        public double progress() {
            return Math.min(1, (index / 2.0) / lanes);
        }
    }

    /** Square spiral: straight legs with sharp corners, 1 leg longer every 2 turns. Covers the whole square. */
    private static final class CubicSpiralRoute implements Route {
        private static final int[] DX = {1, 0, -1, 0};
        private static final int[] DZ = {0, 1, 0, -1};

        private final double cx;
        private final double cz;
        private final double half;
        private final double spacing;
        private double ux;
        private double uz;
        private double extent;
        private int dir;
        private long legs;
        private boolean started;
        private boolean done;

        CubicSpiralRoute(double cx, double cz, double half, double spacing) {
            this.cx = cx;
            this.cz = cz;
            this.half = half;
            this.spacing = spacing;
        }

        @Override
        public double[] next() {
            if (done) return null;
            if (!started) {
                started = true;
                return new double[]{cx, cz};
            }

            double length = (legs / 2 + 1) * spacing;
            ux += DX[dir] * length;
            uz += DZ[dir] * length;
            dir = (dir + 1) % 4;
            legs++;

            extent = Math.max(Math.abs(ux), Math.abs(uz));
            if (legs % 4 == 0 && extent >= half) done = true;

            return new double[]{cx + Mth.clamp(ux, -half, half), cz + Mth.clamp(uz, -half, half)};
        }

        @Override
        public double progress() {
            double f = Math.min(1, extent / half);
            return done ? 1 : f * f;
        }
    }

    /** Round spiral: covers a circle with a diameter of map-size. */
    private static final class RoundSpiralRoute implements Route {
        private final double cx;
        private final double cz;
        private final double half;
        private final double spacing;
        private double theta;
        private double r;
        private boolean started;
        private boolean done;

        RoundSpiralRoute(double cx, double cz, double half, double spacing) {
            this.cx = cx;
            this.cz = cz;
            this.half = half;
            this.spacing = spacing;
        }

        @Override
        public double[] next() {
            if (done) return null;
            if (!started) {
                started = true;
                return new double[]{cx, cz};
            }

            // Longer steps further out so we don't make millions of waypoints.
            double step = Mth.clamp(r * 0.08, 32, 400);
            theta += step / Math.max(r, step);
            r = spacing * theta / TAU;

            if (r >= half) {
                r = half;
                done = true;
            }

            return new double[]{cx + r * Math.cos(theta), cz + r * Math.sin(theta)};
        }

        @Override
        public double progress() {
            double f = Math.min(1, r / half);
            return done ? 1 : f * f;
        }
    }

    private enum RoutePattern {
        Zigzag,
        Spiral,
        CubicSpiral
    }

    private enum AltitudeMode {
        SkyLimit,
        Current,
        Custom
    }

    private enum CenterMode {
        Player,
        Origin
    }

    private enum ZigzagAxis {
        NorthSouth,
        EastWest
    }
}