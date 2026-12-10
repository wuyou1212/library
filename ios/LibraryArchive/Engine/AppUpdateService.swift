import Foundation
import UIKit

struct IOSReleaseInfo: Identifiable {
    let id = UUID()
    let versionName: String
    let buildNumber: Int
    let rawDownloadUrl: String
    let sizeBytes: Int64
    let releaseNotes: String
    let updatedAt: String
    let hasUpdate: Bool
    let currentVersionName: String
    let currentBuildNumber: Int

    /// 返回官方直连或干净备用镜像链接
    func downloadUrl(useChinaMirror: Bool) -> String {
        if useChinaMirror && rawDownloadUrl.hasPrefix("https://github.com/") {
            return "https://gh-proxy.com/\(rawDownloadUrl)"
        }
        return rawDownloadUrl
    }

    var candidateDownloadUrls: [String] {
        if rawDownloadUrl.hasPrefix("https://github.com/") {
            return [
                rawDownloadUrl,
                "https://gh-proxy.com/\(rawDownloadUrl)",
                "https://gh-proxy.org/\(rawDownloadUrl)"
            ]
        }
        return [rawDownloadUrl]
    }

    var formattedSize: String {
        guard sizeBytes > 0 else { return "" }
        return String(format: "%.1f MB", Double(sizeBytes) / (1024.0 * 1024.0))
    }
}

/// 专用块级下载代理（使用 URLSessionDownloadTask，彻底修复 16 秒资源超时与逐字节下载慢问题）
private final class IpaDownloadDelegate: NSObject, URLSessionDownloadDelegate {
    private let destUrl: URL
    private let expectedTotal: Int64
    private let onProgress: @Sendable (Int64, Int64) -> Void
    private var continuation: CheckedContinuation<URL, Error>?
    private let lock = NSLock()
    private var lastTick = Date.distantPast
    private let tlsDelegate = LenientTLSDelegate()

    init(
        destUrl: URL,
        expectedTotal: Int64,
        onProgress: @escaping @Sendable (Int64, Int64) -> Void
    ) {
        self.destUrl = destUrl
        self.expectedTotal = expectedTotal
        self.onProgress = onProgress
    }

    func start(request: URLRequest) async throws -> URL {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 30
        cfg.timeoutIntervalForResource = 600 // 10 分钟大文件资源超时
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        let dlSession = URLSession(configuration: cfg, delegate: self, delegateQueue: nil)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { cont in
                lock.lock()
                self.continuation = cont
                lock.unlock()
                let task = dlSession.downloadTask(with: request)
                task.resume()
            }
        } onCancel: {
            dlSession.invalidateAndCancel()
        }
    }

    private func finish(_ result: Result<URL, Error>) {
        lock.lock()
        let cont = continuation
        continuation = nil
        lock.unlock()
        cont?.resume(with: result)
    }

    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        tlsDelegate.urlSession(session, didReceive: challenge, completionHandler: completionHandler)
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        let total = totalBytesExpectedToWrite > 0 ? totalBytesExpectedToWrite : expectedTotal
        let now = Date()
        if now.timeIntervalSince(lastTick) >= 0.1 {
            lastTick = now
            onProgress(totalBytesWritten, total)
        }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        defer { session.finishTasksAndInvalidate() }
        if let http = downloadTask.response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            finish(.failure(NSError(domain: "AppUpdateService", code: http.statusCode, userInfo: [NSLocalizedDescriptionKey: "HTTP \(http.statusCode)"])))
            return
        }
        do {
            let attrs = try FileManager.default.attributesOfItem(atPath: location.path)
            let size = (attrs[.size] as? NSNumber)?.int64Value ?? 0
            let handle = try FileHandle(forReadingFrom: location)
            let header = handle.readData(ofLength: 2)
            try? handle.close()

            // 校验有效 IPA（ZIP 文件头 0x50 0x4B 'PK'，且大于 512 KB）
            guard size > 512 * 1024, header.count == 2, header[0] == 0x50, header[1] == 0x4B else {
                finish(.failure(NSError(domain: "AppUpdateService", code: -3, userInfo: [NSLocalizedDescriptionKey: "下载内容非有效 IPA 文件，自动切换备用线路"])))
                return
            }
            if FileManager.default.fileExists(atPath: destUrl.path) {
                try? FileManager.default.removeItem(at: destUrl)
            }
            try FileManager.default.moveItem(at: location, to: destUrl)
            onProgress(size, max(expectedTotal, size))
            finish(.success(destUrl))
        } catch {
            finish(.failure(error))
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        defer { session.finishTasksAndInvalidate() }
        if let error {
            finish(.failure(error))
        }
    }
}

/// iOS 应用内查更与原生分块下载更新服务（v2.1.0）
final class AppUpdateService {
    static let githubRepo = "wuyou1212/library"
    static let releasePageUrl = "https://github.com/\(githubRepo)/releases/latest"
    static let altStoreSourceUrl = "https://github.com/\(githubRepo)/releases/download/latest/altstore_source.json"

    private static let manifestBaseUrl = "https://github.com/\(githubRepo)/releases/download/latest/update_manifest.json"
    private static let githubApiLatestUrl = "https://api.github.com/repos/\(githubRepo)/releases/latest"
    private static let mirrorPrefixes = ["", "https://gh-proxy.com/", "https://gh-proxy.org/"]

    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 10
        cfg.timeoutIntervalForResource = 20
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    static var currentVersionName: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "2.1.0"
    }

    static var currentBuildNumber: Int {
        Int((Bundle.main.infoDictionary?["CFBundleVersion"] as? String) ?? "6") ?? 6
    }

    func checkForUpdate() async throws -> IOSReleaseInfo {
        let curVer = Self.currentVersionName
        let curBuild = Self.currentBuildNumber

        var candidates: [String] = []
        for p in Self.mirrorPrefixes { candidates.append(p + Self.manifestBaseUrl) }
        candidates.append(Self.githubApiLatestUrl)

        var lastErr: Error?
        for urlStr in candidates {
            guard let url = URL(string: urlStr) else { continue }
            var req = URLRequest(url: url)
            req.timeoutInterval = 10
            req.setValue("LibraryArchive-iOS/\(curVer)", forHTTPHeaderField: "User-Agent")
            req.setValue("application/json", forHTTPHeaderField: "Accept")
            do {
                let (data, resp) = try await session.data(for: req)
                if let http = resp as? HTTPURLResponse, !(200..<300).contains(http.statusCode) { continue }
                guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { continue }
                if let iosDict = root["ios"] as? [String: Any] {
                    return Self.parseManifest(root: root, iosDict: iosDict, curVer: curVer, curBuild: curBuild)
                }
                if root["assets"] != nil {
                    return Self.parseGithubApi(root: root, curVer: curVer, curBuild: curBuild)
                }
            } catch {
                lastErr = error
            }
        }
        throw lastErr ?? NSError(domain: "AppUpdateService", code: -1, userInfo: [NSLocalizedDescriptionKey: "暂时无法连接更新服务器，请检查网络后重试"])
    }

    /// 在应用内直接下载新版 `.ipa` 到本地文件（URLSessionDownloadTask + 10 分钟超时 + 自动多线路容错 + PK 文件头校验）
    func downloadIpaInApp(
        info: IOSReleaseInfo,
        preferMirrorFirst: Bool,
        onProgress: @escaping @Sendable (Int64, Int64) -> Void
    ) async throws -> URL {
        let urls: [String]
        if preferMirrorFirst && info.rawDownloadUrl.hasPrefix("https://github.com/") {
            urls = [
                "https://gh-proxy.com/\(info.rawDownloadUrl)",
                "https://gh-proxy.org/\(info.rawDownloadUrl)",
                info.rawDownloadUrl
            ]
        } else {
            urls = info.candidateDownloadUrls
        }

        let destName = "LibraryArchive-iOS-v\(info.versionName).ipa"
        let destUrl = FileManager.default.temporaryDirectory.appendingPathComponent(destName)
        var lastError: Error?

        for urlStr in urls {
            guard let url = URL(string: urlStr) else { continue }
            var req = URLRequest(url: url)
            req.timeoutInterval = 30
            req.setValue("LibraryArchive-iOS/\(Self.currentVersionName)", forHTTPHeaderField: "User-Agent")
            do {
                let runner = IpaDownloadDelegate(destUrl: destUrl, expectedTotal: info.sizeBytes, onProgress: onProgress)
                return try await runner.start(request: req)
            } catch {
                lastError = error
            }
        }
        throw lastError ?? NSError(domain: "AppUpdateService", code: -2, userInfo: [NSLocalizedDescriptionKey: "所有下载线路均未成功，请切换网络后重试"])
    }

    private static func parseManifest(
        root: [String: Any],
        iosDict: [String: Any],
        curVer: String,
        curBuild: Int
    ) -> IOSReleaseInfo {
        let rVer = (iosDict["versionName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? curVer
        let rBuild = (iosDict["buildNumber"] as? Int) ?? Int("\(iosDict["buildNumber"] ?? curBuild)") ?? curBuild
        let dlUrl = (iosDict["downloadUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let size = (iosDict["sizeBytes"] as? NSNumber)?.int64Value ?? 0
        let notes = (iosDict["notes"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "体验优化与问题修复"
        let updatedAt = (root["updatedAt"] as? String) ?? ""
        let newer = rBuild > curBuild || compareSemver(rVer, curVer) > 0
        return IOSReleaseInfo(
            versionName: rVer,
            buildNumber: rBuild,
            rawDownloadUrl: dlUrl,
            sizeBytes: size,
            releaseNotes: notes,
            updatedAt: updatedAt,
            hasUpdate: newer && dlUrl.hasPrefix("http"),
            currentVersionName: curVer,
            currentBuildNumber: curBuild
        )
    }

    private static func parseGithubApi(root: [String: Any], curVer: String, curBuild: Int) -> IOSReleaseInfo {
        let tag = ((root["tag_name"] as? String) ?? "").replacingOccurrences(of: "v", with: "")
        let body = ((root["body"] as? String) ?? "云端自动发布新版本").trimmingCharacters(in: .whitespacesAndNewlines)
        let published = (root["published_at"] as? String) ?? ""
        var ipaUrl = ""
        var ipaSize: Int64 = 0
        var ipaName = ""
        if let assets = root["assets"] as? [[String: Any]] {
            for a in assets {
                let n = (a["name"] as? String) ?? ""
                if n.lowercased().hasSuffix(".ipa") {
                    ipaUrl = (a["browser_download_url"] as? String) ?? ""
                    ipaSize = (a["size"] as? NSNumber)?.int64Value ?? 0
                    ipaName = n
                    break
                }
            }
        }
        let verFromName = extractSemver(from: ipaName) ?? extractSemver(from: tag) ?? curVer
        let newer = ipaUrl.hasPrefix("http") && compareSemver(verFromName, curVer) > 0
        return IOSReleaseInfo(
            versionName: verFromName,
            buildNumber: newer ? curBuild + 1 : curBuild,
            rawDownloadUrl: ipaUrl,
            sizeBytes: ipaSize,
            releaseNotes: body.isEmpty ? "云端自动发布新版本" : body,
            updatedAt: published,
            hasUpdate: newer,
            currentVersionName: curVer,
            currentBuildNumber: curBuild
        )
    }

    static func compareSemver(_ a: String, _ b: String) -> Int {
        let pa = a.split(separator: ".").map { Int($0.filter(\.isNumber)) ?? 0 }
        let pb = b.split(separator: ".").map { Int($0.filter(\.isNumber)) ?? 0 }
        let len = max(pa.count, pb.count)
        for i in 0..<len {
            let va = i < pa.count ? pa[i] : 0
            let vb = i < pb.count ? pb[i] : 0
            if va != vb { return va < vb ? -1 : 1 }
        }
        return 0
    }

    private static func extractSemver(from text: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: "(\\d+\\.\\d+\\.\\d+)"),
              let m = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              let r = Range(m.range(at: 1), in: text) else { return nil }
        return String(text[r])
    }

    @MainActor
    static func openInstallerScheme(schemePrefix: String, ipaUrl: String) -> Bool {
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
        let encoded = ipaUrl.addingPercentEncoding(withAllowedCharacters: allowed) ?? ipaUrl
        guard let target = URL(string: "\(schemePrefix)\(encoded)") else { return false }
        if UIApplication.shared.canOpenURL(target) {
            UIApplication.shared.open(target)
            return true
        }
        return false
    }

    @MainActor
    static func openInBrowser(_ urlString: String) {
        if let u = URL(string: urlString) {
            UIApplication.shared.open(u)
        }
    }
}
