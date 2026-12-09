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
        }
    }
}
