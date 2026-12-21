#!/usr/bin/env python3
"""静态检查构建出的 Eta Purge APK 结构（不依赖设备）。"""
import re
import sys
import zipfile


def main():
    if len(sys.argv) < 2:
        print("用法: python3 scripts/check-apk.py dist/etapurge-1.0.0.apk")
        return 2
    apk = sys.argv[1]
    z = zipfile.ZipFile(apk)
    names = set(z.namelist())
    errors = []

    # 1.7.5 起 staticScope=false，scope.list 已按设计移除，不再作为必需项
    required = [
        "AndroidManifest.xml",
        "resources.arsc",
        "classes.dex",
        "META-INF/xposed/module.prop",
        "META-INF/xposed/java_init.list",
        "META-INF/xposed/scope.list",
        "lib/arm64-v8a/libdexkit.so",
        "assets/webui/index.html",
        "assets/patches.json",
        "assets/default_prompt.txt",
    ]
    for r in required:
        if r not in names:
            errors.append(f"缺少 {r}")

    if "classes.dex" in names:
        dex = z.read("classes.dex")
        for needle in [
            b"Lio/github/etapurge/ModuleMain;",
            b"Lio/github/etapurge/MainActivity;",
            b"Lio/github/etapurge/hook/TargetResolver;",
            b"Lorg/luckypray/dexkit/DexKitBridge;",
            b"Lio/github/libxposed/service/XposedProvider;",
            b"Lio/github/libxposed/api/XposedModule;",
            b"etapurge.prompt.messages",
            b"etapurge.retry.complete",
            b"etapurge.compaction.compact",
            b"etapurge.permission.permissions",
            b"statusWriteError",
            b"moduleVersionSource",
        ]:
            if needle not in dex:
                errors.append(f"dex 缺少 {needle.decode()}")

    if "META-INF/xposed/java_init.list" in names:
        init = z.read("META-INF/xposed/java_init.list").decode().strip()
        if init != "io.github.etapurge.ModuleMain":
            errors.append(f"java_init.list 内容异常: {init}")

    if "META-INF/xposed/module.prop" in names:
        prop = z.read("META-INF/xposed/module.prop").decode()
        for line in ["minApiVersion=102", "targetApiVersion=102"]:
            if line not in prop:
                errors.append(f"module.prop 缺少 {line}")
        # staticScope=false + scope.list：LSPosed 会把 scope.list 当作"推荐作用域"
        # 展示，用户仍可自行调整；staticScope=true 则会锁死用户选择。
        if "staticScope=false" not in prop:
            errors.append("module.prop 不是 staticScope=false（应保留用户可调）")
        for meta in ("name", "description", "author", "version", "versionCode"):
            if not re.search(rf"(?m)^{meta}=", prop):
                errors.append(f"module.prop 缺少 {meta}=（LSPosed 列表显示不全）")

    if "META-INF/xposed/scope.list" in names:
        scope = [x.strip() for x in
                 z.read("META-INF/xposed/scope.list").decode().splitlines() if x.strip()]
        if scope != ["io.github.mangi.eta"]:
            errors.append(f"scope.list 内容异常: {scope}（推荐作用域应只有 io.github.mangi.eta）")

    # Android 11+（targetSdk 30+）硬性要求：resources.arsc 必须 STORED 未压缩，
    # 且按 4 字节对齐；否则全新安装会报 INSTALL_FAILED_INVALID_APK / -124。
    if "resources.arsc" in names:
        zi = z.getinfo("resources.arsc")
        if zi.compress_type != zipfile.ZIP_STORED:
            errors.append("resources.arsc 被压缩存储（需 ZIP_STORED），"
                          "Android 11+ 全新安装会报 -124")
        else:
            name_len = len(zi.filename.encode("utf-8"))
            data_start = zi.header_offset + 30 + name_len + len(zi.extra)
            if data_start % 4 != 0:
                errors.append(f"resources.arsc 未 4 字节对齐（偏移 {data_start}）")

    print(f"APK: {apk} ({len(names)} 个条目)")
    if errors:
        for e in errors:
            print("  [FAIL]", e)
        return 1
    print("  [OK] 结构、Xposed 元数据、关键 dex 符号全部存在（staticScope=false 已校验）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
