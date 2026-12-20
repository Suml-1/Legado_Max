package io.legado.app.ui.debug

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.pagePanelContainerColor
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.navigationBarBottomInset

data class DebugTool(
    val titleRes: Int,
    val descRes: Int,
    val icon: ImageVector,
    val activityClass: Class<*>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugToolsScreen(
    onBackClick: () -> Unit
) {
    val context = LocalContext.current

    val tools = listOf(
        DebugTool(
            titleRes = R.string.debug_encode_tools,
            descRes = R.string.debug_encode_tools_desc,
            icon = Icons.Default.Code,
            activityClass = EncodeToolsActivity::class.java
        ),
        DebugTool(
            titleRes = R.string.debug_http_request,
            descRes = R.string.debug_http_request_desc,
            icon = Icons.Default.Http,
            activityClass = HttpDebugActivity::class.java
        ),
        DebugTool(
            titleRes = R.string.debug_curl_test,
            descRes = R.string.debug_curl_test_desc,
            icon = Icons.Default.Terminal,
            activityClass = CurlTestActivity::class.java
        ),
        DebugTool(
            titleRes = R.string.debug_ping_test,
            descRes = R.string.debug_ping_test_desc,
            icon = Icons.Default.Wifi,
            activityClass = PingTestActivity::class.java
        ),
        DebugTool(
            titleRes = R.string.debug_regex_test,
            descRes = R.string.debug_regex_test_desc,
            icon = Icons.Default.TextFields,
            activityClass = RegexTestActivity::class.java
        ),
        DebugTool(
            titleRes = R.string.debug_timestamp,
            descRes = R.string.debug_timestamp_desc,
            icon = Icons.Default.Schedule,
            activityClass = TimestampConvertActivity::class.java
        )
    )

    AppScaffold(
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.debug_tools),
                subtitle = stringResource(R.string.debug_tools_desc),
                onBackClick = onBackClick
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp + navigationBarBottomInset)
        ) {
            items(tools) { tool ->
                DebugToolItem(
                    tool = tool,
                    onClick = {
                        context.startActivity(Intent(context, tool.activityClass))
                    }
                )
            }
        }
    }
}

@Composable
private fun DebugToolItem(
    tool: DebugTool,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = pagePanelContainerColor()
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(48.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = tool.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(tool.titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(tool.descRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
