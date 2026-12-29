package com.lan.filetransfer.core;

import org.junit.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

/** Isolates OS loopback behavior from the application protocol and storage. */
public class SocketEnvironmentTest {
    @Test public void loopback100Connections()throws Exception {
        String host=System.getProperty("lan.test.host","127.0.0.1");
        try(ServerSocket listener=new ServerSocket(0,24,InetAddress.getByName(host))){
            Thread worker=new Thread(()->{
                for(int i=0;i<100;i++)try(Socket socket=listener.accept()){
                    BufferedReader in=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
                    while(!in.readLine().isEmpty()){}
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().flush();
                }catch(IOException e){throw new UncheckedIOException(e);}
            });worker.setDaemon(true);worker.start();
            for(int i=0;i<100;i++)try(Socket socket=new Socket(host,listener.getLocalPort())){
                socket.setSoTimeout(5000);socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();int n;
                try{while((n=socket.getInputStream().read())!=-1)bytes.write(n);}
                catch(IOException e){throw new AssertionError("iteration="+i+", bytes="+bytes.toString("UTF-8"),e);}
                assertTrue(bytes.toString("UTF-8").endsWith("OK"));
            }
            worker.join(5000);assertFalse(worker.isAlive());
        }
    }
}
