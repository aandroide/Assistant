import UIKit
import WebKit

/// Apre il sito nel browser dell'app, aspetta che l'utente superi la verifica e raccoglie i cookie.
/// La verifica la supera sempre la persona: qui non si preme e non si compila nulla.
@MainActor
final class Risolutore: NSObject, WKNavigationDelegate {
    static let unico = Risolutore()

    private struct Pronto {
        let dati: [String: Any]
        let quando: Date
        let chiestoDaKodi: Bool
        var consegnato = false
    }

    /// Per quanto si tiene pronto un risultato in attesa che Kodi lo prenda
    private static let valido: TimeInterval = 120
    /// Con il cookie gia arrivato, attesa massima della pagina vera
    private static let attesaPagina: TimeInterval = 3
    /// Verifica ancora ferma dopo questo tempo: probabilmente aspetta un tocco
    private static let dopoServeTocco: TimeInterval = 6

    let web: WKWebView
    var avviso: (String) -> Void = { _ in }
    private(set) var occupato = false
    private(set) var serveTocco = ""
    private var caricate = 0
    private var errore = ""
    private var pronti: [String: Pronto] = [:]

    private override init() {
        web = WKWebView(frame: .zero, configuration: WKWebViewConfiguration())
        super.init()
        web.navigationDelegate = self
        web.isOpaque = false
        web.backgroundColor = .black
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        caricate += 1
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        // caricamento sostituito da un altro: non e un errore
        if (error as NSError).code != NSURLErrorCancelled { errore = error.localizedDescription }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        Diario.scrivi("iOS ha chiuso la pagina, la ricarico")
        webView.reload()
    }

    // MARK: richiesta di Kodi

    func perKodi(_ url: URL, secondi: Double, cookie: String?) async -> [String: Any] {
        let sito = Self.nudo(url.host)
        if var p = pronti[sito], Date().timeIntervalSince(p.quando) < Self.valido,
           !Stato.attiva || (!p.chiestoDaKodi && !p.consegnato) {
            p.consegnato = true
            pronti[sito] = p
            Diario.scrivi("\(sito): cookie consegnati a Kodi"
                + (Stato.attiva ? "" : ", \(Stato.secondiDaUscita()) s dopo l'uscita dall'app"))
            return p.dati
        }
        if !Stato.attiva {
            // in secondo piano iOS ferma il browser: la verifica non potrebbe andare avanti
            Diario.scrivi("\(sito): chiesto da Kodi con l'app in secondo piano")
            return ["error": "Apri S4Me Assistant e verifica \(sito)"]
        }
        return await risolvi(url, secondi: secondi, cookie: cookie, daKodi: true)
    }

    // MARK: verifica

    func risolvi(_ url: URL, secondi: Double, cookie nome: String?, daKodi: Bool) async -> [String: Any] {
        while occupato { await Self.dormi(0.2) }
        occupato = true
        defer {
            occupato = false
            serveTocco = ""
        }
        let sito = Self.nudo(url.host)
        Diario.scrivi("\(sito): verifica avviata" + (daKodi ? " da Kodi" : ""))
        avviso("Verifica di \(sito) in corso. Se compare una casella, spuntala.")

        // un cookie vecchio farebbe sembrare superata una verifica ancora in corso
        if let nome = nome { await cancella(nome, sito) }
        if #available(iOS 17.0, *) {
            web.configuration.websiteDataStore.proxyConfigurations = Ipv4Proxy.unico.configurazioni()
        }
        let prima = caricate
        errore = ""
        web.load(URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData))

        let inizio = Date()
        var cookieAlle: Date?
        var superata = false
        while Date().timeIntervalSince(inizio) < secondi {
            await Self.dormi(0.3)
            let pagina = caricate > prima && !web.isLoading
            if let nome = nome, await haCookie(nome, sito) {
                let arrivo = cookieAlle ?? Date()
                cookieAlle = arrivo
                var aperta = false
                if pagina { aperta = await !inVerifica() }
                if aperta || Date().timeIntervalSince(arrivo) > Self.attesaPagina {
                    superata = true
                    break
                }
                continue
            }
            if pagina {
                if await !inVerifica() {
                    superata = true
                    break
                }
                if serveTocco.isEmpty, Date().timeIntervalSince(inizio) > Self.dopoServeTocco {
                    serveTocco = url.host ?? sito
                }
            }
            if !errore.isEmpty { break }
        }

        let fine = web.url ?? url
        let html = await js("document.documentElement.outerHTML")
        let agente = await js("navigator.userAgent")
        let cookie = await cookieDi([sito, Self.nudo(fine.host)])
        let dati: [String: Any] = [
            "assistantVersion": VERSIONE,
            "wvbVersion": "WebKit \(UIDevice.current.systemVersion)",
            "userAgent": agente,
            "url": fine.absoluteString,
            "title": web.title ?? "",
            "solved": superata,
            "blocked": !superata && errore.isEmpty,
            "cookiesList": cookie.map { "\($0.name)=\($0.value)" }.joined(separator: "; "),
            "cookies": cookie.map { Self.descrivi($0) },
            "htmlSources": [["url": fine.absoluteString, "source": html]],
            "urls": [fine.absoluteString]
        ]
        let trovato = cookie.contains { $0.name == nome }
        let durata = Int(Date().timeIntervalSince(inizio))
        let esito = superata ? (trovato ? "superata" : "si apre senza verifica") : "non superata"
        Diario.scrivi("\(sito): \(esito) in \(durata) s, \(cookie.count) cookie"
            + (errore.isEmpty ? "" : ", errore: \(errore)"))
        if superata {
            pronti[sito] = Pronto(dati: dati, quando: Date(), chiestoDaKodi: daKodi)
            if !trovato {
                avviso("\(sito) si apre senza verifica: non ci sono cookie da passare a Kodi.")
            } else if daKodi {
                avviso("Verifica di \(sito) superata, cookie inviati a Kodi.")
            } else {
                avviso("Verifica di \(sito) superata. Torna subito su Kodi e riapri il canale: "
                    + "iOS lascia attiva l'app solo per pochi secondi.")
            }
        } else if !errore.isEmpty {
            avviso("\(sito) non si apre: \(errore)")
            return ["error": errore]
        } else {
            avviso("Verifica di \(sito) non superata. Riprova.")
        }
        return dati
    }

    func cancellaTutto() async {
        pronti = [:]
        await web.configuration.websiteDataStore.removeData(
            ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
    }

    // MARK: pagina

    private func js(_ codice: String) async -> String {
        await withCheckedContinuation { c in
            web.evaluateJavaScript(codice) { v, _ in c.resume(returning: v.map { "\($0)" } ?? "") }
        }
    }

    private func inVerifica() async -> Bool {
        let t = (web.title ?? "").lowercased()
        let frasi = ["just a moment", "un momento", "un attimo", "attention required", "checking your browser",
                     "ci siamo quasi", "stiamo verificando", "attendere", "verifying you are human", "cloudflare"]
        if frasi.contains(where: { t.contains($0) }) { return true }
        return await js("String(typeof window._cf_chl_opt !== 'undefined' || "
            + "!!document.querySelector('#challenge-form,#challenge-running,#challenge-stage,"
            + "#cf-chl-widget,#challenge-error-text'))") != "false"
    }

    // MARK: cookie

    private func tutti() async -> [HTTPCookie] {
        await withCheckedContinuation { c in
            web.configuration.websiteDataStore.httpCookieStore.getAllCookies { c.resume(returning: $0) }
        }
    }

    private func cookieDi(_ siti: [String]) async -> [HTTPCookie] {
        await tutti().filter { c in
            let d = Self.nudo(c.domain)
            return siti.contains { $0 == d || $0.hasSuffix("." + d) }
        }
    }

    private func haCookie(_ nome: String, _ sito: String) async -> Bool {
        await cookieDi([sito, Self.nudo(web.url?.host)]).contains { $0.name == nome && !$0.value.isEmpty }
    }

    private func cancella(_ nome: String, _ sito: String) async {
        let negozio = web.configuration.websiteDataStore.httpCookieStore
        for c in await cookieDi([sito]) where c.name == nome {
            await withCheckedContinuation { (k: CheckedContinuation<Void, Never>) in
                negozio.delete(c) { k.resume() }
            }
        }
    }

    private static func descrivi(_ c: HTTPCookie) -> [String: Any] {
        var d: [String: Any] = ["name": c.name, "value": c.value, "domain": c.domain,
                                "path": c.path, "secure": c.isSecure]
        if let s = c.expiresDate { d["expires"] = Int(s.timeIntervalSince1970) }
        return d
    }

    /// Dominio senza punto iniziale e senza www
    private static func nudo(_ host: String?) -> String {
        var h = (host ?? "").lowercased()
        if h.hasPrefix(".") { h.removeFirst() }
        if h.hasPrefix("www.") { h.removeFirst(4) }
        return h
    }

    private static func dormi(_ s: Double) async {
        try? await Task.sleep(nanoseconds: UInt64(s * 1_000_000_000))
    }
}
