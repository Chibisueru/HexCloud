import base64, glob, os, html
info = {
 "01-hex-window": ("Hex window", "A white cloud with a hexagon cut through it, on a blue-to-violet tile."),
 "02-honeycomb": ("Honeycomb", "The cloud built from honeycomb cells in blues and cyans, on near-black."),
 "03-hex-tile": ("Hex tile", "The whole icon is a rounded hexagon, teal to blue, with a white cloud."),
 "04-cube": ("Storage cube", "An isometric box, a hexagon seen as a cube, with the cloud on its lid."),
 "05-ring": ("Golden ring", "A gold hexagon outline with the cloud stepping out of it, on deep indigo."),
 "06-music": ("Cloud + music", "Drive and music together: a cloud with a note, on a sunset tile."),
 "07-trio": ("Hex trio", "Three hexagons stacked into a cloud shape. Flat and light."),
 "08-neon": ("Neon", "Glowing cyan-to-pink outlines of a hexagon and a cloud, on black."),
 "09-folder": ("Cloud folder", "A file folder with a hexagon-marked cloud on its front."),
 "10-gem": ("Hex gem", "A faceted blue hexagon like a cut gem, with a raised white cloud."),
}
cards = []
for f in sorted(glob.glob("??-*.svg")):
    k = f[:-4]; n = k[:2]; name, desc = info[k]
    uri = "data:image/svg+xml;base64," + base64.b64encode(open(f, "rb").read()).decode()
    cards.append(f'''<article class="card" id="icon-{n}">
  <div class="stage"><img class="big" src="{uri}" alt="{html.escape(name)} icon"></div>
  <div class="sizes" aria-label="Small sizes">
    <span class="chip light"><img src="{uri}" width="48" height="48" alt=""><img src="{uri}" width="24" height="24" alt=""><img src="{uri}" width="16" height="16" alt=""></span>
    <span class="chip dark"><img src="{uri}" width="48" height="48" alt=""><img src="{uri}" width="24" height="24" alt=""><img src="{uri}" width="16" height="16" alt=""></span>
  </div>
  <h2><span class="num">{n}</span>{html.escape(name)}</h2>
  <p>{html.escape(desc)}</p>
</article>''')
page = f'''<title>HexCloud Icon Picks</title>
<meta name="claude:viewport-fit-sides" content="cover">
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Space+Grotesk:wght@500;700&family=Inter:wght@400;500&display=swap">
<style>
/* Layout: a contact sheet. Each concept on its own card: large, then real dock/panel/tab sizes on light and dark. */
:root {{
  --bg: #F3F5FA; --card: #FFFFFF; --fg: #141A2B; --muted: #5A6480; --line: #DDE2EE; --accent: #2F6BE0;
  --chip-light: #E9EDF5; --chip-dark: #171C2A;
  --display: "Space Grotesk", system-ui, sans-serif; --body: "Inter", system-ui, sans-serif;
}}
@media (prefers-color-scheme: dark) {{ :root:not([data-theme="light"]) {{
  --bg: #0E121C; --card: #161B28; --fg: #E8ECF6; --muted: #98A2BE; --line: #262D3F; --accent: #7AA5FF; color-scheme: dark }} }}
:root[data-theme="dark"] {{ --bg: #0E121C; --card: #161B28; --fg: #E8ECF6; --muted: #98A2BE; --line: #262D3F; --accent: #7AA5FF; color-scheme: dark }}
body {{ background: var(--bg); color: var(--fg); font-family: var(--body); line-height: 1.5;
  padding-left: max(16px, env(safe-area-inset-left, 0px)); padding-right: max(16px, env(safe-area-inset-right, 0px)); padding-block: 40px 56px; }}
main {{ max-width: 1240px; margin: 0 auto; display: grid; gap: 28px; }}
header h1 {{ font-family: var(--display); font-size: clamp(1.8rem, 3.5vw, 2.6rem); margin: 0; text-wrap: balance; letter-spacing: -0.01em; }}
header p {{ margin: 6px 0 0; color: var(--muted); max-width: 62ch; }}
.grid {{ display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 18px; }}
.card {{ background: var(--card); border: 1px solid var(--line); border-radius: 18px; padding: 16px; display: grid; gap: 10px; align-content: start; min-width: 0; }}
.stage {{ display: grid; place-items: center; padding: 8px 0 4px; }}
.big {{ width: 100%; max-width: 168px; aspect-ratio: 1; filter: drop-shadow(0 6px 14px rgb(20 26 43 / .14)); }}
.sizes {{ display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }}
.chip {{ display: flex; align-items: center; justify-content: center; gap: 8px; padding: 8px 6px; border-radius: 10px; }}
.chip.light {{ background: var(--chip-light); }}
.chip.dark {{ background: var(--chip-dark); }}
h2 {{ font-family: var(--display); font-weight: 700; font-size: 1.1rem; margin: 4px 0 0; display: flex; align-items: baseline; gap: 8px; }}
.num {{ font-size: .8rem; color: var(--accent); letter-spacing: .06em; font-variant-numeric: tabular-nums; }}
.card p {{ margin: 0; color: var(--muted); font-size: .9rem; }}
footer {{ color: var(--muted); font-size: .9rem; }}
</style>
<main>
<header>
  <h1>HexCloud icon picks</h1>
  <p>Ten directions for the app icon. Each card shows the icon large, then at 48, 24 and 16&nbsp;px on a light and a dark panel, the sizes it will really appear at in docks, menus and taskbars.</p>
</header>
<section class="grid">
{chr(10).join(cards)}
</section>
<footer>Tell Claude the number you like, or mix parts (for example the colors of one with the shape of another).</footer>
</main>
'''
open("index.html", "w").write(page)
print(os.path.getsize("picks.html"))
