package com.example.addon.stash;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One highlighted block (a stash chest, a drop off chest, a furnace...). Saved to disk. */
public class Marker {
    public String dim;
    public int x;
    public int y;
    public int z;

    public Marker() {
    }

    public Marker(String dim, BlockPos pos) {
        this.dim = dim;
        this.x = pos.getX();
        this.y = pos.getY();
        this.z = pos.getZ();
    }

    public BlockPos pos() {
        return new BlockPos(x, y, z);
    }

    public String key() {
        return dim + "|" + x + "|" + y + "|" + z;
    }

    /** All markers of a module, grouped by kind. The order in each list is the number shown above the block. */
    public static class Book {
        public Map<String, List<Marker>> kinds = new LinkedHashMap<>();

        public List<Marker> of(String kind) {
            return kinds.computeIfAbsent(kind, k -> new ArrayList<>());
        }
    }
}
