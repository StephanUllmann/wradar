#!/usr/bin/env python3
"""Erzeugt die mitgelieferte Karte: das Kachelpaket für das GitHub-Release und Stil, Schriften und Symbole im Repo.

Aufruf im Wurzelordner des Repos, der Arbeitsordner liegt außerhalb:

    python3 -I tools/build_map_package.py 20261227_080001_pt /tmp/wradar-karte

Den Stand der Kartendaten zeigt https://btrfs.openfreemap.com/files.txt. Was danach zu tun ist, steht in der README.

Nach einer Änderung an den Farben genügt es, die beiden Kartenstile neu zu schreiben. Das Kachelpaket bleibt, wie es ist:

    python3 -I tools/build_map_package.py --styles /tmp/wradar-karte

Gebraucht werden Python ab 3.12, Go ab 1.21 (es lädt die passende Fassung selbst nach) und rund 500 MB Platz. Die
Archive mit Schriften und Geländeschattierung kommen nur beim ersten Mal aus dem Netz.
"""

import copy
import gzip
import hashlib
import json
import math
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tarfile
import urllib.request
import zlib
from datetime import date
from pathlib import Path

PMTILES = "github.com/protomaps/go-pmtiles@v1.31.2"
ASSETS_URL = "https://assets.openfreemap.com/"
# Diese Archive tragen keine Version. Passt eine Prüfsumme nicht mehr, hat OpenFreeMap das Archiv erneuert:
# Ergebnis ansehen, dann die Prüfsumme hier ändern.
ARCHIVES = {
    "fonts/ofm.tar.gz": "56b1a521aba187779194f8f983f3e103a9f7f14581227eed1297ce0e102cb4b0",
    "natural_earth/ofm.tar.gz": "4326bfd60a0cdfce2814772ae0ac81a196be844b6580a30a35385b8fb3417c20",
    "sprites/ofm_f384.tar.gz": "f05986927074904cd024a83e3b22dd72c455b6a453301d8be78d31a1d005dbe9",
    "styles/ofm.tar.gz": "1c6e4af68d3c71f11870158fc2459040dac49a5bbe8dae4b47d623b842b17315",
}

REPO = Path(__file__).resolve().parent.parent
ASSETS = REPO / "app/src/main/assets/map"
RELEASES = "https://github.com/StephanUllmann/wradar/releases/download"

# Jeweils West, Süd, Ost, Nord. Um Deutschland liegen rund 110 km Rand: Im Hochformat ist die Startansicht 100 km
# breit und mehr als 200 km hoch. Ohne Standort zeigt sie ganz Deutschland, im Querformat dazu die Nachbarn im Westen
# und Osten, im Hochformat die im Norden und Süden. Dafür genügen grobe Stufen.
GERMANY = (5.0, 46.2, 15.9, 56.1)
LANDSCAPE = (-5.0, 47.2, 25.5, 55.1)
PORTRAIT = (5.8, 44.0, 15.1, 57.6)
VECTOR_ZOOM, LANDSCAPE_VECTOR_ZOOM, SHADING_ZOOM = 8, 4, 6
# 7680–7935 (Latin Extended Additional): großes ß (ẞ) und vietnamesische Zeichen für feinere Zoomstufen in Deutschland.
EXTRA_GLYPH_RANGES = (7680,)

# Farben der Karte aus Catppuccin (https://catppuccin.com/palette/), hell aus Latte, dunkel aus Mocha. Siehe DESIGN.md.
LIGHT = {
    "background": "#eff1f5",
    "park": "#dfe8e2",
    "wood": "#d5e2dc",
    "grass": "#dde7e0",
    "residential": "rgba(204,208,218,0.6)",
    "ice": "#e6e9ef",
    "sand": "#eceae4",
    "building": "#dce0e8",
    "building_3d": "#dce0e8",
    "water": "#b9cdf0",
    "highway": "#bcc0cc",
    "highway_casing": "#9ca0b0",
    "road": "#ffffff",
    "road_casing": "#ccd0da",
    "rail": "#bcc0cc",
    "boundary": "#8c8fa1",
    "place": "#4c4f69",
    "label": "#5c5f77",
    "halo": "rgba(239,241,245,0.92)",
    "shield": "#4c4f69",
    "shading": 0.15,
    "icon_opacity": 1,
    "pattern_opacity": 0.4,
}
DARK = {
    "background": "#1e1e2e",
    "park": "#23282f",
    "wood": "#252b33",
    "grass": "#242a32",
    "residential": "rgba(49,50,68,0.7)",
    "ice": "#313244",
    "sand": "#2b2b3a",
    "building": "#313244",
    # MapLibre beleuchtet die Dächer, sie erscheinen heller als hier angegeben.
    "building_3d": "#242532",
    "water": "#11111b",
    "highway": "#6c7086",
    "highway_casing": "#313244",
    "road": "#45475a",
    "road_casing": "#28283a",
    "rail": "#45475a",
    "boundary": "#7f849c",
    "place": "#cdd6f4",
    "label": "#a6adc8",
    "halo": "rgba(17,17,27,0.92)",
    "shield": "#11111b",
    "shading": 0,
    # Die Symbole sind fertige Bilder auf weißem Grund. Abdunkeln lassen sie sich nur, indem die Karte durchscheint.
    "icon_opacity": 0.55,
    "pattern_opacity": 0.08,
}
# Welche Farbe eine Ebene bekommt, steht in ihrem Namen. Es gilt der erste Treffer.
FILL_COLORS = (
    ("building-3d", "building_3d"),
    ("water", "water"),
    ("wood|cemetery", "wood"),
    ("park", "park"),
    ("grass|pitch|track", "grass"),
    ("landuse", "residential"),
    ("ice", "ice"),
    ("sand", "sand"),
    ("", "building"),
)
LINE_COLORS = (
    ("water", "water"),
    ("boundary", "boundary"),
    ("park", "park"),
    ("rail", "rail"),
    ("(motorway|trunk).*casing", "highway_casing"),
    ("motorway|trunk", "highway"),
    ("casing", "road_casing"),
    ("", "road"),
)

SHADING_URL = "https://tiles.openfreemap.org/natural_earth/ne2sr/{z}/{x}/{y}.png"
# MapLibre fragt eine Kachel erst nach ihrem Ablauf beim Server nach. Beim Einspielen gewinnt die Kachel mit dem jüngeren
# Änderungsdatum. Ein Paket soll jede Kachel aus dem Netz ersetzen und auch die eines älteren Pakets, denn die Adresse der
# Geländeschattierung bleibt gleich. Deshalb trägt das erste Paket den 1. Januar 2100 und jedes weitere ein um so viele
# Tage späteres Datum, wie seine Kartendaten jünger sind. PackageRequest.kt erkennt Pakete am Jahr ab 2100.
FIRST_VERSION = date(2026, 12, 27)
FIRST_MODIFIED = 4102444800

# Auszug aus offline_schema.sql von MapLibre Android 13.8.1. Die Version im Paket muss zu der von MapLibre passen.
SCHEMA_VERSION = 6
SCHEMA = """
CREATE TABLE resources (
  id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, kind INTEGER NOT NULL, expires INTEGER,
  modified INTEGER, etag TEXT, data BLOB, compressed INTEGER NOT NULL DEFAULT 0, accessed INTEGER NOT NULL,
  must_revalidate INTEGER NOT NULL DEFAULT 0, UNIQUE (url));
CREATE TABLE tiles (
  id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, url_template TEXT NOT NULL, pixel_ratio INTEGER NOT NULL,
  z INTEGER NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, expires INTEGER, modified INTEGER, etag TEXT, data BLOB,
  compressed INTEGER NOT NULL DEFAULT 0, accessed INTEGER NOT NULL, must_revalidate INTEGER NOT NULL DEFAULT 0,
  UNIQUE (url_template, pixel_ratio, z, x, y));
CREATE TABLE regions (id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, definition TEXT NOT NULL, description BLOB);
CREATE TABLE region_resources (
  region_id INTEGER NOT NULL REFERENCES regions(id) ON DELETE CASCADE,
  resource_id INTEGER NOT NULL REFERENCES resources(id), UNIQUE (region_id, resource_id));
CREATE TABLE region_tiles (
  region_id INTEGER NOT NULL REFERENCES regions(id) ON DELETE CASCADE,
  tile_id INTEGER NOT NULL REFERENCES tiles(id), UNIQUE (region_id, tile_id));
"""


def main(version, work):
    if not re.fullmatch(r"\d{8}_\d{6}_pt", version):
        sys.exit(f"„{version}“ ist kein Stand von OpenFreeMap, erwartet wird etwas wie 20261227_080001_pt.")
    if date.fromisoformat(version[:8]) < FIRST_VERSION:
        sys.exit(f"Das Paket muss mindestens vom {FIRST_VERSION} sein, sonst erkennt die App seine Kacheln nicht.")
    name = "karte-" + version[:8]
    tiles_url = f"https://tiles.openfreemap.org/planet/{version}/{{z}}/{{x}}/{{y}}.pbf"
    archives = {path: fetch_archive(path, digest, work) for path, digest in ARCHIVES.items()}

    vector = read_vector_tiles(version, work)
    shading = read_shading(archives["natural_earth/ofm.tar.gz"])
    check_start_view(vector, shading)
    package = work / f"{name}.db"
    write_package(package, name, {tiles_url: vector, SHADING_URL: shading})

    write_styles(archives["styles/ofm.tar.gz"], tiles_url)
    write_sprites(archives["sprites/ofm_f384.tar.gz"])
    write_glyphs(archives["fonts/ofm.tar.gz"], vector)
    digest = hashlib.sha256(package.read_bytes()).hexdigest()
    (REPO / "app/map-package.properties").write_text(
        "# Von tools/build_map_package.py geschrieben.\n"
        f"name={name}\nurl={RELEASES}/{name}/{name}.db\nsha256={digest}\n"
    )
    print(f"{package}: {len(vector)} + {len(shading)} Kacheln, {package.stat().st_size} Byte, SHA-256 {digest}")


def recolor(work):
    """Schreibt nur die Stile neu, mit der Kacheladresse des vorhandenen Pakets."""
    path = "styles/ofm.tar.gz"
    current = json.loads((ASSETS / "style.json").read_text())
    write_styles(fetch_archive(path, ARCHIVES[path], work), current["sources"]["openmaptiles"]["tiles"][0])


def fetch_archive(path, digest, work):
    file = work / path.replace("/", "-")
    if file.exists():
        check_archive(file, digest)
        return file
    partial = file.with_suffix(".part")
    request = urllib.request.Request(ASSETS_URL + path, headers={"User-Agent": "wradar"})
    with urllib.request.urlopen(request, timeout=30) as response, partial.open("wb") as target:
        shutil.copyfileobj(response, target)
    check_archive(partial, digest)
    return partial.rename(file)


def check_archive(file, digest):
    with file.open("rb") as content:
        if hashlib.file_digest(content, "sha256").hexdigest() != digest:
            sys.exit(f"{file} hat nicht die erwartete Prüfsumme, siehe ARCHIVES.")


def read_vector_tiles(version, work):
    """Schneidet beide Gebiete aus der Gesamtdatei aus und liest sie Kachel für Kachel, gepackt mit gzip."""
    tools = work / "bin"
    subprocess.run(["go", "install", PMTILES], env={**os.environ, "GOBIN": str(tools)}, check=True)
    source = f"https://btrfs.openfreemap.com/areas/planet/{version}/tiles.pmtiles"
    result = {}
    for box, max_zoom in ((GERMANY, VECTOR_ZOOM), (LANDSCAPE, LANDSCAPE_VECTOR_ZOOM)):
        extract = work / f"{version}-{max_zoom}.pmtiles"
        bounds = "--bbox=" + ",".join(map(str, box))
        run_pmtiles(tools, "extract", source, extract, bounds, f"--maxzoom={max_zoom}")
        for tile in tiles_in(box, max_zoom):
            result[tile] = gzip.decompress(run_pmtiles(tools, "tile", extract, *map(str, tile)))
    return result


def run_pmtiles(tools, *arguments):
    return subprocess.run([tools / "go-pmtiles", *arguments, "--quiet"], stdout=subprocess.PIPE, check=True).stdout


def read_shading(archive):
    tiles = {tile for box in (GERMANY, LANDSCAPE, PORTRAIT) for tile in tiles_in(box, SHADING_ZOOM)}
    wanted = {f"ofm/ne2sr/{z}/{x}/{y}.png": (z, x, y) for z, x, y in tiles}
    with tarfile.open(archive) as tar:
        return {wanted[entry.name]: tar.extractfile(entry).read() for entry in tar if entry.name in wanted}


def column(longitude, zoom):
    return (longitude + 180) / 360 * 2**zoom


def row(latitude, zoom):
    return (1 - math.asinh(math.tan(math.radians(latitude))) / math.pi) / 2 * 2**zoom


def tiles_in(box, max_zoom):
    west, south, east, north = box
    return [
        (z, x, y)
        for z in range(max_zoom + 1)
        for x in range(math.floor(column(west, z)), math.floor(column(east, z)) + 1)
        for y in range(math.floor(row(north, z)), math.floor(row(south, z)) + 1)
    ]


def check_start_view(vector, shading):
    """Jede Startansicht eines Telefons muss ohne Netz auskommen. Rechnet nach, welche Kacheln MapLibre dafür braucht.

    Die Zahlen entsprechen GERMANY und VISIBLE_WIDTH_METERS in EmbeddedMap.kt.
    """
    west, south, east, north = 5.8, 47.2, 15.1, 55.1
    for width, height in ((360, 640), (360, 800), (411, 914), (425, 946), (384, 900)):
        for w, h in ((width, height), (height, width)):
            size = min(w / (column(east, 0) - column(west, 0)), h / (row(south, 0) - row(north, 0)))
            middle = (column(west, 0) + column(east, 0)) / 2, (row(south, 0) + row(north, 0)) / 2
            views = [(*middle, size)]
            for tenth_of_degree in range(472, 552):
                latitude = tenth_of_degree / 10
                size = 40_075_016.686 * math.cos(math.radians(latitude)) / 100_000 * w
                views += [(column(lon / 10, 0), row(latitude, 0), size) for lon in range(58, 152)]
            for x, y, size in views:
                view = x - w / 2 / size, y - h / 2 / size, x + w / 2 / size, y + h / 2 / size
                zoom = math.log2(size / 512)
                check_covered(vector, view, math.floor(zoom))
                check_covered(shading, view, min(SHADING_ZOOM, round(zoom + 1)))


def check_covered(tiles, view, zoom):
    # MapLibre holt zusätzlich eine vier Stufen gröbere Karte, um schneller etwas zu zeigen.
    for z in (zoom, max(0, zoom - 4)):
        left, top, right, bottom = (math.floor(edge * 2**z) for edge in view)
        for x in range(left, right + 1):
            for y in range(max(0, top), min(2**z - 1, bottom) + 1):
                assert (z, x % 2**z, y) in tiles, f"Der Startansicht fehlt die Kachel {z}/{x}/{y}"


def write_package(file, name, sources):
    file.unlink(missing_ok=True)
    west, south, east, north = GERMANY
    definition = {
        "bounds": [south, west, north, east],
        "include_ideographs": False,
        "max_zoom": float(VECTOR_ZOOM),
        "min_zoom": 0.0,
        "pixel_ratio": 1.0,
        "style_url": "asset://map/style.json",
    }
    modified = FIRST_MODIFIED + (date.fromisoformat(name[-8:]) - FIRST_VERSION).days * 86_400
    database = sqlite3.connect(file)
    database.executescript(SCHEMA)
    # An dieser Beschreibung erkennt die App, welches Paket eingespielt ist.
    database.execute("INSERT INTO regions VALUES (1, ?, ?)", (json.dumps(definition), name.encode()))
    for url, tiles in sources.items():
        for (z, x, y), data in sorted(tiles.items()):
            packed = zlib.compress(data, 9)
            compressed = len(packed) < len(data)
            tile = database.execute(
                "INSERT INTO tiles (url_template, pixel_ratio, z, x, y, expires, modified, data, compressed, accessed)"
                " VALUES (?, 1, ?, ?, ?, ?, ?, ?, ?, 0)",
                (url, z, x, y, modified, modified, packed if compressed else data, compressed),
            )
            database.execute("INSERT INTO region_tiles VALUES (1, ?)", (tile.lastrowid,))
    database.execute(f"PRAGMA user_version = {SCHEMA_VERSION}")
    database.commit()
    database.execute("VACUUM")
    database.close()


def write_styles(archive, tiles_url):
    with tarfile.open(archive) as tar:
        style = json.load(tar.extractfile("ofm/liberty.json"))
    style["sources"] = {
        "ne2_shaded": {**style["sources"]["ne2_shaded"], "tiles": [SHADING_URL]},
        "openmaptiles": {
            "type": "vector",
            "tiles": [tiles_url],
            "minzoom": 0,
            "maxzoom": 14,
            "bounds": [-180, -85.05113, 180, 85.05113],
        },
    }
    style["sprite"] = "asset://map/sprites/ofm"
    style["glyphs"] = "asset://map/glyphs/{fontstack}/{range}.pbf"
    for layer in style["layers"]:
        label = layer.get("layout", {})
        # Straßennummern haben kein „name“ in ihrer Beschriftung und bleiben. Den deutschen Namen führen die
        # Kartendaten mal im einen, mal im anderen Feld.
        if "name" in json.dumps(label.get("text-field", "")):
            label["text-field"] = ["coalesce", ["get", "name:de"], ["get", "name_de"], ["get", "name"]]
    # Im Paket steht style.json als Adresse des Stils, deshalb behält der helle diesen Namen.
    for file, colors in (("style.json", LIGHT), ("style-dark.json", DARK)):
        colored = copy.deepcopy(style)
        for layer in colored["layers"]:
            color_layer(layer, colors)
            if colors is DARK:
                lighten_dot(layer.get("layout", {}))
        (ASSETS / file).write_text(json.dumps(colored, ensure_ascii=False, indent=2) + "\n")


def color_layer(layer, colors):
    name, kind = layer["id"], layer["type"]
    paint = layer.setdefault("paint", {})
    if kind == "background":
        paint["background-color"] = colors["background"]
    elif kind == "raster":
        paint |= {"raster-opacity": colors["shading"], "raster-saturation": -0.7}
    elif "fill-pattern" in paint:
        paint["fill-opacity"] = colors["pattern_opacity"]
    elif kind in ("fill", "fill-extrusion"):
        paint[f"{kind}-color"] = colors[first_match(FILL_COLORS, name)]
        paint.pop("fill-outline-color", None)
    elif kind == "line":
        paint["line-color"] = colors[first_match(LINE_COLORS, name)]
    elif "shield" in name:
        paint |= {"text-color": colors["shield"], "icon-opacity": colors["icon_opacity"]}
    else:
        color = colors["place" if re.search("city|town|country", name) else "label"]
        paint |= {"text-color": color, "text-halo-color": colors["halo"], "text-halo-width": 1.3, "text-halo-blur": 0.4}
        # Das Flugzeug an Flughäfen ist dunkelgrau und ohne weißen Grund. Durchsichtig wäre es dunkel kaum zu sehen.
        if name.startswith("poi_"):
            paint["icon-opacity"] = colors["icon_opacity"]


def lighten_dot(layout):
    """Der schwarze Punkt an Ortsnamen wäre auf der dunklen Karte nicht zu sehen. dot_11 hat einen hellen Ring."""
    if "circle_11_black" in layout.get("icon-image", ()):
        layout["icon-image"] = [value if value != "circle_11_black" else "dot_11" for value in layout["icon-image"]]
        layout["icon-size"] = round(layout["icon-size"] * 1.5, 2)


def first_match(table, name):
    return next(color for pattern, color in table if re.search(pattern, name))


def write_sprites(archive):
    folder = new_folder("sprites")
    with tarfile.open(archive) as tar:
        for file in ("ofm.json", "ofm.png", "ofm@2x.json", "ofm@2x.png"):
            (folder / file).write_bytes(tar.extractfile(f"ofm_f384/{file}").read())


def write_glyphs(archive, vector):
    """Übernimmt nur Zeichenbereiche, die auf der Karte in und um Deutschland vorkommen."""
    folder = new_folder("glyphs")
    # Kacheln bis Stufe 4 reichen weit über Europa hinaus.
    text = "".join(names(data) for (z, _, _), data in vector.items() if z > LANDSCAPE_VECTOR_ZOOM)
    # Chinesische und ähnliche Zeichen ab 0x2E80 zeichnet MapLibre mit der Schrift des Geräts.
    starts = sorted({*EXTRA_GLYPH_RANGES, *(ord(letter) // 256 * 256 for letter in set(text) if ord(letter) < 0x2E80)})
    with tarfile.open(archive) as tar:
        for font in ("Noto Sans Regular", "Noto Sans Bold", "Noto Sans Italic"):
            (folder / font).mkdir()
            for start in starts:
                file = f"{font}/{start}-{start + 255}.pbf"
                (folder / file).write_bytes(tar.extractfile(f"ofm/{file}").read())
        (folder / "LICENSE.md").write_bytes(tar.extractfile("ofm/Noto Sans Regular/LICENSE.md").read())
    print("Zeichenbereiche ab", *starts)


def names(tile):
    """Alle Beschriftungen einer Kachel, siehe https://github.com/mapbox/vector-tile-spec."""
    result = []
    for _, layer in fields(tile):
        parts = {number: [value for key, value in fields(layer) if key == number] for number in (2, 3, 4)}
        keys = [key.decode() for key in parts[3]]
        values = [next(fields(value), (0, b"")) for value in parts[4]]
        for feature in parts[2]:
            tags = list(varints(b"".join(value for key, value in fields(feature) if key == 2)))
            properties = {keys[key]: values[value] for key, value in zip(tags[::2], tags[1::2])}
            texts = {key: content.decode() for key, (kind, content) in properties.items() if kind == 1}
            result.append(texts.get("name:de") or texts.get("name_de") or texts.get("name") or "")
            result.append(texts.get("ref") or "")
    return "".join(result)


def fields(message):
    """Die Felder einer Nachricht im Protobuf-Format als Paare aus Nummer und Inhalt."""
    position = 0

    def varint():
        nonlocal position
        start = position
        while message[position] > 127:
            position += 1
        position += 1
        return next(varints(message[start:position]))

    while position < len(message):
        number, kind = divmod(varint(), 8)
        if kind == 0:
            yield number, varint()
        else:
            length = varint() if kind == 2 else {1: 8, 5: 4}[kind]
            position += length
            yield number, message[position - length : position]


def varints(data):
    value = shift = 0
    for byte in data:
        value |= (byte & 127) << shift
        shift += 7
        if byte < 128:
            yield value
            value = shift = 0


def new_folder(name):
    folder = ASSETS / name
    shutil.rmtree(folder, ignore_errors=True)
    folder.mkdir(parents=True)
    return folder


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    folder = Path(sys.argv[2])
    folder.mkdir(parents=True, exist_ok=True)
    if sys.argv[1] == "--styles":
        recolor(folder)
    else:
        main(sys.argv[1], folder)
