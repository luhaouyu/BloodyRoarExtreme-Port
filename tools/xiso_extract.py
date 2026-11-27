#!/usr/bin/env python3
"""Extract a single root file from an original Xbox XDVDFS (.iso) image without copying the ISO."""
import struct
import sys
from pathlib import Path

MAGIC = b"MICROSOFT*XBOX*MEDIA"
PART_OFFSETS = (0, 0x18300000, 0x0FD90000, 0x02080000)


def extract_root_file(iso_path: Path, filename: str, out_path: Path) -> None:
    target = filename.lower()
    with iso_path.open("rb") as f:
        base = None
        for part in PART_OFFSETS:
            f.seek(part + 32 * 2048)
            if f.read(20) == MAGIC:
                base = part
                break
        if base is None:
            raise RuntimeError(f"{iso_path}: not a valid Xbox XDVDFS image")
        root_sector, root_size = struct.unpack("<II", f.read(8))
        f.seek(base + root_sector * 2048)
        table = f.read(root_size)

        def walk(off: int):
            pos = off * 4
            if pos + 14 > len(table):
                return None
            left, right, sector, size, _attr, nlen = struct.unpack_from("<HHIIBB", table, pos)
            if left == 0xFFFF:
                return None
            name = table[pos + 14 : pos + 14 + nlen].decode("latin-1")
            if name.lower() == target:
                return sector, size
            for nxt in (left, right):
                if nxt:
                    hit = walk(nxt)
                    if hit:
                        return hit
            return None

        hit = walk(0)
        if not hit:
            raise FileNotFoundError(f"{filename} not found in {iso_path}")
        sector, size = hit
        out_path.parent.mkdir(parents=True, exist_ok=True)
        f.seek(base + sector * 2048)
        out_path.write_bytes(f.read(size))
        print(f"Extracted {filename} ({size} bytes) -> {out_path}")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit("Usage: xiso_extract.py <image.iso> <root_file> <output_path>")
    extract_root_file(Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3]))
