package com.example.addon.stash;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * A tiny task runner. A job is a Seq (a list of steps that run one after another).
 * A step can add more steps to its Seq while it runs, so the bot can decide things as it goes.
 */
public final class Tasks {
    public enum Status {RUNNING, DONE, FAIL}

    public interface Step {
        Status tick();
    }

    /** Steps that run one after another. If a step fails, the rest is dropped. */
    public static final class Seq implements Step {
        private final Deque<Step> steps = new ArrayDeque<>();
        private final String name;
        private Step current;
        private Runnable onFail;
        private boolean optional;

        public Seq(String name) {
            this.name = name;
        }

        public String name() {
            return name;
        }

        /** Add steps to the end. */
        public Seq add(Step... list) {
            for (Step step : list) steps.addLast(step);
            return this;
        }

        /** Add steps to run right after the current one, in the order given. */
        public Seq next(Step... list) {
            for (int i = list.length - 1; i >= 0; i--) steps.addFirst(list[i]);
            return this;
        }

        public Seq onFail(Runnable r) {
            this.onFail = r;
            return this;
        }

        /** If this Seq fails, the parent carries on instead of failing too. */
        public Seq optional() {
            this.optional = true;
            return this;
        }

        @Override
        public Status tick() {
            for (int guard = 0; guard < 32; guard++) {
                if (current == null) {
                    current = steps.pollFirst();
                    if (current == null) return Status.DONE;
                }

                Status status = current.tick();
                if (status == Status.RUNNING) return Status.RUNNING;

                current = null;
                if (status == Status.FAIL) {
                    steps.clear();
                    if (onFail != null) onFail.run();
                    return optional ? Status.DONE : Status.FAIL;
                }
            }
            return Status.RUNNING;
        }
    }

    private final Nav nav;
    private final IntSupplier clicksPerTick;
    private final IntSupplier settleTicks;
    private final IntSupplier pathTimeout;
    private final DoubleSupplier reach;

    private BlockPos interactPos;
    private int interactUntil;

    public Tasks(Nav nav, IntSupplier clicksPerTick, IntSupplier settleTicks, IntSupplier pathTimeout, DoubleSupplier reach) {
        this.nav = nav;
        this.clicksPerTick = clicksPerTick;
        this.settleTicks = settleTicks;
        this.pathTimeout = pathTimeout;
        this.reach = reach;
    }

    /** True while the bot itself is using this chest, so its own opening is not reported as an intruder. */
    public boolean isInteracting(BlockPos canonical) {
        return mc.player != null && canonical.equals(interactPos) && mc.player.tickCount <= interactUntil;
    }

    /** Stops everything: closes any open container. */
    public void reset() {
        nav.stop();
        if (mc.player != null && Containers.isOpen()) mc.player.closeContainer();
    }

    // ------------------------------------------------------------------
    // Basic steps
    // ------------------------------------------------------------------

    public Step wait(int ticks) {
        int[] left = {ticks};
        return () -> left[0]-- > 0 ? Status.RUNNING : Status.DONE;
    }

    public Step run(Runnable action) {
        return () -> {
            action.run();
            return Status.DONE;
        };
    }

    public Step step(Supplier<Status> action) {
        return action::get;
    }

    public Step until(BooleanSupplier condition, int timeoutTicks) {
        int[] ticks = {0};
        return () -> {
            if (condition.getAsBoolean()) return Status.DONE;
            return ++ticks[0] > timeoutTicks ? Status.FAIL : Status.RUNNING;
        };
    }

    public Step close() {
        return () -> {
            if (mc.player != null) {
                if (Containers.isOpen()) mc.player.closeContainer();
                interactUntil = mc.player.tickCount + 20;
            }
            return Status.DONE;
        };
    }

    // ------------------------------------------------------------------
    // Walking and opening
    // ------------------------------------------------------------------

    private boolean inReach(BlockPos target) {
        Vec3 eye = mc.player.getEyePosition();
        return eye.distanceTo(Vec3.atCenterOf(target)) <= reach.getAsDouble();
    }

    /** Walks until the target block is within reach. */
    public Step goNear(BlockPos target) {
        return new Step() {
            int ticks;
            int restarts;
            boolean started;

            @Override
            public Status tick() {
                if (mc.player == null || mc.level == null) return Status.FAIL;

                if (inReach(target)) {
                    nav.stop();
                    return Status.DONE;
                }

                if (!started || (!nav.pathing() && ticks % 20 == 0 && restarts < 4)) {
                    BlockPos stand = Nav.findStand(target, reach.getAsDouble());
                    if (stand == null) stand = target.above();

                    if (started) restarts++;
                    started = true;
                    nav.start(stand);
                }

                nav.tick();

                if (++ticks > pathTimeout.getAsInt()) {
                    nav.stop();
                    return Status.FAIL;
                }
                return Status.RUNNING;
            }
        };
    }

    private void interact(BlockPos pos) {
        Vec3 center = Vec3.atCenterOf(pos);
        Vec3 d = mc.player.getEyePosition().subtract(center);

        Direction face;
        if (Math.abs(d.y) > Math.abs(d.x) && Math.abs(d.y) > Math.abs(d.z)) face = d.y > 0 ? Direction.UP : Direction.DOWN;
        else if (Math.abs(d.x) > Math.abs(d.z)) face = d.x > 0 ? Direction.EAST : Direction.WEST;
        else face = d.z > 0 ? Direction.SOUTH : Direction.NORTH;

        Vec3 hitPos = center.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        BlockHitResult hit = new BlockHitResult(hitPos, face, pos, false);

        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getInteractAnimation(), false);
    }

    /** Right-clicks the block until a container screen opens. Fails after 3 tries. */
    public Step open(BlockPos pos) {
        return new Step() {
            int ticks;
            int attempts;
            boolean cleaned;

            @Override
            public Status tick() {
                if (mc.player == null || mc.level == null) return Status.FAIL;

                if (!cleaned) {
                    cleaned = true;
                    if (Containers.isOpen()) mc.player.closeContainer();
                }

                if (Containers.isOpen() && Containers.containerSize(Containers.menu()) > 0) return Status.DONE;

                if (ticks++ % 20 == 0) {
                    if (attempts++ >= 3) return Status.FAIL;

                    interactPos = Containers.canonical(mc.level, pos);
                    interactUntil = mc.player.tickCount + 100;
                    interact(pos);
                }

                return Status.RUNNING;
            }
        };
    }

    /** Does the clicks, a few per tick. The list is made when the step starts, so it sees the open menu. */
    public Step clicks(Supplier<List<Containers.Click>> supplier) {
        return new Step() {
            List<Containers.Click> list;
            int index;

            @Override
            public Status tick() {
                if (mc.player == null) return Status.FAIL;
                if (list == null) list = supplier.get();

                int budget = Math.max(1, clicksPerTick.getAsInt());
                while (budget-- > 0 && index < list.size()) Containers.send(list.get(index++));

                return index >= list.size() ? Status.DONE : Status.RUNNING;
            }
        };
    }

    /**
     * Walk to a container, open it, look at it, click, and close it.
     * afterOpen: runs when the contents are visible. afterClicks: runs after the clicks, before closing.
     */
    public Seq visit(String name, BlockPos pos, Runnable afterOpen, Supplier<List<Containers.Click>> clicks, Runnable afterClicks) {
        Seq seq = new Seq(name);
        seq.add(goNear(pos), open(pos), wait(settleTicks.getAsInt()));

        if (afterOpen != null) seq.add(run(afterOpen));
        if (clicks != null) seq.add(clicks(clicks));
        seq.add(wait(2));
        if (afterClicks != null) seq.add(run(afterClicks));
        seq.add(close());

        seq.onFail(() -> {
            if (mc.player != null && Containers.isOpen()) mc.player.closeContainer();
        });
        return seq;
    }
}
