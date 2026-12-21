package io.github.etapurge.hook;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.util.Log;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * 通过框架级 Hook 取得宿主 Context，作为 ActivityThread 隐藏 API 被限制时的兜底，
 * 用于广播状态与写诊断文件（Hook 安装本身不依赖 Context）。
 */
public final class ContextHooks {
    private ContextHooks() {}

    public static void install(XposedModule module) {
        installApplicationAttach(module);
        installApplicationCreate(module);
        installActivityResume(module);
    }

    private static void installApplicationCreate(XposedModule module) {
        try {
            Method onCreate = Application.class.getDeclaredMethod("onCreate");
            module.hook(onCreate)
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("etapurge.context.app-create")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self instanceof Context) {
                                HookRuntime.adoptContext((Context) self, "application-onCreate");
                            }
                        } catch (Throwable t) {
                            HookRuntime.log(Log.WARN, "context adopt (onCreate) failed", t);
                        }
                        return result;
                    });
            HookRuntime.recordHook("context.app-create", "core", "Application.onCreate 上下文捕获",
                    HookRuntime.STATE_INSTALLED, null);
        } catch (Throwable t) {
            HookRuntime.recordHook("context.app-create", "core", "Application.onCreate 上下文捕获",
                    HookRuntime.STATE_FAILED, t.getClass().getSimpleName());
        }
    }

    private static void installApplicationAttach(XposedModule module) {
        try {
            Method attach = Application.class.getDeclaredMethod("attach", Context.class);
            module.hook(attach)
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("etapurge.context.app-attach")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self instanceof Context) {
                                HookRuntime.adoptContext((Context) self, "application-attach");
                            }
                        } catch (Throwable t) {
                            HookRuntime.log(Log.WARN, "context adopt (attach) failed", t);
                        }
                        return result;
                    });
            HookRuntime.recordHook("context.app-attach", "core", "Application.attach 上下文捕获",
                    HookRuntime.STATE_INSTALLED, null);
        } catch (Throwable t) {
            HookRuntime.recordHook("context.app-attach", "core", "Application.attach 上下文捕获",
                    HookRuntime.STATE_FAILED, t.getClass().getSimpleName());
        }
    }

    private static void installActivityResume(XposedModule module) {
        try {
            Method onResume = Activity.class.getDeclaredMethod("onResume");
            module.hook(onResume)
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("etapurge.context.activity-resume")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self instanceof Context) {
                                HookContextOnce.ADOPTED.compareAndSet(false, true);
                                HookRuntime.adoptContext((Context) self, "activity-resume");
                            }
                        } catch (Throwable t) {
                            HookRuntime.log(Log.WARN, "context adopt (resume) failed", t);
                        }
                        return result;
                    });
            HookRuntime.recordHook("context.activity-resume", "core", "Activity.onResume 上下文捕获",
                    HookRuntime.STATE_INSTALLED, null);
        } catch (Throwable t) {
            HookRuntime.recordHook("context.activity-resume", "core", "Activity.onResume 上下文捕获",
                    HookRuntime.STATE_FAILED, t.getClass().getSimpleName());
        }
    }

    private static final class HookContextOnce {
        static final java.util.concurrent.atomic.AtomicBoolean ADOPTED =
                new java.util.concurrent.atomic.AtomicBoolean(false);
    }
}
