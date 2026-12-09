package com.sujuan.archive.data.engine

import com.sujuan.archive.data.model.AggregatedSearchBook
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.SearchMatchMode
import com.sujuan.archive.data.model.SearchSortMode
import org.jsoup.parser.Parser

/**
 * 全网搜索相关性评分、简繁归一化、同名多源聚合、全网换源精准匹配与前端模板噪声清洗工具。
 */
object SearchRelevance {

  private val mustacheNoise = Regex("\\{\\{[^{}]{1,80}\\}\\}|\\$\\{[^{}]{1,80}\\}|<%[\\s\\S]{0,80}?%>")
  private val bracketGroup = Regex("[（(【\\[]([^）)】\\]]{2,32})[）)】\\]]")
  private val editionSuffix = Regex(
    "(（[^）]{1,28}）|\\([^)]{1,28}\\)|【[^】]{1,22}】|\\[[^\\]]{1,22}\\]|精校版?|全本|完结版?|无删减|完整版|未删节|txt|全集)$",
    RegexOption.IGNORE_CASE,
  )
  private val stripPunct = Regex("[\\s\\u3000\\u00A0《》「」『』【】\\[\\]()（）:：·•\\-—_.,，。!！?？'\"“”‘’、~～/\\\\]+")
  private val trailingEdgePunct = Regex("^[,，、;；·•/|\\s]+|[,，、;；·•/|\\s]+$")
  private val authorPrefix = Regex("^(作\\s*者|著|文|编著|绘|原作|漫画|Author|@)\\s*[:：/@]?\\s*", RegexOption.IGNORE_CASE)
  private val htmlBreakTag = Regex("(?i)<br\\s*/?>|</p>|</div>|</li>|<p\\b[^>]*>")
  private val htmlAnyTag = Regex("<[a-zA-Z!/][^>]{0,120}>")
  private val htmlEntityHint = Regex("&(?:#\\d{2,6}|#x[0-9a-fA-F]{2,5}|nbsp|amp|lt|gt|quot|apos|ldquo|rdquo|hellip|mdash);")
  private val placeholderAuthors = setOf("", "未知", "未知作者", "佚名", "无", "null", "none", "unknown", "网络作者")

  /** 高频小说/漫画繁体→简体映射表，确保 `當時間靜止後` 与 `当时间静止后` 精确匹配 */
  private val tradToSimpMap: Map<Char, Char> by lazy {
    val trad =
      "當時間靜後轉異劍龍國學書錄傳記戰滅獵進擊戀愛夢靈聖術師門開關變終歸覺復蘇殺惡華風雲電飛機鐵銀紅藍綠黃殘斷絕雙獨萬億歲歷經緯觀測話說語讀寫畫網絡線紀統續結級總編織繪體頭臉聲聽見視觸動實際過還這個們為與從遠連選遺邊達運遊戲歡樂氣溫濕燈燒燼貓獸鳥魚蟲樹葉藥島嶺峽層廳廣廢廟廠庫強張彈徵徹懷懼應態慘慣憑願戶執報場壞壓壘處備夠奪獎奮婦媽嬌寶寵審專尋對導將爾塵盡屆屬幣幫幹幾裝裡補製複襲親訂計訊討訓託設許訴診証證評詞詢試詩誠誅詳認誕誘誤課誰調談請論謀謎謝講謠護譽讓議財貧貨販貪貫責貴買貸費貼貿賀資賈賊賓賞賢賣質賬賭賴賺購賽贊贈贏趕趙跡躍車軌軍軒軟較載輕輪輯輸轟辭農遲遷鄰鄉醫釀釋鐘鋼錢錯錦鎖鎮鏡鏈閃閉問閒聞閩閣閱閻隊陽陰陣階陸陳險隨隱隻難離霧響頁頂項順須預頑頓領頻顆題額顏顛類顧顯飯飲飾飽餅養館餘驅駐駕駛駝罵騎騙騷驗驚驛髮鬧鬱魯鮮鯨鳳鳴鴉鴨鴻鵝鶴鷹鹽麗麥麵點黨齊齒齡龜無來無會麼沒發現實點樣點東東西麼業義樂書亂爭亞產親億僅從會傳傷倫偽體餘俠侶偵側僑傑備傢傳優償儲兒兌黨蘭共關興養內兩冊寫軍農冠決況凍凈凜鳳憑凱別刪劃創劇劉則剛剝劍劑勸辦動務勝勞勢勤勵區協單賣衛卻卷廠廳歷厲壓厭參雙發變敘疊葉號嘆嚇嗎君啟吳員詠喚喪單嚴嘴嚇圍園國圖團聖場塊堅執培基堂報壓壘壞壟壯聲處夢夠夥夾奪奮婦媽嬌學寧實審寫寬寶寵對尋導專將層屬崗島嶽嶺峽幣帥師帳帶幫幹幾廣庫應廢廟開異棄張強彈歸錄當影往征待徑從復微德徹心憂憶懷戀態惡惱慘慣憲應懼懸戲戶戰截戲拋護報擔據擬擠擴擺擾攝攤敗敘敵數整斂斷無時晉晝暈暉暫曉曆書會東極構槍標樓機檢權次歡歐欲歲歷歸殘毀殺氣漢決沒沖況溫準滅漲漢滿漸潔潛潮澤濱灣燈災為燒煙熱燃愛爺牆牘獄獨獵獎獻現理瑪環電畫異發監盡盤盧眾睜睜眼確碼禮社祖神禦離種稱積穩窮竊競筆箋簡籌簽籍紅約級紀納紛紙紋純紗組細終結絕絡給統絲經綜綠維綱網緊緒線緣編緩締緯練縣縮縱總績繁織繕繪繼續羅罷罰罵義習翹翻老聖聞聯聲職聽肅脅脈脫腦腳腫腸膚膠臉臘臨臺與興舉舊艙艦艱艷藝節芻葉著萬落葉蒼蓋蓮蔣藍藥蘇蘭處虛號虧蟲蝕螞螢衛衝表裝裡補製複襲見觀規視覽覺親角解觸言訂計訊討記設許訴診證評詞詢試詩誠話詳認誕語誤說請誰課調談論謀謎謝謹謠證識譜警譯議護譽讀變讓讚谷豐貝貞負財貢貧貨販貪貫責貴買費貼貿賀資賊賓賞賢賣質賬賭賴賺購賽贊贈贏趕起跡躍踐車軌軍軟較載輕輪輯輸轉轟辦辭辯農邊達違遠適選遺還邁鄰鄭鄉醬釀釋裡重野量針釘釣鈣鈍鐘鋼錄錢錦錯鍋鍵鍛鎖鎮鏡長門閃閉開閏閒間閱關隊階陽陰陣際陸陳險隨隱隻雄雅集離難雲電霧露靈靜響頁頂項順須預頑頓領頭頻顆題額顏願類顧顯風飛飢飯飲飾飽餅養餐館馬馭馳駁駐駕駛駝騎騙騷驅驗驚驛骨體高髮鬧鬱魚魯鮮鯨鳥鳳鳴鴉鴨鴻鵝鶴鷹麥麵黃點黨齊齒齡龍龜"
    val simp =
      "当时间静后转异剑龙国学书录传记战灭猎进击恋爱梦灵圣术师门开关变终归觉复苏杀恶华风云电飞机铁银红蓝绿黄残断绝双独万亿岁历经纬观测话说语读写画网络线纪统续结级总编织绘体头脸声听见视触动实际过还这个们为与从远连选遗边达运游戏欢乐气温湿灯烧烬猫兽鸟鱼虫树叶药岛岭峡层厅广废庙厂库强张弹征彻怀惧应态惨惯凭愿户执报场坏压垒处备够夺奖奋妇妈娇宝宠审专寻对导将尔尘尽届属币帮干几装里补制复袭亲订计讯讨训托设许诉诊证证评词询试诗诚诛详认诞诱误课谁调谈请论谋谜谢讲谣护誉让议财贫货贩贪贯责贵买贷费贴贸贺资贾贼宾赏贤卖质账赌赖赚购赛赞赠赢赶赵迹跃车轨军轩软较载轻轮辑输轰辞农迟迁邻乡医酿释钟钢钱错锦锁镇镜链闪闭问闲闻闽阁阅阎队阳阴阵阶陆陈险随隐只难离雾响页顶项顺须预顽顿领频颗题额颜颠类顾显饭饮饰饱饼养馆余驱驻驾驶驼骂骑骗骚验惊驿发闹郁鲁鲜鲸凤鸣鸦鸭鸿鹅鹤鹰盐丽麦面点党齐齿龄龟无来无会么没发现实点样点东东西么业义乐书乱争亚产亲亿仅从会传伤伦伪体余侠侣侦侧侨杰备家传优偿储儿兑党兰共关兴养内两册写军农冠决况冻净凛凤凭凯别删划创剧刘则刚剥剑剂劝办动务胜劳势勤励区协单卖卫却卷厂厅历厉压厌参双发变叙叠叶号叹吓吗君启吴员咏唤丧单严嘴吓围园国图团圣场块坚执培基堂报压垒坏垄断声处梦够伙夹夺奋妇妈娇学宁实审写宽宝宠对寻导专将层属岗岛岳岭峡币帅师帐带帮干几广库应废庙开异弃张强弹归录当影往征待径从复微德彻心忧忆怀恋态恶恼惨惯宪应惧悬戏户战截戏抛护报担据拟挤扩摆扰摄摊败叙敌数整敛断无时晋昼晕晖暂晓历书会东极构枪标楼机检权次欢欧欲岁历归残毁杀气汉决没冲况温准灭涨汉满渐洁潜潮泽滨湾灯灾为烧烟热燃爱爷墙牍狱独猎奖献现理玛环电画异发监尽盘卢众睁睁眼确码礼社祖神御离种称积稳穷窃竞笔笺简筹签籍红约级纪纳纷纸纹纯纱组细终结绝络给统丝经综绿维纲网紧绪线缘编缓缔纬练县缩纵总绩繁织缮绘继续罗罢罚骂义习翘翻老圣闻联声职听肃胁脉脱脑脚肿肠肤胶脸腊临台与兴举旧舱舰艰艳艺节刍叶著万落叶苍盖莲蒋蓝药苏兰处虚号亏虫蚀蚂萤卫冲表装里补制复袭见观规视览觉亲角解触言订计讯讨记设许诉诊证评词询试诗诚话详认诞语误说请谁课调谈论谋谜谢谨谣证识谱警译议护誉读变让赞谷丰贝贞负财贡贫货贩贪贯责贵买费贴贸贺资贼宾赏贤卖质账赌赖赚购赛赞赠赢赶起迹跃践车轨军软较载轻轮辑输转轰办辞辩农边达违远适选遗还迈邻郑乡酱酿释里重野量针钉钓钙钝钟钢录钱锦错锅键锻锁镇镜长门闪闭开闰闲间阅关队阶阳阴阵际陆陈险随隐只雄雅集离难云电雾露灵静响页顶项顺须预顽顿领头频颗题额颜愿类顾显风飞饥饭饮饰饱饼养餐馆马驭驰驳驻驾驶驼骑骗骚驱验惊驿骨体高发闹郁鱼鲁鲜鲸鸟凤鸣鸦鸭鸿鹅鹤鹰麦面黄点党齐齿龄龙龟"
    val len = minOf(trad.length, simp.length)
    val map = HashMap<Char, Char>(len)
    for (i in 0 until len) {
      if (trad[i] != simp[i]) map[trad[i]] = simp[i]
    }
    map
  }

  /** 将常见繁体汉字转为简体，用于跨繁简书源的精准搜索与同名换源 */
  fun toSimplified(raw: String): String {
    if (raw.isEmpty()) return raw
    var changed = false
    val chars = raw.toCharArray()
    for (i in chars.indices) {
      val mapped = tradToSimpMap[chars[i]]
      if (mapped != null) {
        chars[i] = mapped
        changed = true
      }
    }
    return if (changed) String(chars) else raw
  }

  /**
   * 清洗网页提取结果中未渲染的 Vue/Mustache 占位符（如 `{{item.title}} {{item.title}} 炎拳` -> `炎拳`）。
   */
  fun sanitizeText(raw: String): String {
    if (raw.isBlank()) return ""
    return mustacheNoise.replace(raw, " ")
      .replace('\u00A0', ' ')
      .replace('\u3000', ' ')
      .replace(Regex("\\s+"), " ")
      .trim()
  }

  /**
   * 清洗简介与 JSON 正文中的 HTML 换行标签（如 `<br> <br>`、`</p>`）及常见 HTML 实体，
   * 彻底修复简介里直接露出 `<br> <br> 白手起家...` 的问题。
   */
  fun sanitizeRichText(raw: String, preserveLineBreaks: Boolean = true): String {
    if (raw.isBlank()) return ""
    var s = mustacheNoise.replace(raw, " ")
      .replace("\r\n", "\n")
      .replace('\r', '\n')
    val hasHtml = htmlBreakTag.containsMatchIn(s) || htmlAnyTag.containsMatchIn(s) || htmlEntityHint.containsMatchIn(s)
    if (hasHtml) {
      if (s.contains("&lt;", ignoreCase = true) || s.contains("&#60;")) {
        s = Parser.unescapeEntities(s, false)
      }
      s = htmlBreakTag.replace(s, if (preserveLineBreaks) "\n" else " ")
      s = htmlAnyTag.replace(s, "")
      s = Parser.unescapeEntities(s, false)
    }
    s = s.replace('\u00A0', ' ').replace('\u3000', ' ')
    return if (preserveLineBreaks) {
      s.split('\n')
        .map { it.replace(Regex("[ \\t]+"), " ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
    } else {
      s.replace(Regex("\\s+"), " ").trim()
    }
  }

  /** 清洗分类/状态标签末尾多余的逗号与分隔符（如 `都市,` -> `都市`） */
  fun sanitizeTag(raw: String): String {
    val s = sanitizeText(raw)
    return trailingEdgePunct.replace(s, "").trim()
  }

  fun isTemplatePlaceholder(raw: String): Boolean {
    val t = raw.trim()
    if (t.isEmpty()) return true
    if (t.contains("{{") && t.contains("}}")) {
      return sanitizeText(t).isEmpty()
    }
    return false
  }

  fun sanitizeAuthor(raw: String): String {
    val s = sanitizeText(raw)
    return trailingEdgePunct.replace(authorPrefix.replace(s, ""), "").trim()
  }

  /** 标准化文本（繁转简、小写、去空格与标点） */
  fun normalize(raw: String): String {
    val cleaned = toSimplified(sanitizeText(raw)).lowercase()
    return stripPunct.replace(cleaned, "")
  }

  /** 提取核心书名（去版本/双语括号副标，并繁转简） */
  fun normalizeCoreTitle(raw: String): String {
    var s = sanitizeText(raw).trim()
    repeat(2) {
      val next = editionSuffix.replace(s, "").trim()
      if (next.length >= 2) s = next
    }
    return normalize(s)
  }

  /**
   * 为双语/繁简混合标题提取最佳搜索关键词（如 `當時間靜止後(当时间静止后)` -> `当时间静止后`），
   * 解决全网换源搜繁体双标题命中率为 0 的问题。
   */
  fun bestSwapQuery(rawTitle: String): String {
    val clean = sanitizeText(rawTitle)
    val mainBeforeBracket = editionSuffix.replace(clean, "").trim()
    val mainSimp = toSimplified(mainBeforeBracket)
    // 如果括号里正好是主标题的简体译名（或中文译名），优先使用简体干净词
    val inside = bracketGroup.find(clean)?.groupValues?.get(1)?.trim()
    if (!inside.isNullOrBlank()) {
      val inNorm = normalize(inside)
      val mainNorm = normalize(mainBeforeBracket)
      if (inNorm == mainNorm && inNorm.isNotEmpty()) {
        return inside.takeIf { toSimplified(it) == it } ?: mainSimp
      }
    }
    return mainSimp.ifBlank { toSimplified(clean) }
  }

  fun isMeaningfulAuthor(author: String): Boolean {
    val a = normalize(sanitizeAuthor(author))
    return a.isNotEmpty() && a !in placeholderAuthors
  }

  fun scoreBook(
    book: BookItem,
    query: String,
    mode: SearchMatchMode = SearchMatchMode.SMART,
    sourceWeight: Int = 0,
  ): Int {
    val qNorm = normalize(query)
    if (qNorm.isEmpty()) return 1

    val titleNorm = normalize(book.title)
    val titleCore = normalizeCoreTitle(book.title)
    val authorNorm = normalize(sanitizeAuthor(book.author))

    if (titleNorm.isEmpty()) return 0

    val textScore = when (mode) {
      SearchMatchMode.EXACT_TITLE -> {
        when {
          titleNorm == qNorm -> 1000
          titleCore == qNorm -> 940
          titleNorm.startsWith(qNorm) && titleNorm.length <= qNorm.length + 8 -> 780
          titleNorm.contains(qNorm) -> 660
          else -> 0
        }
      }
      SearchMatchMode.AUTHOR_ONLY -> {
        when {
          authorNorm.isEmpty() -> 0
          authorNorm == qNorm -> 1000
          authorNorm.contains(qNorm) -> 800
          qNorm.length >= 2 && qNorm.contains(authorNorm) && authorNorm.length >= 2 -> 600
          else -> 0
        }
      }
      SearchMatchMode.SMART, SearchMatchMode.RAW_ALL -> {
        computeSmartTextScore(qNorm, query, titleNorm, titleCore, authorNorm, book.description)
      }
    }

    if (textScore == 0) {
      return if (mode == SearchMatchMode.RAW_ALL) 1 else 0
    }

    var quality = 0
    if (!book.coverUrl.isNullOrBlank() || !book.coverDrawableName.isNullOrBlank() || !book.coverFilePath.isNullOrBlank()) {
      quality += 24
    }
    if (book.latestChapter.isNotBlank()) quality += 10
    if (book.description.length > 15) quality += 6
    if (isMeaningfulAuthor(book.author)) quality += 5
    quality += (sourceWeight / 10).coerceIn(0, 15)

    return textScore + quality
  }

  private fun computeSmartTextScore(
    qNorm: String,
    rawQuery: String,
    titleNorm: String,
    titleCore: String,
    authorNorm: String,
    description: String,
  ): Int {
    return when {
      titleNorm == qNorm -> 1000
      titleCore == qNorm -> 940
      titleNorm.startsWith(qNorm) -> 780 - ((titleNorm.length - qNorm.length).coerceAtMost(16) * 4)
      titleCore.startsWith(qNorm) -> 740 - ((titleCore.length - qNorm.length).coerceAtMost(16) * 4)
      titleNorm.contains(qNorm) -> 640 - ((titleNorm.length - qNorm.length).coerceAtMost(20) * 3)
      authorNorm.isNotEmpty() && authorNorm == qNorm -> 560
      authorNorm.isNotEmpty() && authorNorm.contains(qNorm) -> 480
      titleCore.length >= 2 && qNorm.contains(titleCore) &&
        titleCore.length.toFloat() / qNorm.length >= 0.45f -> 430
      else -> {
        val tokens = toSimplified(rawQuery).trim().lowercase()
          .split(Regex("\\s+"))
          .map { stripPunct.replace(it, "") }
          .filter { it.isNotEmpty() }
        if (tokens.size >= 2) {
          val hitCount = tokens.count { tok -> titleNorm.contains(tok) || authorNorm.contains(tok) }
          if (hitCount == tokens.size) return 520
          if (hitCount >= (tokens.size + 1) / 2 && hitCount >= 1) return 260 + hitCount * 40
        }

        if (qNorm.length >= 3) {
          val lcs = longestCommonSubstringLength(qNorm, titleNorm)
          val ratio = lcs.toFloat() / qNorm.length
          if (lcs >= 3 && ratio >= 0.48f) {
            return (220 + (ratio * 240).toInt()).coerceAtMost(450)
          }
          val qChars = qNorm.toSet()
          val matchedChars = qChars.count { it in titleNorm }
          val charRatio = matchedChars.toFloat() / qChars.size
          if (matchedChars >= 3 && charRatio >= 0.68f && lcs >= 2) {
            return (160 + (charRatio * 180).toInt()).coerceAtMost(350)
          }
        } else if (qNorm.length == 2) {
          if (authorNorm.contains(qNorm)) return 460
        }

        if (qNorm.length >= 3 && description.isNotBlank()) {
          val descNorm = normalize(description.take(200))
          if (descNorm.contains(qNorm)) return 90
        }
        0
      }
    }
  }

  fun aggregateAndSort(
    rawBooks: List<BookItem>,
    query: String,
    matchMode: SearchMatchMode,
    sortMode: SearchSortMode,
    sourceWeights: Map<String, Int>,
    aggregateSameTitle: Boolean,
  ): List<AggregatedSearchBook> {
    val scored = rawBooks.mapNotNull { book ->
      val w = sourceWeights[book.sourceId] ?: 0
      val sc = scoreBook(book, query, matchMode, w)
      if (sc <= 0) null else Triple(book, sc, w)
    }

    if (!aggregateSameTitle) {
      val list = scored.mapIndexed { idx, (b, sc, _) ->
        AggregatedSearchBook(
          groupKey = "${b.id}#$idx",
          primary = b,
          variants = listOf(b),
          relevanceScore = sc,
        )
      }
      return sortAggregated(list, sortMode, sourceWeights)
    }

    val buckets = LinkedHashMap<String, MutableList<Triple<BookItem, Int, Int>>>()
    for (entry in scored) {
      val b = entry.first
      val core = normalizeCoreTitle(b.title).ifBlank { normalize(b.title) }
      val authorKey = sanitizeAuthor(b.author).let { if (isMeaningfulAuthor(it)) normalize(it) else "" }
      val mediaKey = b.mediaType.codePrefix
      val exactKey = "$mediaKey|$core|$authorKey"
      val fallbackKey = "$mediaKey|$core|"

      val targetKey = when {
        exactKey in buckets -> exactKey
        authorKey.isEmpty() -> buckets.keys.firstOrNull { it.startsWith("$mediaKey|$core|") } ?: fallbackKey
        fallbackKey in buckets -> {
          val moved = buckets.remove(fallbackKey).orEmpty()
          buckets.getOrPut(exactKey) { mutableListOf() }.addAll(moved)
          exactKey
        }
        else -> exactKey
      }
      buckets.getOrPut(targetKey) { mutableListOf() }.add(entry)
    }

    val aggregated = buckets.entries.map { (key, entries) ->
      val dedupVariants = entries
        .sortedWith(
          compareByDescending<Triple<BookItem, Int, Int>> { hasGoodCover(it.first) }
            .thenByDescending { it.second }
            .thenByDescending { it.third }
            .thenByDescending { it.first.description.length },
        )
        .distinctBy { "${it.first.sourceId}|${it.first.bookUrl}" }

      val best = dedupVariants.first()
      val bestCoverBook = dedupVariants.firstOrNull { hasGoodCover(it.first) }?.first
      val bestAuthor = dedupVariants.firstOrNull { isMeaningfulAuthor(it.first.author) }?.first?.author
      val bestDesc = dedupVariants.maxByOrNull { it.first.description.length }?.first?.description.orEmpty()
      val mergedPrimary = best.first.copy(
        coverUrl = best.first.coverUrl ?: bestCoverBook?.coverUrl,
        coverReferer = if (best.first.coverUrl != null) best.first.coverReferer else bestCoverBook?.coverReferer,
        author = if (isMeaningfulAuthor(best.first.author)) best.first.author else (bestAuthor ?: best.first.author),
        description = best.first.description.ifBlank { bestDesc },
      )
      AggregatedSearchBook(
        groupKey = key,
        primary = mergedPrimary,
        variants = dedupVariants.map { it.first },
        relevanceScore = best.second,
      )
    }

    return sortAggregated(aggregated, sortMode, sourceWeights)
  }

  private fun sortAggregated(
    list: List<AggregatedSearchBook>,
    sortMode: SearchSortMode,
    sourceWeights: Map<String, Int>,
  ): List<AggregatedSearchBook> {
    return when (sortMode) {
      SearchSortMode.RELEVANCE -> list.sortedWith(
        compareByDescending<AggregatedSearchBook> { it.relevanceScore / 80 }
          .thenByDescending { it.sourceCount }
          .thenByDescending { it.relevanceScore },
      )
      SearchSortMode.SOURCE_COUNT -> list.sortedWith(
        compareByDescending<AggregatedSearchBook> { it.sourceCount }
          .thenByDescending { it.relevanceScore },
      )
      SearchSortMode.SOURCE_WEIGHT -> list.sortedWith(
        compareByDescending<AggregatedSearchBook> { sourceWeights[it.primary.sourceId] ?: 0 }
          .thenByDescending { it.relevanceScore },
      )
    }
  }

  /**
   * 全网换源严格判定（内置简繁归一化与双语括号别名支持，绝不混入无关推荐书）。
   */
  fun matchAlternativeScore(
    target: BookItem,
    candidate: BookItem,
    relaxed: Boolean = false,
  ): Int {
    val tFull = normalize(target.title)
    val tCore = normalizeCoreTitle(target.title)
    val tBracket = bracketGroup.find(target.title)?.groupValues?.get(1)?.let { normalize(it) }.orEmpty()
    val cFull = normalize(candidate.title)
    val cCore = normalizeCoreTitle(candidate.title)
    val cBracket = bracketGroup.find(candidate.title)?.groupValues?.get(1)?.let { normalize(it) }.orEmpty()
    if (tCore.isEmpty() || cCore.isEmpty()) return 0

    val tAuthor = normalize(sanitizeAuthor(target.author))
    val cAuthor = normalize(sanitizeAuthor(candidate.author))
    val bothHaveAuthor = isMeaningfulAuthor(target.author) && isMeaningfulAuthor(candidate.author)
    val authorMatch = bothHaveAuthor && (tAuthor == cAuthor || tAuthor.contains(cAuthor) || cAuthor.contains(tAuthor))
    val authorConflict = bothHaveAuthor && !authorMatch

    val tAliases = setOf(tFull, tCore, tBracket).filter { it.isNotEmpty() }
    val cAliases = setOf(cFull, cCore, cBracket).filter { it.isNotEmpty() }
    val titleExact = tAliases.any { it in cAliases }

    if (titleExact) {
      if (!relaxed && tCore.length <= 2 && authorConflict) return 0
      return when {
        authorMatch -> 1000
        !authorConflict -> 880
        else -> 680
      }
    }

    if (relaxed) {
      val containsEachOther =
        (cCore.contains(tCore) && tCore.length >= 2) ||
          (tCore.contains(cCore) && cCore.length >= 2) ||
          (tBracket.length >= 2 && cCore.contains(tBracket))
      if (containsEachOther) {
        if (authorMatch) return 760
        if (!authorConflict) return 540
      }
    }
    return 0
  }

  private fun hasGoodCover(book: BookItem): Boolean {
    if (!book.coverDrawableName.isNullOrBlank() || !book.coverFilePath.isNullOrBlank()) return true
    val u = book.coverUrl?.lowercase() ?: return false
    if (u.isBlank()) return false
    if (u.contains("nocover") || u.contains("noimg") || u.contains("nopic") || u.contains("/logo.")) return false
    return true
  }

  private fun longestCommonSubstringLength(a: String, b: String): Int {
    if (a.isEmpty() || b.isEmpty()) return 0
    val prev = IntArray(b.length + 1)
    var best = 0
    for (i in 1..a.length) {
      var diag = 0
      for (j in 1..b.length) {
        val temp = prev[j]
        if (a[i - 1] == b[j - 1]) {
          val v = diag + 1
          prev[j] = v
          if (v > best) best = v
        } else {
          prev[j] = 0
        }
        diag = temp
      }
    }
    return best
  }
}
