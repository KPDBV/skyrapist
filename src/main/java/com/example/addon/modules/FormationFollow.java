package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * Creative follower. Stays behind (or in a row behind) a player, turns when they turn,
 * and can copy or toggle sneaking. Meant for several accounts working as one formation.
 */
public class FormationFollow extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRotation = settings.createGroup("Rotation");
    private final SettingGroup sgSneak = settings.createGroup("Sneak");
    private final SettingGroup sgMovement = settings.createGroup("Movement");

    // ---- General ----

    private final Setting<String> targetName = sgGeneral.add(new StringSetting.Builder()
        .name("target")
        .description("Name of the player to follow. Leave empty to follow the nearest player.")
        .defaultValue("")
        .build()
    );

    private final Setting<Formation> formation = sgGeneral.add(new EnumSetting.Builder<Formation>()
        .name("formation")
        .description("Behind = directly behind the target. Line = a row behind the target, side by side with the other followers.")
        .defaultValue(Formation.Behind)
        .build()
    );

    private final Setting<Integer> players = sgGeneral.add(new IntSetting.Builder()
        .name("players")
        .description("How many followers are in the row in total.")
        .defaultValue(8)
        .range(1, 32)
        .sliderRange(1, 16)
        .visible(() -> formation.get() == Formation.Line)
        .build()
    );

    private final Setting<Integer> slot = sgGeneral.add(new IntSetting.Builder()
        .name("slot")
        .description("Your place in the row. 0 is the far right of the row, then count up to the left. Every follower needs a different number.")
        .defaultValue(0)
        .range(0, 31)
        .sliderRange(0, 15)
        .visible(() -> formation.get() == Formation.Line)
        .build()
    );

    private final Setting<Double> spacing = sgGeneral.add(new DoubleSetting.Builder()
        .name("spacing")
        .description("Distance in blocks between followers in the row.")
        .defaultValue(1)
        .range(0.5, 8)
        .sliderRange(0.5, 4)
        .visible(() -> formation.get() == Formation.Line)
        .build()
    );

    private final Setting<Double> gap = sgGeneral.add(new DoubleSetting.Builder()
        .name("gap")
        .description("Extra space between you and the target's back, on top of touching. 0 = as close as possible without going inside them.")
        .defaultValue(0.03)
        .range(0, 10)
        .sliderRange(0, 3)
        .build()
    );

    private final Setting<Double> heightOffset = sgGeneral.add(new DoubleSetting.Builder()
        .name("height-offset")
        .description("Stay this many blocks above (or below if negative) the target.")
        .defaultValue(0)
        .range(-10, 10)
        .sliderRange(-5, 5)
        .build()
    );

    private final Setting<Boolean> snapYaw = sgGeneral.add(new BoolSetting.Builder()
        .name("snap-to-axis")
        .description("The formation turns in steps of 90 degrees instead of smoothly, so the row stays lined up with the blocks.")
        .defaultValue(false)
        .build()
    );

    // ---- Rotation ----

    private final Setting<Boolean> copyRotation = sgRotation.add(new BoolSetting.Builder()
        .name("copy-rotation")
        .description("Look the same way as the target.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> copyPitch = sgRotation.add(new BoolSetting.Builder()
        .name("copy-pitch")
        .description("Also copy looking up and down.")
        .defaultValue(true)
        .visible(copyRotation::get)
        .build()
    );

    private final Setting<Double> rotationSmoothing = sgRotation.add(new DoubleSetting.Builder()
        .name("rotation-smoothing")
        .description("How fast you turn to match. 1 = instant, lower = smoother.")
        .defaultValue(0.6)
        .range(0.05, 1)
        .sliderRange(0.05, 1)
        .visible(copyRotation::get)
        .build()
    );

    // ---- Sneak ----

    private final Setting<SneakMode> sneakMode = sgSneak.add(new EnumSetting.Builder<SneakMode>()
        .name("sneak-mode")
        .description("Off = never touch sneak. Copy = sneak when the target sneaks. Toggle = hold and release sneak over and over.")
        .defaultValue(SneakMode.Toggle)
        .build()
    );

    private final Setting<Double> sneakSpeed = sgSneak.add(new DoubleSetting.Builder()
        .name("sneak-speed")
        .description("How many times per second you press shift. The game ticks 20 times a second, so 10 is the fastest possible (1 tick down, 1 tick up).")
        .defaultValue(5)
        .range(0.5, 10)
        .sliderRange(0.5, 10)
        .visible(() -> sneakMode.get() == SneakMode.Toggle)
        .build()
    );

    // ---- Movement ----

    private final Setting<Double> maxSpeed = sgMovement.add(new DoubleSetting.Builder()
        .name("max-speed")
        .description("Top flying speed in blocks per tick (1 = 20 blocks per second).")
        .defaultValue(1.5)
        .range(0.1, 5)
        .sliderRange(0.1, 3)
        .build()
    );

    private final Setting<Double> followGain = sgMovement.add(new DoubleSetting.Builder()
        .name("follow-strength")
        .description("How hard you catch up to your spot. Higher = tighter, lower = looser.")
        .defaultValue(0.5)
        .range(0.05, 1)
        .sliderRange(0.05, 1)
        .build()
    );

    private final Setting<Double> smoothing = sgMovement.add(new DoubleSetting.Builder()
        .name("smoothing")
        .description("How quickly your speed changes. 1 = instant, lower = smoother.")
        .defaultValue(0.6)
        .range(0.05, 1)
        .sliderRange(0.05, 1)
        .build()
    );

    // ---- State ----

    private AbstractClientPlayer followed;
    private Vec3 lastTargetPos;
    private boolean targetLostAnnounced;
    private double sneakPhase;
    private boolean sneakPressed;
    private int lastAbilitySend;
    private boolean gravityOverridden;
    private boolean originalNoGravity;

    public FormationFollow() {
        super(AddonTemplate.BUILDER_CATEGORY, "formation-follow", "Follows a player in a formation, copies their rotation and can toggle sneak.");
    }

    @Override
    public void onActivate() {
        followed = null;
        lastTargetPos = null;
        targetLostAnnounced = false;
        sneakPhase = 0;
        sneakPressed = false;
        lastAbilitySend = -100;

        if (mc.player == null) {
            toggle();
            return;
        }

        // No gravity so you hover next to the target instead of dropping.
        originalNoGravity = mc.player.isNoGravity();
        mc.player.setNoGravity(true);
        gravityOverridden = true;
    }

    @Override
    public void onDeactivate() {
        releaseSneak();

        if (mc.player != null) {
            mc.player.setDeltaMovement(0, 0, 0);
            if (gravityOverridden) mc.player.setNoGravity(originalNoGravity);
        }

        gravityOverridden = false;
        followed = null;
        lastTargetPos = null;
    }

    @Override
    public String getInfoString() {
        return followed == null ? null : followed.getName().getString();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        if (mc.gameMode.getPlayerMode() != GameType.CREATIVE) {
            error("Formation Follow needs Creative mode.");
            toggle();
            return;
        }

        if (!ensureFlying()) return;

        AbstractClientPlayer target = findTarget();
        if (target == null) {
            if (!targetLostAnnounced) {
                targetLostAnnounced = true;
                warning("Target not found. They must be inside your render distance.");
            }
            followed = null;
            lastTargetPos = null;
            releaseSneak();
            move(0, 0, 0);
            return;
        }

        if (target != followed) {
            followed = target;
            lastTargetPos = null;
            info("Following %s.", target.getName().getString());
        }
        targetLostAnnounced = false;

        // Where we should stand, measured in the target's own frame (behind and to the side).
        double yaw = target.getYRot();
        double frameYaw = snapYaw.get() ? Math.round(yaw / 90.0) * 90.0 : yaw;
        double rad = Math.toRadians(frameYaw);
        double forwardX = -Math.sin(rad);
        double forwardZ = Math.cos(rad);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);

        double lateral = formation.get() == Formation.Line
            ? spacing.get() * (slot.get() - (players.get() - 1) / 2.0)
            : 0;

        // Closest spot behind them: the two hitboxes just touching, plus the gap.
        double minSep = (target.getBbWidth() + mc.player.getBbWidth()) / 2.0;
        double back = minSep + gap.get();

        double wantX = target.getX() - forwardX * back + rightX * lateral;
        double wantZ = target.getZ() - forwardZ * back + rightZ * lateral;
        double wantY = target.getY() + heightOffset.get();

        // How fast the target itself is moving, so we keep up instead of always lagging behind.
        Vec3 targetPos = target.position();
        Vec3 targetVelocity = lastTargetPos == null ? Vec3.ZERO : targetPos.subtract(lastTargetPos);
        lastTargetPos = targetPos;

        double errorX = wantX - mc.player.getX();
        double errorY = wantY - mc.player.getY();
        double errorZ = wantZ - mc.player.getZ();

        double gain = followGain.get();
        double vx = errorX * gain + targetVelocity.x;
        double vy = errorY * gain + targetVelocity.y;
        double vz = errorZ * gain + targetVelocity.z;

        double length = Math.sqrt(vx * vx + vy * vy + vz * vz);
        double cap = maxSpeed.get();
        if (length > cap) {
            double scale = cap / length;
            vx *= scale;
            vy *= scale;
            vz *= scale;
        }

        // Sneak while flying also pushes you down a little, so push back up to stay level.
        boolean sneaking = tickSneak(target);
        if (sneaking) vy += 0.15;

        move(vx, vy, vz, target, targetVelocity, minSep);

        if (copyRotation.get()) {
            float s = (float) Mth.clamp(rotationSmoothing.get(), 0.05, 1);
            mc.player.setYRot(Mth.rotLerp(s, mc.player.getYRot(), target.getYRot()));
            if (copyPitch.get()) mc.player.setXRot(Mth.lerp(s, mc.player.getXRot(), target.getXRot()));
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private AbstractClientPlayer findTarget() {
        String name = targetName.get().trim();
        AbstractClientPlayer nearest = null;
        double nearestDistance = Double.MAX_VALUE;

        for (AbstractClientPlayer player : mc.level.players()) {
            if (player == mc.player) continue;

            if (!name.isEmpty()) {
                if (player.getName().getString().equalsIgnoreCase(name)) return player;
                continue;
            }

            double d = player.distanceToSqr(mc.player);
            if (d < nearestDistance) {
                nearestDistance = d;
                nearest = player;
            }
        }

        return nearest;
    }

    /** Returns true if sneak is held this tick. */
    private boolean tickSneak(AbstractClientPlayer target) {
        boolean press;

        switch (sneakMode.get()) {
            case Copy -> press = target.isShiftKeyDown();
            case Toggle -> {
                sneakPhase += sneakSpeed.get() / 20.0;
                sneakPhase -= Math.floor(sneakPhase);
                press = sneakPhase < 0.5;
            }
            default -> {
                releaseSneak();
                return false;
            }
        }

        mc.options.keyShift.setDown(press);
        sneakPressed = press;
        return press;
    }

    private void releaseSneak() {
        if (sneakPressed && mc.options != null) mc.options.keyShift.setDown(false);
        sneakPressed = false;
        sneakPhase = 0;
    }

    /** Keeps us flying and tells the server, otherwise it thinks we are walking. */
    private boolean ensureFlying() {
        var abilities = mc.player.getAbilities();
        if (!abilities.mayfly) {
            error("You are not allowed to fly here.");
            toggle();
            return false;
        }

        if (!abilities.flying) {
            abilities.flying = true;

            // Don't spam the server while standing on the ground (the game resets flying there every tick).
            if (mc.player.tickCount - lastAbilitySend >= 20) {
                mc.player.onUpdateAbilities();
                lastAbilitySend = mc.player.tickCount;
            }
        }
        return true;
    }

    private void move(double wantX, double wantY, double wantZ) {
        move(wantX, wantY, wantZ, null, Vec3.ZERO, 0);
    }

    /**
     * Smoothly blends the current velocity toward the wanted one.
     * If a target is given, the final step is pushed out so we never end up inside the target's hitbox.
     */
    private void move(double wantX, double wantY, double wantZ, AbstractClientPlayer target, Vec3 targetVelocity, double minSep) {
        Vec3 velocity = mc.player.getDeltaMovement();
        double k = smoothing.get();
        double vx = velocity.x + (wantX - velocity.x) * k;
        double vy = velocity.y + (wantY - velocity.y) * k;
        double vz = velocity.z + (wantZ - velocity.z) * k;

        if (target != null && Math.abs(mc.player.getY() + vy - target.getY()) < target.getBbHeight()) {
            double nextTargetX = target.getX() + targetVelocity.x;
            double nextTargetZ = target.getZ() + targetVelocity.z;
            double relX = mc.player.getX() + vx - nextTargetX;
            double relZ = mc.player.getZ() + vz - nextTargetZ;
            double length = Math.sqrt(relX * relX + relZ * relZ);

            if (length < minSep) {
                if (length < 1e-6) {
                    relX = minSep;
                    relZ = 0;
                } else {
                    relX *= minSep / length;
                    relZ *= minSep / length;
                }

                vx = nextTargetX + relX - mc.player.getX();
                vz = nextTargetZ + relZ - mc.player.getZ();
            }
        }

        if (Math.abs(vx) < 1e-4) vx = 0;
        if (Math.abs(vy) < 1e-4) vy = 0;
        if (Math.abs(vz) < 1e-4) vz = 0;

        mc.player.setDeltaMovement(vx, vy, vz);
    }

    private enum Formation {
        Behind,
        Line
    }

    private enum SneakMode {
        Off,
        Copy,
        Toggle
    }
}