package io.github.etapurge;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/** 模块 UI 进程：注册 XposedService 监听，框架连接后同步配置。 */
public class PurgeApp extends Application implements XposedServiceHelper.OnServiceListener {
    private static volatile XposedService service;
    private static volatile PurgeApp instance;

    public static PurgeApp get() {
        return instance;
    }

    public static XposedService service() {
        return service;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        try {
            try (java.io.InputStream in = getAssets().open("default_prompt.txt");
                 java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                PurgeConfig.setDefaultPromptText(
                        new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
        PatchTable.loadFromAssets(this);
        ConfigSync.ensureDefaults(this);
        try {
            io.github.etapurge.hook.HookRuntime.migrateLegacy(this);
        } catch (Throwable ignored) {
        }
        try {
            XposedServiceHelper.registerListener(this);
        } catch (Throwable ignored) {
        }
        // 自动检查更新在后台线程执行，不阻塞启动。
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BackupManager.autoBackupRules(getApplicationContext(), null);
                } catch (Throwable ignored) {
                }
                try {
                    UpdateManager.maybeAutoCheck(getApplicationContext());
                } catch (Throwable ignored) {
                }
            }
        }, "etapurge-update");
        t.setDaemon(true);
        t.start();
    }

    /** 每次回到前台再注册一次：LSPosed 可能在本进程创建后才下发 binder。 */
    public void retryServiceBinding() {
        try {
            XposedServiceHelper.registerListener(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onServiceBind(XposedService s) {
        service = s;
        try {
            ConfigSync.pushAll(this);
            ConfigSync.writeSharedConfig(this);
        } catch (Throwable ignored) {
        }
        try {
            UpdateManager.noteEtaVersion(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onServiceDied(XposedService s) {
        if (service == s) service = null;
    }

    public SharedPreferences updatePrefs() {
        return getSharedPreferences(PurgeConfig.PREFS_UPDATE, Context.MODE_PRIVATE);
    }
}
