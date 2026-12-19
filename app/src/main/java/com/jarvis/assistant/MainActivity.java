package com.jarvis.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;

public class MainActivity extends Activity implements Bus.Listener {

    private static final int REQ = 11;
    private TextView orb, status, log;
    private Button toggle;
    private ScrollView scroll;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        float d = getResources().getDisplayMetrics().density;
        int cyan = Color.rgb(57, 217, 255), bg = Color.rgb(7, 13, 24);

        ScrollView outer = new ScrollView(this);
        outer.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding((int) (20 * d), (int) (48 * d), (int) (20 * d), (int) (24 * d));
        outer.addView(root);

        TextView title = text("JARVIS", 32, cyan);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.3f);
        root.addView(title);
        root.addView(text("OFFLINE  ·  فارسی / English", 12, Color.rgb(120, 150, 170)));

        orb = text("◉", 96, cyan);
        orb.setPadding(0, (int) (20 * d), 0, (int) (8 * d));
        root.addView(orb);

        status = text("", 16, Color.WHITE);
        root.addView(status);

        toggle = button("شروع / Start", cyan, Color.BLACK);
        toggle.setOnClickListener(v -> onToggle());
        root.addView(toggle, lp(d));

        Button a11y = button("۱) فعال‌سازی کنترل گوشی (دسترس‌پذیری)", Color.rgb(24, 40, 60), Color.WHITE);
        a11y.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(a11y, lp(d));

        Button overlay = button("۲) اجازه‌ی باز کردن برنامه‌ها از پس‌زمینه", Color.rgb(24, 40, 60), Color.WHITE);
        overlay.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()))));
        root.addView(overlay, lp(d));

        Button batt = button("۳) جلوگیری از بسته شدن در پس‌زمینه (باتری)", Color.rgb(24, 40, 60), Color.WHITE);
        batt.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        root.addView(batt, lp(d));

        scroll = new ScrollView(this);
        log = text("", 13, Color.rgb(150, 190, 210));
        log.setGravity(Gravity.START);
        scroll.addView(log);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, (int) (180 * d)));

        TextView help = text("نمونه دستورها:\n«جارویس» … «ساعت چنده؟» · «اینستاگرام را باز کن» · «برگرد» · «چراغ قوه روشن کن»\n"
                + "“Jarvis” … “what time is it” · “open Chrome” · “scroll down” · “volume up”", 12, Color.rgb(120, 150, 170));
        help.setGravity(Gravity.START);
        help.setPadding(0, (int) (12 * d), 0, 0);
        root.addView(help);

        setContentView(outer);
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private Button button(String s, int bg, int fg) {
        Button x = new Button(this);
        x.setText(s);
        x.setAllCaps(false);
        x.setTextColor(fg);
        x.setBackgroundColor(bg);
        return x;
    }

    private LinearLayout.LayoutParams lp(float d) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (52 * d));
        p.topMargin = (int) (10 * d);
        return p;
    }

    private void onToggle() {
        if (JarvisService.running) {
            Intent i = new Intent(this, JarvisService.class).setAction(JarvisService.ACTION_STOP);
            startService(i);
            return;
        }
        ArrayList<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ);
        else startJarvis();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code != REQ) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startJarvis();
        else status.setText("بدون مجوز میکروفون کار نمی‌کنم.");
    }

    private void startJarvis() {
        startForegroundService(new Intent(this, JarvisService.class));
        status.setText("در حال شروع…");
    }

    @Override protected void onResume() {
        super.onResume();
        Bus.listener = this;
        onRunning(JarvisService.running);
        status.setText(Bus.lastStatus.isEmpty() ? "متوقف / Stopped" : Bus.lastStatus);
        synchronized (Bus.logBuf) { log.setText(Bus.logBuf.toString()); }
        scrollDown();
    }

    @Override protected void onPause() {
        Bus.listener = null;
        super.onPause();
    }

    @Override public void onStatus(String s) { status.setText(s); }

    @Override public void onLog(String s) {
        log.append(s + "\n");
        scrollDown();
    }

    @Override public void onRunning(boolean r) {
        toggle.setText(r ? "توقف / Stop" : "شروع / Start");
        orb.setTextColor(r ? Color.rgb(80, 255, 160) : Color.rgb(57, 217, 255));
    }

    private void scrollDown() {
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }
}
