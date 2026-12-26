package com.duokai.webview;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 用户脚本：解析、下载、保存和生成注入代码。
 * 只在创建网页、点击安装、打开脚本页时工作；没有定时器、轮询和后台检查更新。
 */
final class UserScripts {
    /** 注入到网页里的存储接口名。 */
    static final String BRIDGE = "__duokaiGM";
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private static final Set<String> SUPPORTED = new HashSet<>(Arrays.asList(
            "none", "unsafeWindow", "GM_info", "GM.info", "GM_log", "GM_addStyle", "GM.addStyle",
            "GM_setValue", "GM_getValue", "GM_deleteValue", "GM_listValues",
            "GM.setValue", "GM.getValue", "GM.deleteValue", "GM.listValues"));
    /** 能装，但这个功能不起作用。 */
    private static final Set<String> IGNORED = new HashSet<>(Arrays.asList(
            "GM_registerMenuCommand", "GM_unregisterMenuCommand",
            "GM.registerMenuCommand", "GM.unregisterMenuCommand"));

    static final class Meta {
        String name = "", namespace = "", version = "", description = "", runAt = "document-idle";
        boolean noFrames;
        final List<String> match = new ArrayList<>(), include = new ArrayList<>(),
                exclude = new ArrayList<>(), excludeMatch = new ArrayList<>(),
                grant = new ArrayList<>(), require = new ArrayList<>();
        boolean resource;
    }

    static final class Script {
        String id, token;
        boolean enabled;
        Meta meta;
        /** 生成好的注入代码，第一次用到时才生成。 */
        private String js;
    }

    private final Context context;
    private final SharedPreferences index;
    private List<Script> scripts;

    UserScripts(Context context) {
        this.context = context;
        index = context.getSharedPreferences("userscripts", Context.MODE_PRIVATE);
    }

    static boolean isScriptUrl(String url) {
        if (url == null || !url.startsWith("https://")) return false;
        int end = url.length();
        int query = url.indexOf('?');
        if (query >= 0) end = query;
        int hash = url.indexOf('#');
        if (hash >= 0 && hash < end) end = hash;
        return url.substring(0, end).endsWith(".user.js");
    }

    // ───────────────────────── 解析 ─────────────────────────

    /** 没有脚本头时返回 null。 */
    static Meta parse(String code) {
        int start = code.indexOf("==UserScript==");
        int end = code.indexOf("==/UserScript==");
        if (start < 0 || end < start) return null;
        Meta m = new Meta();
        String localName = null, localDescription = null;
        for (String line : code.substring(start, end).split("\n")) {
            line = line.trim();
            if (!line.startsWith("//")) continue;
            line = line.substring(2).trim();
            if (!line.startsWith("@")) continue;
            String[] parts = line.substring(1).split("\\s+", 2);
            String key = parts[0];
            String value = parts.length > 1 ? parts[1].trim() : "";
            switch (key) {
                case "name": m.name = value; break;
                case "name:zh-CN": localName = value; break;
                case "namespace": m.namespace = value; break;
                case "version": m.version = value; break;
                case "description": m.description = value; break;
                case "description:zh-CN": localDescription = value; break;
                case "run-at": m.runAt = value; break;
                case "noframes": m.noFrames = true; break;
                case "match": m.match.add(value); break;
                case "include": m.include.add(value); break;
                case "exclude": m.exclude.add(value); break;
                case "exclude-match": m.excludeMatch.add(value); break;
                case "grant": m.grant.add(value); break;
                case "require": m.require.add(value); break;
                case "resource": m.resource = true; break;
                default: break;
            }
        }
        // 身份按原始名称算，显示优先用中文名
        String identity = m.namespace + "\n" + m.name;
        m.namespace = identity;
        if (localName != null) m.name = localName;
        if (localDescription != null) m.description = localDescription;
        return m;
    }

    /** 本应用做不到的接口；空列表表示可以安装。 */
    static List<String> unsupported(Meta m) {
        List<String> list = new ArrayList<>();
        for (String grant : m.grant) {
            if (!SUPPORTED.contains(grant) && !IGNORED.contains(grant)) list.add(grant);
        }
        if (m.resource) list.add("@resource");
        return list;
    }

    static boolean usesMenu(Meta m) {
        for (String grant : m.grant) {
            if (IGNORED.contains(grant)) return true;
        }
        return false;
    }

    private static boolean usesStorage(Meta m) {
        for (String grant : m.grant) {
            if (grant.endsWith("Value") || grant.endsWith("Values")) return true;
        }
        return false;
    }

    // ───────────────────────── 下载 ─────────────────────────

    /** 在后台线程调用。只下载一次，失败直接抛出，不重试。 */
    static String download(String address) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            int status = c.getResponseCode();
            if (status != 200) throw new IOException("服务器返回 " + status);
            if (!"https".equals(c.getURL().getProtocol())) throw new IOException("只支持 https");
            try (InputStream in = c.getInputStream()) {
                return read(in);
            }
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int n;
        while ((n = in.read(buffer)) > 0) {
            if (out.size() + n > MAX_BYTES) throw new IOException("文件超过 2MB");
            out.write(buffer, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    // ───────────────────────── 保存 ─────────────────────────

    private File file(String id) {
        return new File(new File(context.getFilesDir(), "userscripts"), id + ".js");
    }

    /** 第一次用到时读一遍，之后用内存里的。只在主线程调用。 */
    List<Script> list() {
        if (scripts != null) return scripts;
        scripts = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(index.getString("list", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject item = saved.getJSONObject(i);
                Script s = new Script();
                s.id = item.getString("id");
                s.token = item.getString("token");
                s.enabled = item.getBoolean("enabled");
                String code = readFile(file(s.id));
                s.meta = code == null ? null : parse(code);
                if (s.meta != null) scripts.add(s);
            }
        } catch (JSONException e) {
            scripts.clear();
        }
        return scripts;
    }

    private String readFile(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return read(in);
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeFile(File f, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void saveIndex() {
        JSONArray saved = new JSONArray();
        try {
            for (Script s : list()) {
                saved.put(new JSONObject().put("id", s.id).put("token", s.token).put("enabled", s.enabled));
            }
        } catch (JSONException e) {
            return;
        }
        index.edit().putString("list", saved.toString()).apply();
    }

    /** 同名同命名空间的脚本视为更新：保留编号、开关状态和保存的数据。 */
    Script install(String code, String requires, Meta meta) throws IOException {
        Script target = null;
        for (Script s : list()) {
            if (s.meta.namespace.equals(meta.namespace)) target = s;
        }
        boolean fresh = target == null;
        if (fresh) {
            target = new Script();
            target.id = UUID.randomUUID().toString().replace("-", "");
            target.token = UUID.randomUUID().toString();
            target.enabled = true;
        }
        File f = file(target.id);
        f.getParentFile().mkdirs();
        // @require 的内容单独存一个文件，脚本头只从脚本本体里解析
        writeFile(new File(f.getParentFile(), target.id + ".require.js"), requires);
        writeFile(f, code);
        target.meta = meta;
        target.js = null;
        if (fresh) list().add(target);
        saveIndex();
        return target;
    }

    void setEnabled(Script s, boolean enabled) {
        s.enabled = enabled;
        saveIndex();
    }

    void remove(Script s, List<String> accounts) {
        list().remove(s);
        saveIndex();
        File f = file(s.id);
        f.delete();
        new File(f.getParentFile(), s.id + ".require.js").delete();
        for (String account : accounts) context.deleteSharedPreferences(store(account, s.id));
    }

    void removeAccount(String account) {
        for (Script s : list()) context.deleteSharedPreferences(store(account, s.id));
    }

    boolean needsStorage(Script s) {
        return usesStorage(s.meta);
    }

    // ───────────────────────── 匹配和注入代码 ─────────────────────────

    /**
     * 交给 WebView 的来源规则：不匹配的网站连脚本都不会注入。
     * 只要有一条写法换算不了，就退回全部网站，由注入代码里的网址判断兜底。
     */
    static Set<String> originRules(Meta m) {
        Set<String> rules = new HashSet<>();
        List<String> patterns = new ArrayList<>(m.match);
        patterns.addAll(m.include);
        if (patterns.isEmpty()) return Collections.singleton("*");
        for (String p : patterns) {
            int sep = p.indexOf("://");
            if (sep < 0) return Collections.singleton("*");
            String scheme = p.substring(0, sep);
            int slash = p.indexOf('/', sep + 3);
            String host = p.substring(sep + 3, slash < 0 ? p.length() : slash);
            String bare = host.startsWith("*.") ? host.substring(2) : host;
            if (!bare.matches("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+") || bare.endsWith(".tld")
                    || !(scheme.equals("*") || scheme.equals("http") || scheme.equals("https")
                    || scheme.equals("http*"))) {
                return Collections.singleton("*");
            }
            for (String s : scheme.startsWith("http") && !scheme.endsWith("*")
                    ? new String[] {scheme} : new String[] {"http", "https"}) {
                rules.add(s + "://" + bare);
                if (host.startsWith("*.")) rules.add(s + "://*." + bare);
            }
        }
        return rules;
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '*') out.append(".*");
            else {
                if ("\\^$.|?+()[]{}/".indexOf(c) >= 0) out.append('\\');
                out.append(c);
            }
        }
        return out.toString();
    }

    /** @match 写法转成正则。写错的返回永不匹配。 */
    static String matchRegex(String p) {
        if (p.equals("<all_urls>")) return "^https?://";
        int sep = p.indexOf("://");
        int slash = sep < 0 ? -1 : p.indexOf('/', sep + 3);
        if (slash < 0) return "(?!)";
        String scheme = p.substring(0, sep);
        String host = p.substring(sep + 3, slash);
        String hostRegex;
        if (host.equals("*")) hostRegex = "[^/?#]*";
        else if (host.startsWith("*.")) {
            hostRegex = "(?:[^/?#]*\\.)?" + escape(host.substring(2)) + "(?::\\d+)?";
        } else hostRegex = escape(host) + "(?::\\d+)?";
        String schemeRegex = scheme.equals("*") || scheme.equals("http*") ? "https?" : escape(scheme);
        return "^" + schemeRegex + "://" + hostRegex + escape(p.substring(slash)) + "$";
    }

    /** @include / @exclude：通配符，或 /正则/。 */
    static String globRegex(String p) {
        if (p.length() > 2 && p.startsWith("/") && p.endsWith("/")) return p.substring(1, p.length() - 1);
        return "^" + escape(p).replace("\\.tld\\/", "\\.[a-z.]+\\/") + "$";
    }

    private static String regexArray(List<String> match, List<String> glob) {
        JSONArray out = new JSONArray();
        for (String p : match) out.put(matchRegex(p));
        for (String p : glob) out.put(globRegex(p));
        return out.toString();
    }

    /** 停用的脚本不会走到这里。 */
    String js(Script s) {
        if (s.js != null) return s.js;
        String code = readFile(file(s.id));
        if (code == null) return null;
        String requires = readFile(new File(file(s.id).getParentFile(), s.id + ".require.js"));
        s.js = wrap(s.meta, s.id, s.token, code, requires == null ? "" : requires);
        return s.js;
    }

    static String wrap(Meta m, String id, String token, String code, String requires) {
        List<String> include = m.include;
        if (m.match.isEmpty() && include.isEmpty()) include = Collections.singletonList("*");
        String info;
        try {
            info = new JSONObject().put("scriptHandler", "duokai").put("script", new JSONObject()
                    .put("name", m.name).put("version", m.version)
                    .put("description", m.description)).toString();
        } catch (JSONException e) {
            info = "{}";
        }
        StringBuilder js = new StringBuilder();
        js.append("(function(){\n");
        if (m.noFrames) js.append("if(window!==window.top)return;\n");
        js.append("var u=location.href.split('#')[0];\n")
                .append("function hit(l){return l.some(function(r){")
                .append("try{return new RegExp(r,'i').test(u)}catch(e){return false}})}\n")
                .append("if(!/^https?:/i.test(u)||!hit(").append(regexArray(m.match, include))
                .append(")||hit(").append(regexArray(m.excludeMatch, m.exclude)).append("))return;\n");
        // 存储接口在网页自己的脚本运行之前就取走，网页拿不到口令
        js.append("var B=window.").append(BRIDGE).append(",K=").append(JSONObject.quote(token))
                .append(",I=").append(JSONObject.quote(id)).append(";\n")
                .append("var bg=B&&B.get.bind(B),bs=B&&B.set.bind(B),bd=B&&B.remove.bind(B),")
                .append("bk=B&&B.keys.bind(B),P=JSON.parse,S=JSON.stringify;\n")
                .append("var unsafeWindow=window,GM_info=").append(info).append(";\n")
                .append("function GM_log(){console.log.apply(console,arguments)}\n")
                .append("function GM_addStyle(c){var e=document.createElement('style');e.textContent=c;")
                .append("(document.head||document.documentElement).appendChild(e);return e}\n")
                .append("function GM_getValue(k,d){var v=bg?bg(I,K,String(k)):null;return v==null?d:P(v)}\n")
                .append("function GM_setValue(k,v){if(!bs)return;var t=S(v);")
                .append("if(t===undefined)bd(I,K,String(k));else bs(I,K,String(k),t)}\n")
                .append("function GM_deleteValue(k){if(bd)bd(I,K,String(k))}\n")
                .append("function GM_listValues(){return bk?P(bk(I,K)):[]}\n")
                .append("function GM_registerMenuCommand(){}\nfunction GM_unregisterMenuCommand(){}\n")
                .append("function pr(f){return function(){var a=arguments;")
                .append("return new Promise(function(r){r(f.apply(null,a))})}}\n")
                .append("var GM={info:GM_info,addStyle:pr(GM_addStyle),getValue:pr(GM_getValue),")
                .append("setValue:pr(GM_setValue),deleteValue:pr(GM_deleteValue),")
                .append("listValues:pr(GM_listValues),registerMenuCommand:pr(GM_registerMenuCommand),")
                .append("unregisterMenuCommand:pr(GM_unregisterMenuCommand)};\n");
        js.append("function run(){\n").append(requires)
                .append("\n;(function(){\n").append(code).append("\n}).call(window);\n}\n");
        if (m.runAt.equals("document-start")) js.append("run();\n");
        else {
            js.append("if(document.readyState==='loading')")
                    .append("document.addEventListener('DOMContentLoaded',run,{once:true});else run();\n");
        }
        return js.append("})();").toString();
    }

    // ───────────────────────── 脚本数据 ─────────────────────────

    private static String store(String account, String id) {
        return "gm_" + account + "_" + id;
    }

    /** 每个 WebView 一个，数据按账号分开。口令不对的调用一律忽略。 */
    static final class Bridge {
        private final Context context;
        private final String account;
        private final Map<String, String> tokens;

        Bridge(Context context, String account, Map<String, String> tokens) {
            this.context = context;
            this.account = account;
            this.tokens = tokens;
        }

        private SharedPreferences prefs(String id, String token) {
            if (token == null || !token.equals(tokens.get(id))) return null;
            return context.getSharedPreferences(store(account, id), Context.MODE_PRIVATE);
        }

        @JavascriptInterface
        public String get(String id, String token, String key) {
            SharedPreferences p = prefs(id, token);
            return p == null ? null : p.getString(key, null);
        }

        @JavascriptInterface
        public void set(String id, String token, String key, String value) {
            SharedPreferences p = prefs(id, token);
            if (p != null) p.edit().putString(key, value).apply();
        }

        @JavascriptInterface
        public void remove(String id, String token, String key) {
            SharedPreferences p = prefs(id, token);
            if (p != null) p.edit().remove(key).apply();
        }

        @JavascriptInterface
        public String keys(String id, String token) {
            SharedPreferences p = prefs(id, token);
            return p == null ? "[]" : new JSONArray(p.getAll().keySet()).toString();
        }
    }
}
