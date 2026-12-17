package com.boveda503.app;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.core.content.FileProvider;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {
  private WebView wv;
  private boolean hadPerm = false;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    hadPerm = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    if (!hadPerm) {
      try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
      catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
    }
    wv = new WebView(this);
    WebSettings s = wv.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setAllowFileAccess(true);
    wv.setWebViewClient(new WebViewClient());
    wv.addJavascriptInterface(new VaultBridge(), "AndroidVault");
    wv.loadUrl("file:///android_asset/www/index.html");
    setContentView(wv);
  }

  @Override protected void onResume() {
    super.onResume();
    boolean nowPerm = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    if (nowPerm && !hadPerm && wv != null) {
      hadPerm = true;
      wv.reload();
    }
  }

  class VaultBridge {
    private String cat(String n) {
      String l = n.toLowerCase();
      if (l.endsWith(".apk")) return "APKs";
      if (l.endsWith(".zip") || l.endsWith(".7z") || l.endsWith(".tar") || l.endsWith(".gz") || l.endsWith(".rar")) return "Comprimidos";
      if (l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".mov") || l.endsWith(".avi") || l.endsWith(".3gp")) return "Videos";
      if (l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".webp") || l.endsWith(".gif")) return "Fotos & Imágenes";
      if (l.endsWith(".pdf") || l.endsWith(".md") || l.endsWith(".txt") || l.endsWith(".doc") || l.endsWith(".docx") || l.endsWith(".xlsx")) return "Documentos & Skills";
      return "Código & Apps";
    }
    private void walk(File dir, List<File> out, int depth) {
      if (dir == null || !dir.exists() || depth > 7 || out.size() >= 2500) return;
      String dn = dir.getName();
      if (dn.startsWith(".") || dn.equals("Android") || dn.equals("node_modules")) return;
      File[] fs = dir.listFiles(); if (fs == null) return;
      for (File f : fs) { if (f.isDirectory()) walk(f, out, depth + 1); else out.add(f); }
    }
    @JavascriptInterface public String scanAll() {
      try {
        List<File> list = new ArrayList<>();
        walk(Environment.getExternalStorageDirectory(), list, 0);
        Collections.sort(list, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US), tf = new SimpleDateFormat("HH:mm", Locale.US);
        JSONArray arr = new JSONArray();
        for (int i = 0; i < Math.min(list.size(), 1500); i++) {
          File f = list.get(i); Date d = new Date(f.lastModified());
          arr.put(new JSONObject().put("name", f.getName()).put("path", f.getAbsolutePath()).put("size", f.length()).put("date", df.format(d)).put("time", tf.format(d)).put("cat", cat(f.getName())));
        }
        return new JSONObject().put("items", arr).toString();
      } catch (Exception e) { return "{\"items\":[]}"; }
    }
    @JavascriptInterface public String listApks() {
      try {
        File dir = new File(Environment.getExternalStorageDirectory(), "Download/APKs_Listos_Para_Instalar");
        File[] fs = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".apk"));
        PackageManager pm = getPackageManager(); JSONArray arr = new JSONArray();
        if (fs != null) {
          Arrays.sort(fs, Comparator.comparing(File::getName));
          for (File f : fs) {
            android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
            String pkg = pi != null ? pi.packageName : ""; boolean inst = false;
            if (!pkg.isEmpty()) { try { pm.getPackageInfo(pkg, 0); inst = true; } catch (Exception ignored) {} }
            arr.put(new JSONObject().put("name", f.getName()).put("path", f.getAbsolutePath()).put("size", f.length()).put("installed", inst).put("package", pkg));
          }
        }
        return new JSONObject().put("apks", arr).toString();
      } catch (Exception e) { return "{\"apks\":[]}"; }
    }
    @JavascriptInterface public String readText(String p) {
      try { File f = new File(p); byte[] b = new byte[(int) Math.min(f.length(), 120000)]; try (FileInputStream in = new FileInputStream(f)) { in.read(b); } return new String(b, "UTF-8"); }
      catch (Exception e) { return "Error: " + e.getMessage(); }
    }
    @JavascriptInterface public String saveText(String p, String c) {
      try (FileOutputStream out = new FileOutputStream(new File(p))) { out.write(c.getBytes("UTF-8")); return "{\"ok\":true}"; }
      catch (Exception e) { return "{\"ok\":false}"; }
    }
    @JavascriptInterface public String installApk(String p) {
      try {
        File f = new File(p); Uri uri = FileProvider.getUriForFile(MainActivity.this, "com.boveda503.app.provider", f);
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i); return "{\"ok\":true,\"msg\":\"Instalando " + f.getName() + "\"}";
      } catch (Exception e) { return "{\"ok\":false,\"msg\":\"" + e.getMessage() + "\"}"; }
    }
    @JavascriptInterface public String extractZip(String p) {
      try {
        File src = new File(p), dst = new File(src.getParentFile(), src.getName().replaceAll("\\.[^.]+$", "") + "_extraido"); dst.mkdirs();
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(src))) {
          ZipEntry ze;
          while ((ze = zis.getNextEntry()) != null) {
            File nf = new File(dst, ze.getName());
            if (ze.isDirectory()) nf.mkdirs();
            else { nf.getParentFile().mkdirs(); try (FileOutputStream fos = new FileOutputStream(nf)) { byte[] buf = new byte[4096]; int len; while ((len = zis.read(buf)) > 0) fos.write(buf, 0, len); } }
          }
        }
        return "{\"ok\":true,\"dest\":\"" + dst.getAbsolutePath() + "\"}";
      } catch (Exception e) { return "{\"ok\":false,\"dest\":\"" + e.getMessage() + "\"}"; }
    }
  }
}
