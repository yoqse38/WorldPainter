"""Render real exported chunks and independently verify crops, overlays and entity data."""
import base64
import json
import pathlib
import subprocess
import tempfile
import zlib

from check_crops import check
from verify_save import nbt, verify

root = pathlib.Path(__file__).resolve().parents[1]
config = json.loads((root/".local/mcp.json").read_text(encoding="utf-8-sig"))
args = config["mcpServers"]["worldpainter"]["args"][:-2]

with tempfile.TemporaryDirectory() as temp:
    folder = pathlib.Path(temp)
    log = open(folder/"server.log","w")
    server = subprocess.Popen(["java",*args,"--new",str(folder/"out.world")],stdin=subprocess.PIPE,
                              stdout=subprocess.PIPE,stderr=log,text=True)
    sequence = 0

    def rpc(method, params):
        global sequence
        sequence += 1
        message = dict(jsonrpc="2.0",method=method,params=params)
        if not method.startswith("notifications/"):
            message["id"] = sequence
        server.stdin.write(json.dumps(message)+"\n")
        server.stdin.flush()
        if "id" in message:
            result = json.loads(server.stdout.readline())
            assert result["id"] == sequence
            return result["result"]

    def call(tool, /, fail=False, **params):
        result = rpc("tools/call",dict(name=tool,arguments=params))
        assert result["isError"] == fail, str(result)[:300]
        if fail:
            return result["content"][0]["text"]
        value = json.loads(result["content"][0]["text"])
        if tool=="render_blocks":
            data = base64.b64decode(result["content"][1]["data"])
            assert data[:4]==b"\x89PNG" and pathlib.Path(value["png"]).read_bytes()==data
            if value["viewer"]:
                text = pathlib.Path(value["viewer"]).read_text(encoding="utf8")
                assert "webgl2" in text and "@DATA@" not in text
        return value

    try:
        rpc("initialize",dict(protocolVersion="2025-06-18",capabilities={},clientInfo=dict(name="blocks",version="1")))
        rpc("notifications/initialized",{})
        print(len(rpc("tools/list",{})["tools"]),"tools")
        call("create_world",size=256,seed=817,settlements=False)
        call("generate_farm",x=-12,z=5,width=19,length=15)
        base=dict(x=0,y=96,z=0)
        assert "farmland" in call("voxel_apply",action="BOX",block="wheat",fail=True,**base)
        call("voxel_apply",action="BOX",block="farmland[moisture=7]",**base)
        call("voxel_apply",action="BOX",block="wheat[age=7]",x=0,y=97,z=0)
        assert call("voxel_apply",action="ERASE",**base)["changed"]==2
        call("voxel_undo")
        call("voxel_apply",action="BOX",x=2,y=97,z=0,x2=4,y2=99,z2=2,block="water[level=0]")
        call("voxel_preview",action="FARM",x=15,y=90,z=10,x2=32,y2=91,z2=20)
        export=call("export_minecraft",name="Farm",volumetric=True,includeVoxels=True,
                    replaceBox=dict(**base,x2=5,y2=99,z2=2),
                    entities=[dict(id="sheep",x=-3,y=80,z=-2,customName="Dawn",noAI=True,silent=True)])
        assert export["volume"]["carved"]>0 and export["volume"]["overlaid"]==29, export
        atlas=call("block_atlas",save="Farm",name="Browse",size=256)
        assert atlas["chunks"] == 256 and atlas["states"] > 16
        html=pathlib.Path(atlas["viewer"]).read_text(encoding="utf8")
        assert "@CHUNKS@" not in html and "DecompressionStream" in html
        assert "FileAlreadyExists" in call("block_atlas",save="Farm",name="Browse",size=256,fail=True)
        save = folder/"Farm"
        verify(save,256)
        assert sum(check(save).values())==196
        field = call("render_blocks",save="Farm",name="Plants",x=-12,z=5,span=19,bottom=72,top=83,width=512)
        assert field["visibleBlocks"]["wheat"]==195 and field["invalidWheat"]==0,field
        water = call("render_blocks",save="Farm",name="Pond",x=3,z=1,span=8,bottom=97,top=99,interactive=False)
        assert water["waterSides"]==36 and water["waterTops"]==9,water
        box=dict(save="Farm",x=-22,y=77,z=-3,x2=-2,y2=78,z2=12)
        states=call("read_blocks",find="wheat",**box)
        assert len(states["positions"])==128 and "minecraft:wheat[age=7]" in states["counts"]
        assert call("import_blocks",**box)["changed"]>195
        assert call("voxel_undo")["total"]==29
        assert "export" in call("read_blocks",save="../Farm",fail=True,**base)
        animals=call("read_blocks",save="Farm",x=-4,y=79,z=-3,x2=-2,y2=81,z2=-1)
        assert animals["entities"][0]["id"]=="minecraft:sheep",animals
        region=(save/"entities/r.-1.-1.mca").read_bytes()
        pos=int.from_bytes(region[4092:4095],"big")*4096
        length=int.from_bytes(region[pos:pos+4],"big")
        mob=nbt(zlib.decompress(region[pos+5:pos+4+length]))["Entities"][0]
        assert mob["NoAI"]==mob["Silent"]==1 and json.loads(mob["CustomName"])=="Dawn"
        print("Passed crop support, water faces, render, import, overlay, density and entity checks.")
    finally:
        server.stdin.close()
        server.wait(timeout=30)
        log.close()
