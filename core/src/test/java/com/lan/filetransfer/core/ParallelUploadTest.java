package com.lan.filetransfer.core;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class ParallelUploadTest {
  @Rule public TemporaryFolder folder = new TemporaryFolder();
  private SharedRepository repo;
  private TransferManager manager;
  private final String id = UUID.randomUUID().toString();
  private final int block = (int) TransferManager.CHUNK_LIMIT;

  @Before
  public void setup() throws Exception {
    repo = new SharedRepository(folder.newFolder(), folder.newFolder());
    manager = new TransferManager(repo, folder.newFolder());
    manager.create(
        TransferServer.map(
            "uploadId",
            id,
            "name",
            "test.bin",
            "size",
            block + 3L,
            "fingerprint",
            "fp",
            "_pairedTransfer",
            true));
  }

  @Test
  public void aheadArrivesFirst() throws Exception {
    CountDownLatch read = new CountDownLatch(1);
    FutureTask<Map<String, Object>> second = prefetch(read);
    assertTrue(read.await(3, TimeUnit.SECONDS));
    assertEquals(0L, manager.get(id).get("offset"));
    assertThrows(ApiException.class, manager::pausePairedUploads);
    manager.append(id, 0, block, new ByteArrayInputStream(new byte[block]));
    assertEquals(block + 3L, second.get(3, TimeUnit.SECONDS).get("offset"));
    manager.action(id, "complete", Collections.emptyMap());
    byte[] all = Files.readAllBytes(repo.receivedFile(repo.get(id)).toPath());
    assertArrayEquals(new byte[] {1, 2, 3}, Arrays.copyOfRange(all, block, block + 3));
  }

  private FutureTask<Map<String, Object>> prefetch(CountDownLatch read) {
    FutureTask<Map<String, Object>> result =
        new FutureTask<>(
            () ->
                manager.appendAhead(
                    id,
                    block,
                    3,
                    new ByteArrayInputStream(new byte[] {1, 2, 3}) {
                      @Override
                      public int read(byte[] b, int off, int len) {
                        read.countDown();
                        return super.read(b, off, len);
                      }
                    }));
    new Thread(result).start();
    return result;
  }

  @Test
  public void pauseDiscardsPendingBlock() throws Exception {
    CountDownLatch read = new CountDownLatch(1);
    FutureTask<Map<String, Object>> second = prefetch(read);
    assertTrue(read.await(3, TimeUnit.SECONDS));
    manager.action(id, "pause", Collections.emptyMap());
    assertTrue(
        assertThrows(ExecutionException.class, () -> second.get(3, TimeUnit.SECONDS)).getCause()
            instanceof ApiException);
    assertEquals(0L, manager.get(id).get("offset"));
    assertTrue(manager.reserveLegacyUpload());
    assertTrue(manager.reserveLegacyUpload());
  }

  @Test
  public void truncatedAheadAndInvalidGapsAreRejected() throws Exception {
    assertThrows(
        EOFException.class,
        () -> manager.appendAhead(id, block, 3, new ByteArrayInputStream(new byte[1])));
    assertThrows(
        ApiException.class,
        () -> manager.appendAhead(id, block - 1, 3, new ByteArrayInputStream(new byte[3])));
    assertEquals(0L, manager.get(id).get("offset"));
  }

  @Test
  public void pairedSafBeforePublish() throws Exception {
    PairingProvenance marks = new PairingProvenance(folder.newFolder());
    SharedFile file = repo.addSaf("content://sample", "example", 3, null, 0, marks::mark);
    assertTrue(marks.contains(file.id));
    assertFalse(file.canModify());
    assertThrows(
        IOException.class,
        () ->
            repo.addSaf(
                "content://fail",
                "private",
                2,
                null,
                0,
                key -> {
                  throw new IOException();
                }));
    assertEquals(1, repo.list().size());
    SharedFile open = repo.addSaf("content://second", "second", 2, null, 0);
    long revision = repo.revision();
    assertEquals(open.id, repo.addSaf("content://second", "second", 2, null, 0, marks::mark).id);
    assertTrue(marks.contains(open.id));
    assertTrue(repo.revision() > revision);
  }
}
