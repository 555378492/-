package com.jarvis.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Always-on offline listener. Wake word ("Jarvis" / «جارویس») -> beep -> one command
 * (Persian or English) -> action + spoken reply. No network permission exists in this app.
 */
public class JarvisService extends Service {

    static final String CH = "jarvis_listen";
    static final String ACTION_STOP = "com.jarvis.assistant.STOP";
    static volatile boolean running = false;

    private volatile boolean stopFlag;
    private Thread worker;
    private TextToSpeech tts;
    private volatile boolean ttsReady;
    private PowerManager.WakeLock wl;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "JARVIS", NotificationManager.IMPORTANCE_LOW));
        try {
            tts = new TextToSpeech(this, st -> ttsReady = (st == TextToSpeech.SUCCESS));
        } catch (Exception e) { tts = null; }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notification n = new Notification.Builder(this, CH)
                    .setContentTitle("JARVIS")
                    .setContentText("گوش می‌دهم… بگو «جارویس» / say “Jarvis”")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setOngoing(true)
                    .setContentIntent(PendingIntent.getActivity(this, 0,
                            new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                    .build();
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else
                startForeground(1, n);
        } catch (Exception e) {
            Bus.status("اندروید اجازه‌ی شروع سرویس را نداد: " + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker == null) {
            stopFlag = false;
            worker = new Thread(this::loop, "jarvis-audio");
            worker.start();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        stopFlag = true;
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) { } }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ main loop

    private void loop() {
        running = true;
        Bus.running(true);
        Model faModel = null, enModel = null;
        Recognizer wakeFa = null, wakeEn = null, cmdFa = null, cmdEn = null;
        AudioRecord ar = null;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:listen");
            wl.acquire();

            Bus.status("در حال آماده‌سازی مدل‌ها… (بار اول کمی طول می‌کشد)");
            File base = new File(getFilesDir(), "models");
            copyModelIfNeeded("model-fa", new File(base, "fa"));
            copyModelIfNeeded("model-en", new File(base, "en"));

            LibVosk.setLogLevel(LogLevel.WARNINGS);
            faModel = new Model(new File(base, "fa").getAbsolutePath());
            enModel = new Model(new File(base, "en").getAbsolutePath());
            wakeFa = new Recognizer(faModel, 16000f, "[\"جارویس\", \"جاروس\", \"ژارویس\", \"[unk]\"]");
            wakeEn = new Recognizer(enModel, 16000f, "[\"jarvis\", \"hey jarvis\", \"[unk]\"]");
            cmdFa = new Recognizer(faModel, 16000f);
            cmdEn = new Recognizer(enModel, 16000f);

            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            ar = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 16000) * 2);
            if (ar.getState() != AudioRecord.STATE_INITIALIZED)
                throw new IllegalStateException("میکروفون در دسترس نیست");
            ar.startRecording();

            byte[] buf = new byte[3200]; // 100 ms
            boolean cmdMode = false;
            long cmdStart = 0;
            Bus.status("آماده‌ام. بگو «جارویس» / say “Jarvis”");

            while (!stopFlag) {
                int n = ar.read(buf, 0, buf.length);
                if (n <= 0) { Thread.sleep(20); continue; }

                if (!cmdMode) {
                    boolean h1 = wakeHit(wakeFa, buf, n);
                    boolean h2 = wakeHit(wakeEn, buf, n);
                    if (h1 || h2) {
                        beep();
                        resetAll(wakeFa, wakeEn, cmdFa, cmdEn);
                        cmdMode = true;
                        cmdStart = System.currentTimeMillis();
                        Bus.status("گوش می‌دهم… / Listening…");
                    }
                } else {
                    boolean f1 = cmdFa.acceptWaveForm(buf, n);
                    boolean f2 = cmdEn.acceptWaveForm(buf, n);
                    boolean timeout = System.currentTimeMillis() - cmdStart > 9000;
                    if (f1 || f2 || timeout) {
                        String tf = text(f1 ? cmdFa.getResult() : cmdFa.getFinalResult());
                        String te = text(f2 ? cmdEn.getResult() : cmdEn.getFinalResult());
                        handleHeard(tf, te);
                        ar.stop();
                        ar.startRecording();
                        Thread.sleep(300);
                        resetAll(wakeFa, wakeEn, cmdFa, cmdEn);
                        cmdMode = false;
                        if (!stopFlag) Bus.status("آماده‌ام. بگو «جارویس» / say “Jarvis”");
                    }
                }
            }
        } catch (Throwable e) {
            Bus.status("خطا: " + e);
            Bus.log("خطا: " + e);
        } finally {
            try { if (ar != null) { ar.stop(); ar.release(); } } catch (Exception ignored) { }
            for (Recognizer r : new Recognizer[]{wakeFa, wakeEn, cmdFa, cmdEn}) {
                try { if (r != null) r.close(); } catch (Exception ignored) { }
            }
            try { if (faModel != null) faModel.close(); } catch (Exception ignored) { }
            try { if (enModel != null) enModel.close(); } catch (Exception ignored) { }
            try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) { }
            running = false;
            worker = null;
            Bus.running(false);
            if (!stopFlag) Bus.status("متوقف شد.");
            stopSelf();
        }
    }

    private void handleHeard(String tf, String te) throws InterruptedException {
        String first = tf.length() >= te.length() ? tf : te;
        String second = tf.length() >= te.length() ? te : tf;
        if (first.isEmpty()) {
            Bus.status("چیزی نشنیدم. / I didn't hear anything.");
            return;
        }
        Bus.log("🎤 " + first + (second.isEmpty() ? "" : "   (" + second + ")"));
        Commands.Reply rep = Commands.handle(this, first);
        if (rep == null && !second.isEmpty()) rep = Commands.handle(this, second);
        if (rep == null) {
            boolean fa = Commands.isFa(first);
            rep = fa ? new Commands.Reply("متوجه نشدم.", "fa") : new Commands.Reply("Sorry, I didn't get that.", "en");
        }
        Bus.log("🤖 " + rep.text);
        Bus.status(rep.text);
        speak(rep);
        if (rep.stop) { stopFlag = true; }
    }

    // ------------------------------------------------------------------ helpers

    private boolean wakeHit(Recognizer r, byte[] b, int n) {
        boolean fin = r.acceptWaveForm(b, n);
        String t = text(fin ? r.getResult() : r.getPartialResult());
        return t.contains("jarvis") || t.contains("جارویس") || t.contains("جاروس") || t.contains("ژارویس");
    }

    private static String text(String json) {
        try {
            JSONObject o = new JSONObject(json);
            String s = o.optString("text", o.optString("partial", ""));
            return s == null ? "" : s.trim();
        } catch (Exception e) { return ""; }
    }

    private static void resetAll(Recognizer... rs) {
        for (Recognizer r : rs) { try { r.reset(); } catch (Exception ignored) { } }
    }

    private void beep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            Thread.sleep(220);
            tg.release();
        } catch (Exception ignored) { }
    }

    private void speak(Commands.Reply r) throws InterruptedException {
        if (!ttsReady || tts == null) return;
        Locale loc = r.lang.equals("fa") ? new Locale("fa") : Locale.US;
        int a = tts.isLanguageAvailable(loc);
        if (a < TextToSpeech.LANG_AVAILABLE) {
            if (r.lang.equals("fa"))
                Bus.log("(صدای فارسی روی گوشی نصب نیست؛ جواب فقط نوشته شد)");
            return;
        }
        tts.setLanguage(loc);
        final CountDownLatch latch = new CountDownLatch(1);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { latch.countDown(); }
            @Override public void onError(String id) { latch.countDown(); }
        });
        tts.speak(r.text, TextToSpeech.QUEUE_FLUSH, new Bundle(), "j" + System.nanoTime());
        latch.await(15, TimeUnit.SECONDS);
    }

    private void copyModelIfNeeded(String assetDir, File target) throws Exception {
        File done = new File(target, ".done");
        if (done.exists()) return;
        String[] probe = getAssets().list(assetDir);
        if (probe == null || probe.length == 0)
            throw new FileNotFoundException("مدل «" + assetDir + "» داخل برنامه نیست");
        deleteRec(target);
        target.mkdirs();
        copyAssets(assetDir, target);
        if (!done.createNewFile()) throw new IllegalStateException("نوشتن در حافظه ممکن نشد");
    }

    private void copyAssets(String path, File dst) throws Exception {
        String[] list = getAssets().list(path);
        if (list != null && list.length > 0) {
            dst.mkdirs();
            for (String s : list) copyAssets(path + "/" + s, new File(dst, s));
            return;
        }
        try (InputStream in = getAssets().open(path); OutputStream out = new FileOutputStream(dst)) {
            byte[] b = new byte[65536];
            int k;
            while ((k = in.read(b)) > 0) out.write(b, 0, k);
        } catch (FileNotFoundException e) {
            dst.mkdirs(); // empty directory
        }
    }

    private static void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRec(k);
        }
        f.delete();
    }
}
