package com.zz.autoledger;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.zz.autoledger.core.ChannelHealth;
import com.zz.autoledger.core.LedgerEntry;
import com.zz.autoledger.core.TransportClassifier;
import com.zz.autoledger.data.LedgerDb;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {

    public static final String ACTION_REFRESH = "com.zz.autoledger.REFRESH";
    public static final String EXTRA_NEED_RECONNECT = "need_reconnect";
    private static final int REQ_PERMISSIONS = 1001;
    private static final int REQ_EXPORT_CSV = 2001;
    private static final int REQ_EXPORT_JSON = 2002;
    private static final int REQ_IMPORT_JSON = 2003;
    private static final String[] CATEGORIES = {"餐饮", "交通", "旅行", "购物", "生活", "娱乐", "其他"};

    private final SimpleDateFormat timeFmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private LedgerDb db;
    private EntryAdapter adapter;
    private TextView monthTitle;
    private TextView btnNextMonth;
    private TextView monthSum;
    private TextView todaySum;
    private TextView totalCount;
    private TextView transportLabel;
    private TextView transportMonthSum;
    private TextView transportCount;
    private TextView transportBreakdown;
    private TextView status;
    private TextView diagToggle;
    private View diagBody;
    private TextView statsLine;
    private TextView lastLine;
    private TextView hintLine;
    private TextView categoryLine;
    private TextView channelLine;
    private TextView btnChannel;
    private TextView btnFilter;

    /** 当前查看的年月与分类筛选（null 表示全部）。 */
    private int viewYear;
    private int viewMonth; // Calendar.JANUARY .. DECEMBER
    private String selectedCategory;

    /** 用户手动展开/收起诊断面板的偏好（null 表示随健康状态自动决定）。 */
    private Boolean userDiagExpanded;

    private List<ChannelHealth.Item> disabledChannels = new ArrayList<>();
    private List<ChannelHealth.Item> installedChannels = new ArrayList<>();
    private int channelBtnMode; // 0=hidden, 1=open disabled app(s), 2=reconnect listener, 3=check installed channels
    private BroadcastReceiver refreshReceiver;
    private boolean receiverRegistered;
    private int bindRetry;

    private final Runnable retryDiagTask = () -> {
        if (!isFinishing() && !isDestroyed()) updateDiagnostics();
    };
    private final Runnable openReconnectTask = () -> {
        if (!isFinishing() && !isDestroyed()) openListenerDetailSettings();
    };

    private static final class ReloadResult {
        List<LedgerEntry> entries;
        long monthTotal;
        int monthCount;
        long todayTotal;
        LinkedHashMap<String, long[]> transport;
        LinkedHashMap<String, Long> topCats;
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setupEdgeToEdge();

        db = LedgerDb.get(this);
        Calendar now = Calendar.getInstance();
        viewYear = now.get(Calendar.YEAR);
        viewMonth = now.get(Calendar.MONTH);

        monthTitle = findViewById(R.id.month_title);
        btnNextMonth = findViewById(R.id.btn_next_month);
        monthSum = findViewById(R.id.month_sum);
        todaySum = findViewById(R.id.today_sum);
        totalCount = findViewById(R.id.total_count);
        transportLabel = findViewById(R.id.transport_label);
        transportMonthSum = findViewById(R.id.transport_month_sum);
        transportCount = findViewById(R.id.transport_count);
        transportBreakdown = findViewById(R.id.transport_breakdown);
        status = findViewById(R.id.status);
        diagToggle = findViewById(R.id.diag_toggle);
        diagBody = findViewById(R.id.diag_body);
        statsLine = findViewById(R.id.stats_line);
        lastLine = findViewById(R.id.last_line);
        hintLine = findViewById(R.id.hint_line);
        categoryLine = findViewById(R.id.category_line);
        channelLine = findViewById(R.id.channel_line);
        btnChannel = findViewById(R.id.btn_channel);
        btnFilter = findViewById(R.id.btn_filter);

        ListView list = findViewById(R.id.list);
        adapter = new EntryAdapter(this);
        list.setAdapter(adapter);
        list.setEmptyView(findViewById(R.id.empty));
        list.setOnItemClickListener((p, v, pos, id) -> showEntryDialog(adapter.getItem(pos)));

        CheckBox toggle = findViewById(R.id.capture_toggle);
        toggle.setChecked(Prefs.captureEnabled(this));
        toggle.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setCaptureEnabled(this, checked);
            File f = CaptureLog.file(this);
            toast(checked
                    ? "样本采集已开启：" + (f == null ? "存储不可用" : f.getAbsolutePath())
                    : "样本采集已关闭");
        });

        findViewById(R.id.btn_prev_month).setOnClickListener(v -> shiftMonth(-1));
        btnNextMonth.setOnClickListener(v -> shiftMonth(1));
        findViewById(R.id.diag_header).setOnClickListener(v -> toggleDiagnostics());
        findViewById(R.id.btn_notif).setOnClickListener(v -> openNotificationSettings());
        findViewById(R.id.btn_sms).setOnClickListener(v -> requestSmsPermission(true));
        findViewById(R.id.btn_add).setOnClickListener(v -> showAddDialog());
        findViewById(R.id.transport_row).setOnClickListener(v -> showTransportDetail());
        findViewById(R.id.btn_transport_add).setOnClickListener(v ->
                showAddDialog("交通", "交通卡 / 地铁 / 公交"));
        findViewById(R.id.btn_filter).setOnClickListener(v -> showCategoryFilterDialog());
        categoryLine.setOnClickListener(v -> showCategoryFilterDialog());
        findViewById(R.id.btn_export).setOnClickListener(v -> showExportMenu());
        findViewById(R.id.btn_battery).setOnClickListener(v -> openBatterySettings());
        findViewById(R.id.btn_selftest).setOnClickListener(v -> selfTest());
        btnChannel.setOnClickListener(v -> {
            if (channelBtnMode == 2) openListenerDetailSettings();
            else if (channelBtnMode == 1) showDisabledChannelsPicker();
            else if (channelBtnMode == 3) showChannelSettingsPicker();
        });

        refreshReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                reload();
                updateDiagnostics();
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_REFRESH);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(refreshReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(refreshReceiver, filter);
        }
        receiverRegistered = true;
        requestSmsPermission(false);
        KeepAlive.schedule(this);
        GuardService.start(this);

        handleReconnectIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleReconnectIntent(intent);
    }

    private void handleReconnectIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_NEED_RECONNECT, false)) {
            intent.removeExtra(EXTRA_NEED_RECONNECT);
            if (!LedgerNotificationService.isBound()) {
                toast("把「自动记账」的开关关掉再打开，就能恢复接收通知");
                status.removeCallbacks(openReconnectTask);
                status.postDelayed(openReconnectTask, 800L);
            }
        }
    }

    /** 适配 Android 15/16 强制 Edge-to-Edge：动态给根容器补齐状态栏与导航栏内边距。 */
    private void setupEdgeToEdge() {
        final View root = findViewById(R.id.root);
        final int basePad = (int) (16 * getResources().getDisplayMetrics().density);
        if (Build.VERSION.SDK_INT >= 30) {
            @SuppressWarnings("deprecation")
            int bgColor = getColor(R.color.bg);
            getWindow().setStatusBarColor(bgColor);
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.setSystemBarsAppearance(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        } else {
            @SuppressWarnings("deprecation")
            int c = Color.parseColor("#0F6E56");
            getWindow().setStatusBarColor(c);
        }
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                @SuppressWarnings("deprecation")
                int t = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int b = insets.getSystemWindowInsetBottom();
                top = t;
                bottom = b;
            }
            v.setPadding(basePad, basePad + top, basePad, basePad + bottom);
            return insets;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        bindRetry = 0;
        GuardService.start(this);
        reload();
        updateDiagnostics();
    }

    @Override
    protected void onDestroy() {
        if (status != null) {
            status.removeCallbacks(retryDiagTask);
            status.removeCallbacks(openReconnectTask);
        }
        if (receiverRegistered) {
            unregisterReceiver(refreshReceiver);
            receiverRegistered = false;
        }
        io.shutdownNow();
        super.onDestroy();
    }

    private void shiftMonth(int delta) {
        Calendar c = Calendar.getInstance();
        c.set(viewYear, viewMonth, 1, 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.MONTH, delta);
        Calendar now = Calendar.getInstance();
        if (c.get(Calendar.YEAR) > now.get(Calendar.YEAR)
                || (c.get(Calendar.YEAR) == now.get(Calendar.YEAR)
                && c.get(Calendar.MONTH) > now.get(Calendar.MONTH))) {
            return;
        }
        viewYear = c.get(Calendar.YEAR);
        viewMonth = c.get(Calendar.MONTH);
        reload();
    }

    private boolean isCurrentMonth() {
        Calendar now = Calendar.getInstance();
        return viewYear == now.get(Calendar.YEAR) && viewMonth == now.get(Calendar.MONTH);
    }

    private long startOfViewMonth() {
        Calendar c = Calendar.getInstance();
        c.set(viewYear, viewMonth, 1, 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private long endOfViewMonth() {
        Calendar c = Calendar.getInstance();
        c.set(viewYear, viewMonth, 1, 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.MONTH, 1);
        return c.getTimeInMillis();
    }

    private void toggleDiagnostics() {
        boolean next = diagBody.getVisibility() != View.VISIBLE;
        userDiagExpanded = next;
        applyDiagVisibility(next);
    }

    private void applyDiagVisibility(boolean expanded) {
        diagBody.setVisibility(expanded ? View.VISIBLE : View.GONE);
        diagToggle.setText(expanded ? "收起 ▴" : "诊断 ▾");
    }

    private void reload() {
        final long start = startOfViewMonth();
        final long end = endOfViewMonth();
        final boolean curMonth = isCurrentMonth();
        final long todayStart = startOfDay();
        final String catFilter = selectedCategory;
        final int y = viewYear;
        final int m = viewMonth;

        monthTitle.setText(curMonth
                ? "本月支出"
                : String.format(Locale.CHINA, "%d年%d月支出", y, m + 1));
        transportLabel.setText(curMonth ? "本月交通" : (m + 1) + "月交通");
        btnNextMonth.setAlpha(curMonth ? 0.35f : 1.0f);
        btnNextMonth.setEnabled(!curMonth);
        btnFilter.setText(catFilter == null ? "分类: 全部 ▾" : "分类: " + catFilter + " ▾");

        io.execute(() -> {
            ReloadResult res = new ReloadResult();
            res.entries = db.listBetween(start, end, catFilter, 500);
            res.monthTotal = db.sumBetween(start, end);
            res.monthCount = db.countBetween(start, end);
            res.todayTotal = curMonth ? db.sumBetween(todayStart, Long.MAX_VALUE) : 0L;
            res.transport = db.transportByType(start, end);
            res.topCats = db.sumByCategory(start, end, 4);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                adapter.setItems(res.entries);
                monthSum.setText(yuan(res.monthTotal));
                if (curMonth) {
                    todaySum.setText("今日 " + yuan(res.todayTotal));
                } else {
                    int days = daysInMonth(y, m);
                    todaySum.setText("日均 " + yuan(days > 0 ? res.monthTotal / days : 0));
                }
                totalCount.setText((curMonth ? "本月 " : "共 ") + res.monthCount + " 笔");

                long transportTotal = 0, transportN = 0;
                for (long[] v : res.transport.values()) {
                    transportTotal += v[0];
                    transportN += v[1];
                }
                transportMonthSum.setText(yuan(transportTotal));
                transportCount.setText(transportN + " 笔");
                if (res.transport.isEmpty()) {
                    transportBreakdown.setText("暂无交通消费，点「补一笔」记一下");
                } else {
                    StringBuilder tb = new StringBuilder();
                    for (Map.Entry<String, long[]> e : res.transport.entrySet()) {
                        if (tb.length() > 0) tb.append(" · ");
                        tb.append(e.getKey()).append(' ').append(yuan(e.getValue()[0]));
                    }
                    tb.append("  ›");
                    transportBreakdown.setText(tb.toString());
                }

                StringBuilder sb = new StringBuilder(curMonth ? "本月分类：" : "当月分类：");
                if (res.topCats.isEmpty()) {
                    sb.append("暂无");
                } else {
                    for (Map.Entry<String, Long> e : res.topCats.entrySet()) {
                        sb.append(e.getKey()).append(' ').append(yuan(e.getValue())).append("   ");
                    }
                }
                categoryLine.setText(sb.toString().trim());
            });
        });
    }

    private static String ageText(long ts) {
        if (ts <= 0) return "暂无";
        long min = (System.currentTimeMillis() - ts) / 60000L;
        if (min < 1) return "刚刚";
        if (min < 60) return min + " 分钟前";
        long h = min / 60;
        return h < 24 ? h + " 小时前" : (h / 24) + " 天前";
    }

    private static String heartbeatText(long lastHeartbeat, long connectedAt) {
        if (lastHeartbeat <= 0) {
            return connectedAt > 0 ? " · 自检：等待首次自检" : " · 自检：尚未运行";
        }
        long min = (System.currentTimeMillis() - lastHeartbeat) / 60000L;
        if (min < 1) return " · 自检：刚刚";
        if (min > 60) return " · 自检：" + (min / 60) + " 小时前（可能被系统冻结）";
        return " · 自检：" + min + " 分钟前";
    }

    private void updateDiagnostics() {
        final boolean notif = hasNotificationAccess();
        final boolean sms = checkSelfPermission(Manifest.permission.RECEIVE_SMS)
                == PackageManager.PERMISSION_GRANTED;
        final Stats.Snapshot s = Stats.read(this);
        final boolean bound = LedgerNotificationService.isBound();

        if (notif && !bound && bindRetry < 4
                && System.currentTimeMillis() - s.connectedAt > 10_000L) {
            bindRetry++;
            ListenerRebind.request();
            status.removeCallbacks(retryDiagTask);
            status.postDelayed(retryDiagTask, 2000L);
        }
        if (bound) ListenerAlert.clear(this);

        io.execute(() -> {
            final List<ChannelHealth.Item> channels = ChannelHealth.check(this);
            final int pending = db.countPending();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                renderDiagnostics(notif, sms, bound, s, channels, pending);
            });
        });
    }

    private void renderDiagnostics(boolean notif, boolean sms, boolean bound,
                                   Stats.Snapshot s, List<ChannelHealth.Item> channels, int pending) {
        installedChannels = channels;
        boolean heartbeatStale = s.lastHeartbeat > 0
                && System.currentTimeMillis() - s.lastHeartbeat > 2 * 60 * 60 * 1000L;

        StringBuilder off = new StringBuilder();
        boolean anyUnknown = false;
        disabledChannels = new ArrayList<>();
        channelBtnMode = 0;
        for (ChannelHealth.Item it : channels) {
            if (it.status == ChannelHealth.Status.DISABLED) {
                off.append(it.label).append(' ');
                disabledChannels.add(it);
            } else if (it.status == ChannelHealth.Status.UNKNOWN) {
                anyUnknown = true;
            }
        }

        // 仅在核心链路异常（未授权/断连/心跳停摆/有待补）时自动展开；渠道静音仅在单行摘要里提示，避免长期占满首页
        boolean needsAttention = !notif || !bound || pending > 0 || heartbeatStale;
        if (userDiagExpanded == null) {
            applyDiagVisibility(needsAttention);
        } else {
            applyDiagVisibility(userDiagExpanded);
        }

        // 顶部单行状态摘要
        String listenerLabel = !notif ? "⚠ 通知未授权"
                : (!bound ? "⚠ 监听没连上" : "● 监听正常");
        StringBuilder topStatus = new StringBuilder(listenerLabel)
                .append(" · ")
                .append(sms ? "短信已开" : "短信未开");
        if (pending > 0) topStatus.append(" · ").append(pending).append(" 笔待补");
        else if (!disabledChannels.isEmpty()) {
            topStatus.append(" · ").append(disabledChannels.size()).append(" 渠道未开通知");
        }
        status.setText(topStatus.toString());
        status.setTextColor(getColor(
                (!notif || !bound || heartbeatStale) ? R.color.expense
                        : (pending > 0 ? R.color.warning : R.color.brand)));

        statsLine.setText("捕获 " + s.seen + " 条 · 入账 " + s.matched + " 条 · 跳过 " + s.skipped
                + " 条 · 其它扫描 " + s.sniffed + " 条"
                + (s.disconnects > 0 ? " · 断连 " + s.disconnects + " 次" : "")
                + (s.lastAlive > 0 ? " · 最近活跃：" + ageText(s.lastAlive) : "")
                + heartbeatText(s.lastHeartbeat, s.connectedAt)
                + (isBatteryWhitelisted() ? " · 省电白名单：已放行" : " · 省电白名单：未放行"));
        lastLine.setText(s.lastTime > 0
                ? "最近：" + s.lastSource + " " + timeFmt.format(new Date(s.lastTime)) + " · " + s.lastVerdict
                : "最近：还没有捕获到任何白名单通知");

        if (!disabledChannels.isEmpty()) {
            channelLine.setText("⚠ 以下 App 通知被系统关闭（收不到它们的账单）：" + off.toString().trim());
            channelLine.setTextColor(getColor(R.color.warning));
            channelBtnMode = 1;
            btnChannel.setText(disabledChannels.size() == 1
                    ? "去打开「" + disabledChannels.get(0).label + "」的通知权限"
                    : "选择要开启通知的 App（" + disabledChannels.size() + " 个未开）");
            btnChannel.setVisibility(View.VISIBLE);
        } else if (channels.isEmpty()) {
            channelLine.setText("已识别支付渠道：暂未检测到已安装的常见支付 App");
            channelLine.setTextColor(getColor(R.color.text_secondary));
            btnChannel.setVisibility(View.GONE);
        } else if (anyUnknown) {
            channelLine.setText("已检测到 " + channels.size()
                    + " 个支付渠道（系统限制无法自动读取其他 App 通知开关，漏记时可点下方自查）");
            channelLine.setTextColor(getColor(R.color.text_secondary));
            channelBtnMode = 3;
            btnChannel.setText("快捷检查各支付 App 通知开关");
            btnChannel.setVisibility(View.VISIBLE);
        } else {
            channelLine.setText("渠道通知开关（" + channels.size() + " 个已安装）：全部正常");
            channelLine.setTextColor(getColor(R.color.text_secondary));
            btnChannel.setVisibility(View.GONE);
        }

        if (pending > 0) {
            hintLine.setText("⚠ 有 " + pending + " 笔消费只识别出「支付成功」、没识别出金额，"
                    + "点列表里标橙色的记录填上真实金额即可。");
            hintLine.setTextColor(getColor(R.color.warning));
        } else if (!notif) {
            hintLine.setTextColor(getColor(R.color.text_secondary));
            hintLine.setText("先点下方「通知权限」开启通知使用权。");
        } else if (!bound) {
            hintLine.setTextColor(getColor(R.color.expense));
            hintLine.setText("⚠ 通知权限是开的，但系统没把监听绑上本应用 —— 这种状态下一条通知都收不到。"
                    + "点上面按钮把开关关掉再打开一次即可恢复（保持本应用在前台）。");
            channelBtnMode = 2;
            btnChannel.setText("重新连接通知监听");
            btnChannel.setVisibility(View.VISIBLE);
        } else if (heartbeatStale) {
            long hours = (System.currentTimeMillis() - s.lastHeartbeat) / (60 * 60 * 1000L);
            hintLine.setTextColor(getColor(R.color.expense));
            hintLine.setText("⚠ 自检已经 " + hours + " 小时没跑起来了 —— App 被系统冻住了。"
                    + "点「电池优化」加入白名单，并在系统耗电管理里设为「完全允许后台行为」。");
        } else if (!disabledChannels.isEmpty()) {
            hintLine.setTextColor(getColor(R.color.text_secondary));
            hintLine.setText("按需打开常用支付/交通 App 的系统通知即可（不常用的无需全部开启）。");
        } else if (s.seen == 0) {
            hintLine.setTextColor(getColor(R.color.text_secondary));
            hintLine.setText("已授权但还没捕获到支付通知，可点「自测监听」验证整条链路。");
        } else if (s.matched == 0) {
            hintLine.setTextColor(getColor(R.color.text_secondary));
            hintLine.setText("通知能收到但金额未解析出。勾选下方样本采集复现一次即可按文案调规则。");
        } else {
            hintLine.setTextColor(getColor(R.color.text_secondary));
            hintLine.setText("识别正常工作中（前台常驻：" + (GuardService.isRunning() ? "运行中" : "未启动") + "）。");
        }
    }

    private void showCategoryFilterDialog() {
        final String[] opts = new String[CATEGORIES.length + 1];
        opts[0] = "全部";
        System.arraycopy(CATEGORIES, 0, opts, 1, CATEGORIES.length);
        new AlertDialog.Builder(this)
                .setTitle("按分类筛选当月流水")
                .setItems(opts, (d, which) -> {
                    selectedCategory = which == 0 ? null : opts[which];
                    reload();
                })
                .show();
    }

    private void showDisabledChannelsPicker() {
        if (disabledChannels.isEmpty()) return;
        if (disabledChannels.size() == 1) {
            ChannelHealth.Item it = disabledChannels.get(0);
            openChannelNotificationSettings(it.pkg, it.label);
            return;
        }
        String[] labels = new String[disabledChannels.size()];
        for (int i = 0; i < disabledChannels.size(); i++) {
            labels[i] = disabledChannels.get(i).label + "（去开启通知）";
        }
        new AlertDialog.Builder(this)
                .setTitle("选择要开启通知的 App")
                .setItems(labels, (d, which) -> {
                    ChannelHealth.Item it = disabledChannels.get(which);
                    openChannelNotificationSettings(it.pkg, it.label);
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showChannelSettingsPicker() {
        if (installedChannels.isEmpty()) {
            toast("未检测到已安装的支付渠道 App");
            return;
        }
        String[] labels = new String[installedChannels.size()];
        for (int i = 0; i < installedChannels.size(); i++) {
            labels[i] = installedChannels.get(i).label + "（去检查系统通知开关）";
        }
        new AlertDialog.Builder(this)
                .setTitle("选择要检查通知权限的 App")
                .setItems(labels, (d, which) -> {
                    ChannelHealth.Item it = installedChannels.get(which);
                    openChannelNotificationSettings(it.pkg, it.label);
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openListenerDetailSettings() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        new ComponentName(this, LedgerNotificationService.class).flattenToString());
                startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
        }
        openNotificationSettings();
    }

    private void openChannelNotificationSettings(String pkg, String label) {
        if (pkg == null) return;
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + pkg)));
            } catch (Exception e2) {
                toast("请在系统设置 → 通知里找到「" + label + "」并打开");
            }
        }
    }

    private boolean hasNotificationAccess() {
        String flat = Settings.Secure.getString(getContentResolver(),
                "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }

    private void openNotificationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e2) {
                toast("请在系统设置里搜索「通知使用权」并为本应用开启");
            }
        }
    }

    private boolean isBatteryWhitelisted() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isColorOsDevice() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        return m.contains("oppo") || m.contains("oneplus") || m.contains("realme")
                || ChannelHealth.isInstalled(this, "com.oplus.battery");
    }

    private void openBatterySettings() {
        if (!isColorOsDevice()) {
            openStandardBatterySettings();
            return;
        }
        boolean white = isBatteryWhitelisted();
        String[] items = new String[]{
                "1. 允许自启动（ColorOS 自启动管理）",
                "2. 允许后台行为（应用详情 → 耗电管理 → 完全允许后台）",
                "3. 电池优化白名单（当前：" + (white ? "已放行" : "未放行，建议开启") + "）",
                "4. 最近任务锁定说明（防止 ColorOS 清后台触发 o-kill）"
        };
        new AlertDialog.Builder(this)
                .setTitle("OPPO / ColorOS 防杀后台设置")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        openColorOsAutoStart();
                    } else if (which == 1) {
                        openOwnAppDetails();
                    } else if (which == 2) {
                        openStandardBatterySettings();
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("最近任务锁定（防 o-kill 必做）")
                                .setMessage("ColorOS 的后台清理（o-kill 4008）连前台服务也会杀。\n\n"
                                        + "操作步骤：\n"
                                        + "1. 从屏幕底部上滑停顿，进入「最近任务」；\n"
                                        + "2. 找到「本地账本」卡片，点右上角「⋮」→ 选择「锁定」；\n"
                                        + "3. 卡片出现小锁图标后，一键清理后台也不会杀掉记账进程。")
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openColorOsAutoStart() {
        try {
            startActivity(new Intent("com.oplus.battery.permission.startup.StartupAppListActivity"));
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.oplus.battery",
                    "com.oplus.startupapp.view.StartupAppListActivity"));
            startActivity(i);
            return;
        } catch (Throwable ignored) {
        }
        openOwnAppDetails();
    }

    private void openOwnAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            toast("请到系统设置 → 应用管理 → 本地账本 → 耗电管理，开启完全允许后台行为");
        }
    }

    private void openStandardBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Exception e) {
            openOwnAppDetails();
        }
    }

    private void selfTest() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) {
                toast("通知服务不可用");
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(
                        LedgerNotificationService.CHANNEL_SELFTEST,
                        "监听自测", NotificationManager.IMPORTANCE_DEFAULT));
            }
            Random random = new Random();
            double amount = 20 + random.nextInt(60) + random.nextInt(100) / 100.0;
            String text = String.format(Locale.CHINA,
                    "订单支付成功，实付 %.2f 元，本单立减 5 元", amount);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, LedgerNotificationService.CHANNEL_SELFTEST)
                    : new Notification.Builder(this);
            Notification n = b.setSmallIcon(R.drawable.ic_notify_ledger)
                    .setContentTitle("美团")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .build();
            nm.notify(LedgerNotificationService.NOTIFY_ID_SELFTEST, n);
            if (!isCurrentMonth()) {
                Calendar now = Calendar.getInstance();
                viewYear = now.get(Calendar.YEAR);
                viewMonth = now.get(Calendar.MONTH);
                reload();
            }
            toast("已发模拟通知，流水出现「监听自测」即正常");
        } catch (Exception e) {
            toast("自测失败：" + e.getMessage());
        }
    }

    private void requestSmsPermission(boolean reportGranted) {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECEIVE_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECEIVE_SMS);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMISSIONS);
        } else if (reportGranted) {
            toast("短信与通知权限已具备");
        }
    }

    private void showTransportDetail() {
        final long start = startOfViewMonth();
        final long end = endOfViewMonth();
        final long prevStart = startOfPreviousMonth(start);
        final String title = isCurrentMonth()
                ? "本月交通"
                : String.format(Locale.CHINA, "%d年%d月交通", viewYear, viewMonth + 1);

        io.execute(() -> {
            LinkedHashMap<String, long[]> types = db.transportByType(start, end);
            List<LedgerEntry> rows = db.listTransportBetween(start, end, 30);
            long last = db.sumTransportBetween(prevStart, start);

            long total = 0, count = 0;
            StringBuilder typesText = new StringBuilder();
            for (Map.Entry<String, long[]> e : types.entrySet()) {
                total += e.getValue()[0];
                count += e.getValue()[1];
                if (typesText.length() > 0) typesText.append(" · ");
                typesText.append(e.getKey()).append(' ').append(yuan(e.getValue()[0]))
                        .append("（").append(e.getValue()[1]).append(" 笔）");
            }

            StringBuilder msg = new StringBuilder();
            msg.append("当月 ").append(count).append(" 笔，合计 ").append(yuan(total));
            if (count > 0) msg.append("，笔均 ").append(yuan(total / count));
            msg.append("\n\n");
            if (last <= 0) {
                msg.append("上月没有交通记录，暂无环比。");
            } else {
                double pct = (total - last) * 100.0 / last;
                msg.append("上月全月 ").append(yuan(last)).append("，当月")
                        .append(pct >= 0 ? "多 " : "少 ")
                        .append(String.format(Locale.CHINA, "%.1f%%", Math.abs(pct)));
            }
            msg.append("\n\n");
            msg.append(types.isEmpty() ? "还没有交通分类的记录。" : "分类：" + typesText);
            if (!rows.isEmpty()) {
                msg.append("\n\n最近明细：\n");
                for (LedgerEntry e : rows) {
                    msg.append(timeFmt.format(new Date(e.ts))).append("  ")
                            .append(e.merchant).append(" · ").append(TransportClassifier.classify(e))
                            .append("  ¥").append(e.amountText()).append('\n');
                }
                if (count > rows.size()) {
                    msg.append("……还有 ").append(count - rows.size()).append(" 笔，可在流水中筛选「交通」查看");
                }
            }
            final String finalMsg = msg.toString().trim();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                new AlertDialog.Builder(this)
                        .setTitle(title)
                        .setMessage(finalMsg)
                        .setPositiveButton("补一笔", (d, w) -> showAddDialog("交通", "交通卡 / 地铁 / 公交"))
                        .setNeutralButton("筛选交通", (d, w) -> {
                            selectedCategory = "交通";
                            reload();
                        })
                        .setNegativeButton("关闭", null)
                        .show();
            });
        });
    }

    private void showAddDialog() {
        showAddDialog(selectedCategory == null ? "其他" : selectedCategory, "商户，例如 美团");
    }

    private void showAddDialog(final String defaultCategory, String merchantHint) {
        LinearLayout box = createFormBox();

        final EditText amountEt = new EditText(this);
        amountEt.setHint("金额，例如 23.50");
        amountEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(amountEt);

        final EditText merchantEt = new EditText(this);
        merchantEt.setHint(merchantHint);
        box.addView(merchantEt);

        final Spinner catSpinner = createCategorySpinner(defaultCategory);
        box.addView(catSpinner);

        final EditText noteEt = new EditText(this);
        noteEt.setHint("备注（可选）");
        box.addView(noteEt);

        new AlertDialog.Builder(this)
                .setTitle("交通".equals(defaultCategory) ? "补一笔交通" : "手动补录")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    long fen = parseYuanInput(amountEt.getText().toString().trim());
                    if (fen <= 0) {
                        toast("金额格式不对或需大于 0");
                        return;
                    }
                    String cat = CATEGORIES[catSpinner.getSelectedItemPosition()];
                    LedgerEntry e = new LedgerEntry();
                    e.ts = System.currentTimeMillis();
                    e.source = "手动补录";
                    e.pkg = "manual";
                    boolean transport = "交通".equals(cat);
                    e.merchant = merchantEt.getText().toString().trim();
                    if (e.merchant.isEmpty()) e.merchant = transport ? "交通卡" : "手动补录";
                    e.amountFen = fen;
                    e.category = cat;
                    String note = noteEt.getText().toString().trim();
                    e.note = note.isEmpty() ? (transport ? "手动·交通" : "手动") : note;
                    io.execute(() -> {
                        db.insertForce(e);
                        runOnUiThread(() -> {
                            reload();
                            toast("已记录 " + yuan(fen));
                        });
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 完整编辑流水：支持修改金额、商户、分类、备注或删除（同时兼容待补记录）。 */
    private void showEntryDialog(final LedgerEntry e) {
        final boolean pending = e.amountFen == 0;
        LinearLayout box = createFormBox();

        final EditText amountEt = new EditText(this);
        amountEt.setHint(pending ? "这笔实际花了多少，例如 12.50" : "金额（元）");
        amountEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (!pending) amountEt.setText(e.amountText());
        box.addView(amountEt);

        final EditText merchantEt = new EditText(this);
        merchantEt.setHint("商户名称");
        merchantEt.setText(e.merchant == null ? "" : e.merchant);
        box.addView(merchantEt);

        final Spinner catSpinner = createCategorySpinner(e.category);
        box.addView(catSpinner);

        final EditText noteEt = new EditText(this);
        noteEt.setHint("备注");
        noteEt.setText(pending ? "自动识别·补填" : (e.note == null ? "" : e.note));
        box.addView(noteEt);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(pending ? (e.merchant + " · 补填金额") : "编辑记录")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    long fen = parseYuanInput(amountEt.getText().toString().trim());
                    if (fen <= 0) {
                        toast("金额格式不对或需大于 0");
                        return;
                    }
                    String merchant = merchantEt.getText().toString().trim();
                    if (merchant.isEmpty()) merchant = e.source == null ? "未知" : e.source;
                    String cat = CATEGORIES[catSpinner.getSelectedItemPosition()];
                    String note = noteEt.getText().toString().trim();
                    final String finalMerchant = merchant;
                    io.execute(() -> {
                        db.updateEntry(e.id, fen, finalMerchant, cat, note);
                        runOnUiThread(() -> {
                            reload();
                            updateDiagnostics();
                            toast(pending ? ("已补填 " + yuan(fen)) : "已保存修改");
                        });
                    });
                })
                .setNeutralButton("删除这笔", (d, w) ->
                        new AlertDialog.Builder(this)
                                .setTitle("确认删除？")
                                .setMessage((e.merchant == null ? "" : e.merchant) + " "
                                        + (pending ? "（待补金额）" : yuan(e.amountFen)))
                                .setPositiveButton("删除", (d2, w2) -> io.execute(() -> {
                                    db.delete(e.id);
                                    runOnUiThread(() -> {
                                        reload();
                                        updateDiagnostics();
                                    });
                                }))
                                .setNegativeButton("取消", null)
                                .show())
                .setNegativeButton("取消", null);
        if (pending) {
            b.setMessage("通知里只说「支付成功」，没写多少钱。填上后统计才准。");
        }
        b.show();
    }

    private LinearLayout createFormBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        return box;
    }

    private Spinner createCategorySpinner(String current) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, CATEGORIES);
        sp.setAdapter(a);
        int idx = CATEGORIES.length - 1;
        for (int i = 0; i < CATEGORIES.length; i++) {
            if (CATEGORIES[i].equals(current)) {
                idx = i;
                break;
            }
        }
        sp.setSelection(idx);
        return sp;
    }

    private static long parseYuanInput(String raw) {
        if (raw == null || raw.isEmpty()) return -1L;
        try {
            BigDecimal v = new BigDecimal(raw).setScale(2, RoundingMode.HALF_UP);
            long fen = v.movePointRight(2).longValueExact();
            return (fen > 0 && fen <= 100_000_000L) ? fen : -1L;
        } catch (Exception e) {
            return -1L;
        }
    }

    private void showExportMenu() {
        io.execute(() -> {
            final int selfTestCount = db.countByPkg(getPackageName());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                List<String> items = new ArrayList<>();
                items.add("导出 CSV 表格（选择保存位置）");
                items.add("备份账本 JSON（换机 / 重装前强烈建议）");
                items.add("从 JSON 备份恢复（自动跳过重复记录）");
                if (selfTestCount > 0) {
                    items.add("清理「监听自测」记录（共 " + selfTestCount + " 笔）");
                }
                new AlertDialog.Builder(this)
                        .setTitle("导出与本地备份")
                        .setItems(items.toArray(new String[0]), (d, which) -> {
                            if (which == 0) launchCreateDocument("text/csv",
                                    "autoledger_" + dateStamp() + ".csv", REQ_EXPORT_CSV);
                            else if (which == 1) launchCreateDocument("application/json",
                                    "autoledger_backup_" + dateStamp() + ".json", REQ_EXPORT_JSON);
                            else if (which == 2) launchOpenJsonBackup();
                            else if (which == 3) confirmClearSelfTest(selfTestCount);
                        })
                        .setNegativeButton("取消", null)
                        .show();
            });
        });
    }

    private void launchCreateDocument(String mime, String filename, int reqCode) {
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_TITLE, filename);
            startActivityForResult(i, reqCode);
        } catch (Exception e) {
            // 部分精简 ROM 没有系统文件选择器，退回到私有目录导出 CSV
            if (reqCode == REQ_EXPORT_CSV) {
                exportCsvFallback();
            } else {
                toast("无法打开系统文件选择器：" + e.getMessage());
            }
        }
    }

    private void launchOpenJsonBackup() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT_JSON);
        } catch (Exception e) {
            toast("无法打开系统文件选择器：" + e.getMessage());
        }
    }

    private void confirmClearSelfTest(int count) {
        new AlertDialog.Builder(this)
                .setTitle("清理自测记录？")
                .setMessage("将删除 " + count + " 笔「监听自测」记录，不影响真实消费。")
                .setPositiveButton("清理", (d, w) -> io.execute(() -> {
                    int n = db.deleteByPkg(getPackageName());
                    runOnUiThread(() -> {
                        reload();
                        updateDiagnostics();
                        toast("已清理 " + n + " 笔自测记录");
                    });
                }))
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (requestCode == REQ_EXPORT_CSV) {
            io.execute(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new IllegalStateException("无法写入目标文件");
                    int n = db.exportCsv(out);
                    runOnUiThread(() -> toast("已导出 " + n + " 条 CSV 记录"));
                } catch (Exception ex) {
                    runOnUiThread(() -> toast("导出 CSV 失败：" + ex.getMessage()));
                }
            });
        } else if (requestCode == REQ_EXPORT_JSON) {
            io.execute(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new IllegalStateException("无法写入目标文件");
                    int n = db.exportJson(out);
                    runOnUiThread(() -> toast("已备份 " + n + " 条记录到 JSON"));
                } catch (Exception ex) {
                    runOnUiThread(() -> toast("备份失败：" + ex.getMessage()));
                }
            });
        } else if (requestCode == REQ_IMPORT_JSON) {
            io.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IllegalStateException("无法读取备份文件");
                    int[] res = db.importJson(in);
                    runOnUiThread(() -> {
                        reload();
                        updateDiagnostics();
                        toast("恢复完成：新增 " + res[0] + " 条，跳过重复 " + res[1] + " 条");
                    });
                } catch (Exception ex) {
                    runOnUiThread(() -> toast("恢复失败（请确认是本应用导出的 JSON）：" + ex.getMessage()));
                }
            });
        }
    }

    private void exportCsvFallback() {
        File dir = getExternalFilesDir(null);
        if (dir == null) {
            toast("外部存储不可用");
            return;
        }
        final File f = new File(dir, "ledger_export.csv");
        io.execute(() -> {
            try {
                int n = db.exportCsv(f);
                runOnUiThread(() -> toast("已导出 " + n + " 条 → " + f.getAbsolutePath()));
            } catch (Exception ex) {
                runOnUiThread(() -> toast("导出失败：" + ex.getMessage()));
            }
        });
    }

    private static String dateStamp() {
        return new SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(new Date());
    }

    private static long startOfDay() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static long startOfPreviousMonth(long currentMonthStart) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(currentMonthStart);
        c.add(Calendar.MONTH, -1);
        c.set(Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }

    private static int daysInMonth(int year, int month) {
        Calendar c = Calendar.getInstance();
        c.set(year, month, 1);
        return c.getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    private static String yuan(long fen) {
        return String.format(Locale.CHINA, "¥%.2f", fen / 100.0);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
