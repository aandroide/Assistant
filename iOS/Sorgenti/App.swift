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
        Diario.scrivi("app in primo piano")
        Stato.attiva = true
        Stato.uscitaAlle = nil
        // con Kodi su un altro dispositivo l'app deve restare aperta: lo schermo non si spegne da solo
        UIApplication.shared.isIdleTimerDisabled = true
        Ipv4Proxy.unico.avvia()
        Server.unico.avvia()
        Sfondo.applica()
        Avvisi.togli()
        // va chiesto prima di uscire: dopo, iOS potrebbe aver gia sospeso l'app
        chiediAttesa()
        // il permesso per le notifiche mostra un avviso di sistema: dopo che server e audio sono partiti
        DispatchQueue.main.asyncAfter(deadline: .now() + 3) { Avvisi.chiedi() }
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
            // il diario tiene 800 righe: dopo il primo minuto basta una riga al minuto
            let s = Stato.secondiDaUscita()
            if s < 60 || s % 60 < 5 { Diario.scrivi("ancora attiva dopo \(s) s") }
            self?.battito()
        }
    }

    private func chiediAttesa() {
        guard attesa == .invalid else { return }
        attesa = UIApplication.shared.beginBackgroundTask(withName: "cookie per Kodi") { [weak self] in
            // con l'audio muto acceso l'app non viene sospesa: porte e server restano aperti
            if Sfondo.acceso {
                Diario.scrivi("tempo concesso finito, ma l'audio muto tiene attiva l'app")
                self?.chiudiAttesa()
                return
            }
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

/// Stato letto anche dal server. In secondo piano iOS rallenta il thread principale anche per piu di
/// dieci secondi: la risposta a Kodi non deve passare da li.
enum Stato {
    private static let blocco = NSLock()
    private static var v = (attiva: false, uscita: Date?.none, occupato: false, tocco: "")

    private static func con<T>(_ f: () -> T) -> T {
        blocco.lock()
        defer { blocco.unlock() }
        return f()
    }

    static var attiva: Bool {
        get { con { v.attiva } }
        set { con { v.attiva = newValue } }
    }
    static var uscitaAlle: Date? {
        get { con { v.uscita } }
        set { con { v.uscita = newValue } }
    }
    static var occupato: Bool {
        get { con { v.occupato } }
        set { con { v.occupato = newValue } }
    }
    /// Sito la cui verifica aspetta un tocco, vuoto se nessuno
    static var serveTocco: String {
        get { con { v.tocco } }
        set { con { v.tocco = newValue } }
    }

    static func secondiDaUscita() -> Int {
        guard let d = uscitaAlle else { return 0 }
        return Int(Date().timeIntervalSince(d))
    }
}

/// Risultati delle verifiche superate, gia pronti da inviare a Kodi.
enum Pronti {
    private struct Voce {
        let dati: Data
        let quando: Date
        let chiestoDaKodi: Bool
        var consegnato = false
    }

    /// Per quanto si tiene pronto un risultato in attesa che Kodi lo prenda
    private static let valido: TimeInterval = 120
    private static let blocco = NSLock()
    private static var voci: [String: Voce] = [:]

    static func metti(_ sito: String, _ dati: [String: Any], chiestoDaKodi: Bool) {
        guard let d = try? JSONSerialization.data(withJSONObject: dati) else { return }
        blocco.lock()
        voci[sito] = Voce(dati: d, quando: Date(), chiestoDaKodi: chiestoDaKodi)
        blocco.unlock()
    }

    /// Con l'app aperta vale una volta sola e solo se la verifica l'ha avviata l'utente: se Kodi richiede
    /// di nuovo lo stesso sito vuol dire che quei cookie non bastano piu.
    static func prendi(_ sito: String) -> Data? {
        let attiva = Stato.attiva || Sfondo.acceso
        blocco.lock()
        defer { blocco.unlock() }
        guard var p = voci[sito], Date().timeIntervalSince(p.quando) < valido,
              !attiva || (!p.chiestoDaKodi && !p.consegnato) else { return nil }
        p.consegnato = true
        voci[sito] = p
        return p.dati
    }

    static func svuota() {
        blocco.lock()
        voci = [:]
        blocco.unlock()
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
            if righe.count > 800 { righe.removeFirst() }
        }
    }

    @MainActor
    static func testo() -> String {
        let d = UIDevice.current
        return "S4Me Assistant \(VERSIONE), \(d.model), \(d.systemName) \(d.systemVersion)\n"
            + righe.joined(separator: "\n")
    }
}
