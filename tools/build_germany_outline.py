#!/usr/bin/env python3
"""Erzeugt den Umriss Deutschlands mit einem Streifen von 15 km, in dem die App fehlende Radardaten schraffiert.

Aufruf im Wurzelordner des Repos, gebraucht werden nur Python ab 3.12 und Internet (13 MB):

    python3 -I tools/build_germany_outline.py

Jede Zeile von app/src/main/assets/radar/germany.txt gehört zu einer Zeile des Radarbilds, von Nord nach Süd. Darin
stehen abwechselnd die erste Spalte in Deutschland und die erste dahinter.
"""

import hashlib
import json
import math
import urllib.request
from pathlib import Path

URL = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/ne_10m_admin_0_countries.geojson"
SHA256 = "239eec57ac17f100a11e2536cffc56752c318b50ae765b0918ff7aab4ce8f255"
OUTLINE = Path(__file__).resolve().parent.parent / "app/src/main/assets/radar/germany.txt"

# Wie RadarBounds in RadarRepository.kt: West, Süd, Ost, Nord in Metern der Mercator-Projektion und die Größe des Bilds.
WEST, SOUTH, EAST, NORTH = 162893.98, 5729950.33, 2085194.01, 7602217.19
WIDTH, HEIGHT = 1200, 1169
EARTH_RADIUS = 6_378_137
MARGIN = 15_000


def main():
    with urllib.request.urlopen(URL, timeout=60) as response:
        data = response.read()
    assert hashlib.sha256(data).hexdigest() == SHA256, "Falsche Prüfsumme"
    countries = json.loads(data)["features"]
    germany = next(c["geometry"] for c in countries if c["properties"]["ADM0_A3"] == "DEU")
    edges = []
    for polygon in germany["coordinates"]:
        for ring in polygon:
            points = [to_pixel(*point) for point in ring]
            edges += zip(points, points[1:])

    inside = [bytearray(WIDTH) for _ in range(HEIGHT)]
    for row in range(HEIGHT):
        fill(inside[row], row + 0.5, edges)
    for start, end in edges:
        widen(inside, start, end)

    OUTLINE.parent.mkdir(exist_ok=True)
    OUTLINE.write_text("".join(" ".join(map(str, changes(row))) + "\n" for row in inside))
    print(f"{OUTLINE}: {sum(map(sum, inside))} Bildpunkte")


def to_pixel(longitude, latitude):
    x = EARTH_RADIUS * math.radians(longitude)
    y = EARTH_RADIUS * math.log(math.tan(math.pi / 4 + math.radians(latitude) / 2))
    return (x - WEST) / (EAST - WEST) * WIDTH, (NORTH - y) / (NORTH - SOUTH) * HEIGHT


def fill(row, y, edges):
    """Zwischen der ersten und zweiten Kante, der dritten und vierten und so weiter liegt Deutschland."""
    crossings = sorted(
        x1 + (y - y1) / (y2 - y1) * (x2 - x1) for (x1, y1), (x2, y2) in edges if (y1 <= y) != (y2 <= y)
    )
    for west, east in zip(crossings[::2], crossings[1::2]):
        for column in range(round(west), round(east)):
            row[column] = 1


def widen(inside, start, end):
    """Nimmt alle Bildpunkte bis 15 km um eine Kante dazu."""
    (x1, y1), (x2, y2) = start, end
    # Mercator vergrößert nach Norden, deshalb sind 15 km dort mehr Bildpunkte.
    mercator_y = NORTH - (y1 + y2) / 2 / HEIGHT * (NORTH - SOUTH)
    radius = MARGIN * math.cosh(mercator_y / EARTH_RADIUS) / (EAST - WEST) * WIDTH
    length = (x2 - x1) ** 2 + (y2 - y1) ** 2
    for row in range(math.floor(min(y1, y2) - radius), math.ceil(max(y1, y2) + radius)):
        for column in range(math.floor(min(x1, x2) - radius), math.ceil(max(x1, x2) + radius)):
            x, y = column + 0.5, row + 0.5
            along = ((x - x1) * (x2 - x1) + (y - y1) * (y2 - y1)) / length if length else 0
            along = min(max(along, 0), 1)
            if math.hypot(x1 + along * (x2 - x1) - x, y1 + along * (y2 - y1) - y) <= radius:
                inside[row][column] = 1


def changes(row):
    """Die Spalten, an denen Deutschland beginnt oder endet."""
    return [column for column in range(WIDTH) if row[column] != (row[column - 1] if column else 0)]


if __name__ == "__main__":
    main()
