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
        label = n.get("text") or n.get("content-desc") or ""
        if not label:
            label = " ".join(c.get("text") or c.get("content-desc") or "" for c in n.iter("node")).strip()
        nodes.append(dict(label=label[:60], click=n.get("clickable") == "true", pkg=n.get("package"),
                          x=(x1 + x2) // 2, y=(y1 + y2) // 2, w=x2 - x1, h=y2 - y1))
    return nodes

def shot(name):
    with open(f"{out}/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)

def labels(nodes):
    return [n["label"] for n in nodes if n["label"]]

def tap(n, wait=2.5):
    adb("shell", "input", "tap", str(n["x"]), str(n["y"])); time.sleep(wait)

ENTRY = [r"^(allow|allow all|while using the app|ok|got it|skip|continue|accept|agree)\b",
         r"(new project|create project|new video|^new$|create new|start editing|^create$)",
         r"(pick|select|choose|import|open|add)\b.*(video|media|clip|file)?",
         r"^(done|next|confirm|add|import)\b"]

def enter():
    """Tap the obvious buttons, and pick a video in the system picker, until the editor shows."""
    adb("shell", "am", "force-stop", pkg)
    adb("shell", "monkey", "-p", pkg, "-c", "android.intent.category.LAUNCHER", "1"); time.sleep(8)
    seen = []
    for step in range(16):
        nodes = dump(); shot(f"enter{step:02d}")
        say(f"enter{step:02d}", labels(nodes))
        stuck = [n for n in nodes if n["label"] == "Wait" and n["click"]]
        if stuck:
            tap(stuck[0], 8); continue
        picker = nodes and nodes[0]["pkg"] != pkg
        target = None
        if picker:
            vids = [n for n in nodes if re.search(r"(video taken|\.mp4|^video)", n["label"], re.I) and n["click"] | (n["w"] > 100)]
            target = vids[0] if vids else None
        if not target:
            for pat in ENTRY:
                hit = [n for n in nodes if re.search(pat, n["label"], re.I) and n["w"] < 1200 and n["h"] < 600
                       and (n["label"], n["y"]) not in seen]
                if hit:
                    target = hit[-1] if picker else hit[0]; break
        if not target:
            break
        seen.append((target["label"], target["y"]))
        say("  tap", target["label"]); tap(target, 3.5)

enter()
time.sleep(3)
editor = dump(); shot("editor")
say("EDITOR", labels(editor))
tools = [n for n in editor if n["click"] and n["pkg"] == pkg]
say("TOOLS", [(n["label"], n["x"], n["y"]) for n in tools])
done = 0
for i, t in enumerate(tools[:30]):
    if re.search(r"(back|close|export|save|delete|share)", t["label"], re.I):
        continue
    tap(t)
    now = dump(); shot(f"tool{i:02d}")
    new = [l for l in labels(now) if l not in labels(editor)]
    say(f"tool{i:02d} '{t['label']}' ->", new)
    if labels(now) != labels(editor):
        adb("shell", "input", "keyevent", "4"); time.sleep(2)
        if labels(dump())[:5] != labels(editor)[:5]:
            enter(); time.sleep(3)
    done += 1
say("tapped", done)
crash = adb("logcat", "-d", "-b", "crash")
say("CRASHES", crash[-3000:] or "none")
