package com.example.addon.stash;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Everything the smelter remembers. Saved to smelter.json so it continues after a restart. */
public class SmelterData {
    public Marker.Book markers = new Marker.Book();

    /** Key = Marker.key() of the furnace */
    public Map<String, FurnaceRecord> furnaces = new LinkedHashMap<>();

    /** Item ids that came out of furnaces or crafting. These are what gets delivered to the finish chests. */
    public Set<String> products = new LinkedHashSet<>();

    /** Start chests that had nothing to smelt, and when to look again. */
    public Map<String, Long> emptyUntil = new LinkedHashMap<>();

    /** SUPPLY, LOAD, WAIT, COLLECT, PROCESS */
    public String phase = "SUPPLY";
    public long blockedUntil;
    public long smeltedTotal;

    public static class FurnaceRecord {
        public boolean loaded;
        public String item;
        public int count;
        public long loadedAt;
        public long readyAt;
    }
}
