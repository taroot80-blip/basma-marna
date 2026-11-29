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
        boolean inSession = moe || (now - lastMoeTs < 8000);
        if (!inSession) return;
        if (!isPrompt(e)) return;
        if (now - lastPromptTs < SAME_PROMPT_MS) { lastPromptTs = now; return; }
        lastPromptTs = now;
        prompts++;
        // ٢) احتياط: إن لم تظهر نافذة النجاح، تُعتمد البصمة الثانية أو الثالثة.
        if (prompts >= 2 && now - lastOkTs > 60000) record(this, now, prompts);
    }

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

    /** يضع وقت البصمة في خانتها: الحضور ثم التواجد ثم الانصراف. */
    private void record(Context c, long ms, int n) {
        String date = Store.today();
        JSONObject cfg = Store.cfg(c);
        JSONObject d = Store.day(c, date);
        double t = Store.minOf(ms);
        try {
            String key = recordedKey;
            if (key == null) {
                double[] p = Scheduler.plan(cfg, d);
                if (!d.has("in") && !d.has("bioIn")) key = "in";
                else if (p != null && !d.has("pres") && !d.optBoolean("exempt") && t >= p[0] - 15 && t <= p[1] + 90) key = "pres";
                else if (p != null && !d.has("out") && t >= p[0]) key = "out";
                else return;
            }
            String label;
            if ("in".equals(key)) {
                // الحضور تمرّره الواجهة بقواعدها (التأخير أو الاستئذان الصباحي) حين تُفتح.
                d.put("bioIn", t); d.put("lo", t); d.put("hi", t);
                label = "الحضور";
            } else {
                d.put(key, t);
                label = "pres".equals(key) ? "التواجد" : "الانصراف";
            }
            recordedKey = key;
            Store.putDay(c, date, d);
            Notifier.doneAlerts(c);
            Scheduler.schedule(c);
            Notifier.detect(c, "رُصدت بصمة " + label + " " + Store.fmt(t),
                    (n == 0 ? "من نافذة «تم تسجيل البصمة بنجاح» في تطبيق الوزارة. " : n >= 3 ? "اعتمدتُ آخر محاولة في تطبيق الوزارة. " : "من بصمة أخذ الصورة في تطبيق الوزارة. ")
                            + ("in".equals(key) ? "افتح «بصمتي» لاعتمادها." : "سُجّلت في «بصمتي»، ويمكنك تعديلها من التطبيق."),
                    null, null);
        } catch (JSONException ignored) { }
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
