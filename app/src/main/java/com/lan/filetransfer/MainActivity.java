package com.lan.filetransfer;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import androidx.recyclerview.widget.DiffUtil;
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
  private static final int IMPORT = 100, NOTIFY = 101;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final AtomicBoolean refreshing = new AtomicBoolean();
  private TextView address, status, storage, emptyText, exportNotice;
  private int currentTab;
  private final Set<String> pairedFileIds = new HashSet<>();
  private float headerExpansion;
  private int maxQrSize;
  private android.graphics.drawable.GradientDrawable cardBackground;
  private ImageView qr;
  private Button startStop;
  private TextView pairingCode;
  private EditText search;
  private AppState state;
  private List<SharedFile> all = new ArrayList<>();
  private Map<String, Boolean> availability = new HashMap<>();
  private final FileAdapter adapter = new FileAdapter();
  private String currentUrl = "";
  private int sort = 2;
  private boolean resumed;
  private LinearLayout qrActionRow, qrCard;
  private float dragStartY;
  private boolean dragMoved;
  private int dragStartHeight;
  private Bitmap qrBitmap;
  private PopupWindow popup;
  private ValueAnimator snapAnimator;

  private final Runnable peersTick =
      new Runnable() {
        @Override
        public void run() {
          if (!resumed) return;
          if (currentTab == 2) {
            updateDevices();
            main.postDelayed(this, 1000);
          }
        }
      };
  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (!resumed) return;
          if (currentTab == 0 || state == null) refresh();
          main.postDelayed(this, 2000);
        }
      };

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    currentTab = saved == null ? 0 : Math.max(0, Math.min(2, saved.getInt("currentTab", 0)));
    setContentView(R.layout.activity_main);
    View root = findViewById(R.id.root);
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets bars =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
          });
    } else root.setFitsSystemWindows(true);
    root.setBackgroundColor(Color.rgb(8, 99, 79));
    bindFilePanel();
    bindHeaderGestures(root);
    root.post(
        () -> {
          setHeaderExpansion(0f);
          ensureServiceStarted();
        });
  }

  private void bindFilePanel() {
    address = findViewById(R.id.address);
    status = findViewById(R.id.status);
    storage = findViewById(R.id.storage);
    emptyText = findViewById(R.id.empty_text);
    exportNotice = findViewById(R.id.export_notice);
    qr = findViewById(R.id.qr);
    startStop = findViewById(R.id.start_stop);
    pairingCode = findViewById(R.id.pairing_code);
    search = findViewById(R.id.search);
    qrActionRow = findViewById(R.id.qr_action_row);
    qrCard = findViewById(R.id.qr_card);
    RecyclerView list = findViewById(R.id.files);
    list.setLayoutManager(new LinearLayoutManager(this));
    list.setAdapter(adapter);
    findViewById(R.id.add).setOnClickListener(v -> importFiles());
    findViewById(R.id.menu).setOnClickListener(this::menu);
    address.setOnClickListener(v -> copyAddress());
    startStop.setOnClickListener(v -> toggleService());
    findViewById(R.id.nav_transfer).setOnClickListener(v -> switchTab(0));
    findViewById(R.id.nav_about).setOnClickListener(v -> switchTab(1));
    findViewById(R.id.nav_devices).setOnClickListener(v -> switchTab(2));
    findViewById(R.id.search_toggle)
        .setOnClickListener(
            v -> {
              View bar = findViewById(R.id.search_bar);
              bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            });
    findViewById(R.id.sort)
        .setOnClickListener(
            v ->
                new AlertDialog.Builder(this)
                    .setTitle("共享文件排序")
                    .setSingleChoiceItems(
                        new String[] {"名称 A-Z", "大小 从大到小", "添加时间 最新在前"},
                        sort,
                        (d, which) -> {
                          sort = which;
                          applyList();
                          d.dismiss();
                        })
                    .show());
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            applyList();
          }

          public void afterTextChanged(Editable e) {}
        });
    ((TextView) findViewById(R.id.about_text))
        .setText(
            "文件传输助手 · V"
                + BuildConfig.VERSION_NAME
                + "\n"
                + "固定端口：12123\n\n"
                + "在同一可信 Wi-Fi 或热点下访问，也可用 USB 调试或 USB"
                + " 网络共享连接。打开应用后自动启动服务，电脑访问手机显示的地址。手机添加共享文件，电脑上传的文件会自动复制到 Download/文件传输助手。\n\n"
                + "默认无需配对；可设置4位访问码限制网页访问。HTTP未加密，请勿映射到公网。后台在线受系统省电策略影响。应用专属接收原件可能随卸载删除。");
    switchTab(currentTab);
  }

  private void bindHeaderGestures(View root) {
    cardBackground = new android.graphics.drawable.GradientDrawable();
    cardBackground.setCornerRadius(dp(12));
    qrCard.setBackground(cardBackground);
    View.OnTouchListener resize =
        (view, event) -> {
          switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
              if (snapAnimator != null) snapAnimator.cancel();
              dragMoved = false;
              dragStartY = event.getRawY();
              dragStartHeight = Math.round(headerExpansion * dp(84));
              return true;
            case MotionEvent.ACTION_MOVE:
              float delta = event.getRawY() - dragStartY;
              if (Math.abs(delta) > dp(6)) dragMoved = true;
              if (dragMoved) setHeaderExpansion((dragStartHeight - delta) / dp(84));
              return true;
            case MotionEvent.ACTION_UP:
              if (!dragMoved) view.performClick();
              else animateHeaderTo(headerExpansion >= .5f ? 1f : 0f);
              return true;
            case MotionEvent.ACTION_CANCEL:
              if (dragMoved) animateHeaderTo(headerExpansion >= .5f ? 1f : 0f);
              return true;
            default:
              return true;
          }
        };
    for (int id :
        new int[] {
          R.id.header_panel,
          R.id.drag_handle,
          R.id.qr_card,
          R.id.qr,
          R.id.address,
          R.id.header_title,
          R.id.way1,
          R.id.way2,
          R.id.qr_action_row,
          R.id.empty,
          R.id.storage
        }) findViewById(id).setOnTouchListener(resize);
    root.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          int size =
              Math.max(
                  dp(72),
                  Math.min(
                      dp(224),
                      Math.min(
                          (r - l - v.getPaddingLeft() - v.getPaddingRight()) - dp(150),
                          (b - t - v.getPaddingTop() - v.getPaddingBottom()) - dp(280))));
          if (size != maxQrSize) {
            maxQrSize = size;
            setHeaderExpansion(headerExpansion);
          }
        });
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    TransferService.onDisplayChanged = this::updateConnection;
    main.removeCallbacks(tick);
    main.post(tick);
    main.post(peersTick);
  }

  @Override
  protected void onPause() {
    TransferService.onDisplayChanged = null;
    resumed = false;
    main.removeCallbacks(tick);
    main.removeCallbacks(peersTick);
    super.onPause();
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    out.putInt("currentTab", currentTab);
    super.onSaveInstanceState(out);
  }

  @Override
  protected void onDestroy() {
    if (snapAnimator != null) snapAnimator.cancel();
    if (popup != null) popup.dismiss();
    main.removeCallbacksAndMessages(null);
    io.shutdownNow();
    super.onDestroy();
  }

  private boolean exportsChecked;

  private void refresh() {
    updateConnection();
    if (!refreshing.compareAndSet(false, true)) return;
    io.execute(
        () -> {
          try {
            AppState app = AppState.get(getApplicationContext());
            if (!exportsChecked) {
              app.autoExportPendingReceived();
              exportsChecked = true;
            }
            FilePanelSnapshot panel = FilePanelSnapshot.read(app, TransferService.settings(this));
            main.post(
                () -> {
                  if (!isDestroyed()) showFiles(app, panel);
                });
          } catch (IOException | RuntimeException e) {
            main.post(
                () -> {
                  if (isDestroyed()) return;
                  fileReadFailed = true;
                  emptyText.setText("读取失败，请检查文件授权");
                  storage.setText("暂时无法读取共享文件，已保留上次列表");
                });
          } finally {
            refreshing.set(false);
          }
        });
  }

  private static void setText(TextView view, String value) {
    if (!value.contentEquals(view.getText())) view.setText(value);
  }

  private boolean fileReadFailed;

  private void showFiles(AppState app, FilePanelSnapshot panel) {
    if (!panel.authRevision.equals(app.authorization().revision())) return;
    boolean changed =
        fileReadFailed
            || state == null
            || !all.equals(panel.files)
            || !availability.equals(panel.available)
            || !pairedFileIds.equals(panel.paired);
    fileReadFailed = false;
    state = app;
    setText(storage, panel.storage);
    storage.setContentDescription(panel.path + " · " + panel.storage);
    storage.setOnClickListener(v -> toast(panel.path));
    exportNotice.setVisibility(panel.notice.isEmpty() ? View.GONE : View.VISIBLE);
    setText(exportNotice, panel.notice);
    exportNotice.setTextColor(panel.success ? 0xff12634f : 0xffa23a35);
    if (!changed) return;
    all = panel.files;
    availability = panel.available;
    pairedFileIds.clear();
    pairedFileIds.addAll(panel.paired);
    applyList();
  }

  private void updateConnection() {
    TransferService.Snapshot service = TransferService.snapshot;
    LinkDisplayPolicy link = service.link;
    boolean live = service.state == ServicePolicy.State.RUNNING;
    String token = TransferService.settings(this).getString("pairing_token", "");
    setText(pairingCode, token.isEmpty() ? "" : "配对码 " + token);
    pairingCode.setVisibility(token.isEmpty() ? View.GONE : View.VISIBLE);
    startStop.setEnabled(true);
    setText(startStop, TransferService.enabled(this) ? "停止服务" : "启动服务");
    setText(status, live ? link.status : service.message);
    setText(
        findViewById(R.id.service_detail),
        (TransferService.continuous(this) ? "持续在线" : "智能省电") + " · " + service.active + " 个任务");
    setText(address, link.address);
    setText(findViewById(R.id.header_title), link.qr.isEmpty() ? "文件传输助手" : "Wi-Fi 扫码地址");
    TextView detail = findViewById(R.id.way1);
    setText(detail, link.detail);
    detail.setVisibility(link.detail.isEmpty() ? View.GONE : View.VISIBLE);
    setText(
        findViewById(R.id.way2),
        !link.qr.isEmpty()
            ? "扫码连接，或轻点地址复制 Wi-Fi 链接"
            : live ? "纯 USB 有线模式请使用电脑程序传输" : "启动服务并连接 Wi-Fi 后可扫码");
    updateQr(link.qr);
  }

  private void updateQr(String url) {
    if (url.equals(currentUrl) && qr.getDrawable() != null) return;
    currentUrl = url;
    qrBitmap = null;
    qr.setImageResource(R.drawable.empty_files);
    if (url.isEmpty()) return;
    io.execute(
        () -> {
          try {
            Bitmap bitmap = createQr(url);
            main.post(
                () -> {
                  if (!isDestroyed() && url.equals(currentUrl)) {
                    qrBitmap = bitmap;
                    qr.setImageBitmap(bitmap);
                  }
                });
          } catch (WriterException e) {
            main.post(
                () -> {
                  if (!isDestroyed()) toast("二维码生成失败");
                });
          }
        });
  }

  public static Bitmap createQr(String url) throws WriterException {
    Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
    hints.put(EncodeHintType.MARGIN, 4);
    hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
    hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
    BitMatrix matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 512, 512, hints);
    Bitmap b = Bitmap.createBitmap(512, 512, Bitmap.Config.RGB_565);
    int[] row = new int[512];
    for (int y = 0; y < 512; y++) {
      for (int x = 0; x < 512; x++) row[x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
      b.setPixels(row, 0, 512, 0, y, 512, 1);
    }
    return b;
  }

  private void toggleService() {
    if (TransferService.enabled(this)) {
      TransferService.requestStop(this);
      main.postDelayed(this::refresh, 300);
      return;
    }
    if (!TransferService.usb(this) && NetworkAddresses.find(this).isEmpty())
      toast("尚未连接可用 Wi-Fi 或热点;服务将等待网络,连接后自动开放访问地址");
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
      return;
    }
    startServiceNow();
  }

  private void startServiceNow() {
    try {
      startForegroundService(
          new Intent(this, TransferService.class).setAction(TransferService.START));
      startStop.setEnabled(false);
      main.postDelayed(this::refresh, 500);
    } catch (RuntimeException e) {
      toast("服务启动失败：" + e.getMessage());
    }
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == NOTIFY) {
      if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED)
        toast("通知权限未开启，系统可能隐藏服务通知");
      startServiceNow();
    }
  }

  private void copyAddress() {
    if (currentUrl.isEmpty()) {
      toast("USB 隧道地址请查看电脑端程序");
      return;
    }
    android.content.ClipboardManager c =
        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
    c.setPrimaryClip(ClipData.newPlainText("局域网访问地址", currentUrl));
    toast("已复制 Wi-Fi 地址");
  }

  private void importFiles() {
    new AlertDialog.Builder(this)
        .setTitle(R.string.pick_files_title)
        .setMessage(R.string.pick_files_explanation)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.pick_files_open, (dialog, which) -> openDocumentPicker())
        .show();
  }

  private void openDocumentPicker() {
    Intent intent =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    try {
      startActivityForResult(intent, IMPORT);
    } catch (ActivityNotFoundException e) {
      toast(getString(R.string.pick_files_unavailable));
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != IMPORT || result != RESULT_OK || data == null) return;
    List<Uri> uris = new ArrayList<>();
    if (data.getClipData() != null)
      for (int i = 0; i < data.getClipData().getItemCount(); i++)
        uris.add(data.getClipData().getItemAt(i).getUri());
    else if (data.getData() != null) uris.add(data.getData());
    int flags = data.getFlags();
    status.setText("正在导入 " + uris.size() + " 个文件…");
    io.execute(
        () -> {
          int count = 0;
          String failure = "";
          for (Uri uri : uris)
            try {
              AppState.get(this).importDocument(uri, flags);
              count++;
            } catch (IOException | RuntimeException e) {
              failure = e.getMessage() == null ? "无法读取该文件" : e.getMessage();
            }
          int added = count;
          String error = failure;
          main.post(
              () -> {
                if (!isDestroyed()) {
                  toast("已共享 " + added + " 个文件" + (error.isEmpty() ? "" : "；部分失败：" + error));
                  refresh();
                }
              });
        });
  }

  private void menu(View anchor) {
    if (popup != null && popup.isShowing()) {
      popup.dismiss();
      return;
    }
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setBackgroundResource(R.drawable.menu_background);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(false);
    scroll.addView(content);
    popup = new PopupWindow(scroll, dp(190), dp(250), true);
    popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    popup.setOutsideTouchable(true);
    popup.setElevation(dp(12));
    addMenu(content, "运行模式", this::chooseMode);
    addMenu(content, "局域网访问授权", this::pairing);
    addMenu(content, "传输任务中心", this::taskCenter);
    addMenu(content, "分享二维码", this::shareQr);
    popup.showAsDropDown(anchor, -dp(132), 0, Gravity.END);
  }

  private void chooseMode() {
    CheckBox usb = new CheckBox(this);
    usb.setText("允许 USB 有线传输（无 Wi-Fi 时保持有线通道）");
    usb.setChecked(TransferService.usb(this));
    int[] selected = {TransferService.continuous(this) ? 1 : 0};
    new AlertDialog.Builder(this)
        .setTitle("运行模式")
        .setView(usb)
        .setSingleChoiceItems(
            new String[] {"智能省电：仅活动传输时持锁，锁屏在线受系统限制", "持续在线：服务运行时持锁，耗电较高"},
            selected[0],
            (d, n) -> selected[0] = n)
        .setPositiveButton(
            "保存",
            (d, n) -> {
              TransferService.settings(this)
                  .edit()
                  .putBoolean("usb_wired_enabled", usb.isChecked())
                  .putBoolean("continuous", selected[0] == 1)
                  .apply();
              if (TransferService.enabled(this))
                startService(
                    new Intent(this, TransferService.class).setAction(TransferService.REFRESH));
              d.dismiss();
              refresh();
            })
        .setNeutralButton(
            "系统后台设置",
            (d, n) ->
                new AlertDialog.Builder(this)
                    .setTitle("后台运行指引")
                    .setMessage(
                        "OPPO / 一加 / 真我：应用信息 → 电池耗电管理，按需允许后台活动、自启动。菜单名称随系统版本变化。可在最近任务中锁定应用。\n\n"
                            + "其他系统：应用信息 → 电池 → 不受限制。持续在线更耗电，仍不能保证系统不回收。强行停止或重启手机后请手动启动服务。\n\n"
                            + "省电/Doze 和厂商策略可能中断网络；恢复后仅恢复用户开启的服务。")
                    .setPositiveButton(
                        "打开应用设置",
                        (a, b) ->
                            startActivity(
                                new Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("关闭", null)
                    .show())
        .setNegativeButton("取消", null)
        .show();
  }

  private void pairing() {
    String current = TransferService.settings(this).getString("pairing_token", "");
    LinearLayout panel = new LinearLayout(this);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(dp(24), dp(4), dp(24), dp(8));
    TextView hint = new TextView(this);
    hint.setText("留空:信任局域网内设备可直接访问\n填写4位数字:网页必须先输入配对码");
    hint.setTextColor(Color.parseColor("#5B6C65"));
    hint.setTextSize(14);
    panel.addView(hint);
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
    input.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(4)});
    input.setHint("4位数字（留空关闭配对码）");
    input.setText(current);
    input.setGravity(Gravity.CENTER);
    input.setTextSize(24);
    input.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
    panel.addView(input, new LinearLayout.LayoutParams(-1, dp(64)));
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("局域网访问授权")
            .setView(panel)
            .setMessage("随机码生成后立即生效，手动修改请点保存。更改后网页需重新连接。关闭授权会隐藏配对文件。仅限可信局域网，HTTP 未加密。")
            .setPositiveButton("保存", null)
            .setNeutralButton("生成随机码", null)
            .setNegativeButton("关闭", null)
            .show();
    dialog
        .getButton(AlertDialog.BUTTON_NEUTRAL)
        .setOnClickListener(
            v -> {
              String next;
              do {
                next = AccessControl.newPairingCode();
              } while (next.equals(input.getText().toString())
                  || next.equals(TransferService.settings(this).getString("pairing_token", "")));
              setPairing(dialog, input, next, false);
            });
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              String code = input.getText().toString().trim();
              if (!code.isEmpty() && !AccessControl.isPairingCode(code)) {
                input.setError("请输入完整的4位数字");
                return;
              }
              setPairing(dialog, input, code, true);
            });
  }

  private void setPairing(AlertDialog dialog, EditText input, String token, boolean close) {
    input.setEnabled(false);
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    io.execute(
        () -> {
          try {
            int hidden = AppState.get(this).changeAuthorization(token);
            main.post(
                () -> {
                  if (isDestroyed()) return;
                  updateConnection();
                  refresh();
                  if (close) {
                    dialog.dismiss();
                    toast(token.isEmpty() ? "授权已关闭，隐藏了 " + hidden + " 个配对文件" : "配对码已保存");
                  } else {
                    input.setText(token);
                    input.setSelection(token.length());
                  }
                });
          } catch (IOException error) {
            main.post(() -> toast(error.getMessage()));
          } finally {
            main.post(
                () -> {
                  if (!dialog.isShowing()) return;
                  input.setEnabled(true);
                  dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
                  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                });
          }
        });
  }

  private void taskCenter() {
    TextView text = new TextView(this);
    text.setTextSize(13);
    text.setPadding(dp(16), dp(12), dp(16), dp(12));
    ScrollView scroll = new ScrollView(this);
    scroll.addView(text);
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("持久化传输任务")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .create();
    Runnable refreshTasks =
        new Runnable() {
          public void run() {
            if (!dialog.isShowing() || isDestroyed()) return;
            io.execute(
                () -> {
                  try {
                    StringBuilder content =
                        new StringBuilder("上传/下载任务 · 每秒刷新\n下载由浏览器Range续传；速度为最近分块/请求平均值。\n\n");
                    for (Map<String, Object> t : AppState.get(MainActivity.this).transfers().list())
                      content
                          .append(t.get("name"))
                          .append(" · ")
                          .append(t.get("direction"))
                          .append("\n")
                          .append(t.get("state"))
                          .append(" · ")
                          .append(t.get("peer"))
                          .append("\n")
                          .append(
                              FileNames.size(
                                  ((Number) t.get("offset")).longValue()
                                      + ((Number) t.get("inFlight")).longValue()))
                          .append(" / ")
                          .append(FileNames.size(((Number) t.get("size")).longValue()))
                          .append(" · ")
                          .append(FileNames.size(((Number) t.get("speed")).longValue()))
                          .append("/s\n")
                          .append(t.get("error"))
                          .append("\n\n");
                    main.post(
                        () -> {
                          if (dialog.isShowing()) {
                            text.setText(content);
                            main.postDelayed(this, 1000);
                          }
                        });
                  } catch (IOException e) {
                    main.post(() -> text.setText(e.getMessage()));
                  }
                });
          }
        };
    dialog.setOnDismissListener(d -> main.removeCallbacks(refreshTasks));
    dialog.show();
    main.post(refreshTasks);
  }

  private void addMenu(LinearLayout parent, String text, Runnable action) {
    TextView item = new TextView(this);
    item.setText(text);
    item.setTextSize(15);
    item.setTextColor(Color.rgb(45, 62, 54));
    item.setGravity(Gravity.CENTER_VERTICAL);
    item.setPadding(dp(18), 0, dp(12), 0);
    parent.addView(item, new LinearLayout.LayoutParams(-1, dp(47)));
    item.setOnClickListener(
        v -> {
          popup.dismiss();
          action.run();
        });
  }

  private void shareQr() {
    if (qrBitmap == null || currentUrl.isEmpty()) {
      toast("USB 隧道地址请查看电脑端程序");
      return;
    }
    Bitmap bitmap = qrBitmap;
    String url = currentUrl;
    io.execute(
        () -> {
          try (FileOutputStream out = new FileOutputStream(new File(getCacheDir(), "qr.png"))) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
              throw new IOException("二维码导出失败");
            out.getFD().sync();
            main.post(
                () ->
                    sendShare(
                        Uri.parse("content://com.lan.filetransfer.files/qr.png"),
                        "image/png",
                        url));
          } catch (IOException e) {
            main.post(() -> toast("二维码分享失败"));
          }
        });
  }

  private Intent shareIntent(Uri uri, String mime, String text) {
    Intent intent =
        new Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    intent.setClipData(ClipData.newRawUri(text, uri));
    return intent;
  }

  private void sendShare(Uri uri, String mime, String text) {
    try {
      startActivity(Intent.createChooser(shareIntent(uri, mime, text), "系统分享"));
    } catch (ActivityNotFoundException e) {
      toast("没有可用的分享应用");
    }
  }

  /** Uses Huawei's installed Share app via the standard Android file-share contract. */
  /** Launches realme/OPlus Share via ACTION_SEND; uses a tested OEM entry with package fallback. */
  /** Launches realme/OPlus Share via ACTION_SEND; uses a tested OEM entry with package fallback. */
  private void applyList() {
    String key = search.getText().toString().toLowerCase(Locale.ROOT);
    List<SharedFile> visible = new ArrayList<>();
    for (SharedFile f : all)
      if (f.displayName.toLowerCase(Locale.ROOT).contains(key)) visible.add(f);
    if (sort == 0) visible.sort(Comparator.comparing(f -> f.displayName.toLowerCase(Locale.ROOT)));
    else if (sort == 1) visible.sort(Comparator.comparingLong((SharedFile f) -> f.size).reversed());
    else visible.sort(Comparator.comparingLong((SharedFile f) -> f.addedTime).reversed());
    adapter.set(visible);
    findViewById(R.id.empty).setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
    emptyText.setText(all.isEmpty() ? "轻点右上角 ＋，选择要共享的文件" : "没有匹配的共享文件");
  }

  private void actions(SharedFile file) {
    boolean received = file.canModify();
    String[] options =
        received
            ? new String[] {"通过系统分享", "只取消共享（保留文件）", "重命名", "删除文件", "重新导出到公共下载目录"}
            : new String[] {"通过系统分享", "只取消共享（保留原文件）", "删除文件"};
    new AlertDialog.Builder(this)
        .setTitle(file.displayName)
        .setItems(
            options,
            (dialog, index) -> {
              if (index == 0) {
                if (!availability.getOrDefault(file.id, false)) {
                  toast("文件不可用,请重新导入");
                  return;
                }
                Uri uri =
                    received
                        ? Uri.parse("content://com.lan.filetransfer.files/received/" + file.id)
                        : Uri.parse(file.location);
                sendShare(uri, file.mimeType, file.displayName);
                return;
              }
              if (received && index == 4) {
                confirmReceivedExport(file.id);
                return;
              }
              if (index == 1) {
                new AlertDialog.Builder(this)
                    .setTitle("确认取消共享?")
                    .setMessage("仅从共享列表移除记录,不会删除手机本地文件。")
                    .setNegativeButton("返回", null)
                    .setPositiveButton(
                        "仅取消共享", (a, b) -> mutate(() -> state.repository().unshare(file.id)))
                    .show();
                return;
              }
              if (received && index == 2) {
                EditText input = new EditText(this);
                input.setSingleLine(true);
                input.setText(file.displayName);
                new AlertDialog.Builder(this)
                    .setTitle("重命名接收文件")
                    .setView(input)
                    .setNegativeButton("取消", null)
                    .setPositiveButton(
                        "保存",
                        (a, b) ->
                            mutate(
                                () ->
                                    state.repository().rename(file.id, input.getText().toString())))
                    .show();
                return;
              }
              deleteSharedFile(file, received);
            })
        .show();
  }

  private void deleteSharedFile(SharedFile file, boolean received) {
    CheckBox deleteLocal = new CheckBox(this);
    deleteLocal.setText("同时从手机本地删除此接收文件");
    deleteLocal.setChecked(false);
    if (!received) {
      deleteLocal.setText("SAF 原文件由其他应用或系统管理,本次只会从共享列表移除");
      deleteLocal.setEnabled(false);
    }
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setPadding(dp(24), dp(8), dp(24), dp(8));
    TextView note = new TextView(this);
    note.setText("默认只从共享列表移除记录。勾选后会同时删除APP接收目录里的本地文件。已导出到公共下载目录的副本不受影响；SAF原文件不会被删除。");
    note.setTextSize(14);
    content.addView(note);
    content.addView(deleteLocal);
    new AlertDialog.Builder(this)
        .setTitle("删除共享文件")
        .setView(content)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确认",
            (dialog, which) -> {
              boolean deletePhoneFile = received && deleteLocal.isChecked();
              mutate(
                  () -> {
                    if (deletePhoneFile) state.repository().delete(file.id);
                    else state.repository().unshare(file.id);
                  });
            })
        .show();
  }

  private void ensureServiceStarted() {
    if (TransferService.running
        || TransferService.starting
        || !ServicePolicy.automaticLaunchAllowed(
            TransferService.settings(this).getBoolean("explicit_stop", false))) return;
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
      return;
    }
    startServiceNow();
  }

  private void confirmReceivedExport(String id) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
      toast("Android 10及以上支持导出到公共下载目录");
      return;
    }
    io.execute(
        () -> {
          try {
            AppState.get(this).exportReceived(id, true);
          } catch (IOException e) {
            TransferService.settings(this)
                .edit()
                .putString("auto_export_notice", "导出失败：" + e.getMessage())
                .putLong("auto_export_notice_time", System.currentTimeMillis())
                .apply();
          }
          main.post(this::refresh);
        });
  }

  private void animateHeaderTo(float target) {
    if (snapAnimator != null) snapAnimator.cancel();
    snapAnimator = ValueAnimator.ofFloat(headerExpansion, target);
    snapAnimator.setDuration(240);
    snapAnimator.setInterpolator(new DecelerateInterpolator());
    snapAnimator.addUpdateListener(value -> setHeaderExpansion((Float) value.getAnimatedValue()));
    snapAnimator.start();
  }

  private void setHeaderExpansion(float requested) {
    float progress = Math.max(0f, Math.min(1f, requested));
    headerExpansion = progress;
    int limit = maxQrSize > 0 ? maxQrSize : dp(200),
        min = Math.min(dp(132), Math.round(limit * .72f));
    int size = min + Math.round((limit - min) * progress);
    int addressHeight = Math.round(dp(54) * (1f - progress));
    LinearLayout.LayoutParams qp = (LinearLayout.LayoutParams) qr.getLayoutParams();
    qp.width = size;
    qp.height = size;
    qr.setLayoutParams(qp);
    LinearLayout.LayoutParams cp = (LinearLayout.LayoutParams) qrCard.getLayoutParams();
    cp.width =
        Math.max(size + dp(12), Math.min(limit + dp(12), Math.round(dp(182) * (1f - progress))));
    cp.setMarginEnd(dp(6));
    qrCard.setLayoutParams(cp);
    LinearLayout.LayoutParams ap = (LinearLayout.LayoutParams) address.getLayoutParams();
    ap.height = addressHeight;
    address.setLayoutParams(ap);
    address.setVisibility(addressHeight == 0 ? View.GONE : View.VISIBLE);
    address.setAlpha(1f - progress);
    cardBackground.setColor(Color.argb(Math.round(255 * (1f - progress)), 255, 255, 255));
    LinearLayout.LayoutParams rp = (LinearLayout.LayoutParams) qrActionRow.getLayoutParams();
    rp.height = Math.max(dp(112), size + addressHeight + dp(8) + Math.round(dp(32) * progress));
    qrActionRow.setLayoutParams(rp);
  }

  private interface Operation {
    void run() throws IOException;
  }

  private void mutate(Operation operation) {
    io.execute(
        () -> {
          try {
            operation.run();
            main.post(
                () -> {
                  toast("操作成功");
                  refresh();
                });
          } catch (IOException | RuntimeException e) {
            main.post(() -> toast(e.getMessage()));
          }
        });
  }

  private void switchTab(int tab) {
    currentTab = tab;
    findViewById(R.id.transfer_page).setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
    findViewById(R.id.about_page).setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
    findViewById(R.id.devices_page).setVisibility(tab == 2 ? View.VISIBLE : View.GONE);
    int[] ids = {R.id.nav_transfer, R.id.nav_about, R.id.nav_devices};
    for (int i = 0; i < ids.length; i++)
      ((TextView) findViewById(ids[i]))
          .setTextColor(Color.parseColor(tab == i ? "#08634F" : "#596967"));
    main.removeCallbacks(peersTick);
    if (tab == 2) main.post(peersTick);
    else if (tab == 0 && resumed) refresh();
  }

  private void updateDevices() {
    TextView text = findViewById(R.id.devices_text);
    AppState app = state;
    if (app == null || !app.discoveryRunning()) {
      text.setText("在线设备\n\n启动局域网服务并连接 Wi-Fi 或热点后开始检测。");
      return;
    }
    StringBuilder result = new StringBuilder("在线设备  /  每秒更新\n\n");
    List<Map<String, Object>> peers = app.devices();
    if (peers.isEmpty()) result.append("尚未发现设备\n\n请让另一台设备连接同一 Wi-Fi 并启动传输服务。访客网络可能阻止发现。");
    for (Map<String, Object> peer : peers)
      result.append(peer.get("deviceName")).append("\n").append(peer.get("address")).append("\n\n");
    if (!result.toString().contentEquals(text.getText())) text.setText(result);
  }

  @Override
  public void onBackPressed() {
    if (popup != null && popup.isShowing()) popup.dismiss();
    else if (currentTab != 0) switchTab(0);
    else super.onBackPressed();
  }

  private int dp(int n) {
    return Math.round(getResources().getDisplayMetrics().density * n);
  }

  private void toast(String message) {
    if (!isFinishing() && !isDestroyed())
      Toast.makeText(this, message == null ? "操作失败" : message, Toast.LENGTH_SHORT).show();
  }

  private final class FileAdapter extends RecyclerView.Adapter<FileHolder> {
    private List<SharedFile> data = new ArrayList<>();

    FileAdapter() {
      setHasStableIds(true);
    }

    private Set<String> shownPaired = new HashSet<>();
    private Map<String, Boolean> shownAvailability = new HashMap<>();

    void set(List<SharedFile> value) {
      List<SharedFile> old = data;
      Map<String, Boolean> oldAvailability = shownAvailability;
      Map<String, Boolean> nextAvailability = new HashMap<>(availability);
      DiffUtil.DiffResult diff =
          DiffUtil.calculateDiff(
              new DiffUtil.Callback() {
                public int getOldListSize() {
                  return old.size();
                }

                public int getNewListSize() {
                  return value.size();
                }

                public boolean areItemsTheSame(int a, int b) {
                  return old.get(a).id.equals(value.get(b).id);
                }

                public boolean areContentsTheSame(int a, int b) {
                  SharedFile x = old.get(a), y = value.get(b);
                  return shownPaired.contains(x.id) == pairedFileIds.contains(y.id)
                      && x.displayName.equals(y.displayName)
                      && x.size == y.size
                      && Objects.equals(oldAvailability.get(x.id), nextAvailability.get(y.id));
                }
              });
      shownPaired = new HashSet<>(pairedFileIds);
      data = value;
      shownAvailability = nextAvailability;
      diff.dispatchUpdatesTo(this);
    }

    @Override
    public long getItemId(int position) {
      UUID id = UUID.fromString(data.get(position).id);
      return id.getMostSignificantBits() ^ id.getLeastSignificantBits();
    }

    @Override
    public int getItemCount() {
      return data.size();
    }

    @Override
    public FileHolder onCreateViewHolder(ViewGroup p, int type) {
      return new FileHolder(
          LayoutInflater.from(p.getContext()).inflate(R.layout.item_file, p, false));
    }

    @Override
    public void onBindViewHolder(FileHolder h, int position) {
      SharedFile f = data.get(position);
      h.name.setText((pairedFileIds.contains(f.id) ? "【配对】" : "") + f.displayName);
      boolean ok = availability.getOrDefault(f.id, false);
      String date = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(f.addedTime));
      h.meta.setText(
          (ok ? FileNames.size(f.size) : "文件不可用")
              + " · "
              + date
              + " · "
              + (f.canModify() ? "接收" : "SAF"));
      h.itemView.setAlpha(ok ? 1f : .55f);
      h.itemView.setOnClickListener(v -> actions(f));
      h.action.setOnClickListener(v -> actions(f));
      h.name.setOnLongClickListener(
          v -> {
            actions(f);
            return true;
          });
    }
  }

  private static final class FileHolder extends RecyclerView.ViewHolder {
    final TextView name, meta;
    final Button action;

    FileHolder(View v) {
      super(v);
      name = v.findViewById(R.id.file_name);
      meta = v.findViewById(R.id.file_meta);
      action = v.findViewById(R.id.file_actions);
    }
  }
}
