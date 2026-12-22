"""Styrer appen med adb, som en bruker, og kontrollerer resultatet på serveren."""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

os.makedirs("shots", exist_ok=True)
PKG = "no.kilemann.kilevnc"
fails = []

def adb(*a, raw=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout if raw else r.stdout.decode(errors="replace")

def shot(n):
    open(f"shots/{n}.png", "wb").write(adb("exec-out", "screencap", "-p", raw=True))

def nodes():
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        try:
            return list(ET.fromstring(adb("shell", "cat", "/sdcard/u.xml")).iter("node"))
        except ET.ParseError:
            time.sleep(1)
    return []

def find(label, wait=15):
    end = time.time() + wait
    while True:
        for n in nodes():
            if label in (n.get("text"), n.get("content-desc")):
                x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
                return (x0 + x1) // 2, (y0 + y1) // 2
        if time.time() > end:
            return None

def tap(label, index=None):
    p = find(label)
    if not p:
        shot("mangler"); check(f"finner «{label}»", False); finish()
    adb("shell", "input", "tap", *map(str, p)); time.sleep(0.7)

def check(what, ok, extra=""):
    line = f"{'OK   ' if ok else 'FEIL '} {what} {extra}"
    print(line, flush=True)
    with open("shots/resultat.txt", "a") as f: f.write(line + "\n")
    if not ok: fails.append(what)

def finish():
    log = adb("logcat", "-d", "-b", "crash")
    check("ingen krasj", PKG not in log, log[-3000:] if PKG in log else "")
    sys.exit(1 if fails else 0)

def add(name, host, port, password, first):
    tap("Legg til enhet")
    for label, value in (("Navn", name), ("IP-adresse eller maskinnavn", host), ("Passord", password)):
        tap(label); adb("shell", "input", "text", value); time.sleep(0.5)
    tap("Port")
    time.sleep(0.5)
    for k in ["KEYCODE_DEL"] * 5 + ["KEYCODE_FORWARD_DEL"] * 5: adb("shell", "input", "keyevent", k)
    adb("shell", "input", "text", str(port)); time.sleep(0.5)
    adb("shell", "input", "keyevent", "KEYCODE_BACK") if "mInputShown=true" in adb("shell", "dumpsys", "input_method") else None
    time.sleep(1); shot(f"rediger-{name}"); tap("Lagre")

def x(cmd, d=71):
    return subprocess.run(cmd, shell=True, capture_output=True, env={**os.environ, "DISPLAY": f":{d}"}).stdout.decode()

def crash(t, e, tb):
    import traceback
    check("testskriptet", False, "".join(traceback.format_exception(t, e, tb))); shot("avbrutt"); finish()
sys.excepthook = crash

def tap_any(*labels):
    for _ in range(8):
        for l in labels:
            if find(l, 0): return tap(l)
    tap(labels[0])
def version(): return (re.findall(r"versionName=(\S+)", adb("shell", "dumpsys", "package", PKG)) or ["?"])[0]

# Oppdatering: en gammel utgave skal kunne oppdatere seg selv til nyeste release
if os.path.exists("gammel.apk"):
    adb("install", "-r", "gammel.apk"); old = version()
    adb("shell", "appops", "set", PKG, "REQUEST_INSTALL_PACKAGES", "allow")
    adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity"); time.sleep(8)
    tap("Om appen"); time.sleep(1)
    if find("Se etter oppdatering", 1): tap("Se etter oppdatering")
    check("finner ny versjon", find("Oppdater", 20) is not None); shot("0-oppdatering"); tap("Oppdater")
    for _ in range(40):
        time.sleep(2)
        if version() != old: break
        for l in ("Update", "UPDATE", "Install"):
            if find(l, 0): shot("0b-bekreft"); tap(l); break
    check("appen oppdaterer seg selv", version() == os.environ.get("NYESTE", "") != old, f"{old} -> {version()}, nyeste er {os.environ.get('NYESTE')}")
    adb("uninstall", PKG)
adb("install", "-r", "KileVNC.apk")
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
adb("logcat", "-c")
adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity"); time.sleep(5); shot("1-start")
add("MiniPC", "10.0.2.2", 5971, "hemmelig", True)
add("Pi", "10.0.2.2", 5972, "hemmelig", False)
check("enheter i listen", bool(find("MiniPC")) and bool(find("Pi")))
time.sleep(3); shot("2-liste"); ready = [n.get("text") for n in nodes() if n.get("text", "").startswith("Klar · ")]
check("begge maskinene vises som klare", len(ready) == 2, str(ready))

tap("MiniPC"); time.sleep(5); shot("3-fjernstyring")
check("ingen feilmelding", find("Prøv igjen", 1) is None)
w, h = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
find("Skjermen til MiniPC")
view = next(n for n in nodes() if n.get("content-desc") == "Skjermen til MiniPC")
check("fjernskjermen har tastaturfokus", view.get("focused") == "true")
x0, y0, x1, y1 = map(int, re.findall(r"\d+", view.get("bounds")))
s = min((x1 - x0) / 1280, (y1 - y0) / 720)
def at(ix, iy): return str(int((x0 + x1) / 2 + (ix - 640) * s)), str(int((y0 + y1) / 2 + (iy - 360) * s))
tap("Tastatur"); time.sleep(2)
check("første trykk åpner tastaturet", "mInputShown=true" in adb("shell", "dumpsys", "input_method"))
tap("Tastatur"); time.sleep(2)
adb("shell", "input", "tap", *at(400, 300)); time.sleep(1)
loc = x("xdotool getmouselocation"); mx, my = map(int, re.findall(r"[xy]:(\d+)", loc))
check("trykk treffer riktig sted", abs(mx - 400) < 6 and abs(my - 300) < 6, loc.strip())
def events():
    """Rekkefølgen av hendelser i testvinduet på serveren: D=knapp ned, U=knapp opp, K/k=tast ned/opp, M=bevegelse med knapp nede."""
    out = []
    for block in open("/tmp/xev.txt").read().split("\n\n"):
        b = re.search(r"button (\d)", block); st = re.search(r"state 0x([0-9a-f]+)", block); ks = re.search(r"keysym 0x[0-9a-f]+, (\w+)", block)
        if "ButtonPress" in block: out.append("D" + b[1])
        elif "ButtonRelease" in block: out.append("U" + b[1])
        elif "MotionNotify" in block and int(st[1], 16) & 0x100 and out[-1:] != ["M"]: out.append("M")
        elif "KeyPress" in block and ks: out.append("K:" + ks[1])
        elif "KeyRelease" in block and ks: out.append("k:" + ks[1])
    return out
def since(fn):
    n = len(events()); fn(); time.sleep(1); return events()[n:]
def press(*p): adb("shell", "input", "tap", *map(str, p)); time.sleep(0.6)

press(*at(1190, 650))  # Pekeren inn i testvinduet
tap("Mus"); time.sleep(1); shot("3b-musepanel")
L, R, W = find("Venstre museknapp"), find("Høyre museknapp"), find("Rullehjul")
got = since(lambda: press(*R)); check("høyre knapp på panelet", got == ["D3", "U3"], str(got))
got = since(lambda: (press(W[0], W[1] - 60), press(W[0], W[1] + 60))); check("rullehjul opp og ned", got == ["D4", "U4", "D5", "U5"], str(got))
got = since(lambda: adb("shell", "input", "swipe", str(W[0]), str(W[1] + 60), str(W[0]), str(W[1] + 60), "1200")); check("rullehjulet gjentar når det holdes", got.count("D5") > 4, str(len(got)))

# To fingre samtidig: hold venstre på panelet og dra på skjermen. Krever rå berøringsdata
adb("root"); time.sleep(3); adb("wait-for-device")
info = adb("shell", "getevent", "-lp")
dev = next(d for d in re.split(r"(?=add device)", info) if "ABS_MT_POSITION_X" in d and re.search(r'name:\s+"[^"]*multi_touch_1"', d))
node = re.search(r"(/dev/input/event\d+)", dev)[1]
mx_, my_ = (int(re.search(a + r".*?max (\d+)", dev)[1]) for a in ("ABS_MT_POSITION_X", "ABS_MT_POSITION_Y"))
def raw(*ev): return ";".join(f"sendevent {node} {t} {c} {v}" for t, c, v in ev) + f";sendevent {node} 0 0 0"
def pos(px, py): return (3, 53, px * mx_ // w), (3, 54, py * my_ // h)
sx, sy = w // 2, int(y0 + (y1 - y0) * 0.2)
def two_fingers():
    steps = [raw((3, 47, 0), (3, 57, 1), (1, 330, 1), *pos(*L), (3, 58, 50)), "sleep 0.5",
             raw((3, 47, 1), (3, 57, 2), *pos(sx, sy), (3, 58, 50)), "sleep 0.2"]
    for i in range(1, 9): steps += [raw((3, 47, 1), *pos(sx - i * 6, sy - i * 2)), "sleep 0.05"]
    steps += [raw((3, 47, 1), (3, 57, -1)), "sleep 0.4"]
    adb("shell", ";".join(steps)); shot("3c-holder-venstre")
    adb("shell", raw((3, 47, 0), (3, 57, -1), (1, 330, 0)))
before = x("xdotool getmouselocation"); got = since(two_fingers); after = x("xdotool getmouselocation")
check("holde venstre og dra samtidig", got == ["D1", "M", "U1"] and before != after, f"{got} {before.split()[:2]} -> {after.split()[:2]}")
tap("Ctrl på musepanelet"); shot("3c2-ctrl"); got = since(lambda: (press(*L), press(*L)))
check("Ctrl gjelder for flere klikk", got == ["K:Control_L", "D1", "U1", "k:Control_L"] * 2, str(got)); tap("Ctrl på musepanelet")
got = since(lambda: press(*L)); check("Ctrl slippes igjen", got == ["D1", "U1"], str(got))
H = find("Flytt musepanelet"); adb("shell", "input", "swipe", str(H[0]), str(H[1]), str(H[0] - 300), str(H[1] - 400), "400"); time.sleep(1)
H2 = find("Flytt musepanelet"); check("panelet kan flyttes", H[0] - H2[0] > 200 and H[1] - H2[1] > 200, f"{H} -> {H2}"); shot("3d-flyttet")
def travel(ms):
    a = int(re.search(r"x:(\d+)", x("xdotool getmouselocation"))[1])
    adb("shell", "input", "swipe", str(sx), str(sy), str(sx - 100), str(sy), str(ms)); time.sleep(1)
    return a - int(re.search(r"x:(\d+)", x("xdotool getmouselocation"))[1])
slow = travel(1500)
tap("Mer"); time.sleep(1); shot("3e-pekerfart"); n = next(n for n in nodes() if n.get("content-desc") == "Pekerfart")
b = list(map(int, re.findall(r"\d+", n.get("bounds")))); 
def label(): return next((n.get("text") for n in nodes() if n.get("text", "").startswith("Pekerfart:")), "?")
cy = (b[1] + b[3]) // 2; press(b[2] - 12, cy); tapped = label()
thumb = b[0] + (b[2] - b[0]) // 7 if tapped.endswith(" 1 ×") else b[2] - 12
adb("shell", "input", "swipe", str(thumb), str(cy), str((b[0] + b[2]) // 2), str(cy), "600"); time.sleep(0.5); middle = label()
adb("shell", "input", "swipe", str((b[0] + b[2]) // 2), str(cy), str(b[2] + 20), str(cy), "600"); time.sleep(0.5)
check("glidebryteren kan dras", label() == "Pekerfart: 4 ×", f"trykk: {tapped}, halvveis: {middle}, slutt: {label()}, ramme {b}"); shot("3f-full-fart")
adb("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
fast = travel(1500); check("pekerfart 4x flytter pekeren 4 ganger så langt", 3.5 < fast / max(slow, 1) < 4.5, f"{slow} mot {fast} piksler")
tap("Mer"); time.sleep(1); press(b[0] + (b[2] - b[0]) // 7, (b[1] + b[3]) // 2); adb("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
tap("Mus"); gone = find("Rullehjul", 1) is None
adb("shell", "input", "tap", *at(400, 300)); time.sleep(1); loc = x("xdotool getmouselocation")
check("panelet lukkes, og berøring er tilbake", gone and abs(int(re.search(r"x:(\d+)", loc)[1]) - 400) < 6, loc.strip())
check("trykk på skjermen åpner ikke tastaturet", "mInputShown=true" not in adb("shell", "dumpsys", "input_method"))
adb("shell", "input", "text", "Hei%sfra%sappen"); adb("shell", "input", "keyevent", "KEYCODE_ENTER"); time.sleep(1)
typed = open("/tmp/typed.txt").read(); check("tastatur", typed == "Hei fra appen\n", repr(typed))
# Gboard åpner seg selv når adb skriver tekst, så knappen kan både åpne og lukke her
if "mInputShown=true" not in adb("shell", "dumpsys", "input_method"): tap("Tastatur"); time.sleep(2)
shot("4-tastatur")
check("skjermtastatur vises", "mInputShown=true" in adb("shell", "dumpsys", "input_method"))
def menu(item):
    p = find("Lim inn"); adb("shell", "input", "swipe", *map(str, p + p), "900"); time.sleep(0.8); tap(item); time.sleep(1)
def mer(item): tap("Mer"); time.sleep(0.8); tap(item); time.sleep(1)
def copy(t): open("/tmp/c.txt", "w").write(t); x("xclip -selection clipboard -i /tmp/c.txt >/dev/null 2>&1"); time.sleep(2)
def remote(): return x("timeout 3 xclip -selection clipboard -o")
copy("Blåbær på øya 100 €"); menu("Hent kopiert tekst automatisk"); shot("4a-utklipp"); adb("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
copy("skal ikke hentes"); menu("Send uten å lime inn"); time.sleep(1)
check("utklippstavle begge veier, og av-bryteren virker", remote() == "Blåbær på øya 100 €", repr(remote()))
menu("Skriv inn som tastetrykk"); time.sleep(1); adb("shell", "input", "keyevent", "KEYCODE_ENTER"); time.sleep(1)
t = open("/tmp/typed.txt").read(); check("skriv inn som tastetrykk", t.endswith("Blåbær på øya 100 €\n"), repr(t))
tap("Lim inn"); time.sleep(1); check("lim inn kobler ikke fra", find("Prøv igjen", 1) is None)
menu("Hent kopiert tekst automatisk"); adb("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1); copy("linje én\nlinje to €"); time.sleep(9)  # Androids forhåndsvisning dekker verktøylinjen så lenge
mer("Koble fra"); shot("4b-bekreft")
check("spør før frakobling", find("Koble fra MiniPC?", 5) is not None)
tap("Avbryt"); time.sleep(1)
opened = 0
for _ in range(5):
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"): tap("Tastatur"); time.sleep(1.5)
    tap("Tastatur"); time.sleep(1.5)
    opened += "mInputShown=true" in adb("shell", "dumpsys", "input_method")
check("tastaturet åpnes hver gang", opened == 5, f"{opened} av 5"); shot("4b2-staaende-tastatur")
check("avbryt beholder økten", find("Skjermen til MiniPC", 5) is not None)
# Liggende: skjermen skal ikke krympe når tastaturet åpnes
adb("shell", "settings", "put", "system", "accelerometer_rotation", "0"); adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(3); adb("shell", "input", "keyevent", "KEYCODE_BACK") if "mInputShown=true" in adb("shell", "dumpsys", "input_method") else None
time.sleep(2); shot("4c-liggende")
tap("Tastatur"); time.sleep(3); shot("4d-liggende-tastatur"); adb("shell", "input", "text", "ny%stekst"); time.sleep(2); shot("4d2-skriver"); tap("Tastatur"); time.sleep(2)
check("tastaturknappen lukker også", "mInputShown=true" not in adb("shell", "dumpsys", "input_method")); shot("4e-liggende-lukket")
# Musepanelet over tastaturet på en liggende telefon, og så hele skjermbildet som på et nettbrett
tap("Mus"); tap("Tastatur"); time.sleep(3); shot("4f-panel-og-tastatur")
p = next(n for n in nodes() if n.get("content-desc") == "Flytt musepanelet"); v = next(n for n in nodes() if n.get("content-desc", "").startswith("Skjermen til"))
bottom = lambda n: int(re.findall(r"\d+", n.get("bounds"))[3]); check("hele panelet er synlig over tastaturet", bottom(p) <= bottom(v) + 2, f"{p.get('bounds')} i {v.get('bounds')}")
tap("Tastatur"); time.sleep(1)
adb("shell", "wm", "size", "1600x2560"); adb("shell", "wm", "density", "320"); time.sleep(6); shot("4g-nettbrett")
hidden = find("Esc", 1) is None; mer("Vis taster"); on = find("Esc", 3) is not None; shot("4g2-taster"); mer("Skjul taster")
check("tastene vises bare når de trengs", hidden and on and find("Esc", 1) is None)
tap("Tastatur"); time.sleep(3); shot("4h-nettbrett-tastatur"); tap("Tastatur"); time.sleep(1)
tap("Mer"); time.sleep(1); shot("4i-nettbrett-mer"); adb("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
tap("Mus"); adb("shell", "wm", "size", "reset"); adb("shell", "wm", "density", "reset"); time.sleep(6)
check("økten overlever ny skjermstørrelse", find("Skjermen til MiniPC", 5) is not None and find("Prøv igjen", 1) is None)
tap("Tastatur"); time.sleep(2)
adb("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(3)
mer("Koble fra"); tap("Koble fra"); time.sleep(2)
def keyboard(): return "mInputShown=true" in adb("shell", "dumpsys", "input_method")
check("tastaturet lukkes når man går ut", not keyboard())

tap("MiniPC"); time.sleep(4)
tap("Mer"); time.sleep(1); tap("Lav"); time.sleep(3); shot("4j-mer-kvalitet"); adb("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1); shot("4k-lav-kvalitet")
check("lav kvalitet virker", find("Prøv igjen", 1) is None)
mer("Bytt til Pi"); time.sleep(4); shot("4l-byttet")
check("bytter rett til en annen maskin", find("Skjermen til Pi", 5) is not None and find("Kryptert økt", 5) is not None)
mer("Bytt til MiniPC"); time.sleep(4); tap("Mer"); time.sleep(1)
chosen = [t for t in ("Skarp", "Balansert", "Lav") if any(n.get("checked") == "true" and any(c.get("text") == t for c in n.iter("node")) for n in nodes())]
check("kvaliteten huskes for maskinen", chosen == ["Lav"], str(chosen)); tap("Balansert"); time.sleep(2)
adb("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1); check("balansert kvalitet virker", find("Prøv igjen", 1) is None)
mer("Koble fra"); tap("Koble fra"); time.sleep(1)

boxes = [n for n in nodes() if n.get("checkable") == "true"]
for b in boxes:
    c = list(map(int, re.findall(r"\d+", b.get("bounds")))); adb("shell", "input", "tap", str((c[0]+c[2])//2), str((c[1]+c[3])//2)); time.sleep(0.5)
tap("Vis 2 skjermer samtidig"); time.sleep(6); shot("5-rutenett")
tap("Pi"); time.sleep(3); shot("6-pi")
check("RSA-AES-økt er kryptert", find("Kryptert økt", 5) is not None)

# Hjem og tilbake: økten skal overleve
adb("shell", "input", "keyevent", "KEYCODE_HOME"); time.sleep(4)
adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity"); x("xsetroot -solid '#2d7a4a'", 72); time.sleep(4); shot("7-tilbake")
check("økten lever etter bakgrunn", find("Kryptert økt", 5) is not None and find("Prøv igjen", 1) is None)
check("tastaturet holder seg lukket etter bakgrunn", not keyboard())
# Server nede
subprocess.run(["pkill", "-f", "Xtigervnc :72"]); time.sleep(6); shot("8-brudd")
check("brudd vises for brukeren", find("Prøv igjen", 12) is not None)
mer("Oversikt"); tap("Koble fra"); time.sleep(1); shot("8b-bekreft-alle")
if find("Avbryt", 2): tap("Koble fra")
check("maskin uten VNC-server vises i listen", find("Maskinen er på, men VNC-serveren kjører ikke", 20) is not None)
add("Borte", "10.255.255.1", 5900, "x", False); time.sleep(1)
check("maskin som er av vises i listen", find("Svarer ikke: av, i dvale eller utenfor nettet", 15) is not None); shot("8e-status")
time.sleep(1)
# x11vnc: programmer kan ikke hente utklippstavlen derfra, så «Lim inn» skal skrive teksten
add("Xfce", "10.0.2.2", 5973, "hemmelig", False); tap("Xfce"); time.sleep(5)
tap("Lim inn"); time.sleep(1); shot("8c-flere-linjer"); tap("Skriv inn"); time.sleep(2); adb("shell", "input", "keyevent", "KEYCODE_ENTER"); time.sleep(1)
t = open("/tmp/typed3.txt").read(); check("lim inn skriver teksten mot x11vnc", t == "linje én\nlinje to €\n", repr(t)); shot("8d-x11vnc")
# Skjul appens peker: på en tom del av skjermen skal det da bare være bakgrunn der pekeren står
def pointer_visible(name):
    v = next(n for n in nodes() if n.get("content-desc") == "Skjermen til Xfce")
    a0, b0, a1, b1 = map(int, re.findall(r"\d+", v.get("bounds"))); k = min((a1 - a0) / 1024, (b1 - b0) / 768)
    px, py = int((a0 + a1) / 2 + (980 - 512) * k), int((b0 + b1) / 2 + (730 - 384) * k)
    press(px, py); time.sleep(1.5); shot(name)
    out = subprocess.run(["/usr/bin/python3", "-c", f"from PIL import Image; print(len(Image.open('shots/{name}.png').convert('RGB').crop(({px-25},{py-25},{px+25},{py+25})).getcolors(9999)))"], capture_output=True).stdout
    return int(out) > 1
time.sleep(6); shown = pointer_visible("8f-peker")
mer("Koble fra"); tap("Koble fra"); time.sleep(1)
tap("Rediger Xfce"); tap("Skjul appens musepeker"); shot("8g-valg"); tap("Lagre"); time.sleep(1)
tap("Xfce"); time.sleep(5); hidden = not pointer_visible("8h-uten-peker")
check("appens peker kan skjules per maskin", shown and hidden, f"synlig før: {shown}, skjult etter: {hidden}")
mer("Koble fra"); tap("Koble fra"); time.sleep(1)
tap("Om appen"); time.sleep(1); shot("9-om")
# Sikkerhetskopi: lagre, tøm appen helt, og hent tilbake
tap("Lagre kopi"); time.sleep(1)
for l in ("Passord (minst 8 tegn)", "Gjenta passordet"): tap(l); adb("shell", "input", "text", "kopipassord1"); time.sleep(0.5)
shot("9b-passord"); tap("Velg hvor"); time.sleep(4); shot("9c-lagre"); tap_any("SAVE", "Save")
check("sikkerhetskopi lagret", find("4 maskiner er lagret i sikkerhetskopien", 20) is not None)
adb("shell", "pm", "clear", PKG); adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity"); time.sleep(5)
tap("Hent fra sikkerhetskopi"); time.sleep(1); tap("Hent kopi"); time.sleep(4); shot("9d-velg")
tap_any("KileVNC-maskiner.kilevnc", "KileVNC-maskiner.kilevnc.bin"); time.sleep(2)
tap("Passord for kopien"); adb("shell", "input", "text", "feilpassord"); time.sleep(0.5); tap("Hent")
wrong = find("Feil passord, eller så er filen skadet", 15) is not None; shot("9e-feil")
tap("Passord for kopien"); [adb("shell", "input", "keyevent", "KEYCODE_DEL") for _ in range(14)]; adb("shell", "input", "text", "kopipassord1"); time.sleep(0.5); tap("Hent")
back = find("4 maskiner er hentet", 20) is not None; tap("Tilbake"); time.sleep(6); shot("9f-hentet")
check("sikkerhetskopi hentet med passordene", wrong and back and any(n.get("text", "").startswith("Klar · ") for n in nodes()), f"feil passord avvist: {wrong}, hentet: {back}")
finish()
