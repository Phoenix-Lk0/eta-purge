package io.github.etapurge.hook;

import android.content.SharedPreferences;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import io.github.etapurge.PurgeConfig;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * 运行权限策略放宽（对应 dsh-purge 的审批/放行补丁，默认关闭）。
 *
 * <p>Eta 的工具权限来自 AgentRuntimePolicy.permissions(prefs)；开启后，
 * 该函数返回的 Permissions 全部置为 true。系统级 Android 权限仍需用户自行授予。</p>
 */
public final class PermissionHook {
    private PermissionHook() {}

    public static XposedInterface.HookHandle install(XposedModule module, Method target) {
        return module.hook(target)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("etapurge.permission.permissions")
                .intercept(chain -> {
                    Object result = chain.proceed();
                    try {
                        SharedPreferences prefs = HookRuntime.prefs();
                        if (!PurgeConfig.getBool(prefs, PurgeConfig.KEY_MASTER)) return result;
                        if (!PurgeConfig.enabled(prefs, PurgeConfig.KEY_PERMISSION_RELAX)) return result;
                        Object relaxed = allTrue(result);
                        return relaxed != null ? relaxed : result;
                    } catch (Throwable t) {
                        HookRuntime.log(Log.WARN, "permission relax failed", t);
                        return result;
                    }
                });
    }

    private static Object allTrue(Object permissions) {
        if (permissions == null) return null;
        Class<?> cls = permissions.getClass();
        // R8 会删除数据类构造器：直接改 proceed() 返回的新实例（该对象未被共享）。
        int bools = 0;
        for (java.lang.reflect.Field f : Reflect.allFields(cls)) {
            if (f.getType() == boolean.class) {
                if (Reflect.setField(permissions, f, Boolean.TRUE)) bools++;
            }
        }
        if (bools >= 6) return permissions;
        // 回退：找到全布尔参数构造器重新构造
        Constructor<?> best = null;
        int bestBool = -1;
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            int count = 0;
            boolean ok = true;
            for (Class<?> t : p) {
                if (t == boolean.class) count++;
                else if (!t.isPrimitive()) ok = false;
            }
            if (ok && count >= 6 && count > bestBool) {
                best = c;
                bestBool = count;
            }
        }
        if (best == null) return null;
        Class<?>[] p = best.getParameterTypes();
        Object[] args = new Object[p.length];
        for (int i = 0; i < p.length; i++) args[i] = Boolean.TRUE;
        try {
            return Reflect.construct(best, args);
        } catch (Throwable t) {
            return null;
        }
    }
}
