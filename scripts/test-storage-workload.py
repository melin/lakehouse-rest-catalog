#!/usr/bin/env python3
"""仅回环地址，真实 Java SDK 对接合成的容器身份、Web Identity、IMDSv2 与 STS。"""
import http.client
import json
import shutil
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import threading
import time
from werkzeug.serving import make_server
from werkzeug.wrappers import Request, Response

HOST = "127.0.0.1"
ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar"
ROLE = "arn:aws:iam::123456789012:role/team"
ORIGIN = "arn:aws:iam::123456789012:role/pod"
SOURCE = "ASIA" + secrets.token_hex(8).upper()
SESSION = secrets.token_hex(24)
WEB_TOKEN = secrets.token_hex(32)
IMDS_TOKEN = secrets.token_hex(20)


def identity(token):
    return dict(Code="Success", AccessKeyId=SOURCE, SecretAccessKey=secrets.token_hex(24), Token=token,
                Expiration=time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() + 1800)))


def run(provider):
    observed = set()
    issued = []
    fail = False

    @Request.application
    def aws(request):
        path = request.path
        if path == "/container" and provider == "EKS_POD_IDENTITY":
            assert request.headers.get("Authorization") == WEB_TOKEN
            observed.add("pod")
            return Response(json.dumps(identity(SESSION)), content_type="application/json")
        if provider == "EC2" and path.startswith("/latest/"):
            if path == "/latest/api/token" and request.method == "PUT":
                observed.add("imdsv2")
                return Response(IMDS_TOKEN)
            assert request.headers.get("X-aws-ec2-metadata-token") == IMDS_TOKEN
            if path.rstrip("/") == "/latest/meta-data/iam/security-credentials":
                return Response("fixture")
            if path == "/latest/meta-data/iam/security-credentials/fixture":
                observed.add("instance")
                return Response(json.dumps(identity(SESSION)), content_type="application/json")
        form = request.form
        action = form.get("Action")
        if action == "AssumeRoleWithWebIdentity" and provider == "IRSA":
            assert form["RoleArn"] == ORIGIN and form["WebIdentityToken"] == WEB_TOKEN
            observed.add("web")
            access, token = SOURCE, SESSION
        elif action == "AssumeRole":
            assert form["RoleArn"] == ROLE and int(form["DurationSeconds"]) <= 3600
            assert "Credential=" + SOURCE + "/" in request.headers["Authorization"]
            assert request.headers["X-Amz-Security-Token"] == SESSION
            assert "matrix/team/" in form["Policy"] and "matrix/other" not in form["Policy"]
            if fail:
                observed.add("denied")
                return Response("<ErrorResponse><Error><Code>AccessDenied</Code></Error></ErrorResponse>",
                                status=403, content_type="text/xml")
            access, token = "ASIA" + secrets.token_hex(8).upper(), secrets.token_hex(24)
            issued.append(token)
            observed.add("signed")
        else:
            return Response(status=403)
        fields = identity(token)
        return Response(f"""<{action}Response xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
            <{action}Result><Credentials><AccessKeyId>{access}</AccessKeyId>
            <SecretAccessKey>{fields["SecretAccessKey"]}</SecretAccessKey><SessionToken>{token}</SessionToken>
            <Expiration>{fields["Expiration"]}</Expiration></Credentials></{action}Result></{action}Response>""",
                        content_type="text/xml")

    def api(method, path, body=None, expected=(200, 201, 204)):
        conn = http.client.HTTPConnection(HOST, port, timeout=30)
        try:
            conn.request(method, path, json.dumps(body) if body is not None else None,
                         {"Authorization": "Bearer root", "Content-Type": "application/json"})
            res = conn.getresponse()
            data = res.read()
            assert SOURCE.encode() not in data and SESSION.encode() not in data
            if res.status not in expected:
                raise RuntimeError(f"{provider} {method} {path} HTTP {res.status}")
            return data
        finally:
            conn.close()

    with socket.socket() as sock:
        sock.bind((HOST, 0))
        port = sock.getsockname()[1]
    with tempfile.TemporaryDirectory() as tmp, make_server(HOST, 0, aws, threaded=True) as mock:
        jar = shutil.copyfile(JAR, Path(tmp, "fixture-server.jar"))
        threading.Thread(target=mock.serve_forever, daemon=True).start()
        endpoint = f"http://{HOST}:{mock.server_port}"
        token_file = Path(tmp, "identity")
        token_file.write_text(WEB_TOKEN)
        # 从空环境启动。无真实配置、静态密钥、生产端点或代理继承。
        env = dict(HOME=tmp, PATH=os.defpath, AWS_CONFIG_FILE=os.devnull, AWS_SHARED_CREDENTIALS_FILE=os.devnull,
                   AWS_REGION="us-east-1", AWS_ENDPOINT_URL_STS=endpoint, AWS_EC2_METADATA_SERVICE_ENDPOINT=endpoint,
                   AWS_EC2_METADATA_DISABLED="false" if provider == "EC2" else "true")
        if provider == "EKS_POD_IDENTITY":
            env.update(AWS_CONTAINER_CREDENTIALS_FULL_URI=endpoint + "/container",
                       AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE=str(token_file))
        elif provider == "IRSA":
            env.update(AWS_WEB_IDENTITY_TOKEN_FILE=str(token_file), AWS_ROLE_ARN=ORIGIN)
        config = Path(tmp, "fixture.yml")
        config.write_text(f"""lakehouse.rest.storage.authentication:
  allow-workload-identity: true
  workload-provider: {provider}
  role-locations:
    "[{ROLE}]":
      - s3://matrix/team/
""")
        process = subprocess.Popen([os.path.join(os.environ["JAVA_HOME"], "bin/java"), "-Xmx650m",
            "-Duser.home=" + tmp, "-jar", str(jar), "--spring.profiles.active=h2",
            "--spring.config.additional-location=file:" + str(config), f"--server.address={HOST}",
            f"--server.port={port}", "--lakehouse.rest.auth.enabled=true", "--lakehouse.rest.auth.tokens[0]=root",
            "--lakehouse.rest.authorization.enabled=true", "--lakehouse.rest.authorization.service-admins[0]=root",
            "--lakehouse.rest.auth.console.oidc.enabled=false", "--lakehouse.rest.table-metadata.enabled=false",
            "--lakehouse.rest.default-warehouse=file://" + tmp], cwd=tmp, env=env)
        try:
            for _ in range(120):
                if process.poll() is not None:
                    raise RuntimeError("server exited")
                try:
                    data = api("GET", "/api/management/v1/catalogs")
                    break
                except OSError:
                    time.sleep(1)
            else:
                raise TimeoutError("server startup")
            storage = dict(storageType="S3", storageVendor="AWS", region="us-east-1", roleArn=ROLE,
                           authMethod="ASSUME_ROLE", credentialSource="WORKLOAD_IDENTITY",
                           allowedLocations=["s3://matrix/team/"])
            for invalid in (dict(roleArn=ORIGIN), dict(allowedLocations=["s3://matrix/other/"]),
                            dict(stsEndpoint=endpoint), dict(noInlinePolicy=True)):
                api("POST", "/api/management/v1/catalogs", {"catalog": dict(name="bad", type="INTERNAL",
                    storageConfigInfo={**storage, **invalid})}, (400, 403))
            api("POST", "/api/management/v1/catalogs", {"catalog": dict(name="wi", type="INTERNAL",
                catalogFormat="PAIMON", storageConfigInfo=storage)})
            api("POST", "/v1/wi/databases", {"name": "db", "options": {}})
            api("POST", "/v1/wi/databases/db/tables", {"identifier": {"database": "db", "object": "orders"},
                "schema": {"fields": [{"id": 0, "name": "id", "type": "BIGINT NOT NULL"}],
                           "primaryKeys": ["id"], "options": {"bucket": "1"}}})
            route = "/v1/wi/databases/db/tables/orders/token"
            first = api("GET", route)
            assert issued and issued[-1].encode() in first
            before = issued[-1]
            api("POST", "/api/management/v1/catalogs/wi/credentials/revoke", {})
            fail = True
            refused = api("GET", route, expected=(500, 502, 503))
            assert before.encode() not in refused
            fail = False
            second = api("GET", route)
            assert issued[-1] != before and issued[-1].encode() in second
            expected = {"IRSA": {"web"}, "EKS_POD_IDENTITY": {"pod"}, "EC2": {"instance", "imdsv2"}}
            assert observed == expected[provider] | {"signed", "denied"}, observed
            print(provider, "PASS", sorted(observed), flush=True)
        finally:
            process.terminate()
            try:
                process.wait(timeout=35)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
            mock.shutdown()


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("测试需要启用断言")
    for name in ("EKS_POD_IDENTITY", "IRSA", "EC2"):
        run(name)
