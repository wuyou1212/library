package com.sujuan.archive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.model.BookInfoRule
import com.sujuan.archive.data.model.ContentRule
import com.sujuan.archive.data.model.ExploreRule
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.SearchRule
import com.sujuan.archive.data.model.TocRule
import com.sujuan.archive.ui.state.SourceDebugUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

private val editorTabs = listOf("基本", "搜索", "发现", "详情", "目录", "正文")
private val sourceTypes = listOf(0 to "文本", 2 to "图片", 1 to "音频", 3 to "文件")
private val quickSymbols = listOf("@", "&&", "||", "##", "{{key}}", "{{page}}", "$.", "@css:", "@XPath:", "@js:", "@text", "@href", "@src", "@html", "<js>\n\n</js>")

/**
 * 仿 Legado 经典布局的六标签可视化书源编辑器（融合素卷纯黑白炭墨档案风，支持浅色/夜间双主题）：
 * - 顶栏：返回 + 编辑/新建书源 + 保存 / 调试(Debug) / 更多菜单(复制/粘贴/原始JSON/删除)
 * - 快捷行：类型下拉（文本/图片/音频/文件）+ [启用] + [发现] + [CookieJar] 复选框
 * - 6 标签：基本 | 搜索 | 发现 | 详情 | 目录 | 正文
 * - 字段：带中文名 + 标准字段名（如 `源 URL (sourceUrl)`）的底线式多行自适应输入框
 * - 底部快捷符号栏：点击即可向当前聚焦输入框插入常用规则符号
 * - 内置实时分步调试抽屉（搜索 -> 详情 -> 目录 -> 首章正文/图页）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceEditorScreen(
  initialSource: LegadoBookSource?,
  debugState: SourceDebugUiState,
  onSave: (originalUrl: String?, edited: LegadoBookSource) -> Unit,
  onDelete: ((String) -> Unit)?,
  onRunDebug: (LegadoBookSource, String) -> Unit,
  onStopDebug: () -> Unit,
  onOpenVerify: (url: String, sourceName: String) -> Unit = { _, _ -> },
  onShowToast: (String) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current
  val isNew = initialSource == null
  val originalUrl = initialSource?.bookSourceUrl

  var draft by remember(initialSource?.bookSourceUrl) {
    mutableStateOf(
      initialSource ?: LegadoBookSource(
        bookSourceUrl = "",
        bookSourceName = "",
        bookSourceType = 0,
        enabled = true,
        enabledExplore = true,
        enabledCookieJar = true,
      ),
    )
  }

  var activeTab by remember { mutableIntStateOf(0) }
  var typeMenuExpanded by remember { mutableStateOf(false) }
  var moreMenuExpanded by remember { mutableStateOf(false) }
  var showRawJsonDialog by remember { mutableStateOf(false) }
  var rawJsonDraft by remember { mutableStateOf("") }
  var showDebugSheet by remember { mutableStateOf(false) }
  var debugKeyword by remember(initialSource?.bookSourceUrl) {
    mutableStateOf(initialSource?.ruleSearch?.checkKeyWord?.takeIf { it.isNotBlank() } ?: "异常生物见闻录")
  }

  // 记录当前聚焦字段的追加回调，供底部快捷符号栏一键插入
  var appendToFocused by remember { mutableStateOf<((String) -> Unit)?>(null) }

  fun updateSearch(transform: (SearchRule) -> SearchRule) {
    draft = draft.copy(ruleSearch = transform(draft.ruleSearch ?: SearchRule()))
  }

  fun updateExplore(transform: (ExploreRule) -> ExploreRule) {
    draft = draft.copy(ruleExplore = transform(draft.ruleExplore ?: ExploreRule()))
  }

  fun updateInfo(transform: (BookInfoRule) -> BookInfoRule) {
    draft = draft.copy(ruleBookInfo = transform(draft.ruleBookInfo ?: BookInfoRule()))
  }

  fun updateToc(transform: (TocRule) -> TocRule) {
    draft = draft.copy(ruleToc = transform(draft.ruleToc ?: TocRule()))
  }

  fun updateContent(transform: (ContentRule) -> ContentRule) {
    draft = draft.copy(ruleContent = transform(draft.ruleContent ?: ContentRule()))
  }

  fun String.nullIfBlank(): String? = this.takeIf { it.isNotBlank() }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(colors.background)
      .statusBarsPadding()
      .imePadding(),
  ) {
    // 1. 顶栏：返回 + 标题 + 保存 + 调试 + 更多
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(colors.surface)
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      EditorTopIconButton(ArchiveIcons.ArrowBack, "返回", onBack)
      Spacer(modifier = Modifier.width(8.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = if (isNew) "新建书源" else "编辑书源",
          style = ArchiveType.featuredBookTitle,
          color = colors.inkPrimary,
          maxLines = 1,
        )
        if (draft.bookSourceName.isNotBlank()) {
          Text(
            text = draft.bookSourceName,
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      EditorTopIconButton(ArchiveIcons.Save, "保存书源") {
        if (draft.bookSourceUrl.isBlank() || draft.bookSourceName.isBlank()) {
          onShowToast("请先填写源 URL 与源名称")
          activeTab = 0
        } else {
          onSave(originalUrl, draft)
          onBack()
        }
      }
      EditorTopIconButton(ArchiveIcons.Bug, "调试书源") {
        if (draft.bookSourceUrl.isBlank()) {
          onShowToast("请先填写源 URL")
        } else {
          showDebugSheet = true
        }
      }
      Box {
        EditorTopIconButton(ArchiveIcons.MoreVert, "更多操作") { moreMenuExpanded = true }
        DropdownMenu(
          expanded = moreMenuExpanded,
          onDismissRequest = { moreMenuExpanded = false },
          modifier = Modifier.background(colors.surface),
        ) {
          if (draft.bookSourceUrl.startsWith("http") || draft.loginUrl?.startsWith("http") == true) {
            DropdownMenuItem(
              text = { Text("网页登录 / 安全验证", style = ArchiveType.body, color = colors.inkPrimary) },
              onClick = {
                moreMenuExpanded = false
                val target = draft.loginUrl?.takeIf { it.startsWith("http") } ?: draft.bookSourceUrl
                onOpenVerify(target, draft.bookSourceName.ifBlank { "书源验证" })
              },
            )
          }
          DropdownMenuItem(
            text = { Text("复制书源 JSON", style = ArchiveType.body, color = colors.inkPrimary) },
            onClick = {
              moreMenuExpanded = false
              val txt = BookSourceEngine.lenientJson.encodeToString(LegadoBookSource.serializer(), draft)
              clipboard.setText(AnnotatedString(txt))
              onShowToast("已复制当前书源 JSON")
            },
          )
          DropdownMenuItem(
            text = { Text("从剪贴板粘贴覆盖", style = ArchiveType.body, color = colors.inkPrimary) },
            onClick = {
              moreMenuExpanded = false
              val raw = clipboard.getText()?.text.orEmpty()
              val parsed = runCatching { BookSourceEngine.parseLegadoSourcesJson(raw).firstOrNull() }.getOrNull()
              if (parsed != null) {
                draft = parsed
                onShowToast("已载入剪贴板书源")
              } else {
                onShowToast("剪贴板不是有效的 Legado 书源 JSON")
              }
            },
          )
          DropdownMenuItem(
            text = { Text("编辑原始 JSON", style = ArchiveType.body, color = colors.inkPrimary) },
            onClick = {
              moreMenuExpanded = false
              rawJsonDraft = BookSourceEngine.lenientJson.encodeToString(LegadoBookSource.serializer(), draft)
              showRawJsonDialog = true
            },
          )
          if (!isNew && onDelete != null && originalUrl != null) {
            DropdownMenuItem(
              text = { Text("删除此书源", style = ArchiveType.body, color = colors.statusError) },
              onClick = {
                moreMenuExpanded = false
                onDelete(originalUrl)
                onBack()
              },
            )
          }
        }
      }
    }

    Box(modifier = Modifier.fillMaxWidth().height(0.75.dp).background(colors.hairline))

    // 2. 控制行：类型下拉 + 启用 + 发现 + CookieJar（严格对照截图布局）
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(colors.surfaceSubtle)
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("类型：", style = ArchiveType.caption, color = colors.inkSecondary)
        Box {
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(4.dp))
              .background(colors.surface)
              .border(0.7.dp, colors.borderStrong, RoundedCornerShape(4.dp))
              .clickable { typeMenuExpanded = true }
              .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(draft.typeLabel, style = ArchiveType.caption, color = colors.inkPrimary)
            Spacer(modifier = Modifier.width(3.dp))
            Icon(ArchiveIcons.ChevronDown, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(13.dp))
          }
          DropdownMenu(
            expanded = typeMenuExpanded,
            onDismissRequest = { typeMenuExpanded = false },
            modifier = Modifier.background(colors.surface),
          ) {
            sourceTypes.forEach { (code, label) ->
              DropdownMenuItem(
                text = { Text("$label ($code)", style = ArchiveType.caption, color = colors.inkPrimary) },
                onClick = {
                  typeMenuExpanded = false
                  draft = draft.copy(bookSourceType = code)
                },
              )
            }
          }
        }
      }

      CompactCheckbox("启用", draft.enabled) { draft = draft.copy(enabled = it) }
      CompactCheckbox("发现", draft.enabledExplore) { draft = draft.copy(enabledExplore = it) }
      CompactCheckbox("CookieJar", draft.enabledCookieJar != false) { draft = draft.copy(enabledCookieJar = it) }
    }

    // 3. 六分类标签栏：基本 | 搜索 | 发现 | 详情 | 目录 | 正文
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(colors.surface)
        .border(0.6.dp, colors.hairline),
    ) {
      editorTabs.forEachIndexed { idx, label ->
        val selected = idx == activeTab
        Column(
          modifier = Modifier
            .weight(1f)
            .clickable { activeTab = idx }
            .padding(top = 11.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = label,
            style = ArchiveType.control.copy(fontSize = 13.sp),
            color = if (selected) colors.inkPrimary else colors.inkMuted,
          )
          Spacer(modifier = Modifier.height(9.dp))
          Box(
            modifier = Modifier
              .fillMaxWidth(0.72f)
              .height(2.dp)
              .background(if (selected) colors.inkPrimary else colors.surface),
          )
        }
      }
    }

    // 4. 表单内容区（底线式清晰排版，切换标签自动回到顶部）
    val formScrollState = rememberScrollState()
    LaunchedEffect(activeTab) { formScrollState.scrollTo(0) }
    Column(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .verticalScroll(formScrollState)
        .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.md),
      verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      when (activeTab) {
        0 -> { // 基本
          UnderlineRuleField("源 URL (sourceUrl)", draft.bookSourceUrl, { draft = draft.copy(bookSourceUrl = it) }, "https://example.com", onFocused = { appendToFocused = it })
          UnderlineRuleField("源名称 (sourceName)", draft.bookSourceName, { draft = draft.copy(bookSourceName = it) }, "例如：易读小说", onFocused = { appendToFocused = it })
          UnderlineRuleField("源分组 (sourceGroup)", draft.bookSourceGroup.orEmpty(), { draft = draft.copy(bookSourceGroup = it.nullIfBlank()) }, "逗号分隔，如：小说,轻小说", onFocused = { appendToFocused = it })
          UnderlineRuleField("源注释 (sourceComment)", draft.bookSourceComment.orEmpty(), { draft = draft.copy(bookSourceComment = it.nullIfBlank()) }, "维护说明或注意事项", singleLine = false, onFocused = { appendToFocused = it })
          UnderlineRuleField("登录 URL (loginUrl)", draft.loginUrl.orEmpty(), { draft = draft.copy(loginUrl = it.nullIfBlank()) }, onFocused = { appendToFocused = it })
          UnderlineRuleField("登录 UI (loginUi)", draft.loginUi.orEmpty(), { draft = draft.copy(loginUi = it.nullIfBlank()) }, singleLine = false, onFocused = { appendToFocused = it })
          UnderlineRuleField("登录检查 JS (loginCheckJs)", draft.loginCheckJs.orEmpty(), { draft = draft.copy(loginCheckJs = it.nullIfBlank()) }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("封面解密 JS (coverDecodeJs)", draft.coverDecodeJs.orEmpty(), { draft = draft.copy(coverDecodeJs = it.nullIfBlank()) }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("书籍 URL 正则 (bookUrlPattern)", draft.bookUrlPattern.orEmpty(), { draft = draft.copy(bookUrlPattern = it.nullIfBlank()) }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("请求头 (header)", draft.header.orEmpty(), { draft = draft.copy(header = it.nullIfBlank()) }, "{\"User-Agent\":\"...\"}", singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("变量说明 (variableComment)", draft.variableComment.orEmpty(), { draft = draft.copy(variableComment = it.nullIfBlank()) }, singleLine = false, onFocused = { appendToFocused = it })
          UnderlineRuleField("并发率 (concurrentRate)", draft.concurrentRate.orEmpty(), { draft = draft.copy(concurrentRate = it.nullIfBlank()) }, "如：3/1000", monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("JS 库 (jsLib)", draft.jsLib.orEmpty(), { draft = draft.copy(jsLib = it.nullIfBlank()) }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(modifier = Modifier.weight(1f)) {
              UnderlineRuleField("权重 (weight)", draft.weight.toString(), { draft = draft.copy(weight = it.toIntOrNull() ?: 0) }, monospace = true, onFocused = { appendToFocused = it })
            }
            Box(modifier = Modifier.weight(1f)) {
              UnderlineRuleField("排序 (customOrder)", draft.customOrder.toString(), { draft = draft.copy(customOrder = it.toIntOrNull() ?: 0) }, monospace = true, onFocused = { appendToFocused = it })
            }
          }
        }
        1 -> { // 搜索
          val r = draft.ruleSearch ?: SearchRule()
          UnderlineRuleField("搜索地址 (searchUrl)", draft.searchUrl.orEmpty(), { draft = draft.copy(searchUrl = it.nullIfBlank()) }, "/search?q={{key}}&page={{page}}", singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("校验关键词 (checkKeyWord)", r.checkKeyWord.orEmpty(), { v -> updateSearch { it.copy(checkKeyWord = v.nullIfBlank()) } }, "用于测速与一键调试", onFocused = { appendToFocused = it })
          UnderlineRuleField("书籍列表规则 (bookList)", r.bookList.orEmpty(), { v -> updateSearch { it.copy(bookList = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("书名规则 (name)", r.name.orEmpty(), { v -> updateSearch { it.copy(name = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("作者规则 (author)", r.author.orEmpty(), { v -> updateSearch { it.copy(author = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("分类规则 (kind)", r.kind.orEmpty(), { v -> updateSearch { it.copy(kind = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("字数规则 (wordCount)", r.wordCount.orEmpty(), { v -> updateSearch { it.copy(wordCount = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("最新章节规则 (lastChapter)", r.lastChapter.orEmpty(), { v -> updateSearch { it.copy(lastChapter = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("简介规则 (intro)", r.intro.orEmpty(), { v -> updateSearch { it.copy(intro = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("封面规则 (coverUrl)", r.coverUrl.orEmpty(), { v -> updateSearch { it.copy(coverUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("详情页 URL 规则 (bookUrl)", r.bookUrl.orEmpty(), { v -> updateSearch { it.copy(bookUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
        }
        2 -> { // 发现
          val r = draft.ruleExplore ?: ExploreRule()
          UnderlineRuleField("发现地址 (exploreUrl)", draft.exploreUrl.orEmpty(), { draft = draft.copy(exploreUrl = it.nullIfBlank()) }, "总人气::/rank/hot/{{page}} 或 JSON 数组", singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("书籍列表规则 (bookList)", r.bookList.orEmpty(), { v -> updateExplore { it.copy(bookList = v.nullIfBlank()) } }, "留空时自动复用搜索列表规则", singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("书名规则 (name)", r.name.orEmpty(), { v -> updateExplore { it.copy(name = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("作者规则 (author)", r.author.orEmpty(), { v -> updateExplore { it.copy(author = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("分类规则 (kind)", r.kind.orEmpty(), { v -> updateExplore { it.copy(kind = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("字数规则 (wordCount)", r.wordCount.orEmpty(), { v -> updateExplore { it.copy(wordCount = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("最新章节规则 (lastChapter)", r.lastChapter.orEmpty(), { v -> updateExplore { it.copy(lastChapter = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("简介规则 (intro)", r.intro.orEmpty(), { v -> updateExplore { it.copy(intro = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("封面规则 (coverUrl)", r.coverUrl.orEmpty(), { v -> updateExplore { it.copy(coverUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("详情页 URL 规则 (bookUrl)", r.bookUrl.orEmpty(), { v -> updateExplore { it.copy(bookUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
        }
        3 -> { // 详情
          val r = draft.ruleBookInfo ?: BookInfoRule()
          UnderlineRuleField("预处理规则 (init)", r.init.orEmpty(), { v -> updateInfo { it.copy(init = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("书名规则 (name)", r.name.orEmpty(), { v -> updateInfo { it.copy(name = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("作者规则 (author)", r.author.orEmpty(), { v -> updateInfo { it.copy(author = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("分类规则 (kind)", r.kind.orEmpty(), { v -> updateInfo { it.copy(kind = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("字数规则 (wordCount)", r.wordCount.orEmpty(), { v -> updateInfo { it.copy(wordCount = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("最新章节规则 (lastChapter)", r.lastChapter.orEmpty(), { v -> updateInfo { it.copy(lastChapter = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("简介规则 (intro)", r.intro.orEmpty(), { v -> updateInfo { it.copy(intro = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("封面规则 (coverUrl)", r.coverUrl.orEmpty(), { v -> updateInfo { it.copy(coverUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("目录 URL 规则 (tocUrl)", r.tocUrl.orEmpty(), { v -> updateInfo { it.copy(tocUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("允许修改书名作者 (canReName)", r.canReName.orEmpty(), { v -> updateInfo { it.copy(canReName = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
        }
        4 -> { // 目录
          val r = draft.ruleToc ?: TocRule()
          UnderlineRuleField("更新前 JS (preUpdateJs)", r.preUpdateJs.orEmpty(), { v -> updateToc { it.copy(preUpdateJs = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("章节列表规则 (chapterList)", r.chapterList.orEmpty(), { v -> updateToc { it.copy(chapterList = v.nullIfBlank()) } }, "前缀 - 可自动倒序", singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("章节名称规则 (chapterName)", r.chapterName.orEmpty(), { v -> updateToc { it.copy(chapterName = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("章节 URL 规则 (chapterUrl)", r.chapterUrl.orEmpty(), { v -> updateToc { it.copy(chapterUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("标题格式化 JS (formatJs)", r.formatJs.orEmpty(), { v -> updateToc { it.copy(formatJs = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("卷名标识 (isVolume)", r.isVolume.orEmpty(), { v -> updateToc { it.copy(isVolume = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("更新时间 (updateTime)", r.updateTime.orEmpty(), { v -> updateToc { it.copy(updateTime = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("目录下一页规则 (nextTocUrl)", r.nextTocUrl.orEmpty(), { v -> updateToc { it.copy(nextTocUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
        }
        5 -> { // 正文
          val r = draft.ruleContent ?: ContentRule()
          UnderlineRuleField("正文规则 (content)", r.content.orEmpty(), { v -> updateContent { it.copy(content = v.nullIfBlank()) } }, "漫画源请指向 img 节点或图片数组", singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("标题规则 (title)", r.title.orEmpty(), { v -> updateContent { it.copy(title = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("正文下一页规则 (nextContentUrl)", r.nextContentUrl.orEmpty(), { v -> updateContent { it.copy(nextContentUrl = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("WebView 脚本 (webJs)", r.webJs.orEmpty(), { v -> updateContent { it.copy(webJs = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("资源正则 (sourceRegex)", r.sourceRegex.orEmpty(), { v -> updateContent { it.copy(sourceRegex = v.nullIfBlank()) } }, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("替换净化规则 (replaceRegex)", r.replaceRegex.orEmpty(), { v -> updateContent { it.copy(replaceRegex = v.nullIfBlank()) } }, "每行一条，支持 ##正则##替换", singleLine = false, monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("图片样式 (imageStyle)", r.imageStyle.orEmpty(), { v -> updateContent { it.copy(imageStyle = v.nullIfBlank()) } }, "漫画常用 FULL", monospace = true, onFocused = { appendToFocused = it })
          UnderlineRuleField("图片解密 JS (imageDecode)", r.imageDecode.orEmpty(), { v -> updateContent { it.copy(imageDecode = v.nullIfBlank()) } }, singleLine = false, monospace = true, onFocused = { appendToFocused = it })
        }
      }
      Spacer(modifier = Modifier.height(24.dp))
    }

    // 5. 底部规则符号快捷插入栏（手机改书源神器）
    Box(modifier = Modifier.fillMaxWidth().height(0.75.dp).background(colors.hairline))
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(colors.surface)
        .navigationBarsPadding()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 10.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      quickSymbols.forEach { sym ->
        val label = if (sym.startsWith("<js>")) "<js>" else sym
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(colors.surfaceSubtle)
            .border(0.6.dp, colors.hairline, RoundedCornerShape(5.dp))
            .clickable {
              val cb = appendToFocused
              if (cb != null) cb(sym) else onShowToast("请先点击任意规则输入框")
            }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
          Text(label, style = ArchiveType.indexMeta, color = colors.inkPrimary)
        }
      }
    }
  }

  // 编辑原始 JSON 弹窗
  if (showRawJsonDialog) {
    AlertDialog(
      onDismissRequest = { showRawJsonDialog = false },
      containerColor = colors.surface,
      title = { Text("原始 JSON", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
      text = {
        OutlinedTextField(
          value = rawJsonDraft,
          onValueChange = { rawJsonDraft = it },
          textStyle = ArchiveType.indexMeta.copy(color = colors.inkPrimary),
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 220.dp, max = 380.dp),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          val parsed = runCatching { BookSourceEngine.parseLegadoSourcesJson(rawJsonDraft).firstOrNull() }.getOrNull()
          if (parsed != null) {
            draft = parsed
            showRawJsonDialog = false
            onShowToast("已应用 JSON 修改（别忘了点右上角保存）")
          } else {
            onShowToast("JSON 语法错误，请检查引号与逗号")
          }
        }) {
          Text("应用", color = colors.inkPrimary)
        }
      },
      dismissButton = {
        TextButton(onClick = { showRawJsonDialog = false }) {
          Text("取消", color = colors.inkMuted)
        }
      },
    )
  }

  // 实时分步调试抽屉
  if (showDebugSheet) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = {
        showDebugSheet = false
        onStopDebug()
      },
      sheetState = sheetState,
      containerColor = colors.background,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 320.dp, max = 560.dp)
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
      ) {
        Text("书源分步调试", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "依次验证：搜索 → 详情 → 目录 → 首章正文/漫画图页",
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            modifier = Modifier
              .weight(1f)
              .height(40.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(colors.surface)
              .border(0.75.dp, colors.borderStrong, RoundedCornerShape(8.dp))
              .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            BasicTextField(
              value = debugKeyword,
              onValueChange = { debugKeyword = it },
              singleLine = true,
              textStyle = ArchiveType.body.copy(color = colors.inkPrimary),
              cursorBrush = SolidColor(colors.inkPrimary),
              modifier = Modifier.fillMaxWidth(),
            )
          }
          Box(
            modifier = Modifier
              .height(40.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(if (debugState.isRunning) colors.surfaceRaised else colors.primaryButtonBg)
              .clickable {
                if (debugState.isRunning) onStopDebug() else onRunDebug(draft, debugKeyword)
              }
              .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              if (debugState.isRunning) {
                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.5.dp, modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(6.dp))
              }
              Text(
                text = if (debugState.isRunning) "停止" else "开始调试",
                style = ArchiveType.caption,
                color = if (debugState.isRunning) colors.inkPrimary else colors.primaryButtonFg,
              )
            }
          }
        }
        Spacer(modifier = Modifier.height(12.dp))
        LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          contentPadding = PaddingValues(bottom = 28.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          itemsIndexed(debugState.steps, key = { i, s -> "$i:${s.stage}" }) { _, step ->
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(ArchiveRadius.control))
                .background(colors.surface)
                .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.control))
                .padding(12.dp),
            ) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                  modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (step.success) colors.statusOk else colors.statusError),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(step.stage, style = ArchiveType.cardTitle, color = colors.inkPrimary)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                  text = step.summary,
                  style = ArchiveType.caption,
                  color = if (step.success) colors.inkSecondary else colors.statusError,
                  modifier = Modifier.weight(1f),
                )
              }
              if (step.detail.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = step.detail,
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceSubtle)
                    .padding(8.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun EditorTopIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(38.dp)
      .clip(CircleShape)
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = ArchiveTheme.colors.inkPrimary,
      modifier = Modifier.size(19.dp),
    )
  }
}

@Composable
private fun CompactCheckbox(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(4.dp))
      .clickable { onCheckedChange(!checked) }
      .padding(end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(
      checked = checked,
      onCheckedChange = onCheckedChange,
      colors = CheckboxDefaults.colors(
        checkedColor = colors.primaryButtonBg,
        checkmarkColor = colors.primaryButtonFg,
        uncheckedColor = colors.inkMuted,
      ),
      modifier = Modifier.size(28.dp),
    )
    Spacer(modifier = Modifier.width(2.dp))
    Text(label, style = ArchiveType.caption, color = colors.inkPrimary)
  }
}

/**
 * 经典 Legado 底线式表单输入项（中文标签 + 英文标准字段名，自动随焦点加粗底线）。
 */
@Composable
private fun UnderlineRuleField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String = "",
  singleLine: Boolean = true,
  monospace: Boolean = false,
  onFocused: ((String) -> Unit) -> Unit = {},
) {
  val colors = ArchiveTheme.colors
  var isFocused by remember { mutableStateOf(false) }
  val latestValue by rememberUpdatedState(value)
  val latestOnChange by rememberUpdatedState(onValueChange)

  Column(modifier = Modifier.fillMaxWidth()) {
    Text(
      text = label,
      style = ArchiveType.indexMeta.copy(fontSize = 11.5.sp),
      color = if (isFocused) colors.inkPrimary else colors.inkSecondary,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Box(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
      if (value.isEmpty() && placeholder.isNotEmpty()) {
        Text(
          text = placeholder,
          style = ArchiveType.caption.copy(
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
          ),
          color = colors.inkMuted.copy(alpha = 0.65f),
        )
      }
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = ArchiveType.body.copy(
          color = colors.inkPrimary,
          fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
          fontSize = if (monospace) 13.sp else 14.5.sp,
          lineHeight = if (monospace) 19.sp else 21.sp,
        ),
        cursorBrush = SolidColor(colors.inkPrimary),
        modifier = Modifier
          .fillMaxWidth()
          .onFocusChanged { fs ->
            isFocused = fs.isFocused
            if (fs.isFocused) {
              onFocused { sym -> latestOnChange(latestValue + sym) }
            }
          },
      )
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(if (isFocused) 1.5.dp else 0.75.dp)
        .background(if (isFocused) colors.inkPrimary else colors.borderStrong),
    )
  }
}
