# S4Me Assistant per iOS (prova)

Versione minima per capire se Kodi su iPhone e iPad può usare i cookie di una verifica superata sul dispositivo.
Non è ancora stata provata su un dispositivo vero.

## Come si usa

1. In Kodi, nelle impostazioni di S4Me, si sceglie S4Me Assistant con indirizzo `127.0.0.1:8787`.
2. Quando un canale chiede la verifica si apre l'app, si scrive il sito e si preme **Verifica**.
3. Superata la verifica si torna subito su Kodi e si riapre il canale. iOS lascia attiva l'app solo per
   pochi secondi: è questo il punto da provare.

Se Kodi è su un altro dispositivo si usa l'indirizzo mostrato in basso nell'app, e l'app va lasciata aperta.

Il pulsante **Diario** mostra cosa è successo e dopo quanti secondi Kodi ha preso i cookie. Non contiene i
valori dei cookie.

## Installazione

L'azione **iOS** di GitHub produce `S4MeAssistant.ipa`, non firmato. Si installa come Kodi, per esempio con
AltStore o Sideloadly e un account Apple gratuito: va rinnovato ogni 7 giorni. Serve iOS 15 o successivo.
Da iOS 17 il browser dell'app esce in IPv4 come Kodi; prima può uscire in IPv6 e il cookie può non valere.

## Compilazione e prova

`compila.sh` compila senza progetto Xcode. `prova/prova.py` prova l'app nel simulatore con un finto sito locale
e con il codice vero di S4Me.
