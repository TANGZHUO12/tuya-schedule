#!/usr/bin/env bash
# USB 真机一键安装：构建 APK → adb 安装 → 启动
# 用法：./install.sh          （手机需已插 USB 并开启 USB 调试）
set -e
cd "$(dirname "$0")"

export JAVA_HOME="$(ls -d "$HOME"/tools/jdk-21*/Contents/Home 2>/dev/null | head -1)"
export PATH="$JAVA_HOME/bin:$PATH"
GRADLE="$HOME/tools/gradle-8.10.2/bin/gradle"
ADB="$HOME/Library/Android/sdk/platform-tools/adb"

echo "== 1/3 编译 APK =="
"$GRADLE" -q :app-android:assembleDebug

echo "== 2/3 检查设备 =="
"$ADB" devices | grep -q "device$" || {
  echo "没看到手机：① 插好 USB ② 手机开启 USB 调试 ③ 弹出的\"允许USB调试\"点允许"
  "$ADB" devices
  exit 1
}

echo "== 3/3 安装并启动 =="
"$ADB" install -r app-android/build/outputs/apk/debug/app-android-debug.apk
"$ADB" shell am force-stop com.tuya.schedule
"$ADB" shell am start -n com.tuya.schedule/.MainActivity
echo "已启动。看手机屏幕。"
