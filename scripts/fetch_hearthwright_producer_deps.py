"""Download only pinned compile/runtime dependencies into a disposable directory."""
import sys, hashlib, subprocess, zipfile
from pathlib import Path
root=Path(sys.argv[1]).resolve();root.mkdir(parents=True,exist_ok=True)
records=[
("bookshelf-neoforge-1.21.1-21.1.81.jar",7606240,"19e88d40da2b6a114c2b808f7fb469d96e66a5379df0a8a43fcb7834498b3e76"),
("architectury-13.0.12-neoforge.jar",9608861,"aa558d884c9d35399bf5471e042d6be30c32e4a1cf0a5d06a4480ad49dba3ac0"),
("attributefix-neoforge-1.21.1-21.1.3.jar",7115922,"b2b20f3d44e824071284c14de3f4d3323d420e1c450040b339a5c37d2c382ad4"),
("cloth-config-15.0.166-neoforge.jar",10271212,"a9e5a11956b9e1600a7a11565987e2903cf20ef1208554c2daf8e6bba73c130f"),
("geckolib-neoforge-1.21.1-4.9.6.jar",9939003,"f1d8bb6beb736d566e1ef5f9cf53ffe32d820668c79ca4599c856c61f4aed9ee"),
("jupiter-2.3.7-1.21.1-neoforge.jar",7738312,"95af332af250f97fe2d9d288fe6b2057c266673a388348bf33756b0b693ace15"),
("manascore-neoforge-4.0.0.2.jar",8022425,"29c4bbdb2ff97518a655d189cb94fdca1f8807380e93c27d260bd75a188a508d"),
("mca-neoforge-7.7.36-beta.3+1.21.1.jar",8658484,"de4763d34a41cb84ffa392b87cdb23191beddda2323b56552a1a2fcd7c436fc3"),
("player-animation-lib-forge-2.0.4+1.21.1.jar",7389814,"dbe5de45f5cd60c0e5e47af14e6d564534a98456e973cf670cb881f6938eee92"),
("prickle-neoforge-1.21.1-21.1.11.jar",6961457,"ccf46c442ed3c7fe41ad056f0940560829ec4dd88360985dfacd78f4614eb167"),
("SmartBrainLib-neoforge-1.21.1-1.16.11.jar",7055149,"68036561cc5511766d54cc0deabc3fc3a5e68f9e3db2478f2574ec82b494374b"),
("tensura-neoforge-2.0.1.5.jar",9476869,"e89a4c8d3c67082ce4c21e8f0bf53098cf4cccf1b26499aa1ebb7b38b5540549"),
("TerraBlender-neoforge-1.21.1-4.1.0.8.jar",6054947,"edb34c388fe17ea88d0a7fd11174bbf8ae8f28a4c8ce886f1bf9a5cf0ebc36b8"),
("curios-neoforge-9.6.1-1.21.1.jar",9806453,"84188457b9ef22e74113f1856fca7ffeb1195445627bfdf976f2e3006f0f3f5b"),
("uranus-3.0-1.21.1-neoforge.jar",10400162,"4aca02e2c06923fba01525e48d0026f8cfd7068d623b9f564d3c017660ab8cb7"),
]
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import quote
def get(rec):
    name,id,want=rec
    dest=root/name
    subprocess.run(['curl','--retry','3','-fsSL',f'https://edge.forgecdn.net/files/{id//1000}/{id%1000}/{quote(name)}','-o',str(dest)],check=True)
    actual=hashlib.sha256(dest.read_bytes()).hexdigest()
    assert actual==want,(name,actual)
with ThreadPoolExecutor(max_workers=4) as pool:list(pool.map(get,records))
# Nested ManasCore libraries are runtime-supplied by the outer JAR, compile-only here.
nested=root/'nested';nested.mkdir(exist_ok=True)
with zipfile.ZipFile(root/'manascore-neoforge-4.0.0.2.jar') as z:
    for n in z.namelist():
        if n.startswith('META-INF/jars/') and n.endswith('.jar'):
            (nested/Path(n).name).write_bytes(z.read(n))
