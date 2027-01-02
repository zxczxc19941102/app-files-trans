package com.lan.filetransfer.core;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;
import static org.junit.Assert.*;

/** Real HTTP tests on the host JVM; these do not substitute for Android device acceptance. */
public class ReliableHttpTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();
    private SharedRepository repo;private TransferManager manager;private TransferServer server;private final AccessControl auth=new AccessControl();
    private final AtomicInteger opened=new AtomicInteger(),maxOpen=new AtomicInteger();
    private final Set<String> pairedIds=Collections.synchronizedSet(new HashSet<>());
    private String cookie="";private static final String HOST=System.getProperty("lan.test.host","127.0.0.1");
    @Before public void start()throws Exception{repo=new SharedRepository(folder.newFolder("received"),folder.newFolder("meta"));manager=new TransferManager(repo,folder.newFolder("tasks"),pairedIds::add);server=new TransferServer(new TransferServer.Access(){
        public SharedRepository repository(){return repo;}public TransferManager transfers(){return manager;}public AccessControl authorization(){return auth;}
        public void markPairedFile(String id){pairedIds.add(id);}public boolean pairedTransfer(SharedFile f){return pairedIds.contains(f.id);}
        public InputStream open(SharedFile f)throws IOException{int n=opened.incrementAndGet();maxOpen.accumulateAndGet(n,Math::max);return new FilterInputStream(new FileInputStream(repo.receivedFile(f))){public void close()throws IOException{super.close();opened.decrementAndGet();}};}
        public long length(SharedFile f)throws IOException{return repo.receivedFile(f).length();}public boolean available(SharedFile f){try{return repo.receivedFile(f).isFile();}catch(IOException e){return false;}}
        public InputStream asset(String name)throws IOException{return new FileInputStream(new File("../app/src/main/assets",name));}public Map<String,Object> status(){return TransferServer.map("running",true,"deviceName","JVM test host");}
    });server.start();}
    @Test public void queuedClientsDoNotSurviveRestart() throws Exception {
        List<Socket> sockets=new ArrayList<>();
        try{
            for(int i=0;i<12;i++) sockets.add(new Socket(HOST,12123));
            for(int i=0;i<100 && server.activeConnections()<12;i++)Thread.sleep(20);
            assertEquals(12,server.activeConnections());
            server.close();
            assertEquals(0,server.activeConnections());
            server.start();
            assertEquals(200,request("/api/health","GET").getResponseCode());
        }finally{for(Socket s:sockets)s.close();}
    }
    @Test public void restartDiscardsPreparedZipTickets() throws Exception {
        String id=create("empty",0);
        post("/api/transfers/"+id+"/complete",Collections.emptyMap(),200);
        Map<?,?> ticket=post("/api/files/zip",TransferServer.map("ids",Arrays.asList(id),"prepare",true),200);
        server.close();server.start();
        assertEquals(410,request((String)ticket.get("url"),"GET").getResponseCode());
    }
    @After public void stop(){server.close();}
    private HttpURLConnection request(String path,String method)throws Exception{HttpURLConnection c=(HttpURLConnection)new URL("http://"+HOST+":12123"+path).openConnection();c.setRequestMethod(method);c.setConnectTimeout(5000);c.setReadTimeout(30000);if(!cookie.isEmpty())c.setRequestProperty("Cookie",cookie);if(method.equals("POST")){c.setDoOutput(true);c.setRequestProperty("X-Lan-Request","1");}return c;}
    private static byte[] read(InputStream input)throws Exception{try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();}}
    private Map<?,?> result(HttpURLConnection c)throws Exception{return (Map<?,?>)Json.parse(new String(read(c.getResponseCode()<400?c.getInputStream():c.getErrorStream()),StandardCharsets.UTF_8));}
    private Map<?,?> post(String path,Object body,int code)throws Exception{HttpURLConnection c=request(path,"POST");byte[] data=Json.stringify(body).getBytes(StandardCharsets.UTF_8);try(OutputStream out=c.getOutputStream()){out.write(data);}assertEquals(path,code,c.getResponseCode());return result(c);}
    private String create(String name,long size)throws Exception{String id=SharedFile.newId();post("/api/transfers",TransferServer.map("uploadId",id,"name",name,"size",size,"fingerprint","sample"),201);return id;}
    private void chunk(String id,long offset,byte[] data,int code)throws Exception{HttpURLConnection c=request("/api/transfers/"+id+"/chunk?offset="+offset,"POST");try(OutputStream out=c.getOutputStream()){out.write(data);}assertEquals(code,c.getResponseCode());read(code>=400?c.getErrorStream():c.getInputStream());}
    @Test public void resumeAfterServiceStopIncludingZeroAndChineseNames()throws Exception{
        String id=create("中文 空格 😀.bin",6);chunk(id,0,new byte[]{1,2,3},200);server.close();server.start();chunk(id,0,new byte[]{1},409);chunk(id,3,new byte[]{4,5,6},200);post("/api/transfers/"+id+"/complete",Collections.emptyMap(),200);post("/api/transfers/"+id+"/complete",Collections.emptyMap(),200);
        assertArrayEquals(new byte[]{1,2,3,4,5,6},read(request("/api/files/"+id+"/download","GET").getInputStream()));String zero=create("空",0);post("/api/transfers/"+zero+"/complete",Collections.emptyMap(),200);assertEquals(2,repo.list().size());
    }
    @Test public void allSensitiveRoutesRequireAuthorizationAndRotationRevokesTickets()throws Exception{
        String id=create("secret-name",0);post("/api/transfers/"+id+"/complete",Collections.emptyMap(),200);String pairingCode="7304";auth.configure(pairingCode);cookie=auth.pair(pairingCode,"test-client").split(";",2)[0];
        Map<?,?> ticket=post("/api/files/zip",TransferServer.map("ids",Arrays.asList(id),"prepare",true),200);String old=pairingCode;cookie="";
        for(String path:Arrays.asList("/api/files","/api/status","/api/transfers","/api/transfers/"+id,"/api/files/"+id+"/download",(String)ticket.get("url"))){HttpURLConnection c=request(path,"GET");assertEquals(path,401,c.getResponseCode());assertFalse(new String(read(c.getErrorStream()),StandardCharsets.UTF_8).contains("secret-name"));}
        for(String path:Arrays.asList("/api/upload?name=x","/api/files/zip","/api/transfers","/api/transfers/"+id+"/complete","/api/transfers/"+id+"/chunk?offset=0","/api/transfers/"+id+"/pause","/api/transfers/"+id+"/cancel","/api/files/"+id+"/rename","/api/files/"+id+"/delete","/api/files/"+id+"/unshare"))post(path,Collections.emptyMap(),401);
        assertEquals(200,request("/","GET").getResponseCode());assertEquals(200,request("/api/health","GET").getResponseCode()); UUID.fromString((String)result(request("/api/health","GET")).get("installId"));
        HttpURLConnection pairing=request("/api/auth","POST");byte[] bytes=Json.stringify(TransferServer.map("token",old)).getBytes(StandardCharsets.UTF_8);pairing.setFixedLengthStreamingMode(bytes.length);try(OutputStream out=pairing.getOutputStream()){out.write(bytes);}assertEquals(200,pairing.getResponseCode());cookie=pairing.getHeaderField("Set-Cookie").split(";",2)[0];read(pairing.getInputStream());assertEquals(200,request("/api/files","GET").getResponseCode());
        auth.configure(AccessControl.newPairingCode());assertEquals(401,request("/api/files","GET").getResponseCode());assertEquals(401,request((String)ticket.get("url"),"GET").getResponseCode());
    }
    @Test public void disablingPairingHidesProtectedFilesAndTasksUntilReenabled()throws Exception{
        String normal=create("ordinary.txt",0);post("/api/transfers/"+normal+"/complete",Collections.emptyMap(),200);
        auth.configure("7304");cookie=auth.pair("7304","first").split(";",2)[0];String oldRevision=auth.revision();
        String id=create("protected.bin",3);chunk(id,0,new byte[]{1,2,3},200);post("/api/transfers/"+id+"/complete",Collections.emptyMap(),200);
        HttpURLConnection legacy=request("/api/upload?name=protected-legacy.bin","POST");try(OutputStream out=legacy.getOutputStream()){out.write(7);}
        assertEquals(201,legacy.getResponseCode());String legacyId=(String)((Map<?,?>)result(legacy).get("file")).get("id");
        String partial=create("protected-incomplete",2);chunk(partial,0,new byte[]{7},200);
        Map<?,?> ticket=post("/api/files/zip",TransferServer.map("ids",Arrays.asList(id),"prepare",true),200);
        auth.configure("");HttpURLConnection stale=request("/api/files","GET");stale.setRequestProperty("X-Lan-Auth-Revision",oldRevision);assertEquals(401,stale.getResponseCode());assertEquals("AUTH_CHANGED",result(stale).get("code"));
        cookie="";assertEquals(1,((List<?>)result(request("/api/files","GET")).get("files")).size());
        for(String hidden:Arrays.asList(id,legacyId)){
            assertEquals(404,request("/api/files/"+hidden+"/download","GET").getResponseCode());
            post("/api/files/"+hidden+"/delete",Collections.emptyMap(),404);assertTrue(repo.receivedFile(repo.get(hidden)).isFile());
        }
        assertEquals(404,request("/api/transfers/"+partial,"GET").getResponseCode());chunk(partial,1,new byte[]{8},404);
        post("/api/files/zip",TransferServer.map("ids",Arrays.asList(id)),404);
        assertEquals(410,request((String)ticket.get("url"),"GET").getResponseCode());assertEquals(200,request("/api/files/"+normal+"/download","GET").getResponseCode());
        auth.configure("1700");cookie=auth.pair("1700","second").split(";",2)[0];assertEquals(3,((List<?>)result(request("/api/files","GET")).get("files")).size());
        assertArrayEquals(new byte[]{1,2,3},read(request("/api/files/"+id+"/download","GET").getInputStream()));chunk(partial,1,new byte[]{8},200);
    }
    @Test public void zipUsesOnlyOneOpenStreamAndRangeSeeksReceivedFiles()throws Exception{
        List<String> ids=new ArrayList<>();for(int i=0;i<12;i++){String id=create("same.txt",4);chunk(id,0,new byte[]{0,1,2,3},200);post("/api/transfers/"+id+"/complete",Collections.emptyMap(),200);ids.add(id);}
        HttpURLConnection range=request("/api/files/"+ids.get(0)+"/download","GET");range.setRequestProperty("Range","bytes=2-3");assertEquals(206,range.getResponseCode());assertArrayEquals(new byte[]{2,3},read(range.getInputStream()));assertEquals("Received ranges must use positional path, not Access.open",0,maxOpen.get());
        HttpURLConnection zip=request("/api/files/zip","POST");byte[] data=Json.stringify(TransferServer.map("ids",ids)).getBytes(StandardCharsets.UTF_8);zip.setFixedLengthStreamingMode(data.length);try(OutputStream out=zip.getOutputStream()){out.write(data);}assertEquals(200,zip.getResponseCode());int count=0;try(ZipInputStream in=new ZipInputStream(zip.getInputStream(),StandardCharsets.UTF_8)){while(in.getNextEntry()!=null){count++;assertArrayEquals(new byte[]{0,1,2,3},readEntry(in));}}assertEquals(12,count);assertEquals(1,maxOpen.get());assertEquals(0,opened.get());
    }
    private byte[] readEntry(InputStream in)throws IOException{ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[32];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();}
    @Test public void revisionPollingAndMutationsRemainOriginProtected()throws Exception{
        String id=create("empty",0);post("/api/transfers/"+id+"/complete",Collections.emptyMap(),200);Map<?,?> initial=result(request("/api/files","GET"));Map<?,?> same=result(request("/api/files?revision="+initial.get("revision"),"GET"));assertEquals(Boolean.TRUE,same.get("unchanged"));assertNull(same.get("files"));
        try(Socket socket=new Socket(HOST,12123)){socket.setSoTimeout(5000);socket.getOutputStream().write(("POST /api/transfers/"+id+"/pause HTTP/1.1\r\nHost: "+HOST+":12123\r\nOrigin: http://attacker.test\r\nX-Lan-Request: 1\r\nContent-Length: 0\r\n\r\n").getBytes(StandardCharsets.US_ASCII));assertTrue(new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII)).readLine().contains("403"));}
    }
    @Test public void resumable256MiBAcrossRepositoryReconstructionUnder64MiBHeap()throws Exception{
        long size=256L*1024*1024;String id=create("resumable-256MiB.bin",size);byte[] block=new byte[1024*1024];new Random(12123).nextBytes(block);java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
        for(long offset=0;offset<size;offset+=block.length){
            if(offset==size/2){server.close();repo=new SharedRepository(repo.root(),new File(folder.getRoot(),"meta"));manager=new TransferManager(repo,new File(folder.getRoot(),"tasks"));server.start();assertEquals(offset,((Number)manager.get(id).get("offset")).longValue());}
            chunk(id,offset,block,200);digest.update(block);
        }
        StringBuilder hash=new StringBuilder();for(byte b:digest.digest())hash.append(String.format(java.util.Locale.ROOT,"%02x",b&255));post("/api/transfers/"+id+"/complete",TransferServer.map("sha256",hash.toString()),200);
        assertEquals(size,repo.get(id).size);assertTrue(Runtime.getRuntime().maxMemory()<size);assertEquals(hash.toString(),manager.get(id).get("sha256"));
        HttpURLConnection tail=request("/api/files/"+id+"/download","GET");tail.setRequestProperty("Range","bytes="+(size-block.length)+"-");assertEquals(206,tail.getResponseCode());assertArrayEquals(block,read(tail.getInputStream()));
    }

}
