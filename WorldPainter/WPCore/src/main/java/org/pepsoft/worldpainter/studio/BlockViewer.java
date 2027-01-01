package org.pepsoft.worldpainter.studio;

import java.io.*;
import java.nio.file.*;
import java.util.Base64;

/** Offline textured WebGL2 mesh. No network requests or external scripts. */
final class BlockViewer {
    static void write(Path path,BlockScene scene) throws IOException {
        int opaque=0, min=scene.high, max=scene.low;
        var buf=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(buf)) {
            for(var q:scene.quads) {
                var f=q.face();
                if(!f.water()) opaque++;
                min=Math.min(min,q.y());max=Math.max(max,q.y());
                for(int i=0;i<4;i++) {
                    out.writeShort(Math.round((q.x()+f.xyz()[i*3])*128));
                    out.writeShort((int)Math.round((BlockScene.y(q,i)-scene.low)*128));
                    out.writeShort(Math.round((q.z()+f.xyz()[i*3+2])*128));
                    out.writeShort(Math.round(f.uv()[i*2]*128));
                    out.writeShort(Math.round(f.uv()[i*2+1]*128));
                    out.writeShort(f.texture());
                    out.writeByte(q.light());
                }
            }
        }
        var atlas=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(atlas)) {
            for(int[] tex:scene.models.pixels) for(int c:tex) out.writeInt(c<<8 | c>>>24);
        }
        var encoder=Base64.getEncoder();
        String page=HTML.replace("@WET@",String.valueOf(!scene.models.frames.isEmpty())).replace("@ANIM@",scene.models.animation()).replace("@DATA@",encoder.encodeToString(buf.toByteArray())).replace("@PIXELS@",encoder.encodeToString(atlas.toByteArray()))
                .replace("@COUNT@",""+opaque).replace("@SPAN@",""+scene.span).replace("@X@",""+scene.x).replace("@Z@",""+scene.z)
                .replace("@BASE@",""+scene.low).replace("@MIN@",""+min).replace("@MAX@",""+max)
                .replace("@YAW@",""+scene.yaw).replace("@PITCH@",""+scene.pitch);
        Files.writeString(path,page,StandardOpenOption.CREATE_NEW);
    }

    private static final String HTML="""
<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>WorldPainter · Block inspection</title>
<style>
body{margin:0;overflow:hidden;background:linear-gradient(#aac9e2,#edf1e6);font:14px system-ui;color:#173042}
canvas{display:block;width:100vw;height:100vh;touch-action:none;cursor:grab}
header,footer{position:fixed;left:3vw;right:3vw;display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap;pointer-events:none}
header{top:4vh}footer{bottom:4vh}small{letter-spacing:.17em;font-weight:bold}h1{font-size:26px;margin:.3em 0}
label,button,footer span{border-radius:24px;border:1px solid #fff9;padding:10px 16px;background:#f7fafbed;color:inherit;font:inherit;pointer-events:auto}
input{vertical-align:middle;accent-color:#146760}button{cursor:pointer}output{display:inline-block;width:3em;text-align:right}
</style>
<canvas aria-label="3D block mesh from saved region files"></canvas>
<header><div><small>WORLDPAINTER &nbsp; / &nbsp; JAVA</small><h1>Block inspection</h1>@SPAN@ × @SPAN@ · X @X@ &nbsp; Z @Z@</div>
<button id="reset">Reset camera</button></header>
<footer><span id="help">Drag to orbit · Shift + drag to pan · Scroll to zoom</span>
<label>Top layer <input id="slice" type="range" min="@MIN@" max="@MAX@" value="@MAX@"><output>@MAX@</output></label></footer>
<script>
const canvas=document.querySelector('canvas'), gl=canvas.getContext('webgl2',{antialias:true});
if(!gl){document.querySelector('#help').textContent="WebGL 2 is required";throw Error("WebGL 2 unavailable")}
const bytes=s=>Uint8Array.from(atob(s),v=>v.charCodeAt(0)),raw=new DataView(bytes('@DATA@').buffer),tex=bytes('@PIXELS@');
const count=raw.byteLength/52,verts=new Float32Array(count*4*7),indices=new Uint32Array(count*6);
for(let i=0;i<count;i++){
 const base=i*4;indices.set([base,base+1,base+2,base,base+2,base+3],i*6);
 for(let j=0;j<4;j++){
  const k=base+j,p=k*13;
  for(let a=0;a<5;a++)verts[k*7+a]=raw.getInt16(p+a*2)/128;
  verts[k*7+5]=raw.getUint16(p+10);verts[k*7+6]=raw.getUint8(p+12)/255;
 }
}
const program=gl.createProgram();
function shader(type,src){
 const s=gl.createShader(type);gl.shaderSource(s,src);gl.compileShader(s);
 if(!gl.getShaderParameter(s,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(s));gl.attachShader(program,s);
}
shader(gl.VERTEX_SHADER,`#version 300 es
in vec3 point;in vec4 uv;out vec4 tc;out float level;
uniform vec4 view;uniform vec2 shift;
void main(){
 float a=view.x,b=view.y,h=point.y-float((@MIN@)+(@MAX@)-2*(@BASE@)+1)*.5;
 float x=point.x*cos(a)-point.z*sin(a),z=point.x*sin(a)+point.z*cos(a);
 gl_Position=vec4(vec2(x*view.z,(h*cos(b)-z*sin(b))*view.w)+shift,-(z*cos(b)+h*sin(b))/320.,1.);
 tc=uv;level=point.y+float(@BASE@);
}`);
shader(gl.FRAGMENT_SHADER,`#version 300 es
precision highp float;
in vec4 tc;in float level;uniform highp sampler2DArray palette;uniform float cutoff,tick;out vec4 color;
float animate(float layer){@ANIM@}
void main(){
 if(level>cutoff)discard;
 vec4 c=texture(palette,vec3(tc.xy/16.,animate(tc.z)));
 if(c.a<.31)discard;
 color=vec4(c.rgb*tc.w,c.a);
}`);
gl.linkProgram(program);if(!gl.getProgramParameter(program,gl.LINK_STATUS))throw Error(gl.getProgramInfoLog(program));gl.useProgram(program);
for(const [type,buf] of [[gl.ARRAY_BUFFER,verts],[gl.ELEMENT_ARRAY_BUFFER,indices]]){
 gl.bindBuffer(type,gl.createBuffer());gl.bufferData(type,buf,gl.STATIC_DRAW)
}
for(const [name,n,offset] of [['point',3,0],['uv',4,12]]){
 const l=gl.getAttribLocation(program,name);gl.enableVertexAttribArray(l);gl.vertexAttribPointer(l,n,gl.FLOAT,false,28,offset);
}
const t=gl.TEXTURE_2D_ARRAY;
gl.bindTexture(t,gl.createTexture());gl.texImage3D(t,0,gl.RGBA8,16,16,tex.length/1024,0,gl.RGBA,gl.UNSIGNED_BYTE,tex);
gl.texParameteri(t,gl.TEXTURE_MIN_FILTER,gl.NEAREST);gl.texParameteri(t,gl.TEXTURE_MAG_FILTER,gl.NEAREST);
gl.enable(gl.DEPTH_TEST);gl.depthFunc(gl.LEQUAL);gl.blendFunc(gl.SRC_ALPHA,gl.ONE_MINUS_SRC_ALPHA);
const uniform=n=>gl.getUniformLocation(program,n),slice=document.querySelector('#slice');
let yaw,pitch,zoom,dx,dy,drag;
function draw(){
 gl.uniform1f(uniform('tick'),Math.floor(performance.now()/100));
 gl.viewport(0,0,canvas.width,canvas.height);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
 const ratio=canvas.width/canvas.height,s=zoom*Math.min(1.33*ratio/@SPAN@,1.85/(@SPAN@*.82+(@MAX@-(@MIN@))*0.85));
 gl.uniform4f(uniform('view'),yaw,pitch,s/ratio,s);gl.uniform2f(uniform('shift'),dx,dy);
 gl.uniform1f(uniform('cutoff'),+slice.value+1.001);document.querySelector('output').textContent=slice.value;
 gl.disable(gl.BLEND);gl.drawElements(gl.TRIANGLES,@COUNT@*6,gl.UNSIGNED_INT,0);
 gl.enable(gl.BLEND);gl.drawElements(gl.TRIANGLES,(count-@COUNT@)*6,gl.UNSIGNED_INT,@COUNT@*24);
}
function reset(){yaw=@YAW@;pitch=@PITCH@;zoom=1;dx=dy=0;slice.value=slice.max;draw()}
function resize(){canvas.width=innerWidth*devicePixelRatio;canvas.height=innerHeight*devicePixelRatio;draw()}
canvas.onpointerdown=e=>{drag=e;canvas.setPointerCapture(e.pointerId)};
canvas.onpointermove=e=>{
 if(!drag)return;let x=e.clientX-drag.clientX,y=e.clientY-drag.clientY;
 if(e.shiftKey){dx+=2*x/innerWidth;dy-=2*y/innerHeight}else{yaw+=x*.007;pitch=Math.max(-1.5,Math.min(1.56,pitch+y*.007))}
 drag=e;draw()
};
canvas.onlostpointercapture=()=>drag=null;
canvas.onwheel=e=>{zoom=Math.max(.25,Math.min(20,zoom*Math.exp(-e.deltaY*.001)));draw()};
document.querySelector('#reset').onclick=reset;slice.oninput=draw;window.onresize=resize;reset();resize();if(@WET@)setInterval(()=>{if(!document.hidden)draw()},100);
</script></html>
""";
}
