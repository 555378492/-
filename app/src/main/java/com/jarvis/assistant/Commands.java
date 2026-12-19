package com.jarvis.assistant;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Turns recognised text (Persian or English) into phone actions. Returns null if nothing matched. */
final class Commands {

    static final class Reply {
        final String text;
        final String lang;
        boolean stop;
        Reply(String t, String l) { text = t; lang = l; }
    }

    private static final Map<String, String> ALIAS = new HashMap<>();
    static {
        String[][] a = {
            {"واتس اپ", "whatsapp"}, {"واتساپ", "whatsapp"}, {"تلگرام", "telegram"},
            {"اینستاگرام", "instagram"}, {"کروم", "chrome"}, {"دوربین", "camera"},
            {"گالری", "gallery"}, {"عکس ها", "photos"}, {"ماشین حساب", "calculator"},
            {"مخاطبین", "contacts"}, {"تماس", "phone"}, {"تلفن", "phone"},
            {"پیام", "messages"}, {"پیامک", "messages"}, {"نقشه", "maps"},
            {"یوتیوب", "youtube"}, {"جیمیل", "gmail"}, {"تقویم", "calendar"},
            {"یادداشت", "notes"}, {"فایل", "files"}, {"فایل ها", "files"},
            {"مرورگر", "browser"}, {"موزیک", "music"}, {"اسپاتیفای", "spotify"},
            {"ساعت", "clock"}, {"ضبط صدا", "recorder"}, {"دانلود", "downloads"}
        };
        for (String[] x : a) ALIAS.put(x[0], x[1]);
    }

    private static final String[] FILLERS = {
        "را", "رو", "برنامه", "اپ", "اپلیکیشن", "لطفا", "the", "app", "application", "please",
        "جارویس", "jarvis", "هی", "hey", "به", "من", "یه", "یک", "a"
    };

    static String norm(String s) {
        if (s == null) return "";
        s = s.toLowerCase(Locale.ROOT)
                .replace('ي', 'ی').replace('ك', 'ک').replace('ة', 'ه')
                .replace('\u200c', ' ');
        s = s.replaceAll("[\\p{Punct}،؛؟«»]", " ").replaceAll("\\s+", " ").trim();
        return s;
    }

    static boolean isFa(String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= 0x0600 && c <= 0x06FF) return true;
        }
        return false;
    }

    private static boolean has(String t, String... keys) {
        for (String k : keys) if (t.contains(k)) return true;
        return false;
    }

    /** whole-word match for short English words ("lock" must not match "clock"). */
    private static boolean wd(String t, String word) {
        return java.util.regex.Pattern.compile("\\b" + word + "\\b").matcher(t).find();
    }

    private static String strip(String t) {
        StringBuilder sb = new StringBuilder();
        for (String w : t.split(" ")) {
            boolean skip = false;
            for (String f : FILLERS) if (w.equals(f)) { skip = true; break; }
            if (!skip && !w.isEmpty()) sb.append(w).append(' ');
        }
        return sb.toString().trim();
    }

    private static Reply r(String fa, String en, boolean isFa) {
        return isFa ? new Reply(fa, "fa") : new Reply(en, "en");
    }

    static Reply handle(Context c, String raw) {
        String t = norm(raw);
        if (t.isEmpty()) return null;
        boolean fa = isFa(t);
        String w = strip(t);
        if (w.isEmpty()) return r("بله، بفرمایید.", "Yes?", fa);

        if (has(w, "خداحافظ", "خاموش شو", "stop listening", "goodbye", "good bye")) {
            Reply x = r("خداحافظ.", "Goodbye.", fa);
            x.stop = true;
            return x;
        }

        // ---- open an app / settings
        String[] openFa = {"باز کن", "بازکن", "باز کردن", "باز کنید", "اجرا کن", "اجرا کردن"};
        String target = null;
        for (String k : openFa) if (w.contains(k)) { target = strip(w.replace(k, " ")); break; }
        if (target == null) {
            for (String k : new String[]{"open ", "launch ", "start "}) {
                if (w.startsWith(k) || w.contains(" " + k)) {
                    target = strip(w.substring(w.indexOf(k) + k.length()));
                    break;
                }
            }
        }
        if (target != null && !target.isEmpty()) return openThing(c, target, fa);

        // ---- accessibility based actions
        JarvisAccessibilityService svc = JarvisAccessibilityService.inst;
        if (has(w, "اسکرین شات", "عکس از صفحه", "screenshot", "screen shot"))
            return a11y(svc, AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, fa, "اسکرین‌شات گرفته شد.", "Screenshot taken.");
        if (has(w, "تنظیمات سریع", "quick settings"))
            return a11y(svc, AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, fa, "تنظیمات سریع باز شد.", "Quick settings opened.");
        if (has(w, "اعلان", "نوتیفیکیشن", "notification"))
            return a11y(svc, AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, fa, "اعلان‌ها باز شد.", "Notifications opened.");
        if ((has(w, "اخیر") || wd(w, "recent")))
            return a11y(svc, AccessibilityService.GLOBAL_ACTION_RECENTS, fa, "برنامه‌های اخیر.", "Recent apps.");
        if ((has(w, "قفل") || wd(w, "lock")))
            return a11y(svc, AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, fa, "صفحه قفل شد.", "Screen locked.");

        // ---- volume (before generic up/down words)
        if (has(w, "صدا", "volume", "mute")) {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (has(w, "بی صدا", "mute")) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
                return r("بی‌صدا شد.", "Muted.", fa);
            }
            if (has(w, "بیشتر", "بلند", "زیاد", "افزایش", " up", "increase", "louder")) {
                for (int i = 0; i < 2; i++) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                return r("صدا بیشتر شد.", "Volume up.", fa);
            }
            if (has(w, "کمتر", "کم", "آهسته", "کاهش", "down", "lower", "decrease", "quiet")) {
                for (int i = 0; i < 2; i++) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                return r("صدا کمتر شد.", "Volume down.", fa);
            }
        }

        // ---- flashlight
        if (has(w, "چراغ قوه", "flashlight", "torch", "فلش")) {
            boolean off = has(w, "خاموش", " off");
            boolean ok = torch(c, !off);
            if (!ok) return r("نتوانستم چراغ قوه را تغییر بدهم.", "I couldn't change the flashlight.", fa);
            return off ? r("چراغ قوه خاموش شد.", "Flashlight off.", fa) : r("چراغ قوه روشن شد.", "Flashlight on.", fa);
        }

        // ---- navigation
        if ((has(w, "صفحه اصلی", "برو خانه", "خانه") || wd(w, "home")))
            return a11y(svc, AccessibilityService.GLOBAL_ACTION_HOME, fa, "صفحه اصلی.", "Home.");
        if ((has(w, "برگرد", "بازگشت", "عقب") || wd(w, "back")))
            return a11y(svc, AccessibilityService.GLOBAL_ACTION_BACK, fa, "برگشتم.", "Back.");
        if (has(w, "پایین", "scroll down", "page down")) return scroll(svc, true, fa);
        if (has(w, "بالا", "scroll up", "page up")) return scroll(svc, false, fa);

        // ---- tap something on screen
        for (String k : new String[]{"بزن روی", "لمس کن", "کلیک روی", "کلیک کن روی", "click ", "tap ", "press "}) {
            if (w.contains(k)) {
                String what = strip(w.substring(w.indexOf(k) + k.length()));
                if (what.isEmpty()) break;
                if (svc == null) return noA11y(fa);
                boolean ok = svc.clickText(what);
                return ok ? r("انجام شد.", "Done.", fa)
                          : r("«" + what + "» را روی صفحه پیدا نکردم.", "I couldn't find \"" + what + "\" on screen.", fa);
            }
        }

        // ---- info
        if ((has(w, "ساعت") || wd(w, "time") || wd(w, "clock"))) {
            String hm = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
            return r("الان ساعت " + hm + " است.", "It's " + hm + ".", fa);
        }
        if ((has(w, "تاریخ", "امروز چندم") || wd(w, "date") || wd(w, "today"))) {
            if (fa) {
                String d;
                try {
                    android.icu.util.ULocale ul = new android.icu.util.ULocale("fa_IR@calendar=persian");
                    d = android.icu.text.DateFormat.getDateInstance(android.icu.text.DateFormat.LONG, ul).format(new Date());
                } catch (Throwable e) {
                    d = new SimpleDateFormat("yyyy/MM/dd", Locale.US).format(new Date());
                }
                return new Reply("امروز " + d + " است.", "fa");
            }
            return new Reply("Today is " + new SimpleDateFormat("EEEE, MMMM d", Locale.US).format(new Date()) + ".", "en");
        }
        if (has(w, "حالت چطوره", "حالت چطور", "how are you"))
            return r("خوبم، ممنون. شما چطورید؟", "I'm doing great, thanks.", fa);
        if (has(w, "اسمت", "کی هستی", "who are you", "your name"))
            return r("من جارویس هستم، دستیار آفلاین شما.", "I'm Jarvis, your offline assistant.", fa);
        if (w.equals("سلام") || w.equals("hello") || w.equals("hi") || w.equals("hey"))
            return r("سلام! چه کاری از من برمی‌آید؟", "Hello! How can I help?", fa);
        if (has(w, "تنظیمات", "settings")) return openThing(c, w.contains("settings") ? "settings" : "تنظیمات", fa);
        if (has(w, "وای فای", "wifi", "wi fi")) return openThing(c, "wifi", fa);
        if (has(w, "بلوتوث", "bluetooth")) return openThing(c, "bluetooth", fa);

        return null;
    }

    private static Reply noA11y(boolean fa) {
        return r("اول «کنترل گوشی» را در برنامه فعال کن.", "Please enable phone control in the app first.", fa);
    }

    private static Reply a11y(JarvisAccessibilityService svc, int action, boolean fa, String okFa, String okEn) {
        if (svc == null) return noA11y(fa);
        return svc.global(action) ? r(okFa, okEn, fa) : r("نشد.", "That didn't work.", fa);
    }

    private static Reply scroll(JarvisAccessibilityService svc, boolean down, boolean fa) {
        if (svc == null) return noA11y(fa);
        return svc.scroll(down) ? r("انجام شد.", "Done.", fa) : r("نشد.", "That didn't work.", fa);
    }

    private static boolean torch(Context c, boolean on) {
        try {
            CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            for (String id : cm.getCameraIdList()) {
                Boolean f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (f != null && f) { cm.setTorchMode(id, on); return true; }
            }
        } catch (Exception ignored) { }
        return false;
    }

    private static Reply openThing(Context c, String target, boolean fa) {
        try {
            String tg = target;
            if (tg.equals("تنظیمات") || tg.equals("settings")) {
                start(c, new Intent(Settings.ACTION_SETTINGS));
                return r("تنظیمات باز شد.", "Opening settings.", fa);
            }
            if (tg.equals("وای فای") || tg.equals("wifi") || tg.equals("wi fi")) {
                start(c, new Intent(Settings.ACTION_WIFI_SETTINGS));
                return r("تنظیمات وای‌فای باز شد.", "Opening Wi-Fi settings.", fa);
            }
            if (tg.equals("بلوتوث") || tg.equals("bluetooth")) {
                start(c, new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                return r("تنظیمات بلوتوث باز شد.", "Opening Bluetooth settings.", fa);
            }
            String alias = ALIAS.get(tg);
            String key = alias != null ? alias : tg;

            PackageManager pm = c.getPackageManager();
            Intent li = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(li, 0);
            String bestPkg = null, bestLabel = null;
            int bestScore = Integer.MAX_VALUE;
            for (ResolveInfo ri : apps) {
                String label = norm(String.valueOf(ri.loadLabel(pm)));
                if (label.isEmpty()) continue;
                int score = -1;
                if (label.equals(key) || label.equals(tg)) score = 0;
                else if (label.contains(key) || label.contains(tg)) score = 1 + Math.abs(label.length() - key.length());
                else if (label.length() >= 3 && (key.contains(label) || tg.contains(label))) score = 100 + Math.abs(label.length() - key.length());
                if (score >= 0 && score < bestScore) {
                    bestScore = score;
                    bestPkg = ri.activityInfo.packageName;
                    bestLabel = String.valueOf(ri.loadLabel(pm));
                }
            }
            if (bestPkg == null)
                return r("برنامه‌ای به نام «" + target + "» پیدا نکردم.", "I couldn't find an app called \"" + target + "\".", fa);
            Intent launch = pm.getLaunchIntentForPackage(bestPkg);
            if (launch == null)
                return r("نتوانستم آن را باز کنم.", "I couldn't open it.", fa);
            start(c, launch);
            return r(bestLabel + " باز شد.", "Opening " + bestLabel + ".", fa);
        } catch (Exception e) {
            return r("نتوانستم آن را باز کنم.", "I couldn't open it.", fa);
        }
    }

    private static void start(Context c, Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }
}
