import SwiftUI

@main
struct LibraryArchiveApp: App {
    @StateObject private var vm = ArchiveViewModel()

    var body: some Scene {
        WindowGroup {
            MainTabView()
                .environmentObject(vm)
                .preferredColorScheme(vm.isDarkTheme ? .dark : .light)
                .tint(vm.palette.inkPrimary)
                .onOpenURL { url in
                    handleIncomingFileUrl(url)
                }
        }
    }

    private func handleIncomingFileUrl(_ url: URL) {
        let ext = url.pathExtension.lowercased()
        switch ext {
        case "txt", "epub", "cbz", "zip":
            vm.importLocalBookFile(from: url)
        case "json":
            vm.importBackupOrSourcesFile(from: url)
        case "mp4", "mov", "m4v", "mkv":
            vm.importLocalVideoFile(from: url)
        case "m3u", "m3u8", "js":
            Task { await vm.importVideoConfigFromFile(from: url) }
        default:
            break
        }
    }
}
