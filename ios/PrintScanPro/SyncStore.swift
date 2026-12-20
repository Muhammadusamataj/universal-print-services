import CryptoKit
import Foundation

struct SyncedScan: Identifiable, Sendable {
    let id: String      // remote file name
    let name: String    // original name from the encrypted header
    let data: Data
}

/// Reads a PrintScan Pro E2EE sync folder: unlock with a passphrase or recovery key,
/// then decrypt every *.psenc into a list.
///
/// The security-scoped URL is only valid while a pick is active, so the folder is
/// re-opened for each operation. File work runs synchronously for now - the scaffold
/// favours clarity; a production build should move it off the main actor.
@MainActor
final class SyncStore: ObservableObject {
    @Published var folderURL: URL?
    @Published var entries: [SyncedScan] = []
    @Published var status: String?
    @Published var locked = true

    func setFolder(_ url: URL) {
        folderURL = url
        entries = []
        locked = true
        status = url.lastPathComponent
    }

    func unlock(passphrase: String, useRecoveryKey: Bool) {
        guard let folder = folderURL else { return }
        let accessed = folder.startAccessingSecurityScopedResource()
        defer { if accessed { folder.stopAccessingSecurityScopedResource() } }
        do {
            let salt = try Data(contentsOf: folder.appendingPathComponent("psync.salt"))
            let wrapped = try Data(contentsOf: folder.appendingPathComponent(useRecoveryKey ? "psync.recovery" : "psync.key"))
            let key = try SyncCrypto.unwrapMasterKey(wrapped: wrapped, secret: passphrase, salt: salt)
            let files = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)
            entries = files
                .filter { $0.pathExtension == "psenc" }
                .compactMap { url -> SyncedScan? in
                    guard let data = try? Data(contentsOf: url),
                          let (name, content) = try? SyncCrypto.decryptFile(data, using: key) else { return nil }
                    return SyncedScan(id: url.lastPathComponent, name: name, data: content)
                }
                .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
            locked = false
            status = "\(entries.count) document(s)"
        } catch {
            status = "Could not unlock: \(error.localizedDescription)"
        }
    }

    func lock() {
        entries = []
        locked = true
    }
}
