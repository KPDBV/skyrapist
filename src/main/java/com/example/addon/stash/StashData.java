package com.example.addon.stash;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Everything the stash bot remembers. Saved to stashbot.json so a restart loses nothing. */
public class StashData {
    public Marker.Book markers = new Marker.Book();

    /** Last scan of every stash chest. Key = Marker.key() */
    public Map<String, ChestRecord> chests = new LinkedHashMap<>();

    public List<OrderRecord> orders = new ArrayList<>();
    public long orderCounter;

    public static class ChestRecord {
        public long lastScan;
        public boolean dirty = true;
        public long retryAfter;
        public List<SlotRecord> slots = new ArrayList<>();
    }

    public static class SlotRecord {
        public int slot;
        public String item;
        public int count;

        /** If this stack is a shulker box: what is inside it. */
        public Map<String, Integer> inside = new LinkedHashMap<>();
    }

    public static class OrderRecord {
        public String id;
        public String player;
        public List<String> items = new ArrayList<>();
        public List<Integer> counts = new ArrayList<>();
        public Map<String, Integer> delivered = new LinkedHashMap<>();
        public long time;

        /** pending, active, done, partial, failed, cancelled */
        public String status = "pending";
    }
}
