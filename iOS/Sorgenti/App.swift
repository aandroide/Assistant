import UIKit

let VERSIONE = "iOS 0.1"
let PORTA: UInt16 = 8787

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
}

@objc(SceneDelegate)
final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    private var attesa: UIBackgroundTaskIdentifier = .invalid

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let ws = scene as? UIWindowScene else { return }
        let w = UIWindow(windowScene: ws)
        w.rootViewController = Schermata()
        w.makeKeyAndVisible()
        window = w
    }

    func sceneDidBecomeActive(_ scene: UIScene) {
        Stato.attiva = true
        Stato.uscitaAlle = nil
        // con Kodi su un altro dispositivo l'app deve restare aperta: lo schermo non si spegne da solo
        UIApplication.shared.isIdleTimerDisabled = true
        Ipv4Proxy.unico.avvia()
        Server.unico.avvia()
        // va chiesto prima di uscire: dopo, iOS potrebbe aver gia sospeso l'app
        chiediAttesa()
    }

    /// iOS sospende l'app poco dopo il passaggio a Kodi: si chiede il tempo in piu che concede,
    /// cosi Kodi fa in tempo a prendere i cookie.
    func sceneDidEnterBackground(_ scene: UIScene) {
        Stato.attiva = false
        Stato.uscitaAlle = Date()
        chiediAttesa()
        Diario.scrivi("app in secondo piano, iOS concede \(Int(min(UIApplication.shared.backgroundTimeRemaining, 999))) s")
        battito()
    }

    /// Nel diario resta l'ultimo secondo in cui l'app era ancora attiva.
    private func battito() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 5) { [weak self] in
            guard !Stato.attiva else { return }
            Diario.scrivi("ancora attiva dopo \(Stato.secondiDaUscita()) s")
            self?.battito()
        }
    }

    private func chiediAttesa() {
        guard attesa == .invalid else { return }
        attesa = UIApplication.shared.beginBackgroundTask(withName: "cookie per Kodi") { [weak self] in
            Diario.scrivi("iOS sospende l'app dopo \(Stato.secondiDaUscita()) s")
            // una porta lasciata aperta da un'app sospesa farebbe aspettare Kodi a vuoto
            Server.unico.ferma()
            Ipv4Proxy.unico.ferma()
            self?.chiudiAttesa()
        }
    }

    private func chiudiAttesa() {
        if attesa != .invalid {
            UIApplication.shared.endBackgroundTask(attesa)
            attesa = .invalid
        }
    }
}

/// Stato dell'app, letto e scritto solo dal thread principale.
enum Stato {
    static var attiva = false
    static var uscitaAlle: Date?

    static func secondiDaUscita() -> Int {
        guard let d = uscitaAlle else { return 0 }
        return Int(Date().timeIntervalSince(d))
    }
}

/// Elenco di cosa e successo, da copiare per segnalare un problema. Non contiene i valori dei cookie.
enum Diario {
    private static var righe: [String] = []

    static func scrivi(_ testo: String) {
        NSLog("S4Me %@", testo)
        let quando = Date()
        DispatchQueue.main.async {
            let f = DateFormatter()
            f.dateFormat = "HH:mm:ss"
            righe.append("\(f.string(from: quando)) \(testo)")
            if righe.count > 300 { righe.removeFirst() }
        }
    }

    @MainActor
    static func testo() -> String {
        let d = UIDevice.current
        return "S4Me Assistant \(VERSIONE), \(d.model), \(d.systemName) \(d.systemVersion)\n"
            + righe.joined(separator: "\n")
    }
}
