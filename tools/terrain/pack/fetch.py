#!/usr/bin/env python3
"""版ごとの公式サーバーと名前の対応表を集める。使い方: fetch.py versions.txt 作業フォルダ
できる物: <作業>/<版>/{server.jar,libs/*.jar,mojang.txt,intermediary.tiny,srg.tsrg}（対応表は、ある版だけ）"""
import concurrent.futures as cf, hashlib, io, json, os, re, sys, time, urllib.error, urllib.request, zipfile
LIST, OUT = sys.argv[1], sys.argv[2]
def get(url, sha1=None):
    for i in range(6):
        try:
            b = urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "maven-fetch/1.0"}), timeout=120).read()
            if sha1 and hashlib.sha1(b).hexdigest() != sha1: raise IOError("sha1 が違う: " + url)
            return b
        except urllib.error.HTTPError as e:
            if e.code < 500: raise IOError(f"{e.code}: {url}")
            err = e
        except Exception as e: err = e
        time.sleep(2 ** i)
    raise err
def put(path, b):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path + ".tmp", "wb") as f: f.write(b)
    os.replace(path + ".tmp", path)
index = {v["id"]: v for v in json.loads(get("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"))["versions"]}
mcp = re.findall(r"<version>([^<]+)</version>", get("https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_config/maven-metadata.xml").decode())
def one(v):
    d = f"{OUT}/{v}"
    if os.path.exists(d + "/ok"): return
    dl = json.loads(get(index[v]["url"], index[v]["sha1"]))["downloads"]
    z = zipfile.ZipFile(io.BytesIO(get(dl["server"]["url"], dl["server"]["sha1"])))
    for n in z.namelist():
        if n.startswith("META-INF/versions/") and n.endswith(".jar"): put(d + "/server.jar", z.read(n))
        if n.startswith("META-INF/libraries/") and n.endswith(".jar"): put(d + "/libs/" + os.path.basename(n), z.read(n))
    if "server_mappings" in dl:  # 26.1 以降は難読化されていない
        put(d + "/mojang.txt", get(dl["server_mappings"]["url"], dl["server_mappings"]["sha1"]))
        put(d + "/intermediary.tiny", zipfile.ZipFile(io.BytesIO(get(f"https://maven.fabricmc.net/net/fabricmc/intermediary/{v}/intermediary-{v}-v2.jar"))).read("mappings/mappings.tiny"))
        if v in mcp and tuple(map(int, (v + ".0").split(".")[1:3])) < (20, 5):  # Forge が SRG の名前を使うのは 1.20.4 まで
            b = get(f"https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_config/{v}/mcp_config-{v}.zip")
            put(d + "/srg.tsrg", zipfile.ZipFile(io.BytesIO(b)).read("config/joined.tsrg"))
    put(d + "/ok", b"")
vs = [l.split()[0] for l in open(LIST) if l.strip() and l[0] != "#"]
with cf.ThreadPoolExecutor(6) as e: list(e.map(one, vs))
