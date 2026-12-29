#!/usr/bin/env python3
"""回环 REST Catalog 和内存对象存储，验证原生表 INSERT、快照提交和跨期扫描。"""
import hashlib
import json
import os
import runpy
import secrets
import subprocess
import threading
import time
import xml.etree.ElementTree as ET
from http.server import ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlsplit

fixture = runpy.run_path(str(Path(__file__).with_name("test-cloud-refresh.py")))
ROOT, ENGINES, NAMES = (fixture[k] for k in ("ROOT", "ENGINES", "NAMES"))
location, now, sessions = (fixture[k] for k in ("location", "now", "sessions"))
fixture["renewing"].set()
TTL = 3500
tables, objects, uploads, scans, written = {}, {}, {}, {}, {}
completed, rejected = [], []
lock = threading.Lock()
streaming = False
history_by_table, restarts, resumed = {}, {}, set()


def crc_entry(value):
    for _ in range(8):
        value = (value >> 1) ^ (0xC96C5795D7870F42 if value & 1 else 0)
    return value


CRC = [crc_entry(i) for i in range(256)]


def crc64(data):
    value = (1 << 64) - 1
    for b in data:
        value = CRC[(value ^ b) & 255] ^ (value >> 8)
    return str(value ^ ((1 << 64) - 1))


def wait_expiry(expiry):
    time.sleep(max(0, (expiry - now() + 100) / 1000))


def issue(name):
    return fixture["issue"](name, TTL)[0]


def table(name):
    meta = fixture["metadata"](name)
    meta["schemas"][0]["fields"].append({"id": 2, "name": "payload", "required": False, "type": "string"})
    meta["last-column-id"] = 2
    meta["properties"] = {"write.parquet.compression-codec": "uncompressed", "write.distribution-mode": "none"}
    return meta


class Handler(fixture["Handler"]):
    def send(self, data=b"", status=200, span=None, crc=None, tag=None):
        self.send_response(status)
        if status == 204:
            # 指标上报和删除成功后客户端可立即关闭连接，204 无正文。
            self.end_headers()
            return
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Last-Modified", "Thu, 01 Jan 2026 00:00:00 GMT")
        self.send_header("Content-Type", "application/xml" if data.startswith(b"<") else "application/octet-stream")
        self.send_header("ETag", '"' + (tag or hashlib.md5(data, usedforsecurity=False).hexdigest()) + '"')
        if span:
            self.send_header("Content-Range", span)
        if crc:
            self.send_header("x-cos-hash-crc64ecma", crc)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    # 模拟串行追加的元数据语义。数据文件、清单及快照均来自原生连接器。
    def catalog(self, path, name):
        if self.headers.get("Authorization") != "Bearer root":
            return self.reply({}, 403)
        if path.endswith("/metrics"):
            return self.send(status=204)
        if path.endswith("/token"):
            if path != f"/v1/{name}/databases/db/tables/orders/token":
                return self.reply({}, 404)
            config = issue(name)
            config.update({"lakehouse.session." + key: value for key, value in
                           dict(prefix=name, database="db", table="orders", root=location(name),
                                id=name, principal="root").items()})
            expires = int(config["lakehouse.session.expires-at-ms"])
            return self.reply({"token": config, "expiresAt": expires, "expiresAtMillis": expires})
        if path.endswith("/credentials"):
            if path != f"/v1/{name}/namespaces/db/tables/orders/credentials":
                return self.reply({}, 404)
            entry = {"prefix": location(name), "config": issue(name)}
            return self.reply({"credentials": [entry], "storage-credentials": [entry]})
        if path == "/v1/config":
            warehouse = parse_qs(urlsplit(self.path).query)["warehouse"][0]
            return self.reply({"defaults": {}, "overrides": {"prefix": warehouse}})
        if path.endswith("/orders") and name.startswith("ic"):
            if self.command == "GET" and "vended-credentials" not in self.headers.get("X-Iceberg-Access-Delegation", ""):
                return self.reply({}, 403)
            if name in completed:
                return self.reply({}, 409)
            meta = tables.setdefault(name, table(name))
            if self.command == "POST":
                payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                for update in payload["updates"]:
                    if update["action"] == "add-snapshot":
                        snap = update["snapshot"]
                        if snap.get("parent-snapshot-id", -1) != meta["current-snapshot-id"]:
                            return self.reply({}, 409)
                        meta["snapshots"].append(snap)
                        meta["last-sequence-number"] = snap["sequence-number"]
                    if update["action"] == "set-snapshot-ref":
                        sid = update["snapshot-id"]
                        meta["current-snapshot-id"] = sid
                        meta["refs"] = {"main": {"type": "branch", "snapshot-id": sid}}
                        meta["snapshot-log"].append({"timestamp-ms": now(), "snapshot-id": sid})
                        meta["last-updated-ms"] = now()
            version = len(meta["snapshots"]) + 1
            return self.reply({"metadata": meta, "metadata-location": location(name) + f"/metadata/v{version}.json",
                               "config": {"client.refresh-credentials-endpoint": path + "/credentials"},
                               "storage-credentials": [{"prefix": location(name), "config": issue(name)}]})
        if path.endswith("/orders"):
            key = name + "/db/orders/schema/schema-0"
            if key not in objects:
                self.store(name, key, json.dumps({"version": 3, "id": 0, "highestFieldId": 1,
                    "fields": [{"id": 0, "name": "id", "type": "BIGINT NOT NULL"},
                               {"id": 1, "name": "payload", "type": "STRING"}],
                    "primaryKeys": [], "partitionKeys": [], "options": {"bucket": "-1",
                    "file.format": "parquet", "file.compression": "uncompressed"}, "timeMillis": now()}).encode())
            return self.reply({"id": name, "database": "db", "name": "orders", "path": location(name),
                               "isExternal": False, "owner": "root", "createdBy": "root", "updatedBy": "root",
                               "schemaId": 0, "createdAt": now(), "updatedAt": now(),
                               "schema": {"fields": [{"id": 0, "name": "id", "type": "BIGINT NOT NULL"},
                                                     {"id": 1, "name": "payload", "type": "STRING"}],
                                          "primaryKeys": [], "partitionKeys": [], "options": {
                                              "bucket": "-1", "file.format": "parquet",
                                              "file.compression": "uncompressed"}}})
        if path.endswith("/commit"):
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            history = history_by_table.setdefault(name, [])
            snap = body["snapshot"]
            if (body.get("tableId") not in (None, name) or snap["id"] != len(history) + 1
                    or snap["totalRecordCount"] != 10000 * snap["id"]):
                print("Invalid commit", name, snap["id"], snap["totalRecordCount"], flush=True)
                return self.reply({"success": False})
            # 恢复时 Paimon 提交器直接读取历史快照，判断该 Checkpoint 是否已经提交。
            prefix = f"{name}/db/orders/snapshot/"
            self.store(name, prefix + f"snapshot-{snap['id']}", json.dumps(snap).encode())
            self.store(name, prefix + "LATEST", str(snap["id"]).encode())
            self.store(name, prefix + "EARLIEST", b"1")
            history.append(snap)
            tables[name] = snap
            return self.reply({"success": True})
        if path.endswith("/snapshot"):
            if name not in tables:
                return self.reply({"resourceType": "SNAPSHOT", "resourceName": "0", "message": "No snapshot"}, 404)
            return self.reply({"snapshot": {"snapshot": tables[name], "recordCount": tables[name]["totalRecordCount"]}})
        if path.endswith("/snapshots"):
            return self.reply({"snapshots": history_by_table.get(name, [])})
        if "/snapshots/" in path and name in tables:
            version = path.split("/")[-1]
            if version.isdigit() and 1 <= int(version) <= len(history_by_table[name]):
                return self.reply({"snapshot": history_by_table[name][int(version) - 1]})
            return self.reply({"snapshot": tables[name]})
        if path.endswith("/databases/default") or path.endswith("/databases/db"):
            return self.reply({"name": path.split("/")[-1], "options": {}, "owner": "root"})
        if path.endswith("/namespaces/db"):
            return self.reply({"namespace": ["db"], "properties": {}})
        return self.reply({}, 404)

    def store(self, name, key, data):
        objects[key] = (data, crc64(data) if name.endswith("cos") else None,
                        hashlib.md5(data, usedforsecurity=False).hexdigest())

    def objects(self, path):
        token = next((self.headers[k] for k in ("x-cos-security-token", "x-obs-security-token", "x-amz-security-token")
                      if k in self.headers), "")
        name, expiry = sessions.get(token, ("", 0))
        if expiry <= now() or "issued-id" not in self.headers.get("Authorization", ""):
            rejected.append(path)
            print("REJECT", name, path, expiry - now(), flush=True)
            return self.send(status=403)
        key = path.removeprefix("/warehouse/").lstrip("/") if name.endswith("obs") else path.lstrip("/")
        bucket = "warehouse" if name.endswith("obs") else "warehouse-1250000000"
        q = parse_qs(urlsplit(self.path).query, keep_blank_values=True)
        if not key or path == "/warehouse":
            if self.command == "GET":
                prefix = q.get("prefix", [""])[0].lstrip("/")
                entries = "".join(f"<Contents><Key>{k}</Key><LastModified>2026-01-01T00:00:00.000Z</LastModified>"
                                  f'<ETag>"{v[2]}"</ETag><Size>{len(v[0])}</Size><StorageClass>STANDARD</StorageClass></Contents>'
                                  for k, v in list(objects.items()) if k.startswith(prefix) and k.startswith(name+"/"))
                return self.send((f"<ListBucketResult><Name>{bucket}</Name><Prefix>{prefix}</Prefix>"
                                  f"<IsTruncated>false</IsTruncated>{entries}</ListBucketResult>").encode())
            return self.send()
        if not key.startswith(name + "/db/orders/"):
            return self.send(status=404)
        if self.command in ("GET", "HEAD"):
            if key not in objects:
                return self.send(status=404)
            data, crc, tag = objects[key]
            if self.command == "HEAD":
                return self.send(data, crc=crc, tag=tag)
            header = self.headers.get("Range")
            if header:
                start, end = header.removeprefix("bytes=").split("-")
                start, end = int(start), min(int(end or len(data)), len(data) - 1)
                # 对同一次 open 的第一个 Range 施加延迟，后续请求必须使用有效的新票。
                if key in written:
                    with lock:
                        history = scans[key][-1]
                        history.append((now(), expiry, start))
                        first = len(history) == 1
                    if first:
                        wait_expiry(expiry)
                return self.send(data[start:end+1], 206, f"bytes {start}-{end}/{len(data)}", tag=tag)
            return self.send(data, crc=crc, tag=tag)
        if self.command == "DELETE":
            objects.pop(key, None)
            return self.send(status=204)
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if "uploads" in q:
            if name in restarts:
                if now() <= restarts[name] or expiry <= restarts[name]:
                    rejected.append(path)
                    return self.send(status=403)
                resumed.add(key)
            uid = secrets.token_hex(12)
            uploads[uid] = (key, {})
            return self.send((f"<InitiateMultipartUploadResult><Bucket>{bucket}</Bucket><Key>{key}</Key>"
                              f"<UploadId>{uid}</UploadId></InitiateMultipartUploadResult>").encode())
        if "uploadId" in q:
            uid = q["uploadId"][0]
            if uid not in uploads or uploads[uid][0] != key:
                return self.send(status=400)
            parts = uploads[uid][1]
            if self.command == "PUT":
                i = int(q["partNumber"][0])
                digest = hashlib.md5(body, usedforsecurity=False).hexdigest()
                # 首片已由旧票签名，延迟响应迫使后续分片重新签名。
                if i in parts:
                    return self.send(status=409)
                parts[i] = (body, digest, expiry, now())
                if i == 1:
                    wait_expiry(expiry)
                return self.send(tag=digest)
            manifest = [(int(p.findtext("{*}PartNumber")), p.findtext("{*}ETag").strip('"'))
                        for p in ET.fromstring(body).findall("{*}Part")]
            if manifest != [(i, parts[i][1]) for i in range(1, len(parts)+1)] or not parts[1][2] < now() < expiry:
                return self.send(status=400)
            if not any(i > 1 and parts[1][2] < t < exp for i, (_, _, exp, t) in parts.items()):
                print("No post-expiry part", name, [p[3] - parts[1][2] for p in parts.values()], flush=True)
                return self.send(status=400)
            data = b"".join(parts[i][0] for i, _ in manifest)
            self.store(name, key, data)
            written[key] = len(parts)
            del uploads[uid]
            return self.send((f"<CompleteMultipartUploadResult><Location>/{key}</Location><Bucket>{bucket}</Bucket>"
                              f'<Key>{key}</Key><ETag>"complete"</ETag></CompleteMultipartUploadResult>').encode())
        self.store(name, key, body)
        return self.send(tag=objects[key][2])

    def do_GET(self):
        uri = urlsplit(self.path)
        path = unquote(uri.path)
        if os.getenv("CLOUD_TRACE"):
            print("TRACE", self.command, path, list(parse_qs(uri.query, keep_blank_values=True)), flush=True)
        if path.startswith("/opened/"):
            key = path[len("/opened/"):]
            if key not in written:
                return self.reply(0, 404)
            with lock:
                scans.setdefault(key, []).append([])
            return self.reply(1)
        if streaming and path.startswith(("/commits/", "/restart/")):
            name = path.split("/")[-1]
            meta = tables.get(name, {})
            count = len(meta.get("snapshots", [])) if name.startswith("ic") else len(history_by_table.get(name, []))
            if path.startswith("/restart/"):
                if count != 1 or name in restarts:
                    return self.reply(0, 409)
                restarts[name] = max(exp for n, exp in sessions.copy().values() if n == name)
                return self.reply(restarts[name])
            return self.reply(count)
        if path.startswith("/verified/"):
            name = path.split("/")[-1]
            valid = [k for k, streams in scans.items() if k.startswith(name + "/") and written[k] >= 2
                     and any(history[0][1] < t < expiry and pos != history[0][2]
                             for history in streams for t, expiry, pos in history)]
            snapshot = tables.get(name, {})
            expected = 2 if streaming else 1
            committed = (len(snapshot.get("snapshots", [])) == expected and snapshot["current-snapshot-id"] ==
                         snapshot["snapshots"][-1]["snapshot-id"]) if name.startswith("ic") else snapshot.get("id") == expected
            if streaming:
                committed = committed and len(resumed.intersection(valid)) == 1
            if not committed or len(valid) != expected or rejected:
                print("FAIL",name,written,scans,flush=True)
                return self.reply(0)
            print("PASS", name, "rows", expected * 10000, "parts", [written[k] for k in valid],
                  "ranges", [[len(h) for h in scans[k]] for k in valid], flush=True)
            completed.append(name)
            return self.reply(1)
        if path.startswith("/v1/"):
            name = path.split("/")[2]
            if path != "/v1/config" and name not in NAMES:
                return self.reply({}, 404)
            return self.catalog(path, name)
        return self.objects(path)

    do_HEAD = do_PUT = do_POST = do_DELETE = do_GET


def run(engine):
    for state in (tables, objects, uploads, scans, written, completed, rejected, sessions, fixture["first"],
                  history_by_table, restarts, resumed):
        state.clear()
    print("START", engine, flush=True)
    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            subprocess.run(["mvn", "-o", "-Pcloud-refresh", "-pl", ":lakehouse-rest-" + engine,
                            "-am", "test", "-Dsurefire.failIfNoSpecifiedTests=false",
                            "-Dtest=" + ("CloudCheckpointTests" if streaming else "NativeCloudTests"),
                            ("-Dcloud.checkpoint.port=" if streaming else "-Dcloud.native.port=") + str(server.server_port)],
                           cwd=ROOT, env=dict(os.environ, SPARK_LOCAL_IP="127.0.0.1"), check=True, timeout=1200 if streaming else 420)
        finally:
            server.shutdown()
    if completed != list(NAMES) or uploads or rejected:
        raise RuntimeError(f"{engine} incomplete, passed {completed}, pending uploads {len(uploads)}")


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", action="store_true")
    streaming = parser.parse_args().checkpoint
    available = [e for e in ENGINES if not streaming or e.startswith("flink-")]
    selected = os.getenv("CLOUD_ENGINES", ",".join(available)).split(",")
    if not set(selected) <= set(available):
        raise ValueError("Unknown engine")
    for engine in selected:
        run(engine)
