# 第 10 轮：P-01 / P-09 / P-10 提交后（HEAD `909b97e`）的 cbctmeasure 全量真机回归

> 取证时间：2026-10-11 16:55 ~ 18:18（设备时钟）
> 设备：AGM3-W09HN，Android 10 / API 29，1200×1920，`ro.product.cpu.abi=arm64-v8a`，序列号 AWTYCP2C27400666
> 被测包：`com.example.dcmtkdemo` versionName 1.0，`lastUpdateTime=2026-10-11 16:55:30`，进程 pid 24322 全程未重启
> 代码基线：`909b97e`（P-01 / P-09 / P-10 + D-08 / D-10 / D-11 已按分类提交完成，本轮验证的是**提交后的 HEAD**，不是工作区未提交代码）
> 数据：`/storage/emulated/0/.../dentvoxel_0101`（128 帧 DICOM → 192×192×128 @ 0.600 mm，18.0 MB）
> 本文所有行号均指 `/tmp/dcmtk_r10/logcat_r10.txt`（定稿 88,344 行 / 18,502,268 B）；18:10 之后的动作在 `/tmp/dcmtk_r10/logcat_r10b.txt`
> 截图：`/tmp/dcmtk_verify/18_r10_*.png ~ 39_r10_*.png`（本轮 22 张，编号连续）

---

## 0. 结论摘要

| # | 场景 | 结论 | 关键证据 |
|---|---|---|---|
| A | 数据链路 / 序列解析 | **通过** | `:7702`→`:7738` `loadSeries: done in 218 ms`，`:7747` `bindVolume: 192 x 192 x 128` |
| B | AI-01 牙齿分割 + 逐牙自动测量 | **通过** | `:9237` `runSegment ok: inst=24 toothVox=9958 total=942.4ms` |
| C | P-01 AI-02 下颌管（权重外置→分割→中心线→采纳） | **通过，且与主机逐体素一致** | `:10467` / `:10468` / `:10511`；`canal_parity_r10.txt` `VERDICT: PASS` |
| D | AI-03 位点推荐 + D-11 复验 | **通过（D-11 修复仍有效）** | `:11961` 9 candidates；`:12273` `已存在为 id=73，拒绝重复放置` |
| E | P-10 风险批量评估 | **通过（但见 D-15）** | `:13006` `实例 18 个 × 路径 8 条 -> 成功 126 条` |
| F | P-09 crown-down（S-11 / S-12） | **两条分支均首次取到真机数值** | `:24801` `axisFromRef=0`；`:41379` `axisFromRef=1` |
| G | 测量工具链（测角 / 面积 / 体积 / HU 阈值 / 组合 / 骨密度 / 隔离显示） | **全部通过，主机逐位复算吻合** | `:56305` / `:57157` / `:62715` / `:74028` / `:18416` + Toast 截图 |
| H | D-08 神经管撤销取点复验 | **通过（但见 D-17）** | `:33336` / `:33564` `撤销第 2/第 1 个点 -> ok=true`，`:33790` `路径 184 无点可撤` |
| I | 归档 / PDF / DICOM SR | **通过（D-13 本轮首次拿到同轮改前改后对照）** | 17:20 与 18:14 两次导出对照，见 §4.1 |
| — | 稳定性 | **无崩溃、无 ANR、无 Native signal、LeakCanary 0 leak** | 见 §5.1 |

本轮新增缺陷 **D-15 / D-16 / D-17**（均未修，只定性与给修复口径）；复现既有缺陷 **D-13 / D-14 / D-12**。
取证污染 1 处（§6.1：12 条滑动误触记录 `#536~#547`），证据缺口 2 处（§6.2：PC-04 冷启动档、P-07 多期对比）。

---

## 1. 被测构型与取证方法

### 1.1 构型

APK 由本机 14:41 构建（`app/build/outputs/apk/debug/app-debug.apk`，177,852,514 B），16:55:30 安装到设备。设备侧权重走**外置通道**（决策 2 的遵守证据）：

```
:8609  16:59:39.828 模型 /data/user/0/.../files/ai_models/teeth_cnn.onnx（14477 字节），
                    运行时 so=.../base.apk!/lib/arm64-v8a/libonnxruntime.so，ORT 1.17.0 api v17
:10197 17:01:49.064 模型 /storage/emulated/0/Android/data/.../files/ai_models/canal_cnn.onnx（14477 字节）
:8267  16:59:16.079 下颌管（AI-02）：未装载。权重不进 APK（决策 2），外置路径 .../canal_cnn.onnx
```

`:8267` 是**未 push 权重时**的提示文案（16:59:16），`:10197` 是 push 之后装载成功（17:01:49）——同一条日志里保留了「外置通道缺失 → 补齐」的前后两态，这是决策 2 落地最直接的证据。

### 1.2 方法与铁律

按 `android-adb-ui-regression-loop` 执行：每一步坐标只取自**当次** `uiautomator dump` 的 `clickable="true"` 节点 bounds（用 `scripts/nodes.py`，滚动 / 弹窗 / 切 tab 后重新 dump），全程**只读观测 + 点击**，未 `pm clear`、未卸载重装、未 force-stop。产物用 `run-as com.example.dcmtkdemo` 拉回主机离线读。

### 1.3 设备/主机时钟差

本轮实测设备比主机慢 **70 s**（主机 18:10 时设备 18:08:58；第 8/9 轮记的是 71 s）。本文引用日志时间戳时**一律用设备时钟**，与截图文件名时间（主机 `screencap` 落盘时刻）对照时需 +70 s。

---

## 2. 逐项结果与真机取证

### 2.1 场景 A：数据链路与序列解析

```
:7700 16:58:26.764 CbctParseEngine: DICOM data dictionary injected: /data/user/0/.../files/dicom.dic
:7702 16:58:26.764 CbctNative: loadSeries: dataDict loaded=1
:7731 16:58:26.887 CbctNative: loadSeries: volume 192x192x128, spacing 0.6000/0.6000/0.6000 mm, 18.0 MB
:7738 16:58:26.982 CbctNative: loadSeries: done in 218 ms
:7747 16:58:27.001 CbctMeasure: bindVolume: 192 x 192 x 128, spacing 0.60/0.60/0.60
:7754 16:58:27.083 CbctVtk:      init: volume 192x192x128 spacing 0.600/0.600/0.600
```

128 文件 → 218 ms 上体，`CbctNative` / `CbctMeasure` / `CbctVtk` 三处尺寸与 spacing 逐字一致。截图 `18_r10_00_measure_page_entry.png`（进页）、`19_r10_01_dental0101_loaded.png`（上体后 VR）。

### 2.2 场景 B/C：AI-01 与 P-01 AI-02 全链路

AI-01（牙齿）：

```
:9194 17:00:47.590 grid: app 192x192x128@0.600 -> model 96x96x64 factor 2x2x2 red 96x96x64
:9237 17:00:48.532 runSegment ok: inst=24 toothVox=9958 thr=0.4900
                      prep=607.5ms infer=327.3ms post=7.5ms total=942.4ms alloc=21.9MB
:9239 17:00:48.534 runSegment -> ok=1 inst=24 total=942ms
```

AI-02（下颌管，P-01 新链路）：

```
:10442 17:02:06.163 grid: app 192x192x128@0.600 -> model 96x96x64 ...
:10467 17:02:07.135 runSegment ok: inst=15 toothVox=522 thr=0.6600
                       prep=633.9ms infer=334.7ms post=3.8ms total=972.5ms alloc=21.9MB
:10468 17:02:07.137 canal track: 6 条（散点阈值 12 体素，候选上限 6）
:10511 17:02:07.138 adoptCanalTracks: 掩膜体素 522 -> 中心线 6 条（新增 6，清除旧 6，手描保留 2）
:10793 17:02:38.065 第二次 AI-02：total=989.4ms（同 inst=15 / toothVox=522）
:10838 17:02:38.068 adoptCanalTracks: 掩膜体素 522 -> 中心线 6 条（新增 6，清除旧 6，手描保留 2）
```

`adoptCanalTracks` 的「清除旧 6」= 删掉了上一批自动管道（id 178~183），「手描保留 2」= 手描管道不受影响。这一行是 §4.2 D-15 的现场：**清除动作删了路径，但没有作废引用这些路径的风险行**。

第二次 AI-02 与第一次逐字段一致（522 体素 / 6 条 / 989.4 vs 972.5 ms），说明采纳流程幂等。截图 `20_r10_02_ai_teeth_24inst_942ms.png`。

#### 主机侧 parity 复算（P-01 的核心结论）

设备侧 dump 了 feat/prob/label/inst 四张图（`canal_device.parity.bin`，20,643,904 B，sha256[:12]=`961b7a577b45`），主机重跑同一条链：

```
[1] feat  max|diff|=2.980e-08  differing=799/3538944
[2] prob  max|diff|=4.172e-07  differing=18087/1179648   正类概率 max 主机 0.999983 / 真机 0.999983
[3] label mismatch=0（真机 522 / 主机 522 / 冻结夹具 522）
[4] inst  15 vs 15；尺寸序列一致 [93,70,32,30,18,15,12,11,11,11,9,9,8,8,8]
[5] 中心线 6 条；半径 [1.5139,1.6584,0.9575,1.3541,1.0651,0.9575]；点数 [18,13,18,8,6,8]
    vs metrics_canal.json [1.51,1.66,0.96,1.35,1.07,0.96] / [18,13,18,8,6,8]  一致
VERDICT: PASS - 下颌管通道的 feat/prob/label/inst/中心线与主机复算一致
```

feat/prob 的微小差异是 float32 归约顺序，**下游 label/inst/中心线全部 0 差异**，即最终进判级的几何量与主机完全一致。

### 2.3 场景 D：AI-03 位点推荐与 D-11 复验

```
:11961 17:03:56.446 recommend: 9 candidates (minGap=5.0, arch0=6 arch1=18)
:12273 17:04:20.818 placeRecommended: 候选「AI推荐 上颌18-6」已存在为 id=73，拒绝重复放置
```

第二次点同一候选被拒绝并给出 id，D-11（AI 位点重复采纳）修复在第 10 轮仍有效。截图 `21_r10_03_recommend_dialog_9cand.png`。

### 2.4 场景 E：P-10 第三磨牙 ↔ 下牙槽神经风险

```
:12738→:13006 17:05:01.731→.750 assessAllNerveRisks: 实例 18 个 × 路径 8 条 -> 成功 126 条（archKnown=1）
:12740        17:05:01.731 W assessNerveRisk: #1 × 神经 #184 未测量：神经管折线少于 2 点：请先描记或运行 AI-02 自动下颌管
```

`126 = 18 × 8 − 18`，减掉的 18 正是路径 184（0 点，见 §2.5）的 18 个实例——批量口径与单条 LOGW 完全自洽。126 条与最终归档里 `nervePathId ∈ 存活路径` 的 126 行逐条对应（§4.2 表）。

注意：`assessAllNerveRisks` 本身**不打印耗时**，19 ms 是用「首条明细 `:12738`（17:05:01.731）→ 汇总 `:13006`（.750）」的时间戳差估出来的，属**间接取证**。

另外这一批里出现了 18 条 `覆盖旧条目` 日志（`:12739` `#185（实例 1 × 神经 128）10.08mm`、`:12755` `#192`、`:12770` `#199`、`:12785` `#206`、`:12799` `#213`、`:12814` `#220` …，全文共 18 条），id 与 §4.3 D-16 里 `createdAt==0` 的 18 行**逐一对应**——这是该缺陷最直接的日志↔归档闭环。

### 2.5 场景 H：D-08 神经管撤销取点复验

```
:33336 17:24:38.605 undoPendingPoint: NERVE_TRACE 撤销第 2 个点 path=184 -> ok=true
:33564 17:24:42.227 undoPendingPoint: NERVE_TRACE 撤销第 1 个点 path=184 -> ok=true
:33790 17:24:45.801 undoPendingPoint: NERVE_TRACE 路径 184 无点可撤
```

原生删除通道打通（第 8 轮的修复），撤到空后正确停在「无点可撤」而不是崩或负索引。截图 `30_r10_21_d08_undo_done.png`。

**副作用**：撤空的 path=184 没有被回收，仍留在方案里（0 点），并进了 PDF（§4.4 D-17）。归档实测 `nervePaths` 8 条中 `184: 0 点`，其余 128:4、413:18、414:13、415:18、416:8、417:6、418:8。

### 2.6 场景 F：P-09 crown-down（S-11 / S-12）首次双分支真机取证

```
:24801 17:16:20.262 crown deviation #177: offset=43.65mm angle=47.80deg along=-39.58mm (axisFromRef=0)
:41379 17:31:16.634 crown deviation #127: offset=63.40mm angle=90.00deg along=3.14mm  (axisFromRef=1)
```

两条分支都在真机上取到了数值（第 8 轮只有 `axisFromRef=0`）：

- `axisFromRef=0`：冠方参考 = R-04 球面 ROI #527，只给冠中心，成角按「入口→冠中心」轴算。
- `axisFromRef=1`：冠方参考 = 标注 #1（2 点），按标注给出冠长轴。

UI 文案（从 `AccessibilityNodeInfoDumper` 抓到的 `tv_measure_summary` 原文，`:45087`）：

```
不安全：骨高度不足 2.1mm（安全值 >= 10.0mm）; 骨宽度不足 0.0mm（安全值 >= 6.0mm）;
S-11 冠轴水平偏差 63.4mm / S-12 成角偏差 90.0°（判级阈值待 PRD 定值，不参与 S-02）
```

「判级阈值待 PRD 定值」逐字遵守了决策点 4：**没有编造任何临床阈值**，S-11/S-12 也确实不参与 S-02。截图 `24_r10_14_density_sphere_527.png`、`27_r10_18_after_apply.png`、`31_r10_31_row127_axisfromref1.png`。

### 2.7 场景 G：测量工具链与 ROI 量化（含主机逐位复算）

坐标口径：世界 mm = 体素索引 × 0.6，单体素体积 0.6³ = 0.216 mm³。

| 项 | 设备日志 | 设备值 | 主机独立复算 | 结论 |
|---|---|---|---|---|
| 骨密度 R-04 球 | `:18413` `addRoi #527 type=3 r=5.0mm` / `:18415` `coverage=2440.0 vol=0.527cm3 mean=110.2HU` / `:18416` `addMeasure #528 type=7 value=110.1928 HU ok=1` | 2440 体素 / 0.527 cm³ | 2440×0.216 = **527.0 mm³** | 一致 |
| 测角 M-02 | `:56305` `addMeasure #529 type=1 value=4.9549 deg ok=1` | 4.9549° | 余弦定理于 B（ab=73.09664835, bc=135.480478299, ac=62.9742804643）= **4.9549451733°** | 一致（1e-9 量级） |
| 截面面积 R-03 | `:57155` `addRoi #530 type=2 截面 4 点` / `:57157` `addMeasure #531 type=4 value=24.9480 cm2` | 24.948 cm² | 4 点矩形 54.0×46.2 mm = 2494.8 mm² = **24.948 cm²** | 一致 |
| 裁剪盒体积 R-02 | `:62702` `addRoi #533 盒` / `:62714` `scanned=62100 coverage=53901.0 vol=11.643cm3 mean=184.9HU in 3 ms` / `:62715` `addMeasure #534 type=3 value=11.6426 cm3` | 11.6426 cm³ | 53901×0.216 = 11642.6 mm³ = **11.6426 cm³** | 一致 |
| HU 阈值 ROI R-01 | `:60733` `addRoi #532 type=0 name=HU 200~3000` | — | — | 建 ROI 成功 |
| **组合 ROI R-05（交集）** | `:67391` `addRoi #535 type=4 name=组合 530∩532` / `:74028` `ROI #535 组合 530∩532 analyze: scanned=7268 coverage=1863.0 vol=0.402cm3 mean=828.7HU in 4 ms` | 1863 体素 / 0.402 cm³ / 828.7 HU | 1863×0.216 = 402.4 mm³ = **0.402 cm³** | 一致 |

**关于「组合 ROI 显示 `无 0`」的排查（一度误判为缺陷）**：结果列表里 #535 的参数列显示 `(截面 4 点多边形 交 HU 200~3000 HU) 无 0`。读代码定性为**文案占位而非 0 覆盖**：

- `CbctMeasureFragment.kt:1039` 组合行文案 = `"(${childA} ${label(opAB)} ${childB}) ${label(opAC)} ${childC}"`；
- `MeasureModels.kt:205-217` `CombineOp.label()` 对 `NONE=0` 返回「无」，`childC` 未设置时为 `0`。

即「无 0」= 第三子 ROI 未参与（`opAC=NONE`, `childC=0`）。再用点行触发 `statRoi` 的 `analyze` 日志定量否掉了「覆盖被算成 0」的假设：`coverage=1863.0`（`:74028`）。PDF 的 ROI 章节同样写作 `组合 530∩532 | 子 ROI 530/532/0`，与代码口径一致。**建议后续把未参与的一侧整段省略**（文案优化，非缺陷）。截图 `34_r10_34_angle_4p95.png`。

#### 隔离显示（VR 分段 HU 区间）

`toggleIsolate()`（`CbctMeasureFragment.kt:842-864`）**全程不打日志**，因此用 Toast 截图 + 逐像素差取证：

- 打开：Toast 原文「**隔离显示 200 ~ 3000 HU**」（`/tmp/dcmtk_r10/toast_on_belt.png` 逐字可读），同时可见 HU 低=200 / HU 高=3000 滑条位置；
- 关闭：Toast 原文「**已恢复整体显示**」（`toast_off_belt.png`）；
- 渲染确实变了：`toast_isolate_on.png` vs `toast_isolate_off.png`，视口区（y 200:1400）变化像素 **7.190%**，mean|Δ|=9.615，max=765；Toast 带变化 2.289%（文字不同）。
- 渲染器状态回归：`:61233` 17:45:51 `applyRenderMode: mode=0 volCnt=1`（VR）→ `:67890` 17:50:16 `mode=1 volCnt=0`（MPR）→ `:79893` 17:59:50 `mode=0 volCnt=1`（回 VR）。
- 截图 `35_r10_35_vr_before_isolate.png` / `36_r10_36_vr_isolated.png`（全屏差 4.505%）/ `38_r10_toast_isolate_on.png` / `39_r10_toast_isolate_off.png` / `37_r10_38_isolate_restored.png`。

**证据强度说明**：隔离显示只有视觉证据（Toast + 像素差），**没有**日志级证据（`resetSegmentHuRange` / `setSegmentHuRange` 无埋点）。归入 §6.2 薄弱项。

---

## 3. 性能取证 PC-01 ~ PC-05

| 指标 | 本轮实测 | 第 8 轮 | 判定 |
|---|---|---|---|
| PC-01 掩膜 analyze 单条 | `:9727` `scanned=1121796 coverage=39216.0 ... in 123 ms`；`:9736` 同 ROI `in 115 ms` | 118 / 121 ms | **未达标（预算 100 ms），根因仍是 D-12** |
| PC-02 序列解析 | `:7738` 218 ms（128 文件 / 18.0 MB） | 214 ms | 达标 |
| PC-03 证据截图 | `:26513` 17:19:17 `captureEvidence 1160x600 frame=133.0 overlay=10.0 total=143.0ms`；`logcat_r10b.txt:5711` 18:14:37 `frame=180.0 overlay=23.0 total=203.0ms` | 141 ms | 双样本 143 / 203 ms，**预算内但第二样本偏高**（108 项叠加态） |
| PC-04 内存 | `meminfo_r10_end.txt`（pid 24322，108 项全量态）TOTAL Pss **399,261 KB**；Native Heap 246,928（Heap Size 517,120 / Alloc 474,377）、Java Heap 15,972、Code 42,716、Graphics 76,816（GL mtrack 63,968 + EGL 12,848）、TOTAL SWAP PSS 212 | 325,885 KB | **不可直接对照**：本轮 108 条结果项 + 234 风险行 + 36 ROI，构型不同；只记绝对值 |
| PC-05 AI 推理 | AI-01 `:9237` 942.4 ms；AI-02 `:10467` 972.5 ms / `:10793` 989.4 ms；模型 14,477 B，ORT 1.17.0 | 941 ms | 达标（预算内，且三次样本稳定） |

导出耗时：`:27162` 17:20:02 `exportAll cost=1685ms`；`logcat_r10b.txt:6179` 18:14:48 `cost=1671ms`（条目 82 → 100 而耗时几乎不变）。

PC-01 的 123 ms 里，`scanned=1121796` 对 `coverage=39216` 的掩膜是 **28.6 倍**的无效遍历——掩膜包围盒被拉成整副体积（D-12，第 7 轮已记，本轮仍在）。

---

## 4. 本轮缺陷清单

### 4.1 D-13（既有，**本轮首次拿到同轮改前/改后对照**）SR 把「待重算」写成 `NUM 0.0`

同一份记录 #528，在删除其 ROI 前后各导出一次：

| 时刻 | PDF 行 | SR 内容 |
|---|---|---|
| 17:20（`out_r10/`，条目数 82） | `528 骨密度 骨密度 110 HU 527 -` | `NUM=73`，零值 1 个：`Bone width (BONEW) = 0.0 mm`（**真实测量**），TEXT 84 条中「待重算」0 次 |
| 18:14（`out_r10b/`，条目数 100） | `528 骨密度 骨密度 待重算 - 未选择 ROI` | `NUM=80`，零值 2 个：`Density (DCM 112118) = 0.0 HU` ← **#528 的失败态被写成真实数值**、`Bone width = 0.0 mm`；TEXT 92 条中「待重算」**0 次** |

即：UI（`CbctMeasureFragment.kt:918`）、PDF（`ReportGenerator.kt:161`）、hint（`MeasureToolController.kt:760`）三处都按 `isFailed()` 显示「待重算」，SR 侧**没有这个判据**，直接落 `0.0 HU`。下游读 SR 的系统会把「失败」当「实测 0 HU 骨密度」。

根因（已定位，本轮未改）：
- `cbctmeasure/src/main/cpp/MeasureJniHelper.cpp:323-338` `srItemsFromRecords()` 逐条 `item.value = r.value;`，不看 `detail.error`；
- `cbctmeasure/src/main/cpp/core/SrReport.cpp:620-633` `w.addNum(concept, it.value, unitCodeFor(it.unit), name|note)` 无条件写 NUM。

**修复口径（待用户定夺，见 §7）**：失败行要么不进 NUM（改成 TEXT 项写「待重算」），要么带 `ConceptNameCode` 的判定标志 + `note` 写失败原因；不建议写哨兵值（DICOM SR 无「不可用」NUM 约定，常见做法是 `TEXT` 或 `CODE` 项 + `NumericValueQualifier` (0040,4020)，本项目 SR 写入器目前不支持该属性）。

### 4.2 D-15（**本轮新增**，未修）`clearCanalTracks()` 删除管道时不作废关联风险行 → 归档里 46% 是悬空引用

最终态归档 `plan_r10_final_state.json`（18:18 `run-as` 拉取）：

```
nerveRisks 总数            234
nervePaths 存活 id         128, 184, 413, 414, 415, 416, 417, 418
悬空（nervePathId 不在存活集） 108 行 = 46.2%
  按路径分布 Counter({178:18, 179:18, 180:18, 181:18, 182:18, 183:18})
  涉及实例 18 个（全部 18 个实例 × 6 条已删路径）
  measured 标志 Counter({True: 108})   ← 全部仍是「已测量」，带完整 minDistMm 数值
存活 126 行 = 7 条路径 × 18 实例（184 因 0 点未进，与 :13006 的 126 完全对齐）
```

178~183 正是 `:10511` `adoptCanalTracks: ... 清除旧 6` 删掉的那 6 条自动管道。

根因：`MeasurementManager.cpp:964-976`

```cpp
int MeasurementManager::clearCanalTracks() {
    ... nerves_.erase(...) ...
    if (removed > 0) recomputePlan();   // 路径几何变了，S-05 必须重算
    return removed;
}
```

`recomputePlan()` 覆盖 S-01~S-12，`risks_`（P-10）刻意**不**在 `recomputePlan()` 里重算（注释说明是为了不把 PC-01 预算花在没人看的东西上）。这个设计本身没问题，**缺的是删除侧的收尾**：同一个文件里 `removeNervePath()`（`MeasurementManager.cpp:891-909`）**有**连带作废逻辑并打日志，`clearCanalTracks()`（`:964-976`）**没有**：

```cpp
// MeasurementManager.cpp:895-904  removeNervePath()
// P-10：引用这条路径的风险行随之作废。留着会得到"神经管 #7 的风险"
// 而 #7 已不存在 —— 归档里的行无法复核，比少一行更糟。
const size_t before = risks_.size();
for (size_t q = risks_.size(); q-- > 0;) {
    if (risks_[q].nervePathId == id) risks_.erase(risks_.begin() + (long) q);
}
if (risks_.size() != before)
    LOGD("removeNervePath: #%d 已删除，连带作废 %zu 条 P-10 风险条目", id, before - risks_.size());

// MeasurementManager.cpp:964-976  clearCanalTracks()
int MeasurementManager::clearCanalTracks() {
    ... nerves_.erase(...) ...
    if (removed > 0) recomputePlan();   // 只重算方案，risks_ 一行未动
    return removed;
}
```

后果：这 108 行仍会被风险表 / 归档 / 任何读 `nerveRisks` 的下游当成有效风险数据展示，且 `measured=True` 让 UI 无从过滤。

**修复口径**（与 `removeNervePath()` 对齐，二选一，倾向前者）：
1. `clearCanalTracks()` 在 `erase` 之后按被删 id 集合过滤 `risks_`（`instanceId × nervePathId` 命中即删），再 `recomputePlan()`；
2. 或把这些行置 `measured=false` + `error="关联神经管已删除"`，保留可追溯性——但这会让归档继续膨胀，且要 UI 三处同步判据。

### 4.3 D-16（**本轮新增**，未修）`assessNerveRisk()` 覆盖分支丢掉 `createdAt`

同一份归档里 18 行 `createdAt == 0`：

```
id 185, 192, 199, 206, 213, 220, 227, 234, 241, 248, 255, 262, 269, 276, 283, 290, 297, 304
   （步长 7，共 18 个）
nervePathId 集合 {128}          ← 全部是手描路径 128
instanceId 1..5,8,9,11..16,19..22,24（18 个实例各一条）
measured 全为 True，minDistMm 有效（如 inst=9 → 44.70 mm；inst=5 → 9.24e-14 mm）
```

根因：`MeasurementManager.cpp:1023-1031`

```cpp
for (size_t i = 0; i < risks_.size(); ++i) {
    if (risks_[i].instanceId == instanceId && risks_[i].nervePathId == nervePathId) {
        out.id = risks_[i].id;      // 只保住了 id
        risks_[i] = out;            // createdAt 没从 risks_[i] 搬过来 → 0
        ...
```

新建分支是 `out.id = ++nextId_; out.createdAt = epochMs();`，覆盖分支漏了第二行。

为什么只有 path 128 命中：AI-02 采纳发生在 17:02，先 `clearCanalTracks()` 删掉旧自动管道（178~183），再 `addNervePath` 生成 413~418。17:05 的批量评估里，413~418 是**首次**出现（走新建分支，`createdAt` 正常）；只有手描路径 128 的风险行在更早的评估轮里已存在，于是走覆盖分支 → 18 行 `createdAt=0`。步长 7 = 每个实例的 7 条存活路径里 128 排最后。

**修复口径**：覆盖分支加一行 `out.createdAt = risks_[i].createdAt;`（保留首次评估时间），或明确按「重新评估即新条目」语义写 `out.createdAt = epochMs()`——但那样 id 复用 + 时间刷新会让归档里的历史顺序无法还原，建议保留原 `createdAt`。

### 4.4 D-17（**本轮新增**，低危/口径类）撤空的神经管路径不回收，0 点路径照样进报告

`:33790` 之后 path=184 剩 0 点，最终归档 `nervePaths` 仍含 184，18:14 的 PDF 第四节原文：

```
神经管 神经管 1：4 点，半径 1.5 mm
神经管 神经管 8：0 点，半径 1.5 mm      ← 空路径被当作一条正常神经管导出
```

同时它让 `assessNerveRisk` 每次批量评估都产生 18 条 `LOGW ... 神经管折线少于 2 点`（`:12740`），是噪音也是真实缺口。

**修复口径**：`undoPendingPoint` 撤到 0 点时提示「路径已空，是否删除」或直接回收该路径；至少导出侧要跳过 `points.size() < 2` 的路径。本轮未改代码。

### 4.5 D-14（第 9 轮记，本轮**双分支复现 + 归档悬空取证**）

设备侧日志（删除被引用对象后的重算）：

```
:51793 17:36:47.491 W resolveCrownReference: 植体 #177 的冠方参考 ROI #527 不存在或非球面类型 -1
:54272 17:39:46.750 W resolveCrownReference: 植体 #127 的冠方参考标注 #1 不可用（无标注或无点）
```

三份归档快照对比（`crownRefKind/crownRefId`）：

| 快照 | #73 | #127 | #177 |
|---|---|---|---|
| `plan_after_r10.json`（17:20 导出后） | 0 / 0 | 0 / 0 | **1 / 527** |
| `plan_r10_final.json`（17:39） | 0 / 0 | **2 / 1** | **1 / 527** |
| `plan_r10_final_state.json`（18:18 最终态） | 0 / 0 | **2 / 1**（标注 #1 已删） | **1 / 527**（ROI #527 已删） |

即：**引用对象早已删除，归档里仍写「参考 ROI #527 / 参考标注 #1」**，而 UI 与 PDF 同一时刻显示的是（`MeasureModels.kt:353` `crownText()`）：

```
型号：GEN-5.8-15 · S-11/S-12 未设冠方参考
型号：自由参数（未从型号库选取） · S-11/S-12 未设冠方参考
```

「未设冠方参考」与归档里的 `crownRefKind=1/2` 互相矛盾：读归档做二次分析的系统会以为参考还在（且指向一个不存在的 id），读报告的临床人员会以为从没设过。截图 `32_r10_32_d14_row_stale_after_roi_delete.png`、`33_r10_33_d14_anno_stale.png`。

**修复口径**：`resolveCrownReference` 失败时把 `crownRefKind/crownRefId` 一并清零（与 `removeRoi()` 对 `childA/B/C` 的处理一致，见 `MeasurementManager.cpp:545-565`），文案再区分「未设置」与「所指对象已删除」。

### 4.6 D-12（第 7 轮记，本轮仍在）巨型掩膜包围盒顶穿 PC-01

见 §3 PC-01：`scanned=1121796` vs `coverage=39216`（28.6×），123 / 115 ms。

### 4.7 状态复核：D-08 / D-10 / D-11 修复均仍有效

D-08 → §2.5；D-11 → §2.3；D-10（S-06 负间距 + 未测量哨兵分离）→ 本轮 PDF 里 `神经间距 80.6`、`骨宽 0.0`（真实 0，非哨兵）与 `种植体表面重叠 -5.3mm` 三行同时正确出现，未再看到把哨兵值当测量的现象。

---

## 5. 稳定性与泄漏

### 5.1 崩溃 / ANR / 泄漏扫描（`logcat_r10.txt` 全量 88,344 行 + `logcat_r10b.txt`）

```
FATAL EXCEPTION        0
ANR in                 0
beginning of crash     0
SIGSEGV / SIGABRT      0
LeakCanary            40 行日志，0 条 leak 报告
ROM MemLeak 噪声        对 pid 24322 命中 0（唯一 "has died" 属 com.hihonor.systemappsupdater pid 27174，与本应用无关）
```

进程 pid 24322 从 16:55 到 18:18 全程存活，未发生进程回收（因此本轮所有「第二次操作」的对比都在同一进程内，排除了冷启动干扰）。

### 5.2 数据规模

最终态：`records 61`、`rois 36`、`implants 3`、`nervePaths 8`、`nerveRisks 234`。18:14 的 PDF「本次报告条目数 100」= 61 记录 + 36 ROI + 3 植体，与最终态归档逐位对齐（口径确认，非缺陷）；17:20 那份 PDF 是 82，同一公式在更早状态下的结果，但当时**未单独拉取 measure 归档快照**，故 82 的分项未核对。

---

## 6. 取证污染与证据缺口（不粉饰）

### 6.1 污染：12 条记录由滑动误触发产生

18:03:26~18:03:56 为了把「保存归档 / 导出报告」按钮滚进视口而做的 swipe，当时工具仍停在**体积**，被逐点解析成了拾取 + 建盒 + 测量。日志证据（`logcat_r10.txt`）：

```
:85509 18:03:56.365 pick disp=(580.0,-533.0) mode=0 plane=0/0 win=- -> hit=false ray misses volume cost=2.0ms
:85515 18:03:56.366 addRoi 盒 cost=1.0ms
:85526 18:03:56.369 addMeasure ROI 体积 cost=3.0ms
```

受影响 id：`#536~#547`（其中测量记录为 537 / 539 / 541 / 543 / 545 / 547，值 8.742384 / 9.635328 / 8.999424 / 16.861824 / 7.238592 / 8.742384 cm³）。发现后立刻把工具切到「浏览」（`ui_browse_on.xml`）止住。

处理方式：这些 id 已在 §5.2 计数内，**报告中所有算法一致性复算都不使用它们**（只用 #527~#535 的受控样本）。另外，18:14 的 `exportAll` 内部会**顺带重存归档**（写盘），所以最终态归档含这批污染数据——这一点必须披露：本轮之后设备上的归档不是「干净态」。原本决定不再点「保存归档」以免固化垃圾，但导出流程自身会写，无法回避。

**教训（值得沉淀）**：驱动滚动前先确认当前工具是「浏览」，否则 swipe 会被当成取点。

### 6.2 证据薄弱 / 未取证项

| 项 | 状态 | 原因 |
|---|---|---|
| PC-04 冷启动 / 解析后两档内存 | **未取证** | 本轮约束「只读观测 + 点击，不 force-stop / 不重装数据」，进程 16:55 起未重启，只有全量一档 399,261 KB |
| 隔离显示 | 只有视觉证据（Toast + 7.190% 像素差），**无日志埋点** | `resetSegmentHuRange` / `setSegmentHuRange` 未打日志 |
| `assessAllNerveRisks` 耗时 19 ms | **间接**（首末日志时间戳差） | 函数本身不打印耗时 |
| P-07 多期对比 | **未测** | 功能尚未实现（task #52 仍 pending） |
| 临床判级阈值 | **未编造** | 决策点 4；S-11/S-12 仍标「判级阈值待 PRD 定值」 |
| AI 权重进 APK | **未发生** | 决策 2；`:8267`/`:8609`/`:10197` 证明只走外置路径 |

---

## 7. 建议的下一步（按风险/收益排序）

1. **D-15**（数据正确性最高优先）：`clearCanalTracks()` 连带过滤 `risks_`。108/234 悬空且 `measured=True`，是会被下游直接消费的错误风险数据。
2. **D-13**：需要用户定夺 SR 口径（不进 NUM / 改 TEXT 项 / 引入 `NumericValueQualifier`），三种都能修，语义不同，不宜由我选。
3. **D-14**：删除引用对象时清零 `crownRefKind/crownRefId`，并区分「未设置」与「已失效」两种文案。
4. **D-16**：一行修复（覆盖分支保留 `createdAt`），可与 D-15 同批提交。
5. **D-17**：0 点路径不导出 / 撤空即提示删除。
6. **D-12**：掩膜包围盒收紧，把 PC-01 拉回 100 ms 预算内（这是唯一还没解决的性能项）。
7. 补 PC-04 的冷启动/解析后内存两档——需要用户放开「不重启进程」的约束才能做。
