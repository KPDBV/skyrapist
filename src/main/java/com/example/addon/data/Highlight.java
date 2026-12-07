package com.example.addon.data;

public class Highlight {
    public int x;
    public int y;
    public int z;
    public String dim;
    public String type;

    public Highlight() {
    }

    public Highlight(int x, int y, int z, String dim, String type) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.dim = dim;
        this.type = type;
    }

    public Pos pos() {
        return new Pos(x, y, z, dim);
    }
}
