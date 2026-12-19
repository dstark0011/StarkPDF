package com.starkpdf.viewer

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.starkpdf.viewer.data.RecentDoc
import com.starkpdf.viewer.data.RecentsRepository
import com.starkpdf.viewer.pdf.PasswordRequiredException
import com.starkpdf.viewer.pdf.PdfDoc
import com.starkpdf.viewer.pdf.SearchHit
import com.starkpdf.viewer.sign.PdfSigner
import com.starkpdf.viewer.sign.Stamp
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateListOf
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

data class PasswordPrompt(val uri: Uri, val persist: Boolean, val wrongPassword: Boolean)

class MainViewModel(private val app: Application) : AndroidViewModel(app) {

    val recents = RecentsRepository(app)

    var doc by mutableStateOf<PdfDoc?>(null)
        private set
    var startPage by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var passwordPrompt by mutableStateOf<PasswordPrompt?>(null)
    var nightMode by mutableStateOf(recents.nightMode)
        private set

    // Search state
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<SearchHit>>(emptyList())
        private set
    var searchIndex by mutableIntStateOf(-1)
        private set
    var searching by mutableStateOf(false)
        private set
    val activeHit: SearchHit? get() = searchResults.getOrNull(searchIndex)

    // Signing state
    var signature by mutableStateOf<Bitmap?>(null)
        private set
    val stamps = mutableStateListOf<Stamp>()
    private var docPassword: String? = null
    private val signatureFile get() = File(app.filesDir, "signature.png")

    private var openJob: Job? = null
    private var searchJob: Job? = null

    fun open(uri: Uri, persist: Boolean, password: String? = null) {
        openJob?.cancel()
        openJob = viewModelScope.launch {
            loading = true
            if (persist) {
                runCatching {
                    app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            try {
                val newDoc = PdfDoc.open(app, uri, password)
                clearSearch()
                stamps.clear()
                docPassword = password
                doc?.close()
                val key = uri.toString()
                val previous = recents.get(key)
                startPage = (previous?.page ?: 0).coerceIn(0, newDoc.pageCount - 1)
                doc = newDoc
                passwordPrompt = null
                recents.upsert(
                    RecentDoc(
                        uri = key,
                        name = newDoc.name,
                        page = startPage,
                        pageCount = newDoc.pageCount,
                        lastOpened = System.currentTimeMillis(),
                        thumb = previous?.thumb,
                    )
                )
                if (previous?.thumb == null) launch { makeThumbnail(newDoc, key) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PasswordRequiredException) {
                passwordPrompt = PasswordPrompt(uri, persist, wrongPassword = password != null)
            } catch (e: FileNotFoundException) {
                message = "That file is no longer available."
                recents.remove(uri.toString())
            } catch (e: SecurityException) {
                message = "StarkPDF no longer has permission to open that file. Please open it again."
                recents.remove(uri.toString())
            } catch (e: Exception) {
                message = e.message?.takeIf { it.isNotBlank() } ?: "This file could not be opened."
            } finally {
                loading = false
            }
        }
    }

    private suspend fun makeThumbnail(doc: PdfDoc, key: String) {
        runCatching {
            val bmp = doc.render(0, 240, useCache = false)
            val file = recents.thumbFile(key)
            withContext(Dispatchers.IO) {
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            }
            recents.setThumb(key, file.absolutePath)
        }
    }

    fun onPageChanged(page: Int) {
        doc?.let { recents.updatePage(it.uri.toString(), page) }
    }

    fun closeDoc() {
        stamps.clear()
        searchJob?.cancel()
        clearSearch()
        doc?.close()
        doc = null
    }

    fun toggleNightMode() {
        nightMode = !nightMode
        recents.nightMode = nightMode
    }

    fun search(query: String) {
        val d = doc ?: return
        searchJob?.cancel()
        searchQuery = query
        if (query.isBlank()) {
            searchResults = emptyList(); searchIndex = -1; return
        }
        searchJob = viewModelScope.launch {
            searching = true
            try {
                val hits = d.search(query.trim())
                searchResults = hits
                searchIndex = if (hits.isEmpty()) -1 else 0
                if (hits.isEmpty()) message = "No matches for \"${query.trim()}\""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Search failed: ${e.message}"
            } finally {
                searching = false
            }
        }
    }

    fun nextHit() {
        if (searchResults.isNotEmpty()) searchIndex = (searchIndex + 1) % searchResults.size
    }

    fun previousHit() {
        if (searchResults.isNotEmpty()) searchIndex = (searchIndex - 1 + searchResults.size) % searchResults.size
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchQuery = ""
        searchResults = emptyList()
        searchIndex = -1
        searching = false
    }

    /** The signature saved from last time, if any. */
    suspend fun loadSavedSignature(): Bitmap? = withContext(Dispatchers.IO) {
        signatureFile.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
    }

    fun useSignature(bitmap: Bitmap, isNew: Boolean) {
        signature = bitmap
        if (isNew) viewModelScope.launch(Dispatchers.IO) {
            runCatching { signatureFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    fun addStamp(stamp: Stamp) {
        stamps += stamp
    }

    fun undoStamp() {
        if (stamps.isNotEmpty()) stamps.removeAt(stamps.lastIndex)
    }

    fun discardStamps() = stamps.clear()

    /** Suggested file name for the signed copy. */
    fun signedFileName(): String {
        val name = doc?.name ?: "Document.pdf"
        return name.removeSuffix(".pdf").removeSuffix(".PDF") + " (signed).pdf"
    }

    /** Writes the signed copy to [destination] and opens it. */
    fun saveSigned(destination: Uri) {
        val d = doc ?: return
        val sig = signature ?: return
        val placed = stamps.toList()
        if (placed.isEmpty()) return
        viewModelScope.launch {
            loading = true
            try {
                PdfSigner.writeSignedCopy(app, d.uri, destination, sig, placed, docPassword)
                stamps.clear()
                message = "Signed copy saved"
                open(destination, persist = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Couldn't save the signed copy: ${e.message ?: "unknown error"}"
            } finally {
                loading = false
            }
        }
    }

    override fun onCleared() {
        doc?.close()
    }
}
