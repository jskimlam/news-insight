package com.jskimlam.newsinsight;

// ===================== 안드로이드 기본 =====================
import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * LAM INSIGHT NEW 메인 화면
 *  - GitHub Pages 웹앱(1면 캡처 포함)을 WebView로 띄운다
 *  - "AndroidBridge" JS 브리지로 1면 캡처 PNG를 갤러리 저장 / 공유 시트 전송
 *  - 상단 헤더: LAM · INSIGHT NEW + ↻ 새로고침, 아래로 당겨 새로고침 지원
 */
public class MainActivity extends Activity {
    private static final String HOME = "https://jskimlam.github.io/news-insight/"; // 웹앱 주소
    private static final String APP_VERSION = "1.0.0";                             // 브리지 버전
    private static final String ALBUM = "LAM INSIGHT NEW";                         // 사진 폴더 이름
    private static final int PAPER = Color.rgb(243, 240, 232);                     // 웹 바탕색(#F3F0E8)
    private static final int INK = Color.rgb(27, 27, 27);                          // 본문 잉크색
    private static final int RULE = Color.rgb(214, 208, 192);                      // 구분선
    private static final int PERMISSION_REQUEST_STORAGE = 2001;                    // 저장 권한 요청코드

    private WebView webView;                       // 웹뷰
    private SwipeRefreshLayout swipe;              // 아래로 당겨 새로고침
    private boolean errorToastShown = false;       // 로딩 실패 안내 1회만
    private String pendingBase64;                  // 권한 허용 뒤 이어서 저장할 데이터
    private String pendingName;                    // 위 파일 이름

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ---------- 화면 구성: 헤더 + 웹뷰 ----------
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);

        root.addView(buildHeader(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        View divider = new View(this);
        divider.setBackgroundColor(RULE);
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        swipe = new SwipeRefreshLayout(this);
        swipe.setOnRefreshListener(this::refreshPage);
        swipe.setColorSchemeColors(INK);

        webView = new WebView(this);
        webView.setBackgroundColor(PAPER);
        swipe.addView(webView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 웹뷰를 끝까지 스크롤한 상태에서만 당겨서 새로고침이 동작하도록
        swipe.setOnChildScrollUpCallback((parent, child) -> webView.getScrollY() > 0);

        root.addView(swipe, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        // ---------- 웹뷰 설정 ----------
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);                              // 웹앱 필수
        settings.setDomStorageEnabled(true);                              // 캐시·설정 저장
        settings.setDatabaseEnabled(true);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(false);                               // 웹은 원격 https만 사용
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);                  // 평소처럼 캐시 사용(당겨서 새로고침 시 갱신)
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSafeBrowsingEnabled(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge"); // 웹 ↔ 앱 브리지

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri target = request.getUrl();
                if (isAppUrl(target)) return false;                        // 앱 안 페이지는 웹뷰에서
                handleExternalUri(target);                                 // 외부 링크·전화·메일은 다른 앱
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                swipe.setRefreshing(false);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                swipe.setRefreshing(false);
                if (request.isForMainFrame() && !errorToastShown) {
                    errorToastShown = true;
                    toast("네트워크 연결을 확인한 뒤 ↻ 새로고침을 눌러 주세요.");
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) swipe.setRefreshing(false);
            }
        });
        // setSupportMultipleWindows 기본값(false) → target="_blank" 링크도
        // 같은 웹뷰로 열려 shouldOverrideUrlLoading에서 외부 브라우저로 넘어간다.

        // 일반 파일 다운로드 요청도 안전하게 처리
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            Uri target = Uri.parse(url);
            String scheme = target.getScheme() == null ? "" : target.getScheme().toLowerCase();
            if (!"https".equals(scheme) && !"http".equals(scheme)) {         // blob:·data: 등은 브라우저로
                handleExternalUri(target);
                return;
            }
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            try {
                DownloadManager.Request request = new DownloadManager.Request(target);
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setTitle(fileName);
                request.setMimeType(mimeType);
                request.addRequestHeader("User-Agent", userAgent);
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                if (manager == null) throw new IllegalStateException("다운로드 관리자를 열 수 없습니다");
                manager.enqueue(request);
                toast("다운로드를 시작했습니다: " + fileName);
            } catch (Exception error) {
                handleExternalUri(target);                                 // 실패하면 기본 브라우저로
            }
        });

        applySystemBars(PAPER);
        if (savedInstanceState != null && webView.restoreState(savedInstanceState) != null) {
            // 회전 등으로 다시 만들어졌을 때 이전 화면 복원
        } else {
            webView.loadUrl(HOME);
        }
    }

    /** 상단 헤더: LAM · INSIGHT NEW + ↻ 새로고침 */
    private View buildHeader() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(PAPER);
        bar.setPadding(dp(16), 0, dp(6), 0);

        TextView title = new TextView(this);
        title.setText("LAM · INSIGHT NEW");
        title.setTextColor(INK);
        title.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setSingleLine(true);
        title.setLetterSpacing(0.02f);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView refresh = new TextView(this);
        refresh.setText("↻ 새로고침");
        refresh.setTextColor(INK);
        refresh.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        refresh.setPadding(dp(12), dp(8), dp(12), dp(8));
        refresh.setBackgroundColor(Color.TRANSPARENT);
        refresh.setOnClickListener(v -> refreshPage());
        bar.addView(refresh, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    /** 웹앱의 새로고침(캐시 삭제 후 다시 불러오기)을 그대로 실행 */
    private void refreshPage() {
        if (webView == null) return;
        errorToastShown = false;
        swipe.setRefreshing(true);
        webView.evaluateJavascript(
                "var b=document.querySelector('[data-act=\"refresh\"]');" +
                "if (b) { b.click(); } else { location.reload(); }", null);
        webView.postDelayed(() -> swipe.setRefreshing(false), 4000);        // 응답이 없어도 표시가 남지 않게
    }

    /** 앱 내부(GitHub Pages) 주소인지 */
    private boolean isAppUrl(Uri uri) {
        if (uri == null) return false;
        String path = uri.getPath();
        return "https".equalsIgnoreCase(uri.getScheme())
                && "jskimlam.github.io".equalsIgnoreCase(uri.getHost())
                && path != null
                && (path.equals("/news-insight") || path.startsWith("/news-insight/"));
    }

    /** 전화·메일·외부 링크를 다른 앱으로 실행 */
    private void handleExternalUri(Uri uri) {
        if (uri == null || uri.getScheme() == null) return;
        String scheme = uri.getScheme().toLowerCase();
        Intent intent;
        if ("tel".equals(scheme)) intent = new Intent(Intent.ACTION_DIAL, uri);
        else if ("mailto".equals(scheme) || "sms".equals(scheme)) intent = new Intent(Intent.ACTION_SENDTO, uri);
        else if ("http".equals(scheme) || "https".equals(scheme)) intent = new Intent(Intent.ACTION_VIEW, uri);
        else return;
        try {
            startActivity(intent);
        } catch (Exception e) {
            toast("실행할 앱을 찾을 수 없습니다: " + uri);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();       // 뒤로가기는 웹 기록을 따라감
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidBridge");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /** 저장 권한 요청 결과 처리 (안드로이드 9 이하) */
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != PERMISSION_REQUEST_STORAGE) return;
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            pendingBase64 = null;
            pendingName = null;
            toast("저장 권한이 없어 사진 폴더에 저장하지 못했습니다. 설정에서 저장공간 권한을 허용해 주세요.");
            notifyWeb(false, "save", "저장 권한이 거부되었습니다.");
            return;
        }
        if (pendingBase64 != null) {                                        // 허용되면 바로 이어서 저장
            String data = pendingBase64, name = pendingName;
            pendingBase64 = null;
            pendingName = null;
            try {
                storeImageLegacy(name, decodeBase64(data));
                toast("사진 폴더에 저장했습니다: " + name);
                notifyWeb(true, "save", "Pictures/" + ALBUM + " 폴더에 저장했습니다. (" + name + ")");
            } catch (Exception e) {
                toast("이미지 저장 실패: " + e.getMessage());
                notifyWeb(false, "save", "이미지 저장 실패: " + e.getMessage());
            }
        }
    }

    // =====================================================================
    //  이미지 저장 · 공유
    // =====================================================================

    /** data URL 또는 순수 Base64 → 바이트 */
    private byte[] decodeBase64(String data) throws Exception {
        if (data == null) throw new Exception("이미지 데이터가 없습니다");
        String body = data;
        int comma = body.indexOf(',');
        if (body.startsWith("data:") && comma > 0) body = body.substring(comma + 1);
        byte[] bytes = Base64.decode(body, Base64.DEFAULT);
        if (bytes == null || bytes.length == 0) throw new Exception("이미지 데이터가 비어 있습니다");
        return bytes;
    }

    /** 파일 이름 정리: 금지 문자 제거, 확장자 보장 */
    private String safeName(String filename) {
        String name = (filename == null) ? "" : filename.trim();
        if (name.isEmpty()) name = "LAM_INSIGHT_NEW.png";
        name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
        if (!name.toLowerCase().endsWith(".png")) name = name + ".png";
        if (name.length() > 120) name = name.substring(0, 116) + ".png";
        return name;
    }

    /** 같은 이름이 있으면 -1, -2 … 붙인다 (API 28 이하 파일 저장용) */
    private File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name.substring(0, name.length() - 4);
        for (int i = 1; i < 1000; i++) {
            File alt = new File(dir, base + "-" + i + ".png");
            if (!alt.exists()) return alt;
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ".png");
    }

    /** API 29+ : MediaStore(사진)에 저장 → 갤러리·내 파일에 즉시 표시 */
    private Uri storeImageMediaStore(String name, byte[] bytes) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + ALBUM);
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new Exception("사진 저장 위치를 만들지 못했습니다");
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null) throw new Exception("사진 저장 스트림을 열지 못했습니다");
            os.write(bytes);
            os.flush();
        } catch (Exception e) {
            getContentResolver().delete(uri, null, null);                 // 실패한 항목 정리
            throw e;
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.Images.Media.IS_PENDING, 0);
        getContentResolver().update(uri, done, null, null);               // 공개 처리 → 갤러리에 나타남
        return uri;
    }

    /** API 28 이하 : Pictures/LAM INSIGHT NEW 폴더에 쓰고 미디어 스캔 */
    private Uri storeImageLegacy(String name, byte[] bytes) throws Exception {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM);
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("사진 폴더를 만들지 못했습니다");
        File out = uniqueFile(dir, name);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(bytes);
            fos.flush();
        }
        MediaScannerConnection.scanFile(this, new String[]{out.getAbsolutePath()},
                new String[]{"image/png"}, null);                          // 갤러리에 즉시 등록
        return Uri.fromFile(out);
    }

    /** 사진 폴더에 저장 (API 29+는 권한 불필요, 28 이하는 권한 요청 후 재시도) */
    private String saveImageToGallery(String base64Data, String filename) {
        String name = safeName(filename);
        try {
            byte[] bytes = decodeBase64(base64Data);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                storeImageMediaStore(name, bytes);
                toast("갤러리에 저장했습니다 · 사진/" + ALBUM + " (" + name + ")");
                notifyWeb(true, "save", "사진 앱의 " + ALBUM + " 폴더에 저장했습니다. (" + name + ")");
                return resultJson(true, "사진 앱의 " + ALBUM + " 폴더에 저장했습니다. (" + name + ")");
            }
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                pendingBase64 = base64Data;
                pendingName = name;
                runOnUiThread(() -> requestPermissions(
                        new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, PERMISSION_REQUEST_STORAGE));
                notifyWeb(true, "save", "저장 권한을 요청했습니다. 허용하면 이어서 저장합니다.");
                return resultJson(true, "저장 권한을 요청했습니다. 허용하면 이어서 저장합니다.");
            }
            storeImageLegacy(name, bytes);
            toast("사진 폴더에 저장했습니다 · Pictures/" + ALBUM + " (" + name + ")");
            notifyWeb(true, "save", "Pictures/" + ALBUM + " 폴더에 저장했습니다. (" + name + ")");
            return resultJson(true, "Pictures/" + ALBUM + " 폴더에 저장했습니다. (" + name + ")");
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            toast("이미지 저장 실패: " + msg);
            notifyWeb(false, "save", "이미지 저장 실패: " + msg);
            return resultJson(false, "이미지 저장 실패: " + msg);
        }
    }

    /** 앱 캐시에 PNG를 쓰고 FileProvider URI로 공유 시트 열기 */
    private void shareImageFromCache(String base64Data, String filename) {
        String name = safeName(filename);
        try {
            byte[] bytes = decodeBase64(base64Data);
            File dir = new File(getCacheDir(), "shared");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("공유용 폴더를 만들지 못했습니다");
            File out = new File(dir, name);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
                fos.flush();
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", out);
            runOnUiThread(() -> {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("image/png");
                share.putExtra(Intent.EXTRA_STREAM, uri);
                share.putExtra(Intent.EXTRA_SUBJECT, name);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                share.setClipData(ClipData.newUri(getContentResolver(), name, uri)); // 일부 앱은 ClipData의 권한을 봄
                try {
                    startActivity(Intent.createChooser(share, "1면 캡처 공유"));
                    notifyWeb(true, "share", "공유할 앱을 골라 주세요.");
                } catch (ActivityNotFoundException e) {
                    toast("공유할 앱을 찾을 수 없습니다. [이미지 저장]을 이용해 주세요.");
                    notifyWeb(false, "share", "공유할 앱을 찾을 수 없습니다.");
                }
            });
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            runOnUiThread(() -> toast("공유 준비 실패: " + msg));
            notifyWeb(false, "share", "공유 준비 실패: " + msg);
        }
    }

    /** 웹 모달 상태줄에 결과를 알려 주는 콜백 (없으면 무시) */
    private void notifyWeb(boolean ok, String action, String message) {
        runOnUiThread(() -> {
            if (webView == null) return;
            String js = "window.__nativeShotDone && window.__nativeShotDone("
                    + ok + "," + quote(action) + "," + quote(message) + ")";
            webView.evaluateJavascript(js, null);
        });
    }

    private static String quote(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    private static String resultJson(boolean ok, String message) {
        return "{\"ok\":" + ok + ",\"message\":" + quote(message) + "}";
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void applySystemBars(int color) {
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);
        int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    // =====================================================================
    //  JS 브리지 (window.AndroidBridge)
    // =====================================================================
    private class AndroidBridge {
        /** 앱(APK) 안에서 실행 중인지 */
        @JavascriptInterface
        public boolean isNative() { return true; }

        /** 브리지 버전 */
        @JavascriptInterface
        public String getAppVersion() { return APP_VERSION; }

        /**
         * 1면 캡처 PNG를 사진 폴더에 저장.
         * 반환: {"ok":true,"message":"..."} (웹 모달 상태줄 표시용)
         * 추가로 window.__nativeShotDone(ok, "save", message) 를 호출한다.
         */
        @JavascriptInterface
        public String saveImage(String base64Data, String filename) {
            return saveImageToGallery(base64Data, filename);
        }

        /** 1면 캡처 PNG를 안드로이드 공유 시트로 보내기 */
        @JavascriptInterface
        public void shareImage(String base64Data, String filename) {
            shareImageFromCache(base64Data, filename);
        }

        /** 웹에서 요청한 새로고침 */
        @JavascriptInterface
        public void refresh() {
            runOnUiThread(MainActivity.this::refreshPage);
        }

        /** 앱 표시용 토스트(웹 디버깅용) */
        @JavascriptInterface
        public void toast(String message) {
            MainActivity.this.toast(message);
        }
    }
}
