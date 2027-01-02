package com.lan.filetransfer;

import android.content.SharedPreferences;
import com.lan.filetransfer.core.*;
import java.io.*;
import java.util.*;

/** Read storage and provider metadata on the IO executor, never in the adapter. */
final class FilePanelSnapshot {
  final Map<String, Boolean> available = new HashMap<>();
  final Set<String> paired = new HashSet<>();
  final List<SharedFile> files;
  final String authRevision, storage, path, notice;
  final boolean success;

  static FilePanelSnapshot read(AppState app, SharedPreferences settings) throws IOException {
    return new FilePanelSnapshot(app, settings);
  }

  private FilePanelSnapshot(AppState app, SharedPreferences prefs) throws IOException {
    authRevision = app.authorization().revision();
    files = app.visibleFiles();
    for (SharedFile file : files) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      available.put(file.id, app.available(file));
      if (app.pairedTransfer(file)) paired.add(file.id);
    }
    File root = app.repository().root();
    path = root.getAbsolutePath();
    String warning = app.repository().warning() + app.transfers().warning();
    storage =
        files.size()
            + " 个文件   ·   可用 "
            + FileNames.size(root.getUsableSpace())
            + "   ·   查看接收目录"
            + (warning.isEmpty() ? "" : " · " + warning);
    long age = System.currentTimeMillis() - prefs.getLong("auto_export_notice_time", 0);
    notice =
        age >= 0 && age < 7L * 24 * 60 * 60 * 1000 ? prefs.getString("auto_export_notice", "") : "";
    success = prefs.getBoolean("auto_export_notice_success", false);
  }
}
