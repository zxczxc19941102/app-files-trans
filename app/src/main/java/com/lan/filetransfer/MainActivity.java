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
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.lan.filetransfer.core.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reference-inspired native UI. Metadata/provider work is kept off the UI thread. */
public final class MainActivity extends Activity {
    private static final int IMPORT=100,NOTIFY=101;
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
    private final Runnable tick=new Runnable(){@Override public void run(){if(!resumed)return;refresh();main.postDelayed(this,2000);}};

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);setContentView(R.layout.activity_main);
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
        findViewById(R.id.nav_transfer).setOnClickListener(v->showAbout(false));findViewById(R.id.nav_about).setOnClickListener(v->showAbout(true));
        findViewById(R.id.search_toggle).setOnClickListener(v->{View bar=findViewById(R.id.search_bar);bar.setVisibility(bar.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);});
        findViewById(R.id.sort).setOnClickListener(v->new AlertDialog.Builder(this).setTitle("共享文件排序").setSingleChoiceItems(new String[]{"名称 A-Z","大小 从大到小","添加时间 最新在前"},sort,(d,which)->{sort=which;applyList();d.dismiss();}).show());
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){applyList();}public void afterTextChanged(Editable e){}});
        ((TextView)findViewById(R.id.about_text)).setText("文件传输助手\n版本 V"+BuildConfig.VERSION_NAME+"\n\n固定端口：12123\n\n1. 手机与电脑连接同一WiFi，或电脑连接手机热点。\n2. 点击启动服务，在电脑浏览器输入手机显示的完整地址。\n3. 点击＋导入多个本地文件；电脑上传的文件自动加入共享列表。\n4. 取消共享只移除记录，不删除原文件。只有APP接收的文件可以重命名或删除。\n\n安全提示\nHTTP未加密，仅适用于可信局域网。不要映射到公网；网络内其他设备可读取共享文件、上传和管理接收文件。\n\n连接排查\n检查双方网段、WiFi/AP隔离、访客网络和防火墙；关闭VPN后重试。热点需保持开启。\n\n后台运行\n可按需允许通知与电池后台运行。系统和厂商省电策略仍可能中断服务；停止后需重新启动。\n\n接收目录位于应用专属外部存储Received。可通过文件项的系统分享功能导出。卸载APP将删除接收文件，请先备份。\n\n所有网页资源离线提供，不自动安装APK或执行任何文件。\n\n点击底部“传电脑”返回。");
        if(saved!=null)selectedIp=saved.getString("selectedIp","");
    }
    @Override protected void onResume(){super.onResume();resumed=true;main.removeCallbacks(tick);main.post(tick);}
    @Override protected void onPause(){resumed=false;main.removeCallbacks(tick);super.onPause();}
    @Override protected void onSaveInstanceState(Bundle out){out.putString("selectedIp",selectedIp);super.onSaveInstanceState(out);}
    @Override protected void onDestroy(){if(popup!=null)popup.dismiss();main.removeCallbacksAndMessages(null);io.shutdownNow();super.onDestroy();}
    private void refresh(){
        updateConnection();
        if(!refreshing.compareAndSet(false,true))return;
        io.execute(()->{
            try {
                AppState s=AppState.get(this);List<SharedFile> items=s.repository().list();Map<String,Boolean> ok=new HashMap<>();
                for(SharedFile f:items){if(Thread.currentThread().isInterrupted())return;ok.put(f.id,s.available(f));}
                long free=s.repository().root().getUsableSpace();String root=s.repository().root().getAbsolutePath(),warning=s.repository().warning();
                main.post(()->{if(isDestroyed())return;state=s;all=items;availability=ok;storage.setText("接收目录："+root+"\n可用 "+FileNames.size(free)+(warning.isEmpty()?"":" · "+warning));applyList();});
            }catch(IOException|RuntimeException e){main.post(()->{if(!isDestroyed()){status.setText("存储初始化失败");emptyText.setText("共享列表读取失败，未覆盖原数据");toast(e.getMessage());}});}
            finally{refreshing.set(false);}
        });
    }
    private void updateConnection(){
        List<NetworkAddresses.Address> addresses=NetworkAddresses.find(this);NetworkAddresses.Address chosen=null;
        for(NetworkAddresses.Address a:addresses)if(a.ip.equals(selectedIp))chosen=a;
        if(chosen==null&&!addresses.isEmpty())chosen=addresses.get(0);
        boolean running=TransferService.running;
        String newUrl=chosen!=null&&running?chosen.url():"";if(chosen!=null)selectedIp=chosen.ip;
        startStop.setEnabled(!TransferService.starting);startStop.setText(TransferService.starting?"启动中…":running?"停止服务":"启动服务");
        String message=TransferService.starting?"正在启动":running?(chosen==null?"网络已断开，请检查WiFi或热点":"● 服务运行中"):"服务已停止";
        if(!TransferService.error.isEmpty())message=TransferService.error;
        else if(addresses.isEmpty())message="请连接WiFi或开启热点";
        status.setText(message);status.setMaxLines(2);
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
        if(TransferService.running){stopService(new Intent(this,TransferService.class));main.postDelayed(this::refresh,300);return;}
        if(TransferService.starting)return;
        if(NetworkAddresses.find(this).isEmpty()){toast("未找到局域网IPv4，请先连接WiFi或开启热点");return;}
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);return;}
        startServiceNow();
    }
    private void startServiceNow(){try{startForegroundService(new Intent(this,TransferService.class));startStop.setEnabled(false);main.postDelayed(this::refresh,500);}catch(RuntimeException e){toast("服务启动失败："+e.getMessage());}}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==NOTIFY){if(results.length==0||results[0]!=PackageManager.PERMISSION_GRANTED)toast("通知未授权，可在系统的运行中应用中停止服务");startServiceNow();}}
    private void copyAddress(){if(currentUrl.isEmpty()){toast("请先启动服务并连接局域网");return;}android.content.ClipboardManager c=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);c.setPrimaryClip(ClipData.newPlainText("局域网访问地址",currentUrl));toast("完整地址已复制");}
    private void importFiles(){Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);try{startActivityForResult(intent,IMPORT);}catch(ActivityNotFoundException e){toast("系统未提供文档选择器");}}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request!=IMPORT||result!=RESULT_OK||data==null)return;
        List<Uri> uris=new ArrayList<>();if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)uris.add(data.getClipData().getItemAt(i).getUri());else if(data.getData()!=null)uris.add(data.getData());
        int flags=data.getFlags();status.setText("正在导入 "+uris.size()+" 个文件…");
        io.execute(()->{int count=0;String failure="";for(Uri uri:uris)try{AppState.get(this).importDocument(uri,flags);count++;}catch(IOException|RuntimeException e){failure=e.getMessage();}int added=count;String error=failure;main.post(()->{if(!isDestroyed()){toast("已共享 "+added+" 个文件"+(error.isEmpty()?"":"；部分失败："+error));refresh();}});});
    }
    private void menu(View anchor){
        if(popup!=null&&popup.isShowing()){popup.dismiss();return;}
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setBackgroundResource(R.drawable.menu_background);
        popup=new PopupWindow(content,dp(176),ViewGroup.LayoutParams.WRAP_CONTENT,true);popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));popup.setOutsideTouchable(true);popup.setElevation(dp(12));
        addMenu(content,"复制地址",this::copyAddress);addMenu(content,"分享二维码",this::shareQr);addMenu(content,"导入新文件",this::importFiles);
        addMenu(content,"选择网络地址",this::chooseAddress);addMenu(content,TransferService.running?"停止服务":"启动服务",this::toggleService);
        addMenu(content,"局域网连接帮助",()->new AlertDialog.Builder(this).setTitle("局域网连接帮助").setMessage("手机与电脑需在同一局域网，或让电脑连接手机热点。\n\n请检查：\n• 地址端口必须为12123\n• 路由器未开启AP/客户端隔离\n• 避免访客WiFi、VPN或防火墙拦截\n• 电脑与手机的子网掩码/网段相容\n• 网络切换后使用更新地址\n\nHTTP未加密，仅在可信局域网共享。接收文件位于页面底部所示目录，可逐项通过系统分享导出。").setPositiveButton("知道了",null).show());
        popup.showAsDropDown(anchor,-dp(132),0,Gravity.END);
    }
    private void addMenu(LinearLayout parent,String text,Runnable action){TextView item=new TextView(this);item.setText(text);item.setTextSize(15);item.setTextColor(Color.rgb(45,62,54));item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(18),0,dp(12),0);parent.addView(item,new LinearLayout.LayoutParams(-1,dp(47)));item.setOnClickListener(v->{popup.dismiss();action.run();});}
    private void chooseAddress(){List<NetworkAddresses.Address> addresses=NetworkAddresses.find(this);if(addresses.isEmpty()){toast("未找到可用局域网IPv4");return;}String[] labels=new String[addresses.size()];int checked=0;for(int i=0;i<labels.length;i++){labels[i]=addresses.get(i).toString();if(addresses.get(i).ip.equals(selectedIp))checked=i;}new AlertDialog.Builder(this).setTitle("选择访问地址").setSingleChoiceItems(labels,checked,(d,which)->{selectedIp=addresses.get(which).ip;updateConnection();d.dismiss();}).setNegativeButton("取消",null).show();}
    private void shareQr(){
        if(qrBitmap==null||currentUrl.isEmpty()){toast("请先启动服务生成二维码");return;}Bitmap bitmap=qrBitmap;String url=currentUrl;
        io.execute(()->{try(FileOutputStream out=new FileOutputStream(new File(getCacheDir(),"qr.png"))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("二维码导出失败");out.getFD().sync();main.post(()->sendShare(Uri.parse("content://com.lan.filetransfer.files/qr.png"),"image/png",url));}catch(IOException e){main.post(()->toast("二维码分享失败"));}});
    }
    private void sendShare(Uri uri,String mime,String text){Intent i=new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,uri).putExtra(Intent.EXTRA_TEXT,text).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);i.setClipData(ClipData.newRawUri("共享文件",uri));try{startActivity(Intent.createChooser(i,"系统分享"));}catch(ActivityNotFoundException e){toast("没有可用的分享应用");}}
    private void applyList(){
        String key=search.getText().toString().toLowerCase(Locale.ROOT);List<SharedFile> visible=new ArrayList<>();for(SharedFile f:all)if(f.displayName.toLowerCase(Locale.ROOT).contains(key))visible.add(f);
        if(sort==0)visible.sort(Comparator.comparing(f->f.displayName.toLowerCase(Locale.ROOT)));else if(sort==1)visible.sort(Comparator.comparingLong((SharedFile f)->f.size).reversed());else visible.sort(Comparator.comparingLong((SharedFile f)->f.addedTime).reversed());
        adapter.set(visible);findViewById(R.id.empty).setVisibility(visible.isEmpty()?View.VISIBLE:View.GONE);emptyText.setText(all.isEmpty()?"共享文件为空，请先导入":"没有匹配的共享文件");
    }
    private void actions(SharedFile f){String[] options=f.canModify()?new String[]{"通过系统分享导出","取消共享（保留文件）","重命名","删除接收文件"}:new String[]{"通过系统分享","取消共享（保留原文件）"};new AlertDialog.Builder(this).setTitle(f.displayName).setItems(options,(d,n)->{
        if(n==0){if(!availability.getOrDefault(f.id,false)){toast("文件不可用，请重新导入");return;}Uri uri=f.canModify()?Uri.parse("content://com.lan.filetransfer.files/received/"+f.id):Uri.parse(f.location);sendShare(uri,f.mimeType,f.displayName);}
        else if(n==1)new AlertDialog.Builder(this).setTitle("取消共享？").setMessage("仅移除共享记录，不删除手机原文件。").setNegativeButton("取消",null).setPositiveButton("取消共享",(a,b)->mutate(()->state.repository().unshare(f.id))).show();
        else if(n==2){EditText input=new EditText(this);input.setSingleLine(true);input.setText(f.displayName);new AlertDialog.Builder(this).setTitle("重命名接收文件").setView(input).setNegativeButton("取消",null).setPositiveButton("保存",(a,b)->mutate(()->state.repository().rename(f.id,input.getText().toString()))).show();}
        else new AlertDialog.Builder(this).setTitle("永久删除接收文件？").setMessage("将删除APP接收目录中的“"+f.displayName+"”，无法撤销。").setNegativeButton("取消",null).setPositiveButton("永久删除",(a,b)->mutate(()->state.repository().delete(f.id))).show();
    }).show();}
    private interface Operation{void run()throws IOException;}
    private void mutate(Operation operation){io.execute(()->{try{operation.run();main.post(()->{toast("操作成功");refresh();});}catch(IOException|RuntimeException e){main.post(()->toast(e.getMessage()));}});}
    private void showAbout(boolean show){about=show;findViewById(R.id.about_page).setVisibility(show?View.VISIBLE:View.GONE);findViewById(R.id.transfer_page).setVisibility(show?View.GONE:View.VISIBLE);((TextView)findViewById(R.id.nav_about)).setTextColor(Color.parseColor(show?"#169778":"#7E8883"));((TextView)findViewById(R.id.nav_transfer)).setTextColor(Color.parseColor(show?"#7E8883":"#169778"));}
    @Override public void onBackPressed(){if(popup!=null&&popup.isShowing())popup.dismiss();else if(about)showAbout(false);else super.onBackPressed();}
    private int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    private void toast(String message){if(!isFinishing()&&!isDestroyed())Toast.makeText(this,message==null?"操作失败":message,Toast.LENGTH_SHORT).show();}
    private final class FileAdapter extends RecyclerView.Adapter<FileHolder>{
        private List<SharedFile> data=new ArrayList<>();FileAdapter(){setHasStableIds(true);}
        void set(List<SharedFile> value){data=value;notifyDataSetChanged();}
        @Override public long getItemId(int position){UUID id=UUID.fromString(data.get(position).id);return id.getMostSignificantBits()^id.getLeastSignificantBits();}
        @Override public int getItemCount(){return data.size();}
        @Override public FileHolder onCreateViewHolder(ViewGroup p,int type){return new FileHolder(LayoutInflater.from(p.getContext()).inflate(R.layout.item_file,p,false));}
        @Override public void onBindViewHolder(FileHolder h,int position){SharedFile f=data.get(position);h.name.setText(f.displayName);boolean ok=availability.getOrDefault(f.id,false);String date=new SimpleDateFormat("MM-dd HH:mm",Locale.CHINA).format(new Date(f.addedTime));h.meta.setText((ok?FileNames.size(f.size):"文件不可用")+" · "+date+" · "+(f.canModify()?"接收":"SAF"));h.itemView.setAlpha(ok?1f:.55f);h.action.setOnClickListener(v->actions(f));}
    }
    private static final class FileHolder extends RecyclerView.ViewHolder{final TextView name,meta;final Button action;FileHolder(View v){super(v);name=v.findViewById(R.id.file_name);meta=v.findViewById(R.id.file_meta);action=v.findViewById(R.id.file_actions);}}
}
