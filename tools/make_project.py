#!/usr/bin/env python3
"""Packs a GlassCut project file.

    python3 tools/make_project.py edit.json out.zip

edit.json is project.json as docs/PROJECT_FORMAT.md describes it, except that every file is given
as a path (relative to edit.json). The files are copied into the project file and renamed.
"""
import json
import os
import sys
import zipfile


def main(spec_path, out_path):
    with open(spec_path, encoding="utf-8") as f:
        project = json.load(f)
    base = os.path.dirname(os.path.abspath(spec_path))
    names = {}

    def pack(path):
        if not path:
            return path
        full = os.path.normpath(os.path.join(base, path))
        if not os.path.isfile(full):
            sys.exit("missing file: " + path)
        return names.setdefault(full, "media_%d" % len(names))

    for clip in project.get("clips", []):
        for key in ("uri", "lut", "font"):
            if key in clip:
                clip[key] = pack(clip[key])
    for item in project.get("sounds", []):
        item["uri"] = pack(item["uri"])
    for layer in project.get("layers", []):
        if not layer["uri"].startswith("sticker:"):
            layer["uri"] = pack(layer["uri"])
    for title in project.get("titles", []):
        if "font" in title:
            title["font"] = pack(title["font"])
    if project.get("music"):
        project["music"] = pack(project["music"])
    background = project.get("background", "")
    if background.startswith("picture:"):
        project["background"] = "picture:" + pack(background[len("picture:"):])
    if not project.get("clips"):
        sys.exit("a project needs at least one clip")

    with zipfile.ZipFile(out_path, "w") as z:
        z.writestr("project.json", json.dumps(project))
        for full, name in names.items():
            z.write(full, name)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
