"""Regenerates assets/splash.png, the startup screen (560x400) shown while SRT Streamer opens.

The Windows exe's bootloader shows it the moment the exe starts (while it unpacks), and the app
then draws its progress checklist over the lower part. Needs Pillow:
    python packaging/make_splash.py
"""
import os

from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "..", "assets")
W, H = 560, 400
BG, PANEL, BORDER = (13, 15, 19), (20, 23, 30), (39, 45, 58)
TEXT, MUTED, ACCENT = (232, 234, 240), (139, 147, 167), (59, 130, 246)


def font(names, size):
    for n in names:
        for d in ("C:/Windows/Fonts", "/usr/share/fonts/truetype/dejavu", "/usr/share/fonts/TTF",
                  "/System/Library/Fonts/Supplemental"):
            p = os.path.join(d, n)
            if os.path.exists(p):
                return ImageFont.truetype(p, size)
    return ImageFont.load_default()


def main():
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, W - 1, H - 1], outline=BORDER)
    d.rectangle([1, 1, W - 2, 4], fill=ACCENT)                       # accent strip
    icon = Image.open(os.path.join(ASSETS, "icon.png")).convert("RGBA").resize((88, 88), Image.LANCZOS)
    img.paste(icon, (40, 46), icon)
    bold = font(["segoeuib.ttf", "DejaVuSans-Bold.ttf", "Arial Bold.ttf"], 32)
    reg = font(["segoeui.ttf", "DejaVuSans.ttf", "Arial.ttf"], 14)
    small = font(["segoeui.ttf", "DejaVuSans.ttf", "Arial.ttf"], 12)
    d.text((148, 56), "SRT Streamer", font=bold, fill=TEXT)
    d.text((150, 102), "Screen capture to SRT, powered by FFmpeg", font=reg, fill=MUTED)
    d.line([40, 170, W - 40, 170], fill=BORDER, width=1)
    # Lower area: what the exe shows while it unpacks (the app later draws its progress over this).
    d.rounded_rectangle([40, 196, W - 40, H - 40], radius=10, fill=PANEL, outline=BORDER)
    d.text((64, 222), "Opening SRT Streamer…", font=reg, fill=TEXT)
    d.text((64, 248), "Unpacking the app. This takes a few seconds.", font=small, fill=MUTED)
    d.rounded_rectangle([64, 300, W - 64, 306], radius=3, fill=BORDER)
    d.rounded_rectangle([64, 300, 64 + (W - 128) // 5, 306], radius=3, fill=ACCENT)
    img.save(os.path.join(ASSETS, "splash.png"), optimize=True)
    print("wrote", os.path.join(ASSETS, "splash.png"))


if __name__ == "__main__":
    main()
