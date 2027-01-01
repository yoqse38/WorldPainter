"""Author a harbour through the shipped stdio MCP. Run from the repository root with a fresh name."""
import json
import pathlib
import subprocess
import sys

name = sys.argv[1]
root = pathlib.Path(".local")
config = json.loads((root/"mcp.json").read_text(encoding="utf-8-sig"))["mcpServers"]["worldpainter"]
server = subprocess.Popen(["java", "-Xmx4g", *config["args"]], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, stderr=open(root/(name+".log"), "w"), text=True)
steps = []


def call(tool, **args):
    request = dict(jsonrpc="2.0", id=1, method="tools/call", params=dict(name=tool, arguments=args))
    server.stdin.write(json.dumps(request)+"\n")
    server.stdin.flush()
    result = json.loads(server.stdout.readline())["result"]
    text = result["content"][0]["text"]
    if result["isError"]:
        raise RuntimeError((tool, text[:500]))
    if tool != "voxel_batch":
        print(tool, text[:350], flush=True)
    return json.loads(text)


def grade(radius, blend, terrain, *points, biome=1):
    call("grade_path", points=[dict(x=x, y=y, z=z) for x,y,z in points],
         radius=radius, blend=blend, terrain=terrain, biome=biome)


def box(block, x, y, z, u=None, v=None, w=None, action="BOX"):
    steps.append(dict(action=action, block=block, x=x, y=y, z=z,
                      x2=x if u is None else u, y2=y if v is None else v, z2=z if w is None else w))


def ring(block, x, z, r, y, top, action="TUBE"):
    box(block,x-r,y,z-r,x+r,top,z+r,action)


def flag(x,y,z,colour):
    box("dark_oak_fence",x,y,z,x,y+5,z)
    box(colour+"_wool",x+1,y+4,z,x+4,y+5,z)
    box("white_wool",x+4,y+3,z,x+6,y+4,z)


def cottage(x,z,roof,wall):
    box("cobblestone",x-5,68,z-4,x+5,68,z+4)
    box(wall,x-5,69,z-4,x+5,73,z+4,"WALLS")
    for a in (-5,-2,2,5):
        for b in (-4,4):
            box("stripped_dark_oak_log",x+a,69,z+b,x+a,74,z+b)
    for b in (-4,4):
        for a in (-4,3):
            box("light_blue_stained_glass",x+a,70,z+b,x+a+1,71,z+b)
        box("air",x,69,z+b,x,71,z+b)
    for a in (-5,5):
        box("glass",x+a,70,z-2,x+a,71,z+2)
    for i in range(7):
        for sign in (-1,1):
            a=x+sign*(6-i)
            box(roof,a,74+i,z-5,a,74+i,z+5)
            if i<6:
                box("spruce_planks",a,73+i,z-5,a,73+i,z+5)
                box(wall,x-5+i,74+i,z+sign*4,x+5-i,74+i,z+sign*4)
    box("bricks",x+3,69,z-2,x+4,80,z-1)
    box("stone_bricks",x+3,81,z-2,x+4,81,z-1)
    box("glowstone",x,73,z)
    box("oak_planks",x-1,68,z+5,x+1,68,z+6)


def build():
    call("create_world", size=1000, seed=3472, mountains=125, erosion=5,
         assets=True, roads=False, settlements=False, name=name)
    grade(56,55,"grass",(-21,68,1),(80,68,5))
    grade(23,35,"grass",(-47,72,49),(-57,77,97))
    grade(13,26,"sand",(45,57,-24),(43,56,32),(68,55,86),(137,54,143),(194,54,176),biome=7)
    grade(19,15,"grass",(83,68,5))
    grade(2,3,"gravel",(-65,68,-12),(-38,68,-8),(-14,68,1),(17,68,1))
    grade(2,3,"gravel",(70,68,1),(83,68,1),(98,68,9))
    grade(2,5,"gravel",(-14,68,1),(-28,68,22),(-47,72,49))
    grade(2,4,"gravel",(-13,68,1),(-8,68,-25),(-24,68,-39))
    grade(1,3,"gravel",(-55,68,-11),(-55,68,-7),(-36,68,-7),(-21,68,-4),(-5,68,-2),(3,68,-5))
    grade(1,3,"gravel",(-7,68,8),(-7,68,1),(10,68,1),(10,68,8))
    grade(1,3,"gravel",(12,68,1),(15,68,12),(17,68,23))
    grade(1,3,"gravel",(-47,72,49),(-47,72,60))
    for x,z in [(-50,17),(-21,-28),(-49,-29)]:
        call("generate_farm",x=x,z=z,width=21,length=15)
    call("checkpoint", name=name)
    # Stone arched viaduct, recessed spans and timber parapets
    for x in range(14,74):
        y=68+min(3,(x-14)//4,(73-x)//4)
        d=min(abs(x-p) for p in (17,30,43,56,69))
        box("stone_bricks",x,54 if d<=1 else y-max(1,6-d),-2,x,y-1,4)
        box("spruce_planks",x,y,-2,x,y,4)
        for z in (-2,4):
            box("cobblestone_wall[up=true,east=low,west=low,north=none,south=none,waterlogged=false]",x,y+1,z)
            if d==0:
                box("polished_andesite",x,y,z,x,y+2,z)
                box("sea_lantern",x,y+3,z)
    for i,(x,z) in enumerate([(-55,-16),(-37,-17),(-21,-12),(3,-11),(-7,14),(10,14)]):
        cottage(x,z,["dark_prismarine","bricks","deepslate_tiles"][i%3],
                ["white_terracotta","calcite","smooth_sandstone"][i%3])
    # Lantern headland
    x,z=85,-9
    for r,y,h,b in [(9,68,69,"stone_bricks"),(7,70,71,"andesite"),(6,72,78,"calcite"),
                    (6,79,81,"red_terracotta"),(5,82,88,"calcite"),(5,89,91,"red_terracotta"),
                    (4,92,98,"calcite"),(6,99,100,"deepslate_bricks"),(4,101,105,"glass")]:
        ring(b,x,z,r,y,h,"CYLINDER" if y in (68,70,99) else "TUBE")
    ring("dark_prismarine",x,z,6,106,112,"CONE")
    ring("sea_lantern",x,z,2,101,105,"CYLINDER")
    ring("dark_oak_fence",x,z,6,101,101)
    for a in (-3,3):
        for b in (-3,3):
            box("dark_oak_log",x+a,101,z+b,x+a,106,z+b)
    for y in (75,84,94):
        box("light_blue_stained_glass",x,y,z+6-(y-75)//9,x,y+1,z+6-(y-75)//9)
    box("air",x-1,72,z+6,x+1,75,z+6)
    flag(x,113,z,"red")
    # Windmill with four offset canvas sails
    x,z=-47,49
    ring("stone_bricks",x,z,7,72,74,"CYLINDER")
    ring("smooth_sandstone",x,z,6,75,86)
    ring("dark_oak_planks",x,z,7,87,88,"CYLINDER")
    ring("dark_prismarine",x,z,7,89,98,"CONE")
    box("spruce_log",x,87,z,x,87,z+10)
    for dx,dy in ((1,0),(0,1),(-1,0),(0,-1)):
        for t in range(1,13):
            a,b=x+t*dx-(t//4)*dy,87+t*dy+(t//4)*dx
            box("dark_oak_planks",a,b,z+9)
            if t>2:
                for w in (1,2,3):
                    box("white_wool" if t<12 else "cyan_wool",a-w*dy,b+w*dx,z+9)
    box("air",x-1,75,z+6,x+1,78,z+6)
    for i in range(3):
        box("cobblestone",x-1,72,z+7+i,x+1,74-i,z+7+i)
    # Pollarded avenues by the market and a small orchard behind the mill.
    for i,(a,b) in enumerate([(-63,-5),(-45,-4),(-31,-2),(-20,6),(-14,15),
                              (1,9),(4,-21),(10,-25),(-20,23),(-15,29),(-10,31),
                              (-5,33),(0,32),(5,30),(76,9),(86,11),(92,4),(95,-4)]):
        h=73+i%3
        box("oak_log",a,66,b,a,h,b)
        for dx,dz in ((0,0),(2,-1),(-1,2),(-2,-1)):
            c=h+(2 if dx==0 else 0)
            box("oak_leaves[persistent=true,distance=1]",a+dx-2,c-2,b+dz-2,a+dx+2,c+2,b+dz+2,"ELLIPSOID")
        box("oak_log",a,h-3,b,a,h,b)
    for a,b in [(-30,-7),(-12,3),(5,-2),(14,7),(76,4),(94,3)]:
        box("stone_bricks",a,68,b,a,69,b)
        box("spruce_fence",a,70,b,a,72,b)
        box("sea_lantern",a,73,b)
        box("dark_oak_slab[type=bottom]",a,74,b)
    # Mooring stages and boathouse steps
    for x in (23,28,33,38):
        box("spruce_log",x,54,21,x,65,21)
        box("spruce_log",x,54,26,x,65,26)
    box("oak_planks",22,64,21,39,64,26)
    for i in range(5):
        box("spruce_planks",17+i,59,22,17+i,68-i,25)
    print(len(steps),"voxel operations",flush=True)
    for i in range(0,len(steps),16):
        call("voxel_batch",steps=steps[i:i+16])
    call("blueprint_save",name=name+"Beacon",x=76,y=68,z=-18,x2=94,y2=118,z2=0)
    call("export_minecraft",name=name,volumetric=True,includeVoxels=True,
         entities=[dict(id="villager",x=0,y=69,z=1,customName="Quay keeper")])


try:
    build()
finally:
    server.stdin.close()
    server.wait()
