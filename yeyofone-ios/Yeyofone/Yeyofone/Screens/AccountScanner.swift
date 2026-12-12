import AVFoundation
import SwiftUI
import Vision
import VisionKit

struct AccountScanner: View {
    var finish: (ScannedSipAccount?) -> Void
    @State private var cameraReady = false
    @State private var message: String?

    var body: some View {
        NavigationStack {
            Group {
                if let message {
                    ContentUnavailableView(message, systemImage: "qrcode.viewfinder")
                } else if cameraReady {
                    Camera { text in
                        if let draft = ScannedSipAccount.parse(text) { finish(draft) }
                        else { message = String(localized: "Unrecognized SIP account QR code. Close and try another code.") }
                    } unavailable: {
                        message = String(localized: "The camera is unavailable. Close to enter the account manually.")
                    }
                } else { ProgressView() }
            }
            .navigationTitle("Scan SIP account QR code")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { finish(nil) } } }
            .task {
                let granted = await AVCaptureDevice.requestAccess(for: .video)
                guard !Task.isCancelled else { return }
                if !granted {
                    message = String(localized: "Allow camera access in Settings to scan a SIP account QR code.")
                } else if DataScannerViewController.isSupported && DataScannerViewController.isAvailable {
                    cameraReady = true
                } else {
                    message = String(localized: "The camera is unavailable. Close to enter the account manually.")
                }
            }
        }
    }

    private struct Camera: UIViewControllerRepresentable {
        let found: (String) -> Void
        let unavailable: () -> Void
        func makeCoordinator() -> Coordinator { Coordinator(self) }
        func makeUIViewController(context: Context) -> DataScannerViewController {
            let controller = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])])
            controller.delegate = context.coordinator
            DispatchQueue.main.async {
                do { try controller.startScanning() } catch { unavailable() }
            }
            return controller
        }
        func updateUIViewController(_ controller: DataScannerViewController, context: Context) {}
        static func dismantleUIViewController(_ controller: DataScannerViewController, coordinator: Coordinator) {
            controller.stopScanning()
        }

        final class Coordinator: NSObject, DataScannerViewControllerDelegate {
            let camera: Camera
            var handled = false
            init(_ camera: Camera) { self.camera = camera }
            func dataScanner(_ scanner: DataScannerViewController, didAdd added: [RecognizedItem], allItems: [RecognizedItem]) {
                guard !handled else { return }
                for case .barcode(let barcode) in added {
                    if let text = barcode.payloadStringValue {
                        handled = true
                        scanner.stopScanning()
                        camera.found(text)
                        return
                    }
                }
            }
            func dataScanner(_ scanner: DataScannerViewController, becameUnavailableWithError error: DataScannerViewController.ScanningUnavailable) {
                if !handled { camera.unavailable() }
            }
        }
    }
}
