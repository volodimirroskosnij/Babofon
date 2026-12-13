# Babofon

Private Android Phone, Contacts, and SMS app (`com.babofon.app`, Android 8.0+ / API 26+) built with Jetpack Compose, Material 3, Hilt, Room, and Paging 3.

## Highlights

- **Phone & In-Call UI**: Call log (`All` / `Missed` / `Incoming` / `Outgoing`) with multi-select (`Select all`, block, delete), T9 dialpad search, dual-SIM selection, Favorites strip, optional enlarged ~half-screen caller photo banner, and full `InCallService` UI (hold/swap, Bluetooth audio routing, DTMF keypad, proximity wake lock).
- **Contacts & Photo Cropper**: Room-backed Paging 3 list (`1,200+` contacts), incremental system sync, thumbnail + high-res avatar caching, A-Z sections, multi-select (`Select all`, favorite/unfavorite, copy numbers, block, delete), contact editor with `DatePickerDialog`, and interactive 1:1 pan/zoom photo cropper.
- **SMS Messaging**: Thread list with pinning, archiving, multi-select, fast metadata/body split loading, multipart segment tracking, direct-reply notifications with burst throttling, and recipient picker.
- **Unified Blocklist Filtering**: Uses `BlockedNumberContract` plus Room `blocked_contacts` projection so blocked numbers and matching contacts stay hidden across Phone, Call Log, Favorites, T9 Dialpad, Contacts, Search, Messages, and New Message picker while remaining manageable in **Settings → Blocked Numbers**.
- **Customization & Seasonal Branding**: Dedicated Customization screen (`Standard` and `New Year` light/dark themes), lightweight non-touch-blocking snowfall, twinkling top garland, festive background glow, and automatic in-app + desktop launcher icon switching via `<activity-alias>`.
- **GitHub Updates & Customization Packs**: On-demand app release checker (GitHub Releases APK + SHA-256 verification) and versionless theme pack sync from a default GitHub repository link.
- **Bilingual UI & Backup**: English (`en`) and Ukrainian (`uk`) localization across Android 8–16+; `.zip` backup & restore (`contacts.vcf`, SMS, call log, blocklist, settings).
- **100% Custom Vector Icons**: Custom SVG launcher icons ([`art/babofon_icon.svg`](art/babofon_icon.svg), [`art/babofon_icon_new_year.svg`](art/babofon_icon_new_year.svg)) and adaptive vector drawables (`material-icons-core` / `material-icons-extended` excluded).

## Structure

- `app/src/main/kotlin/com/babofon/app/core/` — compat helpers (`AppBitmapCompat`, `AppLocaleManager`, `AppLauncherIconManager`), DataStore preferences, Hilt DI, phone normalizer, permissions, SIM/call placement, UI components
- `app/src/main/kotlin/com/babofon/app/data/` — Room entities/DAOs/migrations, contacts/call-log/SMS/blocklist/backup/GitHub-updates repositories
- `app/src/main/kotlin/com/babofon/app/feature/` — Phone, Contacts (+ Photo Cropper), Messages, In-Call, Blocklist, Onboarding, Settings, Customization & Backup screens
- `app/src/main/kotlin/com/babofon/app/navigation/` — Compose navigation shell (`BabofonNavHost`)
- `app/src/main/kotlin/com/babofon/app/ui/theme/` — Material 3 schemes, remote theme packs registry, lifecycle-aware snow & garland effects
- `app/src/main/res/` — bilingual strings (`values/`, `values-uk/`), adaptive launcher & custom vector icons
- `art/` — standalone 1:1 SVG source icons
- `themes/manifest.json` — live remote theme packs synced by the app from GitHub
- `docs/github_updates/` — example `themes/manifest.json` template
- `.github/workflows/` — Android CI (`ci.yml`) and signed Release APK publisher (`release.yml`)

## Build & Verify

```bash
JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home \
  ./gradlew clean testDebugUnitTest assembleDebug assembleRelease lintDebug --offline
```

Outputs:
- Release R8 APK: `app/build/outputs/apk/release/app-release.apk`
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

## GitHub Actions & Signed Releases

Repository: `https://github.com/volodimirroskosnij/Babofon`

- **CI (`ci.yml`)**: runs on pushes and PRs to `main` (`themes/manifest.json` validation, unit tests, `lintDebug`, `assembleDebug`).
- **Release (`release.yml`)**: triggers on version tags `v*` (e.g. `v0.1.0`, `v0.2.0`) or `workflow_dispatch`, builds a signed release APK with `.sha256`, and publishes it to GitHub Releases.
  - Required GitHub repository secrets (**Settings → Secrets and variables → Actions**):
    - `ANDROID_KEYSTORE_BASE64` — `base64 -i signing/saturn-release.jks | pbcopy`
    - `ANDROID_KEYSTORE_PASSWORD`
    - `ANDROID_KEY_ALIAS` (`saturn_release`)
    - `ANDROID_KEY_PASSWORD`
