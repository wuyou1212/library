package com.sujuan.archive.ui.screens

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.util.Rational
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.model.VideoAspectMode
import com.sujuan.archive.data.model.VideoEpisode
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.model.VideoStreamCandidate
import com.sujuan.archive.ui.components.formatVideoDuration
import com.sujuan.archive.ui.state.VideoPlayerUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val TheaterBg = Color(0xFF0A0A09)
private val TheaterInk = Color(0xFFF5F4EF)
private val TheaterInkMuted = Color(0xFFA6A49B)
private val TheaterPillBg = Color(0xCC161614)
private val TheaterGlassDrawerBg = Color(0xE8131312)
private val TheaterBorder = Color(0x30F5F4EF)
private val TheaterAccent = Color(0xFFF5F4EF)
private val PlayerEaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

private enum class PlayerDrawerPanel(val label: String) {
  NONE(""),
  EPISODES("选集"),
  STREAMS("清晰度 / 节点"),
  SPEED("倍速播放"),
  SUBTITLES("字幕轨道"),
  SETTINGS("高级播控"),
}

private enum class DragGestureAxis { NONE, SEEK, BRIGHTNESS, VOLUME }

private enum class SleepTimerOption(val label: String, val minutes: Int) {
  OFF("关闭", 0),
  END_OF_EPISODE("播完本集", -1),
  MIN_15("15 分钟", 15),
  MIN_30("30 分钟", 30),
  MIN_60("60 分钟", 60),
}

private fun Context.findActivity(): Activity? {
  var c: Context? = this
  while (c is ContextWrapper) {
    if (c is Activity) return c
    c = c.baseContext
  }
  return null
}

private fun Context.readBatteryPercent(): Int? = runCatching {
  val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
  val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
  val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
  if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
}.getOrNull()

private fun inferSubtitleMime(url: String): String {
  val clean = url.substringBefore('?').lowercase()
  return when {
    clean.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
    clean.endsWith(".ass") || clean.endsWith(".ssa") -> MimeTypes.TEXT_SSA
    clean.endsWith(".ttml") || clean.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
    else -> MimeTypes.TEXT_VTT
  }
}

/**
 * 现代双态旗舰放映播放器（对标 Bilibili / 弹弹play / MX Player / IINA）：
 * - **竖屏追番模式**：顶部常驻 16:9 播放窗 + 下方无缝联动片名、追番、画中画、换线、选集网格（免退出播放器一键切集）
 * - **横屏沉浸暗房**：全屏无黑边系统栏自动隐藏 + 顶栏实时时间/电量/画质 + **右侧毛玻璃滑出抽屉**（不遮挡画面中心）
 * - **高级播控全家桶**：0.5×–3.0× 精细倍速、长按 2.0×/3.0× 脉冲快进、双侧连续双击累加 ±10s/±20s 波纹反馈、
 *   可视化亮度/音量滑条、跳过片头片尾自动连播、定时关闭、画面镜像翻转、单集循环、5 档画面比例、Android 原生画中画 PiP、外部播放器兜底
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
  state: VideoPlayerUiState,
  httpClient: OkHttpClient,
  defaultSpeed: Float,
  autoPlayNext: Boolean,
  skipIntroSec: Int = 0,
  skipOutroSec: Int = 0,
  onSelectEpisode: (Int) -> Unit,
  onSelectStream: (Int) -> Unit,
  onRetry: () -> Unit,
  onSpeedChanged: (Float) -> Unit,
  onToggleAutoPlayNext: () -> Unit,
  onSkipIntroChanged: (Int) -> Unit = {},
  onSkipOutroChanged: (Int) -> Unit = {},
  onToggleWatchlist: (VideoItem) -> Unit = {},
  onSearchAlternatives: (String) -> Unit = {},
  onSaveProgress: (item: VideoItem, epIndex: Int, epTitle: String, posMs: Long, durMs: Long, force: Boolean) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val activity = remember(context) { context.findActivity() }
  val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current

  val item = state.item ?: return
  val currentEp = state.episodes.getOrNull(state.currentEpisodeIndex)
  val currentStream: VideoStreamCandidate? = state.streams.getOrNull(state.currentStreamIndex)

  var isLandscape by remember { mutableStateOf(false) }
  var isLocked by remember { mutableStateOf(false) }
  var showControls by remember { mutableStateOf(true) }
  var aspectMode by remember { mutableStateOf(VideoAspectMode.FIT) }
  var playbackSpeed by remember { mutableFloatStateOf(defaultSpeed) }
  var longPressSpeed by remember { mutableFloatStateOf(2.0f) }
  var isLongPressBoost by remember { mutableStateOf(false) }
  var mirrorFlipped by remember { mutableStateOf(false) }
  var loopSingle by remember { mutableStateOf(false) }
  var sleepTimer by remember { mutableStateOf(SleepTimerOption.OFF) }
  var sleepRemainSec by remember { mutableIntStateOf(0) }
  var activeDrawer by remember { mutableStateOf(PlayerDrawerPanel.NONE) }
  var subtitlesEnabled by remember { mutableStateOf(true) }
  var selectedSubIndex by remember(currentStream?.url) { mutableIntStateOf(0) }
  var reverseEpisodeOrder by remember { mutableStateOf(false) }

  var isPlaying by remember { mutableStateOf(false) }
  var isBuffering by remember { mutableStateOf(false) }
  var positionMs by remember { mutableLongStateOf(state.resumePositionMs) }
  var bufferedMs by remember { mutableLongStateOf(0L) }
  var durationMs by remember { mutableLongStateOf(0L) }
  var playerError by remember(currentStream?.url, state.currentEpisodeIndex) { mutableStateOf<String?>(null) }

  // 实时时钟与电量（横屏全屏沉浸模式下最实用）
  var clockText by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
  var batteryPct by remember { mutableStateOf(context.readBatteryPercent()) }

  // 手势反馈与双侧快进波纹状态
  var hudBanner by remember { mutableStateOf<String?>(null) }
  var doubleTapSide by remember { mutableIntStateOf(0) } // -1 左快退, +1 右快进
  var doubleTapAccumSec by remember { mutableIntStateOf(0) }
  var doubleTapStamp by remember { mutableLongStateOf(0L) }
  var gestureAxis by remember { mutableStateOf(DragGestureAxis.NONE) }
  var dragStartPosMs by remember { mutableLongStateOf(0L) }
  var seekPreviewMs by remember { mutableLongStateOf(-1L) }
  var dragBrightness by remember { mutableFloatStateOf(0.5f) }
  var dragVolume by remember { mutableFloatStateOf(0.5f) }
  var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
  var isUserScrubbing by remember { mutableStateOf(false) }
  var scrubFraction by remember { mutableFloatStateOf(0f) }
  var introSkippedForEp by remember(state.currentEpisodeIndex) { mutableStateOf(false) }
  var outroTriggeredForEp by remember(state.currentEpisodeIndex) { mutableStateOf(false) }

  val exoPlayer = remember(context) {
    ExoPlayer.Builder(context).build().apply {
      playWhenReady = true
    }
  }

  // 返回键：先关抽屉 -> 再退横屏 -> 最后保存进度退出播放器
  BackHandler {
    when {
      activeDrawer != PlayerDrawerPanel.NONE -> activeDrawer = PlayerDrawerPanel.NONE
      isLandscape -> isLandscape = false
      else -> {
        val p = exoPlayer.currentPosition.coerceAtLeast(0L)
        val d = exoPlayer.duration.coerceAtLeast(0L)
        if (p > 1_000L) onSaveProgress(item, state.currentEpisodeIndex, currentEp?.name.orEmpty(), p, d, true)
        onBack()
      }
    }
  }

  // 系统栏与旋转恢复守卫
  DisposableEffect(activity) {
    val window = activity?.window
    val origBrightness = window?.attributes?.screenBrightness ?: -1f
    val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
    controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    onDispose {
      if (window != null) {
        val lp = window.attributes
        lp.screenBrightness = origBrightness
        window.attributes = lp
      }
      controller?.show(WindowInsetsCompat.Type.systemBars())
      activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
  }

  LaunchedEffect(isLandscape, showControls) {
    val window = activity?.window ?: return@LaunchedEffect
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    activity.requestedOrientation = if (isLandscape) {
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
      ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    if (isLandscape) {
      controller.hide(WindowInsetsCompat.Type.systemBars())
    } else {
      controller.show(WindowInsetsCompat.Type.systemBars())
    }
  }

  // 时钟与电量每 30 秒刷新
  LaunchedEffect(Unit) {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    while (true) {
      clockText = fmt.format(Date())
      batteryPct = context.readBatteryPercent()
      delay(30_000L)
    }
  }

  // 定时关闭倒计时
  LaunchedEffect(sleepTimer) {
    if (sleepTimer.minutes > 0) {
      sleepRemainSec = sleepTimer.minutes * 60
      while (sleepRemainSec > 0) {
        delay(1_000L)
        sleepRemainSec--
      }
      exoPlayer.pause()
      hudBanner = "定时关闭已生效 · 已暂停放映"
      sleepTimer = SleepTimerOption.OFF
    } else {
      sleepRemainSec = 0
    }
  }

  LaunchedEffect(loopSingle) {
    exoPlayer.repeatMode = if (loopSingle) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
  }

  // 播放器事件监听
  DisposableEffect(exoPlayer, state.currentEpisodeIndex, autoPlayNext, sleepTimer) {
    val listener = object : Player.Listener {
      override fun onIsPlayingChanged(playing: Boolean) {
        isPlaying = playing
      }

      override fun onPlaybackStateChanged(playbackState: Int) {
        isBuffering = playbackState == Player.STATE_BUFFERING
        if (playbackState == Player.STATE_READY) {
          durationMs = exoPlayer.duration.coerceAtLeast(0L)
          playerError = null
          // 自动跳过片头（仅对长片生效且从片头附近起播时）
          if (skipIntroSec > 0 && !introSkippedForEp && durationMs > (skipIntroSec + 60) * 1000L && exoPlayer.currentPosition < skipIntroSec * 1000L) {
            introSkippedForEp = true
            exoPlayer.seekTo(skipIntroSec * 1000L)
            hudBanner = "已自动跳过片头 ${skipIntroSec}s"
          }
        } else if (playbackState == Player.STATE_ENDED) {
          onSaveProgress(item, state.currentEpisodeIndex, currentEp?.name.orEmpty(), durationMs, durationMs, true)
          if (sleepTimer == SleepTimerOption.END_OF_EPISODE) {
            sleepTimer = SleepTimerOption.OFF
            hudBanner = "本集播完 · 定时关闭生效"
            showControls = true
          } else if (autoPlayNext && state.currentEpisodeIndex + 1 < state.episodes.size) {
            onSelectEpisode(state.currentEpisodeIndex + 1)
          } else {
            showControls = true
          }
        }
      }

      override fun onPlayerError(error: PlaybackException) {
        isBuffering = false
        playerError = "播放异常 (${error.errorCodeName})：${error.message?.take(72) ?: "可切换线路或外部播放器"}"
        showControls = true
      }
    }
    exoPlayer.addListener(listener)
    onDispose { exoPlayer.removeListener(listener) }
  }

  DisposableEffect(exoPlayer) {
    onDispose {
      val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
      val curDur = exoPlayer.duration.coerceAtLeast(0L)
      if (curPos > 1_000L) {
        onSaveProgress(item, state.currentEpisodeIndex, currentEp?.name.orEmpty(), curPos, curDur, true)
      }
      exoPlayer.release()
    }
  }

  // 加载流 + 防盗链请求头 + 外挂字幕
  LaunchedEffect(currentStream?.url, currentStream?.headers, subtitlesEnabled, selectedSubIndex) {
    val stream = currentStream ?: return@LaunchedEffect
    playerError = null
    isBuffering = true
    val safeHeaders = LinkedHashMap<String, String>()
    stream.headers.forEach { (k, v) ->
      val sv = if (k.equals("Referer", true)) BookSourceEngine.sanitizeReferer(v)
      else BookSourceEngine.sanitizeHeaderValue(v)
      if (sv != null) safeHeaders[k] = sv
    }
    val ua = safeHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
      ?: BookSourceEngine.DEFAULT_USER_AGENT
    val okFactory = OkHttpDataSource.Factory(httpClient)
      .setUserAgent(ua)
      .setDefaultRequestProperties(safeHeaders)
    val dataSourceFactory = DefaultDataSource.Factory(context, okFactory)
    val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

    val itemBuilder = MediaItem.Builder().setUri(Uri.parse(stream.url))
    val cleanUrlLower = stream.url.substringBefore('?').lowercase()
    when {
      cleanUrlLower.endsWith(".m3u8") || stream.url.contains("m3u8", true) ->
        itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
      cleanUrlLower.endsWith(".mpd") ->
        itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
    }
    if (subtitlesEnabled && stream.subtitles.isNotEmpty()) {
      val ordered = stream.subtitles.mapIndexed { idx, sub ->
        MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.file))
          .setMimeType(inferSubtitleMime(sub.file))
          .setLabel(sub.label)
          .setLanguage(sub.lang.ifBlank { "und" })
          .setSelectionFlags(if (idx == selectedSubIndex) C.SELECTION_FLAG_DEFAULT else 0)
          .build()
      }
      itemBuilder.setSubtitleConfigurations(ordered)
    }

    val mediaSource = mediaSourceFactory.createMediaSource(itemBuilder.build())
    val resumeAt = if (exoPlayer.currentPosition > 2_000L && state.streams.size > 1) {
      exoPlayer.currentPosition
    } else state.resumePositionMs

    exoPlayer.setMediaSource(mediaSource)
    exoPlayer.prepare()
    if (resumeAt > 2_000L) exoPlayer.seekTo(resumeAt)
    exoPlayer.setPlaybackSpeed(if (isLongPressBoost) longPressSpeed else playbackSpeed)
    exoPlayer.playWhenReady = true
  }

  LaunchedEffect(playbackSpeed, isLongPressBoost, longPressSpeed) {
    exoPlayer.setPlaybackSpeed(if (isLongPressBoost) longPressSpeed else playbackSpeed)
  }

  // 轮询进度 + 自动跳过片尾 + 断点落盘
  LaunchedEffect(exoPlayer, state.currentEpisodeIndex, skipOutroSec, autoPlayNext) {
    while (true) {
      val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
      val dur = exoPlayer.duration.coerceAtLeast(0L)
      val buf = exoPlayer.bufferedPosition.coerceAtLeast(0L)
      if (!isUserScrubbing) {
        positionMs = cur
        durationMs = dur
        bufferedMs = buf
      }
      if (exoPlayer.isPlaying && cur > 2_000L) {
        onSaveProgress(item, state.currentEpisodeIndex, currentEp?.name.orEmpty(), cur, dur, false)
        // 自动跳过片尾直达下一集
        if (skipOutroSec > 0 && autoPlayNext && !outroTriggeredForEp &&
          state.currentEpisodeIndex + 1 < state.episodes.size &&
          dur > (skipOutroSec + 90) * 1000L &&
          dur - cur <= skipOutroSec * 1000L
        ) {
          outroTriggeredForEp = true
          hudBanner = "跳过片尾 · 自动连播下一集"
          onSelectEpisode(state.currentEpisodeIndex + 1)
        }
      }
      delay(450L)
    }
  }

  // 播放时 4.2 秒自动隐藏控栏
  LaunchedEffect(showControls, isPlaying, activeDrawer, isUserScrubbing) {
    if (showControls && isPlaying && activeDrawer == PlayerDrawerPanel.NONE && !isUserScrubbing) {
      delay(4_200L)
      showControls = false
    }
  }

  LaunchedEffect(hudBanner) {
    if (hudBanner != null) {
      delay(1_400L)
      hudBanner = null
    }
  }

  LaunchedEffect(doubleTapStamp) {
    if (doubleTapSide != 0) {
      delay(750L)
      doubleTapSide = 0
      doubleTapAccumSec = 0
    }
  }

  fun enterPip() {
    if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      runCatching {
        val params = PictureInPictureParams.Builder()
          .setAspectRatio(Rational(16, 9))
          .build()
        activity.enterPictureInPictureMode(params)
      }.onFailure {
        hudBanner = "当前设备不支持画中画模式"
      }
    } else {
      hudBanner = "当前系统不支持画中画"
    }
  }

  val combinedError = state.error ?: playerError
  val themeColors = ArchiveTheme.colors

  // 统一视频视窗组件（竖屏顶部 16:9 / 横屏全屏无缝复用同一 PlayerView，不中断播放）
  val viewportModifier = if (isLandscape) {
    Modifier.fillMaxSize()
  } else {
    Modifier
      .fillMaxWidth()
      .background(TheaterBg)
      .statusBarsPadding()
      .aspectRatio(16f / 9f)
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(if (isLandscape) TheaterBg else themeColors.background),
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // ===== 1. 影院视窗区 =====
      Box(
        modifier = viewportModifier
          .background(TheaterBg)
          .onSizeChanged { boxSize = it },
      ) {
        // 原生 Media3 PlayerView（支持镜像翻转与 5 档比例模式）
        Box(
          modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { scaleX = if (mirrorFlipped) -1f else 1f },
          contentAlignment = Alignment.Center,
        ) {
          val playerBoxModifier = when (aspectMode) {
            VideoAspectMode.RATIO_4_3 -> Modifier.fillMaxHeight().aspectRatio(4f / 3f)
            VideoAspectMode.ZOOM_16_9 -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            else -> Modifier.fillMaxSize()
          }
          AndroidView(
            factory = { ctx ->
              PlayerView(ctx).apply {
                useController = false
                keepScreenOn = true
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                layoutParams = ViewGroup.LayoutParams(
                  ViewGroup.LayoutParams.MATCH_PARENT,
                  ViewGroup.LayoutParams.MATCH_PARENT,
                )
                player = exoPlayer
              }
            },
            update = { view ->
              view.player = exoPlayer
              view.resizeMode = when (aspectMode) {
                VideoAspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                VideoAspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                VideoAspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                VideoAspectMode.ZOOM_16_9 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                VideoAspectMode.RATIO_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
              }
            },
            modifier = playerBoxModifier,
          )
        }

        // 手势层：单击显隐 / 双击左右累加 ±10s / 双击中暂停 / 长按倍速快进 / 左亮右音横滑进度
        Box(
          modifier = Modifier
            .fillMaxSize()
            .pointerInput(isLocked, boxSize) {
              detectTapGestures(
                onTap = {
                  if (activeDrawer != PlayerDrawerPanel.NONE) {
                    activeDrawer = PlayerDrawerPanel.NONE
                  } else {
                    showControls = !showControls
                  }
                },
                onDoubleTap = { offset ->
                  if (isLocked) return@detectTapGestures
                  val w = boxSize.width.coerceAtLeast(1).toFloat()
                  when {
                    offset.x < w * 0.32f -> {
                      val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                      exoPlayer.seekTo(target)
                      positionMs = target
                      doubleTapAccumSec = if (doubleTapSide == -1) doubleTapAccumSec + 10 else 10
                      doubleTapSide = -1
                      doubleTapStamp = System.currentTimeMillis()
                    }
                    offset.x > w * 0.68f -> {
                      val max = exoPlayer.duration.coerceAtLeast(0L)
                      val target = if (max > 0L) (exoPlayer.currentPosition + 10_000L).coerceAtMost(max) else exoPlayer.currentPosition + 10_000L
                      exoPlayer.seekTo(target)
                      positionMs = target
                      doubleTapAccumSec = if (doubleTapSide == 1) doubleTapAccumSec + 10 else 10
                      doubleTapSide = 1
                      doubleTapStamp = System.currentTimeMillis()
                    }
                    else -> {
                      if (exoPlayer.isPlaying) {
                        exoPlayer.pause()
                        hudBanner = "已暂停"
                      } else {
                        exoPlayer.play()
                        hudBanner = "继续放映"
                      }
                    }
                  }
                },
                onLongPress = {
                  if (!isLocked && exoPlayer.isPlaying) {
                    isLongPressBoost = true
                  }
                },
                onPress = {
                  tryAwaitRelease()
                  if (isLongPressBoost) {
                    isLongPressBoost = false
                  }
                },
              )
            }
            .pointerInput(isLocked, boxSize, durationMs) {
              detectDragGestures(
                onDragStart = {
                  if (isLocked) return@detectDragGestures
                  gestureAxis = DragGestureAxis.NONE
                  dragStartPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                  val lp = activity?.window?.attributes
                  dragBrightness = (lp?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f).coerceIn(0.05f, 1f)
                  val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                  val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 7
                  dragVolume = curVol.toFloat() / maxVol.toFloat()
                  seekPreviewMs = -1L
                },
                onDrag = { change, dragAmount ->
                  if (isLocked) return@detectDragGestures
                  change.consume()
                  val w = boxSize.width.coerceAtLeast(1).toFloat()
                  val h = boxSize.height.coerceAtLeast(1).toFloat()
                  if (gestureAxis == DragGestureAxis.NONE) {
                    if (abs(dragAmount.x) > abs(dragAmount.y) && abs(dragAmount.x) > 6f) {
                      gestureAxis = DragGestureAxis.SEEK
                    } else if (abs(dragAmount.y) > 6f) {
                      gestureAxis = if (change.position.x < w * 0.5f) DragGestureAxis.BRIGHTNESS else DragGestureAxis.VOLUME
                    } else return@detectDragGestures
                  }
                  when (gestureAxis) {
                    DragGestureAxis.SEEK -> {
                      val spanMs = if (durationMs > 0L) durationMs.coerceAtMost(180_000L) else 90_000L
                      val base = if (seekPreviewMs >= 0L) seekPreviewMs else dragStartPosMs
                      val delta = ((dragAmount.x / w) * spanMs).toLong()
                      seekPreviewMs = if (durationMs > 0L) (base + delta).coerceIn(0L, durationMs) else (base + delta).coerceAtLeast(0L)
                    }
                    DragGestureAxis.BRIGHTNESS -> {
                      dragBrightness = (dragBrightness - dragAmount.y / (h * 0.72f)).coerceIn(0.05f, 1f)
                      activity?.window?.let { win ->
                        val lp = win.attributes
                        lp.screenBrightness = dragBrightness
                        win.attributes = lp
                      }
                    }
                    DragGestureAxis.VOLUME -> {
                      dragVolume = (dragVolume - dragAmount.y / (h * 0.72f)).coerceIn(0f, 1f)
                      audioManager?.let { am ->
                        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, (dragVolume * maxVol).roundToInt(), 0)
                      }
                    }
                    DragGestureAxis.NONE -> Unit
                  }
                },
                onDragEnd = {
                  if (gestureAxis == DragGestureAxis.SEEK && seekPreviewMs >= 0L) {
                    exoPlayer.seekTo(seekPreviewMs)
                    positionMs = seekPreviewMs
                  }
                  gestureAxis = DragGestureAxis.NONE
                  seekPreviewMs = -1L
                },
                onDragCancel = {
                  gestureAxis = DragGestureAxis.NONE
                  seekPreviewMs = -1L
                },
              )
            },
        )

        // 双击左右半弧波纹动效（复刻 Bilibili / YouTube 经典视觉反馈）
        androidx.compose.animation.AnimatedVisibility(
          visible = doubleTapSide != 0,
          enter = fadeIn(tween(110)),
          exit = fadeOut(tween(240)),
          modifier = Modifier.fillMaxSize(),
        ) {
          val isRight = doubleTapSide > 0
          Box(modifier = Modifier.fillMaxSize()) {
            Box(
              modifier = Modifier
                .align(if (isRight) Alignment.CenterEnd else Alignment.CenterStart)
                .fillMaxWidth(0.36f)
                .fillMaxHeight()
                .background(
                  Brush.horizontalGradient(
                    colors = if (isRight) listOf(Color.Transparent, Color(0x55FFFFFF)) else listOf(Color(0x55FFFFFF), Color.Transparent),
                  ),
                ),
              contentAlignment = Alignment.Center,
            ) {
              Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                  text = if (isRight) "» »" else "« «",
                  style = ArchiveType.sectionTitle,
                  color = TheaterInk,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                  text = if (isRight) "+${doubleTapAccumSec} 秒" else "-${doubleTapAccumSec} 秒",
                  style = ArchiveType.caption,
                  color = TheaterInk,
                )
              }
            }
          }
        }

        // 长按倍速顶部脉冲呼吸胶囊（对标 Bilibili 2.0×/3.0× 长按快进条）
        androidx.compose.animation.AnimatedVisibility(
          visible = isLongPressBoost,
          enter = fadeIn(tween(120)),
          exit = fadeOut(tween(150)),
          modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = if (isLandscape) 26.dp else 14.dp),
        ) {
          LongPressSpeedBadge(speed = longPressSpeed)
        }

        // 可视化手势仪表盘（亮度条 / 音量条 / 进度时间预览卡）
        if (gestureAxis != DragGestureAxis.NONE) {
          Box(
            modifier = Modifier
              .align(Alignment.Center)
              .clip(RoundedCornerShape(12.dp))
              .background(TheaterPillBg)
              .border(0.7.dp, TheaterBorder, RoundedCornerShape(12.dp))
              .padding(horizontal = 18.dp, vertical = 12.dp),
          ) {
            when (gestureAxis) {
              DragGestureAxis.SEEK -> {
                val preview = seekPreviewMs.coerceAtLeast(0L)
                val diffSec = (preview - dragStartPosMs) / 1000L
                val sign = if (diffSec >= 0L) "+" else ""
                val ratio = if (durationMs > 0L) (preview.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(176.dp)) {
                  Text(
                    text = "${formatVideoDuration(preview)} / ${formatVideoDuration(durationMs)}",
                    style = ArchiveType.control,
                    color = TheaterInk,
                  )
                  Spacer(modifier = Modifier.height(3.dp))
                  Text(text = "$sign${diffSec}s", style = ArchiveType.indexMeta, color = TheaterInkMuted)
                  Spacer(modifier = Modifier.height(8.dp))
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .height(3.dp)
                      .clip(CircleShape)
                      .background(Color(0x38FFFFFF)),
                  ) {
                    Box(modifier = Modifier.fillMaxWidth(ratio).fillMaxHeight().background(TheaterAccent))
                  }
                }
              }
              DragGestureAxis.BRIGHTNESS, DragGestureAxis.VOLUME -> {
                val isBright = gestureAxis == DragGestureAxis.BRIGHTNESS
                val frac = if (isBright) dragBrightness else dragVolume
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(156.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                      imageVector = if (isBright) ArchiveIcons.Sun else ArchiveIcons.VolumeUp,
                      contentDescription = null,
                      tint = TheaterInk,
                      modifier = Modifier.size(16.dp),
                    )
                    Text(
                      text = "${if (isBright) "亮度" else "音量"} ${(frac * 100).roundToInt()}%",
                      style = ArchiveType.caption,
                      color = TheaterInk,
                    )
                  }
                  Spacer(modifier = Modifier.height(8.dp))
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .height(4.dp)
                      .clip(CircleShape)
                      .background(Color(0x38FFFFFF)),
                  ) {
                    Box(modifier = Modifier.fillMaxWidth(frac).fillMaxHeight().background(TheaterAccent))
                  }
                }
              }
              DragGestureAxis.NONE -> Unit
            }
          }
        }

        // 解析 / 缓冲指示器
        if ((state.isResolvingStream || isBuffering) && combinedError == null && gestureAxis == DragGestureAxis.NONE) {
          Column(
            modifier = Modifier
              .align(Alignment.Center)
              .clip(RoundedCornerShape(10.dp))
              .background(TheaterPillBg)
              .border(0.6.dp, TheaterBorder, RoundedCornerShape(10.dp))
              .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            CircularProgressIndicator(color = TheaterInk, strokeWidth = 1.8.dp, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = if (state.isResolvingStream) "正在解析片源流…" else "正在缓冲…",
              style = ArchiveType.indexMeta,
              color = TheaterInk,
            )
          }
        }

        // 轻量顶部通知胶囊
        androidx.compose.animation.AnimatedVisibility(
          visible = hudBanner != null && !isLongPressBoost,
          enter = fadeIn(tween(120)),
          exit = fadeOut(tween(180)),
          modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = if (isLandscape) 56.dp else 44.dp),
        ) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(999.dp))
              .background(TheaterPillBg)
              .border(0.6.dp, TheaterBorder, RoundedCornerShape(999.dp))
              .padding(horizontal = 13.dp, vertical = 5.dp),
          ) {
            Text(text = hudBanner.orEmpty(), style = ArchiveType.indexMeta, color = TheaterInk)
          }
        }

        // 错误兜底面板（支持一键切换下一条备用流 / 重试 / 外部播放器）
        if (combinedError != null) {
          Column(
            modifier = Modifier
              .align(Alignment.Center)
              .padding(horizontal = 20.dp)
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(Color(0xEB141412))
              .border(0.75.dp, TheaterBorder, RoundedCornerShape(ArchiveRadius.card))
              .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text("无法直接放映当前线路", style = ArchiveType.cardTitle, color = TheaterInk)
            Spacer(modifier = Modifier.height(4.dp))
            Text(combinedError, style = ArchiveType.indexMeta, color = TheaterInkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              TheaterPillButton(label = "重试", primary = true, onClick = onRetry)
              if (state.streams.size > 1) {
                val nextIdx = (state.currentStreamIndex + 1) % state.streams.size
                TheaterPillButton(label = "换下一线 (${state.streams.size})", onClick = { onSelectStream(nextIdx) })
              }
              val fallbackUrl = currentStream?.url ?: currentEp?.directStreamUrl
              if (!fallbackUrl.isNullOrBlank() && fallbackUrl.startsWith("http")) {
                TheaterPillButton(
                  label = "外部播放",
                  onClick = {
                    runCatching {
                      val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(fallbackUrl), "video/*")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                      }
                      context.startActivity(intent)
                    }
                  },
                )
              }
            }
          }
        }

        // 锁屏解锁键
        androidx.compose.animation.AnimatedVisibility(
          visible = showControls && isLocked,
          enter = fadeIn(tween(140)),
          exit = fadeOut(tween(180)),
          modifier = Modifier
            .align(Alignment.CenterStart)
            .padding(start = 18.dp),
        ) {
          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(CircleShape)
              .background(TheaterPillBg)
              .border(0.75.dp, TheaterBorder, CircleShape)
              .clickable { isLocked = false },
            contentAlignment = Alignment.Center,
          ) {
            Icon(ArchiveIcons.Lock, contentDescription = "解锁屏幕", tint = TheaterInk, modifier = Modifier.size(18.dp))
          }
        }

        // 暗房影院控制栏（竖屏紧凑态 / 横屏完整旗舰态）
        androidx.compose.animation.AnimatedVisibility(
          visible = showControls && !isLocked && activeDrawer == PlayerDrawerPanel.NONE,
          enter = fadeIn(tween(150)),
          exit = fadeOut(tween(190)),
          modifier = Modifier.fillMaxSize(),
        ) {
          VideoPlayerControlsOverlay(
            title = item.title,
            episodeLabel = currentEp?.name ?: "正片",
            qualityLabel = currentStream?.quality.orEmpty(),
            aspectMode = aspectMode,
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            isLandscape = isLandscape,
            hasPrev = state.currentEpisodeIndex > 0,
            hasNext = state.currentEpisodeIndex + 1 < state.episodes.size,
            episodeCount = state.episodes.size,
            streamCount = state.streams.size,
            subtitleCount = currentStream?.subtitles?.size ?: 0,
            positionMs = if (isUserScrubbing && durationMs > 0L) (scrubFraction * durationMs).toLong() else positionMs,
            bufferedMs = bufferedMs,
            durationMs = durationMs,
            skipIntroSec = skipIntroSec,
            clockText = clockText,
            batteryPercent = batteryPct,
            onBack = {
              if (isLandscape) {
                isLandscape = false
              } else {
                val p = exoPlayer.currentPosition.coerceAtLeast(0L)
                val d = exoPlayer.duration.coerceAtLeast(0L)
                if (p > 1_000L) onSaveProgress(item, state.currentEpisodeIndex, currentEp?.name.orEmpty(), p, d, true)
                onBack()
              }
            },
            onCycleAspect = {
              val all = VideoAspectMode.entries
              aspectMode = all[(aspectMode.ordinal + 1) % all.size]
              hudBanner = "画面比例：${aspectMode.label}"
            },
            onOpenStreams = { activeDrawer = PlayerDrawerPanel.STREAMS },
            onOpenSubtitles = { activeDrawer = PlayerDrawerPanel.SUBTITLES },
            onOpenSpeed = { activeDrawer = PlayerDrawerPanel.SPEED },
            onOpenEpisodes = { activeDrawer = PlayerDrawerPanel.EPISODES },
            onOpenSettings = { activeDrawer = PlayerDrawerPanel.SETTINGS },
            onEnterPip = ::enterPip,
            onLock = {
              isLocked = true
              showControls = false
            },
            onTogglePlay = {
              if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
            },
            onPrevEpisode = { onSelectEpisode(state.currentEpisodeIndex - 1) },
            onNextEpisode = { onSelectEpisode(state.currentEpisodeIndex + 1) },
            onScrubChange = { frac ->
              isUserScrubbing = true
              scrubFraction = frac
            },
            onScrubFinish = {
              if (durationMs > 0L) {
                val target = (scrubFraction * durationMs).toLong().coerceIn(0L, durationMs)
                exoPlayer.seekTo(target)
                positionMs = target
              }
              isUserScrubbing = false
            },
            onToggleLandscape = { isLandscape = !isLandscape },
          )
        }
      }

      // ===== 2. 竖屏下方：Bilibili 风格无缝伴随追番面板（不用退出播放器即可选集/换线/追番/播控） =====
      if (!isLandscape) {
        PortraitPlayerCompanionBody(
          item = item,
          episodes = state.episodes,
          currentEpisodeIndex = state.currentEpisodeIndex,
          currentStream = currentStream,
          streamCount = state.streams.size,
          playbackSpeed = playbackSpeed,
          autoPlayNext = autoPlayNext,
          reverseOrder = reverseEpisodeOrder,
          sleepTimer = sleepTimer,
          sleepRemainSec = sleepRemainSec,
          onToggleWatchlist = { onToggleWatchlist(item) },
          onToggleAutoPlayNext = onToggleAutoPlayNext,
          onToggleReverse = { reverseEpisodeOrder = !reverseEpisodeOrder },
          onSelectEpisode = onSelectEpisode,
          onOpenStreams = { activeDrawer = PlayerDrawerPanel.STREAMS },
          onOpenSpeed = { activeDrawer = PlayerDrawerPanel.SPEED },
          onOpenSettings = { activeDrawer = PlayerDrawerPanel.SETTINGS },
          onEnterPip = ::enterPip,
          onSearchAlternatives = { onSearchAlternatives(item.title) },
          modifier = Modifier.weight(1f),
        )
      }
    }

    // ===== 3. 右侧毛玻璃滑出抽屉（横竖屏通用，横屏贴右滑出绝不遮死画面中心！） =====
    AnimatedVisibility(
      visible = activeDrawer != PlayerDrawerPanel.NONE,
      enter = fadeIn(tween(180)),
      exit = fadeOut(tween(150)),
      modifier = Modifier.fillMaxSize(),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(Color(0x66000000))
          .clickable { activeDrawer = PlayerDrawerPanel.NONE },
      )
    }

    AnimatedVisibility(
      visible = activeDrawer != PlayerDrawerPanel.NONE,
      enter = slideInHorizontally(tween(250, easing = PlayerEaseOut)) { it } + fadeIn(tween(180)),
      exit = slideOutHorizontally(tween(200)) { it } + fadeOut(tween(140)),
      modifier = Modifier
        .align(Alignment.CenterEnd)
        .fillMaxHeight()
        .width(if (isLandscape) 332.dp else 306.dp),
    ) {
      PlayerGlassSideDrawer(
        panel = activeDrawer,
        state = state,
        currentStream = currentStream,
        playbackSpeed = playbackSpeed,
        longPressSpeed = longPressSpeed,
        aspectMode = aspectMode,
        autoPlayNext = autoPlayNext,
        loopSingle = loopSingle,
        mirrorFlipped = mirrorFlipped,
        skipIntroSec = skipIntroSec,
        skipOutroSec = skipOutroSec,
        sleepTimer = sleepTimer,
        sleepRemainSec = sleepRemainSec,
        subtitlesEnabled = subtitlesEnabled,
        selectedSubIndex = selectedSubIndex,
        onSwitchPanel = { activeDrawer = it },
        onSelectEpisode = { idx ->
          activeDrawer = PlayerDrawerPanel.NONE
          onSelectEpisode(idx)
        },
        onSelectStream = { idx ->
          activeDrawer = PlayerDrawerPanel.NONE
          onSelectStream(idx)
        },
        onSelectSpeed = { sp ->
          playbackSpeed = sp
          onSpeedChanged(sp)
        },
        onSelectLongPressSpeed = { longPressSpeed = it },
        onSelectAspect = { aspectMode = it },
        onToggleAutoPlayNext = onToggleAutoPlayNext,
        onToggleLoopSingle = { loopSingle = !loopSingle },
        onToggleMirror = { mirrorFlipped = !mirrorFlipped },
        onSetSkipIntro = onSkipIntroChanged,
        onSetSkipOutro = onSkipOutroChanged,
        onSelectSleepTimer = { sleepTimer = it },
        onToggleSubtitles = { subtitlesEnabled = !subtitlesEnabled },
        onSelectSubtitleIndex = { selectedSubIndex = it },
        onCopyStreamUrl = { url ->
          clipboard.setText(AnnotatedString(url))
          hudBanner = "已复制视频流地址"
        },
        onOpenExternal = { url ->
          runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
              setDataAndType(Uri.parse(url), "video/*")
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
          }.onFailure { hudBanner = "未找到可用的外部播放器" }
        },
        onClose = { activeDrawer = PlayerDrawerPanel.NONE },
      )
    }
  }
}

@Composable
private fun LongPressSpeedBadge(speed: Float) {
  val inf = rememberInfiniteTransition(label = "boost_pulse")
  val alpha by inf.animateFloat(
    initialValue = 0.45f,
    targetValue = 1.0f,
    animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
    label = "boost_alpha",
  )
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(999.dp))
      .background(Color(0xD8141412))
      .border(0.75.dp, TheaterBorder, RoundedCornerShape(999.dp))
      .padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = "▶▶",
      style = ArchiveType.indexMeta,
      color = TheaterInk.copy(alpha = alpha),
    )
    Text(
      text = "${speed}× 倍速快进中",
      style = ArchiveType.caption,
      color = TheaterInk,
    )
  }
}

/**
 * 竖屏下方无缝伴随追番面板（对标 Bilibili / 热门追番 App 播放页）：
 * 无需退出播放器即可操作追番、画中画、切线路、调倍速、高级播控与选集。
 */
@Composable
private fun PortraitPlayerCompanionBody(
  item: VideoItem,
  episodes: List<VideoEpisode>,
  currentEpisodeIndex: Int,
  currentStream: VideoStreamCandidate?,
  streamCount: Int,
  playbackSpeed: Float,
  autoPlayNext: Boolean,
  reverseOrder: Boolean,
  sleepTimer: SleepTimerOption,
  sleepRemainSec: Int,
  onToggleWatchlist: () -> Unit,
  onToggleAutoPlayNext: () -> Unit,
  onToggleReverse: () -> Unit,
  onSelectEpisode: (Int) -> Unit,
  onOpenStreams: () -> Unit,
  onOpenSpeed: () -> Unit,
  onOpenSettings: () -> Unit,
  onEnterPip: () -> Unit,
  onSearchAlternatives: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val displayEpisodes = remember(episodes, reverseOrder) {
    if (reverseOrder) episodes.asReversed() else episodes
  }
  val useGrid = remember(episodes) {
    episodes.size >= 4 && episodes.all { it.name.length <= 12 }
  }

  LazyColumn(
    modifier = modifier
      .fillMaxWidth()
      .navigationBarsPadding(),
    contentPadding = PaddingValues(bottom = 28.dp),
  ) {
    item(key = "title_meta") {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 14.dp),
      ) {
        Text(
          text = item.title,
          style = ArchiveType.sectionTitle,
          color = colors.inkPrimary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(4.dp))
        val sub = buildList {
          add(item.sourceName)
          if (currentStream != null) add(currentStream.quality)
          if (item.year.isNotBlank()) add(item.year)
          if (sleepTimer != SleepTimerOption.OFF) {
            val tLabel = if (sleepRemainSec > 0) "定时 ${sleepRemainSec / 60}m" else sleepTimer.label
            add(tLabel)
          }
        }.joinToString(" · ")
        Text(text = sub, style = ArchiveType.indexMeta, color = colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)

        Spacer(modifier = Modifier.height(12.dp))

        // 5 枚快捷操作胶囊条（追番 / 换线 / 倍速 / 画中画 / 更多播控 / 全网换源）
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CompanionActionChip(
            label = if (item.inWatchlist) "已追番" else "加入追番",
            active = item.inWatchlist,
            onClick = onToggleWatchlist,
          )
          CompanionActionChip(
            label = if (streamCount > 1) "切换线路 ($streamCount)" else "清晰度",
            onClick = onOpenStreams,
          )
          CompanionActionChip(
            label = "${playbackSpeed}× 倍速",
            active = playbackSpeed != 1.0f,
            onClick = onOpenSpeed,
          )
          CompanionActionChip(
            label = "画中画",
            onClick = onEnterPip,
          )
          CompanionActionChip(
            label = "播控设置",
            onClick = onOpenSettings,
          )
          CompanionActionChip(
            label = "全网换片源",
            onClick = onSearchAlternatives,
          )
        }
      }
      Box(modifier = Modifier.fillMaxWidth().height(0.75.dp).background(colors.hairline))
    }

    // 选集头
    item(key = "ep_header") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("选集", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary)
          Text(
            text = "${currentEpisodeIndex + 1} / ${episodes.size.coerceAtLeast(1)}",
            style = ArchiveType.tabularCount,
            color = colors.inkMuted,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = if (autoPlayNext) "连播 开" else "连播 关",
            style = ArchiveType.indexMeta,
            color = if (autoPlayNext) colors.inkPrimary else colors.inkMuted,
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .background(colors.surfaceSubtle)
              .border(0.7.dp, colors.hairline, RoundedCornerShape(6.dp))
              .clickable(onClick = onToggleAutoPlayNext)
              .padding(horizontal = 8.dp, vertical = 4.dp),
          )
          if (episodes.size > 1) {
            Text(
              text = if (reverseOrder) "倒序" else "正序",
              style = ArchiveType.indexMeta,
              color = colors.inkSecondary,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceSubtle)
                .border(0.7.dp, colors.hairline, RoundedCornerShape(6.dp))
                .clickable(onClick = onToggleReverse)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        }
      }
    }

    if (useGrid) {
      val rows = displayEpisodes.chunked(4)
      items(items = rows, key = { r -> "pg:" + r.joinToString("|") { "${it.index}:${it.url}" } }) { row ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          row.forEach { ep ->
            val realIdx = episodes.indexOfFirst { it.index == ep.index && it.url == ep.url }.coerceAtLeast(0)
            val active = realIdx == currentEpisodeIndex
            Box(
              modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) colors.primaryButtonBg else colors.surface)
                .border(0.75.dp, if (active) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(8.dp))
                .clickable { onSelectEpisode(realIdx) }
                .padding(horizontal = 6.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = ep.name,
                style = ArchiveType.caption,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) colors.primaryButtonFg else colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
          repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
        }
      }
    } else {
      itemsIndexed(items = displayEpisodes, key = { i, ep -> "pl:$i:${ep.url}" }) { _, ep ->
        val realIdx = episodes.indexOfFirst { it.index == ep.index && it.url == ep.url }.coerceAtLeast(0)
        val active = realIdx == currentEpisodeIndex
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) colors.primaryButtonBg else colors.surface)
            .border(0.75.dp, if (active) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(8.dp))
            .clickable { onSelectEpisode(realIdx) }
            .padding(horizontal = 12.dp, vertical = 11.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = String.format("%02d", realIdx + 1),
            style = ArchiveType.indexMeta,
            color = if (active) colors.primaryButtonFg.copy(alpha = 0.72f) else colors.inkMuted,
            modifier = Modifier.width(28.dp),
          )
          Text(
            text = ep.name,
            style = ArchiveType.body,
            color = if (active) colors.primaryButtonFg else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          if (active) {
            Text("正在放映", style = ArchiveType.indexMeta, color = colors.primaryButtonFg)
          }
        }
      }
    }

    if (item.description.isNotBlank()) {
      item(key = "desc") {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
          text = item.description,
          style = ArchiveType.caption,
          color = colors.inkMuted,
          modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal),
        )
      }
    }
  }
}

@Composable
private fun CompanionActionChip(
  label: String,
  active: Boolean = false,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(999.dp))
      .background(if (active) colors.primaryButtonBg else colors.surface)
      .border(0.75.dp, if (active) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(999.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 7.dp),
  ) {
    Text(
      text = label,
      style = ArchiveType.caption,
      color = if (active) colors.primaryButtonFg else colors.inkPrimary,
      maxLines = 1,
    )
  }
}

/**
 * 右侧毛玻璃滑出抽屉（横屏全屏体验核心：选集 / 清晰度 / 倍速 / 字幕 / 高级播控全集合）
 */
@Composable
private fun PlayerGlassSideDrawer(
  panel: PlayerDrawerPanel,
  state: VideoPlayerUiState,
  currentStream: VideoStreamCandidate?,
  playbackSpeed: Float,
  longPressSpeed: Float,
  aspectMode: VideoAspectMode,
  autoPlayNext: Boolean,
  loopSingle: Boolean,
  mirrorFlipped: Boolean,
  skipIntroSec: Int,
  skipOutroSec: Int,
  sleepTimer: SleepTimerOption,
  sleepRemainSec: Int,
  subtitlesEnabled: Boolean,
  selectedSubIndex: Int,
  onSwitchPanel: (PlayerDrawerPanel) -> Unit,
  onSelectEpisode: (Int) -> Unit,
  onSelectStream: (Int) -> Unit,
  onSelectSpeed: (Float) -> Unit,
  onSelectLongPressSpeed: (Float) -> Unit,
  onSelectAspect: (VideoAspectMode) -> Unit,
  onToggleAutoPlayNext: () -> Unit,
  onToggleLoopSingle: () -> Unit,
  onToggleMirror: () -> Unit,
  onSetSkipIntro: (Int) -> Unit,
  onSetSkipOutro: (Int) -> Unit,
  onSelectSleepTimer: (SleepTimerOption) -> Unit,
  onToggleSubtitles: () -> Unit,
  onSelectSubtitleIndex: (Int) -> Unit,
  onCopyStreamUrl: (String) -> Unit,
  onOpenExternal: (String) -> Unit,
  onClose: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(TheaterGlassDrawerBg)
      .border(0.75.dp, TheaterBorder)
      .statusBarsPadding()
      .navigationBarsPadding()
      .padding(horizontal = 16.dp, vertical = 14.dp),
  ) {
    // 抽屉顶栏 + 快捷切换标签
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(text = panel.label, style = ArchiveType.featuredBookTitle, color = TheaterInk)
      Box(
        modifier = Modifier
          .size(30.dp)
          .clip(CircleShape)
          .background(Color(0x28FFFFFF))
          .clickable(onClick = onClose),
        contentAlignment = Alignment.Center,
      ) {
        Icon(ArchiveIcons.Close, contentDescription = "关闭", tint = TheaterInk, modifier = Modifier.size(15.dp))
      }
    }

    Spacer(modifier = Modifier.height(10.dp))

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      listOf(
        PlayerDrawerPanel.EPISODES to "选集",
        PlayerDrawerPanel.STREAMS to "画质",
        PlayerDrawerPanel.SPEED to "倍速",
        PlayerDrawerPanel.SUBTITLES to "字幕",
        PlayerDrawerPanel.SETTINGS to "播控",
      ).forEach { (p, name) ->
        TheaterPillButton(label = name, primary = p == panel, onClick = { onSwitchPanel(p) })
      }
    }

    Spacer(modifier = Modifier.height(14.dp))

    when (panel) {
      PlayerDrawerPanel.EPISODES -> {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("共 ${state.episodes.size} 集", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          TheaterPillButton(
            label = if (autoPlayNext) "自动连播：开" else "自动连播：关",
            primary = autoPlayNext,
            onClick = onToggleAutoPlayNext,
          )
        }
        Spacer(modifier = Modifier.height(10.dp))
        LazyColumn(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          itemsIndexed(state.episodes, key = { i, ep -> "de:$i:${ep.url}" }) { idx, ep ->
            val active = idx == state.currentEpisodeIndex
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) TheaterInk else Color(0xFF20201E))
                .clickable { onSelectEpisode(idx) }
                .padding(horizontal = 12.dp, vertical = 11.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = String.format("%02d", idx + 1),
                style = ArchiveType.indexMeta,
                color = if (active) TheaterBg else TheaterInkMuted,
                modifier = Modifier.width(28.dp),
              )
              Text(
                text = ep.name,
                style = ArchiveType.caption,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) TheaterBg else TheaterInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
      }

      PlayerDrawerPanel.STREAMS -> {
        if (state.streams.isEmpty()) {
          Text("暂无可选清晰度或备用节点", style = ArchiveType.caption, color = TheaterInkMuted)
        } else {
          LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            itemsIndexed(state.streams, key = { i, s -> "ds:$i:${s.url}" }) { idx, s ->
              val active = idx == state.currentStreamIndex
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .background(if (active) TheaterInk else Color(0xFF20201E))
                  .clickable { onSelectStream(idx) }
                  .padding(horizontal = 12.dp, vertical = 11.dp),
              ) {
                Text(
                  text = s.quality,
                  style = ArchiveType.cardTitle,
                  color = if (active) TheaterBg else TheaterInk,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                  text = s.url.take(60),
                  style = ArchiveType.indexMeta,
                  color = if (active) TheaterBg.copy(alpha = 0.68f) else TheaterInkMuted,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }

      PlayerDrawerPanel.SPEED -> {
        Column(
          modifier = Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Text("常规倍速", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f).chunked(3).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              row.forEach { sp ->
                val active = abs(sp - playbackSpeed) < 0.01f
                Box(
                  modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) TheaterInk else Color(0xFF20201E))
                    .clickable { onSelectSpeed(sp) },
                  contentAlignment = Alignment.Center,
                ) {
                  Text(
                    text = "${sp}×",
                    style = ArchiveType.control,
                    color = if (active) TheaterBg else TheaterInk,
                  )
                }
              }
            }
          }
          Spacer(modifier = Modifier.height(4.dp))
          Text("长按屏幕快进倍速", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(2.0f, 2.5f, 3.0f).forEach { sp ->
              val active = abs(sp - longPressSpeed) < 0.01f
              Box(
                modifier = Modifier
                  .weight(1f)
                  .height(38.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .background(if (active) TheaterInk else Color(0xFF20201E))
                  .clickable { onSelectLongPressSpeed(sp) },
                contentAlignment = Alignment.Center,
              ) {
                Text("${sp}×", style = ArchiveType.caption, color = if (active) TheaterBg else TheaterInk)
              }
            }
          }
        }
      }

      PlayerDrawerPanel.SUBTITLES -> {
        val subs = currentStream?.subtitles.orEmpty()
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("外挂字幕（${subs.size} 轨）", style = ArchiveType.indexMeta, color = TheaterInkMuted)
            TheaterPillButton(
              label = if (subtitlesEnabled) "字幕：开" else "字幕：关",
              primary = subtitlesEnabled,
              onClick = onToggleSubtitles,
            )
          }
          if (subs.isEmpty()) {
            Text("当前视频流未附带外挂字幕轨（若片源内封字幕将随系统轨道显示）。", style = ArchiveType.caption, color = TheaterInkMuted)
          } else {
            subs.forEachIndexed { idx, sub ->
              val active = subtitlesEnabled && idx == selectedSubIndex
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .background(if (active) TheaterInk else Color(0xFF20201E))
                  .clickable { onSelectSubtitleIndex(idx) }
                  .padding(horizontal = 12.dp, vertical = 11.dp),
              ) {
                Text(
                  text = sub.label,
                  style = ArchiveType.body,
                  color = if (active) TheaterBg else TheaterInk,
                )
              }
            }
          }
        }
      }

      PlayerDrawerPanel.SETTINGS -> {
        Column(
          modifier = Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          // 画面比例
          Text("画面比例", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            VideoAspectMode.entries.forEach { m ->
              TheaterPillButton(label = m.label, primary = m == aspectMode, onClick = { onSelectAspect(m) })
            }
          }

          // 跳过片头 / 片尾
          Text("自动跳过片头（追番连播）", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "关", 60 to "60s", 90 to "90s", 120 to "120s").forEach { (sec, lbl) ->
              TheaterPillButton(label = lbl, primary = skipIntroSec == sec, onClick = { onSetSkipIntro(sec) })
            }
          }
          Text("自动跳过片尾", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "关", 60 to "60s", 90 to "90s", 120 to "120s").forEach { (sec, lbl) ->
              TheaterPillButton(label = lbl, primary = skipOutroSec == sec, onClick = { onSetSkipOutro(sec) })
            }
          }

          // 定时关闭
          val sleepHeader = if (sleepRemainSec > 0) "定时关闭（剩余 ${sleepRemainSec / 60}分${sleepRemainSec % 60}秒）" else "定时关闭"
          Text(sleepHeader, style = ArchiveType.indexMeta, color = TheaterInkMuted)
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            SleepTimerOption.entries.forEach { opt ->
              TheaterPillButton(label = opt.label, primary = sleepTimer == opt, onClick = { onSelectSleepTimer(opt) })
            }
          }

          // 画面镜像 / 循环 / 连播
          Text("放映行为", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TheaterPillButton(label = if (mirrorFlipped) "镜像：开" else "镜像：关", primary = mirrorFlipped, onClick = onToggleMirror)
            TheaterPillButton(label = if (loopSingle) "单集循环" else "顺序播放", primary = loopSingle, onClick = onToggleLoopSingle)
            TheaterPillButton(label = if (autoPlayNext) "连播：开" else "连播：关", primary = autoPlayNext, onClick = onToggleAutoPlayNext)
          }

          // 流链接工具
          val curUrl = currentStream?.url
          if (!curUrl.isNullOrBlank() && curUrl.startsWith("http")) {
            Text("外部工具", style = ArchiveType.indexMeta, color = TheaterInkMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              TheaterPillButton(label = "复制流地址", onClick = { onCopyStreamUrl(curUrl) })
              TheaterPillButton(label = "外部播放器", onClick = { onOpenExternal(curUrl) })
            }
          }
        }
      }

      PlayerDrawerPanel.NONE -> Unit
    }
  }
}

/**
 * 现代旗舰暗房控制层（供真实播放与 Compose Preview 共同使用）。
 */
@Composable
fun VideoPlayerControlsOverlay(
  title: String,
  episodeLabel: String,
  qualityLabel: String,
  aspectMode: VideoAspectMode,
  playbackSpeed: Float,
  isPlaying: Boolean,
  isLandscape: Boolean,
  hasPrev: Boolean,
  hasNext: Boolean,
  episodeCount: Int,
  streamCount: Int,
  subtitleCount: Int,
  positionMs: Long,
  bufferedMs: Long,
  durationMs: Long,
  skipIntroSec: Int = 0,
  clockText: String = "",
  batteryPercent: Int? = null,
  onBack: () -> Unit,
  onCycleAspect: () -> Unit,
  onOpenStreams: () -> Unit,
  onOpenSubtitles: () -> Unit,
  onOpenSpeed: () -> Unit,
  onOpenEpisodes: () -> Unit,
  onOpenSettings: () -> Unit = {},
  onEnterPip: () -> Unit = {},
  onLock: () -> Unit,
  onTogglePlay: () -> Unit,
  onPrevEpisode: () -> Unit,
  onNextEpisode: () -> Unit,
  onScrubChange: (Float) -> Unit,
  onScrubFinish: () -> Unit,
  onToggleLandscape: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val safeDur = durationMs.coerceAtLeast(1L)
  val progressFrac = (positionMs.toFloat() / safeDur).coerceIn(0f, 1f)
  val bufferedFrac = (bufferedMs.toFloat() / safeDur).coerceIn(0f, 1f)
  val introMarkFrac = if (skipIntroSec > 0 && durationMs > skipIntroSec * 1000L) {
    (skipIntroSec * 1000f / safeDur).coerceIn(0.02f, 0.45f)
  } else null

  Box(modifier = modifier.fillMaxSize()) {
    // 顶部柔和黑渐隐遮罩
    Box(
      modifier = Modifier
        .align(Alignment.TopCenter)
        .fillMaxWidth()
        .height(if (isLandscape) 86.dp else 64.dp)
        .background(Brush.verticalGradient(listOf(Color(0xC20A0A09), Color.Transparent))),
    )
    // 底部柔和黑渐隐遮罩
    Box(
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .height(if (isLandscape) 128.dp else 88.dp)
        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD80A0A09)))),
    )

    // 顶栏
    Row(
      modifier = Modifier
        .align(Alignment.TopCenter)
        .fillMaxWidth()
        .then(if (isLandscape) Modifier.statusBarsPadding() else Modifier)
        .padding(horizontal = if (isLandscape) 20.dp else 10.dp, vertical = if (isLandscape) 12.dp else 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(34.dp)
          .clip(CircleShape)
          .background(TheaterPillBg)
          .border(0.6.dp, TheaterBorder, CircleShape)
          .clickable(onClick = onBack),
        contentAlignment = Alignment.Center,
      ) {
        Icon(ArchiveIcons.ArrowBack, contentDescription = "返回", tint = TheaterInk, modifier = Modifier.size(16.dp))
      }
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = if (isLandscape) ArchiveType.cardTitle else ArchiveType.caption,
          fontWeight = FontWeight.Medium,
          color = TheaterInk,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = listOf(episodeLabel, qualityLabel).filter { it.isNotBlank() }.joinToString(" · "),
          style = ArchiveType.indexMeta,
          color = TheaterInkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (isLandscape && clockText.isNotBlank()) {
        Row(
          modifier = Modifier.padding(end = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(text = clockText, style = ArchiveType.indexMeta, color = TheaterInkMuted)
          if (batteryPercent != null) {
            Text(text = "$batteryPercent%", style = ArchiveType.indexMeta, color = TheaterInkMuted)
          }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (isLandscape) {
          TheaterPillButton(label = aspectMode.label, onClick = onCycleAspect)
          if (streamCount > 0) TheaterPillButton(label = if (streamCount > 1) "画质($streamCount)" else "画质", onClick = onOpenStreams)
        } else {
          TheaterPillButton(label = "PiP", onClick = onEnterPip)
        }
        Box(
          modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(TheaterPillBg)
            .border(0.6.dp, TheaterBorder, CircleShape)
            .clickable(onClick = onOpenSettings),
          contentAlignment = Alignment.Center,
        ) {
          Icon(ArchiveIcons.MoreVert, contentDescription = "高级播控", tint = TheaterInk, modifier = Modifier.size(15.dp))
        }
      }
    }

    // 中央快捷播放键（暂停时清晰提示，播放时克制淡显）
    if (!isPlaying) {
      Box(
        modifier = Modifier
          .align(Alignment.Center)
          .size(54.dp)
          .clip(CircleShape)
          .background(Color(0xC8141412))
          .border(1.dp, TheaterBorder, CircleShape)
          .clickable(onClick = onTogglePlay),
        contentAlignment = Alignment.Center,
      ) {
        Icon(ArchiveIcons.Play, contentDescription = "播放", tint = TheaterInk, modifier = Modifier.size(24.dp))
      }
    }

    // 左侧锁屏键（横屏全屏专属防误触）
    if (isLandscape) {
      Box(
        modifier = Modifier
          .align(Alignment.CenterStart)
          .padding(start = 18.dp)
          .size(38.dp)
          .clip(CircleShape)
          .background(TheaterPillBg)
          .border(0.6.dp, TheaterBorder, CircleShape)
          .clickable(onClick = onLock),
        contentAlignment = Alignment.Center,
      ) {
        Icon(ArchiveIcons.Unlock, contentDescription = "锁定屏幕", tint = TheaterInk, modifier = Modifier.size(16.dp))
      }
    }

    // 底栏：极细影院进度槽（含片头跳过刻点）+ 播控行
    Column(
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .then(if (isLandscape) Modifier.navigationBarsPadding() else Modifier)
        .padding(horizontal = if (isLandscape) 20.dp else 10.dp, vertical = if (isLandscape) 12.dp else 6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = formatVideoDuration(positionMs),
          style = ArchiveType.indexMeta,
          color = TheaterInk,
        )
        Spacer(modifier = Modifier.width(8.dp))
        SlimTheaterScrubber(
          progress = progressFrac,
          buffered = bufferedFrac,
          introMark = introMarkFrac,
          onScrubChange = onScrubChange,
          onScrubFinish = onScrubFinish,
          modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = formatVideoDuration(durationMs),
          style = ArchiveType.indexMeta,
          color = TheaterInkMuted,
        )
      }

      Spacer(modifier = Modifier.height(if (isLandscape) 8.dp else 4.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(if (isLandscape) 12.dp else 8.dp),
        ) {
          Box(
            modifier = Modifier
              .size(34.dp)
              .clip(CircleShape)
              .background(TheaterInk)
              .clickable(onClick = onTogglePlay),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = if (isPlaying) ArchiveIcons.Pause else ArchiveIcons.Play,
              contentDescription = if (isPlaying) "暂停" else "播放",
              tint = TheaterBg,
              modifier = Modifier.size(16.dp),
            )
          }
          if (hasPrev && isLandscape) {
            Icon(
              imageVector = ArchiveIcons.SkipPrevious,
              contentDescription = "上一集",
              tint = TheaterInk,
              modifier = Modifier.size(20.dp).clickable(onClick = onPrevEpisode),
            )
          }
          if (hasNext) {
            Icon(
              imageVector = ArchiveIcons.SkipNext,
              contentDescription = "下一集",
              tint = TheaterInk,
              modifier = Modifier.size(20.dp).clickable(onClick = onNextEpisode),
            )
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (isLandscape && episodeCount > 1) {
            TheaterPillButton(label = "选集 ($episodeCount)", onClick = onOpenEpisodes)
          }
          TheaterPillButton(
            label = if (playbackSpeed == 1.0f) "倍速" else "${playbackSpeed}×",
            primary = playbackSpeed != 1.0f,
            onClick = onOpenSpeed,
          )
          if (isLandscape && subtitleCount > 0) {
            TheaterPillButton(label = "字幕", onClick = onOpenSubtitles)
          }
          Box(
            modifier = Modifier
              .size(34.dp)
              .clip(CircleShape)
              .background(TheaterPillBg)
              .border(0.6.dp, TheaterBorder, CircleShape)
              .clickable(onClick = onToggleLandscape),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = if (isLandscape) ArchiveIcons.FullscreenExit else ArchiveIcons.Fullscreen,
              contentDescription = if (isLandscape) "退出全屏" else "横屏全屏",
              tint = TheaterInk,
              modifier = Modifier.size(16.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SlimTheaterScrubber(
  progress: Float,
  buffered: Float,
  introMark: Float? = null,
  onScrubChange: (Float) -> Unit,
  onScrubFinish: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var widthPx by remember { mutableFloatStateOf(1f) }
  val clampedProgress = progress.coerceIn(0f, 1f)
  val clampedBuffered = buffered.coerceIn(0f, 1f)

  Box(
    modifier = modifier
      .height(26.dp)
      .onSizeChanged { widthPx = it.width.coerceAtLeast(1).toFloat() }
      .pointerInput(Unit) {
        detectTapGestures { offset ->
          onScrubChange((offset.x / widthPx).coerceIn(0f, 1f))
          onScrubFinish()
        }
      }
      .pointerInput(Unit) {
        detectHorizontalDragGestures(
          onHorizontalDrag = { change, _ ->
            change.consume()
            onScrubChange((change.position.x / widthPx).coerceIn(0f, 1f))
          },
          onDragEnd = { onScrubFinish() },
          onDragCancel = { onScrubFinish() },
        )
      },
    contentAlignment = Alignment.Center,
  ) {
    Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
      val trackH = 3.dp.toPx()
      val cy = size.height * 0.5f
      val r = trackH * 0.5f
      // 背景轨
      drawRoundRect(
        color = Color(0x3DFFFFFF),
        topLeft = Offset(0f, cy - r),
        size = Size(size.width, trackH),
        cornerRadius = CornerRadius(r, r),
      )
      // 缓冲轨
      if (clampedBuffered > 0f) {
        drawRoundRect(
          color = Color(0x66FFFFFF),
          topLeft = Offset(0f, cy - r),
          size = Size(size.width * clampedBuffered, trackH),
          cornerRadius = CornerRadius(r, r),
        )
      }
      // 跳过片头刻点
      if (introMark != null) {
        drawCircle(
          color = Color(0xCCFFE082),
          radius = 2.5.dp.toPx(),
          center = Offset(size.width * introMark, cy),
        )
      }
      // 已播轨
      val fillW = (size.width * clampedProgress).coerceAtLeast(0f)
      if (fillW > 0f) {
        drawRoundRect(
          color = TheaterInk,
          topLeft = Offset(0f, cy - r),
          size = Size(fillW, trackH),
          cornerRadius = CornerRadius(r, r),
        )
      }
      // 精致小圆点游标
      val knobR = 5.5.dp.toPx()
      val knobX = fillW.coerceIn(knobR, (size.width - knobR).coerceAtLeast(knobR))
      drawCircle(color = Color(0x40000000), radius = knobR + 1.dp.toPx(), center = Offset(knobX, cy))
      drawCircle(color = TheaterInk, radius = knobR, center = Offset(knobX, cy))
    }
  }
}

@Composable
private fun TheaterPillButton(
  label: String,
  primary: Boolean = false,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(6.dp))
      .background(if (primary) TheaterInk else TheaterPillBg)
      .border(0.6.dp, if (primary) TheaterInk else TheaterBorder, RoundedCornerShape(6.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 9.dp, vertical = 5.dp),
  ) {
    Text(
      text = label,
      style = ArchiveType.indexMeta,
      color = if (primary) TheaterBg else TheaterInk,
      maxLines = 1,
    )
  }
}
