package io.github.etapurge.hook;

import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 外部锚点覆盖：读取 targets.json 里的方法描述符，优先于缓存/已知映射/DexKit。
 *
 * <p>Eta 升级后锚点漂移时，不需重新编译模块：用 tools/reanchor.py 生成
 * /sdcard/io.github.etapurge/targets.json，强停重开 Eta 即生效。</p>
 */
public final class TargetOverrides {
    private TargetOverrides() {}

    public static final String FILE_NAME = "targets.json";

    private static volatile Map<String, String> cache = new HashMap<>();
    private static volatile long stamp = Long.MIN_VALUE;

    public static void refresh() {
        try {
            File f = file();
            if (f == null) {
                cache = new HashMap<>();
                stamp = Long.MIN_VALUE;
                return;
            }
            long s = f.lastModified() * 31 + f.length();
            if (s == stamp) return;
            String text;
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[(int) Math.min(f.length(), 256 * 1024)];
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
                text = new String(buf, 0, off, StandardCharsets.UTF_8);
            }
            JSONObject json = new JSONObject(text);
            Map<String, String> map = new HashMap<>();
            java.util.Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = json.optString(k, "").trim();
                if (!v.isEmpty() && v.contains("->")) map.put(k, v);
            }
            cache = map;
            stamp = s;
            if (!map.isEmpty()) {
                HookRuntime.log(Log.INFO, "targets.json loaded: " + map.size() + " entries", null);
            }
        } catch (Throwable t) {
            HookRuntime.log(Log.WARN, "targets.json load failed: " + t.getClass().getSimpleName(), null);
        }
    }

    public static String get(String id) {
        refresh();
        return cache.get(id);
    }

    public static int size() {
        refresh();
        return cache.size();
    }

    private static File file() {
        for (String dir : HookRuntime.candidateDirs()) {
            try {
                File f = new File(dir, FILE_NAME);
                if (f.exists() && f.canRead()) return f;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
