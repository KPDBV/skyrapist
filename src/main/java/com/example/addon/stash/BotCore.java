package com.example.addon.stash;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Things both modules share: movement and timing settings, Discord settings,
 * the highlight editor, walking and the task runner.
 */
public final class BotCore {
    public enum MoveMode {Auto, Fly}

    private static final class Delayed {
        int ticks;
        final Runnable action;

        Delayed(int ticks, Runnable action) {
            this.ticks = ticks;
            this.action = action;
        }
    }

    public final Module module;
    public final Nav nav = new Nav();
    public final Tasks tasks;

    private MarkerEditor editor;
    private final List<Delayed> delayed = new ArrayList<>();

    // Movement and timing
    public final Setting<MoveMode> moveMode;
    public final Setting<Double> reach;
    public final Setting<Double> flySpeed;
    public final Setting<Integer> pathTimeout;
    public final Setting<Integer> clicksPerTick;
    public final Setting<Integer> settleTicks;

    // Highlight look
    public final Setting<Boolean> showMarkers;
    public final Setting<Double> labelScale;
    public final Setting<Integer> renderDistance;

    // Chat and Discord
    public final Setting<String> whisperCommand;
    public final Setting<Boolean> discordOn;
    public final Setting<String> token;
    public final Setting<String> channel;
    public final Setting<String> pingUser;
    public final Setting<Boolean> screenshots;
    public final Setting<Boolean> deleteScreenshots;
    public final Setting<Integer> cooldown;

    public BotCore(Module module) {
        this.module = module;

        SettingGroup sgMove = module.settings.createGroup("Movement & Timing");
        SettingGroup sgLook = module.settings.createGroup("Marker Look");
        SettingGroup sgChat = module.settings.createGroup("Chat & Discord");

        moveMode = sgMove.add(new EnumSetting.Builder<MoveMode>()
            .name("move-mode")
            .description("Auto = Baritone if you have it, otherwise a simple walker. Fly = fly straight to the target (Creative only).")
            .defaultValue(MoveMode.Auto)
            .build());

        reach = sgMove.add(new DoubleSetting.Builder()
            .name("reach")
            .description("How close the bot gets to a chest before opening it.")
            .defaultValue(4.0)
            .range(2, 5.5)
            .sliderRange(2, 5.5)
            .build());

        flySpeed = sgMove.add(new DoubleSetting.Builder()
            .name("fly-speed")
            .description("Speed in Fly mode (blocks per tick).")
            .defaultValue(0.5)
            .range(0.1, 2)
            .sliderRange(0.1, 1.5)
            .visible(() -> moveMode.get() == MoveMode.Fly)
            .build());

        pathTimeout = sgMove.add(new IntSetting.Builder()
            .name("walk-timeout")
            .description("Give up walking to a chest after this many ticks (20 ticks = 1 second).")
            .defaultValue(1200)
            .range(100, 12000)
            .sliderRange(100, 4000)
            .build());

        clicksPerTick = sgMove.add(new IntSetting.Builder()
            .name("clicks-per-tick")
            .description("How many inventory clicks per tick. Lower is safer on strict servers.")
            .defaultValue(3)
            .range(1, 10)
            .sliderRange(1, 8)
            .build());

        settleTicks = sgMove.add(new IntSetting.Builder()
            .name("open-delay")
            .description("Ticks to wait after opening a chest before reading it (lets the items arrive).")
            .defaultValue(4)
            .range(1, 40)
            .sliderRange(1, 20)
            .build());

        showMarkers = sgLook.add(new BoolSetting.Builder()
            .name("show-markers")
            .description("Show the highlighted blocks and the numbers or labels above them.")
            .defaultValue(true)
            .build());

        labelScale = sgLook.add(new DoubleSetting.Builder()
            .name("label-scale")
            .description("Size of the text above the blocks.")
            .defaultValue(1.5)
            .range(0.5, 5)
            .sliderRange(0.5, 4)
            .build());

        renderDistance = sgLook.add(new IntSetting.Builder()
            .name("render-distance")
            .description("Only draw markers this close to you.")
            .defaultValue(128)
            .range(16, 512)
            .sliderRange(16, 256)
            .build());

        whisperCommand = sgChat.add(new StringSetting.Builder()
            .name("whisper-command")
            .description("The private message command on this server, without the slash (msg, w, tell...).")
            .defaultValue("msg")
            .build());

        discordOn = sgChat.add(new BoolSetting.Builder()
            .name("discord")
            .description("Send alerts to Discord.")
            .defaultValue(false)
            .build());

        token = sgChat.add(new StringSetting.Builder()
            .name("discord-bot-token")
            .description("Your Discord bot token. It is saved in your Meteor config as plain text, never share that file.")
            .defaultValue("")
            .build());

        channel = sgChat.add(new StringSetting.Builder()
            .name("discord-channel-id")
            .description("ID of the channel the bot should post in (turn on Developer Mode in Discord, right click the channel, Copy ID).")
            .defaultValue("")
            .build());

        pingUser = sgChat.add(new StringSetting.Builder()
            .name("discord-ping-user-id")
            .description("Optional: your Discord user ID. Alerts will ping you.")
            .defaultValue("")
            .build());

        screenshots = sgChat.add(new BoolSetting.Builder()
            .name("screenshots")
            .description("Attach an in-game screenshot to alerts.")
            .defaultValue(true)
            .build());

        deleteScreenshots = sgChat.add(new BoolSetting.Builder()
            .name("delete-screenshot-files")
            .description("Delete the screenshot file from your screenshots folder after it is sent.")
            .defaultValue(true)
            .visible(screenshots::get)
            .build());

        cooldown = sgChat.add(new IntSetting.Builder()
            .name("alert-cooldown")
            .description("Seconds before the same alert can be sent again.")
            .defaultValue(30)
            .range(0, 600)
            .sliderRange(0, 300)
            .build());

        tasks = new Tasks(nav, clicksPerTick::get, settleTicks::get, pathTimeout::get, reach::get);
    }

    // ------------------------------------------------------------------
    // Highlight editor
    // ------------------------------------------------------------------

    public void setupEditor(List<MarkerEditor.Kind> kinds, Marker.Book book, Runnable onChange) {
        if (editor == null) {
            editor = new MarkerEditor(kinds, book, onChange, message -> module.info("%s", message));
        } else {
            editor.setBook(book);
        }
    }

    public void syncEditor(String kindId) {
        if (editor == null) return;
        editor.setActive(kindId);
        editor.setMaxDistance(renderDistance.get());
    }

    public boolean editing() {
        return editor != null && editor.editing();
    }

    public boolean onMouse(int button, boolean press) {
        return editor != null && editor.onMouse(button, press);
    }

    public boolean onKey(int key, boolean press) {
        return editor != null && editor.onKey(key, press);
    }

    public void render3D(Render3DEvent event) {
        if (editor != null && showMarkers.get()) editor.render3D(event);
    }

    public void render2D(Render2DEvent event) {
        if (editor != null && showMarkers.get()) editor.render2D(event, labelScale.get());
    }

    // ------------------------------------------------------------------
    // Ticking and helpers
    // ------------------------------------------------------------------

    public void tick() {
        nav.configure(moveMode.get() == MoveMode.Fly, flySpeed.get());
        nav.tick();

        for (Iterator<Delayed> it = delayed.iterator(); it.hasNext(); ) {
            Delayed d = it.next();
            if (--d.ticks <= 0) {
                it.remove();
                d.action.run();
            }
        }
    }

    /** Stop walking and close any open chest. */
    public void stop() {
        tasks.reset();
    }

    public void later(int ticks, Runnable action) {
        delayed.add(new Delayed(ticks, action));
    }

    public String botName() {
        return mc.player.getName().getString();
    }

    public void whisper(String player, String text) {
        if (mc.player == null || player == null) return;

        String command = whisperCommand.get().trim().replaceFirst("^/+", "");
        String message = text.length() > 200 ? text.substring(0, 200) : text;
        mc.player.connection.sendCommand(command + " " + player + " " + message);
    }

    /** Turn the camera toward an entity. */
    public void face(Entity entity) {
        if (mc.player == null || entity == null) return;

        double dx = entity.getX() - mc.player.getX();
        double dy = entity.getEyeY() - mc.player.getEyeY();
        double dz = entity.getZ() - mc.player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        mc.player.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
        mc.player.setXRot((float) -Math.toDegrees(Math.atan2(dy, horizontal)));
    }

    public boolean discordReady() {
        return discordOn.get() && !token.get().isBlank() && !channel.get().isBlank();
    }

    /** Sends an embed to Discord, with a screenshot if enabled. If lookAt is set, the bot turns toward it first. */
    public void alert(Discord.Embed embed, Entity lookAt) {
        if (!discordReady()) return;

        String botToken = token.get();
        String channelId = channel.get();
        String content = pingUser.get().isBlank() ? null : "<@" + pingUser.get().trim() + ">";
        boolean delete = deleteScreenshots.get();
        Consumer<String> onError = message -> mc.execute(() -> module.warning("Discord: %s", message));

        if (!screenshots.get()) {
            Discord.send(botToken, channelId, content, embed, null, onError);
            return;
        }

        if (lookAt != null) face(lookAt);

        later(lookAt != null ? 4 : 1, () ->
            Shots.capture(delete, image -> Discord.send(botToken, channelId, content, embed, image, onError)));
    }
}
