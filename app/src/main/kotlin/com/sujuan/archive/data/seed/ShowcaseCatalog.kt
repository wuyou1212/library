package com.sujuan.archive.data.seed

import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.ChapterContent
import com.sujuan.archive.data.model.ChapterItem
import com.sujuan.archive.data.model.ComicPage
import com.sujuan.archive.data.model.MediaType

/**
 * 预装的 8 册高质量离线示例馆藏（5 部小说 + 3 部漫画），
 * 搭配本地预生成的 2:3 原创插画封面，保证无网络状态下仍能完整体验 3D 书架、小说与漫画阅读器。
 */
object ShowcaseCatalog {

  val discoverCategories = listOf("总人气", "轻小说", "热门漫画", "已完结", "编辑精选")

  val initialBooks: List<BookItem> = listOf(
    BookItem(
      id = "showcase:nv01",
      title = "白昼观测所",
      author = "水泽千寻",
      mediaType = MediaType.NOVEL,
      status = "连载中",
      catalogCode = "NV-01011",
      category = "轻小说",
      tags = listOf("青春", "天文", "日常"),
      description = "在面向太平洋的旧校舍天台，只剩两名部员的天文社用一台黄铜折射望远镜，在正午最刺眼的积雨云背后记录那些只存在三秒钟的「白昼星」。",
      coverDrawableName = "cover_nv_01",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "第 4 章 · 积雨云后的经纬度",
      wordCount = "12.4 万字",
      inShelf = true,
      shelfGroup = "未分类",
      totalChapters = 4,
      lastReadAt = 1796482000000L,
      lastReadChapterIndex = 0,
      lastReadChapterTitle = "第 1 章 · 八月正午的黄铜镜筒",
    ),
    BookItem(
      id = "showcase:nv02",
      title = "雨季的旧书街",
      author = "神保清司",
      mediaType = MediaType.NOVEL,
      status = "已完结",
      catalogCode = "NV-01715",
      category = "编辑精选",
      tags = listOf("治愈", "书店", "微奇幻"),
      description = "梅雨季的石板巷深处，每逢黄昏便会出现一家只收购「夹着未寄出书信」旧书的店铺。年轻店员替来客装订散落的纸页，也悄悄修补被时间淋湿的约定。",
      coverDrawableName = "cover_nv_02",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "终章 · 梅雨放晴的那一天",
      wordCount = "18.6 万字",
      inShelf = true,
      shelfGroup = "未分类",
      totalChapters = 3,
      lastReadAt = 1796470000000L,
      lastReadChapterIndex = 0,
      lastReadChapterTitle = "第 1 章 · 麻绳捆扎的三册诗集",
    ),
    BookItem(
      id = "showcase:nv03",
      title = "灰烬纪元：霜塔",
      author = "白川悠斗",
      mediaType = MediaType.NOVEL,
      status = "连载中",
      catalogCode = "NV-02353",
      category = "轻小说",
      tags = listOf("奇幻", "剑戟", "雪国"),
      description = "在钟摆停滞三百年的北方王都，银发巡塔官伊芙琳独守无字钟楼前的石桥。当第一声微弱的齿轮鸣响穿透大雪，沉睡在灰烬里的旧契约再次苏醒。",
      coverDrawableName = "cover_nv_03",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "第 3 章 · 无字表盘的十二点",
      wordCount = "26.2 万字",
      inShelf = true,
      shelfGroup = "奇幻收藏",
      totalChapters = 3,
    ),
    BookItem(
      id = "showcase:nv04",
      title = "海风车站的最后一班车",
      author = "雨森初夏",
      mediaType = MediaType.NOVEL,
      status = "已完结",
      catalogCode = "NV-03057",
      category = "轻小说",
      tags = listOf("校园", "海滨", "恋爱"),
      description = "沿着海岸线行驶的单节柴油电车，每天只有七班停靠在无人木屋站台。暑假结束前的十七天里，两个总是在末班车前相遇的高中生交换了各自未曾写完的日记。",
      coverDrawableName = "cover_nv_04",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "终章 · 白色灯塔与回程车票",
      wordCount = "15.8 万字",
      inShelf = false,
      totalChapters = 3,
    ),
    BookItem(
      id = "showcase:nv05",
      title = "长安夜巡录",
      author = "沈砚秋",
      mediaType = MediaType.NOVEL,
      status = "连载中",
      catalogCode = "NV-04129",
      category = "编辑精选",
      tags = listOf("古风", "悬疑", "志怪"),
      description = "坊门落锁之后，真正的长安才缓缓醒来。大理寺年轻评事提一盏朱砂纸灯，穿行在垂柳与石拱桥交错的暗渠间，逐一归档史官不愿落笔的异闻卷宗。",
      coverDrawableName = "cover_nv_05",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "第 3 章 · 曲江残月灯",
      wordCount = "31.0 万字",
      inShelf = false,
      totalChapters = 3,
    ),
    BookItem(
      id = "showcase:cm06",
      title = "失重少女的日常",
      author = "高桥柠檬",
      mediaType = MediaType.COMIC,
      status = "连载中",
      catalogCode = "CM-01269",
      category = "热门漫画",
      tags = listOf("校园", "喜剧", "微科幻"),
      description = "每当心情过于雀跃，高二女生小遥的重力就会悄悄归零——连同课桌上的铅笔、粉笔头和纸飞机一起飘向天花板。充满阳光与纸墨香气的轻快校园漫画。",
      coverDrawableName = "cover_cm_06",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "第 2 话 · 数学课上的纸飞机",
      wordCount = "全 2 话试读",
      inShelf = true,
      shelfGroup = "漫画追更",
      totalChapters = 2,
    ),
    BookItem(
      id = "showcase:cm07",
      title = "黑铁机巧师",
      author = "黑泽匠",
      mediaType = MediaType.COMIC,
      status = "连载中",
      catalogCode = "CM-01973",
      category = "热门漫画",
      tags = listOf("蒸汽朋克", "冒险", "机械"),
      description = "在被常春藤占领的玻璃植物温室里，少年修理师唤醒了一具遗忘指令的黄铜人偶。两人带着一把旧扳手，启程寻找造物主留下的最后一张蓝图。",
      coverDrawableName = "cover_cm_07",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "第 2 话 · 玻璃穹顶下的发条声",
      wordCount = "全 2 话试读",
      inShelf = false,
      totalChapters = 2,
    ),
    BookItem(
      id = "showcase:cm08",
      title = "猫街深夜食堂",
      author = "木下素描",
      mediaType = MediaType.COMIC,
      status = "已完结",
      catalogCode = "CM-02818",
      category = "热门漫画",
      tags = listOf("美食", "治愈", "黑白漫"),
      description = "午夜十二点挂起素白暖帘的拉面小摊，吧台尽头永远坐着一只半眯着眼的奶牛猫。一碗热气腾腾的酱油拉面，盛放着晚归人们最安静的心事。",
      coverDrawableName = "cover_cm_08",
      sourceId = "builtin:showcase",
      sourceName = "图书馆馆藏",
      latestChapter = "第 2 话 · 凌晨一点的溏心蛋",
      wordCount = "全 2 话试读",
      isLocal = true,
      localFormat = "DEMO",
      inShelf = true,
      shelfGroup = "未分类",
      totalChapters = 2,
    ),
  )

  /** 预装在「本地」页的 2 本示范档案，直接复刻参考视频 frame_14 的双册立体书架观感 */
  val initialLocalSamples: List<BookItem> = listOf(
    initialBooks[4].copy(
      id = "local_demo:nv05",
      catalogCode = "NV-17930881",
      sourceId = "local:demo",
      sourceName = "本地示范 · TXT",
      isLocal = true,
      localFormat = "DEMO",
      status = "已完结",
      category = "全部书籍",
      inShelf = false,
    ),
    initialBooks[7].copy(
      id = "local_demo:cm08",
      catalogCode = "CM-19839817",
      sourceId = "local:demo",
      sourceName = "本地示范 · CBZ",
      isLocal = true,
      localFormat = "DEMO",
      status = "已完结",
      category = "全部书籍",
      inShelf = false,
    ),
  )

  fun getChapters(book: BookItem): List<ChapterItem> {
    val key = book.id.substringAfter(":")
    return when (key) {
      "nv01" -> listOf(
        ChapterItem(0, "第 1 章 · 八月正午的黄铜镜筒", wordHint = "1.2k 字"),
        ChapterItem(1, "第 2 章 · 海风与赤道仪校准表", wordHint = "1.1k 字"),
        ChapterItem(2, "第 3 章 · 观测日志第三十七页", wordHint = "1.0k 字"),
        ChapterItem(3, "第 4 章 · 积雨云后的经纬度", wordHint = "1.1k 字"),
      )
      "nv02" -> listOf(
        ChapterItem(0, "第 1 章 · 麻绳捆扎的三册诗集", wordHint = "1.1k 字"),
        ChapterItem(1, "第 2 章 · 绣球花与未寄出的信笺", wordHint = "1.0k 字"),
        ChapterItem(2, "终章 · 梅雨放晴的那一天", wordHint = "1.0k 字"),
      )
      "nv03" -> listOf(
        ChapterItem(0, "第 1 章 · 停滞三百年的石桥", wordHint = "1.2k 字"),
        ChapterItem(1, "第 2 章 · 绯色围巾与银刺剑", wordHint = "1.0k 字"),
        ChapterItem(2, "第 3 章 · 无字表盘的十二点", wordHint = "1.0k 字"),
      )
      "nv04" -> listOf(
        ChapterItem(0, "第 1 章 · 无人站台的第七班车", wordHint = "1.1k 字"),
        ChapterItem(1, "第 2 章 · 被海风吹走的草帽", wordHint = "1.0k 字"),
        ChapterItem(2, "终章 · 白色灯塔与回程车票", wordHint = "1.0k 字"),
      )
      "nv05" -> listOf(
        ChapterItem(0, "第 1 章 · 落锁后的朱雀街", wordHint = "1.2k 字"),
        ChapterItem(1, "第 2 章 · 暗渠柳影与旧档簿", wordHint = "1.0k 字"),
        ChapterItem(2, "第 3 章 · 曲江残月灯", wordHint = "1.0k 字"),
      )
      "cm06" -> listOf(
        ChapterItem(0, "第 1 话 · 下午三点的零重力", wordHint = "4 页", isComic = true),
        ChapterItem(1, "第 2 话 · 数学课上的纸飞机", wordHint = "4 页", isComic = true),
      )
      "cm07" -> listOf(
        ChapterItem(0, "第 1 话 · 被蕨类覆盖的苏醒", wordHint = "4 页", isComic = true),
        ChapterItem(1, "第 2 话 · 玻璃穹顶下的发条声", wordHint = "4 页", isComic = true),
      )
      "cm08" -> listOf(
        ChapterItem(0, "第 1 话 · 素白暖帘后的奶牛猫", wordHint = "4 页", isComic = true),
        ChapterItem(1, "第 2 话 · 凌晨一点的溏心蛋", wordHint = "4 页", isComic = true),
      )
      else -> listOf(ChapterItem(0, "第 1 章 · 馆藏试读"))
    }
  }

  fun getChapterContent(book: BookItem, chapter: ChapterItem): ChapterContent {
    val key = book.id.substringAfter(":")
    if (book.mediaType == MediaType.COMIC) {
      return buildComicDemoChapter(book, chapter)
    }
    val body = when (key) {
      "nv01" -> listOf(
        "八月的风穿过天台铁栏杆时，总带着一点港口防波堤的咸味。水泥地面被晒得微微发白，风速仪的三只铝制小碗在蓝得发亮的空气里匀速旋转。",
        "「又偏了零点三度。」夏目把微调旋钮往回拨了半格，黄铜镜筒在阳光下映出一道细长的光边，「不过今天的透明度比上周二好太多了。」",
        "我低头在方格观测簿上写下日期、气压与风向。普通人以为天文社只属于深夜，可这间即将被裁撤的社团早在三年前就改成了白昼活动——原因是旧校舍晚上六点准时落锁，钥匙锁在教务处的铁皮柜里。",
        "「其实白天也能看见星星的，」她站直身子，按住被风掀起的黑发，目光越过远处的白色小镇和泛着碎银光的海面，「只要提前算准赤经和赤纬，避开太阳，金星、天狼星，甚至大角星都安静地悬在云层后面。」",
        "远处巨大的积雨云像一座正在缓慢生长的雪山，顶部在平流层边缘晕开柔和的绒边。我凑近目镜，在刺眼又澄澈的钴蓝色视野正中，真的看见了一粒几乎要被日光吞没的银白色针尖。",
        "它不闪烁，也没有夜晚那样喧闹的群星作陪，只是固执地停在十字丝交点上，证明自己从未离开。",
        "「记好了吗？」她笑着问。",
        "「嗯，」我在编号栏里写下 NV-01011，又在行末画下一个极小的实心方块作为收口，「十三点十四分，天穹晴朗，白昼星一颗，确认在位。」",
        "【提示】当前为《${book.title}》离线馆藏试读章节（${chapter.title}）。点击顶栏搜索或前往「我的 → 书源管理」，即可使用内置公开源或一键导入主流 Legado 精品书源搜索全网小说与漫画。",
      )
      "nv02" -> listOf(
        "梅雨连着下了第六天，石板路像一块擦得发亮的青灰色砚台，把两侧木格书店的暖黄灯光拉成一条条摇晃的倒影。",
        "我撑起透明的乙烯基雨伞，把用粗麻绳捆紧的三册旧诗集抱在风衣前襟下。墙根处几丛淡蓝与浅紫的绣球花沉甸甸地垂着，水珠沿着花瓣边缘滚落，敲在伞面上发出细碎而均匀的沙沙声。",
        "店长常说，一本旧书最值钱的地方往往不在初版年份，也不在作者签名，而在夹在第一百页与第一百零一页之间的那张车票、干花，或者半截写到一半便折起来的信笺。",
        "推开木门时，门楣上的黄铜小铃响了一声。烘干机吹出旧纸与雪松混合的温暖气味，窗外的暮色蓝得像刚稀释过的群青水彩。",
        "我在柜台灯下解开麻绳，翻开最上面那本素白封套的诗集。扉页右下角印着工整的馆藏编号，而在目录之后，果然安静地躺着一枚淡米色信封——邮票尚未盖戳，收件人一栏只写着「给下一次放晴的人」。",
        "【提示】当前为《${book.title}》离线馆藏试读章节（${chapter.title}）。你可在阅读设置中自由切换素纸、宣纸、冷灰、夜墨四种纸色，并调节字号、行距与页边距。",
      )
      "nv03" -> listOf(
        "雪是从黎明前开始落的。石桥护栏上的青苔早已被厚霜裹住，桥下河水结着半透明的薄冰，映出北方王都苍白的天色。",
        "伊芙琳在桥心停下脚步，将绯色羊毛围巾往领口拢了拢。她右手轻握银质细剑的镂空护手，剑尖斜斜指向积雪未满的石阶。",
        "在她身后，那座比城墙还要高出三倍的哥特式钟楼沉默地矗立在雾霭里。巨大的圆形表盘上没有任何数字，两根精铁指针在三百年前停在了十点零八分，从此王都的冬天便再也没有真正离开过。",
        "咔哒。",
        "极轻的一声，仿佛一枚生锈的铜齿终于松开了咬合。正在飘落的雪片似乎在半空中停顿了半拍。伊芙琳抬起眼，浅灰蓝色的瞳孔望向钟楼顶端。",
        "「看来，」她低声说，「守桥人的休假结束了。」",
        "【提示】当前为《${book.title}》离线馆藏试读章节（${chapter.title}）。支持通过「本地」页导入你的 `.txt` 或 `.epub` 电子书全本。",
      )
      "nv04" -> listOf(
        "木质站台只有两张长椅、一排漆成浅灰的铁栏杆，以及一块被海风吹得微微褪色的时刻表。栏杆外面什么遮挡也没有，整片太平洋像铺开的蓝绿色绸缎，在午后阳光里闪烁着密密麻麻的光斑。",
        "远远的海岬上立着一座白色灯塔，小得像谁忘在天际线上的一枚粉笔头。",
        "「喂，再发呆的话，下一班车要等两个小时哦。」",
        "我回过神时，她正站在站台尽头，一只手按住差点被海风卷走的草帽，蓝色缎带在日光里轻轻扬起。她回头微笑的瞬间，远处铁轨传来低沉而规律的震动声——单节柴油电车正绕过山崖缓缓驶来。",
        "十七天后的新学期，这座没有检票员的车站就会从我们的通勤路线上消失。但那一刻，我忽然觉得夏天还可以再长一点。",
        "【提示】当前为《${book.title}》离线馆藏试读章节（${chapter.title}）。",
      )
      else -> listOf(
        "暮鼓三千声落尽，朱雀大街两侧的坊门依次合拢。白日里车马喧嚣的西市很快沉入一片水墨般的寂静，只剩运河上的拱桥还浮着一层薄薄的月雾。",
        "沈砚秋提着那盏朱砂纸灯踏上石阶。暖红的灯火在青灰色的夜色里晕开一小圈光亮，映出垂柳细长的枝条和桥洞下轻轻晃动的弯月倒影。",
        "袖中那卷刚从大理寺暗库调出的旧档簿还带着沉水香的微凉气息。上面既无苦主姓名，也无问罪条文，只在末尾用蝇头小楷批了八个字：",
        "「残月渡桥，见灯莫问。」",
        "他走到桥顶，举灯照向水面。波纹轻荡，桥下竟缓缓浮起一页未曾浸湿的素白宣纸。",
        "【提示】当前为《${book.title}》离线馆藏试读章节（${chapter.title}）。你可以在全网搜索中直接检索「红楼梦」「西游记」「聊斋志异」等体验中文维基文库真实在线阅读。",
      )
    }
    return ChapterContent(
      chapterTitle = chapter.title,
      paragraphs = body,
      isDemoContent = true,
    )
  }

  private fun buildComicDemoChapter(book: BookItem, chapter: ChapterItem): ChapterContent {
    val cover = book.coverDrawableName
    val pages = when (book.id.substringAfter(":")) {
      "cm06" -> listOf(
        ComicPage(0, drawableName = cover, demoCaption = "${chapter.title} · 扉页彩插"),
        ComicPage(
          1,
          demoCaption = "PAGE 02 / 04 · 午后教室",
          demoPanels = listOf(
            "【远景 · 窗边课桌】\n阳光斜斜照过黑板，电风扇咔哒咔哒地转着。",
            "【特写 · 悬浮的铅笔】\n「咦……小遥，你的自动铅笔是不是离开桌面三厘米了？」",
            "【横幅 · 失重瞬间】\n「糟糕！刚才听说今天体育课自由活动，一不小心太开心了——」",
          ),
        ),
        ComicPage(
          2,
          demoCaption = "PAGE 03 / 04 · 天花板视角",
          demoPanels = listOf(
            "【俯视 · 教室全貌】\n笔记本、橡皮和两架纸飞机排着队贴着日光灯管飘过。",
            "【双格对话】\n前排同学冷静地伸出直尺勾住她的书包带：「先降落，班主任快走到走廊了。」",
            "【小格 · 偷笑】\n「从上面看，大家涂鸦的课本一目了然呢。」",
          ),
        ),
        ComicPage(
          3,
          demoCaption = "PAGE 04 / 04 · 本话完",
          demoPanels = listOf(
            "【定格 · 落地】\n下课铃敲响，纸飞机穿过敞开的窗户滑向湛蓝天空。",
            "【提示】\n可前往「搜索」使用内置 MangaDex 漫画源在线阅读真实高清漫画，或在「本地」导入 .cbz / .zip 漫画包。",
          ),
        ),
      )
      "cm07" -> listOf(
        ComicPage(0, drawableName = cover, demoCaption = "${chapter.title} · 扉页彩插"),
        ComicPage(
          1,
          demoCaption = "PAGE 02 / 04 · 玻璃温室",
          demoPanels = listOf(
            "【大格 · 穹顶光束】\n破损的维多利亚玻璃顶棚漏下三道笔直的日光，落在满屋蕨类植物之间。",
            "【特写 · 黄铜扳手】\n护目镜推到额前，少年轻轻拧紧肩部最后一枚铜质螺母。",
            "【微距 · 光学镜头】\n沉寂三十年的陶瓷胸腔里，发条发出第一声清脆的震鸣。",
          ),
        ),
        ComicPage(
          2,
          demoCaption = "PAGE 03 / 04 · 苏醒",
          demoPanels = listOf(
            "【仰角 · 巨人与人梯】\n常春藤顺着人偶微动的肩膀簌簌滑落几片新叶。",
            "【静默格】\n「早安，编号 07。还记得这间温室的主人去哪了吗？」",
            "【特写 · 伸出的机械手掌】\n掌心安静地躺着一枚已经氧化发绿的黄铜钥匙。",
          ),
        ),
        ComicPage(
          3,
          demoCaption = "PAGE 04 / 04 · 本话完",
          demoPanels = listOf(
            "【远景】\n风穿过玻璃拱门，温室深处的蓝图箱正等待开启。",
            "【提示】\n右上角可切换「条漫连续 / 左右翻页 / 日漫右翻」，双指支持自由缩放画面。",
          ),
        ),
      )
      else -> listOf(
        ComicPage(0, drawableName = cover, demoCaption = "${chapter.title} · 扉页插画"),
        ComicPage(
          1,
          demoCaption = "PAGE 02 / 04 · 午夜十二点",
          demoPanels = listOf(
            "【横格 · 素白暖帘】\n巷口那盏巴掌大的纸灯笼亮了起来，木门吱呀拉开。",
            "【特写 · 奶牛猫】\n吧台最左侧的固定座位上，猫老板已经端坐就位，眼神平静而困倦。",
            "【蒸汽 · 汤锅】\n柴鱼与昆布慢熬出的琥珀色高汤咕嘟咕嘟冒着细泡。",
          ),
        ),
        ComicPage(
          2,
          demoCaption = "PAGE 03 / 04 · 一碗酱油拉面",
          demoPanels = listOf(
            "【俯视 · 粗陶碗】\n半颗流心溏心蛋、两片叉烧、翠绿葱花，热气在冷空气里画出三道柔软的弧线。",
            "【对白】\n「今天加班到很晚吧。先喝一口汤。」",
            "【特写 · 猫尾巴】\n奶牛猫轻轻晃了一下尾巴尖，当作附和。",
          ),
        ),
        ComicPage(
          3,
          demoCaption = "PAGE 04 / 04 · 晚安",
          demoPanels = listOf(
            "【留白 · 空碗与木筷】\n走出巷口时，夜风好像不再那么冷了。",
            "【提示】\n支持前往「搜索」用 MangaDex 公开源在线看漫，或导入社区 Legado 漫画源 / 本地 CBZ 归档。",
          ),
        ),
      )
    }
    return ChapterContent(chapterTitle = chapter.title, comicPages = pages, isDemoContent = true)
  }
}
