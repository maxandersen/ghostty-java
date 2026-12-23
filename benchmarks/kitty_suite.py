"""Run selected ikup cases on a Unix PTY with JavaFX snapshots and a read-only mirror."""
import errno, fcntl, html, json, os, pty, select, socket, struct, subprocess, sys, termios
from pathlib import Path


def child():
    from ikup.testing import cli, context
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
    # Direct conversion would open deliberately invalid paths (including /dev/urandom)
    # in the sender, not exercise the emulator's file access policy.
    sys.argv[1:] = ["run", "--cell-size", f"{cw}x{ch}", "--force-direct-transmission",
                    "--data-dir", sys.argv[2], "-o", sys.argv[3], *sys.argv[4:],
                    "--exclude", "response.error_transmit*", "uploading.restore_file",
                    "uploading.tempfile_png", "uploading.shm_*"]
    cli.main()


def report(root):
    cases = json.loads((root / "report.json").read_text())
    with (root / "index.html").open("w") as page:
        print('<meta charset=utf-8><title>Kitty graphics</title><style>body{font:16px sans-serif;'
              'background:#222;color:white}img{width:49%}header{position:sticky;top:0;'
              'background:#333;padding:10px}b{color:salmon}</style>'
              '<header>Ghostty Java (left) · GhosttyFX (right) · replies from left only</header>', file=page)
        for test in cases:
            print("<h2>", html.escape(test["name"]), "</h2>", file=page)
            for error in test["errors"]:
                print("<b>", html.escape(str(error)), "</b><br>", file=page)
            if test.get("unexpected"):
                print("<b>Unexpected replies:</b>", len(test["unexpected"]),
                      html.escape(test["unexpected"][0]), file=page)
            for frame in test["screenshots"]:
                path = Path(frame["filename"])
                print("<p>", html.escape(frame["description"]), "</p>", file=page)
                for image in (path, path.with_suffix(".fx.png")):
                    url = html.escape(str(image))
                    print(f'<a href="{url}"><img loading="lazy" src="{url}"></a>', file=page)
    print(root / "index.html", len(cases), "cases,", sum(len(t["screenshots"]) for t in cases),
          "snapshot pairs,", sum(bool(t["errors"]) for t in cases), "cases with assertions failing")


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
    elif len(sys.argv) < 4:
        raise SystemExit("usage: kitty_suite.py DATA_DIR NEW_REPORT_DIR TEST_PATTERN ...")
    else:
        run(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3:])
