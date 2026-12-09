package com.sujuan.archive

import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.engine.LegadoJsRuntime
import com.sujuan.archive.data.engine.LocalBookImporter
import com.sujuan.archive.data.engine.SearchRelevance
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.data.model.SearchMatchMode
import com.sujuan.archive.data.model.SearchSortMode
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class BookSourceEngineTest {

  private val engine = BookSourceEngine()

  @Test
  fun parseLegadoSourcesJson_preservesExtendedEditorFields() {
    val arrayJson = """
      [
        {
          "bookSourceUrl": "https://yiduzkk.com",
          "bookSourceName": "易读",
          "bookSourceGroup": "精选,小说",
          "bookSourceType": 0,
          "enabled": true,
          "enabledExplore": true,
          "enabledCookieJar": true,
          "loginUrl": "https://yiduzkk.com/login.html",
          "loginCheckJs": "result",
          "coverDecodeJs": "",
          "variableComment": "test note",
          "unknownLegacyField": 42
        },
        {
          "bookSourceUrl": "https://comic.example.com",
          "bookSourceName": "示例漫画源",
          "bookSourceType": 2
        }
      ]
    """.trimIndent()

    val parsed = BookSourceEngine.parseLegadoSourcesJson(arrayJson)
    assertEquals(2, parsed.size)
    assertEquals("NV", parsed[0].mediaType.codePrefix)
    assertEquals("https://yiduzkk.com/login.html", parsed[0].loginUrl)
    assertEquals("test note", parsed[0].variableComment)
    assertEquals("CM", parsed[1].mediaType.codePrefix)
  }

  @Test
  fun evalElementRule_handlesShorthandFallbackRegexAndXpath() {
    val html = """
      <div class="result-list">
        <div class="book-item">
          <h3 class="title"><a href="/book/101">{{item.title}}</a><a href="/book/102">炎拳</a></h3>
          <span class="author">作者：藤本タツキ</span>
          <img class="cover" data-src="/img/102.jpg" />
        </div>
      </div>
    """.trimIndent()
    val doc = Jsoup.parse(html, "https://folio.test")
    val item = engine.selectElements(doc, "class.book-item.0").first()

    // 单值提取自动跳过未渲染 Vue 模板 `{{item.title}}`
    assertEquals("炎拳", engine.evalElementRule(item, "h3.title a@text", "https://folio.test", singleValue = true))
    assertEquals("藤本タツキ", engine.evalElementRule(item, ".author@text##作者[:：]", "https://folio.test", singleValue = true))
    assertEquals("/img/102.jpg", engine.evalElementRule(item, "img.cover@src||img.cover@data-src", "https://folio.test", singleValue = true))
    // XPath 支持
    assertEquals("炎拳", engine.evalElementRule(item, "//h3[@class='title']/a[2]/text()", "https://folio.test", singleValue = true))
  }

  @Test
  fun searchRelevance_filtersIrrelevantHotListAndAggregatesSameBook() {
    val exact1 = BookItem("1", "异常生物见闻录", "远瞳", MediaType.NOVEL, sourceId = "s1", sourceName = "快眼看书", coverUrl = "https://img/a.jpg")
    val exact2 = BookItem("2", "异常生物见闻录（精校版）", "远瞳", MediaType.NOVEL, sourceId = "s2", sourceName = "酷读小说")
    val related = BookItem("3", "异常生物收容所", "街景听夜", MediaType.NOVEL, sourceId = "s3", sourceName = "全本小说")
    val noise1 = BookItem("4", "我，枪神！", "如水意", MediaType.NOVEL, sourceId = "s4", sourceName = "得奇小说")
    val noise2 = BookItem("5", "元始法则", "飞天鱼", MediaType.NOVEL, sourceId = "s4", sourceName = "得奇小说")
    val noise3 = BookItem("6", "2026年第18期", "未知作者", MediaType.NOVEL, sourceId = "s5", sourceName = "过期杂志")

    assertEquals(0, SearchRelevance.scoreBook(noise1, "异常生物见闻录", SearchMatchMode.SMART))
    assertEquals(0, SearchRelevance.scoreBook(noise2, "异常生物见闻录", SearchMatchMode.SMART))
    assertEquals(0, SearchRelevance.scoreBook(noise3, "异常生物见闻录", SearchMatchMode.SMART))

    val aggregated = SearchRelevance.aggregateAndSort(
      rawBooks = listOf(noise1, noise2, related, exact2, exact1, noise3),
      query = "异常生物见闻录",
      matchMode = SearchMatchMode.SMART,
      sortMode = SearchSortMode.RELEVANCE,
      sourceWeights = emptyMap(),
      aggregateSameTitle = true,
    )
    assertEquals(2, aggregated.size)
    assertEquals("异常生物见闻录", aggregated[0].primary.title)
    assertEquals(2, aggregated[0].sourceCount) // 同名 2 个源自动合并！
    assertEquals("异常生物收容所", aggregated[1].primary.title)

    // 全网换源严格判定：拒绝无关书与不同作品
    assertTrue(SearchRelevance.matchAlternativeScore(exact1, exact2, relaxed = false) >= 900)
    assertEquals(0, SearchRelevance.matchAlternativeScore(exact1, noise1, relaxed = false))
    assertEquals(0, SearchRelevance.matchAlternativeScore(exact1, related, relaxed = false))
  }

  @Test
  fun sanitizeText_stripsMustacheTemplateNoise() {
    assertEquals("炎拳", SearchRelevance.sanitizeText("{{item.title}} {{item.title}} 炎拳"))
    assertTrue(SearchRelevance.isTemplatePlaceholder("{{item.title}}"))
  }

  @Test
  fun rhinoJsRuntime_evaluatesLegadoExpressionsSafely() {
    val src = LegadoBookSource("https://example.com", "JS 测试源")
    val url = LegadoJsRuntime.eval(
      script = "`\${baseUrl}/api/search?q=\${java.encodeURI(key)}&p=\${page}`",
      source = src,
      result = "",
      baseUrl = src.bookSourceUrl,
      key = "炎拳",
      page = 2,
    )
    assertTrue(url.startsWith("https://example.com/api/search?q="))
    assertTrue(url.endsWith("&p=2"))

    val b64 = LegadoJsRuntime.eval("java.base64Decode('57Sg5o23')", src, "", src.bookSourceUrl)
    assertTrue(b64.isNotEmpty())
  }

  @Test
  fun parseExploreCategories_supportsColonAndJsonFormats() {
    val colonSrc = LegadoBookSource(
      bookSourceUrl = "https://a.test",
      bookSourceName = "A",
      exploreUrl = "总人气::/hot/{{page}}\n连载榜::/ongoing/{{page}}",
    )
    val c1 = engine.parseExploreCategories(colonSrc)
    assertEquals(2, c1.size)
    assertEquals("总人气", c1[0].title)
    assertEquals("/hot/{{page}}", c1[0].url)

    val jsonSrc = LegadoBookSource(
      bookSourceUrl = "https://b.test",
      bookSourceName = "B",
      exploreUrl = """[{"title":"热门漫画","url":"/comic/hot"},{"title":"完结","url":"/comic/end"}]""",
    )
    val c2 = engine.parseExploreCategories(jsonSrc)
    assertEquals(2, c2.size)
    assertEquals("热门漫画", c2[0].title)
  }

  @Test
  fun localTxtImporter_splitsChineseChaptersAndDecodesGb18030() {
    val raw = """
      第一章 八月正午
      风穿过天台铁栏杆。

      第二章 海风与望远镜
      远处升起积雨云。
    """.trimIndent()
    val chapters = LocalBookImporter.splitTextIntoChapters(raw)
    assertEquals(2, chapters.size)
    assertEquals("第一章 八月正午", chapters[0].first)
    assertTrue(chapters[1].second.contains("积雨云"))

    val gbBytes = "中文古籍测试文本".toByteArray(Charset.forName("GB18030"))
    assertEquals("中文古籍测试文本", LocalBookImporter.decodeSmartText(gbBytes))
  }

  @Test
  fun resolveUrl_preservesLegadoJsonOptionsAndPrevents404() {
    val raw = """/comic/78305,{"method":"GET","headers":{"Referer":"https://nan.test"}}"""
    val resolved = engine.resolveUrl("https://api.nan.test/search?k=1", raw)
    assertEquals(
      """https://api.nan.test/comic/78305,{"method":"GET","headers":{"Referer":"https://nan.test"}}""",
      resolved,
    )

    val fallbacks = engine.build404FallbackUrls(
      bookUrl = "https://api.nan.test/comic/78305",
      sourceBaseUrl = "https://www.nan.test",
    )
    assertTrue(fallbacks.contains("https://www.nan.test/comic/78305"))
    assertTrue(fallbacks.contains("https://api.nan.test/comic/78305/"))
  }

  @Test
  fun searchRelevance_handlesTraditionalSimplifiedAndTagSanitization() {
    assertEquals("当时间静止后", SearchRelevance.toSimplified("當時間靜止後"))
    assertEquals("当时间静止后", SearchRelevance.bestSwapQuery("當時間靜止後(当时间静止后)"))
    assertEquals("都市", SearchRelevance.sanitizeTag("都市,"))
    assertEquals("热血 · 奇幻", SearchRelevance.sanitizeTag("、热血 · 奇幻，"))

    val tradBook = BookItem("1", "當時間靜止後(当时间静止后)", "MILL", MediaType.COMIC, sourceId = "s1", sourceName = "楠楠漫画")
    val simpBook = BookItem("2", "当时间静止后", "MILL", MediaType.COMIC, sourceId = "s2", sourceName = "蛙漫漫画")
    assertTrue(SearchRelevance.matchAlternativeScore(tradBook, simpBook, relaxed = false) >= 900)
  }

  @Test
  fun parseExploreCategories_preservesFlexBasisAndEmptyUrlHeaders() {
    val jsonSrc = LegadoBookSource(
      bookSourceUrl = "https://waman.test",
      bookSourceName = "蛙漫漫画",
      exploreUrl = """
        [
          {"title":"全部分类","url":"","style":{"layout_flexBasisPercent":1}},
          {"title":"日本","url":"/jp/{{page}}","style":{"layout_flexBasisPercent":0.45}},
          {"title":"韩国","url":"/kr/{{page}}","style":{"layout_flexBasisPercent":0.45}},
          {"title":"玄幻","url":"/xh/{{page}}","style":{"layout_flexBasisPercent":0.29}}
        ]
      """.trimIndent(),
    )
    val cats = engine.parseExploreCategories(jsonSrc)
    assertEquals(4, cats.size)
    assertTrue(cats[0].isHeader)
    assertEquals(1f, cats[0].basisPercent, 0.01f)
    assertEquals(0.45f, cats[1].basisPercent, 0.01f)
    assertEquals(0.29f, cats[3].basisPercent, 0.01f)

    val colonSrc = LegadoBookSource(
      bookSourceUrl = "https://biqu.test",
      bookSourceName = "笔趣Y",
      exploreUrl = "男频榜单::\n玄幻::/xuanhuan/{{page}}",
    )
    val colonCats = engine.parseExploreCategories(colonSrc)
    assertEquals(2, colonCats.size)
    assertTrue(colonCats[0].isHeader)
    assertEquals("玄幻", colonCats[1].title)
  }

  @Test
  fun rhinoJsRuntime_sealedSharedPrototypeSupportsRepeatedCallsAndT2S() {
    val src = LegadoBookSource("https://example.com", "JS 压测源")
    repeat(40) { i ->
      val out = LegadoJsRuntime.eval("result + '_' + $i", src, "v", src.bookSourceUrl)
      assertEquals("v_$i", out)
    }
    val simp = LegadoJsRuntime.eval("java.t2s('當時間靜止後')", src, "", src.bookSourceUrl)
    assertEquals("当时间静止后", simp)
  }

  @Test
  fun sanitizeRefererAndResolveUrl_stripsEmojiAndChineseFragments() {
    // 复现真机崩溃日志：http://appi.kuwo.cn#🎃
    val ref1 = BookSourceEngine.sanitizeReferer("http://appi.kuwo.cn#\uD83C\uDF83")
    assertEquals("http://appi.kuwo.cn", ref1)
    // 确保通过 OkHttp 真实 Headers 严格校验不抛异常
    val headersBuilder = okhttp3.Headers.Builder()
    headersBuilder.add("Referer", ref1!!)

    val ref2 = BookSourceEngine.sanitizeReferer("https://site.test/book/斗破苍穹#备用源,{\"headers\":{}}")
    assertTrue(ref2 != null && ref2.startsWith("https://site.test/book/%"))
    headersBuilder.add("Referer", ref2!!)

    // 非法协议返回 null
    assertEquals(null, BookSourceEngine.sanitizeReferer("javascript:void(0)"))

    // resolveUrl 遇到带 emoji fragment 的 bookSourceUrl 也能正常拼接相对路径
    assertEquals(
      "http://appi.kuwo.cn/api/search?k=1",
      engine.resolveUrl("http://appi.kuwo.cn#\uD83C\uDF83", "/api/search?k=1"),
    )

    // User-Agent 含换行/emoji 自动清洗
    val safeUa = BookSourceEngine.sanitizeHeaderValue("Mozilla/5.0\r\nBad\uD83C\uDF83Agent")
    assertEquals("Mozilla/5.0BadAgent", safeUa)
    headersBuilder.add("User-Agent", safeUa!!)
  }

  @Test
  fun parseTocSinglePage_chainedJsThenJsonPathAndNativeArray() {
    val src = LegadoBookSource("https://chain.test", "链式JS源")
    val rawBody = """wrap({"data":{"list":[{"title":"第一章 寻脉","id":101},{"title":"第二章 立派","id":102}]}})"""
    val listRule = """
      <js>
        result.replace(/^wrap\(/, '').replace(/\)$/, '');
      </js>
      $.data.list
    """.trimIndent()
    val stages = engine.splitRuleStages(listRule)
    assertEquals(2, stages.size)

    val chapters = engine.parseTocSinglePage(
      tocBody = rawBody,
      resolvedTocUrl = "https://chain.test/book/1",
      source = src,
      cleanListRule = listRule,
      nameRule = "$.title",
      urlRule = "https://chain.test/chapter/{{$.id}}",
      vars = mutableMapOf(),
    )
    assertEquals(2, chapters.size)
    assertEquals("第一章 寻脉", chapters[0].title)
    assertEquals("https://chain.test/chapter/102", chapters[1].url)

    // JS 直接返回原生数组（不再变成 "[object Object]"）
    val jsArrayRule = """
      @js:
      [{name: "第1章 灵根", url: "/c/1"}, {name: "第2章 筑基", url: "/c/2"}];
    """.trimIndent()
    val fromArray = engine.parseTocSinglePage(
      tocBody = "",
      resolvedTocUrl = "https://chain.test/book/1",
      source = src,
      cleanListRule = jsArrayRule,
      nameRule = "$.name",
      urlRule = "$.url",
      vars = mutableMapOf(),
    )
    assertEquals(2, fromArray.size)
    assertEquals("第1章 灵根", fromArray[0].title)
    assertEquals("https://chain.test/c/2", fromArray[1].url)
  }

  @Test
  fun parseTocSinglePage_allInOneRegexAndInlineScriptJson() {
    val src = LegadoBookSource("https://regex.test", "正则脚本源")
    val htmlWithLinks = """<li><a href="/ch/10.html">第十章 宗门大比</a></li><li><a href="/ch/11.html">第十一章 御剑</a></li>"""
    val regexChapters = engine.parseTocSinglePage(
      tocBody = htmlWithLinks,
      resolvedTocUrl = "https://regex.test/book/9",
      source = src,
      cleanListRule = """:<a href="([^"]+)">([^<]+)</a>""",
      nameRule = "$2",
      urlRule = "$1",
      vars = mutableMapOf(),
    )
    assertEquals(2, regexChapters.size)
    assertEquals("第十章 宗门大比", regexChapters[0].title)
    assertEquals("https://regex.test/ch/11.html", regexChapters[1].url)

    // parseCleanHtml 不再误删 <script>，可提取内联脚本中的 JSON 目录
    val htmlWithScript = """
      <html><body>
        <div id="info">正常正文</div>
        <script id="toc-data">window.__TOC__ = [{"name":"序章","url":"/s/0"},{"name":"第一章","url":"/s/1"}];</script>
      </body></html>
    """.trimIndent()
    val scriptRule = """
      script#toc-data@html##window\.__TOC__\s*=\s*(\[.*\]);##$1###
      <js>JSON.parse(result)</js>
    """.trimIndent()
    val scriptChapters = engine.parseTocSinglePage(
      tocBody = htmlWithScript,
      resolvedTocUrl = "https://regex.test/book/9",
      source = src,
      cleanListRule = scriptRule,
      nameRule = "$.name",
      urlRule = "$.url",
      vars = mutableMapOf(),
    )
    assertEquals(2, scriptChapters.size)
    assertEquals("序章", scriptChapters[0].title)
    assertEquals("https://regex.test/s/1", scriptChapters[1].url)
  }

  @Test
  fun applyRegexRule_respectsLegadoTripleHashSemantics() {
    val text = "prefix bookId=9527 suffix bookId=8888"
    // `###` 仅提取首个匹配项并替换（丢弃匹配外文本）
    assertEquals("9527", engine.applyRegexRule(text, "##bookId=(\\d+)##$1###"))
    assertEquals("bookId=9527", engine.applyRegexRule(text, "##bookId=\\d+###"))
    assertEquals("", engine.applyRegexRule(text, "##notfound=(\\d+)##$1###"))
    // 非 `###` 为全局替换
    assertEquals("prefix ID suffix ID", engine.applyRegexRule(text, "##bookId=\\d+##ID"))
  }

  @Test
  fun evalJsonList_supportsRecursiveDescentBracketsFilterSliceAndInterleave() {
    val json = BookSourceEngine.lenientJson.parseToJsonElement(
      """
      {
        "meta": {"book-title": "修仙门派掌门路"},
        "volumes": [
          {"chapters": [{"n": "第1章", "vip": 0}, {"n": "第2章", "vip": 1}]},
          {"chapters": [{"n": "第3章", "vip": 0}, {"n": "第4章", "vip": 0}]}
        ],
        "a": ["A1", "A2"],
        "b": ["B1", "B2"]
      }
      """.trimIndent(),
    )
    assertEquals("修仙门派掌门路", engine.evalJsonValue(json, "$.meta['book-title']"))

    val allChapters = engine.evalJsonList(json, "$..chapters[*]")
    assertEquals(4, allChapters.size)

    val freeOnly = engine.evalJsonList(json, "$..chapters[?(@.vip==0)]")
    assertEquals(3, freeOnly.size)
    assertEquals("第3章", freeOnly[1].jsonObject["n"]?.jsonPrimitive?.contentOrNull)

    val sliced = engine.evalJsonList(json, "$.volumes[1].chapters[0:1]")
    assertEquals(1, sliced.size)

    val interleaved = engine.evalJsonList(json, "$.a[*]%%$.b[*]")
      .mapNotNull { it.jsonPrimitive.contentOrNull }
    assertEquals(listOf("A1", "B1", "A2", "B2"), interleaved)
  }

  @Test
  fun selectElements_supportsMultiClassSpacesRangeExcludeAndInterleave() {
    val html = """
      <div class="list">
        <dd class="item active">最新3</dd>
        <dd class="item active">最新2</dd>
        <dd class="item">最新1</dd>
        <dd class="item">第1章</dd>
        <dd class="item">第2章</dd>
        <dd class="item">页脚广告</dd>
      </div>
      <ul class="col-a"><li>A1</li><li>A2</li></ul>
      <ul class="col-b"><li>B1</li><li>B2</li></ul>
    """.trimIndent()
    val doc = Jsoup.parse(html, "https://sel.test")

    // 多类名空格 `class.item active.0`
    assertEquals("最新3", engine.selectElements(doc, "class.item active.0").first().text())
    // 区间排除 `!0:2` 排除索引 0、1、2
    val afterRange = engine.selectElements(doc, "@@dd!0:2").map { it.text() }
    assertEquals(listOf("第1章", "第2章", "页脚广告"), afterRange)
    // `!0:-1` 排除首尾两项而非清空
    val afterEnds = engine.selectElements(doc, "dd!0:-1").map { it.text() }
    assertEquals(4, afterEnds.size)
    assertEquals("最新2", afterEnds.first())
    assertEquals("第2章", afterEnds.last())
    // `%%` 交叉合并
    val cross = engine.selectElements(doc, ".col-a li%%.col-b li").map { it.text() }
    assertEquals(listOf("A1", "B1", "A2", "B2"), cross)
  }

  @Test
  fun parseLegadoUrlOptionJson_supportsSingleQuotedJsLiteral() {
    val opt = engine.parseLegadoUrlOptionJson("{method:'POST', body:{q:'修仙', page:1}, headers:{'X-Token':'abc'}}")
    assertTrue(opt != null)
    assertEquals("POST", opt!!["method"]?.jsonPrimitive?.contentOrNull)
    assertEquals("修仙", opt["body"]?.jsonObject?.get("q")?.jsonPrimitive?.contentOrNull)
    assertEquals("abc", opt["headers"]?.jsonObject?.get("X-Token")?.jsonPrimitive?.contentOrNull)
  }

  @Test
  fun rhinoJsRuntime_v3CryptoBookVarsCacheAndConnectResponse() {
    val src = LegadoBookSource("https://crypto.test", "加密测试源")
    val book = BookItem("book-v3-1", "修仙门派掌门路", "梦潮生", MediaType.NOVEL, sourceId = src.bookSourceUrl)
    val dummyHost = object : LegadoJsRuntime.HostBridge {
      override fun httpGet(url: String, headers: Map<String, String>) =
        LegadoJsRuntime.HttpResult("""{"ok":true}""", url, 200, mapOf("X-Src" to "mock"))
      override fun httpPost(url: String, body: String, headers: Map<String, String>) =
        LegadoJsRuntime.HttpResult("echo:$body", url, 200)
      override fun httpRequestLegado(rawUrl: String) = LegadoJsRuntime.HttpResult("ok", rawUrl, 200)
      override fun webViewGet(html: String?, url: String?, js: String?) = ""
      override fun getCookie(url: String) = "sid=42"
      override fun setCookie(url: String, cookie: String) {}
      override fun removeCookie(url: String) {}
      override fun evalRuleString(content: String, rule: String, baseUrl: String) = ""
      override fun evalRuleList(content: String, rule: String, baseUrl: String) = emptyList<String>()
      override fun evalRuleElements(content: String, rule: String, baseUrl: String) = emptyList<Element>()
    }

    val key = "1234567890123456"
    val iv = "abcdef0123456789"
    val roundTrip = LegadoJsRuntime.eval(
      script = """
        var enc = java.aesEncodeToBase64String("掌门路v3", "$key", "AES/CBC/PKCS5Padding", "$iv");
        var dec = java.aesDecodeToString(enc, "$key", "AES/CBC/PKCS5Padding", "$iv");
        var c2 = java.createSymmetricCrypto("AES/CBC/PKCS5Padding", "$key", "$iv").decryptStr(enc);
        cache.put("k_two_arg", "cached_ok");
        book.putVariable("token", "tk_99");
        var resp = java.connect("https://crypto.test/ping");
        [dec, c2, cache.get("k_two_arg"), resp.code(), resp.header("X-Src"), java.post("https://crypto.test/p", "hi").body()].join("|");
      """.trimIndent(),
      source = src,
      result = "",
      baseUrl = src.bookSourceUrl,
      book = book,
      host = dummyHost,
    )
    assertEquals("掌门路v3|掌门路v3|cached_ok|200|mock|echo:hi", roundTrip)
    assertEquals("tk_99", LegadoJsRuntime.getBookVars(book.id)["token"])
  }

  @Test
  fun searchRelevance_sanitizesRichTextHtmlBreaksAndAtAuthorPrefix() {
    assertEquals("梦潮生", SearchRelevance.sanitizeAuthor("@梦潮生"))
    val intro = "<br> <br> 白手起家，重建门派。<br> <br>&nbsp;陆乾带领小小门派。"
    assertEquals("白手起家，重建门派。\n陆乾带领小小门派。", SearchRelevance.sanitizeRichText(intro))
    val escapedIntro = "&lt;br&gt; &lt;br&gt; 掌门流，无系统。"
    assertEquals("掌门流，无系统。", SearchRelevance.sanitizeRichText(escapedIntro))
  }

  @Test
  fun expandRegexGroups_supportsBracedAndPlainGroupReferences() {
    val m = Regex("""id=(\d+)&name=([^&]+)""").find("id=42&name=寻脉")!!
    assertEquals("42-寻脉", engine.expandRegexGroups("${'$'}{1}-${'$'}2", m))
  }

  @Test
  fun legacySettingsJson_deserializesWithDefaultSearchConcurrency16() {
    val oldV121Json = """{"darkTheme":false,"themePreset":"WARM_LINEN","maxConcurrentSearchSources":5,"showShelfGridLines":true}"""
    val decoded = BookSourceEngine.lenientJson.decodeFromString(
      com.sujuan.archive.data.model.ArchiveSettings.serializer(),
      oldV121Json,
    )
    assertEquals(16, decoded.searchConcurrency)
    assertEquals(com.sujuan.archive.data.model.ArchiveThemePreset.WARM_LINEN, decoded.effectiveThemePreset)
  }

  /**
   * 守卫测试：Android ART 使用 ICU4C 正则引擎，比 OpenJDK 严格得多（例如未转义 `}` 会直接抛出 PatternSyntaxException）。
   * 扫描全部 `src/main/kotlin` 中的 `Regex("...")` 字面量，杜绝类似 v1.3.0 启动闪退再次发生。
   */
  @Test
  fun allMainSourceRegexLiterals_areAndroidIcuSafe() {
    val srcRoot = java.io.File("src/main/kotlin")
    assertTrue("未找到源码目录: ${srcRoot.absolutePath}", srcRoot.isDirectory)
    val violations = mutableListOf<String>()
    var checkedCount = 0

    val callHead = Regex("Regex\\(\\s*\"")
    srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
      val text = file.readText()
      callHead.findAll(text).forEach { hit ->
        val quoteStart = hit.range.last
        // 跳过三引号（目前未用于 Regex）
        if (quoteStart + 2 < text.length && text[quoteStart + 1] == '"' && text[quoteStart + 2] == '"') return@forEach
        val raw = StringBuilder()
        var i = quoteStart + 1
        while (i < text.length) {
          val c = text[i]
          if (c == '\\' && i + 1 < text.length) {
            when (val n = text[i + 1]) {
              '\\' -> raw.append('\\')
              '"' -> raw.append('"')
              'n' -> raw.append('\n')
              'r' -> raw.append('\r')
              't' -> raw.append('\t')
              '$' -> raw.append('$')
              'u' -> if (i + 5 < text.length) {
                raw.append(text.substring(i + 2, i + 6).toInt(16).toChar())
                i += 4
              }
              else -> raw.append('\\').append(n)
            }
            i += 2
            continue
          }
          if (c == '"') break
          if (c == '$' && i + 1 < text.length && (text[i + 1] == '{' || text[i + 1].isLetter() || text[i + 1] == '_')) {
            return@forEach // 仅跳过真正含 Kotlin 模板插值的动态正则
          }
          raw.append(c)
          i++
        }
        val pattern = raw.toString()
        checkedCount++
        // 检查 ICU4C 禁用规则：字符类 `[...]` 外部不得出现孤立未转义 `{`、`}`、`]`
        var inCharClass = false
        var p = 0
        while (p < pattern.length) {
          val ch = pattern[p]
          if (ch == '\\' && p + 1 < pattern.length) {
            p += 2
            continue
          }
          if (inCharClass) {
            if (ch == ']') inCharClass = false
            p++
            continue
          }
          when (ch) {
            '[' -> {
              inCharClass = true
              // 紧跟 `[` 或 `[^` 的首个 `]` 在部分引擎有效，但在 ICU 中建议始终转义 `\]`
              p++
              if (p < pattern.length && pattern[p] == '^') p++
              if (p < pattern.length && pattern[p] == ']') {
                violations += "${file.name}: 字符类内未转义 ']' -> $pattern"
              }
              continue
            }
            ']' -> violations += "${file.name}: 未转义 ']' at $p -> $pattern"
            '{' -> {
              val quant = Regex("""^\{\d+(?:,\d*)?\}""").find(pattern.substring(p))
              if (quant != null) {
                p += quant.value.length
                continue
              }
              violations += "${file.name}: 未转义 '{' at $p -> $pattern"
            }
            '}' -> violations += "${file.name}: 未转义 '}' at $p -> $pattern"
          }
          p++
        }
        java.util.regex.Pattern.compile(pattern)
      }
    }
    assertTrue("应至少扫描到 20 个 Regex 字面量，实际=$checkedCount", checkedCount >= 20)
    assertTrue("发现 Android ICU4C 不安全正则:\n${violations.joinToString("\n")}", violations.isEmpty())
  }

  @Test
  fun videoSourceEngine_detectsAndParsesMangayomiAnimeIndexJson() {
    val repoUrl = "https://raw.githubusercontent.com/Mallyd11/mangayomi-anime-extensions/main/anime_index.json"
    val sampleIndex = """
      [
        {
          "name": "AniKoto",
          "id": 1356478902,
          "baseUrl": "https://anikototv.to",
          "lang": "en",
          "typeSource": "single",
          "isNsfw": false,
          "sourceCodeUrl": "https://raw.githubusercontent.com/Mallyd11/mangayomi-anime-extensions/refs/heads/main/javascript/anime/src/en/anikoto.js",
          "version": "0.4.30",
          "isManga": false,
          "itemType": 1,
          "sourceCodeLanguage": 1
        },
        {
          "name": "AllWish",
          "id": -228451656,
          "baseUrl": "https://anirex.to",
          "lang": "en",
          "isNsfw": false,
          "sourceCodeUrl": "javascript/anime/src/en/allwish.js",
          "version": "0.1.0",
          "itemType": 1,
          "sourceCodeLanguage": 1
        },
        {
          "name": "Hanime",
          "id": 99001,
          "baseUrl": "https://hanime.test",
          "lang": "en",
          "isNsfw": true,
          "sourceCodeUrl": "https://example.com/hanime.js",
          "version": "0.1.0",
          "itemType": 1,
          "sourceCodeLanguage": 1
        },
        {
          "name": "DartLegacy",
          "id": 99002,
          "baseUrl": "https://dart.test",
          "lang": "zh",
          "sourceCodeUrl": "https://example.com/legacy.dart",
          "itemType": 1,
          "sourceCodeLanguage": 0
        }
      ]
    """.trimIndent()

    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.MANGAYOMI_INDEX,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(sampleIndex, repoUrl),
    )
    // Legado 书源绝不能被误判为影视扩展
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.UNKNOWN,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat("""[{"bookSourceUrl":"https://a.com","bookSourceName":"A"}]"""),
    )

    val parsed = com.sujuan.archive.data.engine.VideoSourceEngine.parseMangayomiIndexJson(sampleIndex, repoUrl)
    assertEquals(4, parsed.size)
    assertEquals("my:1356478902", parsed[0].id)
    assertTrue(parsed[0].enabled && parsed[0].isSupportedRuntime)
    // 负数 id 与相对 sourceCodeUrl 自动解析
    assertEquals("my:-228451656", parsed[1].id)
    assertTrue(parsed[1].sourceCodeUrl!!.startsWith("https://raw.githubusercontent.com/"))
    // NSFW 默认关闭
    assertTrue(parsed[2].isNsfw && !parsed[2].enabled)
    // Dart 扩展标记为暂不支持并默认关闭
    assertTrue(!parsed[3].isSupportedRuntime && !parsed[3].enabled)

    // GitHub 镜像回退链
    val mirrors = com.sujuan.archive.data.engine.VideoSourceEngine.buildMirrorCandidates(repoUrl)
    assertTrue(mirrors.size >= 2 && mirrors[0] == repoUrl)
  }

  @Test
  fun videoSourceEngine_parsesSingleMangayomiJsWithTrailingCommas() {
    val js = """
      const mangayomiSources = [
        {
          "name": "AniKoto",
          "id": 1356478902,
          "lang": "en",
          "baseUrl": "https://anikototv.to",
          "itemType": 1,
          "version": "0.4.30",
          "sourceCodeLanguage": 1,
        },
        {
          "name": "AnimeKai",
          "id": 232158530,
          "lang": "en",
          "baseUrl": "https://animekaitv.to",
          "itemType": 1,
          "version": "0.1.2",
          "sourceCodeLanguage": 1,
        },
      ];
      class DefaultExtension extends MProvider {}
    """.trimIndent()
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.MANGAYOMI_SINGLE_JS,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(js),
    )
    val parsed = com.sujuan.archive.data.engine.VideoSourceEngine.parseMangayomiSingleJs(js, "https://example.com/anikoto.js")
    assertEquals(2, parsed.size)
    assertEquals("AniKoto", parsed[0].name)
    assertTrue(parsed[0].hasCachedCode)
    assertEquals("AnimeKai", parsed[1].name)
  }

  @Test
  fun videoSourceEngine_parsesMacCmsEpisodesAndM3uPlaylist() {
    val eps = com.sujuan.archive.data.engine.VideoSourceEngine.parseMacCmsEpisodes(
      playFrom = "主线M3U8$$\$备用MP4",
      playUrl = "第01集\$https://cdn.test/1.m3u8#第02集\$https://cdn.test/2.m3u8$$\$第01集\$https://bak.test/1.mp4",
    )
    assertEquals(3, eps.size)
    assertEquals("主线M3U8", eps[0].group)
    assertEquals("https://cdn.test/2.m3u8", eps[1].directStreamUrl)
    assertEquals("备用MP4", eps[2].group)

    val m3u = """
      #EXTM3U
      #EXTINF:-1 tvg-logo="https://img.test/a.png" group-title="纪录片",Blender Spring
      https://download.blender.org/demo/movies/Spring/Spring_2019_1080p.mp4
      #EXTINF:-1 group-title="动画",HLS Channel
      https://live.test/stream.m3u8
    """.trimIndent()
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.M3U_PLAYLIST,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(m3u),
    )
    val src = com.sujuan.archive.data.model.VideoSource(id = "m3u:1", name = "测试片单", kind = com.sujuan.archive.data.model.VideoSourceKind.M3U_PLAYLIST)
    val items = com.sujuan.archive.data.engine.VideoSourceEngine.parseM3uPlaylist(m3u, src)
    assertEquals(2, items.size)
    assertEquals("Blender Spring", items[0].title)
    assertEquals("纪录片", items[0].status)
    assertEquals("HLS", items[1].qualityHint)
  }

  @Test
  fun mangayomiJsRuntime_cryptoJsOpenSslAesRoundTripAndHostHtml() {
    val plain = "https://cdn.example.com/master.m3u8?token=abc123"
    val encrypted = com.sujuan.archive.data.engine.MangayomiJsRuntime.encryptAesCryptoJs(plain, "secret-pass")
    assertTrue(encrypted.isNotBlank())
    assertEquals(plain, com.sujuan.archive.data.engine.MangayomiJsRuntime.decryptAesCryptoJs(encrypted, "secret-pass"))

    val cbc = com.sujuan.archive.data.engine.MangayomiJsRuntime.aesCbcTransform("放映室v2", "1234567890123456", "abcdef0123456789", true)
    assertEquals("放映室v2", com.sujuan.archive.data.engine.MangayomiJsRuntime.aesCbcTransform(cbc, "1234567890123456", "abcdef0123456789", false))

    val html = com.sujuan.archive.data.engine.MangayomiJsRuntime.buildHostHtml()
    assertTrue(html.contains("__runMangayomiJob") && html.contains("class MProvider") && html.contains("unpackJs"))
  }

  @Test
  fun videoSourceEngine_normalizesChineseIdnAndPathUrl() {
    val normalized = com.sujuan.archive.data.engine.VideoSourceEngine.normalizeNetworkUrl("https://盒子迷.top/饭太硬")
    assertEquals("https://xn--i8sz35d1yr.top/%E9%A5%AD%E5%A4%AA%E7%A1%AC", normalized)

    val ascii = com.sujuan.archive.data.engine.VideoSourceEngine.normalizeNetworkUrl("https://example.com/api?ac=videolist&pg=1")
    assertEquals("https://example.com/api?ac=videolist&pg=1", ascii)

    assertTrue(com.sujuan.archive.data.engine.VideoSourceEngine.looksLikeVideoSourceUrl("https://盒子迷.top/饭太硬"))
  }

  @Test
  fun videoSourceEngine_unwrapsAndParsesTvBoxConfigAndMultiRepo() {
    // 1. 行首 // 注释明文 JSON
    val commented = """
      // 饭太硬配置示例
      {
        "spider": "https://mirror.test/fan.txt;md5;abc",
        "sites": [
          {"key": "cms_json", "name": "极速资源", "type": 1, "api": "https://cms.test/api.php/provide/vod/"},
          {"key": "cms_xml", "name": "经典XML", "type": 0, "api": "https://xml.test/api.php/provide/vod/at/xml/"},
          {"key": "t4_api", "name": "云端T4", "type": 4, "api": "https://t4.test/spider"},
          {"key": "csp_DouDou", "name": "豆瓣热播", "type": 3, "api": "csp_DouDouGuard"},
          {"key": "csp_Wogg", "name": "玩偶哥哥", "type": 3, "api": "csp_WoggGuard"}
        ],
        "lives": [
          {"name": "央卫直播", "type": 0, "url": "https://live.test/iptv.m3u"}
        ]
      }
    """.trimIndent()
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.TVBOX_CONFIG,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(commented),
    )
    val parsed = com.sujuan.archive.data.engine.VideoSourceEngine.parseTvBoxConfigJson(commented, "https://盒子迷.top/饭太硬")
    assertEquals(6, parsed.sources.size)
    assertEquals(0, parsed.skippedJarSiteCount)
    assertTrue(parsed.sources.any { it.kind == com.sujuan.archive.data.model.VideoSourceKind.MACCMS_JSON })
    assertTrue(parsed.sources.any { it.kind == com.sujuan.archive.data.model.VideoSourceKind.TVBOX_T4 })
    assertTrue(parsed.sources.count { it.kind == com.sujuan.archive.data.model.VideoSourceKind.TVBOX_SPIDER && it.spiderJarUrl.contains("fan.txt") } == 2)
    assertTrue(parsed.sources.any { it.kind == com.sujuan.archive.data.model.VideoSourceKind.M3U_PLAYLIST && it.name.contains("央卫直播") })

    // 2. ** Base64 伪装包解包
    val innerJson = """{"sites":[{"key":"b1","name":"测试CMS","type":1,"api":"https://b1.test/provide/vod/"}]}"""
    val b64 = java.util.Base64.getEncoder().encodeToString(innerJson.toByteArray(Charsets.UTF_8))
    val wrapped = "89504E470D0A1A0A**$b64"
    val unwrapped = com.sujuan.archive.data.engine.VideoSourceEngine.unwrapTvBoxPayload(wrapped)
    assertEquals(innerJson, unwrapped)
    assertEquals(1, com.sujuan.archive.data.engine.VideoSourceEngine.parseTvBoxConfigJson(wrapped).sources.size)

    // 3. 多仓 {"urls":[...]} 识别
    val multiRepo = """{"urls":[{"name":"主线","url":"https://a.test/tv.json"},{"name":"备用","url":"https://b.test/tv.json"}]}"""
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.TVBOX_MULTI_REPO,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(multiRepo),
    )
    val multiParsed = com.sujuan.archive.data.engine.VideoSourceEngine.parseTvBoxConfigJson(multiRepo)
    assertEquals(2, multiParsed.multiRepoUrls.size)
    assertEquals("主线", multiParsed.multiRepoUrls[0].first)
  }

  @Test
  fun videoSourceEngine_parsesTvBoxGenreTxtAndJsonLives() {
    val genreTxt = """
      央视,#genre#
      CCTV-1 综合,https://live.test/cctv1.m3u8
      CCTV-6 电影,https://live.test/cctv6.m3u8
      卫视,#genre#
      湖南卫视,https://live.test/hunan.m3u8
    """.trimIndent()
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.TVBOX_TXT_LIVE,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(genreTxt),
    )
    val src = com.sujuan.archive.data.model.VideoSource(id = "live:1", name = "直播源", kind = com.sujuan.archive.data.model.VideoSourceKind.M3U_PLAYLIST)
    val genreItems = com.sujuan.archive.data.engine.VideoSourceEngine.parseM3uPlaylist(genreTxt, src)
    assertEquals(3, genreItems.size)
    assertEquals("央视", genreItems[0].status)
    assertEquals("CCTV-6 电影", genreItems[1].title)
    assertEquals("卫视", genreItems[2].status)

    val jsonLive = """
      [
        {
          "group": "纪录片轮播",
          "channels": [
            {"name": "自然传奇", "urls": ["https://live.test/nature1.m3u8", "https://live.test/nature2.m3u8"]}
          ]
        }
      ]
    """.trimIndent()
    val jsonItems = com.sujuan.archive.data.engine.VideoSourceEngine.parseM3uPlaylist(jsonLive, src)
    assertEquals(1, jsonItems.size)
    assertEquals("自然传奇", jsonItems[0].title)
    assertEquals("纪录片轮播", jsonItems[0].status)
    assertEquals("2 线", jsonItems[0].qualityHint)
  }

  @Test
  fun bookSourceEngine_detectVerificationReasonAvoidsFalsePositivesOnNormal200() {
    val engine = BookSourceEngine()
    // 正常的中文小说站点 HTTP 200 页面，即便包含“登录 / 注册 / 人机验证”页脚脚本，也绝不能误判为需要验证
    val normalNovelHtml = buildString {
      append("<html><head><title>思兔阅读 - 免费小说网</title></head><body>")
      append("<div class='header'><a href='/login'>登录</a><a href='/register'>注册</a></div>")
      repeat(24) { idx ->
        append("<div class='book-item'><a href='/book/$idx.html'>第${idx}部玄幻大作：从寻找灵脉开始立派修仙</a><p>修仙之法在于养灵根开灵蕊</p></div>")
      }
      append("<footer>如有异常请完成人机验证</footer></body></html>")
    }
    assertEquals(null, engine.detectVerificationReason(200, normalNovelHtml))

    // HTTP 403 / 401 / 503 必须正确识别
    assertTrue(engine.detectVerificationReason(403, "Forbidden")?.contains("403") == true)
    assertTrue(engine.detectVerificationReason(401, "Unauthorized")?.contains("401") == true)
    assertTrue(engine.detectVerificationReason(503, "Service Unavailable")?.contains("503") == true)

    // 明确的 Cloudflare 全页质询短页（HTTP 200）必须识别
    val cfChallenge = "<html><head><title>Just a moment...</title></head><body><div>Checking your browser before accessing... /cdn-cgi/challenge-platform/</div></body></html>"
    assertTrue(engine.detectVerificationReason(200, cfChallenge)?.contains("安全验证") == true)
  }

  @Test
  fun archiveSettings_deserializesLegacyJsonWithV21Defaults() {
    val legacyJson = """{"darkTheme":true,"showShelfGridLines":false,"novelFontSizeSp":20.0}"""
    val settings = BookSourceEngine.lenientJson.decodeFromString(
      com.sujuan.archive.data.model.ArchiveSettings.serializer(),
      legacyJson,
    )
    assertTrue(settings.darkTheme)
    assertEquals(false, settings.showShelfGridLines)
    assertEquals("", settings.lastDiscoverSourceId)
    assertEquals("", settings.lastDiscoverCategory)
    assertEquals("SHELF_3D", settings.lastDiscoverViewTab)
    assertEquals("", settings.lastVideoSourceId)
    assertEquals(0, settings.videoSkipIntroSec)
    assertEquals(0, settings.videoSkipOutroSec)
    assertEquals(false, settings.altCheckAuthor)
    assertEquals(false, settings.altLoadWordCount)
    assertEquals(false, settings.altLoadInfo)
    assertEquals(false, settings.altLoadToc)
  }

  @Test
  fun tvBoxJarRuntime_parsesSpiderSpecZipMagicAndPlayerMultiQualityJson() {
    val (url, md5) = com.sujuan.archive.data.engine.TvBoxJarRuntime.parseSpiderSpec(
      "https://oss.test/fan.jpg;md5;ac71527154c7597edd0ade6af94a3ac1",
    )
    assertEquals("https://oss.test/fan.jpg", url)
    assertEquals("ac71527154c7597edd0ade6af94a3ac1", md5)

    // 伪装 PNG 头 + PK\x03\x04 ZIP 主体裁剪提取
    val fakePngPrefix = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val fakeZip = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(40) { 1 }
    val extracted = com.sujuan.archive.data.engine.TvBoxJarRuntime.extractZipPayload(fakePngPrefix + fakeZip)
    assertTrue(extracted != null && extracted.size == fakeZip.size && extracted[0] == 0x50.toByte())

    // TVBox 多画质数组 + 自定义 header + 外挂字幕 + parse 标记解析
    val playerJson = """
      {
        "parse": 0,
        "url": ["4K 60HZ", "https://cdn.test/4k.m3u8", "1080P", "https://cdn.test/1080.m3u8"],
        "header": {"Referer": "https://wogg.test/", "User-Agent": "okhttp/3.15"},
        "subs": [{"name": "简中", "url": "https://cdn.test/zh.vtt"}]
      }
    """.trimIndent()
    val (streams, needsSniff) = com.sujuan.archive.data.engine.TvBoxJarRuntime.parsePlayerResultJson(playerJson)
    assertEquals(false, needsSniff)
    assertEquals(2, streams.size)
    assertEquals("4K 60HZ", streams[0].quality)
    assertEquals("https://cdn.test/4k.m3u8", streams[0].url)
    assertEquals("https://wogg.test/", streams[0].headers["Referer"])
    assertEquals(1, streams[0].subtitles.size)

    // TVBox homeContent 分类与影片列表解析
    val homeJson = """
      {
        "class": [{"type_id": "1", "type_name": "玩偶电影"}, {"type_id": "2", "type_name": "玩偶剧集"}],
        "list": [{"vod_id": "v100", "vod_name": "闻香识女人", "vod_year": "1992", "vod_remarks": "4K 60HZ", "vod_pic": "https://img.test/p.jpg"}]
      }
    """.trimIndent()
    val src = com.sujuan.archive.data.model.VideoSource(id = "tvbox_sp:1", name = "玩偶哥哥", kind = com.sujuan.archive.data.model.VideoSourceKind.TVBOX_SPIDER)
    val home = com.sujuan.archive.data.engine.TvBoxJarRuntime.parseVodListJson(homeJson, src)
    assertEquals(2, home.categories.size)
    assertEquals("玩偶电影", home.categories[0].name)
    assertEquals(1, home.items.size)
    assertEquals("闻香识女人", home.items[0].title)
    assertEquals("1992", home.items[0].year)
    assertEquals("4K 60HZ", home.items[0].qualityHint)
  }

  @Test
  fun videoSourceEngine_decryptsTvBox2423AesCbcAndLargeImageStarBase64() {
    val plainJson = """{"spider":"https://cdn.test/fan.jar;md5;1234567890abcdef","sites":[{"key":"ok","name":"OK影视站","type":3,"api":"csp_WoGGGuard"}]}"""
    // 构造 TVBox 标准 2423...2324... AES-128-CBC 十六进制加密载荷
    val keyRaw = "ok213key"
    val ivRaw = "1733660000123" // 13位时间戳风格 IV
    val key16 = keyRaw + "0000000000000000".substring(keyRaw.length)
    val iv16 = ivRaw + "0000000000000000".substring(ivRaw.length)
    val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(
      javax.crypto.Cipher.ENCRYPT_MODE,
      javax.crypto.spec.SecretKeySpec(key16.toByteArray(Charsets.UTF_8), "AES"),
      javax.crypto.spec.IvParameterSpec(iv16.toByteArray(Charsets.UTF_8)),
    )
    val encBytes = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    val tvBoxHex = ("\$#$keyRaw#\$").toByteArray(Charsets.UTF_8).toHex() +
      encBytes.toHex() +
      ivRaw.toByteArray(Charsets.UTF_8).toHex()

    assertTrue(tvBoxHex.startsWith("2423"))
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.TVBOX_CONFIG,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(tvBoxHex),
    )
    val directParsed = com.sujuan.archive.data.engine.VideoSourceEngine.parseTvBoxConfigJson(tvBoxHex, "http://ok213.top/tv")
    assertEquals(1, directParsed.sources.size)
    assertEquals("OK影视站", directParsed.sources[0].name)

    // 构造 64KB 伪装 PNG 图片前导 + ** + Base64(内部再嵌套 2423 AES-CBC 密文！)
    val fakePng64k = ByteArray(65536) { 0x33 }.apply {
      this[0] = 0x89.toByte()
      this[1] = 0x50
      this[2] = 0x4E
      this[3] = 0x47
    }
    val nestedB64 = java.util.Base64.getEncoder().encodeToString(tvBoxHex.toByteArray(Charsets.UTF_8))
    val disguisedPayload = fakePng64k + "**$nestedB64".toByteArray(Charsets.UTF_8)
    val extracted = com.sujuan.archive.data.engine.VideoSourceEngine.extractTextFromRawBytes(disguisedPayload)
    val parsedNested = com.sujuan.archive.data.engine.VideoSourceEngine.parseTvBoxConfigJson(extracted, "https://a.nxog.top/m/")
    assertEquals(1, parsedNested.sources.size)
    assertEquals(com.sujuan.archive.data.model.VideoSourceKind.TVBOX_SPIDER, parsedNested.sources[0].kind)
  }

  @Test
  fun videoSourceEngine_supportsNxog111FallbackAndRawNewlinesInJsonStrings() {
    val candidates = com.sujuan.archive.data.engine.VideoSourceEngine.buildMirrorCandidates(
      "https://a.nxog.top/m/?ou=公众号装歌app&mz=index&jar=index&b=双龙",
    )
    assertTrue(candidates.any { it.contains("/m/111.php?") && it.contains("mz=index") })

    // 真实还原双龙 nxog 111.php 中字符串内的裸换行 {"key":"\nconfig",...} 及 site.style
    val rawWithBrokenNewline = "{\n" +
      "\"spider\":\"https://cdn.test/sl.png;md5;abcd\",\n" +
      "\"sites\":[\n" +
      "  {\"key\":\"\nconfig\",\"name\":\"🐲配置｜中心\",\"type\":3,\"api\":\"csp_Config\",\"style\":{\"type\":\"rect\",\"ratio\":1.597}},\n" +
      "  {\"key\":\"wogg\",\"name\":\"🐲玩偶｜4K弹幕\",\"type\":3,\"api\":\"csp_Duopan\"}\n" +
      "]\n}"
    assertEquals(
      com.sujuan.archive.data.engine.DetectedVideoImportKind.TVBOX_CONFIG,
      com.sujuan.archive.data.engine.VideoSourceEngine.detectImportFormat(rawWithBrokenNewline),
    )
    val res = com.sujuan.archive.data.engine.VideoSourceEngine.parseTvBoxConfigJson(rawWithBrokenNewline, "https://a.nxog.top/m/111.php")
    assertEquals(2, res.sources.size)
    assertEquals("🐲配置｜中心", res.sources[0].name)
    assertEquals("rect", res.sources[0].styleType)
    assertTrue(res.sources[0].styleRatio > 1.5f)
  }

  @Test
  fun tvBoxJarRuntime_parsesOvalActionConfigAndInteractiveActionDialogs() {
    val src = com.sujuan.archive.data.model.VideoSource(
      id = "tvbox_sp:pan",
      name = "我的云盘｜我配置",
      kind = com.sujuan.archive.data.model.VideoSourceKind.TVBOX_SPIDER,
    )
    val cloudJson = """
      {
        "style": {"type": "oval", "ratio": 1.0},
        "list": [
          {"vod_id": "", "vod_name": "登入自己网盘", "action": "pan_login"},
          {"vod_id": "clear_uc", "vod_name": "清除优汐Cookie", "vod_tag": "action"},
          {"vod_id": "dir_1", "vod_name": "我的云盘目录", "vod_tag": "folder"}
        ]
      }
    """.trimIndent()
    val home = com.sujuan.archive.data.engine.TvBoxJarRuntime.parseVodListJson(cloudJson, src)
    assertEquals("oval", home.styleType)
    assertEquals(3, home.items.size)
    assertTrue(home.items[0].isAction)
    assertEquals("pan_login", home.items[0].action)
    assertTrue(home.items[1].isAction)
    assertEquals("clear_uc", home.items[1].action)
    assertTrue(home.items[2].isFolder)

    val menuJson = """
      {
        "actionId": "choose_pan",
        "type": "menu",
        "title": "选择网盘",
        "option": [
          {"name": "我的夸父 - 已登录", "action": "quark_cfg"},
          {"name": "我的优汐 - 未登录", "action": "uc_cfg"}
        ]
      }
    """.trimIndent()
    assertTrue(com.sujuan.archive.data.engine.TvBoxJarRuntime.isDeclarativeClientAction(menuJson))
    val parsedMenu = com.sujuan.archive.data.engine.TvBoxJarRuntime.parseActionResponse(menuJson, src)
    assertTrue(parsedMenu.dialog != null)
    assertEquals("选择网盘", parsedMenu.dialog?.title)
    assertEquals(2, parsedMenu.dialog?.options?.size)
    assertEquals("quark_cfg", parsedMenu.dialog?.options?.get(0)?.action)

    val msgResp = com.sujuan.archive.data.engine.TvBoxJarRuntime.parseActionResponse("""{"msg":"已清除优汐Cookie"}""", src)
    assertEquals("已清除优汐Cookie", msgResp.message)
    assertEquals(true, msgResp.shouldRefresh)
  }

  @Test
  fun tvBoxLocalProxyServer_supportsCkHealthCheckPostFormAndOptionsCors() {
    val capturedParams = java.util.concurrent.atomic.AtomicReference<Map<String, String>>(emptyMap())
    val server = com.sujuan.archive.data.engine.TvBoxLocalProxyServer(preferredPort = 0) { params ->
      capturedParams.set(LinkedHashMap(params))
      if (params["do"] == "pushinfo") {
        arrayOf(200, "text/plain; charset=utf-8", "ok:${params["type"]}:${params["val"]}")
      } else {
        null
      }
    }
    server.startIfNeeded()
    val port = server.boundPort()
    assertTrue("本地代理应成功绑定随机端口", port > 0)
    try {
      val client = okhttp3.OkHttpClient()

      // 1. 内置 /proxy?do=ck 健康探针（双龙 Proxy.a() 启动探测）
      client.newCall(
        okhttp3.Request.Builder().url("http://127.0.0.1:$port/proxy?do=ck").get().build(),
      ).execute().use { resp ->
        assertEquals(200, resp.code)
        assertEquals("ok", resp.body?.string())
        assertEquals("*", resp.header("Access-Control-Allow-Origin"))
      }

      // 2. OPTIONS CORS 预检（避免局域网网页推送 Cookie 被跨域拦截）
      client.newCall(
        okhttp3.Request.Builder().url("http://127.0.0.1:$port/proxy?do=pushinfo").method("OPTIONS", null).build(),
      ).execute().use { resp ->
        assertEquals(200, resp.code)
        assertEquals("*", resp.header("Access-Control-Allow-Origin"))
        assertTrue(resp.header("Access-Control-Allow-Methods").orEmpty().contains("POST"))
      }

      // 3. POST application/x-www-form-urlencoded 推送网盘 Cookie
      val formBody = okhttp3.FormBody.Builder()
        .add("type", "quark")
        .add("val", "__pus=demo_cookie_123")
        .build()
      client.newCall(
        okhttp3.Request.Builder().url("http://127.0.0.1:$port/proxy?do=pushinfo").post(formBody).build(),
      ).execute().use { resp ->
        assertEquals(200, resp.code)
        assertEquals("ok:quark:__pus=demo_cookie_123", resp.body?.string())
      }
      val rec = capturedParams.get()
      assertEquals("POST", rec["method"])
      assertEquals("quark", rec["type"])
      assertEquals("__pus=demo_cookie_123", rec["val"])
    } finally {
      server.stop()
    }
  }

  @Test
  fun tvBoxJarRuntime_distinguishesPureDexJarFromNativeSoJarAndFormatsFriendlyErrors() {
    val tmpDir = java.nio.file.Files.createTempDirectory("tvbox_jar_test").toFile()
    try {
      val pureDexJar = java.io.File(tmpDir, "pure_dex.jar")
      java.util.zip.ZipOutputStream(pureDexJar.outputStream()).use { zos ->
        zos.putNextEntry(java.util.zip.ZipEntry("classes.dex"))
        zos.write(ByteArray(128) { 0x64 })
        zos.closeEntry()
      }
      assertEquals(false, com.sujuan.archive.data.engine.TvBoxJarRuntime.hasNativeSharedLibs(pureDexJar))

      val nativeSoJar = java.io.File(tmpDir, "native_so.jar")
      java.util.zip.ZipOutputStream(nativeSoJar.outputStream()).use { zos ->
        zos.putNextEntry(java.util.zip.ZipEntry("classes.dex"))
        zos.write(ByteArray(128) { 0x64 })
        zos.closeEntry()
        zos.putNextEntry(java.util.zip.ZipEntry("assets/arm64-v8a/libguard.so"))
        zos.write(ByteArray(64) { 0x7F })
        zos.closeEntry()
      }
      assertEquals(true, com.sujuan.archive.data.engine.TvBoxJarRuntime.hasNativeSharedLibs(nativeSoJar))

      val qjsErr = com.sujuan.archive.data.engine.TvBoxJarRuntime.friendlySpiderError(
        "csp_Drpy",
        NoClassDefFoundError("com/whl/quickjs/wrapper/QuickJSContext"),
      )
      assertTrue(qjsErr.contains("QuickJS"))
      val linkErr = com.sujuan.archive.data.engine.TvBoxJarRuntime.friendlySpiderError(
        "csp_Guard",
        UnsatisfiedLinkError("dlopen failed"),
      )
      assertTrue(linkErr.contains("原生库"))
    } finally {
      tmpDir.deleteRecursively()
    }
  }

  @Test
  fun hostDeps_proxySignaturesZxingRe2jAndSpiderClientTimeoutsAreReady() {
    com.github.catvod.Proxy.set(9978)
    assertEquals(9978, com.github.catvod.Proxy.port)
    assertEquals("http://127.0.0.1:9978/proxy", com.github.catvod.Proxy.getUrl())
    assertTrue(com.github.catvod.Proxy.getUrl(false).endsWith(":9978/proxy"))

    // 校验宿主 ZXing 可正常生成二维码矩阵（双龙扫码弹窗必需）
    val matrix = com.google.zxing.MultiFormatWriter().encode(
      "https://su.quark.cn/4_eMHBJ?token=test123",
      com.google.zxing.BarcodeFormat.QR_CODE,
      128,
      128,
    )
    assertEquals(128, matrix.width)
    assertEquals(128, matrix.height)

    // 校验宿主 RE2J 正则引擎可用（双龙爬虫必需）
    val m = com.google.re2j.Pattern.compile("quark_(\\d+)").matcher("id=quark_4096")
    assertTrue(m.find())
    assertEquals("4096", m.group(1))

    // 校验 Spider 专用客户端不设全局 callTimeout（避免网盘 4K 拉流 18 秒被掐断）
    val spiderClient = com.sujuan.archive.data.engine.VideoSourceEngine.buildSpiderHttpClient()
    assertEquals(0, spiderClient.callTimeoutMillis)
    assertTrue(spiderClient.readTimeoutMillis >= 30_000)
  }

  @Test
  fun v250_resilientBookClientAndIndependentNovelComicSettingsAreCompatible() {
    // 1. 书源默认客户端启用连接失败自动重试 + 宽裕连接超时 + 宽松 TLS 信任，避免好源因证书/IPv6误判失效
    val bookClient = BookSourceEngine.defaultHttpClient()
    assertTrue(bookClient.retryOnConnectionFailure)
    assertTrue(bookClient.connectTimeoutMillis >= 8_000)
    assertTrue(bookClient.readTimeoutMillis >= 12_000)

    // 2. 老版本 settings.json 升级到 v2.5.0（小说/漫画独立文库记忆）无损兼容
    val legacySettings = BookSourceEngine.lenientJson.decodeFromString(
      com.sujuan.archive.data.model.ArchiveSettings.serializer(),
      """{"lastDiscoverSourceId":"https://novel.test","lastDiscoverCategory":"玄幻"}""",
    )
    assertEquals("NOVEL", legacySettings.lastDiscoverChannel)
    assertEquals("https://novel.test", legacySettings.lastDiscoverSourceId)
    assertEquals("", legacySettings.lastDiscoverComicSourceId)
  }

  @Test
  fun v260_appUpdateManifestAndSemverParsingWorks() {
    assertTrue(com.sujuan.archive.data.engine.AppUpdateEngine.compareSemver("2.6.0", "2.5.0") > 0)
    assertEquals(0, com.sujuan.archive.data.engine.AppUpdateEngine.compareSemver("2.6.0", "2.6.0"))
    assertTrue(com.sujuan.archive.data.engine.AppUpdateEngine.compareSemver("2.5.9", "2.6.0") < 0)

    val manifest = kotlinx.serialization.json.Json.parseToJsonElement(
      """
      {
        "repo": "wuyou1212/library",
        "updatedAt": "2026-12-09T17:00:00Z",
        "android": {
          "versionName": "2.7.0",
          "versionCode": 15,
          "downloadUrl": "https://github.com/wuyou1212/library/releases/download/latest/LibraryArchive-Android-v2.7.0.apk",
          "sizeBytes": 22500000,
          "notes": "修复若干问题并优化体验"
        }
      }
      """.trimIndent(),
    ) as kotlinx.serialization.json.JsonObject
    val parsed = com.sujuan.archive.data.engine.AppUpdateEngine.parseManifestJson(manifest, "2.6.0", 14)
    assertTrue(parsed.hasUpdate)
    assertEquals("2.7.0", parsed.versionName)
    assertEquals(15, parsed.versionCode)
    assertTrue(parsed.downloadUrl.endsWith(".apk"))

    val same = com.sujuan.archive.data.engine.AppUpdateEngine.parseManifestJson(manifest, "2.7.0", 15)
    assertEquals(false, same.hasUpdate)
  }
}
