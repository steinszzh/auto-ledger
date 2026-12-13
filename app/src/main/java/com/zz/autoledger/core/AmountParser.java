package com.zz.autoledger.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯本地文本解析：金额 / 商户 / 分类 / 排除项。
 * 不依赖 Android API，可在 JVM 上直接单测（见 tools/ParserSelfTest.java）。
 */
public final class AmountParser {

    private AmountParser() {}

    public static final class Result {
        public boolean matched;
        public long amountFen;
        public String merchant = "";
        public String category = "";
        public String reason = "";

        static Result fail(String reason) {
            Result r = new Result();
            r.reason = reason;
            return r;
        }
    }

    /** 金额数字：支持千分位逗号（如 1,280.00）或普通数字（如 23.5 / 99）。 */
    private static final String NUM = "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,9})(?:\\.\\d{1,2})?";
    /** 带小数的金额数字（1~2 位小数），用于不带「元」或兜底匹配。 */
    private static final String NUM_DEC = "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,9})\\.\\d{1,2}";
    private static final String NUM_DEC2 = "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,9})\\.\\d{2}";
    private static final String NUM_DEC1 = "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,9})\\.\\d{1}";

    private static final Pattern MONEY_SYMBOL =
            Pattern.compile("[\\u00A5\\uFFE5]\\s*(" + NUM + ")");

    /** 第一优先 A：「实付」等强词 + ¥ 符号（如「实付 ¥35.00」「实付¥3.9」）。 */
    private static final Pattern MONEY_WORD_STRONG_SYM = Pattern.compile(
            "(?:实付|实际支付|实付款|支付金额|付款金额|消费金额|支出金额|扣款金额|交易金额|已付款金额)"
                    + "[^\\d\\u00A5\\uFFE5]{0,6}[\\u00A5\\uFFE5]\\s*(" + NUM + ")");

    /**
     * 第一优先 B：「实付」等强词 + 金额 + 「元」。
     * 0.3.5 起必须带「元」，不带元的两套正则见下面的 DECIMAL 版本。
     */
    private static final Pattern MONEY_WORD_STRONG = Pattern.compile(
            "(?:实付|实际支付|实付款|支付金额|付款金额|消费金额|支出金额|扣款金额|交易金额|已付款金额)"
                    + "[^\\d\\u00A5\\uFFE5]{0,10}(" + NUM + ")\\s*元");

    /** 第一优先 C：「实付」等强词 + 小数形态（文案没写「元」也没写 ¥ 时）。 */
    private static final Pattern MONEY_WORD_STRONG_DEC = Pattern.compile(
            "(?:实付|实际支付|实付款|支付金额|付款金额|消费金额|支出金额|扣款金额|交易金额|已付款金额)"
                    + "[^\\d\\u00A5\\uFFE5]{0,10}(" + NUM_DEC + ")");

    /** 第二优先：没有「实付」时才退到这些通用词（同样必须带「元」）。 */
    private static final Pattern MONEY_WORD = Pattern.compile(
            "(?:人民币|订单金额|支出|消费|支付|付款|扣款|共计|合计)"
                    + "[^\\d\\u00A5\\uFFE5]{0,10}(" + NUM + ")\\s*元");

    /** 通用词 + 小数形态（不带「元」时不认纯整数，防止把「领取4个积分」认成 4 元）。 */
    private static final Pattern MONEY_WORD_DEC = Pattern.compile(
            "(?:人民币|订单金额|支出|消费|支付|付款|扣款|共计|合计)"
                    + "[^\\d\\u00A5\\uFFE5]{0,10}(" + NUM_DEC + ")");

    private static final Pattern MONEY_GENERIC = Pattern.compile("(" + NUM_DEC2 + ")\\s*元");
    /** 兜底：一位小数也认（「3.5 元」）；整数不带小数不认，避免把「立减5元」当消费。 */
    private static final Pattern MONEY_GENERIC_LOOSE = Pattern.compile("(" + NUM_DEC1 + ")\\s*元");
    private static final Pattern BALANCE = Pattern.compile("余额[^\\d]{0,6}" + NUM + "\\s*元?");

    /** 非货币量词。取金额前先抹掉，避免积分/个数/倍数被当成钱。 */
    private static final Pattern NON_MONEY_UNIT = Pattern.compile(
            "\\d{1,9}(?:\\.\\d+)?\\s*(?:积分|金币|元宝|豆|点|倍|张|件|次|份|杯|单|天|人|条|个|周岁|折|%|％)");

    /**
     * 优惠/减免金额不是实付：「立减1.07元」「立减¥5.00」「最高省1.8元」「满 30 减 5」都不算支出。
     * 注意不用裸单字「省」，避免误伤地名或「抖省省」。
     */
    private static final Pattern DISCOUNT_AMOUNT = Pattern.compile(
            "(?:立减|直减|已减|立省|直降|最高省|可省|共省|已省|再省|省了|优惠|抵扣|返现?"
                    + "|满\\s*\\d{1,6}(?:\\.\\d{1,2})?\\s*减)"
                    + "\\s*-?\\s*[\\u00A5\\uFFE5]?\\s*" + NUM + "\\s*元?");

    /** 百分比与进度（「已下载69%」）本身也不是钱。 */
    private static final Pattern PERCENT = Pattern.compile("\\d{1,3}(?:\\.\\d+)?\\s*[%％]");

    /**
     * 硬排除：这些语义本身就不是当次消费支出（退款/收入/取消/账单汇总/验证码等）。
     * 促销词（立减/积分/优惠券/获得/奖励/签到/已领取）不能放进来 —— 支付通知常附带它们。
     */
    private static final String[] IGNORE_WORDS = {
            "退款", "已退", "退回", "返还", "收入", "转入", "收款", "到账", "红包",
            "提现", "转账给你", "待付款", "待支付", "支付失败", "订单已取消",
            "余额不足", "免费领取",
            // 信用卡月账单 / 还款提醒 / 授信 / 验证码，不是当笔新消费
            "本期账单", "月账单", "账单金额", "应还", "最低还款", "还款日",
            "还款提醒", "最后还款", "授信额度", "验证码", "动态码", "校验码"
    };

    /** 「还没真扣钱」的文案：续费提醒、到期提醒、预约扣款、扣费预通知。 */
    private static final String[] FUTURE_WORDS = {
            "将于", "即将", "将要", "到期当日", "到期前", "即将到期", "有效期至",
            "自动续费", "自动扣费", "将扣款", "将自动", "每月费用", "订阅",
            "扣款失败", "请保证余额", "敬请", "待生效", "待扣款", "提醒您", "温馨提示",
            "预通知", "扣费预通知", "预计扣款"
    };

    /** 已经真的花出去了：命中这些就不会被「未来时态」误杀。 */
    private static final String[] PAID_PAST_TENSE = {
            "已消费", "已支付", "已扣款", "已支出", "扣款成功", "扣费成功", "支付成功",
            "交易成功", "付款成功", "已完成支付", "已成功支付", "取得现款", "取现成功",
            "消费人民币", "支出人民币", "支取人民币"
    };

    /** 通知必须至少含一个支付线索，避免把营销/物流通知当消费。 */
    private static final String[] PAYMENT_HINTS = {
            "支付成功", "付款成功", "已支付", "支付完成", "消费", "支出", "扣款",
            "实付", "交易成功", "扣费", "已扣", "完成支付", "订单支付", "支付凭证",
            "买单", "核销", "已付款", "完成付款",
            "订单已支付", "买单成功", "支付通知", "交易完成", "团购",
            "成功付款", "已成功付款", "成功支付", "已成功支付",
            "你已支付", "已扣款", "扣款成功", "订单已支付成功"
    };

    /** 营销文案特征词：没命中任何支付完成线索又踩到营销词的，一律不记账。 */
    private static final String[] MARKETING_WORDS = {
            "低至", "起售", "包邮", "抢购", "限时", "秒杀", "领券", "优惠券",
            "满减", "抽奖", "红包雨", "赚金币", "去逛逛", "为你推荐", "猜你喜欢",
            "降价", "补贴", "折扣", "特价", "预售"
    };

    /** 非白名单应用兜底识别用的「强线索」：必须明确表达「支付已完成」。 */
    private static final String[] STRONG_HINTS = {
            "支付成功", "付款成功", "已支付成功", "已完成支付", "完成支付", "支付完成",
            "交易成功", "扣款成功", "扣费成功", "付款完成", "支付已完成", "交易已完成"
    };

    /** 「支付已确认完成」的措辞，用于不带金额的通知。 */
    private static final String[] PAYMENT_DONE_HINTS = {
            "支付成功", "付款成功", "消费成功", "订单支付成功", "交易成功",
            "已支付成功", "付款完成", "支付完成", "已完成支付", "扣款成功"
    };

    private static final Pattern MERCHANT_NO_AMOUNT_A =
            Pattern.compile("(?:您在门店|您在|在)\\s*([^\\s,，。;；]{2,24}?)\\s*(?:消费|买单|付款)");
    private static final Pattern MERCHANT_NO_AMOUNT_B =
            Pattern.compile("([^\\s,，。;；]{2,24})\\s*订单(?:支付成功|已支付)");

    private static final Pattern[] MERCHANT_PATTERNS = {
            Pattern.compile("(?:收款方|商户名称|商户|店铺|收款人)[:：\\s]*([^\\s,，。;；]{2,20})"),
            Pattern.compile("向\\s*([^\\s,，。;；]{2,20})\\s*(?:付款|支付)"),
            Pattern.compile("在\\s*([^\\s,，。;；]{2,20})\\s*(?:消费|支付|商户)")
    };

    /**
     * 顺序敏感：先具体场景，后通用品牌词。
     * - 交通排在餐饮和生活前面，避免「美团单车/美团打车」被「美团」归进餐饮、
     *   也避免「交通卡充值」被「充值」归进生活。
     * - 娱乐排在餐饮前面，避免「美团电影」被「美团」归进餐饮。
     */
    private static final String[][] CATEGORY_RULES = {
            {"旅行", "去哪儿|携程|飞猪|同程|机票|航班|酒店|民宿|火车|高铁|12306|车票|门票|旅行|景区|度假"},
            {"交通", "美团单车|美团打车|美团骑行|滴滴|出租|打车|网约|曹操|T3|花小猪|首汽|高德打车|享道|如祺"
                    + "|地铁|轨道交通|公交|巴士|交通卡|一卡通|公交卡|地铁卡|乘车码|刷码"
                    + "|加油|停车|高速|ETC|充电桩|共享单车|骑行|单车|哈啰|青桔|车主"},
            {"娱乐", "电影|影院|演出|KTV|游戏|会员|视频|音乐|直播"},
            {"餐饮", "美团|大众点评|点评|外卖|饿了么|餐饮|餐厅|饭店|咖啡|奶茶|肯德基|麦当劳|星巴克|火锅|食堂|买单|美食"},
            {"生活", "水电|电费|水费|燃气|话费|充值|物业|宽带|保险|医药|医院|药店|挂号"},
            {"购物", "抖音|淘宝|天猫|京东|拼多多|超市|便利店|商场|购物|商城|小店|团购"}
    };

    private static final String[] BANK_HINTS = {
            "银行", "储蓄卡", "信用卡", "尾号", "账户", "支出", "消费", "扣款", "支付", "人民币", "交易"
    };

    private static final String[] SME_MARKETING = {
            "拒收请回复", "退订", "回复TD", "回T退订", "转发无效", "限时活动"
    };

    private static final String[][] BANK_NAMES = {
            {"95588", "工商银行"}, {"95533", "建设银行"}, {"95599", "农业银行"},
            {"95566", "中国银行"}, {"95555", "招商银行"}, {"95511", "平安银行"},
            {"95568", "民生银行"}, {"95528", "浦发银行"}, {"95559", "交通银行"},
            {"95595", "光大银行"}, {"95558", "中信银行"}, {"95577", "华夏银行"},
            {"95526", "北京银行"}, {"96588", "农商行"}, {"1069", "银行短信"}
    };

    /** 微信折叠聊天的典型格式：「[2条]昵称: ...」 */
    private static final Pattern WECHAT_CHAT_COUNT = Pattern.compile("\\[\\d+条\\]");

    /**
     * 判断来自 com.tencent.mm 的通知是否可能是支付通知。
     * 普通好友/群聊/公众号消息一律返回 false，避免聊天提到「买单/团购/¥29.9」被误记，也避免私聊写入样本日志。
     */
    public static boolean isWeChatPaymentCandidate(String title, String joined) {
        String t = title == null ? "" : title.trim();
        String j = joined == null ? "" : joined.trim();
        if (j.isEmpty()) return false;
        if (t.contains("微信支付") || t.contains("服务通知") || t.contains("微信收款")) {
            return true;
        }
        if (WECHAT_CHAT_COUNT.matcher(j).find()) {
            return false;
        }
        return j.contains("微信支付")
                || j.contains("微信支付凭证")
                || j.contains("订单支付成功通知")
                || ("微信".equals(t) && (j.contains("支付成功") || j.contains("付款成功")));
    }

    public static Result parseNotification(SourceRule rule, String joined) {
        if (rule == null || joined == null || joined.trim().isEmpty()) return Result.fail("空内容");
        String blocked = firstIgnore(joined);
        if (blocked != null) return Result.fail("排除词:" + blocked);
        boolean payHint = containsAny(joined, PAYMENT_HINTS);
        if (!payHint) {
            if (containsAny(joined, MARKETING_WORDS)) return Result.fail("营销文案");
            if (!MONEY_SYMBOL.matcher(joined).find()) return Result.fail("无支付线索");
        }
        if (isOnlyFuture(joined)) return Result.fail("提醒/预扣费文案");
        Long fen = extractAmount(joined);
        if (fen == null || fen <= 0 || fen > 100_000_000L) return Result.fail("金额缺失或异常");
        Result r = new Result();
        r.matched = true;
        r.amountFen = fen;
        r.merchant = firstNonEmpty(extractMerchant(joined), rule.label);
        r.category = classify(joined, rule.defaultCategory);
        r.reason = rule.label;
        return r;
    }

    /** 非白名单应用的兜底识别：必须明确是「支付已完成 + 金额」，且非预扣/提醒文案。 */
    public static Result parseAny(String joined) {
        if (joined == null || joined.trim().isEmpty()) return Result.fail("空内容");
        String blocked = firstIgnore(joined);
        if (blocked != null) return Result.fail("排除词:" + blocked);
        if (!containsAny(joined, STRONG_HINTS)) return Result.fail("非支付文案");
        if (isOnlyFuture(joined)) return Result.fail("提醒/预扣费文案");
        Long fen = extractAmount(joined);
        if (fen == null || fen <= 0 || fen > 100_000_000L) return Result.fail("金额缺失或异常");
        Result r = new Result();
        r.matched = true;
        r.amountFen = fen;
        r.merchant = extractMerchant(joined);
        r.category = classify(joined, "其他");
        r.reason = "任意应用兜底";
        return r;
    }

    /** 判断「这是一笔已完成的支付，但文案里没有金额」。 */
    public static boolean isPaymentDoneWithoutAmount(String joined) {
        if (joined == null || joined.trim().isEmpty()) return false;
        if (firstIgnore(joined) != null) return false;
        if (containsAny(joined, MARKETING_WORDS)) return false;
        if (isOnlyFuture(joined)) return false;
        if (!containsAny(joined, PAYMENT_DONE_HINTS)) return false;
        return extractAmount(joined) == null;
    }

    /** 无金额通知里的商户名，取不到返回空串。 */
    public static String merchantOfPaymentNotice(String joined) {
        if (joined == null) return "";
        Matcher m = MERCHANT_NO_AMOUNT_A.matcher(joined);
        if (m.find()) return clean(m.group(1));
        m = MERCHANT_NO_AMOUNT_B.matcher(joined);
        if (m.find()) return clean(m.group(1));
        return "";
    }

    public static Result parseSms(String from, String body) {
        if (body == null || body.trim().isEmpty()) return Result.fail("空短信");
        if (containsAny(body, SME_MARKETING)) return Result.fail("营销短信");
        if (!containsAny(body, BANK_HINTS)) return Result.fail("非银行类短信");
        String blocked = firstIgnore(body);
        if (blocked != null) return Result.fail("排除词:" + blocked);
        if (isOnlyFuture(body)) return Result.fail("提醒/预扣费短信");
        Long fen = extractAmount(body);
        if (fen == null || fen <= 0 || fen > 100_000_000L) return Result.fail("金额缺失或异常");
        Result r = new Result();
        r.matched = true;
        r.amountFen = fen;
        r.merchant = firstNonEmpty(extractMerchant(body), bankName(from));
        r.category = classify(body, "其他");
        r.reason = "银行短信";
        return r;
    }

    public static String classify(String s, String fallback) {
        if (s != null) {
            for (String[] rule : CATEGORY_RULES) {
                for (String kw : rule[1].split("\\|")) {
                    if (s.contains(kw)) return rule[0];
                }
            }
        }
        return fallback;
    }

    private static boolean isOnlyFuture(String s) {
        return containsAny(s, FUTURE_WORDS) && !containsAny(s, PAID_PAST_TENSE);
    }

    private static Long extractAmount(String raw) {
        // 0) 非金额数字清洗：百分比、优惠金额、非货币量词、余额。
        String s = PERCENT.matcher(raw).replaceAll(" ");
        s = DISCOUNT_AMOUNT.matcher(s).replaceAll(" ");
        s = NON_MONEY_UNIT.matcher(s).replaceAll(" ");
        s = BALANCE.matcher(s).replaceAll(" ");
        // 1) 「实付/支付金额」+ ¥ 符号
        Matcher m = MONEY_WORD_STRONG_SYM.matcher(s);
        if (m.find()) return toFen(m.group(1));
        // 2) 「实付/支付金额」+ 元
        m = MONEY_WORD_STRONG.matcher(s);
        if (m.find()) return toFen(m.group(1));
        // 3) 「实付/支付金额」+ 小数（文案没写「元」也没写 ¥）
        m = MONEY_WORD_STRONG_DEC.matcher(s);
        if (m.find()) return toFen(m.group(1));
        // 4) 通用消费措辞 + 元（优先于孤立 ¥，避免「消费100元，赠¥5券」取成 5 元）
        m = MONEY_WORD.matcher(s);
        if (m.find()) return toFen(m.group(1));
        // 5) 带 ¥ 的
        m = MONEY_SYMBOL.matcher(s);
        if (m.find()) return toFen(m.group(1));
        // 6) 通用措辞 + 小数
        m = MONEY_WORD_DEC.matcher(s);
        if (m.find()) return toFen(m.group(1));
        // 7) 「23.50 元」/「3.5 元」
        m = MONEY_GENERIC.matcher(s);
        if (m.find()) return toFen(m.group(1));
        m = MONEY_GENERIC_LOOSE.matcher(s);
        if (m.find()) return toFen(m.group(1));
        return null;
    }

    private static long toFen(String s) {
        try {
            return new BigDecimal(s.replace(",", ""))
                    .movePointRight(2)
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
        } catch (Exception e) {
            return -1L;
        }
    }

    private static String extractMerchant(String s) {
        for (Pattern p : MERCHANT_PATTERNS) {
            Matcher m = p.matcher(s);
            if (m.find()) return clean(m.group(1));
        }
        return "";
    }

    private static String bankName(String from) {
        if (from == null) return "银行短信";
        String digits = from.replaceAll("[^0-9]", "");
        for (String[] pair : BANK_NAMES) {
            if (digits.startsWith(pair[0])) return pair[1];
        }
        return "银行短信";
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\r\\n]", "").trim();
    }

    private static String firstIgnore(String s) {
        // 支付凭证常见「收款方：XXX」「收款人：XXX」，不应被「收款」收入排除词误杀
        String check = s.replace("收款方", "").replace("收款人", "");
        for (String w : IGNORE_WORDS) if (check.contains(w)) return w;
        return null;
    }

    private static boolean containsAny(String s, String[] words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    private static String firstNonEmpty(String a, String b) {
        return (a != null && !a.isEmpty()) ? a : b;
    }
}
