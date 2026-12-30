# wradar

Regenradar für Android: Radarbilder des Deutschen Wetterdienstes auf einer freien Karte.

wradar entsteht in sechs Schritten:

1. Karte rund um den eigenen Standort, 100 km breit (fertig)
2. Aktuelles Regenradar über der Karte (fertig)
3. Zeitregler mit Vorhersage, Animation und Radar-Cache (fertig)
4. Mitgelieferte Karte von Deutschland, auch ohne Netz (fertig)
5. Eigene Markierungen auf der Karte (fertig)
6. Wetter zur ausgewählten Markierung (fertig)

Farben, Schrift, Formen und Icon beschreibt [DESIGN.md](DESIGN.md).

## Voraussetzungen

- **Android 17** (API 37) auf dem Gerät oder im Emulator. Ältere Versionen werden nicht unterstützt.
- **Java 21**, zu prüfen mit `java -version`.
- **Android SDK** mit angenommenen Lizenzen. Am einfachsten kommt es mit Android Studio. Fehlende Teile (`platforms;android-37.0`, `build-tools;36.0.0`) lädt Gradle beim ersten Build selbst nach.

Gradle muss nicht installiert sein, das erledigt `./gradlew`. Der Build muss aber wissen, wo das Android SDK liegt. Android Studio trägt den Pfad beim Öffnen des Projekts in `local.properties` ein. Ohne Android Studio genügt eine Umgebungsvariable:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
```

## Eigene Markierungen

Langes Drücken auf die Karte setzt eine Markierung mit Namen. Ein Tipp darauf wählt sie aus, dann lässt sie sich oben rechts umbenennen oder löschen.

Die Markierungen liegen nur auf dem Gerät, in der Datei `markers.txt` im privaten Speicher der App. Namen und Koordinaten werden nirgendwohin gesendet und stehen in keinem Protokoll. Der Deutsche Wetterdienst erfährt aber, für welchen seiner Vorhersageorte die App das Wetter abfragt, und damit ungefähr die Gegend der ausgewählten Markierung. Ein Backup in der Cloud gibt es nicht: Mit der App verschwinden auch die Markierungen. Lässt sich die Datei nicht lesen, sagt die App das und benennt sie vor dem nächsten Speichern um, statt sie zu überschreiben.

## Wetter

Ist eine Markierung ausgewählt, zeigt ihr Feld Symbol, Temperatur und Wetterlage zur Uhrzeit am Regler. Die Werte sind eine Vorhersage, keine Messung. Sie stammen aus [MOSMIX](https://www.dwd.de/DE/leistungen/met_verfahren_mosmix/met_verfahren_mosmix.html), der stündlichen Punktvorhersage des Deutschen Wetterdienstes, und können dem Radar widersprechen.

Den nächsten Vorhersageort sucht die App selbst aus einer mitgelieferten Liste heraus. Ist er weiter als 50 km entfernt, gibt es kein Wetter. Geladen wird beim Auswählen und danach höchstens stündlich. Nach einem Fehler folgt ein einzelner Versuch nach einer Minute. Die Vorhersage liegt nur im Arbeitsspeicher und gilt höchstens 24 Stunden nach ihrem Lauf.

### Liste der Vorhersageorte erneuern

Der DWD nimmt gelegentlich Orte auf oder streicht sie. Dieser Befehl schreibt `app/src/main/assets/weather/places.txt` neu, er braucht nur Python ab 3.12 und Internet:

```sh
python3 -I tools/build_weather_places.py
```

## Fehlende Radardaten

Der DWD zeichnet in jedes Radarbild eine magentafarbene Linie um seine Daten und Grau dahinter. Die App entfernt beides vor dem Anzeigen. Fehlen in Deutschland oder bis rund 15 km hinter der Grenze Daten, ist die Stelle schraffiert. Weiter außerhalb gibt es keinen Hinweis.

Der Umriss mit diesem Streifen liegt in `app/src/main/assets/radar/germany.txt`, in den Bildpunkten des Radarbilds. Ändern sich dessen Grenzen oder Größe (`RadarBounds`), muss er neu entstehen. Dieser Befehl braucht nur Python ab 3.12 und Internet (13 MB):

```sh
python3 -I tools/build_germany_outline.py
```

## Mitgelieferte Karte

Die App bringt die Karte von Deutschland bis Zoomstufe 8 mit. Feinere Stufen lädt sie beim Hineinzoomen von [OpenFreeMap](https://openfreemap.org) und merkt sie sich.

Die Kartendatei (38,5 MB) liegt nicht in Git, sondern an einem [GitHub-Release](https://github.com/StephanUllmann/wradar/releases). Der erste Build lädt sie nach `app/map-package/` und prüft sie, dafür braucht er Internet. Danach bleibt sie liegen, auch nach `./gradlew clean`. Fehlt sie oder ist sie beschädigt, lädt der nächste Build sie neu. Adresse und Prüfsumme stehen in `app/map-package.properties`.

### Karte erneuern

`tools/build_map_package.py` baut die Kartendatei und schreibt Stil, Schriften, Symbole und `app/map-package.properties` ins Repo. Es braucht Python ab 3.12, Go ab 1.21 und rund 500 MB Platz. Die verfügbaren Stände der Kartendaten zeigt [files.txt](https://btrfs.openfreemap.com/files.txt).

```sh
python3 -I tools/build_map_package.py 20261227_080001_pt /tmp/wradar-karte
gh release create karte-20261227 /tmp/wradar-karte/karte-20261227.db --prerelease --title "Karte vom 27.12.2026" --notes-file notizen.md
```

In die Notizen gehören die Quellen und Lizenzen aus der Tabelle unten. Zuletzt die geänderten Dateien im Repo committen. Ältere Releases bleiben stehen, sonst lassen sich ältere Stände der App nicht mehr bauen.

### Farben der Karte ändern

Die Farben stehen in den Tabellen `LIGHT` und `DARK` in `tools/build_map_package.py`. Danach schreibt dieser Befehl beide Kartenstile neu. Kartendatei und Release bleiben unverändert, geladen wird höchstens das Original des Stils (12 KB):

```sh
python3 -I tools/build_map_package.py --styles /tmp/wradar-karte
```

### Quellen und Lizenzen

| Teil | Quelle | Lizenz |
| --- | --- | --- |
| Kartendaten | © [OpenStreetMap](https://www.openstreetmap.org/copyright)-Mitwirkende | [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) |
| Aufbau der Kacheln | © [OpenMapTiles](https://openmaptiles.org/) | [BSD-3-Clause, Gestaltung CC BY 4.0](https://github.com/openmaptiles/openmaptiles/blob/master/LICENSE.md) |
| Kacheln, Schrift- und Symboldateien | [OpenFreeMap](https://openfreemap.org) | wie die jeweiligen Quellen |
| Geländeschattierung | [Natural Earth](https://www.naturalearthdata.com/about/terms-of-use/) | gemeinfrei |
| Umriss Deutschlands für fehlende Radardaten | [Natural Earth](https://www.naturalearthdata.com/about/terms-of-use/), 1:10 Mio., Fassung 5.1.2 | gemeinfrei |
| Kartenstil und Symbole | OSM Liberty in der Fassung von OpenFreeMap | siehe [style-LICENSE.md](app/src/main/assets/map/style-LICENSE.md) |
| Farben | [Catppuccin](https://catppuccin.com/palette/), Latte und Mocha | [MIT](https://github.com/catppuccin/catppuccin/blob/main/LICENSE) |
| Schrift der Karte | Noto Sans | [SIL Open Font License 1.1](app/src/main/assets/map/glyphs/LICENSE.md) |
| Schrift der Bedienelemente | [Sarabun](https://github.com/cadsondemak/Sarabun) | [SIL Open Font License 1.1](app/src/main/assets/fonts/sarabun-LICENSE.txt) |
| Radarbilder, Wettervorhersage und Liste der Vorhersageorte | [Deutscher Wetterdienst](https://www.dwd.de) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |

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

R8 verkleinert den Release-Build und kürzt dabei Klassen- und Methodennamen, auch in Absturzberichten. Lesbar macht sie `retrace` aus den Android-Kommandozeilenwerkzeugen mit der Datei `app/build/outputs/mapping/release/mapping.txt` aus demselben Build. Wer die App weitergibt, sollte diese Datei aufheben: Der nächste Build kann sie überschreiben, `./gradlew clean` löscht sie.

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
