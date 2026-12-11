package com.lasthit;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerAbilities;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LastHit: tự bay tới boss khi có thông báo, đứng sau lưng chờ máu boss <= dmg * hệ số,
 * rồi chém tới chết. Ngoài ra chém last-hit khi máu boss <= dmg.
 * Phím K: bật/tắt tự động. Phím - (dấu trừ): mở menu.
 */
public class LastHitClient implements ClientModInitializer {
    static final KeyBinding.Category CATEGORY = KeyBinding.Category.create(Identifier.of("lasthit", "main"));
    static KeyBinding toggleKey, menuKey;

    enum St { IDLE, WARP_WAIT, FLY_ON, GO, SCAN, ENGAGE }

    static St st = St.IDLE;
    static int cur = -1;            // boss đang xử lý (chỉ số trong Cfg.I.bosses)
    static int t = 0;               // đếm tick trong trạng thái
    static int tickN = 0;
    static int missing = 0;         // số tick liên tiếp không thấy boss
    static int deadWait = 0;
    static int detours = 0;         // số lần phải bay vòng vì kẹt
    static int progressTick = 0;
    static double bestDist = 1e9;
    static int detour = 0;          // tick còn lại của đoạn bay vọt lên né vật cản
    static boolean engaged = false;
    static boolean wasDead = false;
    static String curWarp = "";     // lệnh warp đã dùng, "" = chưa biết đang ở đâu
    static int kills = 0, deaths = 0;
    static final Map<Integer, Long> pending = new LinkedHashMap<>(); // boss đang chờ đánh

    // học sát thương
    static LivingEntity probe;
    static double probeHp;
    static int probeTick;
    static final List<Double> samples = new ArrayList<>();

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.lasthit.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, CATEGORY));
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.lasthit.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_MINUS, CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(LastHitClient::tick);
        ClientReceiveMessageEvents.GAME.register((msg, overlay) -> {
            if (!overlay) onMessage(msg.getString());
        });
        ClientReceiveMessageEvents.CHAT.register((msg, signed, sender, params, ts) -> onMessage(msg.getString()));
    }

    // ===================== tiện ích =====================
    static void hud(String s) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.sendMessage(Text.literal("[LastHit] " + s), true);
    }

    static void say(String s) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.sendMessage(Text.literal("[LastHit] " + s), false);
    }

    static String status() {
        String state = !Cfg.I.auto ? "⚪ tự động TẮT"
                : st == St.IDLE ? "🟢 chờ thông báo boss"
                : "🟡 " + st + (cur >= 0 ? " - " + Cfg.I.bosses.get(cur).label : "");
        return state + " | Boss đã hạ: " + kills + " | Chết: " + deaths + " | Đang chờ: " + pending.size();
    }

    static Vec3d eye(ClientPlayerEntity p) {
        return new Vec3d(p.getX(), p.getEyeY(), p.getZ());
    }

    static double distToBox(Vec3d p, Box b) {
        double dx = Math.max(Math.max(b.minX - p.x, 0), p.x - b.maxX);
        double dy = Math.max(Math.max(b.minY - p.y, 0), p.y - b.maxY);
        double dz = Math.max(Math.max(b.minZ - p.z, 0), p.z - b.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static double dist(ClientPlayerEntity p, Vec3d t) {
        double dx = t.x - p.getX(), dy = t.y - p.getY(), dz = t.z - p.getZ();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // ===================== đọc máu boss =====================
    private static final Pattern HP_SLASH = Pattern.compile("(\\d[\\d.,]*)\\s*([kKmM])?\\s*/\\s*\\d[\\d.,]*\\s*[kKmM]?");
    private static final Pattern HP_NUM = Pattern.compile("(\\d[\\d.,]*)\\s*([kKmM%])?");

    private static double toNumber(String num, String suffix) {
        if (suffix != null && !suffix.isEmpty()) {
            double v = Double.parseDouble(num.replace(',', '.').replaceAll("\\.(?=.*\\.)", ""));
            char c = Character.toLowerCase(suffix.charAt(0));
            return c == 'k' ? v * 1_000 : v * 1_000_000;
        }
        return Double.parseDouble(num.replaceAll("[^0-9]", ""));
    }

    /**
     * Đọc số máu từ chữ: "5k", "5.2k", "5,000", "5000/30000", "❤ 2,500/30,000 (50%)".
     * Có dạng A/B thì lấy A; không thì lấy số có đuôi k/m cuối cùng, không có nữa thì số cuối cùng. Bỏ qua số có dấu %.
     */
    static Double parseHp(String s) {
        try {
            Matcher m = HP_SLASH.matcher(s);
            if (m.find()) return toNumber(m.group(1), m.group(2));
            Double withSuffix = null, last = null;
            Matcher n = HP_NUM.matcher(s);
            while (n.find()) {
                String suf = n.group(2);
                if ("%".equals(suf)) continue;
                double v = toNumber(n.group(1), suf);
                last = v;
                if (suf != null) withSuffix = v;
            }
            return withSuffix != null ? withSuffix : last;
        } catch (Exception e) {
            return null;
        }
    }

    private static Field bossBarField;

    /** Các thanh máu boss đang hiện trên đầu màn hình (đọc bằng reflection nên không phụ thuộc tên mapping) */
    static List<ClientBossBar> bossBars(MinecraftClient mc) {
        List<ClientBossBar> out = new ArrayList<>();
        try {
            Object hud = mc.inGameHud.getBossBarHud();
            if (bossBarField == null) {
                for (Field f : hud.getClass().getDeclaredFields()) {
                    if (Map.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        bossBarField = f;
                        break;
                    }
                }
            }
            if (bossBarField != null) {
                for (Object o : ((Map<?, ?>) bossBarField.get(hud)).values()) {
                    if (o instanceof ClientBossBar bb) out.add(bb);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** Máu boss đọc từ thanh máu trên đầu: thanh có tên boss; nếu chỉ có 1 thanh thì lấy luôn thanh đó */
    static Double bossBarHp(MinecraftClient mc, Cfg.BossCfg b) {
        List<ClientBossBar> bars = bossBars(mc);
        ClientBossBar pick = null;
        String n = b.name == null ? "" : b.name.toLowerCase().trim();
        for (ClientBossBar bb : bars) {
            if (!n.isEmpty() && bb.getName().getString().toLowerCase().contains(n)) {
                pick = bb;
                break;
            }
        }
        if (pick == null && bars.size() == 1) pick = bars.get(0);
        if (pick == null) return null;
        Double v = parseHp(pick.getName().getString());
        if (v == null && b.maxHp > 0) v = pick.getPercent() * b.maxHp;
        return v;
    }

    /** Máu boss: ưu tiên thanh máu trên đầu, rồi số trong tên entity, cuối cùng mới là máu entity (thường chỉ là 10/20) */
    static double hpOf(LivingEntity le) {
        MinecraftClient mc = MinecraftClient.getInstance();
        for (Cfg.BossCfg b : Cfg.I.bosses) {
            if (!b.enabled || !nameMatches(le, b.name)) continue;
            Double h = bossBarHp(mc, b);
            if (h != null) return h;
        }
        Double h = parseHp(le.getName().getString());
        return h != null ? h : le.getHealth();
    }

    /** In các thanh máu boss đang hiện ra chat, để biết server ghi máu kiểu gì */
    static void listBars() {
        MinecraftClient mc = MinecraftClient.getInstance();
        List<ClientBossBar> bars = bossBars(mc);
        say("Thanh máu boss đang hiện: " + bars.size());
        for (ClientBossBar bb : bars) {
            String title = bb.getName().getString();
            say("\"" + title + "\" | %=" + Math.round(bb.getPercent() * 100) + " | đọc được máu=" + parseHp(title));
        }
    }

    static boolean nameMatches(Entity e, String name) {
        if (name == null || name.isBlank()) return false;
        String n = name.toLowerCase().trim();
        if (e.getName().getString().toLowerCase().contains(n)) return true;
        Text cn = e.getCustomName();
        return cn != null && cn.getString().toLowerCase().contains(n);
    }

    static LivingEntity findBoss(MinecraftClient mc, ClientPlayerEntity p, Cfg.BossCfg b) {
        LivingEntity best = null;
        double bd = 1e18;
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof LivingEntity le) || e == p || e instanceof ArmorStandEntity || !le.isAlive()) continue;
            if (!nameMatches(le, b.name)) continue;
            double d = p.squaredDistanceTo(le);
            if (d < bd) {
                bd = d;
                best = le;
            }
        }
        return best;
    }

    // ===================== thông báo chat =====================
    static void onMessage(String s) {
        String low = s.toLowerCase();
        String kw = Cfg.I.announce == null ? "" : Cfg.I.announce.toLowerCase().trim();
        List<Cfg.BossCfg> bs = Cfg.I.bosses;
        for (int i = 0; i < bs.size(); i++) {
            Cfg.BossCfg b = bs.get(i);
            if (!b.enabled) continue;
            String name = b.name == null ? "" : b.name.toLowerCase().trim();
            String ann = b.announce == null ? "" : b.announce.toLowerCase().trim();
            boolean hasName = !name.isEmpty() && low.contains(name);
            // thông báo boss bị hạ
            if (hasName && low.contains("hạ gục")) {
                pending.remove(i);
                if (cur == i && st != St.IDLE) finishCurrent(engaged);
                continue;
            }
            // thông báo xuất hiện: riêng của boss này, hoặc (nếu để trống) tên boss + "xuất hiện"
            boolean appear = !ann.isEmpty()
                    ? low.contains(ann)
                    : hasName && low.contains("xuất hiện") && (kw.isEmpty() || low.contains(kw));
            if (appear && !pending.containsKey(i)) {
                pending.put(i, System.currentTimeMillis());
                String who = name.isEmpty() ? b.label : b.name;
                say("🚨 Boss " + who + " xuất hiện (" + b.label + ")");
                Hook.event("🚨 Boss " + who + " xuất hiện (" + b.label + ")");
            }
        }
    }

    static int bestPending() {
        int best = -1;
        for (Map.Entry<Integer, Long> en : pending.entrySet()) {
            int i = en.getKey();
            Cfg.BossCfg b = Cfg.I.bosses.get(i);
            if (!b.enabled) continue;
            if (best < 0) {
                best = i;
                continue;
            }
            Cfg.BossCfg bb = Cfg.I.bosses.get(best);
            if (b.priority < bb.priority || (b.priority == bb.priority && en.getValue() < pending.get(best))) best = i;
        }
        return best;
    }

    static void finishCurrent(boolean killed) {
        if (cur >= 0) {
            Cfg.BossCfg b = Cfg.I.bosses.get(cur);
            if (killed) {
                kills++;
                Hook.event("✅ Đã hạ " + b.name + " (tổng " + kills + ")");
            } else {
                Hook.event("➖ " + b.name + " đã biến mất / bị người khác hạ");
            }
            pending.remove(cur);
        }
        resetState();
    }

    static void resetState() {
        st = St.IDLE;
        cur = -1;
        engaged = false;
        missing = 0;
        t = 0;
        detour = 0;
        detours = 0;
    }

    // ===================== vòng lặp chính =====================
    static void tick(MinecraftClient mc) {
        tickN++;
        while (toggleKey.wasPressed()) {
            Cfg.I.auto = !Cfg.I.auto;
            Cfg.save();
            if (!Cfg.I.auto) resetState();
            hud("Tự động boss: " + (Cfg.I.auto ? "BẬT" : "TẮT"));
            Hook.event("Tự động boss: " + (Cfg.I.auto ? "BẬT" : "TẮT"));
        }
        while (menuKey.wasPressed()) {
            if (mc.currentScreen == null) mc.setScreen(new LastHitScreen());
        }
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) return;

        learnTick();

        // chết: đếm, hồi sinh, lần sau sẽ warp lại
        if (!p.isAlive()) {
            if (!wasDead) {
                wasDead = true;
                deaths++;
                curWarp = "";
                if (st != St.IDLE) st = St.IDLE;
                engaged = false;
                Hook.event("💀 Chết lần " + deaths);
            }
            p.requestRespawn();
            return;
        }
        if (wasDead) {
            wasDead = false;
            deadWait = 60;
        }
        if (deadWait > 0) {
            deadWait--;
            return;
        }
        if (mc.currentScreen != null) return;

        if (Cfg.I.auto) automation(mc, p);
        if (Cfg.I.lastHit) lastHitPass(mc, p);
    }

    static void keepFlying(ClientPlayerEntity p) {
        PlayerAbilities ab = p.getAbilities();
        if (ab.allowFlying && !ab.flying) {
            ab.flying = true;
            p.sendAbilitiesUpdate();
        }
    }

    static void fly(ClientPlayerEntity p, Vec3d target) {
        double dx = target.x - p.getX(), dy = target.y - p.getY(), dz = target.z - p.getZ();
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.05) {
            p.setVelocity(0, 0, 0);
            return;
        }
        double s = Math.min(Cfg.I.flySpeed, len);
        p.setVelocity(dx / len * s, dy / len * s, dz / len * s);
    }

    static void lookAt(ClientPlayerEntity p, Vec3d t) {
        double dx = t.x - p.getX(), dy = t.y - p.getEyeY(), dz = t.z - p.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        p.setYaw((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        p.setPitch((float) -Math.toDegrees(Math.atan2(dy, h)));
    }

    /** Điểm cách sau lưng boss 1 block */
    static Vec3d behind(LivingEntity le) {
        double r = Math.toRadians(le.getYaw());
        return new Vec3d(le.getX() + Math.sin(r), le.getY(), le.getZ() - Math.cos(r));
    }

    static void automation(MinecraftClient mc, ClientPlayerEntity p) {
        switch (st) {
            case IDLE -> {
                int i = bestPending();
                if (i < 0) return;
                cur = i;
                engaged = false;
                missing = 0;
                t = 0;
                detour = 0;
                detours = 0;
                Cfg.BossCfg b = Cfg.I.bosses.get(i);
                if (!b.warp.equals(curWarp)) {
                    p.networkHandler.sendChatCommand(b.warp);
                    curWarp = b.warp;
                    st = St.WARP_WAIT;
                    t = 100; // chờ 5 giây cho warp xong
                    Hook.event("Warp /" + b.warp + " đánh " + b.name);
                } else {
                    st = St.FLY_ON;
                }
            }
            case WARP_WAIT -> {
                if (--t <= 0) {
                    st = St.FLY_ON;
                    t = 0;
                }
            }
            case FLY_ON -> {
                PlayerAbilities ab = p.getAbilities();
                if (!ab.allowFlying) {
                    // chưa được bay: /fly (thử tối đa 3 lần, mỗi lần cách 3 giây)
                    if (t % 60 == 0) {
                        if (t / 60 >= 3) {
                            say("Không bật được bay, bỏ boss này");
                            pending.remove(cur);
                            resetState();
                            return;
                        }
                        p.networkHandler.sendChatCommand("fly");
                    }
                    t++;
                    return;
                }
                keepFlying(p);
                t = 0;
                st = St.GO;
                bestDist = 1e9;
                progressTick = tickN;
            }
            case GO -> {
                Cfg.BossCfg b = Cfg.I.bosses.get(cur);
                if (findBoss(mc, p, b) != null) {
                    st = St.ENGAGE;
                    return;
                }
                if (!b.hasPos) {
                    say("Chưa có tọa độ cho " + b.label + " (mở menu, bấm Lấy tọa độ)");
                    pending.remove(cur);
                    resetState();
                    return;
                }
                keepFlying(p);
                Vec3d target = new Vec3d(b.x, b.y, b.z);
                if (detour > 0) {
                    detour--;
                    target = new Vec3d(p.getX(), p.getY() + 6, p.getZ()); // vọt lên né vật cản
                } else {
                    double d = dist(p, target);
                    if (d < 1.2) {
                        p.setVelocity(0, 0, 0);
                        st = St.SCAN;
                        t = 0;
                        return;
                    }
                    if (d < bestDist - 0.5) {
                        bestDist = d;
                        progressTick = tickN;
                    } else if (tickN - progressTick > 60) {
                        // 3 giây không nhích: bay vọt lên rồi thử lại
                        detours++;
                        progressTick = tickN;
                        if (detours > 4) {
                            curWarp = ""; // kẹt hẳn: warp lại
                            st = St.IDLE;
                            return;
                        }
                        detour = 30;
                    }
                }
                fly(p, target);
            }
            case SCAN -> {
                Cfg.BossCfg b = Cfg.I.bosses.get(cur);
                if (findBoss(mc, p, b) != null) {
                    st = St.ENGAGE;
                    return;
                }
                keepFlying(p);
                p.setVelocity(0, 0, 0);
                if (++t > 3000) { // 150 giây không thấy
                    say("Không thấy boss " + b.name + ", bỏ qua");
                    Hook.event("❓ Không thấy boss " + b.name);
                    pending.remove(cur);
                    resetState();
                }
            }
            case ENGAGE -> engage(mc, p);
        }
    }

    static void engage(MinecraftClient mc, ClientPlayerEntity p) {
        Cfg.BossCfg b = Cfg.I.bosses.get(cur);
        LivingEntity le = findBoss(mc, p, b);
        if (le == null) {
            if (++missing > 40) finishCurrent(engaged);
            return;
        }
        missing = 0;
        // đang chờ máu mà có boss ưu tiên cao hơn thì chuyển sang
        if (!engaged) {
            int bp = bestPending();
            if (bp >= 0 && bp != cur && Cfg.I.bosses.get(bp).priority < b.priority) {
                resetState();
                return;
            }
        }
        keepFlying(p);
        fly(p, behind(le));
        lookAt(p, new Vec3d(le.getX(), le.getY() + le.getHeight() * 0.85, le.getZ()));

        double hp = hpOf(le);
        if (!engaged && tickN % 20 == 0) {
            hud("Máu " + b.name + ": " + (long) hp + " | vào canh khi <= " + (long) (Cfg.I.dmg * Cfg.I.mult) + " | chém last-hit khi <= " + (long) (Cfg.I.dmg + Cfg.I.margin));
        }
        if (!engaged && hp <= Cfg.I.dmg * Cfg.I.mult) {
            engaged = true;
            say("Máu boss " + b.name + " = " + (long) hp + " <= " + (long) (Cfg.I.dmg * Cfg.I.mult)
                    + (Cfg.I.hitContinuous ? ": vào đánh" : ": vào canh, chờ máu <= " + (long) (Cfg.I.dmg + Cfg.I.margin) + " rồi chém last-hit"));
            Hook.event((Cfg.I.hitContinuous ? "⚔️ Bắt đầu đánh " : "👀 Vào canh ") + b.name + " (máu " + (long) hp + ")");
            if (Cfg.I.skill) mc.interactionManager.interactItem(p, Hand.MAIN_HAND); // chuột phải
        }
        // vào canh mà không đánh liên tục thì chỉ đứng sau lưng chờ; phát chém last-hit do lastHitPass lo
        if (engaged && Cfg.I.hitContinuous) attack(mc, p, le);
    }

    /**
     * Chém 1 lượt: quay mặt vào mục tiêu rồi đánh.
     * hitAll bật: đánh cả các entity khác trong tầm (boss thường có hitbox ẩn khác entity mang tên),
     * entity mang tên boss được ưu tiên, tối đa maxTargets entity.
     */
    static boolean attack(MinecraftClient mc, ClientPlayerEntity p, LivingEntity named) {
        if (p.getAttackCooldownProgress(0.5f) < 0.95f) return false;
        List<LivingEntity> ts = new ArrayList<>();
        Vec3d eye = eye(p);
        if (Cfg.I.hitAll) {
            for (Entity e : mc.world.getEntities()) {
                if (!(e instanceof LivingEntity le) || e == p || e instanceof ArmorStandEntity || !le.isAlive()) continue;
                if (e instanceof PlayerEntity && e != named) continue; // không đánh người chơi khác
                if (distToBox(eye, le.getBoundingBox()) > Cfg.I.reach) continue;
                ts.add(le);
            }
            ts.sort(Comparator.comparingDouble((LivingEntity le) -> le == named ? -1.0 : p.squaredDistanceTo(le)));
            int max = Math.max(1, Cfg.I.maxTargets);
            if (ts.size() > max) ts = new ArrayList<>(ts.subList(0, max));
        } else if (named != null && distToBox(eye, named.getBoundingBox()) <= Cfg.I.reach) {
            ts.add(named);
        }
        if (ts.isEmpty()) return false;
        LivingEntity first = ts.get(0);
        lookAt(p, new Vec3d(first.getX(), first.getY() + first.getHeight() * 0.7, first.getZ()));
        if (named != null) {
            probe = named;
            probeHp = hpOf(named);
            probeTick = tickN;
        }
        for (LivingEntity t : ts) mc.interactionManager.attackEntity(p, t);
        p.swingHand(Hand.MAIN_HAND);
        return true;
    }

    /** In các entity quanh bot ra chat để biết boss thật là entity nào */
    static void listEntities() {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null) return;
        List<Entity> es = new ArrayList<>();
        for (Entity e : mc.world.getEntities()) {
            if (e != p && p.squaredDistanceTo(e) <= 12 * 12) es.add(e);
        }
        es.sort(Comparator.comparingDouble(p::squaredDistanceTo));
        say("Entity trong 12 block: " + es.size());
        int n = 0;
        for (Entity e : es) {
            if (n++ >= 15) break;
            String hp = e instanceof LivingEntity le ? String.format("%.0f", hpOf(le)) : "-";
            say("#" + e.getId() + " " + e.getType().getUntranslatedName() + " \"" + e.getName().getString()
                    + "\" máu=" + hp + (e instanceof LivingEntity l2 ? " (entity: " + String.format("%.0f", l2.getHealth()) + ")" : "") + " cách " + String.format("%.1f", Math.sqrt(p.squaredDistanceTo(e))));
        }
    }

    /** Chém last-hit: boss (đang bật) trong tầm chém và máu <= dmg + margin */
    static void lastHitPass(MinecraftClient mc, ClientPlayerEntity p) {
        if (p.getAttackCooldownProgress(0.5f) < 0.95f) return;
        LivingEntity best = null;
        double bestHp = 1e18;
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof LivingEntity le) || e == p || e instanceof ArmorStandEntity || !le.isAlive()) continue;
            boolean match = false;
            for (Cfg.BossCfg b : Cfg.I.bosses) {
                if (b.enabled && nameMatches(le, b.name)) {
                    match = true;
                    break;
                }
            }
            if (!match) continue;
            double hp = hpOf(le);
            if (hp > Cfg.I.dmg + Cfg.I.margin || hp >= bestHp) continue;
            bestHp = hp;
            best = le;
        }
        if (best == null) return;
        if (!Cfg.I.hitAll && distToBox(eye(p), best.getBoundingBox()) > Cfg.I.reach) return;
        if (Cfg.I.skill) mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
        attack(mc, p, best);
    }

    /** Học sát thương 1 phát: so máu 4 tick sau khi chém, lấy trung vị */
    static void learnTick() {
        if (probe == null || tickN - probeTick < 4) return;
        if (Cfg.I.learn && probe.isAlive()) {
            double drop = probeHp - hpOf(probe);
            if (drop > 0) {
                samples.add(drop);
                if (samples.size() > 7) samples.remove(0);
                if (samples.size() >= 3) {
                    List<Double> s = new ArrayList<>(samples);
                    Collections.sort(s);
                    Cfg.I.dmg = s.get(s.size() / 2);
                }
            }
        }
        probe = null;
    }
}
