package com.lan.filetransfer.core;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class CoreTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private SharedRepository repo;
    @Before public void setUp()throws Exception{repo=new SharedRepository(temp.newFolder("Received"),temp.newFolder("metadata"));}
    private SharedFile upload(String name,byte[] bytes)throws Exception{try(SharedRepository.Upload task=repo.beginUpload(name,bytes.length)){return task.receive(new ByteArrayInputStream(bytes));}}
    @Test public void cleanChineseSpacesEmojiAndExtensions(){assertEquals("中文 空格😀.tar.gz",FileNames.clean("中文 空格😀.tar.gz"));}
    @Test public void cleanDangerousNames(){String name=FileNames.clean("../../a\\b:?.txt");assertFalse(name.contains("/"));assertFalse(name.contains("\\"));assertFalse(name.contains(":"));assertEquals("未命名文件",FileNames.clean("..."));assertEquals("_CON.txt",FileNames.clean("CON.txt"));assertEquals("a.part.file",FileNames.clean("a.part"));}
    @Test public void filenameBoundPreservesEmoji(){String value=FileNames.clean(String.join("",Collections.nCopies(200,"😀")));assertTrue(value.getBytes(StandardCharsets.UTF_8).length<=180);assertFalse(Character.isHighSurrogate(value.charAt(value.length()-1)));}
    @Test public void autoRenamePreservesFinalExtension()throws Exception{SharedFile a=upload("同名.tar.gz",new byte[]{1}),b=upload("同名.tar.gz",new byte[]{2});assertEquals("同名.tar.gz",a.displayName);assertEquals("同名.tar(1).gz",b.displayName);assertNotEquals(a.id,b.id);assertEquals(1,Files.readAllBytes(repo.receivedFile(a).toPath())[0]);}
    @Test public void formatSize(){assertEquals("0 B",FileNames.size(0));assertEquals("1023 B",FileNames.size(1023));assertEquals("1.0 KB",FileNames.size(1024));assertEquals("1.0 GB",FileNames.size(1073741824L));assertEquals("未知大小",FileNames.size(-1));}
    @Test public void canonicalTraversalRejected()throws Exception{for(String name:new String[]{"../x","/etc/passwd","a/b","..","a\\b"})try{FileNames.confined(repo.root(),name);fail(name);}catch(ApiException expected){assertEquals(400,expected.status);}}
    @Test public void symlinkEscapeRejectedWhenSupported()throws Exception{Path outside=temp.newFile("outside").toPath();try{Files.createSymbolicLink(new File(repo.root(),"link").toPath(),outside);}catch(FileSystemException|UnsupportedOperationException e){Assume.assumeNoException("Windows未授予创建符号链接权限",e);}try{FileNames.confined(repo.root(),"link");fail();}catch(ApiException expected){assertEquals(403,expected.status);}}
    @Test public void rangeForms()throws Exception{assertRange(null,10,0,9);assertRange("bytes=0-4",10,0,4);assertRange("bytes=5-",10,5,9);assertRange("bytes=-3",10,7,9);assertRange("bytes=8-500",10,8,9);assertRange("bytes=-500",10,0,9);assertEquals(0,ByteRange.parse(null,0).length);}
    private void assertRange(String header,long size,long start,long end)throws Exception{ByteRange r=ByteRange.parse(header,size);assertEquals(start,r.start);assertEquals(end,r.end);assertEquals(end-start+1,r.length);}
    @Test public void invalidRanges()throws Exception{for(String header:new String[]{"bytes=10-","bytes=8-2","bytes=-0","bytes=0-1,3-4","items=0-1","bytes=9223372036854775808-","bytes=+1-2","bytes=-","bytes=--1"})try{ByteRange.parse(header,10);fail(header);}catch(ApiException e){assertEquals(416,e.status);}try{ByteRange.parse("bytes=0-",0);fail();}catch(ApiException e){assertEquals(416,e.status);}}
    @Test public void stableIdsPersistAndDoNotUseIndexes()throws Exception{SharedFile a=upload("a",new byte[]{1}),b=upload("b",new byte[]{2});repo.unshare(a.id);SharedRepository reopened=new SharedRepository(repo.root(),temp.getRoot().toPath().resolve("metadata").toFile());assertEquals(b.id,reopened.list().get(0).id);assertEquals("b",reopened.get(b.id).displayName);try{reopened.get("0");fail();}catch(ApiException e){assertEquals(400,e.status);}}
    @Test public void safReadOnlyButCanUnshare()throws Exception{SharedFile saf=repo.addSaf("content://test/1","SAF test",1,"text/plain",0);assertFalse(saf.canModify());try{repo.rename(saf.id,"other");fail();}catch(ApiException e){assertEquals(403,e.status);}try{repo.delete(saf.id);fail();}catch(ApiException e){assertEquals(403,e.status);}repo.unshare(saf.id);assertTrue(repo.list().isEmpty());}
    @Test public void failedUploadCleansPart()throws Exception{try(SharedRepository.Upload task=repo.beginUpload("broken",100)){task.receive(new ByteArrayInputStream(new byte[]{1}));fail();}catch(ApiException e){assertEquals("UPLOAD_INCOMPLETE",e.code);}assertEquals(0,Objects.requireNonNull(repo.root().listFiles()).length);assertTrue(repo.list().isEmpty());}
    @Test public void abandonedUploadNeverPublishes()throws Exception{try(SharedRepository.Upload task=repo.beginUpload("empty",0)){assertTrue(repo.list().isEmpty());}assertTrue(repo.list().isEmpty());assertEquals(0,Objects.requireNonNull(repo.root().listFiles()).length);}
    @Test public void emptyFileIsARealSuccessfulFile()throws Exception{SharedFile f=upload("empty.txt",new byte[0]);assertEquals(0,f.size);assertTrue(repo.receivedFile(f).isFile());assertFalse(f.location.endsWith(".part"));}
    @Test public void leasePreventsMutation()throws Exception{SharedFile f=upload("busy",new byte[]{1});try(SharedRepository.Lease ignored=repo.lease(f.id)){try{repo.delete(f.id);fail();}catch(ApiException e){assertEquals(409,e.status);}try{repo.unshare(f.id);fail();}catch(ApiException e){assertEquals(409,e.status);}}repo.delete(f.id);assertTrue(repo.list().isEmpty());}
    @Test public void pairedUploadAndExplicitLocalDeleteHaveDifferentEffects()throws Exception{
        SharedFile paired;try(SharedRepository.Upload task=repo.beginUpload("paired source.bin",3,id->{})){paired=task.receive(new ByteArrayInputStream(new byte[]{1,2,3}));}
        assertTrue(paired.canModify());assertEquals(SharedFile.Source.RECEIVED,paired.source);assertTrue(paired.json(true).containsKey("sourceType"));
        File received=repo.receivedFile(paired);assertTrue(received.isFile());assertEquals(1,repo.unshareIds(Collections.singleton(paired.id)));assertTrue(received.isFile());
        SharedFile removable=upload("delete local.txt",new byte[]{9});File local=repo.receivedFile(removable);repo.delete(removable.id);assertFalse(local.exists());assertTrue(repo.list().isEmpty());
    }
    @Test public void unshareIdsChangesOnlyMatchingStableIdentities()throws Exception{
        SharedFile first=upload("first",new byte[]{1}),second=upload("second",new byte[]{2});assertEquals(1,repo.unshareIds(Collections.singleton(first.id)));
        assertEquals(Collections.singletonList(second.id),Arrays.asList(repo.list().get(0).id));assertTrue(repo.receivedFile(first).isFile());assertTrue(repo.receivedFile(second).isFile());
    }
    @Test public void unshareDoesNotDeleteOriginal()throws Exception{SharedFile f=upload("preserve",new byte[]{1});File actual=repo.receivedFile(f);repo.unshare(f.id);assertTrue(actual.isFile());SharedFile newer=upload("preserve",new byte[]{2});assertEquals("preserve(1)",newer.displayName);}
    @Test public void corruptionRecoversLastValidBackup()throws Exception{SharedFile first=upload("first",new byte[]{1});upload("second",new byte[]{2});File metadata=new File(temp.getRoot(),"metadata");Files.write(new File(metadata,"shares.bin").toPath(),new byte[]{1,2});SharedRepository recovered=new SharedRepository(repo.root(),metadata);assertEquals(1,recovered.list().size());assertEquals(first.id,recovered.list().get(0).id);assertFalse(recovered.warning().isEmpty());}
    @Test public void corruptionWithoutBackupDoesNotSilentlyClear()throws Exception{upload("first",new byte[]{1});File state=new File(temp.getRoot(),"metadata/shares.bin");Files.write(state.toPath(),new byte[]{0});try{new SharedRepository(repo.root(),state.getParentFile());fail();}catch(IOException expected){assertTrue(state.exists());}}
    @Test public void interruptedTrashTransactionRestored()throws Exception{SharedFile f=upload("restore",new byte[]{1});Files.move(repo.receivedFile(f).toPath(),new File(repo.root(),".delete-"+f.id+".part").toPath());SharedRepository recovered=new SharedRepository(repo.root(),new File(temp.getRoot(),"metadata"));assertTrue(recovered.receivedFile(recovered.get(f.id)).isFile());}
    @Test public void metadataWriteFailureRollsBackFinalFile()throws Exception{File obstacle=new File(temp.getRoot(),"metadata/shares.new");assertTrue(obstacle.mkdir());try{upload("cannot-persist",new byte[]{1});fail();}catch(IOException expected){assertTrue(repo.list().isEmpty());assertEquals(0,Objects.requireNonNull(repo.root().listFiles()).length);}}
    @Test public void jsonRoundTripAndInvalidInput()throws Exception{Map<String,Object> map=TransferServer.map("name","中文\n\"😀","list",Arrays.asList("a",true,1L));Map<?,?> result=(Map<?,?>)Json.parse(Json.stringify(map));assertEquals(map,result);for(String value:new String[]{"{","{\"a\":1,\"a\":2}","[1,]","{\"a\":\"\n\"}"})try{Json.parse(value);fail(value);}catch(ApiException expected){assertEquals(400,expected.status);}}
}
