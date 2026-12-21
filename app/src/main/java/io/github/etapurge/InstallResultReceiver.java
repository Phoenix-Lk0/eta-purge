package io.github.etapurge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** 接收 PackageInstaller 会话结果（用于自更新）。 */
public class InstallResultReceiver extends BroadcastReceiver {
    public static final String KEY_INSTALL_STATUS_CODE = "install_status_code";
    public static final String KEY_INSTALL_STATUS_MESSAGE = "install_status_message";
    public static final String KEY_INSTALL_STATUS_AT = "install_status_at";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // API 33 起必须用类型化重载，旧重载在 targetSdk 33+ 上不再返回数据
            Intent confirm;
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            } else {
                confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
            }
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        try {
            context.getSharedPreferences(PurgeConfig.PREFS_UPDATE, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_INSTALL_STATUS_CODE, status)
                    .putString(KEY_INSTALL_STATUS_MESSAGE, message == null ? "" : message)
                    .putLong(KEY_INSTALL_STATUS_AT, System.currentTimeMillis())
                    .apply();
        } catch (Throwable ignored) {
        }
        try {
            String text = status == PackageInstaller.STATUS_SUCCESS
                    ? "更新完成" : "更新失败 (" + status + ")";
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
