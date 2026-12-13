#!/bin/bash
# Eseguito dall'azione iOS di GitHub: compila l'app, la prova nel simulatore e raccoglie i risultati.
# Risultati in iOS/build: S4MeAssistant.ipa e la cartella risultati.
set -euo pipefail
cd "$(dirname "$0")"
xcodebuild -version
bash compila.sh iphoneos
bash compila.sh iphonesimulator

git clone -q --depth 1 -b test https://github.com/aandroide/addon.git build/s4me
mkdir -p build/risultati

ID=$(xcrun simctl list devices available -j | python3 -c "
import json, sys
d = json.load(sys.stdin)['devices']
v = lambda k: [int(x) for x in k.split('iOS-')[1].split('-')]
r = max((k for k in d if 'iOS-' in k and any('iPhone' in x['name'] for x in d[k])), key=v)
x = [x for x in d[r] if 'iPhone' in x['name']][0]
print(x['udid'])
print(r, x['name'], file=sys.stderr)")
xcrun simctl boot "$ID"
xcrun simctl bootstatus "$ID" -b

# i siti veri si aprono solo se il messaggio del commit contiene [siti]
if git log -1 --format=%B | grep -q '\[siti\]'; then export SITI="$(cat prova/siti.txt)"; fi
ESITO=0
python3 prova/prova.py build/iphonesimulator/S4MeAssistant.app build/s4me build/risultati 2>&1 \
  | tee build/risultati/prova.txt || ESITO=1
xcrun simctl spawn booted log show --last 15m --style compact \
  --predicate 'process == "S4MeAssistant" AND eventMessage BEGINSWITH "S4Me"' > build/risultati/registro.txt || true
tail -60 build/risultati/registro.txt
cp ~/Library/Logs/DiagnosticReports/S4MeAssistant* build/risultati/ 2>/dev/null || true
exit $ESITO
