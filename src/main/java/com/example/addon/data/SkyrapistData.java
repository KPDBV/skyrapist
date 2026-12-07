package com.example.addon.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import meteordevelopment.meteorclient.MeteorClient;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

public class SkyrapistData {
    public static final SkyrapistData INSTANCE = new SkyrapistData();
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final Type SCAN_LIST_TYPE = new TypeToken<ArrayList<ChestScan>>() {}.getType();

    public String discordWebhook = "";
    public final List<Highlight> highlights = new ArrayList<>();
    public final List<ChestScan> scans = new ArrayList<>();

    public File file() {
        return new File(MeteorClient.mc.gameDirectory, "skyrapist/data.json");
    }

    public void load() {
        File f = file();
        if (!f.exists()) return;
        try (BufferedReader reader = new BufferedReader(new FileReader(f))) {
            SkyrapistData data = GSON.fromJson(reader, SkyrapistData.class);
            if (data == null) return;
            discordWebhook = data.discordWebhook;
            highlights.clear();
            if (data.highlights != null) highlights.addAll(data.highlights);
            scans.clear();
            if (data.scans != null) scans.addAll(data.scans);
        } catch (IOException ignored) {
        }
    }

    public void save() {
        File f = file();
        f.getParentFile().mkdirs();
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(f))) {
            GSON.toJson(this, writer);
        } catch (IOException ignored) {
        }
    }

    public ChestScan scanFor(Pos pos) {
        for (ChestScan s : scans) if (s.pos().matches(pos)) return s;
        return null;
    }

    public Highlight highlightAt(Pos pos) {
        for (int i = 0; i < highlights.size(); i++) {
            Highlight h = highlights.get(i);
            if (h.pos().matches(pos)) return h;
        }
        return null;
    }

    public int highlightNumber(Highlight h) {
        return highlights.indexOf(h) + 1;
    }

    public List<Highlight> stashHighlights() {
        List<Highlight> out = new ArrayList<>();
        for (Highlight h : highlights) if ("stash".equals(h.type)) out.add(h);
        return out;
    }

    public Highlight highlightByNumber(int number) {
        if (number < 1 || number > highlights.size()) return null;
        return highlights.get(number - 1);
    }
}
