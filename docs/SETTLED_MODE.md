# Settled mode (Phase 1, Spain)

Post move mode behind the PostHog feature flag `settled_mode` (off by default). Users mark the move done, give a SettledProfile, and get a personal timeline of residency and tax deadlines with local reminders.

## Where things live

| What | Android (this repo) | iOS (ReloApp) |
|---|---|---|
| Rules (canonical, edit here only) | `android/app/src/main/assets/settled/es_rules.json` | `GoThere/Settled/es_rules.json` (copy) |
| Shared test vectors | `android/app/src/test/resources/settled/es_vectors.json` | `GoThereTests/Fixtures/settled_es_vectors.json` (copy) |
| Engine + days tracker | `settled/SettledEngine.kt`, `DaysTracker.kt` | `Settled/SettledEngine.swift` |
| Store, flag, reminders, deep links | `settled/SettledStore.kt`, `SettledReminders.kt` | `Settled/SettledStore.swift` |
| Screens | `settled/SettledScreen.kt` | `Settled/SettledView.swift` |

After editing rules or vectors: `scripts/sync_settled.sh <path to ReloApp checkout>`.

## Spanish

The app language picks the text (no in-app switch). Rules: each rule has an `es` block (title, explanation, checklist of the same length, same `{placeholders}`) and `values_es` overrides text values such as `renta_campaign`; dates, tiers and sources come from the English fields. When you add or change a rule, update its `es` block too: `SettledSpanishTest` (Android) and `testSpanishRulesSwapTextButKeepFacts` (iOS) fail otherwise. UI: Android `res/values-es/strings_settled.xml` (test checks every name is there; `settled_task_category` stays English because tasks group by it), iOS `Localizable.xcstrings`. "Settled" and "All Access" stay as product names.

## Free vs paid

Free: all deadline reminders (local push), permit renewal / padrón / licence countdowns (rules with `tier: FREE`), the Localista card.
Paid (`hasSettledAccess`: any All Access route, or `com.gothere.settled_annual` / `com.gothere.residency_pass`): full timeline details, renewal pack, tax calendar details, days tracker, partner CTAs.
`com.gothere.bundle_settled_localista` is a config placeholder only. None of these products exist in the stores yet.

## Localista bridge

Same Firebase project (`gothere-e5ea7`) and same uid, so Localista reads Firestore directly (owner only, see `firestore.rules`):

`users/{uid}/settled/profile`
```
country, permitType, arrival, permitIssue?, permitExpiry?, padron?, socialSecurity?,   // ISO dates
nationality, licenceCountry, ageBracket, usTaxpayer, beckham,
nextDeadlines: [{ ruleId, title, date (ISO), deepLink }]   // up to 3, refreshed on every app open
topics: ["nlv","dnv","padron","tax","beckham","driving","healthcare","citizenship",...]
rulesVersion, updatedAt
```
Deep links back into GoThere: `gothere://settled` and `gothere://settled/rule/<ruleId>` (Android intent filter, iOS `gothere` scheme).
`users/{uid}/settled/trips` exists only if the user turns on trip backup (off by default).
`firestore.rules` changed: deploy with `firebase deploy --only firestore:rules` before turning the flag on.

## How to test

1. Android debug build: `adb shell am start -a android.intent.action.VIEW -d "gothere://settled?debug_flag=1"` turns the flag on locally and opens Settled. iOS debug: open the same URL.
2. Fill the form (try NLV + US, permit expiry about 70 days out, padrón 2 years ago). Check: renewal row with "Varies" badge, padrón and licence rows, locked paid rows, Localista card.
3. Paid path: use an All Access promo or sandbox account. Renewal pack lists the checklist, "Add to my tasks" creates tasks due 2 months before expiry. Days tracker: add trips, check counts and warnings.
4. Reminders: set an expiry 61 days out, reopen the app, check pending alarms (`adb shell dumpsys alarm | grep gothere`) / iOS pending notifications. Tap one: opens the rule.
5. Unit tests: Android `./gradlew :app:testDebugUnitTest` (SettledEngineTest, SettledPlumbingTest). iOS `SettledEngineTests` in CI.
6. PostHog: create flag `settled_mode` (start with internal users) before release.

## Rules (all checked against their source on 2026-12-04)

| Rule | Applies to | When | Tier | Flags | Source | Last verified |
|---|---|---|---|---|---|---|
| `es_permit_renewal_nlv` | permit_types=NLV | permit_expiry | FREE | disputed | https://www.boe.es/buscar/act.php?id=BOE-A-2024-24099 | 2026-12-04 |
| `es_permit_renewal_dnv` | permit_types=DNV | permit_expiry | FREE | disputed | https://www.boe.es/buscar/act.php?id=BOE-A-2013-10074 (also https://one.gob.es/en/procedures/residence-application-digital-nomads) | 2026-12-04 |
| `es_permit_renewal_student` | permit_types=STUDENT | permit_expiry | FREE |  | https://www.boe.es/buscar/act.php?id=BOE-A-2024-24099 | 2026-12-04 |
| `es_permit_renewal_other` | permit_types=OTHER | permit_expiry | FREE |  | https://www.boe.es/buscar/act.php?id=BOE-A-2024-24099 | 2026-12-04 |
| `es_renewal_window_opens` | permit_types=NLV | permit_expiry + -2 months | FREE |  | https://www.boe.es/buscar/act.php?id=BOE-A-2024-24099 | 2026-12-04 |
| `es_padron_renewal` | nationalities=US,UK,OTHER | padron + 24 months, repeats every 24 months | FREE | varies_by_region | https://www.boe.es/buscar/act.php?id=BOE-A-1985-5392 (also https://administracion.gob.es/en/tu-espacio-europeo/derechos-obligaciones/ciudadanos/residencia/registrar-nuevo-domicilio) | 2026-12-04 |
| `es_licence_us` | licence_countries=US | residency_start + 6 months | FREE |  | https://www.dgt.es/nuestros-servicios/permisos-de-conducir/permisos-extranjeros-y-de-fuerzas-y-cuerpos-de-seguridad/canjes-de-permisos/canjes-de-permisos-extranjeros/index.html | 2026-12-04 |
| `es_licence_uk` | licence_countries=UK | residency_start + 6 months | FREE |  | https://sede.dgt.gob.es/es/permisos-de-conducir/canjes-de-permisos/canjes-de-permisos-extranjeros/extracomunitarios/canje-paises-G1-SL-SP-UK/?pais=gb | 2026-12-04 |
| `es_licence_other` | licence_countries=OTHER | residency_start + 6 months | FREE |  | https://www.dgt.es/nuestros-servicios/permisos-de-conducir/permisos-extranjeros-y-de-fuerzas-y-cuerpos-de-seguridad/canjes-de-permisos/canjes-de-permisos-extranjeros/index.html | 2026-12-04 |
| `es_convenio_especial_under65` | age_brackets=UNDER_65 | padron + 12 months | PAID | varies_by_region | https://www.boe.es/buscar/act.php?id=BOE-A-2013-8190 | 2026-12-04 |
| `es_convenio_especial_65plus` | age_brackets=AGE_65_PLUS | padron + 12 months | PAID | varies_by_region | https://www.boe.es/buscar/act.php?id=BOE-A-2013-8190 | 2026-12-04 |
| `es_long_term_residence` | permit_types=NLV,DNV,OTHER | arrival + 5 years | PAID |  | https://www.boe.es/buscar/act.php?id=BOE-A-2024-24099 | 2026-12-04 |
| `es_citizenship` | nationalities=US,UK | arrival + 10 years | PAID | disputed | https://www.boe.es/buscar/act.php?id=BOE-A-1889-4763 | 2026-12-04 |
| `es_tax_residency_183` | everyone | info (no date) | PAID |  | https://sede.agenciatributaria.gob.es/Sede/no-residentes/residencia-personas-fisicas-juridicas/persona-fisica-residente-espana.html (also https://www.boe.es/buscar/act.php?id=BOE-A-2006-20764) | 2026-12-04 |
| `es_beckham_m149` | permit_types=DNV; beckham=False | social_security + 6 months | PAID |  | https://www.boe.es/buscar/act.php?id=BOE-A-2007-6820 (also https://www.boe.es/buscar/act.php?id=BOE-A-2006-20764) | 2026-12-04 |
| `es_beckham_end` | permit_types=DNV; beckham=True | social_security + 5 years, snapped to 31 Dec | PAID |  | https://www.boe.es/buscar/act.php?id=BOE-A-2006-20764 | 2026-12-04 |
| `es_modelo_720` | everyone | every year 31/03 | PAID |  | https://www.boe.es/buscar/act.php?id=BOE-A-2013-954 (also https://www.boe.es/buscar/act.php?id=BOE-A-2007-15984) | 2026-12-04 |
| `es_modelo_100` | everyone | every year 30/06 | PAID | varies_by_region | https://sede.agenciatributaria.gob.es/Sede/todas-noticias/2026/abril/8/inicio-campana-renta-patrimonio-2025.html | 2026-12-04 |
| `us_federal_payment` | us_taxpayer=True | every year 15/04 | PAID |  | https://www.irs.gov/publications/p54 | 2026-12-04 |
| `us_federal_return` | us_taxpayer=True | every year 15/06 | PAID |  | https://www.irs.gov/individuals/international-taxpayers/us-citizens-and-resident-aliens-abroad-where-and-when-to-file-and-pay | 2026-12-04 |
| `us_fbar` | us_taxpayer=True | every year 15/04 | PAID |  | https://www.irs.gov/businesses/small-businesses-self-employed/report-of-foreign-bank-and-financial-accounts-fbar | 2026-12-04 |
| `us_fbar_extended` | us_taxpayer=True | every year 15/10 | PAID |  | https://www.irs.gov/businesses/small-businesses-self-employed/report-of-foreign-bank-and-financial-accounts-fbar | 2026-12-04 |
| `us_feie` | us_taxpayer=True | info (no date) | PAID |  | https://www.irs.gov/individuals/international-taxpayers/figuring-the-foreign-earned-income-exclusion (also https://www.cpapracticeadvisor.com/2026/04/29/irs-increases-foreign-earned-income-tax-breaks/182444/) | 2026-12-04 |

Not encoded yet (operator asked to verify first): late renewal filing. RD 1155/2024 allows filing up to 3 months after expiry for NLV, with a possible sanction.
Unverified, worded cautiously in the app: US treatment of the Spanish renunciation declaration (state.gov blocked automated fetches); DELE A2 / CCSE confirmed only by secondary sources; 2026 currency of the convenio especial fees (set by RD 576/2013).
