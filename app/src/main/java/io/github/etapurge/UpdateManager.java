package io.github.etapurge;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/** 模块自更新：版本检测、下载校验、安装会话。 */
public final class UpdateManager {
    private UpdateManager() {}

    private static final String API_LATEST = "https://api.github.com/repos/%s/releases/latest";
    private static final String WEB_LATEST = "https://github.com/%s/releases/latest";
    private static final int MAX_RESPONSE = 1024 * 1024;
    private static final long MAX_APK = 100L * 1024 * 1024;

    private static SharedPreferences upd(Context ctx) {
        return ctx.getSharedPreferences(PurgeConfig.PREFS_UPDATE, Context.MODE_PRIVATE);
    }

    public static String repo(Context ctx) {
        SharedPreferences local = ctx.getSharedPreferences(PurgeConfig.PREFS_LOCAL, Context.MODE_PRIVATE);
        String repo = PurgeConfig.getString(local, PurgeConfig.KEY_UPDATE_REPO).trim();
        if (repo.isEmpty() || !repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            repo = PurgeConfig.DEFAULT_UPDATE_REPO;
        }
        return repo;
    }

    public static String currentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi.versionName != null) return pi.versionName;
        } catch (Throwable ignored) {
        }
        return PurgeConfig.MODULE_VERSION_NAME;
    }

    public static JSONObject status(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            SharedPreferences p = upd(ctx);
            o.put("repo", repo(ctx));
            o.put("currentVersion", currentVersion(ctx));
            o.put("latestVersion", p.getString(PurgeConfig.KEY_LATEST_VERSION, ""));
            o.put("url", p.getString(PurgeConfig.KEY_LATEST_URL, ""));
            o.put("digest", p.getString(PurgeConfig.KEY_LATEST_DIGEST, ""));
            o.put("notes", p.getString(PurgeConfig.KEY_LATEST_NOTES, ""));
            o.put("checkedAt", p.getLong(PurgeConfig.KEY_LAST_UPDATE_CHECK, 0L));
            String latest = p.getString(PurgeConfig.KEY_LATEST_VERSION, "");
            o.put("updateAvailable", !latest.isEmpty()
                    && VersionUtil.compare(currentVersion(ctx), latest) < 0);
            o.put("etaVersionName", etaVersionName(ctx));
            o.put("etaVersionCode", etaVersionCode(ctx));
        } catch (Throwable ignored) {
        }
        return o;
    }

    public static String etaVersionName(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(PurgeConfig.TARGET_PACKAGE, 0).versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    public static long etaVersionCode(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(PurgeConfig.TARGET_PACKAGE, 0).getLongVersionCode();
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** 读取“Eta 已升级、待重新校准”的提示状态。 */
    public static JSONObject etaChange(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            SharedPreferences p = upd(ctx);
            o.put("pending", p.getBoolean("eta_changed_pending", false));
            o.put("from", p.getString("eta_changed_from", ""));
            o.put("to", p.getString("eta_changed_to", ""));
            o.put("at", p.getLong("eta_changed_at", 0L));
            o.put("currentName", etaVersionName(ctx));
            o.put("currentCode", etaVersionCode(ctx));
        } catch (Throwable ignored) {
        }
        return o;
    }

    public static void clearEtaChange(Context ctx) {
        try {
            upd(ctx).edit().putBoolean("eta_changed_pending", false).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 检测 Eta 版本是否变化（Eta 升级后 Hook 锚点需要重新解析）。 */
    public static JSONObject noteEtaVersion(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            String name = etaVersionName(ctx);
            long code = etaVersionCode(ctx);
            SharedPreferences p = upd(ctx);
            long lastCode = p.getLong(PurgeConfig.KEY_LAST_ETA_VERSION_CODE, 0L);
            String lastName = p.getString(PurgeConfig.KEY_LAST_ETA_VERSION_NAME, "");
            boolean changed = lastCode != 0L && lastCode != code;
            if (lastCode != code || !lastName.equals(name)) {
                p.edit().putLong(PurgeConfig.KEY_LAST_ETA_VERSION_CODE, code)
                        .putString(PurgeConfig.KEY_LAST_ETA_VERSION_NAME, name).apply();
            }
            out.put("changed", changed);
            out.put("versionName", name);
            out.put("versionCode", code);
            out.put("previousVersionName", lastName);
            out.put("previousVersionCode", lastCode);
            if (changed) {
                p.edit()
                        .putBoolean("eta_changed_pending", true)
                        .putString("eta_changed_from", lastName + "(" + lastCode + ")")
                        .putString("eta_changed_to", name + "(" + code + ")")
                        .putLong("eta_changed_at", System.currentTimeMillis())
                        .apply();
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static JSONObject check(Context ctx, boolean force) {
        JSONObject out = new JSONObject();
        long now = System.currentTimeMillis();
        String repo = repo(ctx);
        try {
            out.put("ok", true);
            out.put("repo", repo);
            out.put("currentVersion", currentVersion(ctx));
            out.put("checkedAt", now);

            String body;
            String tag = "";
            String notes = "";
            String url = "";
            String digest = "";
            try {
                body = httpGet(String.format(Locale.ROOT, API_LATEST, repo));
                JSONObject json = new JSONObject(body);
                tag = json.optString("tag_name", "");
                notes = json.optString("body", "");
                JSONArray assets = json.optJSONArray("assets");
                String fallbackUrl = "";
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "");
                        if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                        String u = a.optString("browser_download_url", "");
                        if (fallbackUrl.isEmpty()) fallbackUrl = u;
                        if (name.toLowerCase(Locale.ROOT).contains("etapurge")
                                || name.toLowerCase(Locale.ROOT).contains("purge")) {
                            url = u;
                            digest = a.optString("digest", "");
                            break;
                        }
                    }
                }
                if (url.isEmpty()) url = fallbackUrl;
            } catch (Throwable apiError) {
                // API 限流时回退到网页跳转读取 tag
                String location = httpLocation(String.format(Locale.ROOT, WEB_LATEST, repo));
                if (location != null && location.startsWith("/")) {
                    location = "https://github.com" + location;
                }
                int idx = location == null ? -1 : location.lastIndexOf("/tag/");
                if (idx >= 0) tag = location.substring(idx + 5);
                if (tag.isEmpty()) throw apiError;
                notes = "GitHub API 不可用，已从 releases/latest 获取版本；请到发布页手动下载。";
            }

            String latest = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
            boolean available = !latest.isEmpty() && VersionUtil.compare(currentVersion(ctx), latest) < 0;

            SharedPreferences.Editor ed = upd(ctx).edit();
            ed.putString(PurgeConfig.KEY_LATEST_VERSION, latest)
                    .putString(PurgeConfig.KEY_LATEST_URL, url)
                    .putString(PurgeConfig.KEY_LATEST_DIGEST, digest)
                    .putString(PurgeConfig.KEY_LATEST_NOTES, notes)
                    .putLong(PurgeConfig.KEY_LAST_UPDATE_CHECK, now);
            ed.apply();

            out.put("latestVersion", latest);
            out.put("updateAvailable", available);
            out.put("url", url);
            out.put("digest", digest);
            out.put("notes", notes);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static void maybeAutoCheck(Context ctx) {
        try {
            SharedPreferences local = ctx.getSharedPreferences(PurgeConfig.PREFS_LOCAL, Context.MODE_PRIVATE);
            if (!PurgeConfig.getBool(local, PurgeConfig.KEY_UPDATE_AUTO_CHECK)) return;
            int hours = Math.max(1, PurgeConfig.getInt(local, PurgeConfig.KEY_UPDATE_INTERVAL_HOURS));
            long last = upd(ctx).getLong(PurgeConfig.KEY_LAST_UPDATE_CHECK, 0L);
            if (last > 0 && System.currentTimeMillis() - last < hours * 3600_000L) return;
            JSONObject r = check(ctx, true);
            if (r.optBoolean("updateAvailable", false)
                    && PurgeConfig.getBool(local, PurgeConfig.KEY_UPDATE_AUTO_INSTALL)) {
                downloadAndInstall(ctx);
            }
        } catch (Throwable ignored) {
        }
    }

    public static JSONObject downloadAndInstall(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            SharedPreferences p = upd(ctx);
            String url = p.getString(PurgeConfig.KEY_LATEST_URL, "");
            String digest = p.getString(PurgeConfig.KEY_LATEST_DIGEST, "");
            String latest = p.getString(PurgeConfig.KEY_LATEST_VERSION, "");
            if (url.isEmpty() || !url.startsWith("https://")) {
                out.put("ok", false);
                out.put("error", "没有可下载的更新地址，请先检查更新或到发布页手动下载");
                return out;
            }
            if (!latest.isEmpty() && VersionUtil.compare(currentVersion(ctx), latest) >= 0) {
                out.put("ok", false);
                out.put("error", "已是最新版本");
                return out;
            }
            PackageManager pm = ctx.getPackageManager();
            if (!pm.canRequestPackageInstalls()) {
                out.put("ok", false);
                out.put("needPermission", true);
                out.put("error", "请先允许本应用安装未知来源应用");
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.getPackageName()));
                if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    ctx.startActivity(i);
                } catch (Throwable ignored) {
                }
                return out;
            }

            File apk = new File(ctx.getCacheDir(), "update-etapurge.apk");
            String sha = download(url, apk, MAX_APK);
            if (!digest.isEmpty()) {
                String expected = digest.startsWith("sha256:") ? digest.substring(7) : digest;
                if (!sha.equalsIgnoreCase(expected.trim())) {
                    apk.delete();
                    out.put("ok", false);
                    out.put("error", "SHA256 校验失败");
                    return out;
                }
            }
            JSONObject verify = verifyApk(ctx, apk, latest);
            if (!verify.optBoolean("ok", false)) {
                apk.delete();
                java.util.Iterator<String> keys = verify.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    out.put(k, verify.opt(k));
                }
                return out;
            }
            installApk(ctx, apk);
            out.put("ok", true);
            out.put("message", "已提交安装，请在系统弹窗中确认");
            out.put("sha256", sha);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static JSONObject verifyApk(Context ctx, File apk, String expectedVersion) {
        JSONObject out = new JSONObject();
        try {
            PackageManager pm = ctx.getPackageManager();
            int flags = PackageManager.GET_SIGNING_CERTIFICATES;
            PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (archive == null) {
                out.put("ok", false);
                out.put("error", "无法解析更新包");
                return out;
            }
            if (!ctx.getPackageName().equals(archive.packageName)) {
                out.put("ok", false);
                out.put("error", "更新包包名不匹配");
                return out;
            }
            if (!expectedVersion.isEmpty()
                    && VersionUtil.compare(expectedVersion, archive.versionName == null ? "0" : archive.versionName) > 0) {
                out.put("ok", false);
                out.put("error", "更新包版本低于声明版本");
                return out;
            }
            PackageInfo current = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            String a = signerSha256(archive), b = signerSha256(current);
            if (a == null || b == null || !a.equals(b)) {
                out.put("ok", false);
                out.put("error", "更新包签名与当前版本不一致");
                return out;
            }
            if (archive.getLongVersionCode() <= current.getLongVersionCode()) {
                out.put("ok", false);
                out.put("error", "更新包版本未提升");
                return out;
            }
            out.put("ok", true);
            out.put("versionName", archive.versionName);
            out.put("versionCode", archive.getLongVersionCode());
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", "更新包校验失败: " + t.getClass().getSimpleName());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static String signerSha256(PackageInfo info) {
        try {
            if (info.signingInfo == null) return null;
            Signature[] sigs = info.signingInfo.getApkContentsSigners();
            if (sigs == null || sigs.length == 0) return null;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(sigs[0].toByteArray()));
        } catch (Throwable t) {
            return null;
        }
    }

    private static void installApk(Context ctx, File apk) throws Exception {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(apk.length());
        int sessionId = pi.createSession(params);
        PackageInstaller.Session session = pi.openSession(sessionId);
        try (InputStream in = new FileInputStream(apk);
             OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            session.fsync(out);
        }
        Intent intent = new Intent(ctx, InstallResultReceiver.class);
        intent.setAction(PurgeConfig.ACTION_INSTALL_RESULT);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
        PendingIntent piIntent = PendingIntent.getBroadcast(ctx, 0, intent, flags);
        session.commit(piIntent.getIntentSender());
        session.close();
    }

    // ---------------- 网络 ----------------

    private static String httpGet(String urlString) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlString).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "EtaPurge/" + PurgeConfig.MODULE_VERSION_NAME);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = readAll(in, MAX_RESPONSE);
            if (code >= 400) throw new IllegalStateException("HTTP " + code + " " + trim(body));
            return body;
        } finally {
            c.disconnect();
        }
    }

    private static String httpLocation(String urlString) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlString).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", "EtaPurge/" + PurgeConfig.MODULE_VERSION_NAME);
        try {
            int code = c.getResponseCode();
            return c.getHeaderField("Location");
        } finally {
            c.disconnect();
        }
    }

    private static String download(String urlString, File outFile, long maxBytes) throws Exception {
        URL url = new URL(urlString);
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        if (!urlString.startsWith("https://")
                || !(host.equals("github.com") || host.endsWith(".githubusercontent.com"))) {
            throw new SecurityException("不允许的下载来源: " + host);
        }
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "EtaPurge/" + PurgeConfig.MODULE_VERSION_NAME);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IllegalStateException("HTTP " + code);
            String finalHost = c.getURL().getHost() == null ? "" : c.getURL().getHost().toLowerCase(Locale.ROOT);
            if (!(finalHost.equals("github.com")
                    || finalHost.endsWith(".githubusercontent.com")
                    || finalHost.endsWith("githubassets.com"))) {
                throw new SecurityException("重定向到不允许的来源: " + finalHost);
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (InputStream in = c.getInputStream();
                 OutputStream os = new FileOutputStream(outFile)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) throw new IllegalStateException("更新包过大");
                    md.update(buf, 0, n);
                    os.write(buf, 0, n);
                }
            }
            return hex(md.digest());
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in, int max) throws Exception {
        if (in == null) return "";
        try (InputStream input = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > max) throw new IllegalStateException("响应过大");
            }
            return new String(bos.toByteArray(), "UTF-8");
        }
    }

    private static String trim(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    public static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }
}
