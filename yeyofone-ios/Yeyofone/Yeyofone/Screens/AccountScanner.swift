import AVFoundation
import SwiftUI
import Vision
import VisionKit

struct AccountScanner: View {
    var onManual: () -> Void
    var finish: (ScannedSipAccount?) -> Void
    @State private var cameraReady = false
    @State private var message: String?

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("SIP accounts").font(.subheadline.weight(.semibold)).foregroundStyle(Palette.textSecondary)
                Spacer()
                Button { finish(nil) } label: {
                    Image(systemName: "xmark").frame(width: 44, height: 44)
                }.accessibilityLabel("Close")
            }
            .padding(.horizontal, 16)
            ScrollView {
                VStack(spacing: 0) {
                    Text("Scan account QR code").font(.title2.bold())
                    Text("Center the QR code from your SIP provider inside the frame.")
                        .foregroundStyle(Palette.textSecondary).padding(.top, 8)
                    ZStack {
                        Color(hex: 0x0F172A)
                        if let message {
                            VStack(spacing: 12) {
                                Text(message).foregroundStyle(.white)
                                if cameraReady {
                                    Button("Scan again") { self.message = nil }
                                        .foregroundStyle(.white).buttonStyle(.bordered)
                                } else if AVCaptureDevice.authorizationStatus(for: .video) == .denied,
                                          let url = URL(string: UIApplication.openSettingsURLString) {
                                    Link("Open settings", destination: url).foregroundStyle(.white)
                                }
                            }.padding(24)
                        } else if cameraReady {
                            Camera { text in
                                if let draft = ScannedSipAccount.parse(text) { finish(draft) }
                                else { message = String(localized: "This QR code does not contain a supported SIP account.") }
                            } unavailable: {
                                message = String(localized: "The camera is unavailable.")
                            }
                            Canvas { context, size in
                                var marks = Path()
                                for x in [size.width * 0.15, size.width * 0.85] {
                                    for y in [size.height * 0.15, size.height * 0.85] {
                                        marks.move(to: CGPoint(x: x < size.width / 2 ? x + 22 : x - 22, y: y))
                                        marks.addLine(to: CGPoint(x: x, y: y))
                                        marks.addLine(to: CGPoint(x: x, y: y < size.height / 2 ? y + 22 : y - 22))
                                    }
                                }
                                context.stroke(marks, with: .color(.white), style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
                            }.allowsHitTesting(false)
                        } else { ProgressView().tint(.white) }
                    }
                    .aspectRatio(1, contentMode: .fit)
                    .frame(maxWidth: 300)
                    .clipShape(RoundedRectangle(cornerRadius: 24))
                    .padding(.top, 24)
                    Button(action: onManual) {
                        Label("Enter details manually", systemImage: "keyboard")
                    }.padding(.top, 20)
                }
                .multilineTextAlignment(.center)
                .padding(24)
                .frame(maxWidth: .infinity)
            }
        }
        .background(Palette.backgroundGray)
        .foregroundStyle(Palette.textPrimary)
        .tint(Palette.accentBlue)
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
            if AVCaptureDevice.authorizationStatus(for: .video) == .authorized && !cameraReady { checkAvailability() }
        }
        .task {
            let granted = await AVCaptureDevice.requestAccess(for: .video)
            guard !Task.isCancelled else { return }
            if granted { checkAvailability() }
            else { message = String(localized: "Allow camera access to scan your account QR code.") }
        }
    }

    private func checkAvailability() {
        cameraReady = DataScannerViewController.isSupported && DataScannerViewController.isAvailable
        message = cameraReady ? nil : String(localized: "The camera is unavailable.")
    }

    private struct Camera: UIViewControllerRepresentable {
        let found: (String) -> Void
        let unavailable: () -> Void
        func makeCoordinator() -> Coordinator { Coordinator(self) }
        func makeUIViewController(context: Context) -> DataScannerViewController {
            let controller = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])], isGuidanceEnabled: false)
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
