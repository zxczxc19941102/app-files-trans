package com.lan.filetransfer.core;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

/** Recovery and policy tests run against the same Java classes shipped in the APK. */
public class ReliabilityTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();
    private SharedRepository repo;private TransferManager manager;private File metadata,tasks;
    @Before public void setup()throws Exception{metadata=folder.newFolder("meta");tasks=folder.newFolder("tasks");repo=new SharedRepository(folder.newFolder("received"),metadata);manager=new TransferManager(repo,tasks);}
    private String create(String name,long size)throws Exception{String id=SharedFile.newId();manager.create(TransferServer.map("uploadId",id,"name",name,"size",size,"fingerprint","sample"));return id;}
    private void expect(String code,Operation op)throws Exception{try{op.run();fail("Expected "+code);}catch(ApiException e){assertEquals(code,e.code);}}
    private interface Operation{void run()throws Exception;}
    @Test public void explicitStopBlocksAutomaticServiceLaunch(){assertTrue(ServicePolicy.automaticLaunchAllowed(false));assertFalse(ServicePolicy.automaticLaunchAllowed(true));}
    @Test public void acknowledgedChunksSurviveRestartAndDuplicateCompletion()throws Exception{
        String id=create("中文 😀.txt",6);manager.append(id,0,3,new ByteArrayInputStream(new byte[]{1,2,3}));
        repo=new SharedRepository(repo.root(),metadata);manager=new TransferManager(repo,tasks);assertEquals(3L,manager.get(id).get("offset"));assertEquals("PAUSED",manager.get(id).get("state"));
        manager.append(id,3,3,new ByteArrayInputStream(new byte[]{4,5,6}));manager.action(id,"complete",Collections.emptyMap());manager.action(id,"complete",Collections.emptyMap());
        assertEquals(1,repo.list().size());assertEquals(id,repo.list().get(0).id);assertArrayEquals(new byte[]{1,2,3,4,5,6},Files.readAllBytes(repo.receivedFile(repo.get(id)).toPath()));
        manager=new TransferManager(new SharedRepository(repo.root(),metadata),tasks);assertEquals("COMPLETED",manager.get(id).get("state"));
    }
    @Test public void disconnectedChunkRollsBackWithoutDiscardingConfirmedBytes()throws Exception{
        String id=create("断线.bin",10);manager.append(id,0,4,new ByteArrayInputStream(new byte[]{1,2,3,4}));
        try{manager.append(id,4,6,new ByteArrayInputStream(new byte[]{5,6}));fail();}catch(EOFException expected){}
        assertEquals(4L,manager.get(id).get("offset"));assertEquals(4,new File(repo.root(),".resume-"+id+".part").length());assertTrue(repo.list().isEmpty());
        manager=new TransferManager(repo,tasks);assertEquals(4L,manager.get(id).get("offset"));
    }
    @Test public void unacknowledgedTailTruncatedOnCrashRecovery()throws Exception{
        String id=create("tail",5);manager.append(id,0,2,new ByteArrayInputStream(new byte[]{1,2}));File part=new File(repo.root(),".resume-"+id+".part");try(FileOutputStream out=new FileOutputStream(part,true)){out.write(new byte[]{3,4});}
        manager=new TransferManager(repo,tasks);assertEquals(2,part.length());
    }
    @Test public void missingOrShortPartNeverFillsAcknowledgedBytesWithZeros()throws Exception{
        for(boolean missing:new boolean[]{true,false}){
            String id=create("partial.bin",4);
            manager.append(id,0,2,new ByteArrayInputStream(new byte[]{11,22}));
            Path part=new File(repo.root(),".resume-"+id+".part").toPath();
            if(missing)Files.delete(part);else Files.write(part,new byte[]{11});
            manager=new TransferManager(repo,tasks);
            assertEquals("FAILED",manager.get(id).get("state"));
            for(int attempt=0;attempt<2;attempt++){
                expect("PART_DAMAGED",()->manager.append(id,2,2,new ByteArrayInputStream(new byte[]{33,44})));
                assertEquals(2L,manager.get(id).get("offset"));
                assertEquals(0,manager.active());
                if(missing)assertFalse(Files.exists(part));else assertArrayEquals(new byte[]{11},Files.readAllBytes(part));
            }
            expect("UPLOAD_INCOMPLETE",()->manager.action(id,"complete",Collections.emptyMap()));
            assertTrue(repo.list().isEmpty());
            manager.action(id,"cancel",Collections.emptyMap());
            assertFalse(Files.exists(part));
        }
    }
    @Test public void acknowledgedChunkDoesNotDoubleCountProgress()throws Exception{
        String id=create("progress.bin",3);
        Map<String,Object> ack=manager.append(id,0,3,new ByteArrayInputStream(new byte[]{1,2,3}));
        assertEquals(3L,ack.get("offset"));
        assertEquals(0L,ack.get("inFlight"));
        assertEquals(0L,ack.get("speed"));
        assertEquals(manager.get(id),ack);
    }
    @Test public void emptyPauseCancelAndExpiredCleanup()throws Exception{
        String empty=create("空.txt",0);manager.action(empty,"complete",Collections.emptyMap());assertEquals(0,repo.get(empty).size);
        String id=create("cancel",10);manager.action(id,"pause",Collections.emptyMap());manager.action(id,"cancel",Collections.emptyMap());assertFalse(new File(repo.root(),".resume-"+id+".part").exists());
        expect("TASK_CLOSED",()->manager.append(id,0,1,new ByteArrayInputStream(new byte[]{0})));
        String expired=create("expired",1);File orphan=new File(repo.root(),".resume-"+SharedFile.newId()+".part");assertTrue(orphan.createNewFile());
        manager.cleanup(System.currentTimeMillis()+TransferManager.TTL+10000);expect("TASK_NOT_FOUND",()->manager.get(expired));assertFalse(orphan.exists());assertEquals(1,repo.list().size());
    }
    @Test public void conflictingIdsOffsetBoundsAndFullHashValidation()throws Exception{
        String id=create("a",1);expect("UPLOAD_ID_CONFLICT",()->manager.create(TransferServer.map("uploadId",id,"name","b","size",1,"fingerprint","sample")));
        expect("OFFSET_MISMATCH",()->manager.append(id,1,1,new ByteArrayInputStream(new byte[1])));
        expect("INVALID_CHUNK",()->manager.append(id,0,2,new ByteArrayInputStream(new byte[2])));
        expect("UPLOAD_INCOMPLETE",()->manager.action(id,"complete",Collections.emptyMap()));
        manager.append(id,0,1,new ByteArrayInputStream(new byte[]{42}));expect("HASH_MISMATCH",()->manager.action(id,"complete",TransferServer.map("sha256","wrong")));assertTrue(repo.list().isEmpty());
        String hash=TransferManager.digest(new File(repo.root(),".resume-"+id+".part"));manager.action(id,"complete",TransferServer.map("sha256",hash));assertEquals(hash,manager.get(id).get("sha256"));
    }
    @Test public void twoUploadSlotsAndSameIdCannotRace()throws Exception{
        String a=create("a",1),b=create("b",1),c=create("c",1);CountDownLatch entered=new CountDownLatch(2),release=new CountDownLatch(1);ExecutorService pool=Executors.newFixedThreadPool(2);
        InputStream blocked=new InputStream(){public int read()throws IOException{throw new IOException("unused");}public int read(byte[] bytes,int off,int len)throws IOException{entered.countDown();try{if(!release.await(5,TimeUnit.SECONDS))throw new IOException("timeout");}catch(InterruptedException e){throw new IOException(e);}bytes[off]=1;return 1;}};
        try{Future<?> fa=pool.submit(()->{try{manager.append(a,0,1,blocked);}catch(IOException e){throw new UncheckedIOException(e);}}),fb=pool.submit(()->{try{manager.append(b,0,1,blocked);}catch(IOException e){throw new UncheckedIOException(e);}});
            assertTrue(entered.await(5,TimeUnit.SECONDS));assertEquals(2,manager.active());expect("UPLOAD_BUSY",()->manager.append(c,0,1,new ByteArrayInputStream(new byte[1])));expect("UPLOAD_BUSY",()->manager.append(a,0,1,new ByteArrayInputStream(new byte[1])));expect("TASK_BUSY",()->manager.action(a,"cancel",Collections.emptyMap()));release.countDown();fa.get();fb.get();assertEquals(0,manager.active());
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test public void crashBetweenAtomicRenameAndMetadataCommitRecovers()throws Exception{
        String id=create("journal.txt",3);manager.append(id,0,3,new ByteArrayInputStream(new byte[]{1,2,3}));
        File record=new File(tasks,id+".json");@SuppressWarnings("unchecked") Map<String,Object> data=(Map<String,Object>)Json.parse(Files.readString(record.toPath()));data.put("state","COMMITTING");data.put("destination","journal.txt");Files.writeString(record.toPath(),Json.stringify(data));
        Files.move(new File(repo.root(),".resume-"+id+".part").toPath(),new File(repo.root(),"journal.txt").toPath(),StandardCopyOption.ATOMIC_MOVE);
        manager=new TransferManager(repo,tasks);assertEquals("COMPLETED",manager.get(id).get("state"));assertEquals(1,repo.list().size());assertEquals(3,repo.get(id).size);
    }
    @Test public void corruptedTaskDoesNotEraseOtherRecords()throws Exception{
        String good=create("good",0);String bad=SharedFile.newId();File record=new File(tasks,bad+".json");Files.writeString(record.toPath(),"bad-json");manager=new TransferManager(repo,tasks);
        assertEquals(good,manager.get(good).get("uploadId"));assertFalse(manager.warning().isEmpty());assertEquals("bad-json",Files.readString(record.toPath()));
        expect("TASK_CORRUPTED",()->manager.create(TransferServer.map("uploadId",bad,"name","a","size",0,"fingerprint","x")));
    }
    @Test public void optionalAuthorizationSessionAndRotation()throws Exception{
        AccessControl auth=new AccessControl();assertTrue(auth.allowed(null,null));String token="0042";auth.configure(token);assertFalse(auth.allowed(null,null));assertFalse(auth.allowed("Bearer "+token,null));expect("PAIRING_FAILED",()->auth.pair("bad","192.0.2.1"));String cookie=auth.pair(token,"192.0.2.1");assertTrue(auth.allowed(null,cookie));auth.configure("9051");assertFalse(auth.allowed(null,cookie));assertFalse(auth.allowed("Bearer "+token,null));
    }
    @Test public void userIntentAndNetworkRecoveryPolicy() {
        assertEquals(ServicePolicy.State.STOPPED,ServicePolicy.evaluate(false,true,false,true));assertEquals(ServicePolicy.State.WAITING_NETWORK,ServicePolicy.evaluate(true,false,false,true));assertEquals(ServicePolicy.State.RECOVERING,ServicePolicy.evaluate(true,true,false,true));assertEquals(ServicePolicy.State.RUNNING,ServicePolicy.evaluate(true,true,true,true));assertEquals(ServicePolicy.State.STOPPED,ServicePolicy.evaluate(false,true,true,true));
        assertFalse(ServicePolicy.holdLocks(false,true,true,2));assertFalse(ServicePolicy.holdLocks(true,false,true,2));assertFalse(ServicePolicy.holdLocks(true,true,false,0));assertTrue(ServicePolicy.holdLocks(true,true,false,1));assertTrue(ServicePolicy.holdLocks(true,true,true,0));
    }
    @Test public void legacyAndResumableShareTheSameTwoSlots()throws Exception{
        String id=create("limit",1);assertTrue(manager.reserveLegacyUpload());assertTrue(manager.reserveLegacyUpload());
        try{expect("UPLOAD_BUSY",()->manager.append(id,0,1,new ByteArrayInputStream(new byte[1])));}finally{manager.releaseLegacyUpload();manager.releaseLegacyUpload();}
        manager.append(id,0,1,new ByteArrayInputStream(new byte[1]));assertEquals(1L,manager.get(id).get("offset"));
    }
    @Test public void pairingCodesAreExactlyFourAsciiDigitsAndKeepLeadingZeroes(){
        for(int i=0;i<1000;i++){String code=AccessControl.newPairingCode();assertTrue(code,AccessControl.isPairingCode(code));}
        assertTrue(AccessControl.isPairingCode("0042"));assertFalse(AccessControl.isPairingCode("042"));assertFalse(AccessControl.isPairingCode("12345"));assertFalse(AccessControl.isPairingCode("12a4"));
        assertTrue("session secret remains distinct from short pairing code",AccessControl.newToken().length()>4);
    }
    @Test public void pairingFailuresAreRateLimitedPerRemoteAddressAndRecoverAfterCooldown()throws Exception{
        java.util.concurrent.atomic.AtomicLong now=new java.util.concurrent.atomic.AtomicLong(1000);AccessControl auth=new AccessControl(now::get);auth.configure("0420");
        for(int i=0;i<4;i++)expect("PAIRING_FAILED",()->auth.pair("0000","192.0.2.10"));
        expect("PAIRING_RATE_LIMIT",()->auth.pair("0000","192.0.2.10"));expect("PAIRING_RATE_LIMIT",()->auth.pair("0420","192.0.2.10"));
        String other=auth.pair("0420","192.0.2.11");assertTrue(auth.allowed(null,other));now.addAndGet(60_001);assertTrue(auth.allowed(null,auth.pair("0420","192.0.2.10")));
    }    @Test public void pairedUploadCompletionPersistsOriginAndRunsMarker()throws Exception{
        List<String> marked=new ArrayList<>();manager=new TransferManager(repo,tasks,marked::add);String id=SharedFile.newId();
        manager.create(TransferServer.map("uploadId",id,"name","paired.bin","size",3,"fingerprint","sample","_pairedTransfer",true,"deviceName","realme"));
        assertTrue((Boolean)manager.get(id).get("pairedTransfer"));manager.append(id,0,3,new ByteArrayInputStream(new byte[]{4,5,6}));
        manager.action(id,"complete",Collections.emptyMap());assertEquals(Collections.singletonList(id),marked);assertEquals(id,repo.list().get(0).id);
    }
    @Test public void pairingTransitionPausesExistingWorkAndBlocksNewPairedUploads()throws Exception{
        String paired=SharedFile.newId();manager.create(TransferServer.map("uploadId",paired,"name","partial.bin","size",4,"fingerprint","sample","_pairedTransfer",true));
        manager.append(paired,0,2,new ByteArrayInputStream(new byte[]{1,2}));assertEquals(0,manager.pausePairedUploads());assertEquals("PAUSED",manager.get(paired).get("state"));
        String rejected=SharedFile.newId();expect("PAIRING_TRANSITION",()->manager.create(TransferServer.map("uploadId",rejected,"name","blocked.bin","size",0,"fingerprint","x","_pairedTransfer",true)));
        assertFalse(manager.reserveLegacyUpload(true));manager.finishPairingTransition();assertTrue(manager.reserveLegacyUpload(true));manager.releaseLegacyUpload(true);
        String unpaired=SharedFile.newId();manager.create(TransferServer.map("uploadId",unpaired,"name","allowed.bin","size",0,"fingerprint","x"));assertFalse((Boolean)manager.get(unpaired).get("pairedTransfer"));
    }
    @Test public void sessionExpiresWithoutLeakingAnyCredentials()throws Exception{
        java.util.concurrent.atomic.AtomicLong now=new java.util.concurrent.atomic.AtomicLong(1);AccessControl auth=new AccessControl(now::get);String token="1700";auth.configure(token);String cookie=auth.pair(token,"192.0.2.2");assertTrue(auth.allowed(null,cookie));now.addAndGet(12L*60*60*1000+1);assertFalse(auth.allowed(null,cookie));
    }

    @Test public void finalAcknowledgementFailureRemainsIdempotentlyRecoverable()throws Exception{
        String id=create("ack-failure",0);Map<String,Object> record=manager.get(id);record.put("state","COMMITTING");record.put("destination","ack-failure");Files.writeString(new File(tasks,id+".json").toPath(),Json.stringify(record),StandardCharsets.UTF_8);
        Path blocked=new File(tasks,id+".new").toPath();Files.createDirectory(blocked);manager=new TransferManager(repo,tasks);assertEquals("COMMITTING",manager.get(id).get("state"));assertEquals(1,repo.list().size());expect("COMMIT_IN_PROGRESS",()->manager.action(id,"cancel",Collections.emptyMap()));
        Files.delete(blocked);assertEquals("COMPLETED",manager.action(id,"complete",Collections.emptyMap()).get("state"));assertEquals(1,repo.list().size());
    }

    @Test public void pairedUploadOriginPersistsAcrossTaskManagerRestart()throws Exception{
        String id=SharedFile.newId();manager.create(TransferServer.map("uploadId",id,"name","paired.bin","size",3,"fingerprint","sample","_pairedTransfer",true));manager.append(id,0,3,new ByteArrayInputStream(new byte[]{3,4,5}));
        List<String> marked=new ArrayList<>();manager=new TransferManager(repo,tasks,marked::add);assertTrue((Boolean)manager.get(id).get("pairedTransfer"));manager.action(id,"complete",Collections.emptyMap());
        assertEquals(Collections.singletonList(id),marked);assertEquals(SharedFile.Source.RECEIVED,repo.get(id).source);
    }
    @Test public void pairingTransitionPausesExistingPairedAndLetsOrdinaryUploadsContinue()throws Exception{
        String paired=SharedFile.newId();manager.create(TransferServer.map("uploadId",paired,"name","partial.bin","size",4,"fingerprint","sample","_pairedTransfer",true));
        manager.append(paired,0,2,new ByteArrayInputStream(new byte[]{1,2}));assertEquals(0,manager.pausePairedUploads());assertEquals("PAUSED",manager.get(paired).get("state"));
        String ordinary=SharedFile.newId();Map<String,Object> created=manager.create(TransferServer.map("uploadId",ordinary,"name","ordinary.bin","size",1,"fingerprint","sample"));assertEquals("WAITING",created.get("state"));manager.finishPairingTransition();
    }
    @Test public void pairingRevisionChangesOnlyWhenPolicyChanges(){AccessControl auth=new AccessControl();String initial=auth.revision();auth.configure("");assertEquals(initial,auth.revision());auth.configure("1234");assertNotEquals(initial,auth.revision());String active=auth.revision();auth.configure("1234");assertEquals(active,auth.revision());auth.configure("");assertNotEquals(active,auth.revision());}
    @Test public void udpDiscoveryAcceptsValidPeerAndExpiresStalePeers(){long[] now={1000};LanDeviceDiscovery.Registry registry=new LanDeviceDiscovery.Registry("00000000-0000-0000-0000-000000000001",()->now[0]);String encoded=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("realme RMX8899".getBytes(StandardCharsets.UTF_8));byte[] packet=("LFT1\t00000000-0000-0000-0000-000000000002\t12123\t"+encoded).getBytes(StandardCharsets.UTF_8);
        assertTrue(registry.accept(packet,packet.length,"192.168.10.20"));assertEquals("realme RMX8899",registry.snapshot().get(0).deviceName);assertFalse(registry.accept(packet,packet.length,"127.0.0.1"));byte[] oversize=new byte[513];assertFalse(registry.accept(oversize,oversize.length,"192.168.10.20"));now[0]+=LanDeviceDiscovery.PEER_TTL_MS+1;assertTrue(registry.snapshot().isEmpty());}
    @Test public void udpDiscoveryRejectsMalformedPacketAndSelfAnnouncement(){LanDeviceDiscovery.Registry registry=new LanDeviceDiscovery.Registry("00000000-0000-0000-0000-000000000001",()->500L);byte[] own="LFT1\t00000000-0000-0000-0000-000000000001\t12123\tYW5kcm9pZA".getBytes(StandardCharsets.UTF_8);assertFalse(registry.accept(own,own.length,"192.168.10.9"));byte[] malformed="LFT1\tbad\t9\t!".getBytes(StandardCharsets.UTF_8);assertFalse(registry.accept(malformed,malformed.length,"192.168.10.9"));}

}
