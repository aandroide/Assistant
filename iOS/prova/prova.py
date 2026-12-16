# Prova nel simulatore: un finto sito locale mette un cookie protetto (HttpOnly) dopo una finta attesa,
# poi il codice vero di S4Me (core/s4me_assistant.py) lo chiede all'app. Nessun sito reale.
# uso: python3 prova.py <app simulatore> <cartella di s4me> <cartella dei risultati>
import base64
import importlib
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
import types
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest.mock import MagicMock

APP, S4ME, OUT = [os.path.abspath(a) for a in sys.argv[1:4]]
BUNDLE = "com.s4me.assistant"
SITO = "127.0.0.1:9000"
BASE = "http://127.0.0.1:8787"
DATI = tempfile.mkdtemp()
valori = []
esiti = []


class Sito(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        if self.path == "/passa":
            valori.append("prova%d" % (len(valori) + 1))
            self.send_header("Set-Cookie", "cf_clearance=%s; Path=/; HttpOnly; Max-Age=3600" % valori[-1])
            pagina = "<title>Sito</title><script>location.replace('/fine')</script>"
        elif self.path == "/fine":
            pagina = "<title>Sito di prova</title><h1>Sito di prova aperto</h1><p>Visibile alla pagina: " \
                     "<b id=c></b></p><script>c.textContent=document.cookie||'nessun cookie'</script>"
        else:
            pagina = "<title>Just a moment...</title><h1>Finta verifica</h1>" \
                     "<script>setTimeout(function(){location.href='/passa'},2000)</script>"
        self.end_headers()
        self.wfile.write(("<!doctype html><meta name=viewport content='width=device-width'>" + pagina).encode())

    def log_message(self, *a):
        pass


def simctl(*a, **k):
    return subprocess.run(["xcrun", "simctl"] + list(a), check=k.get("check", True), text=True,
                          capture_output=True, timeout=300).stdout


def foto(nome):
    simctl("io", "booted", "screenshot", os.path.join(OUT, nome + ".png"), check=False)


def chiedi(percorso, attesa=60):
    return json.loads(urllib.request.urlopen(BASE + percorso, timeout=attesa).read().decode("utf-8"))


def richiesta():
    q = lambda t: urllib.parse.quote(base64.b64encode(t.encode()).decode(), safe="")
    u = "http://" + SITO
    return "/getSourceByPageFinished?url=%s&time=30000&returnWhenCookieNameFound=%s" % (q(u), q(u + "|cf_clearance"))


def controlla(nome, ok, dettaglio=""):
    esiti.append(bool(ok))
    print("%s  %s %s" % ("OK  " if ok else "ERRORE", nome, dettaglio), flush=True)


def ping(secondi):
    fine = time.time() + secondi
    while time.time() < fine:
        try:
            return chiedi("/ping", 3)
        except Exception:
            time.sleep(1)
    return None


def carica_s4me():
    """Importa il modulo vero di S4Me, con il minimo di Kodi che gli serve."""
    impostazioni = {"s4me_enabled": True, "s4me_remote_ip": "127.0.0.1:8787"}
    config = types.ModuleType("platformcode.config")
    config.get_setting = lambda n, *a, **k: impostazioni.get(n, k.get("default", a[0] if a else None))
    config.set_setting = lambda n, v, *a, **k: impostazioni.__setitem__(n, v)
    config.get_data_path = lambda: DATI
    config.get_localized_string = str
    logger = types.ModuleType("platformcode.logger")
    for n in ("info", "debug", "error", "log"):
        setattr(logger, n, lambda *a, **k: print("      [s4me]", *a, flush=True))
    pc = types.ModuleType("platformcode")
    pc.config, pc.logger, pc.__path__ = config, logger, []
    sys.modules.update({"platformcode": pc, "platformcode.config": config, "platformcode.logger": logger})
    sys.path[:0] = [S4ME, os.path.join(S4ME, "lib")]
    core = types.ModuleType("core")
    core.__path__ = [os.path.join(S4ME, "core")]
    sys.modules["core"] = core
    sys.modules["core.httptools"] = MagicMock()  # la cartella dei cookie basta, qui non si naviga
    m = importlib.import_module("core.s4me_assistant")
    codifica = m._b64q
    m._b64q = lambda t: codifica(t.replace("https://", "http://"))  # il finto sito non ha https
    return m


os.makedirs(OUT, exist_ok=True)
threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", 9000), Sito).serve_forever, daemon=True).start()
simctl("install", "booted", APP)

print("1. Avvio")
simctl("launch", "booted", BUNDLE, "-senzaNotifiche", "1")
p = ping(60)
controlla("l'app risponde", p, p)
time.sleep(3)
foto("1_avvio")

print("2. Richiesta dal codice di S4Me, app aperta")
s4me = carica_s4me()
controlla("S4Me la vede collegata", s4me._raw_test_connection()[0], s4me._raw_test_connection()[1])
controlla("nessun aggiornamento proposto", not (p or {}).get("versionCode")
          and not s4me._version_code((p or {}).get("assistantVersion", "")))
risolto = s4me._resolve_with_app(SITO)
testo = ""
for radice, _, file in os.walk(DATI):
    for f in file:
        testo += open(os.path.join(radice, f), encoding="utf-8").read()
controlla("S4Me risolve il sito", risolto)
controlla("il cookie protetto e salvato in S4Me", valori and "cf_clearance\t" + valori[-1] in testo)
controlla("l'identita del browser e salvata", "iPhone" in testo and "AppleWebKit" in testo)
foto("2_richiesta_da_kodi")

print("3. Verifica avviata dall'utente, poi passaggio a un'altra app")
simctl("terminate", "booted", BUNDLE, check=False)
prima = len(valori)
simctl("launch", "booted", BUNDLE, "-senzaNotifiche", "1", "-verifica", "http://" + SITO)
fine = time.time() + 40
while len(valori) == prima and time.time() < fine:
    time.sleep(0.5)
time.sleep(5)
foto("3_verificato")
uscita = time.time()
simctl("launch", "booted", "com.apple.Preferences")
print("      passaggio all'altra app in %.1f s" % (time.time() - uscita), flush=True)
try:
    stato = None
    while stato is None or stato.get("active"):
        try:
            stato = chiedi("/ping", 3)
        except Exception as e:
            print("      dopo %.1f s: %s" % (time.time() - uscita, e), flush=True)
            if time.time() - uscita > 40:
                raise
        if time.time() - uscita > 60:
            raise Exception("l'app risulta ancora in primo piano dopo 60 s")
        time.sleep(0.5)
    r = chiedi(richiesta(), 10)
    print("      cookie ricevuti dopo %.1f s" % (time.time() - uscita), flush=True)
    c = {x["name"]: x["value"] for x in r.get("cookies", [])}
    controlla("in secondo piano", stato.get("active") is False, stato)
    controlla("consegna il cookie gia pronto", valori and c.get("cf_clearance") == valori[-1]
              and len(valori) == prima + 1, r.get("error", ""))
    ultimo = time.time()
    while time.time() - ultimo < 12 and time.time() - uscita < 90:
        try:
            chiedi("/ping", 2)
            ultimo = time.time()
        except Exception:
            pass
        time.sleep(1)
    print("      ultima risposta %.1f s dopo l'uscita" % (ultimo - uscita), flush=True)
except Exception as e:
    controlla("risponde in secondo piano", False, e)
foto("4_altra_app")

print("4. Ritorno nell'app")
simctl("launch", "booted", BUNDLE, "-senzaNotifiche", "1")
time.sleep(3)
controlla("il server riparte", ping(20))
controlla("pulizia dei cookie", chiedi("/clearCookies").get("ok"))
foto("5_ritorno")

print("5. Proxy IPv4, con una pagina https vera senza verifica")
q = urllib.parse.quote(base64.b64encode(b"https://example.com").decode(), safe="")
r = chiedi("/getSourceByPageFinished?time=30000&url=" + q, 60)
controlla("example.com si apre", r.get("title") == "Example Domain", r.get("error", r.get("title")))
foto("6_https")

if os.environ.get("SITI"):
    # Pagine vere, aperte una volta e senza toccare nulla: si guarda solo se l'app riconosce la verifica.
    # A superarla deve essere una persona, quindi qui non conta come prova riuscita o fallita.
    print("6. Siti veri, solo riconoscimento")
    for sito in os.environ["SITI"].split():
        q = urllib.parse.quote(base64.b64encode(("https://%s" % sito).encode()).decode(), safe="")
        n = urllib.parse.quote(base64.b64encode(("https://%s|cf_clearance" % sito).encode()).decode(), safe="")
        esito = {}
        t = threading.Thread(target=lambda: esito.update(chiedi(
            "/getSourceByPageFinished?time=30000&url=%s&returnWhenCookieNameFound=%s" % (q, n), 60)))
        t.start()
        tocco = ""
        for _ in range(14):
            time.sleep(2)
            tocco = tocco or ping(3).get("needClick", "")
        foto("7_" + sito)
        t.join(60)
        print("      %s: superata=%s titolo=%r aspetta un tocco=%s cookie=%s errore=%s" % (
            sito, esito.get("solved"), esito.get("title"), bool(tocco),
            [c["name"] for c in esito.get("cookies", [])], esito.get("error", "")), flush=True)

print("Riusciti %d su %d" % (sum(esiti), len(esiti)))
sys.exit(0 if all(esiti) else 1)
