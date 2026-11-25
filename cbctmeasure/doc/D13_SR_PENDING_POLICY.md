# D-13 详细设计：待重算测量记录的报告口径

> 状态：已实现（代码 + 主机单测 + 构建通过）
> 关联：ROUND11 报告 D-13、PRD §5.5 / §11 AC-08 AC-09、风险项 R-10
> 日期：2026-11-25

## 1. 问题

测量记录在以下情况会进入「待重算」状态：体数据未绑定、点数不足、恢复归档后 AI 掩膜缺失等。
此时 `MeasureRecord.detailJson` 带有非空 `error`。

修复前三个出口的口径不一致：

| 出口 | 修复前行为 | 风险 |
|---|---|---|
| UI 结果列表 | 显示「待重算」 | 合理，用户可据此重算 |
| PDF 报告 | 表格中写「待重算」 | 占条目、非数值结论混入临床文档 |
| DICOM SR | `NUM Distance = 0.0 mm` | **最严重**：下游 PACS 会把 0.0 当成真实测量值 |

## 2. 决策

**统一为「跳过 + 计数」**：待重算记录不写数值、不占报告条目，只在报告中注明未纳入条数；
UI 列表保留该行并继续显示「待重算」，保证可操作。

不选另两种方案的原因：

- 写 `0.0`：会被下游当作真实值，且无法与真实 0 区分；
- 写字符串「待重算」到 `NUM`：DICOM 类型不合法，做法只能是 `TEXT`，但仍会占一条测量条目，
  逐条列出对读片端没有增量信息，反而拉长报告。

## 3. 行为矩阵（修复后）

| 出口 | 待重算记录 | 额外说明 |
|---|---|---|
| UI 结果列表 | 保留，显示「待重算」 | 可点「重算」恢复为正常记录 |
| PDF「二、测量结果」 | 不进行 | 表后一行：`未纳入 N 条待重算测量记录（体数据未绑定或点数不足），请重新计算后另行导出。` |
| PDF「本次报告条目数」 | 不计入 | 只统计实际纳入的测量 + ROI + 种植体 + 标注 |
| SR Imaging Measurements 容器 | 不写 `NUM` | 容器内追加一条 `TEXT`（本地编码 `PENDING`），内容同上 |
| SR Impression 描述 | 不计入 | `共 N 条测量` 的 N 为实际写入数 |
| 导出摘要（UI） | — | `SR：已导出 …（未纳入 N 条待重算）` |

> D-18 的「归档被阻断即中止整条导出链」保持不变：那类情况压根不会生成报告。
> D-13 处理的是**允许导出、但个别记录待重算**的场景（如恢复归档后部分掩膜缺失）。

## 4. 实现路径

```
MeasureRecord.detailJson.error（唯一事实源）
        │
        ├─ C++: MeasurementManager::isPending(rec)
        │        └─ MeasureJniHelper::srItemsFromRecords → SrMeasureItem.pending
        │              └─ SrReport::writeSrFile: 跳过 NUM，写 TEXT，回填 outSkipped
        │                    └─ measure-native-lib exportSr JSON: "skipped": N
        │                          └─ SrResult.skipped → ReportExporter.Summary.lines()
        │
        └─ Kotlin: MeasureItem.isFailed()
                 └─ ReportGenerator.drawMeasureTable / drawPatientBlock: 过滤 + 注明条数
```

### 4.1 接口变更

| 位置 | 变更 |
|---|---|
| `include/SrReport.h` | `SrMeasureItem` 增加 `bool pending`；`writeSrFile` 增加 `int &outSkipped`（位于 `outSopUID` 前） |
| `core/SrReport.cpp` | 跳过待重算项；容器内写 `TEXT` 说明；Impression 条数扣除 |
| `core/MeasurementManager.*` | 新增 `static bool isPending(const MeasureRecord&)`，解析 `detailJson.error` |
| `MeasureJniHelper.cpp` | `srItemsFromRecords` 填 `pending` |
| `measure-native-lib.cpp` | `exportSr` 回执增加 `skipped` |
| `model/MeasureModels.kt` | `SrResult.skipped: Int = 0`（带默认值，旧调用点无需改） |
| `report/ReportGenerator.kt` | 测量表过滤失败行 + 注明条数；报告条目数按实际纳入统计 |
| `report/ReportExporter.kt` | 导出摘要追加「未纳入 N 条待重算」 |

### 4.2 失败判定的边界

- `detailJson` 为空：正常记录（历史数据兼容）；
- `error` 为空串：正常记录；
- JSON 畸形：按正常记录处理，不因解析失败误跳过；
- 同时存在数值与 `error`：仍判待重算（数值不可信）。

## 5. 验证

### 5.1 主机单测（新增组 17，6 条断言）

`src/host/test_main.cpp::group17PendingPolicy()` 覆盖：空串 / 正常详情 / 空 error / 非空 error /
数值+error / 畸形 JSON。

```
RESULT: PASSED 796 / FAILED 0 / FINDINGS 4
```

### 5.2 构建

```
./gradlew :cbctmeasure:assembleDebug   # 通过（C++ 签名 + Kotlin 编译）
```

### 5.3 真机验收步骤

1. 制造 3 条正常测量 + 2 条待重算（恢复归档后删除对应 ROI 掩膜，或加载未绑定体数据的归档）；
2. 导出 PDF：表格应只有 3 行，表后出现「未纳入 2 条…」，首页条目数不含这 2 条；
3. 导出 SR：`ReportJni.verifySr` 摘要中 `num` 只对应 3 条，另有 1 条 `TEXT` 说明；
4. 导出摘要行显示「（未纳入 2 条待重算）」；
5. UI 列表仍能看到 2 条「待重算」，重算后再次导出，上述提示消失。

## 6. 兼容性与回滚

- 历史归档 JSON 不含 `pending` 字段，读取时由 `detailJson.error` 实时派生，无需迁移；
- `SrResult.skipped` 有默认值，旧调用方与旧回执不受影响；
- 回滚只需还原上述 8 个文件，不涉及数据格式变更。
