package com.wangyao.cbctmeasure.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.util.Log
import com.wangyao.cbctmeasure.jni.AnnotationJni
import com.wangyao.cbctmeasure.jni.MeasureJni
import com.wangyao.cbctmeasure.jni.RoiJni
import com.wangyao.cbctmeasure.jni.SurgeryPlanJni
import com.wangyao.cbctmeasure.model.AnnotationItem
import com.wangyao.cbctmeasure.model.AnnotationType
import com.wangyao.cbctmeasure.model.MeasureItem
import com.wangyao.cbctmeasure.model.MeasureType
import com.wangyao.cbctmeasure.model.RoiItem
import com.wangyao.cbctmeasure.model.RoiType
import com.wangyao.cbctmeasure.model.SafetyLevel
import com.wangyao.cbctmeasure.model.VolumeInfo
import com.wangyao.cbctmeasure.store.StorePaths
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * PDF 测量报告生成（PRD 5.5.2 的报告内容结构，验收项 AC-08）。
 *
 * 为什么用 android.graphics.pdf.PdfDocument 而不是 iText/PdfBox：
 * PRD 4.1 要求 Phase 1 不引入第三方依赖；PdfDocument 是 framework 自带（API 21+），
 * 输出的是真 PDF 矢量页，文字可检索、可打印，代价是没有富文本排版，
 * 因此这里自己实现一个分页器（Pager）来管行高与页眉页脚。
 *
 * 数值一律来自 MeasureJni.records() 等接口，本类只做排版，不做任何计算或单位换算。
 */
class ReportGenerator(private val context: Context) {

    /** 生成结果：file 为 PDF 路径，pages/counts 供 UI 与日志核对 */
    data class Output(
        val ok: Boolean,
        val file: java.io.File,
        val pages: Int,
        val message: String,
    )

    private val titlePaint = paint(18f, Color.BLACK)
    private val headPaint = paint(13f, Color.BLACK, bold = true)
    private val colPaint = paint(9.5f, Color.BLACK, bold = true)
    private val bodyPaint = paint(9.5f, Color.BLACK)
    private val dimPaint = paint(9f, Color.DKGRAY)
    private val footPaint = paint(8f, Color.DKGRAY)
    private val linePaint = paint(0.8f, Color.rgb(170, 170, 170))
    private val rulePaint = paint(1.2f, Color.rgb(60, 110, 180))

    /**
     * 生成报告。
     * @param handle 会话句柄（数据唯一来源）
     * @param info 体数据概况（患者/序列信息，来自 MeasureJni.dumpVolumeInfo）
     * @param evidence 证据图（CbctMeasureView.captureEvidence()，含叠加图形）
     * @param operatorName 操作者（写入页眉，SR 用同一值）
     */
    fun generate(
        handle: Long,
        info: VolumeInfo,
        evidence: Bitmap?,
        operatorName: String,
    ): Output {
        if (handle == 0L) return Output(false, context.filesDir, 0, "会话未创建")
        val records = MeasureJni.records(handle)
        val rois = RoiJni.list(handle)
        val planJson = MeasureJni.dumpPlan(handle)
        val implants = SurgeryPlanJni.implantsOf(planJson)
        val nerves = SurgeryPlanJni.nervesOf(planJson)
        val annotations = AnnotationJni.list(handle)
        val stamp = System.currentTimeMillis()
        val file = StorePaths.reportFile(context, info.studyInstanceUID, stamp)

        val doc = PdfDocument()
        val pager = Pager(doc)
        return try {
            // D-13：报告条目数按"实际纳入"统计，待重算记录不计数（与 SR 口径一致）
            val reportableMeasures = records.count { !it.isFailed() }
            pager.startPage()
            drawTitle(pager, info, operatorName)
            drawPatientBlock(
                pager, info,
                reportableMeasures + rois.size + implants.size + annotations.size,
            )
            drawMeasureTable(pager, records)
            drawRoiTable(pager, rois)
            drawImplantTable(pager, implants, nerves)
            drawAnnotationTable(pager, annotations)
            drawEvidence(pager, evidence)
            drawDisclaimer(pager)
            val pages = pager.finish()
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { doc.writeTo(it) }
            Log.i(
                TAG, "report ok pages=$pages measures=${records.size} rois=${rois.size}" +
                        " implants=${implants.size} nerves=${nerves.size} annos=${annotations.size}" +
                        " evidence=${evidence != null} -> ${file.absolutePath}"
            )
            Output(file.exists(), file, pages, if (file.exists()) "报告已生成（$pages 页）" else "PDF 写入失败")
        } catch (e: Exception) {
            Log.e(TAG, "generate report failed", e)
            pager.abort()
            Output(false, file, 0, "生成异常：${e.message}")
        } finally {
            runCatching { doc.close() }
        }
    }

    // =========================================================================
    // 各章节
    // =========================================================================

    private fun drawTitle(pager: Pager, info: VolumeInfo, operator: String) {
        pager.drawText(titlePaint, "CBCT 测量与手术规划报告")
        pager.addLine(6f)
        pager.drawText(
            dimPaint,
            "生成时间 ${TIME_FMT.format(Date())}    操作者 ${operator.ifEmpty { "-" }}"
        )
        pager.drawText(
            dimPaint,
            "序列 ${info.seriesDescription.ifEmpty { "-" }}    Study ${shortUid(info.studyInstanceUID)}"
        )
        pager.addLine(4f)
        pager.horizontalRule(rulePaint)
        pager.addLine(8f)
    }

    private fun drawPatientBlock(pager: Pager, info: VolumeInfo, itemCount: Int) {
        pager.section(headPaint, "一、患者与数据")
        val rows = listOf(
            "患者姓名" to info.patientName.ifEmpty { "-" },
            "患者编号" to info.patientID.ifEmpty { "-" },
            "性别 / 出生日期" to "${info.patientSex.ifEmpty { "-" }} / ${info.studyDateEmptyAware()}",
            "检查日期" to info.studyDate.ifEmpty { "-" },
            "设备厂商" to info.manufacturer.ifEmpty { "-" },
            "矩阵 / 体素" to "${info.width} × ${info.height} × ${info.depth}，${info.voxelSizeText()}",
            "Series UID" to shortUid(info.seriesInstanceUID),
            "数据最大对角径" to String.format(Locale.US, "%.2f mm", info.maxDiagonalMm),
            "本次报告条目数" to "$itemCount",
        )
        for ((k, v) in rows) pager.keyValue(bodyPaint, dimPaint, k, v)
        pager.addLine(8f)
    }

    private fun drawMeasureTable(pager: Pager, records: List<MeasureItem>) {
        pager.section(headPaint, "二、测量结果（M-01 ~ M-08）")
        // D-13：待重算记录不写数值也不进表（避免"待重算"被下游当成结论），
        // 只在表后注明未纳入条数；SR 侧由 SrReport 写 TEXT 说明，同一口径。
        val included = records.filterNot { it.isFailed() }
        val skipped = records.size - included.size
        if (included.isEmpty()) {
            pager.drawText(dimPaint, "（本次无有效测量项）")
        } else {
            pager.tableHeader(
                colPaint,
                arrayOf("序号", "类型", "名称", "数值", "ROI", "备注"),
                floatArrayOf(0.09f, 0.14f, 0.24f, 0.19f, 0.08f, 0.26f),
            )
            for (r in included) {
                pager.tableRow(
                    bodyPaint,
                    arrayOf(
                        r.id.toString(),
                        MeasureType.label(r.type),
                        r.name.ifEmpty { "-" },
                        r.displayValue(),
                        if (r.roiId > 0) r.roiId.toString() else "-",
                        r.note.ifEmpty { "-" },
                    )
                )
            }
        }
        if (skipped > 0) {
            pager.drawText(
                dimPaint,
                "未纳入 $skipped 条待重算测量记录（体数据未绑定或点数不足），请重新计算后另行导出。",
            )
        }
        pager.addLine(8f)
    }

    private fun drawRoiTable(pager: Pager, rois: List<RoiItem>) {
        pager.section(headPaint, "三、兴趣区（R-01 ~ R-05）")
        if (rois.isEmpty()) {
            pager.drawText(dimPaint, "（本次无 ROI）")
            pager.addLine(6f)
            return
        }
        pager.tableHeader(
            colPaint,
            arrayOf("序号", "类型", "名称", "参数", "点数"),
            floatArrayOf(0.09f, 0.16f, 0.25f, 0.40f, 0.10f),
        )
        for (roi in rois) {
            pager.tableRow(
                bodyPaint,
                arrayOf(
                    roi.id.toString(),
                    RoiType.label(roi.type),
                    roi.name.ifEmpty { "-" },
                    roiParameterText(roi),
                    roi.polygon.size.toString(),
                )
            )
        }
        pager.addLine(8f)
    }

    private fun drawImplantTable(
        pager: Pager,
        implants: List<com.wangyao.cbctmeasure.model.ImplantItem>,
        nerves: List<com.wangyao.cbctmeasure.model.NervePathItem>,
    ) {
        pager.section(headPaint, "四、种植体规划与安全评估（S-01 ~ S-06 · S-11 ~ S-12）")
        if (implants.isEmpty()) {
            pager.drawText(dimPaint, "（本次无种植体）")
        } else {
            // P-09：报告必须自证型号库的版本口径 —— 通用名义尺寸不等于任何厂商目录
            // （generic 由 Native 从数据本身派生：所有型号 vendor 为空即通用，
            //  所以随包的通用资产也会被写成"通用"，不会冒充厂商目录）
            pager.drawText(
                dimPaint,
                if (SurgeryPlanJni.libraryIsGeneric())
                    "型号库：通用名义尺寸目录（非厂商商品数据，不可直接作为采购依据）"
                else "型号库：外部资产目录 implant_models.json（商品数据由资产提供）"
            )
            pager.tableHeader(
                colPaint,
                arrayOf("序号", "名称", "规格 mm", "入口(mm)", "骨高", "骨宽", "神经", "间距", "判定"),
                floatArrayOf(0.06f, 0.15f, 0.13f, 0.20f, 0.09f, 0.09f, 0.08f, 0.08f, 0.12f),
            )
            for (im in implants) {
                pager.tableRow(
                    bodyPaint,
                    arrayOf(
                        im.id.toString(),
                        im.name.ifEmpty { "-" },
                        String.format(Locale.US, "φ%.1f×%.1f", im.diaMm, im.lengthMm),
                        String.format(Locale.US, "%.1f,%.1f,%.1f", im.entry.x, im.entry.y, im.entry.z),
                        String.format(Locale.US, "%.1f", im.boneHeightMm),
                        String.format(Locale.US, "%.1f", im.boneWidthMm),
                        im.nerveDistText(),
                        im.spacingText(),
                        SafetyLevel.label(im.level),
                    )
                )
                // 告警单独一行，中文较长，塞进表格列会被裁掉
                if (im.warnText.isNotEmpty()) {
                    pager.drawText(dimPaint, "    提示：${im.warnText}")
                }
                // P-09：型号与 S-11/S-12 同样单独成行（列宽放不下中文长串）
                pager.drawText(
                    dimPaint,
                    "    型号：${im.sku.ifEmpty { "自由参数（未从型号库选取）" }} · ${im.crownText()}" +
                            (if (im.crownMeasured)
                                " · 冠中心沿轴 %.1fmm".format(im.crownAlongAxisMm) else "")
                )
            }
            if (implants.any { it.crownMeasured }) {
                pager.drawText(
                    dimPaint,
                    "注：S-11 冠轴水平偏差 / S-12 成角偏差只给数值，判级阈值待 PRD 定值，" +
                            "不参与 S-02 的安全色判定。"
                )
            }
        }
        if (nerves.isNotEmpty()) {
            pager.addLine(4f)
            // D-17：撤空/未成形的路径（<2 点）没有长度可言，SR 侧早已跳过；
            // PDF 过去照样列一行「0 点」，看起来像一份有效描记。统一口径。
            for (np in nerves.filter { it.points.size >= 2 }) {
                pager.drawText(
                    bodyPaint,
                    "神经管 ${np.name.ifEmpty { "#${np.id}" }}：${np.points.size} 点，" +
                            "半径 ${String.format(Locale.US, "%.1f", np.radiusMm)} mm"
                )
            }
        }
        pager.addLine(8f)
    }

    private fun drawAnnotationTable(pager: Pager, annotations: List<AnnotationItem>) {
        pager.section(headPaint, "五、人工标注（A-01 ~ A-07）")
        if (annotations.isEmpty()) {
            pager.drawText(dimPaint, "（本次无标注）")
            pager.addLine(6f)
            return
        }
        pager.tableHeader(
            colPaint,
            arrayOf("序号", "类型", "内容", "关联测量"),
            floatArrayOf(0.09f, 0.18f, 0.58f, 0.15f),
        )
        for (a in annotations) {
            pager.tableRow(
                bodyPaint,
                arrayOf(
                    a.id.toString(),
                    AnnotationType.label(a.type),
                    a.text.ifEmpty { "${a.points.size} 点" },
                    if (a.measureId > 0) a.measureId.toString() else "-",
                )
            )
        }
        pager.addLine(8f)
    }

    private fun drawEvidence(pager: Pager, evidence: Bitmap?) {
        pager.section(headPaint, "六、图像证据")
        if (evidence == null || evidence.width < 2 || evidence.height < 2) {
            pager.drawText(dimPaint, "（未获取到渲染帧：请在体数据绘制完成后再导出报告）")
            pager.addLine(6f)
            return
        }
        val maxW = pager.contentWidth()
        val maxH = pager.remainingHeight() * 0.7f
        val scale = minOf(maxW / evidence.width, maxH / evidence.height)
        val w = (evidence.width * scale).toInt().coerceAtLeast(1)
        val h = (evidence.height * scale).toInt().coerceAtLeast(1)
        // 证据图需要另起一页时不裁半张：剩余高度不够就换页
        if (!pager.hasHeight(h + 26f)) {
            pager.newPage()
        }
        val dst = RectF(pager.cursorX(), pager.cursorY(), pager.cursorX() + w, pager.cursorY() + h)
        pager.drawBitmap(evidence, dst, linePaint)
        pager.addLine(h + 4f)
        pager.drawText(dimPaint, "上图为导出时刻的渲染画面，叠加图形与屏幕所见一致（同一渲染器投影）")
        pager.addLine(8f)
    }

    private fun drawDisclaimer(pager: Pager) {
        pager.horizontalRule(linePaint)
        pager.addLine(4f)
        pager.drawText(
            footPaint,
            "本报告由软件自动测量生成，所有数值依赖体数据质量与拾取位置，须经临床复核后方可用于诊断与手术决策。"
        )
    }

    // =========================================================================
    // 文本工具
    // =========================================================================

    private fun roiParameterText(roi: RoiItem): String = when (roi.type) {
        RoiType.HU_THRESHOLD -> String.format(Locale.US, "HU %.0f ~ %.0f", roi.huMin, roi.huMax)
        RoiType.BOX -> String.format(
            Locale.US, "(%.1f,%.1f,%.1f) ~ (%.1f,%.1f,%.1f)",
            roi.boxMin.x, roi.boxMin.y, roi.boxMin.z, roi.boxMax.x, roi.boxMax.y, roi.boxMax.z
        )
        RoiType.PLANE -> String.format(
            Locale.US, "原点(%.1f,%.1f,%.1f) 法线(%.1f,%.1f,%.1f)",
            roi.planeOrigin.x, roi.planeOrigin.y, roi.planeOrigin.z,
            roi.planeNormal.x, roi.planeNormal.y, roi.planeNormal.z
        )
        RoiType.SPHERE -> String.format(
            Locale.US, "球心(%.1f,%.1f,%.1f) R=%.1f",
            roi.sphereCenter.x, roi.sphereCenter.y, roi.sphereCenter.z, roi.sphereRadius
        )
        RoiType.COMPOSITE -> "子 ROI ${roi.childA}/${roi.childB}/${roi.childC}"
        else -> "-"
    }

    private fun shortUid(uid: String): String =
        if (uid.length <= 24) uid.ifEmpty { "-" } else uid.substring(uid.length - 12)

    private fun paint(size: Float, color: Int, bold: Boolean = false): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = size
            this.color = color
            if (bold) typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        }

    private companion object {
        const val TAG = "CBCT_MEASURE_REPORT"
        val TIME_FMT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    }
}

/** VolumeInfo 的出生日期在 SR/PDF 里与检查日期同栏显示，缺失时给出占位 */
private fun VolumeInfo.studyDateEmptyAware(): String = patientBirthDate.ifEmpty { "-" }
