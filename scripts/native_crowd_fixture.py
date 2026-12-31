"""Paired isolated native server performance fixture. No player/profile/provider/database."""
import json, pathlib, queue, re, statistics, subprocess, sys, threading, time
root=pathlib.Path(sys.argv[1]).resolve()
mode=sys.argv[2]
assert root.name == 'toi-native-'+mode and mode in ('baseline','core','body','both')
assert (root/'run.sh').is_file() and not (root/'smoke-world').exists()
q=queue.Queue()
log=(root/'crowd-console.log').open('w',buffering=1,encoding='utf-8')
proc=subprocess.Popen(['bash','run.sh','nogui'],cwd=root,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding='utf-8',errors='replace',bufsize=1)
def reader():
    for line in proc.stdout:
        log.write(line);q.put(line)
    q.put(None)
threading.Thread(target=reader,daemon=True).start()
def wait(pattern, seconds=120):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        try: line=q.get(timeout=min(1,max(.01,end-time.monotonic())))
        except queue.Empty:
            if proc.poll() is not None: raise RuntimeError(f'process ended {proc.returncode}: {pattern}')
            continue
        if line is None: raise RuntimeError(f'EOF: {pattern}')
        m=re.search(pattern,line,re.I)
        if m:return m
    raise TimeoutError(pattern)
def cmd(s):
    assert proc.poll() is None
    proc.stdin.write(s+'\n');proc.stdin.flush()
def say(s):
    cmd('say '+s);wait(r'\[Server\]\s*'+s+r'\b')
try:
    wait(r'Done \([^)]*\)! For help, type "help"',600)
    joined=(root/'crowd-console.log').read_text(errors='replace')
    assert ('A Trade of Immersion initializing' in joined)==(mode in ('core','both'))
    assert ('MCA Body Shapes ready' in joined)==(mode in ('body','both'))
    cmd('gamerule doMobSpawning false');cmd('gamerule randomTickSpeed 0');cmd('time set day')
    cmd('forceload add 0 0');cmd('fill 0 99 0 15 99 15 minecraft:stone')
    for wall in ('0 100 0 0 102 15','15 100 0 15 102 15','0 100 0 15 102 0','0 100 15 15 102 15'):
        cmd('fill '+wall+' minecraft:stone')
    cmd('scoreboard objectives add crowd_count dummy')
    for i in range(64):
        x=1.5+1.7*(i%8);z=1.5+1.7*(i//8)
        uid='[I;0,0,0,'+str(2000+i)+']'
        sex='female' if i%2==0 else 'male'
        cmd(f'summon mca:{sex}_villager {x} 100 {z} {{UUID:{uid},Age:0,Tags:["toi_crowd_test"],PersistenceRequired:1b}}')
    cmd('execute store result score crowd crowd_count if entity @e[tag=toi_crowd_test]')
    cmd('execute if score crowd crowd_count matches 64 run say CROWD_ALL_64')
    wait(r'\[Server\]\s*CROWD_ALL_64\b',120)
    # Warm-up and then sample fixed tick workloads. No active clients or TTS/LLM requests.
    # This measures server tick workload, not actual TPS in a populated player session.
    pattern=r'Sprint (?:finished|completed) with\s+([\d,.]+)\s*(?:TPS|ticks per second),?\s*(?:or|and)?\s*([\d,.]+)\s*ms(?: per tick)?'
    cmd('tick sprint 200');warm=wait(pattern,300)
    data=[]
    for j in range(3):
        cmd('tick sprint 400');m=wait(pattern,300)
        data.append({'tps':float(m.group(1).replace(',','')),'mspt':float(m.group(2).replace(',',''))})
    cmd('execute store result score crowd crowd_count if entity @e[tag=toi_crowd_test]')
    cmd('execute if score crowd crowd_count matches 64 run say CROWD_RETAINED_64')
    wait(r'\[Server\]\s*CROWD_RETAINED_64\b',60)
    if mode in ('body','both'):
        cmd('execute store success score test crowd_count run mcabody get @e[type=mca:female_villager,tag=toi_crowd_test,limit=1]')
        cmd('execute if score test crowd_count matches 1 run say CROWD_BODY_OK');wait(r'\[Server\]\s*CROWD_BODY_OK\b',60)
    cmd('save-all flush');cmd('stop');wait(r'Stopping server',60);assert proc.wait(timeout=120)==0
    assert (root/'smoke-world/level.dat').is_file()
    report={'mode':mode,'entities':64,'warmup':200,'sprint_ticks':400,'samples':data,'median_mspt':statistics.median(x['mspt'] for x in data)}
    (root/'crowd-result.json').write_text(json.dumps(report,indent=2))
    print('PASS_NATIVE_CROWD '+json.dumps(report),flush=True)
finally:
    if proc.poll() is None:
        try:cmd('stop');proc.wait(timeout=30)
        except Exception:proc.kill();proc.wait()
    log.close()
