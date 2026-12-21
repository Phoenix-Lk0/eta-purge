package io.github.etapurge.hook;

import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 共享配置文件通道：模块 UI（无 LSPosed 服务时）把配置写到模块自有目录
 * /sdcard/io.github.etapurge/config.json（含应用外部目录与旧目录兜底），Eta 内的注入进程读取。
 * 作为 RemotePreferences 的覆盖层，解决 LSPosed 未下发 XposedService binder 时配置无法生效的问题。
 */
public final class SharedConfig {
    private SharedConfig() {}

    public static final String CONFIG_FILE = HookRuntime.CONFIG_FILE;

    private static volatile Map<String, Object> overlay = new HashMap<>();
    private static volatile long stamp = Long.MIN_VALUE;

    public static void refresh() {
        try {
            File f = configFile();
            if (f == null || !f.exists() || !f.canRead()) return;
            long s = f.lastModified() * 31 + f.length();
            if (s == stamp) return;
            String text;
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[(int) Math.min(f.length(), 512 * 1024)];
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
                text = new String(buf, 0, off, StandardCharsets.UTF_8);
            }
            JSONObject json = new JSONObject(text);
            Map<String, Object> map = new HashMap<>();
            java.util.Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v = json.opt(k);
                if (v == null || v == JSONObject.NULL) continue;
                if (v instanceof Boolean || v instanceof Number || v instanceof String) {
                    map.put(k, v);
                }
            }
            overlay = map;
            stamp = s;
        } catch (Throwable ignored) {
        }
    }

    /** 依次找 config.json：模块目录 → 应用外部目录 → 旧目录。 */
    private static File configFile() {
        for (String dir : HookRuntime.candidateDirs()) {
            try {
                File f = new File(dir, "config.json");
                if (f.exists() && f.canRead()) return f;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    public static Map<String, Object> overlay() {
        return overlay;
    }

    /** 让每次读取都自动刷新文件覆盖层。 */
    public static SharedPreferences wrap(final SharedPreferences base) {
        return new OverlayPrefs(base);
    }

    private static final class OverlayPrefs implements SharedPreferences {
        private final SharedPreferences base;

        OverlayPrefs(SharedPreferences base) {
            this.base = base;
        }

        @Override
        public Map<String, ?> getAll() {
            Map<String, Object> out = new HashMap<>();
            if (base != null) {
                try {
                    out.putAll(base.getAll());
                } catch (Throwable ignored) {
                }
            }
            out.putAll(overlay);
            return out;
        }

        @Override
        public String getString(String key, String defValue) {
            Object v = overlay.get(key);
            if (v != null) return String.valueOf(v);
            if (base == null) return defValue;
            try {
                return base.getString(key, defValue);
            } catch (Throwable t) {
                return defValue;
            }
        }

        @Override
        public Set<String> getStringSet(String key, Set<String> defValues) {
            if (base == null) return defValues;
            try {
                return base.getStringSet(key, defValues);
            } catch (Throwable t) {
                return defValues;
            }
        }

        @Override
        public int getInt(String key, int defValue) {
            Object v = overlay.get(key);
            if (v instanceof Number) return ((Number) v).intValue();
            if (v instanceof String) {
                try {
                    return Integer.parseInt(((String) v).trim());
                } catch (Throwable ignored) {
                }
            }
            if (base == null) return defValue;
            try {
                return base.getInt(key, defValue);
            } catch (Throwable t) {
                return defValue;
            }
        }

        @Override
        public long getLong(String key, long defValue) {
            Object v = overlay.get(key);
            if (v instanceof Number) return ((Number) v).longValue();
            if (base == null) return defValue;
            try {
                return base.getLong(key, defValue);
            } catch (Throwable t) {
                return defValue;
            }
        }

        @Override
        public float getFloat(String key, float defValue) {
            Object v = overlay.get(key);
            if (v instanceof Number) return ((Number) v).floatValue();
            if (base == null) return defValue;
            try {
                return base.getFloat(key, defValue);
            } catch (Throwable t) {
                return defValue;
            }
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object v = overlay.get(key);
            if (v instanceof Boolean) return (Boolean) v;
            if (v instanceof String) {
                String s = ((String) v).trim();
                if ("true".equalsIgnoreCase(s) || "1".equals(s)) return true;
                if ("false".equalsIgnoreCase(s) || "0".equals(s)) return false;
            }
            if (base == null) return defValue;
            try {
                return base.getBoolean(key, defValue);
            } catch (Throwable t) {
                return defValue;
            }
        }

        @Override
        public boolean contains(String key) {
            if (overlay.containsKey(key)) return true;
            if (base == null) return false;
            try {
                return base.contains(key);
            } catch (Throwable t) {
                return false;
            }
        }

        @Override
        public Editor edit() {
            return new OverlayEditor(base == null ? null : base.edit());
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
            if (base != null) {
                try {
                    base.registerOnSharedPreferenceChangeListener(listener);
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
            if (base != null) {
                try {
                    base.unregisterOnSharedPreferenceChangeListener(listener);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 注入进程不需要写配置；保留 Editor 接口仅为满足 SharedPreferences 约定。 */
    private static final class OverlayEditor implements SharedPreferences.Editor {
        private final SharedPreferences.Editor delegate;
        private final Map<String, Object> pending = new HashMap<>();
        private final Set<String> removed = new HashSet<>();
        private boolean clear;

        OverlayEditor(SharedPreferences.Editor delegate) {
            this.delegate = delegate;
        }

        @Override public SharedPreferences.Editor putString(String k, String v) { pending.put(k, v); return this; }
        @Override public SharedPreferences.Editor putStringSet(String k, Set<String> v) { return this; }
        @Override public SharedPreferences.Editor putInt(String k, int v) { pending.put(k, v); return this; }
        @Override public SharedPreferences.Editor putLong(String k, long v) { pending.put(k, v); return this; }
        @Override public SharedPreferences.Editor putFloat(String k, float v) { pending.put(k, v); return this; }
        @Override public SharedPreferences.Editor putBoolean(String k, boolean v) { pending.put(k, v); return this; }
        @Override public SharedPreferences.Editor remove(String k) { removed.add(k); return this; }
        @Override public SharedPreferences.Editor clear() { clear = true; return this; }
        @Override public boolean commit() {
            if (delegate != null) {
                try {
                    return delegate.commit();
                } catch (Throwable ignored) {
                }
            }
            return false;
        }
        @Override public void apply() {
            if (delegate != null) {
                try {
                    delegate.apply();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
