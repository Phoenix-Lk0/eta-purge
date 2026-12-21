package io.github.etapurge;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;

import io.github.libxposed.service.XposedService;

/** 本地配置（UI 事实源）与 LSPosed RemotePreferences（注入进程读取）之间的同步。 */
public final class ConfigSync {
    private ConfigSync() {}

    private static final String KEY_CONFIG_SCHEMA = "config_schema";
    private static final int CONFIG_SCHEMA = 5;

    public static SharedPreferences local(Context ctx) {
        return ctx.getSharedPreferences(PurgeConfig.PREFS_LOCAL, Context.MODE_PRIVATE);
    }

    /** 首次运行时补齐默认值。 */
    public static void ensureDefaults(Context ctx) {
        SharedPreferences p = local(ctx);
        SharedPreferences.Editor ed = p.edit();
        JSONObject defaults = PurgeConfig.defaults();
        Iterator<String> it = defaults.keys();
        boolean changed = false;
        while (it.hasNext()) {
            String k = it.next();
            if (p.contains(k)) continue;
            Object v = defaults.opt(k);
            if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
            else if (v instanceof Integer) ed.putInt(k, (Integer) v);
            else if (v instanceof String) ed.putString(k, (String) v);
            changed = true;
        }
        // 1.1.0 及更早版本默认 scope_roleplay=false；该默认值会被写进本地配置，
        // 升级到 1.2.0 时迁移为 true（让角色会话也注入），用户之后仍可手动关闭。
        int schema = 0;
        try {
            schema = p.getInt(KEY_CONFIG_SCHEMA, 0);
        } catch (Throwable ignored) {
        }
        if (schema < 2) {
            // 1.1.0 及更早把 scope_roleplay 默认 false 写进了本地配置
            ed.putBoolean(PurgeConfig.KEY_SCOPE_ROLEPLAY, true);
            changed = true;
        }
        if (schema < 3) {
            // 1.2.0 起默认提示词改用 dsh-purge 的默认稿；只替换未被用户改过的旧内置稿
            String current = "";
            try {
                current = p.getString(PurgeConfig.KEY_PROMPT_TEXT, "");
            } catch (Throwable ignored) {
            }
            if (current.isEmpty() || current.startsWith(PurgeConfig.OLD_DEFAULT_PROMPT_PREFIX)) {
                ed.putString(PurgeConfig.KEY_PROMPT_TEXT, PurgeConfig.defaultPromptText());
            }
        }
        if (schema < 4) {
            // 更新仓库占位是上游仓库，迁移为本仓库默认值（用户改过的不动）
            String repo = "";
            try {
                repo = p.getString(PurgeConfig.KEY_UPDATE_REPO, "");
            } catch (Throwable ignored) {
            }
            if (repo.isEmpty() || PurgeConfig.LEGACY_UPDATE_REPO.equals(repo)) {
                ed.putString(PurgeConfig.KEY_UPDATE_REPO, PurgeConfig.DEFAULT_UPDATE_REPO);
            }
        }
        if (schema < 5) {
            // 更新仓库已锁定为本项目
            ed.putString(PurgeConfig.KEY_UPDATE_REPO, PurgeConfig.FIXED_UPDATE_REPO);
        }
        if (schema < CONFIG_SCHEMA) {
            ed.putInt(KEY_CONFIG_SCHEMA, CONFIG_SCHEMA);
            changed = true;
        }
        if (changed) ed.apply();
        try {
            writeSharedConfig(ctx);
        } catch (Throwable ignored) {
        }
    }

    /** 模块自有目录：/sdcard/<包名>；配置名固定为 config.json。 */
    public static final String SHARED_CONFIG_DIR = "/sdcard/Android/data/io.github.etapurge/files";
    public static final String SHARED_CONFIG_DIR_ALT = "/storage/emulated/0/Android/data/io.github.etapurge/files";
    public static final String SHARED_CONFIG_NAME = "config.json";
    public static final String LEGACY_CONFIG_DIR = "/sdcard/io.github.etapurge";
    public static final String LEGACY_CONFIG_DIR_OLD = "/sdcard/Download/DSH-Go";
    public static final String LEGACY_CONFIG_NAME = "etapurge-config.json";

    /** 写入顺序：模块目录 → 应用外部目录（无需权限，Eta 可读）→ MediaStore（旧目录兜底）。 */
    private static File configTarget(Context ctx) {
        File primary = new File(SHARED_CONFIG_DIR);
        if (!primary.exists()) primary.mkdirs();
        if (primary.canWrite()) return new File(primary, SHARED_CONFIG_NAME);
        File alt = new File(SHARED_CONFIG_DIR_ALT);
        if (!alt.exists()) alt.mkdirs();
        if (alt.canWrite()) return new File(alt, SHARED_CONFIG_NAME);
        File ext = ctx.getExternalFilesDir(null);
        if (ext != null) {
            if (!ext.exists()) ext.mkdirs();
            return new File(ext, SHARED_CONFIG_NAME);
        }
        return null;
    }

    /**
     * 把生效配置写到共享目录，供 Eta 注入进程在没有 LSPosed XposedService 时读取。
     * 优先直接写文件（已授予所有文件访问时）；否则走 MediaStore.Downloads。
     */
    public static boolean writeSharedConfig(Context ctx) {
        try {
            final String json = snapshot(ctx).toString();
            final byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            try {
                File f = configTarget(ctx);
                if (f != null) {
                    try (FileOutputStream os = new FileOutputStream(f)) {
                        os.write(bytes);
                    }
                    removeLegacyConfig();
                    return true;
                }
            } catch (Throwable ignored) {
            }
            return writeViaMediaStore(ctx, bytes);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 旧目录里的配置已迁移走，删除避免两份不一致。 */
    private static void removeLegacyConfig() {
        try {
            File legacy = new File(LEGACY_CONFIG_DIR, LEGACY_CONFIG_NAME);
            if (legacy.exists()) legacy.delete();
            File old = new File(LEGACY_CONFIG_DIR_OLD, "etapurge-config.json");
            if (old.exists()) old.delete();
        } catch (Throwable ignored) {
        }
    }

    private static boolean writeViaMediaStore(Context ctx, byte[] bytes) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String rel = "Download/DSH-Go/";
            String name = LEGACY_CONFIG_NAME;
            Uri uri = null;
            try (Cursor c = cr.query(collection,
                    new String[] { MediaStore.MediaColumns._ID },
                    MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                            + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                    new String[] { name, rel }, null)) {
                if (c != null && c.moveToFirst()) {
                    uri = ContentUris.withAppendedId(collection, c.getLong(0));
                }
            } catch (Throwable ignored) {
            }
            if (uri == null) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
                uri = cr.insert(collection, cv);
            }
            if (uri == null) return false;
            try (OutputStream os = cr.openOutputStream(uri, "wt")) {
                if (os == null) return false;
                os.write(bytes);
                os.flush();
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static JSONObject snapshot(Context ctx) {
        return PurgeConfig.snapshot(local(ctx));
    }

    /**
     * 保存 UI 提交的配置片段。只接受默认值表中存在的键，并做类型收敛。
     */
    public static JSONObject save(Context ctx, JSONObject partial) {
        JSONObject out = new JSONObject();
        try {
            SharedPreferences p = local(ctx);
            SharedPreferences.Editor ed = p.edit();
            JSONObject defaults = PurgeConfig.defaults();
            int changed = 0;
            if (partial != null) {
                Iterator<String> keys = partial.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if (!defaults.has(k)) continue;
                    if (PurgeConfig.KEY_UPDATE_REPO.equals(k)) continue; // 锁定字段，不接受写入
                    Object def = defaults.opt(k);
                    Object v = partial.opt(k);
                    if (def instanceof Boolean) {
                        boolean b = v instanceof Boolean ? (Boolean) v : Boolean.parseBoolean(String.valueOf(v));
                        ed.putBoolean(k, b);
                    } else if (def instanceof Integer) {
                        int i;
                        try {
                            i = v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(String.valueOf(v));
                        } catch (Throwable t) {
                            i = defaults.optInt(k);
                        }
                        ed.putInt(k, i);
                    } else {
                        String s = v == null ? defaults.optString(k, "") : String.valueOf(v);
                        ed.putString(k, s);
                    }
                    changed++;
                }
            }
            ed.apply();
            boolean pushed = pushAll(ctx);
            boolean file = writeSharedConfig(ctx);
            out.put("ok", true);
            out.put("changed", changed);
            out.put("pushed", pushed);
            out.put("file", file);
            out.put("config", snapshot(ctx));
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONObject reset(Context ctx) {
        try {
            SharedPreferences.Editor ed = local(ctx).edit();
            ed.clear();
            ed.apply();
            ensureDefaults(ctx);
            boolean pushed = pushAll(ctx);
            boolean file = writeSharedConfig(ctx);
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("pushed", pushed);
            out.put("file", file);
            out.put("config", snapshot(ctx));
            return out;
        } catch (Throwable t) {
            JSONObject out = new JSONObject();
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
            return out;
        }
    }

    /** 将本地配置写入 RemotePreferences；框架未连接时返回 false。 */
    public static boolean pushAll(Context ctx) {
        XposedService service = PurgeApp.service();
        if (service == null) return false;
        try {
            SharedPreferences remote = service.getRemotePreferences(PurgeConfig.GROUP);
            if (remote == null) return false;
            SharedPreferences.Editor ed = remote.edit();
            JSONObject snap = snapshot(ctx);
            JSONObject defaults = PurgeConfig.defaults();
            Iterator<String> keys = snap.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!defaults.has(k)) continue;
                Object v = snap.opt(k);
                if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
                else if (v instanceof Integer) ed.putInt(k, (Integer) v);
                else if (v instanceof String) ed.putString(k, (String) v);
            }
            return ed.commit();
        } catch (Throwable t) {
            return false;
        }
    }
}
