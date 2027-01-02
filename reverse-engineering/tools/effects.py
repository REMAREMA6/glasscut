"""Install one open-source editor on an emulator, get into its editor, then tap every tool and record it."""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

pkg, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
log = open(f"{out}/log.txt", "w")

def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace", timeout=120).stdout

def say(*a):
    print(*a, flush=True); print(*a, file=log, flush=True)

def dump():
    adb("shell", "rm", "-f", "/sdcard/u.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
    try:
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/u.xml"))
    except ET.ParseError:
        return []
    nodes = []
    for n in root.iter("node"):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds"))[:4])
        own = n.get("text") or n.get("content-desc") or ""
        label = own
        if not label:
            label = " ".join(c.get("text") or c.get("content-desc") or "" for c in n.iter("node")).strip()
        nodes.append(dict(label=label[:60], own=own, click=n.get("clickable") == "true", pkg=n.get("package"),
                          x=(x1 + x2) // 2, y=(y1 + y2) // 2, w=x2 - x1, h=y2 - y1))
    return nodes

def shot(name):
    with open(f"{out}/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)

def labels(nodes):
    return [n["label"] for n in nodes if n["label"]]

def tap(n, wait=2.5):
    adb("shell", "input", "tap", str(n["x"]), str(n["y"])); time.sleep(wait)

# What to tap, in order, to reach the editor of each app. PICK means choose the test video.
STEPS = {
    "clearcut": [r"^New project$", r"^Blank Project$", r"^Add Media$", r"^Video$", "PICK", r"^(Add|Done|Select|Import)( \(1\))?$"],
    "librecuts": [r"^Get Started$", r"(New Project|New project|Create|Start Editing|Open Video|Import|^\+$|^Add$)", "PICK", r"^(Add|Done|Select|Next|Import|Create)( \(1\))?$"],
    "open-video-editor": [r"^Video$", "PICK", r"^(Add|Done|Select)$"],
}
name = os.path.basename(out)

def find(nodes, pat):
    hit = [n for n in nodes if re.search(pat, n["own"].strip(), re.I)]
    return min(hit, key=lambda n: n["w"] * n["h"]) if hit else None

def unstick(nodes):
    w = find([n for n in nodes if "isn't responding" not in n["own"]], r"^(Wait|While using the app|Allow|Allow all)$")
    if w:
        tap(w, 5)
    return bool(w)

def pick(nodes):
    if name == "librecuts":
        adb("shell", "input", "tap", "205", "2060"); time.sleep(8); return
    v = find(nodes, r"(sample\.mp4|video taken|media taken)")
    if v:
        tap(v, 5)
    else:
        adb("shell", "input", "tap", "100", "1150"); time.sleep(5)

def enter():
    adb("shell", "am", "force-stop", pkg)
    adb("shell", "monkey", "-p", pkg, "-c", "android.intent.category.LAUNCHER", "1"); time.sleep(10)
    for i, step in enumerate(STEPS[name]):
        nodes = dump()
        while unstick(nodes):
            nodes = dump()
        shot(f"enter{i:02d}")
        say(f"enter{i:02d} want {step}:", [n["own"] for n in nodes if n["own"]])
        if step == "PICK":
            pick(nodes)
        else:
            t = find(nodes, step)
            if t:
                say("  tap", t["own"]); tap(t, 5)
            else:
                say("  not found")

enter(); time.sleep(3)
shot("editor")

def card(nodes, text):
    return find(nodes, "^" + text + "$")

base = dump()
fx = card(base, "FX") or card(base, "Effects")
say("FX button", bool(fx))
if fx:
    tap(fx, 4); shot("fx")
    for cat in ["Color", "Filters", "Blur", "Distortion", "Keying"]:
        c = card(dump(), cat)
        if not c:
            say("category not found", cat); continue
        tap(c, 3); shot(f"cat-{cat}")
        before = dump()
        say(cat, "cards", [n["own"] for n in before if n["own"]])
        top = [n for n in before if n["own"] and n["y"] > c["y"] + 100]
        if not top:
            continue
        first = min(top, key=lambda n: (n["y"] // 100, n["x"]))
        tap(first, 5); shot(f"applied-{cat}")
        after = dump()
        say(cat, "tapped", first["own"], "->", [n["own"] for n in after if n["own"]])
        if not card(after, cat):
            adb("shell", "input", "keyevent", "4"); time.sleep(3); shot(f"back-{cat}")
        if not card(dump(), cat):
            enter(); time.sleep(3); tap(fx, 4)
crash = adb("logcat", "-d", "-b", "crash")
say("CRASHES", crash[-3000:] or "none")
