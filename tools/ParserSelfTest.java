import com.zz.autoledger.core.AmountParser;
import com.zz.autoledger.core.SourceRule;
import com.zz.autoledger.core.TransportClassifier;

/** 纯 JVM 自测，改完规则后跑 gradle testParser 即可，不需要 Android 设备。 */
public class ParserSelfTest {
    static int pass = 0;
    static int fail = 0;

    static void check(String name, AmountParser.Result r, boolean expectMatch,
                      long expectFen, String expectCat) {
        boolean ok = r.matched == expectMatch
                && (!expectMatch || (r.amountFen == expectFen && r.category.equals(expectCat)));
        System.out.printf("%-4s %-24s match=%-5s fen=%-7s cat=%-4s merchant=%-10s reason=%s%n",
                ok ? "PASS" : "FAIL", name, r.matched, r.amountFen, r.category,
                r.merchant, r.reason);
        if (ok) pass++; else fail++;
    }

    static void notif(String name, String pkg, String text, boolean m, long fen, String cat) {
        check(name, AmountParser.parseNotification(SourceRule.match(pkg), text), m, fen, cat);
    }

    static void any(String name, String text, boolean m, long fen, String cat) {
        check(name, AmountParser.parseAny(text), m, fen, cat);
    }

    static void pend(String name, String text, boolean expect, String expectMerchant) {
        boolean got = AmountParser.isPaymentDoneWithoutAmount(text);
        String m = got ? AmountParser.merchantOfPaymentNotice(text) : "";
        boolean ok = got == expect && (!expect || m.equals(expectMerchant));
        System.out.printf("%-4s %-24s 待补=%-5s 商户=%s%n", ok ? "PASS" : "FAIL", name, got, m);
        if (ok) pass++; else fail++;
    }

    static void transport(String name, String merchant, String note, String source, String expectType) {
        String got = TransportClassifier.classify(merchant, note, source);
        boolean ok = expectType.equals(got);
        System.out.printf("%-4s %-24s got=%-6s expect=%s%n", ok ? "PASS" : "FAIL", name, got, expectType);
        if (ok) pass++; else fail++;
    }

    public static void main(String[] args) {
        notif("微信支付", "com.tencent.mm", "微信支付 支付成功 ￥23.50", true, 2350, "其他");
        notif("支付宝", "com.eg.android.AlipayGphone", "支付宝 付款成功 ¥18.80 向 瑞幸咖啡 付款", true, 1880, "餐饮");
        notif("美团", "com.sankuai.meituan", "美团 订单支付成功 实付 45.00 元", true, 4500, "餐饮");
        notif("大众点评", "com.dianping.v1", "大众点评 买单成功 消费人民币128.00元", true, 12800, "餐饮");
        notif("抖音", "com.ss.android.ugc.aweme", "抖音 支付成功 ￥69.90", true, 6990, "购物");
        notif("去哪儿", "com.Qunar", "去哪儿 机票订单支付成功 ¥860.00", true, 86000, "旅行");
        check("银行短信(含余额)", AmountParser.parseSms("95588",
                "您尾号1234的储蓄卡账户11月9日消费支出人民币25.00元，余额8888.88元"),
                true, 2500, "其他");
        check("银行短信(招行)", AmountParser.parseSms("95555",
                "您尾号8899信用卡11月9日消费人民币 99.90 元"), true, 9990, "其他");

        notif("美团带立减", "com.sankuai.meituan", "美团 订单支付成功，实付 35.00 元，本单立减 5 元", true, 3500, "餐饮");
        notif("点评带积分", "com.dianping.v1", "大众点评 买单成功 ¥128.00，获得 30 积分", true, 12800, "餐饮");
        notif("美团带优惠券", "com.sankuai.meituan.takeoutnew", "美团外卖 支付成功 ￥23.80，已使用优惠券", true, 2380, "餐饮");
        notif("去哪儿已付款", "com.Qunar", "去哪儿 酒店订单已付款 ¥460.00", true, 46000, "旅行");

        notif("退款要排除", "com.tencent.mm", "微信支付 退款成功 ￥23.50", false, 0, "");
        notif("营销要排除", "com.sankuai.meituan", "您有新的优惠券到账，请注意查收", false, 0, "");
        notif("取消订单要排除", "com.sankuai.meituan.takeoutnew", "美团外卖 订单已取消 实付 45.00 元", false, 0, "");
        notif("零元要排除", "com.ss.android.ugc.aweme", "抖音 支付成功 ￥0.00", false, 0, "");
        check("非银行短信要排除", AmountParser.parseSms("10690000",
                "验证码 123456，5分钟内有效"), false, 0, "");
        check("营销短信要排除", AmountParser.parseSms("106900001234",
                "【支付宝】交通卡充值立减2元，限时活动转发无效，点击链接：https://example.com/promo ，拒收请回复R"),
                false, 0, "");
        check("真实银行短信仍要认", AmountParser.parseSms("95588",
                "您尾号1234的储蓄卡账户11月16日消费支出人民币12.80元，余额1000.00元"),
                true, 1280, "其他");

        // 0.3.0
        notif("小额3.5元", "com.sankuai.meituan", "美团 支付成功 实付 3.5 元", true, 350, "餐饮");
        notif("小额¥3.38", "com.sankuai.meituan", "美团 订单支付成功 ¥3.38", true, 338, "餐饮");
        notif("小额整元3元", "com.sankuai.meituan", "美团 支付成功，实付3元", true, 300, "餐饮");
        notif("订单金额与实付并存", "com.sankuai.meituan",
                "美团 订单金额 45.00 元，实付 3.50 元", true, 350, "餐饮");
        notif("美团电影", "com.sankuai.movie", "美团电影 支付成功 ￥3.60", true, 360, "娱乐");
        notif("美团真实文案", "com.sankuai.meituan",
                "您已成功付款18.99元 您的美团订单已支付成功，点击查看详情>", true, 1899, "餐饮");
        notif("美团真实文案(小额)", "com.sankuai.meituan",
                "您已成功付款3.50元 您的美团订单已支付成功，点击查看详情>", true, 350, "餐饮");

        any("兜底-支付成功", "支付成功 ￥3.20", true, 320, "其他");
        any("兜底-美团文案", "订单支付成功，实付 3.80 元，本单立减 5 元", true, 380, "其他");
        any("兜底-优惠券排除", "恭喜获得 3 张优惠券", false, 0, "");
        any("兜底-退款排除", "退款成功，已退 3.00 元", false, 0, "");
        any("兜底-无金额", "支付成功，请查看订单详情", false, 0, "");

        // 0.3.2
        notif("抖音电商lifeservices", "com.ss.android.ugc.lifeservices",
                "你的订单已支付成功，实付3.90元，点击查看订单", true, 390, "购物");
        notif("抖省省-抢到并支付", "com.ss.android.ugc.aweme",
                "抖省省 恭喜抢到！已支付成功，实付 ¥3.9", true, 390, "购物");
        notif("抖音-你已支付", "com.ss.android.ugc.aweme",
                "你已支付成功 ¥9.90，商家将尽快为你发货", true, 990, "购物");
        notif("抖音-抖音支付扣款", "com.ss.android.ugc.aweme",
                "抖音支付 已扣款 3.90 元，订单已支付成功", true, 390, "购物");
        notif("抖音-抖省省原价现价", "com.ss.android.ugc.aweme",
                "抖省省 原价 19.9 元，实付款 3.90 元，支付成功", true, 390, "购物");
        notif("抖音营销要排除", "com.ss.android.ugc.aweme",
                "精选好物低至 ¥9.9 起，速来抢购", false, 0, "");
        notif("抖音满减要排除", "com.ss.android.ugc.aweme",
                "限时秒杀 满 ¥30 减 ¥5，领券立减", false, 0, "");
        notif("抖音先用后付待支付排除", "com.ss.android.ugc.aweme",
                "先用后付 待支付 ¥3.90，请及时付款", false, 0, "");
        notif("抖省省真实文案-23.9", "com.ss.android.ugc.lifeservices",
                "支付成功23.9元 【必冲新品】日式黑胡椒烧豚肉丼单人餐-TY订单已支付成功，点击查看详情>",
                true, 2390, "购物");
        notif("抖省省真实文案-36.99", "com.ss.android.ugc.lifeservices",
                "支付成功36.99元 【可选咸蛋黄鸡翅】十翅一桶订单已支付成功，点击查看详情>",
                true, 3699, "购物");

        // 0.3.5
        notif("支付宝-积分诱导1", "com.eg.android.AlipayGphone",
                "交易提醒 你有一笔0.81元的支出，点击领取4个支付宝积分。", true, 81, "其他");
        notif("支付宝-积分诱导2", "com.eg.android.AlipayGphone",
                "交易提醒 你有一笔8.00元的支出，点击领取2个支付宝积分。", true, 800, "其他");
        notif("支付宝-纯积分要排除", "com.eg.android.AlipayGphone",
                "支付宝会员 你有6积分待领取，不领会消失哦", false, 0, "");
        notif("支付宝-下载进度要排除", "com.eg.android.AlipayGphone",
                "支付宝 已下载69%", false, 0, "");
        notif("支付宝-下载完成要排除", "com.eg.android.AlipayGphone",
                "支付宝下载完成 已下载100%", false, 0, "");
        notif("支付成功带积分", "com.eg.android.AlipayGphone",
                "示例零食店 支付成功0.83元 获得6积分", true, 83, "其他");
        notif("实付带积分", "com.eg.android.AlipayGphone",
                "支付成功 实付3.50元，可得30积分", true, 350, "其他");
        notif("立减金额不当实付", "com.eg.android.AlipayGphone",
                "支付成功 订单金额1.90元 碰一下立减1.07元 实付0.83元", true, 83, "其他");
        notif("只写立减要排除", "com.eg.android.AlipayGphone",
                "支付成功 已立减1.07元", false, 0, "");

        // 0.3.7
        pend("微信订单通知无金额", "示例饮品店 订单支付成功通知", true, "示例饮品店");
        pend("美团消费成功无金额", "【消费成功提醒】 您在门店示例料理餐厅（中心广场店）消费成功，详情请戳 >>",
                true, "示例料理餐厅（中心广场店）");
        pend("团购抢购营销不算", "🌟您被选为幸运顾客！ 恭喜您获得【示例甜点1枚】特价团购买权！还有更多精巧甜点低至2.6折",
                false, "");
        pend("团购券到期不算", "团购券到期提醒 您购买的【示例茶饮券】纯茶&果茶3选1即将在后天到期，请点击查看详情>>",
                false, "");
        pend("退款不算", "退款成功 订单支付成功但已退款", false, "");
        pend("有金额就不算待补", "示例饮品店 订单支付成功 实付12.50元", false, "");

        // 0.4.1
        check("订阅续费提醒要排除", AmountParser.parseSms("106900005678",
                "【云服务】尊敬的用户，您的 Standard 包月订阅将于2026年12月20日08:00:00到期，"
                        + "到期当日将通过微信为您发起下一周期自动续费，每月费用¥99。若首次扣款失败，平台将在接下来2天内通过微信尝试重试扣款，"
                        + "若最终扣款失败，订阅将被取消。请保证余额充足。扣款前，可随时取消续订。"),
                false, 0, "");
        check("将于扣款要排除", AmountParser.parseSms("95588",
                "您尾号1234的信用卡将于12月20日自动扣款100.00元，请保证余额充足"), false, 0, "");
        check("扣款失败要排除", AmountParser.parseSms("95588",
                "您尾号1234的储蓄卡扣款失败，原因余额不足，金额50.00元"), false, 0, "");
        check("到期提醒要排除", AmountParser.parseSms("95555",
                "您尾号8899信用卡将于2026年12月30日到期，届时将换发新卡"), false, 0, "");
        check("已扣款仍要认", AmountParser.parseSms("95588",
                "您尾号1234的储蓄卡已扣款人民币99.00元，余额1000.00元"), true, 9900, "其他");
        check("消费支出仍要认", AmountParser.parseSms("95555",
                "您尾号8899信用卡消费人民币 128.50 元"), true, 12850, "其他");
        notif("会员到期提醒通知要排除", "com.eg.android.AlipayGphone",
                "您的会员将于12月20日到期，每月费用¥15，到期自动续费", false, 0, "");
        notif("缴费成功仍要认", "com.eg.android.AlipayGphone",
                "支付成功 实付15.00元 会员续费成功", true, 1500, "娱乐");

        // 0.4.2 新增回归：千分位 / 带¥立减 / 信用卡账单短信 / 交通分类与小类
        notif("千分位¥金额", "com.Qunar",
                "去哪儿 机票订单支付成功 ¥1,280.00", true, 128000, "旅行");
        check("千分位银行短信", AmountParser.parseSms("95555",
                "您尾号8899信用卡12月13日消费人民币1,500.50元，余额12,345.67元"),
                true, 150050, "其他");
        notif("消费带立减¥符号", "com.eg.android.AlipayGphone",
                "付款成功 消费 19.90 元，立减¥5.00", true, 1990, "其他");
        notif("订单金额与实付¥并存", "com.sankuai.meituan",
                "美团 订单金额 45.00 元，实付 ¥35.00，支付成功", true, 3500, "餐饮");
        notif("消费与赠券¥并存", "com.eg.android.AlipayGphone",
                "支付宝 消费 100.00 元，赠送 ¥5.00 券", true, 10000, "其他");
        check("信用卡月账单要排除", AmountParser.parseSms("95555",
                "【招商银行】您尾号8899信用卡12月账单金额人民币3,280.50元，最低还款328.05元，最后还款日1月5日"),
                false, 0, "");
        check("还款提醒短信要排除", AmountParser.parseSms("95588",
                "【工商银行】还款提醒：您尾号1234信用卡本期应还1,200.00元"),
                false, 0, "");
        any("兜底-未来续费要排除", "您的订阅将于明日自动续费，扣款金额¥25.00", false, 0, "");
        pend("无金额-未来提醒要排除", "温馨提示：您的会员即将到期自动续费", false, "");

        // 0.4.2 交通分类修复：美团单车/交通卡充值/哈啰/T3 等不再误归餐饮或生活
        notif("美团单车归交通", "com.sankuai.meituan",
                "美团单车 支付成功 实付 1.50 元", true, 150, "交通");
        notif("美团打车归交通", "com.sankuai.meituan",
                "美团打车 订单支付成功 实付 22.80 元", true, 2280, "交通");
        notif("交通卡充值归交通", "com.eg.android.AlipayGphone",
                "上海交通卡充值 支付成功 ¥50.00", true, 5000, "交通");
        notif("哈啰骑行归交通", "com.eg.android.AlipayGphone",
                "付款成功 ¥2.00 向 哈啰单车 付款", true, 200, "交通");
        notif("T3打车归交通", "com.tencent.mm",
                "微信支付 支付成功 ¥18.50 收款方：T3出行", true, 1850, "交通");
        notif("二维码收款仍要排除", "com.tencent.mm",
                "微信收款助手 二维码收款 50.00元", false, 0, "");

        // 0.4.2 交通小类单测（修复公交卡/地铁卡不可达 bug）
        transport("小类-公交卡", "北京公交卡", "自动识别", "支付宝", "交通卡");
        transport("小类-地铁卡", "上海地铁卡充值", "自动识别", "支付宝", "交通卡");
        transport("小类-上海地铁", "上海地铁", "自动识别", "微信支付", "地铁");
        transport("小类-公交车", "上海公交", "自动识别", "支付宝", "公交");
        transport("小类-哈啰单车", "哈啰出行", "自动识别", "支付宝", "单车");
        transport("小类-T3出行", "T3出行", "自动识别", "微信支付", "打车");
        transport("小类-高德打车", "高德打车", "自动识别", "支付宝", "打车");
        transport("小类-乘车码", "腾讯乘车码", "自动识别", "微信支付", "乘车码");
        transport("小类-停车自驾", "万象城停车场", "自动识别", "微信支付", "自驾");

        // 0.4.3 真实样本与新增渠道/微信私聊/ColorOS 噪音回归
        notif("美团月付带账单字样", "com.dianping.v1",
                "【美团月付】您成功付款127.77元 👉查看您的月付账单>", true, 12777, "餐饮");
        notif("扣费预通知要排除", "com.tencent.mm",
                "微信支付 扣费预通知", false, 0, "");
        notif("钱包NFC交通卡", "com.finshell.wallet",
                "上海交通卡 扣款成功 4.00元", true, 400, "交通");
        notif("滴滴出行", "com.sdu.didi.psnger",
                "滴滴出行 订单支付成功 实付 26.80 元", true, 2680, "交通");
        notif("京东购物", "com.jingdong.app.mall",
                "京东 订单已支付成功 实付 ¥199.00", true, 19900, "购物");

        // 微信私聊过滤：避免朋友聊消费被误记，也避免私聊写进样本日志
        boolean chatBlocked1 = !AmountParser.isWeChatPaymentCandidate(
                "好友A", "好友A [3条]好友A: 我刚买单支付成功 35.00 元");
        boolean chatBlocked2 = !AmountParser.isWeChatPaymentCandidate(
                "某公众号", "某公众号 团购 ¥29.90 买单");
        boolean payAllowed1 = AmountParser.isWeChatPaymentCandidate(
                "微信支付", "微信支付 支付成功 ￥23.50");
        boolean payAllowed2 = AmountParser.isWeChatPaymentCandidate(
                "服务通知", "示例饮品店 订单支付成功通知");
        boolean colorosNoise = SourceRule.isSystemNoise("com.coloros.weather2")
                && SourceRule.isSystemNoise("com.oplus.screenrecorder");
        for (Object[] c : new Object[][]{
                {"微信折叠私聊要跳过", chatBlocked1},
                {"微信好友聊消费要跳过", chatBlocked2},
                {"微信支付标题放行", payAllowed1},
                {"微信服务通知放行", payAllowed2},
                {"ColorOS系统噪音过滤", colorosNoise}
        }) {
            boolean ok = (Boolean) c[1];
            System.out.printf("%-4s %-24s ok=%s%n", ok ? "PASS" : "FAIL", c[0], ok);
            if (ok) pass++; else fail++;
        }

        System.out.println("---- " + pass + " passed, " + fail + " failed ----");
        if (fail > 0) System.exit(1);
    }
}
