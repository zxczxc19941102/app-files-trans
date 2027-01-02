package com.lan.filetransfer.core;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/** Transactional metadata, file leases and crash-safe uploads shared by Android and JVM tests. */
public final class SharedRepository {
    private final File root, state, backup;
    private LinkedHashMap<String, SharedFile> files = new LinkedHashMap<>();
    private final Map<String, Integer> readers = new HashMap<>();
    private volatile String warning = "";
    private long revision;
    private static final int MAGIC = 0x4C465431, MAX_ITEMS = 10000;

    public SharedRepository(File receivedRoot, File metadataDirectory) throws IOException {
        root = receivedRoot.getCanonicalFile();
        if ((!root.isDirectory() && !root.mkdirs()) || (!metadataDirectory.isDirectory() && !metadataDirectory.mkdirs()))
            throw new IOException("无法创建应用接收目录");
        state = new File(metadataDirectory, "shares.bin"); backup = new File(metadataDirectory, "shares.bak");
        if (state.exists()) {
            try { files = read(state); }
            catch (IOException | RuntimeException e) {
                if (!backup.exists()) throw new IOException("共享列表已损坏；为保护数据未覆盖原记录", e);
                files = read(backup); warning = "共享列表主文件损坏，已从备份恢复；最近一次变更可能丢失";
                // Restore a validated backup before any new commit can replace that backup.
                File restore = new File(metadataDirectory, "shares.restore");
                Files.copy(backup.toPath(), restore.toPath(), StandardCopyOption.REPLACE_EXISTING);
                atomicMove(restore, state);
            }
        } else if (backup.exists()) { files = read(backup); warning = "已从备份恢复共享列表"; }
        recoverTemporaryFiles();
    }
    public File root() { return root; }
    public String warning() { return warning; }
    public synchronized long revision() { return revision; }
    public synchronized List<SharedFile> list() { return new ArrayList<>(files.values()); }
    public synchronized SharedFile get(String id) throws ApiException {
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
            throw new ApiException(400, "INVALID_ID", "共享文件ID无效");
        SharedFile f = files.get(id);
        if (f == null) throw new ApiException(404, "NOT_SHARED", "该文件不存在或已取消共享");
        return f;
    }
    public synchronized File receivedFile(SharedFile file) throws IOException {
        if (!file.canModify()) throw new ApiException(403, "READ_ONLY_SAF", "原始SAF文件只允许下载或取消共享");
        return FileNames.confined(root, file.location);
    }
    public synchronized SharedFile addSaf(String uri, String name, long size, String mime, long modified) throws IOException {
        return addSaf(uri, name, size, mime, modified, null);
    }
    public synchronized SharedFile addSaf(String uri, String name, long size, String mime, long modified,
                                          TransferManager.PairedMarker marker) throws IOException {
        for (SharedFile f : files.values()) {
            if (f.source == SharedFile.Source.SAF && f.location.equals(uri)) {
                if (marker != null) {
                    marker.mark(f.id);
                    revision++;
                }
                return f;
            }
        }
        checkCapacity();
        long now = System.currentTimeMillis();
        SharedFile f = new SharedFile(SharedFile.newId(), FileNames.clean(name), size, safeMime(mime), SharedFile.Source.SAF, uri, now, modified);
        if (marker != null) marker.mark(f.id);
        LinkedHashMap<String, SharedFile> next = new LinkedHashMap<>(files); next.put(f.id, f); commit(next); return f;
    }
    public static String safeMime(String mime) {
        return mime != null && mime.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+") ? mime : "application/octet-stream";
    }
    private void checkCapacity() throws ApiException { if (files.size() >= MAX_ITEMS) throw new ApiException(409, "LIST_FULL", "共享列表最多支持10000项"); }
    public Upload beginUpload(String name, long expected) throws IOException {
        return beginUpload(name, expected, null);
    }
    public Upload beginUpload(String name, long expected, TransferManager.PairedMarker beforePublish) throws IOException {
        if (expected < 0) throw new ApiException(411, "LENGTH_REQUIRED", "上传必须提供准确Content-Length");
        synchronized(this) { checkCapacity(); }
        if (expected > root.getUsableSpace() - 1024 * 1024) throw new ApiException(507, "NO_SPACE", "手机可用存储空间不足");
        File tmp = FileNames.confined(root, ".upload-" + SharedFile.newId() + ".part");
        return new Upload(tmp, FileNames.clean(name), expected, beforePublish);
    }
    public final class Upload implements AutoCloseable {
        private final File temporary;
        private final String name;
        private final long expected;
        private final TransferManager.PairedMarker beforePublish;
        private boolean finished;
        private Upload(File temporary, String name, long expected, TransferManager.PairedMarker beforePublish) throws IOException {
            this.temporary = temporary; this.name = name; this.expected = expected; this.beforePublish = beforePublish;
            if (!temporary.createNewFile()) throw new IOException("无法创建上传临时文件");
        }
        public SharedFile receive(InputStream input) throws IOException {
            long actual = 0;
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[65536];
                while (actual < expected) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("上传已取消");
                    int n = input.read(buffer, 0, (int)Math.min(buffer.length, expected - actual));
                    if (n < 0) throw new ApiException(400, "UPLOAD_INCOMPLETE", "上传中断，未收到完整文件");
                    if (n == 0) continue;
                    if (root.getUsableSpace() < n + 262144L) throw new ApiException(507, "NO_SPACE", "手机可用存储空间不足");
                    out.write(buffer, 0, n); actual += n;
                }
                out.flush(); out.getFD().sync();
            } catch (IOException e) {
                if (root.getUsableSpace() < 262144) throw new ApiException(507, "NO_SPACE", "手机可用存储空间不足");
                throw e;
            }
            if (temporary.length() != expected) throw new ApiException(400, "SIZE_MISMATCH", "接收字节数校验失败");
            synchronized (SharedRepository.this) {
                checkCapacity();
                File destination = uniqueDestination(name);
                String id=SharedFile.newId();
                if(beforePublish!=null)beforePublish.mark(id);
                atomicMove(temporary, destination);
                long now = System.currentTimeMillis();
                SharedFile f = new SharedFile(id, destination.getName(), actual, "application/octet-stream", SharedFile.Source.RECEIVED, destination.getName(), now, destination.lastModified());
                LinkedHashMap<String, SharedFile> next = new LinkedHashMap<>(files); next.put(f.id, f);
                try { commit(next); finished = true; return f; }
                catch (IOException e) { Files.deleteIfExists(destination.toPath()); throw e; }
            }
        }
        @Override public void close() throws IOException { if (!finished) Files.deleteIfExists(temporary.toPath()); }
    }
    /** Called under the repository monitor; journal the returned name before publishing. */
    public synchronized String reserveName(String name) throws IOException { return uniqueDestination(FileNames.clean(name)).getName(); }
    /** Idempotent publication: task journal survives a crash between rename and metadata commit. */
    public synchronized SharedFile publish(String id, File part, String name, long size) throws IOException {
        return publish(id, part, name, size, false);
    }
    public synchronized SharedFile publish(String id, File part, String name, long size, boolean pairedTransfer) throws IOException {
        if(files.containsKey(id))return files.get(id);
        checkCapacity(); File dest=FileNames.confined(root,name);
        if(part.exists()) {
            if(dest.exists())throw new ApiException(409,"DESTINATION_EXISTS","临时文件长度不完整");
            if(part.length()!=size)throw new ApiException(409,"SIZE_MISMATCH","待恢复文件不可用");
            atomicMove(part,dest);
        }
        if(!dest.isFile()||dest.length()!=size)throw new IOException("待恢复文件不可用");
        long now=System.currentTimeMillis();
        SharedFile file=new SharedFile(id,name,size,"application/octet-stream",SharedFile.Source.RECEIVED,name,now,dest.lastModified());
        LinkedHashMap<String,SharedFile> next=new LinkedHashMap<>(files);next.put(id,file);
        try {commit(next);}catch(IOException e){if(dest.exists()&&!part.exists())atomicMove(dest,part);throw e;}
        return file;
    }
    private File uniqueDestination(String name) throws IOException {
        for (int i=0; i<100000; i++) { File f=FileNames.confined(root, FileNames.numbered(name,i)); if (!f.exists()) return f; }
        throw new ApiException(409,"TOO_MANY_DUPLICATES","同名文件过多");
    }
    public synchronized SharedFile rename(String id, String requested) throws IOException {
        SharedFile f = get(id); requireIdle(f); File old = receivedFile(f);
        if (requested == null || requested.trim().isEmpty()) throw new ApiException(400,"NAME_REQUIRED","请输入新文件名");
        String cleaned = FileNames.clean(requested); if (cleaned.equals(f.displayName)) return f;
        if (!old.isFile()) throw new ApiException(410, "UNAVAILABLE", "接收文件已不存在");
        File destination = uniqueDestination(cleaned); atomicMove(old, destination);
        SharedFile renamed = new SharedFile(f.id, destination.getName(), f.size, f.mimeType, f.source, destination.getName(), f.addedTime, destination.lastModified());
        LinkedHashMap<String,SharedFile> next = new LinkedHashMap<>(files); next.put(id,renamed);
        try { commit(next); return renamed; } catch(IOException e) { atomicMove(destination,old);throw e; }
    }
    public synchronized void unshare(String id) throws IOException {
        SharedFile f = get(id); requireIdle(f);
        LinkedHashMap<String,SharedFile> next=new LinkedHashMap<>(files);next.remove(id);commit(next);
    }
    /** Removes the specified share records in one metadata transaction while preserving received files. */
    public synchronized int unshareIds(Collection<String> ids) throws IOException {
        LinkedHashMap<String,SharedFile> next = new LinkedHashMap<>(files);
        int removed = 0;
        for (String id : ids) {
            SharedFile file = next.get(id);
            if (file != null) { requireIdle(file); next.remove(id); removed++; }
        }
        if (removed > 0) commit(next);
        return removed;
    }
    public synchronized void delete(String id) throws IOException {
        SharedFile f=get(id);requireIdle(f);File original=receivedFile(f);
        File trash=FileNames.confined(root, ".delete-"+f.id+".part");
        boolean moved=original.exists();if(moved)atomicMove(original,trash);
        LinkedHashMap<String,SharedFile> next=new LinkedHashMap<>(files);next.remove(id);
        try { commit(next); } catch(IOException e) { if(moved)atomicMove(trash,original);throw e; }
        // Once metadata is committed the file is no longer shared; a failed cleanup is retried at startup.
        if(moved && !trash.delete()) warning="文件已取消共享，待下次启动清理删除临时文件";
    }
    private void requireIdle(SharedFile f) throws ApiException {
        if (readers.getOrDefault(f.id,0)>0) throw new ApiException(409,"FILE_BUSY","文件正在传输，请稍后重试");
    }
    public synchronized Lease lease(String id) throws ApiException {
        SharedFile f=get(id);readers.put(id,readers.getOrDefault(id,0)+1);return new Lease(f);
    }
    public final class Lease implements AutoCloseable {
        public final SharedFile file; private boolean closed;
        private Lease(SharedFile f) { file=f; }
        @Override public void close() { synchronized(SharedRepository.this) { if(!closed){int n=readers.get(file.id)-1;if(n==0)readers.remove(file.id);else readers.put(file.id,n);closed=true;} } }
    }
    private void recoverTemporaryFiles() throws IOException {
        File[] children=root.listFiles(); if(children==null)return;
        for(File c:children) {
            if(c.getName().matches("\\.upload-[0-9a-f-]{36}\\.part")) Files.deleteIfExists(c.toPath());
            else if(c.getName().matches("\\.delete-[0-9a-f-]{36}\\.part")) {
                String id=c.getName().substring(8,44);SharedFile f=files.get(id);
                if(f!=null && f.canModify() && !receivedFile(f).exists()) atomicMove(c,receivedFile(f));
                else Files.deleteIfExists(c.toPath());
            }
        }
    }
    private synchronized void commit(LinkedHashMap<String,SharedFile> next) throws IOException {
        File pending=new File(state.getParentFile(),"shares.new");write(pending,next);
        if(state.exists()) {
            File b=new File(state.getParentFile(),"shares.backup-new");
            Files.copy(state.toPath(),b.toPath(),StandardCopyOption.REPLACE_EXISTING);atomicMove(b,backup);
        }
        atomicMove(pending,state);files=next;revision++;
    }
    private static void atomicMove(File a,File b) throws IOException {
        try { AtomicFiles.move(a,b); }
        catch(AtomicMoveNotSupportedException e) { throw new IOException("存储不支持安全原子重命名",e); }
    }
    private static void write(File dest,Map<String,SharedFile> items) throws IOException {
        try(FileOutputStream raw=new FileOutputStream(dest)) {
            CRC32 crc=new CRC32();DataOutputStream out=new DataOutputStream(new CheckedOutputStream(raw,crc));
            out.writeInt(MAGIC);out.writeInt(items.size());
            for(SharedFile f:items.values()) {
                out.writeUTF(f.id);out.writeUTF(f.displayName);out.writeLong(f.size);out.writeUTF(f.mimeType);
                out.writeUTF(f.source.name());out.writeUTF(f.location);out.writeLong(f.addedTime);out.writeLong(f.lastModified);
            }
            out.flush();long value=crc.getValue();out.writeLong(value);out.flush();raw.getFD().sync();
        }
    }
    private static LinkedHashMap<String,SharedFile> read(File source) throws IOException {
        if(source.length()>16*1024*1024)throw new IOException("共享元数据超限");
        try(FileInputStream raw=new FileInputStream(source)) {
            CRC32 crc=new CRC32();DataInputStream in=new DataInputStream(new CheckedInputStream(raw,crc));
            if(in.readInt()!=MAGIC)throw new IOException("元数据格式错误");int count=in.readInt();
            if(count<0||count>MAX_ITEMS)throw new IOException("元数据条数错误");
            LinkedHashMap<String,SharedFile> result=new LinkedHashMap<>();
            for(int i=0;i<count;i++) {
                SharedFile f=new SharedFile(in.readUTF(),in.readUTF(),in.readLong(),in.readUTF(),SharedFile.Source.valueOf(in.readUTF()),in.readUTF(),in.readLong(),in.readLong());
                if(!f.id.matches("[0-9a-f-]{36}")||result.put(f.id,f)!=null)throw new IOException("元数据ID错误");
                if(f.canModify() && !FileNames.clean(f.location).equals(f.location))throw new IOException("接收路径错误");
            }
            long actual=crc.getValue(),expected=in.readLong();if(actual!=expected||in.read()!=-1)throw new IOException("元数据校验失败");return result;
        }
    }
}
