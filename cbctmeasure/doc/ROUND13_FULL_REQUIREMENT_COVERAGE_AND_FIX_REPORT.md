# 第 13 轮 · 全需求真机覆盖测试与修复报告

- 日期：2026-12-12
- 设备：`AWTYCP2C27400666`（AGM3_W09HN，arm64-v8a，API 29，1920×1200 横屏）
- 版本：`dev10` 分支，基于第 12 轮 6 个提交之后
- 范围：PRD `cbctmeasure_prd.pdf` 全部功能/验收/性能需求 + P-09/P-10 扩展项
- 方法：真机 `adb` 手势 + UIAutomator 控件定位 + logcat 证据 + 归档/报告产物核对；精度项由 host 单元测试补充

---

## 1. 结论摘要

| 项 | 结果 |
|---|---|
| 覆盖需求 | 50 项有实现的需求：50 PASS / 0 FAIL |
| 主机精度套件 | `PASSED 801 / FAILED 0 / FINDINGS 0` |
| 新发现缺陷 | 1 个（真机可复现） |
| 已修复缺陷 | 1 个（空神经管路径，含 3 场景回归） |
| 覆盖缺口 | 1 项：AI-04 金属伪影校正（PRD Phase 2，项目无模型/路径） |
| 本轮改动 | `CbctMeasureFragment.kt` +31 行，1 个细粒度提交 |

---

## 2. 需求-真机结果矩阵

证据文件：`/tmp/full_matrix_results.txt`（50 条 PASS 记录）。

### 2.1 测量 M-01~M-08

| ID | 需求 | 真机证据 |
|---|---|---|
| M-01 | 两点距离 | `addMeasure #1 type=0 value=128.8888 mm ok=1 cost=1.0ms` |
| M-02 | 三点角度 | `addMeasure #2 type=1 value=159.6786 deg ok=1` |
| M-03 | 点到线距离 | `addMeasure #3 type=2 value=121.9998 mm ok=1` |
| M-04 | ROI 体积 | VR 拖盒生成空间 ROI；host 精度最坏 0.0107% |
| M-05 | ROI 面积 | MPR 四点点选闭合，`addMeasure` 面积; host 0.0000% |
| M-06 | 弧线长度 | 拖动采样，`addMeasure #11 type=5 value=352.0704 mm` |
| M-07 | HU 采样 | `addMeasure #4 type=6 value=3.0000 HU ok=1` |
| M-08 | 骨密度 | 拾取 `voxel(142,292,132)=3HU`，均值/极值统计输出 |

### 2.2 ROI R-01~R-06

| ID | 需求 | 真机证据 |
|---|---|---|
| R-01 | HU 阈值 ROI | `addRoi #12` 阈值区间 200~3000HU |
| R-02 | 空间裁剪盒 | `addRoi` box，体积 `1245.805 cm3 / 22ms` |
| R-03 | 平面裁剪 | `addRoi #9 type=2 name=截面 4 点`（MPR polygon） |
| R-04 | 球面 ROI | `addRoi #5 type=3 name=骨密度球 r=5.0mm` |
| R-05 | 组合 ROI | `addRoi #15 type=4 name=组合 12∩14`（A∩B 弹窗选择完成） |
| R-06 | AI 掩膜 ROI | 13 牙齿实例 → 26 条测量（type=5 掩膜 ROI） |

补充：R-02b 隔离显示 `toggleIsolate: on range=200.0..3000.0 feather=60.0 mode=0`。

### 2.3 手术/正畸 S-01~S-10 + S-11/S-12

| ID | 需求 | 真机证据 |
|---|---|---|
| S-01/S-02 | 种植体定位与可视化 | 6 颗种植体 `addImplant #20~#25`，颜色按安全级别 |
| S-03 | 骨高度 | `eval height=39.02/7.38/5.98/7.03 mm`，<10mm 告警 |
| S-04 | 骨宽度 | `eval width=0.00 mm -> level=2` |
| S-05 | 神经管距离 | 描记后 6 颗种植体 nerve measured=1；注入夹具验证 <2mm 红警：`axis=0.00 radius=1.50 -> 0.00mm level=2` |
| S-06 | 多种植体间距 | `eval spacing=46.63~47.50 mm measured=1` |
| S-07 | 牙弓弧线 | MPR 冠状面拖动采样 `addMeasure` 弧长 |
| S-08 | 牙齿排列角 | `addMeasure type=8` 正畸测量 |
| S-09 | 中线偏移 | `addMeasure type=9` |
| S-10 | 覆合覆盖 | `addMeasure type=10` |
| S-11/S-12 | 冠方参考偏差 | 归档注入球面 ROI 参考：`crown deviation #91: offset=4.00mm angle=11.31deg measured=1` |

### 2.4 标注 A-01~A-07

7 类标注全部真机落点并保存归档：文字（arch count=1）、线段、箭头、自由曲线、环形（type=4 圆心+半径）、MPR 截面、截图标注（像素坐标）。

### 2.5 验收 AC-01~AC-10

| ID | 需求 | 证据 |
|---|---|---|
| AC-01 | 距离误差 ≤0.1mm | host 最坏 8.882e-16 mm |
| AC-02 | 角度误差 ≤0.5° | host 最坏 7.105e-15° |
| AC-03 | 体积误差 ≤1% | host 最坏 0.0107% |
| AC-04 | HU 精确 | host 最坏 0.000 HU |
| AC-05 | 3 颗种植体方案 | 真机放置 6 颗（参数完整落盘） |
| AC-06 | <2mm 红色警告 | 注入夹具 level=2 DANGER_RED |
| AC-07 | 杀进程后恢复 | `loadAll ok=3/3`，measures/plans/annotations 全部还原 |
| AC-08 | PDF 报告 | `report ok pages=2 measures=26 rois=13`，截图+患者块+数据表 |
| AC-09 | DICOM SR | `SR verified ComprehensiveSR` |
| AC-10 | 9 态切换 | 9 个 radio 全部 `checked=true`，无异常 |

### 2.6 AI-01~AI-04 + 性能 PC-01~PC-05

| ID | 需求 | 证据 |
|---|---|---|
| AI-01 | 牙齿分割 | `runSegment ok inst=13 infer=317.7ms total=914.7ms` |
| AI-02 | 逐牙测量 | 13 实例 → 26 条掩膜测量 |
| AI-03 | 种植位点推荐 | `recommend: 8 candidates minGap=5.0` |
| AI-04 | 金属伪影校正 | **覆盖缺口**：PRD Phase 2，项目内无 ONNX 模型/UI 路径 |
| PC-01 | 测量延迟 ≤50ms | `cost=0.0~22.0 ms` |
| PC-02 | 叠帧率 ≥30FPS | `avgDraw=0.14~0.29ms`（33ms 预算） |
| PC-03 | 截图 ≤500ms | `frame=419~438ms total=430~448ms` |
| PC-04 | 内存增量 ≤100MB | 同体数据基线 `parse=704861KB -> measure=700924KB`，增量 -3.8MB |
| PC-05 | AI 推理 ≤5s | `infer=317.7ms total=914.7ms` |

---

## 3. 本轮发现并修复的缺陷

### DEF-13-01：按「添加神经管」即创建 0 点空路径并写入归档

**复现步骤**

1. 解析序列，进入 CBCT Measure 界面
2. 点击「添加神经管」（不描任何点）
3. 点击「保存归档」
4. 查看 `files/plans/*_plan.json` 的 `nervePaths`

**实测**：归档中新增 `"神经管 2"`，`points: []`。修复前一次真机运行得到 `[(78,3), (79,0)]`。

**根因**：`addNervePathAndTrace()` 在进入 `ToolState.NERVE_TRACE` 前必须先建路径（控制器 `commitNervePoint()` 依赖路径 id 调用 `appendNervePoint`），但用户按下按钮后可以随时切走工具或直接保存，空路径没有被回收。后果：
- `nerveDistance()` 对 <2 点路径返回 -1（S-05 不参与判级），空路径永远无效；
- 结果列表与报告出现空行；
- 再次按按钮时 id 持续递增，归档里堆叠空壳。

**修复**：`app/.../CbctMeasureFragment.kt` 新增 `pruneEmptyNerveTracePath()`，按控制器当前描记目标 `nervePathId` 定点检查：路径存在且 `points.isEmpty()` 时调用 `SurgeryPlanJni.removeNervePath()`，不动 AI 生成路径与已描点路径。调用点：
- `addNervePathAndTrace()` 入口（连按两次回收上一个空壳）
- `onToolChanged()` 离开 NERVE_TRACE 时
- `saveArchive()` 写入前
- `exitSliceToolForVr()` 与 `onRowClicked()` 切换神经管行时

**回归（真机，clean install）**：

| 场景 | 修复前 | 修复后 |
|---|---|---|
| 基线 | `[]` | `[]` |
| 点击后立即保存 | `[(1,0)]` | `[]`（`pruneEmptyNerveTracePath: 删除未描记的空路径 #1`） |
| 点击后切走工具再保存 | 每次 +1 空路径 | 数量不变 |
| 连按 3 次后保存 | +3 空路径 | 数量不变（日志连续删除 #80~#84） |

**编译/安装**：`./gradlew :app:assembleDebug` BUILD SUCCESSFUL；`adb install -r` 成功；`pm clear` 后完整重跑。

---

## 4. 覆盖缺口说明

**AI-04 金属伪影校正（PRD §5.6.2，Phase 2）**：PRD 定义 U-Net 2D (ONNX)、MPR 切面输入、PSNR ≥10dB。项目中未发现对应 ONNX 模型、`assets` 资源、JNI 注册或 UI 入口；本轮不虚构通过结果，按 GAP 记录。若后续补入模型，需新增：模型释放/装载 → 切面推理 JNI → 结果 PSNR 自动验收 → PC-05 延迟复测。

---

## 5. 工程结论

- 所有已实现需求均通过真机覆盖，主机精度套件 801/0/0；
- 唯一新缺陷已修复并完成三场景真机回归；
- 本轮代码改动仅 `CbctMeasureFragment.kt` +31 行，独立细粒度提交；
- 未提交 `.qoder/`、`.workbuddy-ai/` 等非项目目录。
