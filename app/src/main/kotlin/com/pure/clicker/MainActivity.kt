package com.pure.clicker

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pure.clicker.data.TaskStore
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.service.ClickerAccessibilityService
import com.pure.clicker.shizuku.ShizukuManager
import com.pure.clicker.ui.AppleIconType
import com.pure.clicker.ui.AppleIconView
import com.pure.clicker.ui.AppleMotion
import com.pure.clicker.ui.UiKit
import com.pure.clicker.util.BuildInfo

class MainActivity : Activity() {

    private var activeTab = 0 // 0 = 连点 (Home), 1 = 方案 (Plans)

    private lateinit var homeTabContainer: View
    private lateinit var plansTabContainer: View
    private lateinit var plansListContainer: LinearLayout
    private var plansScrollView: ScrollView? = null
    private var lastEditorLaunchAtMs: Long = 0L

    private lateinit var statusDotView: View
    private lateinit var statusTextTv: TextView
    private lateinit var permBanner: LinearLayout
    private lateinit var bannerTitleTv: TextView
    private lateinit var bannerSubTv: TextView
    private lateinit var bannerBtnTv: TextView

    private lateinit var heroOrb: AppleHeroOrbView
    private lateinit var heroLabelTv: TextView
    private lateinit var activePlanNameTv: TextView
    private lateinit var activePlanMetaTv: TextView
    private lateinit var activePlanIconView: AppleIconView

    private lateinit var undoBar: LinearLayout
    private lateinit var undoLabelTv: TextView

    private lateinit var tabIndicatorView: View
    private lateinit var tabClickerPill: LinearLayout
    private lateinit var tabClickerIcon: AppleIconView
    private lateinit var tabClickerText: TextView
    private lateinit var tabPlansPill: LinearLayout
    private lateinit var tabPlansIcon: AppleIconView
    private lateinit var tabPlansText: TextView

    private var lastDeletedTask: ClickTask? = null
    private var undoHideRunnable: Runnable? = null

    private var autoPromptDialog: AlertDialog? = null
    private var activeModalDialog: AlertDialog? = null
    private var overlayHiddenByDialog = false
    private var hasAutoPromptedThisSession = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingAutoPromptRunnable: Runnable? = null

    private var lastPlansRenderKey: String = ""

    private val serviceListener: () -> Unit = {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            refreshActivePlanCard()
            if (activeTab == 1) {
                val svc = ClickerAccessibilityService.instance
                val renderKey = "${svc?.isOverlayShowing}|${svc?.currentOverlayTask?.id}|${svc?.isTaskRunning}|${svc?.isTaskPaused}|${svc?.isRecording}"
                if (renderKey != lastPlansRenderKey) {
                    lastPlansRenderKey = renderKey
                    renderPlansList()
                }
            }
            syncAccessibilityState(allowAutoDialog = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShizukuManager.ensureCallbacksRegistered(this)
        UiKit.applySystemBarAppearance(this, lightBars = true, barColor = 0xFFF3F6FB.toInt())
        activeTab = savedInstanceState?.getInt(STATE_ACTIVE_TAB, 0) ?: 0

        val (sw, sh) = TaskStore.screenSize(this)
        val isLandscape = sw > sh

        val ambientRoot = AmbientAppleBackgroundView(this, isLandscape).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        UiKit.applySystemBarPadding(
            mainCol,
            extraHorizDp = if (isLandscape) 24 else 18,
            extraTopDp = if (isLandscape) 8 else 12,
            extraBottomDp = if (isLandscape) 8 else 12
        )

        // Content stage switching smoothly between Tab 0 (Home) and Tab 1 (Plans)
        val stageFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        homeTabContainer = buildHomeTab(isLandscape)
        plansTabContainer = buildPlansTab(isLandscape)
        stageFrame.addView(homeTabContainer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        stageFrame.addView(plansTabContainer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Undo Delete Banner (Apple floating light toast card)
        undoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = UiKit.roundedBg(UiKit.IOS_CARD, UiKit.dpF(this@MainActivity, 16f), UiKit.dp(this@MainActivity, 1), UiKit.IOS_BORDER)
            UiKit.applySoftShadow(this, elevationDp = 6f, shadowTint = 0xFF94A3B8.toInt())
            val ph = UiKit.dp(this@MainActivity, 14)
            val pv = UiKit.dp(this@MainActivity, 10)
            setPadding(ph, pv, ph, pv)
            layoutParams = LinearLayout.LayoutParams(
                if (isLandscape) UiKit.dp(this@MainActivity, 440) else LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(this@MainActivity, 8) }
        }
        undoLabelTv = TextView(this).apply {
            textSize = 13f
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val undoBtn = TextView(this).apply {
            text = "撤销删除"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_BLUE)
            background = UiKit.roundedBg(UiKit.IOS_BLUE_LIGHT, UiKit.dpF(this@MainActivity, 12f))
            setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 6), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 6))
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener {
                val restore = lastDeletedTask
                if (restore != null) {
                    TaskStore.upsertTask(this@MainActivity, restore)
                    TaskStore.setActiveTaskId(this@MainActivity, restore.id)
                    lastDeletedTask = null
                    hideUndoBar()
                    refreshActivePlanCard()
                    renderPlansList()
                    Toast.makeText(this@MainActivity, "已恢复方案「${restore.name}」", Toast.LENGTH_SHORT).show()
                }
            }
        }
        undoBar.addView(undoLabelTv)
        undoBar.addView(undoBtn)

        // Floating Capsule Bottom Navigation Dock (iOS 26 style)
        val dock = buildFloatingCapsuleDock(isLandscape)

        mainCol.addView(stageFrame)
        mainCol.addView(undoBar)
        mainCol.addView(dock)

        ambientRoot.addView(mainCol)
        setContentView(ambientRoot)

        switchTab(activeTab, animate = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTab)
    }

    private fun buildHomeTab(isLandscape: Boolean): View {
        val header = buildHomeHeader(isLandscape)
        permBanner = buildA11yWarningBanner()

        val orbSize = UiKit.dp(this, if (isLandscape) 174 else 210)
        heroOrb = AppleHeroOrbView(this).apply {
            layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
            setOnClickListener { onHeroStartClicked() }
        }
        heroLabelTv = TextView(this).apply {
            text = "启动浮窗"
            textSize = if (isLandscape) 15.5f else 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(0, UiKit.dp(this@MainActivity, if (isLandscape) 2 else 4), 0, 0)
        }
        val orbGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(heroOrb)
            addView(heroLabelTv)
        }

        val planSection = buildCurrentPlanSection(isLandscape)
        val quickActions = buildQuickActionsRow(isLandscape)

        if (isLandscape) {
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            container.addView(header)
            val cols = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.95f)
                addView(orbGroup)
            }
            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f).apply {
                    marginStart = UiKit.dp(this@MainActivity, 18)
                }
                addView(permBanner)
                addView(planSection)
                addView(quickActions)
            }
            cols.addView(leftCol)
            cols.addView(rightCol)
            container.addView(cols)
            return container
        }

        // Portrait: exact iPhone spatial composition matching reference mockup
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(header)
        root.addView(permBanner)
        val heroCenter = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(orbGroup, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ))
        }
        root.addView(heroCenter)
        root.addView(planSection)
        root.addView(quickActions)
        return root
    }

    private fun buildHomeHeader(isLandscape: Boolean): LinearLayout {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, if (isLandscape) 2 else 6), 0, UiKit.dp(this@MainActivity, if (isLandscape) 4 else 8))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "纯净连点器"
            textSize = if (isLandscape) 23f else 27f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            letterSpacing = -0.02f
        }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, 3), 0, 0)
            setOnClickListener {
                if (ClickerAccessibilityService.instance == null) {
                    tryAutoEnableOrOpenA11ySettings()
                }
            }
        }
        statusDotView = View(this).apply {
            val sz = UiKit.dp(this@MainActivity, 7)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                marginEnd = UiKit.dp(this@MainActivity, 6)
            }
            background = UiKit.circleBg(UiKit.IOS_GREEN)
        }
        statusTextTv = TextView(this).apply {
            text = "无障碍服务已连接"
            textSize = 12.5f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
        }
        statusRow.addView(statusDotView)
        statusRow.addView(statusTextTv)

        titleCol.addView(titleTv)
        titleCol.addView(statusRow)

        // Top-right white Apple pill for 测试 (replaces duplicate settings button since 设置 is in bottom dock)
        val testPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = UiKit.roundedBg(UiKit.IOS_CARD, UiKit.dpF(this@MainActivity, 20f), UiKit.dp(this@MainActivity, 1), 0xFFE6ECF5.toInt())
            UiKit.applySoftShadow(this, elevationDp = 4f, shadowTint = 0xFF94A3B8.toInt())
            setPadding(UiKit.dp(this@MainActivity, 12), 0, UiKit.dp(this@MainActivity, 14), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                UiKit.dp(this@MainActivity, 40)
            )
            addView(AppleIconView(this@MainActivity, AppleIconType.TAB_TEST, UiKit.IOS_BLUE, 2.0f), LinearLayout.LayoutParams(
                UiKit.dp(this@MainActivity, 18), UiKit.dp(this@MainActivity, 18)
            ).apply { marginEnd = UiKit.dp(this@MainActivity, 6) })
            addView(TextView(this@MainActivity).apply {
                text = "测试"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_TEXT_PRIMARY)
            })
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener {
                openActivityAnimated(Intent(this@MainActivity, TestActivity::class.java))
            }
        }

        header.addView(titleCol)
        header.addView(testPill)
        return header
    }

    private fun buildA11yWarningBanner(): LinearLayout {
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = UiKit.roundedBg(0xFFFFFBF2.toInt(), UiKit.dpF(this@MainActivity, 16f), UiKit.dp(this@MainActivity, 1), 0xFFFDE68A.toInt())
            UiKit.applySoftShadow(this, elevationDp = 3f, shadowTint = 0xFFD97706.toInt())
            val ph = UiKit.dp(this@MainActivity, 12)
            val pv = UiKit.dp(this@MainActivity, 10)
            setPadding(ph, pv, ph, pv)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = UiKit.dp(this@MainActivity, 4)
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
            UiKit.attachPressBounce(this, pressedScale = 0.98f)
            setOnClickListener { tryAutoEnableOrOpenA11ySettings() }
        }

        val iconWrap = FrameLayout(this).apply {
            val sz = UiKit.dp(this@MainActivity, 28)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiKit.dp(this@MainActivity, 10) }
            background = UiKit.circleBg(0xFFFEF3C7.toInt())
            addView(AppleIconView(this@MainActivity, AppleIconType.ALERT, UiKit.IOS_ORANGE, 2.0f), FrameLayout.LayoutParams(
                UiKit.dp(this@MainActivity, 18), UiKit.dp(this@MainActivity, 18), Gravity.CENTER
            ))
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        bannerTitleTv = TextView(this).apply {
            text = "无障碍权限未开启"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
        }
        bannerSubTv = TextView(this).apply {
            text = "开启后即可派发点击，提示将自动消失"
            textSize = 11.5f
            setTextColor(0xFF6B7280.toInt())
        }
        textCol.addView(bannerTitleTv)
        textCol.addView(bannerSubTv)

        bannerBtnTv = TextView(this).apply {
            text = "立即开启"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = UiKit.roundedBg(UiKit.IOS_BLUE, UiKit.dpF(this@MainActivity, 14f))
            setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 6), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 6))
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { tryAutoEnableOrOpenA11ySettings() }
        }

        banner.addView(iconWrap)
        banner.addView(textCol)
        banner.addView(bannerBtnTv)
        return banner
    }

    private fun buildCurrentPlanSection(isLandscape: Boolean): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = UiKit.dp(this@MainActivity, if (isLandscape) 10 else 12)
            }
        }

        val secHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiKit.dp(this@MainActivity, 4), 0, UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 8))
        }
        val secTitle = TextView(this).apply {
            text = "当前方案"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val switchLink = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 3), UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 3))
            addView(TextView(this@MainActivity).apply {
                text = "切换"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(UiKit.IOS_BLUE)
            })
            val chev = AppleIconView(this@MainActivity, AppleIconType.CHEVRON_RIGHT, UiKit.IOS_BLUE, 2.0f)
            addView(chev, LinearLayout.LayoutParams(UiKit.dp(this@MainActivity, 14), UiKit.dp(this@MainActivity, 14)).apply {
                marginStart = UiKit.dp(this@MainActivity, 2)
            })
            UiKit.attachPressBounce(this, pressedScale = 0.92f)
            setOnClickListener { switchTab(1, animate = true) }
        }
        secHeader.addView(secTitle)
        secHeader.addView(switchLink)

        // Pure White Apple Card for active plan
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(UiKit.IOS_CARD, UiKit.dpF(this@MainActivity, 22f), UiKit.dp(this@MainActivity, 1), 0xEEF0F4FA.toInt())
            UiKit.applySoftShadow(this, elevationDp = 5f, shadowTint = 0xFF94A3B8.toInt())
            val ph = UiKit.dp(this@MainActivity, 14)
            val pv = UiKit.dp(this@MainActivity, if (isLandscape) 12 else 14)
            setPadding(ph, pv, ph, pv)
            UiKit.attachPressBounce(this, pressedScale = 0.97f)
            setOnClickListener {
                val svc = ClickerAccessibilityService.instance
                if (svc?.isOverlayUnsavedDraft == true) {
                    Toast.makeText(this@MainActivity, "当前为空白方案，请在悬浮窗点「添加」布点（添加键位后自动保存）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val cur = (if (svc?.isOverlayShowing == true) svc.currentOverlayTask else null)
                    ?: TaskStore.getActiveTask(this@MainActivity)
                if (cur != null) {
                    openTaskEditor(cur.id)
                } else {
                    launchBlankDraftFromMain()
                }
            }
        }

        val squircle = FrameLayout(this).apply {
            val sz = UiKit.dp(this@MainActivity, 46)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiKit.dp(this@MainActivity, 13) }
            background = UiKit.gradientPillBg(0xFF39A2FF.toInt(), 0xFF0066FF.toInt(), UiKit.dpF(this@MainActivity, 13f))
            UiKit.applySoftShadow(this, elevationDp = 3f, shadowTint = 0xFF007AFF.toInt())
            activePlanIconView = AppleIconView(this@MainActivity, AppleIconType.ACTION_TAP, Color.WHITE, 2.0f)
            addView(activePlanIconView, FrameLayout.LayoutParams(
                UiKit.dp(this@MainActivity, 24), UiKit.dp(this@MainActivity, 24), Gravity.CENTER
            ))
        }

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        activePlanNameTv = TextView(this).apply {
            text = "加载中..."
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        activePlanMetaTv = TextView(this).apply {
            text = "0 个动作 · 无限循环"
            textSize = 12.5f
            setTextColor(UiKit.IOS_TEXT_SECONDARY)
            setPadding(0, UiKit.dp(this@MainActivity, 3), 0, 0)
        }
        infoCol.addView(activePlanNameTv)
        infoCol.addView(activePlanMetaTv)

        val chevron = AppleIconView(this, AppleIconType.CHEVRON_RIGHT, UiKit.IOS_TEXT_TERTIARY, 2.0f).apply {
            val sz = UiKit.dp(this@MainActivity, 16)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = UiKit.dp(this@MainActivity, 6) }
        }

        card.addView(squircle)
        card.addView(infoCol)
        card.addView(chevron)

        wrapper.addView(secHeader)
        wrapper.addView(card)
        return wrapper
    }

    private fun buildQuickActionsRow(isLandscape: Boolean): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = UiKit.dp(this@MainActivity, if (isLandscape) 6 else 14)
            }
        }

        fun makeActionCard(icon: AppleIconType, iconColor: Int, label: String, onClick: () -> Unit): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = UiKit.roundedBg(UiKit.IOS_CARD, UiKit.dpF(this@MainActivity, 18f), UiKit.dp(this@MainActivity, 1), 0xEEF0F4FA.toInt())
                UiKit.applySoftShadow(this, elevationDp = 4f, shadowTint = 0xFF94A3B8.toInt())
                minimumHeight = UiKit.dp(this@MainActivity, if (isLandscape) 48 else 54)
                setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 11), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 11))
                val iv = AppleIconView(this@MainActivity, icon, iconColor, 2.1f)
                addView(iv, LinearLayout.LayoutParams(UiKit.dp(this@MainActivity, 19), UiKit.dp(this@MainActivity, 19)).apply {
                    marginEnd = UiKit.dp(this@MainActivity, 8)
                })
                addView(TextView(this@MainActivity).apply {
                    text = label
                    textSize = 14.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(UiKit.IOS_TEXT_PRIMARY)
                })
                UiKit.attachPressBounce(this, pressedScale = 0.94f)
                setOnClickListener { onClick() }
            }

        val newBtn = makeActionCard(AppleIconType.PLUS, UiKit.IOS_BLUE, "新建方案") {
            launchBlankDraftFromMain()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = UiKit.dp(this@MainActivity, 6)
            }
        }
        val recBtn = makeActionCard(AppleIconType.RECORD_DOT, UiKit.IOS_RED, "录制手势") {
            ensureService { svc ->
                // Launch in pass-through standby mode from Home so users can freely switch to a game or 测试 before tapping 「开始」
                svc.startRecording(deferCapture = true) { recorded ->
                    TaskStore.setActiveTaskId(this, recorded.id)
                    svc.showTaskOverlay(recorded)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            refreshActivePlanCard()
                            if (activeTab == 1) renderPlansList()
                        }
                    }
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = UiKit.dp(this@MainActivity, 6)
            }
        }

        row.addView(newBtn)
        row.addView(recBtn)
        return row
    }

    private fun buildPlansTab(isLandscape: Boolean): View {
        val (sw, _) = TaskStore.screenSize(this)
        val columnWidth = if (isLandscape) {
            (sw * 0.80f).toInt().coerceIn(UiKit.dp(this, 520).coerceAtMost(sw - UiKit.dp(this, 48)), UiKit.dp(this, 760))
        } else {
            LinearLayout.LayoutParams.MATCH_PARENT
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(columnWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
            setPadding(0, UiKit.dp(this@MainActivity, if (isLandscape) 2 else 6), 0, UiKit.dp(this@MainActivity, 10))
        }
        val titleTv = TextView(this).apply {
            text = "方案管理"
            textSize = if (isLandscape) 23f else 27f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiKit.IOS_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val addCircle = UiKit.makeIosCircleButton(
            context = this,
            icon = AppleIconType.PLUS,
            sizeDp = 38,
            iconDp = 18,
            fillColor = UiKit.IOS_BLUE,
            iconColor = Color.WHITE,
            strokeColor = Color.TRANSPARENT,
            elevationDp = 4f
        ) {
            launchBlankDraftFromMain()
        }

        header.addView(titleTv)
        header.addView(addCircle)

        plansListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, 2), 0, UiKit.dp(this@MainActivity, 12))
            layoutTransition = AppleMotion.createSmoothListLayoutTransition(this@MainActivity)
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(columnWidth, 0, 1f)
            addView(plansListContainer)
        }
        plansScrollView = scroll

        root.addView(header)
        root.addView(scroll)
        return root
    }

    private fun renderPlansList() {
        if (!::plansListContainer.isInitialized) return
        val prevScrollY = plansScrollView?.scrollY ?: 0
        plansListContainer.removeAllViews()
        val (sw, sh) = TaskStore.screenSize(this)
        val isLandscape = sw > sh
        val tasks = TaskStore.loadTasks(this)
        val svc = ClickerAccessibilityService.instance
        val overlayTaskId = if (svc?.isOverlayShowing == true) svc.currentOverlayTask?.id else null
        val activeId = overlayTaskId ?: TaskStore.getActiveTask(this)?.id

        if (tasks.isEmpty()) {
            val emptyCard = UiKit.makeIosCard(this, radiusDp = 20f, padH = 18, padV = 28)
            emptyCard.addView(TextView(this).apply {
                text = "暂无方案，点击右上角「＋」新建或录制手势"
                textSize = 14f
                setTextColor(UiKit.IOS_TEXT_SECONDARY)
                gravity = Gravity.CENTER
            })
            plansListContainer.addView(emptyCard)
        } else {
            for (task in tasks) {
                val isSelected = task.id == activeId
                val isRunningThis = svc?.isTaskRunning == true && svc.currentOverlayTask?.id == task.id
                val isPausedThis = svc?.isTaskPaused == true && svc.currentOverlayTask?.id == task.id
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiKit.roundedBg(
                        UiKit.IOS_CARD,
                        UiKit.dpF(this@MainActivity, 20f),
                        UiKit.dp(this@MainActivity, if (isSelected) 2 else 1),
                        if (isRunningThis) UiKit.IOS_GREEN else if (isSelected) UiKit.IOS_BLUE else 0xFFDCE5F2.toInt()
                    )
                    UiKit.applySoftShadow(this, elevationDp = if (isSelected) 6f else 3f, shadowTint = if (isSelected) 0xFF3B82F6.toInt() else 0xFF94A3B8.toInt())
                    val ph = UiKit.dp(this@MainActivity, 14)
                    val pv = UiKit.dp(this@MainActivity, 12)
                    setPadding(ph, pv, ph, pv)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = UiKit.dp(this@MainActivity, 10) }
                    UiKit.attachPressBounce(this, pressedScale = 0.985f)
                    setOnClickListener { handlePlanCardTap(task, isSelected) }
                }

                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val firstType = task.actions.firstOrNull()?.type ?: ActionType.SINGLE_CLICK
                val (iconType, iconTint, iconBg) = AppleIconView.forActionType(firstType)
                val badge = FrameLayout(this).apply {
                    val sz = UiKit.dp(this@MainActivity, 40)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiKit.dp(this@MainActivity, 11) }
                    background = UiKit.roundedBg(iconBg, UiKit.dpF(this@MainActivity, 11f))
                    addView(AppleIconView(this@MainActivity, iconType, iconTint, 1.9f), FrameLayout.LayoutParams(
                        UiKit.dp(this@MainActivity, 21), UiKit.dp(this@MainActivity, 21), Gravity.CENTER
                    ))
                }

                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val titleLine = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleLine.addView(TextView(this).apply {
                    text = task.name
                    textSize = 15.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(UiKit.IOS_TEXT_PRIMARY)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (task.refWidth > 0 && task.refHeight > 0 && task.refWidth != task.refHeight) {
                    val isLandPlan = task.refWidth > task.refHeight
                    titleLine.addView(TextView(this).apply {
                        text = if (isLandPlan) "横屏" else "竖屏"
                        textSize = 10.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (isLandPlan) 0xFF0F766E.toInt() else 0xFF64748B.toInt())
                        background = UiKit.roundedBg(if (isLandPlan) 0xFFE6FFFA.toInt() else UiKit.IOS_CARD_TINT, UiKit.dpF(this@MainActivity, 99f))
                        setPadding(UiKit.dp(this@MainActivity, 7), UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 7), UiKit.dp(this@MainActivity, 2))
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = UiKit.dp(this@MainActivity, 5)
                        }
                    })
                }
                if (isRunningThis || isPausedThis || isSelected) {
                    val tagText = when {
                        isRunningThis -> "运行中"
                        isPausedThis -> "已暂停"
                        else -> "当前"
                    }
                    val tagFg = when {
                        isRunningThis -> UiKit.IOS_GREEN
                        isPausedThis -> UiKit.IOS_ORANGE
                        else -> UiKit.IOS_BLUE
                    }
                    val tagBg = when {
                        isRunningThis -> 0xFFE7F8EC.toInt()
                        isPausedThis -> 0xFFFFF4E5.toInt()
                        else -> UiKit.IOS_BLUE_LIGHT
                    }
                    titleLine.addView(TextView(this).apply {
                        text = tagText
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(tagFg)
                        background = UiKit.roundedBg(tagBg, UiKit.dpF(this@MainActivity, 99f))
                        setPadding(UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 2))
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = UiKit.dp(this@MainActivity, 5)
                        }
                    })
                }
                val perLoopClicks = task.actions.sumOf { it.repeatCount.coerceAtLeast(1).toLong() }
                val loopLabel = when {
                    task.loopCount == 0 -> "无限循环"
                    perLoopClicks > 0L -> "循环 ${task.loopCount} 轮（共 ${perLoopClicks * task.loopCount} 次）"
                    else -> "循环 ${task.loopCount} 轮"
                }
                textCol.addView(titleLine)
                textCol.addView(TextView(this).apply {
                    text = "${task.actions.size} 步 · $loopLabel"
                    textSize = 12f
                    setTextColor(UiKit.IOS_TEXT_SECONDARY)
                    setPadding(0, UiKit.dp(this@MainActivity, 2), 0, 0)
                })

                topRow.addView(badge)
                topRow.addView(textCol)
                if (isSelected) {
                    val chev = AppleIconView(this, AppleIconType.CHEVRON_RIGHT, UiKit.IOS_BLUE, 2.0f)
                    topRow.addView(
                        chev,
                        LinearLayout.LayoutParams(UiKit.dp(this, 14), UiKit.dp(this, 14)).apply {
                            marginStart = UiKit.dp(this@MainActivity, 6)
                        }
                    )
                }

                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, UiKit.dp(this@MainActivity, 10), 0, 0)
                }
                fun pill(label: String, bg: Int, fg: Int, isLast: Boolean = false, onClick: () -> Unit): TextView = TextView(this).apply {
                    text = label
                    textSize = if (isLandscape) 12f else 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(fg)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    background = UiKit.roundedBg(bg, UiKit.dpF(this@MainActivity, 12f))
                    val ph = UiKit.dp(this@MainActivity, if (isLandscape) 12 else 4)
                    setPadding(ph, UiKit.dp(this@MainActivity, 6), ph, UiKit.dp(this@MainActivity, 6))
                    layoutParams = if (isLandscape) {
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            if (!isLast) marginEnd = UiKit.dp(this@MainActivity, 8)
                        }
                    } else {
                        // Equal-weight flex in portrait prevents right-edge clipping of 「删」 on 360dp phones
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (!isLast) marginEnd = UiKit.dp(this@MainActivity, 5)
                        }
                    }
                    UiKit.attachPressBounce(this, pressedScale = 0.92f)
                    setOnClickListener { onClick() }
                }

                btnRow.addView(pill("启用", UiKit.IOS_BLUE, Color.WHITE) {
                    ensureService { s ->
                        if (s.isRecording) {
                            Toast.makeText(this, "当前正在手势录制中，请先完成或取消录制", Toast.LENGTH_SHORT).show()
                            return@ensureService
                        }
                        TaskStore.setActiveTaskId(this, task.id)
                        if ((s.isTaskRunning || s.isTaskPaused) && s.currentOverlayTask?.id == task.id) {
                            Toast.makeText(this, "「${task.name}」已在运行/暂停中", Toast.LENGTH_SHORT).show()
                        } else {
                            val ok = s.showTaskOverlay(task)
                            Toast.makeText(
                                this,
                                if (ok) "已启用「${task.name}」并启动悬浮窗" else "悬浮窗未弹出：请在无障碍设置里重新开关「纯净连点器」",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        refreshActivePlanCard()
                        renderPlansList()
                    }
                })
                btnRow.addView(pill("编辑", UiKit.IOS_CARD_TINT, UiKit.IOS_TEXT_PRIMARY) {
                    openTaskEditor(task.id)
                })
                btnRow.addView(pill("删除", 0xFFFFECEB.toInt(), UiKit.IOS_RED, isLast = true) {
                    val runningNote = if (isRunningThis || isPausedThis) "\n（该方案当前正在运行/暂停中，删除将自动停止并关闭浮窗）" else ""
                    val confirmDlg = AlertDialog.Builder(this)
                        .setTitle("确认删除方案")
                        .setMessage("确定要删除「${task.name}」（${task.actions.size} 个动作）吗？删除后也可通过底部撤销条恢复。$runningNote")
                        .setPositiveButton("确认删除") { _, _ ->
                            val backup = task.deepCopy()
                            TaskStore.deleteTask(this, task.id)
                            val activeSvc = ClickerAccessibilityService.instance
                            if (activeSvc?.currentOverlayTask?.id == task.id) {
                                activeSvc.hideOverlay()
                            }
                            refreshActivePlanCard()
                            if (card.parent === plansListContainer) {
                                plansListContainer.removeView(card)
                                if (plansListContainer.childCount == 0) {
                                    renderPlansList()
                                }
                            } else {
                                renderPlansList()
                            }
                            showUndoBar(backup)
                        }
                        .setNegativeButton("取消", null)
                        .create()
                    showDialogWithOverlayHidden(confirmDlg)
                })

                card.addView(topRow)
                card.addView(btnRow)
                plansListContainer.addView(card)
            }
        }

        if (prevScrollY > 0) {
            plansScrollView?.post { plansScrollView?.scrollTo(0, prevScrollY) }
        }
    }

    private fun openTaskEditor(taskId: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastEditorLaunchAtMs < 450L) return
        lastEditorLaunchAtMs = now
        openActivityAnimated(Intent(this, TaskEditorActivity::class.java).putExtra(TaskEditorActivity.EXTRA_TASK_ID, taskId))
    }

    private fun handlePlanCardTap(task: ClickTask, isSelected: Boolean) {
        when (resolvePlanCardTap(isSelected)) {
            PlanCardTapAction.OPEN_EDITOR -> openTaskEditor(task.id)
            PlanCardTapAction.SWITCH_ACTIVE -> {
                val svc = ClickerAccessibilityService.instance
                if (svc?.isRecording == true) {
                    Toast.makeText(this, "当前正在手势录制中，请先完成或取消录制", Toast.LENGTH_SHORT).show()
                    return
                }
                TaskStore.setActiveTaskId(this, task.id)
                if (svc?.isOverlayShowing == true) {
                    val wasActive = svc.isTaskRunning || svc.isTaskPaused
                    val ok = svc.showTaskOverlay(task)
                    val msg = when {
                        !ok -> "已切换当前方案「${task.name}」，但浮窗键位刷新失败"
                        wasActive -> "已停止原任务并切换为「${task.name}」键位，再点一次进编辑"
                        else -> "已切换为「${task.name}」键位，再点一次进编辑"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "已切换当前方案「${task.name}」，再点一次进编辑", Toast.LENGTH_SHORT).show()
                }
                refreshActivePlanCard()
                renderPlansList()
            }
        }
    }

    private fun buildFloatingCapsuleDock(isLandscape: Boolean): FrameLayout {
        val pad = UiKit.dp(this, 5)
        val dock = FrameLayout(this).apply {
            background = UiKit.roundedBg(0xFAFFFFFF.toInt(), UiKit.dpF(this@MainActivity, 30f), UiKit.dp(this@MainActivity, 1), 0xFFD6E0EE.toInt())
            UiKit.applySoftShadow(this, elevationDp = 8f, shadowTint = 0xFF94A3B8.toInt())
            setPadding(pad, pad, pad, pad)
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(
                if (isLandscape) UiKit.dp(this@MainActivity, 340) else LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = UiKit.dp(this@MainActivity, 4)
            }
        }

        val indicator = View(this).apply {
            background = UiKit.roundedBg(UiKit.IOS_BLUE_LIGHT, UiKit.dpF(this@MainActivity, 24f))
            layoutParams = FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START)
        }
        tabIndicatorView = indicator

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun makeDockItem(icon: AppleIconType, label: String, onClick: () -> Unit): Triple<LinearLayout, AppleIconView, TextView> {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(0, UiKit.dp(this@MainActivity, if (isLandscape) 5 else 7), 0, UiKit.dp(this@MainActivity, if (isLandscape) 5 else 7))
                UiKit.attachPressBounce(this, pressedScale = 0.96f)
                setOnClickListener { onClick() }
            }
            val iv = AppleIconView(this, icon, 0xFF64748B.toInt(), 1.9f)
            val isz = UiKit.dp(this, if (isLandscape) 19 else 21)
            item.addView(iv, LinearLayout.LayoutParams(isz, isz))
            val tv = TextView(this).apply {
                text = label
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(0xFF64748B.toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiKit.dp(this@MainActivity, 2) }
            }
            item.addView(tv)
            return Triple(item, iv, tv)
        }

        val (cPill, cIcon, cText) = makeDockItem(AppleIconType.TAB_CLICKER, "连点") { switchTab(0, animate = true) }
        tabClickerPill = cPill; tabClickerIcon = cIcon; tabClickerText = cText

        val (pPill, pIcon, pText) = makeDockItem(AppleIconType.TAB_PLANS, "方案") { switchTab(1, animate = true) }
        tabPlansPill = pPill; tabPlansIcon = pIcon; tabPlansText = pText

        val (sPill, _, _) = makeDockItem(AppleIconType.TAB_SETTINGS, "设置") {
            openActivityAnimated(Intent(this, SettingsActivity::class.java))
        }

        row.addView(cPill)
        row.addView(pPill)
        row.addView(sPill)
        row.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val rowW = right - left
            val rowH = bottom - top
            if (rowW > 0 && rowH > 0 && (rowW != oldRight - oldLeft || rowH != oldBottom - oldTop || indicator.width == 0)) {
                val itemW = rowW / 3
                val lp = indicator.layoutParams as FrameLayout.LayoutParams
                if (lp.width != itemW || lp.height != rowH) {
                    lp.width = itemW
                    lp.height = rowH
                    indicator.layoutParams = lp
                }
                indicator.animate().cancel()
                indicator.translationX = (activeTab * itemW).toFloat()
            }
        }
        dock.addView(indicator)
        dock.addView(row)
        return dock
    }

    private fun switchTab(tabIndex: Int, animate: Boolean) {
        val changed = activeTab != tabIndex
        activeTab = tabIndex
        val showHome = tabIndex == 0
        val incoming = if (showHome) homeTabContainer else plansTabContainer
        val outgoing = if (showHome) plansTabContainer else homeTabContainer
        if (!showHome) {
            renderPlansList()
        } else {
            refreshActivePlanCard()
        }

        incoming.animate().withEndAction(null).cancel()
        outgoing.animate().withEndAction(null).cancel()

        val reduced = AppleMotion.isReducedMotion(this)
        if (animate && changed && !reduced) {
            incoming.visibility = View.VISIBLE
            if (incoming.alpha >= 0.99f) incoming.alpha = 0f
            incoming.animate()
                .alpha(1f)
                .setDuration(AppleMotion.DURATION_TAB_MS)
                .setInterpolator(AppleMotion.appleCurve())
                .start()

            if (outgoing.visibility == View.VISIBLE) {
                outgoing.animate()
                    .alpha(0f)
                    .setDuration(140L)
                    .setInterpolator(AppleMotion.appleCurve())
                    .withEndAction {
                        if (activeTab == tabIndex) {
                            outgoing.visibility = View.GONE
                            outgoing.alpha = 1f
                        }
                    }
                    .start()
            } else {
                outgoing.visibility = View.GONE
            }
        } else {
            incoming.alpha = 1f
            incoming.visibility = View.VISIBLE
            outgoing.alpha = 1f
            outgoing.visibility = View.GONE
        }

        val targetPill = if (showHome) tabClickerPill else tabPlansPill
        if (::tabIndicatorView.isInitialized && targetPill.width > 0) {
            val targetX = targetPill.left.toFloat()
            tabIndicatorView.animate().cancel()
            if (animate && !reduced) {
                tabIndicatorView.animate()
                    .translationX(targetX)
                    .setDuration(AppleMotion.DURATION_TAB_MS)
                    .setInterpolator(AppleMotion.springInterpolator())
                    .start()
            } else {
                tabIndicatorView.translationX = targetX
            }
        }

        tabClickerIcon.setTint(if (showHome) UiKit.IOS_BLUE else 0xFF64748B.toInt())
        tabClickerText.setTextColor(if (showHome) UiKit.IOS_BLUE else 0xFF64748B.toInt())
        tabPlansIcon.setTint(if (!showHome) UiKit.IOS_BLUE else 0xFF64748B.toInt())
        tabPlansText.setTextColor(if (!showHome) UiKit.IOS_BLUE else 0xFF64748B.toInt())
    }

    override fun onResume() {
        super.onResume()
        ClickerAccessibilityService.addStateListener(serviceListener)
        val settings = TaskStore.loadSettings(this)
        val expectShizukuAutoEnable = ClickerAccessibilityService.instance == null &&
            (ShizukuManager.hasWriteSecureSettings(this) ||
                (settings.useShizukuElevation && ShizukuManager.isShizukuInstalled(this)))
        if (expectShizukuAutoEnable && ShizukuManager.canAutoEnableAccessibility(this)) {
            ShizukuManager.autoEnsureAccessibilityIfNeeded(this)
        } else if (settings.useShizukuElevation && ShizukuManager.hasPermission() && !ShizukuManager.isReady()) {
            ShizukuManager.bindUserService(this, autoGrantA11y = ClickerAccessibilityService.instance == null)
        }
        refreshActivePlanCard()
        if (activeTab == 1) renderPlansList()
        if (activeModalDialog?.isShowing == true && !overlayHiddenByDialog) {
            val svc = ClickerAccessibilityService.instance
            if (svc != null && svc.isOverlayShowing && !svc.isTaskRunning && !svc.isTaskPaused) {
                overlayHiddenByDialog = svc.setOverlayTemporarilyHidden(true)
            }
        }
        if (expectShizukuAutoEnable) {
            syncAccessibilityState(allowAutoDialog = false)
            pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
                if (!isFinishing && !isDestroyed && ClickerAccessibilityService.instance == null) {
                    syncAccessibilityState(allowAutoDialog = true)
                }
            }
            pendingAutoPromptRunnable = r
            mainHandler.postDelayed(r, 1800L)
        } else {
            syncAccessibilityState(allowAutoDialog = true)
        }
    }

    override fun onPause() {
        pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAutoPromptRunnable = null
        if (overlayHiddenByDialog) {
            overlayHiddenByDialog = false
            ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
        }
        ClickerAccessibilityService.removeStateListener(serviceListener)
        super.onPause()
    }

    override fun onDestroy() {
        pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAutoPromptRunnable = null
        undoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        undoHideRunnable = null
        autoPromptDialog?.dismiss()
        autoPromptDialog = null
        activeModalDialog?.let { runCatching { if (it.isShowing) it.dismiss() } }
        activeModalDialog = null
        if (overlayHiddenByDialog) {
            overlayHiddenByDialog = false
            ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
        }
        AppleMotion.resetDepthBackdropImmediately(this)
        super.onDestroy()
    }

    private fun showUndoBar(deleted: ClickTask) {
        lastDeletedTask = deleted
        undoLabelTv.text = "已删除方案「${deleted.name}」"
        undoBar.animate().withEndAction(null).cancel()
        if (AppleMotion.isReducedMotion(this)) {
            undoBar.alpha = 1f
            undoBar.translationY = 0f
            undoBar.visibility = View.VISIBLE
        } else {
            if (undoBar.visibility != View.VISIBLE) {
                undoBar.alpha = 0f
                undoBar.translationY = UiKit.dpF(this, 10f)
                undoBar.visibility = View.VISIBLE
            }
            undoBar.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(AppleMotion.DURATION_MICRO_MS)
                .setInterpolator(AppleMotion.appleCurve())
                .start()
        }
        undoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { hideUndoBar() }
        undoHideRunnable = r
        mainHandler.postDelayed(r, 6000L)
    }

    private fun hideUndoBar() {
        undoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        undoHideRunnable = null
        undoBar.animate().withEndAction(null).cancel()
        if (undoBar.visibility != View.VISIBLE) return
        if (AppleMotion.isReducedMotion(this)) {
            undoBar.visibility = View.GONE
            undoBar.alpha = 1f
            undoBar.translationY = 0f
        } else {
            undoBar.animate()
                .alpha(0f)
                .translationY(UiKit.dpF(this, 8f))
                .setDuration(150L)
                .setInterpolator(AppleMotion.appleCurve())
                .withEndAction {
                    undoBar.visibility = View.GONE
                    undoBar.alpha = 1f
                    undoBar.translationY = 0f
                }
                .start()
        }
    }

    private fun openActivityAnimated(intent: Intent) {
        startActivity(intent)
        AppleMotion.applyPushTransition(this)
    }

    private fun animateBannerVisibility(show: Boolean) {
        permBanner.animate().withEndAction(null).cancel()
        val reduced = AppleMotion.isReducedMotion(this)
        if (show) {
            if (reduced) {
                permBanner.alpha = 1f
                permBanner.translationY = 0f
                permBanner.visibility = View.VISIBLE
                return
            }
            if (permBanner.visibility != View.VISIBLE) {
                permBanner.alpha = 0f
                permBanner.translationY = -UiKit.dpF(this, 8f)
                permBanner.visibility = View.VISIBLE
            }
            permBanner.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(AppleMotion.DURATION_MICRO_MS)
                .setInterpolator(AppleMotion.appleCurve())
                .start()
        } else if (permBanner.visibility == View.VISIBLE) {
            if (reduced) {
                permBanner.visibility = View.GONE
                return
            }
            permBanner.animate()
                .alpha(0f)
                .translationY(-UiKit.dpF(this, 8f))
                .setDuration(160L)
                .setInterpolator(AppleMotion.appleCurve())
                .withEndAction { permBanner.visibility = View.GONE }
                .start()
        }
    }

    private fun syncAccessibilityState(allowAutoDialog: Boolean) {
        val svc = ClickerAccessibilityService.instance
        val a11yConnected = svc != null
        val enabledInSettings = !a11yConnected && ClickerAccessibilityService.isEnabledInSystemSettings(this)

        if (a11yConnected) {
            statusDotView.background = UiKit.circleBg(UiKit.IOS_GREEN)
            statusTextTv.text = "无障碍服务已连接"
            statusTextTv.setTextColor(UiKit.IOS_TEXT_SECONDARY)
        } else if (enabledInSettings) {
            statusDotView.background = UiKit.circleBg(UiKit.IOS_ORANGE)
            statusTextTv.text = "无障碍服务未连接 · 请重新开关"
            statusTextTv.setTextColor(UiKit.IOS_ORANGE)
            bannerTitleTv.text = "无障碍服务未连接"
            bannerSubTv.text = "系统已授权但服务异常断开，请关闭后再重新开启"
            bannerBtnTv.text = "重新开关"
        } else {
            statusDotView.background = UiKit.circleBg(UiKit.IOS_RED)
            statusTextTv.text = "无障碍权限未开启 · 点击开启"
            statusTextTv.setTextColor(UiKit.IOS_RED)
            bannerTitleTv.text = "无障碍权限未开启"
            bannerSubTv.text = "请开启无障碍服务以允许连点与手势派发"
            bannerBtnTv.text = "立即开启"
        }
        animateBannerVisibility(!a11yConnected)

        val recording = svc?.isRecording == true
        val active = svc != null && (svc.isOverlayShowing || svc.isTaskRunning || svc.isTaskPaused || recording)
        val running = svc?.isTaskRunning == true || recording
        heroOrb.setActiveState(active = active, running = running, animate = true)
        heroLabelTv.text = when {
            recording -> "手势录制中"
            svc?.isTaskRunning == true -> "连点运行中"
            active -> "已启动浮窗"
            else -> "启动浮窗"
        }

        if (a11yConnected) {
            pendingAutoPromptRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingAutoPromptRunnable = null
            autoPromptDialog?.dismiss()
            autoPromptDialog = null
            hasAutoPromptedThisSession = false
        } else if (allowAutoDialog && !hasAutoPromptedThisSession) {
            hasAutoPromptedThisSession = true
            showAccessibilityAutoPrompt(enabledInSettings)
        }
    }

    private fun showAccessibilityAutoPrompt(enabledButUnbound: Boolean = ClickerAccessibilityService.isEnabledInSystemSettings(this)) {
        if (isFinishing || isDestroyed) return
        autoPromptDialog?.dismiss()
        val title = if (enabledButUnbound) "无障碍服务已授权但未连接" else "需要开启无障碍权限"
        val msg = if (enabledButUnbound) {
            "系统设置中「纯净连点器」显示已开启，但服务进程当前未绑定。请在无障碍设置中先关闭开关，再重新开启即可恢复。"
        } else {
            "检测到无障碍服务尚未开启。纯净连点器仅申请「手势派发」能力，不读取任何屏幕隐私信息；开启后提示将自动消失。"
        }
        val posBtn = if (enabledButUnbound) "去关闭再开启" else "立即开启"
        val dlg = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton(posBtn) { _, _ -> tryAutoEnableOrOpenA11ySettings() }
            .setNegativeButton("稍后", null)
            .create()
        autoPromptDialog = dlg
        AppleMotion.showDepthDialog(this, dlg) {
            if (autoPromptDialog === dlg) autoPromptDialog = null
        }
    }

    private fun tryAutoEnableOrOpenA11ySettings() {
        if (ShizukuManager.canAutoEnableAccessibility(this)) {
            Toast.makeText(this, "正在通过 Shizuku 自动开启无障碍...", Toast.LENGTH_SHORT).show()
            ShizukuManager.autoEnsureAccessibilityIfNeeded(this, force = true) { ok ->
                if (!isFinishing && !isDestroyed && !ok && ClickerAccessibilityService.instance == null) {
                    Toast.makeText(this, "自动开启失败，已跳转系统无障碍设置", Toast.LENGTH_SHORT).show()
                    openAccessibilitySettings()
                }
            }
        } else {
            openAccessibilitySettings()
        }
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }.onFailure {
            Toast.makeText(this, "无法直接跳转无障碍设置，请在系统设置中手动开启「纯净连点器」", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshActivePlanCard() {
        val svc = ClickerAccessibilityService.instance
        val overlayTask = if (svc?.isOverlayShowing == true) svc.currentOverlayTask else null
        val task = overlayTask ?: TaskStore.getActiveTask(this)
        if (task != null) {
            val loopText = if (task.loopCount == 0) "无限循环" else "循环 ${task.loopCount} 轮"
            activePlanNameTv.text = task.name
            activePlanMetaTv.text = when {
                svc?.isOverlayUnsavedDraft == true -> "0 个动作 · 空白方案（添加键位后自动保存）"
                overlayTask != null -> "${task.actions.size} 个动作 · $loopText · 浮窗运行方案"
                else -> "${task.actions.size} 个动作 · $loopText"
            }
            val firstType = task.actions.firstOrNull()?.type ?: ActionType.SINGLE_CLICK
            val (iconType, _, _) = AppleIconView.forActionType(firstType)
            activePlanIconView.setIcon(iconType, Color.WHITE)
        } else {
            activePlanNameTv.text = "暂无方案"
            activePlanMetaTv.text = "点击「新建方案」或「录制手势」开始"
            activePlanIconView.setIcon(AppleIconType.ACTION_TAP, Color.WHITE)
        }
    }

    private fun onHeroStartClicked() {
        heroOrb.triggerPulseRipple()
        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            showAccessibilityAutoPrompt()
            return
        }
        if (svc.isRecording) {
            svc.hideOverlay()
            heroOrb.setActiveState(active = false, running = false, animate = true)
            heroLabelTv.text = "启动浮窗"
            Toast.makeText(this, "已取消并关闭手势录制", Toast.LENGTH_SHORT).show()
            return
        }
        if (svc.isOverlayShowing || svc.isTaskRunning || svc.isTaskPaused) {
            svc.hideOverlay()
            heroOrb.setActiveState(active = false, running = false, animate = true)
            heroLabelTv.text = "启动浮窗"
            Toast.makeText(this, "已停止并关闭悬浮窗", Toast.LENGTH_SHORT).show()
            return
        }
        var task = TaskStore.getActiveTask(this)
        if (task == null) {
            val (w, h) = TaskStore.screenSize(this)
            task = ClickTask(
                name = "快捷连点",
                loopCount = 0,
                refWidth = w,
                refHeight = h,
                actions = mutableListOf(
                    ClickAction(type = ActionType.SINGLE_CLICK, x = w * 0.5f, y = h * 0.5f)
                )
            )
            TaskStore.upsertTask(this, task)
            TaskStore.setActiveTaskId(this, task.id)
            refreshActivePlanCard()
        }
        val ok = svc.showTaskOverlay(task)
        heroOrb.setActiveState(active = ok, running = false, animate = true)
        heroLabelTv.text = if (ok) "已启动浮窗" else "启动浮窗"
        if (ok) {
            Toast.makeText(this, "已启动悬浮控制条（${task.name}）", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "悬浮窗未弹出：请在无障碍设置里重新开关「纯净连点器」", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchBlankDraftFromMain() {
        ensureService { svc ->
            val ok = svc.showBlankDraftOverlay()
            heroOrb.setActiveState(active = ok, running = false, animate = true)
            heroLabelTv.text = if (ok) "已启动浮窗" else "启动浮窗"
            if (ok) {
                Toast.makeText(this, "已新建空白方案，添加键位后将自动保存", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "悬浮窗未弹出：请在无障碍设置里重新开关「纯净连点器」", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun ensureService(block: (ClickerAccessibilityService) -> Unit) {
        val svc = ClickerAccessibilityService.instance
        if (svc == null) {
            showAccessibilityAutoPrompt()
            return
        }
        block(svc)
    }

    private fun showDialogWithOverlayHidden(dialog: AlertDialog) {
        activeModalDialog?.takeIf { it.isShowing }?.dismiss()
        activeModalDialog = dialog
        val svc = ClickerAccessibilityService.instance
        overlayHiddenByDialog = svc != null && svc.isOverlayShowing && !svc.isTaskRunning && !svc.isTaskPaused &&
            svc.setOverlayTemporarilyHidden(true)
        AppleMotion.showDepthDialog(this, dialog) {
            if (activeModalDialog === dialog) activeModalDialog = null
            if (overlayHiddenByDialog) {
                overlayHiddenByDialog = false
                ClickerAccessibilityService.instance?.setOverlayTemporarilyHidden(false)
            }
        }
    }

    /**
     * Soft Apple light-mode ambient background with ethereal ice-blue radial wash centered behind the hero orb.
     */
    @SuppressLint("ViewConstructor")
    private class AmbientAppleBackgroundView(
        context: Context,
        private val isLandscape: Boolean
    ) : FrameLayout(context) {
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            basePaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(0xFFF6F9FE.toInt(), 0xFFEEF4FC.toInt(), 0xFFF3F6FA.toInt()),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, basePaint)

            val cx = if (isLandscape) w * 0.28f else w * 0.50f
            val cy = if (isLandscape) h * 0.47f else h * 0.36f
            val radius = maxOf(w, h) * 0.52f
            glowPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(0x4266B8FF, 0x1E87CEFA, 0x00EEF4FC),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, glowPaint)
        }
    }

    /**
     * Apple Liquid-Glass glowing blue circular orb with concentric radar rings,
     * specular top sheen, elastic spring bounce, and smooth ▶ <-> || morph.
     */
    @SuppressLint("ClickableViewAccessibility")
    private class AppleHeroOrbView(context: Context) : FrameLayout(context) {
        private var isActive = false
        private var isRunning = false
        private var morphProgress = 0f // 0 = ▶, 1 = ||
        private var rippleProgress = 1f
        private var colorBlend = 0f

        private var morphAnim: ValueAnimator? = null
        private var rippleAnim: ValueAnimator? = null

        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val radarRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiKit.dpF(context, 1.55f)
        }
        private val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiKit.dpF(context, 2.3f)
        }
        private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiKit.dpF(context, 2.6f)
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
            setShadowLayer(UiKit.dpF(context, 2.5f), 0f, UiKit.dpF(context, 1.2f), 0x5500266B)
        }

        init {
            setWillNotDraw(false)
            isClickable = true
            isFocusable = true
            AppleMotion.attachTactilePress(this, pressedScale = 0.96f)
        }

        fun triggerPulseRipple() {
            rippleAnim?.cancel()
            if (AppleMotion.isReducedMotion(context)) {
                rippleProgress = 1f
                invalidate()
                return
            }
            rippleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 340L
                interpolator = AppleMotion.appleCurve()
                addUpdateListener {
                    rippleProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun setActiveState(active: Boolean, running: Boolean, animate: Boolean) {
            val changed = (isActive != active) || (isRunning != running)
            isActive = active
            isRunning = running
            val targetMorph = if (active) 1f else 0f

            if (!animate || AppleMotion.isReducedMotion(context)) {
                morphAnim?.cancel()
                morphProgress = targetMorph
                colorBlend = targetMorph
                invalidate()
                return
            }
            if (changed || morphProgress != targetMorph) {
                morphAnim?.cancel()
                val startM = morphProgress
                val startC = colorBlend
                morphAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = AppleMotion.DURATION_TAB_MS
                    interpolator = AppleMotion.appleCurve()
                    addUpdateListener {
                        val f = it.animatedValue as Float
                        morphProgress = startM + (targetMorph - startM) * f
                        colorBlend = startC + (targetMorph - startC) * f
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() {
            morphAnim?.cancel()
            rippleAnim?.cancel()
            animate().cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = minOf(width, height) * 0.49f
            val orbR = minOf(width, height) * 0.305f

            val baseTop = 0xFF4CC3FF.toInt()
            val baseBot = 0xFF0062FF.toInt()
            val actTop = if (isRunning) 0xFFFF6B6B.toInt() else 0xFF38BDF8.toInt()
            val actBot = if (isRunning) 0xFFE11D48.toInt() else 0xFF0052E0.toInt()
            val cTop = UiKit.blendColor(baseTop, actTop, colorBlend)
            val cBot = UiKit.blendColor(baseBot, actBot, colorBlend)

            // 1. Soft 3 concentric Apple radar rings around the orb
            val ringBaseRgb = if (isRunning) 0xFFEF4444.toInt() else 0xFF60A5FA.toInt()
            val ringRadii = floatArrayOf(orbR * 1.18f, orbR * 1.38f, orbR * 1.56f)
            val ringAlphas = intArrayOf(65, 42, 22)
            for (i in ringRadii.indices) {
                radarRingPaint.color = (ringBaseRgb and 0x00FFFFFF) or (ringAlphas[i] shl 24)
                canvas.drawCircle(cx, cy, ringRadii[i], radarRingPaint)
            }

            // 2. Soft diffused blue drop bloom halo
            val haloColor = if (isRunning) 0x48FF3B30 else 0x52007AFF
            haloPaint.shader = RadialGradient(
                cx, cy + orbR * 0.14f, orbR * 1.45f,
                intArrayOf(haloColor, 0x00007AFF),
                floatArrayOf(0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy + orbR * 0.14f, orbR * 1.45f, haloPaint)

            // 3. Click ripple wave
            if (rippleProgress < 1f) {
                val r = orbR + (maxR - orbR) * rippleProgress
                val a = ((1f - rippleProgress) * 190).toInt().coerceIn(0, 255)
                pulseRingPaint.color = (cTop and 0x00FFFFFF) or (a shl 24)
                canvas.drawCircle(cx, cy, r, pulseRingPaint)
            }

            // 4. Luminous 3D liquid-glass sphere fill
            spherePaint.shader = RadialGradient(
                cx - orbR * 0.24f, cy - orbR * 0.30f, orbR * 1.42f,
                intArrayOf(0xFF8BE2FF.toInt().let { UiKit.blendColor(it, cTop, 0.35f) }, cTop, cBot),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, orbR, spherePaint)

            // 5. Specular upper glass reflection crescent
            specularPaint.shader = RadialGradient(
                cx, cy - orbR * 0.62f, orbR * 0.72f,
                intArrayOf(0x88FFFFFF.toInt(), 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy - orbR * 0.12f, orbR * 0.86f, specularPaint)

            // 6. Crisp frosted glass rim border
            glassRimPaint.color = 0xE2FFFFFF.toInt()
            canvas.drawCircle(cx, cy, orbR - glassRimPaint.strokeWidth / 2f, glassRimPaint)

            // 7. Smooth video-player ▶ <-> || morph symbol centered cleanly
            val iconHalf = orbR * 0.34f
            UiKit.drawPlayPauseMorph(canvas, cx + (1f - morphProgress) * orbR * 0.04f, cy, iconHalf, morphProgress, iconPaint)
        }
    }

    enum class PlanCardTapAction {
        SWITCH_ACTIVE,
        OPEN_EDITOR
    }

    companion object {
        private const val STATE_ACTIVE_TAB = "state_active_tab"

        fun resolvePlanCardTap(isCurrentlyActive: Boolean): PlanCardTapAction =
            if (isCurrentlyActive) PlanCardTapAction.OPEN_EDITOR else PlanCardTapAction.SWITCH_ACTIVE
    }
}
