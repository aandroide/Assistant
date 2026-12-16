import Foundation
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
            if case .ready = s { Diario.scrivi("server in ascolto sulla porta \(PORTA)") }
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
                guard parti.count > 1 else {
                    self.invia(c, 400, Self.json(["error": "bad request"]))
                    return
                }
                let agente = testa.components(separatedBy: "\r\n")
                    .first { $0.lowercased().hasPrefix("user-agent:") } ?? "senza user-agent"
                Self.registra(parti[1], da: c.endpoint, agente: agente)
                self.rispondi(c, parti[1])
            } else if finita || errore != nil || tutto.count > 65536 {
                c.cancel()
            } else {
                self.leggi(c, tutto)
            }
        }
    }

    /// Nel diario va cosa chiede Kodi, senza i valori che potrebbero essere segreti.
    private static func registra(_ richiesta: String, da: NWEndpoint, agente: String) {
        guard let u = URLComponents(string: richiesta) else { return }
        var p: [String: String] = [:]
        for q in u.queryItems ?? [] { p[q.name] = q.value }
        var riga = "Kodi chiede \(u.path) da \(da), app \(Stato.attiva ? "aperta" : "in secondo piano"), \(agente)"
        if u.path == "/getSourceByPageFinished" {
            if let s = b64(p["url"]), let url = URL(string: s) {
                riga += "; sito \(url.host ?? "?")\(url.path)"
            }
            riga += "; tempo \(p["time"] ?? "-") ms; cookie atteso \(b64(p["returnWhenCookieNameFound"]) ?? "-")"
            riga += "; parametri \(p.keys.sorted().joined(separator: ","))"
        }
        Diario.scrivi(riga)
    }

    private func invia(_ c: NWConnection, _ codice: Int, _ b: Data) {
        Diario.scrivi("risposta a Kodi: \(codice), \(b.count) byte")
        let testa = "HTTP/1.1 \(codice) \(codice == 200 ? "OK" : "Error")\r\n"
            + "Content-Type: application/json; charset=utf-8\r\nContent-Length: \(b.count)\r\nConnection: close\r\n\r\n"
        c.send(content: Data(testa.utf8) + b, completion: .contentProcessed { _ in c.cancel() })
    }

    private static func json(_ corpo: [String: Any]) -> Data {
        (try? JSONSerialization.data(withJSONObject: corpo)) ?? Data("{}".utf8)
    }

    /// Tutto cio che serve con l'app in secondo piano si risolve qui, senza il thread principale.
    private func rispondi(_ c: NWConnection, _ richiesta: String) {
        func ok(_ corpo: [String: Any]) { invia(c, 200, Self.json(corpo)) }
        guard let u = URLComponents(string: richiesta) else {
            invia(c, 400, Self.json(["error": "bad request"]))
            return
        }
        var p: [String: String] = [:]
        for q in u.queryItems ?? [] { p[q.name] = q.value }
        switch u.path {
        case "/ping":
            // senza versionCode: S4Me propone gli aggiornamenti solo per l'app Android
            ok(["assistantVersion": VERSIONE, "wvbVersion": "WebKit", "busy": Stato.occupato,
                "needClick": Stato.serveTocco, "active": Stato.attiva, "background": Sfondo.acceso])
        case "/getSourceByPageFinished":
            guard let s = Self.b64(p["url"]), let url = URL(string: s), url.host != nil,
                  ["http", "https"].contains(url.scheme ?? "") else {
                invia(c, 400, Self.json(["error": "url mancante"]))
                return
            }
            let sito = Risolutore.nudo(url.host)
            if let pronto = Pronti.prendi(sito) {
                Diario.scrivi("\(sito): cookie consegnati a Kodi"
                    + (Stato.attiva ? "" : ", \(Stato.secondiDaUscita()) s dopo l'uscita dall'app"))
                invia(c, 200, pronto)
                return
            }
            guard Stato.attiva || Sfondo.acceso else {
                // in secondo piano iOS ferma il browser: la verifica non potrebbe andare avanti
                Diario.scrivi("\(sito): chiesto da Kodi con l'app in secondo piano")
                ok(["error": "Apri S4Me Assistant e verifica \(sito)"])
                return
            }
            let secondi = min(max((Double(p["time"] ?? "") ?? 30000) / 1000, 5), 180)
            let nome = Self.b64(p["returnWhenCookieNameFound"])?.components(separatedBy: "|").last
            Task { @MainActor in
                let r = await Risolutore.unico.risolvi(url, secondi: secondi, cookie: nome, daKodi: true)
                self.invia(c, 200, Self.json(r))
            }
        case "/open":
            // su iOS un'app non puo venire davanti da sola
            ok(["opened": Stato.attiva, "already": Stato.attiva, "permission": false])
        case "/clearCookies":
            Task { @MainActor in
                await Risolutore.unico.cancellaTutto()
                self.invia(c, 200, Self.json(["ok": true]))
            }
        default:
            invia(c, 404, Self.json(["error": "not found"]))
        }
    }

    private static func b64(_ v: String?) -> String? {
        guard let v = v, let d = Data(base64Encoded: v.replacingOccurrences(of: " ", with: "+")) else { return nil }
        return String(data: d, encoding: .utf8)
    }
}
