# SPDX-License-Identifier: Apache-2.0
"""在 Docker Desktop 和 JDK 17 上用临时 PostgreSQL、真实网关验收本地可执行 JAR。"""
import base64
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess as sp
import sys
import tempfile
import time
from contextlib import ExitStack

ROOT = Path(__file__).resolve().parents[1]
HOST = "a.catalog.test"
OPS = "/api/operations/v1/realms/TEAM_A"
LOGIN = "/api/console/v1/login"
INFO = "/api/management/v1/server-info"


def run(*args, stdin=None, **kw):
    return sp.run(args, input=stdin, capture_output=True, text=True, check=True, **kw).stdout.strip()


def stop(proc):
    if proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(15)
        except sp.TimeoutExpired:
            proc.kill()
            proc.wait()


def secret():
    return secrets.token_hex(24)


def smoke(stack, work, jar):
    java = Path(os.environ["JAVA_HOME"]) / "bin/java"

    def container(*args, **kw):
        cid = run("docker", "run", "-d", *args, **kw)
        stack.callback(sp.run, ["docker", "rm", "-fv", cid], stdout=sp.DEVNULL)
        return cid

    def port(cid, number):
        return run("docker", "port", cid, str(number) + "/tcp").split(":")[-1]

    dba = secret()
    pg = container("--tmpfs", "/var/lib/postgresql/data:rw,size=384m", "-e", "POSTGRES_PASSWORD",
                   "-p", "127.0.0.1::5432", "postgres:16", env=dict(os.environ, POSTGRES_PASSWORD=dba))
    for _ in range(60):
        if sp.run(["docker", "exec", pg, "pg_isready", "-h", "127.0.0.1", "-U", "postgres"],
                  stdout=sp.DEVNULL).returncode == 0:
            break
        time.sleep(1)
    else:
        raise RuntimeError("PostgreSQL startup timeout")

    def sql(db, text):
        return run("docker", "exec", "-i", pg, "psql", "-U", "postgres", "-XqAt",
                   "-v", "ON_ERROR_STOP=1", "-d", db, stdin=text)

    db_url = "jdbc:postgresql://127.0.0.1:" + port(pg, 5432) + "/"
    passwords = {db: secret() for db in ("ops", "member", "reader")}
    for user, password in passwords.items():
        sql("postgres", f"create role {user} login password '{password}';")
    sql("postgres", "create role legacy nologin;")
    run("unzip", "-oq", jar, "BOOT-INF/lib/*", "BOOT-INF/classes/*", cwd=work)
    classes = work / "BOOT-INF/classes"
    (work / "Init.java").write_text("""
import org.flywaydb.core.Flyway;
class Init {
    public static void main(String[] args) {
        Flyway.configure().dataSource(args[0],args[1],System.getenv("INIT_PASSWORD"))
            .locations("classpath:db/migration/postgresql").load().migrate();
    }
}
""")
    stores = {}
    for db, mode in (("ops", "CONTROL_V2"), ("member", "MEMBER_V2")):
        sql("postgres", f"create database {db} owner {db}; revoke connect on database {db} from public;")
        run(java, "-cp", "BOOT-INF/classes:BOOT-INF/lib/*", "Init.java", db_url + db, db,
            cwd=work, env=dict(os.environ, INIT_PASSWORD=passwords[db]))
        stores[db] = sql(db, "select instance_id from lakehouse_realm where realm_id=1;")
        if db == "member":
            sql(db, "set role member;\n" + (classes / "realm-member.sql").read_text()
                + "\n" + (classes / "realm-work.sql").read_text())
        sql(db, (classes / "realm-cutover-postgresql.sql").read_text().replace("REPLACE_MODE", mode)
            .replace("REPLACE_UUID", stores[db]).replace("REPLACE_OLD", "legacy"))
        if sql(db, "select state_value from lakehouse_realm where realm_id=1;") != mode:
            raise RuntimeError("cutover failed")
    print("PASS PostgreSQL cutover", flush=True)

    tls = work / "tls"
    tls.mkdir(exist_ok=True)
    run("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1", "-subj", "/CN=" + HOST,
        "-addext", f"subjectAltName=DNS:{HOST},DNS:host.docker.internal,IP:127.0.0.1",
        "-keyout", "tls.key", "-out", "tls.crt", cwd=tls)
    (tls / "member-ca.crt").write_bytes((tls / "tls.crt").read_bytes())
    operator, gateway, login = secret(), secret(), secret()
    (tls / "TEAM_A.secret.conf").write_text(f'proxy_set_header X-Realm-Gateway "{gateway}";\n')
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        control = sock.getsockname()[1]

    def launch(db, number, props):
        root = (work / db).as_uri()
        config = {
            "server.address": "127.0.0.1", "server.port": number, "server.forward-headers-strategy": "NONE",
            "spring.datasource.url": db_url + db, "spring.datasource.username": db,
            "spring.datasource.password": passwords[db], "spring.datasource.driver-class-name": "org.postgresql.Driver",
            "spring.flyway.enabled": False, "spring.jpa.hibernate.ddl-auto": "validate",
            "lakehouse.rest.default-warehouse": root, "lakehouse.rest.initial-catalog.warehouse": root,
            "lakehouse.rest.auth.console.oidc.enabled": False,
            "lakehouse.rest.auth.console.password.users.admin": login,
            "lakehouse.rest.auth.access-token.signing-key": base64.b64encode(os.urandom(32)).decode(),
            "lakehouse.rest.auth.access-token.signing-key-id": "smoke",
            **props,
        }
        output = stack.enter_context((work / (db + ".log")).open("w"))
        proc = sp.Popen([java, "-Xmx640m", "-XX:ActiveProcessorCount=2", "-jar", jar], cwd=work,
                        env={"PATH": os.environ["PATH"], "HOME": str(work), "SPRING_APPLICATION_JSON": json.dumps(config)},
                        stdout=output, stderr=sp.STDOUT)
        stack.callback(stop, proc)
        for _ in range(180):
            if proc.poll() is not None:
                raise RuntimeError(db + " startup failed")
            if "Started LakehouseRestServerApplication" in (work / (db + ".log")).read_text():
                return proc
            time.sleep(1)
        raise RuntimeError(db + " startup timeout")

    control_settings = {"lakehouse.realm.mode": "CONTROL", "lakehouse.realm.operator-token": operator}
    if "--console" in sys.argv[2:]:
        web_password = secret()
        sql("postgres", f"create role webqa login password '{web_password}'; create database webqa owner webqa;")
        control_settings["lakehouse.realm.member-targets[0]"] = db_url[5:] + "webqa"
    launch("ops", control, control_settings)
    sql("ops", "grant connect on database ops to reader; grant select on lakehouse_realm_directory,"
               "lakehouse_realm_route to reader;")
    print("PASS CONTROL", flush=True)
    if "--console" in sys.argv[2:]:
        sp.run(["node", ROOT / "scripts/test-realm-console.mjs", str(control)], check=True,
               env=dict(os.environ, REALM_OPERATOR_TOKEN=operator, TEST_DB_PASSWORD=web_password,
                        TEST_DB_PORT=port(pg, 5432), TEST_DB_ADMIN_PASSWORD=dba))
        identity = sql("webqa", "select instance_id from lakehouse_realm where state_value='MEMBER_V2'")
        if not identity or identity != sql("ops", "select store_id from lakehouse_realm_directory where realm_key='WEB_TEST'"):
            raise RuntimeError("registered Store UUID differs from initialized database")
        if any(value in (work / "ops.log").read_text() for value in (web_password, dba)):
            raise RuntimeError("database credential in server log")

    def call(path, expected, method="GET", token=None, payload=None, extra=None, direct=False):
        args = ["curl", "-q", "-sS", "--noproxy", "*", "--max-time", "30", "-X", method, "-w", "\n%{http_code}"]
        headers = {"Content-Type": "application/json", **(extra or {})}
        if path == OPS:
            url = f"http://127.0.0.1:{control}"
            headers["Idempotency-Key"] = secret()
        else:
            args.extend(["--cacert", tls / "tls.crt"])
            if direct:
                url = f"https://127.0.0.1:{member_port}"
            else:
                url = f"https://{HOST}:{external}"
                args.extend(["--resolve", f"{HOST}:{external}:127.0.0.1"])
        if token:
            headers["Authorization"] = "Bearer " + token
        config = "".join("header = " + json.dumps(k + ": " + v) + "\n" for k, v in headers.items())
        if payload is not None:
            config += "data = " + json.dumps(json.dumps(payload)) + "\n"
        content, code = (
            sp.run([*args, "-K", "-", url + path], input=config, text=True, capture_output=True,
                   check=True).stdout.rsplit("\n", 1))
        if int(code) != expected:
            raise RuntimeError(f"{method} {path} expected {expected}, got {code}")
        return json.loads(content) if content and expected < 400 else {}

    created = call(OPS, 200, "PUT", operator, {"storeId": stores["member"], "gatewayHost": HOST})

    def transition(state, rev):
        call(OPS, 200, "PATCH", operator, {"state": state, "expectedRevision": rev})

    transition("ACTIVE", 1)
    owner = f"{created['instanceId']}-{created['realmId']}"
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        member_port = sock.getsockname()[1]
    settings = {
        "lakehouse.realm.mode": "MEMBER", "lakehouse.realm.key": "TEAM_A",
        "lakehouse.realm.gateway-host": HOST, "lakehouse.realm.gateway-secret": gateway,
        "lakehouse.realm.registry-url": db_url + "ops", "lakehouse.realm.registry-username": "reader",
        "lakehouse.realm.registry-password": passwords["reader"],
        f"lakehouse.rest.credential.realm-roots[{owner}][0]": (work / "member").as_uri(),
        "server.ssl.enabled": True, "server.ssl.certificate": (tls / "tls.crt").as_uri(),
        "server.ssl.certificate-private-key": (tls / "tls.key").as_uri()
    }
    member = launch("member", member_port, settings)
    call(INFO, 403, direct=True)
    print("PASS MEMBER direct rejection", flush=True)
    template = (ROOT / "deploy/nginx/realm-gateway.conf.template").read_text()
    (tls / "default.conf").write_text(template.replace("${REALM_HOST}", HOST)
        .replace("${REALM_KEY}", "TEAM_A").replace("${MEMBER_HOST}:8443", f"host.docker.internal:{member_port}"))
    nginx = container("-p", "127.0.0.1::443", "-v", f"{tls}:/run/realm:ro",
                      "-v", f"{tls}/default.conf:/etc/nginx/conf.d/default.conf:ro", "nginx:1.28-alpine")
    external = port(nginx, 443)
    for _ in range(20):
        try:
            call(LOGIN, 403, extra={"Polaris-Realm": "TEAM_B"})
            break
        except sp.CalledProcessError:
            time.sleep(1)
    else:
        raise RuntimeError("gateway startup timeout")

    def check(rev):
        token = call(LOGIN, 200, "POST", payload={"username": "admin", "password": login})["accessToken"]
        info = call(INFO, 200, token=token)
        if info["realmRevision"] != rev or info["realmKey"] != "TEAM_A":
            raise RuntimeError("wrong realm")
        if not call("/api/management/v1/realm-audit", 200, token=token):
            raise RuntimeError("missing audit records")
        return token

    old = check(2)
    transition("PAUSED", 2)
    call(INFO, 403, token=old)
    transition("ACTIVE", 3)
    call(INFO, 401, token=old)
    check(4)
    print("PASS TLS login, audit, pause and resume", flush=True)
    stop(member)
    launch("member", member_port, settings)
    check(4)
    call(INFO, 401, token=old)
    for table in ("lakehouse_catalog", "lakehouse_permission_assignment", "lakehouse_sensitive_type"):
        if sql("ops", f"select count(*) from {table};") != "0":
            raise RuntimeError(f"unexpected CONTROL seed in {table}")
        if int(sql("member", f"select count(*) from {table};")) == 0:
            raise RuntimeError(f"missing MEMBER seed in {table}")
    print("PASS MEMBER restart and CONTROL isolation", flush=True)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder, ExitStack() as stack:
        smoke(stack, Path(folder), Path(sys.argv[1]).resolve(strict=True))
