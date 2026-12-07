@file:OptIn(ExperimentalMaterial3Api::class)

package app.aibrowser.ui.entry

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aibrowser.model.AccountProfile
import app.aibrowser.model.AppEntry
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProfileState
import app.aibrowser.model.RouteMode
import app.aibrowser.ui.components.AppIcons
import app.aibrowser.ui.components.CompactTopBar
import app.aibrowser.ui.components.GroupedSurface
import app.aibrowser.ui.components.InlineAlertBanner
import app.aibrowser.ui.components.InsetDivider
import app.aibrowser.ui.components.MAX_NAME_CODE_POINTS
import app.aibrowser.ui.components.NameValidation
import app.aibrowser.ui.components.ProfileAvatar
import app.aibrowser.ui.components.ResolvedProfileProxy
import app.aibrowser.ui.components.SectionLabel
import app.aibrowser.ui.components.UrlValidation
import app.aibrowser.ui.components.bindingSummary
import app.aibrowser.ui.components.editorTargetLabel
import app.aibrowser.ui.components.resolveProfileProxy
import app.aibrowser.ui.components.validateDisplayName
import app.aibrowser.ui.components.validateWebUrl
import app.aibrowser.ui.home.ServiceMark
import app.aibrowser.ui.home.ServiceMarks
import app.aibrowser.ui.home.routeModeLabel
import app.aibrowser.ui.theme.AIBrowserDimens
import app.aibrowser.ui.theme.AIBrowserTheme

private const val INLINE_PROFILE_LIMIT = 5

@Composable
fun EntryEditorScreen(
    entry: AppEntry?,
    profiles: List<AccountProfile>,
    nodes: List<NodeSummary>,
    defaultNodeId: String?,
    onBack: () -> Unit,
    onSave: (String, String, String, RouteMode) -> Unit,
    onCreateProfile: (String) -> Unit,
) {
    val isEditing = entry != null
    val activeProfiles = remember(profiles) { profiles.filter { it.state == ProfileState.ACTIVE } }
    val nodesById = remember(nodes) { nodes.associateBy { it.id } }

    var title by rememberSaveable(entry?.id) { mutableStateOf(entry?.title.orEmpty()) }
    var url by rememberSaveable(entry?.id) { mutableStateOf(entry?.url.orEmpty()) }
    var selectedProfileId by rememberSaveable(entry?.id) { mutableStateOf(entry?.profileId.orEmpty()) }
    var selectedModeName by rememberSaveable(entry?.id) { mutableStateOf((entry?.mode ?: RouteMode.FULL).name) }
    var titleTouched by rememberSaveable(entry?.id) { mutableStateOf(false) }
    var urlTouched by rememberSaveable(entry?.id) { mutableStateOf(false) }
    var submitAttempted by rememberSaveable(entry?.id) { mutableStateOf(false) }

    var showProfileSheet by rememberSaveable { mutableStateOf(false) }
    var showCreateProfileDialog by rememberSaveable { mutableStateOf(false) }
    var pendingCreatedProfileName by rememberSaveable { mutableStateOf<String?>(null) }
    var knownProfileIds by remember { mutableStateOf(profiles.map { it.id }.toSet()) }

    LaunchedEffect(activeProfiles, pendingCreatedProfileName) {
        val pendingName = pendingCreatedProfileName
        if (pendingName != null) {
            val newlyAdded = activeProfiles.firstOrNull { it.id !in knownProfileIds && it.name == pendingName }
                ?: activeProfiles.firstOrNull { it.id !in knownProfileIds }
            if (newlyAdded != null) {
                selectedProfileId = newlyAdded.id
                pendingCreatedProfileName = null
            }
        } else if (!isEditing && selectedProfileId.isBlank() && activeProfiles.isNotEmpty()) {
            selectedProfileId = activeProfiles.first().id
        }
        knownProfileIds = profiles.map { it.id }.toSet()
    }

    val selectedMode = remember(selectedModeName) {
        RouteMode.entries.firstOrNull { it.name == selectedModeName } ?: RouteMode.FULL
    }
    val selectedProfile = remember(activeProfiles, selectedProfileId) {
        activeProfiles.firstOrNull { it.id == selectedProfileId }
    }
    val selectedResolvedProxy = remember(selectedProfile, defaultNodeId, nodesById) {
        selectedProfile?.let { resolveProfileProxy(it.pinnedNodeId, defaultNodeId, nodesById) }
    }
    val originalProfileUnavailable = remember(profiles, selectedProfileId, selectedProfile) {
        if (selectedProfileId.isBlank() || selectedProfile != null) {
            null
        } else {
            val matching = profiles.firstOrNull { it.id == selectedProfileId }
            if (matching?.state == ProfileState.DELETING) {
                "原账号「${matching.name}」正在删除，请改选其他账号。"
            } else {
                "原账号已不可用，请重新选择。"
            }
        }
    }

    val titleValidation = remember(title) { validateDisplayName(title, "应用名称") }
    val urlValidation = remember(url) { validateWebUrl(url) }
    val showTitleError = (titleTouched || submitAttempted) && titleValidation is NameValidation.Invalid
    val showUrlError = (urlTouched || submitAttempted) && urlValidation is UrlValidation.Invalid
    val showProfileError = submitAttempted && selectedProfile == null

    val handleSave: () -> Unit = {
        submitAttempted = true
        titleTouched = true
        urlTouched = true
        if (
            titleValidation is NameValidation.Valid &&
            urlValidation is UrlValidation.Valid &&
            selectedProfile != null
        ) {
            onSave(titleValidation.trimmed, urlValidation.trimmed, selectedProfile.id, selectedMode)
        }
    }

    val scrollState = rememberScrollState()
    val scrolled by remember { derivedStateOf { scrollState.value > 0 } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CompactTopBar(
                title = if (isEditing) "编辑应用" else "添加应用",
                onBack = onBack,
                backTestTag = "entry_back_button",
                scrolled = scrolled,
            )
        },
        bottomBar = {
            SaveBottomBar(
                isEditing = isEditing,
                hasValidationBlocker = submitAttempted && (
                    titleValidation !is NameValidation.Valid ||
                        urlValidation !is UrlValidation.Valid ||
                        selectedProfile == null
                    ),
                onSaveClick = handleSave,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = AIBrowserDimens.MaxFormWidth)
                    .verticalScroll(scrollState)
                    .padding(horizontal = AIBrowserDimens.ScreenPadding, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LiveEntryPreview(
                    title = title,
                    url = url,
                    urlValidation = urlValidation,
                    profileName = selectedProfile?.name,
                    mode = selectedMode,
                    resolvedProxy = selectedResolvedProxy,
                )

                BasicFieldsCard(
                    title = title,
                    onTitleChange = {
                        title = it
                        titleTouched = true
                    },
                    titleValidation = titleValidation,
                    showTitleError = showTitleError,
                    url = url,
                    onUrlChange = {
                        url = it
                        urlTouched = true
                    },
                    urlValidation = urlValidation,
                    showUrlError = showUrlError,
                )

                ProfilePickerSection(
                    activeProfiles = activeProfiles,
                    selectedProfile = selectedProfile,
                    selectedResolvedProxy = selectedResolvedProxy,
                    defaultNodeId = defaultNodeId,
                    nodesById = nodesById,
                    originalProfileUnavailable = originalProfileUnavailable,
                    showProfileError = showProfileError,
                    onSelectProfile = { id ->
                        selectedProfileId = id
                        pendingCreatedProfileName = null
                    },
                    onOpenSheet = { showProfileSheet = true },
                    onOpenCreate = { showCreateProfileDialog = true },
                )

                RouteModeSection(
                    selectedMode = selectedMode,
                    onSelectMode = { selectedModeName = it.name },
                )

                Spacer(Modifier.height(4.dp))
            }
        }
    }

    if (showProfileSheet) {
        ProfileSelectorSheet(
            profiles = activeProfiles,
            selectedProfileId = selectedProfileId,
            defaultNodeId = defaultNodeId,
            nodesById = nodesById,
            onDismiss = { showProfileSheet = false },
            onSelect = { id ->
                selectedProfileId = id
                pendingCreatedProfileName = null
                showProfileSheet = false
            },
            onCreateNew = {
                showProfileSheet = false
                showCreateProfileDialog = true
            },
        )
    }

    if (showCreateProfileDialog) {
        CreateProfileInlineDialog(
            onDismiss = { showCreateProfileDialog = false },
            onConfirm = { newName ->
                knownProfileIds = profiles.map { it.id }.toSet()
                pendingCreatedProfileName = newName
                showCreateProfileDialog = false
                onCreateProfile(newName)
            },
        )
    }
}

@Composable
private fun LiveEntryPreview(
    title: String,
    url: String,
    urlValidation: UrlValidation,
    profileName: String?,
    mode: RouteMode,
    resolvedProxy: ResolvedProfileProxy?,
) {
    val scheme = MaterialTheme.colorScheme
    val mark = remember(url, title) { ServiceMarks.forEntry(url, title.ifBlank { "A" }) }
    val displayTitle = title.trim().ifEmpty { "新应用" }
    val hostPart = (urlValidation as? UrlValidation.Valid)?.host
    val subtitle = listOfNotNull(hostPart, profileName, routeModeLabel(mode)).joinToString(" · ")

    GroupedSurface {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ServiceMark(mark, 42.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (title.isBlank()) {
                        scheme.onSurfaceVariant
                    } else {
                        scheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (resolvedProxy != null) {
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
                        modifier = Modifier.testTag("entry_preview_proxy_target"),
                    ) {
                        Icon(
                            imageVector = proxyIcon,
                            contentDescription = null,
                            tint = proxyTint,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "代理：${resolvedProxy.editorTargetLabel()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = proxyTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BasicFieldsCard(
    title: String,
    onTitleChange: (String) -> Unit,
    titleValidation: NameValidation,
    showTitleError: Boolean,
    url: String,
    onUrlChange: (String) -> Unit,
    urlValidation: UrlValidation,
    showUrlError: Boolean,
) {
    GroupedSurface {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = onTitleChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("entry_title_input"),
                label = { Text("应用名称") },
                placeholder = { Text("例如：Claude、Gemini · 工作") },
                singleLine = true,
                isError = showTitleError,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
                supportingText = if (showTitleError || titleValidation.codePoints > 60) {
                    {
                        val msg = if (showTitleError && titleValidation is NameValidation.Invalid) {
                            titleValidation.message
                        } else {
                            "${titleValidation.codePoints} / $MAX_NAME_CODE_POINTS"
                        }
                        Text(msg, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    null
                },
            )

            OutlinedTextField(
                value = url,
                onValueChange = onUrlChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("entry_url_input"),
                label = { Text("网站地址") },
                placeholder = { Text("https://example.com/") },
                singleLine = true,
                isError = showUrlError,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                trailingIcon = if (url.isNotEmpty()) {
                    {
                        IconButton(onClick = { onUrlChange("") }) {
                            Icon(AppIcons.Close, contentDescription = "清空网址")
                        }
                    }
                } else {
                    null
                },
                supportingText = when {
                    showUrlError && urlValidation is UrlValidation.Invalid -> {
                        { Text(urlValidation.message, style = MaterialTheme.typography.bodySmall) }
                    }
                    urlValidation is UrlValidation.Valid && urlValidation.scheme == "http" -> {
                        { Text("当前为 http://，建议使用 https://", style = MaterialTheme.typography.bodySmall) }
                    }
                    else -> null
                },
            )

            if (urlValidation is UrlValidation.Invalid && urlValidation.suggestedHttpsUrl != null) {
                AssistChip(
                    onClick = { onUrlChange(urlValidation.suggestedHttpsUrl) },
                    modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                    label = {
                        Text(
                            text = "补全为 ${urlValidation.suggestedHttpsUrl}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(AppIcons.Globe, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                )
            }
        }
    }
}

@Composable
private fun ProfilePickerSection(
    activeProfiles: List<AccountProfile>,
    selectedProfile: AccountProfile?,
    selectedResolvedProxy: ResolvedProfileProxy?,
    defaultNodeId: String?,
    nodesById: Map<String, NodeSummary>,
    originalProfileUnavailable: String?,
    showProfileError: Boolean,
    onSelectProfile: (String) -> Unit,
    onOpenSheet: () -> Unit,
    onOpenCreate: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(
            title = "账号 Profile",
            trailing = {
                TextButton(
                    onClick = onOpenCreate,
                    modifier = Modifier
                        .heightIn(min = AIBrowserDimens.MinTouchTarget)
                        .testTag("entry_create_profile_button"),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建")
                }
            },
        )

        if (originalProfileUnavailable != null) {
            InlineAlertBanner(icon = AppIcons.Warning, text = originalProfileUnavailable, isError = true)
        } else if (showProfileError) {
            InlineAlertBanner(icon = AppIcons.Warning, text = "请选择或新建一个账号 Profile。", isError = true)
        } else if (selectedResolvedProxy is ResolvedProfileProxy.PinnedMissing) {
            InlineAlertBanner(
                icon = AppIcons.Warning,
                text = "该账号的固定代理已缺失，保存后请在「账号 Profile」中重新选择。",
                isError = false,
            )
        }

        when {
            activeProfiles.isEmpty() -> {
                GroupedSurface {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "暂无可用账号",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = onOpenCreate,
                            modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                        ) {
                            Text("新建")
                        }
                    }
                }
            }

            activeProfiles.size <= INLINE_PROFILE_LIMIT -> {
                GroupedSurface(modifier = Modifier.selectableGroup()) {
                    activeProfiles.forEachIndexed { index, profile ->
                        val selected = profile.id == selectedProfile?.id
                        val resolved = remember(profile.pinnedNodeId, defaultNodeId, nodesById) {
                            resolveProfileProxy(profile.pinnedNodeId, defaultNodeId, nodesById)
                        }
                        ProfileOptionRow(
                            profile = profile,
                            resolvedProxy = resolved,
                            selected = selected,
                            onSelect = { onSelectProfile(profile.id) },
                        )
                        if (index < activeProfiles.lastIndex) {
                            InsetDivider(startIndent = 56.dp)
                        }
                    }
                }
            }

            else -> {
                GroupedSurface {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .clickable(onClick = onOpenSheet)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (selectedProfile != null) {
                            ProfileAvatar(name = selectedProfile.name, size = 32.dp, emphasized = true)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = selectedProfile.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (selectedResolvedProxy != null) {
                                    ProfileProxyInlineSummary(selectedResolvedProxy)
                                }
                            }
                        } else {
                            Text(
                                text = "请选择账号 Profile",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            text = "切换",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileProxyInlineSummary(resolvedProxy: ResolvedProfileProxy) {
    val scheme = MaterialTheme.colorScheme
    val tint = when (resolvedProxy) {
        is ResolvedProfileProxy.PinnedMissing -> scheme.error
        is ResolvedProfileProxy.PinnedReady -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    val icon = when (resolvedProxy) {
        is ResolvedProfileProxy.PinnedMissing -> AppIcons.Warning
        is ResolvedProfileProxy.PinnedReady -> AppIcons.Pin
        else -> AppIcons.Globe
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = resolvedProxy.bindingSummary(),
            style = MaterialTheme.typography.bodySmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProfileOptionRow(
    profile: AccountProfile,
    resolvedProxy: ResolvedProfileProxy,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(
                selected = selected,
                onClick = onSelect,
                role = Role.RadioButton,
            )
            .testTag("entry_profile_option_${profile.id}")
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProfileAvatar(
            name = profile.name,
            size = 30.dp,
            isError = resolvedProxy.isMissing,
            emphasized = selected && !resolvedProxy.isMissing,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = profile.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ProfileProxyInlineSummary(resolvedProxy)
        }
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun RouteModeSection(
    selectedMode: RouteMode,
    onSelectMode: (RouteMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title = "连接方式")
        GroupedSurface(modifier = Modifier.selectableGroup()) {
            RouteModeRow(
                icon = AppIcons.Shield,
                title = "全代理",
                summary = "全部流量经代理，登录更稳定",
                selected = selectedMode == RouteMode.FULL,
                onSelect = { onSelectMode(RouteMode.FULL) },
                testTag = "entry_mode_full",
            )
            InsetDivider(startIndent = 48.dp)
            RouteModeRow(
                icon = AppIcons.CallSplit,
                title = "按规则分流",
                summary = "按规则分流，部分网站可能直连",
                selected = selectedMode == RouteMode.RULES,
                onSelect = { onSelectMode(RouteMode.RULES) },
                testTag = "entry_mode_rules",
            )
        }
    }
}

@Composable
private fun RouteModeRow(
    icon: ImageVector,
    title: String,
    summary: String,
    selected: Boolean,
    onSelect: () -> Unit,
    testTag: String,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .selectable(
                selected = selected,
                onClick = onSelect,
                role = Role.RadioButton,
            )
            .testTag(testTag)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) scheme.primary else scheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = scheme.onSurface,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun SaveBottomBar(
    isEditing: Boolean,
    hasValidationBlocker: Boolean,
    onSaveClick: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HorizontalDivider(thickness = 0.75.dp, color = AIBrowserTheme.colors.divider)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = AIBrowserDimens.MaxFormWidth)
                    .padding(horizontal = AIBrowserDimens.ScreenPadding, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasValidationBlocker) {
                    Text(
                        text = "请先修正上方提示项",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Button(
                    onClick = onSaveClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("entry_save_button"),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        text = if (isEditing) "保存修改" else "保存并添加应用",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileSelectorSheet(
    profiles: List<AccountProfile>,
    selectedProfileId: String,
    defaultNodeId: String?,
    nodesById: Map<String, NodeSummary>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onCreateNew: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AIBrowserTheme.colors.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "选择账号 Profile",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onCreateNew,
                    modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                ) {
                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建")
                }
            }
            InsetDivider(startIndent = 0.dp)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .selectableGroup(),
            ) {
                itemsIndexed(profiles, key = { _, p -> p.id }) { index, profile ->
                    val resolved = remember(profile.pinnedNodeId, defaultNodeId, nodesById) {
                        resolveProfileProxy(profile.pinnedNodeId, defaultNodeId, nodesById)
                    }
                    ProfileOptionRow(
                        profile = profile,
                        resolvedProxy = resolved,
                        selected = profile.id == selectedProfileId,
                        onSelect = { onSelect(profile.id) },
                    )
                    if (index < profiles.lastIndex) {
                        InsetDivider(startIndent = 56.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateProfileInlineDialog(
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
                Text(
                    text = "新账号拥有独立的 Cookie 与登录空间。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("entry_new_profile_name_input"),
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
                    .testTag("entry_new_profile_confirm"),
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
