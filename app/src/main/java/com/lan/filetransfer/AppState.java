package com.lan.filetransfer;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import com.lan.filetransfer.core.*;
import java.io.*;
import java.util.*;

/** Process-local application repository. All calls that touch providers run off the main thread. */
public final class AppState implements TransferServer.Access {
    private static AppState instance;
    private final Context context;
    private final SharedRepository repository;
    private AppState(Context context) throws IOException {
        this.context=context.getApplicationContext();
        File external=this.context.getExternalFilesDir(null);
        if(external==null)external=this.context.getFilesDir();
        repository=new SharedRepository(new File(external,"Received"),new File(this.context.getFilesDir(),"metadata"));
    }
    public static synchronized AppState get(Context context)throws IOException {
        if(instance==null)instance=new AppState(context);return instance;
    }
    @Override public SharedRepository repository(){return repository;}
    private Uri safUri(SharedFile f)throws IOException {
        Uri uri=Uri.parse(f.location);if(!"content".equals(uri.getScheme()))throw new IOException("无效的SAF文档地址");return uri;
    }
    @Override public InputStream open(SharedFile f)throws IOException {
        try {
            if(f.source==SharedFile.Source.RECEIVED)return new FileInputStream(repository.receivedFile(f));
            InputStream in=context.getContentResolver().openInputStream(safUri(f));if(in==null)throw new FileNotFoundException("文件不可用");return in;
        }catch(SecurityException e){throw new FileNotFoundException("SAF读取授权已撤销，请重新导入");}
    }
    @Override public long length(SharedFile f)throws IOException {
        if(f.source==SharedFile.Source.RECEIVED)return repository.receivedFile(f).length();
        try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(safUri(f),"r")) {
            if(fd==null)throw new FileNotFoundException("文档不可用");long size=fd.getStatSize();
            if(size>=0)return size;
            try(Cursor cursor=context.getContentResolver().query(safUri(f),new String[]{OpenableColumns.SIZE},null,null,null)){
                if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))return cursor.getLong(0);
            }
            return -1;
        }catch(SecurityException|IllegalArgumentException e){throw new IOException("SAF读取授权已失效",e);}
    }
    @Override public boolean available(SharedFile f) {
        try {
            if(f.source==SharedFile.Source.RECEIVED){File file=repository.receivedFile(f);return file.isFile()&&file.canRead();}
            try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(safUri(f),"r")){return fd!=null;}
        }catch(IOException|RuntimeException e){return false;}
    }
    @Override public InputStream asset(String name)throws IOException{return context.getAssets().open(name);}
    @Override public Map<String,Object> status(){
        List<String> addresses=new ArrayList<>();for(NetworkAddresses.Address a:NetworkAddresses.find(context))addresses.add(a.url());
        return TransferServer.map("running",TransferService.running,"addresses",addresses,"freeBytes",repository.root().getUsableSpace(),"sharedCount",repository.list().size());
    }
    public SharedFile importDocument(Uri uri,int flags)throws IOException {
        if(!"content".equals(uri.getScheme()))throw new IOException("只能导入系统文档选择器返回的content URI");
        int read=flags & android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if(read==0)throw new IOException("文档未授予读取权限");
        try {context.getContentResolver().takePersistableUriPermission(uri,read);}
        catch(SecurityException e){throw new IOException("文档提供方不支持持久化读取权限，请先保存到本机",e);}
        String name="未命名文件",mime=context.getContentResolver().getType(uri);long size=-1;
        try(Cursor c=context.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)) {
            if(c==null||!c.moveToFirst())throw new FileNotFoundException("文档已失效");
            if(!c.isNull(0))name=c.getString(0);if(!c.isNull(1))size=c.getLong(1);
        }catch(SecurityException|IllegalArgumentException e){throw new IOException("无法读取文档信息",e);}
        try(InputStream in=context.getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("无法读取该文档");}
        return repository.addSaf(uri.toString(),name,size,mime,System.currentTimeMillis());
    }
}
