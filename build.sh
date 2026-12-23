#!/usr/bin/env bash
# 在英文路径下构建（Android 工具链不支持中文路径），产物拷回本项目根目录
# 用法: bash build.sh [clean]
# 签名需要环境变量 DG_STORE_PASS / DG_KEY_PASS（keystore 与密码均不进入仓库）
set -e
SRC="$(cd "$(dirname "$0")" && pwd)"
BUILD="/d/dnsguard-build"
GRADLE="/d/android-build/gradle-dist/gradle-8.7/bin/gradle.bat"
GHOME="D:/android-build/gradle-home"

mkdir -p "$BUILD/app" "$BUILD/keystore"
cp -rf "$SRC/app/src" "$SRC/app/proguard-rules.pro" "$BUILD/app/"
cp -f "$SRC/app/build.gradle.kts" "$BUILD/app/"
cp -f "$SRC/build.gradle.kts" "$SRC/settings.gradle.kts" \
      "$SRC/gradle.properties" "$SRC/local.properties" "$BUILD/"
cp -f "$SRC/keystore/dnsguard.jks" "$BUILD/keystore/"

TASKS="testDebugUnitTest assembleRelease"
[ "$1" = "clean" ] && TASKS="clean $TASKS"

cd "$BUILD"
"$GRADLE" -g "$GHOME" $TASKS --no-daemon --console=plain

cp -f "$BUILD/app/build/outputs/apk/release/app-release.apk" "$SRC/DNS卫士-v1.0.0.apk"
echo "APK -> $SRC/DNS卫士-v1.0.0.apk"
