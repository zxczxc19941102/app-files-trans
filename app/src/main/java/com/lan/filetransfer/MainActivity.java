package com.lan.filetransfer;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.DiffUtil;
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.lan.filetransfer.core.*;
import com.lan.filetransfer.core.discovery.DeviceRecord;
import com.lan.filetransfer.core.discovery.ModelNameResolver;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reference-inspired native UI. Metadata/provider work is kept off the UI thread. */
public final class MainActivity extends Activity {
    private static final int IMPORT=100,NOTIFY=101,DIAGNOSTICS=102;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final AtomicBoolean refreshing=new AtomicBoolean();
    private TextView address,status,storage,emptyText;
    private ImageView qr;
    private Button startStop;
    private EditText search;
    private AppState state;
    private List<SharedFile> all=new ArrayList<>();
    private Map<String,Boolean> availability=new HashMap<>();
    private final FileAdapter adapter=new FileAdapter();
    private String selectedIp="",currentUrl="",renderedUrl="";
    private int sort=2;
    private boolean resumed,about;
    private Bitmap qrBitmap;
    private PopupWindow popup;
    private HuaweiDiscoveryController discoveryCtl;
    private NearbyDeviceAdapter nearbyAdapter;
    private TextView nearbyStatus,nearbyEmpty;
    private List<DeviceRecord> nearbyDevices=Collections.emptyList();
    private boolean showAllDevices;
    private int currentTab;private boolean deviceDetailsShowing;
    private final Runnable tick=new Runnable(){@Override public void run(){if(!resumed)return;refresh();main.postDelayed(this,2000);}};

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);if(saved!=null){currentTab=Math.max(0,Math.min(2,saved.getInt("currentTab",0)));showAllDevices=saved.getBoolean("showAllDevices",false);selectedIp=saved.getString("selectedIp","");}setContentView(R.layout.activity_main);
        View root=findViewById(R.id.root);
        if(Build.VERSION.SDK_INT>=30){getWindow().setDecorFitsSystemWindows(false);root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;
        });}else root.setFitsSystemWindows(true);
        root.setBackgroundColor(Color.rgb(22,151,120));
        address=findViewById(R.id.address);status=findViewById(R.id.status);storage=findViewById(R.id.storage);emptyText=findViewById(R.id.empty_text);
        qr=findViewById(R.id.qr);startStop=findViewById(R.id.start_stop);search=findViewById(R.id.search);
        RecyclerView list=findViewById(R.id.files);list.setLayoutManager(new LinearLayoutManager(this));list.setAdapter(adapter);
        findViewById(R.id.add).setOnClickListener(v->importFiles());findViewById(R.id.menu).setOnClickListener(this::menu);
        address.setOnClickListener(v->copyAddress());startStop.setOnClickListener(v->toggleService());
        RecyclerView nearbyList=findViewById(R.id.nearby_devices);nearbyList.setLayoutManager(new LinearLayoutManager(this));nearbyAdapter=new NearbyDeviceAdapter(this::showDeviceDetails);nearbyList.setAdapter(nearbyAdapter);nearbyStatus=findViewById(R.id.nearby_status);nearbyEmpty=findViewById(R.id.nearby_empty);
        findViewById(R.id.nav_transfer).setOnClickListener(v->switchTab(0));findViewById(R.id.nav_devices).setOnClickListener(v->switchTab(1));findViewById(R.id.nav_about).setOnClickListener(v->switchTab(2));
        findViewById(R.id.nearby_refresh).setOnClickListener(v->{nearbyStatus.setText("正在重新扫描…");if(discoveryCtl!=null){if(discoveryCtl.isNoWifi())toast("请先连接 Wi-Fi 或开启手机热点");else discoveryCtl.refreshNow();}});
        findViewById(R.id.nearby_filter).setOnClickListener(v->{showAllDevices=!showAllDevices;((Button)findViewById(R.id.nearby_filter)).setText(showAllDevices?"全部":"仅华为");renderNearby();});
        findViewById(R.id.search_toggle).setOnClickListener(v->{View bar=findViewById(R.id.search_bar);bar.setVisibility(bar.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);});
        findViewById(R.id.sort).setOnClickListener(v->new AlertDialog.Builder(this).setTitle("共享文件排序").setSingleChoiceItems(new String[]{"名称 A-Z","大小 从大到小","添加时间 最新在前"},sort,(d,which)->{sort=which;applyList();d.dismiss();}).show());
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){applyList();}public void afterTextChanged(Editable e){}});
        ((TextView)findViewById(R.id.about_text)).setText("文件传输助手\n版本 V"+BuildConfig.VERSION_NAME+"\n\n固定端口：12123\n\n1. 手机与电脑连接同一WiFi，或电脑连接手机热点。\n2. 点击启动服务，在电脑浏览器输入手机显示的完整地址。\n3. 点击＋导入多个本地文件；电脑上传的文件自动加入共享列表。\n4. 取消共享只移除记录，不删除原文件。只有APP接收的文件可以重命名或删除。\n\n安全提示\nHTTP未加密，仅适用于可信局域网。不要映射到公网；默认网络内设备可直接访问；可在三点菜单启用局域网配对授权。HTTP仍未加密，不应在不可信网络使用。\n\n连接排查\n检查双方网段、WiFi/AP隔离、访客网络和防火墙；关闭VPN后重试。热点需保持开启。\n\n后台运行\n可按需允许通知与电池后台运行。可在三点菜单选择智能省电或持续在线，并查看厂商后台设置指引。用户停止后不会自动恢复；异常回收和网络恢复仅尝试恢复用户开启的服务。系统仍可能阻止恢复。\n\n接收目录位于应用专属外部存储Received。可通过文件项的系统分享功能导出。卸载APP将删除接收文件，请先备份。\n\n所有网页资源离线提供，不自动安装APK或执行任何文件。\n\n点击底部“传电脑”返回。");
        if(saved!=null){selectedIp=saved.getString("selectedIp","");showAllDevices=saved.getBoolean("showAllDevices",false);currentTab=saved.getInt("currentTab",0);}
        ((Button)findViewById(R.id.nearby_filter)).setText(showAllDevices?"全部":"仅华为");switchTab(currentTab);
    }
    @Override protected void onResume(){super.onResume();resumed=true;main.removeCallbacks(tick);main.post(tick);if(discoveryCtl==null){discoveryCtl=new HuaweiDiscoveryController(this,new HuaweiDiscoveryController.Callback(){public void onState(HuaweiDiscoveryController.State s,String message){if(isFinishing()||isDestroyed())return;if(!deviceDetailsShowing)nearbyStatus.setText(message);renderNearby();}public void onDevices(List<DeviceRecord> devices){if(isFinishing()||isDestroyed())return;nearbyDevices=devices;renderNearby();}});discoveryCtl.start();}}
    @Override protected void onPause(){resumed=false;main.removeCallbacks(tick);if(discoveryCtl!=null){discoveryCtl.stop();discoveryCtl=null;}super.onPause();}
    @Override protected void onSaveInstanceState(Bundle out){out.putString("selectedIp",selectedIp);out.putBoolean("showAllDevices",showAllDevices);out.putInt("currentTab",currentTab);super.onSaveInstanceState(out);}
    @Override protected void onDestroy(){if(popup!=null)popup.dismiss();main.removeCallbacksAndMessages(null);io.shutdownNow();super.onDestroy();}
    private void refresh(){
        updateConnection();
        if(!refreshing.compareAndSet(false,true))return;
        io.execute(()->{
            try {
                AppState s=AppState.get(this);List<SharedFile> items=s.repository().list();Map<String,Boolean> ok=new HashMap<>();
                for(SharedFile f:items){if(Thread.currentThread().isInterrupted())return;ok.put(f.id,s.available(f));}
                long free=s.repository().root().getUsableSpace();String root=s.repository().root().getAbsolutePath(),warning=s.repository().warning()+s.transfers().warning();
                main.post(()->{if(isDestroyed())return;state=s;all=items;availability=ok;storage.setText("接收目录："+root+"\n可用 "+FileNames.size(free)+(warning.isEmpty()?"":" · "+warning));applyList();});
            }catch(IOException|RuntimeException e){main.post(()->{if(!isDestroyed()){status.setText("存储初始化失败");emptyText.setText("共享列表读取失败，未覆盖原数据");toast(e.getMessage());}});}
            finally{refreshing.set(false);}
        });
    }
    private void updateConnection(){
        TransferService.Snapshot service=TransferService.snapshot;
        List<NetworkAddresses.Address> addresses=TransferService.enabled(this)&&service.state!=ServicePolicy.State.STOPPED?service.addresses:NetworkAddresses.find(this);NetworkAddresses.Address chosen=null;
        for(NetworkAddresses.Address a:addresses)if(a.ip.equals(selectedIp))chosen=a;
        if(chosen==null&&!addresses.isEmpty())chosen=addresses.get(0);
        boolean running=TransferService.running;
        String newUrl=chosen!=null&&running?chosen.url():"";if(chosen!=null)selectedIp=chosen.ip;
        startStop.setEnabled(true);startStop.setText(running||TransferService.starting?"停止服务":"启动服务");
        String stateMessage=!running&&!TransferService.starting&&TransferService.enabled(this)?"服务未运行，请点击启动":"服务未运行";String message=(running||TransferService.starting?service.message:stateMessage)+" · "+(TransferService.continuous(this)?"持续在线":"智能省电")+" · "+service.active+" 个任务";
        status.setText(message);status.setMaxLines(3);
        if(!newUrl.equals(currentUrl)||!newUrl.equals(renderedUrl)) {
            currentUrl=newUrl;address.setText(newUrl.isEmpty()?"启动后显示访问地址":newUrl+"  ▣");
            if(newUrl.isEmpty()){qr.setImageResource(R.drawable.empty_files);qrBitmap=null;renderedUrl="";}
            else {renderedUrl=newUrl;String expected=newUrl;io.execute(()->{try{Bitmap bitmap=createQr(expected);main.post(()->{if(!isDestroyed()&&expected.equals(currentUrl)){qrBitmap=bitmap;qr.setImageBitmap(bitmap);}});}catch(WriterException e){main.post(()->toast("二维码生成失败"));}});}
        }
        if(currentUrl.isEmpty()&&qr.getDrawable()==null)qr.setImageResource(R.drawable.empty_files);
    }
    public static Bitmap createQr(String url)throws WriterException {
        Map<EncodeHintType,Object> hints=new EnumMap<>(EncodeHintType.class);hints.put(EncodeHintType.MARGIN,4);hints.put(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.M);hints.put(EncodeHintType.CHARACTER_SET,"UTF-8");
        BitMatrix matrix=new QRCodeWriter().encode(url,BarcodeFormat.QR_CODE,512,512,hints);Bitmap b=Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888);
        int[] pixels=new int[512*512];for(int y=0;y<512;y++)for(int x=0;x<512;x++)pixels[y*512+x]=matrix.get(x,y)?Color.BLACK:Color.WHITE;b.setPixels(pixels,0,512,0,0,512,512);return b;
    }
    private void toggleService(){
        if(TransferService.running||TransferService.starting){TransferService.requestStop(this);main.postDelayed(this::refresh,300);return;}
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);return;}
        startServiceNow();
    }
    private void startServiceNow(){try{startForegroundService(new Intent(this,TransferService.class).setAction(TransferService.START));startStop.setEnabled(false);main.postDelayed(this::refresh,500);}catch(RuntimeException e){toast("服务启动失败："+e.getMessage());}}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==NOTIFY){if(results.length==0||results[0]!=PackageManager.PERMISSION_GRANTED)toast("通知未授权，可在系统的运行中应用中停止服务");startServiceNow();}}
    private void copyAddress(){if(currentUrl.isEmpty()){toast("请先启动服务并连接局域网");return;}android.content.ClipboardManager c=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);c.setPrimaryClip(ClipData.newPlainText("局域网访问地址",currentUrl));toast("完整地址已复制");}
    private void importFiles() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.pick_files_title)
                .setMessage(R.string.pick_files_explanation)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.pick_files_open, (dialog, which) -> openDocumentPicker())
                .show();
    }

    private void openDocumentPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, IMPORT);
        } catch (ActivityNotFoundException e) {
            toast(getString(R.string.pick_files_unavailable));
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request==DIAGNOSTICS){if(result==RESULT_OK&&data!=null&&data.getData()!=null)saveDiscoveryDiagnostics(data.getData());return;}if(request!=IMPORT||result!=RESULT_OK||data==null)return;
        List<Uri> uris=new ArrayList<>();if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)uris.add(data.getClipData().getItemAt(i).getUri());else if(data.getData()!=null)uris.add(data.getData());
        int flags=data.getFlags();status.setText("正在导入 "+uris.size()+" 个文件…");
        io.execute(()->{int count=0;String failure="";for(Uri uri:uris)try{AppState.get(this).importDocument(uri,flags);count++;}catch(IOException|RuntimeException e){failure=e.getMessage();}int added=count;String error=failure;main.post(()->{if(!isDestroyed()){toast("已共享 "+added+" 个文件"+(error.isEmpty()?"":"；部分失败："+error));refresh();}});});
    }
    private void menu(View anchor){
        if(popup!=null&&popup.isShowing()){popup.dismiss();return;}
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setBackgroundResource(R.drawable.menu_background);
        ScrollView menuScroll=new ScrollView(this);menuScroll.setFillViewport(false);menuScroll.addView(content);int maxHeight=(int)(getResources().getDisplayMetrics().heightPixels*.75f);
        popup=new PopupWindow(menuScroll,dp(190),Math.min(maxHeight,dp(570)),true);popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));popup.setOutsideTouchable(true);popup.setElevation(dp(12));
        addMenu(content,"复制地址",this::copyAddress);addMenu(content,"分享二维码",this::shareQr);addMenu(content,"导入新文件",this::importFiles);
        addMenu(content,"运行模式 / 后台指引",this::chooseMode);addMenu(content,"局域网访问授权",this::pairing);addMenu(content,"传输任务中心",this::taskCenter);
        addMenu(content,"选择网络地址",this::chooseAddress);addMenu(content,TransferService.running||TransferService.starting?"停止服务":"启动服务",this::toggleService);
        addMenu(content,"导出附近设备诊断日志",this::exportDiscoveryDiagnostics);addMenu(content,"附近设备连接帮助",this::nearbyHelp);
        if(BuildConfig.DEBUG)addMenu(content,"注入模拟设备（仅测试）",()->{if(discoveryCtl==null)return;discoveryCtl.injectMockDevicesForDebug();switchTab(1);toast("已注入模拟数据，仅用于测试界面");});
        addMenu(content,"局域网连接帮助",()->new AlertDialog.Builder(this).setTitle("局域网连接帮助").setMessage("手机与电脑需在同一局域网，或让电脑连接手机热点。\n\n请检查：\n• 地址端口必须为12123\n• 路由器未开启AP/客户端隔离\n• 避免访客WiFi、VPN或防火墙拦截\n• 电脑与手机的子网掩码/网段相容\n• 网络切换后使用更新地址\n\nHTTP未加密，仅在可信局域网共享。接收文件位于页面底部所示目录，可逐项通过系统分享导出。").setPositiveButton("知道了",null).show());
        popup.showAsDropDown(anchor,-dp(132),0,Gravity.END);
    }
    private void chooseMode(){new AlertDialog.Builder(this).setTitle("运行模式").setSingleChoiceItems(new String[]{"智能省电：仅活动传输时持锁，锁屏在线受系统限制","持续在线：服务运行时持锁，耗电较高"},TransferService.continuous(this)?1:0,(d,n)->{
        TransferService.settings(this).edit().putBoolean("continuous",n==1).apply();if(TransferService.enabled(this))startService(new Intent(this,TransferService.class).setAction(TransferService.REFRESH));d.dismiss();refresh();
    }).setNeutralButton("系统后台设置",(d,n)->new AlertDialog.Builder(this).setTitle("后台运行指引").setMessage("OPPO / 一加 / 真我：应用信息 → 电池耗电管理，按需允许后台活动、自启动。菜单名称随系统版本变化。可在最近任务中锁定应用。\n\n其他系统：应用信息 → 电池 → 不受限制。持续在线更耗电，仍不能保证系统不回收。强行停止或重启手机后请手动启动服务。\n\n省电/Doze 和厂商策略可能中断网络；恢复后仅恢复用户开启的服务。").setPositiveButton("打开应用设置",(a,b)->startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())))).setNegativeButton("关闭",null).show()).setNegativeButton("取消",null).show();}
    private void pairing(){
        String code=TransferService.settings(this).getString("pairing_token","");
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("局域网访问授权");
        if(code.isEmpty()){
            dialog.setMessage("当前未启用。可信局域网设备可直接访问。启用后，文件和任务接口均需输入4位数字配对码。HTTP不加密，请勿用于不可信网络。");
        }else{
            LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(24),dp(4),dp(24),dp(12));
            TextView hint=new TextView(this);hint.setText("电脑网页配对时输入此4位数字");hint.setTextColor(Color.parseColor("#5B6C65"));hint.setTextSize(14);hint.setGravity(Gravity.CENTER);panel.addView(hint,new LinearLayout.LayoutParams(-1,dp(36)));
            TextView digits=new TextView(this);digits.setText(code);digits.setTextColor(Color.parseColor("#147B63"));digits.setTextSize(34);digits.setTypeface(android.graphics.Typeface.MONOSPACE,android.graphics.Typeface.BOLD);digits.setLetterSpacing(.28f);digits.setGravity(Gravity.CENTER);digits.setContentDescription("四位数字配对码 "+code);panel.addView(digits,new LinearLayout.LayoutParams(-1,dp(58)));
            TextView note=new TextView(this);note.setText("更换配对码会使旧会话失效。配对码不会放入地址或二维码。HTTP仅用于可信局域网。错误尝试过多时会短暂限制该设备重试。");note.setTextColor(Color.parseColor("#7D8D86"));note.setTextSize(12);note.setGravity(Gravity.CENTER);panel.addView(note,new LinearLayout.LayoutParams(-1,-2));
            dialog.setView(panel);
        }
        dialog.setPositiveButton(code.isEmpty()?"启用4位配对":"更换配对码",(d,n)->setPairing(AccessControl.newPairingCode()))
            .setNeutralButton("关闭授权",(d,n)->{if(code.isEmpty())return;new AlertDialog.Builder(this).setTitle("关闭访问授权？").setMessage("同一网络中的设备将可以直接读取和管理共享文件。仅在可信局域网关闭。").setPositiveButton("关闭授权",(a,b)->setPairing("")).setNegativeButton("取消",null).show();})
            .setNegativeButton("返回",null).show();
    }
    private void setPairing(String token){io.execute(()->{try{AppState app=AppState.get(this);if(!TransferService.settings(this).edit().putString("pairing_token",token).commit())throw new IOException("授权设置保存失败");app.configureAuthorization(token);main.post(this::pairing);}catch(IOException e){main.post(()->toast(e.getMessage()));}});}
    private void taskCenter(){
        TextView text=new TextView(this);text.setTextSize(13);text.setPadding(dp(16),dp(12),dp(16),dp(12));ScrollView scroll=new ScrollView(this);scroll.addView(text);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("持久化传输任务").setView(scroll).setPositiveButton("关闭",null).create();
        Runnable refreshTasks=new Runnable(){public void run(){if(!dialog.isShowing()||isDestroyed())return;io.execute(()->{try{StringBuilder content=new StringBuilder("上传/下载任务 · 每秒刷新\n下载由浏览器Range续传；速度为最近分块/请求平均值。\n\n");for(Map<String,Object> t:AppState.get(MainActivity.this).transfers().list())content.append(t.get("name")).append(" · ").append(t.get("direction")).append("\n").append(t.get("state")).append(" · ").append(t.get("peer")).append("\n").append(FileNames.size(((Number)t.get("offset")).longValue()+((Number)t.get("inFlight")).longValue())).append(" / ").append(FileNames.size(((Number)t.get("size")).longValue())).append(" · ").append(FileNames.size(((Number)t.get("speed")).longValue())).append("/s\n").append(t.get("error")).append("\n\n");main.post(()->{if(dialog.isShowing()){text.setText(content);main.postDelayed(this,1000);}});}catch(IOException e){main.post(()->text.setText(e.getMessage()));}});}};
        dialog.setOnDismissListener(d->main.removeCallbacks(refreshTasks));dialog.show();main.post(refreshTasks);
    }
    private void addMenu(LinearLayout parent,String text,Runnable action){TextView item=new TextView(this);item.setText(text);item.setTextSize(15);item.setTextColor(Color.rgb(45,62,54));item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(18),0,dp(12),0);parent.addView(item,new LinearLayout.LayoutParams(-1,dp(47)));item.setOnClickListener(v->{popup.dismiss();action.run();});}
    private void chooseAddress(){List<NetworkAddresses.Address> addresses=NetworkAddresses.find(this);if(addresses.isEmpty()){toast("未找到可用局域网IPv4");return;}String[] labels=new String[addresses.size()];int checked=0;for(int i=0;i<labels.length;i++){labels[i]=addresses.get(i).toString();if(addresses.get(i).ip.equals(selectedIp))checked=i;}new AlertDialog.Builder(this).setTitle("选择访问地址").setSingleChoiceItems(labels,checked,(d,which)->{selectedIp=addresses.get(which).ip;updateConnection();d.dismiss();}).setNegativeButton("取消",null).show();}
    private void shareQr(){
        if(qrBitmap==null||currentUrl.isEmpty()){toast("请先启动服务生成二维码");return;}Bitmap bitmap=qrBitmap;String url=currentUrl;
        io.execute(()->{try(FileOutputStream out=new FileOutputStream(new File(getCacheDir(),"qr.png"))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("二维码导出失败");out.getFD().sync();main.post(()->sendShare(Uri.parse("content://com.lan.filetransfer.files/qr.png"),"image/png",url));}catch(IOException e){main.post(()->toast("二维码分享失败"));}});
    }
    private static final String REALME_OSHARE_PACKAGE="com.coloros.oshare";
    private Intent shareIntent(Uri uri,String mime,String text){
        Intent intent=new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,uri).putExtra(Intent.EXTRA_TEXT,text).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri(text,uri));
        return intent;
    }
    private static final String HUAWEI_SHARE_PACKAGE="com.huawei.android.instantshare";
    private void sendShare(Uri uri,String mime,String text){
        try{startActivity(Intent.createChooser(shareIntent(uri,mime,text),"系统分享"));}
        catch(ActivityNotFoundException e){toast("没有可用的分享应用");}
    }
    /** Uses Huawei's installed Share app via the standard Android file-share contract. */
    private void sendHuaweiShare(Uri uri,String mime,String text){
        try{startActivity(shareIntent(uri,mime,text).setPackage(HUAWEI_SHARE_PACKAGE));}
        catch(ActivityNotFoundException|SecurityException e){toast("华为分享不可用，请确认系统组件已启用，或改用系统分享");}
    }
    /** Launches realme/OPlus Share via ACTION_SEND; uses a tested OEM entry with package fallback. */
    private void sendRealmeShare(Uri uri,String mime,String text){
        Intent intent=shareIntent(uri,mime,text);
        try{
            intent.setClassName(REALME_OSHARE_PACKAGE,"com.oplus.oshare.ui.ShareActivity");
            startActivity(intent);
        }catch(ActivityNotFoundException|SecurityException unavailable){
            try{startActivity(shareIntent(uri,mime,text).setPackage(REALME_OSHARE_PACKAGE));}
            catch(ActivityNotFoundException|SecurityException fallbackFailure){toast("真我互传入口不可用，请改用系统分享");}
        }
    }
    /** Launches realme/OPlus Share via ACTION_SEND; uses a tested OEM entry with package fallback. */
    private void applyList(){
        String key=search.getText().toString().toLowerCase(Locale.ROOT);List<SharedFile> visible=new ArrayList<>();for(SharedFile f:all)if(f.displayName.toLowerCase(Locale.ROOT).contains(key))visible.add(f);
        if(sort==0)visible.sort(Comparator.comparing(f->f.displayName.toLowerCase(Locale.ROOT)));else if(sort==1)visible.sort(Comparator.comparingLong((SharedFile f)->f.size).reversed());else visible.sort(Comparator.comparingLong((SharedFile f)->f.addedTime).reversed());
        adapter.set(visible);findViewById(R.id.empty).setVisibility(visible.isEmpty()?View.VISIBLE:View.GONE);emptyText.setText(all.isEmpty()?"共享文件为空，请先导入":"没有匹配的共享文件");
    }
    private void actions(SharedFile file){
        boolean received=file.canModify();
        String[] options=received
            ?new String[]{"通过华为分享发送","通过真我互传发送","通过系统分享导出","取消共享（保留文件）","重命名","删除接收文件"}
            :new String[]{"通过华为分享发送","通过真我互传发送","通过系统分享","取消共享（保留原文件）"};
        new AlertDialog.Builder(this).setTitle(file.displayName).setItems(options,(dialog,index)->{
            if(index<=2&&!availability.getOrDefault(file.id,false)){toast("文件不可用，请重新导入");return;}
            Uri uri=received?Uri.parse("content://com.lan.filetransfer.files/received/"+file.id):Uri.parse(file.location);
            if(index==0){sendHuaweiShare(uri,file.mimeType,file.displayName);return;}
            if(index==1){sendRealmeShare(uri,file.mimeType,file.displayName);return;}
            if(index==2){sendShare(uri,file.mimeType,file.displayName);return;}
            int actionIndex=index-3;
            if(actionIndex==0){
                new AlertDialog.Builder(this).setTitle("取消共享？").setMessage("仅移除共享记录，不删除手机原文件。你也可以选择“删除接收文件”永久删除APP接收目录中的文件。").setNegativeButton("返回",null).setPositiveButton("仅取消共享",(a,b)->mutate(()->state.repository().unshare(file.id))).show();
            }else if(received&&actionIndex==1){
                EditText input=new EditText(this);input.setSingleLine(true);input.setText(file.displayName);
                new AlertDialog.Builder(this).setTitle("重命名接收文件").setView(input).setNegativeButton("取消",null).setPositiveButton("保存",(a,b)->mutate(()->state.repository().rename(file.id,input.getText().toString()))).show();
            }else if(received&&actionIndex==2){
                new AlertDialog.Builder(this).setTitle("永久删除接收文件？").setMessage("将删除APP接收目录中的“"+file.displayName+"”，无法撤销。").setNegativeButton("取消",null).setPositiveButton("永久删除",(a,b)->mutate(()->state.repository().delete(file.id))).show();
            }
        }).show();
    }
    private interface Operation{void run()throws IOException;}
    private void mutate(Operation operation){io.execute(()->{try{operation.run();main.post(()->{toast("操作成功");refresh();});}catch(IOException|RuntimeException e){main.post(()->toast(e.getMessage()));}});}
    private void showAbout(boolean show){switchTab(show?2:0);}
    private void switchTab(int tab){currentTab=Math.max(0,Math.min(2,tab));findViewById(R.id.transfer_page).setVisibility(currentTab==0?View.VISIBLE:View.GONE);findViewById(R.id.devices_page).setVisibility(currentTab==1?View.VISIBLE:View.GONE);findViewById(R.id.about_page).setVisibility(currentTab==2?View.VISIBLE:View.GONE);int selected=Color.parseColor("#169778"),idle=Color.parseColor("#7E8883");((TextView)findViewById(R.id.nav_transfer)).setTextColor(currentTab==0?selected:idle);((TextView)findViewById(R.id.nav_devices)).setTextColor(currentTab==1?selected:idle);((TextView)findViewById(R.id.nav_about)).setTextColor(currentTab==2?selected:idle);}
    private void renderNearby(){
        if(nearbyAdapter==null)return;List<DeviceRecord> visible=new ArrayList<>();
        for(DeviceRecord d:nearbyDevices)if(showAllDevices||d.modelInfo.category==ModelNameResolver.Category.PHONE||d.modelInfo.category==ModelNameResolver.Category.TABLET)visible.add(d);
        nearbyAdapter.submit(visible);nearbyEmpty.setVisibility(visible.isEmpty()?View.VISIBLE:View.GONE);if(!visible.isEmpty())return;
        HuaweiDiscoveryController.State current=discoveryCtl==null?HuaweiDiscoveryController.State.IDLE:discoveryCtl.state();String message;
        if(current==HuaweiDiscoveryController.State.NO_WIFI)message="未检测到 Wi-Fi 局域网地址\n请连接同一 Wi-Fi 或开启手机热点";
        else if(current==HuaweiDiscoveryController.State.PORT_CONFLICT)message="UDP 5684 被占用\n关闭其他互传软件后点刷新";
        else if(current==HuaweiDiscoveryController.State.ERROR)message="发现服务异常\n请检查网络后点刷新";
        else if(current==HuaweiDiscoveryController.State.SCANNING)message="正在搜索…\n请确认目标华为手机已开启华为分享并处于同一 Wi-Fi\n若仍未发现，可尝试进入华为分享接收页、设为所有人可见，或检查 AP 隔离";
        else message="附近设备扫描已停止\n返回前台后会自动重新扫描";nearbyEmpty.setText(message);
    }
    private void showDeviceDetails(DeviceRecord d){
        deviceDetailsShowing=true;String type=d.modelInfo.category==ModelNameResolver.Category.PHONE?"华为手机":d.modelInfo.category==ModelNameResolver.Category.TABLET?"华为平板":d.modelInfo.category==ModelNameResolver.Category.COMPUTER?"电脑/兼容设备":"其他设备";
        String confidence=d.modelInfo.confidence==ModelNameResolver.Confidence.MODEL_GUESS_EXACT_NAME?"名称匹配（依据默认设备名推测，改过名可能不准）":d.modelInfo.confidence==ModelNameResolver.Confidence.MODEL_HINT_PARTIAL_NAME?"名称关键词提示（非确认型号）":d.modelInfo.confidence==ModelNameResolver.Confidence.MODEL_UNKNOWN_CUSTOM_NAME?"自定义名称，无法推断具体型号":"不适用";
        String idTail=d.udid.substring(Math.max(0,d.udid.length()-6));
        String body="设备名："+d.deviceName+"\n类型："+type+"\n型号识别："+d.modelInfo.displayTitle+"\n推测依据："+confidence+"\nIP："+d.ip+"\nTCP 动态端口（非 UDP 5684）："+d.tcpPort+"\n能力位："+d.firstCap+"\n接收位 bit 256："+(d.acceptsDeclared?"已声明":"未声明（仍可能可连接）")+"\nUDID 尾号："+idTail+"\n最后活跃："+Math.max(0,(System.currentTimeMillis()-d.lastSeenMs)/1000)+" 秒前\n\n当前仅支持设备发现；点击不会连接对方。\n\n原始 JSON：\n"+d.rawJsonCompact;
        TextView raw=new TextView(this);raw.setText(body);raw.setTextIsSelectable(true);raw.setTextSize(12);raw.setTypeface(android.graphics.Typeface.MONOSPACE);raw.setPadding(dp(16),dp(8),dp(16),dp(8));ScrollView scroll=new ScrollView(this);scroll.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,Math.min(dp(420),(int)(getResources().getDisplayMetrics().heightPixels*0.65f))));scroll.addView(raw);
        new AlertDialog.Builder(this).setTitle(d.modelInfo.displayTitle).setView(scroll).setPositiveButton("复制原始信息",(dialog,which)->{android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);cm.setPrimaryClip(ClipData.newPlainText("附近设备诊断",d.rawJsonCompact));toast("原始信息已复制");}).setNegativeButton("关闭",null).setOnDismissListener(dialog->deviceDetailsShowing=false).show();
    }
    private void nearbyHelp(){new AlertDialog.Builder(this).setTitle("附近设备连接帮助").setMessage("请在华为手机开启「华为分享」，首次查找建议设置为「所有人可见（10分钟）」或停留在接收页面并保持亮屏。\n\n手机和本应用设备必须连接同一 Wi-Fi；请检查访客网络、AP/客户端隔离和 VPN。部分旧版 EMUI/HarmonyOS 可能使用蓝牙或 Wi-Fi Direct 发现，本功能只扫描局域网 CoAP。\n\n型号仅依据设备默认名称推测。自定义名称不会被当成准确硬件型号。当前版本仅支持发现与型号展示，不支持华为原生文件传输。").setPositiveButton("知道了",null).show();}
    private void exportDiscoveryDiagnostics(){new AlertDialog.Builder(this).setTitle("导出附近设备诊断日志").setMessage("文件包含局域网 IP、UDID、设备名称和协议采样，请仅发送给开发者排查。是否继续选择保存位置？").setNegativeButton("取消",null).setPositiveButton("继续",(d,w)->{Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"huawei-discovery-"+new SimpleDateFormat("yyyyMMdd-HHmmss",Locale.ROOT).format(new Date())+".json");try{startActivityForResult(intent,DIAGNOSTICS);}catch(ActivityNotFoundException e){toast("系统未提供文件保存选择器");}}).show();}
    private void saveDiscoveryDiagnostics(Uri uri){HuaweiDiscoveryController controller=discoveryCtl;if(controller==null){toast("当前没有诊断数据");return;}String json=controller.buildDiagnosticsJson();io.execute(()->{try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("无法打开目标文件");out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));out.flush();main.post(()->toast("诊断日志已导出"));}catch(IOException|RuntimeException e){main.post(()->toast("导出失败："+e.getMessage()));}});}
    @Override public void onBackPressed(){if(popup!=null&&popup.isShowing())popup.dismiss();else if(currentTab!=0)switchTab(0);else super.onBackPressed();}
    private int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    private void toast(String message){if(!isFinishing()&&!isDestroyed())Toast.makeText(this,message==null?"操作失败":message,Toast.LENGTH_SHORT).show();}
    private final class FileAdapter extends RecyclerView.Adapter<FileHolder>{
        private List<SharedFile> data=new ArrayList<>();FileAdapter(){setHasStableIds(true);}
        private Map<String,Boolean> shownAvailability=new HashMap<>();
        void set(List<SharedFile> value){List<SharedFile> old=data;Map<String,Boolean> oldAvailability=shownAvailability;Map<String,Boolean> nextAvailability=new HashMap<>(availability);
            DiffUtil.DiffResult diff=DiffUtil.calculateDiff(new DiffUtil.Callback(){public int getOldListSize(){return old.size();}public int getNewListSize(){return value.size();}public boolean areItemsTheSame(int a,int b){return old.get(a).id.equals(value.get(b).id);}public boolean areContentsTheSame(int a,int b){SharedFile x=old.get(a),y=value.get(b);return x.displayName.equals(y.displayName)&&x.size==y.size&&Objects.equals(oldAvailability.get(x.id),nextAvailability.get(y.id));}});
            data=new ArrayList<>(value);shownAvailability=nextAvailability;diff.dispatchUpdatesTo(this);
        }
        @Override public long getItemId(int position){UUID id=UUID.fromString(data.get(position).id);return id.getMostSignificantBits()^id.getLeastSignificantBits();}
        @Override public int getItemCount(){return data.size();}
        @Override public FileHolder onCreateViewHolder(ViewGroup p,int type){return new FileHolder(LayoutInflater.from(p.getContext()).inflate(R.layout.item_file,p,false));}
        @Override public void onBindViewHolder(FileHolder h,int position){SharedFile f=data.get(position);h.name.setText(f.displayName);boolean ok=availability.getOrDefault(f.id,false);String date=new SimpleDateFormat("MM-dd HH:mm",Locale.CHINA).format(new Date(f.addedTime));h.meta.setText((ok?FileNames.size(f.size):"文件不可用")+" · "+date+" · "+(f.canModify()?"接收":"SAF"));h.itemView.setAlpha(ok?1f:.55f);h.action.setOnClickListener(v->actions(f));}
    }
    private static final class FileHolder extends RecyclerView.ViewHolder{final TextView name,meta;final Button action;FileHolder(View v){super(v);name=v.findViewById(R.id.file_name);meta=v.findViewById(R.id.file_meta);action=v.findViewById(R.id.file_actions);}}
}
