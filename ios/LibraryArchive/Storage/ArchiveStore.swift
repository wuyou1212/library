import Foundation

/// 本地 JSON 持久化仓库（Application Support/ArchiveStore/）
/// - 写盘统一走串行后台 IO 队列，绝不阻塞主线程 UI；
/// - 本地书籍/视频/封面使用相对路径存储，彻底免疫 iOS 重签/覆盖升级后沙箱容器 UUID 变化；
/// - 大体积媒体目录自动设置 `isExcludedFromBackup = true`，避免膨胀 iCloud 备份。
final class ArchiveStore {
    let dir: URL
    private let encoder: JSONEncoder
    private let decoder: JSONDecoder
    private let ioQueue = DispatchQueue(label: "com.sujuan.archive.store.io", qos: .utility)

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.dir = base.appendingPathComponent("ArchiveStore", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)

        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys]
        self.encoder = enc
        self.decoder = JSONDecoder()

        excludeMediaFoldersFromBackup()
    }

    private func excludeMediaFoldersFromBackup() {
        for sub in ["LocalBooks", "LocalVideos", "ImageCache"] {
            var folder = dir.appendingPathComponent(sub, isDirectory: true)
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? folder.setResourceValues(values)
        }
    }

    private func file(_ name: String) -> URL {
        dir.appendingPathComponent(name)
    }

    private func load<T: Decodable>(_ name: String, default fallback: T) -> T {
        let target = file(name)
        guard let data = try? Data(contentsOf: target),
              let decoded = try? decoder.decode(T.self, from: data) else {
            return fallback
        }
        return decoded
    }

    private func save<T: Encodable>(_ value: T, to name: String) {
        guard let data = try? encoder.encode(value) else { return }
        let target = file(name)
        ioQueue.async {
            try? data.write(to: target, options: .atomic)
        }
    }

    private func saveSync<T: Encodable>(_ value: T, to name: String) {
        guard let data = try? encoder.encode(value) else { return }
        let target = file(name)
        ioQueue.sync {
            try? data.write(to: target, options: .atomic)
        }
    }

    // MARK: - 相对路径解析与老版绝对路径无损兼容

    /// 将任意存储路径（相对路径如 `LocalBooks/xxx.txt` 或历史遗留绝对路径）解析为当前沙箱内真实 URL
    func resolveStoredPath(_ rawPath: String?, fallbackSubfolder: String? = nil) -> URL? {
        guard let raw = rawPath?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return nil }
        let fm = FileManager.default
        // 1. 优先当作相对路径拼接当前 ArchiveStore 根目录
        if !raw.hasPrefix("/") && !raw.hasPrefix("file://") {
            let relUrl = dir.appendingPathComponent(raw)
            if fm.fileExists(atPath: relUrl.path) { return relUrl }
        }
        // 2. 兼容历史绝对路径或 file:// URI
        let directUrl: URL
        if raw.hasPrefix("file://"), let parsed = URL(string: raw) {
            directUrl = parsed
        } else {
            directUrl = URL(fileURLWithPath: raw)
        }
        if fm.fileExists(atPath: directUrl.path) { return directUrl }

        // 3. 容器 UUID 变更后按 ArchiveStore/ 尾部相对路径或文件名兜底找回
        if let marker = raw.range(of: "ArchiveStore/") {
            let tail = String(raw[marker.upperBound...])
            let recovered = dir.appendingPathComponent(tail)
            if fm.fileExists(atPath: recovered.path) { return recovered }
        }
        if let sub = fallbackSubfolder {
            let candidate = dir.appendingPathComponent(sub, isDirectory: true).appendingPathComponent(directUrl.lastPathComponent)
            if fm.fileExists(atPath: candidate.path) { return candidate }
        }
        return nil
    }

    /// 将当前沙箱内 URL 转换为相对路径（如 `LocalBooks/xxxx.epub`），确保升级重签后永不失效
    func relativePath(for fileUrl: URL) -> String {
        let rootPath = dir.standardizedFileURL.path
        let targetPath = fileUrl.standardizedFileURL.path
        if targetPath.hasPrefix(rootPath + "/") {
            return String(targetPath.dropFirst(rootPath.count + 1))
        }
        return targetPath
    }

    // MARK: - 各类数据表读写

    func loadSettings() -> ArchiveSettings { load("settings.json", default: ArchiveSettings()) }
    func saveSettings(_ s: ArchiveSettings) { save(s, to: "settings.json") }

    func loadBookSources() -> [LegadoBookSource] { load("book_sources.json", default: []) }
    func saveBookSources(_ list: [LegadoBookSource]) { save(list, to: "book_sources.json") }

    func loadShelfBooks() -> [BookItem] { load("shelf_books.json", default: []) }
    func saveShelfBooks(_ list: [BookItem]) { save(list, to: "shelf_books.json") }

    func loadLocalBooks() -> [BookItem] { load("local_books.json", default: []) }
    func saveLocalBooks(_ list: [BookItem]) { save(list, to: "local_books.json") }

    func loadHistoryBooks() -> [BookItem] { load("history_books.json", default: []) }
    func saveHistoryBooks(_ list: [BookItem]) { save(list, to: "history_books.json") }

    func loadVideoSources() -> [VideoSource] { load("video_sources.json", default: []) }
    func saveVideoSources(_ list: [VideoSource]) { save(list, to: "video_sources.json") }

    func loadVideoRepos() -> [VideoRepoRecord] { load("video_repos.json", default: []) }
    func saveVideoRepos(_ list: [VideoRepoRecord]) { save(list, to: "video_repos.json") }

    func loadVideoWatchlist() -> [VideoItem] { load("video_watchlist.json", default: []) }
    func saveVideoWatchlist(_ list: [VideoItem]) { save(list, to: "video_watchlist.json") }

    func loadVideoHistory() -> [VideoItem] { load("video_history.json", default: []) }
    func saveVideoHistory(_ list: [VideoItem]) { save(list, to: "video_history.json") }

    func loadLocalVideos() -> [VideoItem] { load("local_videos.json", default: []) }
    func saveLocalVideos(_ list: [VideoItem]) { save(list, to: "local_videos.json") }

    func loadCloudCredentials() -> CloudDriveCredentialsStore {
        load("cloud_credentials.json", default: CloudDriveCredentialsStore())
    }
    func saveCloudCredentials(_ creds: CloudDriveCredentialsStore) {
        saveSync(creds, to: "cloud_credentials.json")
    }

    /// 拷贝导入的本地小说/漫画/视频文件到应用持久目录，返回 (目标URL, 相对路径)
    func copyImportedFile(from sourceUrl: URL, subfolder: String) throws -> (url: URL, relativePath: String) {
        var folder = dir.appendingPathComponent(subfolder, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? folder.setResourceValues(values)

        let safeName = sourceUrl.lastPathComponent.replacingOccurrences(of: "/", with: "_")
        let destName = "\(UUID().uuidString.prefix(8))_\(safeName)"
        let dest = folder.appendingPathComponent(destName)
        let granted = sourceUrl.startAccessingSecurityScopedResource()
        defer { if granted { sourceUrl.stopAccessingSecurityScopedResource() } }
        if FileManager.default.fileExists(atPath: dest.path) {
            try? FileManager.default.removeItem(at: dest)
        }
        try FileManager.default.copyItem(at: sourceUrl, to: dest)
        return (dest, "\(subfolder)/\(destName)")
    }

    func removeStoredFile(relativeOrAbsolutePath: String?, fallbackSubfolder: String? = nil) {
        if let resolved = resolveStoredPath(relativeOrAbsolutePath, fallbackSubfolder: fallbackSubfolder) {
            try? FileManager.default.removeItem(at: resolved)
        }
    }
}
