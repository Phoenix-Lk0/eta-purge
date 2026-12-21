package io.github.etapurge.hook;

import android.content.SharedPreferences;
import android.util.Log;

import java.lang.reflect.Method;

import io.github.etapurge.PurgeConfig;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * 上下文压缩兜底（对应 dsh-purge 的压缩保护，默认关闭，与 1.8.17 行为一致）。
 *
 * <p>挂在 AgentContextSession.compact 上：开启后压缩异常被吞掉，当前 run 继续使用未压缩上下文，
 * 不再因为一次摘要失败中断整轮对话。释放/取消语义的异常仍然透传。</p>
 */
public final class CompactionHook {
    private CompactionHook() {}

    public static XposedInterface.HookHandle install(XposedModule module, Method target) {
        return module.hook(target)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("etapurge.compaction.compact")
                .intercept(chain -> {
                    try {
                        return chain.proceed();
                    } catch (Exception failure) {
                        if (!shouldGuard(failure)) throw failure;
                        HookRuntime.log(Log.WARN, "compaction guarded: "
                                + failure.getClass().getSimpleName(), null);
                        return null; // void 方法：吞掉失败，上下文保持原样
                    }
                });
    }

    private static boolean shouldGuard(Throwable failure) {
        SharedPreferences prefs = HookRuntime.prefs();
        if (!PurgeConfig.getBool(prefs, PurgeConfig.KEY_MASTER)) return false;
        if (!PurgeConfig.enabled(prefs, PurgeConfig.KEY_COMPACTION_GUARD)) return false;
        if (Thread.currentThread().isInterrupted()) return false;
        String cls = failure.getClass().getName().toLowerCase();
        String msg = failure.getMessage() == null ? "" : failure.getMessage().toLowerCase();
        if (cls.contains("cancel") || msg.contains("cancel") || msg.contains("取消")) return false;
        return true;
    }
}
