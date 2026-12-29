#!/usr/bin/env python3
"""仅操作自行创建且绑定回环的空库。依赖 JDK 17、Docker、moto[server] 5.1.22 和已打包的服务端。"""
import argparse
import base64
import contextlib
import http.client
import importlib.util
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import threading
import time

ROOT = Path(__file__).resolve().parents[1]
HOST = "127.0.0.1"


def wait_for(predicate, timeout=120):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return
        time.sleep(.25)
    raise TimeoutError(predicate.__name__)


@contextlib.contextmanager
def database(vendor, memory=False, profile=False):
    mysql = vendor == "mysql"
    image, internal, user, variable = (("mysql:8.0", 3306, "root", "MYSQL_ROOT_PASSWORD") if mysql
                                       else ("postgres:16", 5432, "postgres", "POSTGRES_PASSWORD"))
    password = secrets.token_hex(20)
    mount = "/var/lib/mysql" if mysql else "/var/lib/postgresql/data"
    ephemeral = ["--tmpfs", mount + ":rw,size=1024m"] if memory else []
    options = ["-c", "shared_preload_libraries=pg_stat_statements"] if profile and not mysql else []
    container = subprocess.check_output([
        "docker", "run", "-d", "--pull=never", *ephemeral, "--label", "lakehouse.test=process-recovery",
        "-p", f"{HOST}::{internal}", "-e", variable, "-e", ("MYSQL_DATABASE" if mysql else "POSTGRES_DB")
        + "=recovery", image, *options], env=dict(os.environ, **{variable: password}), text=True).strip()
    try:
        port = int(subprocess.check_output(["docker", "port", container, str(internal)],
                                           text=True).strip().split(":")[-1])
        def sql(query):
            cli = (['mysql', '-h127.0.0.1', '-uroot', '-NBr', 'recovery', '-e'] if mysql else
                   ['psql', '-h127.0.0.1', '-U', user, '-d', 'recovery', '-F', '\t', '-v', 'ON_ERROR_STOP=1', '-Atqc'])
            key = 'MYSQL_PWD' if mysql else 'PGPASSWORD'
            return subprocess.check_output(["docker", "exec", "-e", key, container, *cli, query],
                                           env=dict(os.environ, **{key: password}), text=True,
                                           stderr=subprocess.PIPE, timeout=25).strip()

        def ready():
            try:
                return sql("select 1") == "1"
            except subprocess.CalledProcessError:
                return False
        wait_for(ready)
        print(vendor, sql("select version()" if mysql else "show server_version").split()[0], "ready", flush=True)
        url = f"jdbc:{vendor}://{HOST}:{port}/recovery" + (
            "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC" if mysql else "?sslmode=disable")
        env = {k: v for k, v in os.environ.items() if not k.startswith(("SPRING_", "LAKEHOUSE_", "AWS_"))}
        env.update(SPRING_DATASOURCE_URL=url, SPRING_DATASOURCE_USERNAME=user, SPRING_DATASOURCE_PASSWORD=password,
                   SPRING_DATASOURCE_DRIVER_CLASS_NAME="com.mysql.cj.jdbc.Driver" if mysql else "org.postgresql.Driver",
                   SPRING_FLYWAY_ENABLED="true", SPRING_FLYWAY_LOCATIONS="classpath:db/migration/" + vendor,
                   SPRING_JPA_HIBERNATE_DDL_AUTO="validate", SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE="8",
                   LAKEHOUSE_REST_STORAGE_CREDENTIAL_SECRET_KEY=base64.b64encode(os.urandom(32)).decode(),
                   AWS_EC2_METADATA_DISABLED="true", AWS_SHARED_CREDENTIALS_FILE=os.devnull,
                   AWS_CONFIG_FILE=os.devnull, AWS_REGION="us-east-1")
        yield sql, env, port
    finally:
        subprocess.run(["docker", "rm", "-fv", container], check=True, stdout=subprocess.DEVNULL)


@contextlib.contextmanager
def native_postgres(binaries):
    """使用空目录、随机口令和回环端口，不连接已有实例。"""
    with tempfile.TemporaryDirectory() as root:
        data = Path(root) / "data"
        password = secrets.token_hex(20)
        secret = Path(root) / "password"
        secret.write_text(password + "\n")
        with socket.socket() as sock:
            sock.bind((HOST, 0))
            port = sock.getsockname()[1]
        subprocess.run([binaries / "initdb", "-D", data, "-U", "postgres", "-A", "scram-sha-256",
                        "--pwfile", secret, "--locale=C", "-E", "UTF8"], check=True)
        secret.unlink()
        ctl = [binaries / "pg_ctl", "-D", data, "-w"]
        subprocess.run([*ctl, "-l", Path(root) / "server.log", "-o",
                        f"-h {HOST} -p {port} -k ''", "start"], check=True)
        try:
            subprocess.run(["psql", "-X", "-h", HOST, "-p", str(port), "-U", "postgres", "-d", "postgres",
                            "-v", "ON_ERROR_STOP=1", "-c", "create database realmops"], check=True,
                           env={k: v for k, v in os.environ.items() if not k.startswith("PG")} | {"PGPASSWORD": password})
            yield port, password
        finally:
            subprocess.run([*ctl, "-m", "fast", "stop"], check=True)


def maintenance(sql, env):
    with tempfile.TemporaryDirectory() as root:
        subprocess.run(["bash", "scripts/e2e-maintenance-cleanup.sh"], check=True, cwd=ROOT,
                       env=dict(env, TMPDIR=root))
        for fmt in os.getenv("FORMATS", "PAIMON ICEBERG LANCE").split():
            assert int(sql("select count(*) from lakehouse_catalog where prefix_value like 'opt%' "
                           f"and catalog_format='{fmt}'")) > 0, fmt
        print("MAINTENANCE_DB_OK", flush=True)


class Link:
    """每个进程独占一条代理。断网时同时切断池中的旧连接和新建连接。"""
    def __init__(self, target):
        self.target = target
        self.clients = set()
        self.peak = 0
        self.lock = threading.Lock()
        self.offline = False
        self.listener = socket.socket()
        self.listener.bind((HOST, 0))
        self.port = self.listener.getsockname()[1]
        self.listener.listen()
        threading.Thread(target=self.accept, daemon=True).start()

    def accept(self):
        while True:
            try:
                client, _ = self.listener.accept()
            except OSError:
                return
            threading.Thread(target=self.pipe, args=(client,), daemon=True).start()

    def pipe(self, client):
        import select
        with client:
            with self.lock:
                if self.offline:
                    return
                self.clients.add(client)
                self.peak = max(self.peak, len(self.clients))
            try:
                with socket.create_connection((HOST, self.target)) as upstream:
                    while True:
                        for src in select.select([client, upstream], [], [])[0]:
                            chunk = src.recv(65536)
                            if not chunk:
                                return
                            (upstream if src == client else client).sendall(chunk)
            except OSError:
                pass
            finally:
                with self.lock:
                    self.clients.discard(client)

    def cut(self):
        with self.lock:
            self.offline = True
            for client in self.clients:
                with contextlib.suppress(OSError):
                    client.shutdown(socket.SHUT_RDWR)


def verify(sql, env, target, previous, pressure):
    spec = importlib.util.spec_from_file_location("fixture", ROOT / "scripts/test-storage-refresh.py")
    fx = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(fx)
    fx.TTL = 900
    fx.s3 = fx.create_backend_app("s3")
    with fx.s3.test_client() as client:
        assert client.put("/matrix", base_url="http://127.0.0.1").status_code == 200
    deleted, resume = threading.Event(), threading.Event()
    pause = threading.Event()

    def objects(request, respond):
        result = fx.store(request, respond)
        if pause.is_set() and (request["REQUEST_METHOD"] == "DELETE" or
                               (request["REQUEST_METHOD"] == "POST" and "delete" in request["QUERY_STRING"])):
            pause.clear()
            deleted.set()
            if not resume.wait(90):
                raise TimeoutError("delete gate")
        return result

    signing, release, intercept = threading.Event(), threading.Event(), threading.Event()

    def issuer(request, respond):
        reply = fx.sts(request, respond)
        if intercept.is_set():
            intercept.clear()
            signing.set()
            if not release.wait(60):
                raise TimeoutError("signing gate")
        return reply

    fx.endpoint, fx.issuer = fx.start(objects), fx.start(issuer)
    nodes = {}
    with tempfile.TemporaryDirectory() as root, contextlib.ExitStack() as stack:
        def boot(jar=fx.JAR):
            with socket.socket() as sock:
                sock.bind((HOST, 0))
                port = sock.getsockname()[1]
            link = Link(target)
            stack.callback(link.listener.close)
            stack.callback(link.cut)
            log = stack.enter_context(tempfile.TemporaryFile())
            jdbc = env["SPRING_DATASOURCE_URL"].replace(f":{target}/", f":{link.port}/")
            args = [env["JAVA_HOME"] + "/bin/java", "-Xmx620m", "-jar", str(jar),
                    "--spring.profiles.active=h2", "--server.address=127.0.0.1", f"--server.port={port}",
                    "--spring.datasource.hikari.connection-timeout=1800",
                    "--lakehouse.rest.storage.authentication.allow-custom-endpoint=true",
                    "--lakehouse.rest.storage.authentication.allow-http-endpoint=true",
                    f"--lakehouse.rest.storage.authentication.allowed-endpoints={fx.endpoint},{fx.issuer}",
                    f"--lakehouse.rest.storage.authentication.allowed-sts-endpoints={fx.issuer}",
                    "--lakehouse.rest.auth.enabled=true", "--lakehouse.rest.auth.tokens[0]=root",
                    "--lakehouse.rest.auth.tokens[1]=reader", "--lakehouse.rest.authorization.enabled=true",
                    "--lakehouse.rest.authorization.service-admins[0]=root",
                    "--lakehouse.rest.auth.console.oidc.enabled=false",
                    "--lakehouse.rest.optimization.scheduler-enabled=false",
                    "--lakehouse.rest.optimization.dispatch-interval=PT10S",
                    "--lakehouse.rest.event.outbox-interval=PT1S",
                    "--lakehouse.rest.table-metadata.enabled=true", "--lakehouse.rest.table-metadata.purge-on-drop=true",
                    "--lakehouse.rest.default-warehouse=" + Path(root).as_uri()]
            child = subprocess.Popen(args, cwd=root, env=dict(env, SPRING_DATASOURCE_URL=jdbc),
                                     stdout=log, stderr=subprocess.STDOUT)
            def stop(child=child, log=log):
                if child.poll() is None:
                    child.kill()
                child.wait(timeout=20)
                if pressure:
                    log.seek(0)
                    count = sum(b"Connection is not available" in line for line in log)
                    print("POOL_TIMEOUT_LOG_LINES", child.pid, count, flush=True)
                    assert count == 0, "Hikari pool timeout"
            stack.callback(stop)
            nodes[child.pid] = (child, port, link)
            fx.port = port

            def ready():
                if child.poll() is not None:
                    raise RuntimeError("Catalog startup failed")
                try:
                    return fx.forward("GET", "/api/console/v1/auth")[0] == 200
                except OSError:
                    return False
            wait_for(ready)
            print("Catalog ready", child.pid, flush=True)
            return port

        if previous:
            boot(previous.resolve())
            fx.seed()
            assert sql("select version from flyway_schema_history order by installed_rank desc limit 1") == "23"
            old, _, old_link = nodes.pop(next(iter(nodes)))
            old.terminate()
            old.wait(timeout=60)
            old_link.cut()
        if pressure:
            env["SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE"] = "4"
        first = boot()
        if not previous:
            fx.seed()
        assert sql("select count(*) from flyway_schema_history where version='24' and success") == "1"
        assert sql("select count(*) from lakehouse_catalog where credential_epoch=0 "
                   "and prefix_value in ('pa','ic','la')") == "3"
        print("UPGRADE_OK" if previous else "INSTALL_OK", flush=True)
        assert sql("select count(*) from lakehouse_table where name='orders'") == '3'
        second = boot()
        stack.callback(resume.set)
        paths = {"pa": "/v1/pa/databases/db/tables/orders/token",
                 "ic": "/v1/ic/namespaces/db/tables/orders/credentials",
                 "la": "/lance/v1/table/la$db$orders/describe"}
        issues = []

        def call(method, route, body=None, expected=(200,), who="root"):
            status, _, data = fx.forward(method, route, None if body is None else json.dumps(body),
                                         {"Authorization": "Bearer " + who, "Content-Type": "application/json"})
            if status not in expected:
                raise RuntimeError(f"{method} {route} returned {status}")
            return data

        def ticket(port, name, allowed=True):
            fx.port = port
            data = call("POST" if name == "la" else "GET", paths[name],
                        {"vend_credentials": True} if name == "la" else None,
                        (200,) if allowed else (403,), "reader")
            tokens = [token for token in fx.sessions if token.encode() in data]
            assert len(tokens) == int(allowed), name
            return tokens[0] if allowed else None

        fx.post("/api/management/v1/principals", {"principal": {"name": "reader"}})
        for name in paths:
            base = f"/api/management/v1/catalogs/{name}/credentials/"
            def permission(action, access):
                fx.port = first
                fx.post(f"/v1/{name}/permissions/{action}", {"resource": {"type": "CATALOG_ALL"},
                        "access": access, "principal": "reader"})
            for access in ("DESCRIBE", "SELECT", "USE_CREDENTIAL"):
                permission("grant", access)
            old = ticket(second, name)
            if name != "la":
                assert old == ticket(second, name), "peer cache not warmed"
            permission("revoke", "USE_CREDENTIAL")
            ticket(second, name, False)
            permission("grant", "USE_CREDENTIAL")
            old = ticket(second, name)
            fx.port = first
            fx.post(base + "revoke", {})
            if ticket(second, name) == old:
                issues.append(name)
            version = int(sql(f"select entity_version from lakehouse_catalog where prefix_value='{name}'"))
            for offset, enabled in enumerate((False, True)):
                fx.port = first
                call("PUT", base + "state", {"enabled": enabled, "currentEntityVersion": version + offset})
                assert ticket(second, name, enabled) != old
            print("CREDENTIAL_STATE_OK", name, flush=True)
        print("STALE_AFTER_REVOKE", issues, flush=True)
        assert not issues, issues
        from concurrent.futures import ThreadPoolExecutor
        # 在副本 B 已请求 STS、但新票还没返回的窗口，由 A 作废。旧请求不应返回成功。
        with ThreadPoolExecutor(max_workers=1) as pool:
            for name in paths:
                base = f"/api/management/v1/catalogs/{name}/credentials/revoke"
                fx.port = first
                fx.post(base, {})
                signing.clear()
                release.clear()
                intercept.set()
                future = pool.submit(ticket, second, name, False)
                try:
                    assert signing.wait(20), name
                    fx.port = first
                    fx.post(base, {})
                finally:
                    release.set()
                future.result(timeout=40)
                ticket(second, name)
                print("IN_FLIGHT_OK", name, flush=True)

        if pressure:
            stress(first, second, paths, fx, sql, nodes, signing, release, intercept)
            return

        # 先用独立的控制对象验证删除前缀。Lance 注销仅删登记，不排物理清理。
        def path(name):
            uri = sql("select t.path_value from lakehouse_table t join lakehouse_catalog c on "
                      f"c.id=t.catalog_id where c.prefix_value='{name}' and t.name='orders'")
            assert uri.startswith(f"s3://matrix/{name}/"), name
            return uri[len("s3:/"):].rstrip("/")

        # 独立的夹具客户端只操作当前进程内的 moto，不走未签名的匿名 GET。
        import boto3
        inspector = boto3.client("s3", endpoint_url=fx.start(fx.s3), region_name="us-east-1",
                                 aws_access_key_id="fixture", aws_secret_access_key=secrets.token_hex(16))

        def probe(method, key, status):
            args = dict(Bucket="matrix", Key=key.removeprefix("/matrix/"))
            if method == "PUT":
                inspector.put_object(**args, Body=b"protected")
            elif status == 404:
                assert not inspector.list_objects_v2(Bucket="matrix", Prefix=args["Key"])["KeyCount"]
            else:
                with inspector.get_object(**args)["Body"] as body:
                    assert body.read() == b"protected"

        lance = path("la") + "/sentinel.lance"
        probe("PUT", lance, 200)
        call("POST", "/lance/v1/table/la$db$orders/deregister", {})
        probe("GET", lance, 200)
        assert sql("select count(*) from lakehouse_side_effect_outbox where type='TABLE_PURGE'") == "0"

        lease = " from lakehouse_scheduler_lease where name='side-effect.dispatch'"
        for name, route in (("pa", paths["pa"][:-6]), ("ic", paths["ic"][:-12] + "?purgeRequested=true")):
            root_path = path(name)
            protected = root_path + "-other/guard"
            key = root_path + "/sentinel"
            probe("PUT", protected, 200)
            probe("PUT", key, 200)
            deleted.clear()
            resume.clear()
            pause.set()
            call("DELETE", route, expected=(200, 204))
            where = " from lakehouse_side_effect_outbox where type='TABLE_PURGE' and status<>'CONFIRMED'"
            if not deleted.wait(35):
                raise RuntimeError("No object delete: " + sql("select status,attempt,last_error" + where))
            task_id = sql("select id" + where)
            assert task_id and task_id.replace("-", "").isalnum()
            row = " from lakehouse_side_effect_outbox where id='" + task_id + "'"
            assert sql("select status,attempt" + row).split() == ["SENDING", "1"]
            owner, fence = sql("select lease_owner,fencing_token" + lease).split()
            pid = int(owner.split("#")[0].split("/")[-1])
            child, _, link = nodes[pid]
            if name == "pa":
                child.kill()
                assert child.wait(timeout=20) == -9
                del nodes[pid]
                fx.port = next(iter(nodes.values()))[1]
            else:
                link.cut()
            resume.set()
            if name == "ic":
                try:
                    call("GET", "/api/management/v1/catalogs", expected=(500, 503))
                finally:
                    link.offline = False
                assert child.poll() is None
                wait_for(lambda: fx.forward("GET", "/api/management/v1/catalogs", None,
                                            {"Authorization": "Bearer root"})[0] == 200)
            assert sql("select status,attempt" + row).split() == ["SENDING", "1"]
            # 只平移行的五分钟确认窗口，租约按数据库真实时间过期。
            sql("update lakehouse_side_effect_outbox set updated_at=updated_at-310000 "
                f"where id='{task_id}' and status='SENDING' and attempt=1")
            if name == "pa":
                time.sleep(1)
                assert sql("select lease_owner" + lease) == owner
                assert sql("select attempt" + row) == "1"
            wait_for(lambda: sql("select status" + row) == "CONFIRMED", 90)
            assert int(sql("select fencing_token" + lease)) > int(fence)
            assert sql("select attempt" + row) == "2"
            probe("GET", key, 404)
            probe("GET", protected, 200)
            probe("GET", lance, 200)
            print("RECOVERY_OK", name, "attempt=2", "killed" if name == "pa" else "disconnected", flush=True)
        assert sql("select count(*) from lakehouse_side_effect_outbox where type='TABLE_PURGE' "
                   "and status='CONFIRMED' and attempt=2") == "2"


def stress(first, second, paths, fx, sql, nodes, signing, release, intercept):
    from concurrent.futures import ThreadPoolExecutor
    from collections import Counter

    def request(port, method, path, root=False, body=None):
        conn = http.client.HTTPConnection(HOST, port, timeout=40)
        try:
            conn.request(method, path, json.dumps(body) if body is not None else None,
                         {"Authorization": "Bearer " + ("root" if root else "reader"),
                          "Content-Type": "application/json"})
            reply = conn.getresponse()
            return reply.status, reply.read()
        finally:
            conn.close()

    def read(port, name):
        if name == "la":
            return request(port, "POST", paths[name], body={"vend_credentials": True})
        return request(port, "GET", paths[name])

    def version(name):
        return tuple(map(int, sql("select entity_version,credential_epoch from lakehouse_catalog "
                                  f"where prefix_value='{name}'").split()))

    with ThreadPoolExecutor(max_workers=32) as pool:
        for name in paths:
            route = "/api/management/v1/catalogs/" + name

            def revoke(port):
                return request(port, "POST", route + "/credentials/revoke", True, {})[0]

            # 确保 B 正在签发旧配置的票，A 切换角色，放行后旧请求必须被拒绝。
            assert revoke(first) == 200
            before, epoch = version(name)
            signing.clear()
            release.clear()
            intercept.set()
            pending = pool.submit(read, second, name)
            try:
                assert signing.wait(20)
                storage = dict(storageType="S3", storageVendor="AWS", authMethod="ASSUME_ROLE",
                               credentialSource="ACCESS_KEY", allowedLocations=[f"s3://matrix/{name}"],
                               region="us-east-1", endpoint=fx.endpoint, stsEndpoint=fx.issuer,
                               pathStyleAccess=True, roleArn=f"arn:aws:iam::123456789012:role/updated-{name}")
                status, _ = request(first, "PUT", route, True,
                                    {"currentEntityVersion": before, "storageConfigInfo": storage})
                assert status == 200, status
            finally:
                release.set()
            assert pending.result()[0] == 403
            assert version(name) == (before + 1, epoch)
            def check_role(data):
                issued = [t for t in list(fx.sessions) if t.encode() in data]
                assert len(issued) == 1 and fx.session_roles[issued[0]] == storage["roleArn"], name

            status, data = read(second, name)
            assert status == 200
            check_role(data)
            print("CONFIG_OK", name, flush=True)
            elapsed = []
            counts = Counter()
            for _ in range(4):
                gate = threading.Barrier(32, timeout=20)
                old = tuple(t.encode() for t in fx.sessions)

                def work(i):
                    port = first if i % 2 else second
                    gate.wait()
                    start = time.monotonic()
                    if i < 8:
                        result = ("write", revoke(port))
                    else:
                        status, payload = read(port, name)
                        if status == 200:
                            check_role(payload)
                        result = ("read", status)
                    return result, time.monotonic() - start

                for key, duration in pool.map(work, range(32)):
                    counts[key] += 1
                    elapsed.append(duration)
                epoch += 8
                assert version(name) == (before + 1, epoch), counts
                for port in (first, second):
                    status, data = read(port, name)
                    assert status == 200 and not any(token in data for token in old)
                    check_role(data)
            # 作废停止后再发一整轮，不允许用 403 掩盖持续不可用。
            def steady(i):
                status, data = read(first if i % 2 else second, name)
                assert status == 200, status
                check_role(data)

            list(pool.map(steady, range(32)))
            peaks = [link.peak for _, _, link in nodes.values()]
            print("PRESSURE", name, counts, "peak", peaks, "p99_ms", round(sorted(elapsed)[-2]*1000),
                  "max_ms", round(max(elapsed)*1000), flush=True)
            assert counts["write", 200] == 32
            assert counts["read", 200] + counts["read", 403] == 96
            assert max(peaks) <= 4


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Do not disable assertions")
    parser = argparse.ArgumentParser()
    parser.add_argument("--vendor", choices=["mysql", "postgresql"])
    parser.add_argument("--pressure", action="store_true", help="双实例各 4 个池连接，32 个并发客户端")
    parser.add_argument("--batch-audit", action="store_true", help="在托管域压测中启用同步合并审计")
    parser.add_argument("--sql-profile", action="store_true", help="在临时双库对比业务 SQL 和连接池耗时")
    parser.add_argument("--managed-rps", type=int, help="固定每秒总请求数，含一次作废，范围 8 至 2000")
    parser.add_argument("--managed-seconds", type=int, default=0,
                        help="在 --realms 下为每种数据库追加双域并发取票，单位秒")
    parser.add_argument("--postgres-bin", type=Path, help="为 --realms 新建本机临时 PostgreSQL，需 psql")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--realms", action="store_true", help="双库 CONTROL、MEMBER 升级及跨域隔离")
    mode.add_argument("--maintenance", action="store_true")
    mode.add_argument("--from-v23", type=Path, help="用指定的本地 V23 服务端 JAR 写入旧目录再升级")
    args = parser.parse_args()
    if args.pressure and (args.realms or args.maintenance):
        parser.error("--pressure requires SINGLE mode")
    if args.sql_profile and (not args.managed_rps or args.postgres_bin):
        parser.error("--sql-profile requires --managed-rps and temporary Docker databases")
    if args.batch_audit and not args.managed_seconds:
        parser.error("--batch-audit requires --managed-seconds")
    if args.managed_rps is not None and (not args.managed_seconds or not 8 <= args.managed_rps <= 2000):
        parser.error("--managed-rps requires --managed-seconds and a rate in [8, 2000]")
    if args.managed_seconds < 0 or (args.managed_seconds and not args.realms):
        parser.error("--managed-seconds requires --realms and a positive duration")
    if args.postgres_bin and (not args.realms or args.vendor == "mysql"):
        parser.error("--postgres-bin requires PostgreSQL in --realms mode")
    if args.realms:
        with contextlib.ExitStack() as resources:
            clean = {k: v for k, v in os.environ.items() if not k.startswith(("SPRING_", "LAKEHOUSE_", "FRS_"))}
            vendors = [args.vendor] if args.vendor else ["mysql", "postgresql"]
            clean["FRS_LOAD_VENDORS"] = ",".join(vendors)
            for vendor in vendors:
                if vendor == "postgresql" and args.postgres_bin:
                    port, password = resources.enter_context(native_postgres(args.postgres_bin.resolve()))
                else:
                    sql, settings, port = resources.enter_context(database(vendor, bool(args.managed_seconds), args.sql_profile))
                    sql("create database realmops")
                    if args.sql_profile and vendor == "postgresql":
                        sql("create extension pg_stat_statements")
                    password = settings["SPRING_DATASOURCE_PASSWORD"]
                if vendor == "mysql":
                    clean.update(FRS_MYSQL_PORT=str(port), MYSQL_ROOT_PASSWORD=password)
                else:
                    clean.update(FRS_POSTGRES_PORT=str(port), POSTGRES_PASSWORD=password)
            if args.sql_profile:
                clean["FRS_SQL_PROFILE"] = "true"
            if args.batch_audit:
                clean["FRS_LOAD_BATCH_AUDIT"] = "true"
            if args.managed_rps:
                clean["FRS_LOAD_RPS"] = str(args.managed_rps)
            if args.managed_seconds:
                spec = importlib.util.spec_from_file_location("fixture", ROOT / "scripts/test-storage-refresh.py")
                fx = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(fx)
                fx.TTL = 900
                fx.s3 = fx.create_backend_app("s3")
                with fx.s3.test_client() as client:
                    assert client.put("/matrix", base_url="http://127.0.0.1").status_code == 200
                clean.update(FRS_LOAD_SECONDS=str(args.managed_seconds), FRS_LOAD_S3=fx.start(fx.store),
                             FRS_LOAD_STS=fx.start(fx.sts), FRS_LOAD_KEY=base64.b64encode(os.urandom(32)).decode())
            subprocess.run(["mvn", "-o", "-B", "-ntp", "-pl", ":lakehouse-rest-server", "-am", "test",
                            "-Dfrontend.skip=true", "-Dsurefire.failIfNoSpecifiedTests=false",
                            "-Dtest=RealmDirectoryLiveTests", "-Dfrs.directory=true"], cwd=ROOT, env=clean, check=True)
        raise SystemExit(0)
    if not args.vendor:
        parser.error("specify --vendor or --realms")
    with database(args.vendor) as (query, settings, target):
        if args.maintenance:
            maintenance(query, settings)
        else:
            verify(query, settings, target, args.from_v23, args.pressure)
