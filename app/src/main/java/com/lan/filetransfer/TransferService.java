package com.lan.filetransfer;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.*;
import com.lan.filetransfer.core.*;
import java.util.*;
import java.util.concurrent.*;

/** Visible, user-controlled best-effort foreground service. No boot or hidden restart mechanisms. */
public final class TransferService extends Service {
    public static final String STOP="com.lan.filetransfer.STOP",START="com.lan.filetransfer.START",REFRESH="com.lan.filetransfer.REFRESH";
    public static volatile boolean running,starting;
    public static volatile String error="";
    public static final class Snapshot {
        public final ServicePolicy.State state;public final List<NetworkAddresses.Address> addresses;public final String message;public final int active;
        Snapshot(ServicePolicy.State state,List<NetworkAddresses.Address> addresses,String message,int active){this.state=state;this.addresses=Collections.unmodifiableList(new ArrayList<>(addresses));this.message=message;this.active=active;}
    }
    public static volatile Snapshot snapshot=new Snapshot(ServicePolicy.State.STOPPED,Collections.emptyList(),"服务已停止",0);
    // Shared serialization prevents old-instance asynchronous teardown racing a new port bind.
    private static final ScheduledExecutorService LIFECYCLE=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"lan-service-lifecycle");t.setDaemon(true);return t;});
    private static volatile TransferService owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ResourceLocks locks=new ResourceLocks();
    private TransferServer server;private AppState app;private LanDeviceDiscovery discovery;private WifiManager.MulticastLock multicastLock;private volatile boolean destroyed;
    private ConnectivityManager connectivity;private boolean registered,defaultRegistered;
    private ScheduledFuture<?> periodic;private String lastNotification="";
    public static SharedPreferences settings(Context c){return c.getSharedPreferences("service_policy",Context.MODE_PRIVATE);}
    public static boolean enabled(Context c){return settings(c).getBoolean("user_enabled",false);}
    public static boolean continuous(Context c){return settings(c).getBoolean("continuous",false);}
    public static void requestStop(Context c){settings(c).edit().putBoolean("user_enabled",false).putBoolean("explicit_stop",true).apply();c.startService(new Intent(c,TransferService.class).setAction(STOP));}
    @Override public void onCreate(){
        super.onCreate();owner=this;
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("transfer","局域网传输服务",NotificationManager.IMPORTANCE_LOW));
        connectivity=getSystemService(ConnectivityManager.class);
    }
    private Notification notification(Snapshot s){
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,TransferService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        String url=s.addresses.isEmpty()?"无局域网地址":s.addresses.get(0).url();
        String text=s.message+" · "+s.active+" 个活动任务 · "+url;
        return new Notification.Builder(this,"transfer").setSmallIcon(R.drawable.ic_notification).setContentTitle("文件传输助手 · "+(continuous(this)?"持续在线":"智能省电"))
            .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null,"打开应用",open).build()).addAction(new Notification.Action.Builder(null,"停止服务",stop).build()).build();
    }
    private void publish(ServicePolicy.State state,List<NetworkAddresses.Address> addresses,String message,int active){
        if(owner!=this||destroyed)return;
        Snapshot s=new Snapshot(state,addresses,message,active);snapshot=s;running=state==ServicePolicy.State.RUNNING;starting=state==ServicePolicy.State.STARTING||state==ServicePolicy.State.RECOVERING;error=state==ServicePolicy.State.ERROR?message:"";
        String key=state+message+addresses.toString()+active+continuous(this);
        if(!key.equals(lastNotification)){lastNotification=key;main.post(()->{if(!destroyed&&owner==this)getSystemService(NotificationManager.class).notify(120,notification(s));});}
    }
    private final ConnectivityManager.NetworkCallback callback=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network n){schedule();}
        @Override public void onLost(Network n){schedule();}
        @Override public void onLinkPropertiesChanged(Network n,LinkProperties p){schedule();}
        @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities c){schedule();}
    };
    private final ConnectivityManager.NetworkCallback defaultCallback=new ConnectivityManager.NetworkCallback(){@Override public void onAvailable(Network n){schedule();}@Override public void onLost(Network n){schedule();}};
    private final Runnable change=()->LIFECYCLE.execute(this::reconcile);
    private void schedule(){main.removeCallbacks(change);if(!destroyed)main.postDelayed(change,400);}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        String action=intent==null?"":intent.getAction();
        if(STOP.equals(action)){settings(this).edit().putBoolean("user_enabled",false).putBoolean("explicit_stop",true).apply();stopSelf();return START_NOT_STICKY;}
        if(START.equals(action))settings(this).edit().putBoolean("user_enabled",true).putBoolean("explicit_stop",false).apply();
        if(!enabled(this)){stopSelf();return START_NOT_STICKY;}
        Snapshot initial=new Snapshot(ServicePolicy.State.STARTING,Collections.emptyList(),"正在检查局域网",0);
        if(Build.VERSION.SDK_INT>=29)startForeground(120,notification(initial),ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);else startForeground(120,notification(initial));
        if(!registered&&connectivity!=null){try{connectivity.registerNetworkCallback(new NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),callback);registered=true;connectivity.registerDefaultNetworkCallback(defaultCallback);defaultRegistered=true;}catch(RuntimeException ignored){/* periodic interface scan covers OEM callback restrictions and tethering interfaces */}}
        if(periodic==null)periodic=LIFECYCLE.scheduleWithFixedDelay(this::reconcile,0,15,TimeUnit.SECONDS);else LIFECYCLE.execute(this::reconcile);
        return START_STICKY;
    }
    private void reconcile(){
        if(destroyed||owner!=this)return;
        try{
            if(!enabled(this)){closeResources();main.post(this::stopSelf);return;}
            List<NetworkAddresses.Address> addresses=NetworkAddresses.find(this);
            if(addresses.isEmpty()){closeResources();publish(ServicePolicy.State.WAITING_NETWORK,addresses,"等待网络：连接Wi-Fi或开启热点",0);return;}
            if(app==null)app=AppState.get(this);
            if(server==null||!server.isRunning()){
                publish(ServicePolicy.evaluate(true,true,false,true),addresses,"正在恢复局域网服务",0);
                TransferServer candidate=new TransferServer(app);
                try{candidate.start();if(destroyed||!enabled(this)){candidate.close();return;}server=candidate;}catch(Exception e){candidate.close();throw e;}
            }
            startDiscovery();
            int active=server.activeConnections();
            locks.update(ServicePolicy.holdLocks(true,true,continuous(this),active));
            app.transfers().cleanup(System.currentTimeMillis());
            publish(ServicePolicy.State.RUNNING,addresses,"服务运行中",active);
        }catch(Exception e){closeResources();publish(ServicePolicy.State.ERROR,NetworkAddresses.find(this),e.getMessage()==null?"服务异常，稍后重试":e.getMessage(),0);}
    }
    public static void activityChanged(){TransferService current=owner;if(current!=null&&!current.destroyed)LIFECYCLE.execute(current::refreshActivity);}
    private void refreshActivity(){if(destroyed||owner!=this||!enabled(this)||server==null||!server.isRunning())return;int active=server.activeConnections();locks.update(ServicePolicy.holdLocks(enabled(this),!snapshot.addresses.isEmpty(),continuous(this),active));publish(ServicePolicy.State.RUNNING,snapshot.addresses,"服务运行中",active);}
    private void startDiscovery(){
        if(app==null||discovery!=null)return;
        try{
            WifiManager wifiManager=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
            if(wifiManager!=null){multicastLock=wifiManager.createMulticastLock("lantransfer:device-discovery");multicastLock.setReferenceCounted(false);multicastLock.acquire();}
            LanDeviceDiscovery candidate=new LanDeviceDiscovery(Build.MANUFACTURER+" "+Build.MODEL);candidate.start();discovery=candidate;app.setDiscovery(candidate);
        }catch(Exception ignored){
            if(discovery!=null)discovery.close();discovery=null;app.setDiscovery(null);
            if(multicastLock!=null&&multicastLock.isHeld())multicastLock.release();multicastLock=null;
        }
    }
    private void closeResources(){
        if(server!=null){server.close();server=null;}
        if(discovery!=null){discovery.close();discovery=null;}
        if(multicastLock!=null&&multicastLock.isHeld())multicastLock.release();multicastLock=null;
        if(app!=null)app.setDiscovery(null);
        locks.update(false);
    }
    @Override public void onDestroy(){
        destroyed=true;if(periodic!=null)periodic.cancel(false);main.removeCallbacksAndMessages(null);
        if(registered)try{connectivity.unregisterNetworkCallback(callback);}catch(RuntimeException ignored){}
        if(defaultRegistered)try{connectivity.unregisterNetworkCallback(defaultCallback);}catch(RuntimeException ignored){}
        if(owner==this){owner=null;running=false;starting=false;snapshot=new Snapshot(ServicePolicy.State.STOPPED,Collections.emptyList(),enabled(this)?"服务已结束，等待系统恢复或手动启动":"服务已停止",0);}
        LIFECYCLE.execute(this::closeResources);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    private final class ResourceLocks {
        private WifiManager.WifiLock wifi;private PowerManager.WakeLock cpu;
        @SuppressWarnings("deprecation") void update(boolean hold){
            if(!hold){if(wifi!=null&&wifi.isHeld())wifi.release();if(cpu!=null&&cpu.isHeld())cpu.release();return;}
            if(wifi==null){WifiManager wm=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);if(wm!=null){wifi=wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"lantransfer:wifi");wifi.setReferenceCounted(false);}}
            if(cpu==null){PowerManager pm=getSystemService(PowerManager.class);if(pm!=null){cpu=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"lantransfer:server");cpu.setReferenceCounted(false);}}
            if(wifi!=null&&!wifi.isHeld())wifi.acquire();if(cpu!=null)cpu.acquire(120000L);
        }
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
