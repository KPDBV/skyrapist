package com.example.addon.stash;

import meteordevelopment.meteorclient.pathing.PathManagers;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Gets the bot next to a block. Uses Baritone (through Meteor) when it is installed,
 * otherwise a simple walker, or straight flying in Creative.
 */
public final class Nav {
    private BlockPos goal;
    private boolean fly;
    private double flySpeed = 0.5;
    private boolean gravityOverridden;
    private boolean originalNoGravity;

    public void configure(boolean fly, double flySpeed) {
        this.fly = fly;
        this.flySpeed = flySpeed;
    }

    public static boolean hasBaritone() {
        try {
            return !"none".equalsIgnoreCase(PathManagers.get().getName());
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean pathing() {
        if (goal == null) return false;
        if (fly || !hasBaritone()) return true;
        return PathManagers.get().isPathing();
    }

    public void start(BlockPos stand) {
        stop();
        goal = stand;
        if (!fly && hasBaritone()) PathManagers.get().moveTo(stand, false);
    }

    public void tick() {
        if (goal == null || mc.player == null) return;

        Vec3 target = Vec3.atBottomCenterOf(goal);
        double dx = target.x - mc.player.getX();
        double dy = target.y - mc.player.getY();
        double dz = target.z - mc.player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        if (fly) {
            if (!gravityOverridden) {
                originalNoGravity = mc.player.isNoGravity();
                mc.player.setNoGravity(true);
                mc.player.getAbilities().flying = true;
                mc.player.onUpdateAbilities();
                gravityOverridden = true;
            }

            double distance = Math.sqrt(horizontal * horizontal + dy * dy);
            if (distance < 0.3) {
                mc.player.setDeltaMovement(0, 0, 0);
                return;
            }

            double speed = Math.min(flySpeed, distance);
            mc.player.setDeltaMovement(dx / distance * speed, dy / distance * speed, dz / distance * speed);
            return;
        }

        // Baritone does the walking itself.
        if (hasBaritone()) return;

        // Simple walker: face it, walk forward, jump when blocked.
        if (horizontal < 0.4 && Math.abs(dy) < 1.5) {
            releaseKeys();
            return;
        }

        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        mc.player.setYRot(Mth.rotLerp(0.4f, mc.player.getYRot(), yaw));
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(mc.player.horizontalCollision || dy > 0.6);
    }

    public void stop() {
        if (goal != null && !fly && hasBaritone()) PathManagers.get().stop();
        goal = null;
        releaseKeys();

        if (gravityOverridden && mc.player != null) {
            mc.player.setNoGravity(originalNoGravity);
            mc.player.setDeltaMovement(0, 0, 0);
        }
        gravityOverridden = false;
    }

    private void releaseKeys() {
        if (mc.options == null) return;
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    // ------------------------------------------------------------------
    // Finding a place to stand
    // ------------------------------------------------------------------

    /** A free spot near the target (a chest, furnace...) from where it can be opened. Null if there is none. */
    public static BlockPos findStand(BlockPos target, double reach) {
        Vec3 targetCenter = Vec3.atCenterOf(target);
        java.util.List<BlockPos> targetParts = Containers.parts(mc.level, target);
        double maxDistance = Math.max(2.0, reach - 0.4);

        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;

        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -2; dy <= 1; dy++) {
                    BlockPos feet = target.offset(dx, dy, dz);
                    if (targetParts.contains(feet) || targetParts.contains(feet.above())) continue;
                    if (!standable(feet)) continue;

                    Vec3 eye = new Vec3(feet.getX() + 0.5, feet.getY() + 1.62, feet.getZ() + 0.5);
                    if (eye.distanceTo(targetCenter) > maxDistance) continue;

                    double score = mc.player.blockPosition().distSqr(feet);
                    if (score < bestScore) {
                        bestScore = score;
                        best = feet;
                    }
                }
            }
        }

        return best;
    }

    private static boolean standable(BlockPos feet) {
        return passable(feet) && passable(feet.above()) && solid(feet.below());
    }

    private static boolean passable(BlockPos pos) {
        return mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty();
    }

    private static boolean solid(BlockPos pos) {
        var state = mc.level.getBlockState(pos);
        return !state.getCollisionShape(mc.level, pos).isEmpty() && state.getFluidState().isEmpty();
    }
}
