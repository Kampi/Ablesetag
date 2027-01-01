<img src="fastlane/metadata/android/en-US/images/icon.png" alt="Logo" width="96">

# Ablesetag – Zähler ablesen & protokollieren

[![Release](https://img.shields.io/github/v/release/Kampi/Ablesetag?sort=semver)](https://github.com/Kampi/Ablesetag/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

Free and open-source Android app that reminds you to read your meters, recognizes the reading in a photo and logs it. Your
data stays on the phone, on your own WebDAV server and in your own Home Assistant. There are no ads, no tracking and no
account. The app is available in German and English.

## Install

[<img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="80">](https://github.com/Kampi/Ablesetag/releases/latest)

Android 8.0 or newer.

## Screenshots

<p>
<img src="docs/screenshots/en/1_overview.png" alt="Overview" width="160">
<img src="docs/screenshots/en/2_photo.png" alt="Check a photo" width="160">
<img src="docs/screenshots/en/3_history.png" alt="History" width="160">
<img src="docs/screenshots/en/4_settings.png" alt="Settings" width="160">
<img src="docs/screenshots/en/5_homeassistant.png" alt="Home Assistant" width="160">
</p>

The screenshots show demo data. German versions are in [docs/screenshots/de](docs/screenshots/de).

## Features

| Area | What it does |
| --- | --- |
| Photo | Keep enough distance for a sharp picture and use the zoom. The app finds the counter in the picture by itself and shows live what it recognizes. After the photo you check the value, unclear digits are marked. If the boxes are off, move them and set their distance with two handles |
| Recognition | Runs completely on the phone, without Google services. Works with wheel counters and seven-segment displays. The previous reading helps with unclear digits |
| Checks | Warns when a value is lower than the previous one or the consumption is unusually high |
| Reminder | Weekly or monthly at a set time. Comes back every day until all meters are read. The notification opens the camera |
| Meters | Electricity, feed-in, gas and water, with any number of digits |
| History | Consumption per month and year with the difference to the same time last year, average per day, projection per year, CSV export. Past readings can be added with their date |
| Your own cloud | Two-way sync with a WebDAV folder (Nextcloud, Synology, …), including photos and a CSV table. Several devices can share a folder |
| Home Assistant | Every meter becomes a device with reading, consumption per day and time of the last reading |

## Home Assistant

The app needs the address of Home Assistant and a long-lived access token (*Profile → Security*). Home Assistant can show a
new token as a QR code, which the app scans. The settings show under which name each meter appears. To send readings, Home
Assistant needs the MQTT integration. The app calls the action `mqtt.publish`, so it needs no access to the broker itself. The
reading can be used in the energy dashboard.

**Check a sensor on the meter:** A sensor that counts pulses or revolutions only knows what it has seen, so missed ones add
up. Choose this sensor in the settings of the meter. For every reading the app looks up the value the sensor had at the time
of the photo, shows the deviation and the counting error in percent, and sends the deviation to Home Assistant. An automation
can then warn you:

```yaml
triggers:
  - trigger: numeric_state
    entity_id: sensor.strom_abweichung_des_sensors
    below: -5
actions:
  - action: notify.notify
    data:
      message: "The sensor on the meter has missed {{ states('sensor.strom_abweichung_des_sensors') }} kWh"
```

Home Assistant keeps its history for about ten days, so the app has to reach it within nine days after a reading.

## Sync

The folder contains `zaehlerstand.json` with all data, `zaehlerstaende.csv` as a table for spreadsheets and `photos/`. The app
merges the data entry by entry, the newer change wins. It syncs after every change and once a day.

## Building

You need JDK 17 or 21 and the Android SDK 36.

```bash
./gradlew assembleDebug          # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # all tests, pictures of the screens in app/build/screens/
```

`RealServersTest` also runs against a real Home Assistant and WebDAV server when `TEST_HA_URL`, `TEST_HA_TOKEN` and
`TEST_DAV_URL` are set. Only use throwaway servers for it.

`StoreImagesTest` draws icon, feature graphic and screenshots for the stores to `app/build/store/`.

### Releasing

Releases are automated by [.github/workflows/app-release.yaml](.github/workflows/app-release.yaml):

1. Develop on a branch named after the next version, e.g. `1.1.0_Dev`, and note changes under `## [Unreleased]` in
   [CHANGELOG.md](CHANGELOG.md), one line per entry.
2. Merge the branch into `main` with a pull request, or start the workflow by hand with a version (*Actions → App / Release →
   Run workflow*). The workflow updates changelog and version, builds and signs the app, creates the tag and publishes the APK
   as a GitHub release.

Repository secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`,
`RELEASE_DEPLOY_KEY` and optionally `PLAY_SERVICE_ACCOUNT_JSON`.

## Architecture

```text
app/src/main/java/de/kampi/ablesetag/
├── App.kt           Application class and simple manual DI (Graph)
├── domain/          consumption, plausibility, reminder plan, sensor check (no Android)
├── ocr/             neural networks in plain Kotlin that find the counter and read its digits, choice of the most likely value
├── data/            Room database, DataStore settings, repositories
├── sync/            WebDAV client, merge of the data, WorkManager job
├── homeassistant/   REST client, MQTT discovery
├── notify/          reminder (WorkManager)
├── report/          CSV table
└── ui/              Jetpack Compose screens
ml/                  training of both networks
```

Kotlin, Jetpack Compose, Material 3, CameraX, Room, DataStore, WorkManager, OkHttp, ZXing, kotlinx.serialization. minSdk 26
(Android 8.0), targetSdk 36.

## Privacy and security

- The recognition runs on the phone. The *Internet* permission is only used for your WebDAV server and your Home Assistant.
- The WebDAV password and the Home Assistant token are encrypted with a key of the Android Keystore. They are never shown
  again and are not part of the exported files.
- The app trusts CA certificates installed by the user. Plain `http://` is allowed for home networks, with a warning.

## License

[GNU General Public License v3.0](LICENSE) or later.
