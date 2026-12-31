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
    assert len(replies[1]["result"]["tools"]) == 9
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
