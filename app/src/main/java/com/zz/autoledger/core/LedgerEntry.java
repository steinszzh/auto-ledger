package com.zz.autoledger.core;

/** 一条流水。金额一律用「分」保存，避免浮点误差。 */
public final class LedgerEntry {
    public long id;
    public long ts;
    public String source;
    public String pkg;
    public String merchant;
    public long amountFen;
    public String category;
    public String note;

    public String amountText() {
        long yuan = amountFen / 100;
        long fen = Math.abs(amountFen % 100);
        return String.format(java.util.Locale.CHINA, "%d.%02d", yuan, fen);
    }
}
