package com.github.catvod.crawler;

import android.util.Log;

/**
 * 标准 TVBox SpiderDebug 日志桥接类。
 */
public class SpiderDebug {
    private static final String TAG = "TvBoxSpider";

    public static void log(Throwable th) {
        if (th != null) {
            Log.d(TAG, th.getMessage() != null ? th.getMessage() : th.toString());
        }
    }

    public static void log(String msg) {
        if (msg != null) {
            Log.d(TAG, msg);
        }
    }

    public static void log(String tag, String format, Object... args) {
        try {
            String text = (args != null && args.length > 0) ? String.format(format, args) : String.valueOf(format);
            Log.d(tag != null ? tag : TAG, text);
        } catch (Throwable ignored) {
        }
    }
}
