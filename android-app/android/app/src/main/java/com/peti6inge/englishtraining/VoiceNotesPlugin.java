package com.peti6inge.englishtraining;

import android.Manifest;
import android.content.Intent;
import android.util.Base64;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginHandle;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import com.peti6inge.englishtraining.voicenotes.ListenService;
import com.peti6inge.englishtraining.voicenotes.ModelDownloader;
import com.peti6inge.englishtraining.voicenotes.RecordingStore;
import com.peti6inge.englishtraining.voicenotes.VoiceNotesBridge;
import com.peti6inge.englishtraining.voicenotes.VoiceNotesExport;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

@CapacitorPlugin(
    name = "VoiceNotes",
    permissions = {
      @Permission(alias = VoiceNotesPlugin.MIC_ALIAS, strings = {Manifest.permission.RECORD_AUDIO})
    })
public class VoiceNotesPlugin extends Plugin {
  static final String MIC_ALIAS = "microphone";

  private ModelDownloader downloader;
  private RecordingStore store;
  private final ModelDownloader.Listener modelListener =
      new ModelDownloader.Listener() {
        @Override
        public void onProgress(ModelDownloader.Progress progress) {
          emitModelsProgress(progress.getPhase(), progress.getPercent(), progress.getMessage());
        }

        @Override
        public void onStatus(ModelDownloader.Status status) {
          emitModelsStatus(
              status.getEnReady(),
              status.getFrReady(),
              status.getDownloading(),
              status.getLastError());
        }
      };

  @Override
  public void load() {
    downloader = new ModelDownloader(getContext());
    downloader.addListener(modelListener);
    store = new RecordingStore(getContext());
    VoiceNotesBridge.INSTANCE.attachPlugin(this);
  }

  @Override
  protected void handleOnDestroy() {
    downloader.removeListener(modelListener);
    VoiceNotesBridge.INSTANCE.attachPlugin(null);
    super.handleOnDestroy();
  }

  public void emitState() {
    notifyListeners("state", buildStatus(), true);
  }

  public void emitPartial(String text) {
    JSObject data = new JSObject();
    data.put("partial", text);
    notifyListeners("partial", data, true);
  }

  public void emitNoteSaved(String id, String transcript) {
    JSObject data = new JSObject();
    data.put("id", id);
    data.put("transcript", transcript);
    notifyListeners("note", data, true);
  }

  public void emitModelsProgress(String phase, int percent, String message) {
    JSObject data = new JSObject();
    data.put("phase", phase);
    data.put("percent", percent);
    data.put("message", message);
    notifyListeners("modelsProgress", data, true);
  }

  public void emitModelsStatus(boolean enReady, boolean frReady, boolean downloading, String error) {
    JSObject data = new JSObject();
    data.put("enReady", enReady);
    data.put("frReady", frReady);
    data.put("downloading", downloading);
    data.put("lastError", error);
    notifyListeners("modelsStatus", data, true);
  }

  private JSObject buildStatus() {
    ModelDownloader.Status models = downloader.status();
    JSObject o = VoiceNotesBridge.INSTANCE.snapshot();
    o.put("modelsEnReady", models.getEnReady());
    o.put("modelsFrReady", models.getFrReady());
    o.put("modelsDownloading", models.getDownloading());
    o.put("modelsError", models.getLastError());
    o.put("recordingCount", store.list().size());
    return o;
  }

  @PluginMethod
  public void getState(PluginCall call) {
    call.resolve(buildStatus());
  }

  @PluginMethod
  public void getStatus(PluginCall call) {
    call.resolve(buildStatus());
  }

  @PluginMethod
  public void getModelsStatus(PluginCall call) {
    ModelDownloader.Status s = downloader.status();
    JSObject ret = new JSObject();
    ret.put("enReady", s.getEnReady());
    ret.put("frReady", s.getFrReady());
    ret.put("downloading", s.getDownloading());
    ret.put("lastError", s.getLastError());
    call.resolve(ret);
  }

  @PluginMethod
  public void ensureModels(PluginCall call) {
    downloader.ensureAll(null);
    call.resolve(buildStatus());
  }

  @PluginMethod
  public void downloadModels(PluginCall call) {
    downloader.ensureAll(null);
    call.resolve(buildStatus());
  }

  @PluginMethod
  public void setMiscEnabled(PluginCall call) {
    boolean enabled = call.getBoolean("enabled", false);
    VoiceNotesBridge.INSTANCE.updateMiscEnabled(enabled);
    call.resolve(buildStatus());
  }

  @PluginMethod
  public void startListening(PluginCall call) {
    if (getPermissionState(MIC_ALIAS) != PermissionState.GRANTED) {
      requestPermissionForAlias(MIC_ALIAS, call, "startListeningAfterPermission");
      return;
    }
    startListeningGranted(call);
  }

  @PermissionCallback
  private void startListeningAfterPermission(PluginCall call) {
    if (getPermissionState(MIC_ALIAS) != PermissionState.GRANTED) {
      call.reject("Micro refusé");
      return;
    }
    startListeningGranted(call);
  }

  private void startListeningGranted(PluginCall call) {
    releaseLearningMic();
    Intent intent = new Intent(getContext(), ListenService.class);
    intent.setAction(ListenService.ACTION_START);
    ContextCompat.startForegroundService(getContext(), intent);
    emitState();
    call.resolve(buildStatus());
  }

  private void releaseLearningMic() {
    PluginHandle handle = getBridge().getPlugin("NativeMic");
    if (handle != null && handle.getInstance() instanceof NativeMicPlugin) {
      ((NativeMicPlugin) handle.getInstance()).releaseForVoiceNotes();
    }
  }

  /**
   * One-shot note capture for the English Learning "take a note" command: records immediately
   * (no FR trigger), saves the note, releases the mic, then resolves with the saved entry.
   */
  @PluginMethod
  public void captureSingleNote(PluginCall call) {
    if (getPermissionState(MIC_ALIAS) != PermissionState.GRANTED) {
      requestPermissionForAlias(MIC_ALIAS, call, "captureSingleNoteAfterPermission");
      return;
    }
    captureSingleNoteGranted(call);
  }

  @PermissionCallback
  private void captureSingleNoteAfterPermission(PluginCall call) {
    if (getPermissionState(MIC_ALIAS) != PermissionState.GRANTED) {
      call.reject("Micro refusé");
      return;
    }
    captureSingleNoteGranted(call);
  }

  private void captureSingleNoteGranted(PluginCall call) {
    if (VoiceNotesBridge.INSTANCE.hasOneShotListener()) {
      call.reject("Une prise de note est déjà en cours");
      return;
    }
    releaseLearningMic();
    String trigger = call.getString("triggerPhrase", ListenService.DEFAULT_ONE_SHOT_TRIGGER);
    VoiceNotesBridge.INSTANCE.setOneShotListener(
        (entry, error) -> {
          if (entry == null) {
            call.reject(error != null ? error : "Note non enregistrée");
            return;
          }
          JSObject ret = entryToJson(entry);
          ret.put("ok", true);
          call.resolve(ret);
        });
    try {
      Intent intent = new Intent(getContext(), ListenService.class);
      intent.setAction(ListenService.ACTION_CAPTURE_ONCE);
      intent.putExtra(ListenService.EXTRA_TRIGGER_PHRASE, trigger);
      ContextCompat.startForegroundService(getContext(), intent);
    } catch (Exception e) {
      VoiceNotesBridge.INSTANCE.clearOneShotListener();
      call.reject(e.getMessage() != null ? e.getMessage() : "Démarrage de l'enregistrement impossible");
    }
  }

  @PluginMethod
  public void stopListening(PluginCall call) {
    Intent intent = new Intent(getContext(), ListenService.class);
    intent.setAction(ListenService.ACTION_STOP);
    getContext().startService(intent);
    emitState();
    call.resolve(buildStatus());
  }

  private JSArray notesToArray() {
    JSArray arr = new JSArray();
    for (RecordingStore.Entry e : store.list()) {
      JSObject row = entryToJson(e);
      arr.put(row);
    }
    return arr;
  }

  private JSObject entryToJson(RecordingStore.Entry e) {
    JSObject row = new JSObject();
    row.put("id", e.getId());
    row.put("createdAtMs", e.getCreatedAtMs());
    row.put("transcript", e.getTranscript());
    row.put("triggerPhrase", e.getTriggerPhrase());
    row.put("durationMs", e.getDurationMs());
    row.put("driveSyncStatus", e.getDriveSyncStatus());
    row.put("wavFile", e.getWavFile().getName());
    row.put("hasTxt", e.getTxtFile().isFile());
    row.put("hasMeta", e.getMetaFile().isFile());
    return row;
  }

  @PluginMethod
  public void listNotes(PluginCall call) {
    JSObject ret = new JSObject();
    ret.put("notes", notesToArray());
    call.resolve(ret);
  }

  @PluginMethod
  public void listRecordings(PluginCall call) {
    JSObject ret = new JSObject();
    ret.put("recordings", notesToArray());
    call.resolve(ret);
  }

  @PluginMethod
  public void getRecordingAudio(PluginCall call) {
    String id = call.getString("id");
    if (id == null || id.isEmpty()) {
      call.reject("id manquant");
      return;
    }
    RecordingStore.Entry e = store.get(id);
    if (e == null) {
      call.reject("note introuvable");
      return;
    }
    byte[] wav;
    try {
      wav = readAllBytes(e.getWavFile());
    } catch (java.io.IOException ex) {
      call.reject("Lecture audio échouée");
      return;
    }
    String b64 = Base64.encodeToString(wav, Base64.NO_WRAP);
    JSObject ret = new JSObject();
    ret.put("id", id);
    ret.put("mimeType", "audio/wav");
    ret.put("base64", b64);
    ret.put(
        "url",
        getBridge().getLocalUrl() + "/_capacitor_file_" + e.getWavFile().getAbsolutePath());
    call.resolve(ret);
  }

  @PluginMethod
  public void deleteNote(PluginCall call) {
    String id = call.getString("id");
    if (id == null || id.isEmpty()) {
      call.reject("id manquant");
      return;
    }
    boolean ok = store.delete(id);
    JSObject ret = new JSObject();
    ret.put("ok", ok);
    call.resolve(ret);
  }

  @PluginMethod
  public void deleteRecording(PluginCall call) {
    deleteNote(call);
  }

  @PluginMethod
  public void exportRecordingToDownloads(PluginCall call) {
    String id = call.getString("id");
    if (id == null || id.isEmpty()) {
      call.reject("id manquant");
      return;
    }
    RecordingStore.Entry e = store.get(id);
    if (e == null) {
      call.reject("note introuvable");
      return;
    }
    getBridge()
        .execute(
            () -> {
              try {
                java.util.List<String> names = VoiceNotesExport.INSTANCE.exportNoteToDownloads(getContext(), e);
                JSArray arr = new JSArray();
                for (String n : names) arr.put(n);
                JSObject ret = new JSObject();
                ret.put("files", arr);
                call.resolve(ret);
              } catch (Exception ex) {
                call.reject(ex.getMessage() != null ? ex.getMessage() : "Export échoué");
              }
            });
  }

  @PluginMethod
  public void shareRecording(PluginCall call) {
    String id = call.getString("id");
    if (id == null || id.isEmpty()) {
      call.reject("id manquant");
      return;
    }
    RecordingStore.Entry e = store.get(id);
    if (e == null) {
      call.reject("note introuvable");
      return;
    }
    getBridge()
        .execute(
            () -> {
              try {
                VoiceNotesExport.INSTANCE.shareNote(getContext(), e);
                call.resolve();
              } catch (Exception ex) {
                call.reject(ex.getMessage() != null ? ex.getMessage() : "Partage échoué");
              }
            });
  }

  @PluginMethod
  public void setRecordingDriveSyncStatus(PluginCall call) {
    String id = call.getString("id");
    String status = call.getString("status", "synced");
    if (id == null || id.isEmpty()) {
      call.reject("id manquant");
      return;
    }
    boolean ok = store.setDriveSyncStatus(id, status);
    JSObject ret = new JSObject();
    ret.put("ok", ok);
    call.resolve(ret);
  }

  @PluginMethod
  public void syncToDriveWebhook(PluginCall call) {
    String id = call.getString("id");
    String webhookUrl = call.getString("webhookUrl");
    String secret = call.getString("secret", "");
    if (id == null || id.isEmpty()) {
      call.reject("id manquant");
      return;
    }
    if (webhookUrl == null || webhookUrl.isEmpty()) {
      call.reject("webhookUrl manquant");
      return;
    }
    RecordingStore.Entry e = store.get(id);
    if (e == null) {
      call.reject("note introuvable");
      return;
    }
    getBridge()
        .execute(
            () -> {
              try {
                JSONObject body = new JSONObject();
                body.put("id", id);
                body.put("secret", secret);
                body.put("transcript", e.getTranscript());
                body.put("triggerPhrase", e.getTriggerPhrase());
                body.put("createdAtMs", e.getCreatedAtMs());
                body.put("durationMs", e.getDurationMs());
                body.put(
                    "wavBase64",
                    Base64.encodeToString(readAllBytes(e.getWavFile()), Base64.NO_WRAP));
                if (e.getTxtFile().isFile()) {
                  body.put("txt", readUtf8(e.getTxtFile()));
                }
                if (e.getMetaFile().isFile()) {
                  body.put("metaJson", readUtf8(e.getMetaFile()));
                }
                postJson(webhookUrl, body.toString());
                store.setDriveSyncStatus(id, "synced");
                JSObject ret = new JSObject();
                ret.put("ok", true);
                ret.put("driveSyncStatus", "synced");
                call.resolve(ret);
              } catch (Exception ex) {
                call.reject(ex.getMessage() != null ? ex.getMessage() : "Sync échouée");
              }
            });
  }

  private static byte[] readAllBytes(java.io.File file) throws java.io.IOException {
    return java.nio.file.Files.readAllBytes(file.toPath());
  }

  private static String readUtf8(java.io.File file) throws java.io.IOException {
    return new String(readAllBytes(file), StandardCharsets.UTF_8);
  }

  private static void postJson(String webhookUrl, String json) throws java.io.IOException {
    HttpURLConnection conn = (HttpURLConnection) new URL(webhookUrl).openConnection();
    conn.setRequestMethod("POST");
    conn.setConnectTimeout(30_000);
    conn.setReadTimeout(120_000);
    conn.setDoOutput(true);
    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
    conn.setFixedLengthStreamingMode(bytes.length);
    try (OutputStream out = conn.getOutputStream()) {
      out.write(bytes);
    }
    int code = conn.getResponseCode();
    if (code < 200 || code >= 300) {
      String err = readStream(conn.getErrorStream());
      if (err.isEmpty()) err = readStream(conn.getInputStream());
      throw new java.io.IOException("HTTP " + code + (err.isEmpty() ? "" : ": " + err));
    }
    conn.disconnect();
  }

  private static String readStream(java.io.InputStream in) {
    if (in == null) return "";
    try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
      StringBuilder sb = new StringBuilder();
      String line;
      while ((line = r.readLine()) != null) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(line);
      }
      return sb.toString();
    } catch (Exception ignored) {
      return "";
    }
  }
}