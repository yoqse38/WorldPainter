"""Run with Python 3 and the compiled studio classes on the supplied Java classpath."""
import json
import pathlib
import subprocess
import sys
import tempfile


def session(source, output, requests):
    messages = [{"jsonrpc": "2.0", "id": 1, "method": "initialize",
                 "params": {"protocolVersion": "2025-06-18"}},
                {"jsonrpc": "2.0", "method": "notifications/initialized"},
                {"jsonrpc": "2.0", "id": 2, "method": "tools/list"}]
    for i, (name, args) in enumerate(requests, 3):
        messages.append({"jsonrpc": "2.0", "id": i, "method": "tools/call",
                         "params": {"name": name, "arguments": args}})
    result = subprocess.run(["java", "-Djava.awt.headless=true", "-cp", sys.argv[1],
                             "org.pepsoft.worldpainter.studio.StudioServer", source, output],
                            input="".join(json.dumps(m) + "\n" for m in messages),
                            text=True, capture_output=True, timeout=45)
    assert result.returncode == 0, result.stderr
    replies = list(map(json.loads, result.stdout.splitlines()))
    assert [r["id"] for r in replies] == list(range(1, len(messages)))
    assert {"voxel_batch", "render_map", "create_world", "export_minecraft"} <= {tool["name"] for tool in replies[1]["result"]["tools"]}
    for request, reply in zip(requests, replies[2:]):
        value = reply["result"]
        text = value["content"][0]["text"]
        if value["isError"]:
            yield text
        else:
            yield json.loads(text)


with tempfile.TemporaryDirectory() as folder:
    file = pathlib.Path(folder) / "map.world"
    xy = dict(x=-1, y=0)
    brush = dict(**xy, radius=1, tool="ELEVATE", amount=12)
    sample = ("sample", xy)
    calls = [sample, ("preview", brush), sample, ("apply", brush), sample,
             ("undo", {}), sample, ("redo", {}), sample,
             ("apply", dict(brush, tool="MOVE", dx=500)), sample,
             ("apply", dict(brush, tool="BIOME", amount=4)),
             ("apply", dict(brush, tool="ANNOTATE", amount=9)),
             ("apply", dict(brush, tool="PAINT", terrain="ROCK", shape="BOX")),
             ("apply", dict(brush, tool="CLONE", dx=20)),
             ("sample", dict(x=19, y=0)),
             ("apply", dict(brush, radius=129)), ("save_copy", {}), ("save_copy", {})]
    r = list(session("--new", file, calls))
    assert r[0] == r[2] == r[6] and r[0]["height"] == 64, r
    assert r[1] == r[3] and r[1]["changed"] == 5
    assert r[4] == r[8] == r[10] and r[4]["height"] == 76
    assert "Missing tile" in r[9] and "bounds" in r[16]
    assert r[15] == dict(height=76, terrain="ROCK", biome=4, water=62, annotation=9), r[15]
    assert r[17]["saved"] == "map.world" and "FileAlreadyExists" in r[18]
    tools = "ELEVATE EXTRUDE FLATTEN SMOOTH MELT ROUGHEN ROCK SLOPE DISTORT PAINT GRADIENT NOISE FLOOD_FILL BIOME WATER ANNOTATE CLONE MOVE MIRROR_X MIRROR_Y ROTATE_90 STACK".split()
    checks = [sample, ("measure", dict(**xy, dx=3, dy=4)),
              ("survey", dict(**xy, width=2, height=1))]
    checks += [("preview", dict(brush, tool=t, dx=3, amount=2)) for t in tools]
    checks += [("preview", dict(brush, shape=s, points=[[0, 0], [8, 0], [8, 8]]))
               for s in ["CIRCLE", "BOX", "RING", "DIAMOND", "PATH", "LASSO"]]
    checks += [("preview", dict(brush, shape="TEXT", pattern="Hill", radius=24)),
               ("preview", dict(brush, shape="STAMP", pattern="040/4f4/040"))]
    results = list(session(file, file.with_name("second.world"), checks))
    assert results[0] == r[15] and results[1]["horizontal"] == 5
    assert results[2]["heights"] == [[76, 70]]
    assert all("changed" in v for v in results[3:]), results
    assert all(v["changed"] > 0 for v in results[-8:])
    assert results[-1]["changed"] == 5
    print("Passed MCP handshake, preview, apply, undo/redo, bounds, clone, save/reload and brush smoke tests.")

    origin = dict(x=-1, y=3, z=0)
    box = dict(**origin, x2=1, y2=5, z2=2)
    shell = dict(**box, action="SHELL", block="oak_stairs[facing=north]")
    dest = dict(x=10, y=10, z=10)
    actions = "DOME TUBE ROCK WELD MELT SHATTER BLEND FLUID SURFACE HOLLOW BOX SHELL WALLS ELLIPSOID CYLINDER CONE LINE FLOOD ERASE CLONE MOVE STACK ROTATE MIRROR EXTRUDE SMOOTH NOISE GRADIENT TERRAIN".split()
    sequence = [("voxel_preview", shell), ("voxel_sample", origin), ("voxel_apply", shell),
                ("voxel_sample", dict(x=0,y=4,z=1)), ("voxel_scan",box),
                ("blueprint_save", dict(**box,name="hut")), ("blueprint_list",{}),
                ("blueprint_save",dict(**box,name="../escape")),
                ("blueprint_save",dict(**box,name="hut")),
                ("voxel_apply",dict(**box,action="ROTATE")), ("voxel_sample",origin),
                ("voxel_undo",{}), ("voxel_sample",origin), ("voxel_redo",{}),
                ("voxel_apply",dict(**box,action="MOVE",dx=4096)), ("voxel_sample",origin)]
    sequence += [("voxel_preview",dict(**box,action=op,dx=2)) for op in actions]
    r = list(session("--new",file,sequence))
    assert r[0] == r[2] and r[0]["changed"] == 26 and r[1]["total"] == 0, r
    assert r[3]["state"] == "minecraft:air" and r[4]["counts"]["minecraft:air"] == 1
    assert r[5]["palette"] == 2 and r[6] == ["hut"], r
    assert "IllegalArgument" in r[7] and "FileAlreadyExists" in r[8]
    assert "east" in r[10]["state"] and "north" in r[12]["state"]
    assert "outside" in r[14] and r[15] == r[10]
    assert all("changed" in v for v in r[16:]), r[16:]
    paste = dict(**dest,action="PASTE",name="hut")
    r = list(session("--new",file,[("voxel_apply",paste),("voxel_sample",dest)]))
    assert r[0]["changed"] == 26 and "north" in r[1]["state"], r
    print("Passed voxel, blueprint, cross-session, bounds, orientation and history tests.")
    steps = [dict(**box,action="BOX"),dict(**box,action="HOLLOW")]
    results = list(session("--new",file,[
        ("voxel_batch",dict(steps=steps,preview=True)),("voxel_sample",origin),
        ("voxel_batch",dict(steps=steps)),("voxel_undo",{}),("voxel_sample",origin),
        ("voxel_batch",dict(steps=steps+[dict(**box,action="MOVE",dx=4096)])),
        ("voxel_sample",origin)]))
    assert results[0] == results[2] and results[0]["changed"] == 26
    assert results[1] == results[4] == results[6] and results[1]["total"] == 0
    assert "outside" in results[5]
    print("Passed atomic batch, preview and rollback tests.")
    solid = dict(x=0,y=0,z=0,x2=8,y2=9,z2=8,action="BOX")
    r = list(session("--new",file,[
        ("voxel_preview",dict(solid,action="HOUSE")),
        ("voxel_preview",dict(solid,action="BRIDGE")),
        ("voxel_apply",solid),
        ("voxel_apply",dict(solid,action="ELLIPSOID",combine="INTERSECT")),
        ("voxel_apply",dict(solid,action="ELLIPSOID",combine="SUBTRACT")),
        ("voxel_apply",dict(solid,combine="UNION"))]))
    assert r[0]["changed"] and r[1]["changed"]
    assert 0 < r[3]["resultSize"] < 810 and r[4]["resultSize"] == 0 and r[5]["resultSize"] == 810
    print("Passed house, arched bridge and boolean geometry tests.")
    line = [dict(x=1,y=2,z=1),dict(x=4,y=2,z=1)]
    r = list(session("--new",file,[
        ("voxel_selection",dict(name="Stroke",points=line)),
        ("voxel_selection",dict(name="Thick",source="Stroke",mode="GROW")),
        ("voxel_selection",dict(name="Thin",source="Thick",mode="SHRINK")),
        ("voxel_selection",dict(name="Ring",source="Thick",mode="REMOVE",other="Thin")),
        ("voxel_selection",dict(name="Overlap",source="Thick",mode="INTERSECT",other="Stroke"))]))
    assert [v["cells"] for v in r] == [4,22,4,18,4], r
    r = list(session("--new",file,[
        ("voxel_apply",dict(solid,selection="Thin")),
        ("voxel_undo",{}),
        ("voxel_batch",dict(steps=[dict(solid,selection="Ring")])),
        ("voxel_preview",dict(solid,selection="../bad"))]))
    assert r[0]["changed"]==4 and r[1]["total"]==0 and r[2]["changed"]==18 and "Invalid" in r[3],r
    requests=[("voxel_apply",dict(solid,x=1,x2=2,z=2,z2=3))]
    for action in ("TWIST","BEND","SHEAR","TAPER"):
        warp=dict(solid,action=action,dx=90 if action=="TWIST" else 4)
        requests.extend([("voxel_preview",warp),("voxel_apply",warp),("voxel_undo",{})])
    r=list(session("--new",file,requests))
    for i in range(1,len(r),3):
        assert r[i]==r[i+1] and r[i]["changed"] and r[i+2]["total"]==40,r
    print("Passed persistent masks, growth, shrink, combinations, deformations and undo.")
