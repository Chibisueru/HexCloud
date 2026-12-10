import math, os
OUT = os.path.dirname(os.path.abspath(__file__))
CLOUD = '''<g id="cloud"><circle cx="-60" cy="20" r="50"/><circle cx="10" cy="-15" r="70"/><circle cx="75" cy="25" r="45"/><rect x="-60" y="20" width="135" height="50"/></g>'''
def hexpts(cx, cy, r, flat=False, rot=0):
    a0 = 0 if flat else -90
    return " ".join(f"{cx+r*math.cos(math.radians(a0+rot+60*i)):.1f},{cy+r*math.sin(math.radians(a0+rot+60*i)):.1f}" for i in range(6))
def hexv(cx, cy, r, flat=False):
    a0 = 0 if flat else -90
    return [(cx+r*math.cos(math.radians(a0+60*i)), cy+r*math.sin(math.radians(a0+60*i))) for i in range(6)]
def cloud(x, y, s, fill, extra=""):
    # cloud body is centered at (5,-7.5) in its own units
    return f'<use href="#cloud" transform="translate({x},{y}) scale({s}) translate(-5,7.5)" fill="{fill}" {extra}/>'
SQ = '<rect x="24" y="24" width="464" height="464" rx="112"/>'
def svg(body, defs=""):
    return f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="512" height="512" viewBox="0 0 512 512"><defs>{CLOUD}{defs}</defs>{body}</svg>'
icons = {}

# 1 Hex Cloud: gradient squircle, white cloud with a hexagon window
icons["01-hex-window"] = svg(
 f'<rect x="24" y="24" width="464" height="464" rx="112" fill="url(#g1)"/>'
 f'<g mask="url(#m1)">{cloud(256,262,1.45,"#fff")}</g>',
 '<linearGradient id="g1" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3B82F6"/><stop offset="1" stop-color="#7C3AED"/></linearGradient>'
 f'<mask id="m1"><rect width="512" height="512" fill="#fff"/><polygon points="{hexpts(256,290,52)}" fill="#000" stroke="#000" stroke-width="14" stroke-linejoin="round"/></mask>')

# 2 Honeycomb cloud on dark
cells = []
r = 34; w = r*math.sqrt(3)
import random
random.seed(4)
cols = ["#38BDF8","#0EA5E9","#3B82F6","#60A5FA","#22D3EE","#2563EB"]
for row in range(-4, 5):
    for col in range(-5, 6):
        cx = 256 + col*w + (w/2 if row%2 else 0); cy = 256 + row*r*1.5
        dx, dy = cx-256, cy-262
        # inside cloud test (cloud scaled 1.45 around center)
        s = 1.45; ux, uy = dx/s+5, dy/s-7.5
        inside = ((ux+60)**2+(uy-20)**2<50**2) or ((ux-10)**2+(uy+15)**2<70**2) or ((ux-75)**2+(uy-25)**2<45**2) or (-60<=ux<=75 and 20<=uy<=70)
        if inside:
            cells.append(f'<polygon points="{hexpts(cx,cy,r-4)}" fill="{random.choice(cols)}" stroke="#0B1220" stroke-width="0" stroke-linejoin="round"/>')
icons["02-honeycomb"] = svg(f'<rect x="24" y="24" width="464" height="464" rx="112" fill="#0B1220"/>' + "".join(cells))

# 3 Rounded hexagon tile with white cloud
icons["03-hex-tile"] = svg(
 f'<polygon points="{hexpts(256,256,212)}" fill="url(#g3)" stroke="url(#g3)" stroke-width="48" stroke-linejoin="round"/>'
 + cloud(256,262,1.35,"#fff"),
 '<linearGradient id="g3" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#2DD4BF"/><stop offset="1" stop-color="#2563EB"/></linearGradient>')

# 4 Isometric cube (storage box) with cloud on top face
c=(256,270); R=190
v = hexv(c[0], c[1], R)  # pointy top: v0 top, v1 upper right, v2 lower right, v3 bottom, v4 lower left, v5 upper left
top = [v[5], v[0], v[1], c]; left = [v[5], c, v[3], v[4]]; right = [c, v[1], v[2], v[3]]
P = lambda pts: " ".join(f"{x:.1f},{y:.1f}" for x,y in pts)
icons["04-cube"] = svg(
 f'<rect x="24" y="24" width="464" height="464" rx="112" fill="#EEF2FF"/>'
 f'<g stroke-linejoin="round" stroke-width="16"><polygon points="{P(left)}" fill="#3730A3" stroke="#3730A3"/><polygon points="{P(right)}" fill="#4F46E5" stroke="#4F46E5"/><polygon points="{P(top)}" fill="#818CF8" stroke="#818CF8"/></g>'
 f'<g transform="translate({c[0]},{c[1]-R/2}) matrix(0.866,0.5,-0.866,0.5,0,0) scale(0.62)">{cloud(0,0,1,"#fff")}</g>')

# 5 Hex ring with cloud breaking out, deep indigo
icons["05-ring"] = svg(
 f'<rect x="24" y="24" width="464" height="464" rx="112" fill="url(#g5)"/>'
 f'<polygon points="{hexpts(230,226,128,flat=True)}" fill="none" stroke="#FDE68A" stroke-width="34" stroke-linejoin="round"/>'
 + cloud(290,318,1.22,"#1E1B4B") + cloud(290,312,1.05,"#fff"),
 '<linearGradient id="g5" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#312E81"/><stop offset="1" stop-color="#1E1B4B"/></linearGradient>')

# 6 Sunset hexagon, cloud with music note (drive + music)
note = '<g fill="#F43F5E"><rect x="262" y="214" width="16" height="92" rx="6"/><ellipse cx="250" cy="306" rx="26" ry="20" transform="rotate(-20 250 306)"/><path d="M270 214 q40 10 44 46 q-14 -22 -44 -20z"/></g>'
icons["06-music"] = svg(
 f'<rect x="24" y="24" width="464" height="464" rx="112" fill="url(#g6)"/>'
 f'<polygon points="{hexpts(256,256,170)}" fill="#fff" fill-opacity="0.18" stroke="#fff" stroke-opacity="0.18" stroke-width="40" stroke-linejoin="round"/>'
 + cloud(256,262,1.3,"#fff") + note,
 '<linearGradient id="g6" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#FB923C"/><stop offset="1" stop-color="#E11D48"/></linearGradient>')

# 7 Three translucent hexagons (light, minimal)
icons["07-trio"] = svg(
 f'<rect x="24" y="24" width="464" height="464" rx="112" fill="#fff"/>'
 f'<g stroke-linejoin="round">'
 f'<polygon points="{hexpts(256,196,100)}" fill="#3B82F6" stroke="#3B82F6" stroke-width="26"/>'
 f'<polygon points="{hexpts(178,298,84)}" fill="#38BDF8" stroke="#fff" stroke-width="48"/><polygon points="{hexpts(178,298,84)}" fill="#38BDF8" stroke="#38BDF8" stroke-width="22"/>'
 f'<polygon points="{hexpts(334,298,84)}" fill="#8B5CF6" stroke="#fff" stroke-width="48"/><polygon points="{hexpts(334,298,84)}" fill="#8B5CF6" stroke="#8B5CF6" stroke-width="22"/></g>')

# 8 Neon: dark, glowing hexagon outline and cloud outline
icons["08-neon"] = svg(
 f'<rect x="24" y="24" width="464" height="464" rx="112" fill="#070B18"/>'
 f'<g filter="url(#glow)"><polygon points="{hexpts(256,256,168)}" fill="none" stroke="url(#g8)" stroke-width="20" stroke-linejoin="round"/>'
 f'<use href="#cloud" transform="translate(256,266) scale(1.0) translate(-5,7.5)" fill="none" stroke="url(#g8)" stroke-width="18"/></g>'
 f'<g mask="url(#m8)"><use href="#cloud" transform="translate(256,266) scale(1.0) translate(-5,7.5)" fill="#070B18"/></g>',
 '<linearGradient id="g8" x1="0" y1="0" x2="1" y2="1" gradientUnits="objectBoundingBox"><stop offset="0" stop-color="#22D3EE"/><stop offset="1" stop-color="#E879F9"/></linearGradient>'
 '<filter id="glow" x="-30%" y="-30%" width="160%" height="160%"><feGaussianBlur stdDeviation="10" result="b"/><feMerge><feMergeNode in="b"/><feMergeNode in="SourceGraphic"/></feMerge></filter>'
 '<mask id="m8"><use href="#cloud" transform="translate(256,266) scale(0.93) translate(-5,7.5)" fill="#fff"/></mask>')

# 9 Folder with a hexagon badge and cloud
icons["09-folder"] = svg(
 f'<rect x="24" y="24" width="464" height="464" rx="112" fill="#FFF7E6"/>'
 '<path d="M84 150 q0-26 26-26 h96 q14 0 24 10 l26 26 h146 q26 0 26 26 v20 H84z" fill="#D97706"/>'
 '<rect x="84" y="176" width="344" height="230" rx="28" fill="#F59E0B"/>'
 + cloud(256,296,1.0,"#FFFBEB") +
 f'<polygon points="{hexpts(256,306,30)}" fill="#F59E0B" stroke="#F59E0B" stroke-width="8" stroke-linejoin="round"/>')

# 10 Gem: hexagon split into six shaded triangles, white cloud
vv = hexv(256,256,206)
tris = []
shades = ["#60A5FA","#3B82F6","#2563EB","#1D4ED8","#3B82F6","#93C5FD"]
for i in range(6):
    a, b = vv[i], vv[(i+1)%6]
    tris.append(f'<polygon points="{P([a,b,(256,256)])}" fill="{shades[i]}" stroke="{shades[i]}" stroke-width="2" stroke-linejoin="round"/>')
icons["10-gem"] = svg(
 f'<g clip-path="url(#c10)">{"".join(tris)}</g>' + cloud(256,264,1.3,"#fff", 'filter="url(#sh)"'),
 f'<clipPath id="c10"><polygon points="{hexpts(256,256,206)}" stroke-linejoin="round"/></clipPath>'
 '<filter id="sh" x="-20%" y="-20%" width="140%" height="160%"><feDropShadow dx="0" dy="8" stdDeviation="10" flood-color="#1E3A8A" flood-opacity=".45"/></filter>')

for name, s in icons.items():
    open(os.path.join(OUT, name + ".svg"), "w").write(s)
print(len(icons))
