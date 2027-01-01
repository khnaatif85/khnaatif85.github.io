#!/bin/bash
# Starts a virtual Android phone, installs the app and takes pictures of it.
R=$PWD/try-result; mkdir -p $R; exec > >(tee $R/log.txt) 2>&1
export PATH=$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules >/dev/null
sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm; ls -l /dev/kvm
IMG='system-images;android-35;google_apis;x86_64'
yes | sdkmanager --install 'platform-tools' 'emulator' "$IMG" >/dev/null 2>&1; echo "image: $?"
echo no | avdmanager create avd -n t -k "$IMG" -d pixel_6 >/dev/null 2>&1; avdmanager list avd | grep Name
emulator -avd t -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -memory 4096 -cores 4 >$R/emulator.txt 2>&1 &
timeout 300 adb wait-for-device; for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done; echo "started after $((i*3)) s"; sleep 15
shot(){ adb exec-out screencap -p > $R/$1.png; echo "picture $1: $(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -d '\r' | sed 's/^ *//')"; }
adb shell dumpsys package com.android.chrome | grep -m1 versionName; adb shell wm size
adb shell "echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line"; adb shell am set-debug-app --persistent com.android.chrome
adb install try/Inower.apk; adb shell pm list packages | grep inower
adb shell am start -W -n com.inower.lfp/.LauncherActivity; sleep 2; shot 1-opening; sleep 14; shot 2-chooser
W=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); X=${W%x*}; Y=${W#*x}
adb shell input tap $((X/2)) $((Y*36/100)); sleep 4; shot 3-after-choice
adb shell input tap $((X*85/100)) $((Y*7/100)); sleep 6; shot 4-connect
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell cmd uimode night yes; sleep 2; adb shell am force-stop com.inower.lfp; adb shell am start -W -n com.inower.lfp/.LauncherActivity; sleep 12; shot 5-dark
adb shell cmd uimode night no; adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell input swipe $((X/2)) $((Y*85/100)) $((X/2)) $((Y*20/100)) 300; sleep 4; shot 6-app-list
echo "--- does Android trust the website and the app together?"; adb shell pm verify-app-links --re-verify com.inower.lfp; sleep 20; adb shell pm get-app-links com.inower.lfp
adb logcat -d | grep -iE "AndroidRuntime|FATAL|inower|OriginVerifier|digital_asset|TrustedWeb" | tail -40 > $R/logcat.txt; adb emu kill || true
