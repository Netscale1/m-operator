import SwiftUI
import UIKit
import Shared

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea()
                .statusBarHidden(true)
                .persistentSystemOverlays(.hidden)
        }
    }
}

/// Phone screens stay upright; an iPad or the open screen of a foldable turns freely.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        HostController.orientations(for: window)
    }
}

/// Hosts the shared Compose UI (the same screens as the Android app).
struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { HostController() }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

/// Holds the Compose controller and asks for the orientations again when the screen changes size, as when
/// a foldable opens or closes.
final class HostController: UIViewController {
    static func orientations(for window: UIWindow?) -> UIInterfaceOrientationMask {
        guard let bounds = window?.windowScene?.screen.bounds else { return .portrait }
        return min(bounds.width, bounds.height) >= 600 ? .all : .portrait
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        let content = MainViewControllerKt.MainViewController()
        addChild(content)
        content.view.frame = view.bounds
        content.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(content.view)
        content.didMove(toParent: self)
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        refreshOrientations()
    }

    override func viewWillTransition(to size: CGSize, with coordinator: UIViewControllerTransitionCoordinator) {
        super.viewWillTransition(to: size, with: coordinator)
        coordinator.animate(alongsideTransition: nil) { [weak self] _ in self?.refreshOrientations() }
    }

    private func refreshOrientations() {
        guard let window = view.window, let scene = window.windowScene else { return }
        window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
        let mask = Self.orientations(for: window)
        if mask == .portrait && scene.effectiveGeometry.interfaceOrientation != .portrait {
            scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait))
        }
    }
}
