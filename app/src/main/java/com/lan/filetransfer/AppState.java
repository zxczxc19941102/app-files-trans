package com.lan.filetransfer;

import android.content.Context;
import android.content.ContentUris;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import com.lan.filetransfer.core.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;

/** Process-local application repository. All calls that touch providers run off the main thread. */
public final class AppState implements TransferServer.Access {
    private static AppState instance;
    private final Context context;
    private final SharedRepository repository;
    private final PairingProvenance pairingProvenance;
    private final TransferManager transfers;
    private final AccessControl authorization=new AccessControl();
    private volatile LanDeviceDiscovery discovery;
    private String configuredPairingCode="";
    private final ExecutorService exportExecutor=Executors.newSingleThreadExecutor();
    private final Set<String> exporting=ConcurrentHashMap.newKeySet();
    private final Map<String,CachedAvailability> availabilityCache=new HashMap<>();
    private static final class CachedAvailability {final long time=System.currentTimeMillis();final boolean available;CachedAvailability(boolean value){available=value;}}
    @Override public void activityChanged(){TransferService.activityChanged();}
    @Override public void fileReceived(SharedFile file){
        if(file==null||!file.canModify())return;
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q){
            recordExportNotice("已接收“"+file.displayName+"”。此系统版本请使用系统分享。",true);
            return;
        }
        queueExport(file.id,false);
    }
    @Override public void markPairedFile(String id)throws IOException{pairingProvenance.mark(id);}
    @Override public boolean pairedTransfer(SharedFile file){return file!=null&&pairingProvenance.contains(file.id);}
    public void autoExportPendingReceived(){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q)return;
        for(SharedFile file:repository.list())if(file.canModify())queueExport(file.id,false);
    }
    public void exportReceived(String id,boolean force){queueExport(id,force);}
    private void queueExport(String id,boolean force){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q)return;
        android.content.SharedPreferences prefs=TransferService.settings(context);
        if(!force&&prefs.getBoolean("auto_exported_"+id,false))return;
        if(!exporting.add(id))return;
        exportExecutor.execute(()->{
            try{
                ReceivedFileExporter.export(context.getContentResolver(),repository,id);
                prefs.edit().putBoolean("auto_exported_"+id,true).commit();
                SharedFile file=repository.get(id);
                recordExportNotice("已自动导出“"+file.displayName+"”到 Download/文件传输助手，可在 MT 管理器查看",true);
            }catch(IOException|RuntimeException e){
                recordExportNotice("文件自动导出失败："+(e.getMessage()==null?"存储不可用":e.getMessage())+"；点击文件可重试",false);
            }finally{exporting.remove(id);}
        });
    }
    private void recordExportNotice(String message,boolean success){TransferService.settings(context).edit().putString("auto_export_notice",message).putBoolean("auto_export_notice_success",success).putLong("auto_export_notice_time",System.currentTimeMillis()).apply();}
    @Override public TransferManager transfers(){return transfers;}
    @Override public AccessControl authorization(){return authorization;}
    @Override public List<Map<String,Object>> devices(){LanDeviceDiscovery current=discovery;return current==null?Collections.emptyList():current.devices();}
    @Override public boolean discoveryRunning(){LanDeviceDiscovery current=discovery;return current!=null&&current.isRunning();}
    public void setDiscovery(LanDeviceDiscovery current){discovery=current;}

    /** Keep protected shares on disk and only expose them while authorization is enabled. */
    public synchronized int changeAuthorization(String token)throws IOException {
        String next=token==null?"":token;
        if(!next.isEmpty()&&!AccessControl.isPairingCode(next))throw new IOException("请输入完整的4位数字");
        if(configuredPairingCode.equals(next))return 0;
        try {
            transfers.pausePairedUploads();
            String generation=UUID.randomUUID().toString();
            if(!TransferService.settings(context).edit().putString("pairing_token",next).putString("pairing_revision",generation).commit())throw new IOException("无法保存配对设置，请重试");
            authorization.configure(next,generation);configuredPairingCode=next;
            if(!next.isEmpty())return 0;
            int hidden=0;for(SharedFile file:repository.list())if(pairedTransfer(file))hidden++;return hidden;
        }finally{transfers.finishPairingTransition();}
    }
    public List<SharedFile> visibleFiles(){
        List<SharedFile> files=repository.list();
        if(authorization.enabled())return files;
        List<SharedFile> visible=new ArrayList<>();for(SharedFile file:files)if(!pairedTransfer(file))visible.add(file);return visible;
    }

    private final String installId;
    @Override public String installId(){return installId;}
    private AppState(Context context) throws IOException {
        android.content.SharedPreferences prefs=TransferService.settings(context);
        String id=prefs.getString("installId","");
        if(id.isEmpty()){
            id=UUID.randomUUID().toString();
            if(!prefs.edit().putString("installId",id).commit())throw new IOException("无法保存安装标识");
        }
        installId=id;
        this.context=context.getApplicationContext();
        File external=this.context.getExternalFilesDir(null);
        if(external==null)external=this.context.getFilesDir();
        File metadata=new File(this.context.getFilesDir(),"metadata");
        repository=new SharedRepository(new File(external,"Received"),metadata);
        pairingProvenance=new PairingProvenance(metadata);
        transfers=new TransferManager(repository,new File(this.context.getFilesDir(),"transfers"),pairingProvenance::mark);
        android.content.SharedPreferences settings = TransferService.settings(this.context);
        String pairingCode = settings.getString("pairing_token", "");
        String pairingRevision=settings.getString("pairing_revision",UUID.randomUUID().toString());
        if (!pairingCode.isEmpty() && !AccessControl.isPairingCode(pairingCode)) {
            pairingCode = AccessControl.newPairingCode();
            pairingRevision=UUID.randomUUID().toString();
            if (!settings.edit().putString("pairing_token", pairingCode).putString("pairing_revision",pairingRevision).commit()) {
                throw new IOException("旧版授权码迁移失败，请重新打开应用");
            }
        }
        if(!settings.contains("pairing_revision")){pairingRevision=UUID.randomUUID().toString();if(!settings.edit().putString("pairing_revision",pairingRevision).commit())throw new IOException("Unable to persist pairing revision");}
        authorization.configure(pairingCode,pairingRevision);configuredPairingCode=pairingCode;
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
            if(f.canModify())return new FileInputStream(repository.receivedFile(f));
            InputStream in=context.getContentResolver().openInputStream(safUri(f));if(in==null)throw new FileNotFoundException("文件不可用");return in;
        }catch(SecurityException e){throw new FileNotFoundException("SAF读取授权已撤销，请重新导入");}
    }
    @Override public InputStream openAt(SharedFile file,long offset)throws IOException {
        if(file.canModify())return TransferServer.Access.super.openAt(file,offset);
        // Providers backed by real files can seek. Pipe-only providers are reopened and skipped safely.
        try {
            ParcelFileDescriptor descriptor=context.getContentResolver().openFileDescriptor(safUri(file),"r");
            if(descriptor!=null){ParcelFileDescriptor.AutoCloseInputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(descriptor);try{stream.getChannel().position(offset);return stream;}catch(IOException|UnsupportedOperationException e){stream.close();}}
        }catch(SecurityException e){throw new FileNotFoundException("SAF读取授权已撤销，请重新导入");}catch(IOException|UnsupportedOperationException ignored){/* Stream-only providers use the bounded fallback below. */}
        return TransferServer.Access.super.openAt(file,offset);
    }
    @Override public long length(SharedFile f)throws IOException {
        if(f.canModify())return repository.receivedFile(f).length();
        try {
            try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(safUri(f),"r")){if(fd!=null&&fd.getStatSize()>=0)return fd.getStatSize();}catch(IOException ignored){/* Some providers expose streams but not seekable descriptors. */}
            try(Cursor cursor=context.getContentResolver().query(safUri(f),new String[]{OpenableColumns.SIZE},null,null,null)){if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))return cursor.getLong(0);}
            return -1;
        }catch(SecurityException|IllegalArgumentException e){throw new IOException("SAF读取授权已失效",e);}
    }

    @Override public boolean available(SharedFile f) {
        if(f.canModify())return probe(f);
        synchronized(availabilityCache){CachedAvailability c=availabilityCache.get(f.id);if(c!=null&&System.currentTimeMillis()-c.time<30000)return c.available;}
        boolean result=probe(f);synchronized(availabilityCache){if(availabilityCache.size()>10000)availabilityCache.clear();availabilityCache.put(f.id,new CachedAvailability(result));}return result;
    }
    private boolean probe(SharedFile f) {
        try {
            if(f.canModify()){File file=repository.receivedFile(f);return file.isFile()&&file.canRead();}
            try(InputStream stream=context.getContentResolver().openInputStream(safUri(f))){return stream!=null;}
        }catch(IOException|RuntimeException e){return false;}
    }
    @Override public InputStream asset(String name)throws IOException{return context.getAssets().open(name);}
    @Override public Map<String,Object> status(){
        List<String> addresses=new ArrayList<>();for(NetworkAddresses.Address a:TransferService.snapshot.addresses)addresses.add(a.url());
        return TransferServer.map("running",TransferService.running,"addresses",addresses,"freeBytes",repository.root().getUsableSpace(),"sharedCount",repository.list().size(),"serviceState",TransferService.snapshot.state.name(),"message",TransferService.snapshot.message,"activeTasks",transfers.active(),"taskWarning",transfers.warning(),"onlineDevicesEnabled",discovery!=null,"mode",TransferService.continuous(context)?"continuous":"smart","deviceName",android.os.Build.MANUFACTURER+" "+android.os.Build.MODEL);
    }
    // For a picker without a persistable grant, accept only our own selected export.
    private Uri ownDownload(Uri document) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                !"com.android.providers.downloads.documents".equals(document.getAuthority()) ||
                !DocumentsContract.isDocumentUri(context, document)) return null;
        String id = DocumentsContract.getDocumentId(document);
        if (!id.matches("msf:[0-9]{1,18}")) return null;
        Uri target = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                Long.parseLong(id.substring(4)));
        String[] fields = {MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_PENDING};
        try (Cursor c = context.getContentResolver().query(target, fields, null, null, null)) {
            if (c != null && c.moveToFirst() && context.getPackageName().equals(c.getString(0))
                    && (ReceivedFileExporter.DIRECTORY + "/").equals(c.getString(1)) && c.getInt(2) == 0)
                return target;
        } catch (SecurityException | IllegalArgumentException unsupported) {
            return null;
        }
        return null;
    }

    public SharedFile importDocument(Uri uri,int flags)throws IOException {
        if(!"content".equals(uri.getScheme()))throw new IOException("只能导入系统文档选择器返回的content URI");
        int read=flags & android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if(read==0)throw new IOException("文档未授予读取权限");
        try {context.getContentResolver().takePersistableUriPermission(uri,read);}
        catch (SecurityException e) {
            Uri exported = ownDownload(uri);
            if (exported == null) throw new IOException("未获得持久读取权限，请使用其他系统文档提供方", e);
            uri = exported;
        }
        String name="未命名文件",mime=context.getContentResolver().getType(uri);long size=-1;
        try(Cursor c=context.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)) {
            if(c==null||!c.moveToFirst())throw new FileNotFoundException("文档已失效");
            if(!c.isNull(0))name=c.getString(0);if(!c.isNull(1))size=c.getLong(1);
        }catch(SecurityException|IllegalArgumentException e){throw new IOException("无法读取文档信息",e);}
        try(InputStream in=context.getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("无法读取该文档");}
        synchronized (this) {
            return repository.addSaf(uri.toString(), name, size, mime, System.currentTimeMillis(),
                    authorization.enabled() ? pairingProvenance::mark : null);
        }
    }
}
