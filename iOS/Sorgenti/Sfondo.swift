import AVFoundation

/// Facoltativo: un audio muto in ripetizione fa credere a iOS che l'app riproduca audio,
/// cosi non la sospende e il server resta raggiungibile con Kodi in primo piano.
/// Va bene per un'app installata a mano, non per l'App Store. Consuma piu batteria.
enum Sfondo {
    private static let chiave = "restaAttiva"
    private static let blocco = NSLock()
    private static var _acceso = false
    private static var lettore: AVAudioPlayer?
    private static var osservatore: NSObjectProtocol?

    /// Scelta dell'utente, spenta finche non la accende
    static var voluto: Bool {
        get { UserDefaults.standard.bool(forKey: chiave) }
        set { UserDefaults.standard.set(newValue, forKey: chiave) }
    }

    /// Seconda prova: audio quasi inaudibile dentro la pagina di verifica, perche WebKit non
    /// la sospenda in secondo piano. Spenta finche non la si accende.
    static var vocePagina: Bool {
        get { UserDefaults.standard.bool(forKey: "audioPagina") }
        set { UserDefaults.standard.set(newValue, forKey: "audioPagina") }
    }

    /// Terza prova: in secondo piano la pagina risulta nascosta e la verifica potrebbe aspettare
    /// di essere visibile. Con questa la pagina vede "visibile" anche se l'app non lo e.
    static var paginaVisibile: Bool {
        get { UserDefaults.standard.bool(forKey: "paginaVisibile") }
        set { UserDefaults.standard.set(newValue, forKey: "paginaVisibile") }
    }

    static let scriptVisibile = """
    (function(){try{
    Object.defineProperty(document,'hidden',{configurable:true,get:function(){return false;}});
    Object.defineProperty(document,'visibilityState',{configurable:true,get:function(){return 'visible';}});
    document.hasFocus=function(){return true;};
    }catch(e){}})();
    """

    static let scriptPagina = """
    (function(){try{var C=window.AudioContext||window.webkitAudioContext;if(!C||window.__s4me)return;
    var c=new C();window.__s4me=c;var o=c.createOscillator();var g=c.createGain();
    g.gain.value=0.0005;o.frequency.value=20;o.connect(g);g.connect(c.destination);o.start();
    var r=function(){if(c.state!=='running')c.resume();};setInterval(r,1000);r();}catch(e){}})();
    """

    /// Vero solo se l'audio muto sta davvero girando: letto anche dal server
    static var acceso: Bool {
        blocco.lock()
        defer { blocco.unlock() }
        return _acceso
    }

    private static func segna(_ v: Bool) {
        blocco.lock()
        _acceso = v
        blocco.unlock()
    }

    /// Da chiamare con l'app in primo piano: iOS non permette di avviare l'audio dallo sfondo.
    @MainActor
    static func applica() {
        if voluto { avvia() } else { ferma() }
    }

    @MainActor
    private static func avvia() {
        if let l = lettore, l.isPlaying { segna(true); return }
        do {
            let s = AVAudioSession.sharedInstance()
            // mixWithOthers: l'audio di Kodi non viene interrotto
            try s.setCategory(.playback, mode: .default, options: [.mixWithOthers])
            try s.setActive(true)
            let l = try AVAudioPlayer(data: muto(), fileTypeHint: AVFileType.wav.rawValue)
            l.numberOfLoops = -1
            l.volume = 0
            l.prepareToPlay()
            guard l.play() else { throw NSError(domain: "S4Me", code: 1) }
            lettore = l
            segna(true)
            Diario.scrivi("audio muto avviato: l'app resta attiva in secondo piano")
            if osservatore == nil {
                osservatore = NotificationCenter.default.addObserver(
                    forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { n in
                    let t = n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
                    Diario.scrivi("audio interrotto da iOS (\(t == 1 ? "inizio" : "fine"))")
                    if t == 1 { segna(false) } else { Task { @MainActor in applica() } }
                }
            }
        } catch {
            segna(false)
            Diario.scrivi("audio muto non avviato: \(error.localizedDescription)")
        }
    }

    @MainActor
    private static func ferma() {
        guard lettore != nil || acceso else { return }
        lettore?.stop()
        lettore = nil
        segna(false)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        Diario.scrivi("audio muto fermato")
    }

    /// Un secondo di silenzio in formato WAV
    private static func muto() -> Data {
        let campioni = 8000
        let corpo = Data(count: campioni * 2)
        var d = Data("RIFF".utf8)
        func u32(_ v: UInt32) { withUnsafeBytes(of: v.littleEndian) { d.append(contentsOf: $0) } }
        func u16(_ v: UInt16) { withUnsafeBytes(of: v.littleEndian) { d.append(contentsOf: $0) } }
        u32(UInt32(36 + corpo.count))
        d.append(Data("WAVEfmt ".utf8))
        u32(16); u16(1); u16(1); u32(8000); u32(16000); u16(2); u16(16)
        d.append(Data("data".utf8))
        u32(UInt32(corpo.count))
        d.append(corpo)
        return d
    }
}
