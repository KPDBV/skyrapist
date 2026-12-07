package com.example.addon.stash;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import meteordevelopment.meteorclient.MeteorClient;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Supplier;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Saves bot data as JSON in meteor-client/stash-bot/<server>/ so everything
 * (markers, scanned chests, orders, furnace state) survives restarts and rejoins.
 */
public final class Persist {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private Persist() {
    }

    /** A short name that is the same every time you join the same server. */
    public static String serverKey() {
        String key = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "singleplayer";
        return key.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    public static File dir() {
        File dir = new File(MeteorClient.FOLDER, "stash-bot" + File.separator + serverKey());
        dir.mkdirs();
        return dir;
    }

    public static <T> T load(String name, Class<T> type, Supplier<T> fallback) {
        File file = new File(dir(), name);

        if (file.exists()) {
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                T value = GSON.fromJson(reader, type);
                if (value != null) return value;
            } catch (Exception e) {
                // Keep the broken file so nothing is lost, and start fresh.
                file.renameTo(new File(file.getParentFile(), name + ".corrupt-" + System.currentTimeMillis()));
            }
        }

        return fallback.get();
    }

    public static void save(String name, Object data) {
        try {
            Path target = new File(dir(), name).toPath();
            Path temp = new File(dir(), name + ".tmp").toPath();
            Files.writeString(temp, GSON.toJson(data), StandardCharsets.UTF_8);

            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailed) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}
