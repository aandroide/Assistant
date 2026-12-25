package com.s4me.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.net.URI;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Carica una pagina nella WebView e attende che la challenge sia superata. */
public class Solver {
    private static final Object LOCK = new Object();
    /**
     * Attesa prima di portare davanti l'app. Sulla Fire TV Stick la verifica con l'app davanti
     * subito finisce in circa 25 s, dopo 8 s in circa 29 s, con l'app sempre dietro in circa 41 s:
     * dietro Android le da meno processore e Kodi continua a disegnare lo schermo.
     */
    private static final long SHOW_AFTER_MS = 0;
    /** Attesa ridotta sui dispositivi dove la verifica passa solo con l'app davanti */
    private static final long SHOW_FAST_MS = 0;
    /** Riuscita entro questo tempo dall'apertura: e stata l'apertura a sbloccarla */
    private static final long UNBLOCKED_MS = 6000;
    /** Verifiche con attesa ridotta, poi si riprova quella normale */
    private static final int FAST_ROUNDS = 5;
    /**
     * Senza casella da spuntare, dopo questo tempo si rinuncia, ma solo se la verifica e ferma:
     * una verifica lenta che sta ancora lavorando arriva spesso in fondo (misurate fino a 47 s).
     */
    private static final long GIVE_UP_MS = 40000;
    /**
     * Ferma: nessuna richiesta della pagina da questo tempo. Sulla Fire il calcolo di Cloudflare
     * resta senza richieste anche 30 s in verifiche che poi passano da sole (misurato dicembre 2026)
     */
    private static final long STALLED_MS = 45000;
    /** Oltre questo tempo si rinuncia comunque */
    private static final long GIVE_UP_MAX_MS = 75000;
    /** Attesa massima del proxy locale prima di caricare la prima pagina */
    private static final long PROXY_WAIT_MS = 4000;
    /** Con il cookie gia arrivato, attesa massima della pagina vera prima di rispondere */
    private static final long PAGE_GRACE_MS = 3000;
    /** Richieste in corso o in fila: finche ce ne sono l'app resta davanti */
    private static final java.util.concurrent.atomic.AtomicInteger queued =
            new java.util.concurrent.atomic.AtomicInteger();
    /** True se la schermata l'ha aperta il Solver (e quindi la rimanda dietro lui) */
    private static volatile boolean selfShown = false;
    /** Sito la cui verifica chiede di spuntare la casella ("" se nessuno): S4Me lo legge da /ping */
    public static volatile String needClick = "";
    /** Solo per le misure: attesa prima di venire davanti passata da /getSourceByPageFinished?showAfter= (-1 = normale) */
    public static volatile long testShowAfterMs = -1;
    /** App aperta da poco e non toccata quando arriva la verifica: l'ha aperta S4Me */
    private static final long OPENED_FOR_US_MS = 30000;
    /**
     * Attesa prima di venire davanti se il cookie atteso c'era gia prima di caricare la pagina:
     * di solito il sito si apre subito senza verifica (sulla Fire in circa 2 s) e l'app
     * comparirebbe e sparirebbe per niente. Se invece parte la verifica, viene davanti dopo questo tempo.
     */
    private static final long REUSE_SHOW_MS = 4000;
    /** Tempo lasciato a Kodi per mostrare l'avviso prima che l'app venga davanti */
    private static final long CLICK_NOTICE_MS = 2500;

    /** Richieste ancora da servire, compresa quella in corso. */
    /** True se la schermata e stata portata davanti da una verifica e non dall'utente. */
    public static boolean shownByVerification() {
        return selfShown;
    }

    public static int pending() {
        return queued.get();
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    public volatile boolean busy = false;

    public Solver(Context ctx) {
        this.app = ctx.getApplicationContext();
    }

    // ---------- utilita thread ----------

    private void onMain(final Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        final CountDownLatch l = new CountDownLatch(1);
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    r.run();
                } finally {
                    l.countDown();
                }
            }
        });
        try {
            l.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    /** Esegue JavaScript nella pagina. Da chiamare solo da thread non principali. */
    private String js(final String code) {
        final String[] res = new String[1];
        final CountDownLatch l = new CountDownLatch(1);
        main.post(new Runnable() {
            @Override
            public void run() {
                WebHolder.get(app).evaluateJavascript(code, new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String v) {
                        res[0] = v;
                        l.countDown();
                    }
                });
            }
        });
        try {
            l.await(8, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return decode(res[0]);
    }

    /** Titolo dalla WebView senza interrogare la pagina; se manca ancora, lo si chiede. */
    private String pageTitle() {
        String t = WebHolder.currentTitle;
        return t != null && t.length() > 0 ? t : js("document.title");
    }

    private static String decode(String v) {
        if (v == null || v.equals("null")) return "";
        try {
            Object o = new JSONTokener(v).nextValue();
            return o instanceof String ? (String) o : String.valueOf(o);
        } catch (Exception e) {
            return v;
        }
    }

    /**
     * Legge i cookie dal thread che chiama. getCookie aspetta il magazzino dei cookie della
     * WebView: fatto sul thread principale bloccava lo schermo anche per secondi.
     */
    private String cookies(final String origin) {
        long t0 = System.currentTimeMillis();
        String res;
        try {
            res = CookieManager.getInstance().getCookie(origin);
        } catch (Throwable t) {
            final String[] r = new String[1];
            onMain(new Runnable() {
                @Override
                public void run() {
                    r[0] = CookieManager.getInstance().getCookie(origin);
                }
            });
            res = r[0];
        }
        long took = System.currentTimeMillis() - t0;
        if (took > 500) WebHolder.trace("lettura cookie lenta: " + took + "ms");
        return res == null ? "" : res;
    }

    /** Quanto tempo il thread principale (quello dello schermo) impiega a rispondere. */
    private void probeMain() {
        final long t0 = System.currentTimeMillis();
        main.post(new Runnable() {
            @Override
            public void run() {
                long d = System.currentTimeMillis() - t0;
                if (d > 300) WebHolder.trace("schermo bloccato per " + d + "ms");
            }
        });
    }

    public void clearCookies() {
        onMain(new Runnable() {
            @Override
            public void run() {
                CookieManager cm = CookieManager.getInstance();
                cm.removeAllCookies(null);
                cm.flush();
                WebHolder.get(app).clearCache(true);
            }
        });
    }

    // ---------- logica principale ----------

    public JSONObject solve(final String url, long timeoutMs, final String userAgent,
                            final String waitCookie, final String headersJson,
                            final boolean clear) {
        queued.incrementAndGet();
        try {
            return solveQueued(url, timeoutMs, userAgent, waitCookie, headersJson, clear);
        } finally {
            queued.decrementAndGet();
            if (selfShown) hideLater();
        }
    }

    private JSONObject solveQueued(final String url, long timeoutMs, final String userAgent,
                                   final String waitCookie, final String headersJson,
                                   final boolean clear) {
        synchronized (LOCK) {
            busy = true;
            JSONObject out = new JSONObject();
            try {
                final String origin = origin(url);
                final int[] before = new int[1];
                // valore del cookie prima del caricamento: la cancellazione qui sotto non sempre
                // riesce, quindi conta come nuovo solo un valore diverso da questo
                final String oldValue = waitCookie != null && waitCookie.length() > 0
                        ? cookieValue(cookies(origin), waitCookie) : "";
                WebHolder.clickShown = false;
                WebHolder.traceStart = System.currentTimeMillis();
                WebHolder.trace("inizio " + url + " in fila " + queued.get());

                // la WebView si crea qui: al primo avvio il proxy locale (DNS cifrato) non e pronto subito
                onMain(new Runnable() {
                    @Override
                    public void run() {
                        WebHolder.get(app);
                    }
                });
                WebHolder.waitProxy(PROXY_WAIT_MS);

                onMain(new Runnable() {
                    @Override
                    public void run() {
                        WebView w = WebHolder.get(app);
                        WebSettings st = w.getSettings();
                        // le immagini del sito non servono e rallentano: si saltano (non quelle di Cloudflare)
                        WebHolder.skipImages = true;
                        st.setUserAgentString(userAgent != null && userAgent.length() > 0
                                ? userAgent : WebHolder.defaultUserAgent);
                        if (clear) {
                            CookieManager cm = CookieManager.getInstance();
                            cm.removeAllCookies(null);
                            cm.flush();
                            w.clearCache(true);
                        }
                        if (waitCookie != null && waitCookie.length() > 0) {
                            // Un cookie vecchio rimasto nella WebView farebbe passare per risolta una
                            // challenge ancora in corso: si elimina prima di caricare la pagina
                            CookieManager cm2 = CookieManager.getInstance();
                            String host = "";
                            try {
                                host = URI.create(url).getHost();
                            } catch (Exception ignored) {
                            }
                            String gone = waitCookie + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/";
                            cm2.setCookie(origin, gone);
                            if (host != null && host.length() > 0) {
                                cm2.setCookie(origin, gone + "; Domain=" + host);
                                cm2.setCookie(origin, gone + "; Domain=." + host);
                            }
                            cm2.flush();
                        }
                        w.setVisibility(android.view.View.VISIBLE);
                        before[0] = WebHolder.finishedCount;
                        WebHolder.loadError = "";
                        Map<String, String> h = headers(headersJson);
                        if (h.isEmpty()) w.loadUrl(url);
                        else w.loadUrl(url, h);
                    }
                });

                long start = System.currentTimeMillis();
                long end = start + timeoutMs;
                boolean solved = false;
                // gia davanti per una richiesta precedente in fila: resta aperta, niente attesa
                boolean shown = selfShown && MainActivity.visible;
                long cookieAt = 0;
                String title = "";
                boolean needCookie = waitCookie != null && waitCookie.length() > 0;
                long lastLoop = 0;
                long clickAt = 0;
                String host = "";
                try {
                    host = URI.create(url).getHost();
                } catch (Exception ignored) {
                }

                long lastClickPoll = 0;
                // quanto aspettare prima di venire davanti: ridotto se questo dispositivo ne ha bisogno
                SharedPreferences sp = app.getSharedPreferences("s4me", Context.MODE_PRIVATE);
                int fastLeft = sp.getInt("front_left", 0);
                long test = testShowAfterMs;
                long showAfter = test >= 0 ? test : fastLeft > 0 ? SHOW_FAST_MS : SHOW_AFTER_MS;
                // cookie gia presente: il sito di solito si apre subito, si aspetta prima di venire davanti
                if (test < 0 && oldValue.length() > 0) showAfter = Math.max(showAfter, REUSE_SHOW_MS);
                if (test < 0 && fastLeft > 0 && !MainActivity.visible) {
                    sp.edit().putInt("front_left", fastLeft - 1).apply();
                }
                // aperta da S4Me per questa verifica: alla fine si torna a Kodi
                if (MainActivity.visible && MainActivity.touchedAt < MainActivity.resumedAt
                        && android.os.SystemClock.elapsedRealtime() - MainActivity.resumedAt
                        < OPENED_FOR_US_MS) {
                    selfShown = true;
                    shown = true;
                }
                // momento in cui questa richiesta ha portato davanti l'app (0 = non lo ha fatto)
                long openedAt = 0;
                boolean seen = MainActivity.visible;
                while (System.currentTimeMillis() < end) {
                    Thread.sleep(300);
                    long now = System.currentTimeMillis();
                    long took = now - lastLoop;
                    if (lastLoop > 0 && took > 1300) WebHolder.trace("controllo fermo per " + took + "ms");
                    lastLoop = now;
                    probeMain();
                    if (MainActivity.visible) seen = true;
                    String value = needCookie ? cookieValue(cookies(origin), waitCookie) : "";
                    if (value.length() > 0 && !value.equals(oldValue)) {
                        // cookie nuovo: la verifica e superata, non serve aspettare tutta la pagina
                        if (cookieAt == 0) {
                            cookieAt = now;
                            WebHolder.trace("cookie " + waitCookie + " arrivato");
                            // verifica superata: la pagina del sito che segue (spesso bianca) non serve vederla
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    WebHolder.get(app).setVisibility(android.view.View.INVISIBLE);
                                }
                            });
                        }
                        title = pageTitle();
                        if (now - cookieAt >= PAGE_GRACE_MS || (onSite(origin) && !isChallenge(title))) {
                            solved = true;
                            break;
                        }
                        continue;
                    }
                    if (WebHolder.loadError.length() > 0) {
                        // il sito non si e aperto: inutile aspettare una verifica che non puo arrivare
                        WebHolder.trace("rinuncio: " + WebHolder.loadError);
                        break;
                    }
                    // senza il cookie atteso non si chiede nulla alla pagina: mentre calcola la verifica
                    // risponde dopo secondi e il controllo resterebbe fermo
                    if ((!needCookie || value.length() > 0)
                            && WebHolder.finishedCount > before[0] && onSite(origin)) {
                        // nessun cookie nuovo: vale la pagina caricata, se non e la verifica
                        title = pageTitle();
                        if (!isChallenge(title) && !isChallengePage()) {
                            solved = true;
                            break;
                        }
                    }
                    // anche con l'app gia davanti: l'avviso in Kodi serve comunque
                    boolean click = WebHolder.clickShown;
                    // senza avviso dalla pagina si chiede, ma di rado: ogni domanda ruba tempo alla verifica
                    if (!click && clickAt == 0 && !WebHolder.cfPush && now - lastClickPoll >= 2000) {
                        lastClickPoll = now;
                        click = "1".equals(js("(function(){" + WebHolder.CF_LISTENER
                                + "})();String(window.__s4meClick||0)"));
                    }
                    if (clickAt == 0 && click) {
                        // e comparsa la casella: S4Me avvisa in Kodi, poi l'app viene davanti
                        clickAt = now;
                        needClick = host == null ? "" : host;
                        WebHolder.trace("casella da spuntare");
                    }
                    if (!shown && ((clickAt > 0 && now - clickAt >= CLICK_NOTICE_MS)
                            || (clickAt == 0 && now - start >= showAfter))) {
                        boolean already = MainActivity.visible;
                        shown = show();
                        if (shown) {
                            if (!already) openedAt = now;
                            WebHolder.trace("app davanti");
                        }
                    }
                    long quiet = now - Math.max(WebHolder.lastRequestAt, start);
                    if (clickAt == 0 && ((now - start >= GIVE_UP_MS && quiet >= STALLED_MS)
                            || now - start >= GIVE_UP_MAX_MS)) {
                        WebHolder.trace("rinuncio: nessuna richiesta da " + quiet + "ms");
                        break;
                    }
                }
                needClick = "";

                if (solved && clickAt == 0 && test < 0) {
                    long doneAt = cookieAt > 0 ? cookieAt : System.currentTimeMillis();
                    if (!seen) {
                        // passata con l'app dietro: attesa normale
                        sp.edit().remove("front_left").apply();
                    } else if (openedAt > 0 && showAfter == SHOW_AFTER_MS && MainActivity.visible
                            && doneAt - openedAt <= UNBLOCKED_MS) {
                        sp.edit().putInt("front_left", FAST_ROUNDS).apply();
                    }
                }

                String html = js("document.documentElement.outerHTML");
                String finalUrl = js("location.href");
                if (finalUrl.length() == 0) finalUrl = url;
                title = js("document.title");

                String ck = cookies(origin);
                String finalOrigin = origin(finalUrl);
                if (!finalOrigin.equals(origin)) {
                    String ck2 = cookies(finalOrigin);
                    if (ck2.length() > 0) ck = ck.length() > 0 ? ck + "; " + ck2 : ck2;
                }

                final String[] ua = new String[1];
                onMain(new Runnable() {
                    @Override
                    public void run() {
                        ua[0] = WebHolder.get(app).getSettings().getUserAgentString();
                    }
                });

                onMain(new Runnable() {
                    @Override
                    public void run() {
                        WebHolder.skipImages = false;
                        // la pagina del sito non serve piu: con le sue pubblicita continuerebbe a
                        // consumare processore anche mentre si guarda un video
                        WebHolder.get(app).loadUrl("about:blank");
                    }
                });

                out.put("assistantVersion", AssistantService.VERSION);
                out.put("wvbVersion", WebHolder.webViewVersion());
                out.put("userAgent", ua[0]);
                out.put("url", finalUrl);
                out.put("title", title);
                out.put("solved", solved);
                if (!solved && WebHolder.loadError.length() > 0) out.put("loadError", WebHolder.loadError);
                out.put("blocked", !solved && isChallenge(title));
                out.put("cookiesList", ck);
                out.put("cookies", cookiesToArray(ck));
                JSONArray src = new JSONArray();
                src.put(new JSONObject().put("url", finalUrl).put("source", html));
                out.put("htmlSources", src);
                out.put("urls", new JSONArray().put(finalUrl));
            } catch (Exception e) {
                try {
                    out.put("error", String.valueOf(e));
                } catch (Exception ignored) {
                }
            } finally {
                WebHolder.trace("fine");
                WebHolder.traceStart = 0;
                busy = false;
                needClick = "";
            }
            return out;
        }
    }

    // ---------- schermata ----------

    /** Porta davanti l'app se la verifica non si supera da sola (forse chiede un clic). */
    private boolean show() {
        if (MainActivity.visible) return true;
        if (!Device.canOpenFromBackground(app)) return false;
        try {
            Intent i = new Intent(app, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            app.startActivity(i);
            selfShown = true;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Rimanda dietro l'app aperta da sola, cosi torna davanti Kodi o quello che c'era prima.
     * Se nel frattempo e arrivata un'altra richiesta resta davanti: la chiude l'ultima.
     */
    private void hideLater() {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (queued.get() > 0 || !selfShown) return;
                selfShown = false;
                MainActivity a = MainActivity.current;
                if (a != null) a.moveTaskToBack(true);
            }
        }, 1500);
    }

    // ---------- helper ----------

    private static boolean isChallenge(String title) {
        if (title == null) return true;
        String t = title.trim().toLowerCase();
        if (t.length() == 0) return true;
        return t.contains("just a moment")
                || t.contains("un momento")
                || t.contains("un attimo")
                || t.contains("attention required")
                || t.contains("checking your browser")
                || t.contains("ci siamo quasi")
                || t.contains("stiamo verificando")
                || t.contains("attendere")
                || t.contains("verifying you are human")
                || t.contains("cloudflare");
    }

    /** Controlla il contenuto: la challenge di Cloudflare e riconoscibile anche con il titolo tradotto. */
    private boolean isChallengePage() {
        String r = js("(typeof window._cf_chl_opt !== 'undefined')"
                + " || !!document.querySelector('#challenge-form,#challenge-running,#challenge-stage,"
                + "#cf-chl-widget,.cf-turnstile,#challenge-error-text')");
        return "true".equalsIgnoreCase(r);
    }

    /** True se la WebView e gia sul sito richiesto (e non sulla pagina precedente). */
    private static boolean onSite(String origin) {
        String cur = WebHolder.currentUrl;
        return cur != null && origin(cur).equalsIgnoreCase(origin);
    }

    private static String cookieValue(String ck, String name) {
        if (ck == null) return "";
        for (String part : ck.split(";")) {
            String p = part.trim();
            if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        }
        return "";
    }

    private static boolean hasCookie(String ck, String name) {
        if (ck == null) return false;
        for (String part : ck.split(";")) {
            if (part.trim().startsWith(name + "=")) return true;
        }
        return false;
    }

    private static JSONArray cookiesToArray(String ck) throws Exception {
        JSONArray arr = new JSONArray();
        for (String part : ck.split(";")) {
            int i = part.indexOf('=');
            if (i <= 0) continue;
            arr.put(new JSONObject()
                    .put("name", part.substring(0, i).trim())
                    .put("value", part.substring(i + 1).trim()));
        }
        return arr;
    }

    private static String origin(String url) {
        try {
            URI u = URI.create(url);
            String o = u.getScheme() + "://" + u.getHost();
            if (u.getPort() > 0) o += ":" + u.getPort();
            return o;
        } catch (Exception e) {
            return url;
        }
    }

    /** Accetta il formato di Alfa: [{"name":"x","value":"y"}] oppure {"x":"y"}. */
    private static Map<String, String> headers(String json) {
        Map<String, String> map = new HashMap<String, String>();
        if (json == null || json.length() == 0) return map;
        try {
            Object o = new JSONTokener(json).nextValue();
            if (o instanceof JSONArray) {
                JSONArray a = (JSONArray) o;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject h = a.getJSONObject(i);
                    put(map, h.optString("name"), h.optString("value"));
                }
            } else if (o instanceof JSONObject) {
                JSONObject h = (JSONObject) o;
                Iterator<String> it = h.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    put(map, k, h.optString(k));
                }
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    private static void put(Map<String, String> map, String k, String v) {
        if (k == null || k.length() == 0) return;
        if (k.equalsIgnoreCase("user-agent")) return;
        map.put(k, v);
    }
}
