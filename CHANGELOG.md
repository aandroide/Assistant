# Changelog

Modifiche di S4Me Assistant, dalla versione più recente.

## 1.0.8

- Verifica Cloudflare più veloce dopo una pausa: il proxy del browser chiude le connessioni ferme da 45 secondi. Prima il browser riusava connessioni ormai morte e perdeva 10 secondi per ognuna (sulla Fire una verifica dopo qualche minuto di pausa passava da circa 22 a oltre 50 secondi).

## 1.0.7

- Verifica Cloudflare: quando compare la casella da spuntare, la freccia del telecomando si posiziona da sola sulla casella e il browser riceve il fuoco. Basta premere OK.
- Connessioni del browser: l'indirizzo dei siti si chiede al DNS cifrato (DoH, prima 1.1.1.1 e poi 8.8.8.8). Se non risponde si usa il DNS del dispositivo come prima. I siti bloccati dal DNS del provider, come 1337x.to, prima davano un errore di certificato e ora si aprono.
