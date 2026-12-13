package com.zz.autoledger.core;

import java.util.Locale;

/**
 * 交通小类归类器（单一事实来源，统计与明细展示共用，纯 Java 可直接单测）。
 *
 * 注意顺序：
 * - 「交通卡」必须在「地铁 / 公交」之前判断，否则「公交卡 / 地铁卡」会被前缀词提前截走。
 */
public final class TransportClassifier {

    private TransportClassifier() {}

    public static String classify(LedgerEntry e) {
        if (e == null) return "其他交通";
        return classify(e.merchant, e.note, e.source);
    }

    public static String classify(String merchant, String note, String source) {
        String t = (" " + nz(merchant) + " " + nz(note) + " " + nz(source) + " ")
                .toLowerCase(Locale.ROOT);
        if (containsAny(t, "交通卡", "一卡通", "公交卡", "地铁卡", "羊城通", "深圳通",
                "岭南通", "nfc", "充值")) {
            return "交通卡";
        }
        if (containsAny(t, "地铁", "轨道交通", "metro", "轻轨", "磁浮")) {
            return "地铁";
        }
        if (containsAny(t, "公交", "巴士", "bus")) {
            return "公交";
        }
        if (containsAny(t, "单车", "骑行", "哈啰", "青桔", "电单车")) {
            return "单车";
        }
        if (containsAny(t, "滴滴", "出租", "打车", "网约", "曹操", "t3",
                "花小猪", "首汽", "高德", "享道", "如祺", "神州专车")) {
            return "打车";
        }
        if (containsAny(t, "乘车码", "乘车", "刷码")) {
            return "乘车码";
        }
        if (containsAny(t, "加油", "停车", "高速", "etc", "充电桩", "车主")) {
            return "自驾";
        }
        return "其他交通";
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
