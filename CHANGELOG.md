# Changelog

Modifiche di S4Me Assistant, dalla versione più recente.

## 1.0.14

- Prima verifica dopo l'avvio: l'app aspetta che il suo DNS cifrato sia attivo prima di aprire il sito. Prima la prima pagina passava ancora dal DNS del dispositivo e un sito bloccato dal provider, come 1337x.to, non si apriva.
- Se un sito non si apre (errore di rete o di certificato) l'app lo dice subito a S4Me, invece di aspettare 45 secondi una verifica che non può arrivare.

## 1.0.13

- Aggiornamento chiesto da S4Me prima della ricerca globale: l'app si apre con la finestra "Nuova versione" e le novità, invece di installare subito. Con Installa si aggiorna; con Dopo, o con Indietro, l'app torna dietro e S4Me fa partire subito la ricerca.

## 1.0.12

- Aggiornamenti: la finestra "Nuova versione" mostra le novità della versione, prese da questo changelog (anche quelle delle versioni saltate).
- Aggiornamenti: se una nuova versione arriva mentre l'app sta facendo una verifica, la domanda non copre più la verifica. Compare quando l'app è libera.
- Aggiornamenti: S4Me può chiedere all'app di aggiornarsi prima della ricerca globale. L'app scarica la nuova versione e apre subito l'installazione, che va confermata sul dispositivo. Dopo l'aggiornamento il servizio riparte da solo e la ricerca prosegue.
- Aggiornamenti: il controllo scarica il file della release direttamente, senza passare dall'API di GitHub. L'API, dopo 60 richieste in un'ora dalla stessa rete, rispondeva con un errore e il controllo non riusciva.
- Aggiornamenti: se si annulla l'installazione, tornando nell'app la schermata di installazione non si riapre più da sola. Si può installare dal pulsante dell'app.

## 1.0.11

- Verifica Cloudflare: tolta la freccia che dalla 1.0.7 si posizionava da sola sulla casella da spuntare (per trovarla l'app leggeva la pagina della verifica e spostava il fuoco). Su un telefono Xiaomi la casella veniva richiesta 2 o 3 volte, mentre con la 1.0.6 passava al primo colpo: la freccia è la causa più probabile. Il puntatore del telecomando resta: si sposta con le frecce e OK spunta la casella.

## 1.0.10

- Verifica Cloudflare: se il cookie del sito c'è già, l'app aspetta 4 secondi prima di venire davanti. Di solito il sito si apre subito senza verifica (sulla Fire in circa 3 secondi) e l'app non compare più per un attimo per poi sparire. Se invece parte la verifica, l'app viene davanti dopo 4 secondi come prima.

## 1.0.9

- Verifica Cloudflare: l'app rinuncia solo se la pagina resta senza richieste per 45 secondi (prima 20). Sulla Fire il calcolo di Cloudflare a volte resta fermo anche 30 secondi e poi passa da solo: prima la verifica veniva abbandonata, ora arriva al cookie. Il limite massimo di attesa resta 75 secondi.

## 1.0.8

- Verifica Cloudflare più veloce dopo una pausa: il proxy del browser chiude le connessioni ferme da 45 secondi. Prima il browser riusava connessioni ormai morte e perdeva 10 secondi per ognuna (sulla Fire una verifica dopo qualche minuto di pausa passava da circa 22 a oltre 50 secondi).

## 1.0.7

- Verifica Cloudflare: quando compare la casella da spuntare, la freccia del telecomando si posiziona da sola sulla casella e il browser riceve il fuoco. Basta premere OK.
- Connessioni del browser: l'indirizzo dei siti si chiede al DNS cifrato (DoH, prima 1.1.1.1 e poi 8.8.8.8). Se non risponde si usa il DNS del dispositivo come prima. I siti bloccati dal DNS del provider, come 1337x.to, prima davano un errore di certificato e ora si aprono.
