package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.data.Highlight;
import com.example.addon.data.SkyrapistData;
import com.example.addon.util.Items;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.meteor.KeyInputEvent;
import meteordevelopment.meteorclient.events.meteor.MouseClickEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class ChestHighlighter extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Boolean> mode = (Setting<Boolean>) (Object) sgGeneral.add(new BoolSetting.Builder()
        .name("highlight-mode")
        .description("While on, left click adds a numbered highlight above the looked-at chest.")
        .defaultValue(false)
        .build());

    private final Setting<MarkType> markAs = (Setting<MarkType>) (Object) sgGeneral.add(new EnumSetting.Builder<MarkType>()
        .name("mark-as")
        .description("Type of highlight added on the next click.")
        .defaultValue(MarkType.STASH)
        .build());

    private final Setting<Color> stashColor = (Setting<Color>) (Object) sgRender.add(new ColorSetting.Builder()
        .name("stash-color")
        .defaultValue(new Color(220, 50, 50))
        .build());

    private final Setting<Color> dropoffColor = (Setting<Color>) (Object) sgRender.add(new ColorSetting.Builder()
        .name("dropoff-color")
        .defaultValue(new Color(50, 220, 100))
        .build());

    private final Setting<Color> smelterColor = (Setting<Color>) (Object) sgRender.add(new ColorSetting.Builder()
        .name("smelter-color")
        .defaultValue(new Color(100, 150, 255))
        .build());

    private final Setting<Integer> beam = (Setting<Integer>) (Object) sgRender.add(new meteordevelopment.meteorclient.settings.IntSetting.Builder()
        .name("beam-length")
        .defaultValue(14)
        .range(4, 64)
        .build());

    public ChestHighlighter() {
        super(AddonTemplate.CATEGORY, "chest-highlighter", "Highlights chests with numbers so the bots know which chests to use.");
    }

    @Override
    public void onActivate() {
        SkyrapistData.INSTANCE.load();
    }

    @Override
    public void onDeactivate() {
        SkyrapistData.INSTANCE.save();
    }

    @EventHandler
    private void onMouseClick(MouseClickEvent event) {
        if (!mode.get() || MeteorClient.mc.player == null || MeteorClient.mc.level == null) return;
        if (event.button() != 0 || event.action != meteordevelopment.meteorclient.utils.misc.input.KeyAction.Press) return;
        Vec3 eye = MeteorClient.mc.player.getEyePosition();
        Vec3 look = MeteorClient.mc.player.getLookAngle();
        Vec3 target = eye.add(look.x * 6, look.y * 6, look.z * 6);
        HitResult hit = MeteorClient.mc.level.clip(new ClipContext(eye, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, MeteorClient.mc.player));
        if (!(hit instanceof BlockHitResult bhr)) return;
        BlockPos pos = bhr.getBlockPos();
        if (markAs.get() == MarkType.STASH && !Items.isChestBlock(MeteorClient.mc.level.getBlockState(pos))) return;
        String type = switch (markAs.get()) {
            case STASH -> "stash";
            case DROPOFF -> "dropoff";
            case SMELTER_START -> "smelter-start";
            case SMELTER_FURNACE -> "smelter-furnace";
            case SMELTER_END -> "smelter-end";
        };
        var data = SkyrapistData.INSTANCE;
        Highlight existing = data.highlightAt(new com.example.addon.data.Pos(pos.getX(), pos.getY(), pos.getZ(), Items.dimId()));
        if (existing != null) {
            existing.type = type;
        } else {
            data.highlights.add(new Highlight(pos.getX(), pos.getY(), pos.getZ(), Items.dimId(), type));
        }
        data.save();
        event.setCancelled(true);
        if ("dropoff".equals(type)) {
            markAs.set(MarkType.STASH);
            ChatUtils.sendPlayerMsg("Dropoff chest marked at " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + ".");
        } else {
            ChatUtils.sendPlayerMsg("Highlighted chest #" + data.highlightNumber(data.highlights.get(data.highlights.size() - 1)) + " at " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + ".");
        }
    }

    @EventHandler
    private void onKeyInput(KeyInputEvent event) {
        if (!mode.get()) return;
        if (event.key() == 44 && event.action == meteordevelopment.meteorclient.utils.misc.input.KeyAction.Press) {
            var data = SkyrapistData.INSTANCE;
            if (!data.highlights.isEmpty()) {
                data.highlights.remove(data.highlights.size() - 1);
                data.save();
                ChatUtils.sendPlayerMsg("Removed last highlight.");
            }
        }
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (MeteorClient.mc.player == null || MeteorClient.mc.level == null) return;
        String dim = Items.dimId();
        for (int i = 0; i < SkyrapistData.INSTANCE.highlights.size(); i++) {
            Highlight h = SkyrapistData.INSTANCE.highlights.get(i);
            if (!h.dim.equals(dim)) continue;
            BlockPos pos = new BlockPos(h.x, h.y, h.z);
            Color c = switch (h.type) {
                case "dropoff" -> dropoffColor.get();
                case "smelter-start", "smelter-furnace", "smelter-end" -> smelterColor.get();
                default -> stashColor.get();
            };
            event.renderer.box(pos, new Color(c.r, c.g, c.b, 45), c, meteordevelopment.meteorclient.renderer.ShapeMode.Both, 0);
            double cx = h.x + 0.5, cy = h.y + 0.5, cz = h.z + 0.5;
            event.renderer.line(cx, cy + 1, cz, cx, cy + beam.get(), cz, c, c);
            renderNumber(event.renderer, cx, h.y + 0.55, cz, i + 1, c);
        }
    }

    private void renderNumber(meteordevelopment.meteorclient.renderer.Renderer3D r, double cx, double cy, double cz, int number, Color color) {
        String text = Integer.toString(number);
        double w = 0.42, h = 0.62, gap = 0.12;
        double total = text.length() * w + (text.length() - 1) * gap;
        double x = cx - total / 2;
        for (int i = 0; i < text.length(); i++) {
            int d = text.charAt(i) - '0';
            double dx = x + i * (w + gap);
            renderDigit(r, dx, cy, cz - 0.02, w, h, d, color);
        }
    }

    private static final boolean[][] DIGITS = {
        {true, true, true, false, true, true, true}, // 0
        {false, false, true, false, false, true, false}, // 1
        {true, false, true, true, true, false, true}, // 2
        {true, false, true, true, false, true, true}, // 3
        {false, true, true, true, false, true, false}, // 4
        {true, true, false, true, false, true, true}, // 5
        {true, true, false, true, true, true, true}, // 6
        {true, false, true, false, false, true, false}, // 7
        {true, true, true, true, true, true, true}, // 8
        {true, true, true, true, false, true, true} // 9
    };

    private void renderDigit(meteordevelopment.meteorclient.renderer.Renderer3D r, double x, double y, double z, double w, double h, int d, Color color) {
        double x1 = x, x2 = x + w, y1 = y - h / 2, y2 = y + h / 2, ym = y;
        boolean[] seg = DIGITS[d];
        // a top, b top-right, c bottom-right, d bottom, e bottom-left, f top-left, g middle
        if (seg[0]) r.line(x1, y2, z, x2, y2, z, color, color);
        if (seg[1]) r.line(x2, y2, z, x2, ym, z, color, color);
        if (seg[2]) r.line(x2, ym, z, x2, y1, z, color, color);
        if (seg[3]) r.line(x2, y1, z, x1, y1, z, color, color);
        if (seg[4]) r.line(x1, ym, z, x1, y1, z, color, color);
        if (seg[5]) r.line(x1, y2, z, x1, ym, z, color, color);
        if (seg[6]) r.line(x1, ym, z, x2, ym, z, color, color);
    }

    private enum MarkType {
        STASH,
        DROPOFF,
        SMELTER_START,
        SMELTER_FURNACE,
        SMELTER_END
    }
}
