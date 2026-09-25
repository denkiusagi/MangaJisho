package com.du.mangajisho.ui.search

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.du.mangajisho.webview.DictionaryWebViewClient
import com.du.mangajisho.webview.RESULT_BASE_URL
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel

class SearchViewModelFactory(private val context: android.content.Context) :
    ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        return SearchViewModel(context) as T
    }
}

@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = viewModel(factory = SearchViewModelFactory(LocalContext.current.applicationContext))
) {
    val state by viewModel.uiState.collectAsState()
    val html = state.html
    val ankiMessage by viewModel.ankiMessage.collectAsState()
    val toastContext = LocalContext.current
    LaunchedEffect(ankiMessage) {
        val message = ankiMessage
        if (message != null) {
            Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show()
            viewModel.clearAnkiMessage()
        }
    }

    // Keep the dictionary page background in sync with the app theme so the
    // WebView never pops a different color on first load.
    val bgColor = MaterialTheme.colorScheme.background.toArgb()
    LaunchedEffect(bgColor) {
        viewModel.setBackgroundColor("#%06X".format(bgColor and 0xFFFFFF))
    }

    Scaffold(
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 8.dp)
        ) {
        TextField(
            value = state.query,
            onValueChange = viewModel::onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Look up a word…") },
            leadingIcon = {
                if (state.canGoBack) {
                    IconButton(onClick = viewModel::onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                } else {
                    Icon(Icons.Filled.Search, contentDescription = null)
                }
            },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.onQueryChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            )
        )
        Spacer(Modifier.height(8.dp))

        val progress = state.importProgress
        if (progress != null && progress.total > 0) {
            val percent = (((progress.completed + progress.fraction) / progress.total).coerceIn(0f, 1f) * 100).toInt()
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.width(16.dp).height(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Importing dictionary \"${progress.currentZip}\"… $percent%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        when {
            state.loadingDictionaries -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(8.dp))
                        Text("Importing dictionaries…")
                    }
                }
            }

            state.dictionaries.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No dictionaries found.\nAdd .zip dictionaries to your app's dictionaries folder.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            state.error != null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Error: ${state.error}",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            else -> {
                // Mount the WebView up-front (blank, themed background) so the
                // first result only loads data into an already-attached view.
                // Attaching a fresh WebView to the window at the same moment it
                // starts rendering its first page causes a whole-screen flicker.
                // Loading / empty states are overlaid on top of the view.
                // weight(1f) + clipToBounds guarantee the results area never
                // overlaps the search box above it.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clipToBounds()
                ) {
                    ResultWebView(
                        html,
                        onLookupTerm = viewModel::onLinkLookup,
                        onAnkiAction = viewModel::onAnkiAdd
                    )
                    when {
                        state.searching -> {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }

                        state.query.isBlank() -> {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Type a word to search ${state.dictionaries.size} dictionary/dictionaries.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        html.isNullOrBlank() -> {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "No results for \"${state.query}\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ResultWebView(
    html: String?,
    onLookupTerm: (String) -> Unit,
    onAnkiAction: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val latestLookup = rememberUpdatedState(onLookupTerm)
    val latestAnki = rememberUpdatedState(onAnkiAction)
    val webView = remember {
        WebView(context).apply {
            webViewClient = DictionaryWebViewClient(
                onInternalLookup = { latestLookup.value(it) },
                onExternalLink = { url ->
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                },
                onAnkiAction = { entry, format -> latestAnki.value?.invoke(entry, format) }
            )
            settings.javaScriptEnabled = false
            settings.textZoom = 100
            // Start transparent so the freshly attached view is invisible until
            // the themed background is applied and real content is loaded.
            setBackgroundColor(0)
        }
    }
    // Match the app theme background (ResultPageBuilder's --bg uses the same
    // color) so the WebView's cleared canvas does not flash a different color
    // while (re)loading the page.
    val bgColor = MaterialTheme.colorScheme.background.toArgb()
    val lastLoaded = remember { mutableStateOf<String?>(null) }
    AndroidView(
        factory = { webView },
        update = {
            it.setBackgroundColor(bgColor)
            val content = html ?: ""
            if (lastLoaded.value != content) {
                val hadContent = !lastLoaded.value.isNullOrEmpty()
                lastLoaded.value = content
                if (content.isNotEmpty()) {
                    // RESULT_BASE_URL gives the document a real origin so
                    // relative ?query= links resolve and reach the client.
                    it.loadDataWithBaseURL(RESULT_BASE_URL, content, "text/html", "utf-8", null)
                } else if (hadContent) {
                    // Cleared query / no results: drop the previous page so old
                    // results don't linger behind the empty-state message.
                    it.loadUrl("about:blank")
                }
            }
        },
        modifier = modifier.fillMaxSize()
    )
}