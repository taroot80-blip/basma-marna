package com.taroot.basma;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** خدمة نتوء الشاشة: تُبقي اللسان بارزًا في كل الأوقات ما دام مفعّلًا، مستقلةً عن نطاق الدوام. */
public class EdgeService extends Service {
    static final int ID = 9;
    static boolean running;
    private Handler h;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!Edge.allowed(EdgeService.this)) { stopSelf(); return; }
            Edge.sync(EdgeService.this);
            Edge.refresh();
            h.postDelayed(this, 30_000);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notifier.channels(this);
        Notification n = new Notification.Builder(this, Notifier.CH_WATCH)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(0xFFF2B632)
                .setContentTitle("نتوء «بصمتي» على حافة الشاشة")
                .setContentText("إن أخفيته بالضغط الطويل فاضغط «أظهر النتوء» هنا")
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(Notifier.openApp(this))
                .addAction(Notifier.act(this, "أظهر النتوء", Edge.showIntent(this)))
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, n);
        } catch (Exception e) { Edge.lastErr = "تعذّر تشغيل خدمة النتوء: " + e; stopSelf(); return START_NOT_STICKY; }
        running = true;
        if (h == null) { h = new Handler(Looper.getMainLooper()); h.post(tick); }
        else Edge.sync(this);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (h != null) h.removeCallbacksAndMessages(null);
        Edge.hide(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
