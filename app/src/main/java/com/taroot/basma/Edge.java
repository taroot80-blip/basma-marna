package com.taroot.basma;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import org.json.JSONObject;

/**
 * نتوء الشاشة: لسان صغير بارز على حافة الشاشة اليمنى ما دام «بصمتي» فعّالًا ذلك اليوم
 * في كل الأوقات والتطبيق مغلق. يعرض البصمة القادمة ووقتها.
 * ضغطة تفتح التطبيق، والسحب يحرّكه صعودًا ونزولًا، والضغط الطويل يخفيه بقية اليوم.
 * يختفي إذا أطفأه المستخدم من «اللوائح»، أو فُتح التطبيق.
 */
final class Edge {
    private Edge() { }

    private static TabView view;
    private static boolean appVisible, testing;
    static final String ACT_SHOW = "com.taroot.basma.EDGE_SHOW";

    /** زر «أظهر النتوء» في إشعار النتوء: يعيده بعد إخفائه بالضغط الطويل. */
    static android.app.PendingIntent showIntent(Context c) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACT_SHOW);
        return android.app.PendingIntent.getBroadcast(c, 95, i,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
    }
    static String lastErr = "";

    /** «always» دائم الظهور، أو «duty» في وقت التفعيل فقط (6:00 ص – 3:00 م في أيام الدوام، أو دائمًا مع نظام الاحتساب). */
    static String mode(Context c) { return Store.cfg(c).optString("edgeMode", "always"); }

    static boolean inWindow(Context c) {
        if (!"duty".equals(mode(c))) return true;
        if (Scheduler.test(c)) return true;
        double m = Store.minOf(System.currentTimeMillis());
        return Store.workday(0) && m >= Scheduler.DAY_FROM && m < Scheduler.DAY_TO;
    }

    static boolean shown() { return view != null; }

    /** يُظهر النتوء الآن 10 ثوانٍ للتجربة، ولو كان التطبيق مفتوحًا. */
    static void test(Context c) {
        Context app = c.getApplicationContext();
        if (!canDraw(app)) { lastErr = "لم يُمنح إذن الظهور فوق التطبيقات"; return; }
        testing = true;
        show(app);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> { testing = false; sync(app); }, 10_000);
    }

    static boolean enabled(Context c) { return Store.cfg(c).optBoolean("edgeOn", true); }

    static boolean canDraw(Context c) { return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c); }

    /** النتوء مسموح: مفعّل ومعه إذن الظهور فوق التطبيقات. */
    static boolean allowed(Context c) { return enabled(c) && canDraw(c) && !Trial.over(); }

    /** يشغّل خدمة النتوء أو يوقفها بحسب الإعداد. */
    static void start(Context c) {
        Context app = c.getApplicationContext();
        if (allowed(app)) {
            try { app.startForegroundService(new Intent(app, EdgeService.class)); } catch (Exception e) { lastErr = "تعذّر بدء الخدمة: " + e; }
        } else {
            try { app.stopService(new Intent(app, EdgeService.class)); } catch (Exception ignored) { }
            hide(app);
        }
    }

    static void setAppVisible(Context c, boolean v) {
        appVisible = v;
        sync(c);
    }

    /** يُظهر النتوء أو يخفيه بحسب الحال الآن. */
    static void sync(Context c) {
        Context app = c.getApplicationContext();
        boolean hiddenToday = Store.today().equals(Store.prefs(app).getString("edgeHide", ""));
        boolean want = testing || (!appVisible && allowed(app) && !hiddenToday && inWindow(app));
        if (want) show(app); else hide(app);
    }

    static void refresh() {
        if (view != null) view.invalidate();
    }

    @SuppressLint("ClickableViewAccessibility")
    private static void show(Context c) {
        if (view != null) { view.invalidate(); return; }
        WindowManager wm = c.getSystemService(WindowManager.class);
        float d = c.getResources().getDisplayMetrics().density;
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                (int) (46 * d), (int) (92 * d),
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.END | Gravity.TOP;
        lp.x = 0;
        lp.y = Store.prefs(c).getInt("edgeY", (int) (c.getResources().getDisplayMetrics().heightPixels * 0.38f));
        final TabView v = new TabView(c);
        v.setOnTouchListener(new View.OnTouchListener() {
            float downY; int startY; long downT; boolean moved;
            final Runnable longPress = () -> {
                Store.prefs(c).edit().putString("edgeHide", Store.today()).apply();
                Toast.makeText(c, "أُخفي النتوء بقية اليوم. لإعادته: اسحب شريط الإشعارات واضغط «أظهر النتوء»", Toast.LENGTH_LONG).show();
                hide(c);
            };
            @Override
            public boolean onTouch(View vv, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY(); startY = lp.y; downT = System.currentTimeMillis(); moved = false;
                        vv.postDelayed(longPress, 800);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = e.getRawY() - downY;
                        if (Math.abs(dy) > 12 * d) { moved = true; vv.removeCallbacks(longPress); }
                        if (moved) {
                            lp.y = Math.max(0, startY + (int) dy);
                            try { wm.updateViewLayout(vv, lp); } catch (Exception ignored) { }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        vv.removeCallbacks(longPress);
                        if (moved) Store.prefs(c).edit().putInt("edgeY", lp.y).apply();
                        else if (System.currentTimeMillis() - downT < 800) {
                            Intent i = new Intent(c, MainActivity.class)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                            try { c.startActivity(i); } catch (Exception ignored) { }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        vv.removeCallbacks(longPress);
                        return true;
                }
                return false;
            }
        });
        try {
            wm.addView(v, lp);
            view = v;
            lastErr = "";
        } catch (Exception e) {
            lastErr = String.valueOf(e.getMessage() != null ? e.getMessage() : e);
        }
    }

    static void hide(Context c) {
        if (view == null) return;
        try { c.getApplicationContext().getSystemService(WindowManager.class).removeViewImmediate(view); } catch (Exception ignored) { }
        view = null;
    }

    /** {العنوان، الوقت} للبصمة القادمة اليوم. */
    static String[] next(Context c) {
        JSONObject cfg = Store.cfg(c), d = Store.day(c, Store.today());
        double[] p = Scheduler.plan(cfg, d);
        if (p == null) return new String[] {"حضور", hm(cfg.optDouble("earliest", 430))};
        if (!d.has("pres") && !d.optBoolean("exempt") && p[0] > 0) return new String[] {"تواجد", hm(p[0])};
        if (!d.has("out")) return new String[] {"انصراف", hm(p[2])};
        return new String[] {"تمت", "✓"};
    }

    private static String hm(double min) {
        int m = (int) Math.floor(min), h = (m / 60) % 12;
        return (h == 0 ? 12 : h) + ":" + (m % 60 < 10 ? "0" : "") + (m % 60);
    }

    /** اللسان نفسه: نصف حبة بارزة من الحافة، ذهبية متدرجة، فيها بصمة والوقت. */
    private static final class TabView extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG),
                fp = new Paint(Paint.ANTI_ALIAS_FLAG), tx = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private final RectF r = new RectF();

        TabView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(1.5f * d);
            edge.setColor(0xCCFFF3D6);
            fp.setStyle(Paint.Style.STROKE);
            fp.setStrokeCap(Paint.Cap.ROUND);
            fp.setStrokeWidth(2f * d);
            fp.setColor(0xFF1D4ED8);
            tx.setColor(0xFF1A120B);
            tx.setTextAlign(Paint.Align.CENTER);
            tx.setTypeface(Typeface.DEFAULT_BOLD);
            setElevation(8 * d);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), rad = 18 * d;
            r.set(2 * d, 2 * d, w + rad, h - 2 * d);
            bg.setShader(new LinearGradient(0, 0, w, h, 0xFFFFD66B, 0xFFD99A17, Shader.TileMode.CLAMP));
            bg.setShadowLayer(6 * d, -2 * d, 2 * d, 0x66000000);
            cv.drawRoundRect(r, rad, rad, bg);
            cv.drawRoundRect(r, rad, rad, edge);
            // بصمة صغيرة: أقواس متحدة المركز
            float cx = w / 2 + 2 * d, cy = 30 * d;
            for (int i = 1; i <= 4; i++) {
                float rr = i * 3.6f * d;
                cv.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, 200 - i * 4, 140 + i * 8, false, fp);
            }
            String[] n = next(getContext());
            tx.setTextSize(10.5f * d);
            cv.drawText(n[0], cx, 58 * d, tx);
            tx.setTextSize(12f * d);
            cv.drawText(n[1], cx, 74 * d, tx);
        }
    }
}
