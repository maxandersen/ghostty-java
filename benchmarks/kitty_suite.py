"""Run selected ikup cases on a Unix PTY with JavaFX snapshots and a read-only mirror."""
import errno, fcntl, html, json, os, pty, select, socket, struct, subprocess, sys, termios
from pathlib import Path


def child():
    from ikup.testing import context
    control = socket.socket(fileno=int(os.environ["CAPTURE_FD"]))
    cw, ch = control.recv(2, socket.MSG_WAITALL)
    fcntl.ioctl(1, termios.TIOCSWINSZ, struct.pack("HHHH", 24, 80, 80*cw, 24*ch))

    def capture(filename, **kwargs):
        control.sendall((filename + "\n").encode())
        if control.recv(1) != b"+":
            raise RuntimeError("snapshot failed")

    # ikup normally only prints unsolicited replies onto the screen. Keep them
    # separate from assertion failures so a completed visual case isn't a pass.
    def unexpected(ctx):
        replies = ctx.term.receive_multiple_responses()
        if replies:
            ctx.current_test_data.setdefault("unexpected", []).extend(map(str, replies))
            print(f"Received {len(replies)} unexpected responses:")
            for response in replies[:5]:
                print(response)
            if len(replies) > 5:
                print("...")

    context.TestingContext.dump_unexpected_responses = unexpected
    context.take_screenshot = capture
    suite(cw, ch, *sys.argv[2:])


def native(data, root, *tests):
    """Run inside a borderless X11 terminal, not the Java PTY."""
    import time
    from ikup.testing import context
    rows, cols, width, height = struct.unpack("HHHH", fcntl.ioctl(1, termios.TIOCGWINSZ, bytes(8)))
    if (cols, rows) != (80, 24) or not width or not height or width % cols or height % rows:
        raise SystemExit(f"expected 80x24 with whole pixel cells, got {cols}x{rows} {width}x{height}px")

    def capture(filename, **kwargs):
        # The default ikup delay can still capture the preceding software GL frame.
        time.sleep(0.8)
        subprocess.run(["import", "-window", os.environ["WINDOWID"], "-crop",
                        f"{width}x{height}+0+0", "+repage", "-depth", "8", filename], check=True)

    context.take_screenshot = capture
    suite(width // cols, height // rows, data, root, *tests)


def suite(cw, ch, data, root, *tests):
    from ikup.testing import cli
    # Direct conversion would open deliberately invalid paths (including /dev/urandom)
    # in the sender, not exercise the emulator's file access policy.
    sys.argv[1:] = ["run", "--term-size", "80x24", "--cell-size", f"{cw}x{ch}", "--force-direct-transmission",
                    "--data-dir", data, "-o", root, *tests,
                    "--exclude", "response.error_transmit*", "uploading.restore_file",
                    "uploading.tempfile_png", "uploading.shm_*"]
    cli.main()


def report(root, *references):
    from urllib.parse import quote
    cases = json.loads((root / "report.json").read_text())
    labels = ["Ghostty Java", "GhosttyFX (mirror)"]
    runs = {labels[0]: {t["name"]: t for t in cases}}
    for label, directory in zip(("Kitty", "Ghostty"), references):
        tests = json.loads((directory / "report.json").read_text())
        runs[label] = {t["name"]: t for t in tests}
        if {name: t["screenshots"] for name, t in runs[label].items()} != {
                t["name"]: t["screenshots"] for t in cases}:
            raise ValueError(f"{label}: different cases or screenshot checkpoints")
        labels.append(label)

    with (root / ("compare.html" if references else "index.html")).open("w") as page:
        print('<meta charset=utf-8><title>Kitty graphics</title><style>body{font:16px sans-serif;'
              'background:#222;color:white}img{width:100%}header{position:sticky;top:0;'
              'background:#333;padding:10px}b{color:salmon}section{display:grid;'
              'grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}a{color:skyblue}</style>'
              '<header>Ghostty Java answers for the JavaFX pair. Native terminals run independently.'
              ' Visual cases may have no assertions.</header>', file=page)
        for test in cases:
            name = test["name"]
            print(f'<h2 id="{html.escape(name)}">{html.escape(name)}</h2>', file=page)
            for label, run in runs.items():
                for error in run[name]["errors"]:
                    print(f"<b>{label}: {html.escape(str(error))}</b><br>", file=page)
            if test.get("unexpected"):
                print("<b>Unexpected Ghostty Java replies:</b>", len(test["unexpected"]),
                      html.escape(test["unexpected"][0]), file=page)
            for frame in test["screenshots"]:
                path = Path(frame["filename"])
                print("<p>", frame["index"], html.escape(frame["description"]), "</p><section>", file=page)
                images = [root / path, root / path.with_suffix(".fx.png"), *(r / path for r in references)]
                for label, image in zip(labels, images):
                    if not image.is_file():
                        raise FileNotFoundError(image)
                    url = quote(os.path.relpath(image, root))
                    print(f'<a href="{url}">{label}<img loading="lazy" alt="{label}" src="{url}"></a>', file=page)
                print("</section>", file=page)
    print(page.name, len(cases), "cases,", sum(len(t["screenshots"]) for t in cases),
          "checkpoints; cases with errors:", {k: sum(bool(t["errors"]) for t in run.values())
                                              for k, run in runs.items()})


def run(data, root, tests):
    if root.exists() or any(t.startswith("-") for t in tests):
        raise SystemExit("usage: kitty_suite.py DATA_DIR NEW_REPORT_DIR TEST_PATTERN ...")
    root.parent.mkdir(parents=True, exist_ok=True)
    if root.with_suffix(".tty").exists():
        raise FileExistsError(root.with_suffix(".tty"))
    control, client = socket.socketpair()
    pid, master = pty.fork()
    if pid == 0:
        client.set_inheritable(True)
        for key in ("TMUX", "STY", "ZMX_SESSION", "KITTY_WINDOW_ID", "REX_BLOCK"):
            os.environ.pop(key, None)
        os.environ.update(CAPTURE_FD=str(client.fileno()), TERM="xterm-256color",
                          XDG_CACHE_HOME=str(root.absolute()) + ".cache",
                          XDG_STATE_HOME=str(root.absolute()) + ".state")
        os.execv(sys.executable, [sys.executable, __file__, "--child", str(data), str(root), *tests])
    client.close()
    with subprocess.Popen(["bash", Path(__file__).with_name("run.sh"), "--kitty-frames"],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE) as java:
        def receive():
            header = java.stdout.read(4)
            if len(header) != 4:
                raise EOFError("renderer exited; check Java stderr")
            n, = struct.unpack(">I", header)
            payload = java.stdout.read(n)
            if len(payload) != n:
                raise EOFError("renderer exited")
            return payload

        def send(data):
            java.stdin.write(struct.pack(">I", len(data)) + data)
            java.stdin.flush()

        try:
            control.sendall(receive())
            with root.with_suffix(".tty").open("xb") as log, control.makefile("rb") as requests:
                os.set_blocking(master, False)
                pending = bytearray()
                while True:
                    ready, writable, _ = select.select([master, control], [master] if pending else [], [], 90)
                    if writable:
                        del pending[:os.write(master, pending)]
                    if not ready and writable:
                        continue
                    if not ready:
                        raise TimeoutError("ikup stopped responding")
                    # Drain PTY writes preceding a screenshot before serving the control socket.
                    if master in ready:
                        try:
                            chunk = os.read(master, 65536)
                        except OSError as e:
                            if e.errno != errno.EIO:
                                raise
                            break
                        if not chunk:
                            break
                        if log.tell() >= 1024 * 1024:
                            log.seek(0)
                            log.truncate()
                        log.write(chunk)
                        send(chunk)
                        pending.extend(receive())
                        if len(pending) > 1024 * 1024:
                            raise BufferError("undrained PTY replies")
                    else:
                        line = requests.readline(4096)
                        if not line:
                            break
                        path = Path(line.decode().removesuffix("\n"))
                        if not path.resolve().is_relative_to(root.resolve()) or path.suffix != ".png":
                            raise ValueError(path)
                        send(b"")
                        path.write_bytes(receive())
                        path.with_suffix(".fx.png").write_bytes(receive())
                        control.sendall(b"+")
            java.stdin.write(struct.pack(">i", -1))
            java.stdin.flush()
            if java.wait(timeout=10):
                raise RuntimeError("renderer failed")
        finally:
            control.close()
            os.close(master)
            _, status = os.waitpid(pid, 0)
    if status:
        raise SystemExit(f"ikup exited with status {status}, see {root.with_suffix('.tty')}")
    report(root)


if __name__ == "__main__":
    if sys.argv[1:2] == ["--child"]:
        child()
    elif sys.argv[1:2] == ["--compare"] and len(sys.argv) == 5:
        report(*map(Path, sys.argv[2:]))
    elif sys.argv[1:2] == ["--native"] and len(sys.argv) >= 5:
        native(*sys.argv[2:])
    elif len(sys.argv) < 4 or sys.argv[1].startswith("-"):
        raise SystemExit("usage: kitty_suite.py DATA_DIR NEW_REPORT_DIR TEST_PATTERN ...")
    else:
        run(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3:])
