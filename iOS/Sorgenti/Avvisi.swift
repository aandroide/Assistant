import UserNotifications

/// Notifica locale per una verifica che aspetta un tocco: con l'app in secondo piano l'utente
/// non se ne accorgerebbe. Toccando la notifica si apre l'app.
enum Avvisi {
    private static let id = "tocco"

    /// La prima volta iOS chiede il permesso; le volte dopo non chiede piu
    static func chiedi() {
        // nelle prove automatiche nessuno potrebbe rispondere all'avviso di sistema, che resterebbe
        // davanti all'app e le impedirebbe di tornare attiva
        if UserDefaults.standard.bool(forKey: "senzaNotifiche") { return }
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { ok, errore in
            Diario.scrivi("notifiche " + (ok ? "consentite" : "non consentite")
                + (errore.map { ": \($0.localizedDescription)" } ?? ""))
        }
    }

    static func tocco(_ sito: String) {
        let c = UNMutableNotificationContent()
        c.title = "S4Me Assistant"
        c.body = "Tocca per completare la verifica di \(sito)"
        c.sound = .default
        let r = UNNotificationRequest(identifier: id, content: c, trigger: nil)
        UNUserNotificationCenter.current().add(r) { errore in
            Diario.scrivi(errore.map { "notifica non inviata: \($0.localizedDescription)" }
                ?? "notifica inviata: \(sito) aspetta un tocco")
        }
    }

    static func togli() {
        let n = UNUserNotificationCenter.current()
        n.removeDeliveredNotifications(withIdentifiers: [id])
        n.removePendingNotificationRequests(withIdentifiers: [id])
    }
}
