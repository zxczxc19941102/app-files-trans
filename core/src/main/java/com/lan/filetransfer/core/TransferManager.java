package com.lan.filetransfer.core;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.Semaphore;

/** Durable chunk uploads. Acknowledged offsets are fsynced; incomplete chunks are rolled back. */
public final class TransferManager {
  public interface PairedMarker {
    void mark(String sharedId) throws IOException;
  }

  private final PairedMarker pairedMarker;
  public static final long TTL = 7L * 24 * 60 * 60 * 1000, CHUNK_LIMIT = 4L * 1024 * 1024;
  private final File directory;
  private final SharedRepository repository;
  private final Map<String, Task> tasks = new LinkedHashMap<>();
  private final Semaphore slots = new Semaphore(2);
  private String warning = "";
  private int pairedLegacyUploads;
  private boolean pairingTransition;
  private Task lookahead;
  private boolean lookaheadAborted;

  public synchronized String warning() {
    return warning;
  }

  public synchronized void finishPairingTransition() {
    pairingTransition = false;
  }

  /**
   * Pauses resumable paired uploads before a pairing policy change; busy in-flight tasks abort the
   * transition.
   */
  public synchronized int pausePairedUploads() throws IOException {
    if (pairedLegacyUploads > 0)
      throw new ApiException(
          409, "PAIRED_UPLOAD_BUSY", "Paired uploads are active; retry after they finish");
    for (Task task : tasks.values()) {
      if (task.pairedTransfer && !terminal(task) && (busy.contains(task.id) || lookahead == task))
        throw new ApiException(
            409,
            "PAIRED_UPLOAD_BUSY",
            "A paired upload is active; retry the pairing change after it settles");
    }
    pairingTransition = true;
    int paused = 0;
    for (Task task : tasks.values()) {
      if (task.pairedTransfer
          && !terminal(task)
          && !task.state.equals("PAUSED")
          && !task.state.equals("COMMITTING")
          && task.direction.equals("UPLOAD")) {
        task.state = "PAUSED";
        task.error = "Pairing authorization changed; resume after reconnecting";
        task.updated = System.currentTimeMillis();
        save(task);
        paused++;
      }
    }
    return paused;
  }

  private final Set<String> busy = new HashSet<>();

  private static final class Task {
    String direction = "UPLOAD",
        peer = "浏览器",
        id,
        name,
        fingerprint,
        state = "WAITING",
        error = "",
        destination = "",
        sha256 = "";
    long size, offset, inFlight, speed, updated = System.currentTimeMillis();
    boolean pairedTransfer;

    Map<String, Object> json() {
      return TransferServer.map(
          "uploadId",
          id,
          "direction",
          direction,
          "peer",
          peer,
          "speed",
          speed,
          "inFlight",
          inFlight,
          "name",
          name,
          "size",
          size,
          "offset",
          offset,
          "state",
          state,
          "error",
          error,
          "updated",
          updated,
          "fingerprint",
          fingerprint,
          "destination",
          destination,
          "sha256",
          sha256,
          "pairedTransfer",
          pairedTransfer);
    }
  }

  public TransferManager(SharedRepository repository, File directory) throws IOException {
    this(repository, directory, id -> {});
  }

  public TransferManager(SharedRepository repository, File directory, PairedMarker pairedMarker)
      throws IOException {
    this.repository = repository;
    this.directory = directory.getCanonicalFile();
    this.pairedMarker = pairedMarker;
    if (!this.directory.isDirectory() && !this.directory.mkdirs())
      throw new IOException("无法创建任务目录");
    File[] files = this.directory.listFiles((d, n) -> n.endsWith(".json"));
    if (files == null) throw new IOException("无法读取任务目录");
    for (File f : files) {
      try {
        if (f.length() > 32768) throw new IOException("任务记录超限");
        @SuppressWarnings("unchecked")
        Map<String, Object> j =
            (Map<String, Object>)
                Json.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        Task t = new Task();
        t.id = text(j, "uploadId");
        validId(t.id);
        if (!f.getName().equals(t.id + ".json")) throw new IOException("任务ID不匹配");
        t.name = FileNames.clean(text(j, "name"));
        t.fingerprint = text(j, "fingerprint");
        t.size = number(j, "size");
        t.offset = number(j, "offset");
        t.updated = number(j, "updated");
        t.direction = j.get("direction") instanceof String ? (String) j.get("direction") : "UPLOAD";
        t.peer = j.get("peer") instanceof String ? (String) j.get("peer") : "浏览器";
        t.state = text(j, "state");
        t.destination = text(j, "destination");
        t.sha256 = text(j, "sha256");
        t.pairedTransfer = Boolean.TRUE.equals(j.get("pairedTransfer"));
        if (t.offset > t.size) throw new IOException("任务偏移错误");
        tasks.put(t.id, t);
        if (t.direction.equals("DOWNLOAD")) {
          if (!terminal(t)) {
            t.state = "FAILED";
            t.error = "下载中断，请在浏览器使用Range继续";
            save(t);
          }
        } else if (t.state.equals("COMMITTING")) {
          finishPublish(t);
        } else if (t.state.equals("CANCELLED")) {
          Files.deleteIfExists(part(t).toPath());
        } else if (!terminal(t)) {
          File part = part(t);
          if (!part.exists() || part.length() < t.offset) {
            t.state = "FAILED";
            t.error = "临时文件缺失或损坏，请取消后重新上传";
          } else {
            try (RandomAccessFile out = new RandomAccessFile(part, "rw")) {
              out.setLength(t.offset);
            }
            t.state = "PAUSED";
            t.error = "服务已恢复，可继续上传";
          }
          save(t);
        }
      } catch (IOException | RuntimeException e) {
        warning = "部分任务记录恢复失败，已保留原数据，请检查存储";
      }
    }
    cleanup(System.currentTimeMillis());
  }

  private static boolean terminal(Task t) {
    return t.state.equals("COMPLETED") || t.state.equals("CANCELLED");
  }

  private static String text(Map<String, Object> j, String key) throws ApiException {
    Object v = j.get(key);
    if (!(v instanceof String)) throw new ApiException(400, "INVALID_PARAMETER", "缺少字符串参数：" + key);
    return (String) v;
  }

  public static long number(Map<String, Object> j, String key) throws ApiException {
    Object v = j.get(key);
    if (!(v instanceof Number)) throw new ApiException(400, "INVALID_PARAMETER", "缺少整数参数：" + key);
    Number n = (Number) v;
    long l = n.longValue();
    if (l < 0 || n.doubleValue() != (double) l)
      throw new ApiException(400, "INVALID_PARAMETER", "整数参数无效：" + key);
    return l;
  }

  private static void validId(String id) throws ApiException {
    if (id == null || !id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
      throw new ApiException(400, "INVALID_ID", "任务ID无效");
  }

  private File part(Task t) throws IOException {
    return FileNames.confined(repository.root(), ".resume-" + t.id + ".part");
  }

  private void save(Task t) throws IOException {
    byte[] data = Json.stringify(t.json()).getBytes(StandardCharsets.UTF_8);
    File tmp = new File(directory, t.id + ".new");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(data);
      out.getFD().sync();
    }
    AtomicFiles.move(tmp, new File(directory, t.id + ".json"));
  }

  private Task task(String id) throws ApiException {
    validId(id);
    Task t = tasks.get(id);
    if (t == null) throw new ApiException(404, "TASK_NOT_FOUND", "任务不存在或已过期");
    return t;
  }

  public synchronized Map<String, Object> create(Map<String, Object> body) throws IOException {
    String id = text(body, "uploadId");
    validId(id);
    String name = FileNames.clean(text(body, "name"));
    long size = number(body, "size");
    String fingerprint = text(body, "fingerprint");
    boolean paired = Boolean.TRUE.equals(body.get("_pairedTransfer"));
    if (paired && pairingTransition)
      throw new ApiException(
          409, "PAIRING_TRANSITION", "Pairing policy is changing; retry the upload shortly");
    if (fingerprint.length() > 256) throw new ApiException(400, "INVALID_PARAMETER", "文件指纹过长");
    Task existing = tasks.get(id);
    if (existing != null) {
      if (!existing.name.equals(name)
          || existing.size != size
          || !existing.fingerprint.equals(fingerprint))
        throw new ApiException(409, "UPLOAD_ID_CONFLICT", "任务ID与文件不匹配");
      return existing.json();
    }
    if (new File(directory, id + ".json").exists())
      throw new ApiException(409, "TASK_CORRUPTED", "该任务元数据损坏，原记录已保留，请使用新任务ID");
    long now = System.currentTimeMillis();
    if (now >= nextCleanup || tasks.size() >= 2000) cleanup(now);
    if (tasks.size() >= 2000) throw new ApiException(429, "TASK_LIMIT", "任务过多，请稍后重试");
    if (size > repository.root().getUsableSpace() - 1048576)
      throw new ApiException(507, "NO_SPACE", "手机空间不足");
    Task t = new Task();
    t.id = id;
    t.name = name;
    t.size = size;
    t.fingerprint = fingerprint;
    t.peer = safePeer(body.get("deviceName"));
    t.pairedTransfer = paired;
    if (!part(t).createNewFile()) throw new ApiException(409, "ORPHAN_PART", "存在孤立临时文件，请使用新任务ID");
    try {
      save(t);
      tasks.put(id, t);
    } catch (IOException e) {
      Files.deleteIfExists(part(t).toPath());
      throw e;
    }
    return t.json();
  }

  public synchronized Map<String, Object> get(String id) throws ApiException {
    return task(id).json();
  }

  public synchronized List<Map<String, Object>> list() {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Task t : tasks.values()) out.add(t.json());
    return out;
  }

  public synchronized int active() {
    return busy.size();
  }

  public synchronized boolean reserveLegacyUpload(boolean paired) {
    if (paired && pairingTransition) return false;
    if (!slots.tryAcquire()) return false;
    if (paired) pairedLegacyUploads++;
    return true;
  }

  public synchronized boolean reserveLegacyUpload() {
    return reserveLegacyUpload(false);
  }

  public synchronized void releaseLegacyUpload(boolean paired) {
    if (paired && pairedLegacyUploads > 0) pairedLegacyUploads--;
    slots.release();
  }

  public synchronized void releaseLegacyUpload() {
    releaseLegacyUpload(false);
  }

  private FileChannel openPartForAppend(Task task) throws IOException {
    // Never recreate a vanished part or extend a truncated acknowledged prefix.
    try {
      return FileChannel.open(part(task).toPath(), StandardOpenOption.WRITE);
    } catch (NoSuchFileException e) {
      throw damagedPart();
    }
  }

  private static ApiException damagedPart() {
    return new ApiException(409, "PART_DAMAGED", "临时文件缺失或损坏，请取消任务后重新上传");
  }

  // Receive at most one adjacent block ahead of the durable offset, even if it arrives first.
  public Map<String, Object> appendAhead(String id, long offset, long length, InputStream in)
      throws IOException {
    boolean ahead;
    synchronized (this) {
      Task t = task(id);
      ahead = t.offset != offset;
      if (ahead) {
        if (offset - t.offset != CHUNK_LIMIT
            || offset < 0
            || offset > t.size
            || length < 1
            || length > CHUNK_LIMIT
            || length > t.size - offset
            || !t.direction.equals("UPLOAD")
            || terminal(t)
            || pairingTransition) throw new ApiException(409, "OFFSET_MISMATCH", "预读分块与确认位置不符");
        if (lookahead != null || !slots.tryAcquire())
          throw new ApiException(429, "UPLOAD_BUSY", "并行通道忙，请稍后重试");
        lookahead = t;
        lookaheadAborted = false;
      }
    }
    if (!ahead) return append(id, offset, length, in);
    try {
      byte[] data = new byte[(int) length];
      new DataInputStream(in).readFully(data);
      synchronized (this) {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!lookaheadAborted && (lookahead.offset < offset || busy.contains(id))) {
          long left = deadline - System.nanoTime();
          if (left <= 0) throw new ApiException(409, "OFFSET_MISMATCH", "前一块未确认，请续传");
          try {
            wait(Math.max(1, left / 1_000_000));
          } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("服务停止");
          }
        }
        if (lookaheadAborted) throw new ApiException(409, "OFFSET_MISMATCH", "前一块已中断");
      }
      return appendBlock(id, offset, length, new ByteArrayInputStream(data), true);
    } finally {
      synchronized (this) {
        lookahead = null;
        slots.release();
      }
    }
  }

  public Map<String, Object> append(String id, long offset, long length, InputStream in)
      throws IOException {
    return appendBlock(id, offset, length, in, false);
  }

  private Map<String, Object> appendBlock(
      String id, long offset, long length, InputStream in, boolean reserved) throws IOException {
    Task t;
    synchronized (this) {
      t = task(id);
      if (reserved && (lookahead != t || lookaheadAborted))
        throw new ApiException(409, "OFFSET_MISMATCH", "预读已取消");
      if (t.pairedTransfer && pairingTransition)
        throw new ApiException(409, "PAIRING_TRANSITION", "授权正在切换，请重新连接");
      if (!t.direction.equals("UPLOAD")) throw new ApiException(409, "NOT_UPLOAD", "不是上传任务");
      if (terminal(t) || t.state.equals("COMMITTING"))
        throw new ApiException(409, "TASK_CLOSED", "任务已结束");
      if (offset != t.offset) throw new ApiException(409, "OFFSET_MISMATCH", "偏移不一致，请查询已确认偏移");
      if (length <= 0 || length > CHUNK_LIMIT || length > t.size - t.offset)
        throw new ApiException(400, "INVALID_CHUNK", "分块长度无效（最大4MiB）");
      if (busy.contains(id) || (!reserved && !slots.tryAcquire()))
        throw new ApiException(429, "UPLOAD_BUSY", "最多同时处理两个文件，请稍后重试");
      busy.add(id);
      t.state = "UPLOADING";
      t.error = "";
    }
    long old = offset, start = System.nanoTime(), read = 0;
    try (FileChannel out = openPartForAppend(t)) {
      if (out.size() < old) throw damagedPart();
      if (length > repository.root().getUsableSpace() - 262144)
        throw new ApiException(507, "NO_SPACE", "手机存储空间不足");
      if (out.size() > old) out.truncate(old);
      out.position(old);
      ByteBuffer buffer = ByteBuffer.allocate(65536);
      while (read < length) {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("服务停止");
        int n = in.read(buffer.array(), 0, (int) Math.min(buffer.capacity(), length - read));
        if (n < 0) throw new EOFException("连接中断，当前分块未确认");
        if (n == 0) continue;
        buffer.clear();
        buffer.limit(n);
        while (buffer.hasRemaining()) out.write(buffer);
        read += n;
        synchronized (this) {
          t.inFlight = read;
          t.speed = (long) (read / Math.max(.001, (System.nanoTime() - start) / 1e9));
        }
      }
      out.force(true);
      synchronized (this) {
        t.offset = old + length;
        t.inFlight = 0;
        t.speed = 0;
        t.updated = System.currentTimeMillis();
        t.state = "PAUSED";
        try {
          save(t);
        } catch (IOException e) {
          t.offset = old;
          throw e;
        }
        return t.json();
      }
    } catch (IOException e) {
      // truncate only removes unconfirmed data, even when the original file became shorter.
      try (FileChannel out = FileChannel.open(part(t).toPath(), StandardOpenOption.WRITE)) {
        out.truncate(old);
      } catch (IOException rollback) {
        e.addSuppressed(rollback);
      }
      synchronized (this) {
        t.offset = old;
        t.state = "FAILED";
        t.error = e instanceof ApiException ? e.getMessage() : "连接或存储异常；可从已确认偏移重试";
        try {
          save(t);
        } catch (IOException save) {
          e.addSuppressed(save);
        }
      }
      throw e;
    } finally {
      synchronized (this) {
        t.inFlight = 0;
        t.speed = 0;
        busy.remove(id);
        if (!reserved) slots.release();
        if (lookahead == t) {
          if (t.offset == old) lookaheadAborted = true;
          notifyAll();
        }
      }
    }
  }

  public Map<String, Object> action(String id, String action, Map<String, Object> body)
      throws IOException {
    Task t;
    synchronized (this) {
      t = task(id);
      if (t.pairedTransfer && pairingTransition)
        throw new ApiException(409, "PAIRING_TRANSITION", "授权正在切换，请重新连接");
      if (!t.direction.equals("UPLOAD")) throw new ApiException(409, "NOT_UPLOAD", "下载请在浏览器操作");
      if (busy.contains(id)) throw new ApiException(409, "TASK_BUSY", "当前分块或校验正在进行，请稍后重试");
      if (lookahead == t && (action.equals("pause") || action.equals("cancel"))) {
        lookaheadAborted = true;
        notifyAll();
      }
      if (action.equals("complete")) {
        if (t.state.equals("COMPLETED")) return t.json();
        if (t.state.equals("CANCELLED")) throw new ApiException(409, "TASK_CLOSED", "任务已结束");
        if (t.state.equals("COMMITTING")) {
          finishPublish(t);
          return t.json();
        }
        if (t.offset != t.size || !part(t).isFile() || part(t).length() != t.size)
          throw new ApiException(409, "UPLOAD_INCOMPLETE", "文件尚未完整接收");
        if (!slots.tryAcquire()) throw new ApiException(429, "UPLOAD_BUSY", "最多同时处理两个文件，请稍后重试");
        busy.add(id);
        t.state = "VERIFYING";
      } else {
        if (t.state.equals("COMMITTING"))
          throw new ApiException(409, "COMMIT_IN_PROGRESS", "发布确认尚未持久化，请重试完成操作");
        if (terminal(t)) {
          if (t.state.equals("CANCELLED")) Files.deleteIfExists(part(t).toPath());
          return t.json();
        }
        if (action.equals("cancel")) {
          t.state = "CANCELLED";
          t.error = "用户已取消";
          save(t);
          Files.deleteIfExists(part(t).toPath());
        } else if (action.equals("pause")) {
          t.state = "PAUSED";
          t.error = "";
          t.updated = System.currentTimeMillis();
          save(t);
        } else throw new ApiException(404, "NOT_FOUND", "任务操作不存在");
        return t.json();
      }
    }
    try {
      String digest = digest(part(t));
      Object expected = body.get("sha256");
      if (expected != null
          && (!(expected instanceof String) || !digest.equalsIgnoreCase((String) expected)))
        throw new ApiException(422, "HASH_MISMATCH", "SHA-256校验失败，请重新上传");
      synchronized (this) {
        synchronized (repository) {
          t.sha256 = digest;
          t.destination = repository.reserveName(t.name);
          t.state = "COMMITTING";
          save(t);
          finishPublish(t);
        }
        return t.json();
      }
    } catch (IOException e) {
      synchronized (this) {
        if (!t.state.equals("COMMITTING")) {
          t.state = "FAILED";
          t.error = e.getMessage();
          save(t);
        }
      }
      throw e;
    } finally {
      synchronized (this) {
        t.inFlight = 0;
        t.speed = 0;
        busy.remove(id);
        slots.release();
      }
    }
  }

  private void finishPublish(Task t) throws IOException {
    if (t.pairedTransfer) pairedMarker.mark(t.id);
    repository.publish(t.id, part(t), t.destination, t.size);
    t.state = "COMPLETED";
    t.error = "";
    t.updated = System.currentTimeMillis();
    try {
      save(t);
    } catch (IOException e) {
      t.state = "COMMITTING";
      t.error = "文件已完整发布，任务确认保存失败，请重试完成操作";
      throw e;
    }
  }

  private long nextCleanup;

  public synchronized void cleanup(long now) throws IOException {
    for (Iterator<Task> it = tasks.values().iterator(); it.hasNext(); ) {
      Task t = it.next();
      if (lookahead != t
          && !busy.contains(t.id)
          && !t.state.equals("COMMITTING")
          && now - t.updated > TTL) {
        Files.deleteIfExists(part(t).toPath());
        Files.deleteIfExists(new File(directory, t.id + ".json").toPath());
        it.remove();
      }
    }
    nextCleanup = now + 15000;
    File[] orphan =
        repository.root().listFiles((d, n) -> n.matches("\\.resume-[0-9a-f-]{36}\\.part"));
    if (orphan != null)
      for (File f : orphan)
        if (!tasks.containsKey(f.getName().substring(8, 44))
            && !new File(directory, f.getName().substring(8, 44) + ".json").exists()
            && now - f.lastModified() > TTL) Files.deleteIfExists(f.toPath());
  }

  private static String safePeer(Object value) {
    String peer = value instanceof String ? (String) value : "浏览器";
    String clean = peer.replaceAll("\\p{Cntrl}", "");
    return clean.substring(0, Math.min(80, clean.length()));
  }

  public synchronized String beginDownload(SharedFile file, long start, long length, String peer)
      throws IOException {
    return beginDownload(file, start, length, peer, false);
  }

  public synchronized String beginDownload(
      SharedFile file, long start, long length, String peer, boolean paired) throws IOException {
    if (tasks.size() >= 2000)
      return null; // Transfer must remain possible even when diagnostic history is full.
    Task t = new Task();
    t.id = SharedFile.newId();
    t.name = file.displayName;
    t.size = Math.max(start + length, file.size);
    t.offset = start;
    t.fingerprint = file.id;
    t.direction = "DOWNLOAD";
    t.pairedTransfer = paired;
    t.peer = safePeer(peer);
    t.state = "DOWNLOADING";
    save(t);
    tasks.put(t.id, t);
    busy.add(t.id);
    return t.id;
  }

  public synchronized void downloadProgress(String id, long bytes, long speed) {
    Task t = tasks.get(id);
    if (t != null) {
      t.inFlight = bytes;
      t.speed = speed;
    }
  }

  public synchronized void endDownload(String id, long actual, boolean complete)
      throws IOException {
    if (id == null) return;
    Task t = task(id);
    t.offset += actual;
    t.inFlight = 0;
    t.speed = 0;
    t.state = complete ? "COMPLETED" : "FAILED";
    t.error = complete ? "" : "连接中断，请在浏览器使用Range继续";
    t.updated = System.currentTimeMillis();
    busy.remove(id);
    save(t);
  }

  public static String digest(File file) throws IOException {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      try (InputStream in = new FileInputStream(file)) {
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) != -1) {
          if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("校验中止");
          md.update(b, 0, n);
        }
      }
      StringBuilder out = new StringBuilder();
      for (byte b : md.digest()) out.append(String.format(Locale.ROOT, "%02x", b & 255));
      return out.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
  }
}
