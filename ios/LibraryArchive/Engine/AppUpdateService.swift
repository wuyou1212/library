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

    /// 返回适配国内直连或 GitHub 官方的最终下载链接
    func downloadUrl(useChinaMirror: Bool) -> String {
        if useChinaMirror && rawDownloadUrl.hasPrefix("https://github.com/") {
            return "https://ghfast.top/\(rawDownloadUrl)"
        }
        return rawDownloadUrl
    }

    var formattedSize: String {
        guard sizeBytes > 0 else { return "" }
        return String(format: "%.1f MB", Double(sizeBytes) / (1024.0 * 1024.0))
    }
}

/// iOS 应用内查更与多通道一键更新服务：
/// - 自动多线路探测 `wuyou1212/library` 云端发布的 `update_manifest.json` 与 GitHub Releases API；
/// - 内置国内镜像（ghfast.top / gh-proxy.com）与 GitHub 官方自动回退；
/// - 支持唤起 TrollStore 巨魔直装、SideStore / AltStore 一键覆盖更新、或直接免登录下载裸 `.ipa`。
final class AppUpdateService {
    static let githubRepo = "wuyou1212/library"
    static let releasePageUrl = "https://github.com/\(githubRepo)/releases/latest"
    static let altStoreSourceUrl = "https://raw.githubusercontent.com/\(githubRepo)/main/ios/altstore_source.json"

    private static let manifestBaseUrl = "https://github.com/\(githubRepo)/releases/download/latest/update_manifest.json"
    private static let rawManifestFallbackUrl = "https://raw.githubusercontent.com/\(githubRepo)/main/update_manifest.json"
    private static let githubApiLatestUrl = "https://api.github.com/repos/\(githubRepo)/releases/latest"
    private static let mirrorPrefixes = ["https://ghfast.top/", "https://gh-proxy.com/", ""]

    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 8
        cfg.timeoutIntervalForResource = 15
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    static var currentVersionName: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "1.1.0"
    }

    static var currentBuildNumber: Int {
        Int((Bundle.main.infoDictionary?["CFBundleVersion"] as? String) ?? "2") ?? 2
    }

    func checkForUpdate() async throws -> IOSReleaseInfo {
        let curVer = Self.currentVersionName
        let curBuild = Self.currentBuildNumber

        var candidates: [String] = []
        for p in Self.mirrorPrefixes { candidates.append(p + Self.manifestBaseUrl) }
        for p in Self.mirrorPrefixes { candidates.append(p + Self.rawManifestFallbackUrl) }
        candidates.append(Self.githubApiLatestUrl)

        var lastErr: Error?
        for urlStr in candidates {
            guard let url = URL(string: urlStr) else { continue }
            var req = URLRequest(url: url)
            req.timeoutInterval = 8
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
        let encoded = ipaUrl.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ipaUrl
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
