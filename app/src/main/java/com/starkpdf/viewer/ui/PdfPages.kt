package com.starkpdf.viewer.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.starkpdf.viewer.pdf.PageSize
import com.starkpdf.viewer.pdf.PdfDoc
import com.starkpdf.viewer.pdf.SearchHit
import com.starkpdf.viewer.sign.Stamp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 6f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val MAX_RENDER_PIXELS = 12_000_000f
private const val MAX_RENDER_WIDTH = 4096f

/**
 * Scroll, zoom and pan state for the continuous page list.
 *
 * Vertical position lives in [listState]; horizontal pan is [panX] (always <= 0).
 * Zoom is applied by laying pages out wider, so text stays crisp once re-rendered
 * at [settledZoom] after a gesture ends.
 */
@Stable
class PdfViewState(val listState: LazyListState) {
    var zoom by mutableFloatStateOf(1f)
        private set
    var settledZoom by mutableFloatStateOf(1f)
        private set
    var panX by mutableFloatStateOf(0f)
        private set

    /** Bumps on every user scroll so the fast scroller can show itself. */
    var interaction by mutableIntStateOf(0)
        private set

    internal var viewportWidth = 0
    internal var viewportHeight = 0
    private var flingJob: Job? = null

    private fun minPan() = min(0f, viewportWidth - viewportWidth * zoom)

    fun panBy(delta: Offset) {
        panX = (panX + delta.x).coerceIn(minPan(), 0f)
        if (delta.y != 0f) listState.dispatchRawDelta(-delta.y)
        interaction++
    }

    fun zoomBy(factor: Float, focus: Offset) {
        val newZoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val f = newZoom / zoom
        if (f == 1f) return
        // Keep the point under the fingers fixed. Every item scales by exactly f,
        // so the content distance from the first visible item's top scales by f too.
        val dy = (focus.y + listState.firstVisibleItemScrollOffset) * (f - 1f)
        zoom = newZoom
        panX = (focus.x - (focus.x - panX) * f).coerceIn(minPan(), 0f)
        listState.dispatchRawDelta(dy)
        interaction++
    }

    fun settle() {
        settledZoom = zoom
    }

    suspend fun animateZoomTo(target: Float, focus: Offset) {
        stopFling()
        animate(zoom, target, animationSpec = tween(220)) { value, _ ->
            zoomBy(value / zoom, focus)
        }
        settle()
    }

    suspend fun toggleZoom(focus: Offset) =
        animateZoomTo(if (zoom > 1.05f) 1f else DOUBLE_TAP_ZOOM, focus)

    suspend fun resetZoom() =
        animateZoomTo(1f, Offset(viewportWidth / 2f, viewportHeight / 2f))

    fun stopFling() {
        flingJob?.cancel()
    }

    fun fling(scope: CoroutineScope, velocity: Velocity, decay: DecayAnimationSpec<Float>) {
        flingJob?.cancel()
        flingJob = scope.launch {
            launch {
                listState.scroll {
                    var last = 0f
                    AnimationState(0f, -velocity.y).animateDecay(decay) {
                        val delta = value - last
                        last = value
                        val consumed = scrollBy(delta)
                        interaction++
                        if (abs(delta - consumed) > 0.5f) cancelAnimation()
                    }
                }
            }
            if (zoom > 1f) launch {
                var last = 0f
                AnimationState(0f, velocity.x).animateDecay(decay) {
                    val delta = value - last
                    last = value
                    val before = panX
                    panX = (panX + delta).coerceIn(minPan(), 0f)
                    if (panX == before && delta != 0f) cancelAnimation()
                }
            }
        }
    }

    suspend fun goToPage(index: Int) {
        stopFling()
        listState.scrollToItem(index.coerceAtLeast(0))
        interaction++
    }

    /** Scrolls so a search hit sits in the upper third of the screen. */
    suspend fun reveal(hit: SearchHit, page: PageSize) {
        stopFling()
        val rect = hit.rects.firstOrNull() ?: return goToPage(hit.page)
        val scale = viewportWidth * zoom / page.width
        val y = rect.top * scale
        listState.scrollToItem(hit.page, (y - viewportHeight / 3f).roundToInt().coerceAtLeast(0))
        panX = (viewportWidth / 2f - rect.centerX() * scale).coerceIn(minPan(), 0f)
    }

    /** The page crossing the middle of the screen. */
    fun currentPage(): Int {
        val info = listState.layoutInfo
        val items = info.visibleItemsInfo
        if (items.isEmpty()) return listState.firstVisibleItemIndex
        if (!listState.canScrollForward) return items.last().index
        val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
        return items.lastOrNull { it.offset <= mid }?.index ?: items.first().index
    }

    /**
     * Converts a rectangle on screen into a [Stamp] on the page under its centre,
     * as fractions of that page. Returns null if no page is under it.
     */
    fun stampFor(rect: Rect, sizes: List<PageSize>): Stamp? {
        val items = listState.layoutInfo.visibleItemsInfo
        if (items.isEmpty()) return null
        val cy = rect.center.y
        val item = items.firstOrNull { cy >= it.offset && cy < it.offset + it.size }
            ?: items.minBy { abs(it.offset + it.size / 2f - cy) }
        val size = sizes[item.index]
        val pageW = viewportWidth * zoom
        val pageH = pageW * size.height / size.width
        val left = panX.coerceIn(minPan(), 0f)
        val w = (rect.width / pageW).coerceIn(0.01f, 1f)
        val h = (rect.height / pageH).coerceIn(0.01f, 1f)
        val x = ((rect.left - left) / pageW).coerceIn(0f, 1f - w)
        val y = ((rect.top - item.offset) / pageH).coerceIn(0f, 1f - h)
        return Stamp(item.index, x, y, w, h)
    }

    /** 0..1 scroll position through the document, for the fast scroller. */
    fun scrollFraction(pageCount: Int): Float {
        if (pageCount <= 1) return 0f
        val first = listState.layoutInfo.visibleItemsInfo.firstOrNull() ?: return 0f
        val progress = first.index + (-first.offset).toFloat() / first.size.coerceAtLeast(1)
        return (progress / (pageCount - 1)).coerceIn(0f, 1f)
    }
}

private val InvertFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)
private val HitColor = Color(0x66FFD54F)
private val ActiveHitColor = Color(0x99FF6D00)

@Composable
fun PdfPages(
    doc: PdfDoc,
    state: PdfViewState,
    nightMode: Boolean,
    hits: List<SearchHit>,
    activeHit: SearchHit?,
    backgroundColor: Color,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    stamps: List<Stamp> = emptyList(),
    signature: ImageBitmap? = null,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 6.dp.toPx() }
    val decay = rememberSplineBasedDecay<Float>()
    val scope = rememberCoroutineScope()
    val hitsByPage = remember(hits) { hits.groupBy { it.page } }
    val stampsByPage = remember(stamps.toList()) { stamps.groupBy { it.page } }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clipToBounds()
            .pointerInput(state) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { pos -> scope.launch { state.toggleZoom(pos) } },
                )
            }
            .pointerInput(state) { pageGestures(state, decay, scope) }
    ) {
        val vw = constraints.maxWidth
        val vh = constraints.maxHeight
        state.viewportWidth = vw
        state.viewportHeight = vh
        val renderZoom = state.settledZoom

        LazyColumn(
            state = state.listState,
            userScrollEnabled = false,
            modifier = Modifier.fillMaxSize(),
        ) {
            items(count = doc.pageCount, key = { it }) { index ->
                val size = doc.pageSizes[index]
                Box(Modifier.pageLayout(state, size, gapPx)) {
                    PdfPageImage(
                        doc = doc,
                        index = index,
                        renderWidth = renderWidth(vw, renderZoom, size),
                        nightMode = nightMode,
                        hits = hitsByPage[index],
                        activeHit = activeHit?.takeIf { it.page == index },
                        stamps = stampsByPage[index],
                        signature = signature,
                    )
                }
            }
        }
    }
}

/** Lays a page out at (viewport width x zoom), shifted by the horizontal pan. */
private fun Modifier.pageLayout(state: PdfViewState, size: PageSize, gap: Float) =
    layout { measurable, constraints ->
        val viewport = constraints.maxWidth
        val zoom = state.zoom
        val width = (viewport * zoom).roundToInt().coerceAtLeast(1)
        val height = (width.toFloat() * size.height / size.width).roundToInt().coerceAtLeast(1)
        val spacing = (gap * zoom).roundToInt()
        val placeable = measurable.measure(Constraints.fixed(width, height))
        val x = state.panX.coerceIn(min(0f, (viewport - width).toFloat()), 0f).roundToInt()
        layout(viewport, height + spacing) { placeable.place(x, 0) }
    }

private fun renderWidth(viewport: Int, zoom: Float, size: PageSize): Int {
    val aspect = size.height.toFloat() / size.width
    val byPixels = sqrt(MAX_RENDER_PIXELS / aspect)
    return min(viewport * zoom, min(byPixels, MAX_RENDER_WIDTH)).roundToInt().coerceAtLeast(1)
}

@Composable
private fun PdfPageImage(
    doc: PdfDoc,
    index: Int,
    renderWidth: Int,
    nightMode: Boolean,
    hits: List<SearchHit>?,
    activeHit: SearchHit?,
    stamps: List<Stamp>?,
    signature: ImageBitmap?,
) {
    var bitmap by remember(doc, index) { mutableStateOf(doc.peek(index)) }
    LaunchedEffect(doc, index, renderWidth) {
        try {
            bitmap = doc.render(index, renderWidth)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Leave the previous (or blank) page; a broken page shouldn't take down the viewer.
        }
    }
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    val pageSize = doc.pageSizes[index]
    val pageColor = if (nightMode) Color.Black else Color.White

    Canvas(Modifier.fillMaxSize()) {
        drawRect(pageColor)
        image?.let {
            drawImage(
                image = it,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                colorFilter = if (nightMode) InvertFilter else null,
            )
        }
        if (stamps != null && signature != null) {
            for (st in stamps) {
                drawImage(
                    image = signature,
                    dstOffset = IntOffset((st.x * size.width).roundToInt(), (st.y * size.height).roundToInt()),
                    dstSize = IntSize((st.width * size.width).roundToInt(), (st.height * size.height).roundToInt()),
                )
            }
        }
        if (hits != null) {
            val s = size.width / pageSize.width
            for (hit in hits) {
                val color = if (hit == activeHit) ActiveHitColor else HitColor
                for (r in hit.rects) {
                    drawRect(color, Offset(r.left * s, r.top * s), Size(r.width() * s, r.height() * s))
                }
            }
        }
    }
}

/** One-finger pan with fling, two-finger pinch zoom. Taps are left for detectTapGestures. */
private suspend fun PointerInputScope.pageGestures(
    state: PdfViewState,
    decay: DecayAnimationSpec<Float>,
    scope: CoroutineScope,
) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        state.stopFling()
        val tracker = VelocityTracker()
        tracker.addPointerInputChange(down)
        var dragging = false
        var multiTouch = false
        var travelled = Offset.Zero

        while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.count { it.pressed }
            if (pressed == 0) break
            if (pressed > 1) multiTouch = true

            val zoomChange = event.calculateZoom()
            val pan = event.calculatePan()
            if (!dragging) {
                travelled += pan
                if (multiTouch || travelled.getDistance() > slop) dragging = true
            }
            if (dragging) {
                if (zoomChange != 1f) state.zoomBy(zoomChange, event.calculateCentroid(useCurrent = true))
                if (pan != Offset.Zero) state.panBy(pan)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
            event.changes.firstOrNull { it.id == down.id && it.pressed }?.let { tracker.addPointerInputChange(it) }
        }

        if (multiTouch) {
            state.settle()
        } else if (dragging) {
            state.fling(scope, tracker.calculateVelocity(), decay)
        }
    }
}
