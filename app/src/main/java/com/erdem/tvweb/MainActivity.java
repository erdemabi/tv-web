package com.erdem.tvweb;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final String PREFS = "tvweb";
    private static final String KEY_URL = "url";
    private static final String KEY_DESKTOP = "desktop";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    private static final int MAX_TABS = 6;          // 2GB RAM: her sekme ayrı bir WebView
    private static final long RIGHT_HOLD_MS = 500;

    private SharedPreferences prefs;
    private FrameLayout root;
    private final List<WebView> tabs = new ArrayList<>();
    private WebView web;                             // aktif sekme
    private CursorView cursor;                       // sadece kumandayla imleç modunda
    private HorizontalScrollView tabBar;
    private LinearLayout tabStrip;
    private View customView;
    private View ctxMenu;                            // sağ tuş menüsü
    private WebChromeClient.CustomViewCallback customCallback;
    private String navJs = "";
    private String defaultUa;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean cursorMode = false;
    private boolean menuOpenedByLongPress = false;
    private long backDownAt = 0;
    private long touchDownAt = 0;

    private float mouseX = -1, mouseY = -1;
    private boolean rightHeld = false;
    private boolean rightLongFired = false;
    private boolean skipUntilUp = false;
    private boolean middleHeld = false;
    // Sağ tuş basılıyken ve menü açıkken o sekmede gezinmeyi engelle (sayfa yerinde kalsın)
    private WebView navLockView;
    private long navLockUntil = 0;
    private String navLockUrl;                       // sağ tuşa basıldığı andaki adres
    private boolean swallowRight = false;            // menüyü kapatan sağ tık "geri" sayılmasın

    // ================================================================ başlangıç

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        navJs = readAsset("spatnav.js");
        CookieManager.getInstance().setAcceptCookie(true);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        cursor = new CursorView(this);
        cursor.setVisibility(View.GONE);
        root.addView(cursor, match());
        buildTabBar();
        setContentView(root);

        String url = prefs.getString(KEY_URL, null);
        newTab(url);
        if (url == null) askUrl(true);
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    // ================================================================ sekmeler

    private WebView createWebView() {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportMultipleWindows(false);               // target=_blank aynı sekmede açılır
        s.setJavaScriptCanOpenWindowsAutomatically(false); // pop-up pencereleri engelle
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        if (defaultUa == null) defaultUa = s.getUserAgentString();
        s.setUserAgentString(prefs.getBoolean(KEY_DESKTOP, false) ? DESKTOP_UA : defaultUa);

        // Girişlerin kalıcı olması için çerezler (Google ile giriş gibi üçüncü taraf girişler dahil)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);

        w.setFocusable(true);
        w.setFocusableInTouchMode(true);
        w.addJavascriptInterface(new Bridge(), "TVBridge");

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return isNavLocked(view) || blockNonHttp(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return isNavLocked(view) || blockNonHttp(Uri.parse(url));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(navJs, null);
                CookieManager.getInstance().flush();
                refreshTabBar();
            }
        });

        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                refreshTabBar();
            }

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
                hideTabBar();
                cursor.bringToFront();
                view.requestFocus();
            }

            @Override
            public void onHideCustomView() {
                removeCustomView();
            }
        });
        return w;
    }

    private void newTab(String url) {
        if (tabs.size() >= MAX_TABS) {
            Toast.makeText(this, "En fazla " + MAX_TABS + " sekme açılabilir", Toast.LENGTH_SHORT).show();
            return;
        }
        WebView w = createWebView();
        tabs.add(w);
        switchTo(w);
        if (url != null) w.loadUrl(url);
    }

    private void switchTo(WebView w) {
        if (customView != null) {
            if (customCallback != null) customCallback.onCustomViewHidden();
            removeCustomView();
        }
        if (web != null && web != w) {
            web.onPause();
            root.removeView(web);
        }
        web = w;
        if (w.getParent() == null) root.addView(w, 0, match());
        w.setVisibility(View.VISIBLE);
        w.onResume();
        w.requestFocus();
        refreshTabBar();
    }

    private void closeTab(WebView w) {
        int i = tabs.indexOf(w);
        if (i < 0) return;
        tabs.remove(i);
        if (w == web) {
            root.removeView(w);
            web = null;
            if (tabs.isEmpty()) {
                newTab(prefs.getString(KEY_URL, null));
            } else {
                switchTo(tabs.get(Math.max(0, i - 1)));
            }
        }
        w.destroy();
        refreshTabBar();
    }

    /** Sağ tuş basılı tutulunca: imlecin altındaki linki bul, küçük bir menü göster. */
    private void showContextAtPointer() {
        if (web == null) return;
        final float px = mouseX < 0 ? web.getWidth() / 2f : mouseX;
        final float py = mouseY < 0 ? web.getHeight() / 2f : mouseY;
        String js = "(function(x,y,w){var f=window.innerWidth/w;"
                + "var el=document.elementFromPoint(x*f,y*f);"
                + "var a=el&&el.closest&&el.closest('a[href]');"
                + "return a?a.href:'';})(" + px + "," + py + "," + web.getWidth() + ")";
        web.evaluateJavascript(js, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                String link = unquote(value);
                showContextMenu(link.startsWith("http") ? link : null, px, py);
            }
        });
    }

    private void showContextMenu(final String link, float x, float y) {
        hideContextMenu();
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        bg.setColor(0xF2202020);
        bg.setStroke(dp(1), 0xFF555555);
        menu.setBackground(bg);
        menu.setClickable(true);

        if (link != null) {
            final WebView src = navLockView;
            final String srcUrl = navLockUrl;
            addMenuItem(menu, "Yeni sekmede aç", new Runnable() {
                @Override
                public void run() {
                    newTab(link);
                    showTabBarBriefly();
                    keepSourcePage(src, srcUrl);
                }
            });
        } else {
            addMenuItem(menu, "Yeni sekme", new Runnable() {
                @Override
                public void run() {
                    newTab(prefs.getString(KEY_URL, null));
                    showTabBarBriefly();
                }
            });
        }

        menu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int w = menu.getMeasuredWidth(), h = menu.getMeasuredHeight();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        lp.leftMargin = (int) Math.max(0, Math.min(x, root.getWidth() - w - dp(4)));
        lp.topMargin = (int) Math.max(0, Math.min(y, root.getHeight() - h - dp(4)));
        root.addView(menu, lp);
        menu.bringToFront();
        ctxMenu = menu;
    }

    /** Kaynak sekme yine de linke gittiyse eski sayfasına geri döndür. */
    private void keepSourcePage(final WebView src, final String srcUrl) {
        if (src == null || srcUrl == null) return;
        final boolean[] done = {false};
        long[] delays = {300, 1000, 2500};
        for (long d : delays) {
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (done[0] || !tabs.contains(src)) return;
                    String now = src.getUrl();
                    if (now == null || now.equals(srcUrl)) return;
                    done[0] = true;
                    src.stopLoading();
                    if (src.canGoBack()) src.goBack(); else src.loadUrl(srcUrl);
                }
            }, d);
        }
    }

    private void addMenuItem(LinearLayout menu, String text, final Runnable action) {
        TextView item = new TextView(this);
        item.setText(text);
        item.setTextColor(Color.WHITE);
        item.setTextSize(15);
        item.setPadding(dp(16), dp(10), dp(24), dp(10));
        item.setFocusable(true);
        item.setBackground(getDrawable(android.R.drawable.list_selector_background));
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideContextMenu();
                action.run();
            }
        });
        menu.addView(item);
    }

    private void hideContextMenu() {
        if (ctxMenu != null) {
            root.removeView(ctxMenu);
            ctxMenu = null;
        }
        if (!rightHeld && navLockUntil > 0) {
            navLockUntil = SystemClock.uptimeMillis() + 800;   // geç gelen tıklamalar da yutulsun
            if (navLockView != null) navLockView.evaluateJavascript("window.__tvBlockNav=Date.now()+800", null);
        }
    }

    private boolean isInside(View v, MotionEvent e) {
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        float rx = e.getRawX(), ry = e.getRawY();
        return rx >= loc[0] && rx <= loc[0] + v.getWidth() && ry >= loc[1] && ry <= loc[1] + v.getHeight();
    }

    private static String unquote(String v) {
        if (v == null || v.equals("null")) return "";
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length() - 1);
        return v.replace("\\u0026", "&").replace("\\/", "/").replace("\\\"", "\"");
    }

    // ================================================================ sekme çubuğu

    private void buildTabBar() {
        tabStrip = new LinearLayout(this);
        tabStrip.setOrientation(LinearLayout.HORIZONTAL);
        tabStrip.setPadding(dp(6), dp(4), dp(6), dp(4));

        tabBar = new HorizontalScrollView(this);
        tabBar.setHorizontalScrollBarEnabled(false);
        tabBar.setBackgroundColor(0xE6111111);
        tabBar.addView(tabStrip);
        tabBar.setVisibility(View.GONE);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44), Gravity.TOP);
        root.addView(tabBar, lp);
    }

    private void refreshTabBar() {
        if (tabStrip == null) return;
        tabStrip.removeAllViews();
        for (final WebView w : tabs) {
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(10), 0, dp(4), 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(6));
            bg.setColor(w == web ? 0xFF3A3A3A : 0xFF1E1E1E);
            if (w == web) bg.setStroke(dp(2), 0xFFFFCC00);
            chip.setBackground(bg);
            chip.setFocusable(true);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTo(w);
                }
            });

            TextView title = new TextView(this);
            String t = w.getTitle();
            if (t == null || t.isEmpty()) t = w.getUrl() != null ? Uri.parse(w.getUrl()).getHost() : "Yeni sekme";
            title.setText(t);
            title.setTextColor(Color.WHITE);
            title.setTextSize(13);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setMaxWidth(dp(220));
            chip.addView(title);

            TextView close = new TextView(this);
            close.setText("  ✕ ");
            close.setTextColor(0xFFBBBBBB);
            close.setTextSize(14);
            close.setPadding(dp(6), dp(6), dp(6), dp(6));
            close.setFocusable(true);
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closeTab(w);
                }
            });
            chip.addView(close);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.rightMargin = dp(6);
            tabStrip.addView(chip, lp);
        }

        TextView plus = new TextView(this);
        plus.setText("  +  ");
        plus.setTextColor(Color.WHITE);
        plus.setTextSize(18);
        plus.setGravity(Gravity.CENTER);
        plus.setFocusable(true);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                newTab(prefs.getString(KEY_URL, null));
            }
        });
        tabStrip.addView(plus, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private final Runnable hideTabBarRunnable = new Runnable() {
        @Override
        public void run() {
            hideTabBar();
        }
    };

    private void showTabBar() {
        if (customView != null) return;
        ui.removeCallbacks(hideTabBarRunnable);
        if (tabBar.getVisibility() != View.VISIBLE) {
            refreshTabBar();
            tabBar.setVisibility(View.VISIBLE);
            tabBar.bringToFront();
        }
    }

    private void showTabBarBriefly() {
        showTabBar();
        ui.postDelayed(hideTabBarRunnable, 2000);
    }

    private void hideTabBar() {
        ui.removeCallbacks(hideTabBarRunnable);
        if (tabBar != null) tabBar.setVisibility(View.GONE);
    }

    // ================================================================ mouse

    private static boolean isMouse(MotionEvent e) {
        return e.isFromSource(InputDevice.SOURCE_MOUSE);
    }

    private static boolean isMouseKey(KeyEvent e) {
        return (e.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
    }

    private void trackMouse(MotionEvent e) {
        if (!isMouse(e)) return;
        mouseX = e.getX();
        mouseY = e.getY();
        if (mouseY <= dp(6)) {
            showTabBar();
        } else if (tabBar.getVisibility() == View.VISIBLE && mouseY > tabBar.getHeight() + dp(30)) {
            ui.removeCallbacks(hideTabBarRunnable);
            ui.postDelayed(hideTabBarRunnable, 300);
        }
    }

    private final Runnable rightLongPress = new Runnable() {
        @Override
        public void run() {
            if (!rightHeld) return;
            rightLongFired = true;
            showContextAtPointer();
        }
    };

    private void rightDown() {
        if (rightHeld) return;
        rightHeld = true;
        rightLongFired = false;
        navLockView = web;
        navLockUntil = SystemClock.uptimeMillis() + 60000;
        navLockUrl = web != null ? web.getUrl() : null;
        if (web != null) web.evaluateJavascript("window.__tvBlockNav=Date.now()+60000", null);
        ui.postDelayed(rightLongPress, RIGHT_HOLD_MS);
    }

    private void rightUp() {
        if (!rightHeld) return;
        rightHeld = false;
        ui.removeCallbacks(rightLongPress);
        if (!rightLongFired) {
            navLockUntil = 0;
            if (navLockView != null) navLockView.evaluateJavascript("window.__tvBlockNav=0", null);
            handleBack();                    // kısa sağ tık eskisi gibi "geri"
        }
    }

    /** Sağ tuşu biz yönetiyoruz; sisteme ya da sayfaya gitmesin. @return true if consumed */
    private boolean handleRightButton(MotionEvent e) {
        if (!isMouse(e)) return false;
        if (swallowRight) {
            int sa = e.getActionMasked();
            if (sa == MotionEvent.ACTION_BUTTON_RELEASE || sa == MotionEvent.ACTION_UP) swallowRight = false;
            if (sa == MotionEvent.ACTION_BUTTON_PRESS || sa == MotionEvent.ACTION_BUTTON_RELEASE
                    || sa == MotionEvent.ACTION_DOWN || sa == MotionEvent.ACTION_UP) return true;
        }
        boolean secondary = (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0;
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_BUTTON_PRESS && e.getActionButton() == MotionEvent.BUTTON_SECONDARY) {
            rightDown();
            return true;
        }
        if (a == MotionEvent.ACTION_BUTTON_RELEASE && e.getActionButton() == MotionEvent.BUTTON_SECONDARY) {
            rightUp();
            return true;
        }
        if (secondary || rightHeld) {
            if (a == MotionEvent.ACTION_DOWN && secondary) rightDown();
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) rightUp();
            return true;
        }
        return false;
    }

    private long lastWheelNav = 0;

    private void goBackPage() {
        if (web != null && web.canGoBack()) web.goBack();
    }

    private void goForwardPage() {
        if (web != null && web.canGoForward()) web.goForward();
    }

    /** Tekerleği sola/sağa yatırma: önceki / sonraki sayfa. Yan tuşlar (geri/ileri) da aynı işi yapar. */
    private boolean handleWheelTilt(MotionEvent e) {
        if (!isMouse(e)) return false;
        int a = e.getActionMasked();
        // Tekerlek tıklaması: geri
        if (a == MotionEvent.ACTION_BUTTON_PRESS && e.getActionButton() == MotionEvent.BUTTON_TERTIARY) {
            if (ctxMenu != null) hideContextMenu(); else goBackPage();
            return true;
        }
        if (a == MotionEvent.ACTION_BUTTON_RELEASE && e.getActionButton() == MotionEvent.BUTTON_TERTIARY) return true;
        if ((e.getButtonState() & MotionEvent.BUTTON_TERTIARY) != 0 && a == MotionEvent.ACTION_DOWN) {
            middleHeld = true;
            return true;
        }
        if (middleHeld) {
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) middleHeld = false;
            if (a != MotionEvent.ACTION_HOVER_MOVE) return true;
        }
        if (a == MotionEvent.ACTION_BUTTON_PRESS) {
            if (e.getActionButton() == MotionEvent.BUTTON_BACK) { goBackPage(); return true; }
            if (e.getActionButton() == MotionEvent.BUTTON_FORWARD) { goForwardPage(); return true; }
        }
        if (a != MotionEvent.ACTION_SCROLL) return false;
        float h = e.getAxisValue(MotionEvent.AXIS_HSCROLL);
        float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if (h == 0 || Math.abs(h) < Math.abs(v)) return false;
        long now = SystemClock.uptimeMillis();
        if (now - lastWheelNav > 700) {          // yatırınca art arda olay gelir; bir kez say
            lastWheelNav = now;
            if (h < 0) goBackPage(); else goForwardPage();
        }
        return true;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        trackMouse(e);
        if (handleWheelTilt(e)) return true;
        if (handleRightButton(e)) return true;
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        trackMouse(e);
        // Menü açıkken dışarı tıklanırsa sadece menüyü kapat
        if (ctxMenu != null && e.getActionMasked() == MotionEvent.ACTION_DOWN && !isInside(ctxMenu, e)) {
            hideContextMenu();
            skipUntilUp = true;
            swallowRight = (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0;
            return true;
        }
        if (skipUntilUp) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) skipUntilUp = false;
            return true;
        }
        if (handleWheelTilt(e)) return true;
        if (handleRightButton(e)) return true;
        return super.dispatchTouchEvent(e);
    }

    // ================================================================ tuşlar

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        int action = e.getAction();

        // Bazı kutular mouse sağ tuşunu doğrudan GERİ tuşu olarak gönderir.
        if (code == KeyEvent.KEYCODE_BACK && isMouseKey(e)) {
            if (action == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) rightDown();
            else if (action == KeyEvent.ACTION_UP) rightUp();
            return true;
        }

        if (code == KeyEvent.KEYCODE_MENU) {
            if (action == KeyEvent.ACTION_UP) showMenu();
            return true;
        }

        if (code == KeyEvent.KEYCODE_FORWARD) {
            if (action == KeyEvent.ACTION_UP) goForwardPage();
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

        // Tam ekran video: sağ/sol 10 sn sarar, OK durdurur/oynatır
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
        if (ctxMenu != null) {
            hideContextMenu();
        } else if (tabBar.getVisibility() == View.VISIBLE) {
            hideTabBar();
        } else if (cursorMode) {
            setCursorMode(false);
        } else if (customView != null) {
            if (customCallback != null) customCallback.onCustomViewHidden();
            removeCustomView();
        } else if (web != null && web.canGoBack()) {
            web.goBack();
        } else if (tabs.size() > 1) {
            closeTab(web);
        } else {
            showMenu();
        }
    }

    private void removeCustomView() {
        if (customView == null) return;
        root.removeView(customView);
        customView = null;
        customCallback = null;
        if (web != null) {
            web.setVisibility(View.VISIBLE);
            web.requestFocus();
        }
    }

    // ================================================================ kumandayla imleç modu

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

    // ================================================================ menü ve adres

    private void showMenu() {
        final boolean desktop = prefs.getBoolean(KEY_DESKTOP, false);
        String[] items = {
                "Ana sayfa",
                "Yenile",
                "Yeni sekme",
                "Sekmeler (" + tabs.size() + ")",
                "Bu sekmeyi kapat",
                "Adresi değiştir",
                cursorMode ? "İmleç modunu kapat" : "İmleç modunu aç",
                desktop ? "Mobil görünüme geç" : "Masaüstü görünümüne geç",
                "Çıkış"
        };
        new AlertDialog.Builder(this)
                .setTitle("Menü")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        switch (which) {
                            case 0: loadHome(); break;
                            case 1: web.reload(); break;
                            case 2: newTab(prefs.getString(KEY_URL, null)); break;
                            case 3: showTabList(); break;
                            case 4: closeTab(web); break;
                            case 5: askUrl(false); break;
                            case 6: setCursorMode(!cursorMode); break;
                            case 7:
                                prefs.edit().putBoolean(KEY_DESKTOP, !desktop).apply();
                                String ua = !desktop ? DESKTOP_UA : defaultUa;
                                for (WebView w : tabs) w.getSettings().setUserAgentString(ua);
                                web.reload();
                                break;
                            case 8: finish(); break;
                        }
                    }
                })
                .show();
    }

    private void showTabList() {
        final List<WebView> snapshot = new ArrayList<>(tabs);
        String[] names = new String[snapshot.size()];
        for (int i = 0; i < snapshot.size(); i++) {
            WebView w = snapshot.get(i);
            String t = w.getTitle();
            if (t == null || t.isEmpty()) t = w.getUrl() != null ? w.getUrl() : "Yeni sekme";
            names[i] = (w == web ? "● " : "   ") + t;
        }
        new AlertDialog.Builder(this)
                .setTitle("Sekmeler")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        switchTo(snapshot.get(which));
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
                .setPositiveButton("Kaydet", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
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
                .setNegativeButton("Vazgeç", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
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

    private boolean isNavLocked(WebView v) {
        return v == navLockView && SystemClock.uptimeMillis() < navLockUntil;
    }

    /** http/https dışındaki adresleri (intent://, market:// vb. yönlendirmeler) açma. */
    private boolean blockNonHttp(Uri uri) {
        String scheme = uri.getScheme();
        return !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
    }

    // ================================================================ yaşam döngüsü

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) web.onPause();
        CookieManager.getInstance().flush();   // girişler diske yazılsın
    }

    @Override
    protected void onStop() {
        super.onStop();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        CookieManager.getInstance().flush();
        for (WebView w : tabs) {
            root.removeView(w);
            w.destroy();
        }
        tabs.clear();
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

    // ================================================================ imleç çizimi (kumanda modu)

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
