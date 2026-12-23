import dk.xam.ghostty.javafx.KittyPng;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.imageio.ImageIO;
import javafx.application.Platform;
import javafx.scene.text.Font;

/** Same image content and placements for both engines. No PTY; see README for timing boundaries. */
public class KittyBench {
    static final String HOME = "\033[H", END = "\033\\", DELETE = "\033_Ga=d,d=A,q=2" + END;
    static final byte[] EMPTY = new byte[0];

    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.US_ASCII); }

    static String image(int w, int h, boolean png, int id, int cols, int rows, int phase) throws Exception {
        var raster = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        var data = new ByteArrayOutputStream();
        for (int y=0; y<h; y++) for (int x=0; x<w; x++) {
            int r=(x+phase*127)&255, g=y&255, b=(x^y)&255;
            raster.setRGB(x,y,0xff000000 | r<<16 | g<<8 | b);
            if (!png) { data.write(r); data.write(g); data.write(b); data.write(255); }
        }
        if (png) ImageIO.write(raster, "png", data);
        String payload=Base64.getEncoder().encodeToString(data.toByteArray());
        var cmd=new StringBuilder("\033_Ga=T,q=2,C=1,i="+id+",p=1,c="+cols+",r="+rows+
                (png ? ",f=100" : ",f=32,s="+w+",v="+h)+",");
        for (int pos=0; pos<payload.length(); pos+=4096) {
            if (pos>0) cmd.append("\033_G");
            int end=Math.min(payload.length(),pos+4096);
            cmd.append(end==payload.length() ? "m=0;" : "m=1;").append(payload,pos,end).append(END);
        }
        return cmd.toString();
    }

    static Replay.Pane open() throws Exception {
        var pane = new Replay.Pane();
        if (pane.vt != null) pane.vt.graphics().setStorageLimit(64L << 20);
        pane.feed(bytes("\033[?25l\033[2;38r"));
        return pane;
    }

    static void measure(String title, int count, byte[] setup, byte[] a, byte[] b, int n) throws Exception {
        var panes=new ArrayList<Replay.Pane>();
        try {
            for (int i=0; i<count; i++) {
                var p=open();
                panes.add(p);
                p.snapshot();
                int blank=Replay.signature(p.pixels);
                p.feed(setup);
                p.snapshot();
                if (setup.length>0 && Replay.signature(p.pixels)==blank)
                    throw new AssertionError(title+": setup invisible");
            }
            var p=panes.getFirst();
            long[] times=new long[n], submitted=new long[n];
            long alloc=0, cpuStart=0;
            int last=Replay.signature(p.pixels);
            for (int i=-6; i<n; i++) {
                byte[] frame=(i&1)==0 ? a : b;
                if (i==0) cpuStart=Replay.os.getProcessCpuTime();
                long allocated=Replay.threads.getCurrentThreadAllocatedBytes();
                long start=System.nanoTime();
                for(var pane:panes) {
                    if (title.equals("resize")) pane.resize((i&1)==0 ? 110 : 120,40);
                    pane.feed(frame);
                }
                long split=System.nanoTime();
                long used=Replay.threads.getCurrentThreadAllocatedBytes()-allocated;
                for(var pane:panes) pane.snapshot();
                long end=System.nanoTime();
                if(i<0) {
                    int hash=Replay.signature(p.pixels);
                    if (hash==last && i>-6) throw new AssertionError(title+": unchanged frame");
                    last=hash;
                } else {
                    submitted[i]=split-start;
                    times[i]=end-start;
                    alloc+=used;
                }
            }
            double cpu=(Replay.os.getProcessCpuTime()-cpuStart)/1e6/n;
            Arrays.sort(times);
            Arrays.sort(submitted);
            System.out.printf(Locale.ROOT,"%s %-14s %dx%d n=%d submit=%.3f alloc=%d median=%.3f p95=%.3f cpu=%.3f%n",
                    Replay.engine,title,p.cw,p.ch,n,submitted[n/2]/1e6,alloc/n,
                    times[n/2]/1e6,times[(int)Math.ceil(n*.95)-1]/1e6,cpu);
        } finally { panes.forEach(Replay.Pane::close); }
    }

    static void run(int n) throws Exception {
        byte[] a=bytes("\033[38;1H"+"A".repeat(90)), b=bytes("\033[38;1H"+"X".repeat(90));
        byte[] photo=bytes("\033[6;1H"+image(640,360,true,1,80,24,0));
        measure("text",1,EMPTY,a,b,n);
        measure("static",1,photo,a,b,n);
        measure("scroll",1,photo,bytes("\033[1S"),bytes("\033[1T"),n);
        measure("resize",1,photo,EMPTY,EMPTY,n);
        var grid=new StringBuilder();
        var shared=new StringBuilder();
        for(int i=1;i<=100;i++) {
            String pos="\033["+((i-1)/10*3+3)+";"+((i-1)%10*9+1)+"H";
            String tile=image(64,48,false,i,8,3,0);
            grid.append(pos).append(tile);
            shared.append(pos).append(i==1 ? tile : "\033_Ga=p,i=1,p="+i+",q=2,C=1,c=8,r=3"+END);
        }
        byte[] up=bytes("\033[1S"),down=bytes("\033[1T");
        measure("100-images",1,bytes(grid.toString()),up,down,n);
        measure("100-placements",1,bytes(shared.toString()),up,down,n);
        measure("delete-readd",1,EMPTY,photo,bytes(DELETE),n);
        measure("four-scroll",4,photo,up,down,n);
        for(boolean png:new boolean[]{false,true}) {
            byte[] x=bytes(HOME+image(1920,1080,png,42,110,36,0));
            byte[] y=bytes(HOME+image(1920,1080,png,42,110,36,1));
            measure(png?"png1080":"rgba1080",1,EMPTY,x,y,n);
        }
    }

    public static void main(String[] args) throws Exception {
        Replay.engine=args[0];
        int n=args.length>1 ? Integer.parseInt(args[1]) : 30;
        if (n<2 || !Set.of("ours","upstream").contains(Replay.engine)) throw new IllegalArgumentException();
        KittyPng.install();
        Platform.startup(() -> Replay.font=Font.font(System.getenv().getOrDefault("FONT","Menlo"),16));
        try {
            Replay.fx(() -> {run(n); return null;});
            var refs=new ArrayList<WeakReference<Object>>();
            Replay.collect(refs);
            var heap=java.lang.management.ManagementFactory.getMemoryMXBean();
            long before=heap.getHeapMemoryUsage().getUsed();
            byte[] photo=bytes(image(640,360,true,1,80,24,0));
            for(int i=0;i<30;i++) Replay.fx(() -> {
                try(var pane=open()) {
                    pane.feed(photo);
                    pane.snapshot();
                    refs.add(new WeakReference<>(pane.node()));
                }
                return null;
            });
            System.out.printf("%s retained=%d/30 heapDeltaKiB=%+d%n",Replay.engine,Replay.collect(refs),
                    (heap.getHeapMemoryUsage().getUsed()-before)/1024);
        } finally { Platform.exit(); }
    }
}
