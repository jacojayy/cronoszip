package herz.cronos.utility.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import herz.cronos.utility.browser.BrowserLogic
import herz.cronos.utility.browser.BrowserSearchEngine
import herz.cronos.utility.browser.BrowserSettings
import herz.cronos.utility.browser.BrowserStore
import herz.cronos.utility.browser.DetectedFile
import herz.cronos.utility.browser.GrabKind
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.ThemeMode
import herz.cronos.utility.download.CronosDownloadManager
import herz.cronos.utility.download.DownloadLogic
import herz.cronos.utility.download.saveBytesToDownloads
import herz.cronos.utility.ui.components.BackCircle
import herz.cronos.utility.ui.components.CronosBottomSheet
import herz.cronos.utility.ui.components.GlassChip
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.SecondaryButton
import herz.cronos.utility.ui.components.bounceClick
import herz.cronos.utility.ui.theme.CronosBlue
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.GlassWhite
import herz.cronos.utility.ui.theme.IsLightTheme
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.ui.theme.Warning
import herz.cronos.utility.util.formatTime
import java.util.Locale
import kotlinx.coroutines.launch

/** Full in-app browser with address bar, tabs-less history/bookmarks and download interception. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    onBack: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val store = remember { BrowserStore(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    var webView by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(BrowserLogic.START_PAGE_URL) }
    var address by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("Cronos Browser") }
    var progress by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(store.loadHistory()) }
    var bookmarks by remember { mutableStateOf(store.loadBookmarks()) }
    var showHistory by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var showGrabber by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var browserSettings by remember { mutableStateOf(store.loadSettings()) }
    var grabbedFiles by remember { mutableStateOf<List<DetectedFile>>(emptyList()) }
    var scanningFiles by remember { mutableStateOf(false) }
    val defaultUserAgent = remember { arrayOf("") }
    val fileChooserCallback = remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val downloads by CronosDownloadManager.state.collectAsState()

    val showNotice: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(Unit) {
        CronosDownloadManager.ensureInitialized(context)
    }

    val blobBridge = remember(context) {
        BrowserBlobBridge(context.applicationContext) { message -> showNotice(message) }
    }

    val grabberBridge = remember {
        BrowserGrabberBridge { pageUrl, files ->
            val current = webView?.url ?: currentUrl
            if (pageUrl == null || current.isBlank() || BrowserLogic.sameDocument(pageUrl, current)) {
                grabbedFiles = files
            }
            scanningFiles = false
        }
    }

    val fileChooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val callback = fileChooserCallback.value
        fileChooserCallback.value = null
        if (callback == null) return@rememberLauncherForActivityResult
        if (result.resultCode != android.app.Activity.RESULT_OK) {
            callback.onReceiveValue(null)
            return@rememberLauncherForActivityResult
        }
        val data = result.data
        val selected = ArrayList<Uri>()
        data?.data?.let { selected.add(it) }
        data?.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) {
                clip.getItemAt(index)?.uri?.let { selected.add(it) }
            }
        }
        callback.onReceiveValue(if (selected.isEmpty()) null else selected.toTypedArray())
    }

    val loadStartPage: (BrowserSearchEngine) -> Unit = { engine ->
        errorMessage = null
        address = ""
        currentUrl = BrowserLogic.START_PAGE_URL
        pageTitle = "Cronos Browser"
        grabbedFiles = emptyList()
        scanningFiles = false
        webView?.loadDataWithBaseURL(
            BrowserLogic.START_PAGE_URL,
            BrowserLogic.startPageHtml(engine),
            "text/html",
            "UTF-8",
            null,
        )
    }

    val updateSettings: (BrowserSettings) -> Unit = { next ->
        val previous = browserSettings
        browserSettings = next
        store.saveSettings(next)
        if (BrowserLogic.isStartPage(currentUrl) && next.searchEngine != previous.searchEngine) {
            loadStartPage(next.searchEngine)
        }
    }

    val openUrl: (String) -> Unit = { raw ->
        val normalized = if (BrowserLogic.isHttpUrl(raw)) raw else BrowserLogic.normalizeInput(raw, browserSettings.searchEngine)
        if (normalized != null && BrowserLogic.isHttpUrl(normalized)) {
            errorMessage = null
            address = BrowserLogic.displayAddress(normalized)
            webView?.loadUrl(normalized)
        } else {
            showNotice("That link can't be opened in the browser.")
        }
    }

    val openHome: () -> Unit = {
        val home = browserSettings.homeUrl.trim()
        if (home.isEmpty()) {
            loadStartPage(browserSettings.searchEngine)
        } else {
            openUrl(home)
        }
    }

    val submitAddress: () -> Unit = {
        val input = address.trim()
        if (input.isNotEmpty()) {
            val normalized = BrowserLogic.normalizeInput(input, browserSettings.searchEngine)
            if (normalized == null) {
                showNotice("That link type can't be opened here.")
                address = BrowserLogic.displayAddress(currentUrl)
            } else if (BrowserLogic.isHttpUrl(normalized)) {
                errorMessage = null
                webView?.loadUrl(normalized)
            } else {
                if (!openExternalLink(context, normalized)) {
                    showNotice("No app on this phone can open that link.")
                }
                address = BrowserLogic.displayAddress(currentUrl)
            }
        }
        focusManager.clearFocus()
    }

    val requestGrabberScan: () -> Unit = {
        val target = webView
        val url = target?.url ?: currentUrl
        if (target == null || !BrowserLogic.isHttpUrl(url) || BrowserLogic.isStartPage(url)) {
            grabbedFiles = emptyList()
            scanningFiles = false
        } else {
            scanningFiles = true
            target.evaluateJavascript(BrowserLogic.grabberScript(), null)
        }
    }

    val downloadDetectedFile: (DetectedFile) -> Unit = { file ->
        val referer = webView?.url
        val userAgent = webView?.settings?.userAgentString
        CronosDownloadManager.enqueue(
            context = context,
            url = file.url,
            fileNameHint = file.fileName,
            userAgent = userAgent,
            referer = referer,
        ).onSuccess {
            showNotice("Added ${DownloadLogic.sanitizeFileName(file.fileName)} to downloads")
        }.onFailure {
            showNotice(it.message ?: "Could not start download")
        }
    }

    val downloadAllDetected: () -> Unit = {
        val files = grabbedFiles
        if (files.isEmpty()) {
            showNotice("No files to download")
        } else {
            var added = 0
            var lastError: String? = null
            val referer = webView?.url
            val userAgent = webView?.settings?.userAgentString
            files.forEach { file ->
                CronosDownloadManager.enqueue(
                    context = context,
                    url = file.url,
                    fileNameHint = file.fileName,
                    userAgent = userAgent,
                    referer = referer,
                ).onSuccess { added += 1 }.onFailure { lastError = it.message }
            }
            if (added > 0) {
                val word = if (added == 1) "file" else "files"
                showNotice("Added $added $word to downloads")
            } else {
                showNotice(lastError ?: "Could not add files to downloads")
            }
        }
    }

    val interceptNavigation: (String) -> Boolean = { url ->
        when {
            BrowserLogic.isHttpUrl(url) -> false
            url.startsWith("about:", ignoreCase = true) ||
                url.startsWith("blob:", ignoreCase = true) ||
                url.startsWith("data:", ignoreCase = true) -> false
            url.startsWith("javascript:", ignoreCase = true) -> true
            else -> {
                if (!openExternalLink(context, url)) {
                    showNotice("No app on this phone can open that link.")
                }
                true
            }
        }
    }

    val handleDownload: (String, String?, String?, String?, Long) -> Unit =
        { url, userAgent, contentDisposition, mimeType, contentLength ->
            val isInlineData = url.startsWith("blob:", ignoreCase = true) ||
                url.startsWith("data:", ignoreCase = true)
            if (isInlineData) {
                val target = webView
                if (target != null) {
                    val hint = DownloadLogic.parseContentDisposition(contentDisposition)
                    target.evaluateJavascript(blobFetchScript(url, mimeType, hint), null)
                    showNotice("Fetching file from page…")
                } else {
                    showNotice("Download failed: browser is not ready.")
                }
            } else {
                val suggestion = DownloadLogic.parseContentDisposition(contentDisposition)
                    ?: DownloadLogic.fileNameFromUrl(url)
                CronosDownloadManager.enqueue(
                    context = context,
                    url = url,
                    fileNameHint = suggestion,
                    mimeType = mimeType,
                    sizeHint = contentLength,
                    userAgent = userAgent,
                    referer = webView?.url,
                ).onSuccess {
                    showNotice("Added ${DownloadLogic.sanitizeFileName(suggestion)} to downloads")
                }.onFailure {
                    showNotice(it.message ?: "Could not start download")
                }
            }
        }

    BackHandler(enabled = !showHistory && !showBookmarks && !showGrabber && !showSettings) {
        if (webView?.canGoBack() == true) webView?.goBack() else onBack()
    }

    LaunchedEffect(webView, browserSettings.desktopMode, browserSettings.textZoom) {
        val view = webView ?: return@LaunchedEffect
        view.settings.apply {
            if (browserSettings.desktopMode) {
                userAgentString = BrowserLogic.DESKTOP_USER_AGENT
            } else if (defaultUserAgent[0].isNotBlank()) {
                userAgentString = defaultUserAgent[0]
            }
            textZoom = browserSettings.textZoom.coerceIn(50, 200)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            fileChooserCallback.value?.onReceiveValue(null)
            fileChooserCallback.value = null
            webView?.let { view ->
                view.stopLoading()
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
        }
    }

    val bg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> MaterialTheme.colorScheme.background
        IsLightTheme -> Color(0xFFF3F6FB)
        AppPrefs.amoled -> Color.Black
        else -> Color(0xFF06090F)
    }
    val fieldBg = if (IsLightTheme) Color.White else GlassWhite.copy(alpha = 0.08f)
    val fieldRim = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.White.copy(alpha = 0.13f)
    val bookmarked = bookmarks.any { it.url == currentUrl }
    val bookmarkable = BrowserLogic.isHttpUrl(currentUrl) && !BrowserLogic.isStartPage(currentUrl)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BackCircle(
                    onClick = {
                        if (webView?.canGoBack() == true) webView?.goBack() else onBack()
                    },
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(50))
                        .background(fieldBg)
                        .border(0.8.dp, fieldRim, RoundedCornerShape(50))
                        .padding(start = 12.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (currentUrl.startsWith("https://", ignoreCase = true)) {
                            Icons.Rounded.Lock
                        } else {
                            Icons.Rounded.Search
                        },
                        contentDescription = null,
                        tint = if (currentUrl.startsWith("https://", ignoreCase = true)) Success else TextSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    BasicTextField(
                        value = address,
                        onValueChange = { address = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, color = TextPrimary),
                        cursorBrush = SolidColor(CronosCyan),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { submitAddress() }),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (address.isEmpty()) {
                                    Text(
                                        text = "Search or enter address",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondary,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    if (address.isNotEmpty()) {
                        IconButton(
                            onClick = { address = "" },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear address",
                                tint = TextSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(fieldBg)
                        .border(0.8.dp, fieldRim, CircleShape)
                        .bounceClick(pressedScale = 0.90f, onClick = onOpenDownloads),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Open download manager",
                        tint = TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    if (downloads.activeCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(3.dp)
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(CronosCyan),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = downloads.activeCount.coerceAtMost(9).toString(),
                                color = Color(0xFF02060D),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            if (loading) {
                LinearProgressIndicator(
                    progress = { (progress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = CronosCyan,
                    trackColor = Color.Transparent,
                )
            } else {
                Spacer(Modifier.height(2.dp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        WebView(viewContext).apply web@ {
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                loadsImagesAutomatically = true
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                builtInZoomControls = true
                                displayZoomControls = false
                                setSupportZoom(true)
                                allowFileAccess = false
                                setSupportMultipleWindows(false)
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                safeBrowsingEnabled = true
                                cacheMode = WebSettings.LOAD_DEFAULT
                                mediaPlaybackRequiresUserGesture = false
                                if (defaultUserAgent[0].isEmpty()) defaultUserAgent[0] = userAgentString
                                if (browserSettings.desktopMode) userAgentString = BrowserLogic.DESKTOP_USER_AGENT
                                textZoom = browserSettings.textZoom.coerceIn(50, 200)
                            }
                            CookieManager.getInstance().apply {
                                setAcceptCookie(true)
                                setAcceptThirdPartyCookies(this@web, true)
                            }
                            addJavascriptInterface(blobBridge, "CronosBlob")
                            addJavascriptInterface(grabberBridge, "CronosGrabber")
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val url = request?.url?.toString() ?: return false
                                    return interceptNavigation(url)
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?,
                                ) {
                                    super.onPageStarted(view, url, favicon)
                                    if (!url.isNullOrBlank()) {
                                        currentUrl = url
                                        address = BrowserLogic.displayAddress(url)
                                    }
                                    loading = true
                                    progress = 0
                                    errorMessage = null
                                    grabbedFiles = emptyList()
                                    scanningFiles = false
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    loading = false
                                    progress = 100
                                    val finalUrl = url?.takeIf { it.isNotBlank() } ?: view?.url ?: currentUrl
                                    if (finalUrl.isNotBlank()) {
                                        currentUrl = finalUrl
                                        address = BrowserLogic.displayAddress(finalUrl)
                                    }
                                    val rawTitle = view?.title?.trim().orEmpty()
                                    pageTitle = if (BrowserLogic.isStartPage(finalUrl)) {
                                        "Cronos Browser"
                                    } else {
                                        rawTitle.ifBlank {
                                            BrowserLogic.hostOf(finalUrl).ifBlank { finalUrl }
                                        }
                                    }
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                    if (errorMessage == null &&
                                        BrowserLogic.isHttpUrl(finalUrl) &&
                                        !BrowserLogic.isStartPage(finalUrl)
                                    ) {
                                        history = store.addHistory(finalUrl, pageTitle)
                                        if (browserSettings.autoGrabFiles) {
                                            requestGrabberScan()
                                        }
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        loading = false
                                        progress = 0
                                        errorMessage = error?.description?.toString()
                                            ?.takeIf { it.isNotBlank() }
                                            ?: "Network error"
                                    }
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?,
                                ) {
                                    handler?.cancel()
                                    loading = false
                                    errorMessage = "Secure connection failed. The site's certificate isn't trusted."
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    super.onProgressChanged(view, newProgress)
                                    progress = newProgress.coerceIn(0, 100)
                                }

                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    super.onReceivedTitle(view, title)
                                    val clean = title?.trim().orEmpty()
                                    if (clean.isNotEmpty() && !BrowserLogic.isStartPage(view?.url)) {
                                        pageTitle = clean
                                    }
                                }

                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: WebChromeClient.FileChooserParams?,
                                ): Boolean {
                                    if (filePathCallback == null) return false
                                    fileChooserCallback.value?.onReceiveValue(null)
                                    fileChooserCallback.value = filePathCallback
                                    val intent = try {
                                        fileChooserParams?.createIntent()
                                    } catch (_: Exception) {
                                        null
                                    } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                                        addCategory(Intent.CATEGORY_OPENABLE)
                                        type = "*/*"
                                    }
                                    return try {
                                        fileChooserLauncher.launch(intent)
                                        true
                                    } catch (_: Exception) {
                                        fileChooserCallback.value = null
                                        filePathCallback.onReceiveValue(null)
                                        false
                                    }
                                }
                            }
                            setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
                                handleDownload(url, userAgent, contentDisposition, mimetype, contentLength)
                            }
                            loadDataWithBaseURL(
                                BrowserLogic.START_PAGE_URL,
                                BrowserLogic.startPageHtml(browserSettings.searchEngine),
                                "text/html",
                                "UTF-8",
                                null,
                            )
                            webView = this
                        }
                    },
                )

                val failure = errorMessage
                if (failure != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(bg)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xFFFF6B6B).copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = Color(0xFFFF6B6B),
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Page couldn't load",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = failure,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SecondaryButton("Start page", Modifier.weight(1f)) {
                                loadStartPage(browserSettings.searchEngine)
                            }
                            PrimaryButton("Try again", Modifier.weight(1f)) {
                                if (BrowserLogic.isStartPage(currentUrl)) {
                                    loadStartPage(browserSettings.searchEngine)
                                } else {
                                    errorMessage = null
                                    webView?.loadUrl(currentUrl)
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrowserToolButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    description = "Back",
                    enabled = canGoBack,
                    onClick = { webView?.goBack() },
                )
                BrowserToolButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowForward,
                    description = "Forward",
                    enabled = canGoForward,
                    onClick = { webView?.goForward() },
                )
                BrowserToolButton(
                    icon = if (loading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                    description = if (loading) "Stop loading" else "Reload",
                    onClick = {
                        if (loading) webView?.stopLoading() else webView?.reload()
                    },
                )
                BrowserToolButton(
                    icon = Icons.Rounded.Home,
                    description = "Home",
                    onClick = openHome,
                )
                BrowserToolButton(
                    icon = Icons.Rounded.FileDownload,
                    description = "Grab files on this page",
                    active = scanningFiles || grabbedFiles.isNotEmpty(),
                    badge = grabbedFiles.size,
                    onClick = {
                        showGrabber = true
                        requestGrabberScan()
                    },
                )
                BrowserToolButton(
                    icon = if (bookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    description = if (bookmarked) "Remove bookmark" else "Bookmark page",
                    enabled = bookmarkable,
                    active = bookmarked,
                    onClick = {
                        if (bookmarkable) {
                            val (updated, added) = store.toggleBookmark(currentUrl, pageTitle)
                            bookmarks = updated
                            showNotice(if (added) "Bookmark saved" else "Bookmark removed")
                        }
                    },
                )
                BrowserToolButton(
                    icon = Icons.Rounded.Bookmarks,
                    description = "Bookmarks",
                    onClick = { showBookmarks = true },
                )
                BrowserToolButton(
                    icon = Icons.Rounded.History,
                    description = "History",
                    onClick = { showHistory = true },
                )
                BrowserToolButton(
                    icon = Icons.Rounded.Settings,
                    description = "Browser settings",
                    active = showSettings,
                    onClick = { showSettings = true },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 64.dp),
        )
    }

    if (showBookmarks) {
        CronosBottomSheet(
            onDismissRequest = { showBookmarks = false },
            glow = CronosCyan,
        ) {
            Text(
                text = "Bookmarks",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            if (bookmarks.isEmpty()) {
                Text(
                    text = "No bookmarks yet. Open a page and tap the star to save it here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(bookmarks, key = { it.url }) { bookmark ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .bounceClick(pressedScale = 0.98f) {
                                    showBookmarks = false
                                    openUrl(bookmark.url)
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = Warning,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = bookmark.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = bookmark.url,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { bookmarks = store.removeBookmark(bookmark.url) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove bookmark",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHistory) {
        CronosBottomSheet(
            onDismissRequest = { showHistory = false },
            glow = CronosCyan,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "History",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (history.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(GlassWhite.copy(alpha = 0.08f))
                            .bounceClick(pressedScale = 0.94f) {
                                store.clearHistory()
                                history = emptyList()
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "Clear all",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (history.isEmpty()) {
                Text(
                    text = "No browsing history yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(history, key = { it.url }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .bounceClick(pressedScale = 0.98f) {
                                    showHistory = false
                                    openUrl(entry.url)
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = entry.url,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = formatTime(entry.visitedAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showGrabber) {
        CronosBottomSheet(
            onDismissRequest = { showGrabber = false },
            glow = CronosCyan,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Files on this page",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Grab links and media into Download Manager",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(CronosCyan.copy(alpha = 0.14f))
                        .border(0.8.dp, CronosCyan.copy(alpha = 0.4f), RoundedCornerShape(50))
                        .bounceClick(pressedScale = 0.94f) { requestGrabberScan() }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "Scan again",
                        style = MaterialTheme.typography.labelMedium,
                        color = CronosCyan,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            when {
                scanningFiles && grabbedFiles.isEmpty() -> {
                    Text(
                        text = "Scanning page for downloadable files…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                grabbedFiles.isEmpty() -> {
                    Text(
                        text = "No downloadable files found. Open a page with file links or media, then tap Scan again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                else -> {
                    PrimaryButton(
                        text = "Download all (${grabbedFiles.size})",
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Rounded.Download,
                        onClick = { downloadAllDetected() },
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 330.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(grabbedFiles, key = { it.url }) { file ->
                            GrabFileRow(file = file, onDownload = { downloadDetectedFile(file) })
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Tap a file to add it to Download Manager. You can pause, resume or share it from there.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
            }
        }
    }

    if (showSettings) {
        CronosBottomSheet(
            onDismissRequest = { showSettings = false },
            glow = CronosCyan,
        ) {
            var homeInput by remember(browserSettings.homeUrl) { mutableStateOf(browserSettings.homeUrl) }
            val applyHome: () -> Unit = {
                val raw = homeInput.trim()
                if (raw.isEmpty()) {
                    homeInput = ""
                    updateSettings(browserSettings.copy(homeUrl = ""))
                    showNotice("Using the built-in start page")
                } else {
                    val normalized = BrowserLogic.normalizeInput(raw, browserSettings.searchEngine)
                    if (normalized != null && BrowserLogic.isHttpUrl(normalized)) {
                        homeInput = normalized
                        updateSettings(browserSettings.copy(homeUrl = normalized))
                        showNotice("Homepage saved")
                    } else {
                        showNotice("Enter a valid web address")
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Browser settings",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(GlassWhite.copy(alpha = 0.08f))
                        .bounceClick(pressedScale = 0.94f) { showSettings = false }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "SEARCH ENGINE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                )
                BrowserSearchEngine.entries.chunked(3).forEach { rowEngines ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowEngines.forEach { engine ->
                            GlassChip(
                                text = engine.label,
                                selected = browserSettings.searchEngine == engine,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    updateSettings(browserSettings.copy(searchEngine = engine))
                                },
                            )
                        }
                    }
                }
                Text(
                    text = "HOMEPAGE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(fieldBg)
                        .border(0.8.dp, fieldRim, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        value = homeInput,
                        onValueChange = { homeInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = TextPrimary),
                        cursorBrush = SolidColor(CronosCyan),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { applyHome() }),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (homeInput.isEmpty()) {
                                    Text(
                                        text = "Built-in start page (blank)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondary,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SecondaryButton("Use start page", Modifier.weight(1f)) {
                        homeInput = ""
                        updateSettings(browserSettings.copy(homeUrl = ""))
                        showNotice("Using the built-in start page")
                    }
                    PrimaryButton("Save homepage", Modifier.weight(1f)) { applyHome() }
                }
                Text(
                    text = "TEXT SIZE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(90, 100, 110, 125, 150).forEach { zoom ->
                        GlassChip(
                            text = "$zoom%",
                            selected = browserSettings.textZoom == zoom,
                            modifier = Modifier.weight(1f),
                            onClick = { updateSettings(browserSettings.copy(textZoom = zoom)) },
                        )
                    }
                }
                GlassChip(
                    text = if (browserSettings.desktopMode) "Desktop site: On" else "Desktop site: Off",
                    selected = browserSettings.desktopMode,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        updateSettings(browserSettings.copy(desktopMode = !browserSettings.desktopMode))
                    },
                )
                GlassChip(
                    text = if (browserSettings.autoGrabFiles) "Auto-grab files: On" else "Auto-grab files: Off",
                    selected = browserSettings.autoGrabFiles,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val next = browserSettings.copy(autoGrabFiles = !browserSettings.autoGrabFiles)
                        updateSettings(next)
                        if (next.autoGrabFiles) {
                            requestGrabberScan()
                        } else {
                            grabbedFiles = emptyList()
                            scanningFiles = false
                        }
                    },
                )
                Text(
                    text = "BROWSING DATA",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SecondaryButton("Clear history", Modifier.weight(1f)) {
                        store.clearHistory()
                        history = emptyList()
                        showNotice("History cleared")
                    }
                    SecondaryButton("Clear bookmarks", Modifier.weight(1f)) {
                        store.clearBookmarks()
                        bookmarks = emptyList()
                        showNotice("Bookmarks cleared")
                    }
                }
            }
        }
    }
}

@Composable
private fun GrabFileRow(
    file: DetectedFile,
    onDownload: () -> Unit,
) {
    val icon = when (file.kind) {
        GrabKind.Video -> Icons.Rounded.Movie
        GrabKind.Audio -> Icons.Rounded.MusicNote
        GrabKind.Image -> Icons.Rounded.Image
        GrabKind.File -> Icons.Rounded.Description
    }
    val tint = when (file.kind) {
        GrabKind.Video -> CronosBlue
        GrabKind.Audio -> Color(0xFFA78BFA)
        GrabKind.Image -> Success
        GrabKind.File -> CronosCyan
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .bounceClick(pressedScale = 0.98f, onClick = onDownload)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${file.kind.label} · ${BrowserLogic.hostOf(file.url).ifBlank { "file" }}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(CronosCyan.copy(alpha = 0.16f))
                .bounceClick(pressedScale = 0.90f, onClick = onDownload),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = "Download ${file.name}",
                tint = CronosCyan,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun BrowserToolButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    active: Boolean = false,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (active) CronosCyan.copy(alpha = 0.16f) else Color.Transparent)
            .then(
                if (enabled) {
                    Modifier.bounceClick(pressedScale = 0.88f, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = when {
                !enabled -> TextSecondary.copy(alpha = 0.35f)
                active -> CronosCyan
                else -> TextPrimary
            },
            modifier = Modifier.size(21.dp),
        )
        if (badge > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 1.dp)
                    .size(15.dp)
                    .clip(CircleShape)
                    .background(CronosCyan),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (badge > 9) "9+" else badge.toString(),
                    color = Color(0xFF02060D),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun openExternalLink(context: Context, url: String): Boolean {
    val parsed = if (url.startsWith("intent:", ignoreCase = true)) {
        runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull()
    } else {
        null
    }
    val primary = parsed ?: runCatching { Intent(Intent.ACTION_VIEW, Uri.parse(url)) }.getOrNull()
        ?: return false
    primary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(primary)
        true
    } catch (_: Exception) {
        val fallback = runCatching { Intent(Intent.ACTION_VIEW, Uri.parse(url)) }.getOrNull() ?: return false
        fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(fallback)
            true
        } catch (_: Exception) {
            false
        }
    }
}

private fun jsStringLiteral(value: String): String =
    "'" + value
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029") + "'"

private fun blobFetchScript(url: String, mimeType: String?, fileName: String?): String {
    val urlArg = jsStringLiteral(url)
    val mimeArg = jsStringLiteral(mimeType.orEmpty())
    val nameArg = jsStringLiteral(fileName.orEmpty())
    return "(function(){try{fetch($urlArg).then(function(r){return r.blob();}).then(function(b){" +
        "var fr=new FileReader();fr.onload=function(){var s=String(fr.result||'');var i=s.indexOf(',');" +
        "window.CronosBlob.saveBase64($nameArg,(b.type||$mimeArg),i>=0?s.substring(i+1):'');};" +
        "fr.onerror=function(){window.CronosBlob.failed('Could not read the file');};" +
        "fr.readAsDataURL(b);}).catch(function(e){window.CronosBlob.failed(String(e));});" +
        "}catch(e){window.CronosBlob.failed(String(e));}})();"
}

/** Receives blob/data downloads fetched from the page and writes them straight to storage. */
class BrowserBlobBridge(
    private val context: Context,
    private val onMessage: (String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun saveBase64(fileName: String?, mimeType: String?, base64: String?) {
        val message = try {
            val encoded = base64
                ?.substringAfter(',', "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: error("The page returned an empty file.")
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            val resolvedMime = mimeType?.takeIf { it.isNotBlank() }
            val desiredName = fileName?.trim()?.takeIf { it.isNotEmpty() }
                ?: BrowserLogic.blobFileName(resolvedMime, System.currentTimeMillis())
            CronosDownloadManager.ensureInitialized(context)
            val saved = saveBytesToDownloads(context, bytes, desiredName, resolvedMime)
            CronosDownloadManager.recordSavedFile(context, saved, resolvedMime)
            "Saved ${saved.name} to downloads"
        } catch (error: Throwable) {
            error.message?.takeIf { it.isNotBlank() } ?: "Could not save the file."
        }
        mainHandler.post { onMessage(message) }
    }

    @JavascriptInterface
    fun failed(message: String?) {
        val text = message?.trim()?.takeIf { it.isNotEmpty() } ?: "Page download failed."
        mainHandler.post { onMessage(text) }
    }
}

/** Receives downloadable link/media candidates scanned from the current page. */
class BrowserGrabberBridge(
    private val onFiles: (String?, List<DetectedFile>) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onFiles(rawJson: String?, pageUrl: String?) {
        val files = BrowserLogic.parseGrabberJson(rawJson, pageUrl)
        mainHandler.post { onFiles(pageUrl, files) }
    }
}
