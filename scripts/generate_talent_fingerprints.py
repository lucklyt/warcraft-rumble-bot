#!/usr/bin/env python3
"""
Generate compact offline talent-icon fingerprint database for Warcraft Rumble Android bot.

Reads:
  /Users/liuyang/PycharmProjects/warcraft-rumble-miniapp/src/data/minis.js
  /Users/liuyang/PycharmProjects/warcraft-rumble-miniapp/public/r/t/*.png

Writes:
  android/app/src/main/assets/combat/talent_fingerprints.bin

Binary format (big-endian):
  4 bytes magic   = "RMTF"
  uint16 version  = 1
  uint16 gridSize = 12
  uint16 count
  For each entry:
    writeUTF(slug)
    writeUTF(nameZh)
    writeUTF(talentNameZh)
    int8 cost
    int8 roleCode   (1=TANK, 2=MELEE, 3=RANGED, 4=FLYING, 5=UNBOUND, 6=SPELL)
    432 signed int8 values (12x12x3 zero-mean L2-normalized RGB, quantized to [-127, 127])
"""
import json
import os
import struct
import sys

import numpy as np
from PIL import Image

MINIAPP_DIR = "/Users/liuyang/PycharmProjects/warcraft-rumble-miniapp"
OUT_PATH = os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    "android", "app", "src", "main", "assets", "combat", "talent_fingerprints.bin",
)
GRID = 12

ROLE_TANK = 1
ROLE_MELEE = 2
ROLE_RANGED = 3
ROLE_FLYING = 4
ROLE_UNBOUND = 5
ROLE_SPELL = 6


def classify_role(mini):
    mtype = mini.get("type", "")
    traits = set(mini.get("traits", []) or [])
    if mtype == "Spell":
        return ROLE_SPELL
    if "Unbound" in traits:
        return ROLE_UNBOUND
    if "Tank" in traits:
        return ROLE_TANK
    if "Flying" in traits:
        return ROLE_FLYING
    if "Ranged" in traits or "Bombard" in traits:
        return ROLE_RANGED
    if "Melee" in traits:
        return ROLE_MELEE
    return ROLE_RANGED


def write_utf(buf, text):
    encoded = text.encode("utf-8")
    if len(encoded) > 65535:
        raise ValueError(f"UTF string too long: {text[:40]}")
    buf.extend(struct.pack(">H", len(encoded)))
    buf.extend(encoded)


def main():
    minis_js_path = os.path.join(MINIAPP_DIR, "src", "data", "minis.js")
    if not os.path.isfile(minis_js_path):
        print(f"ERROR: minis.js not found at {minis_js_path}", file=sys.stderr)
        sys.exit(1)

    with open(minis_js_path, "r", encoding="utf-8") as f:
        txt = f.read()

    marker = "export const MINIS = "
    idx = txt.index(marker) + len(marker)
    end = txt.rfind("];") + 1
    minis = json.loads(txt[idx:end])

    entries = []
    role_counts = {}
    for mini in minis:
        slug = mini["slug"]
        name_zh = mini.get("nameZh") or mini.get("name") or slug
        cost = int(mini.get("cost") or 0)
        role = classify_role(mini)
        for tal in mini.get("talents", []) or []:
            icon_rel = (tal.get("icon") or "").lstrip("./")
            if not icon_rel:
                continue
            icon_path = os.path.join(MINIAPP_DIR, "public", icon_rel)
            if not os.path.isfile(icon_path):
                continue

            im = Image.open(icon_path).convert("RGBA")
            bg = Image.new("RGBA", im.size, (20, 20, 24, 255))
            im = Image.alpha_composite(bg, im).convert("RGB")
            w, h = im.size
            c = im.crop((1, 1, max(2, w - 1), max(2, h - 1))).resize((GRID, GRID), Image.BILINEAR)
            arr = np.asarray(c, dtype=np.float32).reshape(-1)
            arr = arr - arr.mean()
            norm = float(np.linalg.norm(arr)) + 1e-6
            vec = arr / norm
            max_abs = max(1e-6, float(np.max(np.abs(vec))))
            quant = np.clip(np.round(vec * (127.0 / max_abs)), -127, 127).astype(np.int8)

            tal_name_zh = tal.get("nameZh") or tal.get("name") or ""
            entries.append((slug, name_zh, tal_name_zh, cost, role, quant.tobytes()))
            role_counts[role] = role_counts.get(role, 0) + 1

    buf = bytearray()
    buf.extend(b"RMTF")
    buf.extend(struct.pack(">HHH", 1, GRID, len(entries)))
    for slug, name_zh, tal_name_zh, cost, role, qbytes in entries:
        write_utf(buf, slug)
        write_utf(buf, name_zh)
        write_utf(buf, tal_name_zh)
        buf.extend(struct.pack(">bb", max(0, min(127, cost)), role))
        buf.extend(qbytes)

    os.makedirs(os.path.dirname(OUT_PATH), exist_ok=True)
    with open(OUT_PATH, "wb") as f:
        f.write(buf)

    print(f"Wrote {OUT_PATH}: {len(buf)} bytes, {len(entries)} entries, role_counts={role_counts}")

    write_kobold_statue()


KOBOLD_SPRITE_PATH = os.path.join(
    MINIAPP_DIR, "output", "kobold-combathud", "unitui_unit_kobold", "spr_Statue_Kobold_Pose.png"
)
KOBOLD_OUT_PATH = os.path.join(
    os.path.dirname(OUT_PATH), "kobold_statue.bin"
)
KOBOLD_GRID = 16


def write_kobold_statue():
    if not os.path.isfile(KOBOLD_SPRITE_PATH):
        print(f"Skipping Kobold statue (missing {KOBOLD_SPRITE_PATH})")
        return
    rgba = np.asarray(Image.open(KOBOLD_SPRITE_PATH).convert("RGBA"), dtype=np.float32)
    alpha = rgba[:, :, 3] / 255.0
    bg = np.array([92.0, 98.0, 112.0], dtype=np.float32)
    rgb = rgba[:, :, :3] * alpha[:, :, None] + bg[None, None, :] * (1.0 - alpha[:, :, None])
    luma = Image.fromarray(np.clip(rgb, 0, 255).astype(np.uint8)).convert("L")
    l_arr = np.asarray(luma.resize((KOBOLD_GRID + 2, KOBOLD_GRID + 2), Image.BILINEAR), dtype=np.float32)
    gx = l_arr[1:-1, 2:] - l_arr[1:-1, :-2]
    gy = l_arr[2:, 1:-1] - l_arr[:-2, 1:-1]

    def quantize(vec):
        v = vec.reshape(-1).astype(np.float32)
        v = v - v.mean()
        v = v / (float(np.linalg.norm(v)) + 1e-6)
        max_abs = max(1e-6, float(np.max(np.abs(v))))
        return np.clip(np.round(v * (127.0 / max_abs)), -127, 127).astype(np.int8).tobytes()

    mag = np.sqrt(gx * gx + gy * gy)
    gxgy = np.concatenate([gx.reshape(-1), gy.reshape(-1)])

    out = bytearray()
    out.extend(b"RMSK")
    out.extend(struct.pack(">HH", 1, KOBOLD_GRID))
    out.extend(quantize(mag))
    out.extend(quantize(gxgy))

    os.makedirs(os.path.dirname(KOBOLD_OUT_PATH), exist_ok=True)
    with open(KOBOLD_OUT_PATH, "wb") as f:
        f.write(out)
    print(f"Wrote {KOBOLD_OUT_PATH}: {len(out)} bytes (grid={KOBOLD_GRID})")


if __name__ == "__main__":
    main()
