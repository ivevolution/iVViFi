#!/usr/bin/env python3
"""Build compact binary OUI database (assets/oui.bin) from Wireshark manuf file."""
import os
import re
import sys

STRIP = re.compile(
    r",?\s*\b(Inc\.?|Corp\.?|Corporation|Co\.?,?\s*Ltd\.?|Ltd\.?|LLC|GmbH|S\.A\.|"
    r"Pte\.?|Limited|Technologies|Technology|Electronics|Communications)\b\.?",
    re.I,
)


def enc_varint(n: int) -> bytes:
    out = bytearray()
    while n >= 0x80:
        out.append((n & 0x7F) | 0x80)
        n >>= 7
    out.append(n)
    return bytes(out)


def build_oui_bin(manuf_path: str, out_path: str) -> None:
    entries = {}
    with open(manuf_path, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) < 2 or "/" in parts[0]:
                continue
            oui = parts[0].strip().upper().replace(":", "").replace("-", "")
            if len(oui) != 6 or oui == "000000" or any(c not in "0123456789ABCDEF" for c in oui):
                continue
            name = (parts[2].strip() if len(parts) >= 3 and parts[2].strip() else parts[1].strip())
            name = re.sub(r"\s+", " ", STRIP.sub("", name)).strip(" ,.-") or parts[1].strip()
            entries[int(oui, 16)] = name[:28].rstrip(" ,.-")

    sorted_items = sorted(entries.items())
    vendors = sorted(set(entries.values()))
    v_to_id = {v: i for i, v in enumerate(vendors)}

    buf = bytearray()
    buf.extend(enc_varint(len(vendors)))
    for v in vendors:
        buf.extend(v.encode("utf-8"))
        buf.append(0)
    buf.extend(enc_varint(len(sorted_items)))
    prev = 0
    for oui, _ in sorted_items:
        buf.extend(enc_varint(oui - prev))
        prev = oui
    for _, v in sorted_items:
        buf.extend(enc_varint(v_to_id[v]))

    with open(out_path, "wb") as out:
        out.write(buf)
    print(f"Wrote {len(sorted_items)} OUIs ({len(vendors)} vendors) -> {out_path} ({os.path.getsize(out_path)//1024} KB)")


if __name__ == "__main__":
    if len(sys.argv) < 3:
        print("Usage: python3 compress_oui.py <manuf> <output_oui.bin>")
        sys.exit(1)
    build_oui_bin(sys.argv[1], sys.argv[2])
