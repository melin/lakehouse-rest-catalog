#!/usr/bin/env python3
"""仅使用标准库和回环 HTTP，验证真实引擎任务跨票据过期点的对象读写。"""
import hashlib
import json
import xml.etree.ElementTree as ET
import os
import secrets
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
ENGINES = ("spark-3.5", "spark-4.1", "flink-1.20", "flink-2.3")
NAMES = ("paobs", "pacos", "icobs", "iccos")
# 首批凭据从 SQL 规划时开始计时，给冷启动和四组异步首片留出空间。
TTL = 30000
blocked = set()
denied = set()
renewing = threading.Event()
sessions, first, reads, writes = {}, {}, {}, {}
completed = []
DATA = (bytes(range(251)) * 42000)[:10 * 1024 * 1024 + 17]
ranges, uploads, finished = {}, {}, {}


def now():
    return int(time.time() * 1000)


def location(name):
    return ("obs://warehouse/" if name.endswith("obs") else "cosn://warehouse-1250000000/") + name + "/db/orders"


def issue(name, ttl=TTL):
    token = secrets.token_hex(20)
    expires = now() + ttl
    # Iceberg 在规划阶段取票，Paimon 在算子内取票。首批使用同一截止时间，
    # 避免慢启动把其中一组的临期拒签检查拖到过期之后。
    if first and not renewing.is_set():
        expires = min(first.values())
    first.setdefault(name, expires)
    sessions[token] = (name, expires)
    config = {"lakehouse.session.expires-at-ms": str(expires)}
    if name.endswith("obs"):
        config.update({"fs.obs.access.key": "issued-id", "fs.obs.secret.key": "issued-secret",
                       "fs.obs.session.token": token, "fs.obs.endpoint": "obs.cn-north-4.myhuaweicloud.com"})
    else:
        config.update({"fs.cosn.userinfo.secretId": "issued-id", "fs.cosn.userinfo.secretKey": "issued-secret",
                       "fs.cosn.userinfo.sessionToken": token, "fs.cosn.bucket.region": "ap-guangzhou",
                       "fs.cosn.upload.buffer": "non_direct_memory", "fs.cosn.upload.buffer.size": "33554432"})
    return config, expires


def metadata(name):
    return {"format-version": 2, "table-uuid": "01234567-89ab-cdef-0123-456789abcdef", "location": location(name),
            "last-sequence-number": 0, "last-updated-ms": now(), "last-column-id": 1, "current-schema-id": 0,
            "schemas": [{"type": "struct", "schema-id": 0,
                         "fields": [{"id": 1, "name": "id", "required": True, "type": "long"}]}],
            "default-spec-id": 0, "partition-specs": [{"spec-id": 0, "fields": []}], "last-partition-id": 999,
            "default-sort-order-id": 0, "sort-orders": [{"order-id": 0, "fields": []}], "properties": {},
            "current-snapshot-id": -1, "snapshots": [], "snapshot-log": [], "metadata-log": []}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, data, status=200, etag="fixture", content_range=None, large=False):
        body = data if isinstance(data, bytes) else json.dumps(data).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json" if not isinstance(data, bytes) else (
            "application/xml" if data.startswith(b"<") else "application/octet-stream"))
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Last-Modified", "Thu, 01 Jan 2026 00:00:00 GMT")
        self.send_header("ETag", '"' + etag + '"')
        if content_range:
            self.send_header("Content-Range", content_range)
        self.send_header("x-cos-hash-crc64ecma", "17474503072291904319" if large else "1538690821932187858")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def stream(self, name, expiry, path):
        query = parse_qs(urlsplit(self.path).query, keep_blank_values=True)
        if self.command == "HEAD":
            if path.endswith("/multi") and name not in finished:
                return self.reply(b"", 404)
            return self.reply(DATA, large=True)
        if self.command == "GET" and path.endswith("/large"):
            header = self.headers.get("Range", "bytes=0-")
            start, end = header.removeprefix("bytes=").split("-")
            start = int(start)
            end = min(int(end or len(DATA)), len(DATA) - 1)
            ranges.setdefault(name, []).append((now(), expiry, start))
            return self.reply(DATA[start:end + 1], 206, content_range=f"bytes {start}-{end}/{len(DATA)}", large=True)
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        key = name + "/db/orders/multi"
        bucket = "warehouse" if name.endswith("obs") else "warehouse-1250000000"
        if self.command == "POST" and "uploads" in query and name not in uploads:
            uid = secrets.token_hex(12)
            uploads[name] = (uid, {})
            return self.reply((f"<InitiateMultipartUploadResult><Bucket>{bucket}</Bucket><Key>{key}</Key>"
                               f"<UploadId>{uid}</UploadId></InitiateMultipartUploadResult>").encode())
        if name not in uploads or query.get("uploadId") != [uploads[name][0]]:
            return self.reply(b"", 400)
        parts = uploads[name][1]
        if self.command == "PUT":
            index = int(query["partNumber"][0])
            if index in parts:
                return self.reply(b"", 409)
            digest = hashlib.md5(body, usedforsecurity=False).hexdigest()
            parts[index] = (now(), expiry, body, digest)
            return self.reply(b"", etag=digest)
        if self.command == "POST":
            manifest = [(int(p.findtext("{*}PartNumber")), p.findtext("{*}ETag").strip('"'))
                        for p in ET.fromstring(body).findall("{*}Part")]
            expected = [(i, parts[i][3]) for i in range(1, len(parts) + 1)]
            if (manifest != expected or b"".join(parts[i][2] for i, _ in manifest) != DATA
                    or not any(parts[1][1] < t < exp for t, exp, _, _ in parts.values())
                    or not parts[1][1] < now() < expiry or name in finished):
                return self.reply(b"", 400)
            finished[name] = len(parts)
            return self.reply((f"<CompleteMultipartUploadResult><Location>/{key}</Location><Bucket>{bucket}</Bucket>"
                               f'<Key>{key}</Key><ETag>"complete"</ETag></CompleteMultipartUploadResult>').encode(),
                              large=True)
        return self.reply(b"", 400)

    def objects(self, path):
        token = next((self.headers[k] for k in ("x-cos-security-token", "x-obs-security-token", "x-amz-security-token")
                      if k in self.headers), "")
        name, expiry = sessions.get(token, ("", 0))
        if expiry <= now() or "issued-id" not in self.headers.get("Authorization", ""):
            return self.reply(b"", 403)
        if path.endswith(("/" + name + "/db/orders/large", "/" + name + "/db/orders/multi")):
            return self.stream(name, expiry, path)
        if path == "/" and self.command == "GET" and name.endswith("cos"):
            prefix = parse_qs(urlsplit(self.path).query).get("prefix", [""])[0]
            if prefix not in (name + "/db/orders/upload/", name + "/db/orders/multi/"):
                return self.reply(b"", 403)
            return self.reply(b"<ListBucketResult><Name>warehouse-1250000000</Name>"
                              b"<IsTruncated>false</IsTruncated></ListBucketResult>")
        if path.rstrip("/") == "/warehouse" and name.endswith("obs"):
            if self.command == "GET":
                return self.reply(b"<ListBucketResult><Name>warehouse</Name><IsTruncated>false</IsTruncated></ListBucketResult>")
            return self.reply(b"")
        if not path.endswith("/" + name + "/db/orders/probe") and not path.endswith("/" + name + "/db/orders/upload"):
            return self.reply(b"", 404)
        if self.command == "GET":
            reads.setdefault(name, []).append((now(), expiry))
        if self.command == "PUT":
            if self.rfile.read(int(self.headers["Content-Length"])) != b"cos-ok":
                return self.reply(b"", 400)
            writes[name] = (now(), expiry)
            return self.reply(b"")
        self.reply(b"cos-ok")

    def do_GET(self):
        uri = urlsplit(self.path)
        path = unquote(uri.path)
        if path == "/deny":
            renewing.set()
            denied.clear()
            blocked.update(NAMES)
            return self.reply(1)
        if path == "/denied":
            count = len(denied)
            denied.clear()
            return self.reply(count)
        if path == "/restore":
            blocked.clear()
            return self.reply(len(denied))
        if path == "/streams":
            return self.reply(sum(n in ranges and n in uploads and 1 in uploads[n][1] for n in NAMES))
        if path == "/deadline":
            return self.reply(max(max(first[n], ranges[n][0][1], uploads[n][1][1][1]) for n in NAMES))
        if path == "/first":
            return self.reply(min(first.values()))
        if path == "/initial":
            return self.reply(sum(reads[n][0][1] == first[n] for n in NAMES))
        if path == "/renewed":
            return self.reply(sum(any(t < first[n] < end for t, end in reads[n]) for n in NAMES))
        if path == "/crossed":
            ok = [n for n in NAMES if any(first[n] < t < end for t, end in reads[n])
                  and first[n] < writes[n][0] < writes[n][1] and n in finished
                  and any(ranges[n][0][1] < t < end and offset > 0 for t, end, offset in ranges[n])]
            if len(ok) == 4:
                completed.append(ok)
                print("PASS", ok, "issued", len(sessions), "parts", finished, "ranges", {n: len(ranges[n]) for n in ok}, flush=True)
            return self.reply(len(ok))
        if not path.startswith("/v1/"):
            return self.objects(path)
        if self.headers.get("Authorization") != "Bearer root":
            return self.reply({}, 403)
        if path == "/v1/config":
            name = parse_qs(uri.query)["warehouse"][0]
            if name == "paobs":
                renewing.clear()
                for items in (sessions, first, reads, writes, blocked, denied, ranges, uploads, finished):
                    items.clear()
            return self.reply({"defaults": {}, "overrides": {"prefix": name}})
        name = path.split("/")[2]
        if "/databases/" in path and "/tables/" not in path:
            return self.reply({"name": path.split("/")[-1], "options": {}, "owner":"root"})
        if "/namespaces/" in path and "/tables/" not in path:
            return self.reply({"namespace":[path.split("/")[-1]],"properties":{}})
        if name not in NAMES:
            return self.reply({}, 404)
        if name in blocked and path.endswith(("/token", "/credentials")):
            denied.add(name)
            return self.reply({"error": {"message": "denied", "type": "ForbiddenException", "code": 403}}, 403)
        if path.endswith("/token"):
            if path != f"/v1/{name}/databases/db/tables/orders/token":
                return self.reply({}, 404)
            config, expires = issue(name)
            config.update({"lakehouse.session." + key: value for key, value in
                           dict(prefix=name, database="db", table="orders", root=location(name),
                                id=name, principal="root").items()})
            return self.reply({"token": config, "expiresAt": expires, "expiresAtMillis": expires})
        if path.endswith("/credentials"):
            entry = {"prefix": location(name), "config": issue(name)[0]}
            return self.reply({"credentials": [entry], "storage-credentials": [entry]})
        if path.endswith("/orders") and name.startswith("ic"):
            if "vended-credentials" not in self.headers.get("X-Iceberg-Access-Delegation", ""):
                return self.reply({}, 403)
            return self.reply({"metadata": metadata(name), "metadata-location": location(name) + "/metadata/v1.json",
                               "config": {"client.refresh-credentials-endpoint": path + "/credentials"},
                               "storage-credentials": [{"prefix": location(name), "config": issue(name)[0]}]})
        if path.endswith("/orders"):
            return self.reply({"id": name, "database": "db", "name": "orders", "path": location(name),
                               "isExternal": False, "schemaId": 0, "createdAt": now(), "updatedAt": now(),
                               "schema": {"fields": [{"id": 0, "name": "id", "type": "BIGINT NOT NULL"}],
                                          "primaryKeys": ["id"], "partitionKeys": [], "options": {"bucket": "1"}}})
        print("unexpected", path, flush=True)
        self.reply({}, 404)

    do_HEAD = do_PUT = do_POST = do_DELETE = do_GET


if __name__ == "__main__":
    engines = os.getenv("CLOUD_ENGINES", ",".join(ENGINES)).split(",")
    if not set(engines) <= set(ENGINES):
        raise ValueError("Unknown engine")
    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        subprocess.run(["mvn", "-o", "-fae", "-Pcloud-refresh", "-pl",
                        ",".join(":lakehouse-rest-" + e for e in engines), "-am", "test",
                        "-Dsurefire.failIfNoSpecifiedTests=false", "-Dtest=CloudRefreshTests",
                        "-Dcloud.refresh.port=" + str(server.server_port)], check=True, cwd=ROOT,
                       env=dict(os.environ, SPARK_LOCAL_IP="127.0.0.1"), timeout=600)
        if len(completed) != len(engines):
            raise RuntimeError("Missing engine results")
