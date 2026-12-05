package com.s4me.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.PopupMenu;
import android.view.MenuItem;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public class MainActivity extends Activity {
    private static final int C_BG = Color.parseColor("#0E1117");
    private static final int C_CARD = Color.parseColor("#171C26");
    private static final int C_LINE = Color.parseColor("#262E3D");
    private static final int C_TEXT = Color.parseColor("#E8ECF4");
    private static final int C_MUTED = Color.parseColor("#8E99AD");
    private static final int C_BLUE = Color.parseColor("#3B82F6");
    private static final int C_GREEN = Color.parseColor("#22C55E");
    private static final int C_AMBER = Color.parseColor("#F59E0B");
    private static final int C_RED = Color.parseColor("#EF4444");
    private TextView stateTitle, stateSub, addrView, addrHint, batteryTitle, batteryText,
            versionTitle, versionText;
    private View stateDot;
    private Button toggleBtn, batteryBtn, updateBtn;
    private View batteryDot;
    private View batteryCard, updateCard, overlayCard;
    /** Stato dell'aggiornamento, mostrato nella scheda e letto da Kodi con /ping */
    public static volatile String updateLine = "";
    /** Kodi ha chiesto l'aggiornamento (/update): parte appena la schermata e davanti e libera */
    public static volatile boolean updateRequested = false;
    /** Aggiornamento trovato durante una verifica: la domanda si fa quando l'app e libera */
    private Updater.Info deferred;
    /** L'installazione aspetta il permesso: si riprende al ritorno nell'app */
    private boolean installNeedsPermission = false;
    private volatile boolean updateBusy = false;
    private Updater.Info pendingInfo;
    private File pendingApk;
    private Updater.Info waitingPermission;
    private int promptedCode = 0;
    private static final long UPDATE_EVERY = 30 * 60 * 1000L;
    private final Runnable updateTick = new Runnable() {
        @Override
        public void run() {
            if (!updateBusy && pendingApk == null && waitingPermission == null) checkUpdate(false);
            handler.postDelayed(this, UPDATE_EVERY);
        }
    };
    private FrameLayout container;
    /** Pagina, colonna delle schede e riquadro del browser: si ridispongono a ogni rotazione */
    private LinearLayout page, left, browserCard;
    private ScrollView leftScroll;
    private int lastLayoutKey = -1;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** Fire TV, Android TV e box: niente batteria da gestire */
    private boolean tv;
    /** True mentre la schermata e in primo piano (letta dal comando /open) */
    public static volatile boolean visible = false;
    /** La schermata visibile, per rimandarla dietro dopo una verifica aperta da sola */
    public static volatile MainActivity current;
    /** Quando la schermata e venuta davanti e quando l'utente l'ha usata l'ultima volta */
    public static volatile long resumedAt = 0, touchedAt = 0;
    private TextView engineText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tv = Device.isTv(this);

        final int pad = dp(16);

        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(C_BG);

        // Intestazione con menu a tre puntini
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text("S4Me Assistant", 24, C_TEXT, true));
        titles.addView(text("Supera i controlli Cloudflare", 14, C_MUTED, false));
        engineText = text("", 12, C_MUTED, false);
        engineText.setPadding(0, dp(4), 0, 0);
        titles.addView(engineText);
        head.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        View menuBtn = new View(this) {
            @Override
            protected void onDraw(Canvas c) {
                Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
                pt.setColor(C_TEXT);
                float cx = getWidth() / 2f, cy = getHeight() / 2f, r = dp(2.5f), gap = dp(8);
                c.drawCircle(cx, cy - gap, r, pt);
                c.drawCircle(cx, cy, r, pt);
                c.drawCircle(cx, cy + gap, r, pt);
            }
        };
        StateListDrawable msl = new StateListDrawable();
        msl.addState(new int[]{android.R.attr.state_focused}, shape(C_CARD, 24, 3, Color.WHITE));
        msl.addState(new int[]{android.R.attr.state_pressed}, shape(C_LINE, 24, 0, 0));
        msl.addState(new int[]{}, shape(C_CARD, 24, 1, C_LINE));
        menuBtn.setBackground(msl);
        menuBtn.setFocusable(true);
        menuBtn.setClickable(true);
        menuBtn.setContentDescription("Menu");
        menuBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMenu(v);
            }
        });
        head.addView(menuBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        head.setPadding(0, 0, 0, dp(14));

        // Scheda 1: stato del server
        LinearLayout c1 = card();
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        stateDot = dot(C_RED);
        r1.addView(stateDot, new LinearLayout.LayoutParams(dp(14), dp(14)));
        LinearLayout t1 = new LinearLayout(this);
        t1.setOrientation(LinearLayout.VERTICAL);
        t1.setPadding(dp(12), 0, 0, 0);
        stateTitle = text("", 20, C_TEXT, true);
        stateSub = text("", 14, C_MUTED, false);
        t1.addView(stateTitle);
        t1.addView(stateSub);
        r1.addView(t1, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        c1.addView(r1);
        toggleBtn = button("", C_BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (AssistantService.running) {
                    // fermato a mano: non deve ripartire da solo all'accensione
                    setAutostart(false);
                    stopService(new Intent(MainActivity.this, AssistantService.class));
                } else {
                    startServer();
                }
                refreshLater();
            }
        });
        c1.addView(toggleBtn, btnParams());

        // Scheda 2: indirizzo
        LinearLayout c2 = card();
        c2.addView(text("INDIRIZZO DA USARE IN S4ME", 12, C_MUTED, true));
        addrView = text("", 22, C_TEXT, true);
        addrView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        addrView.setPadding(0, dp(6), 0, dp(6));
        c2.addView(addrView);
        addrHint = text("", 13, C_MUTED, false);
        c2.addView(addrHint);

        // Scheda 3: batteria
        LinearLayout c3 = card();
        LinearLayout r3 = new LinearLayout(this);
        r3.setOrientation(LinearLayout.HORIZONTAL);
        r3.setGravity(Gravity.CENTER_VERTICAL);
        batteryDot = dot(C_AMBER);
        r3.addView(batteryDot, new LinearLayout.LayoutParams(dp(14), dp(14)));
        batteryTitle = text("", 17, C_TEXT, true);
        batteryTitle.setPadding(dp(12), 0, 0, 0);
        r3.addView(batteryTitle);
        c3.addView(r3);
        batteryText = text("", 13, C_MUTED, false);
        batteryText.setPadding(0, dp(4), 0, 0);
        c3.addView(batteryText);
        batteryBtn = button("Consenti uso in background", C_AMBER, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askBatteryExemption();
            }
        });
        c3.addView(batteryBtn, btnParams());

        // Avviso: senza il permesso l'app non puo venire davanti durante una verifica
        LinearLayout cOver = card();
        LinearLayout rOver = new LinearLayout(this);
        rOver.setOrientation(LinearLayout.HORIZONTAL);
        rOver.setGravity(Gravity.CENTER_VERTICAL);
        rOver.addView(dot(C_AMBER), new LinearLayout.LayoutParams(dp(14), dp(14)));
        TextView overTitle = text("Permesso da consentire", 17, C_TEXT, true);
        overTitle.setPadding(dp(12), 0, 0, 0);
        rOver.addView(overTitle);
        cOver.addView(rOver);
        TextView overText = text("Senza la visualizzazione sopra altre app, S4Me Assistant non può "
                + "aprirsi da sola durante una verifica.", 13, C_MUTED, false);
        overText.setPadding(0, dp(4), 0, 0);
        cOver.addView(overText);
        cOver.addView(button("Consenti", C_AMBER, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askOpenFromKodi();
            }
        }), btnParams());

        // Scheda 4: versione e aggiornamenti
        LinearLayout c4 = card();
        versionTitle = text("Aggiornamento", 17, C_TEXT, true);
        c4.addView(versionTitle);
        versionText = text("", 13, C_MUTED, false);
        versionText.setPadding(0, dp(4), 0, 0);
        c4.addView(versionText);
        updateBtn = button("Cerca aggiornamenti", Color.parseColor("#2B3447"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (pendingApk != null) {
                    installPending();
                } else {
                    checkUpdate(true);
                }
            }
        });
        c4.addView(updateBtn, btnParams());

        TextView foot = text(tv
                ? "Su questo dispositivo S4Me apre l'app da solo quando un sito mostra la verifica "
                + "\"Just a moment\": non serve tenerla aperta. Se la verifica chiede un clic, "
                + "selezionala con il telecomando e premi OK."
                : "L'app si apre quando serve, non occorre tenerla aperta. Con Kodi su un altro "
                + "dispositivo lascia attivo il servizio e consenti la visualizzazione sopra altre app.", 13, C_MUTED, false);
        foot.setPadding(dp(4), dp(6), dp(4), dp(14));

        // Finestra del browser (serve alla risoluzione, resta agganciata qui)
        LinearLayout c5 = card();
        c5.setPadding(dp(12), dp(12), dp(12), dp(12));
        c5.addView(text("VERIFICA CLOUDFLARE", 12, C_MUTED, true));
        c5.addView(text("Il riquadro resta nero se non ci sono verifiche in corso", 12, C_MUTED, false));
        container = browserBox();
        container.setBackgroundColor(Color.BLACK);
        c5.addView(container);
        browserCard = c5;

        left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(head);
        left.addView(c1, cardParams());
        left.addView(c2, cardParams());
        batteryCard = c3;
        updateCard = c4;
        overlayCard = cOver;
        left.addView(cOver, cardParams());
        left.addView(c3, cardParams());
        left.addView(c4, cardParams());
        left.addView(foot);

        final LinearLayout root = page;
        arrange(getResources().getConfiguration());
        page.setPadding(pad, pad, pad, pad);
        // Con targetSdk 35 il contenuto va sotto le barre di sistema: si aggiunge il margine
        final int basePad = pad;
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            @SuppressWarnings("deprecation")
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets in) {
                v.setPadding(basePad + in.getSystemWindowInsetLeft(),
                        basePad + in.getSystemWindowInsetTop(),
                        basePad + in.getSystemWindowInsetRight(),
                        basePad + in.getSystemWindowInsetBottom());
                return in;
            }
        });
        getWindow().setStatusBarColor(C_BG);
        getWindow().setNavigationBarColor(C_BG);
        setContentView(page);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        startServer();
        checkUpdate(false);

        // Alla prima apertura chiede l'esenzione dal risparmio energetico, una sola volta
        SharedPreferences sp = getSharedPreferences("s4me", MODE_PRIVATE);
        if (!tv && !batteryUnrestricted() && !sp.getBoolean("battery_asked", false)) {
            sp.edit().putBoolean("battery_asked", true).apply();
            askBatteryExemption();
        }
    }

    private boolean batteryUnrestricted() {
        if (tv || Build.VERSION.SDK_INT < 23) return true;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        // l'app gestisce da sola la rotazione: si ridispone la pagina per il nuovo schermo
        arrange(nc);
    }

    /**
     * Dispone schede e riquadro del browser in base allo schermo: TV, box e schermi larghi in
     * orizzontale li affiancano (browser a destra, alto quanto lo schermo); in verticale il
     * browser va sotto le schede, alto circa meta schermo, cosi la verifica si vede per intero.
     */
    private void arrange(android.content.res.Configuration cfg) {
        int w = cfg.screenWidthDp, h = cfg.screenHeightDp;
        boolean wide = tv || (w >= 600 && w >= h);
        int key = wide ? -2 : h;
        if (key == lastLayoutKey && left.getParent() != null) return;
        lastLayoutKey = key;

        detachView(browserCard);
        detachView(left);
        if (leftScroll != null) detachView(leftScroll);
        page.removeAllViews();

        leftScroll = new ScrollView(this);
        leftScroll.setFillViewport(true);
        leftScroll.addView(left);

        LinearLayout.LayoutParams cp = (LinearLayout.LayoutParams) container.getLayoutParams();
        if (wide) {
            // Schermi larghi e TV: schede a sinistra, browser a destra
            cp.height = 0;
            cp.weight = 1f;
            cp.topMargin = dp(8);
            container.setLayoutParams(cp);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(leftScroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            rp.leftMargin = dp(16);
            row.addView(browserCard, rp);
            page.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        } else {
            // In verticale: browser sotto le schede, alto circa meta schermo (almeno 260 dp)
            cp.height = dp(Math.max(260, Math.min(520, (int) (h * 0.55f))));
            cp.weight = 0f;
            cp.topMargin = dp(8);
            container.setLayoutParams(cp);
            left.addView(browserCard, cardParams());
            page.addView(leftScroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        }
        showBrowserIfWorking();
    }

    private static void detachView(View v) {
        if (v != null && v.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) v.getParent()).removeView(v);
        }
    }

    /** Verifiche in corso all'ultimo controllo: quando ne parte una, la pagina scorre fino al browser */
    private int lastPending = 0;
    private final Runnable watchWork = new Runnable() {
        @Override
        public void run() {
            int n = Solver.pending();
            if (n > 0 && lastPending == 0) showBrowserIfWorking();
            lastPending = n;
            if (n == 0 && !Solver.shownByVerification() && !updateBusy) {
                if (updateRequested) {
                    updateRequested = false;
                    if (pendingApk != null) installPending();
                    else checkUpdate(false, true);
                } else if (deferred != null && pendingApk == null) {
                    Updater.Info d = deferred;
                    deferred = null;
                    if (promptedCode != d.versionCode) {
                        promptedCode = d.versionCode;
                        askInstall(d);
                    }
                }
            }
            handler.postDelayed(this, 500);
        }
    };

    /** In verticale il browser e in fondo: durante una verifica la pagina scorre fin li. */
    private void showBrowserIfWorking() {
        if (leftScroll == null || browserCard.getParent() != left) return;
        if (Solver.pending() <= 0) return;
        leftScroll.post(new Runnable() {
            @Override
            public void run() {
                leftScroll.smoothScrollTo(0, browserCard.getTop());
            }
        });
    }

    /**
     * Telecomando o tastiera sul riquadro del browser. La casella di Cloudflare sta in un riquadro
     * di un altro sito e i tasti non la raggiungono: le frecce muovono un puntatore e OK tocca il
     * punto indicato, come farebbe un dito. Con Indietro, o spingendo il puntatore oltre il bordo
     * sinistro o superiore, si torna ai pulsanti.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (container == null || !container.hasFocus()) return super.dispatchKeyEvent(e);
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && e.getRepeatCount() == 0;
        boolean arrow = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
                || k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
                || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_SPACE
                || k == KeyEvent.KEYCODE_BUTTON_A;
        boolean back = k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE;
        if (!arrow && !ok && !back) return super.dispatchKeyEvent(e);
        onUserInteraction();
        if (back) {
            if (!down) leaveBrowser();
            return true;
        }
        placeCursor();
        if (ok) {
            if (first) tapAtCursor();
        } else if (down) {
            float step = dp(12) * (1 + Math.min(e.getRepeatCount(), 8) / 3f);
            boolean atLeft = cursorX <= 0, atTop = cursorY <= 0;
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) cursorX -= step;
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) cursorX += step;
            if (k == KeyEvent.KEYCODE_DPAD_UP) cursorY -= step;
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) cursorY += step;
            // un tasto tenuto premuto si ferma al bordo: per uscire serve una nuova pressione
            if (first && ((k == KeyEvent.KEYCODE_DPAD_LEFT && atLeft)
                    || (k == KeyEvent.KEYCODE_DPAD_UP && atTop))) {
                leaveBrowser();
                return true;
            }
            placeCursor();
            container.invalidate();
        }
        return true;
    }

    /** Posizione del puntatore nel riquadro (-1 = non ancora messo) */
    private float cursorX = -1, cursorY = -1;

    private void placeCursor() {
        int w = container.getWidth(), h = container.getHeight();
        if (cursorX == -1 && cursorY == -1) {
            cursorX = w / 2f;
            cursorY = h / 2f;
        }
        cursorX = Math.max(0, Math.min(cursorX, w - 1));
        cursorY = Math.max(0, Math.min(cursorY, h - 1));
    }

    private void leaveBrowser() {
        toggleBtn.requestFocus();
        container.invalidate();
    }

    private void tapAtCursor() {
        final float x = cursorX, y = cursorY;
        final long t = android.os.SystemClock.uptimeMillis();
        sendTouch(t, t, MotionEvent.ACTION_DOWN, x, y);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                sendTouch(t, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
            }
        }, 90);
    }

    private void sendTouch(long downTime, long time, int action, float x, float y) {
        MotionEvent m = MotionEvent.obtain(downTime, time, action, x, y, 0);
        m.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        container.dispatchTouchEvent(m);
        m.recycle();
    }

    /** Riquadro del browser che disegna sopra la pagina il puntatore del telecomando. */
    private FrameLayout browserBox() {
        final FrameLayout box = new FrameLayout(this) {
            @Override
            protected void dispatchDraw(Canvas c) {
                super.dispatchDraw(c);
                // con il tocco non serve: compare solo quando si usano i tasti
                if (!hasFocus() || isInTouchMode()) return;
                placeCursor();
                float u = dp(1f);
                Path arrow = new Path();
                arrow.moveTo(cursorX, cursorY);
                arrow.lineTo(cursorX, cursorY + 22 * u);
                arrow.lineTo(cursorX + 6 * u, cursorY + 17 * u);
                arrow.lineTo(cursorX + 16 * u, cursorY + 16 * u);
                arrow.close();
                Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
                pt.setColor(Color.WHITE);
                c.drawPath(arrow, pt);
                pt.setStyle(Paint.Style.STROKE);
                pt.setStrokeWidth(2 * u);
                pt.setColor(C_BLUE);
                c.drawPath(arrow, pt);
            }
        };
        box.getViewTreeObserver().addOnGlobalFocusChangeListener(
                new ViewTreeObserver.OnGlobalFocusChangeListener() {
                    @Override
                    public void onGlobalFocusChanged(View before, View now) {
                        box.invalidate();
                    }
                });
        return box;
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        touchedAt = android.os.SystemClock.elapsedRealtime();
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        current = this;
        resumedAt = android.os.SystemClock.elapsedRealtime();
        WebHolder.attach(this, container);
        refresh();
        lastPending = 0;
        handler.removeCallbacks(watchWork);
        handler.post(watchWork);
        handler.removeCallbacks(updateTick);
        handler.postDelayed(updateTick, UPDATE_EVERY);
        if (waitingPermission != null && !updateBusy
                && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
            Updater.Info w = waitingPermission;
            waitingPermission = null;
            downloadAndInstall(w);
        }
        if (pendingApk != null && installNeedsPermission
                && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
            installNeedsPermission = false;
            installPending();
        }
    }

    @Override
    protected void onPause() {
        visible = false;
        if (current == this) current = null;
        handler.removeCallbacks(updateTick);
        handler.removeCallbacks(watchWork);
        WebHolder.detach(this);
        super.onPause();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView text(String t, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    private GradientDrawable shape(int fill, int radiusDp, int strokeDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        c.setBackground(shape(C_CARD, 16, 1, C_LINE));
        return c;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(12);
        return p;
    }

    private LinearLayout.LayoutParams btnParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        p.topMargin = dp(14);
        return p;
    }

    private View dot(int color) {
        View v = new View(this);
        v.setBackground(shape(color, 7, 0, 0));
        return v;
    }

    private void setDot(View v, int color) {
        v.setBackground(shape(color, 7, 0, 0));
    }

    private Button button(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(Color.WHITE);
        b.setStateListAnimator(null);
        StateListDrawable sl = new StateListDrawable();
        // con il telecomando il pulsante selezionato deve vedersi bene: bordo bianco
        sl.addState(new int[]{android.R.attr.state_focused}, shape(color, 12, 3, Color.WHITE));
        sl.addState(new int[]{android.R.attr.state_pressed}, shape(color, 12, 0, 0));
        sl.addState(new int[]{}, shape(color, 12, 0, 0));
        b.setBackground(sl);
        b.setFocusable(true);
        b.setOnClickListener(l);
        return b;
    }

    private void setAutostart(boolean on) {
        getSharedPreferences("s4me", MODE_PRIVATE).edit().putBoolean("autostart", on).apply();
    }

    private void startServer() {
        setAutostart(true);
        Intent svc = new Intent(this, AssistantService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
        else startService(svc);
    }

    private void askBatteryExemption() {
        if (batteryUnrestricted()) {
            Toast.makeText(this, "I permessi batteria sono già abilitati: nessuna azione necessaria",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        }
    }

    /** Permesso per aprire la schermata quando lo chiede Kodi da un altro dispositivo. */
    private void askOpenFromKodi() {
        if (Device.canOpenFromBackground(this)) {
            Toast.makeText(this, "Visualizzazione sopra altre app già consentita: nessuna azione necessaria",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            Toast.makeText(this, "Consenti \"Mostra sopra altre app\" per S4Me Assistant",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            new AlertDialog.Builder(this)
                    .setTitle("Visualizzazione sopra altre app")
                    .setMessage("Questo dispositivo non ha la schermata per il permesso "
                            + "\"Mostra sopra altre app\". Senza, Kodi da un altro dispositivo non può "
                            + "aprire l'app: aprila tu quando serve.")
                    .setPositiveButton("Chiudi", null)
                    .show();
        }
    }

    private void checkUpdate(final boolean manual) {
        checkUpdate(manual, false);
    }

    /**
     * Controlla se c'e una nuova versione. Con direct (chiesto da Kodi) la scarica e la installa
     * subito, senza domanda. Durante una verifica la domanda automatica si rimanda.
     */
    private void checkUpdate(final boolean manual, final boolean direct) {
        if (updateBusy) {
            if (manual) Toast.makeText(this, "Controllo già in corso, riprova tra poco",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        updateBusy = true;
        updateLine = "Aggiornamenti: controllo in corso";
        refresh();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Updater.Info info = Updater.check(MainActivity.this);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            updateBusy = false;
                            if (info == null) {
                                updateLine = "Aggiornamenti: sei alla versione più recente";
                                refresh();
                                if (manual) showUpdateResult("Hai già la versione più recente ("
                                        + Updater.installedName(MainActivity.this) + ").");
                                // aperta da Kodi per l'aggiornamento: torna davanti Kodi
                                if (direct) moveTaskToBack(true);
                            } else {
                                updateLine = "Aggiornamenti: disponibile la " + info.versionName;
                                refresh();
                                if (direct) {
                                    // chiesto da Kodi: la finestra con le novita, poi Installa o Dopo
                                    promptedCode = info.versionCode;
                                    askInstall(info, true);
                                } else if (manual) {
                                    promptedCode = info.versionCode;
                                    askInstall(info);
                                } else if (promptedCode != info.versionCode) {
                                    if (Solver.pending() > 0 || Solver.shownByVerification()) {
                                        deferred = info;
                                    } else {
                                        promptedCode = info.versionCode;
                                        askInstall(info);
                                    }
                                }
                            }
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            updateBusy = false;
                            updateLine = manual || direct
                                    ? "Aggiornamenti: controllo non riuscito (" + e.getMessage() + ")" : "";
                            refresh();
                            if (manual) showUpdateResult("Controllo non riuscito: " + e.getMessage());
                            if (direct) moveTaskToBack(true);
                        }
                    });
                }
            }
        }, "s4me-update-check").start();
    }

    private void showUpdateResult(String message) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this)
                .setTitle("Aggiornamenti")
                .setMessage(message)
                .setPositiveButton("OK", null)
                .setCancelable(false)
                .show();
    }

    private void askInstall(final Updater.Info info) {
        askInstall(info, false);
    }

    /**
     * Domanda con le novita. Se l'ha chiesta Kodi (fromKodi), con Dopo o Indietro l'app
     * torna dietro e lo segnala a Kodi, che smette di aspettare e fa partire la ricerca.
     */
    private void askInstall(final Updater.Info info, final boolean fromKodi) {
        if (isFinishing()) return;
        final Runnable later = new Runnable() {
            @Override
            public void run() {
                if (!fromKodi) return;
                updateLine = "Aggiornamenti: rimandato";
                refresh();
                moveTaskToBack(true);
            }
        };
        String msg = "Scaricare e installare l'aggiornamento di S4Me Assistant?";
        if (info.changes != null && info.changes.length() > 0) {
            msg += "\n\nNovità\n\n" + info.changes;
        }
        new AlertDialog.Builder(this)
                .setTitle("Nuova versione " + info.versionName)
                .setMessage(msg)
                .setPositiveButton("Installa", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        startInstall(info);
                    }
                })
                .setNegativeButton("Dopo", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        later.run();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface d) {
                        later.run();
                    }
                })
                .show();
    }

    /** Scarica e installa, chiedendo prima il permesso di installare app se manca. */
    private void startInstall(Updater.Info info) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            // il permesso si chiede prima del download, poi si riparte da solo
            waitingPermission = info;
            updateLine = "Aggiornamenti: consenti a S4Me Assistant di installare app";
            refresh();
            Toast.makeText(MainActivity.this,
                    "Consenti a S4Me Assistant di installare app, poi torna qui",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
        } else {
            downloadAndInstall(info);
        }
    }

    private void downloadAndInstall(final Updater.Info info) {
        if (updateBusy) return;
        updateBusy = true;
        pendingInfo = info;
        updateLine = "Aggiornamenti: download 0%";
        refresh();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final File f = Updater.download(MainActivity.this, info, new Updater.Progress() {
                        @Override
                        public void percent(final int p) {
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    updateLine = "Aggiornamenti: download " + p + "%";
                                    refresh();
                                }
                            });
                        }
                    });
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            updateBusy = false;
                            pendingApk = f;
                            updateLine = "Aggiornamenti: pronto, conferma l'installazione";
                            refresh();
                            installPending();
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            updateBusy = false;
                            updateLine = "Aggiornamenti: " + e.getMessage();
                            refresh();
                        }
                    });
                }
            }
        }, "s4me-update-download").start();
    }

    private void installPending() {
        if (pendingApk == null) return;
        boolean started = Updater.install(this, pendingApk);
        installNeedsPermission = !started;
        updateLine = started ? "Aggiornamenti: installazione, conferma sullo schermo"
                : "Aggiornamenti: consenti a S4Me Assistant di installare app";
        refresh();
        if (!started) {
            Toast.makeText(this, "Consenti a S4Me Assistant di installare app, poi torna qui",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void refreshLater() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refresh();
            }
        }, 700);
    }

    private void refresh() {
        String ip = localIp();
        boolean run = AssistantService.running;
        setDot(stateDot, run ? C_GREEN : C_RED);
        stateTitle.setText(run ? "Pronto e in funzione" : "Fermo");
        stateSub.setText(run ? "S4Me può usare questa app"
                : "Premi Avvia servizio perché S4Me possa usarla");
        toggleBtn.setText(run ? "Ferma servizio" : "Avvia servizio");

        String shown = ip.length() > 0 ? ip : "127.0.0.1";
        addrView.setText("http://" + shown + ":" + AssistantService.PORT);
        addrHint.setText(ip.length() > 0
                ? "Indirizzo della rete locale. Se Kodi è su un altro dispositivo, scrivilo nelle "
                + "impostazioni di S4Me, alla voce S4Me Assistant. Se Kodi è su questo stesso "
                + "dispositivo usa 127.0.0.1:" + AssistantService.PORT + "."
                : "Indirizzo locale: usalo se Kodi è su questo stesso dispositivo. Se Kodi è su un "
                + "altro dispositivo, collegati al Wi-Fi e scrivi l'indirizzo che compare qui nelle "
                + "impostazioni di S4Me, alla voce S4Me Assistant.");

        boolean bat = batteryUnrestricted();
        setDot(batteryDot, C_AMBER);
        batteryTitle.setText("Batteria da sistemare");
        batteryText.setText("Il sistema potrebbe fermare l'app mentre guardi un video. Tocca il pulsante e consenti.");
        batteryCard.setVisibility(bat || tv ? View.GONE : View.VISIBLE);
        overlayCard.setVisibility(Device.canOpenFromBackground(this) ? View.GONE : View.VISIBLE);
        String engine = WebHolder.webViewVersion();
        engineText.setText("Versione " + Updater.installedName(this)
                + (engine.length() > 0 ? "  |  Browser " + engine : "")
                + (WebHolder.ipv4Only ? "  |  IPv4" : ""));

        // La scheda aggiornamento compare solo quando c'e qualcosa da fare o in corso
        String u = updateLine;
        if (u.startsWith("Aggiornamenti: ")) u = u.substring("Aggiornamenti: ".length());
        boolean showUpd = pendingApk != null || updateBusy || u.startsWith("disponibile");
        updateCard.setVisibility(showUpd ? View.VISIBLE : View.GONE);
        versionText.setText(u.length() > 0 ? u : "");
        updateBtn.setVisibility(updateBusy ? View.GONE : View.VISIBLE);
        updateBtn.setText(pendingApk != null ? "Installa l'aggiornamento" : "Scarica e installa");
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Cerca aggiornamenti");
        if (!tv) m.getMenu().add(0, 2, 1, "Uso della batteria");
        m.getMenu().add(0, 4, 2, "Consenti visualizzazione sopra altre app");
        m.getMenu().add(0, 3, 3, "Informazioni");
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem it) {
                switch (it.getItemId()) {
                    case 1:
                        if (pendingApk != null) installPending();
                        else checkUpdate(true);
                        return true;
                    case 2:
                        askBatteryExemption();
                        return true;
                    case 4:
                        askOpenFromKodi();
                        return true;
                    case 3:
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("S4Me Assistant")
                                .setMessage("Versione " + Updater.installedName(MainActivity.this)
                                        + "\nMotore del browser: " + WebHolder.webViewVersion()
                                        + (tv ? "\nDispositivo: TV o box" : "\nBatteria: "
                                        + (batteryUnrestricted() ? "senza restrizioni" : "limitata"))
                                        + "\nConnessione del browser: " + (WebHolder.ipv4Only ? "IPv4" : "predefinita")
                                        + "\nVisualizzazione sopra altre app: " + (Device.canOpenFromBackground(MainActivity.this)
                                        ? "consentita" : "da consentire dal menu")
                                        + "\nServer: " + (AssistantService.running ? "attivo" : "fermo")
                                        + " sulla porta " + AssistantService.PORT)
                                .setPositiveButton("Chiudi", null)
                                .show();
                        return true;
                }
                return false;
            }
        });
        m.show();
    }

    private static String localIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!a.isLoopbackAddress() && a instanceof Inet4Address
                            && a.isSiteLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}
