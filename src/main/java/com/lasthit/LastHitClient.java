package com.lasthit;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

/**
 * LastHit: mỗi tick, nếu có mục tiêu (khớp tên) trong tầm chém và máu <= dmg + margin
 * và vũ khí đã hồi chiêu đủ thì chém 1 phát (tối đa 1 phát / lần hồi chiêu).
 * Bắt buộc phải đặt tên mục tiêu (/lasthit name ...) nên không bao giờ tự đánh người/mob lạ.
 */
public class LastHitClient implements ClientModInitializer {
    // ===== Cấu hình (đổi bằng lệnh /lasthit) =====
    static boolean enabled = false;
    static String targetName = "";   // phần tên boss, không phân biệt hoa thường
    static double dmg = 1000;        // sát thương 1 phát chém của bạn
    static double margin = 0;        // cộng thêm vào dmg để chém sớm hơn (bù ping), vd 50
    static double reach = 3.0;       // tầm chém
    static float minCooldown = 0.95f;// vũ khí hồi tối thiểu bao nhiêu mới chém (0..1)
    static boolean skill = false;    // chuột phải ngay trước khi chém
    static boolean learn = false;    // tự học sát thương 1 phát từ các lần chém của mod

    // ===== Trạng thái =====
    private static final KeyBinding.Category CATEGORY = KeyBinding.Category.create(Identifier.of("lasthit", "main"));
    private static KeyBinding toggleKey;
    private static int tickN = 0;
    private static LivingEntity probe;
    private static float probeHp;
    private static int probeTick;
    private static final List<Double> samples = new ArrayList<>();

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.lasthit.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(LastHitClient::tick);
        registerCommands();
    }

    private static void say(String s) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.sendMessage(Text.literal("[LastHit] " + s), false);
    }

    private static boolean matches(Entity e) {
        if (targetName.isBlank()) return false;
        String n = targetName.toLowerCase();
        if (e.getName().getString().toLowerCase().contains(n)) return true;
        Text cn = e.getCustomName();
        return cn != null && cn.getString().toLowerCase().contains(n);
    }

    /** Khoảng cách từ điểm p tới hộp va chạm b (0 nếu nằm trong) */
    private static double distToBox(Vec3d p, Box b) {
        double dx = Math.max(Math.max(b.minX - p.x, 0), p.x - b.maxX);
        double dy = Math.max(Math.max(b.minY - p.y, 0), p.y - b.maxY);
        double dz = Math.max(Math.max(b.minZ - p.z, 0), p.z - b.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static void tick(MinecraftClient mc) {
        tickN++;
        while (toggleKey.wasPressed()) {
            enabled = !enabled;
            if (mc.player != null) {
                mc.player.sendMessage(Text.literal("LastHit: " + (enabled ? "BẬT" : "TẮT")
                        + (targetName.isBlank() ? " (chưa đặt tên: /lasthit name ...)" : "")), true);
            }
        }
        // học sát thương: so máu mục tiêu 4 tick sau khi chém
        if (probe != null && tickN - probeTick >= 4) {
            if (learn && probe.isAlive()) {
                double drop = probeHp - probe.getHealth();
                if (drop > 0) {
                    samples.add(drop);
                    if (samples.size() > 7) samples.remove(0);
                    if (samples.size() >= 3) {
                        List<Double> s = new ArrayList<>(samples);
                        Collections.sort(s);
                        dmg = s.get(s.size() / 2); // trung vị
                    }
                }
            }
            probe = null;
        }

        if (!enabled || mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null || targetName.isBlank()) return;
        ClientPlayerEntity p = mc.player;
        if (p.getAttackCooldownProgress(0.5f) < minCooldown) return;

        Vec3d eye = p.getEyePos();
        LivingEntity best = null;
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof LivingEntity le) || e == p || e instanceof ArmorStandEntity || !le.isAlive()) continue;
            if (!matches(le)) continue;
            if (distToBox(eye, le.getBoundingBox()) > reach) continue;
            if (le.getHealth() > dmg + margin) continue;
            if (best == null || le.getHealth() < best.getHealth()) best = le;
        }
        if (best == null) return;

        if (skill) mc.interactionManager.interactItem(p, Hand.MAIN_HAND); // chuột phải
        probe = best;
        probeHp = best.getHealth();
        probeTick = tickN;
        mc.interactionManager.attackEntity(p, best);
        p.swingHand(Hand.MAIN_HAND);
    }

    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(literal("lasthit")
                        .then(literal("on").executes(c -> { enabled = true; say("BẬT"); return 1; }))
                        .then(literal("off").executes(c -> { enabled = false; say("TẮT"); return 1; }))
                        .then(literal("name").then(argument("text", StringArgumentType.greedyString())
                                .executes(c -> {
                                    targetName = StringArgumentType.getString(c, "text");
                                    say("Mục tiêu: " + targetName);
                                    return 1;
                                })))
                        .then(literal("dmg").then(argument("value", DoubleArgumentType.doubleArg(1))
                                .executes(c -> {
                                    dmg = DoubleArgumentType.getDouble(c, "value");
                                    say("Sát thương 1 phát: " + dmg);
                                    return 1;
                                })))
                        .then(literal("margin").then(argument("value", DoubleArgumentType.doubleArg(0))
                                .executes(c -> {
                                    margin = DoubleArgumentType.getDouble(c, "value");
                                    say("Chém sớm thêm: " + margin + " máu");
                                    return 1;
                                })))
                        .then(literal("reach").then(argument("value", DoubleArgumentType.doubleArg(1, 6))
                                .executes(c -> {
                                    reach = DoubleArgumentType.getDouble(c, "value");
                                    say("Tầm chém: " + reach);
                                    return 1;
                                })))
                        .then(literal("skill").then(literal("on").executes(c -> { skill = true; say("Chuột phải trước khi chém: BẬT"); return 1; }))
                                .then(literal("off").executes(c -> { skill = false; say("Chuột phải trước khi chém: TẮT"); return 1; })))
                        .then(literal("learn").then(literal("on").executes(c -> { learn = true; samples.clear(); say("Tự học sát thương: BẬT"); return 1; }))
                                .then(literal("off").executes(c -> { learn = false; say("Tự học sát thương: TẮT"); return 1; })))
                        .then(literal("status").executes(c -> {
                            say((enabled ? "BẬT" : "TẮT") + " | mục tiêu=" + (targetName.isBlank() ? "(chưa đặt)" : targetName)
                                    + " | dmg=" + dmg + " | margin=" + margin + " | reach=" + reach
                                    + " | skill=" + skill + " | learn=" + learn);
                            return 1;
                        }))));
    }
}
