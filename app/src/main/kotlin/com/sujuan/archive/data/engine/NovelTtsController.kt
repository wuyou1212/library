package com.sujuan.archive.data.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

data class TtsVoiceOption(
  val id: String,
  val displayName: String,
  val localeLabel: String,
)

data class TtsUiState(
  val isActive: Boolean = false,
  val isPlaying: Boolean = false,
  val isReady: Boolean = false,
  val isInitializing: Boolean = false,
  val currentParagraphIndex: Int = -1,
  val totalParagraphs: Int = 0,
  val speechRate: Float = 1.15f,
  val pitch: Float = 1.0f,
  val autoNextChapter: Boolean = true,
  val sleepMinutesSelected: Int = 0,
  val sleepRemainingSeconds: Int = 0,
  val availableVoices: List<TtsVoiceOption> = emptyList(),
  val selectedVoiceId: String? = null,
  val errorMessage: String? = null,
)

/**
 * 小说 TTS 语音朗读控制器（基于 Android 系统原生 TextToSpeech，支持离线引擎、音频焦点与定时关闭）。
 * - 逐段朗读并实时回传 `currentParagraphIndex`，供阅读器高亮并平滑滚动跟随。
 * - 自动切分超长段落（规避系统 `getMaxSpeechInputLength()` 限制）。
 * - 朗读完本章自动触发 `onChapterFinished` 翻到下一章继续听书。
 */
class NovelTtsController(
  private val appContext: Context,
  private val scope: CoroutineScope,
  private val onChapterFinished: () -> Unit,
) {

  private val _state = MutableStateFlow(TtsUiState())
  val state: StateFlow<TtsUiState> = _state.asStateFlow()

  private var tts: TextToSpeech? = null
  private var voicesCache: Map<String, Voice> = emptyMap()
  private var paragraphs: List<String> = emptyList()
  private var pendingStartIndex: Int? = null
  private var playbackToken: Int = 0
  private var sleepJob: Job? = null

  private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
  private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
      pause()
    }
  }
  private var focusRequest: AudioFocusRequest? = null

  fun configureDefaults(rate: Float, pitch: Float, autoNext: Boolean) {
    _state.update {
      it.copy(
        speechRate = rate.coerceIn(0.6f, 2.2f),
        pitch = pitch.coerceIn(0.7f, 1.4f),
        autoNextChapter = autoNext,
      )
    }
    tts?.setSpeechRate(_state.value.speechRate)
    tts?.setPitch(_state.value.pitch)
  }

  /** 更新当前章节段落；若处于听书连续播放中则自动从第 0 段起播 */
  fun bindChapter(newParagraphs: List<String>, autoStartIfActive: Boolean) {
    paragraphs = newParagraphs
    _state.update { it.copy(totalParagraphs = newParagraphs.size) }
    if (autoStartIfActive && _state.value.isActive && newParagraphs.isNotEmpty()) {
      startSpeaking(0)
    } else if (_state.value.isActive && newParagraphs.isEmpty()) {
      pause()
    }
  }

  fun startOrResume(currentParagraphs: List<String>, fromIndex: Int? = null) {
    paragraphs = currentParagraphs
    if (paragraphs.isEmpty()) {
      _state.update { it.copy(errorMessage = "当前章节暂无可朗读文本") }
      return
    }
    val startIdx = (fromIndex ?: _state.value.currentParagraphIndex.takeIf { it in paragraphs.indices } ?: 0)
      .coerceIn(0, paragraphs.lastIndex)

    _state.update {
      it.copy(
        isActive = true,
        totalParagraphs = paragraphs.size,
        currentParagraphIndex = startIdx,
        errorMessage = null,
      )
    }

    if (tts == null) {
      pendingStartIndex = startIdx
      initEngine()
    } else if (_state.value.isReady) {
      startSpeaking(startIdx)
    } else {
      pendingStartIndex = startIdx
    }
  }

  private fun initEngine() {
    if (_state.value.isInitializing) return
    _state.update { it.copy(isInitializing = true, errorMessage = null) }
    runCatching {
      tts = TextToSpeech(appContext) { status ->
        scope.launch(Dispatchers.Main) {
          if (status == TextToSpeech.SUCCESS) {
            val engine = tts ?: return@launch
            val zhRes = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (zhRes == TextToSpeech.LANG_MISSING_DATA || zhRes == TextToSpeech.LANG_NOT_SUPPORTED) {
              engine.setLanguage(Locale.CHINESE)
            }
            engine.setSpeechRate(_state.value.speechRate)
            engine.setPitch(_state.value.pitch)
            attachListener(engine)
            loadVoices(engine)
            _state.update { it.copy(isReady = true, isInitializing = false, errorMessage = null) }
            val idx = pendingStartIndex
            pendingStartIndex = null
            if (idx != null && _state.value.isActive && paragraphs.isNotEmpty()) {
              startSpeaking(idx.coerceIn(0, paragraphs.lastIndex))
            }
          } else {
            _state.update {
              it.copy(
                isReady = false,
                isInitializing = false,
                isPlaying = false,
                errorMessage = "未检测到可用系统 TTS 语音引擎，请在手机「设置 → 无障碍 → 文字转语音」中安装中文语音包",
              )
            }
          }
        }
      }
    }.onFailure { t ->
      _state.update {
        it.copy(
          isReady = false,
          isInitializing = false,
          isPlaying = false,
          errorMessage = "TTS 初始化失败：${t.message ?: "设备不支持"}",
        )
      }
    }
  }

  private fun loadVoices(engine: TextToSpeech) {
    val all = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
    val filtered = all
      .filter { !it.isNetworkConnectionRequired || it.locale.language == "zh" }
      .sortedWith(
        compareByDescending<Voice> { it.locale.language == "zh" && it.locale.country == "CN" }
          .thenByDescending { it.locale.language == "zh" }
          .thenBy { it.isNetworkConnectionRequired }
          .thenBy { it.name },
      )
      .take(16)

    voicesCache = filtered.associateBy { it.name }
    val options = filtered.mapIndexed { i, v ->
      val langTag = when {
        v.locale.language == "zh" && v.locale.country == "CN" -> "普通话"
        v.locale.language == "zh" -> "中文 (${v.locale.country})"
        else -> v.locale.displayLanguage
      }
      val offlineTag = if (v.isNetworkConnectionRequired) "在线" else "离线"
      val shortName = v.name.substringAfterLast('-').take(12).ifBlank { "音色 ${i + 1}" }
      TtsVoiceOption(
        id = v.name,
        displayName = "$langTag · $shortName",
        localeLabel = offlineTag,
      )
    }
    _state.update {
      it.copy(
        availableVoices = options,
        selectedVoiceId = runCatching { engine.voice?.name }.getOrNull() ?: options.firstOrNull()?.id,
      )
    }
  }

  private fun attachListener(engine: TextToSpeech) {
    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
      override fun onStart(utteranceId: String?) {}

      override fun onDone(utteranceId: String?) {
        val parts = utteranceId?.split(":") ?: return
        val token = parts.getOrNull(0)?.toIntOrNull() ?: return
        val paraIdx = parts.getOrNull(1)?.toIntOrNull() ?: return
        val isLastChunk = parts.getOrNull(2) == "1"
        if (!isLastChunk) return
        scope.launch(Dispatchers.Main) {
          if (token != playbackToken || !_state.value.isPlaying) return@launch
          val next = paraIdx + 1
          if (next < paragraphs.size) {
            startSpeaking(next)
          } else if (_state.value.autoNextChapter) {
            onChapterFinished()
          } else {
            _state.update { it.copy(isPlaying = false) }
            abandonAudioFocus()
          }
        }
      }

      @Deprecated("Deprecated in Java")
      override fun onError(utteranceId: String?) {
        scope.launch(Dispatchers.Main) {
          _state.update { it.copy(isPlaying = false, errorMessage = "语音朗读中断，可点击播放重试") }
        }
      }
    })
  }

  private fun startSpeaking(index: Int) {
    val engine = tts ?: return
    if (index !in paragraphs.indices) return
    requestAudioFocus()
    playbackToken++
    val myToken = playbackToken
    val text = paragraphs[index].trim()
    if (text.isEmpty()) {
      if (index + 1 < paragraphs.size) startSpeaking(index + 1)
      return
    }

    _state.update {
      it.copy(
        isActive = true,
        isPlaying = true,
        currentParagraphIndex = index,
        errorMessage = null,
      )
    }

    val maxLen = TextToSpeech.getMaxSpeechInputLength().coerceIn(500, 3200)
    val chunks = if (text.length <= maxLen) listOf(text) else text.chunked(maxLen)
    chunks.forEachIndexed { cIdx, chunk ->
      val mode = if (cIdx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
      val lastFlag = if (cIdx == chunks.lastIndex) "1" else "0"
      engine.speak(chunk, mode, null, "$myToken:$index:$lastFlag")
    }
  }

  fun togglePlayPause(currentParagraphs: List<String>) {
    if (_state.value.isPlaying) {
      pause()
    } else {
      startOrResume(currentParagraphs)
    }
  }

  fun pause() {
    playbackToken++
    runCatching { tts?.stop() }
    abandonAudioFocus()
    _state.update { it.copy(isPlaying = false) }
  }

  fun stopAndClose() {
    playbackToken++
    pendingStartIndex = null
    sleepJob?.cancel()
    runCatching { tts?.stop() }
    abandonAudioFocus()
    _state.update {
      it.copy(
        isActive = false,
        isPlaying = false,
        currentParagraphIndex = -1,
        sleepMinutesSelected = 0,
        sleepRemainingSeconds = 0,
        errorMessage = null,
      )
    }
  }

  fun previousParagraph() {
    if (paragraphs.isEmpty()) return
    val prev = (_state.value.currentParagraphIndex - 1).coerceAtLeast(0)
    startSpeaking(prev)
  }

  fun nextParagraph() {
    if (paragraphs.isEmpty()) return
    val next = (_state.value.currentParagraphIndex + 1).coerceAtMost(paragraphs.lastIndex)
    startSpeaking(next)
  }

  fun jumpToParagraph(index: Int) {
    if (index !in paragraphs.indices) return
    if (_state.value.isActive) startSpeaking(index)
  }

  fun setSpeechRate(rate: Float) {
    val clamped = rate.coerceIn(0.6f, 2.2f)
    _state.update { it.copy(speechRate = clamped) }
    tts?.setSpeechRate(clamped)
    if (_state.value.isPlaying) {
      startSpeaking(_state.value.currentParagraphIndex.coerceAtLeast(0))
    }
  }

  fun setPitch(pitch: Float) {
    val clamped = pitch.coerceIn(0.7f, 1.4f)
    _state.update { it.copy(pitch = clamped) }
    tts?.setPitch(clamped)
    if (_state.value.isPlaying) {
      startSpeaking(_state.value.currentParagraphIndex.coerceAtLeast(0))
    }
  }

  fun setAutoNextChapter(enabled: Boolean) {
    _state.update { it.copy(autoNextChapter = enabled) }
  }

  fun selectVoice(voiceId: String) {
    val v = voicesCache[voiceId] ?: return
    runCatching { tts?.voice = v }
    _state.update { it.copy(selectedVoiceId = voiceId) }
    if (_state.value.isPlaying) {
      startSpeaking(_state.value.currentParagraphIndex.coerceAtLeast(0))
    }
  }

  fun setSleepTimerMinutes(minutes: Int) {
    sleepJob?.cancel()
    if (minutes <= 0) {
      _state.update { it.copy(sleepMinutesSelected = 0, sleepRemainingSeconds = 0) }
      return
    }
    var remaining = minutes * 60
    _state.update { it.copy(sleepMinutesSelected = minutes, sleepRemainingSeconds = remaining) }
    sleepJob = scope.launch(Dispatchers.Main) {
      while (remaining > 0) {
        delay(1000L)
        remaining--
        _state.update { it.copy(sleepRemainingSeconds = remaining) }
      }
      pause()
      _state.update { it.copy(sleepMinutesSelected = 0, sleepRemainingSeconds = 0) }
    }
  }

  fun release() {
    stopAndClose()
    runCatching { tts?.shutdown() }
    tts = null
  }

  private fun requestAudioFocus() {
    val am = audioManager ?: return
    val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
      .setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_MEDIA)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
          .build(),
      )
      .setOnAudioFocusChangeListener(focusListener)
      .build()
    focusRequest = req
    runCatching { am.requestAudioFocus(req) }
  }

  private fun abandonAudioFocus() {
    val req = focusRequest ?: return
    runCatching { audioManager?.abandonAudioFocusRequest(req) }
    focusRequest = null
  }
}
