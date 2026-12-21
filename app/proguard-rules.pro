# 模块入口通过 META-INF/xposed/java_init.list 按类名加载
-keep class io.github.etapurge.ModuleMain { public <init>(); }
-keep class io.github.etapurge.PurgeApp { public <init>(); }
-keep class io.github.etapurge.MainActivity { public <init>(); }
-keep class io.github.etapurge.InstallResultReceiver { public <init>(); }
-keep class io.github.libxposed.service.XposedProvider { *; }
-dontwarn org.luckypray.dexkit.**
-dontwarn kotlin.**
