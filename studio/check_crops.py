"""Check the actual Anvil palette indices, including wheat at a section boundary."""
from collections import Counter
from pathlib import Path
from struct import iter_unpack
import sys
import zlib

from verify_save import nbt


def unpack(section):
    states = section["block_states"]
    palette = states["palette"]
    if len(palette) == 1:
        return lambda index: palette[0]
    bits = max(4, (len(palette)-1).bit_length())
    stride = 64 // bits
    longs = [entry[0] for entry in iter_unpack(">Q", states["data"])]

    def block(index):
        offset, slot = divmod(index, stride)
        return palette[(longs[offset] >> (slot*bits)) & ((1 << bits)-1)]
    return block


def check(folder):
    wheat = Counter()
    for file in (folder/"region").glob("*.mca"):
        data = file.read_bytes()
        for i in range(1024):
            cursor = int.from_bytes(data[i*4:i*4+3], "big")*4096
            if not cursor:
                continue
            length = int.from_bytes(data[cursor:cursor+4],"big")
            chunk = nbt(zlib.decompress(data[cursor+5:cursor+4+length]))
            sections = {s["Y"]:s for s in chunk["sections"] if "block_states" in s}
            for y, section in sections.items():
                if not any(item["Name"]=="minecraft:wheat" for item in section["block_states"]["palette"]):
                    continue
                read = unpack(section)
                for index in range(4096):
                    item = read(index)
                    if item["Name"]!="minecraft:wheat":
                        continue
                    support = read(index-256) if index>=256 else unpack(sections[y-1])(index+3840)
                    pos = (chunk["xPos"]*16+index%16, y*16+index//256, chunk["zPos"]*16+(index//16)%16)
                    assert support["Name"]=="minecraft:farmland", (pos,support)
                    wheat[item["Properties"]["age"]] += 1
    assert sum(wheat.values())>0, "No wheat found"
    print("All",sum(wheat.values()),"wheat blocks supported by farmland. Ages",wheat)
    return wheat


if __name__ == "__main__":
    check(Path(sys.argv[1]))
