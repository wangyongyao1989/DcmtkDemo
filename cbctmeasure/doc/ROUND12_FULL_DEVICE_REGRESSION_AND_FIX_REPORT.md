# 第 12 轮：cbctmeasure / cbctdeal 全量回归与缺陷修复报告

日期：2026-12-12
分支：`dev10`
设备：`AWTYCP2C27400666`（AGM3_W09HN，arm64-v8a，Android 10，1920×1200 横屏，320dpi）
包：`com.example.dcmtkdemo`

---

## 1. 本轮结论摘要

| 项目 | 修前 | 修后 |
|---|---|---|
| 主机侧单元断言（含 PRD §6 精度） | PASSED 796 / FAILED 0 / FINDINGS 4 | **PASSED 801 / FAILED 0 / FINDINGS 0** |
| AC-03 球 ROI 体积最坏相对误差 | **1.7625%**（r=3mm；r=2mm 达 5.4242%） | **0.0107%**（全档位 ≤0.13%） |
| 截图取证耗时（PC-03 ≤500ms） | **646.0ms（不达标）** | **211.0ms（达标）** |
| 11 颗种植体场景的 3D 叠加层 | 红字叠成一片，渲染区被完全遮挡 | 短标签 + 上限 12 + 冲突即丢弃，骨面清晰可见 |
| 归档 JSON 数值往返 | 最坏相对偏差 7.362e-13（FINDING） | 精确往返，FINDING 清零 |

本轮共定位并修复 **5 类缺陷**（3 类 C++ 逻辑/精度、1 类渲染策略、1 类性能），新增 5 条回归断言，全部通过。

---

## 2. 需求覆盖与验证方式

PRD（`cbctmeasure_prd.pdf`）的三个验收层次本轮都有覆盖：

1. **主机侧几何/精度/持久化/协议层**：`cbctmeasure/src/host/build_and_run.sh`，17 个测试组、801 条断言，覆盖
   AC-01/02/03/04、M-01~M-08、R-01~R-06、S-02~S-12、A-01~A-07、D-10/D-13、P-01/P-09/P-10。
2. **真机功能层**：加载 `neck_ct`（512×512×265，spacing 0.7031/0.7031/2.5 mm，265MB），
   覆盖解析、VR/MPR 切换、Axial/Coronal 平面拾取、距离测量、9 态工具切换、归档保存/恢复、
   PDF+SR 导出与截图取证。
3. **真机视觉层**：注入 11 颗带 6 条告警的种植体归档，直接观察叠加层可用性（AC-10）。

---

## 3. 缺陷清单与修复

### BUG-1（严重，PRD AC-03 不达标）：球 ROI 体积量化误差随半径缩小放大

**现象（修前实测）**

| 球半径 @0.4mm 体素 | 实测 mm³ | 解析 mm³ | 相对误差 |
|---|---|---|---|
| r=8mm | 2144.43 | 2144.66 | 0.0107% |
| r=6mm | 916.99 | 904.78 | **1.3499%** |
| r=3mm | 111.10 | 113.10 | **1.7625%** |
| r=2mm | 35.33 | 33.51 | **5.4242%** |

PRD §6 要求体积误差 ≤1%。旧代码把球 ROI 的体素覆盖权重压到 2×2×2 角点采样，权重只能是 1/8 的整数倍；
跨球面的体素数占总量比例约为 `3h/r`，所以 `r/voxel` 越小误差越大。旧版测试把这三条用例降级为 `FINDING`
输出，等于把不达标项从失败计数里摘出去。

**根因**：`RoiExtractor.cpp` 的 `roiWeight()` 中 `ROI_BOX / ROI_PLANE / ROI_SPHERE` 共用一个 8 角点命中分支。
球是光滑曲面，8 个二值角点无法表达亚体素体积分数。

**修复**（`cbctmeasure/src/main/cpp/core/RoiExtractor.cpp`）：
- 拆出独立的 `sphereWeight()`；
- **快速通道（精确、零误差）**：8 个角点到球心距离全部 ≤r ⇒ 权重 1（球是凸集，整块立方体必在球内）；全部 ≥r ⇒ 权重 0；
- **边界通道**：只有跨球面的体素才做 4×4×4 中点超采样（量化步长由 1/8 降到 1/64），
  并对 x-y 列做提前剪枝，避免 64 次全判定；
- 成本：边界体素占比约 `3h/r`，整体采样量约为旧实现的 1.6~2 倍，主机侧无可测耗时增量。

**验证（修后）**

| 半径 | 修后实测 | 误差 |
|---|---|---|
| r=8mm | 2144.4320 | 0.0107% |
| r=5mm | 523.9840 | 0.0736% |
| r=6mm | 904.9600 | 0.0200% |
| r=3mm | 113.1040 | 0.0059% |
| r=2mm | 33.5520 | 0.1244% |

主机汇总：`AC-03 体积 最坏相对误差 = 0.0107%（要求 <= 1%）[达标]`，3 条 FINDING 转为 PASS。

---

### BUG-2（中等，各向异性 CBCT 边缘点击丢失）：平面拾取的下界一律用 spacingX

**现象**：`MeasurePicker::pickPlane()` 对平面内两个分量做范围检查时，下界写成 `-vol_.spacingX()`，
上界却逐轴取 `dim * spacingAxis`。在 CBCT 典型的 0.7031/0.7031/2.5mm 间距下，
y/z 方向的下界容差被错误放大约 3.6 倍（若为 0.4/0.4/2.5 则放大 6 倍），靠近体数据 Negative 侧边缘的点击被
误判为 `hit outside plane extent` 直接丢弃；同时上/下容差不对称。

**修复**（`cbctmeasure/src/main/cpp/core/MeasurePicker.cpp`）：
逐轴计算 `spA` 与 `maxV = dimAxis * spA`，下界改为 `-spA`，保持"末体素中心 + 半个体素"的外扩语义。

**验证**：真机 Coronal 平面（plane=1, position=255）连续两次拾取：
```
pick disp=(830,476) mode=3 plane=1/255 -> hit=true voxel(60,255,44)=76HU
pick disp=(980,506) mode=3 plane=1/255 -> hit=true voxel(327,255,29)=-15HU
addMeasure #111 type=0 value=191.4431 mm ok=1  cost=0.0ms
```
Axial 平面（plane=0/132）同样通过：`171.3333 mm`，`cost=0.0ms`。

---

### BUG-3（严重，AC-10 可用性）：11 颗种植体的告警文字淹没 3D 视图

**现象**：真机恢复含 11 颗种植体的归档后，VR 视图被一整片红色文字完全覆盖，骨面不可见。
定位到两条原因：

1. `MeasurementManager::buildPlanOverlay()` 每颗种植体产出两条文字图元：
   一条约 40 字的指标行（`#40 上颌3 D4.0xL10.0 骨高3.2 骨宽4.1 神经1.8 间距-1.0`），
   一条完整 `warnText`（可拼接骨高/骨宽/神经/间距 4 条告警 + "未勾画神经管" + S-11/S-12 说明，超过 100 字）。
   11 颗 × 2 条 = 22 条长标签。
2. `MeasureOverlayView.drawLabel()` 避让 6 行后仍冲突时**照样调用 `drawText`**，
   于是所有标签最终堆在同一片区域，形成不可读的红块。

**修复**：
- `MeasurementManager.cpp::buildPlanOverlay()`：标签收敛为短标识 `#id 名称`；告警只取首条
  （`warningText()` 的顺序即严重度顺序：骨高→骨宽→神经→间距），其余以 `(+N)` 折叠。
  完整指标与全部告警仍保留在结果面板、PDF 报告与 SR 中，不靠屏幕标签承载。
- `MeasureOverlayView.kt::drawLabel()`：
  - 每帧文字标签上限 `MAX_TEXT_LABELS = 12`；
  - 避让 6 行仍冲突时**放弃该标签**，不再叠画；
  - 锚点完全落在画布外时不画；
  - 每帧 `onDraw` 重置 `labelCount` / `droppedLabels`。

**验证**：
- 主机新增回归断言（组 7）：`方案叠加文字标签不超过 64 字节`、`方案叠加不拼接多条告警（只用 (+N) 折叠）`，
  实测最长 51 字节：`神经管距离危险 0.5mm（安全值 >= 2.0mm）`。
- 真机：向归档注入 11 颗 `level=2`、每颗 6 条告警的种植体并恢复（`plan loaded: 11 implants`），
  切 VR 后截图 — 画面仅出现少量短标签（如 `#1 上颌1`、`骨高度不足 0.0mm（安全值 >= 10.0mm） (+3)`），
  骨面清晰可见；`prims=70` 时 `avgDraw=3.81~9.86ms`，远低于 PC-02 的 33ms 帧预算。

---

### BUG-4（中等，PC-03 不达标）：截图取证 646ms

**现象**：`captureEvidence` 日志 `frame=646.0ms`，超过 PC-03 的 500ms 上限。

**根因**：`CbctVtkRenderer::captureFrame()` 通过 `post(task, true)` 投递一次同步任务，任务体只做
`vtkWindowToImageFilter` 回读；而真正的 `renderWindow_->Render()` 在 `renderLoop` 队列排空、
检查 `dirty_` 之后才发生。于是：
- 一次截图要等两次渲染线程同步往返；
- 回读到的可能是上一帧（相机/切面刚改过时证据图与屏幕所见不一致）。

**修复**（`cbctdeal/src/main/cpp/CbctVtkRenderer.cpp / .h`）：
抽出 `renderAndReadback()`，在**同一个同步任务体内**先完成渲染前处理（清空滞留 GL 错误、
同步 `vtkOpenGLState` 的 FBO 绑定缓存）、显式 `renderWindow_->Render()`，再做官方
`vtkWindowToImageFilter` 回读与行序翻转；`captureFrame()` 保留为薄包装以兼容既有 JNI 签名。

**验证（真机）**：
```
D/CbctVtk:        captureFrame: 1880x600 RGBA
D/CbctNative:     captureFrame: 1880x600 in 143 ms
D/CbctMeasureView: captureEvidence 1880x600 frame=211.0ms overlay=5.0ms total=216.0ms
I/CBCT_MEASURE_REPORT: report ok pages=1 measures=1 ... evidence=true
I/CBCT_MEASURE_FRAGMENT: exportAll cost=1368ms
```
截图环节 646ms → **211ms**，`frame + overlay = 216ms ≤ 500ms`，PC-03 达标。
（1368ms 是整次 PDF+SR 导出总耗时，不属于 PC-03 的截图口径。）

---

### BUG-5（轻微，归档幂等性）：JSON 固定 %.12g 输出导致数值往返丢尾数

**现象**：主机 FINDING `持久化精度 —— measures.json 以 %.12g 输出数字，往返丢失尾数（最坏相对偏差 7.362e-13）`。
对 0.1mm / 0.5 度门槛无影响，但"存档→恢复→再存档"无法逐字节收敛，回归基线拿不到稳定指纹。

**修复**（`cbctmeasure/src/main/cpp/core/Json.cpp::dumpScalar()`）：
非整数先试 `%.15g`，用 `strtod` 回读校验；不一致再退到 `%.17g`（double 完整精度）。
整数分支仍走 `%.0f`，13 位毫秒时间戳保持精确。

**验证**：最后一条 FINDING 清零，`RESULT: PASSED 801 / FAILED 0 / FINDINGS 0`。

---

## 4. 真机回归记录（修复后）

| 项 | 结果 |
|---|---|
| 解析 `neck_ct` | 512×512×265，0.7031/0.7031/2.5mm，265MB，**1884ms** |
| 65 个 native 方法注册 | MeasureJni 22 / RoiJni 8 / SurgeryPlanJni 22 / AnnotationJni 9 / ReportJni 4 / AiJni 20 |
| VR ↔ MPR 切换 | `applyRenderMode: mode=1`，`applyPlane` 正常 |
| 9 态工具切换（AC-10） | 浏览/距离/角度/体积/面积/ROI/种植体/标注/神经管逐态切换，无崩溃、无 ANR |
| M-01 距离（Axial） | `171.3333 mm`，`cost=0.0ms` |
| M-01 距离（Coronal） | `191.4431 mm`，`cost=0.0ms` |
| AC-07 持久化 | `saveAll ok=3/3`；强制停止后 `measures loaded: 1`、`plan loaded: 11 implants`、`loadAll ok=3/3`，checksum 校验通过 |
| AC-08 PDF | `pages=1 measures=1 evidence=true`，患者块/测量表/证据图齐全 |
| AC-09 SR | `ComprehensiveSR (valid)`，`num=1 text=4 bytes=1267 observers=1`，自校验通过 |
| PC-01 单次测量 | `0.0ms`（≤50ms） |
| PC-02 叠加层绘制 | `avgDraw 3.81~9.86ms @70 prims`（≤33ms） |
| PC-03 截图 | `216ms`（≤500ms） |
| 主机全量 | `PASSED 801 / FAILED 0 / FINDINGS 0` |

---

## 5. 本轮未修改项与遗留建议

1. **"神经管描记"按钮立即创建空路径**：点击 `btn_add_nerve` 会先 `addNervePath` 再进入描记态，
   误触后结果列表会留下 `0 点 · R=1.5mm` 的条目。这是按钮语义（"新建路径并描记"）的直接结果，
   不属于逻辑错误，本轮未改。建议后续改为"首个点落定时才创建路径"，或在退出该状态时回收未落点路径。
2. **PDF 患者块 Study UID 截断**：`ReportGenerator.shortUid()` 超过 24 字符时只取末 12 位
   （实测显示 `838295174769`）。可追溯性有限，SR 中仍保留完整 UID。建议后续在报告中加入
   完整 UID 的小字行或二维码。
3. **Sagittal 平面真机拾取未完整复测**：本轮完成 Axial/Coronal 真机验证与 Sagittal 主机几何验证；
   真机 Sagittal 的一次点击未落在骨面上（被判 `outside current slice`），非功能失败。
4. **PC-02 的 fps 日志口径**：叠加层按需重绘，空闲时窗口内只有 1 帧，日志会显示 `fps=0`。
   这不是掉帧，应结合 `avgDraw` 与交互期间的帧数判读，建议后续把空闲窗口单独标注。

---

## 6. 修改文件清单

```
cbctmeasure/src/main/cpp/core/RoiExtractor.cpp          +68  AC-03 亚体素球体积积分
cbctmeasure/src/main/cpp/core/MeasurePicker.cpp         +11  逐轴平面拾取边界
cbctmeasure/src/main/cpp/core/MeasurementManager.cpp    +29  种植体标签折叠
cbctmeasure/src/main/cpp/core/Json.cpp                  +10  数值精确往返
cbctdeal/src/main/cpp/CbctVtkRenderer.cpp               +30  渲染/回读同任务
cbctdeal/src/main/cpp/include/CbctVtkRenderer.h         +10  renderAndReadback 声明
cbctmeasure/src/main/java/.../view/MeasureOverlayView.kt +53  标签上限/冲突丢弃
cbctmeasure/src/host/test_main.cpp                      +29  5 条新回归断言
```

复现命令：
```bash
sh cbctmeasure/src/host/build_and_run.sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
