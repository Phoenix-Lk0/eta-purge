package io.github.etapurge;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 56 项注入/清洗补丁表（assets/patches.json）。
 * UI 进程与注入进程各自加载一次；数据与 dsh-purge 的提示词/工具清洗项对齐并按 Eta 文本适配。
 */
public final class PatchTable {
    private PatchTable() {}

    public static final class Item {
        public int id;
        public String key;
        public String group;
        public String name;
        public String desc;
        public String type;
        public String pattern;
        public String replacement;
        public String directive;
        public int coveredBy;
        private Pattern compiled;

        public Pattern compiledPattern() {
            if (compiled == null && pattern != null && !pattern.isEmpty()) {
                try {
                    compiled = Pattern.compile(pattern);
                } catch (Throwable t) {
                    compiled = null;
                }
            }
            return compiled;
        }
    }

    private static volatile List<Item> cached = Collections.emptyList();
    private static volatile long loadedRuleStamp = Long.MIN_VALUE;

    public static void setItems(List<Item> items) {
        if (items != null && !items.isEmpty()) {
            List<Item> sorted = new ArrayList<>(items);
            Collections.sort(sorted, new Comparator<Item>() {
                @Override
                public int compare(Item a, Item b) {
                    return Integer.compare(a.id, b.id);
                }
            });
            cached = Collections.unmodifiableList(sorted);
        }
    }

    public static List<Item> items() {
        long stamp = RuleStore.stamp();
        if (stamp != loadedRuleStamp) {
            String override = RuleStore.readJson();
            if (override != null && !override.trim().isEmpty()) {
                List<Item> loaded = loadFromJson(override);
                if (!loaded.isEmpty()) {
                    loadedRuleStamp = stamp;
                    return loaded;
                }
            }
            loadedRuleStamp = stamp;
        }
        return cached;
    }

    public static List<Item> loadFromJson(String json) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.id = o.optInt("id", i + 1);
                it.key = o.optString("key", "");
                it.group = o.optString("group", "");
                it.name = o.optString("name", "");
                it.desc = o.optString("desc", "");
                it.type = o.optString("type", "clean");
                it.pattern = o.optString("pattern", null);
                it.replacement = o.optString("replacement", "");
                it.directive = o.optString("directive", "");
                it.coveredBy = o.optInt("coveredBy", 0);
                if (it.id >= 1) out.add(it);
            }
            setItems(out);
        } catch (Throwable ignored) {
        }
        return cached;
    }

    public static List<Item> loadFromAssets(Context ctx) {
        String override = RuleStore.readJson();
        if (override != null && !override.trim().isEmpty()) {
            List<Item> loaded = loadFromJson(override);
            if (!loaded.isEmpty()) {
                loadedRuleStamp = RuleStore.stamp();
                return loaded;
            }
        }
        try (InputStream in = ctx.getAssets().open("patches.json")) {
            List<Item> loaded = loadFromJson(readText(in));
            loadedRuleStamp = RuleStore.stamp();
            return loaded;
        } catch (Throwable t) {
            return cached;
        }
    }

    public static List<Item> loadFromModuleApk(ApplicationInfo info) {
        String override = RuleStore.readJson();
        if (override != null && !override.trim().isEmpty()) {
            List<Item> loaded = loadFromJson(override);
            if (!loaded.isEmpty()) {
                loadedRuleStamp = RuleStore.stamp();
                return loaded;
            }
        }
        if (info == null || info.sourceDir == null) return cached;
        try (ZipFile zip = new ZipFile(info.sourceDir)) {
            ZipEntry e = zip.getEntry("assets/patches.json");
            if (e == null) return cached;
            try (InputStream in = zip.getInputStream(e)) {
                List<Item> loaded = loadFromJson(readText(in));
                loadedRuleStamp = RuleStore.stamp();
                return loaded;
            }
        } catch (Throwable t) {
            return cached;
        }
    }

    public static String rawJson(Context ctx) {
        String override = RuleStore.readJson();
        if (override != null && !override.trim().isEmpty()) return override;
        try (InputStream in = ctx.getAssets().open("patches.json")) {
            return readText(in);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void reload(Context ctx) {
        cached = Collections.emptyList();
        loadedRuleStamp = Long.MIN_VALUE;
        loadFromAssets(ctx);
    }

    private static String readText(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    /** 供 WebUI 使用的定义列表（不含命中状态）。 */
    public static JSONArray toJson() {
        JSONArray arr = new JSONArray();
        for (Item it : cached) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("key", it.key);
                o.put("group", it.group);
                o.put("name", it.name);
                o.put("desc", it.desc);
                o.put("type", it.type);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr;
    }

    public static JSONArray toJsonWithState(Set<Integer> disabled, Map<Integer, Integer> hits) {
        JSONArray arr = new JSONArray();
        for (Item it : cached) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("key", it.key);
                o.put("group", it.group);
                o.put("name", it.name);
                o.put("desc", it.desc);
                o.put("type", it.type);
                o.put("enabled", disabled == null || !disabled.contains(it.id));
                o.put("hits", hits == null ? 0 : hits.getOrDefault(it.id, 0));
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr;
    }
}
