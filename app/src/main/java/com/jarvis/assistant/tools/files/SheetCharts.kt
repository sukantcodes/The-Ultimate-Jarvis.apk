package com.jarvis.assistant.tools.files

/** Native Excel charts (column and line) with cached values, so every viewer draws them without recalculating. */
internal object SheetCharts {
    private const val C = "http://schemas.openxmlformats.org/drawingml/2006/chart"
    private const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val XDR = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"

    class Spec(
        val title: String, val line: Boolean, val seriesName: String, val categoryRef: String, val valueRef: String,
        val categories: List<String>, val values: List<Double>, val color: String,
        val fromCol: Int, val fromRow: Int, val toCol: Int, val toRow: Int
    )

    private fun esc(s: String) = OfficeDesigner.esc(s)
    private fun num(v: Double) = if (v == Math.rint(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()

    private fun text(size: Int, bold: Boolean, color: String) =
        "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"$size\" b=\"${if (bold) 1 else 0}\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill></a:defRPr></a:pPr><a:endParaRPr lang=\"en-US\"/></a:p></c:txPr>"

    fun chart(s: Spec, ink: String, grid: String): String {
        val cats = s.categories.mapIndexed { i, c -> "<c:pt idx=\"$i\"><c:v>${esc(c)}</c:v></c:pt>" }.joinToString("")
        val vals = s.values.mapIndexed { i, v -> "<c:pt idx=\"$i\"><c:v>${num(v)}</c:v></c:pt>" }.joinToString("")
        val series = "<c:ser><c:idx val=\"0\"/><c:order val=\"0\"/><c:tx><c:v>${esc(s.seriesName)}</c:v></c:tx>" +
            (if (s.line) "<c:spPr><a:ln w=\"34925\" cap=\"rnd\"><a:solidFill><a:srgbClr val=\"${s.color}\"/></a:solidFill><a:round/></a:ln></c:spPr><c:marker><c:symbol val=\"circle\"/><c:size val=\"7\"/><c:spPr><a:solidFill><a:srgbClr val=\"${s.color}\"/></a:solidFill></c:spPr></c:marker>"
            else "<c:spPr><a:solidFill><a:srgbClr val=\"${s.color}\"/></a:solidFill></c:spPr><c:invertIfNegative val=\"0\"/>") +
            "<c:cat><c:strRef><c:f>${esc(s.categoryRef)}</c:f><c:strCache><c:ptCount val=\"${s.categories.size}\"/>$cats</c:strCache></c:strRef></c:cat>" +
            "<c:val><c:numRef><c:f>${esc(s.valueRef)}</c:f><c:numCache><c:formatCode>General</c:formatCode><c:ptCount val=\"${s.values.size}\"/>$vals</c:numCache></c:numRef></c:val>" +
            (if (s.line) "<c:smooth val=\"0\"/>" else "") + "</c:ser>"
        val plot = if (s.line) "<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>$series<c:marker val=\"1\"/><c:axId val=\"111\"/><c:axId val=\"222\"/></c:lineChart>"
        else "<c:barChart><c:barDir val=\"col\"/><c:grouping val=\"clustered\"/><c:varyColors val=\"0\"/>$series<c:gapWidth val=\"60\"/><c:axId val=\"111\"/><c:axId val=\"222\"/></c:barChart>"
        val axes = "<c:catAx><c:axId val=\"111\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:numFmt formatCode=\"General\" sourceLinked=\"0\"/><c:majorTickMark val=\"none\"/><c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/>" +
            "<c:spPr><a:ln w=\"9525\"><a:solidFill><a:srgbClr val=\"$grid\"/></a:solidFill></a:ln></c:spPr>${text(1000, false, ink)}<c:crossAx val=\"222\"/><c:crosses val=\"autoZero\"/><c:auto val=\"1\"/><c:lblAlgn val=\"ctr\"/><c:lblOffset val=\"100\"/><c:noMultiLvlLbl val=\"0\"/></c:catAx>" +
            "<c:valAx><c:axId val=\"222\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines><c:spPr><a:ln w=\"9525\"><a:solidFill><a:srgbClr val=\"$grid\"/></a:solidFill></a:ln></c:spPr></c:majorGridlines>" +
            "<c:numFmt formatCode=\"#,##0\" sourceLinked=\"0\"/><c:majorTickMark val=\"none\"/><c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/><c:spPr><a:ln><a:noFill/></a:ln></c:spPr>${text(1000, false, ink)}<c:crossAx val=\"111\"/><c:crosses val=\"autoZero\"/><c:crossBetween val=\"between\"/></c:valAx>"
        val title = "<c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"1300\" b=\"1\"><a:solidFill><a:srgbClr val=\"$ink\"/></a:solidFill></a:defRPr></a:pPr><a:r><a:rPr lang=\"en-US\" sz=\"1300\" b=\"1\"><a:solidFill><a:srgbClr val=\"$ink\"/></a:solidFill></a:rPr><a:t>${esc(s.title)}</a:t></a:r></a:p></c:rich></c:tx><c:overlay val=\"0\"/></c:title>"
        return OfficeDesigner.XML + "<c:chartSpace xmlns:c=\"$C\" xmlns:a=\"$A\" xmlns:r=\"${OfficeDesigner.DOC_REL}\"><c:roundedCorners val=\"0\"/><c:chart>$title<c:autoTitleDeleted val=\"0\"/><c:plotArea><c:layout/>$plot$axes</c:plotArea><c:plotVisOnly val=\"1\"/><c:dispBlanksAs val=\"gap\"/></c:chart>" +
            "<c:spPr><a:solidFill><a:srgbClr val=\"FFFFFF\"/></a:solidFill><a:ln w=\"9525\"><a:solidFill><a:srgbClr val=\"$grid\"/></a:solidFill></a:ln></c:spPr></c:chartSpace>"
    }

    fun drawing(specs: List<Spec>): String {
        val anchors = specs.mapIndexed { i, s ->
            "<xdr:twoCellAnchor><xdr:from><xdr:col>${s.fromCol}</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>${s.fromRow}</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>" +
                "<xdr:to><xdr:col>${s.toCol}</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>${s.toRow}</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>" +
                "<xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr><xdr:cNvPr id=\"${i + 2}\" name=\"Chart ${i + 1}\"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm>" +
                "<a:graphic><a:graphicData uri=\"$C\"><c:chart xmlns:c=\"$C\" r:id=\"rId${i + 1}\"/></a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor>"
        }.joinToString("")
        return OfficeDesigner.XML + "<xdr:wsDr xmlns:xdr=\"$XDR\" xmlns:a=\"$A\" xmlns:r=\"${OfficeDesigner.DOC_REL}\">$anchors</xdr:wsDr>"
    }
}
