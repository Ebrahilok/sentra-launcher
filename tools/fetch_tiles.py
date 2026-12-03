"""Download Esri Canvas tiles (light + dark, base + street labels) covering Culiacán for offline use in the launcher.
Usage: py -I fetch_tiles.py <output_dir>
"""
import math
import os
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

OUT = sys.argv[1]
# Culiacán urban area + surroundings
LAT_MIN, LAT_MAX = 24.70, 24.88
LON_MIN, LON_MAX = -107.50, -107.30
ZOOMS = range(11, 16)
STYLES = ["World_Light_Gray_Base", "World_Light_Gray_Reference",
          "World_Dark_Gray_Base", "World_Dark_Gray_Reference"]


def tile_xy(lat, lon, z):
    n = 1 << z
    x = int((lon + 180) / 360 * n)
    r = math.radians(lat)
    y = int((1 - math.log(math.tan(r) + 1 / math.cos(r)) / math.pi) / 2 * n)
    return x, y


jobs = []
for z in ZOOMS:
    x0, y0 = tile_xy(LAT_MAX, LON_MIN, z)
    x1, y1 = tile_xy(LAT_MIN, LON_MAX, z)
    for s in STYLES:
        for x in range(x0 - 1, x1 + 2):
            for y in range(y0 - 1, y1 + 2):
                jobs.append((s, z, x, y))

os.makedirs(OUT, exist_ok=True)


def fetch(job):
    s, z, x, y = job
    path = os.path.join(OUT, f"{s}_{z}_{x}_{y}.img")
    if os.path.exists(path) and os.path.getsize(path) > 0:
        return 0
    req = urllib.request.Request(
        f"https://services.arcgisonline.com/ArcGIS/rest/services/Canvas/{s}/MapServer/tile/{z}/{y}/{x}",
                                 headers={"User-Agent": "SentraLauncher/1.0"})
    for _ in range(3):
        try:
            data = urllib.request.urlopen(req, timeout=30).read()
            with open(path, "wb") as f:
                f.write(data)
            return len(data)
        except Exception:
            pass
    return -1


print(f"{len(jobs)} tiles")
with ThreadPoolExecutor(4) as ex:
    res = list(ex.map(fetch, jobs))
print(f"done: {sum(1 for r in res if r >= 0)} ok, {sum(1 for r in res if r < 0)} failed, "
      f"{sum(r for r in res if r > 0) / 1e6:.1f} MB downloaded")
