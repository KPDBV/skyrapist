package com.example.addon.util;

import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public class Navigator {
    public static boolean available() {
        return false;
    }

    public static void pathTo(BlockPos pos) {
    }

    public static void pathToXZ(int x, int z) {
    }

    public static void stop() {
    }

    public static boolean isPathing() {
        return false;
    }

    public static double distTo(BlockPos pos) {
        if (MeteorClient.mc.player == null) return Double.MAX_VALUE;
        return MeteorClient.mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }

    public static boolean arrived(BlockPos pos) {
        return !isPathing() && distTo(pos) < 2.25;
    }

    public static void face(BlockPos pos) {
        var mc = MeteorClient.mc;
        if (mc.player == null) return;
        Vec3 eye = mc.player.getEyePosition();
        Vec3 target = Vec3.atCenterOf(pos);
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, h)));
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
    }

    public static float yawDiff(float a, float b) {
        float d = ((a - b + 180) % 360 + 360) % 360;
        if (d > 180) d -= 360;
        return d;
    }

    public static boolean facing(BlockPos pos, float tolerance) {
        if (MeteorClient.mc.player == null) return false;
        Vec3 eye = MeteorClient.mc.player.getEyePosition();
        Vec3 target = Vec3.atCenterOf(pos);
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float wantYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float wantPitch = (float) (-Math.toDegrees(Math.atan2(dy, h)));
        return Math.abs(yawDiff(MeteorClient.mc.player.getYRot(), wantYaw)) <= tolerance
            && Math.abs(yawDiff(MeteorClient.mc.player.getXRot(), wantPitch)) <= tolerance;
    }
}
