package io.github.etapurge;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/** 本机配置备份 / 回滚（对应 dsh-purge 的快照与回滚）。 */
public final class BackupManager {
    private BackupManager() {}

    private static final int MAX_BACKUPS = 30;

    private static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "backups");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static JSONObject backup(Context ctx, String label) {
        JSONObject out = new JSONObject();
        try {
            SharedPreferences local = ctx.getSharedPreferences(PurgeConfig.PREFS_LOCAL, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            String id = "bk-" + now;
            String displayLabel = label == null || label.trim().isEmpty()
                    ? defaultLabel(now) : label.trim();
            JSONObject rec = new JSONObject();
            rec.put("id", id);
            rec.put("createdAt", now);
            rec.put("label", displayLabel);
            rec.put("moduleVersion", UpdateManager.currentVersion(ctx));
            rec.put("etaVersionName", UpdateManager.etaVersionName(ctx));
            rec.put("etaVersionCode", UpdateManager.etaVersionCode(ctx));
            rec.put("config", PurgeConfig.snapshot(local));
            String rules = PatchTable.rawJson(ctx);
            if (rules != null && !rules.trim().isEmpty()) {
                String hash = sha256(rules);
                JSONObject ruleObject = new JSONObject();
                ruleObject.put("json", rules);
                ruleObject.put("sha256", hash);
                ruleObject.put("count", PatchTable.items().size());
                ruleObject.put("moduleVersion", UpdateManager.currentVersion(ctx));
                ruleObject.put("baselineVersion", UpstreamManager.BASELINE_VERSION);
                ruleObject.put("baselineFingerprint", UpstreamManager.BASELINE_FINGERPRINT);
                rec.put("rules", ruleObject);
                rec.put("ruleHash", hash);
            }

            File f = new File(dir(ctx), id + ".json");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(rec.toString(2).getBytes(Charset.forName("UTF-8")));
            }
            prune(ctx);
            out.put("ok", true);
            out.put("id", id);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONArray list(Context ctx) {
        JSONArray arr = new JSONArray();
        try {
            File[] files = dir(ctx).listFiles();
            if (files == null) return arr;
            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(b.lastModified(), a.lastModified());
                }
            });
            for (File f : files) {
                if (!f.getName().endsWith(".json")) continue;
                JSONObject rec = read(f);
                if (rec == null) continue;
                JSONObject item = new JSONObject();
                String id = rec.optString("id", f.getName().replace(".json", ""));
                long createdAt = rec.optLong("createdAt", f.lastModified());
                String label = rec.optString("label", "");
                if (label.isEmpty() || label.startsWith("自动备份") || label.startsWith("更新前")) {
                    label = defaultLabel(createdAt);
                }
                item.put("id", id);
                item.put("createdAt", createdAt);
                item.put("label", label);
                item.put("moduleVersion", rec.optString("moduleVersion", ""));
                item.put("etaVersionName", rec.optString("etaVersionName", ""));
                item.put("ruleHash", rec.optString("ruleHash", ""));
                item.put("ruleCount", rec.optJSONObject("rules") == null
                        ? 0 : rec.optJSONObject("rules").optInt("count", 0));
                arr.put(item);
            }
        } catch (Throwable ignored) {
        }
        return arr;
    }

    public static JSONObject restore(Context ctx, String id) {
        JSONObject out = new JSONObject();
        try {
            if (id == null || !id.matches("[A-Za-z0-9_.-]+")) {
                out.put("ok", false);
                out.put("error", "无效的备份 ID");
                return out;
            }
            File f = new File(dir(ctx), id + ".json");
            JSONObject rec = read(f);
            if (rec == null) {
                out.put("ok", false);
                out.put("error", "备份不存在");
                return out;
            }
            JSONObject config = rec.optJSONObject("config");
            if (config == null) {
                out.put("ok", false);
                out.put("error", "备份内容损坏");
                return out;
            }
            SharedPreferences local = ctx.getSharedPreferences(PurgeConfig.PREFS_LOCAL, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = local.edit();
            JSONObject defaults = PurgeConfig.defaults();
            Iterator<String> keys = config.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!defaults.has(k)) continue;
                putValue(ed, k, config.opt(k));
            }
            ed.apply();
            boolean rulesRestored = false;
            JSONObject rules = rec.optJSONObject("rules");
            if (rules != null) {
                String raw = rules.optString("json", "");
                String expected = rules.optString("sha256", "");
                if (!raw.trim().isEmpty()
                        && (expected.isEmpty() || expected.equals(sha256(raw)))) {
                    rulesRestored = RuleStore.write(ctx, raw);
                    if (rulesRestored) PatchTable.reload(ctx);
                }
            }
            boolean pushed = ConfigSync.pushAll(ctx);
            boolean file = ConfigSync.writeSharedConfig(ctx);
            out.put("ok", true);
            out.put("pushed", pushed);
            out.put("file", file);
            out.put("rulesRestored", rulesRestored);
            out.put("config", PurgeConfig.snapshot(local));
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONObject delete(Context ctx, String id) {
        JSONObject out = new JSONObject();
        try {
            if (id == null || !id.matches("[A-Za-z0-9_.-]+")) {
                out.put("ok", false);
                out.put("error", "无效的备份 ID");
                return out;
            }
            File f = new File(dir(ctx), id + ".json");
            if (!f.exists()) {
                out.put("ok", false);
                out.put("error", "备份不存在");
                return out;
            }
            if (!f.delete()) {
                out.put("ok", false);
                out.put("error", "删除失败");
                return out;
            }
            out.put("ok", true);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static void putValue(SharedPreferences.Editor ed, String key, Object value) {
        if (value instanceof Boolean) ed.putBoolean(key, (Boolean) value);
        else if (value instanceof Integer) ed.putInt(key, (Integer) value);
        else if (value instanceof Number) ed.putInt(key, ((Number) value).intValue());
        else if (value instanceof String) ed.putString(key, (String) value);
    }

    public static String autoBackupRules(Context ctx, String label) {
        try {
            SharedPreferences local = ctx.getSharedPreferences(PurgeConfig.PREFS_LOCAL, Context.MODE_PRIVATE);
            if (!local.getBoolean(PurgeConfig.KEY_AUTO_BACKUP_RULES, true)) return null;
            String rules = PatchTable.rawJson(ctx);
            if (rules == null || rules.trim().isEmpty()) return null;
            String hash = sha256(rules);
            JSONArray list = list(ctx);
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item != null && hash.equals(item.optString("ruleHash", ""))) return null;
            }
            JSONObject result = backup(ctx, label);
            return result.optBoolean("ok") ? result.optString("id", null) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(Charset.forName("UTF-8")));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static JSONObject read(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 4L * 1024 * 1024)];
            int off = 0;
            int n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            return new JSONObject(new String(buf, 0, off, "UTF-8"));
        } catch (Throwable t) {
            return null;
        }
    }

    private static void prune(Context ctx) {
        try {
            File[] files = dir(ctx).listFiles();
            if (files == null || files.length <= MAX_BACKUPS) return;
            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(a.lastModified(), b.lastModified());
                }
            });
            for (int i = 0; i < files.length - MAX_BACKUPS; i++) files[i].delete();
        } catch (Throwable ignored) {
        }
    }

    public static String suggestionLabel() {
        return defaultLabel(System.currentTimeMillis());
    }

    private static String defaultLabel(long time) {
        return "备份 " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(time));
    }
}
