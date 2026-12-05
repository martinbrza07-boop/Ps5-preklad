package sk.ps5preklad

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import sk.ps5preklad.Kit.Companion.ACCENT2
import sk.ps5preklad.Kit.Companion.BG
import sk.ps5preklad.Kit.Companion.SUB
import sk.ps5preklad.Kit.Companion.TEXT

/** Kompletný návod na inštaláciu a nastavenie – rozbaľovacie karty. */
class GuideActivity : Activity() {
    private lateinit var k: Kit

    private class Section(
        val icon: String,
        val title: String,
        val summary: String,
        val steps: List<String> = emptyList(),
        val notes: List<String> = emptyList(),
        val links: List<Pair<String, String>> = emptyList()
    )

    private val releases = "https://github.com/martinbrza07-boop/Ps5-preklad/releases/tag/latest"

    private val sections = listOf(
        Section(
            "🧰", "Čo budeš potrebovať",
            "Nastavenie trvá asi 30–45 minút a robí sa iba raz.",
            notes = listOf(
                "• PS5 pripojená k domácej sieti (ideálne káblom)",
                "• Android telefón (Xiaomi, Samsung…) s Androidom 10 alebo novším",
                "• LG televízor s webOS, PS5 pripojená cez HDMI",
                "• Počítač (Windows alebo Mac) – iba raz, na nahratie aplikácie do TV",
                "• Hlavný PSN účet (na ňom hráš) a druhý bezplatný PSN účet (pre telefón)",
                "• Bezplatný účet LG Developer a účet na GitHube",
                "Telefón, TV aj PS5 musia byť v tej istej domácej sieti. Spojenie s PS5 nepoužíva internet."
            )
        ),
        Section(
            "🎮", "Krok 1: Príprava PS5",
            "Zapni Remote Play a pridaj druhý PSN účet.",
            steps = listOf(
                "Ak nemáš druhý PSN účet, vytvor si bezplatný na playstation.com (stačí iný e‑mail).",
                "Pridaj ho na PS5: Nastavenia → Používatelia a kontá → Pridať používateľa a raz sa ním prihlás.",
                "Na druhom účte zapni Remote Play: Nastavenia → Systém → Remote Play → Povoliť Remote Play.",
                "Nastavenia → Systém → Úspora energie → Funkcie dostupné v pokojovom režime → Zostať pripojený k internetu.",
                "Odporúčanie: pripoj PS5 k routeru káblom."
            ),
            notes = listOf("Prečo druhý účet: cez tvoj hlavný účet by ti PS5 pri pripojení telefónu odpojila ovládač.")
        ),
        Section(
            "📱", "Krok 2: Aplikácia v telefóne",
            "Stiahni a nainštaluj APK, nastav batériu.",
            steps = listOf(
                "V prehliadači v telefóne sa prihlás na github.com (repozitár je súkromný, inak uvidíš chybu 404).",
                "Otvor stránku Releases (tlačidlo nižšie) a stiahni ps5-preklad-telefon.apk.",
                "Otvor stiahnutý súbor a nainštaluj ho. Povoľ inštaláciu z neznámych zdrojov.",
                "Spusti PS5 Preklad a povoľ upozornenia. Prvé spustenie stiahne prekladový model (asi 30 MB)."
            ),
            notes = listOf(
                "Xiaomi: Nastavenia → Aplikácie → PS5 Preklad → Šetrič batérie → Bez obmedzení.",
                "Samsung: pred inštaláciou vypni Nastavenia → Zabezpečenie a ochrana súkromia → Blokovanie automatických hrozieb (potom ho môžeš zapnúť). Batéria: Nastavenia → Aplikácie → PS5 Preklad → Batéria → Bez obmedzení.",
                "Bez nastavenia batérie systém aplikáciu pri zhasnutom displeji vypne."
            ),
            links = listOf("Otvoriť Releases" to releases)
        ),
        Section(
            "🔗", "Krok 3: Spárovanie s PS5",
            "Robí sa raz, všetko s druhým účtom.",
            steps = listOf(
                "V aplikácii otvor Nastavenia → PlayStation 5.",
                "Prihlásiť sa do PSN → prihlás sa DRUHÝM účtom. Account ID sa vyplní samo (heslo sa neukladá).",
                "PS5 musí byť zapnutá. Stlač Nájsť – doplní sa IP adresa PS5.",
                "Na PS5 sa prepni na druhý účet: Nastavenia → Systém → Remote Play → Prepojiť zariadenie. Zobrazí sa 8‑miestny kód.",
                "Kód zadaj do aplikácie a stlač Spárovať.",
                "Na PS5 sa prepni späť na hlavný účet."
            ),
            notes = listOf("Oficiálnu aplikáciu PS Remote Play nepotrebuješ.")
        ),
        Section(
            "🛠️", "Krok 4: LG TV – vývojársky režim",
            "Bezplatný oficiálny režim LG na nahranie vlastných aplikácií.",
            steps = listOf(
                "Na počítači sa zaregistruj na webostv.developer.lge.com (Sign In → Create Account) a potvrď e‑mail.",
                "Na TV otvor LG Content Store, vyhľadaj Developer Mode a nainštaluj ju.",
                "Spusti Developer Mode a prihlás sa účtom LG Developer.",
                "Zapni Dev Mode Status – TV sa reštartuje.",
                "Znova otvor Developer Mode a zapni Key Server.",
                "Zapíš si IP adresu TV a 6‑znakový Passphrase (rozlišuje malé a veľké písmená)."
            ),
            notes = listOf("Vývojársky režim platí 1000 hodín. V aplikácii Developer Mode ho pred vypršaním predĺž tlačidlom Extend, inak TV nahraté aplikácie odstráni."),
            links = listOf("LG Developer – registrácia" to "https://webostv.developer.lge.com", "Postup s obrázkami (webosbrew)" to "https://www.webosbrew.org/devmode/")
        ),
        Section(
            "💻", "Krok 5: Aplikácia do TV (webOS Dev Manager)",
            "Nahranie aplikácie do TV z počítača.",
            steps = listOf(
                "Na počítači sa prihlás na GitHub a z Releases stiahni ps5-preklad-tv.ipk.",
                "Stiahni webOS Dev Manager (Windows: súbor _x64_en-US.msi, Mac: _x64.dmg) a nainštaluj ho.",
                "Klikni na + Add Device (pri prvom spustení zvoľ Use Developer Mode).",
                "Host Address = IP adresa TV, Passphrase = kód z Developer Mode. Ostatné nechaj (port 9922, používateľ prisoner).",
                "Otvor kartu Apps → Install a vyber ps5-preklad-tv.ipk.",
                "Na TV sa objaví aplikácia PS5 Preklad."
            ),
            notes = listOf("Ak sa Dev Manager k TV nepripojí, zapni v Developer Mode Key Server."),
            links = listOf("Stiahnuť webOS Dev Manager" to "https://github.com/webosbrew/dev-manager-desktop/releases")
        ),
        Section(
            "📺", "Krok 6: Prvé spustenie",
            "Spojenie TV s telefónom a nastavenie titulkov.",
            steps = listOf(
                "Na Domov v aplikácii nájdeš Adresu pre aplikáciu v TV (napr. 192.168.100.23).",
                "Na TV spusti PS5 Preklad (nastavenia otvorí tlačidlo Späť).",
                "Zadaj IP adresu telefónu, vyber HDMI vstup s PS5 a stlač Uložiť a spustiť.",
                "V telefóne zasvieti Televízor – Pripojený. Stlač Test do TV.",
                "Stlač Spustiť preklad a počkaj na Pripojené k PS5.",
                "V záložke Titulky ťukni na Nájsť titulky automaticky (počas rozhovoru v hre) – červený rámček sa nastaví sám. Potom si nastav zelený rámček (vzhľad na TV)."
            ),
            notes = listOf("Tip: v hre zapni anglické titulky a ak sa dá, aj ich pozadie – čítajú sa spoľahlivejšie.")
        ),
        Section(
            "🕹️", "Hranie a ovládanie",
            "Spusti preklad v telefóne a aplikáciu v TV.",
            steps = listOf(
                "Zapni PS5 a prihlás sa hlavným účtom.",
                "V telefóne stlač Spustiť preklad. Telefón môžeš odložiť na nabíjačku so zhasnutým displejom.",
                "Na TV spusti PS5 Preklad (namiesto prepnutia na HDMI) a hraj."
            ),
            notes = listOf(
                "Magic Remote: OK = preložiť celú obrazovku (telefón, list v hre), znova OK = zavrieť.",
                "Späť = nastavenia TV aplikácie (aj Ukončiť aplikáciu). ▲/▼ = veľkosť písma."
            )
        ),
        Section(
            "✨", "AI preklad Gemini (nepovinné)",
            "Prirodzenejší preklad, pozná mená a rod postáv.",
            steps = listOf(
                "Otvor aistudio.google.com/apikey a prihlás sa Google účtom.",
                "Klikni na Create API key a kľúč skopíruj.",
                "V záložke Titulky → AI preklad vlož kľúč, vyplň názov hry a stlač Uložiť."
            ),
            notes = listOf("Bezplatná verzia má denný limit; potom aplikácia sama prekladá offline."),
            links = listOf("Získať kľúč Gemini" to "https://aistudio.google.com/apikey")
        ),
        Section(
            "🔄", "Aktualizácie",
            "Telefón sa aktualizuje sám, TV podľa telefónu.",
            notes = listOf(
                "Telefón: keď vyjde nová verzia, na Domov sa ukáže „Nová verzia je dostupná“. Ťukni na Aktualizovať teraz a potvrď Inštalovať. Pri prvej aktualizácii Android požiada o povolenie inštalácie z PS5 Preklad – povoľ ho.",
                "Ručne: Nastavenia → Pomoc → Skontrolovať aktualizácie.",
                "TV: aplikácia v TV si pri spustení načíta najnovšiu verziu priamo z telefónu. Cez počítač ju už nahrávať netreba (okrem prípadu, keď vypršal vývojársky režim).",
                "V nastaveniach TV aplikácie (Späť) vidíš verziu a či je „z telefónu“.",
                "Nastavenia aj spárovanie ostanú zachované."
            ),
            links = listOf("Otvoriť Releases" to releases)
        ),
        Section(
            "🧯", "Riešenie problémov",
            "Najčastejšie problémy a ich riešenie.",
            notes = listOf(
                "Nesvieti Televízor: telefón a TV musia byť na tej istej Wi‑Fi (pozor na sieť pre hostí). V TV stlač Späť a skontroluj IP telefónu.",
                "Čierna obrazovka na TV: v nastaveniach TV aplikácie vyber správny HDMI vstup.",
                "Nepripojí sa k PS5: PS5 musí byť zapnutá, na druhom účte povolený Remote Play, skontroluj IP (Nájsť).",
                "Odpojí sa ovládač: telefón je spárovaný cez hlavný účet – spáruj znova cez druhý.",
                "Titulky sa neprekladajú: v záložke Titulky skontroluj, či sú titulky v červenom rámčeku.",
                "Oneskorenie alebo výpadky: PS5 na kábel, telefón na 5 GHz Wi‑Fi, kvalita 720p.",
                "Pri zhasnutom telefóne prestane prekladať: batéria Bez obmedzení (Krok 2).",
                "Aplikácia z TV zmizla: vypršal vývojársky režim – zapni ho znova a nainštaluj IPK (Krok 5).",
                "Inak: Nastavenia → Pomoc → Záznam udalostí → Kopírovať a pošli ho s popisom problému."
            )
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        k = Kit(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(k.dp(18), k.dp(16), k.dp(18), k.dp(32))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(k.secondaryButton("←") { finish() }, LinearLayout.LayoutParams(k.dp(48), k.dp(48)).apply { marginEnd = k.dp(12) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(k.text("Návod", 26f, TEXT, true))
        titles.addView(k.text("Inštalácia a nastavenie krok za krokom", 13.5f, SUB))
        top.addView(titles)
        col.addView(top, k.lp(bottom = 18))

        sections.forEachIndexed { i, s -> col.addView(sectionCard(s, i == 0)) }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
            isVerticalScrollBarEnabled = false
            addView(col)
        })
    }

    private fun sectionCard(s: Section, open: Boolean): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = k.rounded(Kit.CARD, 22, Kit.LINE)
            setPadding(k.dp(16), k.dp(14), k.dp(16), k.dp(14))
            layoutParams = k.lp(bottom = 12)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            isClickable = true
        }
        head.addView(k.text(s.icon, 22f), LinearLayout.LayoutParams(k.dp(36), LinearLayout.LayoutParams.WRAP_CONTENT))
        val ht = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ht.addView(k.text(s.title, 16.5f, TEXT, true))
        ht.addView(k.text(s.summary, 13f, SUB))
        head.addView(ht, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val arrow = k.text(if (open) "▴" else "▾", 18f, ACCENT2, true)
        head.addView(arrow)
        c.addView(head)

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (open) View.VISIBLE else View.GONE }
        s.steps.forEachIndexed { n, t ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(k.stepBadge("${n + 1}"), LinearLayout.LayoutParams(k.dp(24), k.dp(24)).apply { marginEnd = k.dp(10); topMargin = k.dp(1) })
            row.addView(k.text(t, 14.5f, TEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(row, k.lp(top = 12))
        }
        s.notes.forEach { t ->
            body.addView(k.text(t, 14f, if (t.startsWith("•")) TEXT else SUB), k.lp(top = 10))
        }
        s.links.forEach { (label, url) ->
            body.addView(k.secondaryButton("🔗  $label") {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
            }, k.lp(top = 12))
        }
        c.addView(body, k.lp(top = 4))
        head.setOnClickListener {
            val show = body.visibility != View.VISIBLE
            body.visibility = if (show) View.VISIBLE else View.GONE
            arrow.text = if (show) "▴" else "▾"
        }
        return c
    }
}
