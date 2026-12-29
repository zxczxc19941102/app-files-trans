package com.lan.filetransfer;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.*;
import com.lan.filetransfer.core.TransferServer;
import java.io.IOException;
import java.util.concurrent.*;

/** User-started connected-device foreground service; never persists a fictitious running flag. */
public final class TransferService extends Service {
    public static final String STOP="com.lan.filetransfer.STOP";
    public static volatile boolean running=false,starting=false;
    public static volatile String error="";
    private final ExecutorService lifecycle=Executors.newSingleThreadExecutor();
    private TransferServer server;
    private WifiManager.WifiLock wifi;
    private PowerManager.WakeLock cpu;
    private volatile boolean destroyed;
    @Override public void onCreate(){
        super.onCreate();
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("transfer","局域网传输服务",NotificationManager.IMPORTANCE_LOW));
    }
    private Notification notification(String text) {
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,TransferService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"transfer").setSmallIcon(R.drawable.ic_notification).setContentTitle("文件传输助手 · 12123")
                .setContentText(text).setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"停止服务",stop).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if(intent!=null&&STOP.equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        Notification n=notification("正在启动局域网服务…");
        if(Build.VERSION.SDK_INT>=29)startForeground(120,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);else startForeground(120,n);
        if(running||starting)return START_NOT_STICKY;
        starting=true;error="";
        lifecycle.execute(()->{
            try {
                if(NetworkAddresses.find(this).isEmpty())throw new IOException("未找到局域网IPv4，请连接WiFi或开启热点");
                AppState state=AppState.get(this);TransferServer candidate=new TransferServer(state);
                synchronized(this){if(destroyed)return;candidate.start();server=candidate;acquireLocks();running=true;}
                getSystemService(NotificationManager.class).notify(120,notification("服务运行中 · 可信局域网 HTTP · 点击可返回"));
            }catch(IOException|RuntimeException e){error=e.getMessage()==null?"服务启动失败":e.getMessage();stopSelf();}
            finally{starting=false;}
        });
        return START_NOT_STICKY;
    }
    @SuppressWarnings("deprecation") private void acquireLocks() {
        WifiManager wm=(WifiManager)getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if(wm!=null){wifi=wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"lantransfer:wifi");wifi.setReferenceCounted(false);wifi.acquire();}
        PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
        if(pm!=null){cpu=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"lantransfer:server");cpu.setReferenceCounted(false);cpu.acquire();}
    }
    @Override public void onDestroy() {
        synchronized(this){destroyed=true;running=false;starting=false;}
        lifecycle.execute(()->{
            synchronized(this){if(server!=null){server.close();server=null;}if(wifi!=null&&wifi.isHeld())wifi.release();if(cpu!=null&&cpu.isHeld())cpu.release();}
        });lifecycle.shutdown();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
