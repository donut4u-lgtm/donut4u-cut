package com.donut4u.cut;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.*;
import java.io.IOException;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private PermissionRequest micRequest;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100); // look like the website, whatever the phone's font size
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Saver(), "Android");
        web.setWebViewClient(new WebViewClient() {
            // The app's own page is served from inside the APK over a secure address.
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String path = u.getPath().equals("/") ? "index.html" : u.getPath().substring(1);
                try {
                    String type = path.endsWith(".html") ? "text/html" : "application/octet-stream";
                    return new WebResourceResponse(type, "utf-8", getAssets().open(path));
                } catch (IOException e) {
                    return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, null);
                }
            }
            // Only the app's own page may run here, because it can save files.
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                if ("https".equals(u.getScheme()) && "www.facebook.com".equals(u.getHost())) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception e) {
                        android.widget.Toast.makeText(MainActivity.this, "No app can open Facebook", android.widget.Toast.LENGTH_LONG).show();
                    }
                }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback, FileChooserParams p) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = callback;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                String accept = String.join(",", p.getAcceptTypes());
                if (accept.contains("video")) {
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "image/*"});
                } else if (accept.startsWith("audio")) i.setType("audio/*");
                else if (accept.startsWith("image")) i.setType("image/*");
                else i.setType("*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try {
                    startActivityForResult(i, 1);
                } catch (Exception e) {
                    chooser = null;
                    return false;
                }
                return true;
            }
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                    } else {
                        micRequest = request;
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2);
                    }
                });
            }
        });
        web.loadUrl("https://" + HOST + "/" + (state == null ? "" : state.getString("hash", "")));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code != 2 || micRequest == null) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
            micRequest.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
        else micRequest.deny();
        micRequest = null;
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code != 1 || chooser == null) return;
        Uri[] out = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                out = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < out.length; i++) out[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) out = new Uri[]{data.getData()};
        }
        chooser.onReceiveValue(out);
        chooser = null;
    }

    @Override
    public void onBackPressed() {
        // Inside a project, Back returns to the home screen.
        web.evaluateJavascript("(function(){var h=document.getElementById('home');"
            + "if(h&&h.hidden){document.getElementById('back').click();return true}return false})()",
            v -> { if (!"true".equals(v)) finish(); });
    }

    /** Receives a finished video or photo from the page and writes it to Downloads. */
    class Saver {
        private Uri uri;
        private OutputStream out;
        private String name;

        // Same phone gives the same ID, also after reinstalling. Only a short hash is shown.
        @JavascriptInterface
        public String deviceId() {
            try {
                String id = android.provider.Settings.Secure.getString(getContentResolver(),
                        android.provider.Settings.Secure.ANDROID_ID);
                byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(("donut4u-cut:" + id).getBytes("UTF-8"));
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < 5; i++) b.append(String.format("%02X", hash[i] & 0xff));
                return b.toString();
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public synchronized boolean begin(String fileName, String type) {
            try {
                name = fileName.replaceAll("[^\\w .-]", "_");
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                if (type != null && !type.isEmpty()) v.put(MediaStore.MediaColumns.MIME_TYPE, type);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/donut4u Cut");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                out = getContentResolver().openOutputStream(uri);
                return out != null;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public synchronized boolean chunk(String base64) {
            try {
                out.write(Base64.decode(base64, Base64.DEFAULT));
                return true;
            } catch (Exception e) {
                if (uri != null) getContentResolver().delete(uri, null, null);
                return false;
            }
        }

        @JavascriptInterface
        public synchronized String end() {
            try {
                out.close();
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(uri, v, null, null);
                return "Download/donut4u Cut/" + name;
            } catch (Exception e) {
                return "";
            }
        }
    }
}
