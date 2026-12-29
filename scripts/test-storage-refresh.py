#!/usr/bin/env python3
"""在回环地址启动 H2 服务、短票 STS 和 S3 测试端点。依赖 moto[server] 5.1.22。"""
import base64
import http.client
import json
import logging
import shutil
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import threading
import time
from urllib.parse import unquote

from moto.server import create_backend_app
from werkzeug.serving import make_server
from werkzeug.wrappers import Request, Response

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar"
HOST = "127.0.0.1"
TTL = 12
logging.getLogger("werkzeug").setLevel(logging.ERROR)
iceberg_refresh = False
fail_sts = False
sessions = {}
session_roles = {}
delivered = {}
reads = {}
calls = {}
completed = {}


def start(app):
    server = make_server(HOST, 0, app, threaded=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return "http://%s:%s" % (HOST, server.server_port)


@Request.application
def sts(request):
    if request.form.get("Action") != "AssumeRole":
        return Response(status=400)
    if fail_sts:
        return Response("<ErrorResponse><Error><Code>AccessDenied</Code></Error></ErrorResponse>",
                        content_type="text/xml", status=403)
    role = request.form["RoleArn"].rsplit("/", 1)[-1]
    token = secrets.token_hex(20)
    if role.startswith("load-rteam_"):
        token = role + "-" + token
    # Iceberg 会提前五分钟刷新，续票需覆盖这个窗口。
    renewing = iceberg_refresh and request.form["RoleArn"].endswith("/fixture-ic")
    expires = int(time.time()) + (900 if renewing else TTL)
    session_roles[token] = request.form["RoleArn"]
    sessions[token] = expires
    stamp = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(expires))
    return Response(f"""<AssumeRoleResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
<AssumeRoleResult><Credentials><AccessKeyId>ASIA{secrets.token_hex(8).upper()}</AccessKeyId>
<SecretAccessKey>{secrets.token_hex(20)}</SecretAccessKey><SessionToken>{token}</SessionToken>
<Expiration>{stamp}</Expiration></Credentials></AssumeRoleResult></AssumeRoleResponse>""",
                    content_type="text/xml")


def store(environ, respond):
    path = environ["PATH_INFO"]
    session = environ.get("HTTP_X_AMZ_SECURITY_TOKEN")
    expiry = sessions.get(session, 0)
    if expiry <= time.time():
        return Response("<Error><Code>ExpiredToken</Code></Error>", status=403)(environ, respond)
    if path.endswith("/probe"):
        name = path.split("/")[2]
        if delivered.get(session) != name:
            return Response(status=403)(environ, respond)
        if environ["REQUEST_METHOD"] == "GET":
            reads[name] = expiry
        headers = {"Last-Modified": "Wed, 01 Jan 2025 00:00:00 GMT", "ETag": '"fixture"'}
        return Response(b"refresh-ok", headers=headers, content_type="application/octet-stream").make_conditional(
            environ, accept_ranges=True, complete_length=10)(environ, respond)
    return s3(environ, respond)


def forward(method, path, body=None, headers=None):
    conn = http.client.HTTPConnection(HOST, port, timeout=40)
    try:
        conn.request(method, path, body, headers or {})
        reply = conn.getresponse()
        return reply.status, reply.getheader("Content-Type"), reply.read()
    finally:
        conn.close()


@Request.application
def catalog(request):
    if request.path.startswith("/completed/"):
        version = request.path.split("/")[-1].rsplit(".", 1)[0]
        completed[version] = completed.get(version, 0) + 1
        return Response("1")
    if request.path.startswith("/report/"):
        _, _, kind, name = request.path.split("/")
        return Response(str((reads[name] * 1000 if kind == "reads" else calls.get(name, 0))))
    global iceberg_refresh
    if request.path == "/v1/ic/namespaces/db/tables/orders":
        iceberg_refresh = False
        calls["refresh_count"] = 0
        calls.pop("ic", None)
    elif request.path.endswith("/credentials"):
        iceberg_refresh = True
        calls["refresh_count"] += 1
        time.sleep(0.15)  # 模拟往返延迟，限制极短票触发的立即重试。
    path = request.environ["RAW_URI"]
    body = request.get_data()
    headers = {k: v for k, v in request.headers if k.lower() not in
               ("connection", "host", "content-length", "transfer-encoding", "accept-encoding")}
    status, content, data = forward(request.method, path, body, headers)
    route = unquote(request.path)
    if status != 200:
        print(request.method, route, status, flush=True)
    if status == 200 and route.endswith(("/token", "/credentials", "/describe", "/orders")):
        result = json.loads(data)
        if route.endswith("/token"):
            name, expiry = "pa", result["expiresAtMillis"]
        elif route.endswith("/credentials"):
            name, expiry = "ic", result["credentials"][0]["config"]["s3.session-token-expires-at-ms"]
        elif route.endswith("/describe"):
            options = result.get("storage_options") or {}
            assert bool(json.loads(body)["vend_credentials"]) == bool(options.get("aws_session_token"))
            name, expiry = "la", options.get("expires_at_millis", 0)
        elif "namespaces" in route:
            assert "vended-credentials" in request.headers.get("X-Iceberg-Access-Delegation", "")
            assert result["config"]["client.refresh-credentials-endpoint"] == route + "/credentials"
            assert result["config"]["credentials.uri"] == route.lstrip("/") + "/credentials"
            name, expiry = "delegated", result["storage-credentials"][0]["config"]["s3.session-token-expires-at-ms"]
        else:
            return Response(data, status, content_type=content)
        print("FRS-0077", name, route, "expiry", expiry, flush=True)
        if expiry:
            # 只允许该协议实际返回过的会话读取对应目录的探针。
            matched = [token for token in list(sessions) if token.encode() in data]
            assert len(matched) == 1 and sessions[matched[0]] * 1000 == int(expiry)
            delivered[matched[0]] = "ic" if name == "delegated" else name
            calls[name] = int(expiry)
    return Response(data, status, content_type=content)


def post(path, payload):
    status, _, data = forward("POST", path, json.dumps(payload),
                              {"Authorization": "Bearer root", "Content-Type": "application/json"})
    if status not in (200, 201):
        raise RuntimeError(f"fixture POST {path} failed: {status}")
    return json.loads(data) if data else None


def seed():
    for name, fmt in (("pa", "PAIMON"), ("ic", "ICEBERG"), ("la", "LANCE")):
        storage = dict(storageType="S3", storageVendor="AWS", authMethod="ASSUME_ROLE",
                       credentialSource="ACCESS_KEY", allowedLocations=[f"s3://matrix/{name}"],
                       region="us-east-1", endpoint=endpoint, stsEndpoint=issuer,
                       pathStyleAccess=True, roleArn=f"arn:aws:iam::123456789012:role/fixture-{name}",
                       accessKeyId="fixture", secretAccessKey=secrets.token_hex(16))
        post("/api/management/v1/catalogs", {"catalog": dict(name=name, type="INTERNAL",
             catalogFormat=fmt, storageConfigInfo=storage)})
    post("/v1/pa/databases", {"name": "default", "options": {}})
    post("/v1/pa/databases", {"name": "db", "options": {}})
    post("/v1/pa/databases/db/tables", {"identifier": {"database": "db", "object": "orders"},
         "schema": {"fields": [{"id": 0, "name": "id", "type": "BIGINT NOT NULL"}],
                    "primaryKeys": ["id"], "options": {"bucket": "1"}}})
    post("/v1/ic/namespaces", {"namespace": ["db"]})
    post("/v1/ic/namespaces/db/tables", {"name": "orders", "schema": {"type": "struct",
         "schema-id": 0, "fields": [{"id": 1, "name": "id", "required": True, "type": "long"}]}})
    post("/lance/v1/namespace/la$db/create", {})
    post("/lance/v1/table/la$db$orders/declare", {})


def check_denials():
    global fail_sts
    post("/api/management/v1/principals", {"principal": {"name": "reader"}})
    for name, path in (
        ("pa", "/v1/pa/databases/db/tables/orders/token"),
        ("ic", "/v1/ic/namespaces/db/tables/orders/credentials"),
        ("la", "/lance/v1/table/la$db$orders/describe"),
    ):
        def fetch(expected):
            method = "POST" if name == "la" else "GET"
            payload = json.dumps({"vend_credentials": True}) if name == "la" else None
            status, _, data = forward(method, path, payload, {
                "Authorization": "Bearer reader", "Content-Type": "application/json"})
            if status not in expected:
                raise RuntimeError(f"{name}: expected {expected}, got {status}")
            has_session = any(token.encode() in data for token in sessions)
            if has_session != (status == 200):
                raise RuntimeError(f"{name}: credential response mismatch ({status})")

        def permission(action, access):
            post(f"/v1/{name}/permissions/{action}", {"resource": {"type": "CATALOG_ALL"},
                 "access": access, "principal": "reader"})

        permission("grant", "DESCRIBE")
        permission("grant", "SELECT")
        permission("grant", "USE_CREDENTIAL")
        fetch([200])
        permission("revoke", "USE_CREDENTIAL")
        fetch([403])
        permission("grant", "USE_CREDENTIAL")
        post(f"/api/management/v1/catalogs/{name}/credentials/revoke", {})
        fail_sts = True
        try:
            fetch([500, 502, 503])
        finally:
            fail_sts = False
        fetch([200])
        print("FRS-0077", name, "revoke, STS failure and recovery passed", flush=True)


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("fixture requires Python assertions")
    os.chdir(ROOT)
    os.environ.update(AWS_EC2_METADATA_DISABLED="true", AWS_REGION="us-east-1",
                      AWS_SHARED_CREDENTIALS_FILE=os.devnull, AWS_CONFIG_FILE=os.devnull)
    for k in ("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN", "AWS_PROFILE",
              "AWS_WEB_IDENTITY_TOKEN_FILE", "AWS_ROLE_ARN", "AWS_CONTAINER_CREDENTIALS_FULL_URI",
              "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI", "AWS_ENDPOINT_URL", "AWS_ENDPOINT_URL_STS",
              "AWS_ENDPOINT_URL_S3"):
        os.environ.pop(k, None)
    with socket.socket() as sock:
        sock.bind((HOST, 0))
        port = sock.getsockname()[1]
    s3 = create_backend_app("s3")
    with s3.test_client() as client:
        assert client.put("/matrix", base_url="http://127.0.0.1").status_code == 200
    endpoint, issuer, base = start(store), start(sts), start(catalog)
    with tempfile.TemporaryDirectory() as tmp:
        jar = shutil.copyfile(JAR, Path(tmp, "fixture-server.jar"))
        env = dict(os.environ, LAKEHOUSE_REST_STORAGE_CREDENTIAL_SECRET_KEY=base64.b64encode(os.urandom(32)).decode())
        process = subprocess.Popen([os.path.join(env["JAVA_HOME"], "bin/java"), "-Xmx850m", "-jar", str(jar),
            "--spring.profiles.active=h2", f"--server.address={HOST}", f"--server.port={port}",
            "--lakehouse.rest.storage.authentication.allow-custom-endpoint=true",
            "--lakehouse.rest.storage.authentication.allow-http-endpoint=true",
            f"--lakehouse.rest.storage.authentication.allowed-endpoints={endpoint},{issuer}",
            f"--lakehouse.rest.storage.authentication.allowed-sts-endpoints={issuer}",
            "--lakehouse.rest.auth.enabled=true", "--lakehouse.rest.auth.tokens[0]=root",
            "--lakehouse.rest.auth.tokens[1]=reader", "--lakehouse.rest.credential.cache-expire-ratio=0.02",
            "--lakehouse.rest.authorization.enabled=true", "--lakehouse.rest.authorization.service-admins[0]=root",
            "--lakehouse.rest.auth.console.oidc.enabled=false", "--lakehouse.rest.table-metadata.enabled=false",
            "--lakehouse.rest.default-warehouse=file://" + tmp], cwd=tmp, env=env)
        try:
            for _ in range(120):
                if process.poll() is not None:
                    raise RuntimeError("server exited")
                try:
                    if forward("GET", "/api/console/v1/auth")[0] == 200:
                        break
                except OSError:
                    pass
                time.sleep(1)
            else:
                raise TimeoutError("server did not become ready")
            seed()
            check_denials()
            engines = os.getenv("REFRESH_ENGINES", "spark,flink").split(",")
            if not set(engines) <= {"spark", "flink"}:
                raise ValueError("REFRESH_ENGINES must contain spark or flink")
            if "spark" in engines:
                subprocess.run(["mvn", "-o", "-fae", "-pl", ":lakehouse-rest-spark-3.5,:lakehouse-rest-spark-4.1",
                                "-am", "test", "-Dtest=StorageRefreshTests", "-Dsurefire.failIfNoSpecifiedTests=false",
                                "-Dlakehouse.refresh.port=" + base.rsplit(":", 1)[1], "-Dlakehouse.refresh.store=" + endpoint],
                               check=True, timeout=480, env=dict(os.environ, SPARK_LOCAL_IP=HOST))
                if completed != {"3.5": 3, "4.1": 3}:
                    raise RuntimeError("expected three protocols on each Spark version")
            if "flink" in engines:
                for version in ("1.20", "2.3"):
                    subprocess.run(["mvn", "-o", "-pl", ":lakehouse-rest-flink-" + version,
                                    "test", "-Dtest=FlinkStorageRefreshTests", "-Dlakehouse.refresh.flink=" + version,
                                    "-Dlakehouse.refresh.port=" + base.rsplit(":", 1)[1]], check=True, timeout=300)
                    if completed.get("flink." + version) != 1:
                        raise RuntimeError("Flink refresh test did not complete: " + version)
        finally:
            process.terminate()
            try:
                process.wait(timeout=45)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
