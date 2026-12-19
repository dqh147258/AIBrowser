package app.aibrowser.browser

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import app.aibrowser.model.RouteMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** Compact native controls available before Gecko starts and when network qualification fails. */
internal class BrowserChrome(
    private val context: Context,
    onClose: () -> Unit,
    onMinimize: () -> Unit,
    onReload: () -> Unit,
    onRetry: () -> Unit,
) {
    private val palette = Palette.of(context)
    private val reducedMotion = readReducedMotion(context)
    private val preferredCardWidthPx = dp(if (context.resources.configuration.fontScale > 1.2f) 304 else 256)

    val root: View
    val contentHost: FrameLayout

    private val safeStage: FrameLayout
    private val menuTrigger: FrameLayout
    private val menuBackdrop: FrameLayout
    private val menuSafeArea: FrameLayout
    private val menuCard: MenuCardContainer
    private val menuHeader: LinearLayout
    private val menuOriginView: TextView
    private val menuMetaRow: LinearLayout
    private val menuModeBadge: TextView
    private val menuModeBackground: GradientDrawable
    private val menuProfileView: TextView
    private val menuNodeRow: LinearLayout
    private val menuNodeView: TextView
    private val reloadIcon: ReloadIconDrawable
    private val reloadRow: MenuActionRow
    private val minimizeRow: MenuActionRow

    private val cover: LinearLayout
    private val coverBadge: FrameLayout
    private val coverSpinner: ProgressBar
    private val coverGlyph: ImageView
    private val statusView: TextView
    private val loadProgress: ProgressBar
    private val retryButton: TextView
    private val noticeView: TextView

    private val actionMoveUpId = View.generateViewId()
    private val actionMoveDownId = View.generateViewId()

    private var menuOpen = false
    private var canReload = false
    private var triggerFraction = DEFAULT_TRIGGER_FRACTION
    private var triggerTopPx = 0
    private var triggerPositioned = false

    init {
        val rootLayout = ChromeRootLayout(
            context = context,
            isMenuOpen = { menuOpen },
            onEscape = { dismissMenu() },
        ).apply {
            setBackgroundColor(palette.canvas)
            clipChildren = false
            clipToPadding = false
        }

        safeStage = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        contentHost = FrameLayout(context).apply {
            setBackgroundColor(palette.canvas)
        }
        safeStage.addView(contentHost, FrameLayout.LayoutParams(MATCH, MATCH))

        loadProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(palette.primary)
            visibility = View.GONE
            contentDescription = "网页加载进度"
        }
        contentHost.addView(loadProgress, FrameLayout.LayoutParams(MATCH, dp(3), Gravity.TOP))

        // 启动 / 阻塞遮罩层
        cover = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            setBackgroundColor(palette.canvas)
            isClickable = true
            isFocusable = true
        }

        coverBadge = FrameLayout(context).apply {
            background = circleShape(palette.primarySoft)
        }
        coverSpinner = ProgressBar(context).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(palette.primary)
        }
        coverGlyph = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            visibility = View.GONE
        }
        coverBadge.addView(coverSpinner, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        coverBadge.addView(coverGlyph, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        cover.addView(coverBadge, LinearLayout.LayoutParams(dp(52), dp(52)))

        statusView = TextView(context).apply {
            text = "正在启动连接"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.ink)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        cover.addView(statusView, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })

        retryButton = TextView(context).apply {
            text = "重试连接"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.onPrimary)
            minHeight = dp(48)
            minWidth = dp(136)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            background = pillRipple(palette.primary, palette.ripple)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onRetry() }
        }
        ViewCompat.setAccessibilityDelegate(retryButton, buttonAccessibilityDelegate())
        cover.addView(retryButton, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(18) })
        contentHost.addView(cover, FrameLayout.LayoutParams(MATCH, MATCH))

        // 底部浮动轻提示条
        noticeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(palette.inverseInk)
            background = roundedShape(palette.inverseSurface, dp(14).toFloat())
            setPadding(dp(16), dp(10), dp(16), dp(10))
            elevation = dp(4).toFloat()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        contentHost.addView(
            noticeView,
            FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                bottomMargin = dp(16)
            },
        )

        // 停靠末端的克制悬浮菜单按钮（外层 48dp 完整触控热区，内层 34dp 轻量可见圆面，支持纵向拖动）
        val menuFace = FrameLayout(context).apply {
            background = floatingButtonDrawable()
            elevation = dp(3).toFloat()
            outlineProvider = ovalOutlineProvider()
            clipToOutline = true
            isDuplicateParentStateEnabled = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val menuGlyph = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(MenuIconDrawable(palette.ink, dp(18)))
        }
        menuFace.addView(menuGlyph, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))

        menuTrigger = TouchTargetFrameLayout(
            context = context,
            visualChild = menuFace,
            currentTopPx = { triggerTopPx },
            onVerticalDrag = { requestedTop -> dragTriggerTo(requestedTop) },
        ).apply {
            val touchSize = dp(48)
            minimumWidth = touchSize
            minimumHeight = touchSize
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            contentDescription = "浏览器菜单"
            setOnClickListener {
                if (menuOpen) dismissMenu() else openMenu()
            }
            addView(menuFace, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
        }
        ViewCompat.setAccessibilityDelegate(
            menuTrigger,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = BUTTON_CLASS_NAME
                    info.stateDescription = if (menuOpen) "已展开" else "已收起"
                    info.addAction(
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                            AccessibilityNodeInfoCompat.ACTION_CLICK,
                            if (menuOpen) "收起菜单" else "打开菜单",
                        ),
                    )
                    val (minTop, maxTop) = triggerBounds()
                    if (triggerTopPx > minTop) {
                        info.addAction(
                            AccessibilityNodeInfoCompat.AccessibilityActionCompat(actionMoveUpId, "向上移动菜单按钮"),
                        )
                    }
                    if (triggerTopPx < maxTop) {
                        info.addAction(
                            AccessibilityNodeInfoCompat.AccessibilityActionCompat(actionMoveDownId, "向下移动菜单按钮"),
                        )
                    }
                }

                override fun performAccessibilityAction(
                    host: View,
                    action: Int,
                    args: Bundle?,
                ): Boolean = when (action) {
                    actionMoveUpId -> {
                        nudgeTrigger(-0.15f)
                        true
                    }
                    actionMoveDownId -> {
                        nudgeTrigger(0.15f)
                        true
                    }
                    else -> super.performAccessibilityAction(host, action, args)
                }
            },
        )
        safeStage.addView(
            menuTrigger,
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
                marginEnd = dp(5)
            },
        )
        safeStage.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top > 0 && (bottom - top != oldBottom - oldTop || !triggerPositioned)) {
                updateTriggerPosition()
            }
        }

        rootLayout.addView(safeStage, FrameLayout.LayoutParams(MATCH, MATCH))

        // 悬浮菜单弹层（全屏外部点击蒙层 + 安全区/IME 内锚定卡片）
        menuBackdrop = FrameLayout(context).apply {
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
        }

        val menuScrim = View(context).apply {
            setBackgroundColor(palette.scrim)
            isClickable = true
            isFocusable = false
            contentDescription = "收起菜单"
            setOnClickListener { dismissMenu() }
        }
        ViewCompat.setAccessibilityDelegate(menuScrim, buttonAccessibilityDelegate())
        menuBackdrop.addView(menuScrim, FrameLayout.LayoutParams(MATCH, MATCH))

        menuSafeArea = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        val cardRadius = dp(16).toFloat()
        val borderInset = dp(1).coerceAtLeast(1)
        menuCard = MenuCardContainer(context, preferredCardWidthPx, dp(12)).apply {
            id = View.generateViewId()
            background = menuCardBackground(cardRadius)
            elevation = dp(8).toFloat()
            outlineProvider = roundedOutlineProvider(cardRadius)
            clipToOutline = true
            setPadding(borderInset, borderInset, borderInset, borderInset)
            isClickable = true
            isFocusable = false
        }
        ViewCompat.setAccessibilityPaneTitle(menuCard, "浏览器菜单")
        menuScrim.accessibilityTraversalAfter = menuCard.id

        val menuContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }

        menuHeader = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        ViewCompat.setScreenReaderFocusable(menuHeader, true)
        ViewCompat.setAccessibilityHeading(menuHeader, true)

        menuOriginView = TextView(context).apply {
            text = DEFAULT_ORIGIN
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.ink)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

        val stackMeta = context.resources.configuration.fontScale >= 1.35f
        menuMetaRow = LinearLayout(context).apply {
            orientation = if (stackMeta) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (stackMeta) Gravity.START else Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        menuModeBackground = roundedShape(palette.primarySoft, dp(6).toFloat())
        menuModeBadge = TextView(context).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.onPrimarySoft)
            background = menuModeBackground
            setPadding(dp(7), dp(2), dp(7), dp(2))
            isSingleLine = true
        }

        menuProfileView = TextView(context).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.muted)
            maxLines = if (stackMeta) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
        }

        menuMetaRow.addView(menuModeBadge, LinearLayout.LayoutParams(WRAP, WRAP))
        menuMetaRow.addView(
            menuProfileView,
            if (stackMeta) {
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) }
            } else {
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(8) }
            },
        )

        val menuNodeIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(NodeIconDrawable(palette.muted, dp(13)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        menuNodeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.muted)
            maxLines = if (stackMeta) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
        }
        menuNodeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(menuNodeIcon, LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(5) })
            addView(menuNodeView, LinearLayout.LayoutParams(0, WRAP, 1f))
        }

        menuHeader.addView(menuOriginView, LinearLayout.LayoutParams(MATCH, WRAP))
        menuHeader.addView(menuMetaRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        menuHeader.addView(menuNodeRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        menuContent.addView(menuHeader, LinearLayout.LayoutParams(MATCH, WRAP))

        val divider = View(context).apply { setBackgroundColor(palette.divider) }
        menuContent.addView(
            divider,
            LinearLayout.LayoutParams(MATCH, dp(1).coerceAtLeast(1)).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            },
        )

        reloadIcon = ReloadIconDrawable(palette.disabled, dp(19))
        reloadRow = createMenuActionRow(
            icon = reloadIcon,
            label = "刷新网页",
            onClick = {
                if (!canReload) return@createMenuActionRow
                dismissMenuInternal(restoreFocus = true)
                onReload()
            },
        )
        menuContent.addView(reloadRow.container, LinearLayout.LayoutParams(MATCH, WRAP))

        minimizeRow = createMenuActionRow(
            icon = MinimizeIconDrawable(palette.muted, dp(19)),
            label = "最小化",
            onClick = {
                dismissMenuInternal(restoreFocus = false)
                onMinimize()
            },
        )
        minimizeRow.container.visibility = View.GONE
        menuContent.addView(minimizeRow.container, LinearLayout.LayoutParams(MATCH, WRAP))

        val closeRow = createMenuActionRow(
            icon = CloseIconDrawable(palette.muted, dp(19)),
            label = "关闭",
            onClick = {
                dismissMenuInternal(restoreFocus = false)
                onClose()
            },
        )
        menuContent.addView(closeRow.container, LinearLayout.LayoutParams(MATCH, WRAP))

        val menuScroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = true
            addView(menuContent, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        menuCard.addView(menuScroll, FrameLayout.LayoutParams(MATCH, WRAP))

        menuSafeArea.addView(
            menuCard,
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            },
        )
        menuSafeArea.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (menuOpen && bottom - top != oldBottom - oldTop) {
                snapMenuCard()
            }
        }
        menuCard.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (menuOpen && menuCard.alpha >= 1f && bottom - top != oldBottom - oldTop) {
                positionMenuCard()
            }
        }
        menuBackdrop.addView(menuSafeArea, FrameLayout.LayoutParams(MATCH, MATCH))
        rootLayout.addView(menuBackdrop, FrameLayout.LayoutParams(MATCH, MATCH))

        updateReloadAvailability(enabled = false)

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val left = maxOf(bars.left, ime.left)
            val top = maxOf(bars.top, ime.top)
            val right = maxOf(bars.right, ime.right)
            val bottom = maxOf(bars.bottom, ime.bottom)
            applySafeInsets(left, top, right, bottom)
            insets.inset(left, top, right, bottom)
        }
        rootLayout.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    ViewCompat.requestApplyInsets(v)
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            },
        )

        root = rootLayout
    }

    fun dismissMenu(): Boolean = dismissMenuInternal(restoreFocus = true)

    fun pageProgress(value: Int?) {
        val loading = value != null && value < 100
        loadProgress.visibility = if (loading) View.VISIBLE else View.GONE
        if (loading) loadProgress.progress = (value ?: 0).coerceIn(2, 100)
    }

    fun postUi(action: () -> Unit) {
        contentHost.post(action)
    }

    fun render(
        title: String,
        profileName: String?,
        nodeLabel: String,
        mode: RouteMode,
        mask: Boolean,
        phase: String,
        code: String,
        notice: String,
        retryable: Boolean,
        canMinimize: Boolean,
        browserView: View? = null,
    ) {
        val cleanOrigin = title.trim().ifEmpty { DEFAULT_ORIGIN }
        menuOriginView.text = cleanOrigin

        val isFull = mode == RouteMode.FULL
        menuMetaRow.visibility = View.VISIBLE
        menuModeBadge.visibility = View.VISIBLE
        menuModeBadge.text = if (isFull) "全代理" else "分流"
        menuModeBadge.setTextColor(if (isFull) palette.onPrimarySoft else palette.onTertiarySoft)
        menuModeBackground.setColor(if (isFull) palette.primarySoft else palette.tertiarySoft)

        val cleanProfile = profileName?.trim().orEmpty()
        menuProfileView.text = cleanProfile
        menuProfileView.visibility = if (cleanProfile.isNotEmpty()) View.VISIBLE else View.GONE

        val cleanNode = nodeLabel.trim()
        if (cleanNode.isNotEmpty()) {
            menuNodeView.text = "节点：$cleanNode"
            menuNodeRow.visibility = View.VISIBLE
        } else {
            menuNodeView.text = ""
            menuNodeRow.visibility = View.GONE
        }

        statusView.text = when (phase) {
            "PAUSED" -> "连接已暂停"
            "BLOCKED" -> browserErrorMessage(code)
            "CHECKING" -> "正在验证浏览连接"
            else -> "正在启动连接"
        }

        updateCoverIndicator(phase)
        updateReloadAvailability(enabled = !mask)
        minimizeRow.container.visibility = if (canMinimize) View.VISIBLE else View.GONE
        cover.visibility = if (mask) View.VISIBLE else View.GONE
        browserView?.visibility = if (mask) View.INVISIBLE else View.VISIBLE
        retryButton.visibility = if (retryable) View.VISIBLE else View.GONE

        noticeView.text = notice
        noticeView.visibility = if (!mask && notice.isNotBlank()) View.VISIBLE else View.GONE
    }

    fun showError(code: String) {
        updateReloadAvailability(enabled = false)
        pageProgress(null)
        statusView.text = browserErrorMessage(code)
        updateCoverIndicator("BLOCKED")
        cover.visibility = View.VISIBLE
        retryButton.visibility = View.GONE
        noticeView.visibility = View.GONE
    }

    private fun openMenu() {
        if (menuOpen) return
        menuOpen = true
        menuBackdrop.animate().cancel()
        menuCard.animate().cancel()
        menuBackdrop.visibility = View.VISIBLE
        safeStage.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS

        if (reducedMotion) {
            menuBackdrop.alpha = 1f
            menuCard.alpha = 1f
            menuCard.scaleX = 1f
            menuCard.scaleY = 1f
            positionMenuCard()
            menuCard.post {
                if (menuOpen) positionMenuCard()
            }
        } else {
            menuBackdrop.alpha = 0f
            menuCard.alpha = 0f
            menuCard.scaleX = 0.94f
            menuCard.scaleY = 0.94f
            menuBackdrop.animate()
                .alpha(1f)
                .setDuration(130L)
                .setInterpolator(DecelerateInterpolator())
                .start()
            menuCard.post {
                if (!menuOpen) return@post
                val (cardTop, anchoredBelow) = computeMenuAnchor()
                val width = if (menuCard.width > 0) menuCard.width.toFloat() else preferredCardWidthPx.toFloat()
                val height = menuCard.height.toFloat()
                menuCard.pivotX = if (menuCard.layoutDirection == View.LAYOUT_DIRECTION_RTL) 0f else width
                menuCard.pivotY = if (anchoredBelow) 0f else height
                val slideOffset = if (anchoredBelow) -dp(4).toFloat() else dp(4).toFloat()
                menuCard.translationY = cardTop + slideOffset
                menuCard.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(cardTop.toFloat())
                    .setDuration(150L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }

        menuCard.post {
            if (menuOpen && menuCard.isAttachedToWindow) {
                menuHeader.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
            }
        }
    }

    private fun dismissMenuInternal(restoreFocus: Boolean): Boolean {
        if (!menuOpen) return false
        menuOpen = false
        menuBackdrop.animate().cancel()
        menuCard.animate().cancel()
        menuBackdrop.visibility = View.GONE
        menuBackdrop.alpha = 1f
        menuCard.alpha = 1f
        menuCard.scaleX = 1f
        menuCard.scaleY = 1f
        safeStage.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (restoreFocus && menuTrigger.isAttachedToWindow) {
            menuTrigger.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
        }
        return true
    }

    private fun triggerBounds(): Pair<Int, Int> {
        val safeHeight = safeStage.height
        if (safeHeight <= 0) return 0 to 0
        val triggerHeight = if (menuTrigger.height > 0) menuTrigger.height else dp(48)
        val edgeMargin = dp(5)
        val maxTop = (safeHeight - triggerHeight - edgeMargin).coerceAtLeast(0)
        val minTop = minOf(edgeMargin, maxTop)
        return minTop to maxTop
    }

    private fun updateTriggerPosition() {
        val (minTop, maxTop) = triggerBounds()
        val track = maxTop - minTop
        val top = (minTop + (track * triggerFraction).roundToInt()).coerceIn(minTop, maxTop)
        applyTriggerTop(top)
    }

    private fun dragTriggerTo(requestedTop: Int) {
        val (minTop, maxTop) = triggerBounds()
        val clamped = requestedTop.coerceIn(minTop, maxTop)
        val track = maxTop - minTop
        if (track > 0) {
            triggerFraction = ((clamped - minTop).toFloat() / track.toFloat()).coerceIn(0f, 1f)
        }
        applyTriggerTop(clamped)
    }

    private fun nudgeTrigger(deltaFraction: Float) {
        triggerFraction = (triggerFraction + deltaFraction).coerceIn(0f, 1f)
        updateTriggerPosition()
    }

    private fun applyTriggerTop(topPx: Int) {
        triggerPositioned = true
        triggerTopPx = topPx
        val targetY = topPx.toFloat()
        if (menuTrigger.translationY != targetY) {
            menuTrigger.translationY = targetY
        }
        if (menuOpen) {
            snapMenuCard()
        }
    }

    private fun computeMenuAnchor(): Pair<Int, Boolean> {
        val safeHeight = if (menuSafeArea.height > 0) {
            (menuSafeArea.height - menuSafeArea.paddingTop - menuSafeArea.paddingBottom).coerceAtLeast(0)
        } else {
            safeStage.height.coerceAtLeast(0)
        }
        val cardHeight = menuCard.height.takeIf { it > 0 } ?: menuCard.measuredHeight
        val margin = dp(12)
        val maxTop = (safeHeight - cardHeight - margin).coerceAtLeast(0)
        val minTop = minOf(margin, maxTop)

        val triggerHeight = if (menuTrigger.height > 0) menuTrigger.height else dp(48)
        val faceInset = ((triggerHeight - dp(34)) / 2).coerceAtLeast(0)
        val faceTop = triggerTopPx + faceInset
        val faceBottom = triggerTopPx + triggerHeight - faceInset
        val gap = dp(6)

        val belowTop = faceBottom + gap
        val aboveTop = faceTop - gap - cardHeight
        val spaceBelow = safeHeight - margin - belowTop
        val spaceAbove = faceTop - gap - minTop

        return when {
            belowTop <= maxTop -> belowTop.coerceIn(minTop, maxTop) to true
            aboveTop >= minTop -> aboveTop.coerceIn(minTop, maxTop) to false
            spaceBelow >= spaceAbove -> belowTop.coerceIn(minTop, maxTop) to true
            else -> aboveTop.coerceIn(minTop, maxTop) to false
        }
    }

    private fun positionMenuCard(): Pair<Int, Boolean> {
        val anchor = computeMenuAnchor()
        menuCard.translationY = anchor.first.toFloat()
        return anchor
    }

    private fun snapMenuCard() {
        menuCard.animate().cancel()
        menuCard.alpha = 1f
        menuCard.scaleX = 1f
        menuCard.scaleY = 1f
        positionMenuCard()
    }

    private fun updateReloadAvailability(enabled: Boolean) {
        canReload = enabled
        reloadRow.container.isEnabled = enabled
        reloadRow.container.isClickable = enabled
        reloadRow.container.isFocusable = enabled
        reloadRow.label.isEnabled = enabled
        reloadIcon.setColor(if (enabled) palette.muted else palette.disabled)
        reloadRow.label.setTextColor(if (enabled) palette.ink else palette.disabled)
    }

    private fun updateCoverIndicator(phase: String) {
        when (phase) {
            "BLOCKED" -> {
                coverBadge.background = circleShape(palette.errorSoft)
                coverSpinner.visibility = View.GONE
                coverGlyph.visibility = View.VISIBLE
                coverGlyph.setImageDrawable(AlertIconDrawable(palette.error, dp(22)))
            }
            "PAUSED" -> {
                coverBadge.background = circleShape(palette.mutedSoft)
                coverSpinner.visibility = View.GONE
                coverGlyph.visibility = View.VISIBLE
                coverGlyph.setImageDrawable(PauseIconDrawable(palette.muted, dp(22)))
            }
            else -> {
                coverBadge.background = circleShape(palette.primarySoft)
                if (reducedMotion) {
                    coverSpinner.visibility = View.GONE
                    coverGlyph.visibility = View.VISIBLE
                    coverGlyph.setImageDrawable(StaticBusyDrawable(palette.primary, dp(22)))
                } else {
                    coverSpinner.visibility = View.VISIBLE
                    coverGlyph.visibility = View.GONE
                }
            }
        }
    }

    private fun applySafeInsets(left: Int, top: Int, right: Int, bottom: Int) {
        val stageParams = safeStage.layoutParams as FrameLayout.LayoutParams
        if (stageParams.leftMargin != left ||
            stageParams.topMargin != top ||
            stageParams.rightMargin != right ||
            stageParams.bottomMargin != bottom
        ) {
            stageParams.setMargins(left, top, right, bottom)
            safeStage.layoutParams = stageParams
        }
        if (menuSafeArea.paddingLeft != left ||
            menuSafeArea.paddingTop != top ||
            menuSafeArea.paddingRight != right ||
            menuSafeArea.paddingBottom != bottom
        ) {
            menuSafeArea.setPadding(left, top, right, bottom)
            if (menuOpen) {
                menuSafeArea.post {
                    if (menuOpen) snapMenuCard()
                }
            }
        }
    }

    private fun createMenuActionRow(
        icon: Drawable,
        label: String,
        onClick: () -> Unit,
    ): MenuActionRow {
        val iconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(icon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val labelView = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
            setTextColor(palette.ink)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = actionRowRipple()
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(iconView, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
            addView(labelView, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        ViewCompat.setScreenReaderFocusable(row, true)
        ViewCompat.setAccessibilityDelegate(row, buttonAccessibilityDelegate())
        return MenuActionRow(row, labelView)
    }

    private fun buttonAccessibilityDelegate(): AccessibilityDelegateCompat =
        object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfoCompat,
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = BUTTON_CLASS_NAME
                if (!host.isEnabled) {
                    info.isClickable = false
                    info.removeAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK)
                }
            }
        }

    private fun floatingButtonDrawable(): Drawable {
        val normal = circleShape(palette.fabSurface).apply {
            setStroke(dp(1).coerceAtLeast(1), palette.fabBorder)
        }
        val focused = circleShape(palette.fabSurface).apply {
            setStroke(dp(2).coerceAtLeast(2), palette.focusRing)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
        return RippleDrawable(ColorStateList.valueOf(palette.ripple), states, circleShape(Color.WHITE))
    }

    private fun menuCardBackground(radiusPx: Float): GradientDrawable =
        roundedShape(palette.menuSurface, radiusPx).apply {
            setStroke(dp(1).coerceAtLeast(1), palette.menuBorder)
        }

    private fun actionRowRipple(): Drawable {
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
        }
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
            setStroke(dp(2).coerceAtLeast(2), palette.focusRing)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(palette.ripple), states, mask)
    }

    private fun circleShape(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun roundedShape(color: Int, radiusPx: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(color)
    }

    private fun pillRipple(fillColor: Int, rippleColor: Int): Drawable {
        val radius = dp(14).toFloat()
        val normal = roundedShape(fillColor, radius)
        val focused = roundedShape(fillColor, radius).apply {
            setStroke(dp(2).coerceAtLeast(2), palette.focusRing)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
        return RippleDrawable(
            ColorStateList.valueOf(rippleColor),
            states,
            roundedShape(Color.WHITE, radius),
        )
    }

    private fun ovalOutlineProvider(): ViewOutlineProvider =
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }

    private fun roundedOutlineProvider(radiusPx: Float): ViewOutlineProvider =
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private class MenuActionRow(
        val container: LinearLayout,
        val label: TextView,
    )

    private class ChromeRootLayout(
        context: Context,
        private val isMenuOpen: () -> Boolean,
        private val onEscape: () -> Boolean,
    ) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && isMenuOpen()) {
                if (event.action == KeyEvent.ACTION_DOWN) return true
                if (event.action == KeyEvent.ACTION_UP && onEscape()) return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    private class TouchTargetFrameLayout(
        context: Context,
        private val visualChild: View,
        private val currentTopPx: () -> Int,
        private val onVerticalDrag: (Int) -> Unit,
    ) : FrameLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var dragStartTop = 0
        private var dragging = false

        override fun drawableHotspotChanged(x: Float, y: Float) {
            super.drawableHotspotChanged(x, y)
            visualChild.drawableHotspotChanged(x - visualChild.left, y - visualChild.top)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragStartTop = currentTopPx()
                    dragging = false
                    return super.onTouchEvent(event)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && abs(dy) >= touchSlop && abs(dy) >= abs(dx)) {
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        super.onTouchEvent(cancel)
                        cancel.recycle()
                        isPressed = false
                        cancelLongPress()
                    }
                    if (dragging) {
                        onVerticalDrag(dragStartTop + dy.roundToInt())
                        return true
                    }
                    return super.onTouchEvent(event)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                        isPressed = false
                        return true
                    }
                    return super.onTouchEvent(event)
                }
                else -> return super.onTouchEvent(event)
            }
        }

        override fun performClick(): Boolean = super.performClick()
    }

    private class MenuCardContainer(
        context: Context,
        private val preferredWidthPx: Int,
        private val verticalMarginPx: Int,
    ) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val widthMode = MeasureSpec.getMode(widthMeasureSpec)
            val widthSize = MeasureSpec.getSize(widthMeasureSpec)
            val targetWidth = if (widthMode == MeasureSpec.UNSPECIFIED) {
                preferredWidthPx
            } else {
                minOf(preferredWidthPx, widthSize)
            }
            val heightMode = MeasureSpec.getMode(heightMeasureSpec)
            val heightSize = MeasureSpec.getSize(heightMeasureSpec)
            val cappedHeightSpec = if (heightMode != MeasureSpec.UNSPECIFIED) {
                val clearance = verticalMarginPx * 2
                val maxHeight = if (heightSize > clearance + verticalMarginPx) {
                    heightSize - clearance
                } else {
                    heightSize
                }
                MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST)
            } else {
                heightMeasureSpec
            }
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY),
                cappedHeightSpec,
            )
        }
    }

    private class Palette(
        val canvas: Int,
        val menuSurface: Int,
        val menuBorder: Int,
        val divider: Int,
        val fabSurface: Int,
        val fabBorder: Int,
        val scrim: Int,
        val ink: Int,
        val muted: Int,
        val disabled: Int,
        val primary: Int,
        val onPrimary: Int,
        val primarySoft: Int,
        val onPrimarySoft: Int,
        val tertiarySoft: Int,
        val onTertiarySoft: Int,
        val error: Int,
        val errorSoft: Int,
        val mutedSoft: Int,
        val inverseSurface: Int,
        val inverseInk: Int,
        val ripple: Int,
        val focusRing: Int,
    ) {
        companion object {
            fun of(context: Context): Palette {
                val night = context.resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                return if (night) {
                    Palette(
                        canvas = 0xFF0E1413.toInt(),
                        menuSurface = 0xFF1B2422.toInt(),
                        menuBorder = 0xFF283330.toInt(),
                        divider = 0xFF222C29.toInt(),
                        fabSurface = 0xEB1B2422.toInt(),
                        fabBorder = 0x38EAF0ED.toInt(),
                        scrim = 0x4D000000.toInt(),
                        ink = 0xFFEAF0ED.toInt(),
                        muted = 0xFF9EACA7.toInt(),
                        disabled = 0xFF63706B.toInt(),
                        primary = 0xFF78D6BE.toInt(),
                        onPrimary = 0xFF03352B.toInt(),
                        primarySoft = 0xFF12483E.toInt(),
                        onPrimarySoft = 0xFFB6F2E2.toInt(),
                        tertiarySoft = 0xFF2C3366.toInt(),
                        onTertiarySoft = 0xFFE3E6FF.toInt(),
                        error = 0xFFF49B97.toInt(),
                        errorSoft = 0xFF5A1A18.toInt(),
                        mutedSoft = 0xFF232D2A.toInt(),
                        inverseSurface = 0xFFEAF0ED.toInt(),
                        inverseInk = 0xFF1D2624.toInt(),
                        ripple = 0x33FFFFFF.toInt(),
                        focusRing = 0xFF89B4F8.toInt(),
                    )
                } else {
                    Palette(
                        canvas = 0xFFF4F6F4.toInt(),
                        menuSurface = 0xFFFFFFFF.toInt(),
                        menuBorder = 0xFFE3E8E5.toInt(),
                        divider = 0xFFEBEFED.toInt(),
                        fabSurface = 0xEBFFFFFF.toInt(),
                        fabBorder = 0x33141D1B.toInt(),
                        scrim = 0x24000000.toInt(),
                        ink = 0xFF141D1B.toInt(),
                        muted = 0xFF505D59.toInt(),
                        disabled = 0xFF8A9692.toInt(),
                        primary = 0xFF19695B.toInt(),
                        onPrimary = Color.WHITE,
                        primarySoft = 0xFFDCF1EA.toInt(),
                        onPrimarySoft = 0xFF08332B.toInt(),
                        tertiarySoft = 0xFFE7E9FA.toInt(),
                        onTertiarySoft = 0xFF1B2358.toInt(),
                        error = 0xFFB92B27.toInt(),
                        errorSoft = 0xFFFBE9E8.toInt(),
                        mutedSoft = 0xFFE6ECE9.toInt(),
                        inverseSurface = 0xFF232E2B.toInt(),
                        inverseInk = 0xFFEFF4F1.toInt(),
                        ripple = 0x22000000.toInt(),
                        focusRing = 0xFF0E60CC.toInt(),
                    )
                }
            }
        }
    }

    private abstract class VectorGlyphDrawable(
        color: Int,
        private val sizePx: Int,
    ) : Drawable() {
        protected val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        protected val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }

        fun setColor(color: Int) {
            if (strokePaint.color == color && fillPaint.color == color) return
            strokePaint.color = color
            fillPaint.color = color
            invalidateSelf()
        }

        override fun getIntrinsicWidth(): Int = sizePx
        override fun getIntrinsicHeight(): Int = sizePx
        override fun setAlpha(alpha: Int) {
            strokePaint.alpha = alpha
            fillPaint.alpha = alpha
        }
        override fun setColorFilter(colorFilter: ColorFilter?) {
            strokePaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }
        @Deprecated("Deprecated in Drawable")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class MenuIconDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val scale = minOf(bounds.width(), bounds.height()) / 24f
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(scale, scale)
            strokePaint.strokeWidth = 2.1f
            canvas.drawLine(4.5f, 7f, 19.5f, 7f, strokePaint)
            canvas.drawLine(4.5f, 12f, 19.5f, 12f, strokePaint)
            canvas.drawLine(4.5f, 17f, 19.5f, 17f, strokePaint)
            canvas.restore()
        }
    }

    private class ReloadIconDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val scale = bounds.width() / 24f
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(scale, scale)
            strokePaint.strokeWidth = 2f
            canvas.drawArc(4f, 4f, 20f, 20f, 24f, 295f, false, strokePaint)
            val tip = Path().apply { moveTo(20f, 3f); lineTo(20f, 8f); lineTo(15f, 8f) }
            canvas.drawPath(tip, strokePaint)
            canvas.restore()
        }
    }

    private class MinimizeIconDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val pad = bounds.width() * 0.18f
            val y = bounds.exactCenterY()
            strokePaint.strokeWidth = bounds.width() * 0.105f
            canvas.drawLine(bounds.left + pad, y, bounds.right - pad, y, strokePaint)
        }
    }

    private class CloseIconDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            val pad = s * 0.22f
            strokePaint.strokeWidth = s * 0.105f
            canvas.drawLine(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad, strokePaint)
            canvas.drawLine(b.right - pad, b.top + pad, b.left + pad, b.bottom - pad, strokePaint)
        }
    }

    private class AlertIconDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            val cx = b.exactCenterX()
            strokePaint.strokeWidth = s * 0.11f
            canvas.drawLine(cx, b.top + s * 0.22f, cx, b.top + s * 0.58f, strokePaint)
            canvas.drawCircle(cx, b.top + s * 0.76f, s * 0.075f, fillPaint)
        }
    }

    private class PauseIconDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            strokePaint.strokeWidth = s * 0.12f
            canvas.drawLine(b.left + s * 0.36f, b.top + s * 0.26f, b.left + s * 0.36f, b.bottom - s * 0.26f, strokePaint)
            canvas.drawLine(b.left + s * 0.64f, b.top + s * 0.26f, b.left + s * 0.64f, b.bottom - s * 0.26f, strokePaint)
        }
    }

    private class StaticBusyDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            val inset = s * 0.16f
            strokePaint.strokeWidth = s * 0.11f
            val path = Path().apply {
                addArc(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset, -90f, 260f)
            }
            canvas.drawPath(path, strokePaint)
        }
    }

    private class NodeIconDrawable(color: Int, sizePx: Int) : VectorGlyphDrawable(color, sizePx) {
        override fun draw(canvas: Canvas) {
            val scale = minOf(bounds.width(), bounds.height()) / 24f
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(scale, scale)
            strokePaint.strokeWidth = 1.9f
            canvas.drawCircle(12f, 12f, 8.8f, strokePaint)
            canvas.drawLine(3.4f, 12f, 20.6f, 12f, strokePaint)
            canvas.drawOval(7.6f, 3.2f, 16.4f, 20.8f, strokePaint)
            canvas.restore()
        }
    }

    companion object {
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        private const val DEFAULT_ORIGIN = "浏览器"
        private const val BUTTON_CLASS_NAME = "android.widget.Button"
        private const val DEFAULT_TRIGGER_FRACTION = 0.35f

        fun browserErrorMessage(code: String): String = when (code) {
            "FENCE_UNAVAILABLE" -> "此设备未通过网络隔离检查，网页已停止加载。请关闭返回。"
            "STALE_LEASE" -> "浏览会话已结束，请返回重新打开"
            "PROFILE_BUSY" -> "账号浏览数据仍在使用"
            "BROWSER_STOPPED" -> "网页进程已退出，请返回重新打开"
            "NO_NODE" -> "当前没有代理节点"
            "KEY_UNAVAILABLE" -> "节点密钥不可用"
            else -> "当前连接方式暂不可用"
        }

        private fun readReducedMotion(context: Context): Boolean = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}
