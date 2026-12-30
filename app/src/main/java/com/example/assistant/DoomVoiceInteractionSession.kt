package com.example.assistant

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.MainActivity
import com.example.R
import com.example.engine.ArabicNormalizer
import com.example.engine.LocalIntent
import com.example.engine.LocalIntentClassifier
import com.example.voice.DoomSpeechState
import com.example.voice.SpeechRecognitionCallbacks
import com.example.voice.SpeechRecognitionEngine
import com.example.voice.WakeAction
import com.example.voice.WakeWordMatcher

/**
 * Testable state controller handling assistant session lifecycle, wake/sleep utterances,
 * validated local quick replies, and clean forwarding of commands to the main DOOM pipeline.
 */
class AssistantSessionController(
    private val onSpeakGreeting: (String) -> Unit = {},
    private val onEmitInvocation: (AssistantInvocationEvent) -> Unit = { AssistantServiceState.emitInvocation(it) },
    private val onDismissRequested: () -> Unit = {}
) {
    var isVisible: Boolean = false
        private set
    var isDestroyed: Boolean = false
        private set
    var lastAssistSummary: String = ""
        private set
    var statusText: String = "MR. DOOM ready"
        private set

    fun onShow(args: Bundle?, showFlags: Int) {
        isVisible = true
        val initialPhrase = args?.getString(EXTRA_INITIAL_PROMPT).orEmpty().trim()
        if (initialPhrase.isNotEmpty()) {
            statusText = initialPhrase
            onEmitInvocation(
                AssistantInvocationEvent(
                    source = AssistantInvocationSource.VOICE_INTERACTION_SESSION,
                    transcript = initialPhrase,
                    assistContextSummary = "showFlags=$showFlags"
                )
            )
        } else {
            statusText = "Listening for your command…"
        }
        AssistantServiceState.setSessionVisible(true, "Assistant overlay active")
    }

    fun onHide() {
        isVisible = false
        AssistantServiceState.setSessionVisible(false, "Assistant overlay dismissed")
    }

    fun onHandleAssist(assistSummary: String) {
        lastAssistSummary = assistSummary
        if (assistSummary.isNotBlank()) {
            statusText = "Assist context received"
        }
        AssistantServiceState.recordEvent(
            if (assistSummary.isNotBlank()) "Assist context captured ($assistSummary)"
            else "Assist invoked"
        )
    }

    fun handleUtterance(transcript: String, preferArabic: Boolean = false): String {
        val clean = transcript.trim()
        if (clean.isEmpty()) return ""
        val match = WakeWordMatcher.match(clean, DoomSpeechState.configuredWakePhrase)
        when (match.action) {
            WakeAction.SLEEP -> {
                val reply = if (ArabicNormalizer.containsArabic(clean) || preferArabic) {
                    "تحت أمرك. مستر دوم في وضع الاستعداد."
                } else {
                    "Standing by, sir."
                }
                statusText = reply
                onSpeakGreeting(reply)
                onDismissRequested()
                return reply
            }
            WakeAction.INTERRUPT -> {
                statusText = "Interrupted."
                return "Interrupted."
            }
            WakeAction.WAKE -> {
                if (match.trailingCommand.isBlank()) {
                    val reply = if (ArabicNormalizer.containsArabic(clean) || preferArabic) {
                        "أوامرك، مستر دوم جاهز."
                    } else {
                        "YES SIR."
                    }
                    statusText = reply
                    onSpeakGreeting(reply)
                    return reply
                }
                return dispatchValidatedCommand(match.trailingCommand, preferArabic)
            }
            WakeAction.NONE -> {
                return dispatchValidatedCommand(clean, preferArabic)
            }
        }
    }

    private fun dispatchValidatedCommand(command: String, preferArabic: Boolean): String {
        val isAr = preferArabic || ArabicNormalizer.containsArabic(command)
        return when (val intent = LocalIntentClassifier.classify(command, isArabicPreferred = isAr)) {
            is LocalIntent.QuickReply -> {
                statusText = intent.text
                onSpeakGreeting(intent.text)
                intent.text
            }
            is LocalIntent.DeterministicPlan,
            is LocalIntent.ComplexInstruction -> {
                val ack = if (isAr) "تم استلام الأمر وجاري فتح دوم للتنفيذ الآمن." else "Understood. Routing to DOOM for validated execution."
                statusText = ack
                onEmitInvocation(
                    AssistantInvocationEvent(
                        source = AssistantInvocationSource.VOICE_INTERACTION_SESSION,
                        transcript = command,
                        assistContextSummary = lastAssistSummary
                    )
                )
                ack
            }
        }
    }

    fun onDestroy() {
        isVisible = false
        isDestroyed = true
        AssistantServiceState.setSessionVisible(false, "Assistant session destroyed")
    }

    companion object {
        const val EXTRA_INITIAL_PROMPT = "doom_initial_prompt"
    }
}

/**
 * Official Android VoiceInteractionSession presenting a sleek obsidian-cyan MR. DOOM overlay
 * using native Views (avoids requiring Compose LifecycleOwner hacks inside system overlay windows).
 */
class DoomVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val speechEngine = SpeechRecognitionEngine.shared(context.applicationContext)
    private var inactivityRunnable: Runnable? = null

    private var titleView: TextView? = null
    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var badgeView: TextView? = null

    internal val controller = AssistantSessionController(
        onSpeakGreeting = { /* TTS playback handled safely by DoomViewModel / MrDoomVoiceEngine when active */ },
        onEmitInvocation = { event ->
            AssistantServiceState.emitInvocation(event)
            openMainActivityWithCommand(event.transcript)
        },
        onDismissRequested = { hide() }
    )

    override fun onCreateContentView(): View {
        val ctx = context
        val root = FrameLayout(ctx).apply {
            setBackgroundColor(Color.parseColor("#B305080D"))
            setPadding(dp(16), dp(24), dp(16), dp(28))
            setOnClickListener { hide() }
        }

        val cardBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#F2111A26"), Color.parseColor("#FA060A11"))
        ).apply {
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.parseColor("#8800D4FF"))
        }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(18), dp(18), dp(18), dp(16))
            isClickable = true
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val emblem = ImageView(ctx).apply {
            setImageResource(R.drawable.doom_identity_emblem)
            contentDescription = ctx.getString(R.string.assistant_overlay_title)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val emblemParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            marginEnd = dp(12)
        }
        header.addView(emblem, emblemParams)

        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleView = TextView(ctx).apply {
            text = ctx.getString(R.string.assistant_overlay_title)
            setTextColor(Color.parseColor("#F4F8FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        badgeView = TextView(ctx).apply {
            text = "SYSTEM ASSISTANT · READY"
            setTextColor(Color.parseColor("#00D4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
        }
        titleCol.addView(titleView)
        titleCol.addView(badgeView)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(header)

        statusView = TextView(ctx).apply {
            text = ctx.getString(R.string.assistant_overlay_listening)
            setTextColor(Color.parseColor("#DCE5F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(14), 0, dp(4))
        }
        card.addView(statusView)

        transcriptView = TextView(ctx).apply {
            text = ""
            setTextColor(Color.parseColor("#9DB0C7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(2), 0, dp(14))
            minLines = 1
        }
        card.addView(transcriptView)

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val speakBtn = makeActionButton(ctx, ctx.getString(R.string.assistant_action_speak), primary = true) {
            startVoiceCapture()
        }
        val openBtn = makeActionButton(ctx, ctx.getString(R.string.assistant_action_open_doom), primary = false) {
            openMainActivityWithCommand("")
            hide()
        }
        val closeBtn = makeActionButton(ctx, ctx.getString(R.string.cancel), primary = false) {
            hide()
        }
        actions.addView(speakBtn, LinearLayout.LayoutParams(0, dp(48), 1.2f).apply { marginEnd = dp(8) })
        actions.addView(openBtn, LinearLayout.LayoutParams(0, dp(48), 1.2f).apply { marginEnd = dp(8) })
        actions.addView(closeBtn, LinearLayout.LayoutParams(0, dp(48), 0.9f))
        card.addView(actions)

        val cardParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        )
        root.addView(card, cardParams)
        return root
    }

    private fun makeActionButton(ctx: Context, label: String, primary: Boolean, onClick: () -> Unit): Button {
        val bg = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            if (primary) {
                setColor(Color.parseColor("#00D4FF"))
            } else {
                setColor(Color.parseColor("#142233"))
                setStroke(dp(1), Color.parseColor("#447BE8FF"))
            }
        }
        return Button(ctx).apply {
            text = label
            isAllCaps = true
            setTextColor(if (primary) Color.parseColor("#020408") else Color.parseColor("#F4F8FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = bg
            minHeight = dp(48)
            contentDescription = label
            setOnClickListener { onClick() }
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        controller.onShow(args, showFlags)
        statusView?.text = controller.statusText
        transcriptView?.text = ""
        badgeView?.text = "SYSTEM ASSISTANT · ACTIVE"
        scheduleInactivityTimeout()
        if (args?.getString(AssistantSessionController.EXTRA_INITIAL_PROMPT).isNullOrBlank()) {
            startVoiceCapture()
        }
    }

    override fun onHide() {
        cancelInactivityTimeout()
        speechEngine.stopAndRelease(destroyBackend = false)
        controller.onHide()
        super.onHide()
    }

    @Suppress("DEPRECATION")
    override fun onHandleAssist(
        data: Bundle?,
        structure: AssistStructure?,
        content: AssistContent?
    ) {
        super.onHandleAssist(data, structure, content)
        val pkg = structure?.activityComponent?.packageName.orEmpty()
        val hasWebUri = content?.webUri != null
        val summary = buildString {
            if (pkg.isNotBlank()) append(pkg)
            if (hasWebUri) {
                if (isNotEmpty()) append(" · ")
                append("webUri")
            }
        }
        controller.onHandleAssist(summary)
        if (summary.isNotBlank()) {
            badgeView?.text = "ASSIST · $summary"
        }
    }

    override fun onHandleAssist(state: AssistState) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            super.onHandleAssist(state)
            val pkg = state.assistStructure?.activityComponent?.packageName.orEmpty()
            val hasWebUri = state.assistContent?.webUri != null
            val summary = buildString {
                if (pkg.isNotBlank()) append(pkg)
                if (hasWebUri) {
                    if (isNotEmpty()) append(" · ")
                    append("webUri")
                }
            }
            controller.onHandleAssist(summary)
            if (summary.isNotBlank()) {
                badgeView?.text = "ASSIST · $summary"
            }
        }
    }

    override fun onDestroy() {
        cancelInactivityTimeout()
        speechEngine.stopAndRelease(destroyBackend = false)
        controller.onDestroy()
        super.onDestroy()
    }

    private fun startVoiceCapture() {
        scheduleInactivityTimeout()
        statusView?.text = context.getString(R.string.assistant_overlay_listening)
        badgeView?.text = "LISTENING"
        speechEngine.startSingleUtterance(
            locale = DoomSpeechState.configuredLocale,
            cb = object : SpeechRecognitionCallbacks {
                override fun onPartial(text: String) {
                    transcriptView?.text = text
                    scheduleInactivityTimeout()
                }

                override fun onFinal(text: String) {
                    transcriptView?.text = text
                    val preferAr = DoomSpeechState.configuredLocale == "ar-EG"
                    val reply = controller.handleUtterance(text, preferArabic = preferAr)
                    statusView?.text = reply
                    badgeView?.text = "MR. DOOM"
                    scheduleInactivityTimeout(timeoutMs = 8_000L)
                }

                override fun onError(errorCode: Int, message: String, fatalPermission: Boolean) {
                    statusView?.text = message
                    badgeView?.text = if (fatalPermission) "MIC REQUIRED" else "READY"
                }

                override fun onListeningChanged(listening: Boolean) {
                    if (listening) badgeView?.text = "LISTENING"
                }
            }
        )
    }

    private fun openMainActivityWithCommand(command: String) {
        runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = if (command.isNotBlank()) Intent.ACTION_VOICE_COMMAND else Intent.ACTION_ASSIST
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (command.isNotBlank()) {
                    putExtra(EXTRA_ASSIST_COMMAND, command)
                }
            }
            context.startActivity(intent)
        }
    }

    private fun scheduleInactivityTimeout(timeoutMs: Long = DEFAULT_INACTIVITY_MS) {
        cancelInactivityTimeout()
        val task = Runnable { hide() }
        inactivityRunnable = task
        mainHandler.postDelayed(task, timeoutMs)
    }

    private fun cancelInactivityTimeout() {
        inactivityRunnable?.let { mainHandler.removeCallbacks(it) }
        inactivityRunnable = null
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    companion object {
        const val EXTRA_ASSIST_COMMAND = "doom_assist_command"
        private const val DEFAULT_INACTIVITY_MS = 20_000L
    }
}
