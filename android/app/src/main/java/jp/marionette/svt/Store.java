package jp.marionette.svt;

import android.content.Context;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * 記録と写真の保存先（アプリ専用のフォルダ）。localStorage は使わない（容量の上限が約 5MB で、書き込みも遅れるため）。
 *   data/data.json       記録・デッキ・シリーズ（1 ファイル。写真は名前だけを持つ）
 *   data/data.prev.json  1 つ前の内容。data.json が壊れていたときに使う
 *   photos/＜中身のハッシュ＞.jpg  デッキの写真
 * フォルダ名を変えるときは res/xml の自動バックアップの設定（2 つ）も変える。
 */
final class Store {
  private static final Pattern DATA_URL = Pattern.compile("^data:image/(jpeg|png|webp|gif);base64,");
  static final Pattern PHOTO = Pattern.compile("[0-9a-f]{32}\\.(jpg|png|webp|gif)");

  private final File data, photos, main, prev, tmp;
  private String status = "new";

  Store(Context c) {
    data = new File(c.getFilesDir(), "data");
    photos = new File(c.getFilesDir(), "photos");
    main = new File(data, "data.json");
    prev = new File(data, "data.prev.json");
    tmp = new File(data, "data.json.tmp");
  }

  /** 保存した内容を返す（まだなければ空）。どこから読めたかは status() で分かる。 */
  synchronized String load() {
    data.mkdirs();
    photos.mkdirs();
    boolean broken = false;
    // 本体 → 入れ替えの途中で止まったときの新しい方 → 1 つ前、の順に読む
    for (File f : new File[] {main, tmp, prev}) {
      if (!f.exists() || (f == tmp && broken)) continue;
      String s = readValid(f);
      if (s != null) {
        if (f == tmp) tmp.renameTo(main);
        status = broken ? "prev" : "ok";
        if (!broken) removeUnusedPhotos();
        return s;
      }
      if (f == tmp) continue; // 書きかけ
      // 読めないファイルは消さずに名前を変えて残す（次の保存で上書きしないため）
      broken = true;
      f.renameTo(new File(data, "broken-" + System.currentTimeMillis() + "-" + f.getName()));
    }
    status = broken ? "broken" : "new";
    return "";
  }

  String status() { return status; }

  /** 別名で書き終えてから入れ替える。途中で電源が落ちても、前の内容か新しい内容のどちらかが残る。 */
  synchronized boolean save(String json) {
    try {
      data.mkdirs();
      write(tmp, json.getBytes(StandardCharsets.UTF_8));
      if (main.exists() && !main.renameTo(prev)) return false;
      return tmp.renameTo(main);
    } catch (IOException e) {
      return false;
    }
  }

  /** data URL の写真をファイルにして名前を返す。失敗したら空。 */
  synchronized String photoPut(String dataUrl) {
    try {
      Matcher m = DATA_URL.matcher(dataUrl);
      if (!m.find()) return "";
      byte[] b = Base64.decode(dataUrl.substring(m.end()), Base64.DEFAULT);
      if (b.length == 0) return "";
      StringBuilder name = new StringBuilder();
      byte[] h = MessageDigest.getInstance("SHA-256").digest(b);
      for (int i = 0; i < 16; i++) name.append(String.format("%02x", h[i]));
      name.append('.').append("jpeg".equals(m.group(1)) ? "jpg" : m.group(1));
      photos.mkdirs();
      File f = new File(photos, name.toString());
      if (f.length() != b.length) {
        File t = new File(photos, name + ".tmp");
        write(t, b);
        if (!t.renameTo(f)) return "";
      }
      return name.toString();
    } catch (Exception e) {
      return "";
    }
  }

  /** 写真のファイル。名前がおかしいとき・ないときは null。 */
  File photo(String name) {
    if (name == null || !PHOTO.matcher(name).matches()) return null;
    File f = new File(photos, name);
    return f.isFile() ? f : null;
  }

  static String mime(String name) {
    String ext = name.substring(name.lastIndexOf('.') + 1);
    return "image/" + ("jpg".equals(ext) ? "jpeg" : ext);
  }

  /** バックアップに入れるための data URL。読めなければ空。 */
  String photoGet(String name) {
    File f = photo(name);
    if (f == null) return "";
    try {
      return "data:" + mime(name) + ";base64," + Base64.encodeToString(read(f), Base64.NO_WRAP);
    } catch (IOException e) {
      return "";
    }
  }

  long usage() { return main.length() + size(photos.listFiles()); }

  private static long size(File[] fs) {
    long n = 0;
    if (fs != null) for (File f : fs) n += f.length();
    return n;
  }

  /** data/ のどのファイル（1 つ前・壊れて残したものを含む）からも使われていない写真を消す。 */
  private void removeUnusedPhotos() {
    File[] ps = photos.listFiles(), ds = data.listFiles();
    if (ps == null || ps.length == 0 || ds == null) return;
    StringBuilder all = new StringBuilder();
    try {
      for (File d : ds) all.append(new String(read(d), StandardCharsets.UTF_8));
    } catch (IOException e) {
      return; // 確かめられないときは消さない
    }
    String text = all.toString();
    for (File p : ps) if (!text.contains(p.getName())) p.delete();
  }

  private static String readValid(File f) {
    try {
      String s = new String(read(f), StandardCharsets.UTF_8);
      JSONObject o = new JSONObject(s);
      return o.has("matches") && o.has("decks") && o.has("series") ? s : null;
    } catch (Exception e) {
      return null;
    }
  }

  static byte[] read(File f) throws IOException {
    try (InputStream in = new FileInputStream(f)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream((int) f.length() + 1);
      byte[] buf = new byte[65536];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      return out.toByteArray();
    }
  }

  private static void write(File f, byte[] b) throws IOException {
    try (FileOutputStream os = new FileOutputStream(f)) {
      os.write(b);
      os.getFD().sync();
    }
  }
}
