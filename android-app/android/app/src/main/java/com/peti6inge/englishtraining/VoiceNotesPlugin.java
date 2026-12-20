package com.peti6inge.englishtraining;

import android.Manifest;
import android.content.Intent;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import com.peti6inge.englishtraining.voicenotes.ListenService;
import com.peti6inge.englishtraining.voicenotes.ModelDownloader;
import com.peti6inge.englishtraining.voicenotes.RecordingStore;
import com.peti6inge.englishtraining.voicenotes.VoiceNotesBridge;

@CapacitorPlugin(
    name = "VoiceNotes",
    permissions = {
      @Permission(alias = VoiceNotesPlugin.MIC_ALIAS, strings = {Manifest.permission.RECORD_AUDIO})
    })
public class VoiceNotesPlugin extends Plugin {
  static final String MIC_ALIAS = "microphone";

  private ModelDownloader downloader;
  private RecordingStore store;

  @Override
  public void load() {
    downloader = new ModelDownloader(getContext());
    store = new RecordingStore(getContext());
    VoiceNotesBridge.INSTANCE.attachPlugin(this);
  }

  @Override
  protected void handleOnDestroy() {
    VoiceNotesBridge.INSTANCE.attachPlugin(null);
    super.handleOnDestroy();
  }

  void emitState() {
    notifyListeners("state", VoiceNotesBridge.INSTANCE.snapshot(), true);
  }

  void emitPartial(String text) {
    JSObject data = new JSObject();
    data.put("partial", text);
    notifyListeners("partial", data, true);
  }

  void emitNoteSaved(String id, String transcript) {
    JSObject data = new JSObject();
    data.put("id", id);
    data.put("transcript", transcript);
    notifyListeners("note", data, true);
  }

  void emitModelsProgress(String phase, int percent, String message) {
    JSObject data = new JSObject();
    data.put("phase", phase);
    data.put("percent", percent);
    data.put("message", message);
    notifyListeners("modelsProgress", data, true);
  }

  void emitModelsStatus(boolean enReady, boolean frReady, boolean downloading, String error) {
    JSObject data = new JSObject();
    data.put("enReady", enReady);
    data.put("frReady", frReady);
    data.put("downloading", downloading);
    data.put("lastError", error);
    notifyListeners("modelsStatus", data, true);
  }

  @PluginMethod
  public void getState(PluginCall call) {
    call.resolve(VoiceNotesBridge.INSTANCE.snapshot());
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
    call.resolve();
  }

  @PluginMethod
  public void setMiscEnabled(PluginCall call) {
    boolean enabled = call.getBoolean("enabled", false);
    VoiceNotesBridge.INSTANCE.setMiscEnabled(enabled);
    call.resolve(VoiceNotesBridge.INSTANCE.snapshot());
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
    Intent intent = new Intent(getContext(), ListenService.class);
    intent.setAction(ListenService.ACTION_START);
    ContextCompat.startForegroundService(getContext(), intent);
    emitState();
    call.resolve(VoiceNotesBridge.INSTANCE.snapshot());
  }

  @PluginMethod
  public void stopListening(PluginCall call) {
    Intent intent = new Intent(getContext(), ListenService.class);
    intent.setAction(ListenService.ACTION_STOP);
    getContext().startService(intent);
    emitState();
    call.resolve(VoiceNotesBridge.INSTANCE.snapshot());
  }

  @PluginMethod
  public void listNotes(PluginCall call) {
    JSArray arr = new JSArray();
    for (RecordingStore.Entry e : store.list()) {
      JSObject row = new JSObject();
      row.put("id", e.getId());
      row.put("createdAtMs", e.getCreatedAtMs());
      row.put("transcript", e.getTranscript());
      row.put("triggerPhrase", e.getTriggerPhrase());
      row.put("durationMs", e.getDurationMs());
      arr.put(row);
    }
    JSObject ret = new JSObject();
    ret.put("notes", arr);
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
}