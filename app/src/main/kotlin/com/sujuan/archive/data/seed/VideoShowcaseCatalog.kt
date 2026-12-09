package com.sujuan.archive.data.seed

import com.sujuan.archive.data.model.VideoEpisode
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoSourceKind
import com.sujuan.archive.data.model.VideoStreamCandidate

/**
 * 内置合法开源 / 公版直连影视馆藏（Blender Open Movies CC BY + Internet Archive 公开接口）。
 * - 零配置开箱即播，用于演示放映室 35mm 胶片档案画幅与 Media3 播放器完整能力。
 * - 用户可随时导入任意 Mangayomi JS 扩展仓库（`anime_index.json`）、单文件 `.js`、苹果 CMS JSON 或 M3U 片单。
 */
object VideoShowcaseCatalog {

  const val SOURCE_BLENDER_ID = "builtin:blender"
  const val SOURCE_ARCHIVE_ORG_ID = "builtin:archive_org"

  val builtinSources: List<VideoSource> = listOf(
    VideoSource(
      id = SOURCE_BLENDER_ID,
      name = "Blender 开源电影馆",
      kind = VideoSourceKind.BUILTIN_OPEN,
      baseUrl = "https://studio.blender.org/films/",
      lang = "all",
      version = "1.0.0",
      enabled = true,
      hasCachedCode = true,
      notes = "Blender Foundation 官方 CC BY 开源动画短片与科幻电影，支持 1080P 直连播放",
    ),
    VideoSource(
      id = SOURCE_ARCHIVE_ORG_ID,
      name = "Internet Archive 影库",
      kind = VideoSourceKind.BUILTIN_OPEN,
      baseUrl = "https://archive.org",
      apiUrl = "https://archive.org/advancedsearch.php",
      lang = "all",
      version = "1.0.0",
      enabled = true,
      hasCachedCode = true,
      notes = "互联网档案馆公开公版影片与动画短片实时检索接口",
    ),
  )

  val openMovies: List<VideoItem> = listOf(
    VideoItem(
      id = "builtin:blender:spring",
      title = "春 · Spring",
      catalogCode = "VD-10401",
      link = "builtin://blender/spring",
      posterDrawableName = "poster_vd_hero_01",
      heroDrawableName = "poster_vd_hero_01",
      sourceId = SOURCE_BLENDER_ID,
      sourceName = "Blender 开源电影馆",
      lang = "无声配乐",
      year = "2019",
      status = "正片",
      qualityHint = "1080P",
      durationHint = "07:44",
      director = "Andy Goralczyk · Blender Studio",
      genres = listOf("奇幻", "动画短片", "CC BY"),
      description = "在云雾缭绕的高山之巅，牧羊少女与她的小狗步入冬末初醒的古老遗迹，唤醒沉睡在石灯与冰雪之间的季节精魂。Blender 开源动画代表作（CC BY 4.0）。",
      totalEpisodes = 1,
      inWatchlist = true,
    ),
    VideoItem(
      id = "builtin:blender:sintel",
      title = "辛特尔 · Sintel",
      catalogCode = "VD-10402",
      link = "builtin://blender/sintel",
      posterDrawableName = "poster_vd_02",
      sourceId = SOURCE_BLENDER_ID,
      sourceName = "Blender 开源电影馆",
      lang = "EN",
      year = "2010",
      status = "正片",
      qualityHint = "1080P",
      durationHint = "14:48",
      director = "Colin Levy · Blender Foundation",
      genres = listOf("冒险", "奇幻", "动画"),
      description = "年轻的旅人辛特尔孤身穿越风雪与荒原，只为寻回她曾救助并命名的小龙斯卡尔。经过漫长跋涉抵达冰峰洞窟后，她将面对一个令人唏嘘的真相。",
      totalEpisodes = 1,
      inWatchlist = true,
    ),
    VideoItem(
      id = "builtin:blender:tears_of_steel",
      title = "钢铁之泪 · Tears of Steel",
      catalogCode = "VD-10403",
      link = "builtin://blender/tears_of_steel",
      posterDrawableName = "poster_vd_03",
      sourceId = SOURCE_BLENDER_ID,
      sourceName = "Blender 开源电影馆",
      lang = "EN",
      year = "2012",
      status = "正片",
      qualityHint = "1080P",
      durationHint = "12:14",
      director = "Ian Hubert · Blender Foundation",
      genres = listOf("科幻", "实拍特效", "CC BY"),
      description = "近未来雨夜的阿姆斯特丹运河桥畔，一群科学家与战士聚集在旧教堂穹顶下，试图借由一段记忆投影挽回导致世界崩塌的关键抉择。",
      totalEpisodes = 1,
    ),
    VideoItem(
      id = "builtin:blender:big_buck_bunny",
      title = "大雄兔 · Big Buck Bunny",
      catalogCode = "VD-10404",
      link = "builtin://blender/big_buck_bunny",
      posterDrawableName = "poster_vd_04",
      sourceId = SOURCE_BLENDER_ID,
      sourceName = "Blender 开源电影馆",
      lang = "无声配乐",
      year = "2008",
      status = "正片",
      qualityHint = "1080P",
      durationHint = "09:56",
      director = "Sacha Goedegebure · Blender Foundation",
      genres = listOf("喜剧", "动画短片", "经典测试片"),
      description = "清晨阳光洒满白桦林间的草地，脾气温和的巨大白兔原本只想静静欣赏蝴蝶，却接连遭到三只调皮松鼠的恶作剧，于是决定用机智给它们上一课。",
      totalEpisodes = 1,
    ),
  )

  private val openMovieStreams: Map<String, List<VideoStreamCandidate>> = mapOf(
    "builtin://blender/spring" to listOf(
      VideoStreamCandidate(
        url = "https://download.blender.org/demo/movies/Spring/Spring_2019_1080p.mp4",
        quality = "1080P · Blender 官方",
      ),
      VideoStreamCandidate(
        url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerEscapes.mp4",
        quality = "720P · 备用加速",
      ),
    ),
    "builtin://blender/sintel" to listOf(
      VideoStreamCandidate(
        url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4",
        quality = "720P · 极速直连",
      ),
      VideoStreamCandidate(
        url = "https://download.blender.org/durian/movies/Sintel.2010.1080p.mkv",
        quality = "1080P · MKV 原盘",
      ),
    ),
    "builtin://blender/tears_of_steel" to listOf(
      VideoStreamCandidate(
        url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/TearsOfSteel.mp4",
        quality = "720P · 极速直连",
      ),
      VideoStreamCandidate(
        url = "https://download.blender.org/demo/movies/ToS/tears_of_steel_1080p.mov",
        quality = "1080P · Blender 官方",
      ),
    ),
    "builtin://blender/big_buck_bunny" to listOf(
      VideoStreamCandidate(
        url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
        quality = "720P · 极速直连",
      ),
      VideoStreamCandidate(
        url = "https://download.blender.org/peach/bigbuckbunny_movies/big_buck_bunny_1080p_h264.mov",
        quality = "1080P · Blender 官方",
      ),
    ),
  )

  fun episodesFor(item: VideoItem): List<VideoEpisode> {
    val primary = openMovieStreams[item.link]?.firstOrNull()?.url
    return listOf(
      VideoEpisode(
        index = 0,
        name = "正片 · ${item.durationHint.ifBlank { "全片" }}",
        url = item.link,
        group = "开源直连",
        durationHint = item.durationHint,
        directStreamUrl = primary,
      ),
    )
  }

  fun streamsFor(episodeUrl: String): List<VideoStreamCandidate> =
    openMovieStreams[episodeUrl].orEmpty()
}
