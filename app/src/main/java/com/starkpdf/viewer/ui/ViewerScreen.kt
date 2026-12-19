package com.starkpdf.viewer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.starkpdf.viewer.MainViewModel
import com.starkpdf.viewer.pdf.PdfDoc
import com.starkpdf.viewer.pdf.PdfSupport
import com.starkpdf.viewer.sign.SignatureDialog
import com.starkpdf.viewer.sign.SignaturePlacer
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.filled.Create
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(vm: MainViewModel, doc: PdfDoc, onOpenAnother: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(doc) {
        PdfViewState(LazyListState(firstVisibleItemIndex = vm.startPage))
    }
    var chromeVisible by remember { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }
    var showPad by remember { mutableStateOf(false) }
    var savedSignature by remember { mutableStateOf<Bitmap?>(null) }
    var placing by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val signatureImage = remember(vm.signature) { vm.signature?.asImageBitmap() }
    val saveSigned = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri -> if (uri != null) vm.saveSigned(uri) }
    val startSigning: () -> Unit = {
        scope.launch {
            savedSignature = vm.loadSavedSignature()
            showPad = true
        }
    }
    val currentPage by remember(state) { derivedStateOf { state.currentPage() } }

    // Remember the reading position.
    LaunchedEffect(state) {
        snapshotFlow { currentPage }.collectLatest { page ->
            delay(400)
            vm.onPageChanged(page)
        }
    }
    // Jump to the selected search match.
    val activeHit = vm.activeHit
    LaunchedEffect(activeHit) {
        activeHit?.let { state.reveal(it, doc.pageSizes[it.page]) }
    }

    KeepScreenOn()
    SystemBars(visible = chromeVisible || searchOpen)

    BackHandler {
        if (placing) {
            placing = false
        } else if (vm.stamps.isNotEmpty()) {
            confirmDiscard = true
        } else if (searchOpen) {
            searchOpen = false
            vm.clearSearch()
        } else {
            vm.closeDoc()
        }
    }

    val dark = isSystemInDarkTheme() || vm.nightMode
    Box(Modifier.fillMaxSize()) {
        PdfPages(
            doc = doc,
            state = state,
            nightMode = vm.nightMode,
            hits = vm.searchResults,
            activeHit = activeHit,
            backgroundColor = if (dark) Color(0xFF202020) else Color(0xFFE4E4E4),
            onTap = { chromeVisible = !chromeVisible },
            stamps = vm.stamps,
            signature = signatureImage,
        )

        FastScroller(
            state = state,
            pageCount = doc.pageCount,
            forceVisible = chromeVisible,
            modifier = Modifier.align(Alignment.CenterEnd),
        )

        AnimatedVisibility(
            visible = chromeVisible || searchOpen,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            if (searchOpen) {
                SearchBar(
                    vm = vm,
                    onClose = {
                        searchOpen = false
                        vm.clearSearch()
                    },
                )
            } else {
                var menuOpen by remember { mutableStateOf(false) }
                TopAppBar(
                    title = {
                        Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (vm.stamps.isNotEmpty()) confirmDiscard = true else vm.closeDoc() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = startSigning) {
                            Icon(Icons.Default.Create, contentDescription = "Sign")
                        }
                        IconButton(onClick = {
                            if (PdfSupport.modern) {
                                searchOpen = true
                            } else {
                                Toast.makeText(
                                    context,
                                    "Search needs Android 12+ with the latest system updates",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }) {
                            Icon(Icons.Default.Search, contentDescription = "Search")
                        }
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Sign…") },
                                onClick = { menuOpen = false; startSigning() },
                            )
                            DropdownMenuItem(
                                text = { Text("Go to page…") },
                                onClick = { menuOpen = false; showGoTo = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Night mode") },
                                trailingIcon = { Checkbox(checked = vm.nightMode, onCheckedChange = null) },
                                onClick = { vm.toggleNightMode() },
                            )
                            if (state.zoom > 1f) {
                                DropdownMenuItem(
                                    text = { Text("Fit to width") },
                                    onClick = { menuOpen = false; scope.launch { state.resetZoom() } },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Share") },
                                onClick = { menuOpen = false; PdfActions.share(context, doc.uri, doc.name) },
                            )
                            DropdownMenuItem(
                                text = { Text("Print") },
                                onClick = { menuOpen = false; PdfActions.print(context, doc.uri, doc.name) },
                            )
                            DropdownMenuItem(
                                text = { Text("Open another PDF") },
                                onClick = { menuOpen = false; onOpenAnother() },
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    ),
                )
            }
        }

        AnimatedVisibility(
            visible = chromeVisible && vm.stamps.isEmpty() && !placing,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Surface(
                onClick = { showGoTo = true },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ) {
                Text(
                    "${currentPage + 1} / ${doc.pageCount}",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }

    if (vm.stamps.isNotEmpty() && !placing) {
        Box(Modifier.fillMaxSize()) {
            SigningBar(
                count = vm.stamps.size,
                onUndo = { vm.undoStamp() },
                onAdd = { placing = true },
                onSave = { saveSigned.launch(vm.signedFileName()) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (placing && signatureImage != null) {
        SignaturePlacer(
            signature = signatureImage,
            onCancel = { placing = false },
            onPlace = { rect ->
                val stamp = state.stampFor(rect, doc.pageSizes)
                if (stamp != null) vm.addStamp(stamp)
                placing = false
            },
        )
    }

    if (showPad) {
        SignatureDialog(
            saved = savedSignature,
            onDismiss = { showPad = false },
            onUse = { bitmap, isNew ->
                showPad = false
                vm.useSignature(bitmap, isNew)
                placing = true
            },
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard signatures?") },
            text = { Text("You've placed signatures that haven't been saved yet.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; vm.discardStamps() }) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    saveSigned.launch(vm.signedFileName())
                }) { Text("Save copy") }
            },
        )
    }

    if (showGoTo) {
        GoToPageDialog(
            pageCount = doc.pageCount,
            current = currentPage + 1,
            onDismiss = { showGoTo = false },
            onGo = { page ->
                showGoTo = false
                scope.launch { state.goToPage(page - 1) }
            },
        )
    }
}

@Composable
private fun SigningBar(
    count: Int,
    onUndo: () -> Unit,
    onAdd: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                if (count == 1) "1 signature placed" else "$count signatures placed",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "Save creates a signed copy. Your original file isn't changed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                TextButton(onClick = onUndo) { Text("Undo") }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onAdd) { Text("Add another") }
                androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                Button(onClick = onSave) { Text("Save copy") }
            }
        }
    }
}

@Composable
private fun SearchBar(vm: MainViewModel, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(vm.searchQuery) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close search")
            }
            TextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text("Search document") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search(text) }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus),
            )
            when {
                vm.searching -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                vm.searchResults.isNotEmpty() -> Text(
                    "${vm.searchIndex + 1}/${vm.searchResults.size}",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            IconButton(onClick = { vm.previousHit() }, enabled = vm.searchResults.isNotEmpty()) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match")
            }
            IconButton(
                onClick = { if (text != vm.searchQuery) vm.search(text) else vm.nextHit() },
                enabled = text.isNotBlank(),
            ) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match")
            }
        }
    }
}

/** Draggable thumb on the right edge for jumping through long documents. */
@Composable
private fun FastScroller(
    state: PdfViewState,
    pageCount: Int,
    forceVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (pageCount < 3) return
    val scope = rememberCoroutineScope()
    var recentlyScrolled by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(state.interaction) {
        if (state.interaction == 0) return@LaunchedEffect
        recentlyScrolled = true
        delay(1500)
        recentlyScrolled = false
    }
    val visible = forceVisible || recentlyScrolled || dragging
    if (!visible) return

    val density = LocalDensity.current
    val thumbHeight = 48.dp
    val thumbPx = with(density) { thumbHeight.toPx() }

    BoxWithConstraints(
        modifier
            .fillMaxHeight()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 72.dp)
            .width(36.dp)
    ) {
        val track = (constraints.maxHeight - thumbPx).coerceAtLeast(1f)
        val fraction = if (dragging) dragFraction else state.scrollFraction(pageCount)

        fun jump(y: Float) {
            dragFraction = ((y - thumbPx / 2) / track).coerceIn(0f, 1f)
            val page = (dragFraction * (pageCount - 1)).roundToInt()
            scope.launch { state.goToPage(page) }
        }

        Box(
            Modifier
                .fillMaxHeight()
                .width(36.dp)
                .pointerInput(pageCount, track) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true; jump(it.y) },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onVerticalDrag = { change, _ -> change.consume(); jump(change.position.y) },
                    )
                }
        ) {
            Box(
                Modifier
                    .offset { IntOffset(0, (fraction * track).roundToInt()) }
                    .align(Alignment.TopEnd)
                    .padding(end = 4.dp)
                    .size(width = 6.dp, height = thumbHeight)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))
            )
            if (dragging) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset { IntOffset(-with(density) { 44.dp.roundToPx() }, (fraction * track).roundToInt()) },
                ) {
                    Text(
                        "${(fraction * (pageCount - 1)).roundToInt() + 1}",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GoToPageDialog(pageCount: Int, current: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val page = text.toIntOrNull()
    val valid = page != null && page in 1..pageCount
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to page") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { v -> text = v.filter { it.isDigit() }.take(6) },
                singleLine = true,
                label = { Text("Page (1–$pageCount)") },
                placeholder = { Text("$current") },
                isError = text.isNotEmpty() && !valid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (valid) onGo(page!!) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onGo(page!!) }, enabled = valid) { Text("Go") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** Hides the status and navigation bars for distraction-free reading. Swipe from the edge to peek. */
@Composable
private fun SystemBars(visible: Boolean) {
    val view = LocalView.current
    val activity = remember(view) { view.context.findActivity() } ?: return
    DisposableEffect(visible) {
        val controller = WindowCompat.getInsetsController(activity.window, view)
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
