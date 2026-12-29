#!/bin/sh
# Emulator: otwiera rzut z przykładowym pomiarem i sprawdza, że strona się wczytała (nie czarny ekran).
adb root; sleep 3; adb wait-for-device
adb install -r app/build/outputs/apk/release/app-release.apk || exit 1
cat > s.sh <<'X'
am start -W -n pl.pacek.pomiarar/.PlanActivity --es project '{"v":3,"room":{"name":"Test","H":255,"Hlocked":true,"Hsrc":"ar","ortho":true,"pts":[{"x":0,"z":0},{"x":420,"z":0},{"x":420,"z":350},{"x":0,"z":350}],"lens":{},"src":{}},"photos":[],"elements":[{"type":"okno","surf":"w1","name":"Okno 1","note":"","x":50,"y":90,"w":120,"h":140}],"measures":[]}'
X
adb logcat -c; adb push s.sh /data/local/tmp/s.sh; adb shell sh /data/local/tmp/s.sh; sleep 25
adb exec-out screencap -p > plan.png; adb logcat -d > full.log
echo "=== LOG"; grep -iE "PacekPlan|chromium|cr_|AndroidRuntime|WebView|pacek" full.log | tail -40
echo "=== IMG"; python3 -c "import PIL" 2>/dev/null || pip install -q --break-system-packages pillow
python3 -c "
from PIL import Image; import base64,io
b=io.BytesIO(); Image.open('plan.png').convert('RGB').resize((360,800)).save(b,'JPEG',quality=60)
print('IMGB64:'+base64.b64encode(b.getvalue()).decode())"
adb shell am start -W -n pl.pacek.pomiarar/.MainActivity; sleep 6; adb exec-out screencap -p > main.png
adb logcat -d -s AndroidRuntime | grep -q "FATAL" && exit 1
adb logcat -d -s PacekPlan | grep -q PACEK_IMPORT_OK
