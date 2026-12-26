package com.duokai.webview;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.*;
import android.widget.*;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;

/** 系统 WebView 对比版。 */
public class MainActivity extends Activity {
    private static final int MUTED = Color.rgb(125, 135, 148);
    private static final int DIVIDER = Color.rgb(228, 232, 237);
    private static final int[] ACCOUNT_COLORS = {
            Color.rgb(35, 105, 190), Color.rgb(34, 150, 94), Color.rgb(226, 125, 35),
            Color.rgb(142, 84, 200), Color.rgb(205, 66, 72), Color.rgb(0, 148, 160),
            Color.rgb(212, 76, 148), Color.rgb(125, 96, 64)};
    private static final int[] SHORTCUT_COLORS = {
            Color.rgb(204, 120, 92), Color.rgb(35, 105, 190), Color.rgb(46, 139, 87),
            Color.rgb(142, 84, 180), Color.rgb(214, 90, 90), Color.rgb(48, 140, 160),
            Color.rgb(196, 140, 40), Color.rgb(90, 100, 120)};

    private static class Tab {
        WebView web;
        String account, url = "", error, time = "";
        /** 从起始页点开的快捷方式网址：网页报告图标时记到它名下。 */
        String iconUrl;
        long start;
        boolean home;
    }

    private final Map<String, Tab> tabs = new HashMap<>();
    private SharedPreferences prefs;
    private Tab current;
    private boolean multi;
    private LinearLayout bar, homeBox;
    private GridLayout grid;
    private TextView searchBox;
    /** 已读到内存的快捷方式图标，键是快捷方式网址。 */
    private final Map<String, Bitmap> icons = new HashMap<>();
    private FrameLayout content;
    private Button accountButton;
    private EditText address;
    private ProgressBar progress;
    private TextView errorView, homeTitle, timeView;
    private ScrollView homeView;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCallback;
    private ValueCallback<Uri[]> files;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        prefs = getSharedPreferences("accounts", MODE_PRIVATE);
        if (ids().isEmpty()) {
            prefs.edit().putString("ids", "1").putString("name1", "账号1")
                    .putString("current", "1").putInt("next", 2).apply();
        }
        multi = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        if (!multi) toast("本机 WebView 不支持账号隔离，所有账号共用登录状态");
        buildUi();
        switchTo(prefs.getString("current", ids().get(0)));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        bar = new LinearLayout(this);
        accountButton = button("", v -> accountMenu());
        accountButton.setMaxWidth(dp(96));
        accountButton.setSingleLine();
        button("‹", v -> { if (isHome()) leaveHome(); else if (current.web.canGoBack()) current.web.goBack(); });
        button("›", v -> { if (isHome()) leaveHome(); else if (current.web.canGoForward()) current.web.goForward(); });
        button("⌂", v -> openHome());
        address = new EditText(this);
        address.setSingleLine();
        address.setHint("网址或搜索");
        address.setSelectAllOnFocus(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setOnEditorActionListener((v, action, event) -> {
            if (event != null && event.getAction() != KeyEvent.ACTION_DOWN) return true;
            go(address.getText().toString().trim());
            return true;
        });
        bar.addView(address, new LinearLayout.LayoutParams(0, -2, 1));
        timeView = new TextView(this);
        timeView.setTextSize(12);
        LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(-2, -2);
        timeParams.gravity = Gravity.CENTER_VERTICAL;
        bar.addView(timeView, timeParams);
        button("⟳", v -> retry());
        root.addView(bar);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));
        content = new FrameLayout(this);
        homeView = new StartScroll(this);
        homeView.setFillViewport(true);
        homeView.setBackgroundColor(Color.rgb(245, 247, 250));
        content.addView(homeView);
        errorView = new TextView(this);
        errorView.setGravity(Gravity.CENTER);
        errorView.setClickable(true);
        errorView.setOnClickListener(v -> retry());
        errorView.setBackgroundColor(0xFF333333);
        errorView.setTextColor(0xFFFFFFFF);
        content.addView(errorView);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private Button button(String text, View.OnClickListener click) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(text);
        b.setMinWidth(dp(40));
        b.setMinimumWidth(dp(40));
        b.setOnClickListener(click);
        bar.addView(b, new LinearLayout.LayoutParams(-2, -2));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private List<String> ids() {
        String s = prefs.getString("ids", "");
        return s.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(s.split(",")));
    }

    private String name(String id) {
        return prefs.getString("name" + id, "账号" + id);
    }

    private void accountMenu() {
        List<String> ids = ids();
        String[] names = ids.stream().map(this::name).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("账号")
                .setItems(names, (d, i) -> switchTo(ids.get(i)))
                .setPositiveButton("新建", (d, w) -> ask("新账号名称", "", n -> {
                    int next = prefs.getInt("next", 2);
                    String id = String.valueOf(next);
                    List<String> all = ids();
                    all.add(id);
                    prefs.edit().putString("ids", String.join(",", all))
                            .putString("name" + id, n.isEmpty() ? "账号" + id : n)
                            .putInt("next", next + 1).apply();
                    switchTo(id);
                }))
                .setNeutralButton("改名当前", (d, w) -> ask("改名", name(current.account), n -> {
                    if (n.isEmpty()) return;
                    prefs.edit().putString("name" + current.account, n).apply();
                    accountButton.setText(n);
                    showError();
                }))
                .setNegativeButton("删除当前", (d, w) -> confirmDelete())
                .show();
    }

    private void ask(String title, String initial, Consumer<String> done) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setText(initial);
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> done.accept(input.getText().toString().trim()))
                .show();
    }

    private void switchTo(String id) {
        prefs.edit().putString("current", id).apply();
        accountButton.setText(name(id));
        if (current != null) {
            current.web.setVisibility(View.GONE);
            current.web.onPause();
        }
        Tab t = tabs.get(id);
        boolean created = t == null;
        if (created) {
            t = newTab(id);
            tabs.put(id, t);
        }
        current = t;
        t.web.setVisibility(View.VISIBLE);
        t.web.onResume();
        if (created && !t.url.isEmpty()) t.web.loadUrl(t.url);
        address.clearFocus();
        progress.setVisibility(View.GONE);
        showError();
    }

    private Tab newTab(String id) {
        Tab t = new Tab();
        t.account = id;
        t.url = prefs.getString("url" + id, "");
        WebView web = new WebView(this);
        t.web = web;
        // setProfile 必须在 WebView 做任何其他事之前调用
        if (multi) WebViewCompat.setProfile(web, "account" + id);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        CookieManager cookies = multi
                ? WebViewCompat.getProfile(web).getCookieManager() : CookieManager.getInstance();
        cookies.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return !"http".equals(scheme) && !"https".equals(scheme);
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap icon) {
                t.error = null;
                t.start = SystemClock.elapsedRealtime();
                t.time = "";
                if (current == t) showError();
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (t.start == 0) return;
                long ms = SystemClock.elapsedRealtime() - t.start;
                t.start = 0;
                if (t.error == null) {
                    t.time = String.format(Locale.ROOT, "%.3f秒", ms / 1000.0);
                }
                if (current == t) showError();
            }

            @Override
            public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
                if (url == null || url.equals("about:blank")) return;
                t.url = url;
                prefs.edit().putString("url" + t.account, url).apply();
                if (current == t) showError();
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest request,
                    WebResourceError error) {
                if (!request.isForMainFrame()) return;
                t.error = "打开失败（" + error.getDescription() + "）\n\n点这里重试";
                if (current == t) showError();
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                content.removeView(v);
                v.destroy();
                tabs.remove(t.account);
                if (current == t) {
                    current = null;
                    switchTo(t.account);
                }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedIcon(WebView v, Bitmap icon) {
                saveIcon(t, v.getUrl(), icon);
            }

            @Override
            public void onProgressChanged(WebView v, int p) {
                if (current != t) return;
                progress.setProgress(p);
                progress.setVisibility(p > 0 && p < 100 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                fullView = view;
                fullCallback = callback;
                ((ViewGroup) getWindow().getDecorView()).addView(view);
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }

            @Override
            public void onHideCustomView() {
                if (fullView == null) return;
                ((ViewGroup) getWindow().getDecorView()).removeView(fullView);
                getWindow().getDecorView().setSystemUiVisibility(0);
                fullView = null;
                fullCallback.onCustomViewHidden();
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (files != null) files.onReceiveValue(null);
                files = callback;
                try {
                    startActivityForResult(params.createIntent(), 1);
                } catch (ActivityNotFoundException e) {
                    files = null;
                    return false;
                }
                return true;
            }
        });
        content.addView(web, 0);
        return t;
    }

    @Override
    protected void onActivityResult(int request, int code, Intent data) {
        if (request != 1 || files == null) return;
        files.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(code, data));
        files = null;
    }

    private void confirmDelete() {
        String id = current.account;
        if (ids().size() == 1) {
            toast("至少保留一个账号");
            return;
        }
        new AlertDialog.Builder(this).setMessage("删除“" + name(id) + "”和它的网站数据？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    List<String> all = ids();
                    all.remove(id);
                    prefs.edit().putString("ids", String.join(",", all))
                            .remove("name" + id).remove("url" + id).apply();
                    switchTo(all.get(0));
                    Tab t = tabs.remove(id);
                    if (t != null) {
                        content.removeView(t.web);
                        t.web.destroy();
                    }
                    if (multi) deleteProfile("account" + id);
                }).show();
    }

    private void deleteProfile(String profileName) {
        ProfileStore store = ProfileStore.getInstance();
        Profile profile = store.getProfile(profileName);
        if (profile == null) return;
        try {
            store.deleteProfile(profileName);
        } catch (IllegalStateException e) {
            // 本次运行中用过的账号不能直接删，改为清空它的数据
            profile.getCookieManager().removeAllCookies(null);
            profile.getWebStorage().deleteAllData();
        }
    }

    private void showError() {
        boolean home = isHome();
        if (home) {
            if (grid == null) buildHome();
            homeTitle.setText(name(current.account));
            homeTitle.setTextColor(accountColor(current.account));
        }
        homeView.setVisibility(home ? View.VISIBLE : View.GONE);
        errorView.setText(current.error);
        errorView.setVisibility(home || current.error == null ? View.GONE : View.VISIBLE);
        if (!address.hasFocus()) address.setText(home ? "" : current.url);
        timeView.setText(home ? "" : current.time);
    }

    private boolean isHome() {
        return current.home || current.url.isEmpty();
    }

    private void openHome() {
        current.home = true;
        current.web.onPause();
        address.clearFocus();
        showError();
    }

    private void leaveHome() {
        if (current.url.isEmpty()) return;
        current.home = false;
        current.web.onResume();
        showError();
    }

    private EditText urlInput(String hint) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        return input;
    }

    /** 起始页（样式与知文一致），第一次显示时才创建。 */
    private void buildHome() {
        homeBox = new LinearLayout(this);
        homeBox.setOrientation(LinearLayout.VERTICAL);
        homeBox.setGravity(Gravity.CENTER);
        homeBox.setPadding(dp(24), 0, dp(24), dp(56));

        homeTitle = new TextView(this);
        homeTitle.setTextSize(26);
        homeTitle.setTypeface(Typeface.DEFAULT_BOLD);
        homeTitle.setGravity(Gravity.CENTER);
        homeTitle.setSingleLine();
        homeTitle.setEllipsize(TextUtils.TruncateAt.END);
        Drawable logo = getDrawable(R.mipmap.start_logo);
        logo.setBounds(0, 0, dp(30), dp(30));
        homeTitle.setCompoundDrawables(logo, null, null, null);
        homeTitle.setCompoundDrawablePadding(dp(10));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.gravity = Gravity.CENTER_HORIZONTAL;
        homeBox.addView(homeTitle, titleParams);

        TextView note = new TextView(this);
        note.setText(multi ? "独立账号 · 登录状态单独保存" : "本机 WebView 不支持账号隔离");
        note.setTextSize(13);
        note.setTextColor(MUTED);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(6), 0, 0);
        homeBox.addView(note);

        // 看起来是搜索框，点一下把焦点交给顶部地址栏
        searchBox = new TextView(this);
        searchBox.setText("搜索或输入网址");
        searchBox.setTextSize(15);
        searchBox.setTextColor(MUTED);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(18), 0, dp(18), 0);
        searchBox.setCompoundDrawablePadding(dp(10));
        searchBox.setCompoundDrawablesWithIntrinsicBounds(searchIcon(), null, null, null);
        GradientDrawable searchShape = rounded(Color.WHITE, 26);
        searchShape.setStroke(dp(1), DIVIDER);
        searchBox.setBackground(searchShape);
        searchBox.setOnClickListener(v -> {
            address.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(address, 0);
        });
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(52));
        searchParams.topMargin = dp(32);
        homeBox.addView(searchBox, searchParams);

        grid = new GridLayout(this);
        grid.setColumnCount(5);
        LinearLayout.LayoutParams gridParams = new LinearLayout.LayoutParams(-1, -2);
        gridParams.topMargin = dp(32);
        homeBox.addView(grid, gridParams);
        homeView.addView(homeBox, new ViewGroup.LayoutParams(-1, -2));
        applyHomeWidth();
        fillGrid();
    }

    private boolean isTablet() {
        return getResources().getConfiguration().screenWidthDp >= 600;
    }

    /** 平板上搜索框和快捷方式限宽 520dp。 */
    private void applyHomeWidth() {
        int width = isTablet() ? dp(520) : -1;
        for (View v : new View[] {searchBox, grid}) {
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
            p.width = width;
            p.gravity = Gravity.CENTER_HORIZONTAL;
            v.setLayoutParams(p);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (grid != null) applyHomeWidth();
    }

    /** 手机上搜索框固定在网页区域中间偏下半个快捷方式处；平板整块居中。只在系统测量时计算。 */
    private class StartScroll extends ScrollView {
        StartScroll(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            if (homeBox != null) arrange(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
            super.onMeasure(widthSpec, heightSpec);
        }

        private void arrange(int width, int height) {
            int side = dp(24);
            if (isTablet()) {
                homeBox.setGravity(Gravity.CENTER);
                homeBox.setPadding(side, 0, side, dp(56));
                return;
            }
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) searchBox.getLayoutParams();
            int above = params.topMargin;
            int childWidth = MeasureSpec.makeMeasureSpec(Math.max(0, width - side * 2), MeasureSpec.AT_MOST);
            int childHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            for (int i = 0; i < homeBox.indexOfChild(searchBox); i++) {
                View child = homeBox.getChildAt(i);
                child.measure(childWidth, childHeight);
                above += child.getMeasuredHeight();
            }
            int top = height / 2 + dp(45) - params.height / 2 - above;
            homeBox.setGravity(Gravity.CENTER_HORIZONTAL);
            homeBox.setPadding(side, Math.max(dp(16), top), side, dp(24));
        }
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    private int accountColor(String id) {
        return ACCOUNT_COLORS[Math.floorMod(Integer.parseInt(id) - 1, ACCOUNT_COLORS.length)];
    }

    private Drawable searchIcon() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(2);
        paint.setColor(MUTED);
        int size = dp(20);
        return new Drawable() {
            @Override
            public void draw(Canvas canvas) {
                canvas.save();
                canvas.translate(getBounds().left, getBounds().top);
                canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
                canvas.drawCircle(10.5f, 10.5f, 6, paint);
                canvas.drawLine(15, 15, 20, 20, paint);
                canvas.restore();
            }

            @Override
            public int getIntrinsicWidth() {
                return size;
            }

            @Override
            public int getIntrinsicHeight() {
                return size;
            }

            @Override
            public void setAlpha(int alpha) {
                paint.setAlpha(alpha);
            }

            @Override
            public void setColorFilter(ColorFilter filter) {
                paint.setColorFilter(filter);
            }

            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        };
    }

    /** 只在第一次显示主页和网址列表被修改时调用。每项是 [名称, 网址]。 */
    private JSONArray links() {
        String saved = prefs.getString("links", null);
        try {
            if (saved != null) return new JSONArray(saved);
        } catch (JSONException e) {
            return new JSONArray();
        }
        // 仅首次使用时写入的初始网址，之后完全由用户增删改
        String[][] initial = {
                {"meta", "https://www.meta.ai"}, {"豆包", "https://www.doubao.com"},
                {"gemini", "https://gemini.google.com"}, {"GPT", "https://chatgpt.com"},
                {"X", "https://x.com"}, {"油管", "https://www.youtube.com"},
                {"claude", "https://claude.ai"}, {"grok", "https://grok.com"},
                {"github浏览器", "https://github.com"}, {"google.com", "https://www.google.com"}};
        JSONArray list = new JSONArray();
        for (String[] item : initial) list.put(new JSONArray().put(item[0]).put(item[1]));
        prefs.edit().putString("links", list.toString()).apply();
        return list;
    }

    /** 只在起始页创建时整体生成一次；之后增删改只动那一格。格子顺序 = 列表顺序，最后一格是“添加”。 */
    private void fillGrid() {
        JSONArray list = links();
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONArray item = list.optJSONArray(i);
            addCell(i, item);
            urls.add(item.optString(1));
        }
        addCell(list.length(), null);
        loadIcons(urls);
    }

    private void addCell(int position, JSONArray item) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(2), 0, dp(2), dp(16));
        TextView badge = new TextView(this);
        badge.setTextSize(18);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setForeground(new RippleDrawable(
                ColorStateList.valueOf(Color.argb(60, 0, 0, 0)), null, rounded(Color.WHITE, 14)));
        cell.addView(badge, new LinearLayout.LayoutParams(dp(50), dp(50)));
        TextView label = new TextView(this);
        label.setTextSize(12);
        label.setTextColor(MUTED);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(0, dp(7), 0, 0);
        cell.addView(label, new LinearLayout.LayoutParams(-1, -2));

        if (item == null) {
            badge.setText("+");
            badge.setTextSize(26);
            badge.setTypeface(Typeface.DEFAULT);
            badge.setTextColor(Color.rgb(55, 65, 80));
            GradientDrawable frame = rounded(Color.WHITE, 14);
            frame.setStroke(dp(1), DIVIDER);
            badge.setBackground(frame);
            label.setText("添加");
            cell.setOnClickListener(v -> editLink(-1, "", ""));
        } else {
            bindCell(cell, item);
            cell.setOnClickListener(v -> {
                JSONArray now = links().optJSONArray(grid.indexOfChild(cell));
                if (now == null) return;
                String url = now.optString(1);
                go(url);
                if (!icons.containsKey(url)) current.iconUrl = url;
            });
            cell.setOnLongClickListener(v -> {
                int index = grid.indexOfChild(cell);
                JSONArray now = links().optJSONArray(index);
                if (now == null) return true;
                new AlertDialog.Builder(this).setTitle(now.optString(0))
                        .setItems(new String[] {"编辑", "删除", "前移"}, (d, w) -> {
                            if (w == 0) editLink(index, now.optString(0), now.optString(1));
                            else changeLinks(index, w == 1);
                        }).show();
                return true;
            });
        }
        GridLayout.LayoutParams params = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
        params.width = 0;
        grid.addView(cell, position, params);
    }

    private void bindCell(LinearLayout cell, JSONArray item) {
        TextView badge = (TextView) cell.getChildAt(0);
        String name = item.optString(0);
        ((TextView) cell.getChildAt(1)).setText(name);
        Bitmap icon = icons.get(item.optString(1));
        if (icon != null) {
            badge.setText("");
            GradientDrawable frame = rounded(Color.WHITE, 14);
            frame.setStroke(dp(1), DIVIDER);
            Drawable picture = new InsetDrawable(new BitmapDrawable(getResources(), icon), dp(10));
            badge.setBackground(new LayerDrawable(new Drawable[] {frame, picture}));
        } else {
            badge.setText(name.isEmpty() ? "+"
                    : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT));
            badge.setTextColor(Color.WHITE);
            badge.setBackground(rounded(
                    SHORTCUT_COLORS[(name.hashCode() & 0x7fffffff) % SHORTCUT_COLORS.length], 14));
        }
        badge.setPadding(0, 0, 0, 0);
    }

    /** 只刷新用这个网址的那几格。 */
    private void refreshCells(String url) {
        if (grid == null) return;
        JSONArray list = links();
        for (int i = 0; i < list.length(); i++) {
            JSONArray item = list.optJSONArray(i);
            if (url.equals(item.optString(1))) bindCell((LinearLayout) grid.getChildAt(i), item);
        }
    }

    private File iconFile(String url) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (int i = 0; i < 10; i++) name.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xff));
            return new File(new File(getFilesDir(), "favicons"), name + ".png");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 起始页创建时在一次性后台线程里读一遍已保存的图标。 */
    private void loadIcons(List<String> urls) {
        new Thread(() -> {
            Map<String, Bitmap> found = new HashMap<>();
            for (String url : urls) {
                File file = iconFile(url);
                if (!file.exists()) continue;
                Bitmap bitmap = BitmapFactory.decodeFile(file.getPath());
                if (bitmap != null) found.put(url, bitmap);
            }
            if (found.isEmpty()) return;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                for (Map.Entry<String, Bitmap> e : found.entrySet()) {
                    icons.put(e.getKey(), e.getValue());
                    refreshCells(e.getKey());
                }
            });
        }).start();
    }

    private String site(String url) {
        String host = url == null ? null : Uri.parse(url).getHost();
        if (host == null) return "";
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    /** 用网页自己报告的图标，不另外联网。只记从起始页点开、且还在同一网站的标签。 */
    private void saveIcon(Tab t, String pageUrl, Bitmap icon) {
        String key = t.iconUrl;
        if (key == null || icon == null || !site(key).equals(site(pageUrl))) return;
        Bitmap old = icons.get(key);
        if (old != null && old.getWidth() >= icon.getWidth()) return;
        icons.put(key, icon);
        refreshCells(key);
        File file = iconFile(key);
        new Thread(() -> {
            file.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(file)) {
                icon.compress(Bitmap.CompressFormat.PNG, 100, out);
            } catch (IOException e) {
                file.delete();
            }
        }).start();
    }

    /** 没有别的快捷方式用这个网址时，删掉它的图标。 */
    private void dropIcon(String url) {
        JSONArray list = links();
        for (int i = 0; i < list.length(); i++) {
            if (url.equals(list.optJSONArray(i).optString(1))) return;
        }
        icons.remove(url);
        iconFile(url).delete();
    }

    private void editLink(int index, String label, String url) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        EditText nameInput = new EditText(this);
        nameInput.setSingleLine();
        nameInput.setHint("名称");
        nameInput.setText(label);
        EditText urlField = urlInput("网址，例如 claude.ai");
        urlField.setText(url);
        box.addView(nameInput);
        box.addView(urlField);
        new AlertDialog.Builder(this).setTitle(index < 0 ? "添加快捷方式" : "编辑快捷方式").setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String u = urlField.getText().toString().trim();
                    if (u.isEmpty()) return;
                    if (!u.contains("://")) u = "https://" + u;
                    String n = nameInput.getText().toString().trim();
                    if (n.isEmpty()) n = String.valueOf(Uri.parse(u).getHost());
                    JSONArray list = links();
                    JSONArray item = new JSONArray().put(n).put(u);
                    String oldUrl = index < 0 ? null : list.optJSONArray(index).optString(1);
                    try {
                        if (index < 0) list.put(item);
                        else list.put(index, item);
                    } catch (JSONException e) {
                        return;
                    }
                    saveLinks(list);
                    if (index < 0) addCell(list.length() - 1, item);
                    else bindCell((LinearLayout) grid.getChildAt(index), item);
                    if (oldUrl != null && !oldUrl.equals(u)) dropIcon(oldUrl);
                }).show();
    }

    private void changeLinks(int index, boolean remove) {
        JSONArray list = links();
        if (remove) {
            String url = list.optJSONArray(index).optString(1);
            list.remove(index);
            saveLinks(list);
            grid.removeViewAt(index);
            dropIcon(url);
        } else {
            if (index == 0) return;
            JSONArray item = list.optJSONArray(index);
            try {
                list.put(index, list.optJSONArray(index - 1));
                list.put(index - 1, item);
            } catch (JSONException e) {
                return;
            }
            saveLinks(list);
            View cell = grid.getChildAt(index);
            ViewGroup.LayoutParams params = cell.getLayoutParams();
            grid.removeViewAt(index);
            grid.addView(cell, index - 1, params);
        }
    }

    private void saveLinks(JSONArray list) {
        prefs.edit().putString("links", list.toString()).apply();
    }

    private void go(String text) {
        if (text.isEmpty()) return;
        String url;
        if (text.contains("://") || text.startsWith("about:")) url = text;
        else if (text.contains(".") && !text.contains(" ")) url = "https://" + text;
        else url = "https://www.bing.com/search?q=" + Uri.encode(text);
        current.url = url;
        current.iconUrl = null;
        current.error = null;
        current.home = false;
        address.clearFocus();
        showError();
        getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
        current.web.onResume();
        current.web.loadUrl(url);
    }

    private void retry() {
        if (isHome()) return;
        current.error = null;
        showError();
        current.web.loadUrl(current.url);
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) {
            ((ViewGroup) getWindow().getDecorView()).removeView(fullView);
            getWindow().getDecorView().setSystemUiVisibility(0);
            fullView = null;
            fullCallback.onCustomViewHidden();
        } else if (isHome() && !current.url.isEmpty()) {
            leaveHome();
        } else if (!isHome() && current.web.canGoBack()) {
            current.web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!isHome()) current.web.onResume();
    }

    @Override
    protected void onStop() {
        current.web.onPause();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        for (Tab t : tabs.values()) {
            content.removeView(t.web);
            t.web.destroy();
        }
        super.onDestroy();
    }

    private void toast(String text) {
        Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }
}
