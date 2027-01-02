package com.lan.filetransfer.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Real bounded HTTP/1.1 server. Bodies and ZIP entries stream through 64 KiB buffers. */
public final class TransferServer implements AutoCloseable {
  public static final int PORT = 12123;

  public interface Access {
    SharedRepository repository();

    InputStream open(SharedFile file) throws IOException;

    long length(SharedFile file) throws IOException;

    boolean available(SharedFile file);

    InputStream asset(String name) throws IOException;

    Map<String, Object> status();

    default String installId() {
      return "";
    }

    default void activityChanged() {}

    default void fileReceived(SharedFile file) {}

    default void fileReceived(SharedFile file, boolean pairedTransfer) throws IOException {
      fileReceived(file);
    }

    default void markPairedFile(String id) throws IOException {}

    default boolean discoveryRunning() {
      return false;
    }

    default boolean pairedTransfer(SharedFile file) {
      return false;
    }

    default TransferManager transfers() {
      return null;
    }

    default AccessControl authorization() {
      return null;
    }

    default List<Map<String, Object>> devices() {
      return Collections.emptyList();
    }

    default InputStream openAt(SharedFile file, long offset) throws IOException {
      if (file.canModify()) {
        FileInputStream in = new FileInputStream(repository().receivedFile(file));
        try {
          in.getChannel().position(offset);
          return in;
        } catch (IOException e) {
          in.close();
          throw e;
        }
      }
      InputStream in = open(file);
      try {
        skipFully(in, offset);
        return in;
      } catch (IOException e) {
        in.close();
        throw e;
      }
    }
  }

  private final Access access;

  public int activeConnections() {
    return clients.size();
  }

  private final Semaphore uploads = new Semaphore(2), zips = new Semaphore(1);
  private final Set<Client> clients = ConcurrentHashMap.newKeySet();
  private final Map<String, ZipTicket> tickets = new ConcurrentHashMap<>();
  private volatile ServerSocket listener;
  private Thread acceptThread;
  private ThreadPoolExecutor workers;
  private ScheduledExecutorService watchdog;
  private final String installId;
  private volatile DestinationPolicy destinations;
  private volatile long lastLoopbackRequestAt, lastRndisRequestAt;

  public long lastLoopbackRequestAt() {
    return lastLoopbackRequestAt;
  }

  public long lastRndisRequestAt() {
    return lastRndisRequestAt;
  }

  public void destinations(DestinationPolicy policy) {
    destinations = Objects.requireNonNull(policy);
  }

  public TransferServer(Access access) {
    this(access, DestinationPolicy.local());
  }

  public TransferServer(Access access, DestinationPolicy policy) {
    this.access = access;
    destinations(policy);
    String id = access.installId();
    installId = id.isEmpty() ? UUID.randomUUID().toString() : id;
  }

  public synchronized boolean isRunning() {
    return listener != null && !listener.isClosed();
  }

  public synchronized void start() throws IOException {
    if (isRunning()) return;
    ServerSocket socket = new ServerSocket();
    socket.setReuseAddress(true);
    try {
      socket.bind(new InetSocketAddress("0.0.0.0", PORT), 24);
    } catch (IOException e) {
      socket.close();
      throw new ApiException(409, "PORT_IN_USE", "端口12123已被占用，服务未启动；不会切换端口");
    }
    workers =
        new ThreadPoolExecutor(
            6,
            6,
            30,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12),
            r -> {
              Thread t = new Thread(r, "lan-http-worker");
              t.setDaemon(true);
              return t;
            });
    workers.allowCoreThreadTimeOut(true);
    listener = socket;
    ThreadPoolExecutor pool = workers;
    acceptThread = new Thread(() -> accept(socket, pool), "lan-http-accept");
    acceptThread.setDaemon(true);
    acceptThread.start();
    watchdog =
        Executors.newSingleThreadScheduledExecutor(
            r -> {
              Thread t = new Thread(r, "lan-http-timeouts");
              t.setDaemon(true);
              return t;
            });
    watchdog.scheduleWithFixedDelay(
        () -> {
          long now = System.currentTimeMillis();
          for (Client c : clients) if (now - c.progress > 90000) c.close();
        },
        15,
        15,
        TimeUnit.SECONDS);
  }

  private void accept(ServerSocket listener, ThreadPoolExecutor pool) {
    while (!listener.isClosed()) {
      Socket socket = null;
      try {
        socket = listener.accept();
        if (!destinations.allows(socket.getLocalAddress())) continue;
        socket.setSoTimeout(30000);
        socket.setTcpNoDelay(true);
        Client client = new Client(socket);
        clients.add(client);
        if (listener.isClosed()) {
          clients.remove(client);
          continue;
        }
        try {
          pool.execute(() -> handle(client));
          socket = null; // Worker owns this connection.
        } catch (RejectedExecutionException busy) {
          clients.remove(client);
          if (!listener.isClosed()) error(client, 503, "SERVER_BUSY", "当前连接过多，请稍后重试");
        }
      } catch (IOException ex) {
        if (socket == null && !listener.isClosed()) {
          try {
            Thread.sleep(100);
          } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            return;
          }
        }
      } finally {
        if (socket != null)
          try {
            socket.close();
          } catch (IOException ignored) {
          }
      }
    }
  }

  private void handle(Client client) {
    try {
      Request request = parse(client);
      if (request.method.equals("OPTIONS"))
        throw new ApiException(405, "METHOD_NOT_ALLOWED", "不允许跨域请求");
      InetAddress local = client.socket.getLocalAddress();
      if (!destinations.allows(local)) return;
      validateOrigin(request, local.isLoopbackAddress());
      if (local.isLoopbackAddress()) lastLoopbackRequestAt = System.currentTimeMillis();
      else if (destinations.isRndis(local)) lastRndisRequestAt = System.currentTimeMillis();
      access.activityChanged();
      route(client, request);
    } catch (ApiException e) {
      if (!client.committed)
        try {
          error(client, e.status, e.code, e.getMessage());
        } catch (IOException ignored) {
          /* peer closed */
        }
    } catch (SocketTimeoutException e) {
      if (!client.committed)
        try {
          error(client, 408, "TIMEOUT", "请求超时，请重试");
        } catch (IOException ignored) {
          /* peer closed */
        }
    } catch (IOException | RuntimeException e) {
      java.util.logging.Logger.getLogger(TransferServer.class.getName())
          .log(java.util.logging.Level.WARNING, "HTTP request failed", e);
      if (!client.committed)
        try {
          error(client, 500, "IO_ERROR", "文件操作失败：请检查文件授权、存储空间和连接");
        } catch (IOException ignored) {
          /* peer closed */
        }
    } finally {
      client.close();
      clients.remove(client);
      access.activityChanged();
    }
  }

  private void route(Client c, Request r) throws IOException {
    SharedRepository repo = access.repository();
    AccessControl auth = access.authorization();
    if (r.path.equals("/api/auth") && r.method.equals("POST")) {
      if (auth == null || !auth.enabled())
        throw new ApiException(409, "AUTH_DISABLED", "手机未启用访问授权");
      Object token = body(c, r).get("token");
      if (!(token instanceof String)) throw new ApiException(400, "TOKEN_REQUIRED", "请输入配对码");
      c.extra.put(
          "Set-Cookie", auth.pair((String) token, c.socket.getInetAddress().getHostAddress()));
      json(c, 200, map("success", true));
      return;
    }
    if (r.path.equals("/api/health")) {
      Map<String, Object> health;
      synchronized (auth == null ? this : auth) {
        health =
            map(
                "success",
                true,
                "port",
                PORT,
                "installId",
                installId,
                "authRequired",
                auth != null && auth.enabled(),
                "authRevision",
                auth == null ? "none" : auth.revision());
      }
      json(c, 200, health);
      return;
    }
    if (r.path.startsWith("/api/") && auth != null)
      synchronized (auth) {
        c.authRevision = auth.revision();
        c.paired = auth.enabled();
        String pageRevision = r.headers.get("x-lan-auth-revision");
        if (pageRevision != null && !pageRevision.equals(c.authRevision))
          throw new ApiException(401, "AUTH_CHANGED", "手机授权已变更，请刷新页面重新连接");
        if (!auth.allowed(r.headers.get("authorization"), r.headers.get("cookie")))
          throw new ApiException(401, "AUTH_REQUIRED", "请使用手机上的配对码授权");
      }
    if (r.path.equals("/api/devices") && r.method.equals("GET")) {
      json(
          c,
          200,
          map("success", true, "enabled", access.discoveryRunning(), "devices", access.devices()));
      return;
    }
    TransferManager tm = access.transfers();
    if (tm != null
        && (r.path.equals("/api/transfers")
            || r.path.matches("/api/transfers/[^/]+(/(chunk|pause|cancel|complete))?"))) {
      routeTransfer(c, r, tm, repo);
    } else if (r.method.equals("GET") || r.method.equals("HEAD")) {
      routeRead(c, r, repo);
    } else if (r.method.equals("POST")) {
      routeMutation(c, r, repo, tm);
    } else throw new ApiException(405, "METHOD_NOT_ALLOWED", "请使用正确的HTTP方法");
  }

  private void routeTransfer(Client c, Request r, TransferManager tm, SharedRepository repo)
      throws IOException {
    if (r.path.equals("/api/transfers")) {
      if (r.method.equals("GET")) {
        json(c, 200, map("success", true, "tasks", visibleTasks(c, tm), "active", tm.active()));
        return;
      }
      if (r.method.equals("POST")) {
        Map<String, Object> request = body(c, r);
        checkAuthorization(c);
        Object existingId = request.get("uploadId");
        if (existingId instanceof String && !c.paired)
          try {
            checkTaskVisibility(c, tm.get((String) existingId));
          } catch (ApiException e) {
            if (e.status != 404 || e.code.equals("PRIVATE_TASK")) throw e;
          }
        request.put("_pairedTransfer", c.paired);
        json(c, 201, map("success", true, "task", tm.create(request)));
        return;
      }
      throw new ApiException(405, "METHOD_NOT_ALLOWED", "接口方法不允许");
    }
    String[] p = r.path.split("/");
    String id = p[3];
    checkTaskVisibility(c, tm.get(id));
    if (r.method.equals("GET") && p.length == 4) {
      json(c, 200, map("success", true, "task", tm.get(id)));
      return;
    }
    if (r.method.equals("POST") && p.length == 5) {
      Map<String, Object> task;
      if (p[4].equals("chunk")) {
        long offset;
        try {
          String value = r.query.get("offset");
          if (value == null || !value.matches("[0-9]+")) throw new NumberFormatException();
          offset = Long.parseLong(value);
        } catch (NumberFormatException e) {
          throw new ApiException(400, "INVALID_OFFSET", "缺少有效偏移量");
        }
        checkAuthorization(c);
        continueRequest(c, r);
        task = "1".equals(r.query.get("ahead"))
            ? tm.appendAhead(id, offset, r.length, c.in)
            : tm.append(id, offset, r.length, c.in);
      } else {
        Map<String, Object> input = body(c, r);
        checkAuthorization(c);
        task = tm.action(id, p[4], input);
      }
      if (p[4].equals("complete") && "COMPLETED".equals(task.get("state")))
        try {
          access.fileReceived(repo.get(id), Boolean.TRUE.equals(task.get("pairedTransfer")));
        } catch (ApiException e) {
          if (e.status != 404) throw e;
        }
      json(c, 200, map("success", true, "task", task));
      return;
    }
    throw new ApiException(405, "METHOD_NOT_ALLOWED", "接口方法不允许");
  }

  private void routeRead(Client c, Request r, SharedRepository repo) throws IOException {
    if (r.path.equals("/api/status")) {
      Map<String, Object> status = new LinkedHashMap<>(access.status());
      status.put("success", true);
      status.put("port", PORT);
      status.put("revision", repo.revision());
      status.put("warning", repo.warning());
      json(c, 200, status);
      return;
    }
    if (r.path.equals("/api/files")) {
      long revision = repo.revision();
      if (String.valueOf(revision).equals(r.query.get("revision"))) {
        json(c, 200, map("success", true, "unchanged", true, "revision", revision));
        return;
      }
      List<Map<String, Object>> list = new ArrayList<>();
      for (SharedFile f : repo.list()) {
        boolean paired = access.pairedTransfer(f);
        if (paired && !c.paired) continue;
        Map<String, Object> item = f.json(access.available(f));
        item.put("pairedTransfer", paired);
        list.add(item);
      }
      checkAuthorization(c);
      json(
          c,
          200,
          map("success", true, "files", list, "revision", revision, "warning", repo.warning()));
      return;
    }
    if (r.path.matches("/api/files/[^/]+/download")) {
      String id = r.path.split("/")[3];
      download(c, r, id);
      return;
    }
    if (r.path.matches("/api/zip/[0-9a-f-]{36}/download")) {
      ZipTicket ticket = tickets.remove(r.path.split("/")[3]);
      if (ticket == null
          || !Objects.equals(ticket.authRevision, c.authRevision)
          || System.currentTimeMillis() - ticket.created > 60000)
        throw new ApiException(410, "TICKET_EXPIRED", "ZIP下载链接已失效，请重新选择");
      zip(c, ticket.body);
      return;
    }
    if (r.path.matches("/api/files/[^/]+/(rename|delete|unshare)"))
      throw new ApiException(405, "METHOD_NOT_ALLOWED", "修改操作必须使用POST");
    serveAsset(c, r);
  }

  private void serveAsset(Client c, Request r) throws IOException {
    String asset;
    switch (r.path) {
      case "/":
        asset = "index.html";
        break;
      case "/app.css":
        asset = "app.css";
        break;
      case "/app.js":
        asset = "app.js";
        break;
      default:
        throw new ApiException(404, "NOT_FOUND", "请求地址不存在");
    }
    try (InputStream in = access.asset(asset)) {
      // Only bundled small static assets are buffered; file transfer streams never are.
      ByteArrayOutputStream b = new ByteArrayOutputStream();
      byte[] chunk = new byte[4096];
      int n;
      while ((n = in.read(chunk)) != -1) {
        if (b.size() + n > 512000) throw new IOException("静态资源过大");
        b.write(chunk, 0, n);
      }
      byte[] body = b.toByteArray();
      String mime =
          asset.endsWith(".js")
              ? "application/javascript; charset=utf-8"
              : asset.endsWith(".css") ? "text/css; charset=utf-8" : "text/html; charset=utf-8";
      headers(c, 200, mime, body.length, new LinkedHashMap<>());
      if (!r.method.equals("HEAD")) c.out.write(body);
      c.out.flush();
      return;
    }
  }

  private void routeMutation(Client c, Request r, SharedRepository repo, TransferManager tm)
      throws IOException {
    if (r.path.equals("/api/upload")) {
      if (!uploads.tryAcquire()) throw new ApiException(429, "UPLOAD_BUSY", "最多同时上传两个文件，请稍后重试");
      boolean paired = c.paired;
      if (tm != null && !tm.reserveLegacyUpload(paired)) {
        uploads.release();
        throw new ApiException(429, "UPLOAD_BUSY", "Upload concurrency limit reached");
      }
      try {
        String name = r.query.get("name");
        if (name == null || name.isBlank())
          throw new ApiException(400, "NAME_REQUIRED", "Missing upload file name");
        try (SharedRepository.Upload upload =
            repo.beginUpload(
                name,
                r.length,
                id -> {
                  checkAuthorization(c);
                  if (paired) access.markPairedFile(id);
                })) {
          continueRequest(c, r);
          SharedFile file = upload.receive(c.in);
          access.fileReceived(file, paired);
          Map<String, Object> item = file.json(true);
          item.put("pairedTransfer", paired);
          json(c, 201, map("success", true, "file", item));
        }
      } finally {
        uploads.release();
        if (tm != null) tm.releaseLegacyUpload(paired);
      }
      return;
    }
    if (r.path.equals("/api/files/zip")) {
      Map<String, Object> body = body(c, r);
      if (Boolean.TRUE.equals(body.get("prepare"))) {
        Object ids = body.get("ids");
        if (!(ids instanceof List) || ((List<?>) ids).isEmpty() || ((List<?>) ids).size() > 100)
          throw new ApiException(400, "INVALID_SELECTION", "请选择1至100个共享文件");
        for (Object id : (List<?>) ids) {
          if (!(id instanceof String)) throw new ApiException(400, "INVALID_ID", "共享ID无效");
          SharedFile f = repo.get((String) id);
          checkFileVisibility(c, f);
          if (!access.available(f))
            throw new ApiException(410, "UNAVAILABLE", "文件不可用：" + f.displayName);
        }
        String token = reserveTicket(body, c.authRevision);
        json(
            c,
            200,
            map("success", true, "url", "/api/zip/" + token + "/download", "expiresIn", 60));
      } else zip(c, body);
      return;
    }
    if (r.path.matches("/api/files/[^/]+/(rename|delete|unshare)")) {
      String[] parts = r.path.split("/");
      String id = parts[3], action = parts[4];
      Map<String, Object> body = body(c, r);
      checkFileVisibility(c, repo.get(id));
      switch (action) {
        case "rename":
          Object name = body.get("name");
          if (!(name instanceof String)) throw new ApiException(400, "NAME_REQUIRED", "缺少新文件名");
          SharedFile f = repo.rename(id, (String) name);
          json(c, 200, map("success", true, "file", f.json(access.available(f))));
          break;
        case "delete":
          repo.delete(id);
          json(c, 200, map("success", true));
          break;
        case "unshare":
          repo.unshare(id);
          json(c, 200, map("success", true));
          break;
        default:
          throw new ApiException(404, "NOT_FOUND", "未知操作");
      }
      return;
    }
    throw new ApiException(404, "NOT_FOUND", "接口不存在");
  }

  private String reserveTicket(Map<String, Object> body, String revision) throws IOException {
    synchronized (tickets) {
      long now = System.currentTimeMillis();
      tickets.entrySet().removeIf(e -> now - e.getValue().created > 60000);
      if (tickets.size() >= 8) throw new ApiException(429, "ZIP_BUSY", "ZIP任务过多，请稍后重试");
      String token = SharedFile.newId();
      tickets.put(token, new ZipTicket(body, revision));
      return token;
    }
  }

  private void checkAuthorization(Client c) throws ApiException {
    AccessControl auth = access.authorization();
    if (auth != null && !auth.revision().equals(c.authRevision))
      throw new ApiException(401, "AUTH_CHANGED", "手机授权已变更，请重新连接");
  }

  private void checkFileVisibility(Client c, SharedFile file) throws ApiException {
    checkAuthorization(c);
    if (!c.paired && access.pairedTransfer(file))
      throw new ApiException(404, "NOT_FOUND", "共享文件不存在");
  }

  private static void checkTaskVisibility(Client c, Map<String, Object> task) throws ApiException {
    if (!c.paired && Boolean.TRUE.equals(task.get("pairedTransfer")))
      throw new ApiException(404, "PRIVATE_TASK", "任务不存在或已过期");
  }

  private static List<Map<String, Object>> visibleTasks(Client c, TransferManager tm) {
    List<Map<String, Object>> list = tm.list();
    if (!c.paired) list.removeIf(t -> Boolean.TRUE.equals(t.get("pairedTransfer")));
    return list;
  }

  private void download(Client c, Request r, String id) throws IOException {
    try (SharedRepository.Lease lease = access.repository().lease(id)) {
      SharedFile f = lease.file;
      checkFileVisibility(c, f);
      if (!access.available(f)) throw new ApiException(410, "UNAVAILABLE", "文件不可用，请在手机上重新导入或检查授权");
      long size;
      try {
        size = access.length(f);
      } catch (IOException | SecurityException e) {
        throw new ApiException(410, "UNAVAILABLE", "文件已失效或读取授权已撤销，请在手机重新导入");
      }
      if (size < 0) throw new ApiException(409, "UNKNOWN_SIZE", "该文档提供方未提供文件长度，请先保存到本机后导入");
      ByteRange range;
      try {
        range = ByteRange.parse(r.headers.get("range"), size);
      } catch (ApiException e) {
        c.extra.put("Content-Range", "bytes */" + size);
        throw e;
      }
      Map<String, String> h = new LinkedHashMap<>();
      h.put("Accept-Ranges", "bytes");
      h.put("Content-Disposition", disposition(f.displayName));
      boolean partial = r.headers.containsKey("range");
      if (partial) h.put("Content-Range", "bytes " + range.start + "-" + range.end + "/" + size);
      try (InputStream in = access.openAt(f, range.start)) {
        headers(c, partial ? 206 : 200, SharedRepository.safeMime(f.mimeType), range.length, h);
        if (!r.method.equals("HEAD")) {
          TransferManager tm = access.transfers();
          String task =
              tm == null
                  ? null
                  : tm.beginDownload(
                      f,
                      range.start,
                      range.length,
                      r.headers.get("x-lan-device"),
                      access.pairedTransfer(f));
          long count = 0, start = System.nanoTime();
          boolean complete = false;
          try {
            byte[] buffer = new byte[65536];
            while (count < range.length) {
              checkAuthorization(c);
              if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("服务停止");
              int n = in.read(buffer, 0, (int) Math.min(buffer.length, range.length - count));
              if (n < 0) throw new EOFException("文件长度变化");
              if (n > 0) {
                c.out.write(buffer, 0, n);
                count += n;
                if (tm != null)
                  tm.downloadProgress(
                      task,
                      count,
                      (long) (count / Math.max(.001, (System.nanoTime() - start) / 1e9)));
              }
            }
            c.out.flush();
            complete = true;
          } finally {
            if (tm != null) tm.endDownload(task, count, complete);
          }
        }
        c.out.flush();
      }
    }
  }

  private void zip(Client c, Map<String, Object> body) throws IOException {
    Object ids = body.get("ids");
    if (!(ids instanceof List) || ((List<?>) ids).isEmpty() || ((List<?>) ids).size() > 100)
      throw new ApiException(400, "INVALID_SELECTION", "请选择1至100个共享文件");
    if (!zips.tryAcquire()) throw new ApiException(429, "ZIP_BUSY", "已有ZIP任务正在传输，请稍后重试");
    List<SharedRepository.Lease> leases = new ArrayList<>();
    List<Long> lengths = new ArrayList<>();
    try {
      Set<String> uniqueIds = new HashSet<>();
      // Validate selection first; open only one entry stream at a time.
      for (Object id : (List<?>) ids) {
        if (!(id instanceof String) || !uniqueIds.add((String) id))
          throw new ApiException(400, "INVALID_SELECTION", "共享ID无效或重复");
        SharedRepository.Lease lease = access.repository().lease((String) id);
        leases.add(lease);
        checkFileVisibility(c, lease.file);
        if (!access.available(lease.file))
          throw new ApiException(410, "UNAVAILABLE", "选中的文件不可用：" + lease.file.displayName);
        long size = access.length(lease.file);
        if (size < 0) throw new ApiException(409, "UNKNOWN_SIZE", "文件大小未知，无法校验ZIP完整性");
        lengths.add(size);
      }
      headers(
          c,
          200,
          "application/zip",
          -1,
          mapStrings("Content-Disposition", disposition("共享文件.zip")));
      ChunkedOutput chunked = new ChunkedOutput(c.out);
      // STORED cannot stream without a precomputed CRC; DEFLATED level 0 avoids expensive CPU
      // compression.
      try (ZipOutputStream out = new ZipOutputStream(chunked, StandardCharsets.UTF_8)) {
        out.setLevel(0);
        byte[] buffer = new byte[65536];
        Set<String> names = new HashSet<>();
        for (int i = 0; i < leases.size(); i++) {
          String name = FileNames.unique(leases.get(i).file.displayName, names);
          names.add(name);
          ZipEntry entry = new ZipEntry(name);
          entry.setTime(leases.get(i).file.lastModified);
          out.putNextEntry(entry);
          try (InputStream in = access.open(leases.get(i).file)) {
            long remaining = lengths.get(i);
            while (remaining > 0) {
              checkAuthorization(c);
              int n = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
              if (n < 0) throw new EOFException("文件长度变化");
              if (n > 0) {
                out.write(buffer, 0, n);
                remaining -= n;
              }
            }
          }
          out.closeEntry();
        }
        out.finish();
        out.flush();
        chunked.finish();
      }
    } finally {
      for (SharedRepository.Lease lease : leases) lease.close();
      zips.release();
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> body(Client c, Request r) throws IOException {
    if (r.length < 0) throw new ApiException(411, "LENGTH_REQUIRED", "缺少Content-Length");
    if (r.length > 131072) throw new ApiException(413, "BODY_TOO_LARGE", "接口参数过大");
    continueRequest(c, r);
    ByteArrayOutputStream b = new ByteArrayOutputStream((int) r.length);
    copyExactly(c.in, b, r.length);
    if (r.length == 0) return new LinkedHashMap<>();
    Object parsed = Json.parse(b.toString(StandardCharsets.UTF_8.name()));
    if (!(parsed instanceof Map)) throw new ApiException(400, "INVALID_JSON", "请求体必须是JSON对象");
    return (Map<String, Object>) parsed;
  }

  private static void continueRequest(Client c, Request r) throws IOException {
    if ("100-continue".equalsIgnoreCase(r.headers.get("expect"))) {
      c.out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
      c.out.flush();
    }
  }

  private static Request parse(Client c) throws IOException {
    String line = line(c.in, 8192);
    String[] first = line.split(" ", -1);
    if (first.length != 3
        || !first[2].startsWith("HTTP/1.")
        || !first[1].startsWith("/")
        || first[1].startsWith("//")) throw new ApiException(400, "BAD_REQUEST", "HTTP请求格式错误");
    Request r = new Request();
    r.method = first[0];
    int bytes = line.length();
    while (!(line = line(c.in, 8192)).isEmpty()) {
      bytes += line.length() + 2;
      if (bytes > 32768 || r.headers.size() > 80)
        throw new ApiException(431, "HEADERS_TOO_LARGE", "请求头过大");
      int colon = line.indexOf(':');
      if (colon < 1) throw new ApiException(400, "BAD_HEADERS", "请求头无效");
      String name = line.substring(0, colon).toLowerCase(Locale.ROOT);
      String value = line.substring(colon + 1).trim();
      if (!name.matches("[a-z0-9-]+") || r.headers.put(name, value) != null)
        throw new ApiException(400, "BAD_HEADERS", "重复或无效请求头");
    }
    if (r.headers.containsKey("transfer-encoding"))
      throw new ApiException(411, "LENGTH_REQUIRED", "不支持分块上传；请提供Content-Length");
    String length = r.headers.get("content-length");
    try {
      r.length = length == null ? -1 : Long.parseLong(length);
      if (length != null && (!length.matches("[0-9]+") || r.length < 0))
        throw new NumberFormatException();
    } catch (NumberFormatException e) {
      throw new ApiException(400, "BAD_LENGTH", "Content-Length无效");
    }
    if (r.headers.containsKey("expect")
        && !"100-continue".equalsIgnoreCase(r.headers.get("expect")))
      throw new ApiException(417, "EXPECTATION_FAILED", "不支持该Expect请求头");
    String target = first[1];
    int q = target.indexOf('?');
    String path = q < 0 ? target : target.substring(0, q);
    try {
      path = URLDecoder.decode(path.replace("+", "%2B"), "UTF-8");
    } catch (IllegalArgumentException e) {
      throw new ApiException(400, "INVALID_PATH", "路径编码无效");
    }
    if (path.contains("..") || path.contains("\\") || path.contains("%") || path.indexOf(0) >= 0)
      throw new ApiException(400, "INVALID_PATH", "不允许目录穿越");
    r.path = path;
    if (q >= 0 && !target.substring(q + 1).isEmpty())
      for (String pair : target.substring(q + 1).split("&")) {
        String[] kv = pair.split("=", 2);
        try {
          String key = URLDecoder.decode(kv[0], "UTF-8");
          String value = kv.length > 1 ? URLDecoder.decode(kv[1], "UTF-8") : "";
          if (r.query.put(key, value) != null) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
          throw new ApiException(400, "INVALID_PARAMETER", "参数编码无效或重复");
        }
      }
    if (r.query.containsKey("path"))
      throw new ApiException(400, "INVALID_PATH", "本服务只接受共享ID，不接受路径参数");
    return r;
  }

  private static void validateOrigin(Request r, boolean loopback) throws ApiException {
    String host = r.headers.get("host");
    if (!HostPolicy.isAllowed(host, loopback))
      throw new ApiException(403, "INVALID_HOST", "请使用手机IPv4地址和固定端口12123访问");
    String origin = r.headers.get("origin");
    if (origin != null && !origin.equalsIgnoreCase("http://" + host))
      throw new ApiException(403, "CROSS_ORIGIN", "拒绝跨站请求");
    if (r.method.equals("POST") && !"1".equals(r.headers.get("x-lan-request")))
      throw new ApiException(403, "REQUEST_HEADER_REQUIRED", "修改操作需要X-Lan-Request: 1请求头");
  }

  private static String line(InputStream in, int limit) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    int previous = -1;
    while (true) {
      int c = in.read();
      if (c < 0) throw new EOFException("连接中断");
      if (previous == '\r' && c == '\n') {
        byte[] a = b.toByteArray();
        return new String(a, 0, a.length - 1, StandardCharsets.US_ASCII);
      }
      b.write(c);
      previous = c;
      if (b.size() > limit) throw new ApiException(431, "LINE_TOO_LONG", "HTTP行过长");
    }
  }

  public static void copyExactly(InputStream in, OutputStream out, long count) throws IOException {
    byte[] buffer = new byte[(int) Math.min(65536, Math.max(1, count))];
    while (count > 0) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("传输已停止");
      int n = in.read(buffer, 0, (int) Math.min(buffer.length, count));
      if (n < 0) throw new EOFException("文件长度变化或传输中断");
      if (n > 0) {
        out.write(buffer, 0, n);
        count -= n;
      }
    }
  }

  private static void skipFully(InputStream in, long count) throws IOException {
    while (count > 0) {
      long n = in.skip(count);
      if (n > 0) count -= n;
      else {
        if (in.read() < 0) throw new EOFException("文件长度变化");
        count--;
      }
    }
  }

  private static String disposition(String name) throws IOException {
    return "attachment; filename=\"download\"; filename*=UTF-8''"
        + URLEncoder.encode(name, "UTF-8").replace("+", "%20");
  }

  private static void error(Client c, int status, String code, String message) throws IOException {
    json(c, status, map("success", false, "code", code, "message", message));
  }

  private static void json(Client c, int status, Object object) throws IOException {
    byte[] data = Json.stringify(object).getBytes(StandardCharsets.UTF_8);
    headers(c, status, "application/json; charset=utf-8", data.length, new LinkedHashMap<>());
    c.out.write(data);
    c.out.flush();
  }

  private static void headers(
      Client c, int status, String mime, long length, Map<String, String> extra)
      throws IOException {
    String text =
        status == 200
            ? "OK"
            : status == 201
                ? "Created"
                : status == 206
                    ? "Partial Content"
                    : status == 416 ? "Range Not Satisfiable" : "Request Result";
    StringBuilder b =
        new StringBuilder("HTTP/1.1 ")
            .append(status)
            .append(' ')
            .append(text)
            .append("\r\nContent-Type: ")
            .append(mime)
            .append(
                "\r\n"
                    + "Connection: close\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "X-Content-Type-Options: nosniff\r\n"
                    + "Referrer-Policy: no-referrer\r\n");
    b.append(
        "Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src"
            + " 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none';"
            + " form-action 'self'\r\n");
    if (length >= 0) b.append("Content-Length: ").append(length).append("\r\n");
    else b.append("Transfer-Encoding: chunked\r\n");
    Map<String, String> merged = new LinkedHashMap<>(c.extra);
    merged.putAll(extra);
    for (Map.Entry<String, String> e : merged.entrySet())
      b.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
    b.append("\r\n");
    c.committed = true;
    c.out.write(b.toString().getBytes(StandardCharsets.US_ASCII));
  }

  public static Map<String, Object> map(Object... pairs) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
    return m;
  }

  private static Map<String, String> mapStrings(String a, String b) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put(a, b);
    return m;
  }

  @Override
  public synchronized void close() {
    if (listener != null)
      try {
        listener.close();
      } catch (IOException ignored) {
        /* already closed */
      }
    listener = null;
    if (workers != null) workers.shutdownNow();
    for (Client c : clients) c.close();
    clients.clear();
    tickets.clear();
    lastLoopbackRequestAt = lastRndisRequestAt = 0;
    if (watchdog != null) watchdog.shutdownNow();
    if (acceptThread != null) acceptThread.interrupt();
    if (workers != null)
      try {
        workers.awaitTermination(3, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
  }

  private static final class ZipTicket {
    final long created = System.currentTimeMillis();
    final Map<String, Object> body;
    final String authRevision;

    ZipTicket(Map<String, Object> body, String authRevision) {
      this.body = body;
      this.authRevision = authRevision;
    }
  }

  private static final class Request {
    String method, path;
    long length;
    final Map<String, String> headers = new LinkedHashMap<>(), query = new LinkedHashMap<>();
  }

  private static final class Client {
    String authRevision;
    boolean paired;
    final Socket socket;
    final InputStream in;
    final OutputStream out;
    volatile long progress = System.currentTimeMillis();
    boolean committed;
    final Map<String, String> extra = new LinkedHashMap<>();

    Client(Socket socket) throws IOException {
      this.socket = socket;
      in =
          new BufferedInputStream(
              new FilterInputStream(socket.getInputStream()) {
                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                  int n = super.read(b, off, len);
                  if (n > 0) progress = System.currentTimeMillis();
                  return n;
                }

                @Override
                public int read() throws IOException {
                  int n = super.read();
                  if (n >= 0) progress = System.currentTimeMillis();
                  return n;
                }
              },
              8192);
      out =
          new BufferedOutputStream(
              new FilterOutputStream(socket.getOutputStream()) {
                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                  out.write(b, off, len);
                  progress = System.currentTimeMillis();
                }

                @Override
                public void write(int n) throws IOException {
                  out.write(n);
                  progress = System.currentTimeMillis();
                }
              },
              8192);
    }

    void close() {
      try {
        socket.close();
      } catch (IOException ignored) {
        /* already closed */
      }
    }
  }

  private static final class ChunkedOutput extends OutputStream {
    final OutputStream out;

    ChunkedOutput(OutputStream out) {
      this.out = out;
    }

    @Override
    public void write(int b) throws IOException {
      write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
      if (len == 0) return;
      out.write((Integer.toHexString(len) + "\r\n").getBytes(StandardCharsets.US_ASCII));
      out.write(b, off, len);
      out.write('\r');
      out.write('\n');
    }

    @Override
    public void flush() throws IOException {
      out.flush();
    }

    void finish() throws IOException {
      out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
      out.flush();
    }
  }
}
