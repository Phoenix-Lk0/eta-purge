package io.github.etapurge;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Locale;

/**
 * 上游规则同步检测：本模块的 56 项补丁与破甲稿基线来自 dsh-purge 1.8.17。
 *
 * <p>上游发布新版本或改了 lib/patches 目录时，本模块的规则应跟进；这里只做“检测 + 提示”，
 * 不自动改写模块 APK。检测两路：
 * <ol>
 *   <li>GitHub API：releases/latest 取版本，commits?path=lib/patches 取规则目录最新提交；</li>
 *   <li>API 限流时回退：拉取 lib/patches 下 6 个源文件做 SHA-256 指纹对比。</li>
 * </ol>
 */
public final class UpstreamManager {
    private UpstreamManager() {}

    public static final String REPO = "kingcharleslzy-ai/dsh-purge";
    public static final String REPO_URL = "https://github.com/" + REPO;

    /** 本模块规则所依据的上游基线（1.8.18；与 1.8.17 的规则文件逐字节一致）。 */
    public static final String BASELINE_VERSION = "1.8.18";
    public static final String BASELINE_COMMIT =
            "29524b1b7b53cff8d32db336eb0f93006a5d90d9";
    public static final String BASELINE_COMMIT_DATE = "2026-12-21T00:17:45+08:00";
    /** 六个补丁源文件的 blob sha（内容寻址，比提交号稳定）。 */
    public static final String[] BASELINE_BLOBS = {
            "f7ca7f5319873fbb9a8c2c4deea96d84e0245016", // prompt.mjs
            "207d14bda1ca09fbb5bc595e91e0b1a773cb2b5a", // code.mjs
            "e0d4fb02735d065104bee1c782344c031b7cb545", // engine.mjs
            "c64aa30dccc9db7c0c643a34f7843dc22f103ce2", // new-tools.mjs
            "89af6aceb5f8ad1074ce4662d309fcb4abfa8ee8", // opt-in.mjs
            "ac6326e3436de99bbf5b9e64da15c0a4a93a36f4", // stability.mjs
    };
    /** 6 个补丁源文件按序拼接的 SHA-256（回退校验用）。 */
    public static final String BASELINE_FINGERPRINT =
            "e1bfd9097983652f493e30cfac46b737efb0a1394159d8953558dd8e426e75b3";
    public static final int BASELINE_PATCH_COUNT = 73;
    public static final int MODULE_PATCH_COUNT = PatchEngineCount.COUNT;

    private static final String[] PATCH_FILES = {
            "prompt.mjs", "code.mjs", "engine.mjs", "new-tools.mjs", "opt-in.mjs", "stability.mjs",
    };
    private static final String RAW_BASE =
            "https://raw.githubusercontent.com/" + REPO + "/master/lib/patches/";
    private static final int MAX_RESPONSE = 512 * 1024;

    private static SharedPreferences p(Context ctx) {
        return ctx.getSharedPreferences(PurgeConfig.PREFS_UPDATE, Context.MODE_PRIVATE);
    }

    /** 供索引常量使用（避免依赖 hook 包）。 */
    private static final class PatchEngineCount {
        static final int COUNT = 56;
    }

    public static JSONObject status(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            SharedPreferences sp = p(ctx);
            o.put("repo", REPO);
            o.put("repoUrl", REPO_URL);
            o.put("baselineVersion", BASELINE_VERSION);
            o.put("baselineCommit", BASELINE_COMMIT);
            o.put("baselineCommitDate", BASELINE_COMMIT_DATE);
            o.put("baselinePatchCount", BASELINE_PATCH_COUNT);
            o.put("modulePatchCount", MODULE_PATCH_COUNT);
            o.put("latestVersion", sp.getString("up_version", ""));
            o.put("latestCommit", sp.getString("up_commit", ""));
            o.put("latestCommitDate", sp.getString("up_commit_date", ""));
            o.put("latestCommitMessage", sp.getString("up_commit_msg", ""));
            o.put("notes", sp.getString("up_notes", ""));
            o.put("checkedAt", sp.getLong("up_checked_at", 0L));
            o.put("source", sp.getString("up_source", ""));
            o.put("rulesChanged", sp.getBoolean("up_rules_changed", false));
            o.put("changedFiles", sp.getString("up_changed_files", ""));
            o.put("summary", sp.getString("up_summary", ""));
            o.put("newerVersion", sp.getBoolean("up_newer", false));
            o.put("needsUpdate", sp.getBoolean("up_rules_changed", false)
                    || sp.getBoolean("up_newer", false));
        } catch (Throwable ignored) {
        }
        return o;
    }

    public static JSONObject check(Context ctx) {
        JSONObject out = new JSONObject();
        String version = "";
        String notes = "";
        String source = "";
        String commit = "";
        String commitDate = "";
        String commitMsg = "";
        boolean rulesChanged = false;
        boolean apiOk = false;

        try {
            // 1) 版本：releases/latest → 回退 raw package.json
            try {
                String body = httpGet("https://api.github.com/repos/" + REPO + "/releases/latest");
                JSONObject rel = new JSONObject(body);
                version = stripV(rel.optString("tag_name", ""));
                notes = rel.optString("body", "");
                apiOk = true;
                source = "api";
            } catch (Throwable apiError) {
                try {
                    String pkg = httpGet("https://raw.githubusercontent.com/" + REPO + "/master/package.json");
                    version = new JSONObject(pkg).optString("version", "");
                    source = "raw-package";
                } catch (Throwable ignored) {
                }
            }

            // 2) 规则是否变化：按 6 个源文件的 blob sha（内容）比对，不用提交号
            //    —— 提交号会被 merge / 非 merge 两种口径影响，产生误报。
            java.util.List<String> changedFiles = new java.util.ArrayList<>();
            boolean rulesKnown = false;
            try {
                String tree = httpGet("https://api.github.com/repos/" + REPO
                        + "/git/trees/master?recursive=1");
                JSONObject t = new JSONObject(tree);
                org.json.JSONArray entries = t.optJSONArray("tree");
                java.util.Map<String, String> blobs = new java.util.HashMap<>();
                if (entries != null) {
                    for (int i = 0; i < entries.length(); i++) {
                        JSONObject e = entries.optJSONObject(i);
                        if (e == null) continue;
                        String path = e.optString("path", "");
                        if (!path.startsWith("lib/patches/")) continue;
                        blobs.put(path.substring("lib/patches/".length()), e.optString("sha", ""));
                    }
                }
                if (!blobs.isEmpty()) {
                    rulesKnown = true;
                    for (int i = 0; i < PATCH_FILES.length; i++) {
                        String got = blobs.get(PATCH_FILES[i]);
                        if (got != null && !got.equals(BASELINE_BLOBS[i])) {
                            changedFiles.add(PATCH_FILES[i]);
                        }
                    }
                    apiOk = true;
                    source = source.isEmpty() ? "api" : source + "+tree";
                }
            } catch (Throwable ignored) {
            }
            if (!rulesKnown) {
                try {
                    String fp = fingerprint();
                    if (!fp.equals(BASELINE_FINGERPRINT)) {
                        for (String f : PATCH_FILES) changedFiles.add(f);
                    }
                    rulesKnown = true;
                    source = source.isEmpty() ? "raw-files" : source + "+raw-files";
                } catch (Throwable ignored) {
                }
            }
            rulesChanged = !changedFiles.isEmpty();

            // 3) 规则目录最新提交（仅作展示，不参与判定）
            if (apiOk) {
                try {
                    String body = httpGet(
                            "https://api.github.com/repos/" + REPO + "/commits?path=lib/patches&per_page=1");
                    org.json.JSONArray arr = new org.json.JSONArray(body);
                    if (arr.length() > 0) {
                        JSONObject c = arr.optJSONObject(0);
                        if (c != null) {
                            commit = c.optString("sha", "");
                            JSONObject ci = c.optJSONObject("commit");
                            if (ci != null) {
                                JSONObject committer = ci.optJSONObject("committer");
                                if (committer != null) commitDate = committer.optString("date", "");
                                commitMsg = ci.optString("message", "");
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            boolean newer = !version.isEmpty() && VersionUtil.compare(version, BASELINE_VERSION) > 0;

            SharedPreferences.Editor ed = p(ctx).edit();
            ed.putString("up_version", version)
                    .putString("up_notes", notes)
                    .putString("up_commit", commit)
                    .putString("up_commit_date", commitDate)
                    .putString("up_commit_msg", commitMsg)
                    .putString("up_source", source)
                    .putLong("up_checked_at", System.currentTimeMillis())
                    .putBoolean("up_rules_changed", rulesChanged)
                    .putString("up_changed_files", changedFiles.toString())
                    .putString("up_summary", rulesChanged
                            ? "上游规则文件已变更，本模块规则待跟进"
                            : newer ? "上游发版但规则文件未变，无需适配规则"
                            : "与基线一致")
                    .putBoolean("up_newer", newer);
            ed.apply();

            out.put("ok", true);
            out.put("version", version);
            out.put("baselineVersion", BASELINE_VERSION);
            out.put("newerVersion", newer);
            out.put("rulesChanged", rulesChanged);
            out.put("commit", commit);
            out.put("commitDate", commitDate);
            out.put("commitMessage", commitMsg);
            out.put("source", source);
            out.put("notes", notes);
            out.put("hint", notes.isEmpty() ? "上游发布说明需 API；当前以规则指纹判断" : "");
            out.put("baselineCommit", BASELINE_COMMIT);
            out.put("changedFiles", new org.json.JSONArray(changedFiles));
            out.put("rulesKnown", rulesKnown);
            out.put("needsUpdate", newer || rulesChanged);
            out.put("summary", rulesChanged
                    ? "上游规则文件已变更，本模块规则待跟进"
                    : newer ? "上游发版但规则文件未变，无需适配规则"
                    : "与基线一致");
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 一次点击同时检测模块自身与上游规则。 */
    public static JSONObject checkAll(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            JSONObject module = UpdateManager.check(ctx, true);
            JSONObject upstream = check(ctx);
            out.put("ok", true);
            out.put("module", module);
            out.put("upstream", upstream);
            boolean moduleAvail = module.optBoolean("updateAvailable", false);
            boolean upNeeds = upstream.optBoolean("needsUpdate", false);
            out.put("moduleUpdate", moduleAvail);
            out.put("upstreamUpdate", upNeeds);
            out.put("summary", moduleAvail && upNeeds
                    ? "模块与上游规则都有更新"
                    : moduleAvail ? "模块有新版本"
                    : upNeeds ? "上游 dsh-purge 规则已更新，本模块规则待跟进"
                    : "都是最新");
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static String stripV(String tag) {
        if (tag == null) return "";
        String s = tag.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        return s;
    }

    private static String fingerprint() throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        for (String f : PATCH_FILES) {
            byte[] data = httpGetBytes(RAW_BASE + f);
            md.update(f.getBytes("UTF-8"));
            md.update((byte) 0);
            md.update(data);
            md.update((byte) 0);
        }
        return UpdateManager.hex(md.digest());
    }

    private static String httpGet(String url) throws Exception {
        return new String(httpGetBytes(url), "UTF-8");
    }

    private static byte[] httpGetBytes(String urlString) throws Exception {
        URL url = new URL(urlString);
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        if (!host.equals("api.github.com") && !host.equals("github.com")
                && !host.endsWith(".githubusercontent.com")) {
            throw new SecurityException("不允许的来源: " + host);
        }
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "EtaPurge/upstream-check");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                try (InputStream input = in) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = input.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                        if (bos.size() > MAX_RESPONSE) throw new IllegalStateException("响应过大");
                    }
                }
            }
            if (code >= 400) throw new IllegalStateException("HTTP " + code);
            return bos.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    public static String describe(JSONObject up) {
        if (up == null) return "";
        if (!up.optBoolean("ok", false)) return "检测失败：" + up.optString("error", "");
        StringBuilder sb = new StringBuilder();
        sb.append("上游 ").append(up.optString("version", "?"))
                .append("（本模块基线 ").append(BASELINE_VERSION).append("）");
        if (up.optBoolean("rulesChanged", false)) {
            sb.append(" · 规则目录已变更");
            String msg = up.optString("commitMessage", "");
            if (!msg.isEmpty()) {
                int nl = msg.indexOf('\n');
                sb.append("：").append(nl > 0 ? msg.substring(0, nl) : msg);
            }
        }
        if (!up.optBoolean("needsUpdate", false)) sb.append(" · 与基线一致");
        return sb.toString();
    }

    public static java.util.List<String> patchFiles() {
        return Arrays.asList(PATCH_FILES);
    }
}
