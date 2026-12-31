"""Local synthetic reply/WAV server and actual Minecraft client/server exercise. No user data/provider calls."""
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from pathlib import Path
import io, json, os, re, signal, subprocess, sys, threading, time, wave
root=Path(sys.argv[1]).resolve(); repo=Path.cwd(); assert root.name=="toi-native" and not (root/"smoke-world").exists()
clientdir=repo/"neoforge/run-client-fixture"; (clientdir/"config").mkdir(parents=True,exist_ok=True)
mca={"enableOnlineTTS":False,"enableVillagerChatAI":False,"onlineTTSServer":"http://127.0.0.1:19091/","player2Url":"http://127.0.0.1:19091/","elevenlabsPrivateAPIkey":""}
for dest in [clientdir,root]:
    (dest/"config/mca.json").write_text(json.dumps(mca))
(clientdir/"config/tradeofimmersion.json").write_text(json.dumps({"dialogueBox":True,"voicePlay":True,"voiceVillagers":True,"aiBackend":"mock","voiceEnabled":False}))
buf=io.BytesIO()
with wave.open(buf,"wb") as w:
    w.setnchannels(1);w.setsampwidth(2);w.setframerate(24000);w.writeframes(b"\0\0"*12000)
wav=buf.getvalue(); trace=[];lock=threading.Lock()
class Stub(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def out(self,status,obj):
        body=json.dumps(obj).encode(); self.send_response(status);self.send_header("Content-Type","application/json");self.send_header("Content-Length",str(len(body)));self.end_headers();self.wfile.write(body)
    def do_GET(self):
        self.out(200,{"ok":True,"capabilities":["speak","minecraft_actions"],"server_version":"fixture","schema":1})
    def do_POST(self):
        n=int(self.headers.get("Content-Length",0));raw=self.rfile.read(n)
        try:d=json.loads(raw)
        except Exception:d={}
        with lock:trace.append({"path":self.path,"body":d})
        if "fixture-direct-never-send" in raw.decode(errors="replace") or "fixture-public-never-send" in raw.decode(errors="replace"):
            self.out(400,{"ok":False,"error":{"code":"unexpected_secret"}});return
        if self.path.endswith("turn.php"):
            reply="Fixture fallback response." if "fallback" in d.get("text","") else "Fixture normal response."
            self.out(200,{"ok":True,"request_id":d.get("request_id"),"npc_id":d.get("npc",{}).get("id"),"generation":1,"reply":reply,"actions":[],"rejected_actions":[],"logged":True})
        elif self.path.endswith("speak.php"):
            if "Fixture fallback response" in d.get("text",""):
                self.out(503,{"ok":False,"error":{"code":"tts_unavailable"}})
            else:
                self.send_response(200);self.send_header("Content-Type","audio/wav");self.send_header("X-Voice-Pitch","1.02");self.send_header("Content-Length",str(len(wav)));self.end_headers();self.wfile.write(wav)
        else:self.out(200,{"ok":True,"logged":True,"generation":1})
http=ThreadingHTTPServer(("127.0.0.1",19091),Stub)
threading.Thread(target=http.serve_forever,daemon=True).start()
serverlog=root/"fixture-server.log";clientlog=root/"fixture-client.log"
sf=serverlog.open("w",encoding="utf-8");cf=clientlog.open("w",encoding="utf-8")
server=subprocess.Popen(["bash","run.sh","nogui"],cwd=root,stdin=subprocess.PIPE,stdout=sf,stderr=subprocess.STDOUT,text=True,start_new_session=True)
client=None
def wait_log(path,token,seconds,proc):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        text=path.read_text(errors="replace")
        if re.search(token,text):return text
        if proc.poll() is not None:raise RuntimeError(f"{path.name} exited {proc.returncode}; awaiting {token}\n{text[-8000:]}")
        if "TOI_CLIENT_FIXTURE FAIL" in text:raise RuntimeError(text[-8000:])
        time.sleep(2)
    raise TimeoutError(f"awaiting {token}\n{path.read_text(errors='replace')[-8000:]}")
def cmd(s):
    server.stdin.write(s+"\n");server.stdin.flush()
try:
    wait_log(serverlog,r'Done \([^)]*\)! For help, type "help"',600,server)
    env=os.environ.copy();env["ALSOFT_DRIVERS"]="null"
    client=subprocess.Popen(["xvfb-run","-a","./gradlew",":neoforge:runClient","--no-daemon","--max-workers=2","--console=plain"],cwd=repo,stdout=cf,stderr=subprocess.STDOUT,env=env,start_new_session=True)
    txt=wait_log(serverlog,r"\] \[minecraft/MinecraftServer\]: [^\n]+ joined the game",480,server)
    m=re.findall(r"\[minecraft/MinecraftServer\]: (\w+) joined the game",txt);assert m,txt[-3000:]
    player=m[-1]
    cmd("gamerule doMobSpawning false");cmd("time set day");cmd("forceload add 0 0")
    cmd("fill 4 99 4 15 99 15 minecraft:stone")
    cmd(f"tp {player} 8 100 8")
    cmd("summon mca:female_villager 11 100 8 {Age:0,NoAI:1b,NoGravity:1b,PersistenceRequired:1b}")
    txt=wait_log(clientlog,r"TOI_CLIENT_FIXTURE PASS_ALL",240,client)
    for marker in ["PASS_DIRECT_SECRET_BLOCK","PASS_PUBLIC_SECRET_BLOCK","PASS_NORMAL_DIALOGUE_AND_CLIENT_WAV","PASS_NATIVE_FALLBACK_ONCE"]:
        assert f"TOI_CLIENT_FIXTURE {marker}" in txt,marker
    with lock:
        turns=[r for r in trace if r["path"].endswith("turn.php")]
        speech=[r for r in trace if r["path"].endswith("speak.php")]
        assert len(turns)==2,turns
        assert len([r for r in speech if "Fixture normal response" in r["body"].get("text","")])==1,speech
        assert len([r for r in speech if "Fixture fallback response" in r["body"].get("text","")])==1,speech
        assert not any("fixture-direct-never-send" in json.dumps(r) or "fixture-public-never-send" in json.dumps(r) for r in trace)
    print("PASS actual client/server direct and public sensitive speech block, WAV delivery and single native fallback invocation",flush=True)
finally:
    (root/"fixture-stub-trace.json").write_text(json.dumps(trace,indent=2))
    if client and client.poll() is None:
        os.killpg(client.pid,signal.SIGTERM)
        try:client.wait(timeout=20)
        except subprocess.TimeoutExpired:os.killpg(client.pid,signal.SIGKILL);client.wait()
    if server.poll() is None:
        try:cmd("stop");server.wait(timeout=30)
        except (OSError,subprocess.TimeoutExpired):os.killpg(server.pid,signal.SIGTERM);server.wait(timeout=20)
    http.shutdown();sf.close();cf.close()
