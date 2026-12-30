# Gestaltung

Der Regen ist das Wichtigste auf dem Bildschirm. Alles andere bleibt ruhig und ist nie so bunt wie die Regenskala. Die App folgt der Einstellung des Systems für hell und dunkel und hat keinen eigenen Schalter. Farben aus dem Hintergrundbild (Material You) benutzt sie nicht, denn ein zufälliges Grün oder Rot könnte wie ein Messwert wirken.

## Farben

Flächen, Schrift und Karte kommen aus [Catppuccin](https://catppuccin.com/palette/), hell aus Latte und dunkel aus Mocha. Eigen sind das gedämpfte Violett im hellen Modus, „Veilchen“, die blassen Flächen der Meldungen und das etwas dunklere Blau der Unterstreichung im hellen Modus. Das Mauve von Latte läge zu nah am Violett, mit dem der DWD extremen Regen zeichnet.

| Rolle | Hell | Dunkel | Rolle in Material |
| --- | --- | --- | --- |
| Leiste und Flächen | `#eff1f5` | `#181825` | `surface` |
| Grund der Karte, Fenster, Startbildschirm | `#eff1f5` | `#1e1e2e` | `background` |
| Trennlinie über der Leiste, Rand der Legende | `#bcc0cc` | `#45475a` | `outlineVariant` |
| Schrift | `#4c4f69` | `#cdd6f4` | `onSurface` |
| Leisere Schrift, Schraffur für fehlende Daten | `#5c5f77` | `#a6adc8` | `onSurfaceVariant` |
| Standort-Knopf | `#4a3a7c` | `#cba6f7` | `primaryContainer` |
| Symbol darauf | `#ffffff` | `#1c1733` | `onPrimaryContainer` |
| Ausgewählte Markierung, Schrift der Knöpfe in Feldern und Dialogen | `#4a3a7c` | `#cba6f7` | `primary` |
| Balken einer Messung | `#6c6f85` | `#a6adc8` | `outline` |
| Balken einer Vorhersage | `#6a55a6` | `#cba6f7` | `secondary` |
| Zeitfeld bei einer Vorhersage | `#e4def3` | `#45475a` | `secondaryContainer` |
| Griff des Reglers | `#4c4f69` | `#ffffff` | keine, siehe `RadarThumb` |
| Unterstreichung von Links und „mm/h“ | `#6a7ef0` | `#b4befe` | `tertiary` |
| Zeitfeld bei einem veralteten Bild, Rand und Warnsymbol einer Meldung | `#d20f39` | `#f38ba8` | `error` |
| Schrift im roten Zeitfeld | `#ffffff` | `#181825` | `onError` |
| Fläche einer Meldung | `#ebe6f7` | `#2d2746` | `errorContainer` |
| Schrift einer Meldung | `#4c4f69` | `#cdd6f4` | `onErrorContainer` |

- Kräftiges Violett heißt Vorhersage oder „hier tippen“, nie Regen. Ob ein Bild Messung oder Vorhersage ist, steht immer auch als Wort da.
- Rot heißt: Etwas stimmt nicht oder ist veraltet. Eine volle rote Fläche hat nur das Zeitfeld eines veralteten Bildes, damit es niemand für aktuell hält.
- Meldungen oben auf der Karte können lange stehen bleiben, etwa im Funkloch. Sie sind deshalb gedämpft violett, nur Rand und Warnsymbol sind rot.
- Schrift hat mindestens 4,5:1 Kontrast, Symbole und Balken mindestens 3:1, die Schraffur mindestens 2,5:1. `ThemeTest` rechnet das nach.
- Der Regen behält auf der Karte und in der Legende in beiden Modi die Farben des DWD.

Die Farben der Bedienelemente stehen in `ui/Theme.kt`. Was Android schon vor dem Start der App braucht, steht in `res/values` und `res/values-night`.

## Karte

Beide Stile entstehen aus demselben Original mit den Farbtabellen `LIGHT` und `DARK` in `tools/build_map_package.py`, siehe [README](README.md#farben-der-karte-ändern). `style.json` ist der helle, `style-dark.json` der dunkle. Von Hand ändert man sie nicht.

- Keine Linie ist gelb, orange oder rot, denn das sähe aus wie starker Regen. Autobahnen sind grau, übrige Straßen im hellen Stil weiß, im dunklen dunkelgrau.
- Orte, Straßennummern und Sehenswürdigkeiten haben fertige Symbole auf weißem Grund. Im dunklen Stil sind sie halb durchsichtig, damit sie nicht blenden.
- Die Beschriftung ist Noto Sans.
- Vom Radarbild des DWD bleibt nur der Regen. Die Linie um die Daten und das Grau dahinter entfernt `ui/RadarCleanup.kt`.
- Fehlen in Deutschland oder bis 15 km dahinter Daten, liegen dort schräge Streifen. Sie steigen nach rechts an und bedecken ein Drittel der Fläche, mit derselben Deckkraft wie der Regen (70 %). So sieht man sie in beiden Modi, sie fallen aber weniger auf als Regen und verdecken die Karte nicht. Ihre Farbe ist neutral, eine Regenfarbe wäre ein Messwert. Sie sind Teil des Radarbilds und wachsen beim Hineinzoomen mit. Die Legende zeigt dasselbe Muster als „Keine Daten“.
- Eigene Markierungen sind eckige Schilder in den Farben von Fläche und Schrift, mit halbfettem Namen darunter. So sieht keine wie ein Messwert aus. Die ausgewählte ist größer und voll violett, man erkennt sie also nicht nur an der Farbe. Sie liegen über Radarbild und Beschriftung. Wird es eng, fällt der Name weg, nie das Schild.

## Schrift

[Sarabun](https://fonts.google.com/specimen/Sarabun) in 400 und 600. Die Uhrzeit ist groß und halbfett (20 sp), „Messung“ oder „Vorhersage“ daneben normal (17 sp). Alle Größen wachsen mit der Schriftgröße des Systems.

## Formen

Alles ist eckig, ohne Rundungen. Einen Schatten hat nur der Standort-Knopf. Flächen, die auf der Karte sonst untergingen, bekommen eine dünne Linie. Das Feld der ausgewählten Markierung hat oben rechts einen eigenen Platz: Meldungen und Legende weichen ihm aus, im Hochformat nach unten, im Querformat nach links. Dort steht es links vom Standort-Knopf, denn darüber wäre es zu hoch, und der Name hat nur eine Zeile. Reicht die Höhe bei großer Schrift trotzdem nicht, rollen Name und Wetter, die Knöpfe bleiben stehen.

## Wetter

Unter dem Namen der Markierung stehen das Symbol (36 dp) und die Temperatur (28 sp, halbfett), darunter in leiserer Schrift die Wetterlage als Wort (15 sp). Die Symbole sind Striche in der Schriftfarbe, 1,8 breit auf einer Fläche von 24 × 24. Eine gelbe Sonne oder blaue Tropfen sähen neben dem Radar wie ein Messwert aus.

| Symbol | Wetterlage |
| --- | --- |
| `ic_weather_clear_day`, `ic_weather_clear_night` | Klar |
| `ic_weather_cloudy_day`, `ic_weather_cloudy_night` | Heiter, bewölkt |
| `ic_weather_overcast` | Bedeckt |
| `ic_weather_fog` | Nebel |
| `ic_weather_rain` | Regen, Schauer, Sprühregen |
| `ic_weather_sleet` | Schneeregen, gefrierender Regen |
| `ic_weather_snow` | Schnee |
| `ic_weather_thunderstorm` | Gewitter |

Welcher Code des DWD zu welchem Wort und Symbol gehört, steht in `ui/WeatherInfo.kt`. TalkBack liest nur Temperatur und Wort vor, denn das Symbol sagt dasselbe.

## Icon

Ein Blatt als Regenschirm mit drei Tropfen auf Veilchen (`#4a3a7c`). Alles Wichtige liegt in einem Kreis von 66 dp um die Mitte, den jede Maske eines Startbildschirms frei lässt.

Das Original liegt in `design/`. Den Aquarelleffekt erzeugt ein SVG-Filter, den Android nicht kennt. In der App liegt deshalb ein Bild, zu erzeugen mit Chrome oder Chromium und ImageMagick:

```sh
chromium --headless --default-background-color=00000000 --window-size=1296,1296 --screenshot=/tmp/icon.png design/icon-foreground.svg
magick /tmp/icon.png -resize 432x432 -quality 92 app/src/main/res/drawable-nodpi/ic_launcher_foreground.webp
```

432 Bildpunkte entsprechen den 108 dp eines Icons in der feinsten üblichen Auflösung, kleiner rechnet Android selbst.

Die einfarbige Fassung ist die Vektorgrafik `ic_launcher_monochrome.xml`. Masken kennt Android dort nicht. In einem Zeichenprogramm macht man deshalb aus den Linien von `design/icon-monochrome.svg` Flächen und zieht die Blattadern vom Blatt ab.
