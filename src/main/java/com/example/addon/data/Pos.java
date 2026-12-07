package com.example.addon.data;

import net.minecraft.core.BlockPos;

public class Pos {
    public int x;
    public int y;
    public int z;
    public String dim;

    public Pos() {
    }

    public BlockPos toBlockPos() { return new BlockPos(x, y, z); }

    public Pos(int x, int y, int z, String dim) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.dim = dim;
    }

    public boolean matches(Pos o) {
        return o != null && x == o.x && y == o.y && z == o.z && (dim == null ? o.dim == null : dim.equals(o.dim));
    }

    @Override
    public String toString() {
        return "[" + dim + "] " + x + ", " + y + ", " + z;
    }
}
