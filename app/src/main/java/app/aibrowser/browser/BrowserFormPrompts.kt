package app.aibrowser.browser

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import java.lang.ref.WeakReference
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate

/**
 * Native Android site dialogs for GeckoView standard JS prompts (`alert`, `confirm`, `prompt`)
 * and HTML `<select>` controls (`ChoicePrompt`: single, multiple, and menu, including `<optgroup>`,
 * separators, disabled items, and checked state).
 *
 * Enforces a single active dialog slot (no prompt queue), displays the parent-supplied host origin
 * separately from page-controlled content, disables Android autofill, makes zero network calls,
 * and guarantees every pending [GeckoResult] completes at most once across user actions,
 * navigation/background/detach cancellation, and Gecko engine dismissal.
 */
internal class BrowserFormPrompts {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var active: ActivePrompt? = null

    val hasActivePrompt: Boolean
        get() = active != null

    fun onAlertPrompt(
        activity: Activity?,
        session: GeckoSession,
        origin: String?,
        prompt: PromptDelegate.AlertPrompt,
    ): GeckoResult<PromptDelegate.PromptResponse> = beginPrompt(activity, session, prompt) { host, entry ->
        val palette = DialogPalette.of(host)
        val displayOrigin = sanitizeOrigin(origin)
        val messageText = sanitizeMessage(prompt.message)

        val body = createMessageContainer(
            context = host,
            palette = palette,
            message = messageText.ifEmpty { "（网页未提供提示内容）" },
            mutedPlaceholder = messageText.isEmpty(),
            maxHeightFraction = 0.42f,
        )
        val confirmButton = createPrimaryButton(host, palette, "确定") {
            complete(entry) { entry.prompt.dismiss() }
        }
        val actions = createActionBar(host, endButtons = listOf(confirmButton))

        buildDialog(
            activity = host,
            palette = palette,
            kindLabel = "网页提示",
            originLabel = displayOrigin,
            body = body,
            actions = actions,
            cancelOnTouchOutside = false,
            entry = entry,
        )
    }

    fun onButtonPrompt(
        activity: Activity?,
        session: GeckoSession,
        origin: String?,
        prompt: PromptDelegate.ButtonPrompt,
    ): GeckoResult<PromptDelegate.PromptResponse> = beginPrompt(activity, session, prompt) { host, entry ->
        val palette = DialogPalette.of(host)
        val displayOrigin = sanitizeOrigin(origin)
        val messageText = sanitizeMessage(prompt.message)

        val body = createMessageContainer(
            context = host,
            palette = palette,
            message = messageText.ifEmpty { "（网页请求确认操作）" },
            mutedPlaceholder = messageText.isEmpty(),
            maxHeightFraction = 0.42f,
        )
        val cancelButton = createSecondaryButton(host, palette, "取消") {
            complete(entry) { prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE) }
        }
        val confirmButton = createPrimaryButton(host, palette, "确定") {
            complete(entry) { prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE) }
        }
        val actions = createActionBar(host, endButtons = listOf(cancelButton, confirmButton))

        buildDialog(
            activity = host,
            palette = palette,
            kindLabel = "网页确认",
            originLabel = displayOrigin,
            body = body,
            actions = actions,
            cancelOnTouchOutside = false,
            entry = entry,
        )
    }

    fun onTextPrompt(
        activity: Activity?,
        session: GeckoSession,
        origin: String?,
        prompt: PromptDelegate.TextPrompt,
    ): GeckoResult<PromptDelegate.PromptResponse> = beginPrompt(activity, session, prompt) { host, entry ->
        val palette = DialogPalette.of(host)
        val displayOrigin = sanitizeOrigin(origin)
        val messageText = sanitizeMessage(prompt.message)
        val initialInput = sanitizeDefaultInput(prompt.defaultValue)

        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }

        if (messageText.isNotEmpty()) {
            body.addView(
                createMessageContainer(
                    context = host,
                    palette = palette,
                    message = messageText,
                    mutedPlaceholder = false,
                    maxHeightFraction = 0.26f,
                    bottomPaddingDp = 6,
                ),
                LinearLayout.LayoutParams(MATCH, WRAP),
            )
        }

        val input = EditText(host).apply {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            hint = "请输入内容"
            contentDescription = if (messageText.isNotEmpty()) messageText else "网页输入框"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(palette.ink)
            setHintTextColor(palette.muted)
            minHeight = dp(host, 48)
            setPadding(dp(host, 14), dp(host, 12), dp(host, 14), dp(host, 12))
            background = createInputBackground(host, palette)
            setText(initialInput)
            setSelection(text?.length ?: 0)
        }

        val submitInput = {
            complete(entry) { prompt.confirm(input.text?.toString().orEmpty()) }
        }
        input.setOnEditorActionListener { _, actionId, event ->
            val enterPressed = event != null && event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
            if (actionId == EditorInfo.IME_ACTION_DONE || enterPressed) {
                submitInput()
                true
            } else {
                false
            }
        }

        body.addView(
            input,
            LinearLayout.LayoutParams(MATCH, WRAP).apply {
                marginStart = dp(host, 20)
                marginEnd = dp(host, 20)
                topMargin = dp(host, if (messageText.isNotEmpty()) 6 else 16)
                bottomMargin = dp(host, 8)
            },
        )

        val cancelButton = createSecondaryButton(host, palette, "取消") {
            complete(entry) { entry.prompt.dismiss() }
        }
        val confirmButton = createPrimaryButton(host, palette, "确定") {
            submitInput()
        }
        val actions = createActionBar(host, endButtons = listOf(cancelButton, confirmButton))

        buildDialog(
            activity = host,
            palette = palette,
            kindLabel = "网页输入",
            originLabel = displayOrigin,
            body = body,
            actions = actions,
            cancelOnTouchOutside = false,
            entry = entry,
            requestSoftInput = true,
            initialFocusView = input,
        )
    }

    fun onChoicePrompt(
        activity: Activity?,
        session: GeckoSession,
        origin: String?,
        prompt: PromptDelegate.ChoicePrompt,
    ): GeckoResult<PromptDelegate.PromptResponse> = beginPrompt(activity, session, prompt) { host, entry ->
        val palette = DialogPalette.of(host)
        val displayOrigin = sanitizeOrigin(origin)
        val isMultiple = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
        val isMenu = prompt.type == PromptDelegate.ChoicePrompt.Type.MENU
        val rows = buildList {
            flattenChoices(
                choices = prompt.choices,
                depth = 0,
                parentDisabled = false,
                out = this,
            )
            while (isNotEmpty() && last() is ChoiceRow.Separator) {
                removeAt(lastIndex)
            }
        }
        val pageSubtitle = resolveChoiceSubtitle(prompt, displayOrigin)

        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }

        if (pageSubtitle.isNotEmpty()) {
            val subtitleView = TextView(host).apply {
                text = pageSubtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(palette.muted)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                setPadding(dp(host, 20), dp(host, 12), dp(host, 20), dp(host, 6))
            }
            body.addView(subtitleView, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        if (rows.isEmpty()) {
            val emptyView = TextView(host).apply {
                text = "没有可选项"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(palette.muted)
                setPadding(dp(host, 20), dp(host, 18), dp(host, 20), dp(host, 14))
            }
            body.addView(emptyView, LinearLayout.LayoutParams(MATCH, WRAP))

            val closeButton = createSecondaryButton(host, palette, "关闭") {
                complete(entry) { entry.prompt.dismiss() }
            }
            val actions = createActionBar(host, endButtons = listOf(closeButton))
            return@beginPrompt buildDialog(
                activity = host,
                palette = palette,
                kindLabel = if (isMultiple) "选择多项" else "选择选项",
                originLabel = displayOrigin,
                body = body,
                actions = actions,
                cancelOnTouchOutside = true,
                entry = entry,
            )
        }

        // Preserve initial `selected` status for all options, including disabled-selected options.
        val checked = BooleanArray(rows.size) { index ->
            (rows[index] as? ChoiceRow.Option)?.initialSelected == true
        }
        val selectionSummary = if (isMultiple) {
            TextView(host).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(palette.muted)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
        } else {
            null
        }
        fun updateSummary() {
            selectionSummary?.text = "已选 ${checked.count { it }} 项"
        }
        updateSummary()

        val adapter = ChoiceAdapter(
            context = host,
            palette = palette,
            rows = rows,
            checked = checked,
            isMultiple = isMultiple,
            isMenu = isMenu,
        )

        val maxListHeight = (host.resources.displayMetrics.heightPixels * 0.52f)
            .toInt()
            .coerceAtLeast(dp(host, 160))
        val listView = MaxHeightListView(host, maxListHeight).apply {
            this.adapter = adapter
            divider = null
            dividerHeight = 0
            selector = StateListDrawable().apply {
                val focused = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(host, 2), palette.focusRing)
                }
                addState(intArrayOf(android.R.attr.state_focused), focused)
                addState(intArrayOf(android.R.attr.state_selected), focused)
                addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
            }
            setDrawSelectorOnTop(true)
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            clipToPadding = false
            itemsCanFocus = false
            setPadding(0, dp(host, 6), 0, dp(host, 6))
            setOnItemClickListener { _, _, position, _ ->
                val row = rows.getOrNull(position) as? ChoiceRow.Option ?: return@setOnItemClickListener
                if (row.disabled) return@setOnItemClickListener
                if (isMultiple) {
                    checked[position] = !checked[position]
                    adapter.notifyDataSetChanged()
                    updateSummary()
                } else {
                    val selectedId = row.id
                    complete(entry) { prompt.confirm(selectedId) }
                }
            }
        }

        val firstSelected = rows.indexOfFirst { it is ChoiceRow.Option && it.initialSelected }
        if (firstSelected > 0) {
            listView.post { listView.setSelectionFromTop(firstSelected, dp(host, 56)) }
        }

        body.addView(listView, LinearLayout.LayoutParams(MATCH, WRAP))

        val cancelButton = createSecondaryButton(host, palette, "取消") {
            complete(entry) { entry.prompt.dismiss() }
        }
        val actions = if (isMultiple) {
            val confirmButton = createPrimaryButton(host, palette, "确定") {
                val selectedIds: Array<String> = buildList {
                    for (index in rows.indices) {
                        val row = rows[index]
                        if (row is ChoiceRow.Option && checked[index]) add(row.id)
                    }
                }.toTypedArray()
                complete(entry) { prompt.confirm(selectedIds) }
            }
            createActionBar(host, startView = selectionSummary, endButtons = listOf(cancelButton, confirmButton))
        } else {
            createActionBar(host, endButtons = listOf(cancelButton))
        }

        buildDialog(
            activity = host,
            palette = palette,
            kindLabel = if (isMultiple) "选择多项" else "选择选项",
            originLabel = displayOrigin,
            body = body,
            actions = actions,
            cancelOnTouchOutside = !isMultiple,
            entry = entry,
        )
    }

    /**
     * Cancels the active prompt if [session] is null or matches the active prompt's [GeckoSession].
     * Call on page navigation, popup close, backgrounding, network block/pause, detach, and shutdown.
     */
    fun cancel(session: GeckoSession? = null) {
        runOnMain {
            val current = active ?: return@runOnMain
            if (session != null && current.session !== session) return@runOnMain
            complete(current) { current.prompt.dismiss() }
        }
    }

    /**
     * Cancels the active prompt if it is attached to [activity]. Safe to call from host detach.
     */
    fun cancelForActivity(activity: Activity) {
        runOnMain {
            val current = active ?: return@runOnMain
            val owner = current.activityRef.get()
            if (owner == null || owner === activity) {
                complete(current) { current.prompt.dismiss() }
            }
        }
    }

    private fun beginPrompt(
        activity: Activity?,
        session: GeckoSession,
        prompt: PromptDelegate.BasePrompt,
        createDialog: (Activity, ActivePrompt) -> Dialog,
    ): GeckoResult<PromptDelegate.PromptResponse> {
        if (Looper.myLooper() != Looper.getMainLooper() ||
            activity == null ||
            activity.isFinishing ||
            activity.isDestroyed ||
            prompt.isComplete ||
            active != null
        ) {
            return dismissedResult(prompt)
        }

        val result = GeckoResult<PromptDelegate.PromptResponse>()
        val entry = ActivePrompt(
            session = session,
            prompt = prompt,
            result = result,
            activityRef = WeakReference(activity),
        )
        active = entry

        prompt.delegate = object : PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(basePrompt: PromptDelegate.BasePrompt) {
                runOnMain {
                    if (active === entry) complete(entry) { entry.prompt.dismiss() }
                }
            }
        }

        val shown = runCatching {
            val dialog = createDialog(activity, entry)
            if (entry.completed) return@runCatching true
            entry.dialog = dialog
            dialog.show()
            configureDialogWindow(activity, dialog)
            true
        }.getOrDefault(false)

        if (!shown) {
            complete(entry) { entry.prompt.dismiss() }
        }
        return result
    }

    private fun complete(
        entry: ActivePrompt,
        buildResponse: () -> PromptDelegate.PromptResponse?,
    ) {
        if (entry.completed) return
        entry.completed = true
        if (active === entry) active = null
        runCatching { entry.prompt.delegate = null }

        val dialog = entry.dialog
        entry.dialog = null
        if (dialog != null) {
            runCatching { if (dialog.isShowing) dialog.dismiss() }
        }

        val response = if (entry.prompt.isComplete) null else runCatching(buildResponse).getOrElse {
            if (!entry.prompt.isComplete) runCatching { entry.prompt.dismiss() }.getOrNull() else null
        }
        entry.result.complete(response)
    }

    private fun dismissedResult(
        prompt: PromptDelegate.BasePrompt,
    ): GeckoResult<PromptDelegate.PromptResponse> =
        if (prompt.isComplete) {
            GeckoResult.fromValue(null)
        } else {
            runCatching { GeckoResult.fromValue(prompt.dismiss()) }
                .getOrElse { GeckoResult.fromValue(null) }
        }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action()
        else mainHandler.post(action)
    }

    @Suppress("DEPRECATION")
    private fun buildDialog(
        activity: Activity,
        palette: DialogPalette,
        kindLabel: String,
        originLabel: String,
        body: View,
        actions: View,
        cancelOnTouchOutside: Boolean,
        entry: ActivePrompt,
        requestSoftInput: Boolean = false,
        initialFocusView: View? = null,
    ): Dialog {
        val themeResId = if (palette.isDark) {
            android.R.style.Theme_Material_Dialog
        } else {
            android.R.style.Theme_Material_Light_Dialog
        }
        val dialog = Dialog(activity, themeResId)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setTitle("$kindLabel：$originLabel")
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(cancelOnTouchOutside)
        dialog.setOnDismissListener {
            complete(entry) { entry.prompt.dismiss() }
        }

        val radiusPx = dp(activity, 20).toFloat()
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(palette.surface)
                setStroke(dp(activity, 1).coerceAtLeast(1), palette.cardBorder)
            }
            elevation = dp(activity, 8).toFloat()
        }

        // Trusted browser-owned header clearly separated from page-controlled content.
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 16), dp(activity, 20), dp(activity, 14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
                setColor(palette.headerSurface)
            }
        }
        val kindView = TextView(activity).apply {
            text = kindLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.primary)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        val originView = TextView(activity).apply {
            text = originLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.ink)
            isSingleLine = true
            // Single-line START ellipsize keeps the trailing registrable host/port visible.
            ellipsize = TextUtils.TruncateAt.START
            isAccessibilityHeading = true
            contentDescription = "$kindLabel：$originLabel"
        }
        header.addView(kindView, LinearLayout.LayoutParams(MATCH, WRAP))
        header.addView(
            originView,
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(activity, 3) },
        )
        card.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        val headerDivider = View(activity).apply { setBackgroundColor(palette.divider) }
        card.addView(headerDivider, LinearLayout.LayoutParams(MATCH, dp(activity, 1).coerceAtLeast(1)))

        card.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))

        val footerDivider = View(activity).apply { setBackgroundColor(palette.divider) }
        card.addView(footerDivider, LinearLayout.LayoutParams(MATCH, dp(activity, 1).coerceAtLeast(1)))

        card.addView(actions, LinearLayout.LayoutParams(MATCH, WRAP))

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(if (palette.isDark) 0.62f else 0.45f)
            if (requestSoftInput) {
                clearFlags(
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
                )
                setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                )
            }
        }
        if (initialFocusView != null) {
            dialog.setOnShowListener { initialFocusView.requestFocus() }
        }
        return dialog
    }

    private fun configureDialogWindow(activity: Activity, dialog: Dialog) {
        val metrics = activity.resources.displayMetrics
        val horizontalMargin = dp(activity, 32)
        val available = (metrics.widthPixels - horizontalMargin).coerceAtLeast(metrics.widthPixels / 2)
        val widthPx = minOf(available, dp(activity, 420))
        dialog.window?.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun createMessageContainer(
        context: Context,
        palette: DialogPalette,
        message: String,
        mutedPlaceholder: Boolean,
        maxHeightFraction: Float,
        bottomPaddingDp: Int = 16,
    ): View {
        val maxHeight = (context.resources.displayMetrics.heightPixels * maxHeightFraction)
            .toInt()
            .coerceAtLeast(dp(context, 96))
        val textView = TextView(context).apply {
            text = message
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (mutedPlaceholder) 14f else 15f)
            setTextColor(if (mutedPlaceholder) palette.muted else palette.ink)
            setLineSpacing(dp(context, 2).toFloat(), 1.15f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setPadding(dp(context, 20), dp(context, 16), dp(context, 20), dp(context, bottomPaddingDp))
        }
        return MaxHeightScrollView(context, maxHeight).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            addView(textView, ViewGroup.LayoutParams(MATCH, WRAP))
        }
    }

    private fun createActionBar(
        context: Context,
        startView: View? = null,
        endButtons: List<View>,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 12))
        if (startView != null) {
            addView(
                startView,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(context, 8) },
            )
        } else {
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        }
        endButtons.forEachIndexed { index, button ->
            addView(
                button,
                LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    if (index > 0) marginStart = dp(context, 8)
                },
            )
        }
    }

    private fun createPrimaryButton(
        context: Context,
        palette: DialogPalette,
        label: String,
        onClick: () -> Unit,
    ): Button = Button(context, null, 0).apply {
        text = label
        isAllCaps = false
        stateListAnimator = null
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(palette.onPrimary)
        minHeight = dp(context, 48)
        minWidth = dp(context, 84)
        setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 10))
        background = createButtonDrawable(
            fillColor = palette.primary,
            rippleColor = palette.ripple,
            focusStrokeColor = palette.focusRing,
            focusStrokeWidth = dp(context, 2),
            radiusPx = dp(context, 14).toFloat(),
        )
        setOnClickListener { onClick() }
    }

    private fun createSecondaryButton(
        context: Context,
        palette: DialogPalette,
        label: String,
        onClick: () -> Unit,
    ): Button = Button(context, null, 0).apply {
        text = label
        isAllCaps = false
        stateListAnimator = null
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(palette.muted)
        minHeight = dp(context, 48)
        minWidth = dp(context, 68)
        setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10))
        background = createButtonDrawable(
            fillColor = Color.TRANSPARENT,
            rippleColor = palette.ripple,
            focusStrokeColor = palette.focusRing,
            focusStrokeWidth = dp(context, 2),
            radiusPx = dp(context, 14).toFloat(),
        )
        setOnClickListener { onClick() }
    }

    private fun createButtonDrawable(
        fillColor: Int,
        rippleColor: Int,
        focusStrokeColor: Int,
        focusStrokeWidth: Int,
        radiusPx: Float,
    ): Drawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            setStroke(focusStrokeWidth, focusStrokeColor)
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
        }
        val content = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    private fun createInputBackground(context: Context, palette: DialogPalette): Drawable {
        val radiusPx = dp(context, 12).toFloat()
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(palette.inputSurface)
            setStroke(dp(context, 2), palette.primary)
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(palette.inputSurface)
            setStroke(dp(context, 1).coerceAtLeast(1), palette.outline)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
    }

    private fun flattenChoices(
        choices: Array<out PromptDelegate.ChoicePrompt.Choice>?,
        depth: Int,
        parentDisabled: Boolean,
        out: MutableList<ChoiceRow>,
    ) {
        if (choices == null || depth > MAX_GROUP_DEPTH) return
        for (choice in choices) {
            if (out.size >= MAX_CHOICE_ROWS) return
            val effectiveDisabled = parentDisabled || choice.disabled
            when {
                choice.separator -> {
                    if (out.isNotEmpty() && out.last() !is ChoiceRow.Separator) {
                        out.add(ChoiceRow.Separator)
                    }
                }
                choice.items != null -> {
                    val label = sanitizeOptionLabel(choice.label)
                    if (label.isNotEmpty()) {
                        out.add(
                            ChoiceRow.GroupHeader(
                                label = label,
                                disabled = effectiveDisabled,
                                depth = depth,
                            ),
                        )
                    }
                    flattenChoices(
                        choices = choice.items,
                        depth = depth + 1,
                        parentDisabled = effectiveDisabled,
                        out = out,
                    )
                }
                else -> {
                    out.add(
                        ChoiceRow.Option(
                            id = nonNullId(choice.id),
                            label = sanitizeOptionLabel(choice.label),
                            disabled = effectiveDisabled,
                            initialSelected = choice.selected,
                            depth = depth,
                        ),
                    )
                }
            }
        }
    }

    private fun resolveChoiceSubtitle(
        prompt: PromptDelegate.ChoicePrompt,
        displayOrigin: String,
    ): String {
        val message = sanitizeMessage(prompt.message)
        if (message.isNotEmpty()) return message
        val title = sanitizeOptionLabel(prompt.title)
        return if (title.isNotEmpty() && !title.equals(displayOrigin, ignoreCase = true)) title else ""
    }

    private class ActivePrompt(
        val session: GeckoSession,
        val prompt: PromptDelegate.BasePrompt,
        val result: GeckoResult<PromptDelegate.PromptResponse>,
        val activityRef: WeakReference<Activity>,
        var dialog: Dialog? = null,
        var completed: Boolean = false,
    )

    private sealed class ChoiceRow {
        data class GroupHeader(
            val label: String,
            val disabled: Boolean,
            val depth: Int,
        ) : ChoiceRow()

        data class Option(
            val id: String,
            val label: String,
            val disabled: Boolean,
            val initialSelected: Boolean,
            val depth: Int,
        ) : ChoiceRow()

        data object Separator : ChoiceRow()
    }

    private class ChoiceAdapter(
        private val context: Context,
        private val palette: DialogPalette,
        private val rows: List<ChoiceRow>,
        private val checked: BooleanArray,
        private val isMultiple: Boolean,
        private val isMenu: Boolean,
    ) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): ChoiceRow = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 3
        override fun areAllItemsEnabled(): Boolean = false

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is ChoiceRow.GroupHeader -> VIEW_TYPE_GROUP
            is ChoiceRow.Option -> VIEW_TYPE_OPTION
            ChoiceRow.Separator -> VIEW_TYPE_SEPARATOR
        }

        override fun isEnabled(position: Int): Boolean {
            val row = rows.getOrNull(position)
            return row is ChoiceRow.Option && !row.disabled
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is ChoiceRow.GroupHeader -> bindGroupHeader(position, row, convertView)
                is ChoiceRow.Option -> bindOption(position, row, convertView)
                ChoiceRow.Separator -> bindSeparator(convertView)
            }

        private fun bindGroupHeader(
            position: Int,
            row: ChoiceRow.GroupHeader,
            convertView: View?,
        ): View {
            val holder = (convertView?.tag as? GroupHolder) ?: createGroupHolder()
            holder.divider.visibility = if (position > 0) View.VISIBLE else View.GONE
            val indentStart = dp(context, 20 + minOf(row.depth, 2) * 12)
            holder.label.setPadding(indentStart, dp(context, 10), dp(context, 20), dp(context, 4))
            holder.label.text = row.label
            holder.label.setTextColor(if (row.disabled) palette.disabledInk else palette.primary)
            holder.label.contentDescription = if (row.disabled) "${row.label}，不可选分组" else row.label
            return holder.root
        }

        private fun bindOption(
            position: Int,
            row: ChoiceRow.Option,
            convertView: View?,
        ): View {
            val holder = (convertView?.tag as? OptionHolder) ?: createOptionHolder()
            val isChecked = checked[position]
            val indentStart = dp(context, 20 + minOf(row.depth, 3) * 14)
            holder.root.setPadding(indentStart, dp(context, 10), dp(context, 20), dp(context, 10))
            holder.root.isEnabled = !row.disabled

            val rowFill = if (isChecked && !row.disabled) palette.selectedRow else Color.TRANSPARENT
            holder.root.background = if (row.disabled) {
                ColorDrawable(rowFill)
            } else {
                RippleDrawable(
                    ColorStateList.valueOf(palette.ripple),
                    ColorDrawable(rowFill),
                    ColorDrawable(Color.WHITE),
                )
            }

            holder.label.text = row.label.ifEmpty { " " }
            holder.label.contentDescription = if (row.label.isEmpty()) "空白选项" else null
            holder.label.setTextColor(
                when {
                    row.disabled -> palette.disabledInk
                    isChecked -> palette.selectedInk
                    else -> palette.ink
                },
            )
            holder.label.setTypeface(
                Typeface.DEFAULT,
                if (isChecked && !row.disabled) Typeface.BOLD else Typeface.NORMAL,
            )

            val iconSize = dp(context, 20)
            when {
                isMultiple -> {
                    holder.indicator.visibility = View.VISIBLE
                    holder.indicator.setImageDrawable(
                        CheckboxIndicatorDrawable(palette, isChecked, row.disabled, iconSize),
                    )
                }
                isMenu -> {
                    holder.indicator.visibility = if (isChecked) View.VISIBLE else View.INVISIBLE
                    if (isChecked) {
                        holder.indicator.setImageDrawable(
                            CheckmarkIndicatorDrawable(palette, row.disabled, iconSize),
                        )
                    } else {
                        holder.indicator.setImageDrawable(null)
                    }
                }
                else -> {
                    holder.indicator.visibility = View.VISIBLE
                    holder.indicator.setImageDrawable(
                        RadioIndicatorDrawable(palette, isChecked, row.disabled, iconSize),
                    )
                }
            }

            holder.boundChecked = isChecked
            holder.boundDisabled = row.disabled
            holder.boundCheckable = isMultiple || !isMenu || isChecked
            holder.boundRoleClass = when {
                isMultiple -> CheckBox::class.java.name
                !isMenu -> RadioButton::class.java.name
                else -> TextView::class.java.name
            }
            return holder.root
        }

        private fun bindSeparator(convertView: View?): View {
            if (convertView != null) return convertView
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setPadding(dp(context, 16), dp(context, 6), dp(context, 16), dp(context, 6))
                addView(
                    View(context).apply { setBackgroundColor(palette.divider) },
                    LinearLayout.LayoutParams(MATCH, dp(context, 1).coerceAtLeast(1)),
                )
            }
        }

        private fun createGroupHolder(): GroupHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            val divider = View(context).apply { setBackgroundColor(palette.divider) }
            val label = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                isAccessibilityHeading = true
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            }
            root.addView(
                divider,
                LinearLayout.LayoutParams(MATCH, dp(context, 1).coerceAtLeast(1)).apply {
                    topMargin = dp(context, 4)
                },
            )
            root.addView(label, LinearLayout.LayoutParams(MATCH, WRAP))
            return GroupHolder(root, divider, label).also { root.tag = it }
        }

        private fun createOptionHolder(): OptionHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(context, 48)
            }
            val indicator = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val label = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            }
            val indicatorSize = dp(context, 22)
            root.addView(
                indicator,
                LinearLayout.LayoutParams(indicatorSize, indicatorSize).apply {
                    marginEnd = dp(context, 14)
                },
            )
            root.addView(label, LinearLayout.LayoutParams(0, WRAP, 1f))
            val holder = OptionHolder(root, indicator, label)
            root.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = holder.boundRoleClass
                    info.isEnabled = !holder.boundDisabled
                    info.isCheckable = holder.boundCheckable
                    info.isChecked = holder.boundChecked
                }
            }
            root.tag = holder
            return holder
        }

        private class GroupHolder(
            val root: LinearLayout,
            val divider: View,
            val label: TextView,
        )

        private class OptionHolder(
            val root: LinearLayout,
            val indicator: ImageView,
            val label: TextView,
            var boundChecked: Boolean = false,
            var boundDisabled: Boolean = false,
            var boundCheckable: Boolean = true,
            var boundRoleClass: String = RadioButton::class.java.name,
        )

        companion object {
            private const val VIEW_TYPE_GROUP = 0
            private const val VIEW_TYPE_OPTION = 1
            private const val VIEW_TYPE_SEPARATOR = 2
        }
    }

    private class MaxHeightScrollView(
        context: Context,
        private val maxHeightPx: Int,
    ) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, boundHeightSpec(heightMeasureSpec, maxHeightPx))
        }
    }

    private class MaxHeightListView(
        context: Context,
        private val maxHeightPx: Int,
    ) : ListView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, boundHeightSpec(heightMeasureSpec, maxHeightPx))
        }
    }

    private abstract class IndicatorDrawable(
        private val sizePx: Int,
    ) : Drawable() {
        protected val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        protected val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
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

    private class RadioIndicatorDrawable(
        private val palette: DialogPalette,
        private val checked: Boolean,
        private val disabled: Boolean,
        sizePx: Int,
    ) : IndicatorDrawable(sizePx) {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val ringColor = when {
                disabled -> palette.disabledInk
                checked -> palette.primary
                else -> palette.outline
            }
            strokePaint.color = ringColor
            strokePaint.strokeWidth = s * 0.105f
            canvas.drawCircle(cx, cy, s * 0.40f, strokePaint)
            if (checked) {
                fillPaint.color = ringColor
                canvas.drawCircle(cx, cy, s * 0.21f, fillPaint)
            }
        }
    }

    private class CheckboxIndicatorDrawable(
        private val palette: DialogPalette,
        private val checked: Boolean,
        private val disabled: Boolean,
        sizePx: Int,
    ) : IndicatorDrawable(sizePx) {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            val inset = s * 0.10f
            val rect = RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            val corner = s * 0.18f
            if (checked) {
                fillPaint.color = if (disabled) palette.disabledInk else palette.primary
                canvas.drawRoundRect(rect, corner, corner, fillPaint)
                strokePaint.color = if (disabled) palette.surface else palette.onPrimary
                strokePaint.strokeWidth = s * 0.115f
                val check = Path().apply {
                    moveTo(b.left + s * 0.27f, b.top + s * 0.52f)
                    lineTo(b.left + s * 0.44f, b.top + s * 0.69f)
                    lineTo(b.left + s * 0.74f, b.top + s * 0.34f)
                }
                canvas.drawPath(check, strokePaint)
            } else {
                strokePaint.color = if (disabled) palette.disabledInk else palette.outline
                strokePaint.strokeWidth = s * 0.10f
                canvas.drawRoundRect(rect, corner, corner, strokePaint)
            }
        }
    }

    private class CheckmarkIndicatorDrawable(
        private val palette: DialogPalette,
        private val disabled: Boolean,
        sizePx: Int,
    ) : IndicatorDrawable(sizePx) {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            strokePaint.color = if (disabled) palette.disabledInk else palette.primary
            strokePaint.strokeWidth = s * 0.115f
            val check = Path().apply {
                moveTo(b.left + s * 0.20f, b.top + s * 0.53f)
                lineTo(b.left + s * 0.42f, b.top + s * 0.74f)
                lineTo(b.left + s * 0.80f, b.top + s * 0.28f)
            }
            canvas.drawPath(check, strokePaint)
        }
    }

    private class DialogPalette(
        val isDark: Boolean,
        val surface: Int,
        val headerSurface: Int,
        val inputSurface: Int,
        val cardBorder: Int,
        val divider: Int,
        val outline: Int,
        val ink: Int,
        val muted: Int,
        val disabledInk: Int,
        val primary: Int,
        val onPrimary: Int,
        val selectedRow: Int,
        val selectedInk: Int,
        val focusRing: Int,
        val ripple: Int,
    ) {
        companion object {
            fun of(context: Context): DialogPalette {
                val dark = context.resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                return if (dark) {
                    DialogPalette(
                        isDark = true,
                        surface = 0xFF1B2422.toInt(),
                        headerSurface = 0xFF141B19.toInt(),
                        inputSurface = 0xFF121917.toInt(),
                        cardBorder = 0xFF283330.toInt(),
                        divider = 0xFF24302D.toInt(),
                        outline = 0xFF788580.toInt(),
                        ink = 0xFFEAF0ED.toInt(),
                        muted = 0xFF9EACA7.toInt(),
                        disabledInk = 0xFF6B7873.toInt(),
                        primary = 0xFF78D6BE.toInt(),
                        onPrimary = 0xFF03352B.toInt(),
                        selectedRow = 0xFF12483E.toInt(),
                        selectedInk = 0xFFB6F2E2.toInt(),
                        focusRing = 0xFF89B4F8.toInt(),
                        ripple = 0x33FFFFFF,
                    )
                } else {
                    DialogPalette(
                        isDark = false,
                        surface = 0xFFFFFFFF.toInt(),
                        headerSurface = 0xFFF8FAF8.toInt(),
                        inputSurface = 0xFFF4F6F4.toInt(),
                        cardBorder = 0xFFE3E8E5.toInt(),
                        divider = 0xFFEBEFED.toInt(),
                        outline = 0xFF788480.toInt(),
                        ink = 0xFF141D1B.toInt(),
                        muted = 0xFF505D59.toInt(),
                        disabledInk = 0xFF8C9793.toInt(),
                        primary = 0xFF19695B.toInt(),
                        onPrimary = 0xFFFFFFFF.toInt(),
                        selectedRow = 0xFFDCF1EA.toInt(),
                        selectedInk = 0xFF08332B.toInt(),
                        focusRing = 0xFF0E60CC.toInt(),
                        ripple = 0x22000000,
                    )
                }
            }
        }
    }

    companion object {
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        private const val MAX_ORIGIN_CHARS = 256
        private const val MAX_MESSAGE_CHARS = 4_000
        private const val MAX_OPTION_LABEL_CHARS = 500
        private const val MAX_DEFAULT_INPUT_CHARS = 65_536
        private const val MAX_GROUP_DEPTH = 4
        private const val MAX_CHOICE_ROWS = 5_000

        private fun dp(context: Context, value: Int): Int =
            (value * context.resources.displayMetrics.density).toInt()

        private fun boundHeightSpec(heightMeasureSpec: Int, maxHeightPx: Int): Int {
            val size = View.MeasureSpec.getSize(heightMeasureSpec)
            return when (View.MeasureSpec.getMode(heightMeasureSpec)) {
                View.MeasureSpec.UNSPECIFIED ->
                    View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST)
                View.MeasureSpec.AT_MOST ->
                    View.MeasureSpec.makeMeasureSpec(minOf(size, maxHeightPx), View.MeasureSpec.AT_MOST)
                View.MeasureSpec.EXACTLY ->
                    View.MeasureSpec.makeMeasureSpec(minOf(size, maxHeightPx), View.MeasureSpec.EXACTLY)
                else -> heightMeasureSpec
            }
        }

        private fun nonNullId(raw: String?): String = raw ?: ""

        private fun isBidiOverride(ch: Char): Boolean =
            ch in '\u202A'..'\u202E' || ch in '\u2066'..'\u2069'

        private fun isBidiControl(ch: Char): Boolean =
            isBidiOverride(ch) || ch == '\u061C' || ch == '\u200E' || ch == '\u200F'

        private fun sanitizeOrigin(raw: String?): String {
            if (raw.isNullOrEmpty()) return "当前网页"
            val out = StringBuilder(minOf(raw.length, MAX_ORIGIN_CHARS))
            var started = false
            for (ch in raw) {
                if (ch.isISOControl() || isBidiControl(ch)) continue
                if (!started && ch.isWhitespace()) continue
                started = true
                out.append(ch)
                if (out.length >= MAX_ORIGIN_CHARS) break
            }
            return out.toString().trimEnd().ifEmpty { "当前网页" }
        }

        private fun sanitizeMessage(raw: String?): String {
            if (raw.isNullOrEmpty()) return ""
            val out = StringBuilder(minOf(raw.length, MAX_MESSAGE_CHARS + 1))
            var truncated = false
            var index = 0
            while (index < raw.length) {
                val ch = raw[index]
                val mapped = if (ch == '\r') {
                    if (index + 1 < raw.length && raw[index + 1] == '\n') index++
                    '\n'
                } else {
                    ch
                }
                index++
                if (mapped == '\u0000' || isBidiOverride(mapped) ||
                    (mapped.isISOControl() && mapped != '\n' && mapped != '\t')
                ) {
                    continue
                }
                if (out.length >= MAX_MESSAGE_CHARS) {
                    truncated = true
                    break
                }
                out.append(mapped)
            }
            if (truncated) out.append('…')
            return out.toString().trimEnd()
        }

        private fun sanitizeOptionLabel(raw: String?): String {
            if (raw.isNullOrEmpty()) return ""
            val out = StringBuilder(minOf(raw.length, MAX_OPTION_LABEL_CHARS + 1))
            var truncated = false
            var lastWasSpace = false
            for (ch in raw) {
                if (ch == '\u0000') continue
                val mapped = if (ch == '\n' || ch == '\r' || ch == '\t') ' ' else ch
                if (mapped.isISOControl() || isBidiControl(mapped)) continue
                if (mapped == ' ') {
                    if (lastWasSpace) continue
                    lastWasSpace = true
                } else {
                    lastWasSpace = false
                }
                if (out.length >= MAX_OPTION_LABEL_CHARS) {
                    truncated = true
                    break
                }
                out.append(mapped)
            }
            val text = out.toString().trim()
            return if (truncated) "$text…" else text
        }

        private fun sanitizeDefaultInput(raw: String?): String {
            if (raw.isNullOrEmpty()) return ""
            val out = StringBuilder(minOf(raw.length, MAX_DEFAULT_INPUT_CHARS))
            var index = 0
            while (index < raw.length) {
                val ch = raw[index]
                val mapped = when (ch) {
                    '\r' -> {
                        if (index + 1 < raw.length && raw[index + 1] == '\n') index++
                        ' '
                    }
                    '\n' -> ' '
                    else -> ch
                }
                index++
                if (mapped == '\u0000') continue
                out.append(mapped)
                if (out.length >= MAX_DEFAULT_INPUT_CHARS) break
            }
            return out.toString()
        }
    }
}
