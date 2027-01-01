#!/bin/bash
# starts a virtual phone: phone.sh ANDROID_API RESULT_FOLDER PYTHON_FOLDER [PHONE]
export ANDROID_AVD_HOME=$HOME/.android/avd; mkdir -p $ANDROID_AVD_HOME $2
export PATH=$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
echo "$ANDROID_HOME/platform-tools" >> "$GITHUB_PATH"
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules >/dev/null; sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
IMG="system-images;android-$1;google_apis;x86_64"
(yes || true) | sdkmanager --install platform-tools emulator "$IMG" > $2/sdk.txt 2>&1
echo no | avdmanager create avd -n t -k "$IMG" -d ${4:-pixel_6} >> $2/sdk.txt 2>&1
nohup emulator -avd t -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -memory 4096 -cores 4 -packet-streamer-endpoint default > $2/emulator.txt 2>&1 &
python3 -m venv $3 && $3/bin/pip -q install bumble grpcio protobuf websockets pillow
timeout 240 adb wait-for-device || { echo 'the virtual phone did not start' > $2/log.txt; exit 0; }
for i in $(seq 1 80); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done; echo "phone started after $((i*3)) s"; sleep 12
