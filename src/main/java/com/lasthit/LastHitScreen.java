package com.lasthit;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Menu: tab Boss (D1..D5, WBO) và tab Misc (webhook, sát thương, copy tọa độ...) */
public class LastHitScreen extends Screen {
    private int tab = 0; // 0 = Boss, 1 = Misc

    private record Label(String text, int x, int y) {}

    private final List<Label> labels = new ArrayList<>();

    public LastHitScreen() {
        super(Text.literal("LastHit"));
    }

    @Override
    protected void init() {
        build();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        Cfg.save();
    }

    private static String onOff(boolean v) {
        return v ? "BẬT" : "TẮT";
    }

    private void build() {
        clearChildren();
        labels.clear();
        int cx = this.width / 2;

        addDrawableChild(ButtonWidget.builder(Text.literal("Boss"), b -> { tab = 0; build(); })
                .dimensions(cx - 210, 8, 60, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Misc"), b -> { tab = 1; build(); })
                .dimensions(cx - 146, 8, 60, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("TỰ ĐỘNG: " + onOff(Cfg.I.auto)), b -> {
            Cfg.I.auto = !Cfg.I.auto;
            if (!Cfg.I.auto) LastHitClient.resetState();
            b.setMessage(Text.literal("TỰ ĐỘNG: " + onOff(Cfg.I.auto)));
        }).dimensions(cx + 60, 8, 150, 20).build());

        if (tab == 0) buildBosses(cx - 210);
        else buildMisc(cx - 210);

        addDrawableChild(ButtonWidget.builder(Text.literal("Xong"), b -> close())
                .dimensions(cx - 40, this.height - 26, 80, 20).build());
    }

    private static String coordText(Cfg.BossCfg b) {
        return b.hasPos
                ? String.format(Locale.ROOT, "%.0f %.0f %.0f", b.x, b.y, b.z)
                : "Lấy tọa độ";
    }

    private void buildBosses(int left) {
        labels.add(new Label("Tên boss", left + 110, 34));
        labels.add(new Label("Tọa độ (bấm để lấy chỗ đang đứng)", left + 256, 34));
        labels.add(new Label("Ưu", left + 378, 34));
        for (int i = 0; i < Cfg.I.bosses.size(); i++) {
            Cfg.BossCfg b = Cfg.I.bosses.get(i);
            int y = 48 + i * 26;
            addDrawableChild(ButtonWidget.builder(Text.literal(onOff(b.enabled)), btn -> {
                b.enabled = !b.enabled;
                btn.setMessage(Text.literal(onOff(b.enabled)));
            }).dimensions(left, y, 40, 20).build());
            labels.add(new Label(b.label, left + 46, y + 6));

            TextFieldWidget name = new TextFieldWidget(this.textRenderer, left + 110, y, 140, 20, Text.literal("Tên boss"));
            name.setMaxLength(64);
            name.setText(b.name);
            name.setPlaceholder(Text.literal("nhập tên boss"));
            name.setChangedListener(s -> b.name = s);
            addDrawableChild(name);

            addDrawableChild(ButtonWidget.builder(Text.literal(coordText(b)), btn -> {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc.player == null) return;
                b.x = mc.player.getX();
                b.y = mc.player.getY();
                b.z = mc.player.getZ();
                b.hasPos = true;
                mc.keyboard.setClipboard(String.format(Locale.ROOT, "%.1f %.1f %.1f", b.x, b.y, b.z));
                btn.setMessage(Text.literal(coordText(b)));
            }).dimensions(left + 256, y, 118, 20).build());

            TextFieldWidget prio = new TextFieldWidget(this.textRenderer, left + 378, y, 32, 20, Text.literal("Ưu tiên"));
            prio.setMaxLength(3);
            prio.setText(String.valueOf(b.priority));
            prio.setChangedListener(s -> {
                try {
                    b.priority = Integer.parseInt(s.trim());
                } catch (Exception ignored) {}
            });
            addDrawableChild(prio);
        }
        labels.add(new Label("Số ưu tiên NHỎ = đánh trước. Bật BẬT cho con nào muốn farm.", left, 48 + 7 * 26 + 2));
    }

    private void toggle(int x, int y, int w, String name, boolean cur, Consumer<Boolean> set) {
        boolean[] v = {cur};
        addDrawableChild(ButtonWidget.builder(Text.literal(name + ": " + onOff(cur)), btn -> {
            v[0] = !v[0];
            set.accept(v[0]);
            btn.setMessage(Text.literal(name + ": " + onOff(v[0])));
        }).dimensions(x, y, w, 20).build());
    }

    private void numField(int left, int y, String label, double val, Consumer<Double> set) {
        labels.add(new Label(label, left, y + 6));
        TextFieldWidget f = new TextFieldWidget(this.textRenderer, left + 270, y, 100, 20, Text.literal(label));
        f.setMaxLength(14);
        f.setText(val == Math.floor(val) ? String.valueOf((long) val) : String.valueOf(val));
        f.setChangedListener(s -> {
            try {
                set.accept(Double.parseDouble(s.trim().replace(',', '.')));
            } catch (Exception ignored) {}
        });
        addDrawableChild(f);
    }

    private void buildMisc(int left) {
        int y = 36;
        toggle(left, y, 110, "Webhook", Cfg.I.webhookOn, v -> Cfg.I.webhookOn = v);
        TextFieldWidget url = new TextFieldWidget(this.textRenderer, left + 116, y, 300, 20, Text.literal("Webhook URL"));
        url.setMaxLength(300);
        url.setText(Cfg.I.webhookUrl);
        url.setPlaceholder(Text.literal("dán link Discord webhook"));
        url.setChangedListener(s -> {
            Cfg.I.webhookUrl = s.trim();
            Cfg.I.webhookMsgId = ""; // đổi link thì gửi tin mới
        });
        addDrawableChild(url);

        y += 24;
        numField(left, y, "Sát thương 1 phát chém (last hit)", Cfg.I.dmg, v -> Cfg.I.dmg = v);
        y += 24;
        numField(left, y, "Hệ số vào canh (máu <= dmg x hệ số)", Cfg.I.mult, v -> Cfg.I.mult = v);
        y += 24;
        numField(left, y, "Chém last-hit sớm thêm (bù ping)", Cfg.I.margin, v -> Cfg.I.margin = v);
        y += 24;
        numField(left, y, "Tầm chém (block)", Cfg.I.reach, v -> Cfg.I.reach = v);
        y += 24;
        numField(left, y, "Tốc độ bay (block/tick, <= 0.5)", Cfg.I.flySpeed, v -> Cfg.I.flySpeed = Math.min(Math.max(v, 0.05), 1.0));

        y += 24;
        labels.add(new Label("Từ khóa thông báo boss", left, y + 6));
        TextFieldWidget ann = new TextFieldWidget(this.textRenderer, left + 270, y, 140, 20, Text.literal("Từ khóa"));
        ann.setMaxLength(40);
        ann.setText(Cfg.I.announce);
        ann.setChangedListener(s -> Cfg.I.announce = s);
        addDrawableChild(ann);

        y += 24;
        toggle(left, y, 205, "Chuột phải trước khi chém", Cfg.I.skill, v -> Cfg.I.skill = v);
        toggle(left + 211, y, 205, "Chém last-hit", Cfg.I.lastHit, v -> Cfg.I.lastHit = v);
        y += 24;
        toggle(left, y, 205, "Tự học sát thương", Cfg.I.learn, v -> Cfg.I.learn = v);
        addDrawableChild(ButtonWidget.builder(Text.literal("Copy tọa độ đang đứng"), btn -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null) return;
            String s = String.format(Locale.ROOT, "%.1f %.1f %.1f", mc.player.getX(), mc.player.getY(), mc.player.getZ());
            mc.keyboard.setClipboard(s);
            btn.setMessage(Text.literal("Đã copy: " + s));
        }).dimensions(left + 211, y, 205, 20).build());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        for (Label l : labels) {
            ctx.drawTextWithShadow(this.textRenderer, Text.literal(l.text()), l.x(), l.y(), 0xFFFFFFFF);
        }
    }
}
