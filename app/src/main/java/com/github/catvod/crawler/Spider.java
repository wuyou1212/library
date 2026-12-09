package com.github.catvod.crawler;

import android.content.Context;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.Dns;
import okhttp3.OkHttpClient;

/**
 * 标准 TVBox / CatVod Spider 宿主基类（二进制签名严格对齐 FongMi / OK影视 运行时）。
 */
public abstract class Spider {

    public String siteKey;

    private static volatile OkHttpClient sharedClient;
    private static volatile Dns sharedDns = Dns.SYSTEM;

    public static void setSharedClient(OkHttpClient client) {
        sharedClient = client;
    }

    public static void setSharedDns(Dns dns) {
        sharedDns = dns != null ? dns : Dns.SYSTEM;
    }

    public static OkHttpClient client() {
        OkHttpClient c = sharedClient;
        if (c == null) {
            synchronized (Spider.class) {
                c = sharedClient;
                if (c == null) {
                    // 严格不设全局 callTimeout，防止网盘 4K 代理拉流或扫码轮询长连接在 18 秒后被强行掐断
                    c = new OkHttpClient.Builder()
                        .dns(safeDns())
                        .connectTimeout(15, TimeUnit.SECONDS)
                        .readTimeout(30, TimeUnit.SECONDS)
                        .writeTimeout(30, TimeUnit.SECONDS)
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .build();
                    sharedClient = c;
                }
            }
        }
        return c;
    }

    public static Dns safeDns() {
        Dns d = sharedDns;
        return d != null ? d : Dns.SYSTEM;
    }

    public void init(Context context) throws Exception {
    }

    public void init(Context context, String extend) throws Exception {
        init(context);
    }

    public String homeContent(boolean filter) throws Exception {
        return "";
    }

    public String homeVideoContent() throws Exception {
        return "";
    }

    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        return "";
    }

    public String detailContent(List<String> ids) throws Exception {
        return "";
    }

    public String searchContent(String key, boolean quick) throws Exception {
        return "";
    }

    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return searchContent(key, quick);
    }

    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return "";
    }

    public String liveContent(String url) throws Exception {
        return "";
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        return null;
    }

    public String action(String action) throws Exception {
        return null;
    }

    public boolean isVideoFormat(String url) throws Exception {
        return false;
    }

    public boolean manualVideoCheck() throws Exception {
        return false;
    }

    public void destroy() {
    }
}
