"""Independent checks for the generated Minecraft Java save. Python stdlib only."""
import collections
import gzip
import io
import pathlib
import struct
import sys
import zlib


def nbt(raw):
    stream = io.BytesIO(raw)
    def number(fmt):
        return struct.unpack(">"+fmt, stream.read(struct.calcsize(">"+fmt)))[0]
    def string():
        return stream.read(number("H")).decode("utf8", "replace")
    def value(t):
        if 1 <= t <= 6:
            return number("bhiqfd"[t-1])
        if t in (7,11,12):
            n = number("i") * {7:1,11:4,12:8}[t]
            assert 0 <= n <= len(raw)
            return stream.read(n)
        if t == 8:
            return string()
        if t == 9:
            item = number("B")
            return [value(item) for _ in range(number("i"))]
        if t == 10:
            data = {}
            while (key := number("B")):
                name = string()
                data[name] = value(key)
            return data
        raise ValueError(t)
    assert number("B") == 10
    string()
    return value(10)


def verify(folder, size):
    level = nbt(gzip.decompress((folder/"level.dat").read_bytes()))["Data"]
    print({k:level.get(k) for k in ["DataVersion","LevelName","BorderSize","BorderCenterX","BorderCenterZ","SpawnX","SpawnY","SpawnZ"]})
    assert level["BorderSize"] == size and level["BorderCenterX"] == level["BorderCenterZ"] == 0
    found = set()
    palette_counts = collections.Counter()
    statuses = collections.Counter()
    for region in (folder/"region").glob("*.mca"):
        _, rx, rz, _ = region.name.split(".")
        data = region.read_bytes()
        for i in range(1024):
            entry = int.from_bytes(data[i*4:i*4+4],"big")
            if not entry:
                continue
            pos = (entry >> 8)*4096
            length = int.from_bytes(data[pos:pos+4],"big")
            assert 0 < length <= (entry & 255)*4096-4 and data[pos+4] == 2
            chunk = nbt(zlib.decompress(data[pos+5:pos+4+length]))
            coord = (int(rx)*32+i%32,int(rz)*32+i//32)
            assert (chunk["xPos"],chunk["zPos"]) == coord
            statuses[chunk["Status"]] += 1
            found.add(coord)
            for section in chunk["sections"]:
                for item in section.get("block_states",{}).get("palette",[]):
                    palette_counts[item["Name"].removeprefix("minecraft:")] += 1
    print("Chunk statuses", statuses, "block types", len(palette_counts))
    print("Sections with structures or custom trees", {k:v for k,v in palette_counts.items()
          if any(word in k for word in ("brick","planks","azalea","stairs","cobblestone","lantern"))})
    limit = (size+31)//32
    assert all((x,z) in found for x in range(-limit,limit) for z in range(-limit,limit))
    assert all(s.split(":")[-1]=="full" for s in statuses)
    assert {"grass_block","stone","water"} <= palette_counts.keys()
    return palette_counts


if __name__ == "__main__":
    verify(pathlib.Path(sys.argv[1]), int(sys.argv[2]))
