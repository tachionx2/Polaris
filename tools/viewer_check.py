"""Apre la pagina pubblica del visualizzatore come un telefono Android e verifica che mostri la posizione."""
import sys, time
from playwright.sync_api import sync_playwright

url, out = sys.argv[1], sys.argv[2]
with sync_playwright() as p:
    b = p.chromium.launch()
    pg = b.new_page(viewport={"width": 412, "height": 860}, device_scale_factor=2, locale="it-IT",
                    user_agent="Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
    logs = []
    pg.on("console", lambda m: logs.append(m.text))
    pg.goto(url)
    for _ in range(40):
        name = pg.inner_text("#name")
        if name and "attesa" not in name.lower() and "…" not in name: break
        time.sleep(1)
    time.sleep(4)
    print("NOME:", pg.inner_text("#name"))
    print("STATO:", pg.inner_text("#status"))
    print("BANNER:", pg.inner_text("#get"))
    print("CONSOLE:", logs[-5:])
    pg.screenshot(path=out)
    b.close()
