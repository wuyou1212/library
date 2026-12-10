import Foundation

/// 图书馆 iOS 全网搜索相关度评分、繁简归一、去噪过滤与多源聚合引擎（1:1 复刻 Android `SearchRelevance.kt`）
enum SearchRelevance {
    /// 繁体中文 -> 简体中文标准化（基于系统 CoreFoundation ICU 转换，零第三方依赖）
    static func toSimplified(_ text: String) -> String {
        guard !text.isEmpty else { return "" }
        let mutable = NSMutableString(string: text)
        CFStringTransform(mutable, nil, "Hant-Hans" as CFString, false)
        return mutable as String
    }

    static func normalizeKey(_ raw: String) -> String {
        let simp = toSimplified(raw).lowercased()
        let allowed = simp.unicodeScalars.filter { scalar in
            CharacterSet.alphanumerics.contains(scalar) || (scalar.value >= 0x4E00 && scalar.value <= 0x9FFF)
        }
        return String(String.UnicodeScalarView(allowed))
    }

    /// 清洗全网换源书名（去除括号副标题/精校版/TXT/全本后缀等噪声）
    static func bestSwapQuery(for title: String) -> String {
        var s = toSimplified(title).trimmingCharacters(in: .whitespacesAndNewlines)
        let patterns = [
            #"[（(\[【][^）)\]】]{1,20}[）)\]】]"#,
            #"(?:最新章节|全文阅读|无弹窗|精校版|完结版|全本|TXT下载|免费阅读).*$"#
        ]
        for p in patterns {
            if let reg = try? NSRegularExpression(pattern: p, options: [.caseInsensitive]) {
                s = reg.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: "")
            }
        }
        let cleaned = s.trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? title : cleaned
    }

    static func sanitizeText(_ raw: String) -> String {
        raw.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 判断是否是垃圾/导航/广告脏条目
    static func isDirtyResult(_ book: BookItem) -> Bool {
        let t = book.title.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty || t.count > 64 { return true }
        if t.contains("{{") || t.contains("}}") || t.hasPrefix("http") { return true }
        let junk = ["首页", "书架", "排行榜", "分类", "登录", "注册", "联系我们", "免责声明", "意见反馈", "上一页", "下一页"]
        return junk.contains(t)
    }

    /// 计算单本书籍与搜索词的相关度分数（0 表示完全不相关）
    static func scoreBook(_ book: BookItem, query: String, matchMode: SearchMatchMode) -> Int {
        guard !isDirtyResult(book) else { return 0 }
        let qNorm = normalizeKey(query)
        guard !qNorm.isEmpty else { return 10 }
        let tNorm = normalizeKey(book.title)
        let aNorm = normalizeKey(book.author)

        switch matchMode {
        case .exactTitle:
            if tNorm == qNorm { return 100 }
            return 0
        case .authorOnly:
            if aNorm == qNorm { return 100 }
            if aNorm.contains(qNorm) { return 75 }
            return 0
        case .rawAll:
            if tNorm == qNorm { return 100 }
            if tNorm.contains(qNorm) { return 80 }
            if aNorm.contains(qNorm) { return 65 }
            return 30
        case .smart:
            if tNorm == qNorm { return 100 }
            if tNorm.hasPrefix(qNorm) { return 88 }
            if tNorm.contains(qNorm) { return 78 }
            if qNorm.contains(tNorm) && tNorm.count >= 2 { return 66 }
            if aNorm == qNorm { return 82 }
            if aNorm.contains(qNorm) { return 68 }
            // 字符重合率评分
            let qChars = Set(qNorm)
            let tChars = Set(tNorm)
            let overlap = qChars.intersection(tChars).count
            if qChars.count >= 2 && Double(overlap) / Double(qChars.count) >= 0.72 {
                return 52
            }
            return 0
        }
    }

    /// 过滤、评分并聚合同名同作者跨源结果（与 Android `AggregatedSearchBook` 完全一致）
    static func aggregate(
        books: [BookItem],
        query: String,
        matchMode: SearchMatchMode,
        sortMode: SearchSortMode,
        mediaFilter: MediaFilter,
        onlyWithCover: Bool,
        sourceWeights: [String: Int]
    ) -> [AggregatedSearchBook] {
        var buckets: [String: (score: Int, items: [BookItem])] = [:]
        for book in books {
            if mediaFilter == .novel && book.mediaType != .novel { continue }
            if mediaFilter == .comic && book.mediaType != .comic { continue }
            if onlyWithCover && (book.coverUrl ?? "").isEmpty && (book.coverFilePath ?? "").isEmpty { continue }

            let score = scoreBook(book, query: query, matchMode: matchMode)
            guard score > 0 else { continue }

            let tKey = normalizeKey(book.title)
            let aKey = normalizeKey(book.author)
            let gKey = "\(book.mediaType.rawValue)|\(tKey)|\(aKey == "未知作者" || aKey == "佚名" ? "" : aKey)"
            if var existing = buckets[gKey] {
                if !existing.items.contains(where: { $0.sourceId == book.sourceId && $0.bookUrl == book.bookUrl }) {
                    existing.items.append(book)
                    existing.score = max(existing.score, score)
                    buckets[gKey] = existing
                }
            } else {
                buckets[gKey] = (score, [book])
            }
        }

        let aggregated: [AggregatedSearchBook] = buckets.map { key, val in
            let sortedVariants = val.items.sorted { a, b in
                let aHasCover = !(a.coverUrl ?? "").isEmpty || !(a.coverFilePath ?? "").isEmpty
                let bHasCover = !(b.coverUrl ?? "").isEmpty || !(b.coverFilePath ?? "").isEmpty
                if aHasCover != bHasCover { return aHasCover }
                let wa = sourceWeights[a.sourceId] ?? 0
                let wb = sourceWeights[b.sourceId] ?? 0
                if wa != wb { return wa > wb }
                return a.description.count > b.description.count
            }
            var primary = sortedVariants[0]
            if (primary.coverUrl ?? "").isEmpty, let withCover = sortedVariants.first(where: { !($0.coverUrl ?? "").isEmpty }) {
                primary.coverUrl = withCover.coverUrl
                primary.coverReferer = withCover.coverReferer
            }
            if primary.description.isEmpty, let withIntro = sortedVariants.first(where: { !$0.description.isEmpty }) {
                primary.description = withIntro.description
            }
            return AggregatedSearchBook(groupKey: key, primary: primary, variants: sortedVariants, relevanceScore: val.score)
        }

        return aggregated.sorted { a, b in
            switch sortMode {
            case .relevance:
                if a.relevanceScore != b.relevanceScore { return a.relevanceScore > b.relevanceScore }
                if a.sourceCount != b.sourceCount { return a.sourceCount > b.sourceCount }
                return a.primary.title.localizedCompare(b.primary.title) == .orderedAscending
            case .sourceCount:
                if a.sourceCount != b.sourceCount { return a.sourceCount > b.sourceCount }
                return a.relevanceScore > b.relevanceScore
            case .sourceWeight:
                let wa = sourceWeights[a.primary.sourceId] ?? 0
                let wb = sourceWeights[b.primary.sourceId] ?? 0
                if wa != wb { return wa > wb }
                return a.relevanceScore > b.relevanceScore
            }
        }
    }
}
