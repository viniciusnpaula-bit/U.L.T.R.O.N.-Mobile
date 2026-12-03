package com.viniciusnpaula.ultron_smart_island

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.viniciusnpaula.ultron_smart_island.bridge.SignatureVerifier
import com.viniciusnpaula.ultron_smart_island.data.NotificationHistoryDb
import com.viniciusnpaula.ultron_smart_island.model.AppearanceConfig
import com.viniciusnpaula.ultron_smart_island.model.CompanionSide
import com.viniciusnpaula.ultron_smart_island.model.CutoutPosition
import com.viniciusnpaula.ultron_smart_island.model.DisplayCutoutDetector
import com.viniciusnpaula.ultron_smart_island.model.GestureActionEngine
import com.viniciusnpaula.ultron_smart_island.model.GestureDirection
import com.viniciusnpaula.ultron_smart_island.model.GesturesConfig
import com.viniciusnpaula.ultron_smart_island.model.IslandStyle
import com.viniciusnpaula.ultron_smart_island.model.IslandThemePreset
import com.viniciusnpaula.ultron_smart_island.model.IslandTimerEngine
import com.viniciusnpaula.ultron_smart_island.model.LandscapeMode
import com.viniciusnpaula.ultron_smart_island.model.LayoutConfig
import com.viniciusnpaula.ultron_smart_island.model.LockscreenPrivacy
import com.viniciusnpaula.ultron_smart_island.model.OemPreset
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfigStore
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.model.SpringProfile
import com.viniciusnpaula.ultron_smart_island.model.ToolsConfig
import com.viniciusnpaula.ultron_smart_island.permissions.PermissionStatusChecker
import com.viniciusnpaula.ultron_smart_island.service.SmartIslandAccessibilityService
import com.viniciusnpaula.ultron_smart_island.service.SmartIslandOverlayController
import com.viniciusnpaula.ultron_smart_island.service.SmartIslandOverlayService
import com.viniciusnpaula.ultron_smart_island.shizuku.ShizukuPermissionHelper
import com.viniciusnpaula.ultron_smart_island.shizuku.ShizukuStatus
import com.viniciusnpaula.ultron_smart_island.ui.CollectionGridHelper
import com.viniciusnpaula.ultron_smart_island.ui.InstalledAppsPickerDialog
import com.viniciusnpaula.ultron_smart_island.ui.IslandDesignTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_TAB = "open_tab"
        const val EXTRA_OPEN_COLLECTION_PICKER = "open_collection_picker"
    }

    private enum class ControlTab { PERMISSIONS, LAYOUT, APPEARANCE, TOOLS }

    private lateinit var shizukuHelper: ShizukuPermissionHelper
    private var currentConfig: SmartIslandConfig = SmartIslandConfig()
    private var activeTab: ControlTab = ControlTab.PERMISSIONS
    private var syncingUi = false

    // Header
    private lateinit var islandStatusBadge: TextView
    private lateinit var coreLinkStatusText: TextView

    // Tab buttons & containers
    private lateinit var tabPermissionsBtn: MaterialButton
    private lateinit var tabLayoutBtn: MaterialButton
    private lateinit var tabAppearanceBtn: MaterialButton
    private lateinit var tabToolsBtn: MaterialButton
    private lateinit var tabPermissionsContainer: LinearLayout
    private lateinit var tabLayoutContainer: LinearLayout
    private lateinit var tabAppearanceContainer: LinearLayout
    private lateinit var tabToolsContainer: LinearLayout

    // Tab 1: Permissions
    private lateinit var shizukuStatusBadge: TextView
    private lateinit var shizukuDescriptionText: TextView
    private lateinit var shizukuActionBtn: MaterialButton
    private lateinit var shizukuOpenAppBtn: MaterialButton
    private lateinit var shizukuReportText: TextView
    private lateinit var restrictedHintCard: MaterialCardView
    private lateinit var accessibilityRow: PermissionRowViews
    private lateinit var notificationRow: PermissionRowViews
    private lateinit var batteryRow: PermissionRowViews
    private lateinit var overlayRow: PermissionRowViews
    private lateinit var queryPackagesRow: PermissionRowViews

    // Tab 2: Layout & OEM
    private lateinit var stylePillBtn: MaterialButton
    private lateinit var styleNotchBtn: MaterialButton
    private val cutoutButtons = LinkedHashMap<CutoutPosition, MaterialButton>()
    private lateinit var widthControl: SliderControlViews
    private lateinit var heightControl: SliderControlViews
    private lateinit var radiusControl: SliderControlViews
    private lateinit var offsetXControl: SliderControlViews
    private lateinit var offsetYControl: SliderControlViews
    private lateinit var offsetYHintView: TextView
    private val oemButtons = LinkedHashMap<OemPreset, MaterialButton>()
    private lateinit var oemTipText: TextView
    private val companionSideButtons = LinkedHashMap<CompanionSide, MaterialButton>()
    private val portraitSpringButtons = LinkedHashMap<SpringProfile, MaterialButton>()
    private val landscapeSpringButtons = LinkedHashMap<SpringProfile, MaterialButton>()

    // Tab 3: Appearance
    private lateinit var opacityControl: SliderControlViews
    private lateinit var shadowControl: SliderControlViews
    private lateinit var bgAmoledBtn: MaterialButton
    private lateinit var bgGraphiteBtn: MaterialButton
    private lateinit var bgNavyBtn: MaterialButton
    private lateinit var bgSyncThemeBtn: MaterialButton
    private val themePresetButtons = LinkedHashMap<IslandThemePreset, MaterialButton>()
    private lateinit var glowBorderSwitch: MaterialSwitch
    private lateinit var obsidianSurfaceSwitch: MaterialSwitch
    private lateinit var ledMatrixStandbySwitch: MaterialSwitch
    private lateinit var chargingEdgeSurgeSwitch: MaterialSwitch
    private val landscapeButtons = LinkedHashMap<LandscapeMode, MaterialButton>()
    private lateinit var autoShowSwitch: MaterialSwitch
    private val autoShowDurationButtons = LinkedHashMap<Long, MaterialButton>()
    private lateinit var hideWhenIdleSwitch: MaterialSwitch
    private val idleTimeoutButtons = LinkedHashMap<Int, MaterialButton>()
    private lateinit var showOnLockscreenSwitch: MaterialSwitch
    private val lockscreenPrivacyButtons = LinkedHashMap<LockscreenPrivacy, MaterialButton>()
    private lateinit var autoHideSummaryText: TextView

    // Tab 4: Tools, Voice, History, Colors & Gestures
    private lateinit var launcherSummaryText: TextView
    private lateinit var collectionGridContainer: LinearLayout
    private lateinit var suppressHeadsUpSwitch: MaterialSwitch
    private lateinit var micMutedSwitch: MaterialSwitch
    private lateinit var liveDragPreviewSwitch: MaterialSwitch
    private lateinit var splitModeSwitch: MaterialSwitch
    private lateinit var slideBlockedSwitch: MaterialSwitch
    private lateinit var quickPanelSwitch: MaterialSwitch
    private lateinit var lyricsEnabledSwitch: MaterialSwitch
    private lateinit var clipboardShelfSwitch: MaterialSwitch
    private val chargingColorButtons = LinkedHashMap<String, MaterialButton>()
    private val bluetoothColorButtons = LinkedHashMap<String, MaterialButton>()
    private val gestureValueTexts = LinkedHashMap<GestureDirection, TextView>()
    private lateinit var historyEnabledSwitch: MaterialSwitch
    private val historyRetentionButtons = LinkedHashMap<Int, MaterialButton>()
    private lateinit var blockedNotifSummaryText: TextView
    private lateinit var historySearchInput: EditText
    private lateinit var historySummaryText: TextView
    private lateinit var historyListContainer: LinearLayout

    private data class PermissionRowViews(
        val badge: TextView,
        val actionBtn: MaterialButton?,
    )

    private data class SliderControlViews(
        val valueText: TextView,
        val seekBar: SeekBar,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        currentConfig = SmartIslandConfigStore.load(this)
        shizukuHelper = ShizukuPermissionHelper(this) {
            refreshAllStatuses()
        }
        shizukuHelper.register()

        setContentView(buildContentView())
        syncLayoutAndAppearanceControls()
        val initialTab = if (intent?.getStringExtra(EXTRA_OPEN_TAB) == "tools") {
            ControlTab.TOOLS
        } else {
            ControlTab.PERMISSIONS
        }
        selectTab(initialTab)
        refreshAllStatuses()
        if (intent?.getBooleanExtra(EXTRA_OPEN_COLLECTION_PICKER, false) == true) {
            intent.removeExtra(EXTRA_OPEN_COLLECTION_PICKER)
            selectTab(ControlTab.TOOLS)
            openCollectionPickerDialog()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra(EXTRA_OPEN_TAB) == "tools") {
            selectTab(ControlTab.TOOLS)
            reloadNotificationHistory()
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_COLLECTION_PICKER, false)) {
            intent.removeExtra(EXTRA_OPEN_COLLECTION_PICKER)
            selectTab(ControlTab.TOOLS)
            openCollectionPickerDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAllStatuses()
        if (activeTab == ControlTab.TOOLS) {
            reloadNotificationHistory()
        }
    }

    override fun onDestroy() {
        shizukuHelper.unregister()
        super.onDestroy()
    }

    private fun buildContentView(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.ultron_bg))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }

        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            root.setPadding(
                dp(16) + bars.left,
                dp(16) + bars.top,
                dp(16) + bars.right,
                dp(28) + bars.bottom,
            )
            insets
        }

        root.addView(buildHeaderCard())
        root.addView(spacer(12))
        root.addView(buildTabSelectorBar())
        root.addView(spacer(14))

        tabPermissionsContainer = buildPermissionsTab()
        tabLayoutContainer = buildLayoutAndOemTab()
        tabAppearanceContainer = buildAppearanceTab()
        tabToolsContainer = buildToolsTab()

        root.addView(tabPermissionsContainer)
        root.addView(tabLayoutContainer)
        root.addView(tabAppearanceContainer)
        root.addView(tabToolsContainer)

        scroll.addView(root)
        return scroll
    }

    private fun buildHeaderCard(): MaterialCardView {
        return surfaceCard().apply {
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleCol.addView(TextView(context).apply {
                text = "ULTRON Dynamic islands"
                setTextColor(getColor(R.color.ultron_text_primary))
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
            })
            titleCol.addView(TextView(context).apply {
                text = "Versão ${BuildConfig.VERSION_NAME}"
                setTextColor(getColor(R.color.ultron_text_secondary))
                textSize = 12f
                fontFeatureSettings = "tnum"
            })

            islandStatusBadge = statusPill("Verificando", getColor(R.color.ultron_warning))
            topRow.addView(titleCol)
            topRow.addView(islandStatusBadge)
            col.addView(topRow)

            coreLinkStatusText = TextView(context).apply {
                setTextColor(getColor(R.color.ultron_text_secondary))
                textSize = 12.5f
                setPadding(0, dp(10), 0, dp(12))
            }
            col.addView(coreLinkStatusText)

            val btnsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val testBtn = primaryBtn("Testar ilha").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    triggerIslandPreview()
                }
            }

            val openCoreBtn = outlinedBtn("Abrir U.L.T.R.O.N.").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(8)
                }
                setOnClickListener {
                    val launch = packageManager.getLaunchIntentForPackage(
                        SignatureVerifier.CORE_PACKAGE_NAME,
                    )
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launch)
                    } else {
                        Toast.makeText(
                            context,
                            "U.L.T.R.O.N. Core não encontrado neste aparelho.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }

            btnsRow.addView(testBtn)
            btnsRow.addView(openCoreBtn)
            col.addView(btnsRow)

            addView(col)
        }
    }

    private fun buildTabSelectorBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(getColor(R.color.ultron_surface))
                setStroke(dp(1), getColor(R.color.ultron_border))
            }
        }
        fun tabBtn(label: String, onSelect: () -> Unit): MaterialButton {
            return chipButton(label, onSelect).apply {
                textSize = 11.5f
                cornerRadius = dp(9)
                minHeight = dp(40)
                insetTop = 0
                insetBottom = 0
                maxLines = 1
                setPadding(dp(4), dp(4), dp(4), dp(4))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        }
        tabPermissionsBtn = tabBtn("Início") { selectTab(ControlTab.PERMISSIONS) }
        tabLayoutBtn = tabBtn("Layout") { selectTab(ControlTab.LAYOUT) }.apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
        }
        tabAppearanceBtn = tabBtn("Visual") { selectTab(ControlTab.APPEARANCE) }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(4)
        }
        tabToolsBtn = tabBtn("Ajustes") {
            selectTab(ControlTab.TOOLS)
            reloadNotificationHistory()
        }

        bar.addView(tabPermissionsBtn)
        bar.addView(tabLayoutBtn)
        bar.addView(tabAppearanceBtn)
        bar.addView(tabToolsBtn)
        return bar
    }

    private fun selectTab(tab: ControlTab) {
        activeTab = tab
        tabPermissionsContainer.visibility =
            if (tab == ControlTab.PERMISSIONS) View.VISIBLE else View.GONE
        tabLayoutContainer.visibility =
            if (tab == ControlTab.LAYOUT) View.VISIBLE else View.GONE
        tabAppearanceContainer.visibility =
            if (tab == ControlTab.APPEARANCE) View.VISIBLE else View.GONE
        tabToolsContainer.visibility =
            if (tab == ControlTab.TOOLS) View.VISIBLE else View.GONE

        styleSegmentedTab(tabPermissionsBtn, tab == ControlTab.PERMISSIONS)
        styleSegmentedTab(tabLayoutBtn, tab == ControlTab.LAYOUT)
        styleSegmentedTab(tabAppearanceBtn, tab == ControlTab.APPEARANCE)
        styleSegmentedTab(tabToolsBtn, tab == ControlTab.TOOLS)
        if (tab == ControlTab.TOOLS) {
            reloadNotificationHistory()
        }
    }

    private fun buildPermissionsTab(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL

            addView(sectionLabel("Configuração rápida via Shizuku"))
            addView(buildShizukuCard())
            addView(spacer(14))

            restrictedHintCard = buildRestrictedSettingsHintCard()
            addView(restrictedHintCard)

            addView(sectionLabel("Permissões do sistema"))

            val listCard = surfaceCard().apply {
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }

                val (a11yItem, a11yViews) = buildGroupedPermissionRow(
                    title = "Serviço de Acessibilidade",
                    description = "Exibe a ilha sobre a barra de status e na tela de bloqueio.",
                    buttonLabel = "Abrir ajuste",
                ) {
                    safeStartActivity(PermissionStatusChecker.buildAccessibilitySettingsIntent())
                }
                accessibilityRow = a11yViews
                col.addView(a11yItem)
                col.addView(dividerLine())

                val (notifItem, notifViews) = buildGroupedPermissionRow(
                    title = "Acesso a notificações",
                    description = "Lê notificações, controles de mídia e ações de resposta rápida.",
                    buttonLabel = "Abrir ajuste",
                ) {
                    safeStartActivity(PermissionStatusChecker.buildNotificationListenerSettingsIntent())
                }
                notificationRow = notifViews
                col.addView(notifItem)
                col.addView(dividerLine())

                val (battItem, battViews) = buildGroupedPermissionRow(
                    title = "Ignorar otimização de bateria",
                    description = "Impede que o sistema encerre a pílula em segundo plano.",
                    buttonLabel = "Abrir ajuste",
                ) {
                    safeStartActivity(PermissionStatusChecker.buildBatteryOptimizationIntent(this@MainActivity))
                }
                batteryRow = battViews
                col.addView(battItem)
                col.addView(dividerLine())

                val (overlayItem, overlayViews) = buildGroupedPermissionRow(
                    title = "Sobrepor a outros apps",
                    description = "Alternativa caso o serviço de Acessibilidade não esteja ativo.",
                    buttonLabel = "Abrir ajuste",
                ) {
                    safeStartActivity(PermissionStatusChecker.buildOverlayPermissionIntent(this@MainActivity))
                }
                overlayRow = overlayViews
                col.addView(overlayItem)
                col.addView(dividerLine())

                val (pkgItem, pkgViews) = buildGroupedPermissionRow(
                    title = "Consultar apps instalados",
                    description = "Necessária para exibir ícones, verificar pareamento e montar atalhos.",
                    buttonLabel = null,
                    onAction = null,
                )
                queryPackagesRow = pkgViews
                col.addView(pkgItem)

                addView(col)
            }
            addView(listCard)
        }
    }

    private fun buildLayoutAndOemTab(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL

            addView(sectionLabel("Formato e recorte da câmera"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Estilo da ilha"))
                    col.addView(cardSub("Escolha entre cápsula flutuante ou acoplada ao topo."))

                    val styleRow = horizontalRow(topMarginDp = 8)
                    stylePillBtn = chipButton("Pílula flutuante") {
                        updateLayoutConfig {
                            it.copy(
                                style = IslandStyle.PILL,
                                offsetY = if (it.offsetY == 0) 8 else it.offsetY,
                            )
                        }
                    }.apply {
                        layoutParams = weightParams()
                    }
                    styleNotchBtn = chipButton("Acoplada ao topo") {
                        updateLayoutConfig {
                            it.copy(style = IslandStyle.NOTCH, offsetY = 0)
                        }
                    }.apply {
                        layoutParams = weightParams(startMarginDp = 8)
                    }
                    styleRow.addView(stylePillBtn)
                    styleRow.addView(styleNotchBtn)
                    col.addView(styleRow)

                    col.addView(spacer(14))
                    col.addView(cardTitle("Posição da câmera frontal"))

                    val row1 = horizontalRow(topMarginDp = 8)
                    val btnCenter = chipButton("Central") { applyCutout(CutoutPosition.CENTER) }
                        .apply { layoutParams = weightParams() }
                    val btnWide = chipButton("Ampla") { applyCutout(CutoutPosition.WIDE) }
                        .apply { layoutParams = weightParams(startMarginDp = 8) }
                    row1.addView(btnCenter)
                    row1.addView(btnWide)

                    val row2 = horizontalRow(topMarginDp = 6)
                    val btnLeft = chipButton("Esquerda") { applyCutout(CutoutPosition.LEFT) }
                        .apply { layoutParams = weightParams() }
                    val btnRight = chipButton("Direita") { applyCutout(CutoutPosition.RIGHT) }
                        .apply { layoutParams = weightParams(startMarginDp = 8) }
                    row2.addView(btnLeft)
                    row2.addView(btnRight)

                    cutoutButtons[CutoutPosition.CENTER] = btnCenter
                    cutoutButtons[CutoutPosition.WIDE] = btnWide
                    cutoutButtons[CutoutPosition.LEFT] = btnLeft
                    cutoutButtons[CutoutPosition.RIGHT] = btnRight

                    col.addView(row1)
                    col.addView(row2)
                    col.addView(spacer(10))

                    col.addView(
                        outlinedBtn("Detectar recorte da tela").apply {
                            setOnClickListener {
                                val detected = DisplayCutoutDetector.detectFromActivity(
                                    this@MainActivity,
                                    currentConfig.layout,
                                )
                                if (detected != null) {
                                    updateConfig { cfg -> cfg.copy(layout = detected) }
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Recorte detectado: ${detected.cutoutPosition.name} (${detected.widthDp}x${detected.heightDp}dp).",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Recorte não informado pelo sistema. Use o ajuste manual abaixo.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Dimensões e posição"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    val (wRow, wCtrl) = buildSliderRow(
                        label = "Largura base",
                        min = 100,
                        max = 280,
                        withStepButtons = false,
                        unit = "dp",
                    ) { v ->
                        updateLayoutConfig { it.copy(widthDp = v, oemPreset = OemPreset.CUSTOM.id) }
                    }
                    widthControl = wCtrl
                    col.addView(wRow)
                    col.addView(spacer(10))

                    val (hRow, hCtrl) = buildSliderRow(
                        label = "Altura base",
                        min = 26,
                        max = 64,
                        withStepButtons = false,
                        unit = "dp",
                    ) { v ->
                        updateLayoutConfig { it.copy(heightDp = v, oemPreset = OemPreset.CUSTOM.id) }
                    }
                    heightControl = hCtrl
                    col.addView(hRow)
                    col.addView(spacer(10))

                    val (rRow, rCtrl) = buildSliderRow(
                        label = "Arredondamento das bordas",
                        min = 0,
                        max = 36,
                        withStepButtons = false,
                        unit = "dp",
                    ) { v ->
                        updateLayoutConfig {
                            it.copy(cornerRadiusDp = v, oemPreset = OemPreset.CUSTOM.id)
                        }
                    }
                    radiusControl = rCtrl
                    col.addView(rRow)
                    col.addView(spacer(10))

                    val (xRow, xCtrl) = buildSliderRow(
                        label = "Deslocamento horizontal (X)",
                        min = -140,
                        max = 140,
                        withStepButtons = true,
                        unit = "dp",
                    ) { v ->
                        updateLayoutConfig { it.copy(offsetX = v, oemPreset = OemPreset.CUSTOM.id) }
                    }
                    offsetXControl = xCtrl
                    col.addView(xRow)
                    col.addView(spacer(10))

                    val (yRow, yCtrl) = buildSliderRow(
                        label = "Deslocamento vertical (Y)",
                        min = 0,
                        max = 80,
                        withStepButtons = true,
                        unit = "dp",
                    ) { v ->
                        updateLayoutConfig { it.copy(offsetY = v, oemPreset = OemPreset.CUSTOM.id) }
                    }
                    offsetYControl = yCtrl
                    col.addView(yRow)

                    offsetYHintView = TextView(context).apply {
                        setTextColor(getColor(R.color.ultron_warning))
                        textSize = 11.5f
                        visibility = View.GONE
                        setPadding(0, dp(4), 0, 0)
                    }
                    col.addView(offsetYHintView)
                    col.addView(spacer(10))

                    col.addView(
                        outlinedBtn("Restaurar padrão do aparelho").apply {
                            setOnClickListener {
                                val detectedPreset =
                                    OemPreset.detectFromManufacturer(Build.MANUFACTURER)
                                updateLayoutConfig {
                                    OemPreset.applyPreset(LayoutConfig(), detectedPreset)
                                }
                            }
                        },
                    )
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Perfil do fabricante"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Fabricante detectado: ${Build.MANUFACTURER.uppercase()}"))
                    col.addView(spacer(8))

                    val pRow1 = horizontalRow(topMarginDp = 0)
                    val btnSam = chipButton("Samsung One UI") { applyOem(OemPreset.SAMSUNG_ONE_UI) }
                        .apply { layoutParams = weightParams() }
                    val btnXia = chipButton("Xiaomi HyperOS") { applyOem(OemPreset.XIAOMI_HYPEROS) }
                        .apply { layoutParams = weightParams(startMarginDp = 8) }
                    pRow1.addView(btnSam)
                    pRow1.addView(btnXia)

                    val pRow2 = horizontalRow(topMarginDp = 6)
                    val btnMot = chipButton("Motorola / Pixel") {
                        applyOem(OemPreset.MOTOROLA_PIXEL_AOSP)
                    }.apply { layoutParams = weightParams() }
                    val btnCus = chipButton("Personalizado") { applyOem(OemPreset.CUSTOM) }
                        .apply { layoutParams = weightParams(startMarginDp = 8) }
                    pRow2.addView(btnMot)
                    pRow2.addView(btnCus)

                    oemButtons[OemPreset.SAMSUNG_ONE_UI] = btnSam
                    oemButtons[OemPreset.XIAOMI_HYPEROS] = btnXia
                    oemButtons[OemPreset.MOTOROLA_PIXEL_AOSP] = btnMot
                    oemButtons[OemPreset.CUSTOM] = btnCus

                    col.addView(pRow1)
                    col.addView(pRow2)
                    oemTipText = TextView(context).apply {
                        setTextColor(getColor(R.color.ultron_text_secondary))
                        textSize = 12f
                        setPadding(0, dp(10), 0, 0)
                    }
                    col.addView(oemTipText)
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Bolha secundária e física de mola"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Lado da bolha secundária (Modo Split)"))
                    val sideRow = horizontalRow(topMarginDp = 8)
                    val leftBtn = chipButton("Esquerda") {
                        updateLayoutConfig { it.copy(companionBubbleSide = CompanionSide.LEFT) }
                    }.apply { layoutParams = weightParams() }
                    val rightBtn = chipButton("Direita") {
                        updateLayoutConfig { it.copy(companionBubbleSide = CompanionSide.RIGHT) }
                    }.apply { layoutParams = weightParams(startMarginDp = 8) }
                    companionSideButtons[CompanionSide.LEFT] = leftBtn
                    companionSideButtons[CompanionSide.RIGHT] = rightBtn
                    sideRow.addView(leftBtn)
                    sideRow.addView(rightBtn)
                    col.addView(sideRow)
                    col.addView(spacer(14))

                    col.addView(cardTitle("Resposta elástica em Retrato"))
                    val pSpringRow = horizontalRow(topMarginDp = 8)
                    SpringProfile.entries.forEachIndexed { idx, profile ->
                        val b = chipButton(profile.label) {
                            updateConfig { cfg ->
                                cfg.copy(
                                    animation = cfg.animation.copy(
                                        springProfilePortrait = profile,
                                        springStiffness = profile.stiffness,
                                        springDampingRatio = profile.dampingRatio,
                                    ),
                                )
                            }
                        }.apply { layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6) }
                        portraitSpringButtons[profile] = b
                        pSpringRow.addView(b)
                    }
                    col.addView(pSpringRow)
                    col.addView(spacer(12))

                    col.addView(cardTitle("Resposta elástica em Paisagem"))
                    val lSpringRow = horizontalRow(topMarginDp = 8)
                    SpringProfile.entries.forEachIndexed { idx, profile ->
                        val b = chipButton(profile.label) {
                            updateConfig { cfg ->
                                cfg.copy(animation = cfg.animation.copy(springProfileLandscape = profile))
                            }
                        }.apply { layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6) }
                        landscapeSpringButtons[profile] = b
                        lSpringRow.addView(b)
                    }
                    col.addView(lSpringRow)
                    addView(col)
                },
            )
        }
    }

    private fun buildAppearanceTab(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL

            addView(sectionLabel("Superfície e cores"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()

                    val (opRow, opCtrl) = buildSliderRow(
                        label = "Opacidade do fundo",
                        min = 50,
                        max = 100,
                        withStepButtons = false,
                        unit = "%",
                    ) { v ->
                        updateAppearanceConfig { it.copy(opacity = v / 100f) }
                    }
                    opacityControl = opCtrl
                    col.addView(opRow)
                    col.addView(spacer(10))

                    val (shRow, shCtrl) = buildSliderRow(
                        label = "Elevação da sombra",
                        min = 0,
                        max = 24,
                        withStepButtons = false,
                        unit = "dp",
                    ) { v ->
                        updateAppearanceConfig { it.copy(shadowElevationDp = v) }
                    }
                    shadowControl = shCtrl
                    col.addView(shRow)
                    col.addView(spacer(12))

                    col.addView(cardTitle("Cor de fundo"))
                    val colorRow1 = horizontalRow(topMarginDp = 8)
                    bgAmoledBtn = chipButton("Preto AMOLED") {
                        updateAppearanceConfig {
                            it.copy(
                                backgroundColor = "#000000",
                                syncBackgroundWithUltronTheme = false,
                            )
                        }
                    }.apply { layoutParams = weightParams() }
                    bgGraphiteBtn = chipButton("Grafite escuro") {
                        updateAppearanceConfig {
                            it.copy(
                                backgroundColor = "#141418",
                                syncBackgroundWithUltronTheme = false,
                            )
                        }
                    }.apply { layoutParams = weightParams(startMarginDp = 8) }
                    colorRow1.addView(bgAmoledBtn)
                    colorRow1.addView(bgGraphiteBtn)

                    val colorRow2 = horizontalRow(topMarginDp = 6)
                    bgNavyBtn = chipButton("Azul noturno") {
                        updateAppearanceConfig {
                            it.copy(
                                backgroundColor = "#0A101E",
                                syncBackgroundWithUltronTheme = false,
                            )
                        }
                    }.apply { layoutParams = weightParams() }
                    bgSyncThemeBtn = chipButton("Seguir tema U.L.T.R.O.N.") {
                        updateAppearanceConfig {
                            it.copy(syncBackgroundWithUltronTheme = true)
                        }
                    }.apply { layoutParams = weightParams(startMarginDp = 8) }
                    colorRow2.addView(bgNavyBtn)
                    colorRow2.addView(bgSyncThemeBtn)
                    col.addView(colorRow1)
                    col.addView(colorRow2)
                    col.addView(spacer(12))

                    col.addView(cardTitle("Paleta visual Crest / Sistema"))
                    val presetRow1 = horizontalRow(topMarginDp = 8)
                    listOf(
                        IslandThemePreset.OBSIDIAN,
                        IslandThemePreset.DUSK,
                        IslandThemePreset.DRACULA,
                    ).forEachIndexed { idx, preset ->
                        val b = chipButton(preset.label) {
                            updateAppearanceConfig {
                                it.copy(
                                    themePreset = preset,
                                    syncBackgroundWithUltronTheme = false,
                                )
                            }
                        }.apply { layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6) }
                        themePresetButtons[preset] = b
                        presetRow1.addView(b)
                    }
                    val presetRow2 = horizontalRow(topMarginDp = 6)
                    listOf(
                        IslandThemePreset.EVERFOREST,
                        IslandThemePreset.SYSTEM_ACCENT,
                    ).forEachIndexed { idx, preset ->
                        val b = chipButton(preset.label) {
                            updateAppearanceConfig {
                                it.copy(
                                    themePreset = preset,
                                    syncBackgroundWithUltronTheme = false,
                                )
                            }
                        }.apply { layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6) }
                        themePresetButtons[preset] = b
                        presetRow2.addView(b)
                    }
                    col.addView(presetRow1)
                    col.addView(presetRow2)
                    col.addView(spacer(12))

                    glowBorderSwitch = buildSwitchRow(
                        col = col,
                        title = "Borda com cor de destaque",
                        subtitle = "Usa uma linha fina na cor da atividade ou da persona ativa.",
                    ) { checked ->
                        updateAppearanceConfig {
                            it.copy(glowBorderEnabled = checked, ambientGlowEnabled = checked)
                        }
                    }
                    col.addView(spacer(10))

                    obsidianSurfaceSwitch = buildSwitchRow(
                        col = col,
                        title = "Superfície Obsidian e camuflagem OLED",
                        subtitle = "Funde a lente da câmera ao fundo preto absoluto com brilho interno suave.",
                    ) { checked ->
                        updateAppearanceConfig { it.copy(obsidianSurfaceEnabled = checked) }
                    }
                    col.addView(spacer(10))

                    ledMatrixStandbySwitch = buildSwitchRow(
                        col = col,
                        title = "Indicador em matriz LED na pílula",
                        subtitle = "Mostra carga e status de energia em pontos pixelados na barra compacta.",
                    ) { checked ->
                        updateAppearanceConfig { it.copy(ledMatrixStandbyEnabled = checked) }
                    }
                    col.addView(spacer(10))

                    chargingEdgeSurgeSwitch = buildSwitchRow(
                        col = col,
                        title = "Pulso luminoso ao conectar USB-C",
                        subtitle = "Exibe uma onda rápida na base da tela quando o carregador é plugado.",
                    ) { checked ->
                        updateAppearanceConfig { it.copy(chargingEdgeSurgeEnabled = checked) }
                    }

                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Tela horizontal e exibição"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Comportamento em modo paisagem"))
                    col.addView(cardSub("Define como a ilha aparece durante vídeos ou jogos em tela cheia."))

                    val lsRow = horizontalRow(topMarginDp = 8)
                    val lsHide = chipButton("Ocultar") {
                        updateAppearanceConfig { it.copy(landscapeMode = LandscapeMode.AUTO_HIDE) }
                    }.apply { layoutParams = weightParams() }
                    val lsKeep = chipButton("Manter") {
                        updateAppearanceConfig { it.copy(landscapeMode = LandscapeMode.KEEP_VISIBLE) }
                    }.apply { layoutParams = weightParams(startMarginDp = 6, endMarginDp = 6) }
                    val lsMicro = chipButton("Micro-bolha") {
                        updateAppearanceConfig { it.copy(landscapeMode = LandscapeMode.MICRO_BUBBLE) }
                    }.apply { layoutParams = weightParams() }

                    landscapeButtons[LandscapeMode.AUTO_HIDE] = lsHide
                    landscapeButtons[LandscapeMode.KEEP_VISIBLE] = lsKeep
                    landscapeButtons[LandscapeMode.MICRO_BUBBLE] = lsMicro
                    lsRow.addView(lsHide)
                    lsRow.addView(lsKeep)
                    lsRow.addView(lsMicro)
                    col.addView(lsRow)
                    col.addView(spacer(14))

                    autoShowSwitch = buildSwitchRow(
                        col = col,
                        title = "Expandir ao receber notificação",
                        subtitle = "Mostra a prévia automaticamente por alguns segundos e depois recolhe.",
                    ) { checked ->
                        updateAppearanceConfig { it.copy(autoShowOnNotification = checked) }
                    }

                    val durRow = horizontalRow(topMarginDp = 6)
                    listOf(2500L to "2.5s", 4500L to "4.5s", 7000L to "7s", 10000L to "10s")
                        .forEachIndexed { idx, (ms, label) ->
                            val b = chipButton(label) {
                                updateAppearanceConfig { it.copy(autoShowDurationMs = ms) }
                            }.apply {
                                layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6)
                            }
                            autoShowDurationButtons[ms] = b
                            durRow.addView(b)
                        }
                    col.addView(durRow)
                    col.addView(spacer(14))

                    hideWhenIdleSwitch = buildSwitchRow(
                        col = col,
                        title = "Ocultar quando inativa",
                        subtitle = "Esconde a ilha após o tempo definido sem notificações ou áudio ativo.",
                    ) { checked ->
                        updateConfig { cfg ->
                            cfg.copy(
                                privacyAndVisibility =
                                    cfg.privacyAndVisibility.copy(hideWhenIdle = checked),
                            )
                        }
                    }

                    val idleRow = horizontalRow(topMarginDp = 6)
                    listOf(5 to "5s", 10 to "10s", 30 to "30s", 60 to "1 min")
                        .forEachIndexed { idx, (sec, label) ->
                            val b = chipButton(label) {
                                updateConfig { cfg ->
                                    cfg.copy(
                                        privacyAndVisibility =
                                            cfg.privacyAndVisibility.copy(idleTimeoutSec = sec),
                                    )
                                }
                            }.apply {
                                layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6)
                            }
                            idleTimeoutButtons[sec] = b
                            idleRow.addView(b)
                        }
                    col.addView(idleRow)
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Tela de bloqueio"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    showOnLockscreenSwitch = buildSwitchRow(
                        col = col,
                        title = "Exibir na tela de bloqueio",
                        subtitle = "Mantém a ilha visível com o aparelho bloqueado.",
                    ) { checked ->
                        updateConfig { cfg ->
                            cfg.copy(
                                privacyAndVisibility =
                                    cfg.privacyAndVisibility.copy(showOnLockscreen = checked),
                            )
                        }
                    }
                    col.addView(spacer(8))
                    suppressHeadsUpSwitch = buildSwitchRow(
                        col = col,
                        title = "Suprimir banners nativos (heads-up)",
                        subtitle = "Substitui pop-ups nativos do sistema pela Smart Island via NotificationListener / Shizuku.",
                    ) { checked ->
                        updateConfig { cfg ->
                            cfg.copy(
                                privacyAndVisibility =
                                    cfg.privacyAndVisibility.copy(suppressNativeHeadsUp = checked),
                            )
                        }
                        shizukuHelper.setHeadsUpSuppressed(checked)
                    }

                    val lockRow = horizontalRow(topMarginDp = 8)
                    val lsDis = chipButton("Desativado") {
                        updateLockscreenPrivacy(LockscreenPrivacy.DISABLED)
                    }.apply { layoutParams = weightParams() }
                    val lsIcons = chipButton("Só ícones") {
                        updateLockscreenPrivacy(LockscreenPrivacy.ICONS_ONLY)
                    }.apply { layoutParams = weightParams(startMarginDp = 6, endMarginDp = 6) }
                    val lsFull = chipButton("Conteúdo completo") {
                        updateLockscreenPrivacy(LockscreenPrivacy.FULL_PREVIEW)
                    }.apply { layoutParams = weightParams() }

                    lockscreenPrivacyButtons[LockscreenPrivacy.DISABLED] = lsDis
                    lockscreenPrivacyButtons[LockscreenPrivacy.ICONS_ONLY] = lsIcons
                    lockscreenPrivacyButtons[LockscreenPrivacy.FULL_PREVIEW] = lsFull
                    lockRow.addView(lsDis)
                    lockRow.addView(lsIcons)
                    lockRow.addView(lsFull)
                    col.addView(lockRow)
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Ocultar em aplicativos específicos"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Esconder automaticamente nesses apps"))
                    col.addView(cardSub("Ideal para câmera, reprodutores de vídeo ou jogos. A ilha some e libera todos os toques na área superior."))
                    autoHideSummaryText = TextView(context).apply {
                        setTextColor(getColor(R.color.ultron_text_secondary))
                        textSize = 12f
                        setPadding(0, dp(8), 0, dp(10))
                    }
                    col.addView(autoHideSummaryText)
                    col.addView(
                        outlinedBtn("Escolher apps instalados").apply {
                            setOnClickListener {
                                InstalledAppsPickerDialog.show(
                                    context = this@MainActivity,
                                    title = "Ocultar em aplicativos",
                                    subtitle = "A ilha desaparece e não captura toques enquanto estes apps estiverem abertos.",
                                    initialSelected = currentConfig.privacyAndVisibility.autoHidePackages,
                                    onTestApp = { entry, isSelected ->
                                        Toast.makeText(
                                            this@MainActivity,
                                            if (isSelected) {
                                                "Ao abrir ${entry.label}, a ilha ficará oculta."
                                            } else {
                                                "${entry.label} não está na lista. A ilha continuará visível."
                                            },
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                    onSave = { selectedPkgs ->
                                        updateConfig { cfg ->
                                            cfg.copy(
                                                privacyAndVisibility = cfg.privacyAndVisibility.copy(
                                                    autoHidePackages = selectedPkgs,
                                                ),
                                            )
                                        }
                                    },
                                )
                            }
                        },
                    )
                    addView(col)
                },
            )
        }
    }

    private fun updateLockscreenPrivacy(mode: LockscreenPrivacy) {
        updateConfig { cfg ->
            cfg.copy(
                privacyAndVisibility = cfg.privacyAndVisibility.copy(
                    showOnLockscreen = mode != LockscreenPrivacy.DISABLED,
                    lockscreenPrivacy = mode,
                ),
            )
        }
    }

    private fun buildToolsTab(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL

            addView(sectionLabel("Voz e comportamento"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    micMutedSwitch = buildSwitchRow(
                        col = col,
                        title = "Silenciar microfone",
                        subtitle = "Bloqueia ativação por voz e toque no núcleo pela ilha, sincronizado com o U.L.T.R.O.N.",
                    ) { checked ->
                        updateConfig { cfg ->
                            cfg.copy(audioAndAI = cfg.audioAndAI.copy(micMuted = checked))
                        }
                        try {
                            val intent = Intent(SmartIslandOverlayController.ACTION_ISLAND_SET_MIC_MUTE).apply {
                                setPackage(SignatureVerifier.CORE_PACKAGE_NAME)
                                putExtra("muted", checked)
                            }
                            sendBroadcast(intent)
                        } catch (_: Throwable) {
                        }
                    }
                    col.addView(spacer(10))

                    liveDragPreviewSwitch = buildSwitchRow(
                        col = col,
                        title = "Prévia de gesto ao arrastar",
                        subtitle = "Mostra a direção e a ação que será executada antes de soltar a pílula.",
                    ) { checked ->
                        updateConfig { cfg ->
                            cfg.copy(animation = cfg.animation.copy(liveDragPreview = checked))
                        }
                    }
                    col.addView(spacer(10))

                    splitModeSwitch = buildSwitchRow(
                        col = col,
                        title = "Atividade secundária ao lado",
                        subtitle = "Exibe um indicador discreto quando há mídia e notificação ao mesmo tempo.",
                    ) { checked ->
                        updateConfig { cfg ->
                            cfg.copy(audioAndAI = cfg.audioAndAI.copy(splitModeEnabled = checked))
                        }
                    }
                    col.addView(spacer(10))

                    slideBlockedSwitch = buildSwitchRow(
                        col = col,
                        title = "Travar deslize na pílula",
                        subtitle = "Impede deslizes acidentais mantendo toque curto e toque longo ativos.",
                    ) { checked ->
                        updateGesturesConfig { it.copy(slideBlocked = checked) }
                    }
                    col.addView(spacer(10))

                    quickPanelSwitch = buildSwitchRow(
                        col = col,
                        title = "Painel de Controles na ilha",
                        subtitle = "Exibe atalho para Wi-Fi, Bluetooth, DND, volume, brilho, arquivos e timer.",
                    ) { checked ->
                        updateToolsConfig { it.copy(quickPanelEnabled = checked) }
                    }
                    col.addView(spacer(10))

                    lyricsEnabledSwitch = buildSwitchRow(
                        col = col,
                        title = "Letras sincronizadas (LRCLIB)",
                        subtitle = "Busca letras sincronizadas sem chave de API quando há música ativa.",
                    ) { checked ->
                        updateToolsConfig { it.copy(lyricsEnabled = checked) }
                    }
                    col.addView(spacer(10))

                    clipboardShelfSwitch = buildSwitchRow(
                        col = col,
                        title = "Prateleira de Clipboard (somente memória)",
                        subtitle = "Guarda os últimos textos copiados em RAM; bloqueia bancos, OTPs e tokens.",
                    ) { checked ->
                        updateToolsConfig { it.copy(clipboardShelfEnabled = checked) }
                    }
                    col.addView(spacer(10))

                    col.addView(
                        outlinedBtn("Iniciar Timer Foco (25 min)").apply {
                            setOnClickListener {
                                SmartIslandStateStore.updateTimer(
                                    IslandTimerEngine.createTimer(25, "Foco"),
                                )
                                Toast.makeText(
                                    this@MainActivity,
                                    "Timer Foco 25 min iniciado na ilha.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Coleção de atalhos"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Aplicativos salvos na ilha"))
                    col.addView(cardSub("Toque no '+' para adicionar; pressione e segure um app para reordenar ou remover."))
                    launcherSummaryText = TextView(context).apply {
                        setTextColor(getColor(R.color.ultron_text_secondary))
                        textSize = 12f
                        setPadding(0, dp(8), 0, dp(10))
                    }
                    col.addView(launcherSummaryText)
                    collectionGridContainer = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    col.addView(collectionGridContainer)
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Cores por evento"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Carregamento e bateria cheia"))
                    val chRow = horizontalRow(topMarginDp = 6)
                    listOf("#10B981" to "Esmeralda", "#06B6D4" to "Ciano", "#22C55E" to "Verde")
                        .forEachIndexed { idx, (hex, label) ->
                            val b = chipButton(label) {
                                updateToolsConfig { it.copy(chargingColor = hex) }
                            }.apply { layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6) }
                            chargingColorButtons[hex] = b
                            chRow.addView(b)
                        }
                    col.addView(chRow)
                    col.addView(spacer(10))

                    col.addView(cardTitle("Bluetooth e fones"))
                    val btRow = horizontalRow(topMarginDp = 6)
                    listOf("#38BDF8" to "Azul claro", "#3B82F6" to "Azul royal", "#14B8A6" to "Teal")
                        .forEachIndexed { idx, (hex, label) ->
                            val b = chipButton(label) {
                                updateToolsConfig { it.copy(bluetoothColor = hex) }
                            }.apply { layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6) }
                            bluetoothColorButtons[hex] = b
                            btRow.addView(b)
                        }
                    col.addView(btRow)
                    col.addView(spacer(10))
                    col.addView(
                        cardSub(
                            "A cor principal acompanha automaticamente o perfil ativo do U.L.T.R.O.N.",
                        ),
                    )
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Gestos da pílula"))
            addView(
                surfaceCard().apply {
                    val col = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    val headerBox = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(16), dp(14), dp(16), dp(10))
                    }
                    headerBox.addView(cardTitle("Ações por direção e toque"))
                    headerBox.addView(cardSub("Toque em qualquer linha para alterar a ação correspondente."))
                    col.addView(headerBox)
                    col.addView(dividerLine())

                    val gestureEntries = listOf(
                        GestureDirection.SWIPE_LEFT to "Deslizar para esquerda",
                        GestureDirection.SWIPE_RIGHT to "Deslizar para direita",
                        GestureDirection.SWIPE_UP to "Deslizar para cima",
                        GestureDirection.SWIPE_DOWN to "Deslizar para baixo",
                        GestureDirection.TAP to "Toque curto",
                        GestureDirection.LONG_PRESS to "Manter pressionado",
                    )
                    for ((idx, pair) in gestureEntries.withIndex()) {
                        val (dir, titleText) = pair
                        if (idx > 0) col.addView(dividerLine())
                        val rowView = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(16), dp(12), dp(16), dp(12))
                            setOnClickListener {
                                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                showGestureActionPicker(dir, titleText)
                            }
                        }
                        val labelTv = TextView(context).apply {
                            text = titleText
                            setTextColor(getColor(R.color.ultron_text_primary))
                            textSize = 13.5f
                            layoutParams = LinearLayout.LayoutParams(
                                0,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                1f,
                            ).apply {
                                marginEnd = dp(12)
                            }
                        }
                        val valueTv = TextView(context).apply {
                            setTextColor(getColor(R.color.ultron_text_secondary))
                            textSize = 12.5f
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            gravity = Gravity.END
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            )
                        }
                        gestureValueTexts[dir] = valueTv
                        rowView.addView(labelTv)
                        rowView.addView(valueTv)
                        col.addView(rowView)
                    }
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Privacidade e histórico"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Bloqueio de leitura por aplicativo"))
                    col.addView(cardSub("Notificações dos apps marcados abaixo são ignoradas antes da leitura e não ficam salvas no histórico."))
                    blockedNotifSummaryText = TextView(context).apply {
                        setTextColor(getColor(R.color.ultron_text_secondary))
                        textSize = 12f
                        setPadding(0, dp(6), 0, dp(8))
                    }
                    col.addView(blockedNotifSummaryText)
                    col.addView(
                        outlinedBtn("Escolher apps bloqueados").apply {
                            setOnClickListener {
                                InstalledAppsPickerDialog.show(
                                    context = this@MainActivity,
                                    title = "Bloquear leitura de notificações",
                                    subtitle = "Notificações destes apps serão descartadas antes de aparecer na ilha ou no histórico.",
                                    initialSelected = currentConfig.privacyAndVisibility.blockedNotificationPackages,
                                    onTestApp = { entry, isSelected ->
                                        Toast.makeText(
                                            this@MainActivity,
                                            if (isSelected) {
                                                "Notificações de ${entry.label} serão ignoradas."
                                            } else {
                                                "${entry.label} não está bloqueado. As notificações continuam visíveis."
                                            },
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                    onSave = { selectedPkgs ->
                                        updateConfig { cfg ->
                                            cfg.copy(
                                                privacyAndVisibility = cfg.privacyAndVisibility.copy(
                                                    blockedNotificationPackages = selectedPkgs,
                                                ),
                                                tools = cfg.tools.copy(historyExcludedApps = selectedPkgs),
                                            )
                                        }
                                    },
                                )
                            }
                        },
                    )
                    col.addView(spacer(12))

                    historyEnabledSwitch = buildSwitchRow(
                        col = col,
                        title = "Registrar notificações recebidas",
                        subtitle = "Permite consultar avisos recentes mesmo após dispensar.",
                    ) { checked ->
                        updateToolsConfig { it.copy(historyEnabled = checked) }
                    }
                    col.addView(spacer(8))

                    col.addView(cardTitle("Tempo de retenção"))
                    val retRow = horizontalRow(topMarginDp = 6)
                    listOf(7 to "7 dias", 14 to "14 dias", 30 to "30 dias")
                        .forEachIndexed { idx, (days, label) ->
                            val b = chipButton(label) {
                                updateToolsConfig { it.copy(historyRetentionDays = days) }
                            }.apply { layoutParams = weightParams(startMarginDp = if (idx == 0) 0 else 6) }
                            historyRetentionButtons[days] = b
                            retRow.addView(b)
                        }
                    col.addView(retRow)
                    col.addView(spacer(10))

                    historySearchInput = EditText(context).apply {
                        hint = "Buscar por app, título ou mensagem"
                        setTextColor(getColor(R.color.ultron_text_primary))
                        setHintTextColor(getColor(R.color.ultron_text_tertiary))
                        textSize = 12.5f
                        setSingleLine(true)
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(10).toFloat()
                            setColor(getColor(R.color.ultron_surface_elevated))
                            setStroke(dp(1), getColor(R.color.ultron_border))
                        }
                    }
                    col.addView(historySearchInput)

                    val hBtns = horizontalRow(topMarginDp = 8)
                    val searchBtn = outlinedBtn("Filtrar").apply {
                        layoutParams = weightParams()
                        setOnClickListener { reloadNotificationHistory() }
                    }
                    val clearBtn = outlinedBtn("Limpar histórico").apply {
                        layoutParams = weightParams(startMarginDp = 8)
                        setOnClickListener {
                            thread {
                                NotificationHistoryDb.getInstance(applicationContext).clearAll()
                                runOnUiThread {
                                    reloadNotificationHistory()
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Histórico apagado.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    }
                    hBtns.addView(searchBtn)
                    hBtns.addView(clearBtn)
                    col.addView(hBtns)

                    historySummaryText = TextView(context).apply {
                        setTextColor(getColor(R.color.ultron_text_secondary))
                        textSize = 11.5f
                        fontFeatureSettings = "tnum"
                        setPadding(0, dp(8), 0, dp(6))
                    }
                    col.addView(historySummaryText)

                    historyListContainer = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    col.addView(historyListContainer)
                    addView(col)
                },
            )
            addView(spacer(12))

            addView(sectionLabel("Backup"))
            addView(
                surfaceCard().apply {
                    val col = cardBody()
                    col.addView(cardTitle("Exportar preferências"))
                    col.addView(cardSub("Copia todas as configurações de layout, privacidade e gestos em JSON para a área de transferência."))
                    col.addView(spacer(8))
                    col.addView(
                        outlinedBtn("Copiar configuração").apply {
                            setOnClickListener {
                                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cb?.setPrimaryClip(
                                    ClipData.newPlainText("SmartIslandConfig", currentConfig.toJson()),
                                )
                                Toast.makeText(
                                    this@MainActivity,
                                    "Configuração copiada.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                    addView(col)
                },
            )
        }
    }

    private fun showGestureActionPicker(direction: GestureDirection, titleText: String) {
        val actions = GestureActionEngine.allPickerActions
        val labels = actions.map { it.second }.toTypedArray()
        val currentId = GestureActionEngine.normalizeActionId(
            GestureActionEngine.actionIdForDirection(direction, currentConfig.gestures),
        )
        val checkedIdx = actions.indexOfFirst { it.first == currentId }

        AlertDialog.Builder(this)
            .setTitle(titleText)
            .setSingleChoiceItems(labels, checkedIdx) { dlg, which ->
                val chosen = actions[which].first
                updateGesturesConfig { g ->
                    when (direction) {
                        GestureDirection.TAP -> g.copy(singleTap = chosen)
                        GestureDirection.LONG_PRESS -> g.copy(longPress = chosen)
                        GestureDirection.SWIPE_LEFT -> g.copy(swipeLeft = chosen)
                        GestureDirection.SWIPE_RIGHT -> g.copy(swipeRight = chosen)
                        GestureDirection.SWIPE_UP -> g.copy(swipeUp = chosen)
                        GestureDirection.SWIPE_DOWN -> g.copy(swipeDown = chosen)
                    }
                }
                dlg.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun updateToolsConfig(transform: (ToolsConfig) -> ToolsConfig) {
        updateConfig { cfg -> cfg.copy(tools = transform(cfg.tools)) }
    }

    private fun updateGesturesConfig(transform: (GesturesConfig) -> GesturesConfig) {
        updateConfig { cfg -> cfg.copy(gestures = transform(cfg.gestures)) }
    }

    private fun reloadNotificationHistory() {
        val query = if (::historySearchInput.isInitialized) {
            historySearchInput.text?.toString()?.trim()
        } else {
            null
        }
        thread {
            val db = NotificationHistoryDb.getInstance(applicationContext)
            val total = db.count()
            val items = db.query(searchQuery = query, limit = 25)
            val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            runOnUiThread {
                if (!::historyListContainer.isInitialized) return@runOnUiThread
                historySummaryText.text =
                    "Registros salvos: $total • Exibindo ${items.size} mais recentes"
                historyListContainer.removeAllViews()
                if (items.isEmpty()) {
                    historyListContainer.addView(
                        TextView(this).apply {
                            text = "Nenhuma notificação registrada com os filtros atuais."
                            setTextColor(getColor(R.color.ultron_text_secondary))
                            textSize = 12f
                            setPadding(0, dp(4), 0, dp(4))
                        },
                    )
                    return@runOnUiThread
                }
                items.forEachIndexed { idx, item ->
                    if (idx > 0) {
                        historyListContainer.addView(dividerLine())
                    }
                    val rowBox = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(2), dp(10), dp(2), dp(10))
                    }
                    val statusTag = if (item.wasDismissed) " · Dispensada" else ""
                    rowBox.addView(TextView(this).apply {
                        text = "${item.appName} · ${fmt.format(Date(item.timestampMs))}$statusTag"
                        setTextColor(getColor(R.color.ultron_text_tertiary))
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        fontFeatureSettings = "tnum"
                    })
                    rowBox.addView(TextView(this).apply {
                        text = item.title
                        setTextColor(getColor(R.color.ultron_text_primary))
                        textSize = 13.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(0, dp(2), 0, 0)
                    })
                    if (item.text.isNotBlank()) {
                        rowBox.addView(TextView(this).apply {
                            text = item.text
                            setTextColor(getColor(R.color.ultron_text_secondary))
                            textSize = 12f
                            setLineSpacing(0f, 1.15f)
                            setPadding(0, dp(2), 0, 0)
                        })
                    }
                    historyListContainer.addView(rowBox)
                }
            }
        }
    }

    private fun updateLayoutConfig(transform: (LayoutConfig) -> LayoutConfig) {
        updateConfig { cfg -> cfg.copy(layout = transform(cfg.layout)) }
    }

    private fun updateAppearanceConfig(transform: (AppearanceConfig) -> AppearanceConfig) {
        updateConfig { cfg -> cfg.copy(appearance = transform(cfg.appearance)) }
    }

    private fun updateConfig(transform: (SmartIslandConfig) -> SmartIslandConfig) {
        if (syncingUi) return
        currentConfig = transform(currentConfig)
        SmartIslandConfigStore.save(this, currentConfig)
        SmartIslandAccessibilityService.refreshOverlayConfig()
        SmartIslandOverlayService.refreshOverlayConfig()
        syncLayoutAndAppearanceControls()
    }

    private fun applyCutout(pos: CutoutPosition) {
        updateLayoutConfig { OemPreset.applyCutoutProfile(it, pos) }
    }

    private fun applyOem(preset: OemPreset) {
        updateLayoutConfig { OemPreset.applyPreset(it, preset) }
    }

    private fun syncLayoutAndAppearanceControls() {
        syncingUi = true
        try {
            val l = currentConfig.layout
            val a = currentConfig.appearance
            val p = currentConfig.privacyAndVisibility

            styleTabChip(stylePillBtn, l.style == IslandStyle.PILL)
            styleTabChip(styleNotchBtn, l.style == IslandStyle.NOTCH)

            cutoutButtons.forEach { (pos, btn) -> styleTabChip(btn, l.cutoutPosition == pos) }

            setSlider(widthControl, l.widthDp, 100, "dp")
            setSlider(heightControl, l.heightDp, 26, "dp")
            setSlider(radiusControl, l.cornerRadiusDp, 0, "dp")
            setSlider(offsetXControl, l.offsetX, -140, "dp")
            setSlider(offsetYControl, l.offsetY, 0, "dp")

            offsetYControl.seekBar.isEnabled = l.style != IslandStyle.NOTCH
            offsetYHintView.visibility =
                if (l.style == IslandStyle.NOTCH) View.VISIBLE else View.GONE
            offsetYHintView.text =
                "Quando acoplada ao topo, o deslocamento vertical (Y) fica fixo em 0dp."

            val activePreset = OemPreset.fromId(l.oemPreset)
            oemButtons.forEach { (preset, btn) -> styleTabChip(btn, preset == activePreset) }
            oemTipText.text = activePreset.batteryTip

            setSlider(opacityControl, (a.opacity * 100).toInt().coerceIn(50, 100), 50, "%")
            setSlider(shadowControl, a.shadowElevationDp.coerceIn(0, 24), 0, "dp")

            val bgUpper = a.backgroundColor.uppercase()
            styleTabChip(bgAmoledBtn, !a.syncBackgroundWithUltronTheme && bgUpper == "#000000")
            styleTabChip(bgGraphiteBtn, !a.syncBackgroundWithUltronTheme && bgUpper == "#141418")
            styleTabChip(bgNavyBtn, !a.syncBackgroundWithUltronTheme && bgUpper == "#0A101E")
            styleTabChip(bgSyncThemeBtn, a.syncBackgroundWithUltronTheme)
            themePresetButtons.forEach { (preset, btn) ->
                styleTabChip(btn, !a.syncBackgroundWithUltronTheme && a.themePreset == preset)
            }

            glowBorderSwitch.isChecked = a.glowBorderEnabled
            obsidianSurfaceSwitch.isChecked = a.obsidianSurfaceEnabled
            ledMatrixStandbySwitch.isChecked = a.ledMatrixStandbyEnabled
            chargingEdgeSurgeSwitch.isChecked = a.chargingEdgeSurgeEnabled
            landscapeButtons.forEach { (mode, btn) -> styleTabChip(btn, a.landscapeMode == mode) }
            autoShowSwitch.isChecked = a.autoShowOnNotification
            autoShowDurationButtons.forEach { (ms, btn) ->
                btn.isEnabled = a.autoShowOnNotification
                styleTabChip(btn, a.autoShowDurationMs == ms)
            }
            hideWhenIdleSwitch.isChecked = p.hideWhenIdle
            idleTimeoutButtons.forEach { (sec, btn) ->
                btn.isEnabled = p.hideWhenIdle
                styleTabChip(btn, p.idleTimeoutSec == sec)
            }
            showOnLockscreenSwitch.isChecked = p.showOnLockscreen
            lockscreenPrivacyButtons.forEach { (mode, btn) ->
                btn.isEnabled = p.showOnLockscreen || mode == LockscreenPrivacy.DISABLED
                styleTabChip(btn, p.lockscreenPrivacy == mode)
            }
            autoHideSummaryText.text = if (p.autoHidePackages.isEmpty()) {
                "Nenhum app selecionado. A ilha continua visível em todos."
            } else {
                "${p.autoHidePackages.size} app(s) selecionado(s): ${p.autoHidePackages.take(3).joinToString(", ")}${if (p.autoHidePackages.size > 3) "..." else ""}"
            }

            val t = currentConfig.tools
            val g = currentConfig.gestures
            val ai = currentConfig.audioAndAI
            val anim = currentConfig.animation

            micMutedSwitch.isChecked = ai.micMuted
            liveDragPreviewSwitch.isChecked = anim.liveDragPreview
            splitModeSwitch.isChecked = ai.splitModeEnabled
            slideBlockedSwitch.isChecked = g.slideBlocked
            quickPanelSwitch.isChecked = t.quickPanelEnabled
            lyricsEnabledSwitch.isChecked = t.lyricsEnabled
            clipboardShelfSwitch.isChecked = t.clipboardShelfEnabled

            companionSideButtons.forEach { (side, btn) ->
                styleTabChip(btn, l.companionBubbleSide == side)
            }
            portraitSpringButtons.forEach { (profile, btn) ->
                styleTabChip(btn, anim.springProfilePortrait == profile)
            }
            landscapeSpringButtons.forEach { (profile, btn) ->
                styleTabChip(btn, anim.springProfileLandscape == profile)
            }

            launcherSummaryText.text = if (t.launcherApps.isEmpty()) {
                "Nenhum app salvo na coleção."
            } else {
                "${t.launcherApps.size}/8 app(s) na coleção · segure para editar"
            }
            suppressHeadsUpSwitch.isChecked = p.suppressNativeHeadsUp
            refreshCollectionGrid(t.launcherApps)
            chargingColorButtons.forEach { (hex, btn) ->
                styleTabChip(btn, t.chargingColor.equals(hex, ignoreCase = true))
            }
            bluetoothColorButtons.forEach { (hex, btn) ->
                styleTabChip(btn, t.bluetoothColor.equals(hex, ignoreCase = true))
            }
            gestureValueTexts.forEach { (dir, tv) ->
                val actId = GestureActionEngine.actionIdForDirection(dir, g)
                tv.text = "${GestureActionEngine.actionLabel(actId)} ›"
            }
            blockedNotifSummaryText.text = if (p.blockedNotificationPackages.isEmpty()) {
                "Nenhum app bloqueado."
            } else {
                "${p.blockedNotificationPackages.size} app(s) bloqueado(s): ${p.blockedNotificationPackages.take(3).joinToString(", ")}${if (p.blockedNotificationPackages.size > 3) "..." else ""}"
            }
            historyEnabledSwitch.isChecked = t.historyEnabled
            historyRetentionButtons.forEach { (days, btn) ->
                btn.isEnabled = t.historyEnabled
                styleTabChip(btn, t.historyRetentionDays == days)
            }
        } finally {
            syncingUi = false
        }
    }

    private fun refreshCollectionGrid(packages: List<String>) {
        if (!::collectionGridContainer.isInitialized) return
        val personaAccent = IslandDesignTokens.personaColor(
            SmartIslandStateStore.currentSnapshot.coreState.persona,
        )
        CollectionGridHelper.populateGrid(
            context = this,
            container = collectionGridContainer,
            packages = packages.take(8),
            accentColor = personaAccent,
            columns = 6,
            onLaunchApp = { pkg ->
                runCatching {
                    packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launch)
                    }
                }
            },
            onUpdatePackages = { updatedPkgs ->
                updateToolsConfig { it.copy(launcherApps = updatedPkgs) }
            },
            onAddClick = { openCollectionPickerDialog() },
        )
    }

    private fun openCollectionPickerDialog() {
        InstalledAppsPickerDialog.show(
            context = this@MainActivity,
            title = "Adicionar à coleção",
            subtitle = "Selecione até 8 aplicativos para acesso rápido.",
            initialSelected = currentConfig.tools.launcherApps,
            maxSelection = 8,
            onSave = { selectedPkgs ->
                updateToolsConfig { it.copy(launcherApps = selectedPkgs) }
            },
        )
    }

    private fun setSlider(ctrl: SliderControlViews, value: Int, min: Int, unit: String) {
        ctrl.seekBar.progress = (value - min).coerceIn(0, ctrl.seekBar.max)
        ctrl.valueText.text = "$value$unit"
    }

    private fun buildSliderRow(
        label: String,
        min: Int,
        max: Int,
        withStepButtons: Boolean,
        unit: String,
        onValueChanged: (Int) -> Unit,
    ): Pair<View, SliderControlViews> {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = label
            setTextColor(getColor(R.color.ultron_text_primary))
            textSize = 13f
            layoutParams = weightParams()
        })
        val valueTv = TextView(this).apply {
            setTextColor(getColor(R.color.ultron_text_secondary))
            textSize = 12.5f
            fontFeatureSettings = "tnum"
        }
        header.addView(valueTv)
        container.addView(header)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }

        val seek = SeekBar(this).apply {
            this.max = max - min
            progressTintList = ColorStateList.valueOf(getColor(R.color.ultron_crimson))
            thumbTintList = ColorStateList.valueOf(getColor(R.color.ultron_crimson))
            layoutParams = weightParams()
            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        val actual = min + progress
                        valueTv.text = "$actual$unit"
                        if (fromUser && !syncingUi) {
                            onValueChanged(actual)
                        }
                    }

                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                },
            )
        }

        if (withStepButtons) {
            val minusBtn = smallStepButton("-1") {
                val next = (min + seek.progress - 1).coerceIn(min, max)
                onValueChanged(next)
            }
            val plusBtn = smallStepButton("+1") {
                val next = (min + seek.progress + 1).coerceIn(min, max)
                onValueChanged(next)
            }
            row.addView(minusBtn)
            row.addView(seek)
            row.addView(plusBtn)
        } else {
            row.addView(seek)
        }
        container.addView(row)
        return container to SliderControlViews(valueTv, seek)
    }

    private fun buildSwitchRow(
        col: LinearLayout,
        title: String,
        subtitle: String,
        onToggle: (Boolean) -> Unit,
    ): MaterialSwitch {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = weightParams(endMarginDp = 12)
        }
        textCol.addView(cardTitle(title))
        textCol.addView(cardSub(subtitle))
        val sw = MaterialSwitch(this).apply {
            setOnCheckedChangeListener { _, isChecked ->
                if (!syncingUi) onToggle(isChecked)
            }
        }
        row.addView(textCol)
        row.addView(sw)
        col.addView(row)
        return sw
    }

    private fun buildShizukuCard(): MaterialCardView {
        return surfaceCard().apply {
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }

            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(TextView(context).apply {
                text = "Permissões via Shizuku"
                setTextColor(getColor(R.color.ultron_text_primary))
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            shizukuStatusBadge = statusPill("Verificando", getColor(R.color.ultron_warning))
            header.addView(shizukuStatusBadge)
            col.addView(header)

            shizukuDescriptionText = TextView(context).apply {
                setTextColor(getColor(R.color.ultron_text_secondary))
                textSize = 12.5f
                setPadding(0, dp(8), 0, dp(12))
            }
            col.addView(shizukuDescriptionText)

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            shizukuActionBtn = primaryBtn("Conceder via Shizuku").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    runShizukuOneTap()
                }
            }

            shizukuOpenAppBtn = outlinedBtn("Abrir Shizuku").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = dp(8)
                }
                setOnClickListener {
                    if (!shizukuHelper.openShizukuApp()) {
                        Toast.makeText(
                            context,
                            "App Shizuku não está instalado.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }

            row.addView(shizukuActionBtn)
            row.addView(shizukuOpenAppBtn)
            col.addView(row)

            shizukuReportText = TextView(context).apply {
                setTextColor(getColor(R.color.ultron_text_secondary))
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                visibility = View.GONE
                setPadding(0, dp(10), 0, 0)
            }
            col.addView(shizukuReportText)

            addView(col)
        }
    }

    private fun buildRestrictedSettingsHintCard(): MaterialCardView {
        return surfaceCard().apply {
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            col.addView(TextView(context).apply {
                text = "Configurações restritas do Android"
                setTextColor(getColor(R.color.ultron_warning))
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            })
            col.addView(TextView(context).apply {
                text = "Se o sistema bloquear a Acessibilidade ao configurar manualmente, abra Detalhes do App, toque no menu (⋮) no topo direito e selecione \"Permitir configurações restritas\"."
                setTextColor(getColor(R.color.ultron_text_secondary))
                textSize = 12f
                setPadding(0, dp(6), 0, dp(10))
            })
            col.addView(
                outlinedBtn("Abrir detalhes do app").apply {
                    setOnClickListener {
                        safeStartActivity(PermissionStatusChecker.buildAppDetailsSettingsIntent(context))
                    }
                },
            )
            addView(col)
        }
    }

    private fun buildGroupedPermissionRow(
        title: String,
        description: String,
        buttonLabel: String?,
        onAction: (() -> Unit)?,
    ): Pair<View, PermissionRowViews> {
        var badgeView: TextView? = null
        var btnView: MaterialButton? = null

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.ultron_text_primary))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        badgeView = statusPill("Pendente", getColor(R.color.ultron_warning))
        top.addView(badgeView)
        row.addView(top)

        row.addView(TextView(this).apply {
            text = description
            setTextColor(getColor(R.color.ultron_text_secondary))
            textSize = 12f
            setPadding(0, dp(5), 0, if (buttonLabel != null) dp(10) else 0)
        })

        if (buttonLabel != null && onAction != null) {
            btnView = outlinedBtn(buttonLabel).apply {
                minHeight = dp(38)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onAction()
                }
            }
            row.addView(btnView)
        }

        return row to PermissionRowViews(badgeView!!, btnView)
    }

    private fun dividerLine(): View {
        return View(this).apply {
            setBackgroundColor(getColor(R.color.ultron_divider))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1),
            )
        }
    }

    private fun refreshAllStatuses() {
        val snapshot = PermissionStatusChecker.inspect(this)
        val coreLink = SignatureVerifier.inspectCoreLink(this)
        val shizukuStatus = shizukuHelper.inspectStatus()

        val positive = getColor(R.color.ultron_positive)
        val warning = getColor(R.color.ultron_warning)
        val crimson = getColor(R.color.ultron_crimson)
        val muted = getColor(R.color.ultron_text_secondary)

        when {
            SmartIslandAccessibilityService.isRunning ->
                updatePill(islandStatusBadge, "Ativa (Acessibilidade)", positive)
            SmartIslandOverlayService.isRunning ->
                updatePill(islandStatusBadge, "Ativa (Sobreposição)", positive)
            snapshot.allCoreGranted ->
                updatePill(islandStatusBadge, "Pronta", positive)
            else ->
                updatePill(islandStatusBadge, "Aguardando permissões", warning)
        }

        coreLinkStatusText.text = when {
            !coreLink.coreInstalled ->
                "U.L.T.R.O.N. Core não encontrado neste aparelho. Instale ou atualize o aplicativo principal."
            coreLink.sameSigningCert ->
                "Pareado com U.L.T.R.O.N. Core ${coreLink.coreVersionName.orEmpty()} (assinatura verificada)."
            else ->
                "U.L.T.R.O.N. Core detectado com outra assinatura. Use a mesma chave para comunicação entre os dois aplicativos."
        }

        updatePermissionRow(accessibilityRow, snapshot.accessibilityEnabled)
        updatePermissionRow(notificationRow, snapshot.notificationListenerEnabled)
        updatePermissionRow(batteryRow, snapshot.ignoringBatteryOptimizations)
        updatePermissionRow(overlayRow, snapshot.canDrawOverlays)
        updatePermissionRow(queryPackagesRow, snapshot.queryAllPackagesGranted)

        restrictedHintCard.visibility =
            if (snapshot.needsRestrictedSettingsHint) View.VISIBLE else View.GONE

        when (shizukuStatus) {
            ShizukuStatus.READY -> {
                updatePill(shizukuStatusBadge, "Pronto", positive)
                shizukuDescriptionText.text =
                    "Shizuku conectado e autorizado. Toque abaixo para conceder Acessibilidade, Notificações, Bateria e Sobreposição de uma vez."
                shizukuActionBtn.isEnabled = true
                shizukuActionBtn.text = "Conceder via Shizuku"
                shizukuActionBtn.backgroundTintList = ColorStateList.valueOf(crimson)
                shizukuOpenAppBtn.visibility = View.GONE
            }
            ShizukuStatus.NEEDS_PERMISSION -> {
                updatePill(shizukuStatusBadge, "Autorizar", warning)
                shizukuDescriptionText.text =
                    "O Shizuku está em execução, mas aguarda permissão para o ULTRON Dynamic islands."
                shizukuActionBtn.isEnabled = true
                shizukuActionBtn.text = "Autorizar no Shizuku"
                shizukuActionBtn.backgroundTintList = ColorStateList.valueOf(crimson)
                shizukuOpenAppBtn.visibility = View.VISIBLE
            }
            ShizukuStatus.STOPPED -> {
                updatePill(shizukuStatusBadge, "Parado", warning)
                shizukuDescriptionText.text =
                    "O app Shizuku está instalado, porém o serviço não está rodando. Inicie pelo app Shizuku ou configure manualmente abaixo."
                shizukuActionBtn.isEnabled = false
                shizukuOpenAppBtn.visibility = View.VISIBLE
            }
            ShizukuStatus.NOT_INSTALLED -> {
                updatePill(shizukuStatusBadge, "Opcional", muted)
                shizukuDescriptionText.text =
                    "Shizuku não detectado. Você pode conceder as permissões manualmente logo abaixo."
                shizukuActionBtn.isEnabled = false
                shizukuOpenAppBtn.visibility = View.GONE
            }
        }
    }

    private fun runShizukuOneTap() {
        shizukuActionBtn.isEnabled = false
        shizukuReportText.visibility = View.VISIBLE
        shizukuReportText.text = "Aplicando permissões via Shizuku..."

        shizukuHelper.applyAllPermissionsOneTap { success, report ->
            shizukuReportText.text = report.ifBlank { "Concluído." }
            window.decorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            refreshAllStatuses()
            Toast.makeText(
                this,
                if (success) {
                    "Permissões aplicadas via Shizuku."
                } else {
                    "Verifique o resultado retornado pelo Shizuku."
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun triggerIslandPreview() {
        val snapshot = PermissionStatusChecker.inspect(this)
        if (!SmartIslandAccessibilityService.isRunning &&
            snapshot.canDrawOverlays &&
            !SmartIslandOverlayService.isRunning
        ) {
            SmartIslandOverlayService.start(this)
        }
        SmartIslandStateStore.updateFromCore(
            modeName = "listening",
            title = "ULTRON Dynamic islands ativa",
            subtitle = "Prévia em tempo real · Toque para expandir",
            accentColor = getColor(R.color.ultron_crimson),
            persona = "ULTRON",
        )
        if (!SmartIslandAccessibilityService.isRunning && !snapshot.canDrawOverlays) {
            Toast.makeText(
                this,
                "Conceda Acessibilidade ou Sobrepor Apps para visualizar a pílula.",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun updatePermissionRow(views: PermissionRowViews, granted: Boolean) {
        val positive = getColor(R.color.ultron_positive)
        val warning = getColor(R.color.ultron_warning)
        updatePill(views.badge, if (granted) "Concedida" else "Pendente", if (granted) positive else warning)
        views.actionBtn?.alpha = if (granted) 0.72f else 1.0f
    }

    private fun chipButton(label: String, onClick: () -> Unit): MaterialButton {
        return MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = label
            textSize = 12f
            cornerRadius = dp(10)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(40)
            maxLines = 1
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
    }

    private fun smallStepButton(label: String, onClick: () -> Unit): MaterialButton {
        return MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = label
            textSize = 11.5f
            cornerRadius = dp(8)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(34)
            minWidth = dp(42)
            minimumWidth = dp(42)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setTextColor(getColor(R.color.ultron_text_primary))
            strokeColor = ColorStateList.valueOf(getColor(R.color.ultron_border))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
    }

    private fun styleSegmentedTab(button: MaterialButton, selected: Boolean) {
        val elevated = Color.parseColor("#24242E")
        val border = Color.parseColor("#383846")
        val primary = getColor(R.color.ultron_text_primary)
        val secondary = getColor(R.color.ultron_text_secondary)

        if (selected) {
            button.backgroundTintList = ColorStateList.valueOf(elevated)
            button.strokeColor = ColorStateList.valueOf(border)
            button.setTextColor(primary)
            button.typeface = Typeface.DEFAULT_BOLD
        } else {
            button.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            button.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
            button.setTextColor(secondary)
            button.typeface = Typeface.DEFAULT
        }
    }

    private fun styleTabChip(button: MaterialButton, selected: Boolean) {
        val crimson = getColor(R.color.ultron_crimson)
        val surfaceElevated = getColor(R.color.ultron_surface_elevated)
        val border = getColor(R.color.ultron_border)
        val primary = getColor(R.color.ultron_text_primary)
        val secondary = getColor(R.color.ultron_text_secondary)

        if (selected) {
            button.backgroundTintList = ColorStateList.valueOf(
                Color.argb(38, Color.red(crimson), Color.green(crimson), Color.blue(crimson)),
            )
            button.strokeColor = ColorStateList.valueOf(crimson)
            button.setTextColor(primary)
        } else {
            button.backgroundTintList = ColorStateList.valueOf(surfaceElevated)
            button.strokeColor = ColorStateList.valueOf(border)
            button.setTextColor(secondary)
        }
    }

    private fun primaryBtn(label: String): MaterialButton {
        return MaterialButton(this).apply {
            text = label
            textSize = 13f
            cornerRadius = dp(12)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(44)
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.ultron_crimson))
            setTextColor(getColor(R.color.ultron_text_primary))
        }
    }

    private fun outlinedBtn(label: String): MaterialButton {
        return MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = label
            textSize = 13f
            cornerRadius = dp(12)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(44)
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.ultron_surface_elevated))
            strokeColor = ColorStateList.valueOf(getColor(R.color.ultron_border))
            setTextColor(getColor(R.color.ultron_text_primary))
        }
    }

    private fun surfaceCard(highlighted: Boolean = false): MaterialCardView {
        return MaterialCardView(this).apply {
            setCardBackgroundColor(getColor(R.color.ultron_surface))
            strokeWidth = dp(1)
            strokeColor = if (highlighted) {
                getColor(R.color.ultron_crimson)
            } else {
                getColor(R.color.ultron_border)
            }
            radius = dp(14).toFloat()
            cardElevation = 0f
        }
    }

    private fun cardBody(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

    private fun horizontalRow(topMarginDp: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(topMarginDp), 0, 0)
        }

    private fun weightParams(
        startMarginDp: Int = 0,
        endMarginDp: Int = 0,
    ): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(startMarginDp)
            marginEnd = dp(endMarginDp)
        }
    }

    private fun cardTitle(textValue: String): TextView =
        TextView(this).apply {
            text = textValue
            setTextColor(getColor(R.color.ultron_text_primary))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        }

    private fun cardSub(textValue: String): TextView =
        TextView(this).apply {
            text = textValue
            setTextColor(getColor(R.color.ultron_text_secondary))
            textSize = 12f
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(2), 0, 0)
        }

    private fun sectionLabel(textValue: String): TextView {
        return TextView(this).apply {
            text = textValue.uppercase(Locale.getDefault())
            setTextColor(getColor(R.color.ultron_text_tertiary))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.07f
            setPadding(dp(4), dp(4), 0, dp(8))
        }
    }

    private fun statusPill(textValue: String, color: Int): TextView {
        return TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(10), dp(4))
            updatePill(this, textValue, color)
        }
    }

    private fun updatePill(tv: TextView, label: String, color: Int) {
        tv.text = label
        tv.setTextColor(color)
        tv.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(Color.argb(34, Color.red(color), Color.green(color), Color.blue(color)))
            setStroke(dp(1), Color.argb(120, Color.red(color), Color.green(color), Color.blue(color)))
        }
    }

    private fun spacer(heightDp: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(heightDp),
            )
        }
    }

    private fun safeStartActivity(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(
                this,
                "Tela de configuração indisponível neste aparelho.",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
