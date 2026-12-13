package com.zz.autoledger.core;

import java.util.Locale;

/** 一条渠道规则：包名前缀（小写匹配通知）+ 精确包名（体检/跳系统设置）+ 展示名 + 默认分类。 */
public final class SourceRule {

    public final String label;
    public final String[] pkgPrefixes;
    public final String[] exactPkgs;
    public final String defaultCategory;

    public SourceRule(String label, String[] pkgPrefixes, String[] exactPkgs, String defaultCategory) {
        this.label = label;
        this.pkgPrefixes = pkgPrefixes;
        this.exactPkgs = exactPkgs;
        this.defaultCategory = defaultCategory;
    }

    public static final SourceRule[] RULES = new SourceRule[]{
            new SourceRule("微信支付",
                    new String[]{"com.tencent.mm"},
                    new String[]{"com.tencent.mm"},
                    "其他"),
            new SourceRule("支付宝",
                    new String[]{"com.eg.android.alipaygphone"},
                    new String[]{"com.eg.android.AlipayGphone"},
                    "其他"),
            new SourceRule("美团",
                    new String[]{"com.sankuai.meituan", "com.meituan", "com.sankuai.movie"},
                    new String[]{"com.sankuai.meituan", "com.sankuai.meituan.takeoutnew", "com.sankuai.movie"},
                    "餐饮"),
            new SourceRule("大众点评",
                    new String[]{"com.dianping"},
                    new String[]{"com.dianping.v1"},
                    "餐饮"),
            new SourceRule("饿了么",
                    new String[]{"me.ele"},
                    new String[]{"me.ele"},
                    "餐饮"),
            new SourceRule("盒马",
                    new String[]{"com.wudaokou.hippo"},
                    new String[]{"com.wudaokou.hippo"},
                    "餐饮"),
            new SourceRule("抖音",
                    new String[]{"com.ss.android.ugc.aweme"},
                    new String[]{"com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite"},
                    "购物"),
            new SourceRule("抖省省",
                    new String[]{"com.ss.android.ugc.lifeservices"},
                    new String[]{"com.ss.android.ugc.lifeservices"},
                    "购物"),
            new SourceRule("淘宝",
                    new String[]{"com.taobao.taobao"},
                    new String[]{"com.taobao.taobao"},
                    "购物"),
            new SourceRule("京东",
                    new String[]{"com.jingdong.app.mall"},
                    new String[]{"com.jingdong.app.mall"},
                    "购物"),
            new SourceRule("拼多多",
                    new String[]{"com.xunmeng.pinduoduo"},
                    new String[]{"com.xunmeng.pinduoduo"},
                    "购物"),
            // 交通出行 & NFC 交通卡钱包
            new SourceRule("滴滴出行",
                    new String[]{"com.sdu.didi.psnger"},
                    new String[]{"com.sdu.didi.psnger"},
                    "交通"),
            new SourceRule("高德地图",
                    new String[]{"com.autonavi.minimap"},
                    new String[]{"com.autonavi.minimap"},
                    "交通"),
            new SourceRule("享道出行",
                    new String[]{"com.saicmobility.user"},
                    new String[]{"com.saicmobility.user"},
                    "交通"),
            new SourceRule("上海交通卡",
                    new String[]{"com.jiuyu.sptcc"},
                    new String[]{"com.jiuyu.sptcc.cordova"},
                    "交通"),
            new SourceRule("钱包/交通卡",
                    new String[]{"com.finshell.wallet"},
                    new String[]{"com.finshell.wallet"},
                    "交通"),
            // 旅行票务
            new SourceRule("去哪儿",
                    new String[]{"com.qunar"},
                    new String[]{"com.Qunar"},
                    "旅行"),
            new SourceRule("铁路12306",
                    new String[]{"com.mobileticket"},
                    new String[]{"com.MobileTicket"},
                    "旅行"),
            new SourceRule("飞猪",
                    new String[]{"com.taobao.trip"},
                    new String[]{"com.taobao.trip"},
                    "旅行"),
            new SourceRule("同程旅行",
                    new String[]{"com.tongcheng.android"},
                    new String[]{"com.tongcheng.android"},
                    "旅行"),
            // 银行 / 支付工具
            new SourceRule("云闪付",
                    new String[]{"com.unionpay"},
                    new String[]{"com.unionpay"},
                    "其他"),
            new SourceRule("招商银行",
                    new String[]{"cmb.pb", "com.cmbchina.ccd"},
                    new String[]{"cmb.pb", "com.cmbchina.ccd.pluto.cmbActivity"},
                    "其他"),
            // 仅用于「自测监听」：App 自己发出的模拟通知，用来验证监听链路是否通
            new SourceRule("监听自测",
                    new String[]{"com.zz.autoledger"},
                    new String[]{"com.zz.autoledger"},
                    "其他")
    };

    public static SourceRule match(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        String p = pkg.toLowerCase(Locale.ROOT);
        for (SourceRule r : RULES) {
            for (String prefix : r.pkgPrefixes) {
                if (p.startsWith(prefix)) return r;
            }
        }
        return null;
    }

    public static boolean isWhitelisted(String pkg) {
        return match(pkg) != null;
    }

    /** 系统 / 桌面 / 输入法 / ColorOS 原生组件等没有记账价值，兜底识别时直接跳过。 */
    public static boolean isSystemNoise(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.startsWith("android")
                || p.startsWith("com.android.")
                || p.startsWith("com.google.android")
                || p.startsWith("com.zte.")
                || p.startsWith("com.oplus.")
                || p.startsWith("com.coloros.")
                || p.startsWith("com.heytap.")
                || p.startsWith("com.nearme.")
                || p.startsWith("com.oppo.")
                || p.equals("com.zz.autoledger")
                || p.contains("launcher")
                || p.contains("inputmethod")
                || p.contains("systemui")
                || p.contains("powersavemode");
    }
}
