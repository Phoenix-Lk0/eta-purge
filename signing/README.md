# 签名与构建

## 为什么仓库里没有密钥

本仓库**不包含任何签名密钥**。`signing/` 已加入 `.gitignore`，并且从提交历史中清除过。

原因：这个模块带自更新功能。谁拿到 `.keystore`，谁就能签出「版本号更高、签名合法」的 APK，
让所有已装用户通过自更新装上他改过的包。密钥只保留在维护者本机。

## 自己构建

需要一个你自己的密钥。没有就用 `keytool` 生成一个（别提交上去）：

```sh
keytool -genkeypair \
  -keystore my-release.keystore \
  -alias mykey \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass <STORE_PASS> -keypass <KEY_PASS> \
  -dname "CN=Eta Purge, O=Local, C=CN"
```

### 方式一：脚本构建（无需 Gradle）

```sh
cd eta-purge

export ANDROID_JAR=/path/to/android-35/android.jar
export R8_JAR=/path/to/build-tools/35.0.0/lib/d8.jar
export FRAMEWORK_RES=/path/to/framework-res.apk
export AAPT2_BIN=/path/to/aapt2

export VERSION_CODE=33
export VERSION_NAME=1.7.8

export KEYSTORE=/path/to/my-release.keystore
export KS_ALIAS=mykey
export KS_PASS=<STORE_PASS>

./scripts/build-local.sh
```

产物：`dist/etapurge-<版本>.apk`

> `aapt2` 必须足够新。Debian 打包的 2.19 读不了 Android 17（API 37）的资源表，
> 会报 `RES_TABLE_TYPE_TYPE entry offsets overlap`。用 Android SDK build-tools 里
> 对应版本的 aapt2（aarch64 机器可从 Termux 的 `aapt2` 包取）。

### 方式二：Gradle（Android SDK 35 + JDK 17）

```sh
export ETAPURGE_KEYSTORE=/path/to/my-release.keystore
export ETAPURGE_STORE_PASSWORD=<STORE_PASS>
export ETAPURGE_KEY_ALIAS=mykey
export ETAPURGE_KEY_PASSWORD=<KEY_PASS>

./gradlew :app:assembleRelease
```

未设置 `ETAPURGE_KEYSTORE` 时会产出未签名 APK。

## 版本号

两处必须一致：

- `app/build.gradle.kts` -> `versionCode` / `versionName`
- `app/src/main/java/io/github/etapurge/PurgeConfig.java` -> `MODULE_VERSION_CODE` / `MODULE_VERSION_NAME`

脚本构建可用 `VERSION_CODE` / `VERSION_NAME` 环境变量覆盖。

## 校验产物

```sh
python3 scripts/check-apk.py dist/etapurge-<版本>.apk
apksigner verify --print-certs dist/etapurge-<版本>.apk
```

## 官方包签名

官方发布的 APK 由维护者私钥签名，证书 SHA-256：

```
54:3E:7A:4B:A8:8F:3B:F1:53:94:EB:58:59:CC:A6:28:F7:C1:5C:B1:A7:58:58:FF:69:37:C3:62:4A:15:A7:C6
```

你自己的构建签名必然不同，**无法覆盖安装官方包**，需要先卸载。
同理，官方包也无法覆盖你的构建。
