#!/usr/bin/env python3
"""Erzeugt die Liste der Vorhersageorte, aus der die App den nächsten zu einer Markierung sucht.

Aufruf im Wurzelordner des Repos, gebraucht werden nur Python ab 3.12 und Internet:

    python3 -I tools/build_weather_places.py

In jeder Zeile von app/src/main/assets/weather/places.txt stehen Kennung, Breitengrad und Längengrad.
"""

import re
import urllib.request
from pathlib import Path

CATALOGUE = "https://www.dwd.de/DE/leistungen/met_verfahren_mosmix/mosmix_stationskatalog.cfg?view=nasPublication&nn=16102"
# Der Katalog nennt auch Orte, für die es keine Datei gibt. Hier hat jeder Ort mit Datei einen Ordner.
FOLDERS = "https://opendata.dwd.de/weather/local_forecasts/mos/MOSMIX_L/single_stations/"
PLACES = Path(__file__).resolve().parent.parent / "app/src/main/assets/weather/places.txt"

# West, Süd, Ost, Nord: das Gebiet des Radarbilds, also RadarBounds aus RadarRepository.kt in Grad.
RADAR = (1.4633, 45.6846, 18.7316, 56.2194)
# Kennung, ICAO-Kennung, Name, Breite, Länge, Höhe. Kurze Kennungen sind links mit Leerzeichen aufgefüllt.
LINE = re.compile(r"(.{5}) .{4} .{20} +(-?\d+\.\d\d) +(-?\d+\.\d\d) +-?\d+ *")


def main():
    with_file = set(re.findall(r'href="(\w+)/"', fetch(FOLDERS)))
    west, south, east, north = RADAR
    result = []
    for line in fetch(CATALOGUE).splitlines()[2:]:
        place, latitude, longitude = LINE.fullmatch(line).groups()
        latitude, longitude = degrees(latitude), degrees(longitude)
        if place.strip() in with_file and south <= latitude <= north and west <= longitude <= east:
            result.append(f"{place.strip()} {latitude:.4f} {longitude:.4f}\n")
    assert len(result) > 1000, "Zu wenige Orte, vermutlich hat der DWD das Format geändert"
    PLACES.parent.mkdir(exist_ok=True)
    PLACES.write_text("".join(sorted(result)))
    print(f"{PLACES}: {len(result)} Orte")


def fetch(url):
    with urllib.request.urlopen(url, timeout=30) as response:
        return response.read().decode("latin-1")


def degrees(text):
    """Der Katalog schreibt Grad und Minuten: 52.28 heißt 52° 28′, -0.30 heißt 0° 30′ West."""
    whole, minutes = text.lstrip("-").split(".")
    value = int(whole) + int(minutes) / 60
    return -value if text.startswith("-") else value


if __name__ == "__main__":
    main()
