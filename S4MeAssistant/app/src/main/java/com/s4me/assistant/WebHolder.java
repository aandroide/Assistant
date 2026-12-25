package com.s4me.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.os.Build;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

/**
 * Tiene una sola WebView per tutta l'app. Quando l'Activity e' visibile la
 * WebView viene agganciata allo schermo, cosi la challenge Cloudflare e'
 * visibile e si puo toccare (Turnstile). Quando l'Activity e' chiusa la
 * WebView resta viva ma staccata.
 */
public class WebHolder {
    private static WebView webView;
    private static MutableContextWrapper wrapper;

    public static volatile int finishedCount = 0;
    public static volatile String currentUrl = "";
    /** Titolo della pagina, avvisato dalla WebView: leggerlo non disturba la pagina. */
    public static volatile String currentTitle = "";
    public static volatile String defaultUserAgent = "";

    public static volatile boolean ipv4Only = false;
    /** Aperto quando la WebView passa davvero dal proxy locale (l'attivazione non e immediata) */
    private static final java.util.concurrent.CountDownLatch proxyReady =
            new java.util.concurrent.CountDownLatch(1);

    /**
     * Aspetta che il proxy locale sia attivo. Senza, la prima pagina dopo l'avvio userebbe il DNS
     * del dispositivo e un sito bloccato dal provider darebbe errore. Non dal thread principale.
     */
    public static void waitProxy(long maxMs) {
        long t0 = System.currentTimeMillis();
        try {
            if (!proxyReady.await(maxMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                trace("proxy non ancora attivo dopo " + maxMs + "ms");
                return;
            }
        } catch (InterruptedException ignored) {
            return;
        }
        long took = System.currentTimeMillis() - t0;
        if (took > 5) trace("proxy attivo dopo " + took + "ms");
    }

    /** Errore di rete o di certificato della pagina principale ("" se nessuno) */
    public static volatile String loadError = "";
    /** Sito dell'ultima pagina principale richiesta */
    private static volatile String mainHost = "";

    /** Durante una risoluzione le immagini del sito non si scaricano (la verifica non le usa). */
    public static volatile boolean skipImages = false;

    /** Registro dei tempi di una risoluzione (adb logcat -s S4MeTime): 0 = nessuna in corso */
    public static volatile long traceStart = 0;
    /** Ultima richiesta della pagina: dice se la verifica sta ancora lavorando */
    public static volatile long lastRequestAt = 0;

    public static void trace(String what) {
        long s = traceStart;
        if (s == 0) return;
        android.util.Log.i("S4MeTime", "+" + (System.currentTimeMillis() - s) + "ms " + what);
    }

    /** Ultima dimensione del riquadro sullo schermo: la pagina la tiene anche quando l'app e dietro */
    private static int lastW = 0, lastH = 0;

    /**
     * Da staccata la WebView non ha dimensioni: la pagina si disporrebbe in un riquadro vuoto e
     * all'apertura dell'app dovrebbe ridisporsi tutta (lo scatto della verifica). Qui le si da
     * la stessa dimensione del riquadro dell'app.
     */
    private static void keepSize() {
        if (webView == null || webView.getParent() != null) return;
        int w = lastW, h = lastH;
        if (w <= 0 || h <= 0) {
            android.util.DisplayMetrics dm = wrapper.getResources().getDisplayMetrics();
            w = Math.max(320, (int) (dm.widthPixels * 0.45f));
            h = Math.max(320, (int) (dm.heightPixels * 0.85f));
        }
        if (webView.getWidth() == w && webView.getHeight() == h) return;
        webView.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY));
        webView.layout(0, 0, w, h);
    }

    /**
     * Ascolta i messaggi che la verifica di Cloudflare manda alla pagina. "interactiveBegin"
     * vuol dire che e comparsa la casella da spuntare (lo stesso segnale che Cloudflare
     * documenta per i siti come before-interactive-callback). Solo lettura: non tocca la verifica.
     */
    static final String CF_LISTENER = "(function(){if(window!==window.top||window.__s4meCfOn)return;"
            + "window.__s4meCfOn=1;window.__s4meClick=0;"
            + "window.addEventListener('message',function(e){try{"
            + "if(e.origin!=='https://challenges.cloudflare.com')return;"
            + "var d=e.data;if(typeof d==='string')d=JSON.parse(d);"
            + "if(!d||d.source!=='cloudflare-challenge')return;"
            + "if(d.event==='interactiveBegin'){window.__s4meClick=1;"
            + "if(window.S4meCf)S4meCf.postMessage('click');}"
            + "else if(d.event==='interactiveEnd'){window.__s4meClick=0;"
            + "if(window.S4meCf)S4meCf.postMessage('noclick');}"
            + "}catch(x){}},true);})();";

    /** Messo a true dalla pagina quando compare la casella (senza dover interrogare la pagina) */
    public static volatile boolean clickShown = false;
    /** True se la pagina sa avvisare da sola: allora non serve chiederglielo di continuo */
    public static volatile boolean cfPush = false;

    /** La WebView in uso (null se non ancora creata) */
    public static WebView view() {
        return webView;
    }

    private static void addCfListener(WebView w) {
        try {
            boolean msg = false;
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.addWebMessageListener(w, "S4meCf", java.util.Collections.singleton("*"),
                        new WebViewCompat.WebMessageListener() {
                            @Override
                            public void onPostMessage(WebView view, androidx.webkit.WebMessageCompat message,
                                                      android.net.Uri sourceOrigin, boolean isMainFrame,
                                                      androidx.webkit.JavaScriptReplyProxy replyProxy) {
                                if (!isMainFrame || message == null) return;
                                clickShown = "click".equals(message.getData());
                            }
                        });
                msg = true;
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(w, CF_LISTENER,
                        java.util.Collections.singleton("*"));
                // la pagina avvisa da sola solo se ha sia lo script sia il canale per i messaggi
                cfPush = msg;
            }
        } catch (Throwable t) {
            android.util.Log.e("S4MeWeb", "listener verifica: " + t);
        }
    }

    /** Ultime due parti del nome (toonitalia.xyz da www.toonitalia.xyz) */
    private static String base(String host) {
        if (host == null) return "";
        String h = host.toLowerCase();
        int last = h.lastIndexOf('.');
        if (last <= 0) return h;
        int prev = h.lastIndexOf('.', last - 1);
        return prev < 0 ? h : h.substring(prev + 1);
    }

    /**
     * Durante una risoluzione: pubblicita e tracciamenti di altri siti non servono e rubano
     * processore alla verifica. Passano sempre la pagina, il sito stesso e tutto Cloudflare.
     */
    private static boolean isThirdParty(WebResourceRequest r) {
        if (r == null || r.isForMainFrame()) return false;
        String host = r.getUrl().getHost();
        if (host == null) return false;
        host = host.toLowerCase();
        if (host.endsWith("cloudflare.com") || host.endsWith("cloudflareinsights.com")) return false;
        String page = "";
        try {
            page = android.net.Uri.parse(currentUrl).getHost();
        } catch (Exception ignored) {
        }
        return page != null && page.length() > 0 && !base(host).equals(base(page));
    }

    private static boolean isSiteImage(WebResourceRequest r) {
        if (r == null || r.isForMainFrame()) return false;
        android.net.Uri u = r.getUrl();
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase();
        String path = u.getPath() == null ? "" : u.getPath().toLowerCase();
        // tutto cio che serve alla verifica passa sempre
        if (host.endsWith("cloudflare.com") || path.contains("/cdn-cgi/")) return false;
        String accept = r.getRequestHeaders() == null ? null : r.getRequestHeaders().get("Accept");
        if (accept != null && accept.startsWith("image/")) return true;
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png")
                || path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".avif");
    }

    /** Fa passare tutto il traffico della WebView dal proxy locale che usa solo IPv4. */
    private static void forceIpv4() {
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) || !Ipv4Proxy.start()) {
                // niente proxy su questo dispositivo: nessuno deve aspettarlo
                proxyReady.countDown();
                return;
            }
            ProxyConfig cfg = new ProxyConfig.Builder()
                    .addProxyRule("127.0.0.1:" + Ipv4Proxy.port())
                    .build();
            ProxyController.getInstance().setProxyOverride(cfg, new java.util.concurrent.Executor() {
                @Override
                public void execute(Runnable r) {
                    r.run();
                }
            }, new Runnable() {
                @Override
                public void run() {
                    ipv4Only = true;
                    proxyReady.countDown();
                }
            });
        } catch (Throwable t) {
            android.util.Log.e("S4MeWeb", "proxy IPv4: " + t);
            proxyReady.countDown();
        }
    }

    public static synchronized WebView get(Context ctx) {
        if (webView == null) {
            forceIpv4();
            wrapper = new MutableContextWrapper(ctx.getApplicationContext());
            webView = new WebView(wrapper);
            // nero come il riquadro: prima che la pagina si disegni non compare il bianco
            webView.setBackgroundColor(android.graphics.Color.BLACK);

            WebSettings s = webView.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setLoadsImagesAutomatically(true);
            s.setJavaScriptCanOpenWindowsAutomatically(false);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
            s.setMediaPlaybackRequiresUserGesture(true);
            defaultUserAgent = s.getUserAgentString();

            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(webView, true);

            webView.setWebViewClient(new WebViewClient() {
                /** Solo http e https: link come tg:, intent: o market: farebbero comparire "pagina non disponibile". */
                private boolean isWeb(String url) {
                    if (url == null) return true;
                    String u = url.trim().toLowerCase();
                    return u.startsWith("http://") || u.startsWith("https://")
                            || u.startsWith("about:") || u.startsWith("data:")
                            || u.startsWith("blob:") || u.startsWith("javascript:");
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                    return !isWeb(request.getUrl().toString());
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView v, String url) {
                    return !isWeb(url);
                }

                @Override
                public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                    lastRequestAt = System.currentTimeMillis();
                    if (request != null && request.isForMainFrame()) mainHost = request.getUrl().getHost();
                    if (traceStart != 0 && request != null) {
                        android.net.Uri u = request.getUrl();
                        String p = u.getPath() == null ? "" : u.getPath();
                        if (p.length() > 60) p = p.substring(0, 60) + "...";
                        trace("req " + (request.isForMainFrame() ? "PAGINA " : "") + u.getHost() + p);
                    }
                    if (skipImages && isThirdParty(request)) {
                        return new WebResourceResponse("text/plain", null, 204, "No Content",
                                null, new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    if (skipImages && isSiteImage(request)) {
                        return new WebResourceResponse("image/gif", null, 204, "No Content",
                                null, new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    return null;
                }

                @Override
                public void onReceivedError(WebView v, WebResourceRequest request,
                                            android.webkit.WebResourceError error) {
                    if (request == null || !request.isForMainFrame()) return;
                    loadError = "errore " + error.getErrorCode() + " " + error.getDescription();
                    trace("pagina non caricata: " + loadError);
                }

                /** Certificato non valido: la pagina non si apre, come senza questo metodo. */
                @Override
                public void onReceivedSslError(WebView v, android.webkit.SslErrorHandler handler,
                                               android.net.http.SslError error) {
                    handler.cancel();
                    String bad = error == null ? null : error.getUrl();
                    // solo la pagina principale: un certificato sbagliato di una risorsa non conta
                    if (bad == null || !base(android.net.Uri.parse(bad).getHost()).equals(base(mainHost))) return;
                    loadError = "certificato non valido";
                    trace("pagina non caricata: " + loadError);
                }

                @Override
                public void onPageStarted(WebView v, String url, Bitmap favicon) {
                    trace("pagina iniziata " + url);
                    currentUrl = url;
                    currentTitle = "";
                }

                @Override
                public void onPageFinished(WebView v, String url) {
                    trace("pagina finita " + url);
                    currentUrl = url;
                    finishedCount = finishedCount + 1;
                }
            });
            webView.setWebChromeClient(new android.webkit.WebChromeClient() {
                @Override
                public void onReceivedTitle(WebView v, String t) {
                    currentTitle = t == null ? "" : t;
                }

                // come senza WebChromeClient: le finestre dei siti non si mostrano
                @Override
                public boolean onJsAlert(WebView v, String u, String m, android.webkit.JsResult r) {
                    r.cancel();
                    return true;
                }

                @Override
                public boolean onJsConfirm(WebView v, String u, String m, android.webkit.JsResult r) {
                    r.cancel();
                    return true;
                }

                @Override
                public boolean onJsPrompt(WebView v, String u, String m, String d,
                                          android.webkit.JsPromptResult r) {
                    r.cancel();
                    return true;
                }

                @Override
                public boolean onJsBeforeUnload(WebView v, String u, String m, android.webkit.JsResult r) {
                    r.confirm();
                    return true;
                }
            });
            addCfListener(webView);
            webView.addOnLayoutChangeListener(new android.view.View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(android.view.View v, int l, int t, int r, int b,
                                           int ol, int ot, int or, int ob) {
                    if (v.getParent() != null && r - l > 0 && b - t > 0) {
                        lastW = r - l;
                        lastH = b - t;
                    }
                }
            });
            keepSize();
            webView.onResume();
        }
        return webView;
    }

    public static synchronized void attach(Activity activity, ViewGroup container) {
        get(activity);
        wrapper.setBaseContext(activity);
        detachFromParent();
        container.addView(webView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public static synchronized void detach(Context app) {
        if (webView == null) return;
        detachFromParent();
        wrapper.setBaseContext(app.getApplicationContext());
        keepSize();
    }

    private static void detachFromParent() {
        if (webView != null && webView.getParent() instanceof ViewGroup) {
            ((ViewGroup) webView.getParent()).removeView(webView);
        }
    }

    public static String webViewVersion() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                PackageInfo pi = WebView.getCurrentWebViewPackage();
                if (pi != null && pi.versionName != null) return pi.versionName;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }
}
