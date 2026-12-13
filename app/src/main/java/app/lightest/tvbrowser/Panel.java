package app.lightest.tvbrowser;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A full-height list dialog built from focusable rows. Everything is reachable with a D-pad. */
final class Panel {
    static final class Row {
        final LinearLayout main;
        final TextView title, sub, value;
        TextView action;
        Row(LinearLayout m, TextView t, TextView s, TextView v) { main = m; title = t; sub = s; value = v; }
        void setValue(String s) { value.setText(s); }
        void setTitle(String s) { title.setText(s); }
    }

    final Context ctx;
    final Dialog dialog;
    private final LinearLayout chips;
    private final LinearLayout list;
    private final ScrollView scroll;
    private final TextView hint;

    Panel(Context c, String title) {
        ctx = c;
        dialog = new Dialog(c, R.style.PanelTheme);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 20);
        root.setPadding(pad, Ui.dp(c, 16), pad, Ui.dp(c, 12));

        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(Ui.TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        chips = new LinearLayout(c);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 6));
        chips.setVisibility(View.GONE);
        root.addView(chips, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll = new ScrollView(c);
        scroll.setFillViewport(false);
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        hint = new TextView(c);
        hint.setTextColor(Ui.DIM);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        hint.setPadding(0, Ui.dp(c, 8), 0, 0);
        hint.setVisibility(View.GONE);
        root.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(root);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int w = Math.min(Ui.dp(c, 820), (int) (dm.widthPixels * 0.92f));
        int h = (int) (dm.heightPixels * 0.88f);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setLayout(w, h);
            win.setGravity(Gravity.CENTER);
        }
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override public void onShow(android.content.DialogInterface d) { focusFirst(); }
        });
    }

    void focusFirst() {
        if (chips.getVisibility() == View.VISIBLE && chips.getChildCount() > 0 && list.getChildCount() == 0) {
            chips.getChildAt(0).requestFocus();
            return;
        }
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            if (v.isFocusable() || v instanceof LinearLayout) {
                if (v.requestFocus()) return;
            }
        }
        if (chips.getChildCount() > 0) chips.getChildAt(0).requestFocus();
    }

    Panel hint(String s) {
        hint.setText(s);
        hint.setVisibility(View.VISIBLE);
        return this;
    }

    TextView chip(String label, final Runnable r) {
        chips.setVisibility(View.VISIBLE);
        TextView t = new TextView(ctx);
        t.setText(label);
        t.setTextColor(Ui.TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 10), Ui.dp(ctx, 18), Ui.dp(ctx, 10));
        t.setBackgroundResource(R.drawable.bg_chip);
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(ctx, 10);
        chips.addView(t, lp);
        return t;
    }

    void clearChips() {
        chips.removeAllViews();
        chips.setVisibility(View.GONE);
    }

    void section(String s) {
        TextView t = new TextView(ctx);
        t.setText(s.toUpperCase(java.util.Locale.ROOT));
        t.setTextColor(Ui.ACCENT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 16), 0, Ui.dp(ctx, 4));
        list.addView(t);
    }

    void note(String s) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextColor(Ui.DIM);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 24), Ui.dp(ctx, 8), Ui.dp(ctx, 24));
        list.addView(t);
    }

    Row row(String title, String sub, String value, final Runnable onClick) {
        return row(title, sub, value, onClick, null, null);
    }

    /** A row; if actionLabel is set, a second focusable button sits at its right edge. */
    Row row(String title, String sub, String value, final Runnable onClick, String actionLabel, final Runnable onAction) {
        LinearLayout line = new LinearLayout(ctx);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout main = new LinearLayout(ctx);
        main.setOrientation(LinearLayout.HORIZONTAL);
        main.setGravity(Gravity.CENTER_VERTICAL);
        main.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 10), Ui.dp(ctx, 14), Ui.dp(ctx, 10));
        main.setBackgroundResource(R.drawable.bg_focus);
        main.setFocusable(true);
        main.setClickable(true);
        main.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (onClick != null) onClick.run(); }
        });

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(Ui.TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView s = new TextView(ctx);
        s.setTextColor(Ui.DIM);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        if (sub == null || sub.isEmpty()) s.setVisibility(View.GONE); else s.setText(sub);
        texts.addView(s);
        main.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(ctx);
        v.setTextColor(Ui.ACCENT);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        v.setPadding(Ui.dp(ctx, 12), 0, 0, 0);
        if (value == null) v.setVisibility(View.GONE); else v.setText(value);
        main.addView(v);

        line.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Row row = new Row(main, t, s, v);
        if (actionLabel != null) {
            TextView a = new TextView(ctx);
            a.setText(actionLabel);
            a.setTextColor(Ui.TEXT);
            a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            a.setGravity(Gravity.CENTER);
            a.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 10), Ui.dp(ctx, 16), Ui.dp(ctx, 10));
            a.setBackgroundResource(R.drawable.bg_chip);
            a.setFocusable(true);
            a.setClickable(true);
            a.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { if (onAction != null) onAction.run(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = Ui.dp(ctx, 8);
            line.addView(a, lp);
            row.action = a;
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(ctx, 3);
        list.addView(line, lp);
        return row;
    }

    void clearRows() { list.removeAllViews(); }
    int rowCount() { return list.getChildCount(); }
    void show() { dialog.show(); }
    void dismiss() { if (dialog.isShowing()) dialog.dismiss(); }
    boolean isShowing() { return dialog.isShowing(); }
    void onDismiss(final Runnable r) {
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) { r.run(); }
        });
    }
}
