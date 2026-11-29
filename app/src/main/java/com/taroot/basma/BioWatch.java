package com.taroot.basma;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * استشعار بصمة تطبيق الوزارة: يراقب ظهور نافذة البصمة أثناء جلسة تطبيق الوزارة فقط.
 * النافذة الأولى بصمة فتح التطبيق فتُتجاهل، والثانية بصمة أخذ الصورة فيُسجَّل وقتها،
 * فإن ظهرت ثالثة (إعادة المحاولة) حلّ وقتها محلّ الثانية.
 * لا يقرأ إلا شاشة تطبيق الوزارة ونافذة البصمة، ولا يرسل شيئًا خارج الهاتف.
 */
public class BioWatch extends AccessibilityService {
    static final String MOE = "com.moe.moemobileapp";
    private static final String[] KEYS = {
            "بصمة", "البصمة", "الإصبع", "اصبع", "المقاييس الحيوية", "التحقق من الهوية", "تحقق من هويتك",
            "fingerprint", "biometric", "touch the sensor", "verify it's you", "verify your identity", "face"
    };
    private static final long SAME_PROMPT_MS = 4000;   // أحداث النافذة نفسها متتابعة
    private static final long SESSION_GAP_MS = 25000;  // الخروج من تطبيق الوزارة أطول من هذا ينهي الجلسة

    /** نافذة نجاح تطبيق الوزارة: «تم تسجيل البصمة بنجاح» — هي المرجع الأول لوقت البصمة. */
    private static final String[] OK_KEYS = {"تم تسجيل البصمة", "تم تسجيل بصمة", "تم التسجيل بنجاح", "سجيل البصمة بنجاح"};
    private long lastOkTs = 0;
    private long lastMoeTs = 0, lastPromptTs = 0;
    private int prompts = 0;
    private String recordedKey = null;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) return;
        CharSequence pk = e.getPackageName();
        String pkg = pk == null ? "" : pk.toString();
        long now = System.currentTimeMillis();
        boolean moe = MOE.equals(pkg);
        // ضغطة زر «حضور» أو «تواجد» أو «إنصراف» في شاشة «بصمة الموظف».
        if (moe && e.getEventType() == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            String k = kindOf(e);
            if (k != null) { pendingKind = k; pendingTs = now; }
            return;
        }
        if (moe) {
            if (now - lastMoeTs > SESSION_GAP_MS && now - lastPromptTs > SESSION_GAP_MS) { prompts = 0; recordedKey = null; }
            lastMoeTs = now;
        }
        // نافذة البصمة تكون من تطبيق الوزارة نفسه أو من واجهة النظام فوقه.
        // ١) نافذة النجاح في تطبيق الوزارة: يُسجَّل وقتها مباشرة.
        if (moe && now - lastOkTs > 20000 && isSuccess(e)) {
            lastOkTs = now;
            record(this, now, 0);
            return;
        }
    }

    /** نوع البصمة من نص الزر المضغوط في تطبيق الوزارة. */
    private static String kindOf(AccessibilityEvent e) {
        StringBuilder sb = new StringBuilder();
        for (CharSequence s : e.getText()) if (s != null) sb.append(s).append(' ');
        if (e.getContentDescription() != null) sb.append(e.getContentDescription());
        AccessibilityNodeInfo n = e.getSource();
        if (n != null) {
            if (n.getText() != null) sb.append(' ').append(n.getText());
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo ch = n.getChild(i);
                if (ch != null && ch.getText() != null) sb.append(' ').append(ch.getText());
            }
        }
        String s = sb.toString();
        if (s.contains("تنبيه")) return null;               // قائمة «تنبيه تواجد» ليست زر بصمة
        if (s.contains("حضور") || s.contains("دخول")) return "in";
        if (s.contains("تواجد")) return "pres";
        if (s.contains("انصراف") || s.contains("إنصراف") || s.contains("خروج")) return "out";
        return null;
    }

    /** نوع البصمة الذي اختاره الموظف من زر الوزارة في بطاقة «بصمتي». */
    static volatile String appKind = null;
    static volatile long appKindTs = 0;
    private String pendingKind = null;
    private long pendingTs = 0;

    private boolean isSuccess(AccessibilityEvent e) {
        StringBuilder sb = new StringBuilder();
        for (CharSequence s : e.getText()) if (s != null) sb.append(s).append(' ');
        if (e.getContentDescription() != null) sb.append(e.getContentDescription());
        String s = sb.toString();
        for (String k : OK_KEYS) if (s.contains(k)) return true;
        AccessibilityNodeInfo root = e.getSource();
        if (root == null) root = getRootInActiveWindow();
        if (root != null) {
            String txt = collect(root, 0, new StringBuilder()).toString();
            for (String k : OK_KEYS) if (txt.contains(k)) return true;
        }
        return false;
    }

    private boolean isPrompt(AccessibilityEvent e) {
        int t = e.getEventType();
        if (t != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && t != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && t != AccessibilityEvent.TYPE_VIEW_FOCUSED) return false;
        StringBuilder sb = new StringBuilder();
        if (e.getClassName() != null) sb.append(e.getClassName()).append(' ');
        for (CharSequence s : e.getText()) if (s != null) sb.append(s).append(' ');
        if (e.getContentDescription() != null) sb.append(e.getContentDescription());
        String s = sb.toString().toLowerCase();
        if (s.contains("biometricprompt") || s.contains("biometric") || s.contains("fingerprint")) return true;
        for (String k : KEYS) if (s.contains(k.toLowerCase())) return true;
        if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            AccessibilityNodeInfo root = e.getSource();
            if (root != null) {
                String txt = collect(root, 0, new StringBuilder()).toString().toLowerCase();
                for (String k : KEYS) if (txt.contains(k.toLowerCase())) return true;
            }
        }
        return false;
    }

    private StringBuilder collect(AccessibilityNodeInfo n, int depth, StringBuilder sb) {
        if (n == null || depth > 6 || sb.length() > 600) return sb;
        if (n.getText() != null) sb.append(n.getText()).append(' ');
        if (n.getContentDescription() != null) sb.append(n.getContentDescription()).append(' ');
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), depth + 1, sb);
        return sb;
    }

    /** يضع وقت البصمة في خانتها: من زر تطبيق الوزارة، أو من زر بطاقة «بصمتي»، أو بحسب الوقت.
     *  وتُعتمد الأولى المقبولة في وقتها، فإن كانت السابقة في غير وقتها حلّت محلّها هذه إن كانت في وقتها. */
    private void record(Context c, long ms, int n) {
        String date = Store.today();
        JSONObject cfg = Store.cfg(c);
        JSONObject d = Store.day(c, date);
        double t = Store.minOf(ms);
        try {
            double[] p = Scheduler.plan(cfg, d);
            String key = null, how;
            // الوصلة التي دخل منها من «بصمتي» هي المرجع الأول، ثم زر تطبيق الوزارة، ثم الوقت.
            if (appKind != null && ms - appKindTs < 15 * 60000L) { key = appKind; how = "من وصلة «" + label(key) + "» في «بصمتي»"; }
            else if (pendingKind != null && ms - pendingTs < 10 * 60000L) { key = pendingKind; how = "من زر «" + label(key) + "» في تطبيق الوزارة"; }
            else {
                how = "بحسب وقتها";
                if (!d.has("in") && !d.has("bioIn")) key = "in";
                else if (p != null && !d.has("pres") && !d.optBoolean("exempt") && t >= p[0] - 15 && t <= p[1] + 90) key = "pres";
                else if (p != null && !d.has("out") && t >= p[0]) key = "out";
            }
            pendingKind = null;
            appKind = null;   // كل وصلة لبصمة واحدة؛ البصمة التالية تحتاج وصلتها
            if (key == null) return;
            boolean ok = valid(key, t, p);
            // الاستئذان البيني: انصراف قبل موعده = خروج، ثم حضور بعده = عودة.
            if ("out".equals(key) && !d.has("exitAt") && !d.has("out") && p != null && t < p[2] - 0.02
                    && t < cfg.optDouble("offEnd", cfg.optDouble("latestOut", 845))) {
                d.put("exitAt", t);
                Store.putDay(c, date, d); Notifier.doneAlerts(c); Scheduler.schedule(c);
                Notifier.detect(c, "خروج باستئذان بيني " + Store.fmt(t), "يُحتسب حتى عودتك، وإلا حتى نهاية الدوام. ابصم «حضور» حين تعود، ثم الانصراف النهائي.", null, null);
                return;
            }
            if ("in".equals(key) && (d.has("in") || d.has("bioIn")) && d.has("exitAt") && !d.has("backAt")) {
                d.put("backAt", t);
                Store.putDay(c, date, d); Notifier.doneAlerts(c); Scheduler.schedule(c);
                Notifier.detect(c, "عودة من الاستئذان البيني " + Store.fmt(t), "لا تنسَ الانصراف النهائي، وإلا امتد الاستئذان إلى نهاية الدوام.", null, null);
                return;
            }
            if ("in".equals(key)) {
                if (d.has("in") || d.has("bioIn")) return;   // الحضور: الأولى المقبولة هي المعتمدة
                d.put("bioIn", t); d.put("lo", t); d.put("hi", t);
            } else {
                if (d.has(key) && (valid(key, d.getDouble(key), p) || !ok)) return;
                d.put(key, t);
            }
            Store.putDay(c, date, d);
            Notifier.doneAlerts(c);
            Scheduler.schedule(c);
            Notifier.detect(c, "رُصدت بصمة " + label(key) + " " + Store.fmt(t),
                    "من نافذة «تم تسجيل البصمة بنجاح»، " + how + "."
                            + (ok ? "" : " تنبيه: جاءت في غير وقتها، وتُعتمد التالية إن كانت في وقتها.")
                            + ("in".equals(key) ? " افتح «بصمتي» لاعتمادها." : ""),
                    null, null);
        } catch (JSONException ignored) { }
    }

    private static String label(String k) { return "in".equals(k) ? "الحضور" : "pres".equals(k) ? "التواجد" : "الانصراف"; }

    /** هل البصمة في وقتها؟ التواجد داخل نافذته، والانصراف بعد موعده. */
    private static boolean valid(String k, double t, double[] p) {
        if ("in".equals(k) || p == null) return true;
        if ("pres".equals(k)) return p[0] < 0 || (t >= p[0] - 0.02 && t <= p[1] + 0.02);
        return t >= p[2] - 0.02;
    }

    @Override public void onInterrupt() { }

    static boolean enabled(Context c) {
        String flat = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(flat)) return false;
        String me = new ComponentName(c, BioWatch.class).flattenToString();
        for (String s : flat.split(":")) if (s.equalsIgnoreCase(me)) return true;
        return false;
    }
}
