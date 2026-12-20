import SwiftUI
import UniformTypeIdentifiers

/// Opens the E2EE sync folder and lists/imports the decrypted scans.
struct SyncView: View {
    @EnvironmentObject private var store: DocumentStore
    @StateObject private var sync = SyncStore()
    @State private var picking = false
    @State private var passphrase = ""
    @State private var useRecovery = false

    var body: some View {
        Form {
            Section("Encrypted sync folder") {
                Button(sync.folderURL?.lastPathComponent ?? "Choose folder") { picking = true }
                SecureField("Passphrase or recovery key", text: $passphrase)
                Toggle("Use recovery key", isOn: $useRecovery)
                Button(sync.locked ? "Unlock" : "Lock") {
                    if sync.locked {
                        sync.unlock(passphrase: passphrase, useRecoveryKey: useRecovery)
                        passphrase = ""
                    } else {
                        sync.lock()
                    }
                }
                .disabled(sync.locked && (passphrase.isEmpty || sync.folderURL == nil))
            }
            if let status = sync.status {
                Section { Text(status).font(.footnote).foregroundStyle(.secondary) }
            }
            if !sync.entries.isEmpty {
                Section("Documents") {
                    ForEach(sync.entries) { entry in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(entry.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                                Text(ByteCountFormatter.string(fromByteCount: Int64(entry.data.count), countStyle: .file))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button("Save") { try? store.importPdf(data: entry.data, name: entry.name) }
                                .buttonStyle(.borderless)
                        }
                    }
                }
            }
        }
        .navigationTitle("Encrypted sync")
        .sheet(isPresented: $picking) {
            FolderPicker { url in
                sync.setFolder(url)
                picking = false
            }
        }
    }
}

/// System folder picker (the sync folder can live in Files, iCloud Drive, etc.).
struct FolderPicker: UIViewControllerRepresentable {
    let onPick: (URL) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder], asCopy: false)
        picker.delegate = context.coordinator
        picker.allowsMultipleSelection = false
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        private let parent: FolderPicker

        init(_ parent: FolderPicker) { self.parent = parent }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            if let url = urls.first { parent.onPick(url) }
        }
    }
}
