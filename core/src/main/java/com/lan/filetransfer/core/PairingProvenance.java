package com.lan.filetransfer.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.CRC32;

/** Atomically persists pairing provenance separately from shares.bin to preserve its established format. */
public final class PairingProvenance {
    private static final int MAGIC = 0x4C465050;
    private static final int MAX_ITEMS = 10000;
    private final File state;
    private final File pending;
    private final LinkedHashSet<String> ids = new LinkedHashSet<>();

    public PairingProvenance(File directory) throws IOException {
        if ((!directory.isDirectory() && !directory.mkdirs()) || !directory.isDirectory())
            throw new IOException("Unable to create pairing metadata directory");
        state = new File(directory, "paired-shares.bin");
        pending = new File(directory, "paired-shares.new");
        if (state.isFile()) ids.addAll(read(state));
    }

    public synchronized Set<String> ids() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(ids));
    }

    public synchronized boolean contains(String id) {
        return ids.contains(id);
    }

    public synchronized void mark(String id) throws IOException {
        if (id == null || !id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
            throw new IOException("Invalid shared file identity");
        if (ids.contains(id)) return;
        LinkedHashSet<String> next = new LinkedHashSet<>(ids);
        if (next.size() >= MAX_ITEMS) throw new IOException("Pairing provenance limit reached");
        next.add(id);
        commit(next);
    }

    public synchronized void removeAll(Collection<String> remove) throws IOException {
        LinkedHashSet<String> next = new LinkedHashSet<>(ids);
        if (next.removeAll(remove)) commit(next);
    }

    private void commit(LinkedHashSet<String> next) throws IOException {
        byte[] content = encode(next);
        try (FileOutputStream raw = new FileOutputStream(pending)) {
            raw.write(content);
            raw.getFD().sync();
        }
        try {
            AtomicFiles.move(pending, state);
            ids.clear();
            ids.addAll(next);
        } finally {
            Files.deleteIfExists(pending.toPath());
        }
    }

    private static byte[] encode(Set<String> values) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CRC32 crc = new CRC32();
        try (DataOutputStream out = new DataOutputStream(new java.util.zip.CheckedOutputStream(bytes, crc))) {
            out.writeInt(MAGIC);
            out.writeInt(values.size());
            for (String id : values) out.writeUTF(id);
        }
        try (DataOutputStream checksum = new DataOutputStream(bytes)) { checksum.writeLong(crc.getValue()); }
        return bytes.toByteArray();
    }

    private static Set<String> read(File file) throws IOException {
        if (file.length() > 1024 * 1024) throw new IOException("Pairing provenance metadata exceeds limit");
        byte[] all;
        try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            all = out.toByteArray();
        }
        if (all.length < 16) throw new IOException("Pairing provenance metadata is truncated");
        ByteArrayInputStream bytes = new ByteArrayInputStream(all);
        CRC32 crc = new CRC32();
        DataInputStream data = new DataInputStream(new java.util.zip.CheckedInputStream(bytes, crc));
        if (data.readInt() != MAGIC) throw new IOException("Pairing provenance metadata format is invalid");
        int count = data.readInt();
        if (count < 0 || count > MAX_ITEMS) throw new IOException("Pairing provenance item count is invalid");
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (int i = 0; i < count; i++) {
            String id = data.readUTF();
            if (!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") || !result.add(id))
                throw new IOException("Pairing provenance identity is invalid");
        }
        long expected = new DataInputStream(bytes).readLong();
        if (expected != crc.getValue() || bytes.available() != 0) throw new IOException("Pairing provenance checksum failed");
        return result;
    }
}
