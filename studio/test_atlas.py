"""Exercise the complete stdio server and independently parse every exported chunk."""
import base64
import json
import pathlib
import subprocess
import sys
import tempfile
import time

from verify_save import verify


def exercise(root, label, assets):
    cfg = json.loads((pathlib.Path(__file__).resolve().parents[1]/".local/mcp.json").read_text(encoding="utf-8-sig"))
    args = cfg["mcpServers"]["worldpainter"]["args"][:-2]
    log = open(root/(label+".log"), "w")
    server = subprocess.Popen(["java", "-Xmx4g", *args, "--new", str(root/(label+"-session.world"))],
                              text=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log)
    counter = 0

    def request(method, params):
        nonlocal counter
        counter += 1
        msg = dict(jsonrpc="2.0", method=method, params=params)
        if not method.startswith("notifications/"):
            msg["id"] = counter
        server.stdin.write(json.dumps(msg)+"\n")
        server.stdin.flush()
        if "id" in msg:
            line = server.stdout.readline()
            assert line, "Server exited, see "+log.name
            return json.loads(line)["result"]

    def call(tool, /, **kw):
        result = request("tools/call",dict(name=tool,arguments=kw))
        assert not result.get("isError"), result
        if tool == "render_map" and kw.get("mode") != "ORBIT":
            image = base64.b64decode(result["content"][1]["data"])
            assert image[:4] == b"\x89PNG" and image == pathlib.Path(result["content"][0]["text"]).read_bytes()
            return
        return json.loads(result["content"][0]["text"])

    def wait():
        start = time.monotonic()
        while time.monotonic()-start < 600:
            status = call("job_status")
            if not status["busy"]:
                assert status["progress"] == "Finished", status
                return status["result"]
            time.sleep(.4)
        raise TimeoutError("Background job timeout")

    try:
        request("initialize",dict(protocolVersion="2025-06-18",capabilities={},clientInfo=dict(name="atlas-test",version="1")))
        request("notifications/initialized",{})
        print(len(request("tools/list",{})["tools"]), "MCP tools", flush=True)
        call("create_world",name="flat",size=256,seed=8,style="FLAT",forest=False,roads=False)
        assert call("sample",x=0,y=0)["height"] == 67
        call("apply",x=0,y=0,tool="EXTRUDE",amount=9)
        call("expand_world",size=512,style="FLAT",seed=8,roads=False,forest=False)
        assert call("sample",x=0,y=0)["height"] == 76
        assert call("sample",x=-222,y=190)["height"] == 67
        call("regenerate",source="flat",name="variation",sea=70)
        assert call("sample",x=0,y=0)["height"] == 75 and "flat" in call("recipes")
        repeated=call("regenerate",source="variation",name="cached",forest=True)
        assert repeated["cachedTiles"] == 4 and repeated["previousCheckpoint"] in call("checkpoints")
        city = call("generate_city", x=0, y=0, blocks=3)
        assert city["buildings"] >= 1
        assert call("custom_layers")[0]["name"] == city["layer"]
        assert not call("set_layer",index=0,visible=False,export=False)[0]["export"]
        assert call("set_layer",index=0,visible=True,export=True)[0]["visible"]
        audit = call("audit_world",x=0,y=0,span=200)
        assert audit["gravelComponents"]==1 and audit["objectAnchors"] == city["buildings"], audit
        call("create_world",size=1000,seed=817,name=label,assets=assets,background=True)
        built = wait()
        print("Generation", built["tiles"],"tiles,",len(built["assets"]),"asset templates",built["warnings"][:2],flush=True)
        assert built["border"] == 1000 and built["tiles"] == 64
        if assets:
            assert built["assets"]
        assert call("simulate_erosion",x=-85,y=-160,span=320,iterations=3)["droplets"] > 0
        print(call("generate_road",x=-250,y=40,x2=-120,y2=135,radius=2))
        call("voxel_apply",action="SHELL",x=0,y=0,z=0,x2=6,y2=6,z2=6,block="bricks")
        call("blueprint_save",name=label+"Keep",x=0,y=0,z=0,x2=6,y2=6,z2=6)
        blueprint = "Lookout" if (root/"blueprints/Lookout.schem").exists() else label+"Keep"
        anchors = call("scatter_blueprints",name=blueprint,x=-135,y=112,count=4,span=135,spacing=28,tolerance=9)
        assert anchors["anchors"] > 0, anchors
        print(anchors,flush=True)
        call("checkpoint",name=label)
        original = call("sample",x=0,y=0)
        call("apply",tool="ELEVATE",x=0,y=0,amount=20)
        call("restore_checkpoint",name=label)
        assert call("sample",x=0,y=0) == original
        for mode in ("RELIEF","OVERHEAD","SLOPE","HEIGHT","BIOME","OBJECTS"):
            call("render_map",name=label+"-"+mode,mode=mode,width=1600 if mode=="RELIEF" else 1000)
        page = call("render_map",name=label,mode="ORBIT")
        assert "getContext('webgl'" in pathlib.Path(page["viewer"]).read_text(encoding="utf8")
        print(call("audit_world",span=1000),flush=True)
        print("All 6 PNG views and ORBIT verified, exporting",flush=True)
        call("export_minecraft",name=label,background=True)
        result = wait()
        assert pathlib.Path(result["folder"]).resolve() == (root/label).resolve()
        counts = verify(root/label,1000)
        if assets:
            assert "azalea_leaves" in counts and "stone_bricks" in counts
        for tool in ("checkpoint","export_minecraft"):
            assert request("tools/call",dict(name=tool,arguments=dict(name=label)))["isError"]
        print("Passed generation, expansion, recipe, road, erosion, placement, recovery, preview and export.")
    finally:
        server.stdin.close()
        server.wait(timeout=30)
        log.close()


if __name__ == "__main__":
    if len(sys.argv) == 3:
        exercise(pathlib.Path(sys.argv[1]).resolve(),sys.argv[2],True)
    else:
        with tempfile.TemporaryDirectory() as temp:
            exercise(pathlib.Path(temp),"Archipelago",False)
