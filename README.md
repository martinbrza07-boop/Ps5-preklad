# PS5 Preklad

České (alebo slovenské) titulky a dabing k hrám na PS5, zobrazené priamo na LG televízore.

**Ako to funguje:** v telefóne beží PS Remote Play. Aplikácia *PS5 Preklad* z obrazovky telefónu číta anglické titulky, preloží ich a pošle cez Wi-Fi do televízora. Aplikácia v LG TV ukáže obraz z PS5 (z HDMI) a dole český preklad a dabing prehrá cez reproduktory TV. Hráš normálne s ovládačom pred televízorom.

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

1. Stiahni `ps5-preklad-telefon.apk` priamo v telefóne a nainštaluj ho. Xiaomi sa opýta na povolenie inštalácie z neznámych zdrojov, treba ho povoliť.
2. Nainštaluj **PS Remote Play** z Google Play a prihlás sa.
3. Na PS5 zapni Remote Play: *Nastavenia → Systém → Remote Play → Povoliť Remote Play*.
4. Český hlas pre dabing: *Nastavenia → Ďalšie nastavenia → Jazyky a vstup → Prevod textu na reč*. Ako modul zvoľ **Speech Services by Google** a v jeho nastaveniach stiahni češtinu (alebo slovenčinu).

## 2. LG TV (iba raz)

1. Na TV otvor LG Content Store, nainštaluj aplikáciu **Developer Mode** a prihlás sa účtom z [webostv.developer.lge.com](https://webostv.developer.lge.com) (bezplatná registrácia).
2. V aplikácii Developer Mode zapni **Dev Mode Status** a **Key Server**. TV sa reštartuje.
3. Na počítači nainštaluj **webOS Dev Manager** ([github.com/webosbrew/dev-manager-desktop](https://github.com/webosbrew/dev-manager-desktop/releases)), pridaj v ňom televízor a nainštaluj `ps5-preklad-tv.ipk`.
4. Vývojársky režim má časový limit. Aplikácia Developer Mode ukazuje zostávajúci čas a pred jeho uplynutím ho treba predĺžiť tlačidlom **Extend**, inak TV aplikáciu odstráni.

## 3. Hranie

1. V telefóne otvor **PS5 Preklad** a stlač **▶ ŠTART**. Pri povolení snímania zvoľ *celú obrazovku*.
2. Otvor **PS Remote Play**, pripoj sa k PS5 a otoč telefón **na ležato**.
3. Na TV spusti **PS5 Preklad**, zadaj IP adresu, ktorú ukazuje aplikácia v telefóne, a zvoľ HDMI vstup, kde je PS5.
4. Hlasitosť médií v telefóne stíš na nulu, nech zvuk Remote Play neruší. Na dabing to nemá vplyv, ten ide z televízora.

**Tlačidlá na ovládači TV:** OK alebo červené = nastavenia, ▲/▼ = veľkosť písma, Späť = ukončiť.

### Nastavenie oblasti titulkov
V aplikácii v telefóne je **náhľad**. Pri prvom spustení nechaj chvíľu bežať hru s titulkami, vráť sa do aplikácie a posuvníkmi nastav oblasť tak, aby v náhľade boli len titulky. Každá hra ich má trochu inde.

### Lepší AI preklad (nepovinné)
Na [aistudio.google.com](https://aistudio.google.com) si zadarmo vytvor API kľúč pre Gemini a vlož ho do aplikácie spolu s názvom hry. Preklad potom pozná predchádzajúce repliky, mená postáv a rod. Bez kľúča prekladá offline prekladač Google priamo v telefóne.

## Režimy dabingu
- **Z televízora** (predvolený): hlas ide z reproduktorov TV alebo soundbaru.
- **Z telefónu:** hlas ide z telefónu, napríklad do Bluetooth slúchadiel. Zvuk hry z Remote Play sa počas reči automaticky stíši. TV v tomto režime stíš.
- **Vypnutý:** iba titulky.

## Čo ešte treba overiť (prvá verzia)
- či PS Remote Play dovolí snímať obrazovku. Ak je náhľad čierny, napíš;
- či LG pri prehrávaní obrazu z HDMI v aplikácii nepridáva oneskorenie;
- či sa dá počas dabingu stíšiť zvuk hry v TV.
