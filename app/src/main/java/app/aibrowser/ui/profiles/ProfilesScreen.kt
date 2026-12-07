@file:OptIn(ExperimentalMaterial3Api::class)

package app.aibrowser.ui.profiles

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aibrowser.model.AccountProfile
import app.aibrowser.model.AppEntry
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProfileState
import app.aibrowser.model.SubscriptionSummary
import app.aibrowser.proxy.config.NodeEndpoint
import app.aibrowser.ui.components.AppIcons
import app.aibrowser.ui.components.CompactTopBar
import app.aibrowser.ui.components.GroupedSurface
import app.aibrowser.ui.components.InsetDivider
import app.aibrowser.ui.components.MAX_NAME_CODE_POINTS
import app.aibrowser.ui.components.NameValidation
import app.aibrowser.ui.components.ProfileAvatar
import app.aibrowser.ui.components.ProfileProxyPickerSheet
import app.aibrowser.ui.components.ResolvedProfileProxy
import app.aibrowser.ui.components.SheetActionRow
import app.aibrowser.ui.components.bindingSummary
import app.aibrowser.ui.components.displayHostOf
import app.aibrowser.ui.components.groupedItemShape
import app.aibrowser.ui.components.resolveProfileProxy
import app.aibrowser.ui.components.validateDisplayName
import app.aibrowser.ui.home.ServiceMark
import app.aibrowser.ui.home.ServiceMarks
import app.aibrowser.ui.home.routeModeShortLabel
import app.aibrowser.ui.theme.AIBrowserDimens
import app.aibrowser.ui.theme.AIBrowserTheme

private const val SHEET_ENTRY_PREVIEW_LIMIT = 4

private enum class ProfileDialogKind {
    NONE,
    CREATE,
    RENAME,
    CLEAR_CONFIRM,
    DELETE_BLOCKED,
    DELETE_CONFIRM,
}

@Composable
fun ProfilesScreen(
    profiles: List<AccountProfile>,
    entries: List<EntryWithProfile>,
    nodes: List<NodeSummary>,
    subscriptions: List<SubscriptionSummary>,
    defaultNodeId: String?,
    busy: Boolean,
    initialProxyPickerProfileId: String? = null,
    onConsumeInitialProxyPicker: () -> Unit = {},
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onBack: () -> Unit,
    onCreate: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onSetProxy: (String, String?) -> Unit,
    onClear: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenProxy: () -> Unit,
) {
    val entriesByProfileId = remember(entries) {
        entries.groupBy(keySelector = { it.entry.profileId }, valueTransform = { it.entry })
    }
    val nodesById = remember(nodes) {
        nodes.associateBy { it.id }
    }

    var sheetProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var proxyPickerProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var dialogKindName by rememberSaveable { mutableStateOf(ProfileDialogKind.NONE.name) }
    var dialogProfileId by rememberSaveable { mutableStateOf<String?>(null) }

    val dialogKind = remember(dialogKindName) {
        ProfileDialogKind.entries.firstOrNull { it.name == dialogKindName } ?: ProfileDialogKind.NONE
    }
    val sheetProfile = remember(profiles, sheetProfileId) {
        sheetProfileId?.let { id -> profiles.firstOrNull { it.id == id && it.state == ProfileState.ACTIVE } }
    }
    val proxyPickerProfile = remember(profiles, proxyPickerProfileId) {
        proxyPickerProfileId?.let { id -> profiles.firstOrNull { it.id == id && it.state == ProfileState.ACTIVE } }
    }
    val dialogProfile = remember(profiles, dialogProfileId) {
        dialogProfileId?.let { id -> profiles.firstOrNull { it.id == id } }
    }

    LaunchedEffect(initialProxyPickerProfileId, profiles) {
        val targetId = initialProxyPickerProfileId ?: return@LaunchedEffect
        if (profiles.any { it.id == targetId && it.state == ProfileState.ACTIVE }) {
            proxyPickerProfileId = targetId
        }
        onConsumeInitialProxyPicker()
    }

    val dismissDialog: () -> Unit = {
        dialogKindName = ProfileDialogKind.NONE.name
        dialogProfileId = null
    }

    val listState = rememberLazyListState()
    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }

    LaunchedEffect(dialogKind, dialogProfile) {
        val stale = when (dialogKind) {
            ProfileDialogKind.NONE, ProfileDialogKind.CREATE -> false
            ProfileDialogKind.DELETE_BLOCKED -> dialogProfile == null
            ProfileDialogKind.RENAME,
            ProfileDialogKind.CLEAR_CONFIRM,
            ProfileDialogKind.DELETE_CONFIRM,
            -> dialogProfile == null || dialogProfile.state != ProfileState.ACTIVE
        }
        if (stale) dismissDialog()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CompactTopBar(
                title = "账号 Profile",
                onBack = onBack,
                backTestTag = "profiles_back_button",
                scrolled = scrolled,
                actions = {
                    TextButton(
                        onClick = {
                            dialogProfileId = null
                            dialogKindName = ProfileDialogKind.CREATE.name
                        },
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("profiles_create_button"),
                    ) {
                        Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = AIBrowserDimens.MaxFormWidth),
                contentPadding = PaddingValues(horizontal = AIBrowserDimens.ScreenPadding, vertical = 10.dp),
            ) {
                item(key = "profiles_caption") {
                    Text(
                        text = "每个账号独立保存登录状态、Cookie 与站点数据，并可单独固定代理节点。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                }

                if (profiles.isEmpty()) {
                    item(key = "profiles_empty") {
                        EmptyProfilesCard(
                            onCreateClick = {
                                dialogProfileId = null
                                dialogKindName = ProfileDialogKind.CREATE.name
                            },
                        )
                    }
                } else {
                    itemsIndexed(items = profiles, key = { _, p -> p.id }) { index, profile ->
                        val referenced = entriesByProfileId[profile.id].orEmpty()
                        val resolvedProxy = remember(profile.pinnedNodeId, defaultNodeId, nodesById) {
                            resolveProfileProxy(profile.pinnedNodeId, defaultNodeId, nodesById)
                        }
                        ProfileListItem(
                            profile = profile,
                            referencedEntries = referenced,
                            resolvedProxy = resolvedProxy,
                            index = index,
                            total = profiles.size,
                            onClick = {
                                if (profile.state == ProfileState.ACTIVE) {
                                    sheetProfileId = profile.id
                                }
                            },
                        )
                    }
                }

                item(key = "profiles_bottom_spacer") {
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }

    if (sheetProfile != null) {
        val referenced = entriesByProfileId[sheetProfile.id].orEmpty()
        val resolvedProxy = remember(sheetProfile.pinnedNodeId, defaultNodeId, nodesById) {
            resolveProfileProxy(sheetProfile.pinnedNodeId, defaultNodeId, nodesById)
        }
        ProfileActionSheet(
            profile = sheetProfile,
            referencedEntries = referenced,
            resolvedProxy = resolvedProxy,
            busy = busy,
            onDismiss = { sheetProfileId = null },
            onChooseProxy = {
                val id = sheetProfile.id
                sheetProfileId = null
                proxyPickerProfileId = id
            },
            onRename = {
                val id = sheetProfile.id
                sheetProfileId = null
                dialogProfileId = id
                dialogKindName = ProfileDialogKind.RENAME.name
            },
            onClear = {
                val id = sheetProfile.id
                sheetProfileId = null
                dialogProfileId = id
                dialogKindName = ProfileDialogKind.CLEAR_CONFIRM.name
            },
            onDelete = {
                val id = sheetProfile.id
                sheetProfileId = null
                dialogProfileId = id
                dialogKindName = if (referenced.isNotEmpty()) {
                    ProfileDialogKind.DELETE_BLOCKED.name
                } else {
                    ProfileDialogKind.DELETE_CONFIRM.name
                }
            },
        )
    }

    if (proxyPickerProfile != null) {
        ProfileProxyPickerSheet(
            profile = proxyPickerProfile,
            nodes = nodes,
            subscriptions = subscriptions,
            defaultNodeId = defaultNodeId,
            busy = busy,
            loadEndpoints = loadEndpoints,
            onDismiss = { proxyPickerProfileId = null },
            onSelect = { selectedNodeId ->
                val id = proxyPickerProfile.id
                val changed = selectedNodeId != proxyPickerProfile.pinnedNodeId
                proxyPickerProfileId = null
                if (changed) onSetProxy(id, selectedNodeId)
            },
            onOpenProxy = onOpenProxy,
        )
    }

    when (dialogKind) {
        ProfileDialogKind.NONE -> Unit

        ProfileDialogKind.CREATE -> CreateProfileDialog(
            onDismiss = dismissDialog,
            onConfirm = { name ->
                dismissDialog()
                onCreate(name)
            },
        )

        ProfileDialogKind.RENAME -> {
            if (dialogProfile != null && dialogProfile.state == ProfileState.ACTIVE) {
                RenameProfileDialog(
                    profile = dialogProfile,
                    onDismiss = dismissDialog,
                    onConfirm = { newName ->
                        val id = dialogProfile.id
                        dismissDialog()
                        onRename(id, newName)
                    },
                )
            }
        }

        ProfileDialogKind.CLEAR_CONFIRM -> {
            if (dialogProfile != null && dialogProfile.state == ProfileState.ACTIVE) {
                ClearProfileConfirmDialog(
                    profile = dialogProfile,
                    affectedEntries = entriesByProfileId[dialogProfile.id].orEmpty(),
                    onDismiss = dismissDialog,
                    onConfirm = {
                        val id = dialogProfile.id
                        dismissDialog()
                        onClear(id)
                    },
                )
            }
        }

        ProfileDialogKind.DELETE_BLOCKED -> {
            if (dialogProfile != null) {
                DeleteProfileBlockedDialog(
                    profile = dialogProfile,
                    referencedEntries = entriesByProfileId[dialogProfile.id].orEmpty(),
                    onDismiss = dismissDialog,
                )
            }
        }

        ProfileDialogKind.DELETE_CONFIRM -> {
            if (dialogProfile != null && dialogProfile.state == ProfileState.ACTIVE) {
                val referenced = entriesByProfileId[dialogProfile.id].orEmpty()
                if (referenced.isNotEmpty()) {
                    DeleteProfileBlockedDialog(
                        profile = dialogProfile,
                        referencedEntries = referenced,
                        onDismiss = dismissDialog,
                    )
                } else {
                    DeleteProfileConfirmDialog(
                        profile = dialogProfile,
                        onDismiss = dismissDialog,
                        onConfirm = {
                            val id = dialogProfile.id
                            dismissDialog()
                            onDelete(id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileListItem(
    profile: AccountProfile,
    referencedEntries: List<AppEntry>,
    resolvedProxy: ResolvedProfileProxy,
    index: Int,
    total: Int,
    onClick: () -> Unit,
) {
    val isDeleting = profile.state == ProfileState.DELETING
    val colors = AIBrowserTheme.colors
    val scheme = MaterialTheme.colorScheme
    val shape = groupedItemShape(index, total)
    val subtitle = when {
        isDeleting -> "正在清理删除…"
        referencedEntries.isEmpty() -> "未绑定应用"
        else -> {
            val preview = referencedEntries.take(2).joinToString("、") { it.title }
            val suffix = if (referencedEntries.size > 2) " 等" else ""
            "${referencedEntries.size} 个应用 · $preview$suffix"
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_${profile.id}"),
        shape = shape,
        color = colors.card,
        contentColor = scheme.onSurface,
        border = if (isDeleting || resolvedProxy.isMissing) {
            BorderStroke(1.dp, scheme.error.copy(alpha = 0.5f))
        } else {
            null
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 68.dp)
                    .clickable(enabled = !isDeleting, onClick = onClick)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProfileAvatar(name = profile.name, size = 40.dp, isError = isDeleting || resolvedProxy.isMissing)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isDeleting) scheme.error else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!isDeleting) {
                        val proxyIcon = when (resolvedProxy) {
                            is ResolvedProfileProxy.PinnedMissing -> AppIcons.Warning
                            is ResolvedProfileProxy.PinnedReady -> AppIcons.Pin
                            else -> AppIcons.Globe
                        }
                        val proxyTint = when (resolvedProxy) {
                            is ResolvedProfileProxy.PinnedMissing -> scheme.error
                            is ResolvedProfileProxy.PinnedReady -> scheme.primary
                            else -> scheme.onSurfaceVariant
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.testTag("profile_proxy_summary_${profile.id}"),
                        ) {
                            Icon(
                                imageVector = proxyIcon,
                                contentDescription = null,
                                tint = proxyTint,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = resolvedProxy.bindingSummary(),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (resolvedProxy.isPinned) FontWeight.Medium else FontWeight.Normal,
                                color = proxyTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (!isDeleting) {
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (index < total - 1) {
                InsetDivider(startIndent = 66.dp)
            }
        }
    }
}

@Composable
private fun ProfileActionSheet(
    profile: AccountProfile,
    referencedEntries: List<AppEntry>,
    resolvedProxy: ResolvedProfileProxy,
    busy: Boolean,
    onDismiss: () -> Unit,
    onChooseProxy: () -> Unit,
    onRename: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showAllEntries by remember(profile.id) { mutableStateOf(false) }
    val hasReferences = referencedEntries.isNotEmpty()
    val visibleEntries = if (showAllEntries) referencedEntries else referencedEntries.take(SHEET_ENTRY_PREVIEW_LIMIT)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AIBrowserTheme.colors.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProfileAvatar(name = profile.name, size = 42.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (hasReferences) "关联 ${referencedEntries.size} 个应用入口" else "未关联应用入口",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (hasReferences) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        visibleEntries.forEach { entry ->
                            BoundEntryMiniRow(entry)
                        }
                        if (referencedEntries.size > SHEET_ENTRY_PREVIEW_LIMIT) {
                            TextButton(
                                onClick = { showAllEntries = !showAllEntries },
                                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                Text(
                                    if (showAllEntries) "收起" else "查看全部 ${referencedEntries.size} 个应用",
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            InsetDivider(startIndent = 0.dp)

            SheetActionRow(
                icon = when (resolvedProxy) {
                    is ResolvedProfileProxy.PinnedMissing -> AppIcons.Warning
                    is ResolvedProfileProxy.PinnedReady -> AppIcons.Pin
                    else -> AppIcons.Globe
                },
                label = "代理节点",
                subtitle = resolvedProxy.bindingSummary(),
                destructive = resolvedProxy.isMissing,
                enabled = !busy,
                onClick = onChooseProxy,
                modifier = Modifier.testTag("profile_proxy_${profile.id}"),
            )
            SheetActionRow(
                icon = AppIcons.Edit,
                label = "重命名",
                onClick = onRename,
                modifier = Modifier.testTag("profile_rename_${profile.id}"),
            )
            SheetActionRow(
                icon = AppIcons.ClearData,
                label = "清除浏览数据",
                subtitle = "清空登录状态、Cookie 与缓存",
                onClick = onClear,
                modifier = Modifier.testTag("profile_clear_${profile.id}"),
            )
            SheetActionRow(
                icon = AppIcons.Delete,
                label = "删除账号",
                subtitle = if (hasReferences) "需先在首页解绑或移除关联应用" else null,
                destructive = !hasReferences,
                onClick = onDelete,
                modifier = Modifier.testTag("profile_delete_${profile.id}"),
            )
        }
    }
}

@Composable
private fun BoundEntryMiniRow(entry: AppEntry) {
    val mark = remember(entry.url, entry.title) { ServiceMarks.forEntry(entry.url, entry.title) }
    val host = remember(entry.url) { displayHostOf(entry.url) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ServiceMark(mark, 26.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$host · ${routeModeShortLabel(entry.mode)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EmptyProfilesCard(onCreateClick: () -> Unit) {
    GroupedSurface {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "还没有账号 Profile",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "新建账号用于隔离不同登录身份",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            FilledTonalButton(
                onClick = onCreateClick,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
            ) {
                Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("新建账号 Profile")
            }
        }
    }
}

@Composable
private fun CreateProfileDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draftName by rememberSaveable { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val validation = remember(draftName) { validateDisplayName(draftName, "账号名称") }
    val showError = attempted && validation is NameValidation.Invalid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建账号 Profile", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profiles_create_name_input"),
                    label = { Text("账号名称") },
                    placeholder = { Text("例如：工作、个人") },
                    singleLine = true,
                    isError = showError,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    supportingText = if (showError && validation is NameValidation.Invalid) {
                        { Text(validation.message, style = MaterialTheme.typography.bodySmall) }
                    } else if (validation.codePoints > 60) {
                        { Text("${validation.codePoints} / $MAX_NAME_CODE_POINTS", style = MaterialTheme.typography.bodySmall) }
                    } else {
                        null
                    },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    attempted = true
                    if (validation is NameValidation.Valid) onConfirm(validation.trimmed)
                },
                modifier = Modifier
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .testTag("profiles_create_confirm"),
            ) {
                Text("创建")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun RenameProfileDialog(
    profile: AccountProfile,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draftName by rememberSaveable(profile.id) { mutableStateOf(profile.name) }
    var attempted by rememberSaveable(profile.id) { mutableStateOf(false) }

    val validation = remember(draftName) { validateDisplayName(draftName, "账号名称") }
    val unchanged = validation is NameValidation.Valid && validation.trimmed == profile.name
    val showError = attempted && (validation is NameValidation.Invalid || unchanged)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名账号", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profiles_rename_input"),
                    label = { Text("新名称") },
                    singleLine = true,
                    isError = showError,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    supportingText = when {
                        attempted && validation is NameValidation.Invalid -> {
                            { Text(validation.message, style = MaterialTheme.typography.bodySmall) }
                        }
                        attempted && unchanged -> {
                            { Text("请输入不同的名称", style = MaterialTheme.typography.bodySmall) }
                        }
                        validation.codePoints > 60 -> {
                            { Text("${validation.codePoints} / $MAX_NAME_CODE_POINTS", style = MaterialTheme.typography.bodySmall) }
                        }
                        else -> null
                    },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    attempted = true
                    if (validation is NameValidation.Valid && !unchanged) onConfirm(validation.trimmed)
                },
                modifier = Modifier
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .testTag("profiles_rename_confirm"),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun ClearProfileConfirmDialog(
    profile: AccountProfile,
    affectedEntries: List<AppEntry>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("清除「${profile.name}」的数据？", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "将清空此账号的 Cookie、登录会话、本地存储和缓存，不可撤销；账号本身与入口卡片会保留。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (affectedEntries.isNotEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "将退出登录的应用（${affectedEntries.size}）：",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            affectedEntries.forEach { entry ->
                                Text(
                                    text = "• ${entry.title}（${displayHostOf(entry.url)}）",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .testTag("profiles_clear_confirm"),
            ) {
                Text("确认清除")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun DeleteProfileBlockedDialog(
    profile: AccountProfile,
    referencedEntries: List<AppEntry>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("无法删除「${profile.name}」", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "请先在首页将以下 ${referencedEntries.size} 个应用改绑到其他账号或移除入口：",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        referencedEntries.forEach { entry ->
                            Text(
                                text = "• ${entry.title}（${displayHostOf(entry.url)}）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .testTag("profiles_delete_blocked_ok"),
            ) {
                Text("知道了")
            }
        },
    )
}

@Composable
private fun DeleteProfileConfirmDialog(
    profile: AccountProfile,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("永久删除「${profile.name}」？", style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(
                text = "此操作不可撤销，将永久移除该账号及其全部浏览与登录数据，其他账号不受影响。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .testTag("profiles_delete_confirm"),
            ) {
                Text("永久删除")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
            ) {
                Text("取消")
            }
        },
    )
}
