package com.lan.filetransfer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import androidx.annotation.RequiresApi;
import com.lan.filetransfer.core.SharedFile;
import com.lan.filetransfer.core.SharedRepository;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.Locale;

/** Copies received files into public Downloads without changing repository ownership. */
@RequiresApi(Build.VERSION_CODES.Q)
final class ReceivedFileExporter {
    static final String DIRECTORY = Environment.DIRECTORY_DOWNLOADS + "/文件传输助手";

    private ReceivedFileExporter() {}

    static void export(ContentResolver resolver, SharedRepository repository, String id) throws IOException {
        try (SharedRepository.Lease lease = repository.lease(id)) {
            SharedFile file = lease.file;
            if (!file.canModify()) throw new IOException("只能导出已接收的文件");
            try (FileInputStream input = new FileInputStream(repository.receivedFile(file))) {
                if (input.getChannel().size() != file.size) throw new IOException("接收文件大小异常");
                ContentValues entry = new ContentValues();
                entry.put(MediaStore.Downloads.DISPLAY_NAME, file.displayName);
                entry.put(MediaStore.Downloads.MIME_TYPE, mimeForName(file.displayName));
                entry.put(MediaStore.Downloads.RELATIVE_PATH, DIRECTORY + "/");
                entry.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, entry);
                if (target == null) throw new IOException("无法在公共下载目录创建文件");
                try {
                    try (OutputStream output = resolver.openOutputStream(target, "w")) {
                        if (output == null) throw new IOException("无法写入公共下载目录");
                        byte[] buffer = new byte[64 * 1024];
                        long remaining = file.size;
                        while (remaining > 0) {
                            checkInterrupted();
                            int count = input.read(buffer, 0, (int) Math.min(remaining, buffer.length));
                            if (count < 0) throw new IOException("接收文件不完整");
                            output.write(buffer, 0, count);
                            remaining -= count;
                        }
                        if (input.read() != -1) throw new IOException("接收文件大小已变化");
                    }
                    checkInterrupted();
                    ContentValues ready = new ContentValues();
                    ready.put(MediaStore.Downloads.IS_PENDING, 0);
                    if (resolver.update(target, ready, null, null) != 1) {
                        throw new IOException("无法发布已导出的文件");
                    }
                } catch (IOException | RuntimeException failure) {
                    // Never publish partial files; remove the pending row on normal failure paths.
                    try {
                        resolver.delete(target, null, null);
                    } catch (RuntimeException cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                    throw failure;
                }
            }
        }
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("导出已中断");
    }

    private static String mimeForName(String name) {
        int dot = name.lastIndexOf('.');
        String mime = dot < 0 ? null : MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return mime == null ? "application/octet-stream" : mime;
    }
}
