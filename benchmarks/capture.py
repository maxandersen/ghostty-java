"""Capture local, throwaway 120x40 PTYs. Keep the traces private: btop sees host data."""
import http.server, json, os, pathlib, pty, select, shutil, struct, subprocess, sys
import tempfile, termios, threading, time

out = pathlib.Path(sys.argv[1]).resolve()
out.mkdir(exist_ok=True)
pi = os.environ.get("PI_CLI_JS")
pi_cmd = ["node", pi] if pi else [shutil.which("pi")]
env = dict(PATH=os.environ["PATH"], TERM="xterm-256color", LANG="en_US.UTF-8",
           COLORTERM="truecolor", PI_SKIP_VERSION_CHECK="1", PI_OFFLINE="1")

class Model(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        self.rfile.read(int(self.headers["Content-Length"]))
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for i in range(40):
            content = f"### Step {i}\n\n**Testing** the terminal.\n\n" if i%2 == 0 else (
                f"~~~java\nint value = {i}; // hello 界\n~~~\n\n")
            choice = dict(index=0, delta=dict(role="assistant",content=content), finish_reason=None)
            data = dict(id="local",model="test",object="chat.completion.chunk",choices=[choice])
            self.wfile.write(("data: "+json.dumps(data)+"\n\n").encode())
            self.wfile.flush()
            time.sleep(.09)
        self.wfile.write(b'data: {"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n')

def capture(name, cmd, duration, keys=()):
    master, slave = pty.openpty()
    termios.tcsetwinsize(slave, (40,120))
    p = subprocess.Popen(cmd, stdin=slave, stdout=slave, stderr=slave, env=env, cwd=home,
                         start_new_session=True)
    os.close(slave)
    frames, buf = [], bytearray()
    start = time.monotonic()
    keys = list(keys)
    try:
        while time.monotonic()-start < duration:
            if keys and time.monotonic()-start >= keys[0][0]:
                os.write(master, keys.pop(0)[1])
            if not select.select([master],[],[],.025)[0]:
                if buf:
                    frames.append(bytes(buf))
                    buf.clear()
                continue
            try:
                data = os.read(master,65536)
            except OSError:
                break
            if not data: break
            buf.extend(data)
        if buf: frames.append(bytes(buf))
    finally:
        os.close(master)
        if p.poll() is None: p.terminate()
        try: p.wait(timeout=2)
        except subprocess.TimeoutExpired:
            p.kill()
            p.wait()
    data = b"".join(frames)
    print(name, len(frames), len(data), flush=True)
    if name == "cat":
        frames = [data[i:i+32768] for i in range(0,len(data),32768)]
    with (out / name).open("wb") as f:
        for frame in frames: f.write(struct.pack(">I",len(frame))+frame)
    if len(frames)<10 or (name=="pi" and b"Testing" not in data):
        raise RuntimeError(f"Check private capture: {out/name}")

with tempfile.TemporaryDirectory() as tmp:
    home = pathlib.Path(tmp)
    env.update(HOME=tmp, XDG_CONFIG_HOME=tmp, PI_CODING_AGENT_DIR=tmp)
    (home/"sample.java").write_text("".join(
        f'    int result{i} = {i} * 42; // ASCII and 界 — processing terminal data\n' for i in range(8000)))
    capture("cat", ["cat","sample.java"], 3)
    capture("vim", ["vim","-Nu","NONE","-i","NONE","-n","-c","syntax on","sample.java"], 4,
            [(.6+i*.075,k) for i,k in enumerate([b"j",b"w",b"0",b"\x04",b"\x06",b"\x15"]*7)])
    (home/"btop.conf").write_text('shown_boxes = "cpu"\nclock_format = ""\n')
    capture("btop", ["btop","-c","btop.conf","-u","100","--force-utf"], 4)
    with http.server.HTTPServer(("127.0.0.1",0), Model) as server:
        threading.Thread(target=server.serve_forever,daemon=True).start()
        provider=dict(baseUrl=f"http://127.0.0.1:{server.server_port}/v1",api="openai-completions",
                      apiKey="dummy",models=[dict(id="test")])
        (home/"models.json").write_text(json.dumps(dict(providers=dict(localbench=provider))))
        capture("pi", pi_cmd+["--no-session","-ne","--no-skills","--no-tools","--model","localbench/test",
                               "Render the sample"], 7)
