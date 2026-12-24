package com.duokai.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.URLUtil;
import android.widget.*;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.*;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.mozilla.geckoview.*;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate;
import org.mozilla.geckoview.GeckoSession.PromptDelegate;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse;

public class MainActivity extends Activity {
    private static GeckoRuntime runtime;

    private static class Tab {
        GeckoSession s;
        Tab parent;
        String account, url = "", error, time = "";
        long start;
        boolean back, forward, home;
    }

    private final Map<String, Tab> tabs = new HashMap<>();
    private SharedPreferences prefs;
    private Tab current;
    private GeckoView view;
    private LinearLayout bar;
    private Button accountButton;
    private EditText address;
    private TextView timeView, homeTitle;
    private ScrollView homeView;
    private LinearLayout grid;
    private ProgressBar progress;
    private TextView errorView;
    private boolean fullScreen;
    private GeckoResult<PromptResponse> fileResult;
    private PromptDelegate.FilePrompt filePrompt;
    private PermissionDelegate.Callback permissionCallback;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        prefs = getSharedPreferences("accounts", MODE_PRIVATE);
        if (ids().isEmpty()) {
            prefs.edit().putString("ids", "1").putString("name1", "账号1")
                    .putString("current", "1").putInt("next", 2).apply();
        }
        if (runtime == null) runtime = GeckoRuntime.create(getApplicationContext());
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
        button("‹", v -> { if (isHome()) leaveHome(); else if (current.back) current.s.goBack(); });
        button("›", v -> { if (isHome()) leaveHome(); else if (current.forward) current.s.goForward(); });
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
        FrameLayout content = new FrameLayout(this);
        view = new GeckoView(this);
        content.addView(view);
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

    // ---- 账号 ----

    private List<String> ids() {
        String s = prefs.getString("ids", "");
        return s.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(s.split(",")));
    }

    private String name(String id) {
        return prefs.getString("name" + id, "账号" + id);
    }

    private void switchTo(String id) {
        prefs.edit().putString("current", id).apply();
        accountButton.setText(name(id));
        Tab t = tabs.get(id);
        if (t == null) {
            t = newTab(id);
            t.url = prefs.getString("url" + id, "");
            t.s.open(runtime);
            if (!t.url.isEmpty()) t.s.loadUri(t.url);
            tabs.put(id, t);
        }
        show(t);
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
                    Tab t = tabs.remove(id);
                    prefs.edit().putString("ids", String.join(",", all))
                            .remove("name" + id).remove("url" + id).apply();
                    switchTo(all.get(0));
                    for (; t != null; t = t.parent) t.s.close();
                    runtime.getStorageController().clearDataForSessionContext("account" + id);
                }).show();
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

    // ---- 页面 ----

    private void show(Tab t) {
        if (fullScreen && current != null) {
            current.s.exitFullScreen();
            setFullScreen(false);
        }
        if (current != t) {
            if (current != null) {
                current.s.setActive(false);
                view.releaseSession();
            }
            current = t;
            view.setSession(t.s);
        }
        t.s.setActive(!isHome());
        address.clearFocus();
        progress.setVisibility(View.GONE);
        showError();
    }

    /** 按当前页面状态切换主页、错误提示和地址栏。 */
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

    // ---- 主页 ----

    private boolean isHome() {
        return current.home || current.url.isEmpty();
    }

    private void openHome() {
        current.home = true;
        if (current.s.isOpen()) current.s.setActive(false);
        address.clearFocus();
        showError();
    }

    private void leaveHome() {
        if (current.url.isEmpty()) return;
        current.home = false;
        if (current.s.isOpen()) current.s.setActive(true);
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
        note.setText("独立账号 · 登录状态单独保存");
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
        ensureOpen(current);
        current.s.setActive(true);
        current.s.loadUri(url);
    }

    private void retry() {
        if (isHome()) return;
        boolean reopened = ensureOpen(current);
        boolean failed = current.error != null;
        current.error = null;
        showError();
        if (current.url.isEmpty()) return;
        if (reopened || failed) current.s.loadUri(current.url);
        else current.s.reload();
    }

    private boolean ensureOpen(Tab t) {
        if (t.s.isOpen()) return false;
        view.releaseSession();
        t.s.open(runtime);
        view.setSession(t.s);
        t.s.setActive(true);
        return true;
    }

    private void closePopup(Tab t) {
        if (t.parent == null || tabs.get(t.account) != t) return;
        tabs.put(t.account, t.parent);
        if (current == t) show(t.parent);
        t.s.close();
    }

    private Tab newTab(String account) {
        Tab t = new Tab();
        t.account = account;
        t.s = new GeckoSession(new GeckoSessionSettings.Builder()
                .contextId("account" + account).build());

        t.s.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession s, String url) {
                t.error = null;
                t.start = "about:blank".equals(url) ? 0 : SystemClock.elapsedRealtime();
                t.time = "";
                if (current == t) showError();
            }

            @Override
            public void onPageStop(GeckoSession s, boolean success) {
                if (t.start == 0) return;
                long ms = SystemClock.elapsedRealtime() - t.start;
                t.start = 0;
                if (!success) return;
                t.time = String.format(Locale.ROOT, "%.3f秒", ms / 1000.0);
                if (current == t) showError();
            }

            @Override
            public void onProgressChange(GeckoSession s, int p) {
                if (current != t) return;
                progress.setProgress(p);
                progress.setVisibility(p > 0 && p < 100 ? View.VISIBLE : View.GONE);
            }
        });

        t.s.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onLocationChange(GeckoSession s, String url,
                    List<PermissionDelegate.ContentPermission> perms, Boolean gesture) {
                if (url == null || url.equals("about:blank")) return;
                t.url = url;
                if (t.parent == null) prefs.edit().putString("url" + t.account, url).apply();
                if (current == t) showError();
            }

            @Override
            public void onCanGoBack(GeckoSession s, boolean can) {
                t.back = can;
            }

            @Override
            public void onCanGoForward(GeckoSession s, boolean can) {
                t.forward = can;
            }

            @Override
            public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri) {
                Tab child = newTab(t.account);
                child.parent = t;
                child.url = uri;
                tabs.put(t.account, child);
                view.post(() -> {
                    if (tabs.get(child.account) == child
                            && child.account.equals(current.account)) show(child);
                });
                return GeckoResult.fromValue(child.s);
            }

            @Override
            public GeckoResult<String> onLoadError(GeckoSession s, String uri,
                    WebRequestError e) {
                if (uri != null) t.url = uri;
                t.error = "打开失败（错误码 " + e.code + "，类别 " + e.category + "）\n"
                        + t.url + "\n\n点这里重试";
                if (current == t) showError();
                return null;
            }
        });

        t.s.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onFullScreen(GeckoSession s, boolean on) {
                if (current == t) setFullScreen(on);
            }

            @Override
            public void onCloseRequest(GeckoSession s) {
                closePopup(t);
            }

            @Override
            public void onExternalResponse(GeckoSession s, WebResponse response) {
                download(response);
            }

            @Override
            public void onCrash(GeckoSession s) {
                dead(t);
            }

            @Override
            public void onKill(GeckoSession s) {
                dead(t);
            }
        });

        t.s.setPromptDelegate(new Prompts());
        t.s.setPermissionDelegate(new Permissions());
        return t;
    }

    private void dead(Tab t) {
        t.error = "页面进程已被关闭\n\n点这里重新打开";
        t.back = t.forward = false;
        if (current == t) showError();
    }

    private void setFullScreen(boolean on) {
        fullScreen = on;
        bar.setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) progress.setVisibility(View.GONE);
        getWindow().getDecorView().setSystemUiVisibility(on
                ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0);
    }

    @Override
    public void onBackPressed() {
        if (fullScreen) current.s.exitFullScreen();
        else if (isHome() && !current.url.isEmpty()) leaveHome();
        else if (!isHome() && current.back && current.s.isOpen()) current.s.goBack();
        else if (current.parent != null) closePopup(current);
        else super.onBackPressed();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (current.s.isOpen() && !isHome()) current.s.setActive(true);
    }

    @Override
    protected void onStop() {
        if (current.s.isOpen()) current.s.setActive(false);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        view.releaseSession();
        for (Tab t : tabs.values()) for (; t != null; t = t.parent) t.s.close();
        super.onDestroy();
    }

    private void toast(String text) {
        Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }

    // ---- 下载 ----

    private void download(WebResponse r) {
        if (r.body == null) return;
        String disposition = null, type = null;
        for (Map.Entry<String, String> h : r.headers.entrySet()) {
            if (h.getKey().equalsIgnoreCase("content-disposition")) disposition = h.getValue();
            if (h.getKey().equalsIgnoreCase("content-type")) type = h.getValue().split(";")[0];
        }
        String file = URLUtil.guessFileName(r.uri, disposition, type);
        ContentResolver resolver = getApplicationContext().getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, file);
        if (type != null) values.put(MediaStore.Downloads.MIME_TYPE, type);
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        toast("开始下载：" + file);
        new Thread(() -> {
            Uri target = null;
            String result = "下载完成：" + file;
            try (InputStream in = r.body) {
                target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                try (OutputStream out = resolver.openOutputStream(target)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                }
            } catch (Exception e) {
                if (target != null) resolver.delete(target, null, null);
                result = "下载失败：" + file;
            }
            String message = result;
            runOnUiThread(() -> toast(message));
        }).start();
    }

    // ---- 网页对话框 ----

    private AlertDialog.Builder dialog(PromptDelegate.BasePrompt p,
            GeckoResult<PromptResponse> r, String title, String message) {
        return new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setOnDismissListener(d -> {
                    if (!p.isComplete()) r.complete(p.dismiss());
                });
    }

    private class Prompts implements PromptDelegate {
        @Override
        public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession s, AlertPrompt p) {
            GeckoResult<PromptResponse> r = new GeckoResult<>();
            dialog(p, r, p.title, p.message).setPositiveButton("确定", null).show();
            return r;
        }

        @Override
        public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession s, ButtonPrompt p) {
            GeckoResult<PromptResponse> r = new GeckoResult<>();
            dialog(p, r, p.title, p.message)
                    .setPositiveButton("确定", (d, w) ->
                            r.complete(p.confirm(ButtonPrompt.Type.POSITIVE)))
                    .setNegativeButton("取消", (d, w) ->
                            r.complete(p.confirm(ButtonPrompt.Type.NEGATIVE)))
                    .show();
            return r;
        }

        @Override
        public GeckoResult<PromptResponse> onTextPrompt(GeckoSession s, TextPrompt p) {
            GeckoResult<PromptResponse> r = new GeckoResult<>();
            EditText input = new EditText(MainActivity.this);
            input.setText(p.defaultValue);
            dialog(p, r, p.title, p.message).setView(input)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确定", (d, w) ->
                            r.complete(p.confirm(input.getText().toString())))
                    .show();
            return r;
        }

        @Override
        public GeckoResult<PromptResponse> onAuthPrompt(GeckoSession s, AuthPrompt p) {
            GeckoResult<PromptResponse> r = new GeckoResult<>();
            boolean onlyPassword =
                    (p.authOptions.flags & AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0;
            LinearLayout box = new LinearLayout(MainActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            EditText user = new EditText(MainActivity.this);
            user.setHint("用户名");
            EditText password = new EditText(MainActivity.this);
            password.setHint("密码");
            password.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            if (!onlyPassword) box.addView(user);
            box.addView(password);
            dialog(p, r, p.title, p.message).setView(box)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("登录", (d, w) -> {
                        String pw = password.getText().toString();
                        r.complete(onlyPassword ? p.confirm(pw)
                                : p.confirm(user.getText().toString(), pw));
                    }).show();
            return r;
        }

        @Override
        public GeckoResult<PromptResponse> onChoicePrompt(GeckoSession s, ChoicePrompt p) {
            List<ChoicePrompt.Choice> list = new ArrayList<>();
            for (ChoicePrompt.Choice c : p.choices) {
                if (c.items != null) {
                    for (ChoicePrompt.Choice i : c.items) {
                        if (!i.disabled && !i.separator) list.add(i);
                    }
                } else if (!c.disabled && !c.separator) list.add(c);
            }
            String[] labels = new String[list.size()];
            boolean[] checked = new boolean[list.size()];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = list.get(i).label;
                checked[i] = list.get(i).selected;
            }
            GeckoResult<PromptResponse> r = new GeckoResult<>();
            // 列表和说明文字不能同时显示，这里不设 message
            AlertDialog.Builder b = dialog(p, r, p.title, null);
            if (p.type == ChoicePrompt.Type.MULTIPLE) {
                b.setMultiChoiceItems(labels, checked, (d, i, on) -> checked[i] = on)
                        .setPositiveButton("确定", (d, w) -> {
                            List<String> picked = new ArrayList<>();
                            for (int i = 0; i < checked.length; i++) {
                                if (checked[i]) picked.add(list.get(i).id);
                            }
                            r.complete(p.confirm(picked.toArray(new String[0])));
                        });
            } else {
                b.setItems(labels, (d, i) -> r.complete(p.confirm(list.get(i).id)));
            }
            b.show();
            return r;
        }

        @Override
        public GeckoResult<PromptResponse> onFilePrompt(GeckoSession s, FilePrompt p) {
            if (p.type == FilePrompt.Type.FOLDER || fileResult != null) {
                return GeckoResult.fromValue(p.dismiss());
            }
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.type == FilePrompt.Type.MULTIPLE);
            fileResult = new GeckoResult<>();
            filePrompt = p;
            GeckoResult<PromptResponse> r = fileResult;
            try {
                startActivityForResult(intent, 1);
            } catch (ActivityNotFoundException e) {
                fileResult = null;
                return GeckoResult.fromValue(p.dismiss());
            }
            return r;
        }
    }

    @Override
    protected void onActivityResult(int request, int code, Intent data) {
        if (request != 1 || fileResult == null) return;
        List<Uri> uris = new ArrayList<>();
        if (code == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        }
        fileResult.complete(uris.isEmpty() ? filePrompt.dismiss()
                : filePrompt.confirm(this, uris.toArray(new Uri[0])));
        fileResult = null;
        filePrompt = null;
    }

    // ---- 权限 ----

    private class Permissions implements PermissionDelegate {
        @Override
        public void onAndroidPermissionsRequest(GeckoSession s, String[] permissions,
                Callback callback) {
            if (permissions == null || permissionCallback != null) {
                callback.reject();
                return;
            }
            permissionCallback = callback;
            requestPermissions(permissions, 2);
        }

        @Override
        public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s,
                ContentPermission perm) {
            if (perm.permission != PERMISSION_GEOLOCATION) {
                return GeckoResult.fromValue(ContentPermission.VALUE_PROMPT);
            }
            GeckoResult<Integer> r = new GeckoResult<>();
            allow("允许网页获取位置？", yes -> r.complete(yes
                    ? ContentPermission.VALUE_ALLOW : ContentPermission.VALUE_DENY));
            return r;
        }

        @Override
        public void onMediaPermissionRequest(GeckoSession s, String uri, MediaSource[] video,
                MediaSource[] audio, MediaCallback callback) {
            allow("允许 " + Uri.parse(uri).getHost() + " 使用摄像头/麦克风？", yes -> {
                if (!yes) callback.reject();
                else callback.grant(video == null || video.length == 0 ? null : video[0],
                        audio == null || audio.length == 0 ? null : audio[0]);
            });
        }
    }

    private void allow(String message, Consumer<Boolean> done) {
        boolean[] yes = {false};
        new AlertDialog.Builder(this).setMessage(message)
                .setNegativeButton("拒绝", null)
                .setPositiveButton("允许", (d, w) -> yes[0] = true)
                .setOnDismissListener(d -> done.accept(yes[0]))
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != 2 || permissionCallback == null) return;
        boolean granted = false;
        for (int r : results) granted |= r == PackageManager.PERMISSION_GRANTED;
        if (granted) permissionCallback.grant();
        else permissionCallback.reject();
        permissionCallback = null;
    }
}
