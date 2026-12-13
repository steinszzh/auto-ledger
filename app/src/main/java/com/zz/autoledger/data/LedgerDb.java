package com.zz.autoledger.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.zz.autoledger.core.LedgerEntry;
import com.zz.autoledger.core.TransportClassifier;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 本地 SQLite 账本（进程级单例）。不保存通知/短信原文，只保存结构化字段。 */
public final class LedgerDb extends SQLiteOpenHelper {

    private static final String DB_NAME = "ledger.db";
    private static final int DB_VERSION = 2;
    private static final String T = "records";

    /**
     * 同一金额在此窗口内只记一笔，不分渠道（对称窗口 ±90 秒，兼容短信与通知投递乱序）。
     */
    private static final long DEDUP_WINDOW_MS = 90_000L;
    /** 同笔消费「先收到无金额通知、紧接着收到带金额通知/短信」的自动合并窗口。 */
    private static final long PENDING_MERGE_WINDOW_MS = 90_000L;
    private static final long PENDING_MERGE_CROSS_WINDOW_MS = 30_000L;

    private static volatile LedgerDb instance;

    public static LedgerDb get(Context c) {
        if (instance == null) {
            synchronized (LedgerDb.class) {
                if (instance == null) {
                    instance = new LedgerDb(c.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private LedgerDb(Context c) {
        super(c.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE " + T + " ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER NOT NULL,"
                + "source TEXT,"
                + "pkg TEXT,"
                + "merchant TEXT,"
                + "amount_fen INTEGER NOT NULL,"
                + "category TEXT,"
                + "note TEXT)");
        d.execSQL("CREATE INDEX idx_ts ON " + T + "(ts)");
        d.execSQL("CREATE INDEX idx_amt_ts ON " + T + "(amount_fen, ts)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase d, int oldV, int newV) {
        if (oldV < 2) {
            d.execSQL("CREATE INDEX IF NOT EXISTS idx_amt_ts ON " + T + "(amount_fen, ts)");
        }
    }

    public synchronized boolean insertIfNew(LedgerEntry e) {
        return insert(e, true);
    }

    /** 手动补录不做去重：同一金额连着记两笔是合理的。 */
    public synchronized boolean insertForce(LedgerEntry e) {
        return insert(e, false);
    }

    private boolean insert(LedgerEntry e, boolean dedup) {
        SQLiteDatabase d = getWritableDatabase();
        if (dedup) {
            long from = e.ts - DEDUP_WINDOW_MS;
            long to = e.ts + DEDUP_WINDOW_MS;
            if (e.amountFen == 0) {
                // 如果刚刚已经有了一笔带真实金额的记录，不再落一条重复的「待补金额」
                try (Cursor recentPaid = d.query(T, new String[]{"id"},
                        "amount_fen>0 AND (pkg=? OR (ts>=? AND ts<=?)) AND ts>=? AND ts<=?",
                        new String[]{nz(e.pkg),
                                String.valueOf(e.ts - PENDING_MERGE_CROSS_WINDOW_MS),
                                String.valueOf(e.ts + PENDING_MERGE_CROSS_WINDOW_MS),
                                String.valueOf(from), String.valueOf(to)},
                        null, null, null, "1")) {
                    if (recentPaid.getCount() > 0) return false;
                }
                // 待补记录按商户+时间对称去重
                try (Cursor c = d.query(T, new String[]{"id"},
                        "amount_fen=0 AND merchant=? AND ts>=? AND ts<=?",
                        new String[]{nz(e.merchant), String.valueOf(from), String.valueOf(to)},
                        null, null, null, "1")) {
                    if (c.getCount() > 0) return false;
                }
            } else {
                // 正常带金额记录：对称窗口跨渠道去重
                try (Cursor c = d.query(T, new String[]{"id"},
                        "amount_fen=? AND ts>=? AND ts<=?",
                        new String[]{String.valueOf(e.amountFen),
                                String.valueOf(from), String.valueOf(to)},
                        null, null, null, "1")) {
                    if (c.getCount() > 0) return false;
                }
                // 自动合并刚刚落库的「金额待补」记录，避免留下 0 元幽灵记录
                if (tryMergePending(d, e)) {
                    return true;
                }
            }
        }

        ContentValues v = new ContentValues();
        v.put("ts", e.ts);
        v.put("source", e.source);
        v.put("pkg", e.pkg);
        v.put("merchant", e.merchant);
        v.put("amount_fen", e.amountFen);
        v.put("category", e.category);
        v.put("note", e.note);
        return d.insert(T, null, v) > 0;
    }

    /**
     * 若刚刚有同渠道（±90 秒）或跨渠道（±30 秒）的「待补金额」记录，
     * 用本次真实金额补齐该记录，保留更有信息量的商户名与分类。
     */
    private boolean tryMergePending(SQLiteDatabase d, LedgerEntry real) {
        long from = real.ts - PENDING_MERGE_WINDOW_MS;
        long to = real.ts + PENDING_MERGE_WINDOW_MS;
        long crossFrom = real.ts - PENDING_MERGE_CROSS_WINDOW_MS;
        long crossTo = real.ts + PENDING_MERGE_CROSS_WINDOW_MS;
        try (Cursor c = d.query(T, new String[]{"id", "merchant", "category", "source"},
                "amount_fen=0 AND ((pkg=? AND ts>=? AND ts<=?) OR (ts>=? AND ts<=?))",
                new String[]{nz(real.pkg), String.valueOf(from), String.valueOf(to),
                        String.valueOf(crossFrom), String.valueOf(crossTo)},
                null, null, "ABS(ts - " + real.ts + ") ASC", "1")) {
            if (!c.moveToFirst()) return false;
            long id = c.getLong(0);
            String pendingMerchant = c.isNull(1) ? "" : c.getString(1);
            String pendingCat = c.isNull(2) ? "" : c.getString(2);
            String pendingSource = c.isNull(3) ? "" : c.getString(3);

            ContentValues v = new ContentValues();
            v.put("amount_fen", real.amountFen);
            // 优先保留非泛称的真实店铺名（如待补里抓到的门店名）
            if (!isGenericMerchant(real.merchant, real.source)) {
                v.put("merchant", real.merchant);
            } else if (!pendingMerchant.isEmpty()) {
                v.put("merchant", pendingMerchant);
            }
            if (real.category != null && !real.category.isEmpty() && !"其他".equals(real.category)) {
                v.put("category", real.category);
            } else if (!pendingCat.isEmpty()) {
                v.put("category", pendingCat);
            }
            if (!pendingSource.isEmpty() && !pendingSource.equals(real.source)) {
                v.put("note", "自动识别·合并(" + real.source + ")");
            } else {
                v.put("note", "自动识别·补齐");
            }
            return d.update(T, v, "id=?", new String[]{String.valueOf(id)}) > 0;
        }
    }

    private static boolean isGenericMerchant(String merchant, String source) {
        if (merchant == null || merchant.trim().isEmpty()) return true;
        if (merchant.equals(source)) return true;
        return "微信支付".equals(merchant) || "支付宝".equals(merchant)
                || "银行短信".equals(merchant) || "云闪付".equals(merchant)
                || merchant.endsWith("银行");
    }

    public List<LedgerEntry> list(int limit) {
        List<LedgerEntry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(T, null, null, null, null, null,
                "ts DESC", String.valueOf(limit))) {
            readEntries(c, out);
        }
        return out;
    }

    public List<LedgerEntry> listBetween(long start, long end, String categoryFilter, int limit) {
        List<LedgerEntry> out = new ArrayList<>();
        String where = "ts>=? AND ts<?";
        String[] args;
        if (categoryFilter != null && !categoryFilter.isEmpty()) {
            where += " AND category=?";
            args = new String[]{String.valueOf(start), String.valueOf(end), categoryFilter};
        } else {
            args = new String[]{String.valueOf(start), String.valueOf(end)};
        }
        try (Cursor c = getReadableDatabase().query(T, null, where, args, null, null,
                "ts DESC", String.valueOf(limit))) {
            readEntries(c, out);
        }
        return out;
    }

    public long sumBetween(long start, long end) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(amount_fen),0) FROM " + T + " WHERE ts>=? AND ts<?",
                new String[]{String.valueOf(start), String.valueOf(end)})) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    public int countBetween(long start, long end) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + T + " WHERE ts>=? AND ts<?",
                new String[]{String.valueOf(start), String.valueOf(end)})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** 区间内的分类金额，按金额降序，最多 limit 类。 */
    public LinkedHashMap<String, Long> sumByCategory(long start, long end, int limit) {
        LinkedHashMap<String, Long> out = new LinkedHashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COALESCE(category,'其他'), SUM(amount_fen) FROM " + T
                        + " WHERE ts>=? AND ts<? AND amount_fen>0 GROUP BY category ORDER BY 2 DESC LIMIT " + limit,
                new String[]{String.valueOf(start), String.valueOf(end)})) {
            if (c.moveToFirst()) {
                do {
                    out.put(c.getString(0), c.getLong(1));
                } while (c.moveToNext());
            }
        }
        return out;
    }

    /**
     * 区间交通按小类拆分（统一走 TransportClassifier，与明细展示保持 100% 一致）。
     * 返回：小类 -> [金额分, 笔数]，按金额降序。
     */
    public LinkedHashMap<String, long[]> transportByType(long start, long end) {
        List<LedgerEntry> rows = listTransportBetween(start, end, 10_000);
        Map<String, long[]> map = new LinkedHashMap<>();
        for (LedgerEntry e : rows) {
            String type = TransportClassifier.classify(e);
            long[] agg = map.get(type);
            if (agg == null) {
                agg = new long[]{0L, 0L};
                map.put(type, agg);
            }
            agg[0] += e.amountFen;
            agg[1] += 1L;
        }
        List<Map.Entry<String, long[]>> list = new ArrayList<>(map.entrySet());
        Collections.sort(list, (a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        LinkedHashMap<String, long[]> out = new LinkedHashMap<>();
        for (Map.Entry<String, long[]> item : list) {
            out.put(item.getKey(), item.getValue());
        }
        return out;
    }

    public long sumTransportBetween(long start, long end) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(amount_fen),0) FROM " + T
                        + " WHERE ts>=? AND ts<? AND category='交通' AND amount_fen>0",
                new String[]{String.valueOf(start), String.valueOf(end)})) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    public List<LedgerEntry> listTransportBetween(long start, long end, int limit) {
        List<LedgerEntry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(T, null,
                "ts>=? AND ts<? AND category='交通' AND amount_fen>0",
                new String[]{String.valueOf(start), String.valueOf(end)},
                null, null, "ts DESC", String.valueOf(limit))) {
            readEntries(c, out);
        }
        return out;
    }

    public synchronized void updateCategory(long id, String category) {
        ContentValues v = new ContentValues();
        v.put("category", category);
        getWritableDatabase().update(T, v, "id=?", new String[]{String.valueOf(id)});
    }

    /** 完整编辑一条流水（金额 / 商户 / 分类 / 备注）。 */
    public synchronized void updateEntry(long id, long fen, String merchant, String category, String note) {
        ContentValues v = new ContentValues();
        v.put("amount_fen", fen);
        v.put("merchant", merchant);
        v.put("category", category);
        v.put("note", note);
        getWritableDatabase().update(T, v, "id=?", new String[]{String.valueOf(id)});
    }

    /** 补填金额：把「金额待补」那条填上真实数字。 */
    public synchronized void updateAmount(long id, long fen, String note) {
        ContentValues v = new ContentValues();
        v.put("amount_fen", fen);
        v.put("note", note);
        getWritableDatabase().update(T, v, "id=?", new String[]{String.valueOf(id)});
    }

    /** 还有多少笔「金额待补」。 */
    public int countPending() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + T + " WHERE amount_fen=0", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public int countByPkg(String pkg) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + T + " WHERE pkg=?", new String[]{nz(pkg)})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public synchronized int deleteByPkg(String pkg) {
        return getWritableDatabase().delete(T, "pkg=?", new String[]{nz(pkg)});
    }

    public synchronized void delete(long id) {
        getWritableDatabase().delete(T, "id=?", new String[]{String.valueOf(id)});
    }

    /** 流式导出 CSV，不把全表装进内存。 */
    public int exportCsv(OutputStream out) throws IOException {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        int n = 0;
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        w.write("\uFEFF时间,来源,商户,金额(元),分类,备注\n");
        try (Cursor c = getReadableDatabase().query(T, null, null, null, null, null, "ts DESC")) {
            int iTs = c.getColumnIndexOrThrow("ts");
            int iSource = c.getColumnIndexOrThrow("source");
            int iMerchant = c.getColumnIndexOrThrow("merchant");
            int iAmt = c.getColumnIndexOrThrow("amount_fen");
            int iCat = c.getColumnIndexOrThrow("category");
            int iNote = c.getColumnIndexOrThrow("note");
            LedgerEntry tmp = new LedgerEntry();
            while (c.moveToNext()) {
                long ts = c.getLong(iTs);
                tmp.amountFen = c.getLong(iAmt);
                w.write(quote(f.format(new Date(ts))) + ","
                        + quote(c.isNull(iSource) ? "" : c.getString(iSource)) + ","
                        + quote(c.isNull(iMerchant) ? "" : c.getString(iMerchant)) + ","
                        + tmp.amountText() + ","
                        + quote(c.isNull(iCat) ? "" : c.getString(iCat)) + ","
                        + quote(c.isNull(iNote) ? "" : c.getString(iNote)) + "\n");
                n++;
            }
        }
        w.flush();
        return n;
    }

    public int exportCsv(File target) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(target, false)) {
            return exportCsv(fos);
        }
    }

    /** 导出全量 JSON 备份（用于换机或重装恢复）。 */
    public int exportJson(OutputStream out) throws IOException, JSONException {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().query(T, null, null, null, null, null, "ts ASC")) {
            int iTs = c.getColumnIndexOrThrow("ts");
            int iSource = c.getColumnIndexOrThrow("source");
            int iPkg = c.getColumnIndexOrThrow("pkg");
            int iMerchant = c.getColumnIndexOrThrow("merchant");
            int iAmt = c.getColumnIndexOrThrow("amount_fen");
            int iCat = c.getColumnIndexOrThrow("category");
            int iNote = c.getColumnIndexOrThrow("note");
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("ts", c.getLong(iTs));
                o.put("source", c.isNull(iSource) ? "" : c.getString(iSource));
                o.put("pkg", c.isNull(iPkg) ? "" : c.getString(iPkg));
                o.put("merchant", c.isNull(iMerchant) ? "" : c.getString(iMerchant));
                o.put("amount_fen", c.getLong(iAmt));
                o.put("category", c.isNull(iCat) ? "其他" : c.getString(iCat));
                o.put("note", c.isNull(iNote) ? "" : c.getString(iNote));
                arr.put(o);
            }
        }
        JSONObject root = new JSONObject();
        root.put("version", 1);
        root.put("exported_at", System.currentTimeMillis());
        root.put("records", arr);
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        w.write(root.toString(2));
        w.flush();
        return arr.length();
    }

    /**
     * 从 JSON 备份导入，按 (ts, amount_fen, merchant) 自动跳过已存在记录，重复导入不会翻倍。
     * 返回 [新增条数, 跳过条数]。
     */
    public synchronized int[] importJson(InputStream in) throws IOException, JSONException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int len;
            while ((len = r.read(buf)) >= 0) {
                sb.append(buf, 0, len);
            }
        }
        JSONObject root = new JSONObject(sb.toString());
        JSONArray arr = root.getJSONArray("records");
        int imported = 0;
        int skipped = 0;
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                long ts = o.getLong("ts");
                long fen = o.getLong("amount_fen");
                String merchant = o.optString("merchant", "");
                try (Cursor exists = d.query(T, new String[]{"id"},
                        "ts=? AND amount_fen=? AND merchant=?",
                        new String[]{String.valueOf(ts), String.valueOf(fen), merchant},
                        null, null, null, "1")) {
                    if (exists.getCount() > 0) {
                        skipped++;
                        continue;
                    }
                }
                ContentValues v = new ContentValues();
                v.put("ts", ts);
                v.put("source", o.optString("source", ""));
                v.put("pkg", o.optString("pkg", ""));
                v.put("merchant", merchant);
                v.put("amount_fen", fen);
                v.put("category", o.optString("category", "其他"));
                v.put("note", o.optString("note", ""));
                if (d.insert(T, null, v) > 0) imported++;
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        return new int[]{imported, skipped};
    }

    private static void readEntries(Cursor c, List<LedgerEntry> out) {
        if (!c.moveToFirst()) return;
        int iId = c.getColumnIndexOrThrow("id");
        int iTs = c.getColumnIndexOrThrow("ts");
        int iSource = c.getColumnIndexOrThrow("source");
        int iPkg = c.getColumnIndexOrThrow("pkg");
        int iMerchant = c.getColumnIndexOrThrow("merchant");
        int iAmt = c.getColumnIndexOrThrow("amount_fen");
        int iCat = c.getColumnIndexOrThrow("category");
        int iNote = c.getColumnIndexOrThrow("note");
        do {
            LedgerEntry e = new LedgerEntry();
            e.id = c.getLong(iId);
            e.ts = c.getLong(iTs);
            e.source = c.isNull(iSource) ? "" : c.getString(iSource);
            e.pkg = c.isNull(iPkg) ? "" : c.getString(iPkg);
            e.merchant = c.isNull(iMerchant) ? "" : c.getString(iMerchant);
            e.amountFen = c.getLong(iAmt);
            e.category = c.isNull(iCat) ? "" : c.getString(iCat);
            e.note = c.isNull(iNote) ? "" : c.getString(iNote);
            out.add(e);
        } while (c.moveToNext());
    }

    private static String quote(String s) {
        String v = s == null ? "" : s.replace("\"", "\"\"").replace('\r', ' ').replace('\n', ' ');
        return "\"" + v + "\"";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
