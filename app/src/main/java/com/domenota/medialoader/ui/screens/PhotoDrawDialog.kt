package com.domenota.medialoader.ui.screens

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.domenota.medialoader.data.editor.*
import com.domenota.medialoader.ui.components.EditorSlider
import com.domenota.medialoader.ui.components.EditorWindow
import kotlin.math.min

/** The same photo/image geometry is used for the drawing overlay and gesture input. */
internal data class PhotoCanvasRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun inside(px: Float, py: Float) = px >= x && py >= y && px <= x + width && py <= y + height
    fun normalize(px: Float, py: Float): PhotoPoint =
        PhotoDrawing.clamp((px - x) / width, (py - y) / height)

    /** Clip the actual pointer segment. Never connect separate visits through letterbox space. */
    fun clipSegment(from: Offset,to: Offset): Pair<PhotoPoint,PhotoPoint>? {
        val dx=to.x-from.x;val dy=to.y-from.y
        var start=0f;var end=1f
        fun edge(p:Float,q:Float):Boolean {
            if(kotlin.math.abs(p)<1e-6f)return q>=0f
            val r=q/p
            if(p<0f)start=maxOf(start,r) else end=minOf(end,r)
            return start<=end
        }
        if(!edge(-dx,from.x-x)||!edge(dx,x+width-from.x)||
            !edge(-dy,from.y-y)||!edge(dy,y+height-from.y))return null
        return normalize(from.x+dx*start,from.y+dy*start) to
            normalize(from.x+dx*end,from.y+dy*end)
    }
}

internal fun photoCanvasRect(viewWidth: Float, viewHeight: Float, imageWidth: Int, imageHeight: Int): PhotoCanvasRect {
    require(viewWidth > 0f && viewHeight > 0f && imageWidth > 0 && imageHeight > 0)
    val scale = min(viewWidth / imageWidth, viewHeight / imageHeight)
    val width = imageWidth * scale
    val height = imageHeight * scale
    return PhotoCanvasRect((viewWidth - width) / 2f, (viewHeight - height) / 2f, width, height)
}

/** Display-only transform: normalized marks always remain in original image coordinates. */
internal data class PhotoDrawingViewport(val zoom: Float = 1f, val offset: Offset = Offset.Zero) {
    fun rect(base: PhotoCanvasRect): PhotoCanvasRect = PhotoCanvasRect(
        base.x + base.width * (1f - zoom) / 2f + offset.x,
        base.y + base.height * (1f - zoom) / 2f + offset.y,
        base.width * zoom, base.height * zoom)

    fun transform(base: PhotoCanvasRect, viewWidth: Float, viewHeight: Float,
        previousCenter: Offset, center: Offset, factor: Float): PhotoDrawingViewport {
        if (!factor.isFinite() || factor <= 0f || !previousCenter.x.isFinite() ||
            !previousCenter.y.isFinite() || !center.x.isFinite() || !center.y.isFinite()) return this
        val next = (zoom * factor).coerceIn(1f, 8f)
        if (next == 1f) return PhotoDrawingViewport()
        val middle = Offset(viewWidth / 2f, viewHeight / 2f)
        // The image point under the previous centroid follows the new centroid.
        val wanted = center - middle - (previousCenter - middle - offset) * (next / zoom)
        val maxX = ((base.width * next - viewWidth) / 2f).coerceAtLeast(0f)
        val maxY = ((base.height * next - viewHeight) / 2f).coerceAtLeast(0f)
        return PhotoDrawingViewport(next, Offset(
            if (maxX == 0f) 0f else wanted.x.coerceIn(-maxX, maxX),
            if (maxY == 0f) 0f else wanted.y.coerceIn(-maxY, maxY)))
    }
}

/** A multi-touch sequence cannot resume painting until every pointer is released. */
internal class PhotoDrawingGestureLatch {
    var transforming = false
        private set
    fun observe(pressed: Int): Boolean {
        if (pressed >= 2) transforming = true
        return transforming
    }
}

/** The tools themselves stay independent of panels and saved vector geometry. */
private enum class DrawingTool(val label: String, val kind: PhotoMarkKind?) {
    PEN("Карандаш", PhotoMarkKind.PEN),
    MARKER("Маркер", PhotoMarkKind.MARKER),
    NEON("Неон", PhotoMarkKind.NEON),
    ERASER("Ластик", PhotoMarkKind.ERASER),
    SELECT("Выбрать", null),
    LINE("Линия", PhotoMarkKind.LINE),
    RECTANGLE("Рамка", PhotoMarkKind.RECTANGLE),
    OVAL("Овал", PhotoMarkKind.OVAL),
    ARROW("Стрелка", PhotoMarkKind.ARROW),
}

private val editorYellow = com.domenota.medialoader.ui.components.editorSliderYellow
private val quickColors = listOf(
    AndroidColor.WHITE, AndroidColor.GRAY, AndroidColor.BLACK,
    0xFFFF313C.toInt(), 0xFFFF9818.toInt(), AndroidColor.YELLOW,
    0xFF71CF39.toInt(), 0xFF37ACF9.toInt(), 0xFF914FDC.toInt(),
)

/**
 * A draft vector editor: editing an existing object never mutates the original
 * image; the same PhotoDrawing renderer is used at export resolution.
 */
@Composable
internal fun PhotoDrawDialog(
    preview: Bitmap,
    initial: List<PhotoMark> = emptyList(),
    textLayers: List<TextLayer> = emptyList(),
    fitInside: Boolean = false,
    onApply: (List<PhotoMark>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    var tool by remember { mutableStateOf(DrawingTool.PEN) }
    var color by remember { mutableIntStateOf(AndroidColor.WHITE) }
    var thickness by remember { mutableFloatStateOf(.008f) }
    val sizes = remember { mutableStateMapOf<DrawingTool, Float>() }
    var marks by remember(initial) { mutableStateOf(initial) }
    var selected by remember { mutableIntStateOf(-1) }
    var active by remember { mutableStateOf<List<PhotoPoint>>(emptyList()) }
    var drawingPointer by remember { mutableStateOf<PhotoPoint?>(null) }
    var rawEraserPosition by remember { mutableStateOf<Offset?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var viewTransform by remember(preview, viewport) { mutableStateOf(PhotoDrawingViewport()) }
    var panelOpen by remember { mutableStateOf(false) }
    var paletteOpen by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<List<List<PhotoMark>>>(emptyList()) }
    var redo by remember { mutableStateOf<List<List<PhotoMark>>>(emptyList()) }
    var thicknessBefore by remember { mutableStateOf<List<PhotoMark>?>(null) }

    fun push(before: List<PhotoMark>) {
        if (before != marks) {
            undo = (undo + listOf(before)).takeLast(32)
            redo = emptyList()
        }
    }
    fun change(next: List<PhotoMark>) {
        if (next != marks) { val before = marks; marks = next; push(before) }
    }
    fun flushErasePath() {
        if(active.isNotEmpty() && marks.size<PhotoDrawing.MAX_MARKS)
            marks=marks+PhotoMark(PhotoMarkKind.ERASER,active,thickness=thickness)
        active=emptyList()
    }
    fun appendErase(point:PhotoPoint) {
        if(marks.size>=PhotoDrawing.MAX_MARKS || active.lastOrNull()==point)return
        if(active.size>=900) {
            val previous=active.last()
            flushErasePath()
            if(marks.size<PhotoDrawing.MAX_MARKS)active=listOf(previous,point)
        } else active=active+point
    }
    fun replaceSelected(update: (PhotoMark) -> PhotoMark) {
        if (selected in marks.indices) {
            val next = marks.toMutableList()
            next[selected] = update(next[selected])
            change(next)
        }
    }
    val selectedMark = marks.getOrNull(selected)

    EditorWindow(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Row(Modifier.fillMaxWidth().height(57.dp).padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Отмена", tint = Color.White) }
                Text("Рисование", modifier = Modifier.weight(1f), color = Color.White,
                    fontSize = 17.sp)
                IconButton(onClick = {
                    if (undo.isNotEmpty()) {
                        redo = (redo + listOf(marks)).takeLast(32)
                        marks = undo.last(); undo = undo.dropLast(1); selected = -1
                    }
                }, enabled = undo.isNotEmpty()) { Icon(Icons.Rounded.Undo, "Отменить") }
                IconButton(onClick = {
                    if (redo.isNotEmpty()) {
                        undo = (undo + listOf(marks)).takeLast(32)
                        marks = redo.last(); redo = redo.dropLast(1); selected = -1
                    }
                }, enabled = redo.isNotEmpty()) { Icon(Icons.Rounded.Redo, "Повторить") }
                TextButton(onClick = { onApply(marks) }, enabled = marks != initial) {
                    Text("Готово", color = if (marks != initial) editorYellow else Color.Gray)
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black),
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().onSizeChanged { viewport = it }
                    .semantics { contentDescription = "Изображение для рисования" }
                    .pointerInput(preview, tool, viewport) {
                        if (viewport.width <= 0 || viewport.height <= 0) return@pointerInput
                        val base = photoCanvasRect(viewport.width.toFloat(), viewport.height.toFloat(),
                            preview.width, preview.height)
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val before = marks
                            val priorSelected = selected
                            val priorColor = color
                            val priorThickness = thickness
                            val latch = PhotoDrawingGestureLatch()
                            val rect = viewTransform.rect(base)
                            var gestureRole = "move"
                            var previous = down.position
                            var committed = false
                            var moved = false
                            fun rollback() {
                                marks = before; selected = priorSelected
                                color = priorColor; thickness = priorThickness
                                active = emptyList(); drawingPointer = null; rawEraserPosition = null
                            }
                            try {
                                val initiallyTransforming = latch.observe(currentEvent.changes.count { it.pressed })
                                val inside = !initiallyTransforming && rect.inside(down.position.x, down.position.y)
                                if (inside) {
                                    val point = rect.normalize(down.position.x, down.position.y)
                                    if (tool == DrawingTool.SELECT) {
                                        selected = PhotoMarkEdits.pick(marks, point)
                                        val mark = marks.getOrNull(selected)
                                        mark?.let { color = it.color; thickness = it.thickness }
                                        val bounds = mark?.let(PhotoMarkEdits::bounds)
                                        gestureRole = when {
                                            mark == null || mark.kind in listOf(PhotoMarkKind.PEN,
                                                PhotoMarkKind.MARKER, PhotoMarkKind.NEON) -> "move"
                                            bounds != null && kotlin.math.abs(point.x - bounds.right) < .05f &&
                                                kotlin.math.abs(point.y - bounds.bottom) < .05f -> "resize"
                                            bounds != null && kotlin.math.abs(point.x - bounds.right) < .05f &&
                                                kotlin.math.abs(point.y - bounds.top) < .05f -> "rotate"
                                            else -> "move"
                                        }
                                    } else {
                                        selected = -1
                                        active = listOf(point)
                                        drawingPointer = point
                                    }
                                }
                                if (tool == DrawingTool.ERASER && !initiallyTransforming) rawEraserPosition = down.position
                                if (initiallyTransforming) currentEvent.changes.forEach { it.consume() } else down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.any { it.isConsumed }) break
                                    val count = event.changes.count { it.pressed }
                                    val wasTransforming = latch.transforming
                                    // Count both newly pressed and still-down pointers. Once a second
                                    // finger appears, roll back even an eraser segment already flushed.
                                    if (latch.observe(count)) {
                                        if (!wasTransforming) rollback()
                                        if (count == 2 && event.changes.size == 2 &&
                                            event.changes.all { it.pressed && it.previousPressed }) {
                                            viewTransform = viewTransform.transform(base, viewport.width.toFloat(),
                                                viewport.height.toFloat(), event.calculateCentroid(useCurrent = false),
                                                event.calculateCentroid(useCurrent = true), event.calculateZoom())
                                        }
                                        event.changes.forEach { it.consume() }
                                        if (count == 0) { committed = true; break }
                                        continue
                                    }
                                    val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                                    val at = pointer.position
                                    val delta = at - previous
                                    val within = rect.inside(at.x, at.y)
                                    if ((at - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                                    val point = rect.normalize(at.x, at.y)
                                    when (tool) {
                                        DrawingTool.SELECT -> if (inside && moved && selected in marks.indices) {
                                            val next = marks.toMutableList()
                                            val mark = next[selected]
                                            next[selected] = when (gestureRole) {
                                                "resize" -> PhotoMarkEdits.resize(mark, point)
                                                "rotate" -> PhotoMarkEdits.rotate(mark, delta.x / rect.width * 180f)
                                                else -> PhotoMarkEdits.move(mark, delta.x / rect.width, delta.y / rect.height)
                                            }
                                            marks = next
                                        }
                                        DrawingTool.ERASER -> {
                                            val segment = rect.clipSegment(rawEraserPosition ?: previous, at)
                                            if (segment != null) {
                                                if (active.isNotEmpty() && active.last() != segment.first) flushErasePath()
                                                appendErase(segment.first); appendErase(segment.second)
                                            }
                                            if (!within) flushErasePath()
                                            drawingPointer = point.takeIf { within }
                                            rawEraserPosition = at
                                        }
                                        else -> if (inside && active.isNotEmpty()) {
                                            drawingPointer = point.takeIf { within }
                                            if (within && active.last() != point) {
                                                active = if (tool.kind in listOf(PhotoMarkKind.PEN,
                                                    PhotoMarkKind.MARKER, PhotoMarkKind.NEON))
                                                    (active + point).take(900)
                                                else listOf(active.first(), point)
                                            }
                                        }
                                    }
                                    previous = at
                                    pointer.consume()
                                    if (!pointer.pressed) {
                                        if (active.isNotEmpty() && tool.kind != null && marks.size < PhotoDrawing.MAX_MARKS) {
                                            val brush = tool.kind in listOf(PhotoMarkKind.PEN, PhotoMarkKind.MARKER,
                                                PhotoMarkKind.NEON, PhotoMarkKind.ERASER)
                                            if (brush || moved) marks = marks + PhotoMark(tool.kind!!, active.take(900),
                                                color, thickness.coerceIn(PhotoDrawing.MIN_BRUSH_THICKNESS,
                                                    if (tool == DrawingTool.ERASER) PhotoDrawing.MAX_ERASER_THICKNESS
                                                    else PhotoDrawing.MAX_BRUSH_THICKNESS))
                                        }
                                        push(before)
                                        committed = true
                                        break
                                    }
                                }
                            } finally {
                                if (!committed) rollback()
                                active = emptyList(); drawingPointer = null; rawEraserPosition = null
                            }
                        }
                    }) {
                    if (viewport.width > 0 && viewport.height > 0) {
                        val rect = viewTransform.rect(photoCanvasRect(size.width, size.height, preview.width, preview.height))
                        val canvas = drawContext.canvas.nativeCanvas
                        val save = canvas.save()
                        canvas.clipRect(0f, 0f, size.width, size.height)
                        canvas.translate(rect.x, rect.y)
                        canvas.scale(rect.width / preview.width, rect.height / preview.height)
                        val current = if (active.isNotEmpty() && tool.kind != null &&
                            marks.size < PhotoDrawing.MAX_MARKS)
                            marks + PhotoMark(tool.kind!!, active.take(900), color, thickness)
                            else marks
                        canvas.clipRect(0f, 0f, preview.width.toFloat(), preview.height.toFloat())
                        canvas.drawBitmap(preview, null, android.graphics.RectF(0f, 0f,
                            preview.width.toFloat(), preview.height.toFloat()), AndroidPaint(AndroidPaint.FILTER_BITMAP_FLAG))
                        PhotoDrawing.draw(canvas, preview.width, preview.height, current)
                        if (textLayers.isNotEmpty()) {
                            TextLayerRenderer.draw(context, canvas, preview.width, preview.height,
                                textLayers, includeAll = true, fitInside = fitInside)
                        }
                        if (tool == DrawingTool.SELECT && selected in marks.indices) {
                            val bounds = PhotoMarkEdits.bounds(marks[selected])
                            val stroke = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                color = AndroidColor.WHITE; style = AndroidPaint.Style.STROKE
                                strokeWidth = min(preview.width, preview.height) * .003f
                                pathEffect = android.graphics.DashPathEffect(floatArrayOf(14f, 8f), 0f)
                            }
                            canvas.drawRect(bounds.left * preview.width, bounds.top * preview.height,
                                bounds.right * preview.width, bounds.bottom * preview.height, stroke)
                            val handle = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                color = AndroidColor.YELLOW
                                style = AndroidPaint.Style.FILL
                            }
                            val radius = min(preview.width, preview.height) * .012f
                            canvas.drawCircle(bounds.right * preview.width,
                                bounds.bottom * preview.height, radius, handle)
                            canvas.drawCircle(bounds.right * preview.width,
                                bounds.top * preview.height, radius, handle)
                        }
                        canvas.restoreToCount(save)
                        val cursor=drawingPointer
                        if (tool.kind != null && cursor!=null && marks.size<PhotoDrawing.MAX_MARKS) {
                            val point = cursor
                            val px = rect.x + point.x * rect.width
                            val py = rect.y + point.y * rect.height
                            val radius = (min(preview.width, preview.height) * thickness)
                                .coerceAtLeast(1f) * rect.width / preview.width / 2f
                            val outline = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                color = AndroidColor.WHITE
                                style = AndroidPaint.Style.STROKE
                                strokeWidth = 1.5.dp.toPx()
                            }
                            if (tool == DrawingTool.ERASER) canvas.drawCircle(px, py, radius, outline)
                            // Render the same in-progress composition in a clipped 2.5x loupe.
                            // It is display-only, uses the existing preview bitmap and never exports.
                            val lensW = min(132.dp.toPx(), size.width * .44f)
                            val lensH = min(94.dp.toPx(), size.height * .35f)
                            val margin = 8.dp.toPx()
                            val lensX = if (px < size.width / 2f)
                                size.width - lensW - margin else margin
                            val lensY = if (py < size.height / 2f)
                                size.height - lensH - margin else margin
                            val lens = android.graphics.RectF(lensX, lensY, lensX + lensW, lensY + lensH)
                            val lensSave = canvas.save()
                            canvas.clipRect(lens)
                            canvas.drawColor(AndroidColor.BLACK)
                            canvas.translate(lens.centerX(), lens.centerY())
                            val zoom = rect.width / preview.width * 2.5f
                            canvas.scale(zoom, zoom)
                            canvas.translate(-point.x * preview.width, -point.y * preview.height)
                            canvas.clipRect(0f, 0f, preview.width.toFloat(), preview.height.toFloat())
                            canvas.drawBitmap(preview, null, android.graphics.RectF(0f, 0f,
                                preview.width.toFloat(), preview.height.toFloat()), AndroidPaint(AndroidPaint.FILTER_BITMAP_FLAG))
                            PhotoDrawing.draw(canvas, preview.width, preview.height, current)
                            if (textLayers.isNotEmpty()) TextLayerRenderer.draw(context, canvas,
                                preview.width, preview.height, textLayers, includeAll = true, fitInside = fitInside)
                            canvas.restoreToCount(lensSave)
                            canvas.drawRoundRect(lens, 6.dp.toPx(), 6.dp.toPx(), outline)
                            canvas.drawCircle(lens.centerX(), lens.centerY(), if (tool == DrawingTool.ERASER)
                                radius * 2.5f else 3.dp.toPx(), outline)
                        }
                    }
                }
            }
            if (panelOpen) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp)
                    .clip(RoundedCornerShape(19.dp)).background(Color(0xFF222226))
                    .padding(horizontal = 15.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(if (tool == DrawingTool.ERASER) "Размер ластика" else "Толщина",
                            color = Color.White, fontSize = 12.sp)
                        val maximumThickness = if (tool == DrawingTool.ERASER)
                            PhotoDrawing.MAX_ERASER_THICKNESS else PhotoDrawing.MAX_BRUSH_THICKNESS
                        EditorSlider(thickness.coerceIn(PhotoDrawing.MIN_BRUSH_THICKNESS,
                            maximumThickness), { next ->
                            thickness = next
                            sizes[tool] = next
                            if (selected in marks.indices) {
                                if (thicknessBefore == null) thicknessBefore = marks
                                val updated = marks.toMutableList()
                                updated[selected] = updated[selected].copy(thickness = next)
                                marks = updated
                            }
                        }, modifier = Modifier.fillMaxWidth(),
                            valueRange = PhotoDrawing.MIN_BRUSH_THICKNESS..maximumThickness,
                            onValueChangeFinished = {
                                thicknessBefore?.let(::push)
                                thicknessBefore = null
                            })
                    }
                    // Size indicator is proportional to the actual brush footprint
                    // at the current fitted preview scale, not an arbitrary percentage.
                    val previewRect = if (viewport.width > 0 && viewport.height > 0)
                        viewTransform.rect(photoCanvasRect(viewport.width.toFloat(), viewport.height.toFloat(),
                            preview.width, preview.height)) else null
                    val diameterPx = if (previewRect != null)
                        thickness * min(preview.width, preview.height) *
                            (previewRect.width / preview.width) else 8f
                    val diameterDp = with(density) { diameterPx.toDp().coerceIn(5.dp, 64.dp) }
                    Box(Modifier.fillMaxWidth().height(68.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(diameterDp)
                            .border(2.dp, editorYellow, CircleShape))
                    }
                    if (tool != DrawingTool.ERASER) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        quickColors.forEach { option ->
                            Surface(onClick = {
                                color = option
                                if (selected in marks.indices) replaceSelected { it.copy(color = option) }
                            }, shape = CircleShape,
                                modifier = Modifier.size(if (color == option) 35.dp else 30.dp),
                                color = Color(option),
                                border = if (color == option) androidx.compose.foundation.BorderStroke(
                                    2.dp, editorYellow) else null) {}
                        }
                        IconButton(onClick = { paletteOpen = true }) {
                            Icon(Icons.Rounded.Palette, "Расширенная палитра",
                                tint = Color.White)
                        }
                    }
                    if (tool == DrawingTool.SELECT && selectedMark != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            OutlinedButton(onClick = {
                                replaceSelected { PhotoMarkEdits.rotate(it, -15f) }
                            }) { Text("↶ 15°") }
                            OutlinedButton(onClick = {
                                replaceSelected { PhotoMarkEdits.rotate(it, 15f) }
                            }) { Text("15° ↷") }
                            OutlinedButton(onClick = {
                                if (selected in marks.indices) {
                                    change(marks.filterIndexed { index, _ -> index != selected })
                                    selected = -1
                                }
                            }) { Text("Удалить") }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(80.dp).horizontalScroll(rememberScrollState())
                .padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                DrawingTool.entries.forEach { option ->
                    val selectedTool = tool == option
                    val icon = when (option) {
                        DrawingTool.PEN -> Icons.Rounded.Edit
                        DrawingTool.MARKER -> Icons.Rounded.BorderColor
                        DrawingTool.NEON -> Icons.Rounded.AutoAwesome
                        DrawingTool.ERASER -> Icons.Rounded.AutoFixNormal
                        DrawingTool.SELECT -> Icons.Rounded.OpenWith
                        DrawingTool.LINE -> Icons.Rounded.HorizontalRule
                        DrawingTool.RECTANGLE -> Icons.Rounded.CropSquare
                        DrawingTool.OVAL -> Icons.Rounded.RadioButtonUnchecked
                        DrawingTool.ARROW -> Icons.Rounded.NorthEast
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(67.dp)) {
                        Surface(
                            onClick = {
                                if (tool == option) panelOpen = !panelOpen
                                else {
                                    sizes[tool] = thickness
                                    tool = option
                                    val maximum = if (option == DrawingTool.ERASER)
                                        PhotoDrawing.MAX_ERASER_THICKNESS else PhotoDrawing.MAX_BRUSH_THICKNESS
                                    thickness = (sizes[option] ?: .008f).coerceIn(
                                        PhotoDrawing.MIN_BRUSH_THICKNESS, maximum)
                                    panelOpen = false
                                }
                                paletteOpen = false
                                selected = -1
                            }, shape = RoundedCornerShape(14.dp),
                            color = if (selectedTool) editorYellow else Color(0xFF29292E),
                            modifier = Modifier.size(52.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(icon, contentDescription = option.label, modifier = Modifier.size(29.dp),
                                    tint = if (selectedTool) Color.Black else
                                        when (option) {
                                            DrawingTool.MARKER -> Color(0xFFFA8D9C)
                                            DrawingTool.NEON -> editorYellow
                                            DrawingTool.ERASER -> Color(0xFF9AD8FF)
                                            else -> Color.White
                                        })
                            }
                        }
                        Text(option.label, color = Color.LightGray, fontSize = 10.sp, maxLines = 1)
                    }
                }
            }
        }
    }
    if (paletteOpen && tool != DrawingTool.ERASER) {
        AlertDialog(onDismissRequest = { paletteOpen = false },
            title = { Text("Палитра") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val shades = listOf(AndroidColor.WHITE, 0xFFDDDDDD.toInt(),
                        0xFFAAAAAA.toInt(), 0xFF777777.toInt(), 0xFF444444.toInt(),
                        AndroidColor.BLACK)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        shades.forEach { sample ->
                            Surface(onClick = {
                                color = sample
                                if (selected in marks.indices) replaceSelected { it.copy(color = sample) }
                                paletteOpen = false
                            }, shape = CircleShape, modifier = Modifier.size(34.dp), color = Color(sample)) {}
                        }
                    }
                    repeat(6) { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(10) { col ->
                                val sample = AndroidColor.HSVToColor(floatArrayOf(
                                    col * 36f, (.38f + row * .12f).coerceAtMost(1f), 1f))
                                Surface(onClick = {
                                    color = sample
                                    if (selected in marks.indices) replaceSelected { it.copy(color = sample) }
                                    paletteOpen = false
                                }, shape = RoundedCornerShape(3.dp),
                                    modifier = Modifier.size(23.dp), color = Color(sample)) {}
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { paletteOpen = false }) { Text("Готово") } })
    }
}
