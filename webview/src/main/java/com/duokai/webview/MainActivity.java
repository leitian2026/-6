package com.duokai.webview;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.*;
import android.widget.*;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.util.*;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;

/** 系统 WebView 对比版。 */
public class MainActivity extends Activity {
    private static class Tab {
        WebView web;
        String account, url = "", error, time = "";
        long start;
        boolean home;
    }

    private final Map<String, Tab> tabs = new HashMap<>();
    private SharedPreferences prefs;
    private Tab current;
    private boolean multi;
    private LinearLayout bar, grid;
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
        homeView = new ScrollView(this);
        homeView.setFillViewport(true);
        TypedValue bg = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorBackground, bg, true);
        homeView.setBackgroundColor(bg.data);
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

    private void buildHome() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(12), dp(24), dp(12), dp(24));
        homeTitle = new TextView(this);
        homeTitle.setTextSize(28);
        homeTitle.setTextColor(0xFF43945F);
        homeTitle.setGravity(Gravity.CENTER);
        box.addView(homeTitle);
        TextView note = new TextView(this);
        note.setText(multi ? "独立账号 · 登录状态单独保存" : "本机 WebView 不支持账号隔离");
        note.setGravity(Gravity.CENTER);
        box.addView(note);
        EditText search = urlInput("搜索或输入网址");
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.setOnEditorActionListener((v, action, event) -> {
            if (event != null && event.getAction() != KeyEvent.ACTION_DOWN) return true;
            String text = search.getText().toString().trim();
            search.setText("");
            search.clearFocus();
            go(text);
            return true;
        });
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(56));
        searchParams.setMargins(0, dp(24), 0, dp(24));
        box.addView(search, searchParams);
        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        box.addView(grid, new LinearLayout.LayoutParams(-1, -2));
        homeView.addView(box);
        fillGrid();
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

    private void fillGrid() {
        grid.removeAllViews();
        JSONArray list = links();
        LinearLayout row = null;
        for (int i = 0; i <= list.length(); i++) {
            if (i % 5 == 0) {
                row = new LinearLayout(this);
                row.setWeightSum(5);
                grid.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            int index = i;
            JSONArray item = list.optJSONArray(i);
            String label = item == null ? "添加" : item.optString(0);
            String url = item == null ? "" : item.optString(1);

            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(0, dp(10), 0, dp(10));
            TextView icon = new TextView(this);
            icon.setText(item == null || label.isEmpty() ? "+"
                    : label.substring(0, label.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT));
            icon.setTextSize(24);
            icon.setGravity(Gravity.CENTER);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(0x22888888);
            shape.setCornerRadius(dp(14));
            icon.setBackground(shape);
            cell.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));
            TextView text = new TextView(this);
            text.setText(label);
            text.setSingleLine();
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.setGravity(Gravity.CENTER);
            cell.addView(text, new LinearLayout.LayoutParams(-1, -2));

            if (item == null) {
                cell.setOnClickListener(v -> editLink(-1, "", ""));
            } else {
                cell.setOnClickListener(v -> go(url));
                cell.setOnLongClickListener(v -> {
                    new AlertDialog.Builder(this).setTitle(label)
                            .setItems(new String[] {"编辑", "删除", "前移"}, (d, w) -> {
                                if (w == 0) editLink(index, label, url);
                                else changeLinks(index, w == 1);
                            }).show();
                    return true;
                });
            }
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private void editLink(int index, String label, String url) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        EditText nameInput = new EditText(this);
        nameInput.setSingleLine();
        nameInput.setHint("名称");
        nameInput.setText(label);
        EditText urlField = urlInput("网址");
        urlField.setText(url);
        box.addView(nameInput);
        box.addView(urlField);
        new AlertDialog.Builder(this).setTitle(index < 0 ? "添加网站" : "编辑网站").setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String u = urlField.getText().toString().trim();
                    if (u.isEmpty()) return;
                    if (!u.contains("://")) u = "https://" + u;
                    String n = nameInput.getText().toString().trim();
                    if (n.isEmpty()) n = String.valueOf(Uri.parse(u).getHost());
                    JSONArray list = links();
                    JSONArray item = new JSONArray().put(n).put(u);
                    try {
                        if (index < 0) list.put(item);
                        else list.put(index, item);
                    } catch (JSONException e) {
                        return;
                    }
                    saveLinks(list);
                }).show();
    }

    private void changeLinks(int index, boolean remove) {
        JSONArray list = links();
        if (remove) {
            list.remove(index);
        } else {
            if (index == 0) return;
            JSONArray item = list.optJSONArray(index);
            try {
                list.put(index, list.optJSONArray(index - 1));
                list.put(index - 1, item);
            } catch (JSONException e) {
                return;
            }
        }
        saveLinks(list);
    }

    private void saveLinks(JSONArray list) {
        prefs.edit().putString("links", list.toString()).apply();
        fillGrid();
    }

    private void go(String text) {
        if (text.isEmpty()) return;
        String url;
        if (text.contains("://") || text.startsWith("about:")) url = text;
        else if (text.contains(".") && !text.contains(" ")) url = "https://" + text;
        else url = "https://www.bing.com/search?q=" + Uri.encode(text);
        current.url = url;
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
