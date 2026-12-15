import UIKit
import WebKit

/// Apre il sito nel browser dell'app, aspetta che l'utente superi la verifica e raccoglie i cookie.
/// La verifica la supera sempre la persona: qui non si preme e non si compila nulla.
@MainActor
final class Risolutore: NSObject, WKNavigationDelegate {
    static let unico = Risolutore()

    /// Con il cookie gia arrivato, attesa massima della pagina vera
    private static let attesaPagina: TimeInterval = 3
    /// Verifica ancora ferma dopo questo tempo: probabilmente aspetta un tocco
    private static let dopoServeTocco: TimeInterval = 6

    let web: WKWebView
    var avviso: (String) -> Void = { _ in }
    private var caricate = 0
    private var errore = ""

    private override init() {
        let conf = WKWebViewConfiguration()
        // senza questo l'audio della prova nella pagina non parte da solo
        conf.mediaTypesRequiringUserActionForPlayback = []
        web = WKWebView(frame: .zero, configuration: conf)
        super.init()
        web.navigationDelegate = self
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        caricate += 1
        Diario.scrivi("pagina caricata: \(Self.breve(webView.url)), titolo \"\(webView.title ?? "")\"")
    }

    /// Pagine e frame che il sito apre: serve a capire da quali host arrivano i video.
    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        Diario.scrivi("naviga (\(navigationAction.targetFrame?.isMainFrame == false ? "frame" : "pagina")): "
            + Self.breve(navigationAction.request.url))
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
                 decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        if let r = navigationResponse.response as? HTTPURLResponse {
            Diario.scrivi("risposta \(r.statusCode) da \(Self.breve(r.url)), \(r.mimeType ?? "?")")
        }
        decisionHandler(.allow)
    }

    /// Solo dominio e percorso: gli indirizzi completi possono contenere codici personali.
    nonisolated static func breve(_ u: URL?) -> String {
        guard let u = u else { return "-" }
        return "\(u.host ?? "?")\(String(u.path.prefix(60)))"
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        // caricamento sostituito da un altro: non e un errore
        if (error as NSError).code != NSURLErrorCancelled { errore = error.localizedDescription }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        Diario.scrivi("iOS ha chiuso la pagina, la ricarico")
        webView.reload()
    }

    /// Aggiunge o toglie l'audio nella pagina: vale dalla prossima pagina caricata
    func applicaAudioPagina() {
        let u = web.configuration.userContentController
        u.removeAllUserScripts()
        if Sfondo.vocePagina {
            u.addUserScript(WKUserScript(source: Sfondo.scriptPagina, injectionTime: .atDocumentStart,
                                         forMainFrameOnly: false))
        }
        if Sfondo.paginaVisibile {
            u.addUserScript(WKUserScript(source: Sfondo.scriptVisibile, injectionTime: .atDocumentStart,
                                         forMainFrameOnly: false))
        }
    }

    /// Come la pagina vede se stessa: serve a capire perche la verifica aspetta in secondo piano
    private func statoPagina() async -> String {
        await js("document.visibilityState + ', hidden=' + document.hidden + ', focus=' + document.hasFocus()")
    }

    // MARK: verifica

    func risolvi(_ url: URL, secondi: Double, cookie nome: String?, daKodi: Bool) async -> [String: Any] {
        while Stato.occupato { await Self.dormi(0.2) }
        Stato.occupato = true
        defer {
            Stato.occupato = false
            Stato.serveTocco = ""
        }
        let sito = Self.nudo(url.host)
        Diario.scrivi("\(sito): verifica avviata" + (daKodi ? " da Kodi" : ""))
        avviso("Verifica di \(sito) in corso. Se compare una casella, spuntala.")

        // un cookie vecchio farebbe sembrare superata una verifica ancora in corso
        if let nome = nome { await cancella(nome, sito) }
        if #available(iOS 17.0, *) {
            web.configuration.websiteDataStore.proxyConfigurations = Ipv4Proxy.unico.configurazioni()
        }
        applicaAudioPagina()
        Diario.scrivi("audio nella pagina: \(Sfondo.vocePagina ? "acceso" : "spento"), "
            + "pagina sempre visibile: \(Sfondo.paginaVisibile ? "acceso" : "spento")")
        let prima = caricate
        errore = ""
        web.load(URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData))

        let inizio = Date()
        var cookieAlle: Date?
        var superata = false
        var controlli = 0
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
                if Stato.serveTocco.isEmpty, Date().timeIntervalSince(inizio) > Self.dopoServeTocco {
                    Stato.serveTocco = url.host ?? sito
                    let vista = await statoPagina()
                    Diario.scrivi("\(sito): la verifica aspetta un tocco, la pagina vede: \(vista)")
                }
            }
            if !errore.isEmpty { break }
            // ogni 10 s nel diario come si vede la pagina, finche la verifica non e finita
            if Int(Date().timeIntervalSince(inizio)) / 10 > controlli {
                controlli = Int(Date().timeIntervalSince(inizio)) / 10
                let vista = await statoPagina()
                Diario.scrivi("\(sito): in attesa, la pagina vede: \(vista), titolo \"\(web.title ?? "")\"")
            }
        }

        if Sfondo.vocePagina {
            Diario.scrivi("audio nella pagina, stato: "
                + (await js("window.__s4me ? window.__s4me.state : 'assente'")))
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
        Diario.scrivi("\(sito): dati per Kodi, pagina \(Self.breve(fine)), html \(html.count) caratteri, "
            + "cookie [\(cookie.map { "\($0.name)@\(Self.nudo($0.domain))" }.joined(separator: ", "))], "
            + "user-agent \(agente)")
        let trovato = cookie.contains { $0.name == nome }
        let durata = Int(Date().timeIntervalSince(inizio))
        let esito = superata ? (trovato ? "superata" : "si apre senza verifica") : "non superata"
        Diario.scrivi("\(sito): \(esito) in \(durata) s, \(cookie.count) cookie"
            + (errore.isEmpty ? "" : ", errore: \(errore)"))
        if superata {
            Pronti.metti(sito, dati, chiestoDaKodi: daKodi)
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
        Pronti.svuota()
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
    nonisolated static func nudo(_ host: String?) -> String {
        var h = (host ?? "").lowercased()
        if h.hasPrefix(".") { h.removeFirst() }
        if h.hasPrefix("www.") { h.removeFirst(4) }
        return h
    }

    private static func dormi(_ s: Double) async {
        try? await Task.sleep(nanoseconds: UInt64(s * 1_000_000_000))
    }
}
