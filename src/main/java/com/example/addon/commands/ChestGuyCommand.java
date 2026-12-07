package com.example.addon.commands;

import com.example.addon.data.ChestScan;
import com.example.addon.data.ItemEntry;
import com.example.addon.modules.ChestGuy;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;

public class ChestGuyCommand extends Command {
    public ChestGuyCommand() {
        super("chestguy", "Chest Guy: manage scans and delivery alerts.");
    }

    @Override
    public void build(LiteralArgumentBuilder<ClientSuggestionProvider> builder) {
        builder.executes(ctx -> help());

        builder.then(literal("webhook")
            .executes(ctx -> showWebhook())
            .then(argument("url", StringArgumentType.greedyString())
                .executes(ctx -> setWebhook(StringArgumentType.getString(ctx, "url")))));

        builder.then(literal("scans")
            .executes(ctx -> listScans()));

        builder.then(literal("rescan")
            .then(argument("number", StringArgumentType.word())
                .executes(ctx -> rescan(StringArgumentType.getString(ctx, "number")))));

        builder.then(literal("clear")
            .executes(ctx -> clearScans()));

        builder.then(literal("test")
            .executes(ctx -> testWebhook()));
    }

    private ChestGuy module() {
        return Modules.get().get(ChestGuy.class);
    }

    private int help() {
        info("Chest Guy commands:");
        info("/chestguy webhook <url>   - Set the Discord webhook URL (empty to clear).");
        info("/chestguy webhook          - Show the current webhook.");
        info("/chestguy scans            - List scanned chests and their items.");
        info("/chestguy rescan <number>  - Force rescan chest #number.");
        info("/chestguy clear            - Clear all saved scans.");
        info("/chestguy test             - Send a test Discord message.");
        return SINGLE_SUCCESS;
    }

    private int showWebhook() {
        ChestGuy m = module();
        if (m == null) { error("Chest Guy module not loaded."); return SINGLE_SUCCESS; }
        String w = m.webhook();
        if (w.isEmpty()) info("No Discord webhook set.");
        else info("Webhook set: " + mask(w));
        return SINGLE_SUCCESS;
    }

    private int setWebhook(String url) {
        ChestGuy m = module();
        if (m == null) { error("Chest Guy module not loaded."); return SINGLE_SUCCESS; }
        m.setWebhook(url);
        if (url == null || url.isBlank()) info("Webhook cleared.");
        else info("Webhook set.");
        return SINGLE_SUCCESS;
    }

    private int listScans() {
        var scans = com.example.addon.data.SkyrapistData.INSTANCE.scans;
        if (scans.isEmpty()) { info("No scans saved yet."); return SINGLE_SUCCESS; }
        info("Scanned chests (%d):", scans.size());
        int shown = 0;
        for (int i = 0; i < scans.size() && shown < 12; i++) {
            ChestScan s = scans.get(i);
            if (!s.scanned) continue;
            shown++;
            StringBuilder items = new StringBuilder();
            int total = 0;
            for (ItemEntry e : s.items) {
                if (items.length() > 0) items.append(", ");
                items.append(e.id).append(" x").append(e.count);
                total += e.count;
            }
            info("#%d [%s] %d, %d, %d - %d items: %s", i + 1, s.dim, s.x, s.y, s.z, total, items);
        }
        int unscanned = 0;
        for (ChestScan s : scans) if (!s.scanned) unscanned++;
        if (unscanned > 0) info("%d chest(s) not yet scanned.", unscanned);
        return SINGLE_SUCCESS;
    }

    private int rescan(String number) {
        int n;
        try { n = Integer.parseInt(number.trim()); } catch (NumberFormatException e) {
            error("Usage: /chestguy rescan <number>");
            return SINGLE_SUCCESS;
        }
        var data = com.example.addon.data.SkyrapistData.INSTANCE;
        if (n < 1 || n > data.scans.size()) {
            error("Chest #%d does not exist.", n);
            return SINGLE_SUCCESS;
        }
        ChestScan s = data.scans.get(n - 1);
        s.scanned = false;
        data.save();
        info("Marked chest #%d for rescan.", n);
        return SINGLE_SUCCESS;
    }

    private int clearScans() {
        var data = com.example.addon.data.SkyrapistData.INSTANCE;
        int count = data.scans.size();
        data.scans.clear();
        data.save();
        info("Cleared %d scan(s).", count);
        return SINGLE_SUCCESS;
    }

    private int testWebhook() {
        ChestGuy m = module();
        if (m == null) { error("Chest Guy module not loaded."); return SINGLE_SUCCESS; }
        String url = m.webhook();
        if (url.isBlank()) { error("No webhook set. Use /chestguy webhook <url> first."); return SINGLE_SUCCESS; }
        com.google.gson.JsonObject embed = com.example.addon.util.Discord.embed("Chest Guy - Test", "This is a test message from Chest Guy.", 0x22aa22);
        com.example.addon.util.Discord.send(url, null, embed, null);
        info("Sent test Discord message.");
        return SINGLE_SUCCESS;
    }

    private static String mask(String url) {
        if (url == null || url.isEmpty()) return "";
        int slash = url.lastIndexOf('/');
        if (slash < 0) return url;
        return url.substring(0, slash + 1) + "****";
    }
}
