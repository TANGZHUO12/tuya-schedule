#!/usr/bin/env bash
# 「涂鸦日程」逻辑架子启动脚本（macOS）
# 便携 JDK + Gradle 在 ~/tools，不依赖系统环境
set -e
cd "$(dirname "$0")"

export JAVA_HOME="$(ls -d "$HOME"/tools/jdk-21*/Contents/Home 2>/dev/null | head -1)"
if [ -z "$JAVA_HOME" ]; then echo "未找到 JDK，请先安装：见 README"; exit 1; fi
export PATH="$JAVA_HOME/bin:$PATH"
GRADLE="$HOME/tools/gradle-8.10.2/bin/gradle"

"$GRADLE" -q :app-cli:installDist
exec ./app-cli/build/install/app-cli/bin/app-cli "$@"
