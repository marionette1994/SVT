package jp.marionette.svt;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** 画面は assets の HTML/JS。WebView だけでは動かないもの（保存・ファイル選択・確認画面・戻る）をここで受ける。 */
public class MainActivity extends Activity {
  private static final int REQ_SAVE = 1, REQ_OPEN = 2;
  // 外につながらない、アプリの中だけの宛先（Android が WebView 用に予約しているドメイン）
  private static final String HOST = "appassets.androidplatform.net";

  private WebView web;
  private Store store;
  private ValueCallback<Uri[]> fileCb;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    store = new Store(this);
    web = new WebView(this);
    web.setBackgroundColor(getColor(R.color.bg));
    setContentView(web);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setAllowFileAccess(false);
    s.setTextZoom(100); // Chrome で開いていたときと同じ文字の大きさにする
    web.setWebViewClient(new Client());
    web.setWebChromeClient(new Chrome());
    web.addJavascriptInterface(new Bridge(), "Android");
    web.loadUrl("https://" + HOST + "/index.html");
  }

  @Override protected void onDestroy() {
    web.destroy();
    super.onDestroy();
  }

  @Override public void onBackPressed() {
    web.evaluateJavascript("!!(window.svtBack && window.svtBack())", r -> {
      if (!"true".equals(r)) super.onBackPressed();
    });
  }

  private class Client extends WebViewClient {
    @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
      Uri u = r.getUrl();
      String path = u.getPath();
      if (HOST.equals(u.getHost()) && path != null) {
        try {
          if (path.startsWith("/photo/")) {
            File f = store.photo(path.substring(7));
            if (f != null) return new WebResourceResponse(Store.mime(f.getName()), null, new FileInputStream(f));
          } else {
            String mime = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "text/javascript" : "application/octet-stream";
            return new WebResourceResponse(mime, "utf-8", getAssets().open(path.substring(1)));
          }
        } catch (IOException e) { /* 下の 404 へ */ }
      }
      return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
    @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
    @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
      recreate(); // 表示の処理だけが落ちたとき。記録はファイルにあるので開き直せばよい
      return true;
    }
  }

  private class Chrome extends WebChromeClient {
    @Override public boolean onJsAlert(WebView v, String url, String msg, JsResult r) { return dialog(msg, r, false); }
    @Override public boolean onJsConfirm(WebView v, String url, String msg, JsResult r) { return dialog(msg, r, true); }
    private boolean dialog(String msg, JsResult r, boolean canCancel) {
      if (isFinishing() || isDestroyed()) { r.cancel(); return true; }
      AlertDialog.Builder b = new AlertDialog.Builder(MainActivity.this).setMessage(msg)
          .setPositiveButton("OK", (d, w) -> r.confirm()).setOnCancelListener(d -> r.cancel());
      if (canCancel) b.setNegativeButton("キャンセル", (d, w) -> r.cancel());
      b.show();
      return true;
    }
    @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
      if (fileCb != null) fileCb.onReceiveValue(null);
      fileCb = cb;
      boolean image = false;
      for (String t : p.getAcceptTypes()) image |= t.startsWith("image/");
      // 写真はギャラリーから。CSV・JSON は種類の付き方が端末やアプリで違うので、絞らずにすべて選べるようにする
      Intent i = new Intent(image ? Intent.ACTION_GET_CONTENT : Intent.ACTION_OPEN_DOCUMENT)
          .addCategory(Intent.CATEGORY_OPENABLE).setType(image ? "image/*" : "*/*");
      if (!start(i, REQ_OPEN)) { fileCb = null; cb.onReceiveValue(null); }
      return true;
    }
  }

  private boolean start(Intent i, int req) {
    try {
      startActivityForResult(i, req);
      return true;
    } catch (Exception e) {
      Toast.makeText(this, "ファイルを選ぶ画面を開けませんでした", Toast.LENGTH_LONG).show();
      return false;
    }
  }

  @Override protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    Uri uri = res == RESULT_OK && data != null ? data.getData() : null;
    if (req == REQ_OPEN && fileCb != null) {
      fileCb.onReceiveValue(uri != null ? new Uri[] {uri} : null);
      fileCb = null;
    } else if (req == REQ_SAVE) {
      if (uri == null) saved("cancel");
      else new Thread(() -> { // 写真が多いと大きいので、画面を止めずに書く
        boolean ok = copyOut(uri);
        runOnUiThread(() -> saved(ok ? "ok" : "error"));
      }).start();
    }
  }

  // 書き出す中身。保存先を選ぶ間にアプリが片付けられても失わないよう、先に一時ファイルへ書いておく
  private File outFile() { return new File(getCacheDir(), "export.tmp"); }

  private boolean copyOut(Uri uri) {
    File f = outFile();
    if (f.length() > 0) {
      try (InputStream in = new FileInputStream(f); OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) os.write(buf, 0, n);
        os.flush();
        return true;
      } catch (Exception e) { /* 下で消す */ }
    }
    // 途中までのファイルを、できあがったものと間違えないように消す
    try { DocumentsContract.deleteDocument(getContentResolver(), uri); } catch (Exception e) { /* 消せない保存先もある */ }
    return false;
  }

  private void saved(String result) {
    outFile().delete();
    if (isDestroyed()) return;
    web.evaluateJavascript("!!(window.svtSaved && window.svtSaved('" + result + "'))", r -> {
      // 選ぶ間に画面が作り直されたときは、JS 側に待っている処理がないので、ここで知らせる
      if (!"true".equals(r) && !"cancel".equals(result))
        Toast.makeText(this, "ok".equals(result) ? "保存しました" : "保存に失敗しました", Toast.LENGTH_LONG).show();
    });
  }

  /** 画面（JS）から呼ぶもの。読み込むのは APK の中のファイルだけなので、外のページからは呼べない。 */
  private class Bridge {
    @JavascriptInterface public String load() { return store.load(); }
    @JavascriptInterface public String status() { return store.status(); }
    @JavascriptInterface public boolean save(String json) { return store.save(json); }
    @JavascriptInterface public String photoPut(String dataUrl) { return store.photoPut(dataUrl); }
    @JavascriptInterface public String photoGet(String name) { return store.photoGet(name); }
    @JavascriptInterface public boolean photoExists(String name) { return store.photo(name) != null; }
    @JavascriptInterface public double usage() { return store.usage(); }
    @JavascriptInterface public String version() { return BuildConfig.VERSION_NAME; }

    /** 書き出しの中身を足す（first = true で新しく始める）。大きくなるので小分けに受け取る。 */
    @JavascriptInterface public boolean exportWrite(String part, boolean first) {
      try (FileOutputStream os = new FileOutputStream(outFile(), !first)) {
        os.write(part.getBytes(StandardCharsets.UTF_8));
        return true;
      } catch (IOException e) {
        return false;
      }
    }
    /** 保存先を選ぶ画面を開く。結果は window.svtSaved に返す。 */
    @JavascriptInterface public void exportTo(String name, String mime) {
      runOnUiThread(() -> {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime).putExtra(Intent.EXTRA_TITLE, name);
        if (!start(i, REQ_SAVE)) saved("error");
      });
    }
  }
}
