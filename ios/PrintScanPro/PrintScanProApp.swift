import SwiftUI

@main
struct PrintScanProApp: App {
    @StateObject private var store = DocumentStore()

    var body: some Scene {
        WindowGroup {
            ContentView().environmentObject(store)
        }
    }
}

struct ContentView: View {
    var body: some View {
        TabView {
            HomeView().tabItem { Label("Home", systemImage: "house") }
            FilesView().tabItem { Label("Files", systemImage: "folder") }
            ToolsView().tabItem { Label("Tools", systemImage: "wrench.and.screwdriver") }
            PrintersView().tabItem { Label("Printers", systemImage: "printer") }
        }
        .tint(.blue)
    }
}

struct HomeView: View {
    @EnvironmentObject private var store: DocumentStore
    @State private var scanning = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button { scanning = true } label: {
                        Label("Scan document", systemImage: "doc.viewfinder").font(.headline)
                    }
                    NavigationLink { FilesView() } label: {
                        Label("Import PDF", systemImage: "square.and.arrow.down")
                    }
                }
                Section("Recent") {
                    ForEach(store.documents.prefix(5)) { document in
                        NavigationLink { DocumentDetailView(document: document) } label: {
                            DocumentRow(document: document)
                        }
                    }
                }
            }
            .navigationTitle("PrintScan Pro")
            .sheet(isPresented: $scanning) {
                DocumentScanner { images in
                    scanning = false
                    try? store.save(images: images)
                }
            }
        }
    }
}

struct FilesView: View {
    @EnvironmentObject private var store: DocumentStore
    @State private var query = ""

    var body: some View {
        NavigationStack {
            List {
                Section {
                    NavigationLink { SyncView() } label: {
                        Label("Encrypted sync", systemImage: "lock")
                    }
                }
                ForEach(store.documents.filter { query.isEmpty || $0.name.localizedCaseInsensitiveContains(query) }) { document in
                    NavigationLink { DocumentDetailView(document: document) } label: {
                        DocumentRow(document: document)
                    }
                    .swipeActions {
                        Button(role: .destructive) { store.delete(document) } label: {
                            Label("Delete", systemImage: "trash")
                        }
                    }
                }
            }
            .searchable(text: $query, prompt: "Search scans")
            .navigationTitle("Files")
        }
    }
}

struct DocumentRow: View {
    let document: ScanDocument

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "doc.richtext")
                .font(.title2)
                .foregroundStyle(.tint)
                .frame(width: 42, height: 54)
                .background(Color(.secondarySystemBackground))
                .clipShape(RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 2) {
                Text(document.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                Text("\(document.pages) pages · \(ByteCountFormatter.string(fromByteCount: document.size, countStyle: .file))")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
    }
}

struct DocumentDetailView: View {
    let document: ScanDocument

    var body: some View {
        VStack(spacing: 0) {
            PDFKitView(url: document.id)
            HStack {
                ShareLink(item: document.id) { Label("Share", systemImage: "square.and.arrow.up") }
                Spacer()
                Button { AirPrint.print(url: document.id) } label: { Label("Print", systemImage: "printer") }
            }
            .padding()
        }
        .navigationTitle(document.name)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct ToolsView: View {
    var body: some View {
        NavigationStack {
            List {
                Section("PDF tools") {
                    Label("Merge PDFs", systemImage: "square.stack")
                    Label("Compress PDF", systemImage: "arrow.down.right.and.arrow.up.left")
                    Label("Export PDF/A", systemImage: "archivebox")
                }
                Section {
                    Text("The companion grows as the shared code grows; the Android app has the full tool set.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Tools")
        }
    }
}

struct PrintersView: View {
    var body: some View {
        NavigationStack {
            List {
                Section("AirPrint") {
                    Label("Any AirPrint printer", systemImage: "printer")
                    Text("iOS prints through AirPrint. Direct RAW/LPD/USB printing stays in the Android app.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Printers")
        }
    }
}
