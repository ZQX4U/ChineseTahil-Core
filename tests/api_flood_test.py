#!/usr/bin/env python3
# ChineseTahil Core - tes flood API lokal (bukan VPS hidup)
import json, os, socket, subprocess, sys, tempfile, time, urllib.request
_tmp = tempfile.mkdtemp(prefix="ct-api-flood-")
env = dict(os.environ, CT_API_PORT="18333", CT_API_BIND="127.0.0.1",
           CT_DATA_DIR=_tmp)  # data sementara: data/ proyek tidak disentuh
proc = subprocess.Popen([sys.executable, "api.py"], cwd=os.path.expanduser("~/workspace/chinesetahil"),
                        env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
time.sleep(1.5)
def raw(payload):
    s = socket.create_connection(("127.0.0.1", 18333), timeout=5); s.settimeout(5)
    s.sendall(payload); data = b""
    try:
        while True:
            c = s.recv(65536)
            if not c: break
            data += c
    except (socket.timeout, ConnectionResetError): pass
    s.close(); return data
try:
    print("GET /chain:", raw(b"GET /chain HTTP/1.1\r\nHost: x\r\n\r\n")[:60])
    print("smuggling TE+CL:", raw(b"POST /tx HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\nContent-Length: 2\r\n\r\n{}")[:60])
    print("CL ganda:", raw(b"POST /tx HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\nContent-Length: 2\r\n\r\n{}")[:60])
    print("body raksasa:", raw(b"POST /tx HTTP/1.1\r\nHost: x\r\nContent-Length: 99999999\r\n\r\n{}")[:60])
    print("method PUT:", raw(b"PUT /tx HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n")[:60])
    print("path traversal:", raw(b"GET /../chinesetahil.py HTTP/1.1\r\nHost: x\r\n\r\n")[:60])
    print("balance alamat jahat:", raw(b"GET /balance/%3Cscript%3E HTTP/1.1\r\nHost: x\r\n\r\n")[:60])
    t0=time.time(); codes=[]
    for i in range(80):
        r = raw(b"POST /tx HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\n\r\n{}")
        codes.append(r.split(b" ")[1].decode() if b" " in r else "?")
    print(f"flood 80 POST /tx invalid: {time.time()-t0:.1f} dtk, 429 muncul: {'429' in codes}, kode unik {sorted(set(codes))}")
    print("node API tetap hidup:", raw(b"GET /chain HTTP/1.1\r\nHost: x\r\n\r\n")[:40])
finally:
    proc.terminate()
