package com.lasthit;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Cấu hình, lưu ở .minecraft/config/lasthit.json */
public class Cfg {
    public static class BossCfg {
        public String label = "";
        public String warp = "";      // lệnh warp không có dấu /, vd "d1", "wbo"
        public boolean enabled = false;
        public String name = "";      // tên boss
        public String announce = ""; // chữ trong THÔNG BÁO của boss này (để trống = tên boss + "xuất hiện")
        public boolean hasPos = false;
        public double x, y, z;        // tọa độ bay tới để tìm boss
        public int priority = 1;      // số NHỎ = ưu tiên cao
        public double maxHp = 0;      // (tuỳ chọn, sửa trong lasthit.json) máu tối đa: dùng khi thanh máu chỉ hiện % mà không có số

        public BossCfg() {}

        BossCfg(String label, String warp, int priority) {
            this.label = label;
            this.warp = warp;
            this.priority = priority;
        }
    }

    public List<BossCfg> bosses = new ArrayList<>();
    public boolean auto = false;          // bật tự động bay + đánh boss
    public double dmg = 1000;             // sát thương 1 phát chém (last hit)
    public double mult = 3;               // vào canh khi máu boss <= dmg * mult
    public double margin = 0;             // chém last-hit sớm thêm chừng này máu
    public double reach = 3.0;            // tầm chém
    public double flySpeed = 0.45;        // block / tick
    public boolean skill = false;         // chuột phải trước khi chém
    public boolean hitContinuous = false; // false: vào canh chỉ đứng chờ, KHÔNG đánh, chỉ chém phát last-hit; true: vào canh là chém liên tục
    public boolean lastHit = true;        // chém last-hit khi máu <= dmg (boss đang bật)
    public boolean learn = false;         // tự học dmg
    public String announce = "";          // từ khóa chung, chỉ dùng cho boss nào để trống ô thông báo
    public boolean hitAll = true;         // đánh mọi entity trong tầm (boss có hitbox ẩn)
    public int maxTargets = 3;            // tối đa bao nhiêu entity mỗi lần chém
    public boolean webhookOn = false;
    public String webhookUrl = "";
    public String webhookMsgId = "";

    // GSON phải khai báo TRƯỚC I, nếu không load() chạy lúc GSON còn null nên không bao giờ đọc được file
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static Cfg I = load();

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("lasthit.json");
    }

    private static Cfg load() {
        Cfg c = null;
        try {
            Path p = path();
            if (Files.exists(p)) c = GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8), Cfg.class);
        } catch (Exception ignored) {}
        if (c == null) c = new Cfg();
        if (c.bosses == null || c.bosses.size() != 7) {
            c.bosses = new ArrayList<>(List.of(
                    new BossCfg("D1", "d1", 7),
                    new BossCfg("D2", "d2", 6),
                    new BossCfg("D3", "d3", 5),
                    new BossCfg("D4 (boss 1)", "d4", 3),
                    new BossCfg("D4 (boss 2)", "d4", 4),
                    new BossCfg("D5", "d5", 1),
                    new BossCfg("WBO", "wbo", 2)));
        }
        if (c.announce == null) c.announce = "";
        for (BossCfg b : c.bosses) if (b.announce == null) b.announce = "";
        if (c.maxTargets < 1) c.maxTargets = 1;
        if (c.webhookUrl == null) c.webhookUrl = "";
        if (c.webhookMsgId == null) c.webhookMsgId = "";
        return c;
    }

    public static void save() {
        try {
            Files.writeString(path(), GSON.toJson(I), StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }
}
