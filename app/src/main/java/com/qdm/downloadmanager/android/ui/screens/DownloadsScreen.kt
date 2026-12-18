package com.qdm.downloadmanager.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qdm.downloadmanager.android.R
import com.qdm.downloadmanager.android.data.db.DownloadTaskEntity
import com.qdm.downloadmanager.android.data.model.DownloadStatus
import com.qdm.downloadmanager.android.data.model.LiveProgress
import com.qdm.downloadmanager.android.ui.DownloadsFilterTab
import com.qdm.downloadmanager.android.ui.components.DownloadCard
import com.qdm.downloadmanager.android.ui.theme.EmeraldContainer
import com.qdm.downloadmanager.android.ui.theme.EmeraldPrimary
import com.qdm.downloadmanager.android.ui.theme.ObsidianBorder
import com.qdm.downloadmanager.android.ui.theme.ObsidianSurface
import com.qdm.downloadmanager.android.ui.theme.TextMuted
import com.qdm.downloadmanager.android.ui.theme.TextSecondary

@Composable
fun DownloadsScreen(
    tasks: List<DownloadTaskEntity>,
    liveProgress: Map<Long, LiveProgress>,
    onCardClick: (DownloadTaskEntity) -> Unit,
    onPlayPause: (DownloadTaskEntity) -> Unit,
    onWatchNow: (DownloadTaskEntity) -> Unit,
    onStreamToLaptop: (DownloadTaskEntity) -> Unit,
    onRefreshLink: (DownloadTaskEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var activeTab by remember { mutableStateOf(DownloadsFilterTab.ALL) }

    val filtered = remember(tasks, liveProgress, query, activeTab) {
        tasks.filter { task ->
            val st = liveProgress[task.id]?.status ?: task.statusEnum
            val matchesTab = when (activeTab) {
                DownloadsFilterTab.ALL -> true
                DownloadsFilterTab.ACTIVE -> st.isActive
                DownloadsFilterTab.PAUSED -> st == DownloadStatus.PAUSED || st == DownloadStatus.WAITING_REFRESH || st == DownloadStatus.FAILED
                DownloadsFilterTab.COMPLETED -> st == DownloadStatus.COMPLETED
            }
            val matchesQuery = query.isBlank() ||
                task.title.contains(query, ignoreCase = true) ||
                task.sanitizedFileName.contains(query, ignoreCase = true)
            matchesTab && matchesQuery
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.search_downloads_hint)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TextSecondary) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = ObsidianSurface,
                unfocusedContainerColor = ObsidianSurface,
                focusedBorderColor = EmeraldPrimary,
                unfocusedBorderColor = ObsidianBorder
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("downloads_search_input")
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val tabs = listOf(
                DownloadsFilterTab.ALL to R.string.tab_all,
                DownloadsFilterTab.ACTIVE to R.string.tab_active,
                DownloadsFilterTab.PAUSED to R.string.tab_paused,
                DownloadsFilterTab.COMPLETED to R.string.tab_completed
            )
            tabs.forEach { (tab, labelRes) ->
                FilterChip(
                    selected = activeTab == tab,
                    onClick = { activeTab = tab },
                    label = { Text(stringResource(labelRes), maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldContainer,
                        selectedLabelColor = EmeraldPrimary
                    ),
                    modifier = Modifier.testTag("filter_tab_${tab.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        tint = EmeraldPrimary.copy(alpha = 0.7f),
                        modifier = Modifier.size(64.dp)
                    )
                    Text(
                        text = stringResource(R.string.empty_downloads_title),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.empty_downloads_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered, key = { it.id }) { task ->
                    DownloadCard(
                        task = task,
                        live = liveProgress[task.id],
                        onCardClick = { onCardClick(task) },
                        onPlayPause = { onPlayPause(task) },
                        onWatchNow = { onWatchNow(task) },
                        onStreamToLaptop = { onStreamToLaptop(task) },
                        onRefreshLink = { onRefreshLink(task) }
                    )
                }
            }
        }
    }
}
