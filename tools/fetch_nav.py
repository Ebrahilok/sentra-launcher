"""Descarga UNA VEZ las calles, colonias y lugares de Culiacán (OpenStreetMap, vía Overpass) y los convierte
al archivo binario que el launcher usa para navegar sin internet.

Uso:  py -I tools/fetch_nav.py assets/nav/culiacan.nav

El archivo resultante se empaqueta dentro del APK (carpeta assets/). Formato: docs/especificaciones.md §8.
Datos © colaboradores de OpenStreetMap, licencia ODbL.
"""
import json
import math
import os
import struct
import time
import sys
import urllib.parse
import urllib.request

OUT = sys.argv[1] if len(sys.argv) > 1 else "assets/nav/culiacan.nav"
# Culiacán y alrededores (un poco más grande que la zona de tiles del mapa)
S, W, N, E = 24.66, -107.52, 24.90, -107.28
BBOX = f"{S},{W},{N},{E}"
SERVERS = ["https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter"]

# velocidad típica en ciudad (km/h) por tipo de calle; se usa si la calle no trae maxspeed
SPEED = {
    "motorway": 90, "motorway_link": 50, "trunk": 70, "trunk_link": 45,
    "primary": 50, "primary_link": 35, "secondary": 45, "secondary_link": 30,
    "tertiary": 40, "tertiary_link": 30, "unclassified": 30, "road": 25,
    "residential": 25, "living_street": 10, "service": 12,
}
CLASS = {k: i for i, k in enumerate(SPEED)}

POI_LABEL = {
    ("amenity", "school"): "Escuela", ("amenity", "university"): "Universidad", ("amenity", "college"): "Escuela",
    ("amenity", "hospital"): "Hospital", ("amenity", "clinic"): "Clínica", ("amenity", "doctors"): "Consultorio",
    ("amenity", "fuel"): "Gasolinera", ("amenity", "bank"): "Banco", ("amenity", "pharmacy"): "Farmacia",
    ("amenity", "restaurant"): "Restaurante", ("amenity", "fast_food"): "Comida", ("amenity", "cafe"): "Café",
    ("amenity", "police"): "Policía", ("amenity", "marketplace"): "Mercado", ("amenity", "place_of_worship"): "Templo",
    ("amenity", "cinema"): "Cine", ("amenity", "bus_station"): "Central de autobuses", ("amenity", "townhall"): "Gobierno",
    ("amenity", "car_wash"): "Autolavado", ("amenity", "parking"): "Estacionamiento",
    ("shop", "mall"): "Plaza", ("shop", "supermarket"): "Supermercado", ("shop", "department_store"): "Tienda",
    ("shop", "convenience"): "Tienda", ("shop", "car_repair"): "Taller", ("shop", "tyres"): "Llantera",
    ("shop", "car_parts"): "Refaccionaria", ("shop", "hardware"): "Ferretería",
    ("tourism", "hotel"): "Hotel", ("tourism", "museum"): "Museo", ("tourism", "attraction"): "Lugar",
    ("leisure", "park"): "Parque", ("leisure", "stadium"): "Estadio", ("leisure", "sports_centre"): "Deportivo",
    ("aeroway", "aerodrome"): "Aeropuerto",
}


def overpass(query):
    data = urllib.parse.urlencode({"data": query}).encode()
    last = None
    for attempt in range(3):
        for url in SERVERS:
            try:
                req = urllib.request.Request(url, data=data, headers={"User-Agent": "sentra-launcher-tools/1.0"})
                with urllib.request.urlopen(req, timeout=600) as r:
                    return json.load(r)["elements"]
            except Exception as e:  # servidor saturado: probar el siguiente
                print(f"  {url.split('/')[2]} falló ({e}), probando otro...")
                last = e
        time.sleep(20)
    raise SystemExit(f"Overpass no respondió: {last}")


def speed_of(tags):
    ms = tags.get("maxspeed", "")
    try:
        v = int(ms.split()[0])
        if 5 <= v <= 130:
            return v
    except (ValueError, IndexError):
        pass
    return SPEED[tags["highway"]]


def usable(tags):
    if tags.get("highway") not in SPEED:
        return False
    if tags.get("area") == "yes":
        return False
    if tags.get("access") in ("private", "no") or tags.get("motor_vehicle") in ("private", "no") \
            or tags.get("motorcar") in ("private", "no"):
        return False
    if tags.get("service") in ("driveway", "parking_aisle", "drive-through", "emergency_access"):
        return False
    return True


def dist(a, b):
    la1, lo1 = a
    la2, lo2 = b
    x = math.radians(lo2 - lo1) * math.cos(math.radians((la1 + la2) / 2))
    y = math.radians(la2 - la1)
    return math.hypot(x, y) * 6371000.0


def main():
    print("Descargando calles...")
    roads = overpass(f'[out:json][timeout:600];way["highway"~"^({'|'.join(SPEED)})$"]({BBOX});(._;>;);out body qt;')
    print("Descargando colonias y lugares...")
    poi_q = "".join(f'nwr["{k}"="{v}"]["name"]({BBOX});' for (k, v) in POI_LABEL)
    places = overpass(f'[out:json][timeout:600];(node["place"~"^(suburb|neighbourhood|quarter|village|hamlet)$"]["name"]({BBOX});{poi_q});out center tags qt;')

    coords = {e["id"]: (e["lat"], e["lon"]) for e in roads if e["type"] == "node"}
    ways = [e for e in roads if e["type"] == "way" and usable(e.get("tags", {}))]

    strings, string_idx = [], {}

    def sid(s):
        if not s:
            return -1
        if s not in string_idx:
            string_idx[s] = len(strings)
            strings.append(s)
        return string_idx[s]

    node_idx, node_ll = {}, []

    def nid(osm):
        if osm not in node_idx:
            node_idx[osm] = len(node_ll)
            node_ll.append(coords[osm])
        return node_idx[osm]

    way_rec, edges = [], []  # edges: (from, to, way, meters)
    for w in ways:
        t = w["tags"]
        nodes = [n for n in w["nodes"] if n in coords]
        if len(nodes) < 2:
            continue
        ow = t.get("oneway", "")
        roundabout = t.get("junction") in ("roundabout", "circular")
        forward = ow in ("yes", "1", "true") or roundabout or (t["highway"] == "motorway" and ow != "no")
        if ow == "-1":
            nodes.reverse()
            forward = True
        flags = (1 if forward else 0) | (2 if roundabout else 0)
        wi = len(way_rec)
        way_rec.append((sid(t.get("name") or t.get("ref") or ""), CLASS[t["highway"]], speed_of(t), flags))
        for a, b in zip(nodes, nodes[1:]):
            ia, ib = nid(a), nid(b)
            d = dist(node_ll[ia], node_ll[ib])
            edges.append((ia, ib, wi, d))
            if not forward:
                edges.append((ib, ia, wi, d))

    n = len(node_ll)
    edges.sort(key=lambda e: e[0])
    offsets = [0] * (n + 1)
    for e in edges:
        offsets[e[0] + 1] += 1
    for i in range(n):
        offsets[i + 1] += offsets[i]

    place_rec = []
    for p in places:
        t = p.get("tags", {})
        if "lat" in p:
            la, lo = p["lat"], p["lon"]
        elif "center" in p:
            la, lo = p["center"]["lat"], p["center"]["lon"]
        else:
            continue
        if "place" in t:
            place_rec.append((sid(t["name"]), 0, sid("Colonia"), la, lo))
            continue
        label = next((POI_LABEL[(k, t[k])] for k in ("amenity", "shop", "tourism", "leisure", "aeroway")
                      if (k, t.get(k)) in POI_LABEL), "Lugar")
        place_rec.append((sid(t["name"]), 1, sid(label), la, lo))

    os.makedirs(os.path.dirname(OUT) or ".", exist_ok=True)
    with open(OUT, "wb") as f:
        f.write(b"SNAV")
        f.write(struct.pack(">i", 1))
        f.write(struct.pack(">i", len(strings)))
        for s in strings:
            b = s.encode("utf-8")
            f.write(struct.pack(">H", len(b)))
            f.write(b)
        f.write(struct.pack(">i", n))
        f.write(struct.pack(f">{n}i", *[round(la * 1e6) for la, _ in node_ll]))
        f.write(struct.pack(f">{n}i", *[round(lo * 1e6) for _, lo in node_ll]))
        f.write(struct.pack(">i", len(way_rec)))
        for name, cls, spd, flags in way_rec:
            f.write(struct.pack(">ibbb", name, cls, spd, flags))
        f.write(struct.pack(">i", len(edges)))
        f.write(struct.pack(f">{n + 1}i", *offsets))
        f.write(struct.pack(f">{len(edges)}i", *[e[1] for e in edges]))
        f.write(struct.pack(f">{len(edges)}i", *[e[2] for e in edges]))
        f.write(struct.pack(f">{len(edges)}f", *[e[3] for e in edges]))
        f.write(struct.pack(">i", len(place_rec)))
        for name, kind, cat, la, lo in place_rec:
            f.write(struct.pack(">ibiii", name, kind, cat, round(la * 1e6), round(lo * 1e6)))
    print(f"{n} nodos, {len(edges)} tramos, {len(way_rec)} calles, {len(place_rec)} lugares "
          f"-> {OUT} ({os.path.getsize(OUT) / 1e6:.1f} MB)")


if __name__ == "__main__":
    main()
