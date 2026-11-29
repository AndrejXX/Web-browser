package hr.hudbrowser.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final String HOME_URL = "file:///android_asset/home.html";
    private static final String PREFS_NAME = "hud_browser_prefs_v1";

    private static final String UA_MODE_CHROME = "android_chrome";
    private static final String UA_MODE_GOOGLEBOT = "googlebot";
    private static final String UA_MODE_DESKTOP = "desktop";

    private static final String UA_ANDROID_CHROME = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String UA_GOOGLEBOT = "Mozilla/5.0 (Linux; Android 6.0.1; Nexus 5X Build/MMB29P) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)";
    private static final String UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final List<String> DEFAULT_TOOLBAR_ORDER = Arrays.asList(
            "back", "url", "translate", "adblock", "tabs", "menu"
    );

    private SharedPreferences prefs;
    private final Set<String> adblockHosts = new HashSet<>();
    private final List<BrowserTab> tabs = new ArrayList<>();
    private int currentTabIndex = -1;
    private String injectedScriptSource = "";
    private final ExecutorService bgExecutor = Executors.newCachedThreadPool();

    private LinearLayout rootLayout;
    private FrameLayout webContainer;
    private TextView gestureIndicator;
    private TextView pullRefreshIndicator;
    private ProgressBar progressBar;
    private View bottomDivider;
    private LinearLayout bottomBar;

    private EditText urlInput;
    private TextView btnBack;
    private TextView btnHome;
    private TextView btnBookmarks;
    private TextView btnTranslate;
    private TextView btnAdblock;
    private TextView btnDarken;
    private TextView btnTabsBadge;
    private TextView btnMenu;

    private List<String> toolbarOrder = new ArrayList<>(DEFAULT_TOOLBAR_ORDER);

    // Bottom bar gesture state (Tab Switch + Tab Switcher)
    private float barSwipeStartX = 0f;
    private float barSwipeStartY = 0f;
    private boolean barSwipeConsumed = false;

    // Edge-swipe gesture state (Back / Forward)
    private float edgeStartX = 0f;
    private float edgeStartY = 0f;
    private int edgeSide = 0; // -1 = left (Back), 1 = right (Forward)
    private boolean edgeDragging = false;

    // Pull-to-Refresh gesture state
    private float pullStartX = 0f;
    private float pullStartY = 0f;
    private boolean pullEligible = false;
    private boolean pullDragging = false;

    // Global Browser Preferences
    private boolean isDarkTheme = true;
    private boolean globalForceDark = true;
    private boolean globalAdblockEnabled = true;
    private String globalUaMode = UA_MODE_CHROME;
    private boolean globalCookieKiller = true;
    private boolean globalPopupBlocker = true;
    private boolean globalBackgroundPlay = true;
    private String translateTargetLang = "hr";

    private ActivityResultLauncher<Intent> exportBackupLauncher;
    private ActivityResultLauncher<Intent> importBackupLauncher;

    private static class HudWebView extends WebView {
        boolean backgroundPlayEnabled = true;

        public HudWebView(Context context) {
            super(context);
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            if (backgroundPlayEnabled && visibility != View.VISIBLE) {
                super.onWindowVisibilityChanged(View.VISIBLE);
            } else {
                super.onWindowVisibilityChanged(visibility);
            }
        }
    }

    private static class BrowserTab {
        final String id = UUID.randomUUID().toString();
        HudWebView webView;
        boolean incognito;
        String title = "New Tab";
        String url = HOME_URL;
        int blockedAds = 0;
        boolean isTranslated = false;
        String originalUrlBeforeTranslate = null;
    }

    // Dynamic AMOLED Wireframe (Dark) / Clean Light Palette Helpers
    private int cBg() { return isDarkTheme ? Color.parseColor("#000000") : Color.parseColor("#f8fafc"); }
    private int cSurface() { return isDarkTheme ? Color.parseColor("#050505") : Color.parseColor("#ffffff"); }
    private int cSurfaceAlt() { return isDarkTheme ? Color.parseColor("#121212") : Color.parseColor("#e2e8f0"); }
    private int cBorder() { return isDarkTheme ? Color.parseColor("#383838") : Color.parseColor("#cbd5e1"); }
    private int cPrimary() { return isDarkTheme ? Color.parseColor("#ffffff") : Color.parseColor("#0f172a"); }
    private int cOnPrimary() { return isDarkTheme ? Color.parseColor("#000000") : Color.parseColor("#ffffff"); }
    private int cSecondary() { return isDarkTheme ? Color.parseColor("#d4d4d8") : Color.parseColor("#334155"); }
    private int cIncognito() { return isDarkTheme ? Color.parseColor("#a1a1aa") : Color.parseColor("#475569"); }
    private int cDanger() { return Color.parseColor("#ef4444"); }
    private int cText() { return isDarkTheme ? Color.parseColor("#ffffff") : Color.parseColor("#0f172a"); }
    private int cMuted() { return isDarkTheme ? Color.parseColor("#8e8e93") : Color.parseColor("#64748b"); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        isDarkTheme = prefs.getBoolean("ui_dark_theme", true);
        globalForceDark = prefs.getBoolean("global_force_dark", true);
        globalAdblockEnabled = prefs.getBoolean("global_adblock", true);
        globalUaMode = prefs.getString("global_ua_mode", UA_MODE_CHROME);
        globalCookieKiller = prefs.getBoolean("global_cookie_killer", true);
        globalPopupBlocker = prefs.getBoolean("global_popup_blocker", true);
        globalBackgroundPlay = prefs.getBoolean("global_bg_play", true);
        translateTargetLang = prefs.getString("translate_target_lang", "hr");
        loadToolbarOrder();

        registerBackupLaunchers();
        loadAdblockList();
        injectedScriptSource = readAssetText("hud_inject.js");

        buildMainLayout();
        applyUiTheme();
        setupBackNavigation();

        String initialUrl = HOME_URL;
        Intent intent = getIntent();
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            initialUrl = intent.getDataString();
        }
        createNewTab(initialUrl, false, true);
    }

    private void registerBackupLaunchers() {
        exportBackupLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                        writeBackupToUri(result.getData().getData());
                    }
                }
        );

        importBackupLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                        readBackupFromUri(result.getData().getData());
                    }
                }
        );
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            createNewTab(intent.getDataString(), false, true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!globalBackgroundPlay) {
            BrowserTab t = getCurrentTab();
            if (t != null && t.webView != null) t.webView.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        BrowserTab t = getCurrentTab();
        if (t != null && t.webView != null) t.webView.onResume();
    }

    @Override
    protected void onDestroy() {
        bgExecutor.shutdownNow();
        for (BrowserTab tab : tabs) {
            if (tab.webView != null) tab.webView.destroy();
        }
        super.onDestroy();
    }

    private int dp(int val) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, val, getResources().getDisplayMetrics()
        );
    }

    private GradientDrawable pillBg(int fillColor, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    // =========================================================================
    // LAYOUT + EDGE SWIPE BACK/FORWARD + CUSTOMIZABLE BOTTOM BAR
    // =========================================================================
    private void buildMainLayout() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // 1. Gesture Container wrapping WebView (Edge-Swipe Back/Forward + Pull-to-Refresh)
        FrameLayout swipeWrapper = new FrameLayout(this) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (handleEdgeSwipe(ev, true)) return true;
                return handlePullToRefresh(ev, true);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (edgeDragging || edgeSide != 0) {
                    if (handleEdgeSwipe(ev, false)) return true;
                }
                return handlePullToRefresh(ev, false);
            }
        };

        webContainer = new FrameLayout(this);
        swipeWrapper.addView(webContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        gestureIndicator = new TextView(this);
        gestureIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        gestureIndicator.setTypeface(Typeface.DEFAULT_BOLD);
        gestureIndicator.setPadding(dp(14), dp(8), dp(14), dp(8));
        gestureIndicator.setVisibility(View.GONE);
        FrameLayout.LayoutParams gLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        gLp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        swipeWrapper.addView(gestureIndicator, gLp);

        pullRefreshIndicator = new TextView(this);
        pullRefreshIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        pullRefreshIndicator.setTypeface(Typeface.DEFAULT_BOLD);
        pullRefreshIndicator.setPadding(dp(16), dp(8), dp(16), dp(8));
        pullRefreshIndicator.setVisibility(View.GONE);
        FrameLayout.LayoutParams pLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        pLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        pLp.topMargin = dp(12);
        swipeWrapper.addView(pullRefreshIndicator, pLp);

        rootLayout.addView(swipeWrapper, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        // 2. Progress Bar above Bottom Address Bar
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setVisibility(View.GONE);
        rootLayout.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)
        ));

        // 3. Divider
        bottomDivider = new View(this);
        rootLayout.addView(bottomDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
        ));

        // 4. Bottom Address Bar (Swipe Left/Right = Switch Tabs, Swipe Up = Tab Switcher)
        bottomBar = new LinearLayout(this) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                return handleBottomBarGesture(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                return handleBottomBarGesture(ev);
            }
        };
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(dp(6), dp(7), dp(6), dp(7));

        initToolbarWidgets();
        rebuildBottomBarOrder();

        rootLayout.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
        ));

        setContentView(rootLayout);
    }

    private void initToolbarWidgets() {
        btnBack = makeBarButton("‹", 22, cText());
        btnBack.setOnClickListener(v -> triggerBackAction());
        btnBack.setOnLongClickListener(v -> {
            triggerForwardAction();
            return true;
        });

        btnHome = makeBarButton("⌂", 17, cText());
        btnHome.setOnClickListener(v -> navigateCurrentTab(HOME_URL));

        btnBookmarks = makeBarButton("★", 16, cPrimary());
        btnBookmarks.setOnClickListener(v -> showBookmarksDialog());

        urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setEllipsize(TextUtils.TruncateAt.END);
        urlInput.setHint("Search or enter URL...");
        urlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setPadding(dp(11), dp(6), dp(11), dp(6));
        urlInput.setSelectAllOnFocus(true);
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                String raw = urlInput.getText().toString().trim();
                hideKeyboard();
                urlInput.clearFocus();
                if (!raw.isEmpty()) navigateCurrentTab(raw);
                return true;
            }
            return false;
        });

        btnTranslate = makeBarButton("Aあ", 11.5f, cPrimary());
        btnTranslate.setOnClickListener(v -> toggleFullPageTranslate());
        btnTranslate.setOnLongClickListener(v -> {
            toggleTranslateLanguage();
            return true;
        });

        btnAdblock = makeBarButton("🛡", 14, cPrimary());
        btnAdblock.setOnClickListener(v -> {
            toggleGlobalAdblock();
            BrowserTab t = getCurrentTab();
            if (t != null && t.webView != null && !HOME_URL.equals(t.url)) {
                t.webView.reload();
            }
        });

        btnDarken = makeBarButton("◐", 16, cPrimary());
        btnDarken.setOnClickListener(v -> {
            BrowserTab t = getCurrentTab();
            if (t == null) return;
            String h = extractHost(t.url);
            if (!TextUtils.isEmpty(h)) {
                boolean next = !isSiteForceDark(h);
                setSiteForceDark(h, next);
                t.webView.evaluateJavascript("if(window.__hudSetForceDark){window.__hudSetForceDark(" + next + ", false);}", null);
                updateBottomBarUi();
                Toast.makeText(this, next ? "🌑 Force Dark UKLJUČEN za " + h : "☀ Force Dark ISKLJUČEN za " + h, Toast.LENGTH_SHORT).show();
            } else {
                toggleGlobalForceDark();
            }
        });
        btnDarken.setOnLongClickListener(v -> {
            toggleGlobalForceDark();
            return true;
        });

        btnTabsBadge = makeBarButton("1", 12, cText());
        btnTabsBadge.setOnClickListener(v -> showTabSwitcherDialog());

        btnMenu = makeBarButton("⋮", 20, cText());
        btnMenu.setOnClickListener(v -> showMainMenuDialog());
    }

    private void rebuildBottomBarOrder() {
        if (bottomBar == null) return;
        bottomBar.removeAllViews();

        for (String id : toolbarOrder) {
            if ("back".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(38));
                lp.setMargins(dp(1), 0, dp(2), 0);
                bottomBar.addView(btnBack, lp);
            } else if ("home".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(36));
                lp.setMargins(dp(2), 0, dp(2), 0);
                bottomBar.addView(btnHome, lp);
            } else if ("bookmarks".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(36));
                lp.setMargins(dp(2), 0, dp(2), 0);
                bottomBar.addView(btnBookmarks, lp);
            } else if ("url".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
                lp.setMargins(dp(3), 0, dp(4), 0);
                bottomBar.addView(urlInput, lp);
            } else if ("translate".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));
                lp.setMargins(dp(2), 0, dp(3), 0);
                bottomBar.addView(btnTranslate, lp);
            } else if ("adblock".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(34));
                lp.setMargins(dp(2), 0, dp(3), 0);
                bottomBar.addView(btnAdblock, lp);
            } else if ("darken".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(34));
                lp.setMargins(dp(2), 0, dp(3), 0);
                bottomBar.addView(btnDarken, lp);
            } else if ("tabs".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(32));
                lp.setMargins(dp(2), 0, dp(2), 0);
                bottomBar.addView(btnTabsBadge, lp);
            } else if ("menu".equals(id)) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(38));
                lp.setMargins(dp(1), 0, dp(1), 0);
                bottomBar.addView(btnMenu, lp);
            }
        }
        updateBottomBarUi();
    }

    private TextView makeBarButton(String label, float spSize, int textColor) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spSize);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    // Edge-Swipe Gesture Handler for Back (left edge -> right) & Forward (right edge -> left)
    private boolean handleEdgeSwipe(MotionEvent ev, boolean intercept) {
        int edgeZone = dp(54);
        int triggerDist = dp(64);
        int width = webContainer.getWidth();

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                edgeStartX = ev.getX();
                edgeStartY = ev.getY();
                edgeDragging = false;
                if (edgeStartX <= edgeZone) {
                    edgeSide = -1;
                } else if (width > 0 && edgeStartX >= width - edgeZone) {
                    edgeSide = 1;
                } else {
                    edgeSide = 0;
                }
                return false;

            case MotionEvent.ACTION_MOVE:
                if (edgeSide == 0) return false;
                float dx = ev.getX() - edgeStartX;
                float dy = ev.getY() - edgeStartY;
                float absX = Math.abs(dx);
                float absY = Math.abs(dy);

                if (!edgeDragging) {
                    boolean validDir = (edgeSide == -1 && dx > dp(22)) || (edgeSide == 1 && dx < -dp(22));
                    if (validDir && absX > absY * 1.5f) {
                        edgeDragging = true;
                        showEdgeIndicator(dx, triggerDist);
                        return true;
                    }
                    if (absY > dp(28)) {
                        edgeSide = 0;
                    }
                    return false;
                } else {
                    showEdgeIndicator(dx, triggerDist);
                    return true;
                }

            case MotionEvent.ACTION_UP:
                if (edgeDragging) {
                    float finalDx = ev.getX() - edgeStartX;
                    gestureIndicator.setVisibility(View.GONE);
                    edgeDragging = false;
                    int side = edgeSide;
                    edgeSide = 0;
                    if (side == -1 && finalDx >= triggerDist) {
                        triggerBackAction();
                    } else if (side == 1 && -finalDx >= triggerDist) {
                        triggerForwardAction();
                    }
                    return true;
                }
                edgeSide = 0;
                return false;

            case MotionEvent.ACTION_CANCEL:
                gestureIndicator.setVisibility(View.GONE);
                edgeDragging = false;
                edgeSide = 0;
                return false;

            default:
                return false;
        }
    }

    private void showEdgeIndicator(float dx, int triggerDist) {
        BrowserTab tab = getCurrentTab();
        boolean ready = Math.abs(dx) >= triggerDist;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) gestureIndicator.getLayoutParams();

        if (edgeSide == -1) {
            boolean canBack = tab != null && tab.webView != null && tab.webView.canGoBack();
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
            lp.leftMargin = Math.min(dp(28), Math.max(dp(6), (int) (dx * 0.25f)));
            lp.rightMargin = 0;
            gestureIndicator.setText(canBack ? "‹ Natrag" : "‹ Početna");
        } else {
            boolean canFwd = tab != null && tab.webView != null && tab.webView.canGoForward();
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
            lp.rightMargin = Math.min(dp(28), Math.max(dp(6), (int) (-dx * 0.25f)));
            lp.leftMargin = 0;
            gestureIndicator.setText(canFwd ? "Naprijed ›" : "Kraj ›");
        }

        gestureIndicator.setLayoutParams(lp);
        gestureIndicator.setTextColor(ready ? cOnPrimary() : cText());
        gestureIndicator.setBackground(pillBg(ready ? cPrimary() : cSurface(), cPrimary(), 1, 20));
        gestureIndicator.setVisibility(View.VISIBLE);
    }

    // Pull-to-Refresh Gesture Handler (pull downward from top when scrollY == 0)
    private boolean handlePullToRefresh(MotionEvent ev, boolean intercept) {
        int triggerDist = dp(86);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pullStartX = ev.getX();
                pullStartY = ev.getY();
                pullDragging = false;
                BrowserTab tDown = getCurrentTab();
                pullEligible = (edgeSide == 0 && tDown != null && tDown.webView != null
                        && tDown.webView.getScrollY() == 0
                        && !tDown.webView.canScrollVertically(-1));
                return false;

            case MotionEvent.ACTION_MOVE:
                if (!pullEligible || edgeDragging) return false;
                float dy = ev.getY() - pullStartY;
                float dx = ev.getX() - pullStartX;
                if (!pullDragging) {
                    if (dy > dp(26) && dy > Math.abs(dx) * 1.6f) {
                        BrowserTab tMove = getCurrentTab();
                        if (tMove != null && tMove.webView != null
                                && tMove.webView.getScrollY() == 0
                                && !tMove.webView.canScrollVertically(-1)) {
                            pullDragging = true;
                            showPullRefreshIndicator(dy, triggerDist);
                            return true;
                        } else {
                            pullEligible = false;
                            return false;
                        }
                    }
                    if (dy < -dp(12) || Math.abs(dx) > dp(26)) {
                        pullEligible = false;
                    }
                    return false;
                } else {
                    if (dy <= dp(8)) {
                        pullRefreshIndicator.setVisibility(View.GONE);
                    } else {
                        showPullRefreshIndicator(dy, triggerDist);
                    }
                    return true;
                }

            case MotionEvent.ACTION_UP:
                if (pullDragging) {
                    float finalDy = ev.getY() - pullStartY;
                    pullRefreshIndicator.setVisibility(View.GONE);
                    pullDragging = false;
                    pullEligible = false;
                    if (finalDy >= triggerDist) {
                        BrowserTab tUp = getCurrentTab();
                        if (tUp != null && tUp.webView != null) {
                            tUp.webView.reload();
                            Toast.makeText(this, "↻ Osvježavanje...", Toast.LENGTH_SHORT).show();
                        }
                    }
                    return true;
                }
                pullEligible = false;
                return false;

            case MotionEvent.ACTION_CANCEL:
                pullRefreshIndicator.setVisibility(View.GONE);
                pullDragging = false;
                pullEligible = false;
                return false;

            default:
                return false;
        }
    }

    private void showPullRefreshIndicator(float dy, int triggerDist) {
        boolean ready = dy >= triggerDist;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pullRefreshIndicator.getLayoutParams();
        lp.topMargin = Math.min(dp(56), Math.max(dp(10), (int) (dy * 0.35f)));
        pullRefreshIndicator.setLayoutParams(lp);
        pullRefreshIndicator.setText(ready ? "↻ Pusti za osvježenje" : "↓ Povuci za osvježenje");
        pullRefreshIndicator.setTextColor(ready ? cOnPrimary() : cText());
        pullRefreshIndicator.setBackground(pillBg(ready ? cPrimary() : cSurface(), cPrimary(), 1, 20));
        pullRefreshIndicator.setVisibility(View.VISIBLE);
    }

    private void triggerBackAction() {
        BrowserTab t = getCurrentTab();
        if (t != null && t.webView.canGoBack()) {
            t.webView.goBack();
        } else if (t != null && !HOME_URL.equals(t.url)) {
            navigateCurrentTab(HOME_URL);
        }
    }

    private void triggerForwardAction() {
        BrowserTab t = getCurrentTab();
        if (t != null && t.webView.canGoForward()) {
            t.webView.goForward();
        } else {
            Toast.makeText(this, "Nema sljedeće stranice", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean handleBottomBarGesture(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                barSwipeStartX = ev.getRawX();
                barSwipeStartY = ev.getRawY();
                barSwipeConsumed = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (barSwipeConsumed) return true;
                float dx = ev.getRawX() - barSwipeStartX;
                float dy = ev.getRawY() - barSwipeStartY;
                float absX = Math.abs(dx);
                float absY = Math.abs(dy);
                if (absX > dp(46) && absX > absY * 1.4f) {
                    barSwipeConsumed = true;
                    if (dx < 0) switchRelativeTab(1);
                    else switchRelativeTab(-1);
                    return true;
                }
                if (dy < -dp(44) && absY > absX * 1.4f) {
                    barSwipeConsumed = true;
                    showTabSwitcherDialog();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = barSwipeConsumed;
                barSwipeConsumed = false;
                return was;
            default:
                return false;
        }
    }

    private void switchRelativeTab(int delta) {
        if (tabs.size() <= 1) {
            Toast.makeText(this, "Otvoren je samo 1 tab", Toast.LENGTH_SHORT).show();
            return;
        }
        int next = (currentTabIndex + delta + tabs.size()) % tabs.size();
        selectTab(next);
        BrowserTab t = getCurrentTab();
        if (t != null) {
            String label = TextUtils.isEmpty(t.title) ? extractHost(t.url) : t.title;
            Toast.makeText(this, "Tab " + (next + 1) + "/" + tabs.size() + ": " + label, Toast.LENGTH_SHORT).show();
        }
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                BrowserTab tab = getCurrentTab();
                if (tab != null && tab.webView != null && tab.webView.canGoBack()) {
                    tab.webView.goBack();
                } else if (tabs.size() > 1) {
                    closeTab(currentTabIndex);
                } else {
                    finish();
                }
            }
        });
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    // =========================================================================
    // DARK / LIGHT UI THEME SWITCH
    // =========================================================================
    private void applyUiTheme() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(cBg());
        window.setNavigationBarColor(cSurface());
        WindowInsetsControllerCompat wic = WindowCompat.getInsetsController(window, window.getDecorView());
        if (wic != null) {
            wic.setAppearanceLightStatusBars(!isDarkTheme);
            wic.setAppearanceLightNavigationBars(!isDarkTheme);
        }

        if (rootLayout != null) rootLayout.setBackgroundColor(cBg());
        if (webContainer != null) webContainer.setBackgroundColor(cBg());
        if (bottomBar != null) bottomBar.setBackgroundColor(cSurface());
        if (bottomDivider != null) bottomDivider.setBackgroundColor(cBorder());
        if (btnBack != null) btnBack.setTextColor(cText());
        if (btnHome != null) btnHome.setTextColor(cText());
        if (btnMenu != null) btnMenu.setTextColor(cText());
        if (btnBookmarks != null) btnBookmarks.setTextColor(cPrimary());
        if (urlInput != null) {
            urlInput.setTextColor(cText());
            urlInput.setHintTextColor(cMuted());
        }

        for (BrowserTab t : tabs) {
            if (t.webView != null && HOME_URL.equals(t.url)) {
                t.webView.evaluateJavascript("if(window.__hudSetUiTheme){window.__hudSetUiTheme(" + isDarkTheme + ");}", null);
            }
        }
        updateBottomBarUi();
    }

    private void toggleGlobalAdblock() {
        globalAdblockEnabled = !globalAdblockEnabled;
        prefs.edit().putBoolean("global_adblock", globalAdblockEnabled).apply();
        updateBottomBarUi();
        for (BrowserTab t : tabs) {
            if (t.webView != null && HOME_URL.equals(t.url)) {
                t.webView.evaluateJavascript("if(window.__hudSetAdblockBadge){window.__hudSetAdblockBadge(" + globalAdblockEnabled + ");}", null);
            }
        }
        Toast.makeText(this, globalAdblockEnabled ? "🛡 AdBlocker UKLJUČEN" : "🛡 AdBlocker ISKLJUČEN", Toast.LENGTH_SHORT).show();
    }

    private void toggleGlobalForceDark() {
        globalForceDark = !globalForceDark;
        prefs.edit().putBoolean("global_force_dark", globalForceDark).apply();
        applyForceDarkToAllTabs();
        updateBottomBarUi();
        Toast.makeText(this,
                globalForceDark ? "🌑 Force Dark (Smart Darken) UKLJUČEN" : "☀ Force Dark ISKLJUČEN",
                Toast.LENGTH_SHORT).show();
    }

    private void applyForceDarkToAllTabs() {
        for (BrowserTab t : tabs) {
            if (t.webView != null && !HOME_URL.equals(t.url)) {
                String h = extractHost(t.url);
                boolean dark = isSiteForceDark(h);
                boolean smart = !hasSiteForceDarkOverride(h);
                t.webView.evaluateJavascript("if(window.__hudSetForceDark){window.__hudSetForceDark(" + dark + ", " + smart + ");}", null);
            }
        }
    }

    // =========================================================================
    // TAB LIFECYCLE & WEBVIEW CONFIGURATION
    // =========================================================================
    @SuppressLint("SetJavaScriptEnabled")
    private void createNewTab(String url, boolean incognito, boolean switchToIt) {
        BrowserTab tab = new BrowserTab();
        tab.incognito = incognito;
        tab.url = url;
        tab.title = incognito ? "Incognito" : "New Tab";

        HudWebView wv = new HudWebView(this);
        wv.backgroundPlayEnabled = globalBackgroundPlay;
        wv.setBackgroundColor(cBg());
        wv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(!incognito);
        s.setDatabaseEnabled(!incognito);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        if (incognito) {
            s.setCacheMode(WebSettings.LOAD_NO_CACHE);
            s.setSaveFormData(false);
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, false);
        } else {
            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
        }

        tab.webView = wv;
        wv.addJavascriptInterface(new HudJsBridge(tab), "HudBridge");

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                try {
                    Uri reqUri = request.getUrl();
                    if (reqUri != null && reqUri.getHost() != null) {
                        String reqHost = reqUri.getHost().toLowerCase(Locale.ROOT);
                        String pageHost = extractHost(tab.url);
                        if (globalAdblockEnabled && isSiteAdblockEnabled(pageHost) && isAdHost(reqHost)) {
                            tab.blockedAds++;
                            return new WebResourceResponse(
                                    "text/plain", "utf-8", new ByteArrayInputStream(new byte[0])
                            );
                        }
                    }
                } catch (Exception ignored) {}
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
                if ("http".equals(scheme) || "https".equals(scheme) || "file".equals(scheme)) {
                    String host = extractHost(uri.toString());
                    applyPerSiteSettingsBeforeLoad(tab, host);
                    return false;
                }
                if (globalPopupBlocker) {
                    Toast.makeText(MainActivity.this, "Blokirano preusmjeravanje: " + scheme + "://", Toast.LENGTH_SHORT).show();
                    return true;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String loadedUrl, Bitmap favicon) {
                tab.url = loadedUrl;
                tab.blockedAds = 0;
                if (!loadedUrl.contains("translate.google.com/translate") && !loadedUrl.contains(".translate.goog")) {
                    tab.isTranslated = false;
                }
                if (tab == getCurrentTab()) updateBottomBarUi();
            }

            @Override
            public void onPageFinished(WebView view, String loadedUrl) {
                tab.url = loadedUrl;
                if (view.getTitle() != null && !view.getTitle().isEmpty()) {
                    tab.title = view.getTitle();
                }

                if (HOME_URL.equals(loadedUrl)) {
                    view.evaluateJavascript("if(window.__hudSetUiTheme){window.__hudSetUiTheme(" + isDarkTheme + ");}", null);
                    view.evaluateJavascript("if(window.__hudSetAdblockBadge){window.__hudSetAdblockBadge(" + globalAdblockEnabled + ");}", null);
                } else {
                    injectHudScript(tab);
                    if (!tab.incognito && !loadedUrl.contains("translate.google.com/translate")) {
                        recordHistory(tab.title, loadedUrl);
                    }
                }

                String host = extractHost(loadedUrl);
                if (!TextUtils.isEmpty(host) && isSiteAutoTranslate(host)
                        && !tab.isTranslated
                        && !loadedUrl.contains("translate.google.com")
                        && !loadedUrl.contains(".translate.goog")) {
                    translateTabUrl(tab, loadedUrl);
                }

                if (tab == getCurrentTab()) updateBottomBarUi();
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (tab == getCurrentTab()) {
                    if (newProgress >= 100) {
                        progressBar.setVisibility(View.GONE);
                    } else {
                        progressBar.setVisibility(View.VISIBLE);
                        progressBar.setProgress(newProgress);
                    }
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (!TextUtils.isEmpty(title)) tab.title = title;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                if (globalPopupBlocker && !isUserGesture) {
                    tab.blockedAds++;
                    return false;
                }
                WebView.HitTestResult res = view.getHitTestResult();
                String extra = res != null ? res.getExtra() : null;
                if (!TextUtils.isEmpty(extra) && (extra.startsWith("http://") || extra.startsWith("https://"))) {
                    createNewTab(extra, tab.incognito, true);
                    return true;
                }
                return false;
            }
        });

        wv.setDownloadListener((downloadUrl, userAgent, contentDisposition, mimetype, contentLength) ->
                startNativeDownload(downloadUrl, userAgent, contentDisposition, mimetype));

        tabs.add(tab);
        webContainer.addView(wv);
        wv.setVisibility(View.GONE);

        String host = extractHost(url);
        applyPerSiteSettingsBeforeLoad(tab, host);
        wv.loadUrl(url);

        if (switchToIt || currentTabIndex < 0) {
            selectTab(tabs.size() - 1);
        } else {
            updateBottomBarUi();
        }
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        for (int i = 0; i < tabs.size(); i++) {
            tabs.get(i).webView.setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        currentTabIndex = index;
        updateBottomBarUi();
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        BrowserTab removed = tabs.remove(index);
        webContainer.removeView(removed.webView);
        if (removed.incognito) {
            removed.webView.clearCache(true);
            removed.webView.clearHistory();
        }
        removed.webView.destroy();

        if (tabs.isEmpty()) {
            createNewTab(HOME_URL, false, true);
            return;
        }
        selectTab(Math.min(index, tabs.size() - 1));
    }

    private BrowserTab getCurrentTab() {
        return (currentTabIndex >= 0 && currentTabIndex < tabs.size()) ? tabs.get(currentTabIndex) : null;
    }

    private void navigateCurrentTab(String rawInput) {
        BrowserTab tab = getCurrentTab();
        if (tab == null) return;
        String finalUrl = normalizeInputToUrl(rawInput);
        String host = extractHost(finalUrl);
        applyPerSiteSettingsBeforeLoad(tab, host);
        tab.webView.loadUrl(finalUrl);
    }

    private String normalizeInputToUrl(String raw) {
        String s = raw.trim();
        if (s.startsWith("file://") || s.startsWith("http://") || s.startsWith("https://")) return s;
        if (!s.contains(" ") && s.contains(".")) return "https://" + s;
        try {
            return "https://www.google.com/search?q=" + URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return "https://www.google.com";
        }
    }

    private void updateBottomBarUi() {
        BrowserTab tab = getCurrentTab();
        if (tab == null) return;

        if (!urlInput.hasFocus()) {
            if (HOME_URL.equals(tab.url)) {
                urlInput.setText("");
                urlInput.setHint(tab.incognito ? "Incognito search or URL..." : "Search or enter URL...");
            } else {
                urlInput.setText(tab.url);
            }
        }

        int accent = tab.incognito ? cIncognito() : cPrimary();
        btnTabsBadge.setText(String.valueOf(tabs.size()));
        btnTabsBadge.setTextColor(cText());
        btnTabsBadge.setBackground(pillBg(cSurfaceAlt(), tab.incognito ? cIncognito() : cSecondary(), 1, 9));

        urlInput.setBackground(pillBg(cBg(), tab.incognito ? cIncognito() : cBorder(), 1, 20));

        btnTranslate.setTextColor(tab.isTranslated ? cOnPrimary() : accent);
        btnTranslate.setBackground(pillBg(tab.isTranslated ? accent : cSurfaceAlt(), accent, 1, 11));

        String host = extractHost(tab.url);
        boolean adOn = globalAdblockEnabled && isSiteAdblockEnabled(host);
        btnAdblock.setAlpha(adOn ? 1.0f : 0.45f);
        btnAdblock.setBackground(pillBg(cSurfaceAlt(), adOn ? cPrimary() : cDanger(), 1, 11));

        boolean darkOn = TextUtils.isEmpty(host) ? globalForceDark : isSiteForceDark(host);
        btnDarken.setTextColor(darkOn ? cOnPrimary() : cMuted());
        btnDarken.setBackground(pillBg(darkOn ? cPrimary() : cSurfaceAlt(), darkOn ? cPrimary() : cBorder(), 1, 11));
    }

    private void injectHudScript(BrowserTab tab) {
        if (tab == null || tab.webView == null || TextUtils.isEmpty(injectedScriptSource)) return;
        tab.webView.evaluateJavascript(injectedScriptSource, null);
    }

    // =========================================================================
    // PER-SITE SETTINGS & 3-WAY USER AGENT (Android Chrome / Googlebot / Desktop)
    // =========================================================================
    private String extractHost(String url) {
        if (TextUtils.isEmpty(url) || url.startsWith("file://")) return "";
        try {
            Uri u = Uri.parse(url);
            String h = u.getHost();
            if (h == null) return "";
            h = h.toLowerCase(Locale.ROOT);
            if (h.startsWith("www.")) h = h.substring(4);
            return h;
        } catch (Exception e) {
            return "";
        }
    }

    private String getEffectiveUaMode(String host) {
        if (!TextUtils.isEmpty(host) && prefs.contains("site_ua_" + host)) {
            return prefs.getString("site_ua_" + host, globalUaMode);
        }
        return globalUaMode;
    }

    private String resolveUaString(String uaMode) {
        if (UA_MODE_GOOGLEBOT.equals(uaMode)) return UA_GOOGLEBOT;
        if (UA_MODE_DESKTOP.equals(uaMode)) return UA_DESKTOP;
        return UA_ANDROID_CHROME;
    }

    private void setUaModeForCurrentContext(String host, String uaMode) {
        if (!TextUtils.isEmpty(host)) {
            prefs.edit().putString("site_ua_" + host, uaMode).apply();
        } else {
            globalUaMode = uaMode;
            prefs.edit().putString("global_ua_mode", uaMode).apply();
        }
    }

    private boolean isSiteAdblockEnabled(String host) {
        if (TextUtils.isEmpty(host)) return true;
        return prefs.getBoolean("site_adblock_" + host, true);
    }

    private void setSiteAdblockEnabled(String host, boolean enabled) {
        if (!TextUtils.isEmpty(host)) prefs.edit().putBoolean("site_adblock_" + host, enabled).apply();
    }

    private boolean hasSiteForceDarkOverride(String host) {
        return !TextUtils.isEmpty(host) && prefs.contains("site_dark_" + host);
    }

    private boolean isSiteForceDark(String host) {
        if (TextUtils.isEmpty(host)) return false;
        if (prefs.contains("site_dark_" + host)) {
            return prefs.getBoolean("site_dark_" + host, globalForceDark);
        }
        return globalForceDark;
    }

    private void setSiteForceDark(String host, boolean enabled) {
        if (!TextUtils.isEmpty(host)) prefs.edit().putBoolean("site_dark_" + host, enabled).apply();
    }

    private boolean isSiteAutoTranslate(String host) {
        return !TextUtils.isEmpty(host) && prefs.getBoolean("site_autotrans_" + host, false);
    }

    private void setSiteAutoTranslate(String host, boolean enabled) {
        if (!TextUtils.isEmpty(host)) prefs.edit().putBoolean("site_autotrans_" + host, enabled).apply();
    }

    private JSONArray getSiteBlockedSelectors(String host) {
        if (TextUtils.isEmpty(host)) return new JSONArray();
        try {
            return new JSONArray(prefs.getString("site_blocks_" + host, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveSiteBlockedSelectors(String host, JSONArray arr) {
        if (!TextUtils.isEmpty(host)) {
            prefs.edit().putString("site_blocks_" + host, arr.toString()).apply();
        }
    }

    private void applyPerSiteSettingsBeforeLoad(BrowserTab tab, String host) {
        if (tab == null || tab.webView == null) return;
        WebSettings s = tab.webView.getSettings();
        String uaMode = getEffectiveUaMode(host);
        s.setUserAgentString(resolveUaString(uaMode));

        // Disable WebView's algorithmic darkening so our Smart Darken CSS engine handles
        // non-dark sites cleanly across all Android versions without double-inversion.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, false);
        }
    }

    // =========================================================================
    // TOOLBAR ICON ORDER STORAGE & CUSTOMIZER DIALOG
    // =========================================================================
    private void loadToolbarOrder() {
        String raw = prefs.getString("toolbar_order_v1", "");
        if (!TextUtils.isEmpty(raw)) {
            try {
                JSONArray arr = new JSONArray(raw);
                List<String> loaded = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    String item = arr.optString(i);
                    if (!TextUtils.isEmpty(item) && !loaded.contains(item)) loaded.add(item);
                }
                if (loaded.contains("url") && loaded.contains("menu")) {
                    toolbarOrder = loaded;
                    return;
                }
            } catch (Exception ignored) {}
        }
        toolbarOrder = new ArrayList<>(DEFAULT_TOOLBAR_ORDER);
    }

    private void saveToolbarOrder() {
        JSONArray arr = new JSONArray();
        for (String s : toolbarOrder) arr.put(s);
        prefs.edit().putString("toolbar_order_v1", arr.toString()).apply();
    }

    private String toolbarLabelFor(String id) {
        switch (id) {
            case "back": return "‹ Natrag / Naprijed";
            case "home": return "⌂ Početna (Speed Dial)";
            case "bookmarks": return "★ Bookmarks";
            case "url": return "🔎 Adresna traka (URL)";
            case "translate": return "Aあ Google Translate";
            case "adblock": return "🛡 AdBlocker prekidač";
            case "darken": return "◐ Force Dark (web)";
            case "tabs": return "❏ Broj tabova";
            case "menu": return "⋮ Izbornik";
            default: return id;
        }
    }

    private void showToolbarCustomizerDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(cSurface());
        box.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView hdr = new TextView(this);
        hdr.setText("RAZMJEŠTAJ IKONA DONJE TRAKE");
        hdr.setTextColor(cPrimary());
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        hdr.setPadding(0, 0, 0, dp(8));
        box.addView(hdr);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        Runnable[] refreshHolder = new Runnable[1];
        refreshHolder[0] = () -> {
            list.removeAllViews();
            for (int i = 0; i < toolbarOrder.size(); i++) {
                final int idx = i;
                final String id = toolbarOrder.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(7), dp(8), dp(7));
                row.setBackground(pillBg(cBg(), cBorder(), 1, 10));

                TextView tv = new TextView(this);
                tv.setText((i + 1) + ". " + toolbarLabelFor(id));
                tv.setTextColor(cText());
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnLeft = makeBarButton("↑", 15, cSecondary());
                btnLeft.setBackground(pillBg(cSurfaceAlt(), cBorder(), 1, 8));
                btnLeft.setOnClickListener(v -> {
                    if (idx > 0) {
                        String tmp = toolbarOrder.get(idx - 1);
                        toolbarOrder.set(idx - 1, id);
                        toolbarOrder.set(idx, tmp);
                        saveToolbarOrder();
                        rebuildBottomBarOrder();
                        refreshHolder[0].run();
                    }
                });
                LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(dp(30), dp(28));
                lLp.setMargins(dp(4), 0, dp(4), 0);
                row.addView(btnLeft, lLp);

                TextView btnRight = makeBarButton("↓", 15, cSecondary());
                btnRight.setBackground(pillBg(cSurfaceAlt(), cBorder(), 1, 8));
                btnRight.setOnClickListener(v -> {
                    if (idx < toolbarOrder.size() - 1) {
                        String tmp = toolbarOrder.get(idx + 1);
                        toolbarOrder.set(idx + 1, id);
                        toolbarOrder.set(idx, tmp);
                        saveToolbarOrder();
                        rebuildBottomBarOrder();
                        refreshHolder[0].run();
                    }
                });
                row.addView(btnRight, new LinearLayout.LayoutParams(dp(30), dp(28)));

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                rLp.setMargins(0, 0, 0, dp(5));
                list.addView(row, rLp);
            }

            // Optional extra icons toggle
            addSectionDivider(list, "DODATNE IKONE NA DONJOJ TRACI");
            addSwitchRow(list, "Prikaži ikonu ⌂ Početna", toolbarOrder.contains("home"), checked -> {
                if (checked && !toolbarOrder.contains("home")) toolbarOrder.add(0, "home");
                else if (!checked) toolbarOrder.remove("home");
                saveToolbarOrder();
                rebuildBottomBarOrder();
                refreshHolder[0].run();
            });
            addSwitchRow(list, "Prikaži ikonu ★ Bookmarks", toolbarOrder.contains("bookmarks"), checked -> {
                if (checked && !toolbarOrder.contains("bookmarks")) toolbarOrder.add(toolbarOrder.size() - 1, "bookmarks");
                else if (!checked) toolbarOrder.remove("bookmarks");
                saveToolbarOrder();
                rebuildBottomBarOrder();
                refreshHolder[0].run();
            });
            addSwitchRow(list, "Prikaži ikonu ◐ Force Dark (web)", toolbarOrder.contains("darken"), checked -> {
                if (checked && !toolbarOrder.contains("darken")) toolbarOrder.add(toolbarOrder.size() - 1, "darken");
                else if (!checked) toolbarOrder.remove("darken");
                saveToolbarOrder();
                rebuildBottomBarOrder();
                refreshHolder[0].run();
            });
        };

        refreshHolder[0].run();
        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(330)));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(10), 0, 0);

        Button btnReset = makePillActionButton("Zadani raspored", cSurfaceAlt(), cText());
        btnReset.setOnClickListener(v -> {
            toolbarOrder = new ArrayList<>(DEFAULT_TOOLBAR_ORDER);
            saveToolbarOrder();
            rebuildBottomBarOrder();
            refreshHolder[0].run();
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        rLp.setMargins(0, 0, dp(6), 0);
        footer.addView(btnReset, rLp);

        Button btnDone = makePillActionButton("Gotovo", cPrimary(), cOnPrimary());
        btnDone.setOnClickListener(v -> dialog.dismiss());
        footer.addView(btnDone, new LinearLayout.LayoutParams(0, dp(38), 1f));

        box.addView(footer);
        dialog.show();
    }

    // =========================================================================
    // PASSWORD MANAGER (STORAGE + AUTO-SAVE + AUTO-FILL + FULL MANAGER UI)
    // =========================================================================
    private JSONArray getPasswordsArray() {
        try {
            return new JSONArray(prefs.getString("passwords_v1", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void savePasswordsArray(JSONArray arr) {
        prefs.edit().putString("passwords_v1", arr.toString()).apply();
    }

    private void upsertPassword(String host, String username, String password) {
        JSONArray arr = getPasswordsArray();
        JSONArray next = new JSONArray();
        boolean updated = false;
        String cleanHost = host == null ? "" : host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (cleanHost.equalsIgnoreCase(o.optString("host")) && username.equals(o.optString("username"))) {
                try {
                    o.put("password", password);
                    o.put("updatedAt", System.currentTimeMillis());
                    next.put(o);
                    updated = true;
                } catch (Exception ignored) {}
            } else {
                next.put(o);
            }
        }
        if (!updated) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", UUID.randomUUID().toString());
                o.put("host", cleanHost);
                o.put("username", username);
                o.put("password", password);
                o.put("updatedAt", System.currentTimeMillis());
                next.put(o);
            } catch (Exception ignored) {}
        }
        savePasswordsArray(next);
    }

    private boolean isPasswordAlreadySaved(String host, String username, String password) {
        JSONArray arr = getPasswordsArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && host.equalsIgnoreCase(o.optString("host"))
                    && username.equals(o.optString("username"))
                    && password.equals(o.optString("password"))) {
                return true;
            }
        }
        return false;
    }

    private JSONArray getCredentialsForHostArray(String host) {
        JSONArray out = new JSONArray();
        if (TextUtils.isEmpty(host)) return out;
        JSONArray arr = getPasswordsArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && host.equalsIgnoreCase(o.optString("host"))) {
                out.put(o);
            }
        }
        return out;
    }

    private void showSavePasswordPrompt(String host, String username, String password) {
        if (TextUtils.isEmpty(host) || TextUtils.isEmpty(password)) return;
        if (isPasswordAlreadySaved(host, username, password)) return;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(cSurface());
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView title = new TextView(this);
        title.setText("🔑 Spremiti lozinku za " + host + "?");
        title.setTextColor(cPrimary());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        title.setPadding(0, 0, 0, dp(10));
        box.addView(title);

        EditText etUser = styledDialogInput("Korisničko ime / Email", username, false);
        box.addView(etUser, marginBottom(dp(8)));

        EditText etPass = styledDialogInput("Lozinka", password, true);
        box.addView(etPass, marginBottom(dp(12)));

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button btnNo = makePillActionButton("Ne", cSurfaceAlt(), cText());
        btnNo.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        nLp.setMargins(0, 0, dp(6), 0);
        btns.addView(btnNo, nLp);

        Button btnSave = makePillActionButton("Spremi", cPrimary(), cOnPrimary());
        btnSave.setOnClickListener(v -> {
            upsertPassword(host, etUser.getText().toString().trim(), etPass.getText().toString());
            dialog.dismiss();
            Toast.makeText(this, "Lozinka spremljena za " + host, Toast.LENGTH_SHORT).show();
        });
        btns.addView(btnSave, new LinearLayout.LayoutParams(0, dp(38), 1f));

        box.addView(btns);
        dialog.show();
    }

    private void showAutofillAccountPicker(BrowserTab tab, String host) {
        JSONArray creds = getCredentialsForHostArray(host);
        if (creds.length() == 0) return;

        String[] labels = new String[creds.length()];
        for (int i = 0; i < creds.length(); i++) {
            JSONObject o = creds.optJSONObject(i);
            String u = o != null ? o.optString("username") : "";
            labels[i] = TextUtils.isEmpty(u) ? ("Račun #" + (i + 1)) : u;
        }

        new AlertDialog.Builder(this)
                .setTitle("Odaberi račun za " + host)
                .setItems(labels, (d, which) -> {
                    JSONObject chosen = creds.optJSONObject(which);
                    if (chosen != null && tab.webView != null) {
                        String u = chosen.optString("username", "");
                        String p = chosen.optString("password", "");
                        tab.webView.evaluateJavascript(
                                "if(window.__hudFillCredentials){window.__hudFillCredentials(" + JSONObject.quote(u) + "," + JSONObject.quote(p) + ");}",
                                null
                        );
                    }
                })
                .show();
    }

    private void showPasswordManagerDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(cSurface());
        box.setPadding(dp(14), dp(14), dp(14), dp(14));

        JSONArray arr = getPasswordsArray();

        TextView hdr = new TextView(this);
        hdr.setText("🔑 PASSWORD MANAGER (" + arr.length() + ")");
        hdr.setTextColor(cPrimary());
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hdr.setPadding(0, 0, 0, dp(10));
        box.addView(hdr);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        if (arr.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("Nema spremljenih lozinki.\nPrijavi se na bilo koju stranicu ili dodaj ručno ispod.");
            empty.setTextColor(cMuted());
            empty.setPadding(dp(6), dp(16), dp(6), dp(16));
            list.addView(empty);
        } else {
            BrowserTab curTab = getCurrentTab();
            String curHost = curTab != null ? extractHost(curTab.url) : "";
            for (int i = 0; i < arr.length(); i++) {
                final int idx = i;
                final JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                final String h = item.optString("host");
                final String u = item.optString("username");
                final String p = item.optString("password");

                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(10), dp(9), dp(10), dp(9));
                card.setBackground(pillBg(cBg(), cBorder(), 1, 12));

                TextView tvHost = new TextView(this);
                tvHost.setText(h);
                tvHost.setTextColor(cPrimary());
                tvHost.setTypeface(Typeface.DEFAULT_BOLD);
                tvHost.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                card.addView(tvHost);

                TextView tvUser = new TextView(this);
                tvUser.setText("Korisnik: " + (TextUtils.isEmpty(u) ? "-" : u));
                tvUser.setTextColor(cText());
                tvUser.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                card.addView(tvUser);

                final boolean[] visible = {false};
                TextView tvPass = new TextView(this);
                tvPass.setText("Lozinka: ••••••••");
                tvPass.setTextColor(cMuted());
                tvPass.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                tvPass.setPadding(0, dp(2), 0, dp(6));
                card.addView(tvPass);

                LinearLayout actRow = new LinearLayout(this);
                actRow.setOrientation(LinearLayout.HORIZONTAL);

                addQuickBtn(actRow, "Prikaži", v -> {
                    visible[0] = !visible[0];
                    tvPass.setText("Lozinka: " + (visible[0] ? p : "••••••••"));
                });
                addQuickBtn(actRow, "Kopiraj", v -> {
                    copyToClipboard("Lozinka", p);
                    Toast.makeText(this, "Lozinka kopirana", Toast.LENGTH_SHORT).show();
                });
                if (!TextUtils.isEmpty(curHost) && curTab != null && curTab.webView != null) {
                    addQuickBtn(actRow, "Popuni", v -> {
                        dialog.dismiss();
                        curTab.webView.evaluateJavascript(
                                "if(window.__hudFillCredentials){window.__hudFillCredentials(" + JSONObject.quote(u) + "," + JSONObject.quote(p) + ");}",
                                null
                        );
                    });
                }
                addQuickBtn(actRow, "Briši", v -> {
                    JSONArray updated = new JSONArray();
                    for (int k = 0; k < arr.length(); k++) {
                        if (k != idx) updated.put(arr.opt(k));
                    }
                    savePasswordsArray(updated);
                    dialog.dismiss();
                    showPasswordManagerDialog();
                });

                card.addView(actRow);
                list.addView(card, marginBottom(dp(7)));
            }
        }

        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(10), 0, 0);

        Button btnAdd = makePillActionButton("+ Dodaj lozinku", cPrimary(), cOnPrimary());
        btnAdd.setOnClickListener(v -> {
            dialog.dismiss();
            showManualAddPasswordDialog();
        });
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        aLp.setMargins(0, 0, dp(6), 0);
        footer.addView(btnAdd, aLp);

        Button btnClose = makePillActionButton("Zatvori", cSurfaceAlt(), cText());
        btnClose.setOnClickListener(v -> dialog.dismiss());
        footer.addView(btnClose, new LinearLayout.LayoutParams(0, dp(38), 1f));

        box.addView(footer);
        dialog.show();
    }

    private void showManualAddPasswordDialog() {
        BrowserTab tab = getCurrentTab();
        String defaultHost = tab != null ? extractHost(tab.url) : "";

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(cSurface());
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView title = new TextView(this);
        title.setText("Dodaj novu lozinku");
        title.setTextColor(cPrimary());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        title.setPadding(0, 0, 0, dp(10));
        box.addView(title);

        EditText etHost = styledDialogInput("Domena (npr. github.com)", defaultHost, false);
        EditText etUser = styledDialogInput("Korisničko ime / Email", "", false);
        EditText etPass = styledDialogInput("Lozinka", "", true);
        box.addView(etHost, marginBottom(dp(8)));
        box.addView(etUser, marginBottom(dp(8)));
        box.addView(etPass, marginBottom(dp(12)));

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button btnCancel = makePillActionButton("Odustani", cSurfaceAlt(), cText());
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        cLp.setMargins(0, 0, dp(6), 0);
        btns.addView(btnCancel, cLp);

        Button btnSave = makePillActionButton("Spremi", cPrimary(), cOnPrimary());
        btnSave.setOnClickListener(v -> {
            String h = etHost.getText().toString().trim();
            String u = etUser.getText().toString().trim();
            String p = etPass.getText().toString();
            if (TextUtils.isEmpty(h) || TextUtils.isEmpty(p)) {
                Toast.makeText(this, "Upiši domenu i lozinku", Toast.LENGTH_SHORT).show();
                return;
            }
            upsertPassword(h, u, p);
            dialog.dismiss();
            showPasswordManagerDialog();
        });
        btns.addView(btnSave, new LinearLayout.LayoutParams(0, dp(38), 1f));

        box.addView(btns);
        dialog.show();
    }

    // =========================================================================
    // BOOKMARKS & HISTORY MANAGEMENT
    // =========================================================================
    private JSONArray getBookmarksArray() {
        try {
            return new JSONArray(prefs.getString("bookmarks_v1", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveBookmarksArray(JSONArray arr) {
        prefs.edit().putString("bookmarks_v1", arr.toString()).apply();
    }

    private boolean isBookmarked(String url) {
        if (TextUtils.isEmpty(url)) return false;
        JSONArray arr = getBookmarksArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && url.equals(o.optString("url"))) return true;
        }
        return false;
    }

    private void toggleBookmark(String title, String url) {
        if (TextUtils.isEmpty(url) || HOME_URL.equals(url)) return;
        JSONArray arr = getBookmarksArray();
        if (isBookmarked(url)) {
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !url.equals(o.optString("url"))) next.put(o);
            }
            saveBookmarksArray(next);
            Toast.makeText(this, "Uklonjeno iz Bookmarks", Toast.LENGTH_SHORT).show();
        } else {
            try {
                JSONObject o = new JSONObject();
                o.put("title", TextUtils.isEmpty(title) ? extractHost(url) : title);
                o.put("url", url);
                o.put("addedAt", System.currentTimeMillis());
                arr.put(o);
                saveBookmarksArray(arr);
                Toast.makeText(this, "★ Spremljeno u Bookmarks", Toast.LENGTH_SHORT).show();
            } catch (Exception ignored) {}
        }
    }

    private void showBookmarksDialog() {
        JSONArray arr = getBookmarksArray();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(cSurface());
        box.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView hdr = new TextView(this);
        hdr.setText("★ BOOKMARKS (" + arr.length() + ")");
        hdr.setTextColor(cPrimary());
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hdr.setPadding(0, 0, 0, dp(10));
        box.addView(hdr);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        if (arr.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("Nema spremljenih oznaka (Bookmarks).");
            empty.setTextColor(cMuted());
            empty.setPadding(dp(6), dp(16), dp(6), dp(16));
            list.addView(empty);
        } else {
            for (int i = arr.length() - 1; i >= 0; i--) {
                final int idx = i;
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                final String t = o.optString("title", "Bookmark");
                final String u = o.optString("url", "");

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(8), dp(9));
                row.setBackground(pillBg(cBg(), cBorder(), 1, 11));

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView tvT = new TextView(this);
                tvT.setText(t);
                tvT.setTextColor(cText());
                tvT.setTypeface(Typeface.DEFAULT_BOLD);
                tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                tvT.setSingleLine(true);
                tvT.setEllipsize(TextUtils.TruncateAt.END);

                TextView tvU = new TextView(this);
                tvU.setText(u);
                tvU.setTextColor(cMuted());
                tvU.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                tvU.setSingleLine(true);
                tvU.setEllipsize(TextUtils.TruncateAt.END);

                info.addView(tvT);
                info.addView(tvU);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView del = makeBarButton("×", 18, cDanger());
                del.setOnClickListener(v -> {
                    JSONArray next = new JSONArray();
                    for (int k = 0; k < arr.length(); k++) {
                        if (k != idx) next.put(arr.opt(k));
                    }
                    saveBookmarksArray(next);
                    dialog.dismiss();
                    showBookmarksDialog();
                });
                row.addView(del, new LinearLayout.LayoutParams(dp(34), dp(34)));

                row.setOnClickListener(v -> {
                    dialog.dismiss();
                    navigateCurrentTab(u);
                });
                list.addView(row, marginBottom(dp(6)));
            }
        }

        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        Button btnClose = makePillActionButton("Zatvori", cSurfaceAlt(), cText());
        btnClose.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        clp.setMargins(0, dp(10), 0, 0);
        box.addView(btnClose, clp);

        dialog.show();
    }

    private JSONArray getHistoryArray() {
        try {
            return new JSONArray(prefs.getString("history_v1", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveHistoryArray(JSONArray arr) {
        prefs.edit().putString("history_v1", arr.toString()).apply();
    }

    private void recordHistory(String title, String url) {
        if (TextUtils.isEmpty(url) || url.startsWith("file://")) return;
        JSONArray arr = getHistoryArray();
        if (arr.length() > 0) {
            JSONObject last = arr.optJSONObject(arr.length() - 1);
            if (last != null && url.equals(last.optString("url"))) return;
        }
        try {
            JSONObject entry = new JSONObject();
            entry.put("title", TextUtils.isEmpty(title) ? extractHost(url) : title);
            entry.put("url", url);
            entry.put("visitedAt", System.currentTimeMillis());
            arr.put(entry);
            while (arr.length() > 500) {
                arr.remove(0);
            }
            saveHistoryArray(arr);
        } catch (Exception ignored) {}
    }

    private void showHistoryDialog() {
        JSONArray arr = getHistoryArray();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(cSurface());
        box.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView hdr = new TextView(this);
        hdr.setText("🕒 POVIJEST / HISTORY (" + arr.length() + ")");
        hdr.setTextColor(cPrimary());
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hdr.setPadding(0, 0, 0, dp(10));
        box.addView(hdr);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        if (arr.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("Povijest pregledavanja je prazna.");
            empty.setTextColor(cMuted());
            empty.setPadding(dp(6), dp(16), dp(6), dp(16));
            list.addView(empty);
        } else {
            int limit = Math.max(0, arr.length() - 120);
            for (int i = arr.length() - 1; i >= limit; i--) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                final String t = o.optString("title", "Page");
                final String u = o.optString("url", "");

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(pillBg(cBg(), cBorder(), 1, 10));

                TextView tvT = new TextView(this);
                tvT.setText(t);
                tvT.setTextColor(cText());
                tvT.setTypeface(Typeface.DEFAULT_BOLD);
                tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                tvT.setSingleLine(true);
                tvT.setEllipsize(TextUtils.TruncateAt.END);

                TextView tvU = new TextView(this);
                tvU.setText(u);
                tvU.setTextColor(cMuted());
                tvU.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                tvU.setSingleLine(true);
                tvU.setEllipsize(TextUtils.TruncateAt.END);

                row.addView(tvT);
                row.addView(tvU);
                row.setOnClickListener(v -> {
                    dialog.dismiss();
                    navigateCurrentTab(u);
                });
                list.addView(row, marginBottom(dp(5)));
            }
        }

        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(10), 0, 0);

        Button btnClear = makePillActionButton("Obriši sve", cDanger(), Color.WHITE);
        btnClear.setOnClickListener(v -> {
            saveHistoryArray(new JSONArray());
            dialog.dismiss();
            Toast.makeText(this, "Povijest obrisana", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        clp.setMargins(0, 0, dp(6), 0);
        footer.addView(btnClear, clp);

        Button btnClose = makePillActionButton("Zatvori", cSurfaceAlt(), cText());
        btnClose.setOnClickListener(v -> dialog.dismiss());
        footer.addView(btnClose, new LinearLayout.LayoutParams(0, dp(38), 1f));

        box.addView(footer);
        dialog.show();
    }

    // =========================================================================
    // SINGLE-FILE BACKUP (EXPORT & IMPORT: PASSWORDS, BOOKMARKS, HISTORY + MORE)
    // =========================================================================
    private void startExportBackup() {
        String dateTag = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "HUD-Browser-Backup-" + dateTag + ".json");
        exportBackupLauncher.launch(intent);
    }

    private void startImportBackup() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        importBackupLauncher.launch(intent);
    }

    private void writeBackupToUri(Uri uri) {
        try {
            JSONObject backup = new JSONObject();
            backup.put("app", "HUD Browser");
            backup.put("formatVersion", 2);
            backup.put("exportedAt", System.currentTimeMillis());

            JSONArray passwords = getPasswordsArray();
            JSONArray bookmarks = getBookmarksArray();
            JSONArray history = getHistoryArray();
            JSONArray speedDial = getSpeedDialArray();

            backup.put("passwords", passwords);
            backup.put("bookmarks", bookmarks);
            backup.put("history", history);
            backup.put("speedDial", speedDial);

            JSONArray tbArr = new JSONArray();
            for (String s : toolbarOrder) tbArr.put(s);
            backup.put("toolbarOrder", tbArr);

            JSONObject settings = new JSONObject();
            settings.put("darkTheme", isDarkTheme);
            settings.put("globalForceDark", globalForceDark);
            settings.put("globalAdblock", globalAdblockEnabled);
            settings.put("globalUaMode", globalUaMode);
            settings.put("cookieKiller", globalCookieKiller);
            settings.put("popupBlocker", globalPopupBlocker);
            settings.put("backgroundPlay", globalBackgroundPlay);
            settings.put("translateTargetLang", translateTargetLang);
            backup.put("settings", settings);

            JSONObject blockedMap = new JSONObject();
            for (String k : prefs.getAll().keySet()) {
                if (k.startsWith("site_blocks_")) {
                    String host = k.substring("site_blocks_".length());
                    blockedMap.put(host, getSiteBlockedSelectors(host));
                }
            }
            backup.put("blockedSelectors", blockedMap);

            JSONObject siteDarkMap = new JSONObject();
            for (String k : prefs.getAll().keySet()) {
                if (k.startsWith("site_dark_")) {
                    String hostKey = k.substring("site_dark_".length());
                    siteDarkMap.put(hostKey, prefs.getBoolean(k, globalForceDark));
                }
            }
            backup.put("siteDarkOverrides", siteDarkMap);

            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    os.write(backup.toString(2).getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            }

            Toast.makeText(this,
                    "Backup spremljen (" + passwords.length() + " lozinki, " + bookmarks.length() + " bookmarka, " + history.length() + " povijesti)",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Greška pri izvozu backupa: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void readBackupFromUri(Uri uri) {
        try {
            StringBuilder sb = new StringBuilder();
            try (InputStream is = getContentResolver().openInputStream(uri);
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }

            String rawContent = sb.toString().trim();
            if (rawContent.startsWith("\uFEFF")) rawContent = rawContent.substring(1).trim();
            boolean startsJson = !rawContent.isEmpty() && rawContent.charAt(0) == 123;

            // 1. Detect Netscape / Soul / Chrome HTML Bookmarks export
            if (!startsJson && (rawContent.toLowerCase(Locale.ROOT).contains("<a ")
                    || rawContent.toLowerCase(Locale.ROOT).contains("netscape-bookmark"))) {
                int importedBm = importHtmlBookmarks(rawContent);
                Toast.makeText(this, "Uvezeno " + importedBm + " novih bookmarka iz HTML datoteke", Toast.LENGTH_LONG).show();
                return;
            }

            // 2. Detect Chrome / Edge / Soul CSV Passwords export
            if (!startsJson && rawContent.contains(",")
                    && rawContent.toLowerCase(Locale.ROOT).contains("password")) {
                int importedPw = importCsvPasswords(rawContent);
                Toast.makeText(this, "Uvezeno " + importedPw + " lozinki iz CSV datoteke", Toast.LENGTH_LONG).show();
                return;
            }

            JSONObject data = new JSONObject(rawContent);
            int pCount = 0;
            int bCount = 0;
            int hCount = 0;

            if (data.has("passwords")) {
                JSONArray impP = data.getJSONArray("passwords");
                for (int i = 0; i < impP.length(); i++) {
                    JSONObject o = impP.optJSONObject(i);
                    if (o != null && !TextUtils.isEmpty(o.optString("host")) && !TextUtils.isEmpty(o.optString("password"))) {
                        upsertPassword(o.optString("host"), o.optString("username", ""), o.optString("password"));
                        pCount++;
                    }
                }
            }

            if (data.has("bookmarks")) {
                JSONArray impB = data.getJSONArray("bookmarks");
                JSONArray curB = getBookmarksArray();
                Set<String> seen = new HashSet<>();
                for (int i = 0; i < curB.length(); i++) {
                    JSONObject o = curB.optJSONObject(i);
                    if (o != null) seen.add(o.optString("url"));
                }
                for (int i = 0; i < impB.length(); i++) {
                    JSONObject o = impB.optJSONObject(i);
                    if (o != null && !TextUtils.isEmpty(o.optString("url")) && !seen.contains(o.optString("url"))) {
                        curB.put(o);
                        seen.add(o.optString("url"));
                        bCount++;
                    }
                }
                saveBookmarksArray(curB);
            }

            if (data.has("history")) {
                JSONArray impH = data.getJSONArray("history");
                JSONArray curH = getHistoryArray();
                for (int i = 0; i < impH.length(); i++) {
                    JSONObject o = impH.optJSONObject(i);
                    if (o != null && !TextUtils.isEmpty(o.optString("url"))) {
                        curH.put(o);
                        hCount++;
                    }
                }
                while (curH.length() > 500) curH.remove(0);
                saveHistoryArray(curH);
            }

            if (data.has("speedDial")) {
                prefs.edit().putString("speed_dial_v1", data.getJSONArray("speedDial").toString()).apply();
            }

            if (data.has("toolbarOrder")) {
                prefs.edit().putString("toolbar_order_v1", data.getJSONArray("toolbarOrder").toString()).apply();
                loadToolbarOrder();
                rebuildBottomBarOrder();
            }

            if (data.has("blockedSelectors")) {
                JSONObject bm = data.getJSONObject("blockedSelectors");
                Iterator<String> keys = bm.keys();
                while (keys.hasNext()) {
                    String h = keys.next();
                    JSONArray sel = bm.optJSONArray(h);
                    if (sel != null) saveSiteBlockedSelectors(h, sel);
                }
            }

            if (data.has("siteDarkOverrides")) {
                JSONObject sdm = data.getJSONObject("siteDarkOverrides");
                Iterator<String> dKeys = sdm.keys();
                while (dKeys.hasNext()) {
                    String h = dKeys.next();
                    setSiteForceDark(h, sdm.optBoolean(h, globalForceDark));
                }
            }

            if (data.has("settings")) {
                JSONObject st = data.getJSONObject("settings");
                isDarkTheme = st.optBoolean("darkTheme", isDarkTheme);
                globalForceDark = st.optBoolean("globalForceDark", globalForceDark);
                globalAdblockEnabled = st.optBoolean("globalAdblock", globalAdblockEnabled);
                globalUaMode = st.optString("globalUaMode", globalUaMode);
                globalCookieKiller = st.optBoolean("cookieKiller", globalCookieKiller);
                globalPopupBlocker = st.optBoolean("popupBlocker", globalPopupBlocker);
                globalBackgroundPlay = st.optBoolean("backgroundPlay", globalBackgroundPlay);
                translateTargetLang = st.optString("translateTargetLang", translateTargetLang);

                prefs.edit()
                        .putBoolean("ui_dark_theme", isDarkTheme)
                        .putBoolean("global_force_dark", globalForceDark)
                        .putBoolean("global_adblock", globalAdblockEnabled)
                        .putString("global_ua_mode", globalUaMode)
                        .putBoolean("global_cookie_killer", globalCookieKiller)
                        .putBoolean("global_popup_blocker", globalPopupBlocker)
                        .putBoolean("global_bg_play", globalBackgroundPlay)
                        .putString("translate_target_lang", translateTargetLang)
                        .apply();
                applyUiTheme();
                applyForceDarkToAllTabs();
            }

            Toast.makeText(this,
                    "Backup uvezen (" + pCount + " lozinki, " + bCount + " novih bookmarka, " + hCount + " povijesti)",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Neispravna ili šifrirana datoteka (podržani: JSON, HTML bookmarks, CSV lozinke)", Toast.LENGTH_LONG).show();
        }
    }

    private int importHtmlBookmarks(String html) {
        JSONArray curB = getBookmarksArray();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < curB.length(); i++) {
            JSONObject o = curB.optJSONObject(i);
            if (o != null) seen.add(o.optString("url"));
        }
        Pattern p = Pattern.compile("<a\\s+[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher m = p.matcher(html);
        int added = 0;
        while (m.find()) {
            String url = m.group(1) != null ? m.group(1).trim() : "";
            String title = m.group(2) != null ? m.group(2).replaceAll("<[^>]+>", "").trim() : "";
            title = title.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&quot;", "\"").replace("&#39;", "'");
            if ((url.startsWith("http://") || url.startsWith("https://")) && !seen.contains(url)) {
                try {
                    JSONObject o = new JSONObject();
                    o.put("title", TextUtils.isEmpty(title) ? extractHost(url) : title);
                    o.put("url", url);
                    o.put("addedAt", System.currentTimeMillis());
                    curB.put(o);
                    seen.add(url);
                    added++;
                } catch (Exception ignored) {}
            }
        }
        saveBookmarksArray(curB);
        return added;
    }

    private List<String> parseCsvLine(String line) {
        List<String> cols = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                cols.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        cols.add(cur.toString().trim());
        return cols;
    }

    private int importCsvPasswords(String csv) {
        String[] lines = csv.split("\r?\n");
        if (lines.length < 2) return 0;
        List<String> hdr = parseCsvLine(lines[0]);
        int urlIdx = -1, userIdx = -1, passIdx = -1, nameIdx = -1;
        for (int i = 0; i < hdr.size(); i++) {
            String h = hdr.get(i).toLowerCase(Locale.ROOT);
            if (h.contains("url") || h.contains("origin") || h.contains("site") || h.contains("domain")) urlIdx = i;
            else if (h.contains("user") || h.contains("login") || h.contains("email")) userIdx = i;
            else if (h.contains("pass")) passIdx = i;
            else if (h.contains("name") || h.contains("title")) nameIdx = i;
        }
        if (passIdx < 0) return 0;
        int added = 0;
        for (int r = 1; r < lines.length; r++) {
            String ln = lines[r].trim();
            if (ln.isEmpty()) continue;
            List<String> cols = parseCsvLine(ln);
            String pass = passIdx < cols.size() ? cols.get(passIdx) : "";
            String user = (userIdx >= 0 && userIdx < cols.size()) ? cols.get(userIdx) : "";
            String rawUrl = (urlIdx >= 0 && urlIdx < cols.size()) ? cols.get(urlIdx) : "";
            String host = extractHost(rawUrl);
            if (TextUtils.isEmpty(host) && !TextUtils.isEmpty(rawUrl)) {
                host = rawUrl.replaceFirst("^https?://", "").split("/")[0].toLowerCase(Locale.ROOT);
            }
            if (TextUtils.isEmpty(host) && nameIdx >= 0 && nameIdx < cols.size()) {
                host = cols.get(nameIdx).toLowerCase(Locale.ROOT);
            }
            if (!TextUtils.isEmpty(host) && !TextUtils.isEmpty(pass)) {
                upsertPassword(host, user, pass);
                added++;
            }
        }
        return added;
    }

    // =========================================================================
    // GOOGLE TRANSLATE, PDF EXPORT & DOWNLOADS
    // =========================================================================
    private void toggleFullPageTranslate() {
        BrowserTab tab = getCurrentTab();
        if (tab == null || HOME_URL.equals(tab.url)) {
            Toast.makeText(this, "Otvori web stranicu za prijevod", Toast.LENGTH_SHORT).show();
            return;
        }
        if (tab.isTranslated && !TextUtils.isEmpty(tab.originalUrlBeforeTranslate)) {
            String orig = tab.originalUrlBeforeTranslate;
            tab.isTranslated = false;
            tab.originalUrlBeforeTranslate = null;
            tab.webView.loadUrl(orig);
            Toast.makeText(this, "Vraćeno na izvornu stranicu", Toast.LENGTH_SHORT).show();
            return;
        }
        translateTabUrl(tab, tab.url);
    }

    private void translateTabUrl(BrowserTab tab, String targetUrl) {
        try {
            tab.originalUrlBeforeTranslate = targetUrl;
            tab.isTranslated = true;
            String encoded = URLEncoder.encode(targetUrl, "UTF-8");
            String gtUrl = "https://translate.google.com/translate?sl=auto&tl=" + translateTargetLang + "&u=" + encoded;
            tab.webView.loadUrl(gtUrl);
            updateBottomBarUi();
            Toast.makeText(this, "Prevodim stranicu (" + translateTargetLang.toUpperCase(Locale.ROOT) + ")...", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Greška pri pokretanju prijevoda", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleTranslateLanguage() {
        translateTargetLang = "hr".equals(translateTargetLang) ? "en" : "hr";
        prefs.edit().putString("translate_target_lang", translateTargetLang).apply();
        Toast.makeText(this, "Ciljni jezik prijevoda: " + ("hr".equals(translateTargetLang) ? "Hrvatski (HR)" : "English (EN)"), Toast.LENGTH_SHORT).show();
    }

    private void exportCurrentPageToPdf() {
        BrowserTab tab = getCurrentTab();
        if (tab == null || tab.webView == null) return;
        PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
        if (pm == null) {
            Toast.makeText(this, "PDF izvoz nije podržan", Toast.LENGTH_SHORT).show();
            return;
        }
        String jobName = (TextUtils.isEmpty(tab.title) ? "HUD_Page" : tab.title).replaceAll("[^a-zA-Z0-9._-]", "_");
        PrintDocumentAdapter adapter = tab.webView.createPrintDocumentAdapter(jobName);
        pm.print(jobName, adapter, new PrintAttributes.Builder().build());
    }

    private void startNativeDownload(String url, String userAgent, String contentDisposition, String mimeType) {
        try {
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) req.addRequestHeader("Cookie", cookies);
            if (userAgent != null) req.addRequestHeader("User-Agent", userAgent);
            req.setTitle(fileName);
            req.setDescription("Preuzimanje datoteke...");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(req);
                Toast.makeText(this, "Preuzimanje: " + fileName, Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Neuspješno preuzimanje datoteke", Toast.LENGTH_SHORT).show();
        }
    }

    // =========================================================================
    // TAB SWITCHER DIALOG
    // =========================================================================
    private void showTabSwitcherDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(cSurface());
        box.setPadding(dp(14), dp(14), dp(14), dp(14));

        TextView hdr = new TextView(this);
        hdr.setText("OTVORENI TABOVI (" + tabs.size() + ")");
        hdr.setTextColor(cPrimary());
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        hdr.setPadding(0, 0, 0, dp(10));
        box.addView(hdr);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        for (int i = 0; i < tabs.size(); i++) {
            final int idx = i;
            BrowserTab t = tabs.get(i);
            boolean active = (i == currentTabIndex);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(8), dp(10));
            int borderCol = active ? (t.incognito ? cIncognito() : cPrimary()) : cBorder();
            row.setBackground(pillBg(active ? cSurfaceAlt() : cBg(), borderCol, 1, 12));

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView tvTitle = new TextView(this);
            tvTitle.setText((t.incognito ? "🕵️ " : "") + (TextUtils.isEmpty(t.title) ? "Tab " + (i + 1) : t.title));
            tvTitle.setTextColor(cText());
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvTitle.setSingleLine(true);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);

            TextView tvUrl = new TextView(this);
            tvUrl.setText(HOME_URL.equals(t.url) ? "Speed Dial" : t.url);
            tvUrl.setTextColor(cMuted());
            tvUrl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tvUrl.setSingleLine(true);
            tvUrl.setEllipsize(TextUtils.TruncateAt.END);

            info.addView(tvTitle);
            info.addView(tvUrl);
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView closeBtn = makeBarButton("×", 18, cDanger());
            closeBtn.setOnClickListener(v -> {
                dialog.dismiss();
                closeTab(idx);
            });
            row.addView(closeBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

            row.setOnClickListener(v -> {
                dialog.dismiss();
                selectTab(idx);
            });
            list.addView(row, marginBottom(dp(7)));
        }

        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(10), 0, 0);

        Button btnNew = makePillActionButton("+ Novi Tab", cPrimary(), cOnPrimary());
        btnNew.setOnClickListener(v -> {
            dialog.dismiss();
            createNewTab(HOME_URL, false, true);
        });
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        nLp.setMargins(0, 0, dp(6), 0);
        actions.addView(btnNew, nLp);

        Button btnIncog = makePillActionButton("🕵️ Incognito", cSurfaceAlt(), cText());
        btnIncog.setBackground(pillBg(cSurfaceAlt(), cPrimary(), 1, 20));
        btnIncog.setOnClickListener(v -> {
            dialog.dismiss();
            createNewTab(HOME_URL, true, true);
        });
        actions.addView(btnIncog, new LinearLayout.LayoutParams(0, dp(38), 1f));

        box.addView(actions);
        dialog.show();
    }

    // =========================================================================
    // MAIN MENU (USER AGENT 3-WAY SWITCH, PASSWORDS, BOOKMARKS, HISTORY,
    // BACKUP EXPORT/IMPORT, DARK/LIGHT, ADBLOCK, TOOLBAR LAYOUT, PICKER, ETC.)
    // =========================================================================
    private void showMainMenuDialog() {
        BrowserTab tab = getCurrentTab();
        if (tab == null) return;
        String host = extractHost(tab.url);
        boolean hasHost = !TextUtils.isEmpty(host);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(cSurface());

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(14), dp(14));

        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll).create();

        // Header
        TextView title = new TextView(this);
        title.setText(hasHost ? (host + "  •  Blokirano oglasa: " + tab.blockedAds) : "HUD BROWSER // AMOLED");
        title.setTextColor(cPrimary());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setPadding(0, 0, 0, dp(10));
        box.addView(title);

        // Quick Nav Row (Forward, Reload, Home, Bookmark)
        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setPadding(0, 0, 0, dp(8));

        addQuickBtn(navRow, "Naprijed ›", v -> {
            dialog.dismiss();
            triggerForwardAction();
        });
        addQuickBtn(navRow, "Osvježi ↻", v -> {
            dialog.dismiss();
            tab.webView.reload();
        });
        addQuickBtn(navRow, "Početna ⌂", v -> {
            dialog.dismiss();
            navigateCurrentTab(HOME_URL);
        });
        boolean bookmarked = hasHost && isBookmarked(tab.url);
        addQuickBtn(navRow, bookmarked ? "★ Spremljeno" : "☆ Bookmark", v -> {
            dialog.dismiss();
            toggleBookmark(tab.title, tab.url);
        });
        box.addView(navRow);

        // 3-WAY USER AGENT SWITCHER: Android Chrome | Googlebot | Desktop
        addSectionDivider(box, "USER-AGENT (" + (hasHost ? host : "GLOBALNO") + ")");
        String activeUa = getEffectiveUaMode(host);
        LinearLayout uaRow = new LinearLayout(this);
        uaRow.setOrientation(LinearLayout.HORIZONTAL);
        uaRow.setPadding(dp(3), dp(3), dp(3), dp(3));
        uaRow.setBackground(pillBg(cBg(), cBorder(), 1, 14));

        addUaPill(uaRow, "Android Chrome", UA_MODE_CHROME.equals(activeUa), v -> {
            setUaModeForCurrentContext(host, UA_MODE_CHROME);
            applyPerSiteSettingsBeforeLoad(tab, host);
            dialog.dismiss();
            if (hasHost) tab.webView.reload();
            Toast.makeText(this, "User-Agent: Android Chrome", Toast.LENGTH_SHORT).show();
        });
        addUaPill(uaRow, "Googlebot", UA_MODE_GOOGLEBOT.equals(activeUa), v -> {
            setUaModeForCurrentContext(host, UA_MODE_GOOGLEBOT);
            applyPerSiteSettingsBeforeLoad(tab, host);
            dialog.dismiss();
            if (hasHost) tab.webView.reload();
            Toast.makeText(this, "User-Agent: Googlebot", Toast.LENGTH_SHORT).show();
        });
        addUaPill(uaRow, "Desktop", UA_MODE_DESKTOP.equals(activeUa), v -> {
            setUaModeForCurrentContext(host, UA_MODE_DESKTOP);
            applyPerSiteSettingsBeforeLoad(tab, host);
            dialog.dismiss();
            if (hasHost) tab.webView.reload();
            Toast.makeText(this, "User-Agent: Desktop", Toast.LENGTH_SHORT).show();
        });
        box.addView(uaRow, marginBottom(dp(8)));

        // Core Data Managers (Passwords, Bookmarks, History)
        LinearLayout dataRow = new LinearLayout(this);
        dataRow.setOrientation(LinearLayout.HORIZONTAL);
        dataRow.setPadding(0, 0, 0, dp(8));

        addQuickBtn(dataRow, "🔑 Lozinke", v -> {
            dialog.dismiss();
            showPasswordManagerDialog();
        });
        addQuickBtn(dataRow, "★ Bookmarks", v -> {
            dialog.dismiss();
            showBookmarksDialog();
        });
        addQuickBtn(dataRow, "🕒 History", v -> {
            dialog.dismiss();
            showHistoryDialog();
        });
        box.addView(dataRow);

        // Single-File Backup Export / Universal Import Row (JSON, HTML Bookmarks, CSV Passwords)
        addSectionDivider(box, "BACKUP (JSON / HTML BOOKMARKS / CSV LOZINKE)");
        LinearLayout backupRow = new LinearLayout(this);
        backupRow.setOrientation(LinearLayout.HORIZONTAL);
        backupRow.setPadding(0, 0, 0, dp(8));

        Button btnExport = makePillActionButton("⬇ Export JSON", cPrimary(), cOnPrimary());
        btnExport.setOnClickListener(v -> {
            dialog.dismiss();
            startExportBackup();
        });
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        exLp.setMargins(0, 0, dp(6), 0);
        backupRow.addView(btnExport, exLp);

        Button btnImport = makePillActionButton("⬆ Import File", cSurfaceAlt(), cText());
        btnImport.setBackground(pillBg(cSurfaceAlt(), cPrimary(), 1, 20));
        btnImport.setOnClickListener(v -> {
            dialog.dismiss();
            startImportBackup();
        });
        backupRow.addView(btnImport, new LinearLayout.LayoutParams(0, dp(36), 1f));
        box.addView(backupRow);

        // Page Tools
        addSectionDivider(box, "ALATI STRANICE");

        addMenuActionRow(box, "🎯 Blokiraj element na stranici (Picker)", cDanger(), v -> {
            dialog.dismiss();
            if (!hasHost) {
                Toast.makeText(this, "Otvori web stranicu prvo", Toast.LENGTH_SHORT).show();
                return;
            }
            tab.webView.evaluateJavascript("if(window.__hudStartPicker){window.__hudStartPicker();}", null);
        });

        int customBlockedCount = hasHost ? getSiteBlockedSelectors(host).length() : 0;
        if (customBlockedCount > 0) {
            addMenuActionRow(box, "↩ Resetiraj blokirane elemente (" + customBlockedCount + ")", cSecondary(), v -> {
                dialog.dismiss();
                saveSiteBlockedSelectors(host, new JSONArray());
                tab.webView.evaluateJavascript("if(window.__hudApplySelectors){window.__hudApplySelectors([]);}", null);
                Toast.makeText(this, "Pravila za " + host + " resetirana", Toast.LENGTH_SHORT).show();
            });
        }

        addMenuActionRow(box, "🌐 Google Translate (" + translateTargetLang.toUpperCase(Locale.ROOT) + ")  •  dugi klik za jezik", cPrimary(), v -> {
            dialog.dismiss();
            toggleFullPageTranslate();
        });

        addMenuActionRow(box, "📖 Reader Mode (čisto čitanje)", cText(), v -> {
            dialog.dismiss();
            tab.webView.evaluateJavascript("if(window.__hudToggleReader){window.__hudToggleReader();}", null);
        });

        addMenuActionRow(box, "📄 Izvezi stranicu u PDF", cText(), v -> {
            dialog.dismiss();
            exportCurrentPageToPdf();
        });

        if (hasHost) {
            addMenuActionRow(box, "📌 Dodaj trenutnu stranicu u Speed Dial", cText(), v -> {
                dialog.dismiss();
                addSpeedDialEntry(TextUtils.isEmpty(tab.title) ? host : tab.title, tab.url);
                Toast.makeText(this, "Dodano u Speed Dial", Toast.LENGTH_SHORT).show();
            });
        }

        // Main Switches (Dark/Light, AdBlocker, Toolbar Layout)
        addSectionDivider(box, "SUČELJE I ZAŠTITA");

        addSwitchRow(box, "🌙 Tamna tema sučelja (Dark / Light)", isDarkTheme, checked -> {
            isDarkTheme = checked;
            prefs.edit().putBoolean("ui_dark_theme", checked).apply();
            applyUiTheme();
            dialog.dismiss();
            showMainMenuDialog();
        });

        addSwitchRow(box, "🌑 Force Dark za webove (Smart Darken)", globalForceDark, checked -> {
            globalForceDark = checked;
            prefs.edit().putBoolean("global_force_dark", checked).apply();
            applyForceDarkToAllTabs();
            updateBottomBarUi();
        });

        addSwitchRow(box, "🛡 Globalni AdBlocker", globalAdblockEnabled, checked -> {
            globalAdblockEnabled = checked;
            prefs.edit().putBoolean("global_adblock", checked).apply();
            updateBottomBarUi();
            if (hasHost) tab.webView.reload();
        });

        addMenuActionRow(box, "⚙ Razmještaj ikona donje trake", cSecondary(), v -> {
            dialog.dismiss();
            showToolbarCustomizerDialog();
        });

        if (hasHost) {
            addSectionDivider(box, "POSTAVKE ZA DOMENU: " + host.toUpperCase(Locale.ROOT));

            addSwitchRow(box, "AdBlock na ovoj domeni", isSiteAdblockEnabled(host), checked -> {
                setSiteAdblockEnabled(host, checked);
                updateBottomBarUi();
                tab.webView.reload();
            });

            addSwitchRow(box, "🌑 Force Dark na ovoj domeni", isSiteForceDark(host), checked -> {
                setSiteForceDark(host, checked);
                applyPerSiteSettingsBeforeLoad(tab, host);
                updateBottomBarUi();
                tab.webView.evaluateJavascript("if(window.__hudSetForceDark){window.__hudSetForceDark(" + checked + ", false);}", null);
            });

            addSwitchRow(box, "Automatski prevedi ovu domenu", isSiteAutoTranslate(host), checked -> {
                setSiteAutoTranslate(host, checked);
                if (checked && !tab.isTranslated) {
                    dialog.dismiss();
                    translateTabUrl(tab, tab.url);
                }
            });
        }

        addSectionDivider(box, "NAPREDNO");

        addSwitchRow(box, "Auto Cookie-Banner Killer", globalCookieKiller, checked -> {
            globalCookieKiller = checked;
            prefs.edit().putBoolean("global_cookie_killer", checked).apply();
        });

        addSwitchRow(box, "Blokada skočnih prozora i app-redirecta", globalPopupBlocker, checked -> {
            globalPopupBlocker = checked;
            prefs.edit().putBoolean("global_popup_blocker", checked).apply();
        });

        addSwitchRow(box, "Pozadinska reprodukcija (Background Play)", globalBackgroundPlay, checked -> {
            globalBackgroundPlay = checked;
            prefs.edit().putBoolean("global_bg_play", checked).apply();
            for (BrowserTab t : tabs) t.webView.backgroundPlayEnabled = checked;
        });

        addMenuActionRow(box, "🕵️ Novi Incognito tab", cIncognito(), v -> {
            dialog.dismiss();
            createNewTab(HOME_URL, true, true);
        });

        addMenuActionRow(box, "🧹 Očisti cache i kolačiće", cMuted(), v -> {
            dialog.dismiss();
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
            tab.webView.clearCache(true);
            Toast.makeText(this, "Cache i kolačići očišćeni", Toast.LENGTH_SHORT).show();
        });

        scroll.addView(box);
        dialog.show();
    }

    private void addUaPill(LinearLayout parent, String label, boolean selected, View.OnClickListener click) {
        TextView btn = makeBarButton(label, 11f, selected ? cOnPrimary() : cText());
        btn.setBackground(pillBg(selected ? cPrimary() : Color.TRANSPARENT, Color.TRANSPARENT, 0, 11));
        btn.setOnClickListener(click);
        parent.addView(btn, new LinearLayout.LayoutParams(0, dp(32), 1f));
    }

    private void addQuickBtn(LinearLayout parent, String label, View.OnClickListener click) {
        TextView btn = makeBarButton(label, 11f, cText());
        btn.setBackground(pillBg(cSurfaceAlt(), cBorder(), 1, 10));
        btn.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        parent.addView(btn, lp);
    }

    private void addMenuActionRow(LinearLayout parent, String label, int textColor, View.OnClickListener click) {
        TextView row = new TextView(this);
        row.setText(label);
        row.setTextColor(textColor);
        row.setTypeface(Typeface.DEFAULT_BOLD);
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(pillBg(cBg(), cBorder(), 1, 11));
        row.setOnClickListener(click);
        parent.addView(row, marginBottom(dp(6)));
    }

    private void addSectionDivider(LinearLayout parent, String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(cMuted());
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setPadding(dp(2), dp(8), dp(2), dp(5));
        parent.addView(tv);
    }

    private interface BoolCallback {
        void onChanged(boolean value);
    }

    private void addSwitchRow(LinearLayout parent, String label, boolean initial, BoolCallback cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(8), dp(6));
        row.setBackground(pillBg(cBg(), cBorder(), 1, 10));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(cText());
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> cb.onChanged(isChecked));
        row.addView(sw);

        parent.addView(row, marginBottom(dp(5)));
    }

    private Button makePillActionButton(String text, int bgColor, int fgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setBackground(pillBg(bgColor, bgColor, 0, 20));
        return b;
    }

    private EditText styledDialogInput(String hint, String value, boolean isPassword) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setSingleLine(true);
        et.setTextColor(cText());
        et.setHintTextColor(cMuted());
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setPadding(dp(12), dp(8), dp(12), dp(8));
        et.setBackground(pillBg(cBg(), cBorder(), 1, 10));
        if (isPassword) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        }
        return et;
    }

    private LinearLayout.LayoutParams marginBottom(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(0, 0, 0, px);
        return lp;
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    // =========================================================================
    // SPEED DIAL STORAGE
    // =========================================================================
    private JSONArray getSpeedDialArray() {
        String raw = prefs.getString("speed_dial_v1", "");
        if (!TextUtils.isEmpty(raw)) {
            try { return new JSONArray(raw); } catch (Exception ignored) {}
        }
        JSONArray defaults = new JSONArray();
        String[][] items = {
                {"Google", "https://www.google.com"},
                {"YouTube", "https://m.youtube.com"},
                {"Translate", "https://translate.google.com"},
                {"Index", "https://www.index.hr"},
                {"Jutarnji", "https://www.jutarnji.hr"},
                {"Njuškalo", "https://www.njuskalo.hr"},
                {"GitHub", "https://github.com"},
                {"Wikipedia", "https://hr.wikipedia.org"}
        };
        for (String[] it : items) {
            try {
                JSONObject o = new JSONObject();
                o.put("title", it[0]);
                o.put("url", it[1]);
                defaults.put(o);
            } catch (Exception ignored) {}
        }
        return defaults;
    }

    private void addSpeedDialEntry(String title, String url) {
        JSONArray arr = getSpeedDialArray();
        try {
            JSONObject obj = new JSONObject();
            obj.put("title", title);
            obj.put("url", url);
            arr.put(obj);
            prefs.edit().putString("speed_dial_v1", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void removeSpeedDialEntry(String url) {
        JSONArray arr = getSpeedDialArray();
        JSONArray next = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !url.equals(o.optString("url"))) next.put(o);
        }
        prefs.edit().putString("speed_dial_v1", next.toString()).apply();
    }

    // =========================================================================
    // ADBLOCK HOST MATCHING & ASSET HELPERS
    // =========================================================================
    private void loadAdblockList() {
        try (InputStream is = getAssets().open("adblock_domains.txt");
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim().toLowerCase(Locale.ROOT);
                if (!line.isEmpty() && !line.startsWith("#")) adblockHosts.add(line);
            }
        } catch (Exception ignored) {}
    }

    private boolean isAdHost(String host) {
        if (TextUtils.isEmpty(host)) return false;
        String cur = host;
        while (true) {
            if (adblockHosts.contains(cur)) return true;
            int dot = cur.indexOf('.');
            if (dot < 0 || dot == cur.length() - 1) break;
            cur = cur.substring(dot + 1);
        }
        return false;
    }

    private String readAssetText(String name) {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = getAssets().open(name);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        } catch (Exception ignored) {}
        return sb.toString();
    }

    // =========================================================================
    // NATIVE JS BRIDGE
    // =========================================================================
    private class HudJsBridge {
        private final BrowserTab tab;

        HudJsBridge(BrowserTab tab) {
            this.tab = tab;
        }

        @JavascriptInterface
        public String getConfig(String host) {
            try {
                JSONObject o = new JSONObject();
                o.put("cookieKiller", globalCookieKiller);
                o.put("forceDark", isSiteForceDark(host));
                o.put("forceDarkSmart", !hasSiteForceDarkOverride(host));
                o.put("backgroundPlay", globalBackgroundPlay);
                o.put("targetLang", translateTargetLang);
                o.put("blockedSelectors", getSiteBlockedSelectors(host));
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public String getUiState() {
            try {
                JSONObject o = new JSONObject();
                o.put("darkTheme", isDarkTheme);
                o.put("globalAdblock", globalAdblockEnabled);
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public boolean toggleGlobalAdblock() {
            final boolean next = !globalAdblockEnabled;
            runOnUiThread(MainActivity.this::toggleGlobalAdblock);
            return next;
        }

        @JavascriptInterface
        public String getCredentialsForHost(String host) {
            return getCredentialsForHostArray(host).toString();
        }

        @JavascriptInterface
        public void openAutofillPicker(final String host) {
            runOnUiThread(() -> showAutofillAccountPicker(tab, host));
        }

        @JavascriptInterface
        public void offerSavePassword(final String host, final String username, final String password) {
            if (tab.incognito) return;
            runOnUiThread(() -> showSavePasswordPrompt(host, username, password));
        }

        @JavascriptInterface
        public String addBlockedSelector(String host, String selector) {
            JSONArray arr = getSiteBlockedSelectors(host);
            arr.put(selector);
            saveSiteBlockedSelectors(host, arr);
            runOnUiThread(() -> Toast.makeText(MainActivity.this, "Element blokiran", Toast.LENGTH_SHORT).show());
            return arr.toString();
        }

        @JavascriptInterface
        public String undoBlockedSelector(String host) {
            JSONArray arr = getSiteBlockedSelectors(host);
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length() - 1; i++) next.put(arr.optString(i));
            saveSiteBlockedSelectors(host, next);
            runOnUiThread(() -> Toast.makeText(MainActivity.this, "Zadnje pravilo poništeno", Toast.LENGTH_SHORT).show());
            return next.toString();
        }

        @JavascriptInterface
        public void translateSelection(final String text, final String reqId) {
            bgExecutor.execute(() -> {
                String translated = fetchGoogleTranslation(text, translateTargetLang);
                final String safeJson = JSONObject.quote(translated);
                runOnUiThread(() -> {
                    if (tab.webView != null) {
                        tab.webView.evaluateJavascript(
                                "if(window.__hudOnTranslation){window.__hudOnTranslation(" + JSONObject.quote(reqId) + "," + safeJson + ");}",
                                null
                        );
                    }
                });
            });
        }

        @JavascriptInterface
        public String getSpeedDial() {
            return getSpeedDialArray().toString();
        }

        @JavascriptInterface
        public void saveSpeedDialJson(String json) {
            try {
                new JSONArray(json);
                prefs.edit().putString("speed_dial_v1", json).apply();
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void addSpeedDial(String title, String url) {
            addSpeedDialEntry(title, url);
        }

        @JavascriptInterface
        public void removeSpeedDial(String url) {
            removeSpeedDialEntry(url);
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            runOnUiThread(() -> navigateCurrentTab(url));
        }

        @JavascriptInterface
        public void showToast(final String msg) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show());
        }
    }

    private String fetchGoogleTranslation(String text, String targetLang) {
        HttpURLConnection conn = null;
        try {
            String encoded = URLEncoder.encode(text, "UTF-8");
            String apiUrl = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl="
                    + targetLang + "&dt=t&q=" + encoded;
            conn = (HttpURLConnection) new URL(apiUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(7000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }

            JSONArray root = new JSONArray(sb.toString());
            JSONArray segments = root.getJSONArray(0);
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < segments.length(); i++) {
                JSONArray seg = segments.optJSONArray(i);
                if (seg != null && seg.length() > 0 && !seg.isNull(0)) {
                    out.append(seg.getString(0));
                }
            }
            return out.toString();
        } catch (Exception e) {
            return "Greška prijevoda (provjeri internet vezu).";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
