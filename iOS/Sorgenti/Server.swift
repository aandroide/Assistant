import UIKit
import Network

/// Server HTTP per S4Me, con le stesse richieste dell'app Android: /ping, /getSourceByPageFinished,
/// /open, /clearCookies. Accetta solo connessioni da questo dispositivo e dalla rete locale.
final class Server {
    static let unico = Server()
    private let coda = DispatchQueue(label: "s4me.server")
    private var ascolto: NWListener?

    func avvia() { coda.async { self.apri(tentativi: 5) } }

    func ferma() {
        coda.async {
            self.ascolto?.cancel()
            self.ascolto = nil
        }
    }

    private func apri(tentativi: Int) {
        if let vecchio = ascolto {
            // la porta torna libera solo quando il vecchio server ha finito di chiudersi
            ascolto = nil
            vecchio.stateUpdateHandler = { [weak self] s in
                if case .cancelled = s { self?.apri(tentativi: tentativi) }
            }
            vecchio.cancel()
            return
        }
        let p = NWParameters.tcp
        p.allowLocalEndpointReuse = true
        guard let l = try? NWListener(using: p, on: NWEndpoint.Port(rawValue: PORTA)!) else {
            Diario.scrivi("server non avviato")
            return
        }
        l.newConnectionHandler = { [weak self] c in self?.accogli(c) }
        l.stateUpdateHandler = { [weak self, weak l] s in
            if case .failed(let e) = s {
                Diario.scrivi("server: \(e)")
                l?.cancel()
                guard let self = self, tentativi > 1, self.ascolto === l else { return }
                self.ascolto = nil
                self.coda.asyncAfter(deadline: .now() + 1) { self.apri(tentativi: tentativi - 1) }
            }
        }
        ascolto = l
        l.start(queue: coda)
    }

    private func accogli(_ c: NWConnection) {
        guard Rete.locale(c.endpoint) else {
            c.cancel()
            return
        }
        c.start(queue: coda)
        leggi(c, Data())
    }

    private func leggi(_ c: NWConnection, _ finora: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 65536) { dati, _, finita, errore in
            let tutto = finora + (dati ?? Data())
            if let fine = tutto.range(of: Data("\r\n\r\n".utf8)) {
                let testa = String(decoding: tutto[..<fine.lowerBound], as: UTF8.self)
                let parti = (testa.components(separatedBy: "\r\n").first ?? "").components(separatedBy: " ")
                Task { @MainActor in
                    if parti.count > 1 {
                        let r = await Self.rispondi(parti[1])
                        self.invia(c, r.0, r.1)
                    } else {
                        self.invia(c, 400, ["error": "bad request"])
                    }
                }
            } else if finita || errore != nil || tutto.count > 65536 {
                c.cancel()
            } else {
                self.leggi(c, tutto)
            }
        }
    }

    private func invia(_ c: NWConnection, _ codice: Int, _ corpo: [String: Any]) {
        let b = (try? JSONSerialization.data(withJSONObject: corpo)) ?? Data("{}".utf8)
        let testa = "HTTP/1.1 \(codice) \(codice == 200 ? "OK" : "Error")\r\n"
            + "Content-Type: application/json; charset=utf-8\r\nContent-Length: \(b.count)\r\nConnection: close\r\n\r\n"
        c.send(content: Data(testa.utf8) + b, completion: .contentProcessed { _ in c.cancel() })
    }

    @MainActor
    private static func rispondi(_ richiesta: String) async -> (Int, [String: Any]) {
        guard let u = URLComponents(string: richiesta) else { return (400, ["error": "bad request"]) }
        var p: [String: String] = [:]
        for q in u.queryItems ?? [] { p[q.name] = q.value }
        let r = Risolutore.unico
        switch u.path {
        case "/ping":
            // senza versionCode: S4Me propone gli aggiornamenti solo per l'app Android
            return (200, ["assistantVersion": VERSIONE, "wvbVersion": "WebKit \(UIDevice.current.systemVersion)",
                          "busy": r.occupato, "needClick": r.serveTocco, "active": Stato.attiva])
        case "/getSourceByPageFinished":
            guard let s = b64(p["url"]), let url = URL(string: s), url.host != nil,
                  ["http", "https"].contains(url.scheme ?? "") else { return (400, ["error": "url mancante"]) }
            let secondi = min(max((Double(p["time"] ?? "") ?? 30000) / 1000, 5), 180)
            let nome = b64(p["returnWhenCookieNameFound"])?.components(separatedBy: "|").last
            return (200, await r.perKodi(url, secondi: secondi, cookie: nome))
        case "/open":
            // su iOS un'app non puo venire davanti da sola
            return (200, ["opened": Stato.attiva, "already": Stato.attiva, "permission": false])
        case "/clearCookies":
            await r.cancellaTutto()
            return (200, ["ok": true])
        default:
            return (404, ["error": "not found"])
        }
    }

    private static func b64(_ v: String?) -> String? {
        guard let v = v, let d = Data(base64Encoded: v.replacingOccurrences(of: " ", with: "+")) else { return nil }
        return String(data: d, encoding: .utf8)
    }
}
