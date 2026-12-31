"""Test-only native NeoForge MCA portraits with pinned production TOI and loopback mock.

No real profile, player, server, provider, database, user data, client screenshot or API key.
The fixture uses actual summoned MCA villagers and a separate fixture command JAR, never
rebuilds or modifies the production JAR. The HTTP stub records only synthetic test requests.
"""
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from pathlib import Path
import json, os, re, signal, struct, subprocess, sys, threading, time, uuid, zlib

root = Path(sys.argv[1]).resolve()
assert root.name == "toi-portrait-native" and (root / "run.sh").is_file()
assert not (root / "smoke-world").exists()
assert (root / "mods/a-trade-of-immersion-neoforge-0.6.8.jar").is_file()
config = json.loads((root / "config/tradeofimmersion.json").read_text())
assert config["kagrenacBaseUrl"] == "http://127.0.0.1:19091"
assert config["kagrenacToken"] == "portrait-fixture-local-token"
assert config["aiBackend"] == "kagrenac" and config["voiceEnabled"] is False
assert config["kagrenacLogEvents"] is False and config["kagrenacFallback"] == "none"
assert config["aiMaxActiveNpcs"] == 0 and config["aiProximityRange"] == 0
assert "server-ip=127.0.0.1" in (root / "server.properties").read_text()
assert "-Dtoi.portrait.fixture=true" in (root / "user_jvm_args.txt").read_text()

expected_id = "v-" + str(uuid.UUID(int=201))
trace = []
errors = []
lock = threading.Lock()
class Stub(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass
    def out(self,status,obj):
        body=json.dumps(obj).encode()
        self.send_response(status)
        self.send_header("Content-Type","application/json")
        self.send_header("Content-Length",str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_GET(self):
        if self.path == "/health.php":
            self.out(200, {"ok":True, "capabilities":["bio_sync","mca_stock_geometry_portraits"], "schema":"fixture", "server_version":"fixture"})
        else:
            with lock:
                errors.append("unexpected GET")
            self.out(400,{"ok":False,"error":{"code":"unexpected_endpoint"}})
    def do_POST(self):
        try:
            n = int(self.headers.get("Content-Length","0"))
            assert 0 < n <= 16384, "invalid request size"
            assert self.path == "/npc_bio.php", "unexpected POST"
            assert self.headers.get("Authorization") == "Bearer portrait-fixture-local-token", "wrong fixture bearer"
            body = json.loads(self.rfile.read(n))
            assert body["protocol"] == 1 and len(body["npcs"]) == 1, "unexpected bio batch"
            npc = body["npcs"][0]
            assert set(npc) <= {"id","name","role","bio","portrait_pixels"}, "unexpected payload field"
            assert npc["id"] == expected_id, "not the known server MCA UUID"
            portrait = npc["portrait_pixels"]
            assert isinstance(portrait,list) and len(portrait) in (0,1024), "invalid pixel count"
            assert all(type(p) is int and -1 <= p <= 0xffffff for p in portrait), "invalid numeric pixels"
            assert all(word not in json.dumps(body).lower() for word in ("portraitfixtureplayer","immersive_library:","http://","screenshot"))
            with lock:
                trace.append(body)
                count=len(trace)
            if count == 1:
                self.out(503,{"ok":False,"error":{"code":"fixture_retry"}})
            else:
                self.out(200,{"ok":True,"stored":1,"unchanged":0,"portraits_changed":1})
        except (ValueError,KeyError,AssertionError,TypeError) as error:
            with lock:
                errors.append(str(error))
            self.out(400,{"ok":False,"error":{"code":"fixture_payload_rejected"}})

http = ThreadingHTTPServer(("127.0.0.1",19091),Stub)
threading.Thread(target=http.serve_forever,daemon=True).start()
log = root/"portrait-native.log"
stream = log.open("w", encoding="utf-8")
env = os.environ.copy()
# Absolutely no inherited LLM/STT/Kagrenac provider or copied server credentials.
for key in list(env):
    if key.startswith(("TOI_", "KAGRENAC_", "OPENAI_", "ANTHROPIC_", "OPENROUTER_", "ELEVENLABS_")):
        env.pop(key,None)
server = subprocess.Popen(["bash","run.sh","nogui"],cwd=root,stdin=subprocess.PIPE,
                          stdout=stream, stderr=subprocess.STDOUT,text=True,env=env,start_new_session=True)

def wait_log(pattern, seconds=120):
    deadline = time.monotonic() + seconds
    while time.monotonic()<deadline:
        text=log.read_text(errors="replace")
        if re.search(pattern,text): return text
        if "TOI_PORTRAIT_FIXTURE FAIL" in text:
            raise RuntimeError(text[-12000:])
        if server.poll() is not None:
            raise RuntimeError("server exited before "+pattern+"\n"+text[-12000:])
        time.sleep(1)
    raise TimeoutError("awaiting "+pattern+"\n"+log.read_text(errors="replace")[-12000:])

def cmd(s):
    server.stdin.write(s+"\n")
    server.stdin.flush()

def marker(name):
    wait_log(r"\[Server\]\s*"+name+r"\b")

def force_success(command,name):
    cmd("scoreboard players set fixture toi_fixture 0")
    cmd("execute store success score fixture toi_fixture run "+command)
    cmd("execute if score fixture toi_fixture matches 1 run say "+name)
    marker(name)

try:
    wait_log(r'Done \([^)]*\)! For help, type "help"',600)
    cmd("gamerule doMobSpawning false")
    cmd("gamerule doDaylightCycle false")
    cmd("time set day")
    cmd("scoreboard objectives add toi_fixture dummy")
    force_success("forceload add 0 0 15 15","PORTRAIT_CHUNKS")
    force_success("fill 4 99 4 15 99 15 minecraft:stone","PORTRAIT_PLATFORM")
    for i in range(201,206):
        pos=4+(i-201)*2
        force_success(f'summon mca:female_villager {pos} 100 8 {{UUID:[I;0,0,0,{i}],Tags:["toi_portrait_fixture"],Age:0,InfectionProgress:0f,PersistenceRequired:1b,NoAI:1b,NoGravity:1b,Silent:1b}}',
                      "PORTRAIT_SUMMON_"+str(i))
        cmd(f'execute if entity @e[tag=toi_portrait_fixture,nbt={{UUID:[I;0,0,0,{i}]}},limit=1] run say PORTRAIT_ID_{i}')
        marker("PORTRAIT_ID_"+str(i))
    cmd("toi_portrait_fixture")
    text = wait_log(r"TOI_PORTRAIT_FIXTURE PASS_ALL",180)
    for m in ["PASS_ACTUAL_MCA_1024_RGBA","PASS_HTTP_RETRY_AND_CACHE","PASS_MCA_DYE_AND_UNSUPPORTED_ASSET",
              "PASS_REAL_GENETIC_PALETTES","PASS_FOUR_PER_SWEEP","PASS_NO_PLAYER_SOURCE"]:
        assert "TOI_PORTRAIT_FIXTURE "+m in text, m
    with lock:
        assert not errors,errors
        assert len(trace)==5,trace
        images=[b["npcs"][0]["portrait_pixels"] for b in trace]
    assert len(images[0])==1024 and images[1]==images[0], "retied actual pixels differ"
    assert len(images[2])==1024 and images[2]!=images[0], "actual MCA dye didn't change pixels"
    assert images[3]==[], "unsupported actual variant didn't explicitly clear"
    assert images[4]==images[2], "restored stock appearance differs"
    # Artifact includes only the actual 32x32 synthetic villager pixels, not a screenshot or player.
    def png(pixels):
        raw=b"".join(b"\0"+b"".join((b"\0\0\0\0" if c == -1 else c.to_bytes(3,"big") + b"\xff") for c in pixels[y*32:(y+1)*32]) for y in range(32))
        def chunk(t,b): return struct.pack(">I",len(b))+t+b+struct.pack(">I",zlib.crc32(t+b)&0xffffffff)
        return b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",32,32,8,6,0,0,0))+chunk(b"IDAT",zlib.compress(raw))+chunk(b"IEND",b"")
    (root/"fixture-actual-head.png").write_bytes(png(images[0]))
    (root/"fixture-actual-redyed-head.png").write_bytes(png(images[2]))
    print("PASS actual native MCA server appearance + 1024 numeric pixel upload, cache/retry, dye, custom fallback, bounded sweep and player exclusion",flush=True)
finally:
    (root/"portrait-stub-trace.json").write_text(json.dumps({"requests":trace,"errors":errors},indent=2))
    if server.poll() is None:
        try:
            cmd("stop")
            server.wait(timeout=30)
        except (OSError,subprocess.TimeoutExpired):
            os.killpg(server.pid,signal.SIGTERM)
            try:
                server.wait(timeout=15)
            except subprocess.TimeoutExpired:
                os.killpg(server.pid,signal.SIGKILL)
                server.wait()
    http.shutdown()
    stream.close()
