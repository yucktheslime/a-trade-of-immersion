"""Exercise independent native server mod loading, MCA summon, and clean save."""
import pathlib, queue, re, subprocess, sys, threading, time
root = pathlib.Path(sys.argv[1]).resolve()
mode = sys.argv[2]
assert mode in ('core', 'body', 'both')
assert root.name == 'toi-native' and (root / 'run.sh').is_file()
assert not (root / 'smoke-world').exists(), 'require fresh disposable world'
lines = queue.Queue()
log = (root / 'smoke-console.log').open('w', encoding='utf-8', buffering=1)
p = subprocess.Popen(['bash','run.sh','nogui'], cwd=root, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                     stderr=subprocess.STDOUT, text=True, encoding='utf-8', errors='replace', bufsize=1)
seen = []
def reader():
    for s in p.stdout:
        log.write(s); print(s, end='', flush=True); lines.put(s)
    lines.put(None)
t = threading.Thread(target=reader, daemon=True); t.start()
def wait(pattern, seconds):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        try: s = lines.get(timeout=min(1, max(.01,end-time.monotonic())))
        except queue.Empty:
            if p.poll() is not None: raise RuntimeError(f'Server exited {p.returncode}, waiting for {pattern}')
            continue
        if s is None: raise RuntimeError(f'EOF awaiting {pattern}')
        seen.append(s)
        if re.search(pattern, s): return
    raise TimeoutError(pattern)
def cmd(s):
    if p.poll() is not None: raise RuntimeError(f'Server exited before {s}')
    p.stdin.write(s+'\n'); p.stdin.flush()
def success(command, marker):
    cmd('scoreboard players set smoke toi_smoke 0')
    cmd('execute store success score smoke toi_smoke run '+command)
    cmd(f'execute if score smoke toi_smoke matches 1 run say {marker}')
    wait(r'\[Server\]\s*'+marker+r'\b', 60)
try:
    wait(r'Done \([^)]*\)! For help, type "help"', 600)
    joined = ''.join(seen)
    assert ('A Trade of Immersion initializing' in joined) == (mode != 'body'), 'wrong TOI initialization'
    assert ('MCA Body Shapes ready' in joined) == (mode != 'core'), 'wrong addon initialization'
    cmd('scoreboard objectives add toi_smoke dummy')
    success('forceload add 0 0', 'SMOKE_CHUNK_FORCED')
    success('summon mca:female_villager 0 100 0 {Tags:["toi_smoke_npc"],PersistenceRequired:1b,NoGravity:1b}', 'SMOKE_SUMMONED')
    cmd('execute if entity @e[type=mca:female_villager,tag=toi_smoke_npc,limit=1] run say SMOKE_NPC_OK')
    wait(r'\[Server\]\s*SMOKE_NPC_OK\b', 60)
    if mode != 'core':
        success('mcabody get @e[type=mca:female_villager,tag=toi_smoke_npc,limit=1]', 'SMOKE_BODY_COMMAND_OK')
    cmd('save-all flush')
    cmd('stop')
    wait(r'Stopping server', 60)
    rc = p.wait(timeout=120)
    assert rc == 0, f'nonzero server exit {rc}'
    t.join(timeout=5)
    assert (root / 'smoke-world' / 'level.dat').is_file(), 'missing saved world'
    print(f'PASS native server mode {mode}', flush=True)
finally:
    if p.poll() is None:
        try:
            cmd('stop'); p.wait(timeout=30)
        except (OSError, RuntimeError, subprocess.TimeoutExpired):
            p.terminate()
            try: p.wait(timeout=10)
            except subprocess.TimeoutExpired: p.kill(); p.wait()
    t.join(timeout=5); log.close()
