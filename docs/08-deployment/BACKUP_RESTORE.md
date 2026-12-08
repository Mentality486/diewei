# 备份与恢复（BACKUP & RESTORE）

> 脚本：`database/scripts/deploy/backup.sh`（逻辑备份）、`basebackup.sh`（物理基础备份，配合 WAL 做 PITR）、`restore.sh`（逻辑恢复）、`database/scripts/backup_restore_drill.sh`（演练自校验）、`monitor.sh`（备份新鲜度巡检）。
> 本文档的数字均为**本仓库实际演练产出**，非估算。

---

## 1. 备份策略

三层互补：

1. **逻辑备份（`backup.sh`）**：`pg_dump -Fc` 整库（可 `pg_restore` 选择性恢复）+ `mc mirror` 对象存储。按表/整库逻辑恢复用这个。
2. **物理基础备份（`basebackup.sh`）**：`pg_basebackup`（plain 目录 + `-X stream` 含所需 WAL）打成一个 tar.gz。**PITR（时间点恢复）必须用它 + WAL 归档**；`pg_dump` 单独无法做 PITR。
3. **WAL 连续归档（已启用，见 §2）**：`postgres` 以 `archive_mode=on` 把 WAL 段连续归档到 `wal_archive` 卷。
   > ⚠ `pg_basebackup` 不允许把 WAL 以 tar 模式写 stdout，故 `basebackup.sh` 在容器内先落 plain 目录再 `tar -czf -` 流式输出。

产物落到 `BACKUP_ROOT`（默认 `/var/backups/diewei`），`db/`（逻辑 dump）、`objects/`（对象镜像）、`base/`（物理基础备份）分层。

**保留策略**：数据库逻辑备份 **14 天**，对象 **7 天**，物理基础备份 **7 天**（`BASE_RETAIN_DAYS`），超期自动清理。

**建议 cron**（失败非零退出可被监控捕获）：

```
# 逻辑备份（每日 02:30）
30 2 * * * BACKUP_ROOT=/var/backups/diewei /path/to/diewei/database/scripts/deploy/backup.sh >> /var/log/diewei/backup.log 2>&1
# 物理基础备份（每日 03:10，错开）
10 3 * * * BACKUP_ROOT=/var/backups/diewei /path/to/diewei/database/scripts/deploy/basebackup.sh >> /var/log/diewei/basebackup.log 2>&1
```

---

## 2. RPO / RTO（WAL 归档已启用）

| 指标 | 当前能力 | 说明 |
| --- | --- | --- |
| **RPO（全量恢复）** | 日备 → 最长约 24h | 用 `pg_dump` 逻辑备份恢复时的粒度 |
| **RPO（PITR 时间点）** | **分钟级**（≈ 距最近一次成功归档 WAL 的时间） | 物理基础备份 + 连续 WAL 归档；本机已验证 `archive_mode=on`、`pg_switch_wal` 后 `archived_count=1 / failed_count=0`、归档目录出现 16MB WAL 段 |
| **RTO** | 单机中等数据量**分钟级** | 逻辑恢复＜1 分钟（本机演练）；PITR 额外含基础备份解包 + WAL 重放 |

> **诚实边界**：WAL 归档目录当前在**本机 docker 卷 `pgwalarchive`**，与数据同宿主——**能防误删/逻辑错误，不能防整机/磁盘损毁**。生产级还需：WAL 归档与 base 备份**异地/跨区**、流复制只读副本、备份加密。**单靠 WAL 归档不能恢复，必须有物理基础备份**（已提供 `basebackup.sh`）。PITR 重放步骤见 §4。

---

## 3. 自动化演练（`backup_restore_drill.sh`）

该脚本**完整模拟一次灾难恢复**并自校验，全绿输出 `BACKUP_RESTORE_DRILL_PASSED`。

**本次实测结果（2026-12-08，`PASS=18 FAIL=0`）：**

| 校验项 | 结果 |
| --- | --- |
| `pg_dump -Fc` 全库备份产物 | 1,129,142 bytes |
| 恢复库（临时库 `diewei_restore_verify`）`pg_restore` | 无致命错误 |
| 逐表行数一致（源 vs 恢复） | tenant 229 / app_user 230 / agent 191 / agent_memory 184 / conversation 178 / message 711 / knowledge_document 68 / media_asset 81 / model_usage 297 / quota_account 229 / quota_transaction 1013 / async_job 375 — 全部一致 |
| Flyway 版本一致 | 9（dev 库当前版本） |
| 对象桶镜像后数量一致 | 62 / 62 |
| 临时库 / 临时桶清理 | 完成（dump 保留供人工复核） |

> 演练脚本用到源库的 `tenant`/`app_user`/`agent`/`agent_memory`/`conversation`/`message`/`knowledge_document`/`media_asset`/`model_usage`/`quota_account`/`quota_transaction`/`async_job` 12 张核心表；行数一致即可证明「dump→restore」没有丢行。**注意 message 是 16 分区表，备份/恢复覆盖全部分区。**

---

## 4. 灾难恢复步骤（`restore.sh`）

```bash
# 从指定 dump 与对象备份目录恢复（会停 api/worker）
bash database/scripts/deploy/restore.sh <backup_dir>
# 内部：停 api/worker → drop/create 目标库 → pg_restore --no-owner → 恢复对象 → up → 等 api health UP
```

注意：

- `restore.sh` **覆盖**目标库，执行前确认是要恢复的目标环境。
- 恢复后 api 会再跑 Flyway（幂等，已应用版本跳过）；若 jar 内置迁移版本高于备份 schema，会**前向迁移**，反之不会降级。
- 恢复对象存储后需核对桶/前缀与备份源一致。
- 恢复完成后务必跑 `verify_prod.sh` 确认业务可用。

### 4.1 时间点恢复（PITR：物理基础备份 + WAL 重放）

```bash
# 1) 停 api/worker（PG 需独占）
DC="docker compose -f docker/docker-compose.prod.yml"; $DC stop api worker
# 2) 解出最近的基础备份到新 PGDATA（宿主）
mkdir -p /var/lib/diewei-pitr && tar -xzf "$BACKUP_ROOT/base/base-<TS>.tar.gz" -C /var/lib/diewei-pitr
# 3) 用基础备份的 PGDATA 起一个临时 postgres（挂 pgwalarchive 卷为恢复源），
#    写 recovery.signal + restore_command 指向归档 WAL，设置 recovery_target_time
#    restore_command = 'cp /var/lib/postgresql/wal_archive/%f %p'
#    然后 start，PG 自动重放到目标时刻后提升为可写
# 4) 校验数据一致后，把该库作为生产库，重启 api/worker，跑 verify_prod.sh + monitor.sh
```

> 该段为 **PITR 操作规程**（脚本化留待后续，见 §5）。基础备份 + WAL 归档的**可用性**已在本机验证（见 §2），但完整的「解包→写 recovery.signal→重放→提升」尚未做端到端脚本演练，登记为待补强。

---

## 5. 待补强（未实现，如实登记）

1. **PITR 一键恢复脚本 + 端到端演练**（WAL 归档与物理基础备份已就绪，缺自动化恢复与实跑取证）。
2. **WAL 归档 / base 备份异地或跨区存放**（当前同宿主 docker 卷，仅防逻辑损坏，不防整机损毁）。
3. **流复制只读副本 / 多实例 HA**（单机方案）。
4. **备份加密与完整性签名**（当前 dump/base 明文落盘）。
5. **备份成功率与监控告警投递**（`monitor.sh` 有备份新鲜度检查但仅输出退出码，本仓未接外部告警通道）。
