import UIKit
import WebKit

final class Schermata: UIViewController, UITextFieldDelegate {
    private let campo = UITextField()
    private let pulsante = UIButton(type: .system)
    private let stato = UILabel()
    private let indirizzo = UILabel()
    private let interruttore = UISwitch()
    private let interruttore2 = UISwitch()
    private let interruttore3 = UISwitch()

    override func viewDidLoad() {
        super.viewDidLoad()
        overrideUserInterfaceStyle = .dark
        view.backgroundColor = UIColor(red: 0.06, green: 0.07, blue: 0.09, alpha: 1)

        let titolo = UILabel()
        titolo.text = "S4Me Assistant"
        titolo.font = .boldSystemFont(ofSize: 22)
        titolo.textColor = .white

        let diario = UIButton(type: .system)
        diario.setTitle("Diario", for: .normal)
        diario.addTarget(self, action: #selector(apriDiario), for: .touchUpInside)

        campo.placeholder = "Sito da verificare, es. sito.com"
        campo.text = UserDefaults.standard.string(forKey: "ultimo")
        campo.borderStyle = .roundedRect
        campo.keyboardType = .URL
        campo.autocapitalizationType = .none
        campo.autocorrectionType = .no
        campo.returnKeyType = .go
        campo.clearButtonMode = .whileEditing
        campo.delegate = self

        pulsante.setTitle("Verifica", for: .normal)
        pulsante.titleLabel?.font = .boldSystemFont(ofSize: 17)
        pulsante.addTarget(self, action: #selector(verifica), for: .touchUpInside)
        pulsante.setContentHuggingPriority(.required, for: .horizontal)
        pulsante.setContentCompressionResistancePriority(.required, for: .horizontal)

        stato.numberOfLines = 0
        stato.textColor = .white
        stato.font = .systemFont(ofSize: 15)
        stato.text = "Scrivi il sito che in Kodi chiede la verifica e premi Verifica."

        indirizzo.numberOfLines = 0
        indirizzo.textColor = .lightGray
        indirizzo.font = .systemFont(ofSize: 13)

        let etichetta = UILabel()
        etichetta.text = "Resta attiva in secondo piano (prova)"
        etichetta.textColor = .white
        etichetta.font = .systemFont(ofSize: 15)
        etichetta.numberOfLines = 0
        interruttore.isOn = Sfondo.voluto
        interruttore.addTarget(self, action: #selector(cambiaSfondo), for: .valueChanged)
        let rigaSfondo = UIStackView(arrangedSubviews: [etichetta, interruttore])
        rigaSfondo.spacing = 12
        rigaSfondo.alignment = .center

        let etichetta2 = UILabel()
        etichetta2.text = "Audio anche nella pagina di verifica (prova 2)"
        etichetta2.textColor = .white
        etichetta2.font = .systemFont(ofSize: 15)
        etichetta2.numberOfLines = 0
        interruttore2.isOn = Sfondo.vocePagina
        interruttore2.addTarget(self, action: #selector(cambiaPagina), for: .valueChanged)
        let rigaPagina = UIStackView(arrangedSubviews: [etichetta2, interruttore2])
        rigaPagina.spacing = 12
        rigaPagina.alignment = .center

        let etichetta3 = UILabel()
        etichetta3.text = "Pagina sempre visibile (prova 3)"
        etichetta3.textColor = .white
        etichetta3.font = .systemFont(ofSize: 15)
        etichetta3.numberOfLines = 0
        interruttore3.isOn = Sfondo.paginaVisibile
        interruttore3.addTarget(self, action: #selector(cambiaVisibile), for: .valueChanged)
        let rigaVisibile = UIStackView(arrangedSubviews: [etichetta3, interruttore3])
        rigaVisibile.spacing = 12
        rigaVisibile.alignment = .center

        let web = Risolutore.unico.web
        web.overrideUserInterfaceStyle = .light  // i siti senza colori propri restano leggibili
        web.layer.cornerRadius = 8
        web.clipsToBounds = true
        web.setContentHuggingPriority(.defaultLow, for: .vertical)
        for e in [stato, indirizzo] { e.setContentHuggingPriority(.required, for: .vertical) }

        let sopra = UIStackView(arrangedSubviews: [titolo, diario])
        sopra.distribution = .equalSpacing
        let riga = UIStackView(arrangedSubviews: [campo, pulsante])
        riga.spacing = 12
        let tutto = UIStackView(arrangedSubviews: [sopra, riga, rigaSfondo, rigaPagina, rigaVisibile, stato, web, indirizzo])
        tutto.axis = .vertical
        tutto.spacing = 12
        tutto.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(tutto)
        let g = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            tutto.topAnchor.constraint(equalTo: g.topAnchor, constant: 12),
            tutto.bottomAnchor.constraint(equalTo: g.bottomAnchor, constant: -12),
            tutto.leadingAnchor.constraint(equalTo: g.leadingAnchor, constant: 16),
            tutto.trailingAnchor.constraint(equalTo: g.trailingAnchor, constant: -16)
        ])

        Risolutore.unico.avviso = { [weak self] t in self?.stato.text = t }
        aggiornaIndirizzo()
        NotificationCenter.default.addObserver(self, selector: #selector(aggiornaIndirizzo),
                                               name: UIApplication.didBecomeActiveNotification, object: nil)

        // solo per le prove automatiche: sito passato all'avvio con "-verifica <indirizzo>"
        if let s = UserDefaults.standard.string(forKey: "verifica"), !s.isEmpty {
            campo.text = s
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { self.verifica() }
        }
    }

    @objc private func cambiaSfondo() {
        Sfondo.voluto = interruttore.isOn
        Sfondo.applica()
        if interruttore.isOn {
            stato.text = "Audio muto acceso: l'app dovrebbe restare attiva anche con Kodi in primo piano. "
                + "Consuma piu batteria."
        }
    }

    @objc private func cambiaVisibile() {
        Sfondo.paginaVisibile = interruttore3.isOn
        Risolutore.unico.applicaAudioPagina()
        Diario.scrivi("pagina sempre visibile \(interruttore3.isOn ? "acceso" : "spento")")
    }

    @objc private func cambiaPagina() {
        Sfondo.vocePagina = interruttore2.isOn
        Risolutore.unico.applicaAudioPagina()
        Diario.scrivi("audio nella pagina \(interruttore2.isOn ? "acceso" : "spento")")
    }

    @objc private func aggiornaIndirizzo() {
        let ip = Rete.indirizzoWifi()
        indirizzo.text = "Kodi su questo dispositivo: 127.0.0.1:\(PORTA)\n"
            + (ip.map { "Kodi su un altro dispositivo: \($0):\(PORTA), tenendo aperta l'app" } ?? "Wi-Fi non collegato")
    }

    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        verifica()
        return true
    }

    @objc private func verifica() {
        campo.resignFirstResponder()
        guard let url = Rete.indirizzoSito(campo.text ?? "") else {
            stato.text = "Scrivi un sito valido, per esempio sito.com"
            return
        }
        UserDefaults.standard.set(campo.text, forKey: "ultimo")
        pulsante.isEnabled = false
        Task { @MainActor in
            _ = await Risolutore.unico.risolvi(url, secondi: 180, cookie: "cf_clearance", daKodi: false)
            self.pulsante.isEnabled = true
        }
    }

    @objc private func apriDiario() {
        let testo = Diario.testo()
        let a = UIAlertController(title: "Diario", message: String(testo.suffix(1500)), preferredStyle: .alert)
        a.addAction(UIAlertAction(title: "Copia", style: .default) { _ in UIPasteboard.general.string = testo })
        a.addAction(UIAlertAction(title: "Chiudi", style: .cancel))
        present(a, animated: true)
    }
}
