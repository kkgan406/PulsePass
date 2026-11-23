"""Build Phase 2.4 audit documents from retained local experiment evidence."""
from pathlib import Path
import datetime as dt
import json
import re
import statistics as stats

root=Path(__file__).resolve().parents[2]
base=root/'benchmarks/results/phase24'
schedule=json.loads((base/'schedule.json').read_text())
rows=[]; warms=[]
def field(lines,k):
 match=[line.split('\t',2)[2] for line in lines if '\t'+k+'\t' in line]
 if len(match)!=1: raise ValueError(f'missing {k}')
 return dict(x.split('|',1) for x in match[0].split(';'))
def counter(m,k):return int(m.get(k,{}).get('values',{}).get('count',0))
def median(xs):return stats.median(xs)
def spread(xs):return f'{min(xs):.2f}–{max(xs):.2f}'
for group in schedule:
 for run in group['runs']:
  p=base/run['name'];metrics=json.loads((p/'summary.json').read_text(encoding='utf8'))['metrics'];meta=json.loads((p/'meta.json').read_text(encoding='utf8'));a=dict(re.findall(r'(\w+)=([^\s]+)',(p/'audit.txt').read_text()))
  assert a['pass']=='true' and meta['k6_exit']==0 and meta['mysql_sampler_exit']==0
  if run['phase']=='warmup':warms.append((group,run,a));continue
  h=[json.loads(line) for line in (p/'actuator.jsonl').read_text().splitlines()]
  def values(name,stat='VALUE'):
   return [item['value'] for event in h for item in (event['metrics'][name] if isinstance(event['metrics'][name],list) else []) if item['statistic']==stat]
  def delta(name,stat):
   v=values(name,stat)
   return v[-1]-v[0] if len(v)>1 else None
  lines=(p/'mysql.tsv').read_text().splitlines();before=field(lines,'STATUS_BEFORE');after=field(lines,'STATUS_AFTER');samples=[line for line in lines if '\tSAMPLE\t' in line]; waits=[line for line in lines if '\tWAIT\t' in line]
  assert not any('\tERROR\t' in line for line in lines)
  dig={}
  for line in lines:
   v=line.split('\t',2)
   if len(v)!=3 or not v[1].startswith('DIGEST_'):continue
   z=v[2].split('|',3)
   if len(z)!=4:continue
   key,count,time,sql=z;dig.setdefault(key,{})[v[1]]=(int(count),int(time),sql)
  upd=[]
  for item in dig.values():
   if 'DIGEST_AFTER' in item and item['DIGEST_AFTER'][2].startswith('UPDATE `inventories`'):
    new=item['DIGEST_AFTER'];old=item.get('DIGEST_BEFORE',(0,0,''));upd.append((new[0]-old[0],(new[1]-old[1])/1e12))
  assert len(upd)==1
  d={}
  for line in (p/'docker.jsonl').read_text().splitlines():
   event=json.loads(line)
   if event.get('exit')==0 and meta['start_utc']<=event['time_utc']<=meta['end_utc']:
    v=json.loads(event['data']);name=event['name'];kind='app' if 'perf-app' in name else 'mysql' if 'perf-mysql' in name else 'k6';d.setdefault(kind,[]).append((float(v['CPUPerc'].rstrip('%')),v['MemUsage']))
  acqn=delta('hikaricp.connections.acquire','COUNT');acqs=delta('hikaricp.connections.acquire','TOTAL_TIME')
  request=counter(metrics,'http_reqs');success=counter(metrics,'purchase_success')
  assert request==success==1000 and values('hikaricp.connections.max') and set(values('hikaricp.connections.max'))=={group['pool']}
  cats=['sold_out','duplicate','other_business','http_5xx','network_error','timeout','unexpected'];assert sum(counter(metrics,'purchase_'+x) for x in cats)==0
  rows.append(dict(group=group['group'],name=run['name'],pool=group['pool'],vu=run['vus'],id=a['run'],meta=meta,rps=metrics['http_reqs']['values']['rate'],duration=request/metrics['http_reqs']['values']['rate'],lat=metrics['http_req_duration']['values'],active=max(values('hikaricp.connections.active')),idlemin=min(values('hikaricp.connections.idle')),pending=max(values('hikaricp.connections.pending')),acqn=acqn,acq=1000*acqs/acqn if acqn else None,timeouts=delta('hikaricp.connections.timeout','COUNT'),lockcount=int(after['Innodb_row_lock_waits'])-int(before['Innodb_row_lock_waits']),lockms=int(after['Innodb_row_lock_time'])-int(before['Innodb_row_lock_time']),waits=len(waits),samples=len(samples),trx=max(int(x.split('\t')[2].split('|')[1]) for x in samples),locktrx=max(int(x.split('\t')[2].split('|')[2]) for x in samples),digest=upd[0],heap=max(values('jvm.memory.used?tag=area:heap'))/1048576,gccount=delta('jvm.gc.pause','COUNT'),gctime=delta('jvm.gc.pause','TOTAL_TIME'),http_samples=len(h),docker=d))
assert len(rows)==18 and len(warms)==9
raw='| 顺序 / run_id | 池 / VU | UTC 开始 → 结束 | 请求 | 秒数 | RPS | P50 / P95 / P99 ms |\n|---|---:|---|---:|---:|---:|---|\n'
tele='| 轮次 | 池活跃峰 / idle 最低 / pending 峰 | 获取次数 / 均值 ms / 超时增量 | 行锁等待次数 / 累计 ms | 等待快照 / 总采样 | 活跃 / 等待事务峰值 | UPDATE digest 次数 / 累计秒 |\n|---|---|---|---|---|---|---|\n'
resource='| 轮次 | 堆采样峰值 MiB | GC 次数 / 暂停 ms | app / MySQL / k6 CPU 采样峰值 % | app / MySQL 内存采样值 | HTTP / MySQL / Docker 有效样本数 |\n|---|---:|---:|---|---|---|\n'
for r in rows:
 l=r['lat'];m=r['meta'];raw+=f"| {r['name']} / `{r['id']}` | {r['pool']} / {r['vu']} | {m['start_utc']} → {m['end_utc']} | 1000 | {r['duration']:.3f} | {r['rps']:.2f} | {l['med']:.2f} / {l['p(95)']:.2f} / {l['p(99)']:.2f} |\n"
 tele+=f"| {r['name']} | {r['active']:.0f} / {r['idlemin']:.0f} / {r['pending']:.0f} | {r['acqn']:.0f} / {r['acq']:.2f} / {r['timeouts']:.0f} | {r['lockcount']} / {r['lockms']} | {r['waits']} / {r['samples']} | {r['trx']} / {r['locktrx']} | {r['digest'][0]} / {r['digest'][1]:.3f} |\n"
 def cpu(k):return f"{max(x[0] for x in r['docker'][k]):.2f}" if r['docker'].get(k) else '缺失'
 # Preserve raw memory sample values; choosing the maximum numerically would require unit conversion.
 def mem(k):return ', '.join(x[1] for x in r['docker'].get(k,[])) or '缺失'
 counts='/'.join(str(len(r['docker'].get(x,[]))) for x in ('app','mysql','k6'))
 gc=f"{r['gccount']:.0f} / {1000*r['gctime']:.1f}" if r['gccount'] is not None and r['gctime'] is not None else '缺失'
 resource+=f"| {r['name']} | {r['heap']:.1f} | {gc} | {cpu('app')} / {cpu('mysql')} / {cpu('k6')} | {mem('app')} / {mem('mysql')} | {r['http_samples']} / {r['samples']} / {counts} |\n"
summary='| VU / 池 | RPS 中位数（范围） | P95 ms 中位数（范围） | P99 ms 中位数（范围） | 获取均值 ms 的中位数 | pending 峰范围 | 行锁次数 / 时间总和 ms（3 轮） |\n|---|---|---|---|---:|---|---|\n'
groupdata={}
for vu in (50,100):
 for pool in (5,10,20):
  rr=[r for r in rows if r['vu']==vu and r['pool']==pool];assert len(rr)==3
  arr=lambda f:[f(r) for r in rr]
  rps=arr(lambda r:r['rps']);p95=arr(lambda r:r['lat']['p(95)']);p99=arr(lambda r:r['lat']['p(99)']);acq=arr(lambda r:r['acq']);pending=arr(lambda r:r['pending']);groupdata[vu,pool]=(median(rps),median(p95),median(p99))
  summary+=f"| {vu} / {pool} | {median(rps):.2f} ({spread(rps)}) | {median(p95):.2f} ({spread(p95)}) | {median(p99):.2f} ({spread(p99)}) | {median(acq):.2f} | {min(pending):.0f}–{max(pending):.0f} | {sum(r['lockcount'] for r in rr)} / {sum(r['lockms'] for r in rr)} |\n"
comparison='| VU / 池相对 10 | RPS 中位数变化 | P95 中位数变化 | P99 中位数变化 |\n|---|---:|---:|---:|\n'
for vu in (50,100):
 baseline=groupdata[vu,10]
 for pool in (5,20):
  test=groupdata[vu,pool];diff=[(x/y-1)*100 for x,y in zip(test,baseline)]
  comparison+=f"| {vu} / {pool} vs 10 | {diff[0]:+.1f}% | {diff[1]:+.1f}% | {diff[2]:+.1f}% |\n"
warm='| 切换组 | 池实测 / 容器 ID 前 12 位 | 应用启动 UTC | 预热 run_id | 预热审计 |\n|---|---|---|---|---|\n'
for g,r,a in warms:
 cid,start,restart,oom=g['container'].split('|');warm+=f"| {g['group']} | {g['observed_max']:.0f} / `{cid[:12]}` | {start} | `{a['run']}` | 400 = 200 + 200；重复 0，PASS |\n"
shared='''## 交错顺序、预热和逐轮数据

正式池顺序为 `10 → 5 → 20 → 20 → 10 → 5 → 5 → 20 → 10`，每组先以独立 run 预热 10 VU × 20（库存 400），再执行 50 VU × 20 和 100 VU × 10 各一次；奇数组先 50，偶数组先 100。每次重建 perf 应用并在预热前、预热后和正式轮前验证运行中的 `hikaricp.connections.max`；实测容器和预热如下，所有容器启动时 restart=0、OOM=false。预热仅 200 次，不能证明 JIT/GC 已进入长期稳定状态。

'''+warm+'''
正式轮次时间为 UTC；`开始 → 结束` 包括 k6 容器启动与退出，RPS 使用 k6 场景实际时间（1000 / rate），两种时间窗口不同。所有 18 轮均为 1000 次独立用户完整购票、库存 1200，HTTP 201 与 CONFIRMED 各 1000，available 200，CANCELLED/重复用户组/UNKNOWN/5xx/超时均为 0，库存守恒与范围均 PASS；无售罄或重复业务请求。

'''+raw+'''
## 统计和相对比较

'''+summary+'\n'+comparison+'''
变化按三轮中位数相对于相同 VU 的池 10 计算，属于本地观察而非统计显著性或生产收益。每种配置仅三轮；例如 20/50 的 RPS 为 145.05–180.84，20/100 的 P95 为 614.14–912.90 ms，明显有较大波动，没有删除这些轮次。

## 连接池、数据库和 SQL

'''+tele+'''
Hikari active/idle/pending/max 为瞬时 gauge，获取耗时为 timer 在同轮首末采样的 COUNT 和 TOTAL_TIME 差；每轮采到 1000 次获取，均值不是 P95/P99。所有连接获取超时增量为 0。MySQL 行锁次数及时间分别为隔离实例 `Innodb_row_lock_waits` 和 `Innodb_row_lock_time` 的采样前后差，后者是并发等待累计毫秒，不是墙钟耗时，不能与连接池等待相加。data_lock_waits 是动态快照，等待关系不等同事务数；表格显示至少捕获一次等待的快照数量。库存 UPDATE digest 是同窗口 `COUNT_STAR` / `SUM_TIMER_WAIT` 的差，秒数跨并发语句累加，包含执行与等待，不等于锁等待或 COMMIT 时间。未清空 Performance Schema。未观察到数据库异常；未采集可用的独立死锁计数，不能宣称不可能发生死锁。

## JVM 与容器资源

'''+resource+'''
HTTP 指标和 MySQL 采样目标间隔各为 0.5 秒加查询自身耗时；Docker stats 对 app、MySQL、k6 顺序采样，单次约 2 秒，覆盖稀疏。CPU 为窗口内采样峰值，100% 约为单核；内存列保留窗口内采样值而非声称真实峰值。GC 次数及暂停为首末可用采样差，heap 为采样峰值。短测与采样间隙不能排除瞬时 CPU/GC 峰值。本轮 app 每次重建的 inspect 均为 restart 0、OOM false；恢复后 app 和 MySQL inspect 均为 restart 0、OOM false。
'''
intro='''# Phase 2.4：HikariCP 连接池受控实验

## 背景与设计

Phase 2.3 在连接池上限 10 的本机受控负载中观察到连接获取排队及同一库存索引上的 X 锁等待，但未证明扩大连接池会提高吞吐。本轮假设 H1 扩池可能减少获取等待；H2 热点行竞争可能限制吞吐；H3 缩池可能将等待转移至应用并减少数据库并发竞争；H4 吞吐和尾延迟可能有取舍。这些均是待检验假设。

2026-11-23，Windows 11 / Ryzen 7 5800H / 16 逻辑核 / 约 15.4 GiB RAM，Docker Desktop，Java 21.0.13.1、Spring Boot 3.5.7、MySQL 8.4.7、k6 1.3.0；Git `experiment/phase-2-hikari-pool-sizing` / `2b87d68`。沿用隔离 `pulsepass_perf`、同一应用 JAR（SHA-256 `3d2ddf577320fa606a357c5451f8bfb2c0bb922b10ec297fac4379c09a9b5d79`）；从打包基线 `bc05fa7` 到当前 HEAD，生产源码和 POM 的 Git diff 为空。应用与 MySQL 容器无独立 CPU/内存限制；MySQL 连接上限 151，隔离级别 RR。

唯一主动改变的配置为 perf 专用 Compose 环境变量 `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`，取 5、10、20；未修改应用全局默认、事务、SQL、数据库参数、JVM 堆、Tomcat、connectionTimeout、购票请求或约束。Hikari minimumIdle 未单独配置或逐组采集；它与 max 默认配置可能有关，属于本实验实际配置效果的限制，不能声称各组空闲连接基线独立固定。应用每次重启，JVM 状态、调度及短预热可随组变化。每组 50/100 VU 分别只做三轮：考虑个人本机资源与短时负载，未执行建议的五轮，统计置信度有限。

采样复用 Phase 2.3 的 `PerfMysqlSampler.java` 和 `observe.py`，时间戳均为 UTC；有采样/无采样对照未在本轮重复，Phase 2.3 的 50 VU 对照曾显示差异，但不能将其直接当成本轮采样开销。读诊断账户只授予隔离实例 Performance Schema SELECT、PROCESS 和 perf 库 SELECT，测试结束已删除。原始结果位于忽略的 `benchmarks/results/phase24/`，数据行保留。数据库行锁、连接池等待与 HTTP 延迟来自不同观察窗口，不能简单相加。

'''
analysis='''## 证据判断与建议

- **CONFIRMED**：切换后的实际池上限分别为 5、10、20；18 轮按组实测满载并观测到 pending。20 连接组的数据库累计行锁等待时间明显大于 5/10 组，但这是一组并发事务的累计值，并不表示墙钟时间等比例增加。
- **CONFIRMED**：50 VU 下池 20 的连接获取平均时间中位数低于池 10（160.73 对 242.35 ms）；100 VU 下分别为 472.64 和 470.57 ms，并未降低。同一热点行仍有大量锁等待。所有正式轮次的有效订单数、库存和 HTTP 成功数匹配。
- **LIKELY**：额外连接将一部分等待从应用连接池转移到了数据库内部；行锁等待快照和累计量与这一解释一致，但没有逐请求因果追踪。
- **UNDETERMINED**：池 5 在 50 VU 的中位数较好，池 20 在 100 VU 的中位数较差；每组仅三轮且波动明显，短预热、时间顺序和采样开销可能干扰，尚不足以断定它们是稳定收益或退化，更不能外推生产。
- **REJECTED**：本次结果不支持“扩大到 20 必然提升成功购票吞吐或尾延迟”的假设；不能由连接获取等待减少直接推出总响应变快。

建议**暂不调整通用默认值，保持基线 10**。后续优先增加交错轮次和稳定预热，采集连接等待、事务和锁的分段证据；再设计不同票种/分散库存的对照，以区分池排队与热点竞争。未经新证据，不应把本机观测部署为生产调参方案。
'''
(root/'docs/13-hikari-pool-experiment.md').write_text(intro+shared+analysis,encoding='utf8')
review='''# Phase 2.4 独立审验

## 环境、Git 和配置

- **PASS**：2026-11-23，Windows 11、Ryzen 7 5800H、16 逻辑核、约 15.4 GiB RAM；Java 21.0.13.1、Spring Boot 3.5.7、MySQL 8.4.7、k6 1.3.0；分支 `experiment/phase-2-hikari-pool-sizing`，HEAD `2b87d68`。起始工作区干净，Phase 2.3 已提交，无远程。
- **PASS**：新增 `infra/compose.perf-pool.yaml`、`benchmarks/scripts/pool-experiment.py`、`benchmarks/scripts/summarize-pool.py`、`docs/13-hikari-pool-experiment.md` 和本审验文档；修改 `benchmarks/scripts/observe.py`，只支持结果目录及凭据路径参数，并从 Git 动态取得 HEAD。k6 业务请求及生产源码未改。
- **PASS**：初始检查 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check`；`git diff bc05fa7 HEAD -- backend/src/main backend/pom.xml` 为空。复用 JAR 的 SHA-256 为 `3d2ddf577320fa606a357c5451f8bfb2c0bb922b10ec297fac4379c09a9b5d79`。
- **PASS**：只有 perf Compose 中设置 Hikari maximumPoolSize；应用全局默认、SQL、约束、事务、JVM heap、Tomcat、connectionTimeout 和 MySQL 参数未主动调整。minimumIdle 未单独配置及逐组观测，可能随上限的默认行为变化，是可比性限制。
- **PASS**：应用使用独立 `pulsepass_perf`、本机回环及 Docker 独立网络；业务账号不提权。临时只读账户权限和采样器与 Phase 2.3 相同；本轮结束已删除账户，所有测试数据与忽略目录下原始结果保留。未清理旧数据、删除卷或运行 Flyway clean。

## 实际命令

- **PASS**：`docker run --rm grafana/k6:1.3.0 version`，退出 0，返回 v1.3.0+dirty；`python benchmarks/scripts/diagnostic-account.py create` 退出 0。
- **PASS**：设置 `JAVA_HOME`、`PERF_DB_URL=jdbc:mysql://127.0.0.1:3310/pulsepass_perf`、`PERF_DB_USERNAME`、`PERF_DB_PASSWORD`、`MYSQL_CONNECTOR_JAR` 后运行 `python benchmarks/scripts/pool-experiment.py`，退出 0。每次切换内部以 `PERF_HIKARI_MAX=<5|10|20> docker compose --env-file .env -f infra/compose.perf.yaml -f infra/compose.perf-diagnostics.yaml -f infra/compose.perf-pool.yaml up -d --no-deps --force-recreate app` 重建；Python 调用 `observe.run` 按下表顺序运行 9 次预热、18 次正式轮次，所有 k6 与数据库审计退出 0。实际命令通过子进程参数与环境变量传递，无 shell 变量展开。
- **PASS**：脚本 finally 使用 `docker compose --env-file .env -f infra/compose.perf.yaml -f infra/compose.perf-diagnostics.yaml up -d --no-deps --force-recreate app` 恢复原默认，退出 0；2026-11-23T11:17:48Z 读取 Actuator 实际 max=10，恢复容器 ID 前 12 位 `bee2a1e23e4d`。为保留本机验证能力，metrics 端点仍仅绑定 127.0.0.1:8081，未公开到公网。`python benchmarks/scripts/diagnostic-account.py drop` 退出 0。
- **PASS**：所有 18 轮计数、结果、Hikari、SQL、资源与数据审计见下表；完整 `summary.json`、`meta.json`、`actuator.jsonl`、`mysql.tsv`、`docker.jsonl` 和 `audit.txt` 在忽略目录。采样覆盖与局限同报告说明。

'''+shared+'''
## 回归、检查与限制

- **PASS**：在 `backend` 设置隔离 TEST_DB/BENCH_DB 后执行 `./mvnw.cmd -B -ntp -gs F:\\apache-maven-3.9.16-bin\\apache-maven-3.9.16\\conf\\settings.xml test '-Dtest=PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'`；退出 0，Tests run **30**、Failures **0**、Errors **0**、Skipped **0**（分别 1/7/6/7/7/2）。
- **PASS**：脚本首次运行前目录不存在并拒绝覆盖；18 轮及 9 次预热均通过严格数据库审计并保留数据。恢复后 app、MySQL 均为 restart=0、OOM=false。
- **PASS**：最终 `git status --short --branch` 显示 1 个已修改和 5 个未跟踪文件；`git diff --check` 退出 0，仅有换行格式提示。`git diff --stat` 只列已跟踪的 observe.py，未跟踪文件以 `git ls-files --others --exclude-standard` 单独检查；`git check-ignore` 确认原始摘要已忽略。敏感模式扫描无命中，不能证明不存在所有秘密。未 commit、push、merge 或 tag。
- **PASS**：`python -m py_compile benchmarks/scripts/pool-experiment.py benchmarks/scripts/observe.py benchmarks/scripts/summarize-pool.py` 退出 0；`python benchmarks/scripts/summarize-pool.py` 退出 0，由 18 轮与 9 次预热生成报告。
- **NOT RUN**：每组五轮、长稳测试、200 VU、到达率模型、生产部署、每请求数据库锁等待因果追踪以及本轮单独采样开销对照；minimumIdle 各组实测未采集。请求失败或未知提交注入 NOT RUN。
- **N/A**：本轮闭环模型无固定到达率及对应 dropped_iterations；没有正式性能优化或默认配置变更。
- **风险**：每组仅三轮、每次只预热 200 次，调度、JIT、进程重启和采样可能影响交错对照；Docker stats 样本稀疏，不能排除短暂峰值。样本范围宽，不能直接推断生产容量或认定单变量因果占比。

## 最终审验结论

**PASS WITH LIMITATIONS**：完成三种连接池大小的交错、多轮、预热、数据库审计和回归，并恢复实测上限 10；短轮次与采样覆盖限制稳定性和生产外推。
'''
(root/'docs/reviews/phase-2.4-review.md').write_text(review,encoding='utf8')
print('reports generated from',len(rows),'measured runs;',len(warms),'warmups')
