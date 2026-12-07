package com.erdem.tvweb;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

public class MainActivity extends Activity {

    private static final String PREFS = "tvweb";
    private static final String KEY_URL = "url";
    private static final String KEY_DESKTOP = "desktop";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private SharedPreferences prefs;
    private FrameLayout root;
    private WebView web;
    private CursorView cursor;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private String navJs = "";
    private String defaultUa;

    private boolean cursorMode = false;
    private boolean menuOpenedByLongPress = false;
    private long backDownAt = 0;
    private long touchDownAt = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        navJs = readAsset("spatnav.js");

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        root.addView(web, match());
        cursor = new CursorView(this);
        cursor.setVisibility(View.GONE);
        root.addView(cursor, match());
        setContentView(root);

        setupWebView();

        String url = prefs.getString(KEY_URL, null);
        if (url == null) {
            askUrl(true);
        } else {
            web.loadUrl(url);
        }
        web.requestFocus();
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportMultipleWindows(false);          // target=_blank aynı ekranda açılır
        s.setJavaScriptCanOpenWindowsAutomatically(false); // pop-up pencereleri engelle
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        defaultUa = s.getUserAgentString();
        applyUserAgent();

        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.addJavascriptInterface(new Bridge(), "TVBridge");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return blockNonHttp(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return blockNonHttp(Uri.parse(url));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(navJs, null);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customCallback = callback;
                root.addView(view, 1, match());
                web.setVisibility(View.GONE);
                cursor.bringToFront();
                view.requestFocus();
            }

            @Override
            public void onHideCustomView() {
                removeCustomView();
            }
        });
    }

    /** http/https dışındaki adresleri (intent://, market:// vb. yönlendirmeler) açma. */
    private boolean blockNonHttp(Uri uri) {
        String scheme = uri.getScheme();
        return !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
    }

    private void applyUserAgent() {
        boolean desktop = prefs.getBoolean(KEY_DESKTOP, false);
        web.getSettings().setUserAgentString(desktop ? DESKTOP_UA : defaultUa);
    }

    // ---------------------------------------------------------------- mouse

    // Some TV boxes hide the system mouse pointer inside apps, so draw our own.
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable hideMousePointer = new Runnable() {
        @Override
        public void run() {
            if (!cursorMode) cursor.setVisibility(View.GONE);
        }
    };

    private void trackMouse(MotionEvent e) {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE)) return;
        cursor.setPos(e.getX(), e.getY());
        if (cursor.getVisibility() != View.VISIBLE) {
            cursor.setVisibility(View.VISIBLE);
            cursor.bringToFront();
        }
        ui.removeCallbacks(hideMousePointer);
        ui.postDelayed(hideMousePointer, 4000);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        trackMouse(e);
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        trackMouse(e);
        return super.dispatchTouchEvent(e);
    }

    // ---------------------------------------------------------------- tuşlar

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        int action = e.getAction();

        if (code == KeyEvent.KEYCODE_MENU) {
            if (action == KeyEvent.ACTION_UP) showMenu();
            return true;
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (e.getRepeatCount() == 0) {
                    backDownAt = e.getEventTime();
                    menuOpenedByLongPress = false;
                } else if (!menuOpenedByLongPress && e.getEventTime() - backDownAt > 700) {
                    menuOpenedByLongPress = true;
                    showMenu();
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP) {
                if (!menuOpenedByLongPress) handleBack();
                menuOpenedByLongPress = false;
                return true;
            }
            return true;
        }

        if (cursorMode && handleCursorKey(e)) return true;

        // Tam ekran video (sayfanın kendi videosu): sağ/sol 10 sn sarar, OK durdurur/oynatır
        if (customView != null && !cursorMode && action == KeyEvent.ACTION_DOWN) {
            String cmd = null;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) cmd = "left";
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) cmd = "right";
            else if (isOk(code) && e.getRepeatCount() == 0) cmd = "ok";
            if (cmd != null) {
                web.evaluateJavascript("window.__tvKey && window.__tvKey('" + cmd + "')", null);
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private static boolean isOk(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    private void handleBack() {
        if (cursorMode) {
            setCursorMode(false);
        } else if (customView != null) {
            if (customCallback != null) customCallback.onCustomViewHidden();
            removeCustomView();
        } else if (web.canGoBack()) {
            web.goBack();
        } else {
            showMenu();
        }
    }

    private void removeCustomView() {
        if (customView == null) return;
        root.removeView(customView);
        customView = null;
        customCallback = null;
        web.setVisibility(View.VISIBLE);
        web.requestFocus();
    }

    // ---------------------------------------------------------------- imleç modu

    private boolean handleCursorKey(KeyEvent e) {
        int code = e.getKeyCode();
        int action = e.getAction();
        if (isOk(code)) {
            if (action == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) sendTouch(MotionEvent.ACTION_DOWN);
            else if (action == KeyEvent.ACTION_UP) sendTouch(MotionEvent.ACTION_UP);
            return true;
        }
        int dx = 0, dy = 0;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: dx = -1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: dx = 1; break;
            case KeyEvent.KEYCODE_DPAD_UP: dy = -1; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: dy = 1; break;
            default: return false;
        }
        if (action == KeyEvent.ACTION_DOWN) {
            float step = Math.min(18 + e.getRepeatCount() * 6, 70) * getResources().getDisplayMetrics().density / 2f;
            boolean hitEdge = cursor.move(dx * step, dy * step);
            if (hitEdge && dy != 0 && customView == null) {
                web.evaluateJavascript("window.scrollBy(0," + (dy * 160) + ")", null);
            }
        }
        return true;
    }

    private void sendTouch(int action) {
        View target = customView != null ? customView : web;
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) touchDownAt = now;
        MotionEvent ev = MotionEvent.obtain(touchDownAt, now, action, cursor.x, cursor.y, 0);
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        target.dispatchTouchEvent(ev);
        ev.recycle();
    }

    private void setCursorMode(boolean on) {
        cursorMode = on;
        cursor.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            cursor.bringToFront();
            if (cursor.x == 0 && cursor.y == 0) cursor.center();
            Toast.makeText(this, "İmleç modu: OK = tıkla, Geri = kapat", Toast.LENGTH_SHORT).show();
        }
        cursor.invalidate();
    }

    /** Sayfadaki betik iframe (gömülü oynatıcı) seçilip OK'e basılınca burayı çağırır. */
    private class Bridge {
        @JavascriptInterface
        public void cursorAt(final float cssX, final float cssY, final float innerWidth) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    float f = innerWidth > 0 ? web.getWidth() / innerWidth : 1f;
                    cursor.setPos(cssX * f, cssY * f);
                    setCursorMode(true);
                }
            });
        }
    }

    // ---------------------------------------------------------------- menü ve adres

    private void showMenu() {
        final boolean desktop = prefs.getBoolean(KEY_DESKTOP, false);
        String[] items = {
                "Ana sayfa",
                "Yenile",
                "Adresi değiştir",
                cursorMode ? "İmleç modunu kapat" : "İmleç modunu aç",
                desktop ? "Mobil görünüme geç" : "Masaüstü görünümüne geç",
                "Çıkış"
        };
        new AlertDialog.Builder(this)
                .setTitle("Menü")
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                    switch (which) {
                        case 0: loadHome(); break;
                        case 1: web.reload(); break;
                        case 2: askUrl(false); break;
                        case 3: setCursorMode(!cursorMode); break;
                        case 4:
                            prefs.edit().putBoolean(KEY_DESKTOP, !desktop).apply();
                            applyUserAgent();
                            web.reload();
                            break;
                        case 5: finish(); break;
                    }
                    }
                })
                .show();
    }

    private void loadHome() {
        String url = prefs.getString(KEY_URL, null);
        if (url != null) web.loadUrl(url);
    }

    private void askUrl(final boolean firstRun) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String current = prefs.getString(KEY_URL, null);
        input.setText(current != null ? current : "https://");
        input.setSelection(input.getText().length());

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Açılışta girilecek adres")
                .setView(input)
                .setPositiveButton("Kaydet", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                    String url = normalize(input.getText().toString());
                    if (url == null) {
                        Toast.makeText(MainActivity.this, "Geçerli bir adres yaz", Toast.LENGTH_SHORT).show();
                        askUrl(firstRun);
                        return;
                    }
                    prefs.edit().putString(KEY_URL, url).apply();
                    web.clearHistory();
                    web.loadUrl(url);
                    }
                })
                .setNegativeButton("Vazgeç", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (firstRun && prefs.getString(KEY_URL, null) == null) finish();
                    }
                })
                .setCancelable(!firstRun)
                .create();
        dlg.show();
        input.requestFocus();
    }

    private static String normalize(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty() || s.equals("https://") || s.equals("http://")) return null;
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s;
        return s;
    }

    // ---------------------------------------------------------------- yaşam döngüsü

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Exception ex) {
            return "";
        }
    }

    // ---------------------------------------------------------------- imleç çizimi

    private static class CursorView extends View {
        float x, y;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);

        CursorView(Context c) {
            super(c);
            fill.setColor(0xCCFFCC00);
            ring.setColor(Color.BLACK);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(3f);
        }

        void center() {
            x = getWidth() / 2f;
            y = getHeight() / 2f;
        }

        void setPos(float nx, float ny) {
            x = clamp(nx, 0, getWidth() - 1);
            y = clamp(ny, 0, getHeight() - 1);
            invalidate();
        }

        /** @return true when the cursor is pushed against the top/bottom edge */
        boolean move(float dx, float dy) {
            float ny = y + dy;
            boolean edge = ny < 0 || ny > getHeight() - 1;
            setPos(x + dx, ny);
            return edge;
        }

        private static float clamp(float v, float lo, float hi) {
            return Math.max(lo, Math.min(hi, v));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float r = 14 * getResources().getDisplayMetrics().density / 2f + 6;
            canvas.drawCircle(x, y, r, fill);
            canvas.drawCircle(x, y, r, ring);
        }
    }
}
