import Foundation

/// 本地 JSON 持久化仓库（Application Support/ArchiveStore/）
final class ArchiveStore {
    private let dir: URL
    private let encoder: JSONEncoder
    private let decoder: JSONDecoder

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.dir = base.appendingPathComponent("ArchiveStore", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)

        let enc = JSONEncoder()
        enc.outputFormatting = [.prettyPrinted]
        self.encoder = enc
        self.decoder = JSONDecoder()
    }

    private func file(_ name: String) -> URL {
        dir.appendingPathComponent(name)
    }

    private func load<T: Decodable>(_ name: String, default fallback: T) -> T {
        guard let data = try? Data(contentsOf: file(name)),
              let decoded = try? decoder.decode(T.self, from: data) else {
            return fallback
        }
        return decoded
    }

    private func save<T: Encodable>(_ value: T, to name: String) {
        if let data = try? encoder.encode(value) {
            try? data.write(to: file(name), options: .atomic)
        }
    }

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

    func loadVideoWatchlist() -> [VideoItem] { load("video_watchlist.json", default: []) }
    func saveVideoWatchlist(_ list: [VideoItem]) { save(list, to: "video_watchlist.json") }

    func loadVideoHistory() -> [VideoItem] { load("video_history.json", default: []) }
    func saveVideoHistory(_ list: [VideoItem]) { save(list, to: "video_history.json") }

    func loadLocalVideos() -> [VideoItem] { load("local_videos.json", default: []) }
    func saveLocalVideos(_ list: [VideoItem]) { save(list, to: "local_videos.json") }

    /// 拷贝导入的本地小说/视频文件到应用持久目录，避免临时安全作用域失效
    func copyImportedFile(from sourceUrl: URL, subfolder: String) throws -> URL {
        let folder = dir.appendingPathComponent(subfolder, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let dest = folder.appendingPathComponent("\(UUID().uuidString.prefix(8))_\(sourceUrl.lastPathComponent)")
        let granted = sourceUrl.startAccessingSecurityScopedResource()
        defer { if granted { sourceUrl.stopAccessingSecurityScopedResource() } }
        if FileManager.default.fileExists(atPath: dest.path) {
            try FileManager.default.removeItem(at: dest)
        }
        try FileManager.default.copyItem(at: sourceUrl, to: dest)
        return dest
    }
}
