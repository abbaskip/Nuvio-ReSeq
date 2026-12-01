package com.nuvio.tv.mobile

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.settings.UsenetSettingsContent
import com.nuvio.tv.ui.screens.settings.UsenetSourcesViewModel
import com.nuvio.tv.ui.theme.LocalTouchSettings

@Composable
internal fun MobileUsenetSettings(vm: UsenetSourcesViewModel = hiltViewModel()) {
    val editorUrl by vm.rankingEditorUrl.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalTouchSettings provides true) {
        UsenetSettingsContent(remember { FocusRequester() }, vm)
    }

    editorUrl?.let { url ->
        TouchSheet(vm::stopPhoneSetup) {
            BrowseHeading(stringResource(R.string.usenet_ranking_edit), vm::stopPhoneSetup)
            key(url) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().imePadding(),
                    factory = { context ->
                        val origin = Uri.parse(url)
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            webViewClient = object : WebViewClient() {
                                private fun isEditor(uri: Uri): Boolean =
                                    uri.scheme == origin.scheme && uri.host == origin.host && uri.port == origin.port

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                    !isEditor(request.url)

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                                    if (isEditor(request.url)) null else WebResourceResponse(null, null, null)
                            }
                            loadUrl(url)
                        }
                    },
                    onRelease = { view ->
                        view.stopLoading()
                        view.destroy()
                    }
                )
            }
        }
    }
}
