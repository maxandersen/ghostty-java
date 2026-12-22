import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.transform.Scale;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** A real stage, with no snapshot/readback or headless toolkit. One batch per pulse. */
public class ScreenReplay extends AnimationTimer {
    final Stage stage = new Stage();
    final Group grid = new Group();
    final List<Replay.Pane> panes = new ArrayList<>();
    final CompletableFuture<Void> done;
    final String engine;
    final boolean compare;
    final int rounds;
    final List<String> names;
    final Map<String,List<byte[]>> traces = new HashMap<>();
    int index, frame, pass;
    boolean paused, step;
    long next, previous, cpuStart, cpu, alloc;
    long[] intervals, work;

    ScreenReplay(String[] args, CompletableFuture<Void> done) throws Exception {
        this.done = done;
        engine = args[0];
        compare = engine.equals("compare");
        if (!Set.of("ours","upstream","no-links","compare").contains(engine))
            throw new IllegalArgumentException(engine);
        rounds = args.length > 2 ? Integer.parseInt(args[2]) : 3;
        if (rounds < 1) throw new IllegalArgumentException("Expected positive rounds");
        names = compare ? List.of("pi","vim","btop","cat","resize") : Replay.workloads;
        for (String name : names) {
            var frames = Replay.trace(Path.of(args[1]),name);
            if (frames.isEmpty()) throw new IllegalArgumentException("Empty trace: "+name);
            traces.put(name, frames);
        }
    }

    void show() throws Exception {
        Replay.font = Font.font("Menlo",16);
        panes.add(new Replay.Pane(compare ? "ours" : engine));
        if (compare) panes.add(new Replay.Pane("upstream"));
        var first = panes.getFirst();
        double width = Replay.COLS * first.cw + 10, height = Replay.ROWS * first.ch;
        var bounds = Screen.getPrimary().getVisualBounds();
        double w = width * (compare ? 2 : 1);
        double scale = Math.min(1,Math.min((bounds.getWidth()-40)/w,(bounds.getHeight()-80)/height));
        var root = new Group(grid);
        root.getTransforms().add(new Scale(scale,scale));
        var scene = new Scene(root,Math.ceil(w*scale),Math.ceil(height*scale),Color.web("#222222"));
        stage.setResizable(false);
        stage.setScene(scene);
        scene.setOnKeyPressed(e -> {
            try {
                switch (e.getCode()) {
                    case ESCAPE -> stage.close();
                    case SPACE -> { if (compare) paused = !paused; }
                    case RIGHT -> { if (compare) { paused = true; step = true; } }
                    case N -> { if (compare) select((index+1)%names.size()); }
                    case R -> { if (compare) select(index); }
                    default -> { return; }
                }
                e.consume();
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        });
        stage.setOnHidden(_ -> {
            if (compare) done.complete(null);
            else done.completeExceptionally(new IllegalStateException("Benchmark cancelled"));
        });
        select(0);
        stage.show();
        System.out.printf(Locale.ROOT,"%s cell=%dx%d scale=%.3f outputScale=%.2f display=%s%n",
                engine,first.cw,first.ch,scale,stage.getOutputScaleX(),bounds);
        start();
    }

    void select(int i) throws Exception {
        index = i;
        String name = names.get(i);
        boolean split = name.equals("split");
        int count = split ? 4 : compare ? 2 : 1;
        grid.getChildren().clear();
        while (panes.size() < count) panes.add(new Replay.Pane(engine));
        while (panes.size() > count) panes.removeLast().close();
        var first = panes.getFirst();
        grid.getTransforms().setAll(new Scale(split ? .5 : 1,split ? .5 : 1));
        for (int j=0;j<count;j++) {
            var p = panes.get(j);
            if (p.cw!=first.cw || p.ch!=first.ch) throw new IllegalStateException("Cell size mismatch");
            p.node().setManaged(false);
            p.node().relocate(j%2*(Replay.COLS*p.cw+10),j/2*(Replay.ROWS*p.ch));
            grid.getChildren().add(p.node());
        }
        stage.setTitle((compare ? "ghostty-javafx  |  GhosttyFX     Space: pause   →: step   N: next   R: restart" : engine)
                +"   ·   "+name+"   ·   Esc: close");
        frame = -1;
        pass = -2;
        alloc = cpu = 0;
        intervals = new long[rounds*traces.get(name).size()];
        work = new long[intervals.length];
        paused = step = false;
        next = 0;
    }

    @Override public void handle(long now) {
        try {
            if (compare && !step && (paused || now < next)) return;
            step = false;
            String name = names.get(index);
            var frames = traces.get(name);
            int n = frames.size();
            if (frame > 0 && pass >= 0) intervals[pass*n+frame-1] = now-previous;
            if (frame == n) {
                if (compare) { select((index+1)%names.size()); return; }
                if (pass >= 0) cpu += Replay.os.getProcessCpuTime()-cpuStart;
                if (++pass == rounds) {
                    report(name);
                    if (index+1 == names.size()) done.complete(null);
                    else select(index+1);
                    return;
                }
                frame = -1;
            }
            if (frame == -1) {
                for (var p : panes) {
                    p.resize(Replay.COLS,Replay.ROWS);
                    p.feed(Replay.RESET);
                }
                frame = 0;
                return;
            }
            if (frame == 0) cpuStart = Replay.os.getProcessCpuTime();
            previous = now;
            long before = Replay.threads.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (var p : panes) Replay.submit(p,name,frame,frames.get(frame));
            if (pass >= 0) {
                work[pass*n+frame] = System.nanoTime()-start;
                alloc += Replay.threads.getCurrentThreadAllocatedBytes()-before;
            }
            frame++;
            if (compare) next = now + (frame==n ? 1_500_000_000L : 100_000_000L);
        } catch (Throwable failure) { done.completeExceptionally(failure); }
    }

    void report(String name) {
        Arrays.sort(intervals);
        Arrays.sort(work);
        int n = intervals.length;
        if (intervals[0]<=0 || work[0]<=0) throw new AssertionError("Missing pulse sample");
        System.out.printf(Locale.ROOT,
                "%s %-7s n=%d pulses/s=%.1f median=%.2f p95=%.2f over25ms=%d submit=%.3f alloc=%d cpu=%.3f%n",
                engine,name,n,n*1e9/Arrays.stream(intervals).sum(),intervals[n/2]/1e6,
                intervals[(int)Math.ceil(.95*n)-1]/1e6,Arrays.stream(intervals).filter(t->t>25_000_000).count(),
                work[n/2]/1e6,alloc/n,cpu/1e6/n);
    }

    public static void main(String[] args) throws Exception {
        var done = new CompletableFuture<Void>();
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            try {
                var app = new ScreenReplay(args,done);
                done.whenComplete((_,_) -> {
                    app.stop();
                    app.stage.hide();
                    app.panes.forEach(Replay.Pane::close);
                });
                app.show();
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        });
        try { done.get(); } finally { Platform.exit(); }
    }
}
