"""
Writes iosApp/iosApp/Fonts/android-text-metrics.bin: the glyph advances Android's text stack produces, so
the iOS build can lay text out identically.

Android (Skia's FreeType scaler without subpixel text, then Minikin/HarfBuzz) measures each glyph at the
text size rounded down to a whole pixel, with FreeType's light hinting rounding every advance to a whole
pixel, and adds GPOS kerning inside words only (Minikin lays text out word by word, split at spaces).
The table keeps the kerning next to spaces as well, which SkParagraph applies on iOS and has to be undone.
CoreText on iOS uses the unhinted advance at the exact size, so text came out 1-3% wider.

Needs freetype-py, uharfbuzz and fontTools. Run from the repository root.

Format (little endian): "AMET", u16 variants; per variant: u8 name length, name, u16 units per em,
u16 chars, chars x (u16 code point, f32 advance in font units), u32 deltas, deltas x (u16 char index,
u8 ppem, i8 hinted advance minus round(units * ppem / upm)), u32 kerning pairs, pairs x (u16 first,
u16 second, f32 kerning in font units).
"""
import struct
import freetype
import uharfbuzz as hb
from fontTools.ttLib import TTFont

MICHROMA = 'shared/src/commonMain/composeResources/font/michroma.ttf'
ROBOTO = 'iosApp/iosApp/Fonts/Roboto-Regular.ttf'
MONO = 'iosApp/iosApp/Fonts/DroidSansMono.ttf'
VARIANTS = [('michroma', MICHROMA, None), ('mono', MONO, None)] + [(f'roboto{w}', ROBOTO, w) for w in range(100, 1000, 100)]
# Latin-1 and common punctuation. Kerning between other characters is computed on the device
# (AndroidMetrics.kt): across Latin Extended, Greek and Cyrillic Roboto has ~100k pairs per weight.
CHARS = [c for c in list(range(0x20, 0x7f)) + [c for c in range(0xa0, 0x100) if c != 0xad] + list(range(0x2010, 0x2027)) + [0x2030, 0x2039, 0x203a, 0x20ac, 0x2122]]
MAX_PPEM = 255


def variant(name, path, weight):
    font_file = TTFont(path)
    cmap = font_file.getBestCmap()
    chars = [c for c in CHARS if c in cmap]
    face = hb.Face(open(path, 'rb').read())
    upm = face.upem
    font = hb.Font(face)
    if weight: font.set_variations({'wght': weight})
    font.scale = (upm * 64, upm * 64)

    def shape(text, features):
        buf = hb.Buffer(); buf.add_str(text); buf.guess_segment_properties()
        hb.shape(font, buf, features)
        return [p.x_advance / 64 for p in buf.glyph_positions]

    # Characters the shaper decomposes (digraphs such as U+01C4) or treats as marks (zero advance) have no
    # advance of their own; the font measures them.
    chars = [c for c in chars if len(a := shape(chr(c), {'kern': False})) == 1 and a[0] > 0]

    units = [struct.unpack('<f', struct.pack('<f', shape(chr(c), {'kern': False})[0]))[0] for c in chars]
    ft = freetype.Face(path)
    if weight:
        ft.set_var_design_coords([weight if a.axisTag == 'wght' else a.defaultValue for a in font_file['fvar'].axes])
    deltas = []
    for ppem in range(1, MAX_PPEM + 1):
        ft.set_char_size(ppem * 64)
        for i, c in enumerate(chars):
            ft.load_char(chr(c), freetype.FT_LOAD_TARGET_LIGHT)
            hinted = ft.glyph.advance.x / 64
            d = int(hinted - int(units[i] * ppem / upm + .5))
            if d:
                assert -128 <= d <= 127, (name, hex(chars[i]), ppem, hinted, units[i])
                deltas.append((i, ppem, d))
    kerns = []
    # Pairs with spaces too: Android never applies them, but HarfBuzz under CoreText does.
    for a in range(len(chars)):
        for b in range(len(chars)):
            pair = chr(chars[a]) + chr(chars[b])
            k = sum(shape(pair, {})) - sum(shape(pair, {'kern': False}))
            if abs(k) > 1e-6: kerns.append((a, b, k))
    print(name, len(chars), 'chars', len(deltas), 'deltas', len(kerns), 'kerning pairs')
    out = struct.pack('<B', len(name)) + name.encode() + struct.pack('<HH', upm, len(chars))
    out += b''.join(struct.pack('<Hf', c, u) for c, u in zip(chars, units))
    out += struct.pack('<I', len(deltas)) + b''.join(struct.pack('<HBb', *d) for d in deltas)
    out += struct.pack('<I', len(kerns)) + b''.join(struct.pack('<HHf', *k) for k in kerns)
    return out


data = b'AMET' + struct.pack('<H', len(VARIANTS)) + b''.join(variant(*v) for v in VARIANTS)
open('iosApp/iosApp/Fonts/android-text-metrics.bin', 'wb').write(data)
print(len(data), 'bytes')
