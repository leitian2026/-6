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
import android.graphics.drawable.ColorDrawable;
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
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.*;
import android.widget.*;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.ScriptHandler;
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

/** 系统 WebView 版：界面样式与知文一致，多标签，每个账号一个独立的 WebView Profile。 */
public class MainActivity extends Activity {
    private static final int BLUE = Color.rgb(35, 105, 190);
    private static final int INK = Color.rgb(35, 45, 58);
    private static final int MUTED = Color.rgb(125, 135, 148);
    private static final int ICON = Color.rgb(55, 65, 80);
    private static final int FIELD = Color.rgb(238, 241, 245);
    private static final int DIVIDER = Color.rgb(228, 232, 237);
    private static final int STRIP = Color.rgb(222, 224, 228);
    private static final int TOOLBAR = Color.rgb(245, 246, 248);
    private static final int[] ACCOUNT_COLORS = {
            Color.rgb(35, 105, 190), Color.rgb(34, 150, 94), Color.rgb(226, 125, 35),
            Color.rgb(142, 84, 200), Color.rgb(205, 66, 72), Color.rgb(0, 148, 160),
            Color.rgb(212, 76, 148), Color.rgb(125, 96, 64)};
    private static final int[] SHORTCUT_COLORS = {
            Color.rgb(204, 120, 92), Color.rgb(35, 105, 190), Color.rgb(46, 139, 87),
            Color.rgb(142, 84, 180), Color.rgb(214, 90, 90), Color.rgb(48, 140, 160),
            Color.rgb(196, 140, 40), Color.rgb(90, 100, 120)};

    /** 当前标签之外最多保留几个活着的 WebView；界面不可见时只留 2 个。 */
    private static final int MAX_BACKGROUND = 4;
    private static final int MAX_BACKGROUND_HIDDEN = 2;
    private static final int LOAD_NONE = 0, LOAD_CONNECTING = 1, LOAD_STARTED = 2;

    private static class Tab {
        WebView web;
        /** WebView 被回收时保存的后退历史。 */
        Bundle state;
        String account, url = "", title = "", error, time = "";
        /** 从起始页点开的快捷方式网址：网页报告图标时记到它名下。 */
        String iconUrl;
        long start, lastUsed;
        int loading;
        boolean home;
        /** 计时从点击算起，网页开始加载时不重置。 */
        boolean fromTap;
        /** 从起始页打开网址：新网页画出来之前用白底盖住旧网页。 */
        boolean cover;
        LinearLayout stripView;
        /** 已注入到这个 WebView 的用户脚本，键是脚本编号。 */
        final Map<String, ScriptHandler> scripts = new HashMap<>();
        /** 这个 WebView 的脚本存储口令；没有脚本要存数据时是 null。 */
        Map<String, String> tokens;
    }

    private final List<Tab> tabs = new ArrayList<>();
    private SharedPreferences prefs;
    private Tab current;
    private boolean multi, tabsDirty, tabletLayout;
    private long useCounter;
    private LinearLayout root, topBar, bottomBar, homeBox, strip, switcher;
    private HorizontalScrollView stripScroll;
    private GridLayout grid;
    private TextView searchBox;
    /** 已读到内存的快捷方式图标，键是快捷方式网址。 */
    private final Map<String, Bitmap> icons = new HashMap<>();
    private FrameLayout rootFrame, content;
    private TextView chip, tabCount, phoneTabCount, errorView, homeTitle, timeView;
    private View tabCountBox, refreshButton, progressLine, coverView;
    private ImageView back, forward, phoneBack, phoneForward, homeButton, menuButton;
    private EditText address;
    private ScrollView homeView;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCallback;
    private ValueCallback<Uri[]> files;
    private BaseAdapter switcherAdapter;
    private String chipKey;
    private UserScripts userScripts;
    private boolean installing;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        prefs = getSharedPreferences("accounts", MODE_PRIVATE);
        if (ids().isEmpty()) {
            prefs.edit().putString("ids", "1").putString("name1", "账号1")
                    .putString("current", "1").putInt("next", 2).apply();
        }
        userScripts = new UserScripts(getApplicationContext());
        multi = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        if (!multi) toast("本机 WebView 不支持账号隔离，所有账号共用登录状态");
        Tab first = loadTabs();
        buildUi();
        applyLayout();
        select(first);
    }

    // ───────────────────────── 界面 ─────────────────────────

    private void buildUi() {
        rootFrame = new FrameLayout(this);
        // 让根布局接住焦点，地址栏 clearFocus 后不会立刻又抢回去
        rootFrame.setFocusableInTouchMode(true);
        rootFrame.setDefaultFocusHighlightEnabled(false);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        rootFrame.setOnApplyWindowInsetsListener((v, in) -> {
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        rootFrame.addView(root, new FrameLayout.LayoutParams(-1, -1));

        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(8), dp(6), dp(8), dp(6));

        chip = new TextView(this);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setSingleLine();
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setOnClickListener(v -> newTab(current.account));

        back = iconButton(Icons.BACK, "后退", v -> goBack());
        forward = iconButton(Icons.FORWARD, "前进", v -> goForward());
        homeButton = iconButton(Icons.HOME, "主页", v -> openHome());

        address = new EditText(this);
        address.setSingleLine();
        address.setHint("搜索或输入网址");
        address.setTextSize(14);
        address.setTextColor(INK);
        address.setHintTextColor(MUTED);
        address.setSelectAllOnFocus(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setBackground(rounded(FIELD, 20));
        address.setPadding(dp(16), 0, dp(78), 0);
        address.setOnEditorActionListener((v, action, event) -> {
            if (event != null && event.getAction() != KeyEvent.ACTION_DOWN) return true;
            go(address.getText().toString().trim());
            return true;
        });
        address.setOnFocusChangeListener((v, focus) -> {
            bottomBar.setVisibility(focus || tabletLayout ? View.GONE : View.VISIBLE);
            timeView.setVisibility(focus ? View.INVISIBLE : View.VISIBLE);
        });
        timeView = new TextView(this);
        timeView.setTextSize(11);
        timeView.setTextColor(Color.BLACK);
        timeView.setGravity(Gravity.END);
        FrameLayout urlBox = new FrameLayout(this);
        urlBox.addView(address, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams timeParams =
                new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        timeParams.setMarginEnd(dp(14));
        urlBox.addView(timeView, timeParams);

        refreshButton = iconButton(Icons.REFRESH, "刷新", v -> retry());
        tabCount = countBox();
        tabCountBox = countButton(tabCount);
        menuButton = iconButton(Icons.MORE, "菜单", this::showMenu);

        topBar.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        topBar.addView(forward, new LinearLayout.LayoutParams(dp(40), dp(40)));
        topBar.addView(homeButton, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout.LayoutParams urlParams = new LinearLayout.LayoutParams(0, dp(40), 1);
        urlParams.leftMargin = dp(8);
        topBar.addView(urlBox, urlParams);
        topBar.addView(refreshButton, new LinearLayout.LayoutParams(dp(40), dp(40)));
        topBar.addView(tabCountBox, new LinearLayout.LayoutParams(dp(40), dp(40)));
        topBar.addView(menuButton, new LinearLayout.LayoutParams(dp(40), dp(40)));
        topBar.addView(chip, 0, new LinearLayout.LayoutParams(-2, dp(36)));

        content = new FrameLayout(this);
        content.setBackgroundColor(Color.WHITE);
        homeView = new StartScroll(this);
        homeView.setFillViewport(true);
        homeView.setBackgroundColor(Color.rgb(245, 247, 250));
        content.addView(homeView);
        coverView = new View(this);
        coverView.setBackgroundColor(Color.WHITE);
        coverView.setClickable(true);
        coverView.setVisibility(View.GONE);
        content.addView(coverView);
        errorView = new TextView(this);
        errorView.setGravity(Gravity.CENTER);
        errorView.setClickable(true);
        errorView.setOnClickListener(v -> retry());
        errorView.setBackgroundColor(0xFF333333);
        errorView.setTextColor(0xFFFFFFFF);
        content.addView(errorView);
        progressLine = new View(this);
        progressLine.setVisibility(View.GONE);
        content.addView(progressLine, new FrameLayout.LayoutParams(-1, dp(1), Gravity.TOP));

        bottomBar = new LinearLayout(this);
        bottomBar.setPadding(0, dp(4), 0, dp(4));
        phoneBack = iconButton(Icons.BACK, "后退", v -> goBack());
        phoneForward = iconButton(Icons.FORWARD, "前进", v -> goForward());
        phoneTabCount = countBox();
        View[] bottom = {
                iconButton(Icons.MORE, "菜单", this::showMenu),
                iconButton(Icons.REFRESH, "刷新", v -> retry()),
                phoneBack, phoneForward,
                iconButton(Icons.ADD, "新建标签", v -> chooseAccount()),
                countButton(phoneTabCount)};
        for (View v : bottom) bottomBar.addView(v, new LinearLayout.LayoutParams(0, dp(40), 1));

        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(bottomBar, new LinearLayout.LayoutParams(-1, -2));
        setContentView(rootFrame);
    }

    /** 手机：账号 + 地址栏在顶部，按钮在底部。平板：标签条 + 单行工具栏。 */
    private void applyLayout() {
        boolean tablet = isTablet();
        tabletLayout = tablet;
        int visibility = tablet ? View.VISIBLE : View.GONE;
        for (View v : new View[] {back, forward, homeButton, refreshButton, tabCountBox, menuButton}) {
            v.setVisibility(visibility);
        }
        // 平板把账号标识放到地址栏之后、刷新之前；手机在最左侧
        topBar.removeView(chip);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(36));
        if (tablet) params.leftMargin = dp(4);
        topBar.addView(chip, tablet ? topBar.indexOfChild(refreshButton) : 0, params);
        bottomBar.setVisibility(tablet || address.hasFocus() ? View.GONE : View.VISIBLE);
        if (tablet) ensureStrip();
        if (stripScroll != null) stripScroll.setVisibility(visibility);
        topBar.setBackgroundColor(tablet ? TOOLBAR : Color.WHITE);
        bottomBar.setBackgroundColor(Color.WHITE);
        rootFrame.setBackgroundColor(tablet ? STRIP : Color.WHITE);
        getWindow().setBackgroundDrawable(new ColorDrawable(tablet ? STRIP : Color.WHITE));
        getWindow().setStatusBarColor(tablet ? STRIP : Color.WHITE);
        getWindow().setNavigationBarColor(tablet ? STRIP : Color.WHITE);
        if (fullView == null) lightBars();
    }

    /** 浅色底上用深色的状态栏 / 导航栏图标。 */
    private void lightBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private Drawable circleRipple() {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(48, 0, 0, 0)), null,
                new InsetDrawable(mask, dp(6)));
    }

    private ImageView iconButton(int kind, String description, View.OnClickListener click) {
        ImageView button = new ImageView(this);
        button.setBackground(circleRipple());
        button.setPadding(0, 0, 0, 0);
        button.setImageDrawable(new Icons(kind, ICON, dp(24)));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setContentDescription(description);
        button.setOnClickListener(click);
        return button;
    }

    private TextView countBox() {
        TextView text = new TextView(this);
        text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextColor(ICON);
        text.setGravity(Gravity.CENTER);
        text.setIncludeFontPadding(false);
        GradientDrawable frame = rounded(Color.TRANSPARENT, 4);
        frame.setStroke(dp(2), ICON);
        text.setBackground(frame);
        return text;
    }

    private View countButton(TextView text) {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(circleRipple());
        box.setPadding(0, 0, 0, 0);
        box.addView(text, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        box.setContentDescription("标签页");
        box.setOnClickListener(v -> showSwitcher());
        return box;
    }

    private void updateCount() {
        String count = String.valueOf(tabs.size());
        tabCount.setText(count);
        phoneTabCount.setText(count);
    }

    /** 账号标识：默认编号账号是账号色实心圆 + 白色数字，改过名的是圆点 + 名称。没变化就不处理。 */
    private void bindChip(String id) {
        String name = name(id);
        String key = id + "/" + name;
        if (key.equals(chipKey)) return;
        chipKey = key;
        int color = accountColor(id);
        boolean circle = name.matches("账号\\s*\\d+");
        chip.setText(circle ? name.substring(2).trim() : name);
        chip.setContentDescription(name + "，新建标签");
        chip.setTextColor(circle ? Color.WHITE : color);
        chip.setTextSize(circle ? TypedValue.COMPLEX_UNIT_DIP : TypedValue.COMPLEX_UNIT_SP, circle ? 11 : 13);
        chip.setIncludeFontPadding(!circle);
        chip.setMinWidth(dp(circle ? 36 : 40));
        chip.setMaxWidth(dp(circle ? 36 : 110));
        chip.setGravity(circle ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
        chip.setCompoundDrawablesWithIntrinsicBounds(circle ? null : dot(color, 8), null, null, null);
        chip.setCompoundDrawablePadding(dp(5));
        chip.setBackground(circle ? new InsetDrawable(dot(color, 18), dp(9))
                : rounded(tint(color, 0.14f), 18));
        chip.setPadding(circle ? 0 : dp(10), 0, circle ? 0 : dp(12), 0);
    }

    private Drawable dot(int color, int size) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setSize(dp(size), dp(size));
        return d;
    }

    private int tint(int color, float ratio) {
        return Color.rgb(255 - (int) ((255 - Color.red(color)) * ratio),
                255 - (int) ((255 - Color.green(color)) * ratio),
                255 - (int) ((255 - Color.blue(color)) * ratio));
    }

    private void showMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        if (!isTablet()) popup.getMenu().add(0, 1, 0, "起始页");
        popup.getMenu().add(0, 2, 1, "当前账号改名");
        popup.getMenu().add(0, 3, 2, "删除当前账号");
        popup.getMenu().add(0, 4, 3, "脚本");
        popup.getMenu().add(0, 5, 4, "Greasy Fork");
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) openHome();
            else if (item.getItemId() == 2) renameAccount();
            else if (item.getItemId() == 4) showScripts();
            else if (item.getItemId() == 5) go("https://greasyfork.org/zh-CN/scripts");
            else confirmDelete();
            return true;
        });
        popup.show();
    }

    // ───────────────────────── 标签条（平板） ─────────────────────────

    /** 第一次进入平板布局时创建，之后只增删 / 刷新对应的那一项。 */
    private void ensureStrip() {
        if (strip != null) return;
        stripScroll = new HorizontalScrollView(this);
        stripScroll.setHorizontalScrollBarEnabled(false);
        stripScroll.setPadding(dp(4), dp(4), dp(4), 0);
        strip = new LinearLayout(this);
        stripScroll.addView(strip);
        ImageView add = iconButton(Icons.ADD, "新建标签", v -> chooseAccount());
        strip.addView(add, new LinearLayout.LayoutParams(dp(40), dp(36)));
        for (Tab t : tabs) addStripTab(t);
        root.addView(stripScroll, 0, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addStripTab(Tab t) {
        if (strip == null) return;
        LinearLayout item = new LinearLayout(this);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(12), 0, dp(4), 0);
        TextView label = new TextView(this);
        label.setTextSize(13);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setMaxWidth(dp(160));
        label.setCompoundDrawablesWithIntrinsicBounds(dot(accountColor(t.account), 8), null, null, null);
        label.setCompoundDrawablePadding(dp(8));
        item.addView(label);
        ImageView close = new ImageView(this);
        close.setImageDrawable(new Icons(Icons.CLOSE, ICON, dp(14)));
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setContentDescription("关闭标签");
        close.setOnClickListener(v -> closeTab(t));
        item.addView(close, new LinearLayout.LayoutParams(dp(30), dp(36)));
        item.setOnClickListener(v -> select(t));
        t.stripView = item;
        // 插在“＋”前面
        strip.addView(item, strip.getChildCount() - 1, new LinearLayout.LayoutParams(-2, dp(36)));
        updateStripLabel(t);
        styleStripTab(t);
    }

    private void styleStripTab(Tab t) {
        if (t.stripView == null) return;
        boolean selected = t == current;
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(selected ? TOOLBAR : Color.TRANSPARENT);
        float r = dp(10);
        shape.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        t.stripView.setBackground(shape);
        t.stripView.setPadding(dp(12), 0, dp(4), 0);
        TextView label = (TextView) t.stripView.getChildAt(0);
        label.setTextColor(accountColor(t.account));
        label.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.stripView.getChildAt(1).setVisibility(selected ? View.VISIBLE : View.GONE);
    }

    private String label(Tab t) {
        if (t.url.isEmpty() || t.home) return "起始页";
        if (!t.title.isEmpty()) return t.title;
        String host = Uri.parse(t.url).getHost();
        return host == null ? t.url : host;
    }

    private void updateStripLabel(Tab t) {
        if (t.stripView == null) return;
        TextView view = (TextView) t.stripView.getChildAt(0);
        String text = label(t);
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    // ───────────────────────── 标签切换页 ─────────────────────────

    private void showSwitcher() {
        if (switcher != null) return;
        address.clearFocus();
        hideKeyboard();
        switcher = new LinearLayout(this);
        switcher.setOrientation(LinearLayout.VERTICAL);
        switcher.setBackgroundColor(TOOLBAR);
        switcher.setClickable(true);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(8), dp(8), dp(8));
        header.addView(iconButton(Icons.BACK, "返回", v -> hideSwitcher()),
                new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView title = new TextView(this);
        title.setText("标签页");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(INK);
        title.setPadding(dp(8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(iconButton(Icons.ADD, "新建标签", v -> chooseAccount()),
                new LinearLayout.LayoutParams(dp(40), dp(40)));
        switcher.addView(header);

        ListView list = new ListView(this);
        list.setDivider(null);
        switcherAdapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return tabs.size();
            }

            @Override
            public Object getItem(int position) {
                return tabs.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View reuse, ViewGroup parent) {
                return bindCard(tabs.get(position), (LinearLayout) reuse);
            }
        };
        list.setAdapter(switcherAdapter);
        list.setSelection(Math.max(0, tabs.indexOf(current)));
        switcher.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        rootFrame.addView(switcher, new FrameLayout.LayoutParams(-1, -1));
    }

    /** 只给屏幕上看得见的行绑定数据；行视图复用。 */
    private View bindCard(Tab t, LinearLayout row) {
        if (row == null) {
            row = new LinearLayout(this);
            row.setPadding(dp(12), dp(5), dp(12), dp(5));
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14), dp(10), dp(4), dp(10));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < 3; i++) {
                TextView text = new TextView(this);
                text.setSingleLine();
                text.setEllipsize(TextUtils.TruncateAt.END);
                text.setTextSize(i == 1 ? 15 : 12);
                text.setTextColor(i == 1 ? INK : MUTED);
                texts.addView(text);
            }
            card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(iconButton(Icons.CLOSE, "关闭标签", null),
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
            row.addView(card, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout card = (LinearLayout) row.getChildAt(0);
        LinearLayout texts = (LinearLayout) card.getChildAt(0);
        int color = accountColor(t.account);
        GradientDrawable shape = rounded(tint(color, 0.10f), 12);
        shape.setStroke(dp(t == current ? 2 : 1), t == current ? color : tint(color, 0.35f));
        card.setBackground(shape);
        card.setPadding(dp(14), dp(10), dp(4), dp(10));
        TextView account = (TextView) texts.getChildAt(0);
        account.setText(name(t.account));
        account.setTextColor(color);
        ((TextView) texts.getChildAt(1)).setText(label(t));
        ((TextView) texts.getChildAt(2)).setText(t.home ? "" : t.url);
        card.getChildAt(1).setOnClickListener(v -> closeTab(t));
        card.setOnClickListener(v -> {
            hideSwitcher();
            select(t);
        });
        return row;
    }

    private void hideSwitcher() {
        if (switcher == null) return;
        rootFrame.removeView(switcher);
        switcher = null;
        switcherAdapter = null;
    }

    // ───────────────────────── 标签与账号 ─────────────────────────

    /** 读取保存的标签；旧版只有每个账号一个网址，转成每个账号一个标签。返回要选中的标签。 */
    private Tab loadTabs() {
        List<String> ids = ids();
        String saved = prefs.getString("tabs", null);
        if (saved != null) {
            try {
                JSONArray list = new JSONArray(saved);
                for (int i = 0; i < list.length(); i++) {
                    JSONArray item = list.getJSONArray(i);
                    if (!ids.contains(item.getString(0))) continue;
                    Tab t = tab(item.getString(0));
                    t.url = item.getString(1);
                    t.title = item.getString(2);
                    t.home = item.getBoolean(3);
                    tabs.add(t);
                }
            } catch (JSONException e) {
                tabs.clear();
            }
        } else {
            for (String id : ids) {
                String url = prefs.getString("url" + id, "");
                if (url.isEmpty()) continue;
                Tab t = tab(id);
                t.url = url;
                tabs.add(t);
            }
            tabsDirty = true;
        }
        int index = prefs.getInt("tabIndex", -1);
        if (saved != null && index >= 0 && index < tabs.size()) return tabs.get(index);
        String account = prefs.getString("current", ids.get(0));
        for (Tab t : tabs) {
            if (t.account.equals(account)) return t;
        }
        Tab t = tab(ids.contains(account) ? account : ids.get(0));
        tabs.add(t);
        tabsDirty = true;
        return t;
    }

    private void saveTabs() {
        int index = tabs.indexOf(current);
        if (!tabsDirty && index == prefs.getInt("tabIndex", -1)) return;
        JSONArray list = new JSONArray();
        for (Tab t : tabs) {
            list.put(new JSONArray().put(t.account).put(t.url).put(t.title).put(t.home));
        }
        prefs.edit().putString("tabs", list.toString()).putInt("tabIndex", index)
                .putString("current", current.account).apply();
        tabsDirty = false;
    }

    private Tab tab(String account) {
        Tab t = new Tab();
        t.account = account;
        return t;
    }

    private void newTab(String account) {
        Tab t = tab(account);
        tabs.add(t);
        tabsDirty = true;
        addStripTab(t);
        hideSwitcher();
        select(t);
    }

    private void select(Tab t) {
        Tab old = current;
        if (old != null && old != t && old.web != null) {
            old.web.setVisibility(View.GONE);
            old.web.onPause();
        }
        current = t;
        t.lastUsed = ++useCounter;
        if (!t.url.isEmpty() && !t.home) {
            ensureWeb(t);
            t.web.setVisibility(View.VISIBLE);
            t.web.onResume();
        }
        address.clearFocus();
        hideKeyboard();
        updateCount();
        if (old != null) styleStripTab(old);
        styleStripTab(t);
        if (t.stripView != null) {
            View item = t.stripView;
            item.post(() -> item.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, item.getWidth(), item.getHeight())));
        }
        trimWebViews(MAX_BACKGROUND);
        refresh();
    }

    private void closeTab(Tab t) {
        int index = tabs.indexOf(t);
        if (index < 0) return;
        tabs.remove(index);
        tabsDirty = true;
        if (t.stripView != null) strip.removeView(t.stripView);
        destroyWeb(t);
        if (t == current) {
            current = null;
            if (tabs.isEmpty()) {
                // 最后一个标签关掉后，给同一账号开一个起始页
                hideSwitcher();
                newTab(t.account);
                return;
            }
            select(tabs.get(Math.min(index, tabs.size() - 1)));
        } else {
            updateCount();
        }
        if (switcherAdapter != null) switcherAdapter.notifyDataSetChanged();
    }

    /** 当前标签之外只保留最近用过的 keep 个 WebView，其余保存后退历史后销毁。 */
    private void trimWebViews(int keep) {
        List<Tab> alive = new ArrayList<>();
        for (Tab t : tabs) {
            if (t != current && t.web != null) alive.add(t);
        }
        if (alive.size() <= keep) return;
        alive.sort((a, b) -> Long.compare(b.lastUsed, a.lastUsed));
        for (Tab t : alive.subList(keep, alive.size())) {
            Bundle state = new Bundle();
            t.state = t.web.saveState(state) == null ? null : state;
            destroyWeb(t);
        }
    }

    private void destroyWeb(Tab t) {
        if (t.web == null) return;
        content.removeView(t.web);
        t.web.destroy();
        t.web = null;
        t.scripts.clear();
        t.tokens = null;
        t.loading = LOAD_NONE;
        t.start = 0;
        t.fromTap = false;
        t.cover = false;
    }

    private List<String> ids() {
        String s = prefs.getString("ids", "");
        return s.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(s.split(",")));
    }

    private String name(String id) {
        return prefs.getString("name" + id, "账号" + id);
    }

    /** 新建标签：先选账号，也可以当场新建账号。 */
    private void chooseAccount() {
        List<String> ids = ids();
        List<String> names = new ArrayList<>();
        for (String id : ids) names.add(name(id));
        names.add("＋ 新建账号");
        new AlertDialog.Builder(this).setTitle("用哪个账号打开")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    if (i < ids.size()) newTab(ids.get(i));
                    else createAccount();
                }).show();
    }

    private void createAccount() {
        ask("新账号名称", "", n -> {
            int next = prefs.getInt("next", 2);
            String id = String.valueOf(next);
            List<String> all = ids();
            all.add(id);
            prefs.edit().putString("ids", String.join(",", all))
                    .putString("name" + id, n.isEmpty() ? "账号" + id : n)
                    .putInt("next", next + 1).apply();
            newTab(id);
        });
    }

    private void renameAccount() {
        String id = current.account;
        ask("改名", name(id), n -> {
            if (n.isEmpty()) return;
            prefs.edit().putString("name" + id, n).apply();
            refresh();
        });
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

    private void confirmDelete() {
        String id = current.account;
        if (ids().size() == 1) {
            toast("至少保留一个账号");
            return;
        }
        new AlertDialog.Builder(this).setMessage("删除“" + name(id) + "”和它的标签、网站数据？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> deleteAccount(id)).show();
    }

    private void deleteAccount(String id) {
        List<String> all = ids();
        all.remove(id);
        prefs.edit().putString("ids", String.join(",", all))
                .remove("name" + id).remove("url" + id).apply();
        for (int i = tabs.size() - 1; i >= 0; i--) {
            Tab t = tabs.get(i);
            if (!t.account.equals(id)) continue;
            tabs.remove(i);
            if (t.stripView != null) strip.removeView(t.stripView);
            destroyWeb(t);
        }
        current = null;
        tabsDirty = true;
        if (tabs.isEmpty()) newTab(all.get(0));
        else select(tabs.get(0));
        if (multi) deleteProfile("account" + id);
        userScripts.removeAccount(id);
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

    // ───────────────────────── 网页 ─────────────────────────

    /** 标签第一次真正要显示网页时才创建 WebView；被回收过的优先恢复后退历史。 */
    private void ensureWeb(Tab t) {
        if (t.web != null) return;
        createWeb(t);
        boolean restored = t.state != null && t.web.restoreState(t.state) != null;
        t.state = null;
        if (!restored && !t.url.isEmpty()) startLoad(t, t.url);
    }

    private void startLoad(Tab t, String url) {
        t.loading = LOAD_CONNECTING;
        t.start = 0;
        t.fromTap = false;
        t.web.loadUrl(url);
    }

    private void createWeb(Tab t) {
        WebView web = new WebView(this);
        t.web = web;
        // setProfile 必须在 WebView 做任何其他事之前调用
        if (multi) WebViewCompat.setProfile(web, "account" + t.account);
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
        for (UserScripts.Script s : userScripts.list()) applyScript(t, s);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                // 网页里另点了链接：按新网页重新计时
                if (request.hasGesture()) t.fromTap = false;
                String target = request.getUrl().toString();
                if (request.isForMainFrame() && UserScripts.isScriptUrl(target)) {
                    if (request.isRedirect()) {
                        t.loading = LOAD_NONE;
                        t.cover = false;
                        if (current == t) refresh();
                    }
                    downloadScript(target);
                    return true;
                }
                String scheme = request.getUrl().getScheme();
                return !"http".equals(scheme) && !"https".equals(scheme);
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap icon) {
                t.error = null;
                if (!t.fromTap) t.start = SystemClock.elapsedRealtime();
                t.time = "";
                t.loading = LOAD_STARTED;
                if (current == t) refresh();
            }

            @Override
            public void onPageCommitVisible(WebView v, String url) {
                // 此后内核不会再画出上一页
                if (!t.cover || t.loading == LOAD_CONNECTING) return;
                t.cover = false;
                if (current == t) refresh();
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                // 点击后新网页还没开始，这是上一页迟到的回调
                if (t.fromTap && t.loading == LOAD_CONNECTING && t.error == null) return;
                t.loading = LOAD_NONE;
                t.fromTap = false;
                t.cover = false;
                if (t.start != 0) {
                    long ms = SystemClock.elapsedRealtime() - t.start;
                    t.start = 0;
                    if (t.error == null) t.time = String.format(Locale.ROOT, "%.3f秒", ms / 1000.0);
                }
                if (current == t) refresh();
            }

            @Override
            public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
                if (url == null || url.equals("about:blank")) return;
                if (!url.equals(t.url)) {
                    t.url = url;
                    tabsDirty = true;
                    updateStripLabel(t);
                }
                if (current == t) refresh();
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest request,
                    WebResourceError error) {
                if (!request.isForMainFrame()) return;
                t.error = "打开失败（" + error.getDescription() + "）\n\n点这里重试";
                if (current == t) refresh();
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                destroyWeb(t);
                t.state = null;
                if (current == t) select(t);
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedIcon(WebView v, Bitmap icon) {
                saveIcon(t, v.getUrl(), icon);
            }

            @Override
            public void onReceivedTitle(WebView v, String title) {
                if (title == null || title.equals(t.title) || title.equals("about:blank")) return;
                t.title = title;
                tabsDirty = true;
                updateStripLabel(t);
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
                lightBars();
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
    }

    @Override
    protected void onActivityResult(int request, int code, Intent data) {
        if (request != 1 || files == null) return;
        files.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(code, data));
        files = null;
    }

    // ───────────────────────── 用户脚本 ─────────────────────────

    /** 按脚本当前的开关状态，只更新这一个脚本在这个 WebView 里的注入。下次打开或刷新网页时生效。 */
    private void applyScript(Tab t, UserScripts.Script s) {
        ScriptHandler old = t.scripts.remove(s.id);
        if (old != null) old.remove();
        if (t.tokens != null) t.tokens.remove(s.id);
        if (!s.enabled || !userScripts.list().contains(s)
                || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        String js = userScripts.js(s);
        if (js == null) return;
        if (userScripts.needsStorage(s)) {
            if (t.tokens == null) {
                t.tokens = new java.util.concurrent.ConcurrentHashMap<>();
                t.web.addJavascriptInterface(new UserScripts.Bridge(getApplicationContext(),
                        t.account, t.tokens), UserScripts.BRIDGE);
            }
            t.tokens.put(s.id, s.token);
        }
        t.scripts.put(s.id, WebViewCompat.addDocumentStartJavaScript(
                t.web, js, UserScripts.originRules(s.meta)));
    }

    private void applyScriptToAll(UserScripts.Script s) {
        for (Tab t : tabs) {
            if (t.web != null) applyScript(t, s);
        }
    }

    /** 只在用户点安装链接时联网：下载脚本和它声明的 @require，一次性后台线程，失败不重试。 */
    private void downloadScript(String url) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            toast("系统 WebView 版本太旧，装不了脚本");
            return;
        }
        if (installing) return;
        installing = true;
        toast("正在下载脚本…");
        new Thread(() -> {
            String code = null, problem = null;
            StringBuilder requires = new StringBuilder();
            UserScripts.Meta meta = null;
            try {
                code = UserScripts.download(url);
                meta = UserScripts.parse(code);
                if (meta == null || meta.name.isEmpty()) problem = "这不是用户脚本";
                else if (!UserScripts.unsupported(meta).isEmpty()) {
                    problem = "这个脚本用到了暂不支持的接口：\n"
                            + String.join("\n", UserScripts.unsupported(meta));
                } else {
                    for (String library : meta.require) {
                        requires.append(UserScripts.download(library)).append("\n;\n");
                    }
                }
            } catch (IOException e) {
                problem = "下载失败：" + e.getMessage();
            }
            String source = code, message = problem;
            UserScripts.Meta parsed = meta;
            runOnUiThread(() -> {
                installing = false;
                if (isFinishing() || isDestroyed()) return;
                if (message != null) {
                    new AlertDialog.Builder(this).setMessage(message)
                            .setPositiveButton("确定", null).show();
                } else {
                    confirmInstall(source, requires.toString(), parsed);
                }
            });
        }).start();
    }

    private void confirmInstall(String code, String requires, UserScripts.Meta meta) {
        List<String> sites = new ArrayList<>(meta.match);
        sites.addAll(meta.include);
        String where = sites.isEmpty() ? "所有网站"
                : String.join("\n", sites.subList(0, Math.min(6, sites.size())))
                + (sites.size() > 6 ? "\n…共 " + sites.size() + " 条" : "");
        String text = "版本 " + meta.version + "\n" + meta.description
                + "\n\n运行网站：\n" + where
                + "\n\n脚本能读取和修改这些网页的内容，包括已登录的账号。"
                + (UserScripts.usesMenu(meta) ? "\n\n注意：这个脚本的菜单命令在本应用里用不了。" : "");
        new AlertDialog.Builder(this).setTitle(meta.name).setMessage(text)
                .setNegativeButton("取消", null)
                .setPositiveButton("安装", (d, w) -> {
                    try {
                        applyScriptToAll(userScripts.install(code, requires, meta));
                        toast("已安装，刷新网页后生效");
                    } catch (IOException e) {
                        toast("保存失败");
                    }
                }).show();
    }

    private void showScripts() {
        if (userScripts.list().isEmpty()) {
            toast("还没有脚本，到 Greasy Fork 点“安装”");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(12), 0);
        for (UserScripts.Script s : userScripts.list()) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            Switch toggle = new Switch(this);
            toggle.setText(s.meta.name);
            toggle.setChecked(s.enabled);
            toggle.setOnCheckedChangeListener((v, on) -> {
                userScripts.setEnabled(s, on);
                applyScriptToAll(s);
            });
            row.addView(toggle, new LinearLayout.LayoutParams(0, dp(52), 1));
            ImageView delete = iconButton(Icons.CLOSE, "删除脚本", null);
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setMessage("删除“" + s.meta.name + "”和它保存的数据？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除", (d, w) -> {
                        userScripts.remove(s, ids());
                        applyScriptToAll(s);
                        box.removeView(row);
                    }).show());
            row.addView(delete, new LinearLayout.LayoutParams(dp(40), dp(40)));
            box.addView(row);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this).setTitle("脚本（改动后刷新网页生效）").setView(scroll)
                .setPositiveButton("关闭", null).show();
    }

    // ───────────────────────── 导航 ─────────────────────────

    /** 把当前标签的状态画到界面上。 */
    private void refresh() {
        Tab t = current;
        boolean home = isHome();
        bindChip(t.account);
        if (home) {
            if (grid == null) buildHome();
            String name = name(t.account);
            if (!name.contentEquals(homeTitle.getText())) homeTitle.setText(name);
            homeTitle.setTextColor(accountColor(t.account));
        }
        homeView.setVisibility(home ? View.VISIBLE : View.GONE);
        coverView.setVisibility(!home && t.cover ? View.VISIBLE : View.GONE);
        errorView.setText(t.error);
        errorView.setVisibility(home || t.error == null ? View.GONE : View.VISIBLE);
        String url = home ? "" : t.url;
        if (!address.hasFocus() && !url.contentEquals(address.getText())) address.setText(url);
        String time = home ? "" : t.time;
        if (!time.contentEquals(timeView.getText())) timeView.setText(time);
        boolean canBack = home ? !t.url.isEmpty() : t.web != null && t.web.canGoBack();
        boolean canForward = !home && t.web != null && t.web.canGoForward();
        setEnabled(back, canBack);
        setEnabled(phoneBack, canBack);
        setEnabled(forward, canForward);
        setEnabled(phoneForward, canForward);
        showProgress(home ? LOAD_NONE : t.loading);
        updateStripLabel(t);
    }

    private void setEnabled(View button, boolean enabled) {
        if (button.isEnabled() == enabled) return;
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.3f);
    }

    /** 网页顶端的细线：浅色 = 连接中，蓝色 = 加载中，完成后淡出。 */
    private void showProgress(int state) {
        if (state == LOAD_NONE) {
            if (progressLine.getVisibility() != View.VISIBLE) return;
            progressLine.animate().alpha(0).setDuration(180)
                    .withEndAction(() -> progressLine.setVisibility(View.GONE));
            return;
        }
        progressLine.animate().cancel();
        progressLine.setAlpha(1);
        progressLine.setBackgroundColor(state == LOAD_STARTED ? BLUE : tint(BLUE, 0.35f));
        progressLine.setVisibility(View.VISIBLE);
    }

    private boolean isHome() {
        return current.home || current.url.isEmpty();
    }

    private void openHome() {
        if (!current.url.isEmpty() && !current.home) {
            current.home = true;
            tabsDirty = true;
        }
        if (current.web != null) {
            current.web.setVisibility(View.GONE);
            current.web.onPause();
        }
        address.clearFocus();
        hideKeyboard();
        refresh();
    }

    private void leaveHome() {
        if (current.url.isEmpty()) return;
        current.home = false;
        tabsDirty = true;
        ensureWeb(current);
        current.web.setVisibility(View.VISIBLE);
        current.web.onResume();
        refresh();
    }

    private void goBack() {
        if (isHome()) leaveHome();
        else if (current.web != null && current.web.canGoBack()) {
            current.fromTap = false;
            current.web.goBack();
        }
    }

    private void goForward() {
        if (!isHome() && current.web != null && current.web.canGoForward()) {
            current.fromTap = false;
            current.web.goForward();
        }
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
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
        applyLayout();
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
        long tapped = SystemClock.elapsedRealtime();
        String url;
        if (text.contains("://") || text.startsWith("about:")) url = text;
        else if (text.contains(".") && !text.contains(" ")) url = "https://" + text;
        else url = "https://www.bing.com/search?q=" + Uri.encode(text);
        if (UserScripts.isScriptUrl(url)) {
            address.clearFocus();
            hideKeyboard();
            downloadScript(url);
            return;
        }
        Tab t = current;
        // 只有 # 后面不同时是页内跳转，内核不会回调，不能盖
        String old = t.web == null ? null : t.web.getUrl();
        boolean cover = isHome() && old != null
                && !(url.contains("#") && url.split("#")[0].equals(old.split("#")[0]));
        if (t.web == null) {
            createWeb(t);
            t.state = null;
        }
        t.url = url;
        t.title = "";
        t.iconUrl = null;
        t.error = null;
        t.time = "";
        t.home = false;
        tabsDirty = true;
        address.clearFocus();
        hideKeyboard();
        t.web.setVisibility(View.VISIBLE);
        t.web.onResume();
        startLoad(t, url);
        t.start = tapped;
        t.fromTap = true;
        t.cover = cover;
        refresh();
    }

    private void retry() {
        if (isHome()) return;
        current.error = null;
        // 没有 WebView 时 ensureWeb 本身就会加载，不重复发起
        if (current.web == null) ensureWeb(current);
        else startLoad(current, current.url);
        refresh();
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) {
            ((ViewGroup) getWindow().getDecorView()).removeView(fullView);
            lightBars();
            fullView = null;
            fullCallback.onCustomViewHidden();
        } else if (switcher != null) {
            hideSwitcher();
        } else if (isHome() && !current.url.isEmpty()) {
            leaveHome();
        } else if (!isHome() && current.web != null && current.web.canGoBack()) {
            goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!isHome() && current.web != null) current.web.onResume();
    }

    @Override
    protected void onStop() {
        if (current.web != null) current.web.onPause();
        saveTabs();
        super.onStop();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN && content != null) trimWebViews(MAX_BACKGROUND_HIDDEN);
    }

    @Override
    protected void onDestroy() {
        for (Tab t : tabs) destroyWeb(t);
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String text) {
        Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }
}
