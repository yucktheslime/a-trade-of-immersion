"""Disposable native integration fixture: actual MCA witnesses, synthetic authoritative adapter."""
from pathlib import Path
import json, queue, re, subprocess, sys, threading, time, uuid
root=Path(sys.argv[1]).resolve()
assert root.name=="toi-native" and (root/"run.sh").is_file()
assert not (root/"smoke-world").exists()
config=json.loads((root/"config/tradeofimmersion.json").read_text())
assert config["aiBackend"]=="mock" and config["voiceEnabled"] is False and config["modIntegrationSources"]==["hearthwright_toi_integration"]
mem=root/"smoke-world/data/tradeofimmersion/npcs"
ids={"subject":201,"visible":202,"occluded":203,"far":204,"other":206,"mixed":207}
def records(role):
    p=mem/(str(uuid.UUID(int=ids[role]))+".json")
    if not p.exists(): return []
    return json.loads(p.read_text()).get("integrationEvents",[])
def verify():
    a=records("visible")
    assert len(a)==2,a
    n=next(x["fact"] for x in a if x["fact"]["kind"]=="NAMED")
    e=next(x["fact"] for x in a if x["fact"]["kind"]=="EVOLVED")
    assert n["kind"]=="NAMED" and n["actorName"]=="FixtureNamer" and n["currentName"]=="FixtureGork",n
    assert n["subjectId"]==e["subjectId"]==str(uuid.UUID(int=201)),a
    assert e["kind"]=="EVOLVED" and e["previousRace"]=="tensura:goblin" and e["currentRace"]=="tensura:hobgoblin" and not e.get("actorId"),e
    assert len(records("occluded"))==1 and records("occluded")[0]["fact"]["kind"]=="EVOLVED"
    assert not records("far")
    m=[x["fact"] for x in records("mixed")]
    assert len(m)==2 and {x["subjectId"] for x in m}=={str(uuid.UUID(int=201)),str(uuid.UUID(int=206))}
    assert (mem/"integration_speech_scope_v1").is_file()
    assert not list(mem.glob("*.tmp"))
class Server:
    def __init__(self, phase):
        self.lines=queue.Queue()
        self.log=(root/f"integration-{phase}.log").open("w",encoding="utf-8",buffering=1)
        self.p=subprocess.Popen(["bash","run.sh","nogui"],cwd=root,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding="utf-8",errors="replace",bufsize=1)
        self.t=threading.Thread(target=self.reader,daemon=True);self.t.start()
    def reader(self):
        for line in self.p.stdout:
            self.log.write(line);print(line,end="",flush=True);self.lines.put(line)
        self.lines.put(None)
    def wait(self, pattern, seconds=90):
        deadline=time.monotonic()+seconds
        while time.monotonic()<deadline:
            try: line=self.lines.get(timeout=min(1,max(.01,deadline-time.monotonic())))
            except queue.Empty:
                if self.p.poll() is not None:raise RuntimeError(f"server exited, waiting for {pattern}")
                continue
            if line is None:raise RuntimeError(f"EOF waiting for {pattern}")
            if "FAIL NATIVE_PRODUCER" in line: raise RuntimeError(line)
            if re.search(pattern,line):return
        raise TimeoutError(pattern)
    def cmd(self,s):
        if self.p.poll() is not None:raise RuntimeError("server already exited")
        self.p.stdin.write(s+"\n");self.p.stdin.flush()
    def ready(self):self.wait(r'Done \([^)]*\)! For help, type "help"',600)
    def marker(self, marker):self.wait(r'\[Server\]\s*'+marker+r'\b')
    def success(self, command, marker):
        self.cmd("scoreboard players set fixture toi_fixture 0")
        self.cmd("execute store success score fixture toi_fixture run "+command)
        self.cmd("execute if score fixture toi_fixture matches 1 run say "+marker)
        self.marker(marker)
    def present(self, role, phase):
        self.cmd(f'execute if entity @e[tag=toi_{role},nbt={{UUID:[I;0,0,0,{ids[role]}]}},limit=1] run say ID_{role.upper()}_{phase}')
        self.marker(f"ID_{role.upper()}_{phase}")
    def stop(self):
        self.cmd("save-all flush")
        self.cmd("stop")
        self.wait("Stopping server")
        assert self.p.wait(timeout=120)==0
    def cleanup(self):
        if self.p.poll() is None:
            try:self.cmd("stop");self.p.wait(timeout=30)
            except (RuntimeError,OSError,subprocess.TimeoutExpired):
                self.p.terminate()
                try:self.p.wait(timeout=10)
                except subprocess.TimeoutExpired:self.p.kill();self.p.wait()
        self.t.join(timeout=5);self.log.close()

from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
requests=[]
class Stub(BaseHTTPRequestHandler):
    def do_GET(self):
        data=json.dumps({"ok":True,"capabilities":[]}).encode()
        self.send_response(200);self.send_header("Content-Type","application/json");self.end_headers();self.wfile.write(data)
    def do_POST(self):
        assert self.path.endswith("/turn.php"),self.path
        data=json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        requests.append(data)
        (root/"mock-http-requests.json").write_text(json.dumps(requests,indent=2))
        response=json.dumps({"ok":True,"reply":"fixture-ack"}).encode()
        self.send_response(200);self.send_header("Content-Type","application/json");self.end_headers();self.wfile.write(response)
stub=ThreadingHTTPServer(("127.0.0.1",18882),Stub)
threading.Thread(target=stub.serve_forever,daemon=True).start()
s=Server("first")
try:
    s.ready()
    s.cmd("gamerule doMobSpawning false");s.cmd("gamerule doDaylightCycle false");s.cmd("time set day")
    s.cmd("scoreboard objectives add toi_fixture dummy")
    s.success("forceload add 0 0 32 15","CHUNKS_LOADED")
    s.success("fill 4 99 4 32 99 15 minecraft:stone","PLATFORM")
    s.success("fill 5 100 11 11 104 11 minecraft:stone","OCCLUSION_WALL")
    s.success('summon tensura:goblin 8 100 8 {UUID:[I;0,0,0,201],Tags:["toi_subject"],PersistenceRequired:1b,NoAI:1b,NoGravity:1b,Silent:1b}',"SUMMON_SUBJECT")
    s.present("subject","ONE")
    s.success('summon tensura:goblin 28 100 8 {UUID:[I;0,0,0,206],Tags:["toi_other"],PersistenceRequired:1b,NoAI:1b,NoGravity:1b,Silent:1b}',"SUMMON_OTHER")
    s.present("other","ONE")
    for role,typ,x,z in [("visible","female",12,8),("occluded","female",8,14),("far","male",8,14),("mixed","male",30,8)]:
        s.success(f'summon mca:{typ}_villager {x} 100 {z} {{UUID:[I;0,0,0,{ids[role]}],Tags:["toi_{role}"],PersistenceRequired:1b,NoAI:1b,NoGravity:1b,Silent:1b}}',"SUMMON_"+role.upper())
        s.present(role,"ONE")
    s.cmd("toi_integration_fixture record")
    s.wait("PASS_INTEGRATION_RECORD")
    s.stop()
finally:s.cleanup()
verify()
print("PASS native MCA witness and context isolation, actual Tensura native name call by synthetic ServerPlayer and same-UUID native evolution",flush=True)

s=Server("restart")
try:
    s.ready()
    for role in ids:s.present(role,"TWO")
    s.cmd("toi_integration_fixture verify")
    s.wait("PASS_INTEGRATION_RESTART")
    s.stop()
finally:s.cleanup()
verify()
print("PASS native restart and world speech-scope barrier, same MCA UUID and two typed facts; controls empty",flush=True)

assert len(requests)==4,requests
for item in requests:
    role=item["npc"]["name"]; c=item["context"]["integration_memory"]
    assert item["text"]=="What happened to FixtureGork?" and len(c)<=200,item
    assert ("FixtureNamer" in c)==(role=="both"),item
    assert ("hobgoblin" in c)==(role!="neither"),item
    assert "WrongNamer" not in c and "was involved" not in c,item
    assert not any(str(uuid.UUID(int=i)) in c for i in ids.values()),item
assert {x["npc"]["name"] for x in requests}=={"both","evolution","neither","mixed"}
print("PASS four actual serialized loopback Kagrenac requests, no real provider",flush=True)
stub.shutdown()
