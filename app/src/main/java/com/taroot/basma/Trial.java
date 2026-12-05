package com.taroot.basma;

/** النسخة التجريبية: تعمل حتى الخميس 10/12/2026 الساعة 3:00 م بتوقيت الكويت، ثم تتوقف. */
final class Trial {
    private Trial() { }
    /** 2026-12-10T15:00:00+03:00 */
    static final long END = 1796904000000L;
    static boolean over() { return System.currentTimeMillis() >= END; }
}
