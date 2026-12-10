package com.lasthit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Discord webhook: gửi 1 tin nhắn duy nhất rồi chỉ SỬA tin đó. Chạy luồng riêng, không làm đơ game. */
public class Hook {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ScheduledExecutorService EX = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "lasthit-webhook");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean DIRTY = new AtomicBoolean(false);
    private static volatile String lastEvent = "Mod vừa khởi động";

    static {
        EX.scheduleWithFixedDelay(Hook::flush, 2, 2, TimeUnit.SECONDS);
        EX.scheduleWithFixedDelay(() -> DIRTY.set(true), 60, 60, TimeUnit.SECONDS); // cập nhật định kỳ mỗi phút
    }

    /** Ghi sự kiện mới và yêu cầu sửa tin nhắn */
    public static void event(String text) {
        lastEvent = text;
        DIRTY.set(true);
    }

    private static HttpRequest.Builder req(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("User-Agent", "DiscordBot (lasthit, 1.0)");
    }

    private static void flush() {
        try {
            Cfg c = Cfg.I;
            if (!c.webhookOn || c.webhookUrl.isBlank()) return;
            if (!DIRTY.getAndSet(false)) return;
            JsonObject o = new JsonObject();
            o.addProperty("content", "**LastHit**\n" + LastHitClient.status() + "\nSự kiện gần nhất: " + lastEvent);
            String body = o.toString();
            String base = c.webhookUrl.trim();

            if (!c.webhookMsgId.isBlank()) {
                HttpResponse<String> r = HTTP.send(
                        req(base + "/messages/" + c.webhookMsgId)
                                .method("PATCH", HttpRequest.BodyPublishers.ofString(body)).build(),
                        HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() / 100 == 2) return;
                if (r.statusCode() != 404) {
                    DIRTY.set(true);
                    return;
                }
                c.webhookMsgId = ""; // tin cũ đã bị xóa: gửi tin mới
            }
            HttpResponse<String> r = HTTP.send(
                    req(base + "?wait=true").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 == 2) {
                JsonObject res = JsonParser.parseString(r.body()).getAsJsonObject();
                if (res.has("id")) {
                    c.webhookMsgId = res.get("id").getAsString();
                    Cfg.save();
                }
            } else {
                DIRTY.set(true);
            }
        } catch (Exception e) {
            DIRTY.set(true);
        }
    }
}
