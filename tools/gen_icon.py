"""Erzeugt das App-Icon («Karte») als adaptive Android-Vektoren und als SVG für den Store.
Aufruf: python3 tools/gen_icon.py
Raster 108x108 (adaptive icon); Inhalt bleibt in der sicheren Zone (Kreis r=33 um 54,54)."""
import os

STOPS = [(0.0, '#FF7E57C2'), (0.55, '#FFFF7043'), (1.0, '#FFFFCA28')]

def rrect(x, y, w, h, r):
    """Abgerundetes Rechteck als Pfad (für Vektoren ohne <rect>)."""
    return (f'M{x+r},{y} H{x+w-r} A{r},{r} 0 0 1 {x+w},{y+r} V{y+h-r} A{r},{r} 0 0 1 {x+w-r},{y+h} '
            f'H{x+r} A{r},{r} 0 0 1 {x},{y+h-r} V{y+r} A{r},{r} 0 0 1 {x+r},{y} Z')

CARD = rrect(25, 36, 58, 36, 9)
COVER = rrect(30, 41, 20, 20, 5)
PLAY = 'M60,45 L72,52 L60,59 Z'
TRACK = rrect(30, 65, 48, 2.6, 1.3)
DONE = rrect(30, 65, 27, 2.6, 1.3)
# Fläche der Karte mit ausgesparten Teilen: für das einfarbige Icon (evenOdd)
MONO = ' '.join([CARD, COVER, PLAY, TRACK])

# (Pfad, Farbe) des Vordergrunds
FG = [(CARD, '#FFFFFFFF'), (COVER, '#FFFF7043'), (PLAY, '#FF2B2B2B'), (TRACK, '#FFE0E0E0'), (DONE, '#FF7E57C2')]

HEAD = '''<?xml version="1.0" encoding="utf-8"?>
<!-- Erzeugt von tools/gen_icon.py, nicht von Hand ändern. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"{extra}
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
'''

def background():
    items = '\n'.join(f'                    <item android:offset="{o}" android:color="{c}"/>' for o, c in STOPS)
    return HEAD.format(extra='\n    xmlns:aapt="http://schemas.android.com/aapt"') + f'''    <path android:pathData="M0,0 H108 V108 H0 Z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:type="linear"
                android:startX="0" android:startY="0"
                android:endX="108" android:endY="108">
{items}
            </gradient>
        </aapt:attr>
    </path>
</vector>
'''

def foreground():
    paths = '\n'.join(f'    <path android:fillColor="{c}" android:pathData="{p}"/>' for p, c in FG)
    return HEAD.format(extra='') + paths + '\n</vector>\n'

def monochrome():
    return HEAD.format(extra='') + f'''    <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{MONO}"/>
    <path android:fillColor="#FFFFFFFF" android:pathData="{DONE}"/>
</vector>
'''

def svg(size=512, radius=None):
    """Store-Icon: volle Fläche, optional mit abgerundeten Ecken (radius in 108er-Einheiten)."""
    stops = ''.join(f'<stop offset="{o}" stop-color="#{c[3:]}"/>' for o, c in STOPS)
    # Ausschnitt wie im Launcher: die äusseren 18 Einheiten je Seite sind Reserve fürs Maskieren
    clip = f'<clipPath id="m"><rect x="18" y="18" width="72" height="72" rx="{radius}"/></clipPath>' if radius else ''
    g = ' clip-path="url(#m)"' if radius else ''
    paths = ''.join(f'<path fill="#{c[3:]}" d="{p}"/>' for p, c in FG)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72" width="{size}" height="{size}">'
            f'<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1">{stops}</linearGradient>{clip}</defs>'
            f'<g{g}><rect width="108" height="108" fill="url(#g)"/>{paths}</g></svg>')

root = os.path.join(os.path.dirname(__file__), '..')
res = os.path.join(root, 'app/src/main/res/drawable')
for name, xml in [('ic_launcher_background.xml', background()), ('ic_launcher_foreground.xml', foreground()),
                  ('ic_launcher_monochrome.xml', monochrome())]:
    open(os.path.join(res, name), 'w').write(xml)
open(os.path.join(root, 'docs/img/icon.svg'), 'w').write(svg(radius=16))
print('ok')
