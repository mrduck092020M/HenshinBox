package com.henshin.box;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONArray;

import java.util.ArrayList;

public class MainActivity extends Activity {
    private static final int PICK = 1, PERM = 2;
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private SpeechRecognizer recognizer;
    private int gen = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);                 // localStorage + IndexedDB (saved sounds)
        s.setMediaPlaybackRequiresUserGesture(false); // let voice commands play sound
        s.setAllowFileAccess(false);

        // Serves assets/index.html from a stable https origin so saved sounds persist
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = cb;
                try {
                    startActivityForResult(p.createIntent(), PICK);
                } catch (Exception e) {
                    chooser = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidSpeech");

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PERM);
        }
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == PICK && chooser != null) {
            chooser.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            chooser = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopRec();
    }

    @Override
    protected void onDestroy() {
        stopRec();
        super.onDestroy();
    }

    private void js(String call) {
        web.evaluateJavascript("window.__sr." + call, null);
    }

    private void stopRec() {
        gen++;                                   // ignore anything the old recognizer still sends
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
    }

    private void startRec(String lang, int max) {
        stopRec();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            js("error('not-allowed')");
            js("end()");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            js("error('service-not-allowed')");
            js("end()");
            return;
        }
        final int my = ++gen;
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(android.os.Bundle p) { if (my == gen) js("started()"); }
            @Override public void onResults(android.os.Bundle r) {
                if (my != gen) return;
                ArrayList<String> list = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty()) js("result(" + new JSONArray(list) + ")");
                js("end()");
            }
            @Override public void onError(int e) {
                if (my != gen) return;
                String code = null;
                if (e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) code = "network";
                else if (e == SpeechRecognizer.ERROR_AUDIO) code = "audio-capture";
                else if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) code = "not-allowed";
                else if (e == 12 || e == 13) code = "language-not-supported";
                if (code != null) js("error('" + code + "')");
                js("end()");
            }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onPartialResults(android.os.Bundle p) {}
            @Override public void onEvent(int t, android.os.Bundle p) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, Math.max(1, max));
        i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);   // use the on-device model when installed
        recognizer.startListening(i);
    }

    private class Bridge {
        @JavascriptInterface public void start(final String lang, final int max) {
            runOnUiThread(() -> startRec(lang, max));
        }
        @JavascriptInterface public void abort() {
            runOnUiThread(MainActivity.this::stopRec);
        }
    }
}
