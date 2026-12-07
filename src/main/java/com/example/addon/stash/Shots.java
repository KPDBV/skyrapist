package com.example.addon.stash;

import net.minecraft.client.Screenshot;

import java.io.File;
import java.nio.file.Files;
import java.util.function.Consumer;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Takes a screenshot of the game and hands back the PNG file bytes (null if it failed). */
public final class Shots {
    private Shots() {
    }

    /** Call from the game thread (a tick). The callback runs on another thread about 1.5 seconds later. */
    public static void capture(boolean deleteAfter, Consumer<byte[]> callback) {
        long started = System.currentTimeMillis();
        File folder = new File(mc.gameDirectory, "screenshots");

        try {
            Screenshot.grab(mc.gameDirectory, mc.gameRenderer.mainRenderTarget(), message -> {
            });
        } catch (Throwable t) {
            callback.accept(null);
            return;
        }

        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(1500);

                File newest = null;
                File[] files = folder.listFiles((dir, name) -> name.endsWith(".png"));
                if (files != null) {
                    for (File file : files) {
                        if (file.lastModified() < started - 1000) continue;
                        if (newest == null || file.lastModified() > newest.lastModified()) newest = file;
                    }
                }

                if (newest == null) {
                    callback.accept(null);
                    return;
                }

                byte[] bytes = Files.readAllBytes(newest.toPath());
                if (deleteAfter) Files.deleteIfExists(newest.toPath());
                callback.accept(bytes);
            } catch (Exception e) {
                callback.accept(null);
            }
        }, "stash-bot-screenshot");

        thread.setDaemon(true);
        thread.start();
    }
}
