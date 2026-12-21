package io.github.etapurge;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** 免责声明的同意状态（仅保存在本机，不参与配置同步与备份）。 */
public final class Disclaimer {
    private Disclaimer() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PurgeConfig.PREFS_LOCAL, Context.MODE_PRIVATE);
    }

    public static boolean accepted(Context ctx) {
        try {
            return prefs(ctx).getBoolean(PurgeConfig.KEY_DISCLAIMER_ACCEPTED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean noMore(Context ctx) {
        try {
            return prefs(ctx).getBoolean(PurgeConfig.KEY_DISCLAIMER_NO_MORE, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static JSONObject state(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            o.put("accepted", accepted(ctx));
            o.put("noMore", noMore(ctx));
            o.put("version", PurgeConfig.MODULE_VERSION_NAME);
        } catch (Throwable ignored) {
        }
        return o;
    }

    public static void accept(Context ctx, boolean noMore) {
        try {
            prefs(ctx).edit()
                    .putBoolean(PurgeConfig.KEY_DISCLAIMER_ACCEPTED, true)
                    .putBoolean(PurgeConfig.KEY_DISCLAIMER_NO_MORE, noMore)
                    .apply();
        } catch (Throwable ignored) {
        }
    }
}
