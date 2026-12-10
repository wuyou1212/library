import Compression
import Foundation
import SwiftSoup

/// 图书馆 iOS 全格式本地电子书与漫画导入器（1:1 复刻 Android `LocalBookImporter.kt`）
/// - 支持 **TXT**（UTF-8/UTF-16/GB18030 自动识别 + BOM 剥离 + 增强章回分章 + 无章回长文每 5500 字自动切节）
/// - 支持 **EPUB**（纯 Swift 原生 ZIP/Deflate 解析 `container.xml` -> OPF 书名/作者/封面/Spine 章节提取，零第三方依赖）
/// - 支持 **CBZ / ZIP**（纯 Swift 原生解压漫画图包，自然文件名排序，自动提取封面）
/// - 全部路径以相对路径存入 `ArchiveStore`，免疫 iOS 覆盖安装/重签沙箱 UUID 变更！
final class LocalBookImporter {
    struct LocalParsedContent {
        var chapters: [(title: String, text: String, comicPaths: [String])]
    }

    static func importFile(from sourceUrl: URL, store: ArchiveStore) async throws -> (BookItem, LocalParsedContent) {
        let ext = sourceUrl.pathExtension.lowercased()
        let (savedUrl, relPath) = try store.copyImportedFile(from: sourceUrl, subfolder: "LocalBooks")
        let fallbackTitle = sourceUrl.deletingPathExtension().lastPathComponent

        return try await Task.detached(priority: .userInitiated) {
            switch ext {
            case "epub":
                return try parseEpubBook(fileUrl: savedUrl, relPath: relPath, fallbackTitle: fallbackTitle, store: store)
            case "cbz", "zip":
                return try parseCbzComic(fileUrl: savedUrl, relPath: relPath, fallbackTitle: fallbackTitle, store: store)
            default:
                return try parseTxtBook(fileUrl: savedUrl, relPath: relPath, fallbackTitle: fallbackTitle)
            }
        }.value
    }

    static func loadChapters(for book: BookItem, store: ArchiveStore) async -> LocalParsedContent? {
        guard let resolvedUrl = store.resolveStoredPath(book.localFilePath ?? book.bookUrl, fallbackSubfolder: "LocalBooks") else {
            return nil
        }
        let fmt = book.displayLocalFormat.lowercased()
        return await Task.detached(priority: .userInitiated) {
            switch fmt {
            case "epub":
                return try? parseEpubBook(fileUrl: resolvedUrl, relPath: book.localFilePath ?? "", fallbackTitle: book.title, store: store).1
            case "cbz", "zip":
                return try? parseCbzComic(fileUrl: resolvedUrl, relPath: book.localFilePath ?? "", fallbackTitle: book.title, store: store).1
            default:
                return try? parseTxtBook(fileUrl: resolvedUrl, relPath: book.localFilePath ?? "", fallbackTitle: book.title).1
            }
        }.value
    }

    // MARK: - TXT 解析（含 UTF-16 / BOM / GB18030 / 无章回自动分段）

    private static func parseTxtBook(fileUrl: URL, relPath: String, fallbackTitle: String) throws -> (BookItem, LocalParsedContent) {
        let data = try Data(contentsOf: fileUrl)
        let text = decodeLocalText(data)
        let chapters = splitTxtChapters(text: text)
        let book = BookItem(
            id: "local:\(fileUrl.lastPathComponent)",
            title: fallbackTitle,
            author: "本地导入",
            mediaType: .novel,
            status: "本地 TXT · \(chapters.count)章",
            catalogCode: BookSourceEngine.catalogCode(prefix: "NV", seed: fileUrl.lastPathComponent),
            category: "本地文档",
            description: String(text.prefix(180)).trimmingCharacters(in: .whitespacesAndNewlines),
            sourceId: "local",
            sourceName: "本地藏书",
            bookUrl: relPath,
            latestChapter: chapters.last?.title ?? "正文",
            wordCount: "\(max(1, text.count / 1000))千字",
            inShelf: true,
            isLocal: true,
            localFilePath: relPath,
            localFormat: "TXT",
            lastChapterIndex: 0,
            lastChapterTitle: chapters.first?.title ?? "正文",
            totalChapters: chapters.count,
            lastReadAt: Date().timeIntervalSince1970,
            addedAt: Date().timeIntervalSince1970
        )
        let mapped = chapters.map { (title: $0.title, text: $0.content, comicPaths: [String]()) }
        return (book, LocalParsedContent(chapters: mapped))
    }

    static func decodeLocalText(_ data: Data) -> String {
        guard !data.isEmpty else { return "" }
        let bytes = [UInt8](data.prefix(4))
        // UTF-8 BOM
        if bytes.count >= 3 && bytes[0] == 0xEF && bytes[1] == 0xBB && bytes[2] == 0xBF {
            return String(decoding: data.dropFirst(3), as: UTF8.self)
        }
        // UTF-16 LE / BE BOM
        if bytes.count >= 2 && ((bytes[0] == 0xFF && bytes[1] == 0xFE) || (bytes[0] == 0xFE && bytes[1] == 0xFF)) {
            if let s = String(data: data, encoding: .utf16) {
                return s.replacingOccurrences(of: "\u{FEFF}", with: "")
            }
        }
        if let utf8 = String(data: data, encoding: .utf8), !utf8.contains("\u{FFFD}") {
            return utf8.replacingOccurrences(of: "\u{FEFF}", with: "")
        }
        let gbkEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
        if let gbk = String(data: data, encoding: gbkEnc) {
            return gbk
        }
        return String(decoding: data, as: UTF8.self)
    }

    static func splitTxtChapters(text: String) -> [(title: String, content: String)] {
        let lines = text.components(separatedBy: .newlines)
        let pattern = #"^\s*(第[零一二三四五六七八九十百千万两0-9]+[章节回卷集部篇话話].*|Chapter\s+[0-9IVXLCDM]+.*|序章.*|序言.*|楔子.*|尾声.*|番外.*|后记.*)$"#
        let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive])

        var result: [(title: String, content: String)] = []
        var curTitle = "序言 / 开始阅读"
        var curLines: [String] = []

        for line in lines {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            let range = NSRange(trimmed.startIndex..., in: trimmed)
            if trimmed.count <= 46, regex?.firstMatch(in: trimmed, range: range) != nil {
                if !curLines.isEmpty {
                    result.append((curTitle, curLines.joined(separator: "\n\n")))
                }
                curTitle = trimmed
                curLines = []
            } else {
                curLines.append(trimmed)
            }
        }
        if !curLines.isEmpty {
            result.append((curTitle, curLines.joined(separator: "\n\n")))
        }

        // 若无明显章回标题且全篇超长（> 6000 字），按每节约 5500 字智能切分，彻底防止整本数 MB 卡死阅读器
        if result.count < 2 && text.count > 6000 {
            let paragraphs = lines.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            var chunked: [(title: String, content: String)] = []
            var buf: [String] = []
            var charCount = 0
            for p in paragraphs {
                buf.append(p)
                charCount += p.count
                if charCount >= 5500 {
                    chunked.append(("第 \(chunked.count + 1) 节", buf.joined(separator: "\n\n")))
                    buf.removeAll(keepingCapacity: true)
                    charCount = 0
                }
            }
            if !buf.isEmpty {
                chunked.append(("第 \(chunked.count + 1) 节", buf.joined(separator: "\n\n")))
            }
            if !chunked.isEmpty { return chunked }
        }
        return result.isEmpty ? [("正文", text)] : result
    }

    // MARK: - EPUB 解析（纯 Swift 原生 ZIP 读取 + OPF/Spine 提取）

    private static func parseEpubBook(fileUrl: URL, relPath: String, fallbackTitle: String, store: ArchiveStore) throws -> (BookItem, LocalParsedContent) {
        let zipData = try Data(contentsOf: fileUrl)
        let archive = try MinimalZipReader(data: zipData)

        // 1. 解析 META-INF/container.xml 找到 OPF 路径
        var opfPath = ""
        if let containerData = archive.extract(path: "META-INF/container.xml"),
           let doc = try? SwiftSoup.parse(String(decoding: containerData, as: UTF8.self), "", Parser.xmlParser()) {
            opfPath = (try? doc.select("rootfile").first()?.attr("full-path")) ?? ""
        }
        if opfPath.isEmpty {
            opfPath = archive.entries.first(where: { $0.path.lowercased().hasSuffix(".opf") })?.path ?? ""
        }

        let opfDir: String = {
            if let slash = opfPath.lastIndex(of: "/") { return String(opfPath[...slash]) }
            return ""
        }()

        var bookTitle = fallbackTitle
        var bookAuthor = "本地 EPUB"
        var bookDesc = ""
        var coverRelPath: String? = nil
        var chapters: [(title: String, text: String, comicPaths: [String])] = []

        if !opfPath.isEmpty, let opfData = archive.extract(path: opfPath),
           let opfDoc = try? SwiftSoup.parse(String(decoding: opfData, as: UTF8.self), "", Parser.xmlParser()) {
            if let t = try? opfDoc.select("title, dc\\:title").first()?.text(), !t.isEmpty { bookTitle = t }
            if let a = try? opfDoc.select("creator, dc\\:creator").first()?.text(), !a.isEmpty { bookAuthor = a }
            if let d = try? opfDoc.select("description, dc\\:description").first()?.text(), !d.isEmpty { bookDesc = d }

            var manifestById: [String: (href: String, mediaType: String)] = [:]
            var coverHref: String? = nil
            let coverMetaId = (try? opfDoc.select("meta[name=cover]").first()?.attr("content")) ?? ""

            for item in (try? opfDoc.select("manifest item").array()) ?? [] {
                let id = (try? item.attr("id")) ?? ""
                let href = ((try? item.attr("href")) ?? "").removingPercentEncoding ?? ((try? item.attr("href")) ?? "")
                let mt = (try? item.attr("media-type")) ?? ""
                let props = (try? item.attr("properties")) ?? ""
                manifestById[id] = (href, mt)
                if props.contains("cover-image") || (!coverMetaId.isEmpty && id == coverMetaId) {
                    coverHref = href
                }
            }
            if coverHref == nil {
                coverHref = manifestById.values.first(where: {
                    $0.mediaType.hasPrefix("image/") && $0.href.lowercased().contains("cover")
                })?.href
            }
            if let cHref = coverHref, let imgData = archive.extract(path: opfDir + cHref) {
                let coverDir = store.dir.appendingPathComponent("LocalBooks/Covers", isDirectory: true)
                try? FileManager.default.createDirectory(at: coverDir, withIntermediateDirectories: true)
                let cFile = coverDir.appendingPathComponent("\(fileUrl.deletingPathExtension().lastPathComponent)_cover.jpg")
                try? imgData.write(to: cFile, options: .atomic)
                coverRelPath = store.relativePath(for: cFile)
            }

            let spineRefs = (try? opfDoc.select("spine itemref").array()) ?? []
            for (idx, ref) in spineRefs.enumerated() {
                let idref = (try? ref.attr("idref")) ?? ""
                guard let mItem = manifestById[idref],
                      let chData = archive.extract(path: opfDir + mItem.href) else { continue }
                let html = decodeLocalText(chData)
                guard let chDoc = try? SwiftSoup.parse(html) else { continue }
                let heading = ((try? chDoc.select("h1, h2, h3, title").first()?.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let bodyHtml = (try? chDoc.body()?.html()) ?? html
                let plain = BookSourceEngine.htmlToParagraphs(bodyHtml)
                guard plain.count >= 8 else { continue }
                let chTitle = heading.isEmpty ? "第 \(chapters.count + 1) 章" : heading
                chapters.append((title: chTitle, text: plain, comicPaths: []))
                if idx > 2000 { break }
            }
        }

        // 兜底：若 OPF spine 为空，直接按顺序提取全部 xhtml/html 文件
        if chapters.isEmpty {
            let htmlEntries = archive.entries
                .filter { $0.path.lowercased().hasSuffix(".xhtml") || $0.path.lowercased().hasSuffix(".html") || $0.path.lowercased().hasSuffix(".htm") }
                .sorted { $0.path.localizedStandardCompare($1.path) == .orderedAscending }
            for entry in htmlEntries {
                guard let d = archive.extract(entry: entry) else { continue }
                let html = decodeLocalText(d)
                let plain = BookSourceEngine.htmlToParagraphs(html)
                guard plain.count >= 8 else { continue }
                let title = ((try? SwiftSoup.parse(html).select("h1, h2, title").first()?.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                chapters.append((title: title.isEmpty ? "第 \(chapters.count + 1) 章" : title, text: plain, comicPaths: []))
            }
        }
        if chapters.isEmpty {
            chapters.append(("正文", "该 EPUB 暂未解析出文本内容（可能为纯图版或加密 DRM）。", []))
        }

        let totalChars = chapters.reduce(0) { $0 + $1.text.count }
        let book = BookItem(
            id: "local:\(fileUrl.lastPathComponent)",
            title: bookTitle,
            author: bookAuthor,
            mediaType: .novel,
            status: "本地 EPUB · \(chapters.count)章",
            catalogCode: BookSourceEngine.catalogCode(prefix: "NV", seed: fileUrl.lastPathComponent),
            category: "本地文档",
            description: bookDesc.isEmpty ? String(chapters[0].text.prefix(180)) : bookDesc,
            coverFilePath: coverRelPath,
            sourceId: "local",
            sourceName: "本地 EPUB",
            bookUrl: relPath,
            latestChapter: chapters.last?.title ?? "",
            wordCount: "\(max(1, totalChars / 1000))千字",
            inShelf: true,
            isLocal: true,
            localFilePath: relPath,
            localFormat: "EPUB",
            lastChapterIndex: 0,
            lastChapterTitle: chapters.first?.title ?? "",
            totalChapters: chapters.count,
            lastReadAt: Date().timeIntervalSince1970,
            addedAt: Date().timeIntervalSince1970
        )
        return (book, LocalParsedContent(chapters: chapters))
    }

    // MARK: - CBZ / ZIP 本地漫画包解析（按子目录分话 + 自然排序图页）

    private static func parseCbzComic(fileUrl: URL, relPath: String, fallbackTitle: String, store: ArchiveStore) throws -> (BookItem, LocalParsedContent) {
        let zipData = try Data(contentsOf: fileUrl)
        let archive = try MinimalZipReader(data: zipData)
        let imgExts: Set<String> = ["jpg", "jpeg", "png", "webp", "gif"]
        let imgEntries = archive.entries
            .filter { entry in
                let low = entry.path.lowercased()
                if low.contains("__macosx") || low.hasPrefix(".") { return false }
                let ext = URL(fileURLWithPath: low).pathExtension
                return imgExts.contains(ext)
            }
            .sorted { $0.path.localizedStandardCompare($1.path) == .orderedAscending }

        guard !imgEntries.isEmpty else {
            throw NSError(domain: "LocalBookImporter", code: -1, userInfo: [NSLocalizedDescriptionKey: "压缩包内未找到漫画图片文件"])
        }

        let extractBase = store.dir.appendingPathComponent("LocalBooks/Comics/\(fileUrl.deletingPathExtension().lastPathComponent)", isDirectory: true)
        try? FileManager.default.createDirectory(at: extractBase, withIntermediateDirectories: true)

        // 按父目录自动分组为多话（若全在同一目录则为第 1 话）
        var folderGroups: [(folder: String, paths: [String])] = []
        var folderIndexMap: [String: Int] = [:]
        var firstCoverRel: String? = nil

        for (idx, entry) in imgEntries.enumerated() {
            let outFile = extractBase.appendingPathComponent(String(format: "%04d_%@", idx, URL(fileURLWithPath: entry.path).lastPathComponent))
            if !FileManager.default.fileExists(atPath: outFile.path), let bytes = archive.extract(entry: entry) {
                try? bytes.write(to: outFile, options: .atomic)
            }
            if firstCoverRel == nil { firstCoverRel = store.relativePath(for: outFile) }
            let parent = (entry.path as NSString).deletingLastPathComponent
            let groupKey = parent.isEmpty ? "全本漫画" : (parent as NSString).lastPathComponent
            if let gIdx = folderIndexMap[groupKey] {
                folderGroups[gIdx].paths.append(outFile.path)
            } else {
                folderIndexMap[groupKey] = folderGroups.count
                folderGroups.append((groupKey, [outFile.path]))
            }
        }

        let chapters = folderGroups.map { g in
            (title: "\(g.folder)（\(g.paths.count)页）", text: "", comicPaths: g.paths)
        }
        let book = BookItem(
            id: "local:\(fileUrl.lastPathComponent)",
            title: fallbackTitle,
            author: "本地漫画包",
            mediaType: .comic,
            status: "本地 CBZ · \(imgEntries.count)页",
            catalogCode: BookSourceEngine.catalogCode(prefix: "CM", seed: fileUrl.lastPathComponent),
            category: "本地漫画",
            description: "本地 CBZ/ZIP 漫画归档，共 \(chapters.count) 话 / \(imgEntries.count) 页高清图页。",
            coverFilePath: firstCoverRel,
            sourceId: "local",
            sourceName: "本地漫画",
            bookUrl: relPath,
            latestChapter: chapters.last?.title ?? "",
            wordCount: "\(imgEntries.count) 页",
            inShelf: true,
            isLocal: true,
            localFilePath: relPath,
            localFormat: "CBZ",
            lastChapterIndex: 0,
            lastChapterTitle: chapters.first?.title ?? "",
            totalChapters: chapters.count,
            lastReadAt: Date().timeIntervalSince1970,
            addedAt: Date().timeIntervalSince1970
        )
        return (book, LocalParsedContent(chapters: chapters))
    }
}

// MARK: - 纯 Swift 轻量 ZIP 读取器（支持 Stored + Deflate，调用系统 Compression 框架）

private final class MinimalZipReader {
    struct Entry {
        let path: String
        let compressionMethod: UInt16
        let compressedSize: Int
        let uncompressedSize: Int
        let localHeaderOffset: Int
    }

    private let data: Data
    let entries: [Entry]

    init(data: Data) throws {
        self.data = data
        guard data.count >= 22 else {
            throw NSError(domain: "MinimalZipReader", code: -1, userInfo: [NSLocalizedDescriptionKey: "无效 ZIP/EPUB 文件"])
        }
        // 反向查找 End of Central Directory (0x06054b50)
        let searchMin = max(0, data.count - 65557)
        var eocdOffset = -1
        for i in stride(from: data.count - 22, through: searchMin, by: -1) {
            if data[i] == 0x50 && data[i + 1] == 0x4B && data[i + 2] == 0x05 && data[i + 3] == 0x06 {
                eocdOffset = i
                break
            }
        }
        guard eocdOffset >= 0 else {
            throw NSError(domain: "MinimalZipReader", code: -2, userInfo: [NSLocalizedDescriptionKey: "未找到 ZIP 目录索引"])
        }

        let totalEntries = Int(Self.readUInt16(data, eocdOffset + 10))
        let cdOffset = Int(Self.readUInt32(data, eocdOffset + 16))
        var cursor = cdOffset
        var parsed: [Entry] = []

        for _ in 0..<totalEntries {
            guard cursor + 46 <= data.count,
                  data[cursor] == 0x50 && data[cursor + 1] == 0x4B && data[cursor + 2] == 0x01 && data[cursor + 3] == 0x02 else {
                break
            }
            let method = Self.readUInt16(data, cursor + 10)
            let compSize = Int(Self.readUInt32(data, cursor + 20))
            let uncompSize = Int(Self.readUInt32(data, cursor + 24))
            let nameLen = Int(Self.readUInt16(data, cursor + 28))
            let extraLen = Int(Self.readUInt16(data, cursor + 30))
            let commentLen = Int(Self.readUInt16(data, cursor + 32))
            let localOff = Int(Self.readUInt32(data, cursor + 42))
            let nameEnd = cursor + 46 + nameLen
            guard nameEnd <= data.count else { break }
            let nameData = data.subdata(in: (cursor + 46)..<nameEnd)
            let gbkEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
            let path = String(data: nameData, encoding: .utf8) ?? String(data: nameData, encoding: gbkEnc) ?? ""
            if !path.isEmpty && !path.hasSuffix("/") {
                parsed.append(Entry(path: path, compressionMethod: method, compressedSize: compSize, uncompressedSize: uncompSize, localHeaderOffset: localOff))
            }
            cursor = nameEnd + extraLen + commentLen
        }
        self.entries = parsed
    }

    func extract(path: String) -> Data? {
        let norm = path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if let exact = entries.first(where: { $0.path == norm || $0.path.caseInsensitiveCompare(norm) == .orderedSame }) {
            return extract(entry: exact)
        }
        return nil
    }

    func extract(entry: Entry) -> Data? {
        let off = entry.localHeaderOffset
        guard off + 30 <= data.count,
              data[off] == 0x50 && data[off + 1] == 0x4B && data[off + 2] == 0x03 && data[off + 3] == 0x04 else {
            return nil
        }
        let nameLen = Int(Self.readUInt16(data, off + 26))
        let extraLen = Int(Self.readUInt16(data, off + 28))
        let dataStart = off + 30 + nameLen + extraLen
        let dataEnd = dataStart + entry.compressedSize
        guard dataStart >= 0, dataEnd <= data.count else { return nil }
        let slice = data.subdata(in: dataStart..<dataEnd)

        if entry.compressionMethod == 0 {
            return slice
        } else if entry.compressionMethod == 8 {
            // Raw DEFLATE 解压（Apple Compression COMPRESSION_ZLIB 对应 RFC 1951 裸流）
            let capacity = max(entry.uncompressedSize + 64, slice.count * 4, 4096)
            var dst = [UInt8](repeating: 0, count: capacity)
            let decodedSize: Int = slice.withUnsafeBytes { srcPtr in
                guard let base = srcPtr.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                return compression_decode_buffer(&dst, capacity, base, slice.count, nil, COMPRESSION_ZLIB)
            }
            guard decodedSize > 0 else { return nil }
            return Data(dst.prefix(decodedSize))
        }
        return nil
    }

    private static func readUInt16(_ d: Data, _ offset: Int) -> UInt16 {
        UInt16(d[offset]) | (UInt16(d[offset + 1]) << 8)
    }

    private static func readUInt32(_ d: Data, _ offset: Int) -> UInt32 {
        UInt32(d[offset]) | (UInt32(d[offset + 1]) << 8) | (UInt32(d[offset + 2]) << 16) | (UInt32(d[offset + 3]) << 24)
    }
}
