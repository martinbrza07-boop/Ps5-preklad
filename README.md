# PS5 Preklad

České (alebo slovenské) titulky a dabing k hrám na PS5, zobrazené priamo na LG televízore.

**Ako to funguje:** aplikácia v telefóne sa k PS5 pripojí cez Remote Play **na pozadí** (knižnica Chiaki), z prijatého obrazu číta anglické titulky, preloží ich a pošle cez Wi-Fi do televízora. Hráš normálne na TV s ovládačom, telefón môže ležať bokom so zhasnutou obrazovkou.

```
PS5 ──HDMI──► LG TV (aplikácia PS5 Preklad: obraz + titulky + dabing)
 │                         ▲
 └─Remote Play─► telefón ──┘ Wi-Fi (titulky a hlas)
```

## Stiahnutie

Hotové súbory sú vždy v sekcii **Releases → Najnovšia verzia**:
- `ps5-preklad-telefon.apk` – aplikácia pre Android telefón
- `ps5-preklad-tv.ipk` – aplikácia pre LG TV (webOS)

## 1. Telefón

1. Stiahni `ps5-preklad-telefon.apk` priamo v telefóne a nainštaluj ho (povoľ inštaláciu z neznámych zdrojov).
2. Na PS5 zapni Remote Play: *Nastavenia → Systém → Remote Play → Povoliť Remote Play*.
3. V aplikácii, v časti **Spárovanie s PS5** (stačí raz):
   1. **Prihlásiť sa do PSN**: prihlásiš sa na stránke Sony a aplikácia si zistí ID účtu.
   2. **Nájsť**: nájde PS5 v sieti.
   3. Na PS5 otvor *Nastavenia → Systém → Remote Play → Prepojiť zariadenie*, zadaj 8-miestny kód a stlač **Spárovať**.
4. Český hlas pre dabing: v nastaveniach telefónu, v časti *Prevod textu na reč*, zvoľ **Speech Services by Google** a stiahni češtinu (alebo slovenčinu).
5. Xiaomi: v nastaveniach aplikácie PS5 Preklad nastav **Batéria → Bez obmedzení**, aby ju systém pri zhasnutej obrazovke nevypol.

## 2. LG TV (iba raz)

1. Na TV otvor LG Content Store, nainštaluj aplikáciu **Developer Mode** a prihlás sa účtom z [webostv.developer.lge.com](https://webostv.developer.lge.com) (bezplatná registrácia).
2. V aplikácii Developer Mode zapni **Dev Mode Status** a **Key Server**. TV sa reštartuje.
3. Na počítači nainštaluj **webOS Dev Manager** ([github.com/webosbrew/dev-manager-desktop](https://github.com/webosbrew/dev-manager-desktop/releases)), pridaj v ňom televízor a nainštaluj `ps5-preklad-tv.ipk`.
4. Vývojársky režim má časový limit. Aplikácia Developer Mode ukazuje zostávajúci čas a pred jeho uplynutím ho treba predĺžiť tlačidlom **Extend**, inak TV aplikáciu odstráni.

## 3. Hranie

1. V telefóne otvor **PS5 Preklad** a stlač **▶ ŠTART**. Počkaj na „Pripojené k PS5 ✔“.
2. Na TV spusti **PS5 Preklad** (prvýkrát zadaj IP adresu telefónu a HDMI vstup).
3. Hraj normálne s ovládačom, telefón môžeš odložiť.

**Tlačidlá na ovládači TV:** OK alebo červené = nastavenia, ▲/▼ = veľkosť písma, Späť = ukončiť.

### Nastavenie oblasti titulkov
V aplikácii v telefóne je **náhľad**, ktorý ukazuje výrez obrazu z PS5. Posuvníkmi ho nastav tak, aby obsahoval len titulky. Každá hra ich má trochu inde.

### Lepší AI preklad (nepovinné)
Na [aistudio.google.com](https://aistudio.google.com) si zadarmo vytvor API kľúč pre Gemini a vlož ho do aplikácie spolu s názvom hry. Preklad potom pozná predchádzajúce repliky, mená postáv a rod. Bez kľúča prekladá offline prekladač Google priamo v telefóne.

## Režimy dabingu
- **Z televízora** (predvolený): hlas ide z reproduktorov TV alebo soundbaru.
- **Z telefónu:** hlas ide z telefónu, napríklad do Bluetooth slúchadiel. Zvuk hry z Remote Play sa počas reči automaticky stíši. TV v tomto režime stíš.
- **Vypnutý:** iba titulky.

## Čo ešte treba overiť
- či zvuk hry zostane v TV aj počas spojenia na pozadí,
- či LG pri zobrazení obrazu z HDMI v aplikácii nepridáva oneskorenie.

## Licencia
Spojenie s PS5 zabezpečuje knižnica [Chiaki](https://github.com/streetpea/chiaki-ng) (AGPLv3), preto je pod AGPLv3 aj tento projekt.
