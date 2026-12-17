package com.boveda503.app;
import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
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

  private boolean hasStoragePerm() {
    if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
    return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
  }

  private void requestStoragePerm() {
    if (Build.VERSION.SDK_INT >= 30) {
      if (!Environment.isExternalStorageManager()) {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
      }
    } else {
      ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, 101);
    }
  }

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    hadPerm = hasStoragePerm();
    if (!hadPerm) requestStoragePerm();
    wv = new WebView(this);
    WebSettings s = wv.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setAllowFileAccess(true); s.setCacheMode(WebSettings.LOAD_NO_CACHE); wv.clearCache(true);
    wv.setWebViewClient(new WebViewClient());
    wv.addJavascriptInterface(new VaultBridge(), "AndroidVault");
    wv.loadUrl("file:///android_asset/www/index.html");
    setContentView(wv);
  }

  @Override protected void onResume() {
    super.onResume();
    boolean now = hasStoragePerm();
    if (now && !hadPerm && wv != null) {
      hadPerm = true;
      wv.evaluateJavascript("if(window.loadScan)loadScan();if(window.loadApks)loadApks();", null);
    }
  }

  class VaultBridge {
    private String cat(String n) {
      String l = n.toLowerCase();
      if (l.endsWith(".apk")) return "APKs";
      if (l.endsWith(".zip") || l.endsWith(".7z") || l.endsWith(".tar") || l.endsWith(".gz") || l.endsWith(".rar")) return "Comprimidos";
      if (l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".mov") || l.endsWith(".avi") || l.endsWith(".3gp") || l.endsWith(".webm")) return "Videos";
      if (l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".webp") || l.endsWith(".gif") || l.endsWith(".heic")) return "Fotos & Imágenes";
      if (l.endsWith(".pdf") || l.endsWith(".md") || l.endsWith(".txt") || l.endsWith(".doc") || l.endsWith(".docx") || l.endsWith(".xlsx") || l.endsWith(".csv")) return "Documentos & Skills";
      return "Código & Apps";
    }

    private void walk(File dir, Map<String, File> map, int depth) {
      if (dir == null || !dir.exists() || depth > 8 || map.size() >= 3000) return;
      String dn = dir.getName();
      if (dn.startsWith(".") || dn.equals("Android") || dn.equals("node_modules")) return;
      File[] fs = dir.listFiles(); if (fs == null) return;
      for (File f : fs) {
        if (f.isDirectory()) walk(f, map, depth + 1);
        else map.put(f.getAbsolutePath(), f);
      }
    }

    @JavascriptInterface public boolean hasPerm() { return hasStoragePerm(); }
    @JavascriptInterface public void askPerm() { runOnUiThread(() -> requestStoragePerm()); }

    @JavascriptInterface public String scanAll() {
      try {
        Map<String, File> map = new LinkedHashMap<>();
        walk(Environment.getExternalStorageDirectory(), map, 0);

        // Complementar con MediaStore (Fotos, Videos, PDFs, Descargas indexados por Android)
        try {
          ContentResolver cr = getContentResolver();
          Uri uri = MediaStore.Files.getContentUri("external");
          String[] proj = { MediaStore.Files.FileColumns.DATA };
          try (Cursor c = cr.query(uri, proj, null, null, MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC")) {
            if (c != null) {
              int idx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA);
              while (c.moveToNext() && map.size() < 3500) {
                String p = c.getString(idx);
                if (p != null && !p.contains("/Android/data/") && !p.contains("/Android/obb/")) {
                  File f = new File(p);
                  if (f.exists() && f.isFile()) map.putIfAbsent(p, f);
                }
              }
            }
          }
        } catch (Exception ignored) {}

        List<File> list = new ArrayList<>(map.values());
        Collections.sort(list, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US), tf = new SimpleDateFormat("HH:mm", Locale.US);
        JSONArray arr = new JSONArray();
        for (int i = 0; i < Math.min(list.size(), 1500); i++) {
          File f = list.get(i); Date d = new Date(f.lastModified());
          arr.put(new JSONObject().put("name", f.getName()).put("path", f.getAbsolutePath()).put("size", f.length()).put("date", df.format(d)).put("time", tf.format(d)).put("cat", cat(f.getName())));
        }
        return new JSONObject().put("items", arr).put("perm", hasStoragePerm()).toString();
      } catch (Exception e) { return "{\"items\":[],\"perm\":false}"; }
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

    @JavascriptInterface public void openNative(String p) {
      try {
        File f = new File(p);
        Uri uri = FileProvider.getUriForFile(MainActivity.this, "com.boveda503.app.provider", f);
        String ext = MimeTypeMap.getFileExtensionFromUrl(Uri.fromFile(f).toString()).toLowerCase();
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (mime == null) mime = "*/*";
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(Intent.createChooser(i, "Abrir con"));
      } catch (Exception ignored) {}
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
