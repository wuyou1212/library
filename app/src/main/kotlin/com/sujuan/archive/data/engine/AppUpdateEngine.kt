package com.sujuan.archive.data.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class AppReleaseInfo(
  val versionName: String,
  val versionCode: Int,
  val downloadUrl: String,
  val sizeBytes: Long,
  val releaseNotes: String,
  val updatedAt: String,
  val hasUpdate: Boolean,
  val currentVersionName: String,
  val currentVersionCode: Int,
)

/**
 * Android 应用内自更新引擎：
 * - 对接 GitHub Releases (`wuyou1212/library`) 统一 `update_manifest.json` 与官方 Releases API；
 * - 内置 GitHub 官方 + 国内多条加速镜像自动回退，国内无代理也可快速查更与下载；
 * - 流式下载 APK 至 `cacheDir/updates/` 并通过 FileProvider 自动拉起系统覆盖安装。
 */
object AppUpdateEngine {
  const val GITHUB_REPO = "wuyou1212/library"
  const val RELEASE_PAGE_URL = "https://github.com/$GITHUB_REPO/releases/latest"

  private val manifestBaseUrl = "https://github.com/$GITHUB_REPO/releases/download/latest/update_manifest.json"
  private val rawManifestFallbackUrl = "https://raw.githubusercontent.com/$GITHUB_REPO/main/update_manifest.json"
  private val githubApiLatestUrl = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"

  private val mirrorPrefixes = listOf(
    "https://ghfast.top/",
    "https://gh-proxy.com/",
    "",
  )

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(7, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private val downloadClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  fun currentVersion(context: Context): Pair<String, Int> {
    return runCatching {
      val pm = context.packageManager
      val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, 0)
      }
      val name = info.versionName ?: "2.6.0"
      val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.longVersionCode.toInt()
      } else {
        @Suppress("DEPRECATION")
        info.versionCode
      }
      name to code
    }.getOrElse { "2.6.0" to 14 }
  }

  /**
   * 依次通过国内镜像与 GitHub 官方探测最新 Release 版本信息
   */
  suspend fun checkForUpdate(context: Context): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
    val (curName, curCode) = currentVersion(context)
    val candidates = buildList {
      mirrorPrefixes.forEach { prefix -> add(prefix + manifestBaseUrl) }
      mirrorPrefixes.forEach { prefix -> add(prefix + rawManifestFallbackUrl) }
      add(githubApiLatestUrl)
    }

    var lastError: Throwable? = null
    for (url in candidates) {
      val parsed = runCatching {
        val req = Request.Builder()
          .url(url)
          .header("User-Agent", "LibraryArchive-Android/$curName")
          .header("Accept", "application/json")
          .build()
        httpClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("HTTP ${resp.code}")
          val body = resp.body?.string().orEmpty().trim()
          if (!body.startsWith("{")) error("返回非 JSON")
          val root = Json.parseToJsonElement(body).jsonObject
          if (root.containsKey("android")) {
            parseManifestJson(root, curName, curCode)
          } else if (root.containsKey("assets")) {
            parseGithubReleaseApiJson(root, curName, curCode)
          } else {
            error("未包含版本字段")
          }
        }
      }
      if (parsed.isSuccess) return@withContext parsed
      lastError = parsed.exceptionOrNull()
    }
    Result.failure(lastError ?: IllegalStateException("暂时无法连接更新服务器，请检查网络后重试"))
  }

  internal fun parseManifestJson(root: JsonObject, curName: String, curCode: Int): AppReleaseInfo {
    val android = root["android"]?.jsonObject ?: error("缺少 android 字段")
    val remoteName = android["versionName"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: curName
    val remoteCode = android["versionCode"]?.jsonPrimitive?.intOrNull ?: curCode
    val downloadUrl = android["downloadUrl"]?.jsonPrimitive?.content?.trim().orEmpty()
    val size = android["sizeBytes"]?.jsonPrimitive?.longOrNull ?: 0L
    val notes = android["notes"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "性能优化与问题修复"
    val updatedAt = root["updatedAt"]?.jsonPrimitive?.content.orEmpty()
    val hasUpdate = remoteCode > curCode || compareSemver(remoteName, curName) > 0
    return AppReleaseInfo(
      versionName = remoteName,
      versionCode = remoteCode,
      downloadUrl = downloadUrl,
      sizeBytes = size,
      releaseNotes = notes,
      updatedAt = updatedAt,
      hasUpdate = hasUpdate && downloadUrl.startsWith("http"),
      currentVersionName = curName,
      currentVersionCode = curCode,
    )
  }

  internal fun parseGithubReleaseApiJson(root: JsonObject, curName: String, curCode: Int): AppReleaseInfo {
    val tag = root["tag_name"]?.jsonPrimitive?.content?.removePrefix("v")?.trim().orEmpty()
    val body = root["body"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "云端自动发布新版本"
    val updatedAt = root["published_at"]?.jsonPrimitive?.content.orEmpty()
    val assets = root["assets"]?.jsonArray
    var apkUrl = ""
    var apkSize = 0L
    var apkName = ""
    if (assets != null) {
      for (el in assets) {
        val a = el.jsonObject
        val n = a["name"]?.jsonPrimitive?.content.orEmpty()
        if (n.endsWith(".apk", ignoreCase = true)) {
          apkUrl = a["browser_download_url"]?.jsonPrimitive?.content.orEmpty()
          apkSize = a["size"]?.jsonPrimitive?.longOrNull ?: 0L
          apkName = n
          break
        }
      }
    }
    val extractedVer = Regex("""v?(\d+\.\d+\.\d+)""").find(apkName)?.groupValues?.getOrNull(1)
      ?: Regex("""(\d+\.\d+\.\d+)""").find(tag)?.groupValues?.getOrNull(1)
      ?: curName
    val hasUpdate = apkUrl.startsWith("http") && compareSemver(extractedVer, curName) > 0
    return AppReleaseInfo(
      versionName = extractedVer,
      versionCode = if (hasUpdate) curCode + 1 else curCode,
      downloadUrl = apkUrl,
      sizeBytes = apkSize,
      releaseNotes = body,
      updatedAt = updatedAt,
      hasUpdate = hasUpdate,
      currentVersionName = curName,
      currentVersionCode = curCode,
    )
  }

  /**
   * 自动尝试国内加速镜像与 GitHub 直连下载 APK，实时上报进度
   */
  suspend fun downloadApk(
    context: Context,
    rawDownloadUrl: String,
    onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
  ): Result<File> = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
    val targetFile = File(dir, "library-update.apk")
    val tempFile = File(dir, "library-update.apk.part")

    val urls = if (rawDownloadUrl.startsWith("https://github.com/")) {
      mirrorPrefixes.map { it + rawDownloadUrl }
    } else {
      listOf(rawDownloadUrl)
    }

    var lastErr: Throwable? = null
    for (url in urls) {
      val res = runCatching {
        if (tempFile.exists()) tempFile.delete()
        val req = Request.Builder()
          .url(url)
          .header("User-Agent", "LibraryArchive-Android-Updater")
          .build()
        downloadClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("下载失败 HTTP ${resp.code}")
          val body = resp.body ?: error("响应体为空")
          val total = body.contentLength()
          var downloaded = 0L
          body.byteStream().use { input ->
            FileOutputStream(tempFile).use { output ->
              val buffer = ByteArray(16 * 1024)
              var read: Int
              var lastEmit = 0L
              while (input.read(buffer).also { read = it } != -1) {
                output.write(buffer, 0, read)
                downloaded += read
                val now = System.currentTimeMillis()
                if (now - lastEmit >= 120L || (total > 0 && downloaded >= total)) {
                  lastEmit = now
                  onProgress(downloaded, total)
                }
              }
            }
          }
          if (downloaded < 512 * 1024) error("安装包体积异常（${downloaded}B），切换线路重试")
        }
        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
          tempFile.copyTo(targetFile, overwrite = true)
          tempFile.delete()
        }
        targetFile
      }
      if (res.isSuccess) return@withContext res
      lastErr = res.exceptionOrNull()
    }
    Result.failure(lastErr ?: IllegalStateException("安装包下载失败，请稍后重试"))
  }

  /**
   * 检查系统安装未知应用权限并拉起系统 APK 安装器；若尚未授权则引导进入系统授权页
   */
  fun launchApkInstaller(context: Context, apkFile: File): String? {
    if (!apkFile.exists()) return "安装包文件不存在，请重新下载"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
      val settingsIntent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
      ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      runCatching { context.startActivity(settingsIntent) }
      return "请先开启「允许安装未知来源应用」，开启后返回再点一次「立即安装」"
    }

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
    val installIntent = Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching {
      context.startActivity(installIntent)
      null
    }.getOrElse { "无法拉起系统安装器：${it.message}" }
  }

  fun compareSemver(a: String, b: String): Int {
    val pa = a.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
    val pb = b.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
    val len = maxOf(pa.size, pb.size)
    for (i in 0 until len) {
      val va = pa.getOrElse(i) { 0 }
      val vb = pb.getOrElse(i) { 0 }
      if (va != vb) return va.compareTo(vb)
    }
    return 0
  }
}
