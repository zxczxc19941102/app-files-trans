package com.lan.filetransfer.core;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Test-only host for headless browser integration; not included in the APK or production server runtime. */
public final class BrowserTestHost {
    private BrowserTestHost(){}
    public static void main(String[] args)throws Exception {
        File work=new File(args[0]),assets=new File(args[1]);if(!work.isDirectory()&&!work.mkdirs())throw new IOException("test workspace unavailable");
        SharedRepository repo=new SharedRepository(new File(work,"received"),new File(work,"metadata"));TransferManager tm=new TransferManager(repo,new File(work,"tasks"));AccessControl auth=new AccessControl();
        TransferServer server=new TransferServer(new TransferServer.Access(){
            public SharedRepository repository(){return repo;}public TransferManager transfers(){return tm;}public AccessControl authorization(){return auth;}
            public InputStream open(SharedFile f)throws IOException{return new FileInputStream(repo.receivedFile(f));}
            public long length(SharedFile f)throws IOException{return repo.receivedFile(f).length();}public boolean available(SharedFile f){try{return repo.receivedFile(f).isFile();}catch(IOException e){return false;}}
            public InputStream asset(String path)throws IOException{return new FileInputStream(new File(assets,path));}public Map<String,Object> status(){return TransferServer.map("running",true,"deviceName","Headless Java test host");}
        });server.start();System.out.println("READY");
        try{while(!new File(work,"exit").exists()){
            File control=new File(work,"command");if(control.exists()){
                String command=Files.readString(control.toPath()).trim();Files.delete(control.toPath());
                if(command.equals("stop"))server.close();else if(command.equals("start"))server.start();else if(command.equals("auth"))auth.configure(System.getenv("LAN_TEST_PAIRING"));else if(command.equals("rotate"))auth.configure(AccessControl.newPairingCode());
                Files.writeString(new File(work,"ack").toPath(),command);
            }Thread.sleep(50);
        }}finally{server.close();}
    }
}
