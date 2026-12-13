import Foundation
import Network

/// Proxy interno che esce solo in IPv4, come Kodi. Il cookie di Cloudflare vale per l'indirizzo che ha
/// superato la verifica: se il browser uscisse in IPv6 e Kodi in IPv4 non varrebbe.
/// Ascolta solo su questo dispositivo. Serve iOS 17, sulle versioni precedenti il browser esce da solo.
final class Ipv4Proxy {
    static let unico = Ipv4Proxy()
    private let coda = DispatchQueue(label: "s4me.ipv4")
    private let blocco = NSLock()
    private var ascolto: NWListener?
    private var porta: NWEndpoint.Port?

    @available(iOS 17.0, *)
    func configurazioni() -> [ProxyConfiguration] {
        blocco.lock()
        defer { blocco.unlock() }
        guard let p = porta else {
            Diario.scrivi("proxy IPv4 non pronto")
            return []
        }
        return [ProxyConfiguration(httpCONNECTProxy: .hostPort(host: "127.0.0.1", port: p), tlsOptions: nil)]
    }

    func avvia() {
        guard #available(iOS 17.0, *) else { return }
        coda.async {
            self.ascolto?.cancel()
            self.segna(nil)
            let p = NWParameters.tcp
            p.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
            guard let l = try? NWListener(using: p) else { return }
            l.newConnectionHandler = { [weak self] c in
                guard let self = self else { return }
                c.start(queue: self.coda)
                self.richiesta(c, Data())
            }
            l.stateUpdateHandler = { [weak self, weak l] s in
                if case .ready = s { self?.segna(l?.port) }
                if case .failed = s { self?.segna(nil) }
            }
            self.ascolto = l
            l.start(queue: self.coda)
        }
    }

    func ferma() {
        coda.async {
            self.ascolto?.cancel()
            self.ascolto = nil
            self.segna(nil)
        }
    }

    private func segna(_ p: NWEndpoint.Port?) {
        blocco.lock()
        porta = p
        blocco.unlock()
    }

    private func richiesta(_ c: NWConnection, _ finora: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 16384) { dati, _, finita, errore in
            let tutto = finora + (dati ?? Data())
            guard let fine = tutto.range(of: Data("\r\n\r\n".utf8)) else {
                if finita || errore != nil || tutto.count > 16384 { c.cancel() } else { self.richiesta(c, tutto) }
                return
            }
            // CONNECT sito.com:443 HTTP/1.1
            let parti = String(decoding: tutto[..<fine.lowerBound], as: UTF8.self)
                .components(separatedBy: "\r\n")[0].components(separatedBy: " ")
            guard parti.count > 1, parti[0] == "CONNECT", let due = parti[1].lastIndex(of: ":"),
                  let n = UInt16(parti[1][parti[1].index(after: due)...]), let porta = NWEndpoint.Port(rawValue: n)
            else {
                c.cancel()
                return
            }
            self.collega(c, String(parti[1][..<due]), porta, Data(tutto[fine.upperBound...]))
        }
    }

    private func collega(_ c: NWConnection, _ host: String, _ porta: NWEndpoint.Port, _ resto: Data) {
        let p = NWParameters.tcp
        (p.defaultProtocolStack.internetProtocol as? NWProtocolIP.Options)?.version = .v4
        let fuori = NWConnection(host: NWEndpoint.Host(host), port: porta, using: p)
        fuori.stateUpdateHandler = { s in
            switch s {
            case .ready:
                fuori.stateUpdateHandler = nil
                c.send(content: Data("HTTP/1.1 200 Connection established\r\n\r\n".utf8),
                       completion: .contentProcessed { _ in })
                if !resto.isEmpty { fuori.send(content: resto, completion: .contentProcessed { _ in }) }
                self.passa(da: c, a: fuori)
                self.passa(da: fuori, a: c)
            case .failed, .waiting:
                fuori.stateUpdateHandler = nil
                fuori.cancel()
                c.send(content: Data("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".utf8),
                       completion: .contentProcessed { _ in c.cancel() })
            default:
                break
            }
        }
        fuori.start(queue: coda)
    }

    private func passa(da: NWConnection, a: NWConnection) {
        da.receive(minimumIncompleteLength: 1, maximumLength: 65536) { dati, _, finita, errore in
            if let d = dati, !d.isEmpty {
                a.send(content: d, completion: .contentProcessed { e in
                    if e != nil || finita || errore != nil {
                        da.cancel()
                        a.cancel()
                    } else {
                        self.passa(da: da, a: a)
                    }
                })
            } else {
                da.cancel()
                a.cancel()
            }
        }
    }
}
