# 调度租约：数据库时间、每次执行唯一 owner、执行期续租与 fencing

> **状态：已实现 P0–P3**（代码对应关系与三处落地偏差见 §13）。
> 本文是 [`optimization-multi-instance-design.md`](optimization-multi-instance-design.md) 的加固与泛化。
> 那篇（P0 + P1 已落地，代码对应关系见其 §13）回答的是「多副本怎么不各跑一遍」，
> 承重结构是**各处的条件更新（CAS）**，租约只负责降噪；
> 本文换的是承重结构——**让租约本身成为第一道闸门**，CAS 退成第二道，
> 并补上「外部副作用」这一类 CAS 兜不住的写入。两篇的关系见 §12。

## 1. 结论

方向都对，而且是「分布式租约 + 至多一次」的标准解法：用数据库时间、每次执行唯一 owner、
执行期间续租、fencing token、对有外部副作用的任务保留业务侧幂等。

**但「更合理」只在下面五条同时成立时才是真的**。缺任何一条，效果就从「互斥」退化成
「看起来互斥」——这类 bug 不报错、不掉数据，只在某个雪崩的晚上表现为「同一张表被合了两遍」。

| # | 不变量 | 一句话 |
| --- | --- | --- |
| **I1** | 时间只在数据库 | 比较的两端（当前时刻、到期时刻）都由 DB 产生，JVM 不参与「是否过期」的判断 |
| **I2** | owner 每次执行唯一 | 不是「每台机器唯一」，是「每一次执行唯一」——同机并发也是两次执行 |
| **I3** | 续租是 CAS，失败即停 | 续租返回 0 行就是「我已经不是持有者」，业务必须协作式停下，不再写结果 |
| **I4** | fence 只在获取 / 接管时 +1 | 续租不动它；动了就必须回写给业务线程，否则正在跑的执行把自己 fence 掉 |
| **I5** | 外部副作用用业务键幂等 | 幂等键是 `scheduleId + fireTime + action`，不是「执行实例 id」（重试会换 id） |

落地前的代码事实与落地后的落点（逐条审计见 §2，代码对应关系见 §13）：

| 不变量 | 落地前 | 现在 |
| --- | --- | --- |
| I1 时间只在 DB | `SchedulerLease#tryAcquire` 取 `clock.millis()`，把 `now` / `expires` 当参数传进 SQL | `DatabaseClock#nowMillis()`（独立事务；MySQL/PG 各一条毫秒表达式） |
| I2 owner 每次执行唯一 | `instanceId = HOSTNAME/pid`，进程内恒定 | `hostname/pid#run`，一次执行一个 `Lease` 句柄 |
| I3 续租是 CAS | 只在节拍开始抢 / 续一次，单拍跑得比 TTL 长就没人续 | 独立心跳（TTL/3）CAS 续租，返回 0 行 → `Lease#lost()`，业务循环逐项检查 |
| I4 fence | 通道表 `fencing_token`、批次表 `claim_attempt`，库内对但下游不认 | 写进 Job 注解 + 执行清单 + 每次上报，服务端按 `claim_attempt` 拒收旧代 |
| I5 副作用幂等 | k8s 资源名确定性命名；事件同步发，无 outbox | `lakehouse_side_effect_outbox`（开关控制，默认仍同步发，见 §13.2） |

一句话：**I4 本来就是做得最好的一条，这次把它走通到下游；I1–I3 补上；I5 补上机制但默认不启用。**

还要说清一件事：现在这套**没有写错**。它有意把租约当降噪、把正确性放在每个写点的 CAS 上
（那篇 §4 第 4 条），所以租约失效也不会写坏数据。本文不是推翻它，而是把
「租约失效也不出事」换成「租约本身不失效，且失效了也写不进去」——两者的差别在
**外部副作用**上体现得最明显：CAS 能管住自己库里的行，管不住已经发出去的 Job、HTTP 和消息。

## 2. 现状审计

以当前代码为准，逐维度看「多副本 / 多线程同时跑会怎样」：

| 维度 | 现有实现 | 失效时的表现 | 判定 |
| --- | --- | --- | --- |
| 时间源 | `SchedulerLease` 注入 `Clock`，`now = clock.millis()`；`acquire` / `renew` / `release` 都把 `now` 与 `expires` 作为参数 | NTP 步进、VM 冷迁移、容器 suspend 之后各实例对「是否过期」判断不一致：回拨时租约**永不过期**（僵尸持有者），步进时**提前过期**（双持有） | ✗ |
| owner 粒度 | `resolveInstanceId()` = `HOSTNAME/pid` | 进程内所有执行体共用同一个 owner：`where lease_owner = :me` 对两个线程同时成立，两条续租都返回 1 → 同机并发，互斥形同虚设 | ✗ |
| 续租时机 | 只有 `tryAcquire` 里续（每拍一次） | 单拍耗时超过 TTL（慢 catalog、`PESSIMISTIC_WRITE` 排队、GC 停顿）时被别的实例合法抢走，而旧拍**完全不知道自己已经不是持有者**，继续写到结束 | ✗ |
| fence 作用域 | 通道表 `fencing_token` 只在 `tryAcquire` 的 acquire 分支 +1，**全仓没有第二个读者**；批次表 `claim_attempt` 用在 `markRunning` / `reclaimSubmission` / `finish` | 通道那一代的 token 是装饰品：认不出「过期持有者」，也无法传给执行侧 | ◐ |
| 外部副作用 | k8s Job 名由批次 id 唯一决定（`OptimizerJob#resourceName`）+ 提交前查同名 | 已幂等，这条是全仓做得最好的一处；但事件在 CAS 之后同步发，无 outbox（崩溃落在中间 = 丢一条，那篇 §5.1 已记为已知缺口） | ◐ |
| 停机让出 | `@PreDestroy` → `release`，`expires_at = 0` | 强杀时走不到，退化为「等一个 TTL」——是时延，不是重复 | ✓ |

**三类失效里，哪几个是真会发生的**（决定投入顺序）：

1. **时钟漂移**——不是理论问题。k8s 节点上 chrony 的 `makestep` 在 VM 冷迁移后是常态，
   一次几十毫秒的步进就足够让 `expires_at <= now` 判错一次；跨可用区的实例之间更是持续漂。
2. **长拍**——`scanAndCreateBatches` 逐 catalog 加锁出批，一个 catalog 有几十张到期表时单拍
   可以到分钟级，而 `optimization.scan` 的 TTL 是 3 分钟（= 3 × 节拍）。余量看着够，
   但它是「按节拍推的」，没人量过最慢那一拍。
3. **同机重叠**——`fixedDelay` 本身不重叠（上一拍结束再等间隔），所以今天不出事；
   但换成 `SchedulingConfigurer` 的 `poolSize > 1`、给方法加 `@Async`、
   或从控制台点「立即优化」（不走 `@Scheduled`）就会。**这是「现在对」而不是「结构上对」**。

## 3. 图一：三层职责与各自的失效面

```
┌─ 第 3 层  业务幂等（唯一键 / 确定性命名 / outbox）──────────────────────────┐
│ 管：外部世界实际发生了几次（k8s Job 已创建、HTTP 已发出、消息已投递）       │
│ 不管：它不能阻止重复尝试，只能让重复尝试变成无害                           │
│ 失效：重复执行 → 真的重复（重复建 Job、重复告警、重复扣减）                │
└────────────────────────────────────────────────────────────────────────────┘
                    ▲ 兜住下面两层的全部残余
┌─ 第 2 层  fencing（代数）──────────────────────────────────────────────────┐
│ 管：陈旧持有者的「写」——DB 条件更新 0 行，下游按 token 拒绝                │
│ 不管：外部系统不认 token 时，它一点用都没有                                │
│ 失效：旧一代的写覆盖新一代（批次状态被改写、结果表出现两条矛盾结论）       │
└────────────────────────────────────────────────────────────────────────────┘
                    ▲ 兜住第 1 层的残余
┌─ 第 1 层  租约（互斥）────────────────────────────────────────────────────┐
│ 管：把「同一时刻多个执行体」收敛成一个（降噪、少白跑、少相互阻塞）         │
│ 不管：正确性。进程假死、时钟漂移、TTL 配短、线程池重叠，都会让它失效       │
│ 失效：同时有两个执行体在跑同一件事                                        │
└────────────────────────────────────────────────────────────────────────────┘
```

三层的分工不是「任选一层够用」，而是**越往下越接近事实**：租约是「我打算怎么做」，
fence 是「谁有权写」，幂等是「世界实际发生了几次」。所以顺序不能倒——
没有第 3 层时，只要前两层失效一次就是事故；只有第 1、2 层时，最常见的失败也不是
「重复执行」（CAS 会挡住），而是**重复的外部副作用**（没有任何一层管它）。

对应到本项目：第 1 层有但不合格（I1–I3），第 2 层库里合格但没传下去（I4），
第 3 层只有 k8s 提交这一处（I5）。

## 4. 图二：租约状态机与迁移矩阵

```
  acquire：FREE，或租约已过期（expires_at <= DB now()）
  owner = me#run，fence + 1，expires_at = DB now() + TTL
        |
        v
  +----------+   renew：owner = me#run 且 expires_at > DB now()
  |   HELD   | ----------------------------------------------> 自环（只改 expires_at，fence 不动）
  +----------+
        |
        |  release：owner = me#run
        |  -> expires_at = DB now()（不删行）
        v
  +----------+
  |   FREE   |
  +----------+

  HELD  --expires_at <= DB now()（被动，没有任何"执行过期"的动作）-->  EXPIRED
  EXPIRED  --takeover：owner = new#run，fence + 1-->  HELD

  旧一代的任何写：WHERE fencing_token = :myFence  ->  0 rows  ->  REJECTED（丢弃，不重试）
```

迁移矩阵。**守卫与动作必须在同一条 SQL 内完成**，`DB now()` 一律指数据库侧的时间函数：

| 起点 | 事件 | 守卫 | 动作 | 终点 | 返回 0 行意味着 |
| --- | --- | --- | --- | --- | --- |
| FREE / 无行 | acquire | 行不存在，或 `expires_at <= DB now()` | `owner = me#run`；**fence + 1**；`expires_at = DB now() + TTL` | HELD | 有人比我快，本拍退出 |
| HELD（我） | renew | `owner = me#run AND expires_at > DB now()` | 只改 `expires_at`（**fence 不变**） | HELD | 我已失去租约，立即停 |
| HELD（我） | release | `owner = me#run` | `expires_at = DB now()`（等价于主动过期） | FREE | 已易主，什么都不做 |
| HELD（我） | 自然过期 | `expires_at <= DB now()`，被动 | 无 | EXPIRED | — |
| EXPIRED | takeover | `expires_at < DB now()` | `owner = new#run`；**fence + 1**；`expires_at = DB now() + TTL` | HELD | 又有人抢先 |
| 任意（旧代） | 写结果 | `fencing_token = :myFence`（或 `claim_attempt = :myAttempt`） | 正常写入 | — | 我是旧代，丢弃并 `WARN` |

三条读法，每条都对应一个常见写错：

- **只有 acquire 与 takeover 会 +1。** 续租也 +1 的话，「我正在跑」这件事每拍都在自我否定。
- **expire 是被动状态，没有「执行过期」这个动作。** 谁读到 `expires_at <= now()` 谁就可以接管；
  加一个定时清理会把「空闲时租约永远不过期」变成必然。
- **release 不删行。** 删行会让 `fence` 归零（新一代又从 1 开始，旧代的 token 恰好对得上），
  也会和并发的 takeover / insert 抢主键。置 `expires_at = 0` 就够，语义是「立刻可被抢」。

## 5. 五条不变量，各自的失败形态

### I1 时间只在数据库

**不是「把 `clock.millis()` 换成 `select now()`」就完事。** 要求是：**比较的两端都由 DB 产生，
且这条 select 不能和抢租约共用一个长事务**。

- PostgreSQL 的 `now()` 是**事务开始时刻**，整个事务内是常量——写在抢租约同一个事务里，
  它就是「这个事务开始的时间」，事务跑得越久偏差越大，比 JVM 时钟还不可信。要用 `clock_timestamp()`。
- MySQL 的 `now(3)` 是**语句开始时刻**，同一条语句内恒定，没有这个问题；跨语句要重新取。
- 读副本上取时会晚于主库，`expires_at <= now` 会被判成「还没过期」或反之。**租约读写必须走主库。**

两种落地形态，取舍见 §7.1：同一语句内取时（最强，但要为两个方言各写一条原生 SQL）
vs 先取一次再传参（跨库可移植，偏差 ≤ 一次往返，对秒级 TTL 无关紧要）。本文推荐后者。

### I2 owner 每次执行唯一

用户点出的那个场景正是原话：**固定 owner 续租，而线程池允许重叠执行时，同机任务也会并发。**
换成 SQL 就一眼可见——两个执行体都满足 `owner = :me AND expires_at > now`，两条 `renew` 都返回 1，
互斥等于没有。

形态：`hostname/pid#run`，`run` 是每次执行新生成的短 id（8 位即可）。
不直接用 UUID 的原因很实际：`lease_owner` 与 `claim_owner` 都是 `varchar(128)`，
而 k8s 的 Pod 名最长可到 63 字符，加 pid 再拼接 36 字符的 UUID 是 `63 + 1 + 7 + 1 + 36 = 108`，
余量只剩 20；8 位短 id 把它压到 80 以内，且够用（只在同机同进程内区分并发执行体）。

顺带两个收益：日志里能回答「这次是谁跑的」，不必再靠「同一 owner 下的时间窗口」去猜；
续租失败时能立刻定位到「是第几代被谁接管了」。

### I3 续租是 CAS，失败即停

- **TTL ≥ 3 × 续租间隔**：扛得住一次 GC/STW 与一次网络抖动。本项目现在的「3 × 节拍、下限 30 秒」
  这条规则是对的，要保留。
- **`rowcount = 0` 就是「我已失去租约」**，不是「网络抖了一下」。业务必须协作式取消：
  设一个 `volatile boolean lost`，循环里逐项检查，不再写结果、不再发事件。
- **它挡不住已经发生的副作用**——这正是第 3 层存在的理由。续租只能保证「后面不再写」。

### I4 fence 只在获取 / 接管时 +1

两条反例，都是线上真会遇到的形态：

- **续租也 +1，但不回写业务线程**：业务线程手里的 fence 停留在获取时那一代，它自己的写
  立刻被判成陈旧。表现是「任务跑完了，结果没落库」。
- **fence 存在，但下游不校验**：这是最常见的一种。库里 +1 加得很勤，执行侧一个字段都没收到，
  于是「旧代覆盖新代」照旧发生，而所有人都以为有 fencing。

结论：fence 必须**跟着一次执行走完全程**——写入 submission（Job 注解或回调 token）、
回调写结果时带回、服务端按它做条件更新。走不到下游的 fence 等于没加。

### I5 外部副作用用业务键幂等

- 幂等键用业务键：`scheduleId + fireTime + action`。用「执行实例 id」的话，重试换一个 id，
  两次都被当成新请求——这是幂等键最典型的选错方式。
- k8s：确定性资源名 + `AlreadyExists` 视为成功（本项目已是这个做法）。
- 事件 / 通知 / 回调：同事务写 `side_effect_outbox`（唯一键 = 业务键），异步投递，重投不重复。
- 回调：`(jobId, fence)` 作为条件更新的条件，旧代的回调直接 0 行丢弃。

## 6. 表结构草案

字段级，不含可执行 DDL（可执行 DDL 由实体生成，见 `AGENTS.md` §3「改 JPA 实体 / 加表」）。
时间列沿用全仓约定 **epoch 毫秒 bigint**（现有 37 张表、83 个时间列无一例外，
`AuditedEntity` 亦然），不引入 `datetime` —— 见 §7.1 的取舍。

### 6.1 `lakehouse_scheduler_lease`（触发级，新增语义）

现状是**通道级**：一行一个通道（`optimization.scan` / `optimization.dispatch` /
`lineage.cleanup` / `sensitivity.scan` / `sensitivity.dispatch` / `side-effect.dispatch`），
回答「这一拍谁跑」。
用户提的「每次执行唯一 owner」需要**触发级**：一行一次触发，回答「这一次谁跑」。两者都留。

**列沿用现有表，P0 阶段零 DDL**——`expires_at` / `fencing_token` / `updated_at` 都已有，
改的只是「谁写这个值」（DB 而不是 JVM）与 `lease_owner` 的形态（带 `#run`）。

| 列 | 类型 | 说明 |
| --- | --- | --- |
| `name` | varchar(64) | 通道名（通道级）或 `通道@scheduleId@fireTime`（触发级） |
| `lease_owner` | varchar(128) | `hostname/pid#run`，**每次执行唯一**（现有注释写的 `hostname/pid` 是这一点没做到时的形态） |
| `fencing_token` | bigint | 单调递增；acquire / takeover +1，renew **不变** |
| `acquired_at` | bigint | 本轮开始时刻（epoch 毫秒，**由 DB 写入**） |
| `expires_at` | bigint | `DB now() + TTL`；`0` 表示主动让出 |
| `updated_at` | bigint | 最后续租时刻（现有语义就是它，排查「谁卡住了」用它） |

PK 不变（`name`）：触发级复用同表，键编码进 `name`，不必改主键、不必迁移存量行。
要做触发级租约时再加一条 `(expires_at)` 索引（回收/接管扫描用），那是唯一的 DDL 增量。

> 用「键编码」而不是「复合主键 + 新表」的理由：现有 `SchedulerLease` / `SchedulerLeaseRepository`
> 的两条 JPQL 与 `@PreDestroy` 让出逻辑全部按 `name` 工作，加一列复合键要动实体、仓储、
> 迁移与测试四处；触发级租约的行数与调度项数同阶，键编码的代价只是「名字长一点」。

### 6.2 幂等窗口（复用现有批次表 / 扫描表，不新建）

「一次触发一行」的那张表**不需要新建**：优化批次表 `lakehouse_optimization_job` 与敏感识别扫描表
`lakehouse_sensitivity_scan` 已经是同一形态（`claim_owner` / `claim_expires_at` / `claim_attempt`），
`id`（`jobId` / `scanId`）就是幂等键。本文只要求补三件事：

| 目标 | 现状 | 动作 |
| --- | --- | --- |
| 幂等窗口 | 有：`PENDING → SUBMITTING` 的条件更新 + `claim_attempt` | 保留；把「已终态 / 已在跑就 SKIP」写成显式分支，不再依赖调用方自觉 |
| 状态机 | 有：`PENDING / SUBMITTING / RUNNING / 终态` | 补 `SKIPPED`（同一 fire 已有在跑或已成功时的结论），让「跳过」在数据里可见 |
| fence 传导 | 库里对，执行侧拿不到 | 见 §9 P2 |

### 6.3 `lakehouse_side_effect_outbox`（外部副作用）

| 列 | 类型 | 说明 |
| --- | --- | --- |
| `id` | bigint | PK |
| `idempotency_key` | varchar(200) | **唯一**，业务键（`scheduleId:fireTime:action`） |
| `type` | varchar(32) | `K8S_JOB` / `NOTIFY` / `CALLBACK` / `EVENT` |
| `payload` | text | 提交内容（JSON） |
| `status` | varchar(16) | `NEW` / `SENDING` / `SENT` / `CONFIRMED` / `FAILED` |
| `fence` | bigint | 提交时携带，供下游校验 |
| `attempt` | int | 投递次数 |
| `next_retry_at` | bigint | 退避（epoch 毫秒） |
| `created_at` / `updated_at` | bigint | 审计列 |

唯一键兜住「同一次执行的同一个动作只提交一次」；`status` 与 `next_retry_at` 兜住「提交了但没确认」
（k8s 提交成功、响应丢失，是这类系统最常见的卡点）。

## 7. SQL 范式

### 7.1 取时：同一语句 vs 先取一次

| 方案 | 写法 | 优点 | 代价 |
| --- | --- | --- | --- |
| A 同语句 | `expires_at = unix_timestamp(now(3))*1000 + :ttl` 直接写在 UPDATE 里 | 严格无窗口；「过期」与「写入」是同一个时刻 | JPQL 写不了，要两条原生 SQL（MySQL / PostgreSQL），且 PG 必须用 `clock_timestamp()` |
| **B 先取一次（推荐）** | `dbNow()` = `select current_timestamp`，拿到毫秒后再传参 | 跨库可移植，继续用 JPQL；TTL 是秒级，一次往返（毫秒级）不改变判断 | 存在一次往返的窗口 |

选 B 的理由是工程性的：本项目要同时支持 MySQL 与 PostgreSQL（`sql/schema-{mysql,postgres}.sql`、
`db/migration/{vendor}`），而「一条原生 SQL 写两库」在时间表达式上做不到。
B 的偏差是一次往返，对 ≥ 30 秒的 TTL 无实际影响；**但 `dbNow()` 必须自己一个事务**
（`REQUIRES_NEW` 或独立仓储方法），否则 PG 里它取到的仍是外层事务的开始时刻。

不换 `datetime(3)` 的理由同样实际：80 个时间列都是 epoch bigint，换类型是改全局约定，
收益只是人眼可读，而 `AuditedEntity`、所有 DTO、控制台的时间格式化都要跟着动。

### 7.2 抢（替代现在的 `acquire`）

```sql
update lakehouse_scheduler_lease
   set lease_owner    = :owner,        -- hostname/pid#run，每次执行唯一
       acquired_at    = :dbNow,
       expires_at     = :expires,      -- dbNow + TTL
       fencing_token  = fencing_token + 1,   -- 只在易主时 +1
       updated_at     = :dbNow
 where name = :name
   and (lease_owner is null or lease_owner <> :owner)
   and (expires_at is null or expires_at <= :dbNow);
```

`expires_at <= :dbNow` 一条覆盖三种情形：别人崩溃留下的过期租约、我自己上一次崩溃留下的过期租约、
刚建的行（`expires_at` 为空）。**拆成「抢」与「续」两条而不是合成一条 upsert**——
合成时「只在易主时 +1」要用 `if(...)` 判断旧值，而 MySQL 的 `ON DUPLICATE KEY UPDATE`
赋值从左到右生效，后一个表达式读到的是前面刚写的新值，这类依赖求值顺序的写法迟早被改错
（现行实现的注释已经记了这个坑，保留该结论）。

### 7.3 续（替代现在的 `renew`）

```sql
update lakehouse_scheduler_lease
   set expires_at = :expires,
       updated_at = :dbNow
 where name = :name
   and lease_owner = :owner        -- 带 run id，所以同机两个执行体不会互相续
   and expires_at > :dbNow;        -- 已过期就不再「悄悄续上」
```

返回 0 → 业务侧置 `lost = true`、停止写结果。**不要重试这条**：重试只是在确认自己已经出局。

### 7.4 写结果（fence 在这里生效）

```sql
update lakehouse_optimization_job
   set status_value = 'RUNNING', submitter = :submitter, ...
 where id = :id and status_value = 'SUBMITTING' and claim_attempt = :attempt;
```

0 行 = 我不是当前那一代。丢弃并 `WARN`，**不要 fallback 到无条件写**——那一行是别人的。

### 7.5 outbox 抢占

```sql
update lakehouse_side_effect_outbox
   set status = 'SENDING', attempt = attempt + 1, updated_at = :dbNow
 where id = :id and status = 'NEW' and fence = :fence;
```

投递成功再 `SENT`，收到下游确认才 `CONFIRMED`。「已发送但未确认」单独一档，是这套东西的全部价值所在。
退避重排时把 `status` 先改回 `NEW` 再走这条，别直接放宽 `status` 集合——否则「正在被别的消费者发」
会被重复抢到。

## 8. 一次执行的生命周期

1. **抢幂等窗口**：`INSERT ... ON CONFLICT DO NOTHING`（MySQL 用 `INSERT IGNORE`）落一行
   批次 / 扫描记录。冲突且状态是 `RUNNING` / 已终态 → **SKIP**，本次什么都不做。
2. **抢租约**：按 §7.2 原子 acquire（DB 时间 + CAS）。失败 → 别的执行体在跑同一件事，SKIP。
3. **执行 + 续租**：独立心跳（TTL/3 间隔）按 §7.3 续；任一次返回 0 → 置 `lost`，协作式取消。
4. **写结果**：按 §7.4 带 fence 条件更新；0 行 → 丢弃。
5. **记副作用意图**：与第 4 步**同事务**写 `outbox`（唯一键兜底），不在事务里发 HTTP。
6. **投递**：异步消费者把 outbox 发出去，`NEW → SENDING → SENT → CONFIRMED`，失败按退避重排。

每一步失败会怎样，比「正常路径」更值得写在文档里：

| 失败点 | 后果 | 谁兜住 |
| --- | --- | --- |
| 第 1 步之后崩 | 行停在初始态（`PENDING`），没人推进 | 下一拍 `submitPending` 捡起；此时还没有任何副作用 |
| 第 2 步之后崩 | 租约到期自动 EXPIRED | 接管（fence +1） |
| 第 3 步续租失败但不停 | 旧代继续写 | 第 4 步的 fence 条件更新（**这是 I4 存在的理由**） |
| 第 4–5 步事务提交前崩 | 状态与 outbox 一起回滚，什么都没写 | 幂等窗口按 `expires_at` 判死重开；副作用为 0，重跑安全 |
| 第 5 步提交、投递前崩 | outbox 停在 `NEW` | 消费者按 `next_retry_at` 重投，唯一键保证不重复 |
| 投递成功、确认丢失 | outbox 停在 `SENDING` | 按「已发送」重投 + 下游幂等（k8s 同名、通知去重键） |

注意第 4、5 步**必须同事务**：分开就是「状态已终态、副作用没发」这个经典窗口，
而它没有任何一层能兜住（第 3 层的前提是「意图先落库」）。

## 9. 落地顺序

按「改动量 / 收益」排，**每一步单独可上线、单独可回退**。

### P0 数据库时间 + 唯一 owner（I1 + I2）

改哪里：`SchedulerLease`（`dbNow()` 替代 `clock.millis()`）、`SchedulerLeaseRepository`
（两条 JPQL 的参数改为调用方传入的 DB 时间，签名不变）、`resolveInstanceId()`（追加 `#run`）。

> **落地时的修正**：原文写「`run` 每次 `tryAcquire` 生成」，那条在本项目不成立——
> `tryAcquire` 是**每拍**调用的，而续租条件是 `lease_owner = :me`；每拍换 run 会让
> 「续租」永远匹配不到上一拍的 owner，租约退化成「每 TTL 才能跑一拍」。
> 因此 `run` 按「一次执行」生成，并引入 `Lease` 句柄：`acquire()` 拿凭据、`close()`
> 让出（`expires_at = 0`），执行期间 owner 不变。这也正好让「同机并发」变成
> 「第二个执行体抢不到」——固定 owner 时代两条续租都会成功。见 §13.1。

- 收益最大：这两条正是「看起来互斥」的两个来源，且改动只在两个类里。
- 代价：`Clock` 注入在租约测试里失效（见 §10 最后一条）。
- 验收：把某个实例的系统时间手动回拨 30 秒，断言它抢不到别人的有效租约。

### P1 执行期续租 + 失败即停（I3）

改哪里：`OptimizationDispatcher` / `SensitivityScheduleDispatcher` 的节拍体，在
`tryAcquire` 之后启动一个心跳（`ScheduledExecutorService`，间隔 TTL/3），节拍结束时关闭；
`SchedulerLease` 增加 `heartbeat(channel)` 返回 `boolean`；业务体在关键循环里检查 `lost`。

- 关键约束：**心跳只续租约，不碰业务状态**。心跳线程绝不能写批次行（会绕过 fence）。
- 验收：`SIGSTOP` 一个实例超过 TTL 再恢复，断言它恢复后第一次续租返回 0 并停下。

### P2 fence 传下去（I4）

改哪里：`SubmissionRequest` 增加 `fence`（现只有 `jobId` / `catalogId` / `callbackToken`）→
K8s Job 注解 `lakehouse.rest/fence` → 执行侧随回调带回 → 服务端写结果时按 fence 条件更新；
`OptimizationJobItemRepository#report` 增加同一个条件。

- 注意：这是**协议级改动**，`lakehouse-rest-optimizer` 与服务端要同时升级；镜像与 server
  版本不一致时按「fence 缺省不校验」降级，不能直接拒绝（否则滚动发布期间全挂）。
- 验收：手工把某批次的 `claim_attempt` +1，断言旧执行侧的上报全部 0 行。

### P3 outbox（I5）

改哪里：新表 + `SideEffectPublisher`（同事务写入、异步投递），把 `publishFinished` 一类
「CAS 之后发事件」改为「同事务写 outbox」。

- 收益：消掉「CAS 成功、事件丢失」这个已知缺口（那篇 §5.1 末尾）。
- 代价：多一张表、一个消费者线程、一份重试退避配置。

## 10. 验证方法

**单实例、正常路径的测试一条也发现不了本文要防的问题**——这是这类改动的固定陷阱。

1. **双实例**：同一个 MySQL，两个进程（`--server.port=8080/8081`），
   `scan-interval=PT5S`、`dispatch-interval=PT2S`，跑 10 分钟。
2. **故障注入**，三件必须各做一次：
   - `kill -9` 持有者 → 断言一个 TTL 内被接管，且 `fence` 恰好 +1（不是 +2）。
   - `SIGSTOP` 持有者超过 TTL 再 `SIGCONT` → 断言它恢复后第一次续租返回 0，且**没有**写出结果。
   - 把某实例系统时间回拨 30 秒 → 断言它不能续租别人的有效租约（I1 的正面证据）。
3. **SQL 断言**：

   ```sql
   -- 同一时刻同一通道只有一个有效持有者（期望 0 行）
   select name from lakehouse_scheduler_lease
    where expires_at > :dbNow group by name having count(*) > 1;

   -- 终态批次必须经过一次抢占（期望 0 行）：claim_attempt 为 0 说明它从没被谁持有过
   select id, claim_attempt from lakehouse_optimization_job
    where status_value in ('SUCCESS','PARTIAL_SUCCESS','FAILED')
      and finished_at is not null and claim_attempt = 0;

   -- outbox 没有「发了但永远没确认」（期望 0 行，超过退避窗口的）
   select id from lakehouse_side_effect_outbox
    where status = 'SENDING' and updated_at < :dbNow - 600000;
   ```

4. **单测的写法要跟着变**：改成 DB 时间之后，`Clock` 注入不再能伪造「过期」——
   别再写 `sleep`，把 TTL 调到毫秒级来测过期分支；`SchedulerLease` 的现有测试里
   凡是用 `Clock.fixed(...)` 造时间的，都要改成「造一行 `expires_at` 在过去的行」。

## 11. 风险与回退

| 风险 | 触发条件 | 缓解 |
| --- | --- | --- |
| `dbNow()` 与抢租约不同事务 | 图省事把两条放在一个 `@Transactional` 里 | PG 的 `current_timestamp` 退化成事务开始时刻；`dbNow()` 必须 `REQUIRES_NEW`，并写一条测试钉住 |
| 心跳线程写业务状态 | 顺手在心跳里更新「最近活跃」 | 明令禁止：心跳只碰租约行；评审时看心跳方法里有没有第二个仓储 |
| TTL 配得比单拍还短 | 把 `scan-interval` 调小但没看最慢一拍 | 保留「3 × 节拍、下限 30 秒」的派生规则，并加指标：单拍耗时 / TTL 的比值 > 1 就告警 |
| fence 传导在滚动发布中断层 | 新 server + 旧 optimizer | fence 缺省不校验（降级为今天的行为），等两侧版本对齐后再打开 |
| outbox 表无限增长 | 没有清理 | 与 `lineage.cleanup` 同一条 `@Scheduled`，按 `status = 'CONFIRMED' AND updated_at < now - 7d` 删 |
| 触发级租约行膨胀 | 每次 fire 一行 | 与 fire 记录同生命周期，随 outbox / fire 的清理一起删；量级 = 调度项 × 触发次数，可控 |

回退：改动全是「换时间来源 + 收紧 WHERE + 多传一个字段 + 加一张表」，没有删除路径，
也没有列类型变更（P0 零 DDL）。
P0 / P1 回退到旧行为只需把 `dbNow()` 换回 `clock.millis()`、把 `#run` 去掉——
`lease_owner` 里带 `#run` 的旧行、outbox 里的旧行都不影响旧逻辑。

## 12. 与其它文档的关系

- [`optimization-multi-instance-design.md`](optimization-multi-instance-design.md)：本文是它的加固。
  若本文落地，那篇 §4 第 4 条「租约只降噪，CAS 才保正确」与 §5.1「时钟漂移只损失余量」这两处
  的措辞需要跟着改（结论变了：租约从降噪升格为第一道闸门），§13 的落地记录追加本文对应项。
- [`data-model.md`](data-model.md)：新增 `lakehouse_side_effect_outbox` 一张表（36 → 37）；
  `lakehouse_scheduler_lease` **不改列**，只改两处语义——`lease_owner` 从 `hostname/pid`
  变为 `hostname/pid#run`、时间值改由 DB 写（`expires_at` / `fencing_token` / `updated_at` 原样沿用）；
  若要做触发级租约，再加一条 `(expires_at)` 索引。
- [`event-framework.md`](event-framework.md)：outbox 落地后，「CAS 之后同步发事件」那条路径
  改为「同事务写 outbox、由消费者投递」，事件订阅方语义不变，但「不发清单」里要补一句
  「投递是至多一次还是至少一次」。
- [`console.md`](console.md)：若要展示 `claim_owner`（现在 `SUBMITTING` 时可见）与 `claim_attempt`，
  按该文的端点契约表补字段，并跑 `verify-console.py`。
- [`table-optimization.md`](table-optimization.md)：其 §9 开放问题 1 的分工与那篇 §12 一致，
  本文落地后再补一句「租约与 fence 见本文」。

## 13. 落地记录

### 13.1 代码对应关系

| 本文 | 代码 |
| --- | --- |
| I1 时间只在 DB（§5 / §7.1） | `support/DatabaseClock`：`@Transactional(REQUIRES_NEW)` 取时，MySQL 用 `unix_timestamp(now(3))*1000`、PostgreSQL 用 `extract(epoch from clock_timestamp())*1000`，其余方言走 `current_timestamp` 的 `Timestamp` 分支 |
| I2 唯一 owner（§5） | `SchedulerLease#acquire` 生成 `owner = instanceId#run`；`SchedulerLease.Lease` 是凭据（`held()` / `lost()` / `close()`） |
| I3 续租失败即停（§5 / §7.3） | `Lease#startHeartbeat`（间隔 `TTL/3`，下限 2 秒）+ `Lease#lost`；业务循环检查点：`OptimizationDispatcher#submitPending(scope)`、`OptimizationBatchService#scanAndCreateBatches(BooleanSupplier)`、`SensitivityScanDispatcher#submitPending(scope)`、`SensitivityScheduleDispatcher#tick`、`SideEffectOutboxDispatcher#deliverDue` |
| 提交租约也走 DB 时间 | `OptimizationJobService#claimForSubmission` / `#reapStaleSubmissions`、`SensitivityScanDispatcher#submitPending` |
| I4 fence 传导（§5 / §7.4） | `SubmissionRequest#fence` → `OptimizerJob.FENCE_ANNOTATION`（Job 注解，审计用）+ `Submission#fence`（执行清单）→ `OptimizationApiClient#report(..., fence)` → `OptimizationJobService#requireCurrentFence`（不一致 409） |
| I5 outbox（§6.3 / §7.5 / §8） | `SideEffectOutboxEntity` + `SideEffectOutbox`（同事务 `enqueueEvent`）+ `SideEffectOutboxRepository`（抢 / 确认 / 退避 / 回收 / 清理）+ `SideEffectOutboxDispatcher`（`side-effect.dispatch` 通道）+ `V7__add_side_effect_outbox.sql`（MySQL / PostgreSQL） |
| 新通道登记 | `SchedulerLease.CHANNEL_OUTBOX = "side-effect.dispatch"`（`channels()` 的 6 个通道之一，启动时补行） |

### 13.2 与设计稿的三处偏差

1. **`run` 的粒度**：按「一次执行」而不是「一次 `tryAcquire`」，理由见 §9 P0 的落地注。
   附带结果是 `fencing_token` 的含义从「第几次易主」变成「第几次执行」——续租仍然不动它，
   §5 I4 的核心约束不变。
2. **fence 不走命令行**：设计稿写「Job 注解 → 执行侧」。执行侧要读注解就得有 k8s API 权限，
   而它本来只需要访问管理 API。因此 fence 有两个出口：注解（给人看，`kubectl describe`）
   与**执行清单**（给任务用，`Submission#fence`）。任务把清单里的值随每次上报带回，
   与注解是同一个数，语义不变而权限面更小。
3. **outbox 默认关闭**：`lakehouse.rest.event.outbox-enabled=false` 时事件仍同步发。
   原因不是「没实现」，而是两种投递语义互斥且各有代价——同步发满足
   `event-framework.md` §3 规则 1（审计行与业务同一事务、一起回滚），outbox 满足
   「提交成功后进程被杀也不丢事件」，但审计行会晚一节拍落地。默认取前者、
   需要后者的部署显式打开；两种语义的取舍写在配置项注释里（`application.yml` 的 `event` 段）。
   另外 `claim_owner` 仍写 `hostname/pid`（不带 `#run`）：它的「是不是同一代」由
   `claim_attempt` 判定，加 run 反而让同一批的重试看起来像换了机器。

启用事件 outbox 后，投递事务先按 SENDING 和 attempt 条件更新并锁定行，再同步调用监听器。确认状态和本地审计一起提交。进程中断时，未提交的确认和审计一起回滚。回收后重新领取会增加 attempt，拒绝旧批次确认、退避或置为失败。外部写入仍可能重复，接收方按 eventId 去重。监听期间会持有行锁，外部调用需限制等待时间。

### 13.3 验证

[双副本故障注入与 V14 迁移验收](frs/p1-coordination-acceptance.md)记录了实测时钟、锁等待与投递次数。

单实例的正常路径测不出这些问题，因此用例按「回归 + 定向」两类落：

- `OptimizationApiTests#schedulerLeaseIsExclusiveAndReleasable`：同一通道的第二个执行体抢不到、
  `owner` 带 run 段、`fence` 只在获取时 +1、续租不动它、让出后立刻可接手。
- `OptimizationApiTests#staleReportIsRejectedByFence` / `#reportWithoutFenceIsAccepted`：
  旧代的上报 409 且明细不变；不带 fence 的旧镜像上报照旧收下（滚动发布降级）。
- `SideEffectOutboxTests`：业务键幂等、`NEW → CONFIRMED` 且事件真的投给监听器、
  失败退避到 `MAX_ATTEMPTS` 后转 `FAILED` 并留下原因。
- `FlywayBaselineTests` 增加 V7：迁移链在 MySQL / PostgreSQL 方言下都能建出第 37 张表。

§10 的三类故障注入（`kill -9` / `SIGSTOP` / 时钟回拨）仍需在双实例真机上做一遍——
那是本文唯一不能由单测替代的部分。
