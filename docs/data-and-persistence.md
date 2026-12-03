# 数据与持久化

## 1. 存储组成

| 存储 | 名称 | 内容 |
| --- | --- | --- |
| Room | `auto_ledger.db` | 账单、去重键、解析规则 |
| SharedPreferences | `auto_ledger` | 普通配置、二级分类树 |
| EncryptedSharedPreferences | `auto_ledger_secure` | AI Key、WebDAV 账号与密码 |
| 文件 | 应用私有目录 | 自定义背景图、临时图片 |
| 公共文件 | `Download/AutoLedger/` | 用户主动导出的 CSV / XLSX |

## 2. Room 实体

### 2.1 LedgerEntry / Bill

| Kotlin 字段 | SQLite 列 | 类型 | 说明 |
| --- | --- | --- | --- |
| `id` | `id` | Long | 自增主键，新记录传 0 |
| `amount` | `amount` | Double | 金额 |
| `type` | `type` | String | `expense`、`income`、`other` |
| `category` | `category` | String | 主分类 |
| `time` | `time_text` | String | 展示时间 |
| `timeMillis` | `timestamp` | Long | 排序、统计、配对的真实时间 |
| `note` | `remark` | String | 商户或备注 |
| `noteOrigin` | `note_origin` | String | 备注来源，`auto` / `rule` / `manual` |
| `source` | `source` | String | 通知、短信、手动、导入等来源 |
| `externalId` | `external_id` | String? | 外部交易号 |
| `isRecurring` | `is_recurring` | Boolean | 周期模板标记 |
| `recurringRule` | `recurring_rule` | String? | 周期规则 |
| `subCategory` | `sub_category` | String? | 二级分类 |
| `isTransfer` | `is_transfer` | Boolean | 内部转账标记 |
| `transferPairId` | `transfer_pair_id` | String? | 成对转账共享 UUID |
| `updatedAt` | `updated_at` | Long | 最后修改时间，跨设备合并使用 |
| `isDeleted` | `is_deleted` | Boolean | 软删除墓碑，普通查询必须过滤 |

索引：

- `timestamp` 普通索引。
- `external_id` 唯一索引。
- `transfer_pair_id` 非唯一索引。
- `updated_at` 普通索引。
- `(is_deleted, timestamp)` 复合索引。

`external_id` 是跨设备稳定身份。v7 升级到 v8 时，空值会回填为 `legacy-*` 随机 ID。周期模板会入库，但列表与金额统计使用 `is_recurring = 0` 排除。

### 2.2 SeenKeyEntity

`seen_key` 存储跨进程存活的短时去重键：

- `key`：主键。
- `at`：最后出现时间。
- `at` 有索引，用于删除过期键。

### 2.3 RuleEntity

`rule` 存储通知、短信和 OCR 规则。字段包括 `id`、`app`、`type`、`name`、`creator`、`patternJson`、`enabled`、`autoRecord` 和 `updatedAt`。

系统规则使用 `INSERT OR IGNORE` 播种，不覆盖用户对启用状态的修改。

## 3. 数据库版本与迁移

当前数据库版本为 `8`，`exportSchema = false`。

| 版本 | 变更 |
| --- | --- |
| 1 -> 2 | 增加 `external_id` 与唯一索引 |
| 2 -> 3 | 增加周期模板字段 |
| 3 -> 4 | 新建 `seen_key`、`rule` 及索引 |
| 4 -> 5 | 增加可空 `sub_category` |
| 5 -> 6 | 增加 `is_transfer`、`transfer_pair_id` 与索引 |
| 6 -> 7 | 增加 `note_origin` 并按历史来源回填备注优先级 |
| 7 -> 8 | 增加 `updated_at`、`is_deleted` 与索引，回填空外部 ID |

迁移 SQL 集中在 `LedgerSchema.kt`，纯 JVM 迁移测试直接执行同一份 DDL。

历史数据策略：

- 子分类迁移后保持 NULL，不从备注自动回填。
- 备注来源迁移按历史 `source` 回填，通知和短信来源标记为 `auto`，手工、导入、截屏及其他未知来源保守标记为 `manual`。规则模板在后续写入时标记为 `rule`。
- 转账字段迁移后默认为非转账。
- 同步字段迁移后历史账单按迁移时间回填 `updated_at`，软删除标记为 0。
- 现有账单字段和行数保持不变。

新增数据库字段时：

1. 修改实体。
2. 增加数据库版本。
3. 在 `LedgerSchema` 增加迁移 SQL。
4. 在 `LedgerDatabase` 注册迁移。
5. 增加迁移测试。
6. 验证 Room 启动 schema 校验。

## 4. DAO 与 Repository

### 4.1 查询

`LedgerDao` 提供：

- 全量 Flow、首屏分页和 `(timestamp, id)` keyset 游标分页。
- 关键字、金额、时间、类型和分类搜索。
- 今日、本月、区间汇总。
- 时间桶和分类聚合。
- 周期模板查询。
- 子分类引用计数与迁移。
- 跨来源和时间窗候选查询。
- 转账配对事务。

所有业务查询统一排除 `is_deleted = 1`。普通列表、搜索、报表、汇总、小部件、去重和周期模板查询都不会读取墓碑。只有同步管理器允许读取全量墓碑。

列表查询统一排除 `is_recurring = 1`。账单列表、搜索结果和笔数允许包含 `is_transfer = 1`，方便对账。

### 4.2 写入

主要写入口：

| 方法 | 说明 |
| --- | --- |
| `add()` | 写入单条账单并尝试转账配对 |
| `addAll()` | 批量写入，先做同批内部配对 |
| `addImported()` | 导入去重后写入并配对 |
| `addAutoParsed()` | 自动通知/短信跨源合并后写入 |
| `update()` | 编辑账单并解除原转账对 |
| `delete()` | 保存删除快照、解除配对并写入软删除墓碑 |
| `restore()` | 撤销删除并尝试恢复配对 |
| `deleteByExternalId()` | 按外部 ID 删除并清理悬挂配对 |
| `clear()` | 将全部有效账单标记为墓碑，确保删除可同步到其他设备 |

所有新增、修改、软删除、分类迁移、转账状态变更和 WebDAV 合并共用 `LedgerSyncGate` 进程内 `Mutex`。同步先下载网络文件，再获取写锁完成本地读取、合并、条件上传和墓碑清理，避免用户同时记账时生成不一致快照。

## 5. 导入去重

数据库唯一键：

1. `externalId` 非空时优先使用 `externalId`。
2. 无外部 ID 时使用 `timeMillis | amountFen | type`。

`FingerprintCodec` 使用 BigDecimal 把金额换算为分，并以 `Locale.ROOT` 生成文本，避免 Double 尾差和语言环境改变指纹。

CSV 与 XLSX 导入共用 `ImportDedup` 做预览、跳过和合并决策。WebDAV 使用同步身份和时间戳做逐行合并。

## 6. 转账成对合并

### 6.1 条件

两笔账单必须同时满足：

- 均不是周期模板。
- 均未标记为转账。
- 一笔支出、一笔收入。
- 金额分绝对值完全相等。
- 时间差不超过 5 分钟。
- 至少一笔带转账强语义词，或分类为“转账”。
- 不含“退款、撤销、冲正、失败、关闭”等否定词。
- 两笔都有卡号后四位时，尾号不能相同。

强语义词：`还款、转入、转出、信用卡、微信转账`。

### 6.2 候选

`TransferPairMatcher.chooseCandidate()` 选择唯一最近候选。最小时间差仍有多条并列记录时放弃自动配对。

批量导入优先在同批新记录中配对，再匹配数据库已有记录，避免新支出先抢占旧收入。

### 6.3 状态

- 配对成功时两行共享新 UUID。
- 原始分类和金额方向保留。
- UI 将两条记录显示为“内部转账”。
- 编辑任一边会解除整对。
- 删除单边会先释放另一边。
- 撤销删除时在可验证的前提下恢复。
- WebDAV 合并完成后，不完整的配对自动降级为普通账单，并以修正后的数据库快照上传。

### 6.4 事务

`claimTransferPairAtomically()` 在事务内读取两行，并用 `is_transfer = 0` 条件同时更新。更新数必须等于 2。

## 7. 统计口径

收入和支出金额、趋势、分类占比、预算、小部件统一使用：

```sql
is_recurring = 0 AND is_transfer = 0
```

列表和搜索使用：

```sql
is_recurring = 0
```

因此内部转账会出现在账单列表和搜索结果中，但不会抬高收入、支出、日均或分类占比。

报表由 `ReportRepository` 组合：

- 本期与上期总额。
- 支出与收入。
- 周、月、年周期范围。
- 趋势与柱状图时间桶。
- 主分类和子分类聚合。

自定义月预算起始日为 25 时，月度报表与预算使用“上月 25 日至本月 24 日”。

## 8. CSV/XLSX 导入导出

导入支持：

- 微信账单。
- 支付宝账单。
- 任意 CSV / TSV 动态行解析。
- XLSX 日期序列和共享字符串。

导入器不依赖固定表头或列顺序。每条记录先按 CSV/TSV 引号规则分词，再提取明确时间、
金额和方向，最后把整行交给内置解析内核推断分类与商户。无法获得行内时间时跳过该行，
不使用导入时的当前时间兜底。

如果表格存在专用“备注 / 摘要 / note”列，该列文本会完整写入数据库，只清理首尾空白和
换行格式，不在导入阶段截断。列表和弹窗的省略号仅属于展示层。明确的“分类子类 / 二级分类”
列按行读取，有内容时保留，空单元格保持 NULL。

导入由 `ImportViewModel` 持有完整状态，配置变化后解析任务、预览选择和审核列表位置不会丢失。界面依次显示读取文件、解析账单、检查重复、AI 复核和写入阶段，进度更新按约 1% 节流。

候选账单在导入时间窗内一次查询后进入内存 Map，随后按收支、金额分和时间窗比对，避免逐条查询数据库。预览首层提供全局处理策略，逐条审核层使用 `LazyColumn`，只组合可见项目。

导入确认后的更新、插入和转账完整性校验位于同一个 Room 事务和同一个 `LedgerSyncGate` 写锁内。任一行失败会整体回滚，原预览会保留以供重试。金额必须为正数。

导出支持 CSV 和 XLSX，均包含主分类和可空子分类，文件写入公共下载目录 `Download/AutoLedger/`。导出日期使用 `[开始日 00:00, 结束日次日 00:00)` 左闭右开区间，确保结束日 `23:59:59` 的账目被包含。Android 10 及以上
通过 `MediaStore.Downloads` 发布，Android 9 及以下使用公共 Downloads 目录并请求
`WRITE_EXTERNAL_STORAGE`。普通表格式面向账单交换，不保证携带完整转账配对元数据。

## 9. WebDAV 双轨同步与历史备份

### 9.1 文件

- 同步文件：目录根部的 `autoledger-sync.json`。
- 历史快照目录：`backups/`。快照命名为 `autoledger-backup-yyyyMMdd-HHmmss.json`，同一秒冲突时追加递增后缀。
- 历史快照只使用 `If-None-Match: *` 创建，绝不复用旧文件名，最多保留 30 份。
- 兼容读取旧 `autoledger-data.json` 和根目录旧 `autoledger-backup.json`，首次同步后写入新的同步文件。
- 自动任务最短间隔为 20 小时，只创建历史快照，绝不自动执行双向同步。

### 9.2 JSON v4

根对象包含 `app`、`version`、`exportedAt`、`count` 和 `bills`。

账单可包含：

- `amount`、`type`、`category`
- `time`、`timeMillis`、`note`、`source`
- `externalId`
- `isRecurring`、`recurringRule`
- `subCategory`
- `isTransfer`、`transferPairId`
- `updatedAt`、`isDeleted`

解码兼容版本 1 至 4，以及旧版根数组格式。缺少同步字段的旧记录使用 `timeMillis` 作为修改时间，并默认为未删除。

### 9.3 合并算法

同步按以下顺序执行：

1. 下载云端快照和 ETag。
2. 获取 `LedgerSyncGate` 写锁，读取本地全量数据，包括墓碑。
3. 在合并前检查安全阈值。云端删除墓碑超过 20%，或云端与本地记录数量相差超过 50%，立即中止。
4. 熔断时保留本地和云端文件不动。用户必须在警示弹窗点击“我已确认，强制覆盖云端”后重新同步。
5. 以 `externalId` 为键求并集；同一键以较新的 `updatedAt` 为准。
6. 时间戳相同时删除墓碑优先；双方都是有效记录时使用内容指纹做确定性裁决，避免设备间来回覆盖。
7. 在事务内重新校验转账对，并从数据库读取最终快照。
8. 使用下载时取得的 ETag 做 `If-Match` 条件上传。服务器返回 412 时重新下载并最多重试 3 次。
9. 上传成功后清理超过 30 天的本地墓碑，并同步移除云端的同批过期墓碑。

历史快照导出当前有效账目，不包含墓碑。恢复快照时必须二次确认“恢复将覆盖本地当前全部数据”。恢复在单一 Room 事务中物理替换本地账单，失败整体回滚，且不会修改 `autoledger-sync.json`。

## 10. AppPrefs 与 CategoryStore

`AppPrefs` 管理：

- 通道开关、提醒与通知模式。
- 预算、自定义背景、主题。
- AI Base URL、Key、Model、Prompt。
- WebDAV 配置。
- 全局忽略词与强制词。

Sensitive 字段通过 `readSecret()/writeSecret()` 读写，可迁移旧的明文键。

`CategoryStore` 管理：

- 锁定的一级分类。
- 支出、收入、其他三组二级分类树。
- AI Prompt 使用的固定一级枚举。
- 子分类合法性校验和用户自定义子分类。

一级分类不能编辑或删除。旧版本保存的自定义一级分类不再读取。

## 11. 数据修改检查清单

- 金额比较是否使用分。
- 是否保持 `is_recurring = 0` 与必要时的 `is_transfer = 0`。
- 是否更新迁移测试。
- 是否更新备份格式及恢复兼容。
- 是否考虑导入、自动记账、手动记账和撤销路径。
- 是否避免 UI 直接访问 DAO。
- 是否保持事务和互斥锁顺序。
