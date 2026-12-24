package com.nuvio.tv.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.core.usenet.NzbIndex
import com.nuvio.tv.core.usenet.UsenetRelease
import com.nuvio.tv.core.usenet.nzbIndexLabel
import com.nuvio.tv.ui.screens.search.NzbIndexSearchViewModel

@Composable
internal fun MobileNzbIndexSheet(model: NzbIndexSearchViewModel, onPlay: (String, String) -> Unit) {
    var opening by remember { mutableStateOf<UsenetRelease?>(null) }
    val list = rememberLazyListState()
    LaunchedEffect(opening) {
        val release = opening ?: return@LaunchedEffect
        model.play(release, onPlay)
        opening = null
    }
    TouchSheet(model::close) {
        val keyboard = LocalSoftwareKeyboardController.current
        fun submit() {
            keyboard?.hide()
            list.requestScrollToItem(0)
            model.submit()
        }
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BrowseHeading(NzbIndex.NAME) {
                if (opening != null) opening = null else model.close()
            }
            if (opening != null) {
                Label(stringResource(R.string.usenet_opening))
                return@Column
            }
            OutlinedTextField(model.query, model::edit, Modifier.fillMaxWidth(),
                singleLine = true, shape = RectangleShape,
                label = { Label(stringResource(R.string.nzbindex_search_hint), lines = 1) },
                trailingIcon = {
                    IconButton(onClick = ::submit, enabled = model.query.isNotBlank() && !model.loading) {
                        Icon(Icons.Default.Search, stringResource(R.string.nav_search))
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }))
            if (model.loading) Label(stringResource(R.string.nzbindex_searching))
            model.message?.let { Label(it) }
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp)) {
                items(model.results, key = { requireNotNull(it.releaseGuid) }) { release ->
                    Column(Modifier.fillMaxWidth().mediaPanel().clickable(role = Role.Button) {
                        keyboard?.hide()
                        opening = release
                    }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label(release.title, strong = true, lines = 3)
                        Text(release.nzbIndexLabel(LocalContext.current), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
