package com.example.addon.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ChestScan {
    public int x;
    public int y;
    public int z;
    public String dim;
    public boolean scanned;
    public long updatedAt;
    public final List<ItemEntry> items = new ArrayList<>();
    public final Map<String, List<ItemEntry>> shulkers = new HashMap<>();

    public ChestScan() {
    }

    public ChestScan(int x, int y, int z, String dim) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.dim = dim;
    }

    public Pos pos() {
        return new Pos(x, y, z, dim);
    }
}
