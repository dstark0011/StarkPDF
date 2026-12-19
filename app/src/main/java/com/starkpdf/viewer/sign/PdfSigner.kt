package com.starkpdf.viewer.sign

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException

/**
 * A signature placed on a page. Coordinates are fractions (0..1) of the page as it is
 * displayed (top-left origin, after the page's /Rotate is applied).
 */
data class Stamp(val page: Int, val x: Float, val y: Float, val width: Float, val height: Float)

object PdfSigner {

    /**
     * Copies [source] to [destination] with [signature] drawn at each of [stamps].
     * The original page content is kept as-is (text stays selectable and sharp);
     * the signature is added as a transparent image on top.
     */
    suspend fun writeSignedCopy(
        context: Context,
        source: Uri,
        destination: Uri,
        signature: Bitmap,
        stamps: List<Stamp>,
        password: String? = null,
    ) = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val resolver = context.contentResolver
        val input = resolver.openInputStream(source) ?: throw FileNotFoundException("Could not read the original PDF")
        val document = try {
            input.use { PDDocument.load(it, password ?: "", MemoryUsageSetting.setupMixed(64L * 1024 * 1024)) }
        } catch (e: InvalidPasswordException) {
            throw IOException("Signing password-protected PDFs isn't supported yet.")
        }
        document.use { doc ->
            if (doc.isEncrypted) doc.setAllSecurityToBeRemoved(true)
            val image = LosslessFactory.createFromImage(doc, signature)
            for (stamp in stamps) {
                if (stamp.page !in 0 until doc.numberOfPages) continue
                val page = doc.getPage(stamp.page)
                val crop = page.cropBox
                val rotation = ((page.rotation % 360) + 360) % 360
                val llx = crop.lowerLeftX
                val lly = crop.lowerLeftY
                val cw = crop.width
                val ch = crop.height
                // Displayed size of the page in points.
                val (dw, dh) = if (rotation == 90 || rotation == 270) ch to cw else cw to ch
                val x = stamp.x * dw
                val y = stamp.y * dh
                val w = stamp.width * dw
                val h = stamp.height * dh

                // Affine map from displayed coords (y down) to PDF user space (y up):
                // px = a*dx + c*dy + e ; py = b*dx + d*dy + f
                val (a, b, c, d) = when (rotation) {
                    90 -> listOf(0f, 1f, 1f, 0f)
                    180 -> listOf(-1f, 0f, 0f, 1f)
                    270 -> listOf(0f, -1f, -1f, 0f)
                    else -> listOf(1f, 0f, 0f, -1f)
                }
                val (e, f) = when (rotation) {
                    90 -> llx to lly
                    180 -> (llx + cw) to lly
                    270 -> (llx + cw) to (lly + ch)
                    else -> llx to (lly + ch)
                }
                // Image unit square -> displayed rect (upright), then -> PDF space.
                val matrix = Matrix(
                    a * w, b * w,
                    -c * h, -d * h,
                    a * x + c * (y + h) + e,
                    b * x + d * (y + h) + f,
                )
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.drawImage(image, matrix)
                }
            }
            val out = resolver.openOutputStream(destination, "wt")
                ?: throw FileNotFoundException("Could not write the signed copy")
            out.use { doc.save(it) }
        }
    }
}
