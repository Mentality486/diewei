# 备份与恢复（BACKUP & RESTORE）

> 脚本：`database/scripts/deploy/backup.sh`（定时备份）、`restore.sh`（灾难恢复）、`database/scripts/backup_restore_drill.sh`（演练自校验）。
> 本文档的数字均为**本仓库实际演练产出**，非估算。

---

## 1. 备份策略

`backup.sh` 每次备份做两件事，互为配套：

1. **数据库全量逻辑备份**：`pg_dump -Fc`（自定义格式，可 `pg_restore` 选择性恢复）整库含 schema + 数据。
2. **对象存储镜像**：`mc mirror` 把 MinIO 桶（媒体/导出包等）同步到备份目录。

产物落到 `BACKUP_DIR`（默认 `/var/backups/diewei` 或脚本内变量），命名带时间戳。

**保留策略**（脚本内常量）：数据库备份保留 **14 天**，对象备份保留 **7 天**，超期自动清理。

**建议 cron**（每日 02:30，失败非零退出可被监控捕获）：

```
30 2 * * * /path/to/diewei/database/scripts/deploy/backup.sh >> /var/log/diewei-backup.log 2>&1
```

---

## 2. RPO / RTO

| 指标 | 当前能力 | 说明 |
| --- | --- | --- |
| **RPO**（可容忍数据丢失） | **= 距上次成功备份的时长**（日备 → 最长约 24h） | **未开 WAL 归档 / 连续归档**，故两次备份之间的数据无法恢复 |
| **RTO**（恢复耗时） | 实测单机中等数据量在**分钟级**（本机演练 dump 恢复 < 1 分钟） | 取决于数据量、磁盘 IO 与是否需恢复对象存储 |

> **诚实边界**：当前为**单机 + 每日全量**方案，无 WAL 归档、无流复制、无异地/跨区备份。要满足生产级 RPO（分钟级）需引入 `archive_mode=on` + WAL 归档与异地存储（**尚未实现**）。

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

---

## 5. 待补强（未实现，如实登记）

1. **WAL 连续归档**（提升 RPO 到分钟级）。
2. **异地/跨区备份**（disaster 隔离）。
3. **备份加密与完整性签名**（当前 dump 明文落盘）。
4. **备份成功率告警**（当前依赖 cron 非零退出被外部监控捕获，本仓未接告警）。
