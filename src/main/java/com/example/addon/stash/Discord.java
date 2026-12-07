package com.example.addon.stash;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Sends messages to a Discord channel with a bot token. Everything runs in the background, the game never waits. */
public final class Discord {
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private Discord() {
    }

    public static final class Embed {
        public String title;
        public String description;
        public String thumbnail;
        public int color = 0xE74C3C;
        public final List<String[]> fields = new ArrayList<>();

        public Embed field(String name, String value, boolean inline) {
            fields.add(new String[]{name, value, inline ? "1" : "0"});
            return this;
        }
    }

    /** Minecraft head picture for a player name. */
    public static String skin(String name) {
        if (name == null || !name.matches("\\w{1,16}")) return null;
        return "https://mc-heads.net/avatar/" + name + "/128";
    }

    public static void send(String token, String channelId, String content, Embed embed, byte[] image, Consumer<String> onError) {
        try {
            JsonObject payload = new JsonObject();
            if (content != null && !content.isBlank()) payload.addProperty("content", content);

            if (embed != null) {
                JsonObject e = new JsonObject();
                if (embed.title != null) e.addProperty("title", embed.title);
                if (embed.description != null) e.addProperty("description", embed.description);
                e.addProperty("color", embed.color);
                e.addProperty("timestamp", Instant.now().toString());

                if (!embed.fields.isEmpty()) {
                    JsonArray fields = new JsonArray();
                    for (String[] f : embed.fields) {
                        JsonObject field = new JsonObject();
                        field.addProperty("name", f[0]);
                        field.addProperty("value", f[1].isEmpty() ? "-" : f[1]);
                        field.addProperty("inline", "1".equals(f[2]));
                        fields.add(field);
                    }
                    e.add("fields", fields);
                }

                if (embed.thumbnail != null) {
                    JsonObject thumbnail = new JsonObject();
                    thumbnail.addProperty("url", embed.thumbnail);
                    e.add("thumbnail", thumbnail);
                }

                if (image != null) {
                    JsonObject img = new JsonObject();
                    img.addProperty("url", "attachment://shot.png");
                    e.add("image", img);
                }

                JsonArray embeds = new JsonArray();
                embeds.add(e);
                payload.add("embeds", embeds);
            }

            String json = payload.toString();
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("https://discord.com/api/v10/channels/" + channelId.trim() + "/messages"))
                .header("Authorization", "Bot " + token.trim())
                .header("User-Agent", "DiscordBot (stash-bot, 1.0)");

            if (image == null) {
                request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            } else {
                String boundary = "----stashbot" + System.nanoTime();
                ByteArrayOutputStream body = new ByteArrayOutputStream();

                write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"payload_json\"\r\nContent-Type: application/json\r\n\r\n");
                write(body, json + "\r\n");
                write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"files[0]\"; filename=\"shot.png\"\r\nContent-Type: image/png\r\n\r\n");
                body.write(image);
                write(body, "\r\n--" + boundary + "--\r\n");

                request.header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
            }

            HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString())
                .thenAccept(response -> {
                    if (response.statusCode() >= 300 && onError != null) {
                        onError.accept("HTTP " + response.statusCode() + " " + response.body());
                    }
                })
                .exceptionally(error -> {
                    if (onError != null) onError.accept(String.valueOf(error.getMessage()));
                    return null;
                });
        } catch (Exception e) {
            if (onError != null) onError.accept(String.valueOf(e.getMessage()));
        }
    }

    private static void write(ByteArrayOutputStream out, String text) throws java.io.IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
