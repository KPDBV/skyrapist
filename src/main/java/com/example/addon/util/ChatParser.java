package com.example.addon.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChatParser {
    private static final Pattern SENDER = Pattern.compile("^(?:\\([^)]*\\)\\s*)?<?([A-Za-z0-9_]{2,16})>?\\s*(.*)$");
    private static final Pattern NEED = Pattern.compile("(?i)need:\\s*(\\d+)\\s*x?\\s*(.+)");

    public static class Request {
        public String sender;
        public String item;
        public int count;
    }

    public static Request parseNeed(String message) {
        if (message == null) return null;
        Matcher m = SENDER.matcher(message.trim());
        String rest;
        String sender = null;
        if (m.matches()) {
            sender = m.group(1);
            rest = m.group(2);
        } else {
            rest = message.trim();
        }
        Matcher n = NEED.matcher(rest);
        if (!n.matches()) return null;
        Request req = new Request();
        req.sender = sender;
        req.count = Integer.parseInt(n.group(1));
        req.item = n.group(2).trim();
        return req;
    }

    public static String normalizeItem(String item) {
        if (item == null) return null;
        item = item.trim();
        if (item.isEmpty()) return null;
        if (!item.contains(":")) item = "minecraft:" + item;
        return item;
    }
}
