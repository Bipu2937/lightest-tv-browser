package app.lightest.tvbrowser;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.net.http.SslError;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small modal dialogs. All use the dark alert theme and are D-pad friendly out of the box. */
final class Dialogs {
    private Dialogs() {}

    interface TextCb { void done(String text); }
    interface Action { void run(); }

    private static AlertDialog.Builder builder(Context c) {
        return new AlertDialog.Builder(c, R.style.AlertTheme);
    }

    static void confirm(Context c, String title, String msg, String ok, final Action onOk) {
        AlertDialog d = builder(c).setTitle(title).setMessage(msg)
                .setPositiveButton(ok, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) { onOk.run(); }
                })
                .setNegativeButton("Cancel", null).create();
        d.show();
    }

    static void text(Context c, String title, String initial, final TextCb cb) {
        final EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setText(initial);
        et.setSelectAllOnFocus(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog d = builder(c).setTitle(title).setView(et)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) { cb.done(et.getText().toString().trim()); }
                }).setNegativeButton("Cancel", null).create();
        d.show();
    }

    static void choose(Context c, String title, String[] items, int checked, final DialogInterface.OnClickListener onPick) {
        builder(c).setTitle(title).setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface di, int which) { di.dismiss(); onPick.onClick(di, which); }
        }).setNegativeButton("Cancel", null).show();
    }

    static void items(Context c, String title, String[] items, DialogInterface.OnClickListener onPick) {
        builder(c).setTitle(title).setItems(items, onPick).show();
    }

    static void jsAlert(Context c, String origin, String msg, final JsResult r) {
        builder(c).setTitle(origin).setMessage(msg)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { r.confirm(); }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) { r.cancel(); }
                }).show();
    }

    static void jsConfirm(Context c, String origin, String msg, final JsResult r) {
        builder(c).setTitle(origin).setMessage(msg)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { r.confirm(); }
                })
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { r.cancel(); }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) { r.cancel(); }
                }).show();
    }

    static void jsPrompt(Context c, String origin, String msg, String def, final JsPromptResult r) {
        final EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setText(def);
        builder(c).setTitle(origin).setMessage(msg).setView(et)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { r.confirm(et.getText().toString()); }
                })
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { r.cancel(); }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) { r.cancel(); }
                }).show();
    }

    static void ssl(Context c, String host, SslError e, final android.webkit.SslErrorHandler h) {
        String why;
        switch (e.getPrimaryError()) {
            case SslError.SSL_EXPIRED: why = "The certificate has expired."; break;
            case SslError.SSL_IDMISMATCH: why = "The certificate is for a different site."; break;
            case SslError.SSL_UNTRUSTED: why = "The certificate is not trusted."; break;
            case SslError.SSL_DATE_INVALID: why = "The certificate date is invalid (check the TV's clock)."; break;
            default: why = "The certificate is not valid.";
        }
        builder(c).setTitle("Connection is not private").setMessage(host + "\n\n" + why
                + "\n\nAttackers might be trying to steal your information.")
                .setPositiveButton("Go back", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { h.cancel(); }
                })
                .setNegativeButton("Proceed anyway", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { h.proceed(); }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) { h.cancel(); }
                }).show();
    }

    static void httpAuth(Context c, String host, String realm, final HttpAuthHandler h) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        final EditText user = new EditText(c);
        user.setSingleLine(true);
        user.setHint("Username");
        final EditText pass = new EditText(c);
        pass.setSingleLine(true);
        pass.setHint("Password");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(user, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(pass, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        builder(c).setTitle("Sign in to " + host).setMessage(realm).setView(box)
                .setPositiveButton("Sign in", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        h.proceed(user.getText().toString(), pass.getText().toString());
                    }
                })
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { h.cancel(); }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface d) { h.cancel(); }
                }).show();
    }


}
