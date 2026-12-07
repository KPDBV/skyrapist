package com.example.addon.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class Discord {
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    public static void send(String webhook, String content, JsonObject embed, File screenshot) {
        if (webhook == null || webhook.isBlank()) return;
        JsonObject payload = new JsonObject();
        if (content != null && !content.isEmpty()) payload.addProperty("content", content);
        if (embed != null) {
            JsonArray embeds = new JsonArray();
            embeds.add(embed);
            payload.add("embeds", embeds);
        }
        String json = payload.toString();
        try {
            if (screenshot != null && screenshot.exists() && screenshot.length() > 0) {
                sendMultipart(webhook, json, screenshot);
            } else {
                var request = HttpRequest.newBuilder()
                    .uri(URI.create(webhook))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
                HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            }
        } catch (Exception ignored) {
        }
    }

    private static void sendMultipart(String webhook, String json, File screenshot) throws IOException {
        String boundary = "Skyrapist" + System.currentTimeMillis();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        write(bos, "--" + boundary + "\r\n");
        write(bos, "Content-Disposition: form-data; name=\"payload_json\"\r\n\r\n");
        write(bos, json);
        write(bos, "\r\n");
        byte[] bytes = Files.readAllBytes(screenshot.toPath());
        write(bos, "--" + boundary + "\r\n");
        write(bos, "Content-Disposition: form-data; name=\"file\"; filename=\"screenshot.png\"\r\n");
        write(bos, "Content-Type: image/png\r\n\r\n");
        bos.write(bytes);
        write(bos, "\r\n");
        write(bos, "--" + boundary + "--\r\n");
        var request = HttpRequest.newBuilder()
            .uri(URI.create(webhook))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(bos.toByteArray()))
            .build();
        HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void write(ByteArrayOutputStream bos, String s) throws IOException {
        bos.write(s.getBytes(StandardCharsets.UTF_8));
    }

    public static JsonObject embed(String title, String description, int color) {
        JsonObject e = new JsonObject();
        e.addProperty("title", title);
        e.addProperty("description", description);
        e.addProperty("color", color);
        return e;
    }

    public static void field(JsonObject embed, String name, String value) {
        JsonArray fields = embed.getAsJsonArray("fields");
        if (fields == null) {
            fields = new JsonArray();
            embed.add("fields", fields);
        }
        JsonObject f = new JsonObject();
        f.addProperty("name", name);
        f.addProperty("value", value);
        fields.add(f);
    }

    public static void image(JsonObject embed, String url) {
        JsonObject i = new JsonObject();
        i.addProperty("url", url);
        embed.add("image", i);
    }
}
