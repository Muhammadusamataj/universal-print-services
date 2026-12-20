import Foundation
import PDFKit
import SwiftUI
import UIKit
import VisionKit

struct ScanDocument: Identifiable, Hashable {
    let id: URL
    let pages: Int
    let size: Int64
    let modified: Date

    var name: String { id.deletingPathExtension().lastPathComponent }
}

final class DocumentStore: ObservableObject {
    @Published private(set) var documents: [ScanDocument] = []
    private let dir: URL

    init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        dir = docs.appendingPathComponent("scans", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        reload()
    }

    func reload() {
        let keys: [URLResourceKey] = [.fileSizeKey, .contentModificationDateKey]
        let files = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: keys)) ?? []
        documents = files
            .filter { $0.pathExtension.lowercased() == "pdf" }
            .compactMap { url -> ScanDocument? in
                guard let pdf = PDFDocument(url: url) else { return nil }
                let values = try? url.resourceValues(forKeys: Set(keys))
                return ScanDocument(
                    id: url,
                    pages: pdf.pageCount,
                    size: Int64(values?.fileSize ?? 0),
                    modified: values?.contentModificationDate ?? .distantPast
                )
            }
            .sorted { $0.modified > $1.modified }
    }

    func save(images: [UIImage]) throws {
        guard !images.isEmpty else { return }
        let pdf = PDFDocument()
        for image in images {
            if let page = PDFPage(image: image) { pdf.insert(page, at: pdf.pageCount) }
        }
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH.mm"
        let target = dir.appendingPathComponent("Scan \(formatter.string(from: Date())).pdf")
        guard let data = pdf.dataRepresentation() else { return }
        try data.write(to: target)
        reload()
    }

    /// Imports a decrypted PDF (e.g. restored from the encrypted sync folder).
    func importPdf(data: Data, name: String) throws {
        let safe = name.replacingOccurrences(of: "/", with: "_")
        let target = dir.appendingPathComponent(safe.lowercased().hasSuffix(".pdf") ? safe : safe + ".pdf")
        try data.write(to: target)
        reload()
    }

    func delete(_ document: ScanDocument) {
        try? FileManager.default.removeItem(at: document.id)
        reload()
    }
}

struct PDFKitView: UIViewRepresentable {
    let url: URL

    func makeUIView(context: Context) -> PDFView {
        let view = PDFView()
        view.autoScales = true
        view.document = PDFDocument(url: url)
        return view
    }

    func updateUIView(_ uiView: PDFView, context: Context) {}
}

enum AirPrint {
    static func print(url: URL) {
        guard let data = try? Data(contentsOf: url) else { return }
        let controller = UIPrintInteractionController.shared
        let info = UIPrintInfo.printInfo()
        info.outputType = .general
        info.jobName = url.deletingPathExtension().lastPathComponent
        controller.printInfo = info
        controller.printingItem = data
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
              let window = scene.windows.first else { return }
        controller.present(from: window.bounds, in: window, animated: true)
    }
}

/// VisionKit document scanner (camera); mirrors the Android ML Kit capture flow.
struct DocumentScanner: UIViewControllerRepresentable {
    let onFinish: ([UIImage]) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> VNDocumentCameraViewController {
        let controller = VNDocumentCameraViewController()
        controller.delegate = context.coordinator
        return controller
    }

    func updateUIViewController(_ uiViewController: VNDocumentCameraViewController, context: Context) {}

    final class Coordinator: NSObject, VNDocumentCameraViewControllerDelegate {
        private let parent: DocumentScanner

        init(_ parent: DocumentScanner) { self.parent = parent }

        func documentCameraViewController(_ controller: VNDocumentCameraViewController, didFinishWith scan: VNDocumentCameraScan) {
            parent.onFinish((0..<scan.pageCount).map { scan.imageOfPage(at: $0) })
        }

        func documentCameraViewControllerDidCancel(_ controller: VNDocumentCameraViewController) {
            parent.onFinish([])
        }

        func documentCameraViewController(_ controller: VNDocumentCameraViewController, didFailWithError error: Error) {
            parent.onFinish([])
        }
    }
}
