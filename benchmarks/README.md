# Terminal replay benchmark

From the repository root, stage the host native library, then build with
`mvn -Pjavafx package`. Requires JDK 25, JavaFX 27 (base/graphics/controls)
and GhosttyFX 0.1.237 (core and platform) in the local Maven repository.
The runner defaults to macOS ARM; see FX_CLASSIFIER, GHOSTTYFX_PLATFORM
and M2_REPO in run.sh. Capture uses Python 3.11+, Vim, btop, cat and Pi.
If the Pi launcher depends on HOME, set PI_CLI_JS to the absolute path
to Pi's installed dist/cli.js before capture. The model is a loopback SSE
stub streaming Markdown and Java, not a live LLM. No Pi extensions or tools.

```sh
traces=$(mktemp -d)
python3 benchmarks/capture.py "$traces"
bash benchmarks/run.sh "$traces" 3
ENGINES=no-links bash benchmarks/run.sh "$traces" 3
```

Keep captures private and outside git. They may include host information.
A capture is a sequence of big-endian 32-bit lengths and PTY output bytes.
Reuse the **same directory** for comparisons: timing and system activity
vary. Batches end at 25 ms of quiet, except cat (32 KiB). Replay runs
as fast as possible, not at the original wall-clock pace.

## Kitty graphics

### Rendering and allocation

```sh
bash benchmarks/run.sh --kitty 40
ENGINES="upstream ours" bash benchmarks/run.sh --kitty 40
```

Each engine runs in a fresh headless software JVM with a 512 MiB heap.
The argument is measured frame count (default 30) after six warmups per
scenario. Check the printed metrics match (Menlo 16 is 10×19 here).
Frames alternate between two states. A sampled snapshot signature checks
for blank setups and stuck frames during warmup; it is not a pixel oracle.

The 120×40 grid uses the same text changes with and without a stationary
640×360 PNG, scrolls that image within rows 2–38, and alternates between
110 and 120 columns for resize. Compare scrolling 100 distinct 64×48 RGBA
images to 100 placements of one image. Delete/re-add alternates between
a PNG upload and removal; its median includes both types of frame. Four
panes are submitted and captured per batch in four-scroll. The 1080p
cases replace the same image ID with synthetic, opaque 1920×1080 patterns,
as raw RGBA or PNG. Encoding is done before timing.

`submit` is median ms for parsing, optional resize and draw submission.
`alloc` is mean FX-thread bytes for that same work, excluding snapshot.
`median` and `p95` include synchronous snapshot completion. `cpu` is mean
process CPU ms/batch. There is no PTY, pacing or display presentation in
these numbers. The final weak-reference check closes 30 image-bearing
views. Heap delta across requested GCs is noisy and does not include
native images or GPU storage.

### Side-by-side ikup cases (Unix)

After the build above, run from the repository root. This checks out a
pinned [ikup](https://github.com/sergei-grechanik/ikup) outside the repo.
Use Python 3.12 with pip, Pillow's DejaVuSansMono.ttf visible in the working
directory or installed, and a monospaced `FONT` with matching metrics
(default Menlo 16). ikup downloads missing sample images to the data
directory. Reuse that directory between runs.

```sh
bench=$PWD/benchmarks
work=$(mktemp -d)
cd "$work"
git clone https://github.com/sergei-grechanik/ikup
git -C ikup checkout 30d2c3c19f1a49153439ae22fa3666897b9bc963
python3.12 -m venv venv
venv/bin/python -m pip install ./ikup numpy
venv/bin/python -m ikup.testing.cli list
venv/bin/python "$bench/kitty_suite.py" data report \
    'basics.*' 'placement.*' 'deletion.*' 'placeholder.*' \
    'uploading.direct*' 'uploading.image_number*' \
    'response.ok*' 'response.error_direct*' 'response.error_syntax*'
venv/bin/python "$bench/kitty_suite.py" data apps 'ikup_terminal.*'
```

Open `report/index.html` and `apps/index.html`. Use a fresh output name per
run. The first invocation covers 92 cases. A quick smoke test can instead
select just `uploading.direct_png placement.scrolling`. For offline fixtures,
the [author's test-images](https://github.com/sergei-grechanik/test-images/tree/1a464d8dafbf58efd682f62875b5168df92376e7/images)
also has `column.png`, `ruler.png` and `castle.jpg`; copy them into `data` as
`Column6.png`, `Screen_Ruler.png` and
`Neuschwanstein_Castle_from_Marienbr%C3%BCcke_Bridge.jpg` respectively.

The driver runs ikup on an 80×24 PTY and feeds identical bytes to two
emulators. Only Ghostty Java replies. The screen capture hook waits for
both JavaFX software snapshots before resuming the test. The right-hand
GhosttyFX view is a mirror, not a second protocol test or ground truth.
Inspect the pairs even if the assertions pass: ikup's visual cases often
make **no** assertions. Unexpected replies are recorded separately. Exit
status indicates runner completion, not conformance. The adjacent `.tty`
is a bounded binary diagnostic log, not safe to print directly.

This runner requests direct uploads. It excludes shared memory, temporary
file, file restoration and file-error tests (including /dev/urandom).
ikup's high-level application tests construct their own terminals and may
pick other transports. Use isolated directories and an external time/memory
limit for stress patterns. The driver buffers at most 1 MiB of unsent
replies; it does not exercise a real host's PTY writer or shutdown path.

### Add native Kitty and Ghostty screenshots

Inside each **X11** terminal run the same patterns with the same ikup
checkout and data as the Java pair. Use a fresh output directory per run.
For example, with `bench`, `python` (venv interpreter), and `data` set to
absolute paths, and an isolated X display at 96 dpi:

```bash
cases=(uploading.direct_png placement.multisize_placeholder)
"$python" "$bench/kitty_suite.py" "$data" java-run "${cases[@]}"
kitty --config NONE -o remember_window_size=no -o initial_window_width=80c \
  -o initial_window_height=24c -o font_family='DejaVu Sans Mono' -o font_size=12 \
  -o hide_window_decorations=yes -o window_padding_width=0 \
  "$python" "$bench/kitty_suite.py" --native "$data" "$PWD/kitty-run" "${cases[@]}"
GDK_BACKEND=x11 ghostty --config-default-files=false --gtk-single-instance=false \
  --window-decoration=false --window-padding-x=0 --window-padding-y=0 \
  --window-width=80 --window-height=24 --font-family='DejaVu Sans Mono' \
  --font-size=12 --background=000000 --foreground=ffffff \
  -e "$python" "$bench/kitty_suite.py" --native "$data" "$PWD/ghostty-run" "${cases[@]}"
"$python" "$bench/kitty_suite.py" --compare java-run kitty-run ghostty-run
```

Open `java-run/compare.html` with all three directories in place. The
generator checks case names and checkpoint metadata, not visual equality.
Each native terminal answers its own queries; only the Java pair shares
a byte stream. Compare placements, not font rasterization or cursor phase.

Capture uses ImageMagick `import` on the terminal's `WINDOWID`, cropped at
the top left to the PTY's reported pixel dimensions without scaling.
Use unobscured, unpadded windows. Check the first and last frames:
the extra 800 ms after ikup's wait helps with slow software GL but isn't
a presentation fence. The Fedora ARM64 Xvfb run used Kitty 0.51.1 and
Ghostty 1.4.0 (GTK, software GL), both 80×24 at 10×19 pixels. The latter
AppImage needed Mesa GL/GLSL version overrides (4.5/450); check for shader
errors and blank frames before treating screenshots as evidence.

## Link detection

Run `bash benchmarks/run.sh --links` after building the JavaFX modules. No
captures needed. Compare the same 120×40 frame (80 URLs, 80 file references,
40 OSC 8 labels) in separate JVMs: ours without/with registered handlers,
GhosttyFX with/without default matchers. These are different policies, not
identical highlights. Compare within-engine deltas. Replay prints submission
and snapshot times in ms; probes below it are ns/op and FX-thread bytes/op.
They exercise a fixed cell, horizontal and vertical movement, explicit links,
alternating underlines, all 4800 cells, a write + refresh + lookup, and a
40-row wrapped miss. Probes exclude snapshots and OS input delivery.
`ENGINES=links` selects just the enabled run.

## Font comparison

```sh
out=$(mktemp -d)
sh ../valp/examples/font-test.sh | bash benchmarks/run.sh --fonts "$out" "JetBrainsMono Nerd Font Mono" 15
```

Compare the two 120×40 views at 1× and 2× snapshot scale. Use a fresh directory
for each family and size. Check the resolved JavaFX font and cell metrics in the
log. The runner appends a Powerline prompt and samples in the default width
mode and DEC 2027 grapheme mode. The final Z should start in column 7 (one-based)
in grapheme mode. A scaled snapshot tests geometry, not a physical display switch.

## On-screen comparison

Run from the repository root with the same private captures as above:

```sh
bash benchmarks/run.sh --compare "$traces"
bash benchmarks/run.sh --screen "$traces" 3
```

**Compare** plays ghostty-javafx on the left, GhosttyFX on the right, in
one window at about ten batches per second. Space pauses/resumes, Right
advances one batch, N skips to the next trace, R restarts it, Esc closes.
The last batch stays visible for 1.5 seconds. This is a visual check, not
a benchmark. It uses both native libraries in one process. The repeated
four-pane Pi stress case is only in the timed run.

**Screen** uses a fresh JVM and visible stage for each renderer, with the
normal Prism pipeline. Keep the window visible and on the same display.
Check the logged initialized pipeline, cell size and scale match. There
are two warmup passes per case and no snapshots. Four panes share the
same window, each scaled to half size but still drawing 120×40 cells.
Resize changes the terminal grid, not the OS window. Esc aborts the run.
Set ENGINES="upstream ours" to reverse the order.

One input batch is submitted per AnimationTimer callback. Median and p95
are milliseconds between callback timestamps, including the interval
after the last batch. Pulses/s is **not** presented FPS or GPU time.
over25ms counts intervals over 25 ms. submit, alloc and cpu use the same
units as below. Use several runs for comparisons: display scheduling, other
windows, GC and background work can all affect cadence.

Local Metal run (M4 Pro, 1× output, Menlo 16, 10×19 cells, three passes):
four Pi panes sustained 100 vs 69 pulses/s (ours vs upstream), p95
10.77 vs 20.67 ms. Single-pane cases were near 100 pulses/s on both,
but our Vim and btop p95 intervals were longer (14.93 and 15.77 ms vs
10.77 and 10.82 ms). Not a substitute for interactive Valp testing.

## Headless measurements

One JVM per engine. 120×40, Menlo 16, JavaFX headless software Prism.
Check the printed cell dimensions match before comparing (10×19 here).
GhosttyFX adds its 10 px scrollbar. Split snapshots four independent
120×40 Pi panes sequentially. Resize alternates 96×30 and 120×40 on
Vim batches, without asking Vim to reflow. These are isolated view costs,
not Valp layout, live PTY, input latency, vsync, GPU or VRAM measurements.

The benchmark alone uses reflection on the pinned GhosttyFX jar to invoke
writeToTerminal and redraw directly, bypassing its PTY queue and timers.
Our view uses write and refresh. Each batch gets one synchronous JavaFX
snapshot per pane. The check rejects a blank final screen, not visual
differences: default themes, text decorations, cursor, links and feature
coverage differ. no-links clears GhosttyFX's default link matchers.
vt is just GhosttyTerminal.write (and resize where applicable), without FX.

Three warmup passes, then the requested number of measured passes per case.
RIS and a snapshot precede each pass outside timing. submit is median ms
for feeding the batch and submitting drawing commands; alloc is mean bytes
allocated on that thread in that interval, excluding snapshot and native
allocations. median and p95 include snapshot. cpu is mean process CPU ms
per batch, including rendering and background threads. MiB/s divides total
input by total elapsed batch time. Close measures mean create, feed, snapshot
and dispose time; retained counts weakly reachable targets still alive after
four GC requests. Thread count and Java heap deltas are noisy diagnostics,
not proof of native cleanup. Compare repeated JVM runs before drawing
conclusions about small differences.

## Local baseline

Apple M4 Pro, Temurin 25.0.3, Pi 1.10.0, Vim 9.1, btop 1.4.8, three
measured passes. One local run; not a performance guarantee.

```text
vt pi      0x0 n=180 submit=0.030 alloc=32 median=0.031 p95=0.035 cpu=0.028 MiB/s=133.72
vt vim     0x0 n=129 submit=0.009 alloc=32 median=0.009 p95=0.019 cpu=0.014 MiB/s=200.60
vt btop    0x0 n=114 submit=0.025 alloc=32 median=0.026 p95=0.027 cpu=0.040 MiB/s=449.44
vt cat     0x0 n=60 submit=0.048 alloc=32 median=0.049 p95=0.069 cpu=0.049 MiB/s=613.08
vt split   0x0 n=180 submit=0.111 alloc=37 median=0.111 p95=0.123 cpu=0.076 MiB/s=156.64
vt resize  0x0 n=129 submit=0.021 alloc=32 median=0.021 p95=0.036 cpu=0.044 MiB/s=71.30
vt close ms=0.19 retained=0/50 threads=+0 heapKiB=+0
ours pi      10x19 n=180 submit=0.275 alloc=22001 median=6.287 p95=6.779 cpu=5.785 MiB/s=0.66
ours vim     10x19 n=129 submit=0.313 alloc=22767 median=6.859 p95=7.398 cpu=4.160 MiB/s=0.38
ours btop    10x19 n=114 submit=0.592 alloc=706266 median=11.568 p95=12.715 cpu=11.633 MiB/s=1.02
ours cat     10x19 n=60 submit=0.345 alloc=20424 median=7.402 p95=7.697 cpu=7.702 MiB/s=4.04
ours split   10x19 n=180 submit=1.052 alloc=91217 median=25.492 p95=26.990 cpu=17.536 MiB/s=0.67
ours resize  10x19 n=129 submit=0.423 alloc=47558 median=7.674 p95=11.458 cpu=8.799 MiB/s=0.19
ours close ms=9.49 retained=0/50 threads=+0 heapKiB=+12
upstream pi      10x19 n=180 submit=2.036 alloc=6612605 median=10.764 p95=12.334 cpu=10.983 MiB/s=0.27
upstream vim     10x19 n=129 submit=0.562 alloc=1127554 median=7.429 p95=7.759 cpu=7.670 MiB/s=0.21
upstream btop    10x19 n=114 submit=2.440 alloc=5962087 median=13.544 p95=14.227 cpu=13.300 MiB/s=0.87
upstream cat     10x19 n=60 submit=1.232 alloc=1152236 median=8.586 p95=10.968 cpu=14.758 MiB/s=3.38
upstream split   10x19 n=180 submit=8.310 alloc=26693214 median=44.926 p95=50.539 cpu=44.825 MiB/s=0.26
upstream resize  10x19 n=129 submit=1.313 alloc=2506550 median=7.022 p95=9.614 cpu=7.557 MiB/s=0.22
upstream close ms=12.30 retained=0/50 threads=+0 heapKiB=+16
no-links pi      10x19 n=180 submit=1.677 alloc=5659584 median=10.680 p95=11.835 cpu=10.676 MiB/s=0.28
no-links vim     10x19 n=129 submit=0.442 alloc=955768 median=7.299 p95=7.704 cpu=7.573 MiB/s=0.21
no-links btop    10x19 n=114 submit=1.980 alloc=5134089 median=13.080 p95=13.624 cpu=12.856 MiB/s=0.90
no-links cat     10x19 n=60 submit=1.116 alloc=973089 median=8.609 p95=11.168 cpu=15.234 MiB/s=3.39
no-links split   10x19 n=180 submit=6.681 alloc=22814402 median=43.345 p95=47.693 cpu=42.678 MiB/s=0.27
no-links resize  10x19 n=129 submit=0.955 alloc=2129107 median=6.652 p95=9.028 cpu=7.130 MiB/s=0.23
no-links close ms=12.86 retained=0/50 threads=+0 heapKiB=+15
```
