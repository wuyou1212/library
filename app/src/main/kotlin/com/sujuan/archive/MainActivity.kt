package com.sujuan.archive

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import java.io.File
import java.lang.ref.WeakReference
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.sujuan.archive.ui.ArchiveApp
import com.sujuan.archive.ui.state.ArchiveViewModel

class MainActivity : ComponentActivity() {

  companion object {
    @Volatile
    private var activeActivityRef: WeakReference<MainActivity>? = null

    fun currentActivity(): Activity? = activeActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    /**
     * 检查是否具备 TVBox / 影视仓网盘插件读写 `/sdcard/TVBox/` 持久化 Cookie 所需的外部存储权限。
     * - 首先检查 `WRITE_EXTERNAL_STORAGE` / `READ_EXTERNAL_STORAGE`；
     * - 在 Android 11+ (API 30+) 上同时检测 `Environment.isExternalStorageManager()` 或实测目录可写性（兼容 targetSdk=28 legacy 存储）。
     */
    fun hasTvBoxStorageAccess(context: Context): Boolean {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
        return true
      }
      val writeGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
      ) == PackageManager.PERMISSION_GRANTED
      val readGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_EXTERNAL_STORAGE,
      ) == PackageManager.PERMISSION_GRANTED
      if (!writeGranted || !readGranted) return false
      return canWriteTvBoxDir()
    }

    private fun canWriteTvBoxDir(): Boolean = runCatching {
      @Suppress("DEPRECATION")
      val root = Environment.getExternalStorageDirectory() ?: return false
      val dir = File(root, "TVBox")
      if (!dir.exists() && !dir.mkdirs()) return false
      val probe = File(dir, ".sujuan_write_probe")
      probe.writeText("ok")
      val ok = probe.exists()
      probe.delete()
      ok
    }.getOrDefault(false)

    fun requestStoragePermissionIfNeeded() {
      val act = activeActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: return
      if (!hasTvBoxStorageAccess(act)) {
        act.runOnUiThread { act.requestTvBoxStorageAccess() }
      }
    }
  }

  private val viewModel: ArchiveViewModel by viewModels()

  private val requestStoragePermissionsLauncher =
    registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
      val writeOk = results[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
      val granted = hasTvBoxStorageAccess(this)
      viewModel.refreshStoragePermissionState(granted)
      // Android 11+ 部分定制 ROM 即使授予了 WRITE_EXTERNAL_STORAGE 仍阻止写入 /sdcard/TVBox，顺势引导打开所有文件访问权限
      if (!granted && writeOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
        openAllFilesAccessSettings()
      }
    }

  private val pickLocalBookLauncher =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.importLocalBookUri(uri)
      }
    }

  private val pickSourceJsonLauncher =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.importSourcesFromFileUri(uri)
      }
    }

  private val pickVideoSourceFileLauncher =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.importVideoSourceFromFileUri(uri)
      }
    }

  private val pickLocalVideoLauncher =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.importLocalVideoUri(uri)
      }
    }

  fun requestTvBoxStorageAccess() {
    if (hasTvBoxStorageAccess(this)) {
      viewModel.refreshStoragePermissionState(true)
      return
    }
    val writeGranted = ContextCompat.checkSelfPermission(
      this,
      Manifest.permission.WRITE_EXTERNAL_STORAGE,
    ) == PackageManager.PERMISSION_GRANTED
    val readGranted = ContextCompat.checkSelfPermission(
      this,
      Manifest.permission.READ_EXTERNAL_STORAGE,
    ) == PackageManager.PERMISSION_GRANTED

    if (!writeGranted || !readGranted) {
      requestStoragePermissionsLauncher.launch(
        arrayOf(
          Manifest.permission.READ_EXTERNAL_STORAGE,
          Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ),
      )
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
      openAllFilesAccessSettings()
    }
  }

  private fun openAllFilesAccessSettings() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    runCatching {
      val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
        data = Uri.parse("package:$packageName")
      }
      startActivity(intent)
    }.onFailure {
      runCatching {
        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
      }
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    activeActivityRef = WeakReference(this)
    viewModel.refreshStoragePermissionState(hasTvBoxStorageAccess(this))
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
    )

    setContent {
      var darkMode by remember { mutableStateOf(false) }

      LaunchedEffect(darkMode) {
        if (darkMode) {
          enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
          )
        } else {
          enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
          )
        }
      }

      ArchiveApp(
        viewModel = viewModel,
        onPickLocalBookFile = {
          pickLocalBookLauncher.launch(
            arrayOf(
              "text/plain",
              "application/epub+zip",
              "application/zip",
              "application/x-cbz",
              "application/octet-stream",
              "*/*",
            ),
          )
        },
        onPickSourceJsonFile = {
          pickSourceJsonLauncher.launch(
            arrayOf(
              "application/json",
              "text/plain",
              "*/*",
            ),
          )
        },
        onPickVideoSourceFile = {
          pickVideoSourceFileLauncher.launch(
            arrayOf(
              "application/json",
              "text/javascript",
              "application/javascript",
              "audio/x-mpegurl",
              "application/vnd.apple.mpegurl",
              "text/plain",
              "*/*",
            ),
          )
        },
        onPickLocalVideoFile = {
          pickLocalVideoLauncher.launch(
            arrayOf(
              "video/*",
              "video/mp4",
              "video/x-matroska",
              "video/webm",
              "*/*",
            ),
          )
        },
        onRequestStoragePermission = { requestTvBoxStorageAccess() },
        onDarkThemeChanged = { darkMode = it },
      )
    }
  }

  override fun onResume() {
    super.onResume()
    activeActivityRef = WeakReference(this)
    val granted = hasTvBoxStorageAccess(this)
    viewModel.refreshStoragePermissionState(granted)
    viewModel.onAppResumed()
  }

  override fun onDestroy() {
    if (activeActivityRef?.get() === this) {
      activeActivityRef = null
    }
    super.onDestroy()
  }
}
