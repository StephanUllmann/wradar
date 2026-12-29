# wradar

Regenradar für Android: Radarbilder des Deutschen Wetterdienstes auf einer freien Karte.

wradar entsteht in vier Schritten:

1. Karte rund um den eigenen Standort, 100 km breit (fertig)
2. Aktuelles Regenradar über der Karte (fertig)
3. Zeitregler mit Vorhersage, Animation und Radar-Cache (fertig)
4. Mitgelieferte Karte

## Voraussetzungen

- **Android 17** (API 37) auf dem Gerät oder im Emulator. Ältere Versionen werden nicht unterstützt.
- **Java 21**, zu prüfen mit `java -version`.
- **Android SDK** mit angenommenen Lizenzen. Am einfachsten kommt es mit Android Studio. Fehlende Teile (`platforms;android-37.0`, `build-tools;36.0.0`) lädt Gradle beim ersten Build selbst nach.

Gradle muss nicht installiert sein, das erledigt `./gradlew`. Der Build muss aber wissen, wo das Android SDK liegt. Android Studio trägt den Pfad beim Öffnen des Projekts in `local.properties` ein. Ohne Android Studio genügt eine Umgebungsvariable:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
```

## Bauen und installieren

Auf dem Telefon USB-Debugging einschalten, das Telefon anschließen und dann:

```sh
./gradlew installRelease
```

Gradle installiert auf **alle** angeschlossenen Geräte und laufenden Emulatoren. `ANDROID_SERIAL` wählt eines davon aus, die Kennungen zeigt `"$ANDROID_HOME/platform-tools/adb" devices`:

```sh
ANDROID_SERIAL=emulator-5554 ./gradlew installRelease
```

Der Release-Build ist mit dem Entwicklungsschlüssel signiert, den Android auf jedem Rechner selbst anlegt. Das reicht für das eigene Telefon. Wer die App weitergeben will, braucht einen eigenen Schlüssel.

## Prüfen

Ein Befehl prüft alles und schlägt fehl, sobald ein Teil fehlschlägt:

```sh
./gradlew check
```

| Teil | Werkzeug | Einzeln |
| --- | --- | --- |
| Formatierung und Kotlin-Linter | ktlint | `./gradlew ktlintCheck` |
| Android Lint | Android Gradle Plugin | `./gradlew lint` |
| Typprüfung und Release-Build | Kotlin, Android Gradle Plugin | `./gradlew assembleRelease` |
| Tests | JUnit | `./gradlew test` |
| Bekannte Schwachstellen | osv-scanner | `./gradlew vulnerabilityScan` |

`./gradlew ktlintFormat` behebt die meisten Formatfehler.

### osv-scanner installieren

Der Schwachstellen-Scan braucht einmalig das Programm `osv-scanner`, aber weder Konto noch Schlüssel. Er schickt Namen und Versionen der Bibliotheken an die Datenbank [osv.dev](https://osv.dev). Installation unter Linux (x86_64) ohne `sudo`:

```sh
mkdir -p ~/.local/bin && cd "$(mktemp -d)" \
  && curl -fLO https://github.com/google/osv-scanner/releases/download/v2.8.1/osv-scanner_linux_amd64 \
  && echo "57f5f728d1d2e5fe74c38e9e900d3ce707316b206360cfc3a798eb997d183b1f  osv-scanner_linux_amd64" | sha256sum -c \
  && install -m 755 osv-scanner_linux_amd64 ~/.local/bin/osv-scanner
```

`~/.local/bin` muss im `PATH` liegen. Für andere Systeme gibt es [fertige Programme](https://github.com/google/osv-scanner/releases/tag/v2.8.1).

### Abhängigkeiten ändern

Die Versionen stehen in `gradle/libs.versions.toml`. Nach jeder Änderung muss die Lock-Datei neu geschrieben werden, die der Scan liest. Sonst bricht der Build ab oder bleibt bei den bisherigen Versionen:

```sh
./gradlew :app:dependencies --write-locks
```
