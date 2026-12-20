package com.peti6inge.englishtraining;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Saves progress JSON into the public Downloads folder (MediaStore on API 29+). */
@CapacitorPlugin(
    name = "ProgressExport",
    permissions = {
      @Permission(
          alias = ProgressExportPlugin.STORAGE_ALIAS,
          strings = {Manifest.permission.WRITE_EXTERNAL_STORAGE})
    })
public class ProgressExportPlugin extends Plugin {
  static final String STORAGE_ALIAS = "storage";
  private static final String MIME_JSON = "application/json";
  private static final String MIME_CSV = "text/csv";
  private static final String DEFAULT_NAME = "english-training-progress.json";
  private static final Pattern SAFE_NAME =
      Pattern.compile("^[A-Za-z0-9._-]+\\.(json|csv)$");

  private PluginCall deferredSave;

  @PluginMethod
  public void saveToDownloads(PluginCall call) {
    String fileName = call.getString("fileName", DEFAULT_NAME);
    String content = call.getString("content");
    String mimeType = resolveMimeType(call.getString("mimeType"), fileName);
    if (content == null) {
      call.reject("Contenu manquant");
      return;
    }
    if (!SAFE_NAME.matcher(fileName).matches()) {
      call.reject("Nom de fichier invalide");
      return;
    }
    if (needsLegacyStoragePermission() && !legacyStorageGranted()) {
      deferredSave = call;
      requestPermissionForAlias(STORAGE_ALIAS, call, "saveAfterStoragePermission");
      return;
    }
    runSave(call, fileName, content, mimeType);
  }

  @PermissionCallback
  private void saveAfterStoragePermission(PluginCall call) {
    PluginCall active = deferredSave != null ? deferredSave : call;
    deferredSave = null;
    String fileName = active.getString("fileName", DEFAULT_NAME);
    String content = active.getString("content");
    if (content == null) {
      active.reject("Contenu manquant");
      return;
    }
    String mimeType = resolveMimeType(active.getString("mimeType"), fileName);
    if (needsLegacyStoragePermission() && !legacyStorageGranted()) {
      active.reject("Permission stockage refusée");
      return;
    }
    runSave(active, fileName, content, mimeType);
  }

  private String resolveMimeType(String requested, String fileName) {
    if (requested != null && !requested.isEmpty()) {
      return requested;
    }
    if (fileName != null && fileName.toLowerCase(Locale.US).endsWith(".csv")) {
      return MIME_CSV;
    }
    return MIME_JSON;
  }

  private void runSave(PluginCall call, String fileName, String content, String mimeType) {
    getBridge()
        .execute(
            () -> {
              try {
                String displayName =
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? saveViaMediaStore(fileName, content, mimeType)
                        : saveViaLegacyFile(fileName, content);
                JSObject ret = new JSObject();
                ret.put("displayName", displayName);
                call.resolve(ret);
              } catch (Exception e) {
                String msg = e.getMessage();
                call.reject(msg != null ? msg : "Échec de l'export");
              }
            });
  }

  private boolean needsLegacyStoragePermission() {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q;
  }

  private boolean legacyStorageGranted() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      return true;
    }
    if (getPermissionState(STORAGE_ALIAS) == PermissionState.GRANTED) {
      return true;
    }
    return ContextCompat.checkSelfPermission(
            getContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE)
        == PackageManager.PERMISSION_GRANTED;
  }

  private String saveViaMediaStore(String baseName, String content, String mimeType)
      throws IOException {
    ContentResolver resolver = getContext().getContentResolver();
    String displayName = chooseAvailableMediaStoreName(resolver, baseName);
    ContentValues values = new ContentValues();
    values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
    values.put(MediaStore.Downloads.MIME_TYPE, mimeType != null ? mimeType : MIME_JSON);
    values.put(MediaStore.Downloads.IS_PENDING, 1);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
    }
    Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
    if (uri == null) {
      throw new IOException("Impossible de créer le fichier dans Téléchargements");
    }
    byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
    try (OutputStream out = resolver.openOutputStream(uri)) {
      if (out == null) {
        throw new IOException("Flux d'écriture indisponible");
      }
      out.write(bytes);
    }
    ContentValues published = new ContentValues();
    published.put(MediaStore.Downloads.IS_PENDING, 0);
    resolver.update(uri, published, null, null);
    return displayName;
  }

  private String chooseAvailableMediaStoreName(ContentResolver resolver, String baseName) {
    if (!mediaStoreNameExists(resolver, baseName)) {
      return baseName;
    }
    String stem = baseName;
    String ext = "";
    int dot = baseName.lastIndexOf('.');
    if (dot > 0) {
      stem = baseName.substring(0, dot);
      ext = baseName.substring(dot);
    }
    for (int i = 1; i < 1000; i++) {
      String candidate = String.format(Locale.US, "%s (%d)%s", stem, i, ext);
      if (!mediaStoreNameExists(resolver, candidate)) {
        return candidate;
      }
    }
    return baseName.replace(ext, "") + "-" + System.currentTimeMillis() + ext;
  }

  private boolean mediaStoreNameExists(ContentResolver resolver, String displayName) {
    String selection = MediaStore.Downloads.DISPLAY_NAME + "=?";
    String[] args = {displayName};
    try (android.database.Cursor c =
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            new String[] {MediaStore.Downloads._ID},
            selection,
            args,
            null)) {
      return c != null && c.moveToFirst();
    }
  }

  private String saveViaLegacyFile(String baseName, String content) throws IOException {
    File dir =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    if (dir == null) {
      throw new IOException("Dossier Téléchargements indisponible");
    }
    if (!dir.exists() && !dir.mkdirs()) {
      throw new IOException("Impossible de créer le dossier Téléchargements");
    }
    File target = chooseAvailableLegacyFile(dir, baseName);
    try (FileOutputStream out = new FileOutputStream(target)) {
      out.write(content.getBytes(StandardCharsets.UTF_8));
    }
    return target.getName();
  }

  private File chooseAvailableLegacyFile(File dir, String baseName) {
    File candidate = new File(dir, baseName);
    if (!candidate.exists()) {
      return candidate;
    }
    String stem = baseName;
    String ext = "";
    int dot = baseName.lastIndexOf('.');
    if (dot > 0) {
      stem = baseName.substring(0, dot);
      ext = baseName.substring(dot);
    }
    for (int i = 1; i < 1000; i++) {
      candidate = new File(dir, String.format(Locale.US, "%s (%d)%s", stem, i, ext));
      if (!candidate.exists()) {
        return candidate;
      }
    }
    return new File(dir, stem + "-" + System.currentTimeMillis() + ext);
  }
}