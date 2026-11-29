package com.geoask.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class MainActivity extends Activity {
    static final String ORIGIN = "https://appassets.androidplatform.net";
    private static final String STATE_CSV = "geoask.pendingCsv";
    private static final int PERMISSION_LOCATION = 11;
    private static final int REQUEST_EXPORT = 22;
    final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Object jobLock = new Object();
    private volatile boolean trustedPage, destroyed;
    private String jobId = "";
    private JSONObject job;
    private boolean running;
    GeoEngine engine;
    WebView web;
    CredentialVault vault;
    private String pendingCsv;
    private Runnable permissionContinuation;
    private boolean backPending;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) pendingCsv = state.getString(STATE_CSV);
        configureSystemBars();
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        try {
            engine = new GeoEngine(new HttpsTransport(), readAsset("plan-prompt.txt"));
            vault = new CredentialVault(this);
            try { JSONObject saved = vault.load(); if (saved != null) engine.restore(saved); }
            catch (Exception e) { engine.warning = "本机设置无法读取，请重新填写接口设置或清除本地保存。"; }
        } catch (Exception e) {
            Toast.makeText(this, "应用资源加载失败，请重新安装。", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(false);
        s.setDatabaseEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSupportMultipleWindows(false);
        s.setGeolocationEnabled(false);
        // The map handles its own pan and zoom. WebView pinch-zoom fights that gesture.
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        disableForcedDark(s);
        web.setBackgroundColor(Color.rgb(218, 229, 242));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebView.setWebContentsDebuggingEnabled((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(false);
        cookies.setAcceptThirdPartyCookies(web, false);
        web.addJavascriptInterface(new Bridge(), "GeoaskNative");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                trustedPage = (ORIGIN + "/").equals(url);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                // All application links stay in the packaged document. No remote HTML gets the bridge.
                return !r.isForMainFrame() || !(ORIGIN + "/").equals(r.getUrl().toString());
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return resource(r); }
        });
        // Android 15 draws edge-to-edge. Keep the page below the status bar, cutout, and keyboard.
        FrameLayout container = new FrameLayout(this);
        container.addView(web, new FrameLayout.LayoutParams(-1, -1));
        container.setBackgroundColor(Color.rgb(218, 229, 242));
        container.setOnApplyWindowInsetsListener((view, insets) -> {
            applyBars(view, insets);
            return Build.VERSION.SDK_INT >= 30 ? WindowInsets.CONSUMED : insets;
        });
        setContentView(container);
        applyLightBars();
        web.loadUrl(ORIGIN + "/");
    }
    private void applyLightBars() {
        if (Build.VERSION.SDK_INT < 30) return;
        // The decor view does not exist until setContentView, so this cannot run earlier.
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller == null) return;
        int appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        controller.setSystemBarsAppearance(appearance, appearance);
    }
    private void configureSystemBars() {
        Window window = getWindow();
        window.setStatusBarColor(Color.rgb(218, 229, 242));
        window.setNavigationBarColor(Color.rgb(218, 229, 242));
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attrs);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            // Manual IME padding below. adjustResize as well makes some One UI builds inset twice.
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        } else {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }
    @SuppressWarnings("deprecation")
    private static void disableForcedDark(WebSettings settings) {
        // One UI can invert WebView in system dark mode and wash out the light glass UI.
        if (Build.VERSION.SDK_INT >= 33) settings.setAlgorithmicDarkeningAllowed(false);
        else if (Build.VERSION.SDK_INT >= 29) settings.setForceDark(WebSettings.FORCE_DARK_OFF);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void applyBars(View view, WindowInsets insets) {
        if (Build.VERSION.SDK_INT < 30) {
            view.setPadding(0, 0, 0, 0);
            return;
        }
        Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
        Insets cutout = insets.getInsets(WindowInsets.Type.displayCutout());
        Insets gestures = insets.getInsets(WindowInsets.Type.systemGestures());
        boolean imeVisible = insets.isVisible(WindowInsets.Type.ime());
        int imeBottom = imeVisible ? insets.getInsets(WindowInsets.Type.ime()).bottom : 0;
        if (imeBottom > 0) {
            int bounds = getWindowManager().getCurrentWindowMetrics().getBounds().height();
            int decor = getWindow().getDecorView().getHeight();
            // The window already ended above the keyboard, so another IME pad would stack.
            if (decor > 0 && bounds - decor > dp(48)) imeBottom = 0;
        }
        int cap = dp(28);
        int left = Math.max(bars.left, Math.max(cutout.left, Math.min(gestures.left, cap)));
        int right = Math.max(bars.right, Math.max(cutout.right, Math.min(gestures.right, cap)));
        view.setPadding(left, Math.max(bars.top, cutout.top), right,
            Math.max(Math.max(bars.bottom, cutout.bottom), imeBottom));
    }
    private String readAsset(String name) throws Exception {
        try (InputStream stream = getAssets().open(name); var out = new java.io.ByteArrayOutputStream()) {
            byte[] bytes = new byte[8192]; int n;
            while ((n = stream.read(bytes)) != -1) out.write(bytes, 0, n);
            return out.toString("UTF-8");
        }
    }
    WebResourceResponse resource(WebResourceRequest request) {
        Uri u = request.getUrl();
        if (!"https".equals(u.getScheme())) return empty(403);
        if (!"appassets.androidplatform.net".equals(u.getHost())) {
            // Only map tile images may use the WebView network stack.
            if (amapTile(u) && "GET".equals(request.getMethod())) return null;
            return empty(403);
        }
        String path = u.getPath();
        if (path == null || path.contains("..") || path.contains("\\") || !"GET".equals(request.getMethod())) return empty(404);
        if (path.equals("/")) path = "/index.html";
        String mime = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "text/javascript"
            : path.endsWith(".css") ? "text/css" : path.endsWith(".svg") ? "image/svg+xml" : "text/plain";
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("X-Content-Type-Options", "nosniff");
            headers.put("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: https://webrd01.is.autonavi.com https://webrd02.is.autonavi.com https://webrd03.is.autonavi.com https://webrd04.is.autonavi.com; connect-src 'self'; font-src 'self'; base-uri 'none'; form-action 'none'; frame-src 'none'; object-src 'none'");
            return new WebResourceResponse(mime, "UTF-8", 200, "OK", headers, getAssets().open("web" + path));
        } catch (Exception e) { return empty(404); }
    }
    private static boolean amapTile(Uri uri) {
        String host = uri.getHost();
        return host != null && host.matches("webrd0[1-4]\\.is\\.autonavi\\.com") && "/appmaptile".equals(uri.getPath());
    }
    private static WebResourceResponse empty(int status) {
        return new WebResourceResponse("text/plain", "UTF-8", status, "Blocked", java.util.Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
    final class Bridge {
        @JavascriptInterface public void pulse() {
            if (destroyed || !trustedPage) return;
            Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            try { vibrator.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)); }
            catch (SecurityException ignored) {}
        }
        @JavascriptInterface public void request(String id, String path, String raw) {
            if (destroyed || !trustedPage || id == null || !id.matches("[0-9]{1,10}")) return;
            try {
                if (raw == null || raw.length() > 20000) throw new GeoEngine.UserError("请求内容过长。");
                JSONObject data = new JSONObject(raw);
                if (path.equals("config")) { reply(id, 200, engine.config()); return; }
                synchronized (jobLock) {
                    if (path.equals("state")) { reply(id, 200, GeoEngine.obj("busy", running, "job", jobId, "state", engine.state())); return; }
                    if (path.startsWith("jobs/")) {
                        if (!path.substring(5).equals(jobId) || job == null) throw new GeoEngine.UserError("任务已过期，请重新查询。");
                        reply(id, 200, new JSONObject(job.toString()));
                        return;
                    }
                    if (running) throw new GeoEngine.UserError("请等待当前操作完成。");
                    if (path.equals("shutdown")) { reply(id, 200, GeoEngine.obj("ok", true)); main.postDelayed(MainActivity.this::finish, 100); return; }
                    if (path.equals("export-csv")) {
                        String csv = engine.csv(data);
                        main.post(() -> saveCsv(csv));
                        reply(id, 200, GeoEngine.obj("ok", true));
                        return;
                    }
                    if (!java.util.Arrays.asList("query", "select", "route", "parking", "reset", "locate", "settings", "clear-settings").contains(path))
                        throw new GeoEngine.UserError("不支持的操作。");
                    jobId = UUID.randomUUID().toString();
                    String ticket = jobId;
                    running = true;
                    job = GeoEngine.obj("status", "running", "message", "正在处理…");
                    worker.execute(() -> runJob(ticket, path, data));
                    reply(id, 200, GeoEngine.obj("job", ticket));
                }
            } catch (Exception e) { replyError(id, e); }
        }
    }
    private void runJob(String ticket, String action, JSONObject data) {
        JSONObject outcome;
        try {
            outcome = GeoEngine.obj("status", "done");
            if (action.equals("settings")) {
                JSONObject before = engine.profile();
                boolean wasRemembered = engine.remember;
                try {
                    engine.settings(data);
                    if (engine.remember) vault.save(engine.profile());
                    else vault.clear();
                } catch (Exception e) {
                    engine.restore(before);
                    engine.remember = wasRemembered;
                    if (e instanceof GeoEngine.UserError) throw e;
                    throw new GeoEngine.UserError("设置未保存，请检查输入或手机存储后重试。");
                }
                outcome.put("config", engine.config());
            } else if (action.equals("clear-settings")) {
                vault.clear();
                engine.clearSettings();
                outcome.put("config", engine.config());
            } else if (action.equals("locate")) {
                outcome.put("location", locate());
                engine.reset();
            } else engine.perform(action, data, message -> {
                synchronized (jobLock) { try { if (ticket.equals(jobId)) job.put("message", message); } catch (Exception ignored) {} }
            });
            outcome.put("state", engine.state());
        } catch (Exception e) {
            try { outcome = GeoEngine.obj("status", "error", "error", safeError(e), "state", engine.state()); }
            catch (Exception fatal) { return; }
        }
        synchronized (jobLock) { if (ticket.equals(jobId)) { job = outcome; running = false; } }
    }
    private static String safeError(Exception e) {
        return e instanceof GeoEngine.UserError ? e.getMessage() : "操作未完成，请检查网络、输入或稍后重试。";
    }
    private void replyError(String id, Exception e) { try { reply(id, 400, GeoEngine.obj("error", safeError(e))); } catch (Exception ignored) {} }
    private void reply(String id, int status, JSONObject data) {
        try {
            String script = "window.__geoaskReply&&window.__geoaskReply(" + JSONObject.quote(id) + "," + GeoEngine.obj("status", status, "body", data) + ")";
            main.post(() -> { if (!destroyed && trustedPage) web.evaluateJavascript(script, null); });
        } catch (Exception ignored) {}
    }
    private void saveCsv(String csv) {
        if (pendingCsv != null) { Toast.makeText(this, "请先完成上一次导出。", Toast.LENGTH_SHORT).show(); return; }
        pendingCsv = csv;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE, "geoask-行程.csv")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try { startActivityForResult(intent, REQUEST_EXPORT); }
        catch (Exception e) { pendingCsv = null; reportExport("手机上没有可用的文件保存应用。"); }
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (pendingCsv != null) out.putString(STATE_CSV, pendingCsv);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQUEST_EXPORT) return;
        String csv = pendingCsv;
        pendingCsv = null;
        if (result != RESULT_OK || data == null || data.getData() == null || csv == null) {
            reportExport("已取消导出。");
            return;
        }
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) {
            reportExport("导出失败，请改用系统文件选择器。");
            return;
        }
        worker.execute(() -> {
            String text;
            try (var stream = getContentResolver().openOutputStream(uri, "wt")) {
                if (stream == null) throw new Exception("No stream");
                stream.write(csv.getBytes(StandardCharsets.UTF_8));
                text = "行程 CSV 已保存。";
            } catch (Exception e) { text = "导出失败，请检查保存位置或重试。"; }
            reportExport(text);
        });
    }
    private void reportExport(String message) {
        main.post(() -> {
            if (destroyed) return;
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            if (web != null && trustedPage) web.evaluateJavascript("window.__geoaskExport&&window.__geoaskExport(" + JSONObject.quote(message) + ")", null);
        });
    }
    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private boolean providerEnabled(LocationManager manager, String name) {
        try { return manager.isProviderEnabled(name); }
        catch (Exception e) { return false; }
    }
    private String locationProvider(LocationManager manager) {
        if (Build.VERSION.SDK_INT >= 31 && providerEnabled(manager, LocationManager.FUSED_PROVIDER))
            return LocationManager.FUSED_PROVIDER;
        if (providerEnabled(manager, LocationManager.NETWORK_PROVIDER)) return LocationManager.NETWORK_PROVIDER;
        if (providerEnabled(manager, LocationManager.GPS_PROVIDER)) return LocationManager.GPS_PROVIDER;
        return null;
    }
    private JSONObject locate() throws Exception {
        CountDownLatch permitted = new CountDownLatch(1);
        CountDownLatch located = new CountDownLatch(1);
        Location[] result = {null};
        String[] error = {null};
        CancellationSignal signal = new CancellationSignal();
        LocationListener[] listener = {null};
        LocationManager manager = (LocationManager) getSystemService(LOCATION_SERVICE);
        Runnable begin = () -> {
            permitted.countDown();
            if (!hasLocationPermission()) {
                error[0] = "定位权限未开启，可手动输入经纬度或长按地图设置起点。";
                located.countDown();
                return;
            }
            try {
                String provider = locationProvider(manager);
                if (provider == null) {
                    error[0] = "请开启手机定位，或手动设置起点。";
                    located.countDown();
                    return;
                }
                Location cached = manager.getLastKnownLocation(provider);
                if (cached != null && System.currentTimeMillis() - cached.getTime() < 120000) {
                    result[0] = cached;
                    located.countDown();
                    return;
                }
                if (Build.VERSION.SDK_INT >= 30) manager.getCurrentLocation(provider, signal, getMainExecutor(), location -> {
                    result[0] = location;
                    located.countDown();
                });
                else {
                    listener[0] = new LocationListener() {
                        @Override public void onLocationChanged(Location location) {
                            result[0] = location;
                            located.countDown();
                            manager.removeUpdates(this);
                        }
                        @Override public void onProviderEnabled(String provider) {}
                        @Override public void onProviderDisabled(String provider) {
                            error[0] = "请开启手机定位，或手动设置起点。";
                            located.countDown();
                        }
                        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
                    };
                    manager.requestSingleUpdate(provider, listener[0], Looper.getMainLooper());
                }
            } catch (SecurityException e) {
                error[0] = "定位权限未开启，可手动输入经纬度或长按地图设置起点。";
                located.countDown();
            } catch (Exception e) {
                error[0] = "定位暂不可用，可手动设置起点。";
                located.countDown();
            }
        };
        main.post(() -> {
            if (!hasLocationPermission()) {
                permissionContinuation = begin;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, PERMISSION_LOCATION);
            } else begin.run();
        });
        try {
            // The permission dialog is not part of the location timeout.
            if (!permitted.await(3, TimeUnit.MINUTES))
                throw new GeoEngine.UserError("定位权限请求已取消，可手动输入经纬度或长按地图设置起点。");
            if (!located.await(40, TimeUnit.SECONDS))
                throw new GeoEngine.UserError("定位超时，请到开阔位置重试，或手动设置起点。");
            if (result[0] == null)
                throw new GeoEngine.UserError(error[0] != null ? error[0] : "未获取到位置，请重试或手动设置起点。");
            Location l = result[0];
            return GeoEngine.obj("longitude", l.getLongitude(), "latitude", l.getLatitude(), "accuracy_m", l.hasAccuracy() ? l.getAccuracy() : null);
        } finally {
            signal.cancel();
            main.post(() -> {
                permissionContinuation = null;
                if (listener[0] != null) manager.removeUpdates(listener[0]);
            });
        }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == PERMISSION_LOCATION && permissionContinuation != null) {
            Runnable next = permissionContinuation;
            permissionContinuation = null;
            next.run();
        }
    }
    private void handleBack() {
        if (destroyed || web == null || !trustedPage) { finish(); return; }
        if (backPending) return;
        backPending = true;
        web.evaluateJavascript("(()=>{const d=document.querySelector('dialog[open]');if(d){d.close();return true;}return false;})()", closed -> {
            backPending = false;
            if (!"true".equals(closed) && !destroyed) moveTaskToBack(true);
        });
    }
    @SuppressLint("MissingSuperCall")
    @Override public void onBackPressed() { handleBack(); }
    @Override protected void onPause() { super.onPause(); if (web != null) web.onPause(); }
    @Override protected void onResume() { super.onResume(); if (web != null) web.onResume(); }
    @Override protected void onDestroy() {
        destroyed = true;
        trustedPage = false;
        worker.shutdownNow();
        if (web != null) { web.removeJavascriptInterface("GeoaskNative"); web.destroy(); }
        super.onDestroy();
    }
}
