package com.papernotes.jizhang;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_AUDIO = 1001;
    private static final int REQ_FILE = 1002;
    private static final int REQ_NOTIFY = 1003;
    private static final int REQ_VOICE_IME = 1005;
    private static final String CHANNEL_ID = "papernotes_reminder";

    private WebView web;
    private SpeechRecognizer recognizer;
    private boolean voiceRunning = false;
    private String pendingLang = null;
    private ValueCallback<Uri[]> filePathCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupSystemBars();
        final boolean nightBg = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        final int barBg = nightBg ? 0xFF14131A : 0xFFF5F6F9; // 与页面 --bg 一致
        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(barBg); // 状态栏/导航栏后方区域由它着色
        web = new WebView(this);
        web.setBackgroundColor(barBg);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 系统栏由 root 背景着色，WebView 通过外边距避让（等价旧版非边到边的系统自动避让）
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int l = 0, t = 0, r = 0, b = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                    l = i.left; t = i.top; r = i.right; b = i.bottom;
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    // API 23-29 仅状态栏透明
                    l = insets.getSystemWindowInsetLeft();
                    t = insets.getSystemWindowInsetTop();
                    r = insets.getSystemWindowInsetRight();
                }
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) web.getLayoutParams();
                if (lp.leftMargin != l || lp.topMargin != t
                        || lp.rightMargin != r || lp.bottomMargin != b) {
                    lp.setMargins(l, t, r, b);
                    web.setLayoutParams(lp);
                }
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ? WindowInsets.CONSUMED : insets.consumeSystemWindowInsets();
            }
        });
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(false);

        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                injectPolyfill();
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return !url.startsWith("file://");
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb,
                                             android.webkit.WebChromeClient.FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                try {
                    Intent i = params.createIntent();
                    i.setType("*/*");
                    startActivityForResult(i, REQ_FILE);
                } catch (Exception e) {
                    filePathCallback = null;
                    toast("无法打开文件选择器");
                }
                return true;
            }
        });

        web.loadUrl("file:///android_asset/index.html");
    }

    /** 系统栏外观随浅色/深色主题：
     *  API 35+：主题声明 windowOptOutEdgeToEdgeEnforcement=false，系统强制边到边，WebView 按 insets 内边距避让；
     *  API 30-34：setDecorFitsSystemWindows(false) + 透明状态栏，窗口背景铺到状态栏后方；
     *  API 23-29：仅状态栏透明并铺到状态栏后方，导航栏沿用主题色；API 21-22 使用主题深色状态栏。 */
    private void setupSystemBars() {
        Window w = getWindow();
        View decor = w.getDecorView(); // 先确保 DecorView 已安装，否则 getInsetsController 会空指针
        boolean night = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (Build.VERSION.SDK_INT >= 35) {
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(night ? 0 : mask, mask);
            }
            return;
        }
        int vis = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setStatusBarContrastEnforced(false);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            w.setStatusBarColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !night) {
            // 浅色主题：状态栏透明 + 深色图标；导航栏白底 + 深色图标（API 27+）
            vis |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        decor.setSystemUiVisibility(vis);
    }

    /** 注入 JS 补丁：让 HTML 里的 Web Speech API 在 WebView 中走原生识别；
     *  同时接管下载与文件选择，HTML 文件本身保持零改动。 */
    private void injectPolyfill() {
        final String js =
            "(function(){if(window.__pb)return;window.__pb=1;" +
            "var seq=0,inst={};" +
            "function SR(){this.lang='zh-CN';this.continuous=false;this.interimResults=false;" +
            "this.maxAlternatives=1;this.onresult=null;this.onerror=null;this.onend=null;" +
            "this._id=++seq;inst[this._id]=this;}" +
            "SR.prototype.start=function(){var self=this;" +
            "window.__voiceCb=function(id,type,text){var o=inst[id];if(!o)return;" +
            "if(type==='partial'||type==='result'){" +
            "var item={0:{transcript:text},isFinal:type==='result'};" +
            "if(o.onresult)o.onresult({results:[item],resultIndex:0});}" +
            "else if(type==='error'){if(o.onerror)o.onerror({error:text});}" +
            "else if(type==='end'){if(o.onend)o.onend();}};" +
            "AndroidBridge.startVoice(this._id,this.lang);};" +
            "SR.prototype.stop=function(){AndroidBridge.stopVoice(this._id);};" +
            "SR.prototype.abort=function(){this.stop();};" +
            "window.SpeechRecognition=SR;window.webkitSpeechRecognition=SR;" +
            "window.download=function(name,content,mime){AndroidBridge.saveFile(name,content);};" +
            "window.__pickBackup=function(){AndroidBridge.pickBackup();};" +
            "window.__imeVoice=function(lang){AndroidBridge.startVoiceIme(lang||'zh-CN');};" +
            "if(typeof window.Notification==='undefined'||!window.Notification){" +
            "window.Notification=function(title,opt){AndroidBridge.notify(title,(opt&&opt.body)||'');};" +
            "window.Notification.permission='granted';" +
            "window.Notification.requestPermission=function(cb){cb&&cb('granted');};}" +
            "})();";
        web.evaluateJavascript(js, null);
    }

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    private void evalJs(String js) {
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    /** 仅由用户主动设置提醒时调用；用户拒绝后不再重复弹窗。 */
    private void requestNotifyPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) return;
        SharedPreferences sp = getSharedPreferences("papernotes_prefs", MODE_PRIVATE);
        if (sp.getBoolean("notify_permission_denied", false)) {
            toast("通知权限已关闭，请在系统设置中开启");
            return;
        }
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "备忘与记账提醒",
                NotificationManager.IMPORTANCE_HIGH);
        ch.enableVibration(true);
        nm.createNotificationChannel(ch);
    }

    private void startVoice(final int id, final String lang) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            pendingLang = lang;
            evalJs("window.__voiceCb&&window.__voiceCb(" + id + ",'error','not-allowed')");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        try {
            stopVoice();
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle b) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rms) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() { voiceRunning = false; }
                @Override public void onError(int err) {
                    voiceRunning = false;
                    String code = mapSpeechError(err);
                    evalJs("window.__voiceCb&&window.__voiceCb(" + id + ",'error','" + code + "')");
                    evalJs("window.__voiceCb&&window.__voiceCb(" + id + ",'end','')");
                }
                @Override public void onResults(Bundle r) {
                    voiceRunning = false;
                    ArrayList<String> list = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        String text = jsEscape(list.get(0));
                        evalJs("window.__voiceCb&&window.__voiceCb(" + id + ",'result','" + text + "')");
                    }
                    evalJs("window.__voiceCb&&window.__voiceCb(" + id + ",'end','')");
                }
                @Override public void onPartialResults(Bundle r) {
                    ArrayList<String> list = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        String text = jsEscape(list.get(0));
                        evalJs("window.__voiceCb&&window.__voiceCb(" + id + ",'partial','" + text + "')");
                    }
                }
                @Override public void onEvent(int t, Bundle b) {}
            });
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "请说话…");
            recognizer.startListening(i);
            voiceRunning = true;
        } catch (Exception e) {
            evalJs("window.__voiceCb&&window.__voiceCb(" + id + ",'error','audio-capture')");
            toast("语音识别不可用，请检查系统语音服务");
        }
    }

    /** 调用系统默认语音输入（通常是用户已安装的输入法语音面板），结果回填网页。 */
    private void startVoiceIme(final String lang) {
        String useLang = (lang == null || lang.isEmpty()) ? "zh-CN" : lang;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, useLang);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, useLang);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "请说话…");
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        try {
            startActivityForResult(intent, REQ_VOICE_IME);
        } catch (ActivityNotFoundException e) {
            evalJs("window.__imeVoiceDone&&window.__imeVoiceDone('')");
            toast("未找到语音输入应用，请在键盘上点话筒");
            focusVoiceField();
        } catch (Exception e) {
            evalJs("window.__imeVoiceDone&&window.__imeVoiceDone('')");
            toast("无法打开语音输入：" + e.getMessage());
        }
    }

    /** 无语音应用时，聚焦输入框并弹出键盘，让用户用输入法自带的话筒。 */
    private void focusVoiceField() {
        evalJs("(function(){var p=document.querySelector('.page.active');" +
                "var el=p&&p.querySelector('input[data-voice],textarea[data-voice]');" +
                "if(el){el.focus();}else if(document.activeElement){document.activeElement.focus();}})()");
    }

    private String mapSpeechError(int err) {
        switch (err) {
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "not-allowed";
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "no-speech";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "network";
            case SpeechRecognizer.ERROR_AUDIO: return "audio-capture";
            default: return "unknown";
        }
    }

    private String jsEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "\\n").replace("\r", "");
    }

    private void stopVoice() {
        if (recognizer != null) {
            try { recognizer.stopListening(); } catch (Exception ignored) {}
            try { recognizer.destroy(); } catch (Exception ignored) {}
            recognizer = null;
        }
        voiceRunning = false;
    }

    private void saveFile(String name, String content) {
        try {
            String safe = name.replaceAll("[^\\w\\u4e00-\\u9fa5.\\-]", "_");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                String mime = safe.endsWith(".csv") ? "text/csv" : "application/json";
                cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new Exception("insert failed");
                OutputStream os = getContentResolver().openOutputStream(uri);
                os.write(content.getBytes(StandardCharsets.UTF_8));
                os.close();
            } else {
                java.io.File dir = new java.io.File(
                        Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                java.io.File f = new java.io.File(dir, safe);
                java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.close();
            }
            toast("已保存到下载目录：" + safe);
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
        }
    }

    private void pickBackup() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, REQ_FILE); }
        catch (Exception e) { toast("无法打开文件选择器"); }
    }

    private void showNotification(String title, String body) {
        try {
            ensureChannel();
            android.app.Notification n;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                n = new android.app.Notification.Builder(this, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(title).setContentText(body)
                        .setAutoCancel(true).build();
            } else {
                n = new android.app.Notification.Builder(this)
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(title).setContentText(body)
                        .setAutoCancel(true).build();
            }
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1001, n);
        } catch (Exception ignored) {}
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOICE_IME) {
            String text = "";
            if (res == RESULT_OK && data != null) {
                ArrayList<String> results =
                        data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (results != null && !results.isEmpty()) text = results.get(0);
            }
            evalJs("window.__imeVoiceDone&&window.__imeVoiceDone('" + jsEscape(text) + "')");
            return;
        }
        if (req == REQ_FILE) {
            if (filePathCallback != null) {
                Uri[] uris = (res == RESULT_OK && data != null && data.getData() != null)
                        ? new Uri[]{data.getData()} : null;
                filePathCallback.onReceiveValue(uris);
                filePathCallback = null;
            }
            if (res == RESULT_OK && data != null && data.getData() != null) {
                readBackupAndFeed(data.getData());
            }
        }
    }

    /** 读取备份文件内容，构造 File 对象喂给 HTML 原有的 file-input change 逻辑。 */
    private void readBackupAndFeed(Uri uri) {
        try {
            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null) return;
            BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            String b64 = Base64.encodeToString(sb.toString().getBytes(StandardCharsets.UTF_8),
                    Base64.NO_WRAP);
            evalJs("(function(){try{" +
                    "var bin=atob('" + b64 + "'),bytes=new Uint8Array(bin.length);" +
                    "for(var i=0;i<bin.length;i++)bytes[i]=bin.charCodeAt(i);" +
                    "var f=new File([bytes],'backup.json',{type:'application/json'});" +
                    "var dt=new DataTransfer();dt.items.add(f);" +
                    "var inp=document.getElementById('file-input');inp.files=dt.files;" +
                    "inp.dispatchEvent(new Event('change'));" +
                    "}catch(e){alert('读取备份失败:'+e.message)}})()");
        } catch (Exception e) {
            toast("读取备份失败：" + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_NOTIFY && grants.length > 0) {
            getSharedPreferences("papernotes_prefs", MODE_PRIVATE)
                    .edit().putBoolean("notify_permission_denied",
                            grants[0] != PackageManager.PERMISSION_GRANTED).apply();
        }
        if (req == REQ_AUDIO && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED
                && pendingLang != null) {
            String lang = pendingLang;
            pendingLang = null;
            evalJs("toast('麦克风已授权，请再次点击麦克风')");
        }
    }

    @Override
    public void onBackPressed() {
        // HTML 内部有自己的页面栈，返回键先交给网页处理；
        // 网页返回 true 表示已消费（关闭弹窗/回退页面），返回 false 才退出应用。
        web.evaluateJavascript("(function(){try{return back()===true?'1':'0'}catch(e){return '0'}})()",
                value -> {
            boolean handled = "\"1\"".equals(value);
            if (handled) return;
            runOnUiThread(() -> {
                if (web.canGoBack()) web.goBack();
                else finish();
            });
        });
    }

    @Override
    protected void onDestroy() {
        stopVoice();
        super.onDestroy();
    }

    public class Bridge {
        @JavascriptInterface public void startVoice(int id, String lang) {
            runOnUiThread(() -> MainActivity.this.startVoice(id, lang));
        }
        @JavascriptInterface public void startVoiceIme(String lang) {
            runOnUiThread(() -> MainActivity.this.startVoiceIme(lang));
        }
        @JavascriptInterface public void stopVoice(int id) {
            runOnUiThread(() -> MainActivity.this.stopVoice());
        }
        @JavascriptInterface public void requestNotify() {
            runOnUiThread(() -> MainActivity.this.requestNotifyPermission());
        }
        @JavascriptInterface public boolean hasNotifyPermission() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
            return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        @JavascriptInterface public void saveFile(String name, String content) {
            runOnUiThread(() -> saveFileInternal(name, content));
        }
        private void saveFileInternal(String n, String c) { MainActivity.this.saveFile(n, c); }
        @JavascriptInterface public void pickBackup() {
            runOnUiThread(() -> MainActivity.this.pickBackup());
        }
        @JavascriptInterface public void notify(String title, String body) {
            runOnUiThread(() -> showNotification(title, body));
        }
        @JavascriptInterface public void scheduleReminder(String id, long ts, String title, String body) {
            runOnUiThread(() -> ReminderScheduler.schedule(MainActivity.this, id, ts,
                    title == null ? "备忘提醒" : title, body == null ? "" : body));
        }
        @JavascriptInterface public void cancelReminder(String id) {
            runOnUiThread(() -> ReminderScheduler.cancel(MainActivity.this, id));
        }
        @JavascriptInterface public void cancelAllReminders() {
            runOnUiThread(() -> ReminderScheduler.cancelAll(MainActivity.this));
        }
        @JavascriptInterface public boolean needsExactAlarm() {
            return ReminderScheduler.needsExactPermission(MainActivity.this);
        }
        @JavascriptInterface public void requestExactAlarm() {
            runOnUiThread(() -> ReminderScheduler.openExactSettings(MainActivity.this));
        }
        @JavascriptInterface public String getLang() {
            return Locale.getDefault().getLanguage();
        }
        @JavascriptInterface public void quitApp() {
            runOnUiThread(() -> MainActivity.this.finish());
        }
    }
}
