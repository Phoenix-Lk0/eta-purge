# Third-party notices

本模块为独立实现，运行时及构建期使用以下第三方组件：

| 组件 | 版本 | 许可 | 用途 |
| --- | --- | --- | --- |
| io.github.libxposed:api | 102.0.0 | Apache-2.0 | Xposed 模块接口（compileOnly，不打入 APK） |
| io.github.libxposed:service | 102.0.0 | Apache-2.0 | XposedService / RemotePreferences 桥（已打入 APK） |
| org.luckypray:dexkit | 2.3.1 | LGPL-3.0 / Apache-2.0 | 混淆 APK 的字符串锚点方法定位；APK 内含 libdexkit.so |
| kotlin-stdlib | 2.0.21 | Apache-2.0 | DexKit 运行时依赖 |
| com.google.flatbuffers:flatbuffers-java | 23.5.26 | Apache-2.0 | DexKit 运行时依赖 |

功能设计参考：

- dsh-purge Community（MIT，kingcharleslzy-ai/dsh-purge；原项目作者小杨 / YuJunZhiXue）。
  本模块未包含其红队模块代码、预设与技能。
- Eta（GPL-3.0，Mangi-11/Eta）。本模块不包含 Eta 代码，仅运行时 Hook。
