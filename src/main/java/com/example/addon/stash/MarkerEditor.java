package com.example.addon.stash;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.joml.Vector3d;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Highlight mode. While a kind is active:
 * - left click a block = add it (a number or a label shows above it, it is saved right away)
 * - left click a marked block again = remove it
 * - Z = undo the last one you added
 */
public final class MarkerEditor {
    /** title: text shown above the block. numbered: adds "#1", "#2"... after the title. */
    public record Kind(String id, String title, boolean numbered, Supplier<SettingColor> color, Predicate<BlockState> valid) {
    }

    private final Map<String, Kind> kinds = new LinkedHashMap<>();
    private final Runnable onChange;
    private final Consumer<String> say;
    private final Deque<String[]> undo = new ArrayDeque<>();
    private final Vector3d tmp = new Vector3d();

    private Marker.Book book;
    private String active;
    private int maxDistance = 128;

    public MarkerEditor(List<Kind> list, Marker.Book book, Runnable onChange, Consumer<String> say) {
        for (Kind kind : list) kinds.put(kind.id(), kind);
        this.book = book;
        this.onChange = onChange;
        this.say = say;
    }

    public void setBook(Marker.Book book) {
        this.book = book;
        undo.clear();
    }

    public void setActive(String kindId) {
        this.active = kindId;
    }

    public void setMaxDistance(int blocks) {
        this.maxDistance = blocks;
    }

    public boolean editing() {
        return active != null;
    }

    // ------------------------------------------------------------------
    // Input
    // ------------------------------------------------------------------

    /** Returns true if the click was used (then it must be cancelled so it doesn't break the block). */
    public boolean onMouse(int button, boolean press) {
        if (active == null || button != 0 || mc.gui.screen() != null || mc.level == null) return false;
        if (!press) return true;

        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return true;

        Kind kind = kinds.get(active);
        BlockPos pos = Containers.canonical(mc.level, hit.getBlockPos());

        if (!kind.valid().test(mc.level.getBlockState(pos))) {
            say.accept("That block can't be used here.");
            return true;
        }

        String dim = Containers.dim();
        for (Kind other : kinds.values()) {
            List<Marker> list = book.of(other.id());

            for (int i = 0; i < list.size(); i++) {
                Marker m = list.get(i);
                if (!m.dim.equals(dim) || !m.pos().equals(pos)) continue;

                if (other.id().equals(active)) {
                    list.remove(i);
                    say.accept(label(other, i, false) + " removed.");
                    onChange.run();
                } else {
                    say.accept("That block is already used as " + other.title() + ".");
                }
                return true;
            }
        }

        Marker marker = new Marker(dim, pos);
        List<Marker> list = book.of(active);
        list.add(marker);
        undo.push(new String[]{active, marker.key()});

        say.accept(label(kind, list.size() - 1, false) + " added. Press Z to undo.");
        onChange.run();
        return true;
    }

    /** Z removes the last block you added. Returns true if the key was used. */
    public boolean onKey(int key, boolean press) {
        if (active == null || key != 90 || mc.gui.screen() != null) return false;
        if (!press) return true;

        while (!undo.isEmpty()) {
            String[] last = undo.pop();
            List<Marker> list = book.of(last[0]);

            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).key().equals(last[1])) {
                    list.remove(i);
                    say.accept(label(kinds.get(last[0]), i, false) + " removed (undo).");
                    onChange.run();
                    return true;
                }
            }
        }

        say.accept("Nothing to undo.");
        return true;
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    private static String label(Kind kind, int index, boolean forWorld) {
        if (!kind.numbered()) return kind.title();
        String number = "#" + (index + 1);
        return kind.title().isEmpty() ? number : kind.title() + " " + number;
    }

    public void render3D(Render3DEvent event) {
        if (mc.level == null || mc.player == null) return;

        String dim = Containers.dim();
        double maxSq = (double) maxDistance * maxDistance;

        for (Kind kind : kinds.values()) {
            SettingColor c = kind.color().get();
            Color side = new Color(c.r, c.g, c.b, c.a);
            Color line = new Color(c.r, c.g, c.b, 255);

            for (Marker m : book.of(kind.id())) {
                if (!m.dim.equals(dim)) continue;
                if (mc.player.distanceToSqr(m.x + 0.5, m.y + 0.5, m.z + 0.5) > maxSq) continue;

                for (BlockPos part : Containers.parts(mc.level, m.pos())) {
                    event.renderer.box(part, side, line, ShapeMode.Both, 0);
                }
            }
        }
    }

    public void render2D(Render2DEvent event, double scale) {
        if (mc.level == null || mc.player == null) return;

        String dim = Containers.dim();
        double maxSq = (double) maxDistance * maxDistance;

        for (Kind kind : kinds.values()) {
            SettingColor c = kind.color().get();
            Color textColor = new Color(c.r, c.g, c.b, 255);
            List<Marker> list = book.of(kind.id());

            for (int i = 0; i < list.size(); i++) {
                Marker m = list.get(i);
                if (!m.dim.equals(dim)) continue;
                if (mc.player.distanceToSqr(m.x + 0.5, m.y + 0.5, m.z + 0.5) > maxSq) continue;

                // Middle of a double chest.
                double cx = m.x + 0.5;
                double cz = m.z + 0.5;
                BlockPos other = Containers.partner(mc.level, m.pos());
                if (other != null) {
                    cx = (m.x + other.getX()) / 2.0 + 0.5;
                    cz = (m.z + other.getZ()) / 2.0 + 0.5;
                }

                tmp.set(cx, m.y + 1.4, cz);
                if (!NametagUtils.to2D(tmp, scale)) continue;

                String text = label(kind, i, true);

                NametagUtils.begin(tmp, event.graphics);
                TextRenderer renderer = TextRenderer.get();
                renderer.beginBig(event.graphics);
                double width = renderer.getWidth(text);
                renderer.render(text, -width / 2, 0, textColor, true);
                renderer.end();
                NametagUtils.end(event.graphics);
            }
        }
    }
}
