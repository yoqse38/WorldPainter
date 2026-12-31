package org.pepsoft.worldpainter.studio;

import java.nio.file.*;
import java.io.*;
import java.util.*;

/** Single-file WebGL viewer with a regular triangulated elevation grid. */
final class Orbit {
    static void save(Path file,float[] heights,int[] colors,int n,int size) throws IOException {
        int side=Math.min(n,255);
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            for(int j=0;j<side;j++) for(int i=0;i<side;i++) {
                int p=(i*(n-1)/(side-1))+n*(j*(n-1)/(side-1));
                out.writeShort(Math.round(Math.max(-512,Math.min(1500,heights[p]))*16));
                out.writeByte(colors[p]>>16);out.writeByte(colors[p]>>8);out.writeByte(colors[p]);
            }
        }
        Files.writeString(file,HTML.replace("@GRID@",Base64.getEncoder().encodeToString(bytes.toByteArray()))
                .replace("@N@",Integer.toString(side)).replace("@SIZE@",Integer.toString(size)),StandardOpenOption.CREATE_NEW);
    }

    private static final String HTML="""
<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Terrain study · WorldPainter</title>
<style>
body{margin:0;overflow:hidden;background:linear-gradient(#c8dce5,#f9f6ed);color:#1f3944;font:15px system-ui}
canvas{width:100vw;height:100vh;display:block;touch-action:none;cursor:grab}
header,footer{position:fixed;left:4vw;right:4vw;display:flex;align-items:center;justify-content:space-between;gap:18px;flex-wrap:wrap;pointer-events:none}
header{top:4vh}footer{bottom:4vh}small{font-weight:700;letter-spacing:2px}h1{font:500 clamp(25px,4vw,50px) Georgia;margin:6px 0}
button,label{border:1px solid #9baeb2;background:#ffffffa6;color:inherit;padding:10px 16px;border-radius:24px;pointer-events:auto;font:inherit}
button{cursor:pointer}input{vertical-align:middle;accent-color:#216367;width:105px}
</style>
<canvas aria-label="Rotatable 3D terrain"></canvas><header><div><small>WORLDPAINTER &nbsp; / &nbsp; RELIEF</small><h1>Terrain study</h1>@SIZE@ × @SIZE@ blocks</div><button id="reset">Reset view</button></header>
<footer><span id="hint">Drag to orbit · Scroll to zoom</span><label>Elevation <input type="range" min="0.3" max="3" step="0.1" value="1.4" id="elevation"></label></footer>
<script>
const canvas=document.querySelector('canvas'),gl=canvas.getContext('webgl',{alpha:true,antialias:true});
if(!gl){document.getElementById('hint').textContent='This viewer requires WebGL';throw Error('WebGL unavailable')}
const n=@N@,size=@SIZE@,raw=Uint8Array.from(atob('@GRID@'),s=>s.charCodeAt(0)),data=new DataView(raw.buffer);
const verts=[],tris=[];
for(let j=0;j<n;j++)for(let i=0;i<n;i++){
 const p=j*n+i,b=p*5;
 verts.push(i/(n-1)-.5,(data.getInt16(b)/16-64)/size,j/(n-1)-.5,raw[b+2]/255,raw[b+3]/255,raw[b+4]/255);
 if(i<n-1&&j<n-1)tris.push(p,p+n,p+1,p+1,p+n,p+n+1)
}
const program=gl.createProgram();
function shader(type,code){
 const s=gl.createShader(type);gl.shaderSource(s,code);gl.compileShader(s);
 if(!gl.getShaderParameter(s,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(s));
 gl.attachShader(program,s)
}
shader(gl.VERTEX_SHADER,`
attribute vec3 p,c; varying vec3 color; uniform vec4 view; uniform float ratio;
void main(){
 float a=view.x,b=view.y,x=p.x*cos(a)-p.z*sin(a),z=p.x*sin(a)+p.z*cos(a);
 float y=p.y*view.w;
 gl_Position=vec4(x*view.z/ratio,(y*cos(b)-z*sin(b))*view.z-.12,-(z*cos(b)+y*sin(b))*.45,1.);
 color=c;
}`);
shader(gl.FRAGMENT_SHADER,'precision mediump float; varying vec3 color;void main(){gl_FragColor=vec4(color,1.);}');
gl.linkProgram(program);if(!gl.getProgramParameter(program,gl.LINK_STATUS))throw Error(gl.getProgramInfoLog(program));
gl.useProgram(program);gl.enable(gl.DEPTH_TEST);
for(let [type,buf] of [[gl.ARRAY_BUFFER,new Float32Array(verts)],[gl.ELEMENT_ARRAY_BUFFER,new Uint16Array(tris)]]){
 gl.bindBuffer(type,gl.createBuffer());gl.bufferData(type,buf,gl.STATIC_DRAW)
}
for(let [name,offset] of [['p',0],['c',12]]){
 let loc=gl.getAttribLocation(program,name);gl.enableVertexAttribArray(loc);gl.vertexAttribPointer(loc,3,gl.FLOAT,false,24,offset)
}
let yaw=.42,pitch=.67,zoom=1,drag=null;const range=document.querySelector('input');
function draw(){
 const ratio=canvas.width/canvas.height;
 gl.viewport(0,0,canvas.width,canvas.height);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
 gl.uniform4f(gl.getUniformLocation(program,'view'),yaw,pitch,Math.min(1.55,ratio*1.34)*zoom,+range.value);
 gl.uniform1f(gl.getUniformLocation(program,'ratio'),ratio);gl.drawElements(gl.TRIANGLES,tris.length,gl.UNSIGNED_SHORT,0)
}
function resize(){canvas.width=innerWidth*devicePixelRatio;canvas.height=innerHeight*devicePixelRatio;draw()}
canvas.onpointerdown=e=>{canvas.setPointerCapture(e.pointerId);drag=e};
canvas.onpointermove=e=>{if(!drag)return;yaw+=(e.clientX-drag.clientX)*.008;pitch=Math.max(.05,Math.min(1.57,pitch+(e.clientY-drag.clientY)*.007));drag=e;draw()};
canvas.onlostpointercapture=()=>drag=null;
canvas.onwheel=e=>{zoom=Math.max(.4,Math.min(6,zoom*Math.exp(-e.deltaY*.001)));draw()};
document.getElementById('reset').onclick=()=>{yaw=.42;pitch=.67;zoom=1;range.value=1.4;draw()};
range.oninput=draw;window.onresize=resize;resize();
</script></html>
""";
}
