"""Reproduce actual MCA observation and persistence with the exact delivered TOI JAR.
Runs only in a throwaway no-player flat test world on CI using the mock AI backend.
"""
from pathlib import Path
import json, queue, re, subprocess, sys, threading, time, uuid
root = Path(sys.argv[1]).resolve()
assert root.name == "toi-native" and (root / "run.sh").is_file()
assert not (root / "smoke-world").exists()
config = json.loads((root / "config/tradeofimmersion.json").read_text())
assert config["aiBackend"] == "mock" and config["voiceEnabled"] is False and config["aiProximityRange"] == 0 and config["aiMaxActiveNpcs"] == 0
mem = root / "smoke-world/data/tradeofimmersion/npcs"
ids = {"victim":101,"visible":102,"occluded":103,"far":104}
def entries(role, kind):
    p=mem/(str(uuid.UUID(int=ids[role]))+".json")
    if not p.exists(): return []
    return [x for x in json.loads(p.read_text()).get("events",[]) if x.get("who")==kind]
def verify(names):
    for role,kind in [("victim","experienced_attack"),("visible","witnessed_attack")]:
        observed=entries(role,kind)
        assert len(observed)==len(names),(role,kind,observed)
        assert all(name in row["text"] and "attacked" in row["text"] for name,row in zip(names,observed)),(role,observed)
    for role in ["occluded","far"]:
        assert entries(role,"witnessed_attack")==[],(role,entries(role,"witnessed_attack"))
    assert not list(mem.glob("*.tmp")), "atomic memory write left temp files"
class Server:
    def __init__(self, phase):
        self.lines=queue.Queue()
        self.log=(root/f"continuity-{phase}.log").open("w",encoding="utf-8",buffering=1)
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

def attack(server,name,x,z,marker):
    server.success(f"summon minecraft:pig {x} 100 {z} {{CustomName:'{{\"text\":\"{name}\"}}',Tags:[\"{name}\"],NoAI:1b,NoGravity:1b,Silent:1b}}","ASSAILANT_"+marker)
    server.success(f"damage @e[tag=toi_victim,limit=1] 1 minecraft:mob_attack by @e[tag={name},limit=1]", "DAMAGE_"+marker)

s=Server("first")
try:
    s.ready()
    s.cmd("gamerule doMobSpawning false");s.cmd("gamerule doDaylightCycle false");s.cmd("time set day")
    s.cmd("scoreboard objectives add toi_fixture dummy")
    s.success("forceload add 0 0 32 15","CHUNKS_LOADED")
    s.success("fill 4 99 4 32 99 15 minecraft:stone","PLATFORM")
    s.success("fill 5 100 11 11 104 11 minecraft:stone","OCCLUSION_WALL")
    for role,typ,x,z in [("victim","male",8,8),("visible","female",12,8),("occluded","female",8,14),("far","male",28,8)]:
        s.success(f'summon mca:{typ}_villager {x} 100 {z} {{UUID:[I;0,0,0,{ids[role]}],Tags:["toi_{role}"],PersistenceRequired:1b,NoAI:1b,NoGravity:1b,Silent:1b}}', "SUMMON_"+role.upper())
        s.present(role,"ONE")
    attack(s,"FixtureAssailantOne",10,8,"ONE")
    s.stop()
finally:s.cleanup()
verify(["FixtureAssailantOne"])
print("PASS first actual MCA attack: visible witness and victim only; controls excluded",flush=True)

s=Server("second")
try:
    s.ready()
    # Re-verify identity by fixed UUID after a clean process restart; no re-summoning.
    for role in ids:s.present(role,"TWO")
    attack(s,"FixtureAssailantTwo",9,9,"TWO")
    s.stop()
finally:s.cleanup()
verify(["FixtureAssailantOne","FixtureAssailantTwo"])
print("PASS native returning-villager memory continuity: same MCA UUID and two actual events, controls stayed empty",flush=True)
