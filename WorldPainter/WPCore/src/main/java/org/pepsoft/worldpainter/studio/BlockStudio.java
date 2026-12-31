package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pepsoft.worldpainter.Dimension;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import static org.pepsoft.worldpainter.studio.Voxels.*;

/** Local editor for a block workspace independent of the surface document. */
public final class BlockStudio extends JFrame {
    private final Voxels model;
    private final ObjectMapper json=new ObjectMapper();
    private final JTextField block=new JTextField("stone_bricks"), second=new JTextField("grass_block"),
            mask=new JTextField(), name=new JTextField("Tower");
    private final JComboBox<Voxels.Action> action=new JComboBox<>(Voxels.Action.values());
    private final JComboBox<String> symmetry=new JComboBox<>(new String[]{"NONE","X","Z"});
    private final JCheckBox skip=new JCheckBox("Skip air",true), cut=new JCheckBox("Hide above Y");
    private final JSpinner x=num(0),y=num(0),z=num(0),u=num(6),v=num(4),w=num(6),
            dx=num(8),dy=num(0),dz=num(0),copies=num(1),density=num(50),seed=num(0);
    private final JLabel status=new JLabel("Left click places • Right erases • Shift picks • Ctrl sets end corner • Wheel zooms");
    private final CanvasView view=new CanvasView();

    public BlockStudio(Dimension terrain) {
        super("Block Studio   /   XYZ · Y up");
        model=new Voxels(Path.of(System.getProperty("studio.library","blueprints")),terrain);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if(model.blocks.isEmpty() || JOptionPane.showConfirmDialog(BlockStudio.this,
                        "Close this workspace? Only saved blueprints persist.","Block Studio",
                        JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION) dispose();
            }
        });
        JPanel side=new JPanel(new GridLayout(0,1,2,4));
        side.setBorder(BorderFactory.createEmptyBorder(10,10,10,10));
        side.add(new JLabel("BLOCK STATE   /   destination mask"));
        side.add(row(block,mask));
        side.add(new JLabel("START   X      Y      Z     •     working layer"));
        side.add(row(x,y,z));
        side.add(new JLabel("END   X      Y      Z     •     inclusive"));
        side.add(row(u,v,w));
        side.add(row(action,symmetry));
        side.add(new JLabel("OFFSET   X      Y      Z"));
        side.add(row(dx,dy,dz));
        side.add(row(new JLabel("Copies"),copies,skip));
        side.add(row(new JLabel("Second"),second));
        side.add(row(new JLabel("Noise %"),density,new JLabel("Seed"),seed));
        side.add(row(button("Preview",()->run("voxel_preview",args())),button("Apply",()->run("voxel_apply",args()))));
        side.add(row(button("Undo",()->run("voxel_undo",args())),button("Redo",()->run("voxel_redo",args()))));
        side.add(new JLabel("BLUEPRINT   /   .schem"));
        side.add(name);
        side.add(row(button("Save box",()->run("blueprint_save",args())),button("Library",this::library)));
        side.add(button("Paste at start",()->run("voxel_apply",args().put("action","PASTE"))));
        side.add(row(button("Layer −",()->y.setValue(Math.max(-4096,value(y)-1))),
                button("Layer +",()->y.setValue(Math.min(4096,value(y)+1)))));
        side.add(row(button("Turn 90°",()->{view.turn++;view.repaint();}),cut));
        side.add(button("Centre view on start",()->{view.cx=value(x);view.cy=value(y);view.cz=value(z);view.repaint();}));
        for(JSpinner input:List.of(x,y,z,u,v,w)) input.addChangeListener(e->view.repaint());
        cut.addActionListener(e->view.repaint());
        add(new JScrollPane(side),BorderLayout.WEST);
        add(view);
        status.setBorder(BorderFactory.createEmptyBorder(8,12,8,12));
        add(status,BorderLayout.SOUTH);
        setSize(1120,800);
        setLocationByPlatform(true);
    }

    private static JSpinner num(int n) { return new JSpinner(new SpinnerNumberModel(n,-4096,4096,1)); }
    private static int value(JSpinner n) { return (Integer)n.getValue(); }
    private static JPanel row(Component... items) {
        JPanel p=new JPanel(new GridLayout(1,items.length,4,0));
        for(Component item:items) p.add(item);
        return p;
    }
    private static JButton button(String title,Runnable task) {
        JButton b=new JButton(title);
        b.addActionListener(e->task.run());
        return b;
    }

    private ObjectNode args() {
        ObjectNode a=json.createObjectNode().put("action",action.getSelectedItem().toString())
                .put("x",value(x)).put("y",value(y)).put("z",value(z))
                .put("x2",value(u)).put("y2",value(v)).put("z2",value(w))
                .put("dx",value(dx)).put("dy",value(dy)).put("dz",value(dz))
                .put("copies",value(copies)).put("density",value(density)).put("seed",value(seed))
                .put("block",block.getText().trim()).put("second",second.getText().trim())
                .put("symmetry",symmetry.getSelectedItem().toString()).put("skipAir",skip.isSelected())
                .put("name",name.getText().trim());
        if(!mask.getText().isBlank()) a.put("mask",mask.getText().trim());
        return a;
    }

    private void run(String tool,ObjectNode a) {
        try {
            var result=json.valueToTree(model.run(tool,a));
            status.setText((tool.equals("blueprint_save")?"Saved "+name.getText()+".schem":
                    (tool.equals("voxel_preview")?"Preview • ":"")+"Changed "+result.path("changed").asInt())
                    +"    /    "+model.blocks.size()+" blocks in workspace");
            view.repaint();
        } catch(Exception ex) { status.setText("Cannot apply • "+ex); }
    }

    private void library() {
        try {
            var names=(List<?>)model.run("blueprint_list",args());
            if(names.isEmpty()) { status.setText("No schematics found. Select a box and save it first."); return; }
            var selected=JOptionPane.showInputDialog(this,"Choose a blueprint","Library",
                    JOptionPane.PLAIN_MESSAGE,null,names.toArray(),names.get(0));
            if(selected!=null) name.setText(selected.toString());
        } catch(Exception ex) { status.setText(ex.toString()); }
    }

    private record Face(Polygon shape,P block,P neighbour) {}
    private final class CanvasView extends JPanel {
        private int scale=22,turn,cx,cy,cz;
        private final BlockTextures textures=new BlockTextures();
        private final List<Face> faces=new ArrayList<>();

        CanvasView() {
            setBackground(new Color(0x17212e));
            addMouseWheelListener(e->{scale=Math.max(3,Math.min(72,scale-e.getWheelRotation()*2));repaint();});
            addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    int a=e.getX()-getWidth()/2,b=e.getY()-getHeight()/2+(value(y)-cy)*scale;
                    P p=world((int)Math.floor((b+a*.5)/scale),(int)Math.floor((b-a*.5)/scale),value(y));
                    for(int i=faces.size()-1;i>=0;i--) {
                        Face f=faces.get(i);
                        if(f.shape.contains(e.getPoint())) {
                            p=e.isShiftDown() || e.isControlDown() || SwingUtilities.isRightMouseButton(e)?f.block:f.neighbour;
                            break;
                        }
                    }
                    if(Math.max(Math.abs(p.x()),Math.max(Math.abs(p.y()),Math.abs(p.z())))>4096) return;
                    if(e.isControlDown()) {u.setValue(p.x());v.setValue(p.y());w.setValue(p.z());return;}
                    x.setValue(p.x()); y.setValue(p.y()); z.setValue(p.z());
                    if(e.isShiftDown()) {
                        if(!model.get(p).equals(AIR)) block.setText(model.get(p));
                        return;
                    }
                    run("voxel_apply",args().put("action",SwingUtilities.isRightMouseButton(e)?"ERASE":"BOX")
                            .put("x2",p.x()).put("y2",p.y()).put("z2",p.z()).put("copies",1));
                }
            });
        }

        private P world(int i,int k,int j) {
            for(int t=0;t<(turn&3);t++) { int q=i;i=k;k=-q-1; }
            return new P(cx+i,j,cz+k);
        }

        private Point project(int i,int j,int k) {
            return new Point(getWidth()/2+(i-k)*scale,getHeight()/2+(i+k)*scale/2-(j-cy)*scale);
        }

        private void face(Graphics g,P p,P n,Color c,Point... vertices) {
            Polygon poly=new Polygon();
            for(Point q:vertices) poly.addPoint(q.x,q.y);
            if(!textures.draw(g,model.get(p),p.y()!=n.y(),p.y()!=n.y()?0:p.x()!=n.x()?80:44,vertices)) {
                g.setColor(c);g.fillPolygon(poly);
            }
            g.setColor(new Color(0x26313c));g.drawPolygon(poly);
            faces.add(new Face(poly,p,n));
        }

        private Point along(Point from,Point to,double t) {
            return new Point((int)Math.round(from.x+(to.x-from.x)*t),(int)Math.round(from.y+(to.y-from.y)*t));
        }

        private void drawSelection(Graphics g) {
            Point[] corners=new Point[8];
            for(int n=0;n<8;n++) {
                int i=((n&1)==0?Math.min(value(x),value(u)):Math.max(value(x),value(u))+1)-cx;
                int j=(n&2)==0?Math.min(value(y),value(v)):Math.max(value(y),value(v))+1;
                int k=((n&4)==0?Math.min(value(z),value(w)):Math.max(value(z),value(w))+1)-cz;
                for(int t=0;t<(turn&3);t++) {int q=i;i=-k;k=q;}
                corners[n]=project(i,j,k);
            }
            g.setColor(new Color(99,222,240,160));
            for(int n=0;n<8;n++) for(int bit:new int[]{1,2,4}) {
                if((n&bit)==0) {
                    Point p=corners[n],q=corners[n|bit];
                    g.drawLine(p.x,p.y,q.x,q.y);
                }
            }
        }

        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            faces.clear();
            g.setColor(new Color(0x324357));
            int layer=value(y);
            for(int i=-32;i<=32;i++) {
                Point a=project(i,layer,-32),b=project(i,layer,32),c=project(-32,layer,i),d=project(32,layer,i);
                g.drawLine(a.x,a.y,b.x,b.y);g.drawLine(c.x,c.y,d.x,d.y);
            }
            List<P> visible=new ArrayList<>();
            for(P p:model.blocks.keySet()) {
                if(cut.isSelected() && p.y()>layer) continue;
                int i=p.x()-cx,k=p.z()-cz;
                for(int t=0;t<(turn&3);t++) {int q=i;i=-k-1;k=q;}
                Point q=project(i,p.y(),k);
                if(q.x>=-scale && q.x<=getWidth()+scale && q.y>=-scale && q.y<=getHeight()+scale) visible.add(new P(i,p.y(),k));
            }
            visible.sort(Comparator.comparingInt(p->p.x()+p.y()+p.z()));
            for(P pos:visible) {
                int i=pos.x(),j=pos.y(),k=pos.z();
                P p=world(i,k,j), east=world(i+1,k,j),south=world(i,k+1,j),top=p.add(0,1,0);
                String s=model.get(p);
                Color color=Color.getHSBColor((s.hashCode()&255)/256f,.38f,.93f);
                Point a=project(i,j+1,k),b=project(i+1,j+1,k),c=project(i+1,j+1,k+1),d=project(i,j+1,k+1);
                Point bottom=project(i+1,j,k+1);
                if(Voxels.crop(s)) {
                    for(double f:new double[]{.25,.75}) {
                        for(Point[] edge:new Point[][]{{a,b,d,c},{a,d,b,c}}) {
                            Point l=along(edge[0],edge[1],f),r=along(edge[2],edge[3],f);
                            Point[] plane={l,r,new Point(r.x,r.y+scale),new Point(l.x,l.y+scale)};
                            if(!textures.draw(g,s,false,0,plane)) {
                                g.setColor(new Color(0xd7ae51));
                                g.drawLine(l.x,l.y,l.x,l.y+scale);
                            }
                            Polygon target=new Polygon();
                            for(Point vertex:plane) target.addPoint(vertex.x,vertex.y);
                            faces.add(new Face(target,p,top));
                        }
                    }
                    continue;
                }
                if(!model.blocks.containsKey(east)) face(g,p,east,color.darker().darker(),b,c,bottom,project(i+1,j,k));
                if(!model.blocks.containsKey(south)) face(g,p,south,color.darker(),d,c,bottom,project(i,j,k+1));
                if(!model.blocks.containsKey(top) || cut.isSelected() && j==layer) face(g,p,top,color,a,b,c,d);
            }
            drawSelection(g);
            g.setColor(Color.WHITE);
            g.drawString("Y "+layer+"    •    "+model.blocks.size()+" blocks    •    "+((turn&3)*90)+"°",18,26);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(()->new BlockStudio(null).setVisible(true));
    }
}
