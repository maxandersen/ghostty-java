import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.javafx.TerminalView;
import io.github.vlaaad.ghosttyfx.Terminal;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.image.WritableImage;
import javafx.scene.text.Font;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public class Replay {
    static String engine;
    static final int COLS = 120, ROWS = 40;
    static final com.sun.management.ThreadMXBean threads =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    static final com.sun.management.OperatingSystemMXBean os =
            (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    static final byte[] RESET = "\033c".getBytes();
    static Font font;

    // Do not capture the pane in the fake transport: upstream's worker owns the transport.
    static Terminal idle(CountDownLatch closed) {
        return new Terminal() {
            public InputStream output() {
                return new InputStream() {
                    public int read() throws IOException {
                        try { closed.await(); } catch (InterruptedException e) { throw new IOException(e); }
                        return -1;
                    }
                };
            }
            public OutputStream input() { return OutputStream.nullOutputStream(); }
            public void close() { closed.countDown(); }
        };
    }

    static class Pane implements AutoCloseable {
        GhosttyTerminal vt;
        TerminalView ours;
        io.github.vlaaad.ghosttyfx.TerminalView upstream;
        Object session;
        Method write, redraw;
        int cw, ch;
        WritableImage pixels;
        CountDownLatch closed = new CountDownLatch(1);

        Pane() throws Exception { this(engine); }

        Pane(String engine) throws Exception {
            if (engine.equals("upstream") || engine.equals("no-links")) {
                // Benchmark only. Skip PTY timing, feed the exact batches on the FX thread.
                upstream = new io.github.vlaaad.ghosttyfx.TerminalView((_,_) -> idle(closed));
                if (engine.equals("no-links")) upstream.getLinkMatchers().clear();
                upstream.setCursorBlinking(false);
                upstream.setFont(font);
                var type = upstream.getClass();
                var field = type.getDeclaredField("terminalSession");
                field.setAccessible(true);
                session = field.get(upstream);
                write = session.getClass().getDeclaredMethod("writeToTerminal",byte[].class);
                redraw = type.getDeclaredMethod("redraw");
                write.setAccessible(true);
                redraw.setAccessible(true);
                cw = (int)Math.round((upstream.prefWidth(-1)-10)/80);
                ch = (int)Math.round(upstream.prefHeight(-1)/24);
            } else {
                vt = GhosttyTerminal.create(COLS,ROWS);
                vt.setDefaultColors(0xffffff,0x101010);
                if (engine.equals("ours") || engine.equals("links")) {
                    ours = new TerminalView(vt,font);
                    ours.setAutoResize(false);
                    if (engine.equals("links")) Links.enable(this);
                    cw = (int)ours.cellWidth();
                    ch = (int)ours.cellHeight();
                }
            }
            resize(COLS,ROWS);
        }

        void resize(int cols,int rows) {
            if (upstream != null) {
                upstream.resize(cols*cw+10, rows*ch);
                var size = upstream.getTerminalSize();
                if (size.columns()!=cols || size.rows()!=rows) throw new AssertionError(size);
            } else {
                vt.resize(cols,rows,Math.max(1,cw),Math.max(1,ch));
                if (ours!=null) ours.refresh();
            }
        }

        void feed(byte[] bytes) throws Exception {
            if (upstream != null) {
                write.invoke(session,bytes);
                redraw.invoke(upstream);
            } else {
                vt.write(bytes);
                if (ours!=null) ours.refresh();
            }
        }

        Node node() { return upstream!=null ? upstream : ours; }

        void snapshot() {
            if (node()==null) return;
            if (pixels==null || pixels.getWidth()!=node().getBoundsInLocal().getWidth()
                    || pixels.getHeight()!=node().getBoundsInLocal().getHeight()) pixels=null;
            pixels=node().snapshot(null,pixels);
        }

        public void close() {
            closed.countDown();
            if (upstream!=null) upstream.close();
            if (ours!=null) ours.close();
            if (vt!=null) vt.close();
        }
    }

    static int signature(WritableImage image) {
        int hash=1;
        var pixels=image.getPixelReader();
        for(int y=0;y<image.getHeight();y+=3)
            for(int x=0;x<image.getWidth();x+=3) hash=31*hash+pixels.getArgb(x,y);
        return hash;
    }

    static final List<String> workloads = List.of("pi","vim","btop","cat","split","resize");

    static List<byte[]> trace(Path dir, String name) throws IOException {
        return read(dir.resolve(switch(name){case "split"->"pi";case "resize"->"vim";default->name;}));
    }

    static void submit(Pane p, String name, int f, byte[] batch) throws Exception {
        if(name.equals("resize")) p.resize(f%2==0?96:120,f%2==0?30:40);
        p.feed(batch);
    }

    static void run(String name, List<byte[]> frames, int count, int rounds) throws Exception {
        var panes = new ArrayList<Pane>();
        try {
            for(int i=0;i<count;i++) panes.add(new Pane());
            var pane=panes.getFirst();
            if (pane.node()!=null) {
                pane.feed(RESET);
                pane.snapshot();
                int blank=signature(pane.pixels);
                for(var frame:frames) pane.feed(frame);
                pane.snapshot();
                if (signature(pane.pixels)==blank) throw new AssertionError("Blank: "+name);
            }
            int samples=frames.size()*rounds;
            long[] times=new long[samples], work=new long[samples];
            long alloc=0, cpu=0, bytes=0;
            for(int r=-3;r<rounds;r++) {
                for(var p:panes) { p.feed(RESET); p.snapshot(); }
                long cpuStart=os.getProcessCpuTime();
                for(int f=0;f<frames.size();f++) {
                    var batch=frames.get(f);
                    long mem=threads.getCurrentThreadAllocatedBytes();
                    long start=System.nanoTime();
                    for(var p:panes) submit(p,name,f,batch);
                    long painted=System.nanoTime();
                    long allocated=threads.getCurrentThreadAllocatedBytes()-mem;
                    for(var p:panes) p.snapshot();
                    long end=System.nanoTime();
                    if(r>=0) {
                        int i=r*frames.size()+f;
                        work[i]=painted-start;
                        times[i]=end-start;
                        alloc+=allocated;
                        bytes+=batch.length*count;
                    }
                }
                if(r>=0) cpu+=os.getProcessCpuTime()-cpuStart;
            }
            Arrays.sort(times);
            Arrays.sort(work);
            System.out.printf(Locale.ROOT,"%s %-7s %dx%d n=%d submit=%.3f alloc=%d median=%.3f p95=%.3f cpu=%.3f MiB/s=%.2f%n",
                    engine,name,pane.cw,pane.ch,samples,work[samples/2]/1e6,alloc/samples,
                    times[samples/2]/1e6,times[(int)Math.ceil(samples*.95)-1]/1e6,cpu/1e6/samples,
                    bytes*1e9/1048576/Arrays.stream(times).sum());
        } finally { panes.forEach(Pane::close); }
    }

    static List<byte[]> read(Path trace) throws IOException {
        var frames=new ArrayList<byte[]>();
        try(var in=new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(trace)))) {
            while(in.available()>0) {
                int n=in.readInt();
                if(n<=0 || n>in.available()) throw new IOException("Invalid capture");
                frames.add(in.readNBytes(n));
            }
        }
        return frames;
    }

    static <T> T fx(Callable<T> action) throws Exception {
        if(engine.equals("vt")) return action.call();
        var task=new FutureTask<>(action);
        Platform.runLater(task);
        return task.get();
    }

    static int collect(List<WeakReference<Object>> refs) throws Exception {
        for(int i=0;i<4;i++) {
            fx(()->null);
            System.gc();
            Thread.sleep(100);
        }
        return (int)refs.stream().filter(r->r.get()!=null).count();
    }

    public static void main(String[] args) throws Exception {
        engine=args[0];
        if (!Set.of("ours","links","vt","upstream","no-links").contains(engine)) throw new IllegalArgumentException(engine);
        Path dir=Path.of(args[1]);
        int rounds=args.length>2?Integer.parseInt(args[2]):6;
        if(!engine.equals("vt")) Platform.startup(()->font=Font.font("Menlo",16));
        try {
            for(String name:workloads) {
                var frames=trace(dir,name);
                fx(()->{run(name,frames,name.equals("split")?4:1,rounds);return null;});
            }
            var refs=new ArrayList<WeakReference<Object>>();
            collect(refs);
            int before=threads.getThreadCount();
            long heap=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
            var initial=read(dir.resolve("vim")).getFirst();
            long start=System.nanoTime();
            for(int i=0;i<50;i++) fx(()->{
                try(var p=new Pane()){
                    p.feed(initial);
                    p.snapshot();
                    refs.add(new WeakReference<>(p.node()!=null?p.node():p.vt));
                }
                return null;
            });
            double ms=(System.nanoTime()-start)/5e7;
            int retained=collect(refs);
            System.out.printf("%s close ms=%.2f retained=%d/50 threads=%+d heapKiB=%+d%n",engine,ms,retained,
                    threads.getThreadCount()-before,(ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()-heap)/1024);
        } finally { if(!engine.equals("vt")) Platform.exit(); }
    }
}
