package com.sujuan.archive

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 全局崩溃日志记录器：在发生意外未捕获异常时将堆栈落盘，便于在「我的 → 诊断日志」中查看与反馈。
 */
object CrashLogger {
  private const val FILE_NAME = "last_crash.txt"

  fun install(context: Context) {
    val appCtx = context.applicationContext
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      runCatching {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val pkgInfo = runCatching { appCtx.packageManager.getPackageInfo(appCtx.packageName, 0) }.getOrNull()
        val verName = pkgInfo?.versionName ?: "unknown"
        val verCode = if (pkgInfo != null) androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pkgInfo) else -1L
        val report = buildString {
          appendLine("Time: $time")
          appendLine("Version: $verName ($verCode)")
          appendLine("Thread: ${thread.name}")
          appendLine("Exception: ${throwable.javaClass.name}: ${throwable.message}")
          appendLine("---")
          append(sw.toString().take(8000))
        }
        File(appCtx.filesDir, FILE_NAME).writeText(report)
      }
      previous?.uncaughtException(thread, throwable)
    }
  }

  fun readLastCrash(context: Context): String? {
    val f = File(context.applicationContext.filesDir, FILE_NAME)
    if (!f.exists()) return null
    return runCatching { f.readText().takeIf { it.isNotBlank() } }.getOrNull()
  }

  fun clearLastCrash(context: Context) {
    runCatching { File(context.applicationContext.filesDir, FILE_NAME).delete() }
  }
}

/**
 * 应用入口：
 * - 统一配置内存受控的 Coil ImageLoader，防止多源搜索/换源快速滚动时图片解码引发 OOM。
 * - 安装 CrashLogger 异常记录器。
 */
class ArchiveApplication : Application(), ImageLoaderFactory {

  override fun onCreate() {
    super.onCreate()
    CrashLogger.install(this)
  }

  override fun newImageLoader(): ImageLoader {
    val imgDispatcher = Dispatcher().apply {
      maxRequests = 16
      maxRequestsPerHost = 4
    }
    val imgClient = OkHttpClient.Builder()
      .dispatcher(imgDispatcher)
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(12, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()

    return ImageLoader.Builder(this)
      .okHttpClient(imgClient)
      .memoryCache {
        MemoryCache.Builder(this)
          .maxSizePercent(0.16)
          .build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(File(cacheDir, "cover_disk_cache"))
          .maxSizeBytes(96L * 1024L * 1024L)
          .build()
      }
      .allowHardware(false)
      .respectCacheHeaders(false)
      .crossfade(160)
      .build()
  }
}
