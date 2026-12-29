package com.lan.filetransfer.core;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

/** Real loopback HTTP tests of the identical Java server embedded in the APK, not an Android claim. */
public class HttpIntegrationTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private SharedRepository repo;private TransferServer server;
    private static final String HOST=System.getProperty("lan.test.host","127.0.0.1");
    @Before public void start()throws Exception{
        repo=new SharedRepository(temp.newFolder("Received"),temp.newFolder("state"));
        server=new TransferServer(new TransferServer.Access(){
            public SharedRepository repository(){return repo;}
            public InputStream open(SharedFile f)throws IOException{return new FileInputStream(repo.receivedFile(f));}
            public long length(SharedFile f)throws IOException{return repo.receivedFile(f).length();}
            public boolean available(SharedFile f){try{return repo.receivedFile(f).canRead();}catch(IOException e){return false;}}
            public InputStream asset(String path)throws IOException{return new FileInputStream(new File("../app/src/main/assets",path));}
            public Map<String,Object> status(){return TransferServer.map("running",true,"port",12123);}
        });server.start();
    }
    @After public void stop(){if(server!=null)server.close();}
    private HttpURLConnection request(String path,String method)throws Exception{HttpURLConnection c=(HttpURLConnection)new URL("http://"+HOST+":12123"+path).openConnection();c.setRequestMethod(method);c.setConnectTimeout(5000);c.setReadTimeout(30000);c.setRequestProperty("Connection","close");if(method.equals("POST")){c.setDoOutput(true);c.setRequestProperty("X-Lan-Request","1");}return c;}
    private Map<?,?> json(HttpURLConnection c)throws Exception{return (Map<?,?>)Json.parse(new String(read(c.getResponseCode()<400?c.getInputStream():c.getErrorStream()),StandardCharsets.UTF_8));}
    private byte[] read(InputStream input)throws Exception{try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);return out.toByteArray();}}
    private Map<?,?> post(String path,Object body,int expected)throws Exception{HttpURLConnection c=request(path,"POST");byte[] bytes=Json.stringify(body).getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(bytes.length);try(OutputStream out=c.getOutputStream()){out.write(bytes);}assertEquals(expected,c.getResponseCode());return json(c);}
    private String upload(String name,byte[] data)throws Exception{HttpURLConnection c=request("/api/upload?name="+URLEncoder.encode(name,"UTF-8"),"POST");c.setFixedLengthStreamingMode(data.length);try(OutputStream out=c.getOutputStream()){out.write(data);}assertEquals(201,c.getResponseCode());Map<?,?> result=json(c);assertEquals(true,result.get("success"));return (String)((Map<?,?>)result.get("file")).get("id");}
    @Test public void rawUploadProtocol()throws Exception{
        for(int iteration=0;iteration<100;iteration++)try(Socket socket=new Socket(HOST,12123)){
            socket.setSoTimeout(5000);
            socket.getOutputStream().write("POST /api/upload?name=raw.txt HTTP/1.1\r\nHost: 127.0.0.1:12123\r\nX-Lan-Request: 1\r\nContent-Length: 1\r\n\r\nx".getBytes(StandardCharsets.US_ASCII));
            ByteArrayOutputStream received=new ByteArrayOutputStream();int next;
            try{while((next=socket.getInputStream().read())!=-1)received.write(next);}
            catch(IOException e){throw new AssertionError("iteration="+iteration+" received="+received.toString("UTF-8"),e);}
            String wire=received.toString("UTF-8");
            assertTrue(wire,wire.startsWith("HTTP/1.1 201 "));assertTrue(wire,wire.contains("\"success\":true"));
        }
    }
    @Test public void healthHomeUploadListRenameRangeZipDelete()throws Exception{
        HttpURLConnection home=request("/","GET");assertEquals(200,home.getResponseCode());assertTrue(new String(read(home.getInputStream()),StandardCharsets.UTF_8).contains("电脑互传"));assertEquals(true,json(request("/api/health","GET")).get("success"));
        byte[] content="中文 空格 😀.tar.gz\nreal data".getBytes(StandardCharsets.UTF_8);String a=upload("中文 空格😀.tar.gz",content),b=upload("empty",new byte[0]);
        Map<?,?> list=json(request("/api/files","GET"));assertEquals(2,((List<?>)list.get("files")).size());HttpURLConnection download=request("/api/files/"+a+"/download","GET");assertEquals(200,download.getResponseCode());assertTrue(download.getHeaderField("Content-Disposition").contains("filename*=UTF-8''"));assertArrayEquals(content,read(download.getInputStream()));
        HttpURLConnection first=request("/api/files/"+a+"/download","GET");first.setRequestProperty("Range","bytes=0-9");assertEquals(206,first.getResponseCode());byte[] p1=read(first.getInputStream());HttpURLConnection second=request("/api/files/"+a+"/download","GET");second.setRequestProperty("Range","bytes=10-");assertEquals(206,second.getResponseCode());byte[] p2=read(second.getInputStream());ByteArrayOutputStream joined=new ByteArrayOutputStream();joined.write(p1);joined.write(p2);assertArrayEquals(content,joined.toByteArray());
        HttpURLConnection invalid=request("/api/files/"+a+"/download","GET");invalid.setRequestProperty("Range","bytes=100000-");assertEquals(416,invalid.getResponseCode());assertEquals("bytes */"+content.length,invalid.getHeaderField("Content-Range"));json(invalid);
        post("/api/files/"+a+"/rename",TransferServer.map("name","已重命名.txt"),200);
        HttpURLConnection zip=request("/api/files/zip","POST");byte[] body=Json.stringify(TransferServer.map("ids",Arrays.asList(a,b))).getBytes(StandardCharsets.UTF_8);zip.setFixedLengthStreamingMode(body.length);try(OutputStream out=zip.getOutputStream()){out.write(body);}assertEquals(200,zip.getResponseCode());assertEquals("chunked",zip.getHeaderField("Transfer-Encoding"));int entries=0;try(ZipInputStream in=new ZipInputStream(zip.getInputStream(),StandardCharsets.UTF_8)){ZipEntry e;while((e=in.getNextEntry())!=null){entries++;if(e.getName().equals("已重命名.txt")){ByteArrayOutputStream value=new ByteArrayOutputStream();byte[] buffer=new byte[128];int n;while((n=in.read(buffer))!=-1)value.write(buffer,0,n);assertArrayEquals(content,value.toByteArray());}}}assertEquals(2,entries);
        Map<?,?> ticket=post("/api/files/zip",TransferServer.map("ids",Arrays.asList(a),"prepare",true),200);HttpURLConnection ticketZip=request((String)ticket.get("url"),"GET");assertEquals(200,ticketZip.getResponseCode());read(ticketZip.getInputStream());assertEquals(410,request((String)ticket.get("url"),"GET").getResponseCode());
        post("/api/files/"+b+"/unshare",Collections.emptyMap(),200);post("/api/files/"+a+"/delete",Collections.emptyMap(),200);assertTrue(repo.list().isEmpty());
    }
    @Test public void malformedAndTraversalRequestsDenied()throws Exception{
        for(String path:Arrays.asList("/../state","/%2e%2e/state","/%252e%252e/state","/api/files/../../etc/passwd"))assertEquals(path,400,request(path,"GET").getResponseCode());assertEquals(404,request("/api/files/00000000-0000-0000-0000-000000000000/download","GET").getResponseCode());assertEquals(405,request("/api/files/x/delete","GET").getResponseCode());
        HttpURLConnection noHeader=request("/api/upload?name=x","POST");noHeader.setRequestProperty("X-Lan-Request","0");noHeader.setFixedLengthStreamingMode(0);try(OutputStream ignored=noHeader.getOutputStream()){}assertEquals(403,noHeader.getResponseCode());
        try(Socket socket=new Socket(HOST,12123)){socket.getOutputStream().write("GET /api/health HTTP/1.1\r\nHost: attacker.example:12123\r\n\r\n".getBytes(StandardCharsets.US_ASCII));assertTrue(new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII)).readLine().contains("403"));}
    }
    @Test public void connectionInterruptedUploadNeverPublished()throws Exception{
        try(Socket socket=new Socket(HOST,12123)){socket.setSoTimeout(5000);OutputStream out=socket.getOutputStream();out.write("POST /api/upload?name=broken HTTP/1.1\r\nHost: 127.0.0.1:12123\r\nX-Lan-Request: 1\r\nContent-Length: 10000\r\n\r\npartial".getBytes(StandardCharsets.US_ASCII));out.flush();socket.shutdownOutput();assertTrue(new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII)).readLine().contains("400"));}
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
        while(Objects.requireNonNull(repo.root().listFiles()).length!=0&&System.nanoTime()<deadline)Thread.sleep(20);
        assertTrue(repo.list().isEmpty());assertEquals(0,Objects.requireNonNull(repo.root().listFiles()).length);
    }
    @Test public void stopRestartDuplicateStartAndOccupiedPort()throws Exception{
        server.start();assertEquals(200,request("/api/health","GET").getResponseCode());server.close();try(ServerSocket occupied=new ServerSocket(12123)){try{server.start();fail();}catch(ApiException expected){assertEquals(409,expected.status);assertEquals("PORT_IN_USE",expected.code);assertFalse(server.isRunning());}}server.start();assertEquals(200,request("/api/health","GET").getResponseCode());
    }
    @Test public void concurrentSafeAutoRename()throws Exception{
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{java.util.concurrent.Future<String> a=pool.submit(()->upload("same.txt",new byte[]{1})),b=pool.submit(()->upload("same.txt",new byte[]{2}));assertNotEquals(a.get(),b.get());Set<String> names=new HashSet<>();for(SharedFile f:repo.list())names.add(f.displayName);assertEquals(new HashSet<>(Arrays.asList("same.txt","same(1).txt")),names);}finally{pool.shutdownNow();}
    }
    @Test public void streaming256MiBUploadDownloadUnder64MiBHeap()throws Exception{
        final long size=256L*1024*1024;byte[] block=new byte[65536];new Random(2026).nextBytes(block);MessageDigest expected=MessageDigest.getInstance("SHA-256");HttpURLConnection c=request("/api/upload?name=large-256MiB.bin","POST");c.setFixedLengthStreamingMode(size);
        try(OutputStream out=c.getOutputStream()){for(long n=0;n<size;n+=block.length){out.write(block);expected.update(block);}}
        assertEquals(201,c.getResponseCode());String id=(String)((Map<?,?>)json(c).get("file")).get("id");HttpURLConnection down=request("/api/files/"+id+"/download","GET");assertEquals(size,down.getContentLengthLong());MessageDigest actual=MessageDigest.getInstance("SHA-256");long count=0;try(InputStream in=down.getInputStream()){int n;while((n=in.read(block))!=-1){actual.update(block,0,n);count+=n;}}assertEquals(size,count);assertArrayEquals(expected.digest(),actual.digest());assertTrue("Test JVM must remain below file size",Runtime.getRuntime().maxMemory()<size);
    }
}
