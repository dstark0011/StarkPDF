package com.starkpdf.viewer.pdf

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.provider.OpenableColumns
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Page size in PDF points (1/72 inch). */
data class PageSize(val width: Int, val height: Int)

/** One search match: a page and the highlight rectangles (in PDF points) that cover it. */
data class SearchHit(val page: Int, val rects: List<RectF>)

class PasswordRequiredException : Exception("This PDF is password protected")
class PasswordUnsupportedException : Exception(
    "This PDF is password protected. Opening protected PDFs needs Android 12+ with the latest system updates."
)

/** Feature detection for the newer PdfRenderer APIs (search, passwords). */
object PdfSupport {
    /** Search and password support arrived in PdfRenderer with SDK extension S 13 (Android 15, and updated Android 12+). */
    val modern: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && runCatching {
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13
        }.getOrDefault(false)
    }
}

/**
 * An open PDF. All PdfRenderer access happens on one dedicated thread, because the
 * renderer is not thread safe. Rendered pages are kept in a memory-bounded LRU cache.
 */
class PdfDoc private constructor(
    val uri: Uri,
    val name: String,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    val pageSizes: List<PageSize>,
) : Closeable {

    val pageCount: Int get() = pageSizes.size

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pdf-render").apply { priority = Thread.NORM_PRIORITY + 1 }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile
    private var closed = false

    private val cache = object : LruCache<Long, Bitmap>(cacheBytes()) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount
    }

    private fun key(index: Int, width: Int): Long = (index.toLong() shl 32) or width.toLong()

    /** The sharpest bitmap already rendered for [index], if any. Never blocks. */
    fun peek(index: Int): Bitmap? =
        cache.snapshot().entries
            .filter { (it.key shr 32).toInt() == index }
            .maxByOrNull { it.value.width }
            ?.value

    /** Renders page [index] at [widthPx] pixels wide. Cached; cancellable while queued. */
    suspend fun render(index: Int, widthPx: Int, useCache: Boolean = true): Bitmap {
        val k = key(index, widthPx)
        if (useCache) cache.get(k)?.let { return it }
        return withContext(dispatcher) {
            if (closed) throw CancellationException("Document closed")
            if (useCache) cache.get(k)?.let { return@withContext it }
            val page = renderer.openPage(index)
            try {
                val scale = widthPx.toFloat() / page.width
                val heightPx = (page.height * scale).roundToInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                val matrix = Matrix().apply { setScale(scale, scale) }
                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                if (useCache) cache.put(k, bitmap)
                bitmap
            } finally {
                page.close()
            }
        }
    }

    /** Full-text search across all pages. Requires [PdfSupport.modern]. */
    @SuppressLint("NewApi")
    suspend fun search(query: String): List<SearchHit> {
        if (query.isBlank() || !PdfSupport.modern) return emptyList()
        return withContext(dispatcher) {
            val hits = ArrayList<SearchHit>()
            for (i in 0 until pageCount) {
                ensureActive()
                if (closed) throw CancellationException("Document closed")
                val page = renderer.openPage(i)
                try {
                    for (match in page.searchText(query)) {
                        hits += SearchHit(i, match.bounds.map { RectF(it) })
                    }
                } finally {
                    page.close()
                }
            }
            hits
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        cache.evictAll()
        executor.execute {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
        executor.shutdown()
    }

    companion object {
        private fun cacheBytes(): Int =
            (Runtime.getRuntime().maxMemory() / 4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        /**
         * Opens [uri]. Throws [PasswordRequiredException] if a password is needed,
         * [PasswordUnsupportedException] if the device cannot open protected files,
         * or IOException for unreadable / corrupt files.
         */
        suspend fun open(context: Context, uri: Uri, password: String? = null): PdfDoc =
            withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val name = displayName(resolver, uri)
                var pfd = resolver.openFileDescriptor(uri, "r")
                    ?: throw FileNotFoundException("Could not open file")

                // PdfRenderer needs a seekable file. Some providers (mail, cloud) hand out
                // pipes, so copy those to a private cache file first.
                if (pfd.statSize < 0) {
                    runCatching { pfd.close() }
                    val copy = File(context.cacheDir, "stream-${uri.toString().hashCode()}.pdf")
                    resolver.openInputStream(uri)?.use { input ->
                        copy.outputStream().use { input.copyTo(it) }
                    } ?: throw FileNotFoundException("Could not read file")
                    pfd = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
                }

                val renderer = try {
                    createRenderer(pfd, password)
                } catch (e: SecurityException) {
                    runCatching { pfd.close() }
                    throw if (PdfSupport.modern) PasswordRequiredException() else PasswordUnsupportedException()
                } catch (e: Exception) {
                    runCatching { pfd.close() }
                    throw if (e is IOException) e else IOException(e.message, e)
                }

                val sizes = try {
                    List(renderer.pageCount) { i ->
                        val page = renderer.openPage(i)
                        try {
                            PageSize(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
                        } finally {
                            page.close()
                        }
                    }
                } catch (e: Exception) {
                    runCatching { renderer.close() }
                    runCatching { pfd.close() }
                    throw IOException("This PDF could not be read", e)
                }
                if (sizes.isEmpty()) {
                    runCatching { renderer.close() }
                    runCatching { pfd.close() }
                    throw IOException("This PDF has no pages")
                }
                PdfDoc(uri, name, pfd, renderer, sizes)
            }

        @SuppressLint("NewApi")
        private fun createRenderer(pfd: ParcelFileDescriptor, password: String?): PdfRenderer =
            if (password != null && PdfSupport.modern) {
                PdfRenderer(pfd, LoadParams.Builder().setPassword(password).build())
            } else {
                PdfRenderer(pfd)
            }

        fun displayName(resolver: ContentResolver, uri: Uri): String {
            val fromProvider = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            return fromProvider?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "Document.pdf"
        }
    }
}
