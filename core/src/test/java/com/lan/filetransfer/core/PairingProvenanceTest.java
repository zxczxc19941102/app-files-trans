package com.lan.filetransfer.core;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;
import static org.junit.Assert.*;

public class PairingProvenanceTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();

    @Test public void metadataPersistsAcrossRestartAndUnshareNeverDeletesReceivedFile()throws Exception {
        File metadata=folder.newFolder("metadata"),received=folder.newFile("received.bin");String id=SharedFile.newId();
        PairingProvenance provenance=new PairingProvenance(metadata);provenance.mark(id);assertTrue(provenance.contains(id));
        PairingProvenance reopened=new PairingProvenance(metadata);assertTrue(reopened.contains(id));reopened.removeAll(Collections.singleton(id));
        assertFalse(new PairingProvenance(metadata).contains(id));assertTrue(received.isFile());
    }

    @Test public void rejectsCorruptedPairingMetadataWithoutSilentlyClearingIt()throws Exception {
        File metadata=folder.newFolder("corrupt");File state=new File(metadata,"paired-shares.bin");Files.write(state.toPath(),new byte[]{1,2,3});
        try{new PairingProvenance(metadata);fail("corrupted metadata must be reported");}catch(IOException expected){assertTrue(expected.getMessage().contains("truncated"));}
        assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(state.toPath()));
    }
}
