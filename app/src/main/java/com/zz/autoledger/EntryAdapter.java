package com.zz.autoledger;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.zz.autoledger.core.LedgerEntry;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class EntryAdapter extends BaseAdapter {

    private static final class Holder {
        final TextView badge;
        final GradientDrawable circle;
        final TextView merchant;
        final TextView meta;
        final TextView amount;

        Holder(View v) {
            badge = v.findViewById(R.id.cat_badge);
            merchant = v.findViewById(R.id.merchant);
            meta = v.findViewById(R.id.meta);
            amount = v.findViewById(R.id.amount);
            circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            badge.setBackground(circle);
        }
    }

    private final LayoutInflater inflater;
    private final int colorWarning;
    private final int colorExpense;
    private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
    private List<LedgerEntry> items = new ArrayList<>();

    public EntryAdapter(Context ctx) {
        this.inflater = LayoutInflater.from(ctx);
        this.colorWarning = ctx.getColor(R.color.warning);
        this.colorExpense = ctx.getColor(R.color.expense);
    }

    public void setItems(List<LedgerEntry> list) {
        items = list == null ? new ArrayList<>() : list;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public LedgerEntry getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView;
        Holder h;
        if (v == null) {
            v = inflater.inflate(R.layout.item_entry, parent, false);
            h = new Holder(v);
            v.setTag(h);
        } else {
            h = (Holder) v.getTag();
        }

        LedgerEntry e = items.get(position);
        String category = (e.category == null || e.category.isEmpty()) ? "其他" : e.category;
        h.badge.setText(category.substring(0, 1));
        h.circle.setColor(colorFor(category));

        h.merchant.setText(e.merchant == null || e.merchant.isEmpty() ? nz(e.source) : e.merchant);
        h.meta.setText(fmt.format(new Date(e.ts)) + "  ·  " + nz(e.source)
                + (e.note == null || e.note.isEmpty() ? "" : "  ·  " + e.note));
        if (e.amountFen == 0) {
            h.amount.setText("待补金额");
            h.amount.setTextColor(colorWarning);
        } else {
            h.amount.setText("-¥" + e.amountText());
            h.amount.setTextColor(colorExpense);
        }
        return v;
    }

    private static int colorFor(String category) {
        switch (category) {
            case "餐饮":
                return Color.parseColor("#E8590C");
            case "交通":
                return Color.parseColor("#1971C2");
            case "旅行":
                return Color.parseColor("#0F6E56");
            case "购物":
                return Color.parseColor("#9C36B5");
            case "生活":
                return Color.parseColor("#C2255C");
            case "娱乐":
                return Color.parseColor("#F08C00");
            default:
                return Color.parseColor("#868E96");
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
