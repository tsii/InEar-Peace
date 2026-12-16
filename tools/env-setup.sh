#!/bin/bash
set -o pipefail
cd /home/dev/Klangraum-Legacy/klangraum-sued || exit 1
export ANDROID_HOME=/home/dev/Android/Sdk
mkdir -p /home/dev/tools
if [ ! -x /home/dev/tools/gradle-8.11.1/bin/gradle ]; then
  echo "[env] downloading gradle 8.11.1"
  curl -sSLo /tmp/gradle-8.11.1-bin.zip https://services.gradle.org/distributions/gradle-8.11.1-bin.zip || exit 2
  unzip -qo /tmp/gradle-8.11.1-bin.zip -d /home/dev/tools || exit 2
fi
GRADLE=/home/dev/tools/gradle-8.11.1/bin/gradle
echo "[env] gradle ready"
if [ ! -d .git ]; then
  git init -q -b main
  git add -A
  git -c user.name="Klangraum Sued Orchestrator" -c user.email="orchestrator@klangraum.sued.local" commit -qm "Skeleton: Gradle 8.11.1, AGP 8.9.2, Kotlin/Compose 2.1.20, BOM 2025.05.01, minSdk 31, target/compile 35"
  echo "[env] git baseline committed"
fi
$GRADLE wrapper --gradle-version 8.11.1 --no-daemon -q || exit 3
echo "[env] wrapper created"
./gradlew :app:assembleDebug --no-daemon 2>&1 | tail -15
RC=$?
echo "[env] assembleDebug rc=$RC"
find app/build/outputs -name '*.apk' -exec sha256sum {} \; 2>/dev/null
ARCH=$(ls /home/dev/Android/Sdk/system-images/android-35/google_apis/ | head -1)
echo "[env] sysimage arch: $ARCH"
echo no | /home/dev/Android/Sdk/cmdline-tools/latest/bin/avdmanager create avd -n klangraum-sued -k "system-images;android-35;google_apis;$ARCH" -d pixel_7 --force 2>&1 | tail -2
echo "[env] ENV SETUP COMPLETE"
