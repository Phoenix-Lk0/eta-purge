package io.github.etapurge.hook;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.etapurge.PatchTable;
import io.github.etapurge.PurgeConfig;

/** 56 项注入/清洗补丁的执行引擎（注入进程侧）。 */
public final class PatchEngine {
    private PatchEngine() {}

    public static final int COUNT = 56;

    private static volatile boolean[] enabled = new boolean[COUNT + 1];
    private static volatile String lastOff;
    private static final int[] hits = new int[COUNT + 1];
    /** 0=未运行 1=命中 2=互补覆盖 3=本段未出现 4=关闭 */
    private static final int[] lastStatus = new int[COUNT + 1];
    private static volatile int scannedMessages;
    private static volatile long scannedChars;
    private static final AtomicLong LAST_BC = new AtomicLong(0L);

    static {
        Arrays.fill(enabled, true);
        enabled[0] = false;
    }

    public static synchronized void refresh(SharedPreferences prefs) {
        String off = PurgeConfig.getString(prefs, PurgeConfig.KEY_PATCH_OFF);
        if (off == null) off = "";
        if (lastOff != null && lastOff.equals(off)) return;
        lastOff = off;
        boolean[] en = new boolean[COUNT + 1];
        Arrays.fill(en, true);
        en[0] = false;
        for (String part : off.split(",")) {
            String s = part.trim();
            if (s.isEmpty()) continue;
            try {
                int id = Integer.parseInt(s);
                if (id >= 1 && id <= COUNT) en[id] = false;
            } catch (Throwable ignored) {
            }
        }
        enabled = en;
    }

    private static boolean[] flags() {
        refresh(HookRuntime.prefs());
        return enabled;
    }

    public static int enabledCleanCount() {
        boolean[] en = flags();
        int n = 0;
        for (PatchTable.Item it : PatchTable.items()) {
            if ("clean".equals(it.type) && en[it.id]) n++;
        }
        return n;
    }

    /** 对一段系统提示/消息文本执行所有启用的清洗补丁，并统计命中。 */
    public static String apply(String content) {
        if (content == null || content.isEmpty()) return content;
        List<PatchTable.Item> items = PatchTable.items();
        if (items.isEmpty()) return content;
        boolean[] en = flags();
        String out = content;
        boolean anyNew = false;
        scannedChars += content.length();
        boolean[] matched = new boolean[COUNT + 1];
        synchronized (lastStatus) {
            for (PatchTable.Item it : items) {
                if (it.id >= 1 && it.id <= COUNT) lastStatus[it.id] = en[it.id] ? 0 : 4;
            }
        }
        for (PatchTable.Item it : items) {
            if (!"clean".equals(it.type) || it.id < 1 || it.id > COUNT) continue;
            if (!en[it.id]) continue;
            Pattern p = it.compiledPattern();
            if (p == null) continue;
            try {
                Matcher m = p.matcher(out);
                int count = 0;
                while (m.find()) count++;
                if (count == 0) continue;
                String repl = it.replacement == null ? "" : it.replacement;
                out = p.matcher(out).replaceAll(Matcher.quoteReplacement(repl));
                matched[it.id] = true;
                synchronized (lastStatus) {
                    lastStatus[it.id] = 1;
                }
                synchronized (hits) {
                    if (hits[it.id] == 0) anyNew = true;
                    hits[it.id] += count;
                }
            } catch (Throwable t) {
                HookRuntime.log(android.util.Log.WARN, "patch " + it.id + " failed", t);
            }
        }
        // 未命中项归类：被互补补丁先消费 / 本段确实不出现 / 关闭
        synchronized (lastStatus) {
            for (PatchTable.Item it : items) {
                if (it.id < 1 || it.id > COUNT) continue;
                if (!en[it.id]) { lastStatus[it.id] = 4; continue; }
                if (matched[it.id]) continue;
                if (it.coveredBy >= 1 && it.coveredBy <= COUNT && matched[it.coveredBy]) {
                    lastStatus[it.id] = 2;
                } else {
                    lastStatus[it.id] = 3;
                }
            }
        }
        scannedMessages++;
        if (anyNew) maybeBroadcast();
        return out;
    }

    /** 所有启用注入项的指令文本（拼到注入块末尾）。 */
    public static String directives() {
        boolean[] en = flags();
        StringBuilder sb = new StringBuilder();
        for (PatchTable.Item it : PatchTable.items()) {
            if (!"inject".equals(it.type) || it.id < 1 || it.id > COUNT) continue;
            if (!en[it.id]) continue;
            if (it.directive == null || it.directive.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(it.directive);
        }
        return sb.toString();
    }

    public static void recordDirectiveHit(int id) {
        if (id < 1 || id > COUNT) return;
        synchronized (hits) {
            if (hits[id] == 0) maybeBroadcast();
            hits[id]++;
        }
    }

    public static JSONArray hitsJson() {
        boolean[] en = flags();
        JSONArray arr = new JSONArray();
        synchronized (hits) {
            for (PatchTable.Item it : PatchTable.items()) {
                try {
                    JSONObject o = new JSONObject();
                    o.put("id", it.id);
                    o.put("hits", it.id <= COUNT ? hits[it.id] : 0);
                    o.put("enabled", it.id <= COUNT && en[it.id]);
                    o.put("status", it.id <= COUNT ? lastStatus[it.id] : 0);
                    o.put("coveredBy", it.coveredBy);
                    arr.put(o);
                } catch (Throwable ignored) {
                }
            }
        }
        return arr;
    }

    public static JSONObject scanStats() {
        JSONObject o = new JSONObject();
        try {
            o.put("messages", scannedMessages);
            o.put("chars", scannedChars);
        } catch (Throwable ignored) {
        }
        return o;
    }

    public static int totalHits() {
        int total = 0;
        synchronized (hits) {
            for (int i = 1; i <= COUNT; i++) total += hits[i];
        }
        return total;
    }

    private static void maybeBroadcast() {
        long now = System.currentTimeMillis();
        long last = LAST_BC.get();
        if (now - last < 4000) return;
        if (LAST_BC.compareAndSet(last, now)) {
            try {
                HookRuntime.broadcastStatus();
            } catch (Throwable ignored) {
            }
        }
    }
}
