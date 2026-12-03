"""Builds the car image for the launcher background.

Usage: py tools/make_car.py <photo.jpg> <out.png> <PLATE> <STATE>

1. Cuts the car out of the photo (rembg).
2. Darkens the paint toward dark gray, keeping lights, chrome and black parts.
3. Paints a Sinaloa-style plate over the front plate holder.
4. Crops to the car and saves a transparent PNG.

The photo is "2013 Nissan Sentra SR front left.jpg" by Mr.choppers, CC BY-SA 3.0 (Wikimedia Commons);
the result is a derivative work under the same license.
"""
import sys

from PIL import Image, ImageDraw, ImageEnhance, ImageFilter, ImageFont
from rembg import remove

src, out, plate, state = sys.argv[1:5]
img = Image.open(src).convert("RGB")
W, H = img.size
s = W / 1920.0  # coordinates below were measured on the 1920 px wide photo

cut = remove(img)  # RGBA
r, g, b, a = cut.split()

# ── darken toward dark gray: low-saturation mid/high tones are paint, everything else stays ──
# whole car darkened evenly (a per-pixel paint mask turns blotchy on JPEG noise);
# only strongly coloured pixels (tail lights, orange indicators) keep their original colour
hsv = img.convert("HSV")
_, sat, _ = hsv.split()
lights = Image.eval(sat, lambda v: 255 if v > 110 else 0).filter(ImageFilter.GaussianBlur(2))
gray = ImageEnhance.Color(img).enhance(0.55)
dark = ImageEnhance.Brightness(gray).enhance(0.5)
dark = ImageEnhance.Contrast(dark).enhance(1.25)
car = Image.composite(img, dark, lights)

# ── plate (front holder at ~x155-265, y615-700) ──
d = ImageDraw.Draw(car)
x0, y0, x1, y1 = [int(v * s) for v in (153, 614, 268, 702)]
d.rounded_rectangle((x0, y0, x1, y1), radius=int(5 * s), fill=(244, 244, 240), outline=(40, 40, 40), width=max(1, int(2 * s)))
d.rectangle((x0 + 3, y0 + 3, x1 - 3, y0 + int(17 * s)), fill=(150, 30, 40))


def font(size, bold=True):
    for f in (("arialbd.ttf" if bold else "arial.ttf"), "DejaVuSans-Bold.ttf"):
        try:
            return ImageFont.truetype(f, size)
        except OSError:
            pass
    return ImageFont.load_default()


def centered(text, y, f, fill):
    w = d.textlength(text, font=f)
    d.text(((x0 + x1 - w) / 2, y), text, font=f, fill=fill)


centered(state, y0 + int(3 * s), font(int(12 * s)), (255, 255, 255))
pf = font(int(30 * s))
while d.textlength(plate, font=pf) > (x1 - x0) - 10 and pf.size > 8:
    pf = font(pf.size - 1)
centered(plate, y0 + int(28 * s), pf, (20, 20, 25))
centered("MÉXICO", y1 - int(17 * s), font(int(11 * s)), (60, 60, 70))

result = car.convert("RGBA")
result.putalpha(a)
result = result.crop(a.getbbox())
result.thumbnail((900, 900), Image.LANCZOS)
result.save(out, optimize=True)
print("saved", out, result.size)
