package org.dolphinemu.dolphinemu.ui.main

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.AttributeSet
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.dolphinemu.dolphinemu.activities.EmulationActivity
import org.dolphinemu.dolphinemu.features.input.model.ControllerInterface
import org.dolphinemu.dolphinemu.features.input.model.InputDetector
import org.dolphinemu.dolphinemu.features.input.model.InputOverrider
import org.dolphinemu.dolphinemu.features.input.model.MappingCommon
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.Control
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.ControlGroup
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.EmulatedController
import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import org.dolphinemu.dolphinemu.utils.AfterDirectoryInitializationRunner
import org.dolphinemu.dolphinemu.utils.DirectoryInitialization

class LauncherActivity : AppCompatActivity() {

    private val gold = Color.parseColor("#FFB300")
    private val gray = Color.parseColor("#37474F")
    private val prefs by lazy { getSharedPreferences("inazuma", MODE_PRIVATE) }

    private lateinit var gameStatus: TextView
    private lateinit var statusChip: TextView
    private lateinit var coverView: ImageView
    private var hasCover = false
    private var playPulse: ObjectAnimator? = null
    private lateinit var playButton: Button
    private lateinit var settingsButton: Button
    private lateinit var homeView: View
    private lateinit var settingsScroll: ScrollView
    private lateinit var settingsCol: LinearLayout
    private var gameUri: Uri? = null
    private var settingsOpen = false

    private val pickGame = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            prefs.edit().putString("game_uri", uri.toString()).apply()
            setGame(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#0B1220"), Color.parseColor("#14284F"), Color.parseColor("#0B1220"))
            )
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        // ---------- barra lateral ----------
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070C16"))
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        side.addView(TextView(this).apply {
            text = "INAZUMA\nELEVEN"
            setTextColor(gold)
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
            setShadowLayer(10f, 0f, 3f, Color.BLACK)
        })
        side.addView(TextView(this).apply {
            text = "GO STRIKERS 2013"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
            setPadding(0, dp(4), 0, dp(10))
        })

        // capa do jogo (aparece depois de escolher o jogo)
        val coverId = resources.getIdentifier("inazuma_capa", "drawable", packageName)
        hasCover = coverId != 0
        coverView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
                }
            }
            clipToOutline = true
            if (hasCover) setImageResource(coverId)
        }
        side.addView(coverView, LinearLayout.LayoutParams(-1, dp(112)).apply { bottomMargin = dp(14) })

        side.addView(
            fancyButton("ESCOLHER JOGO", "#2196F3", "#1565C0").apply {
                setOnClickListener { pickGame.launch(arrayOf("*/*")) }
            },
            LinearLayout.LayoutParams(-1, dp(46))
        )
        settingsButton = fancyButton("CONFIGURAÇÕES", "#AB47BC", "#6A1B9A").apply {
            setOnClickListener { if (settingsOpen) closeSettings() else openSettings() }
        }
        side.addView(settingsButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })

        val sideScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#070C16"))
            addView(side)
        }
        row.addView(sideScroll, LinearLayout.LayoutParams(dp(250), -1))
        row.addView(View(this).apply { setBackgroundColor(gold) }, LinearLayout.LayoutParams(dp(3), -1))

        // ---------- área principal: início + configurações ----------
        val homeCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(22), dp(28), dp(96))
        }
        homeCol.addView(TextView(this).apply {
            text = "JOGO SELECIONADO"
            setTextColor(Color.parseColor("#78909C"))
            textSize = 11f
            letterSpacing = 0.15f
        })
        gameStatus = TextView(this).apply {
            text = "Nenhum jogo selecionado"
            setTextColor(Color.WHITE)
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
            setShadowLayer(8f, 0f, 2f, Color.BLACK)
            setPadding(0, dp(4), 0, dp(6))
        }
        homeCol.addView(gameStatus)
        statusChip = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        styleChip("● ESCOLHA O JOGO", "#90A4AE")
        homeCol.addView(
            statusChip,
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(18) }
        )

        // cartão de comandos
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B3101B33"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#55FFB300"))
            }
        }
        card.addView(TextView(this).apply {
            text = "COMANDOS"
            setTextColor(gold)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.15f
            setPadding(0, 0, 0, dp(6))
        })
        val moves = listOf(
            "Analógico" to "mover o jogador",
            "PASSE" to "passe no ataque, bloqueio na defesa",
            "CHUTAR" to "chute/carrinho — segure para carregar o hissatsu",
            "CORRER" to "corre mais rápido (gasta energia)",
            "TROCAR" to "troca de jogador na defesa (botão C)",
            "C+Z" to "modo especial (Fire / Keshin / Mixi Max)",
            "Setas" to "fintas no ataque, pedir ajuda na defesa",
            "Chacoalhar" to "dribles e roubos de bola"
        )
        for ((k, v) in moves) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(3), 0, dp(3))
            }
            r.addView(TextView(this).apply {
                text = k
                setTextColor(gold)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(dp(100), -2))
            r.addView(TextView(this).apply {
                text = v
                setTextColor(Color.WHITE)
                textSize = 12f
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(r)
        }
        homeCol.addView(card, LinearLayout.LayoutParams(-1, -2))
        homeView = ScrollView(this).apply { addView(homeCol) }

        settingsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        settingsScroll = ScrollView(this).apply {
            visibility = View.GONE
            addView(settingsCol)
        }

        val frame = FrameLayout(this)
        frame.addView(homeView, FrameLayout.LayoutParams(-1, -1))
        frame.addView(settingsScroll, FrameLayout.LayoutParams(-1, -1))
        row.addView(frame, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(row, FrameLayout.LayoutParams(-1, -1))

        // ---------- JOGAR ----------
        playButton = fancyButton("JOGAR", "#FFCA28", "#FF8F00", "#1B1200").apply {
            textSize = 24f
            setOnClickListener { startGame() }
        }
        root.addView(
            playButton,
            FrameLayout.LayoutParams(dp(220), dp(64), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(28), dp(20))
            }
        )
        setContentView(root)
        setPlayEnabled(false)

        prefs.getString("game_uri", null)?.let { saved ->
            val uri = Uri.parse(saved)
            if (canRead(uri)) setGame(uri)
        }
    }

    override fun onResume() {
        super.onResume()
        EmulationActivity.stopIgnoringLaunchRequests()
        if (DirectoryInitialization.shouldStart(this)) {
            DirectoryInitialization.start(this)
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (settingsOpen) closeSettings() else super.onBackPressed()
    }

    // -----------------------------------------------------------------------
    // Configurações próprias
    // -----------------------------------------------------------------------

    private fun openSettings() {
        settingsOpen = true
        homeView.visibility = View.GONE
        settingsScroll.visibility = View.VISIBLE
        playButton.visibility = View.GONE
        settingsButton.text = "VOLTAR"
        settingsCol.removeAllViews()
        settingsCol.addView(label("Carregando...", 14f, Color.WHITE))
        AfterDirectoryInitializationRunner().runWithLifecycle(this) { renderSettings() }
    }

    private fun closeSettings() {
        settingsOpen = false
        homeView.visibility = View.VISIBLE
        settingsScroll.visibility = View.GONE
        playButton.visibility = View.VISIBLE
        settingsButton.text = "CONFIGURAÇÕES"
    }

    private fun saveBase() {
        try {
            NativeConfig.save(NativeConfig.LAYER_BASE)
        } catch (e: Throwable) {
            toast("Não consegui salvar: ${e.message}")
        }
    }

    private fun renderSettings() {
        if (!settingsOpen) return
        settingsCol.removeAllViews()
        try {
            renderGraphics()
            renderControls()
        } catch (e: Throwable) {
            settingsCol.addView(label("Erro ao abrir configurações: ${e.message}", 14f, Color.parseColor("#EF5350")))
        }
    }

    private fun renderGraphics() {
        settingsCol.addView(title("GRÁFICOS"))

        settingsCol.addView(label("Perfil de desempenho", 14f, Color.WHITE))
        settingsCol.addView(
            optionRow(
                listOf("Desempenho", "Equilibrado", "Qualidade"),
                listOf(0, 1, 2),
                prefs.getInt("perf_profile", -1)
            ) { v ->
                applyProfile(v)
                renderSettings()
            }
        )
        settingsCol.addView(
            hint(
                "Desempenho: 1x, sem neblina, ajustes rápidos (mais fluido). " +
                    "Equilibrado: 2x (padrão). Qualidade: 3x, mais pesado. " +
                    "Depois de escolher, você ainda pode mudar a resolução abaixo."
            )
        )

        settingsCol.addView(label("Resolução interna", 14f, Color.WHITE))
        settingsCol.addView(
            optionRow(
                listOf("1x", "2x", "3x", "4x", "5x", "6x"),
                listOf(1, 2, 3, 4, 5, 6),
                IntSetting.GFX_EFB_SCALE.int
            ) { v ->
                IntSetting.GFX_EFB_SCALE.setInt(NativeConfig.LAYER_BASE, v)
                saveBase()
            }
        )
        settingsCol.addView(hint("1x = nativa do Wii (480p). Mais alto fica mais nítido, mas pesa mais no celular."))

        settingsCol.addView(label("Proporção da tela", 14f, Color.WHITE))
        settingsCol.addView(
            optionRow(
                listOf("Automática", "16:9", "4:3", "Esticar"),
                listOf(0, 1, 2, 3),
                IntSetting.GFX_ASPECT_RATIO.int
            ) { v ->
                IntSetting.GFX_ASPECT_RATIO.setInt(NativeConfig.LAYER_BASE, v)
                saveBase()
            }
        )

        settingsCol.addView(
            checkRow("Hack de tela larga (widescreen)", BooleanSetting.GFX_WIDESCREEN_HACK.boolean) { on ->
                BooleanSetting.GFX_WIDESCREEN_HACK.setBoolean(NativeConfig.LAYER_BASE, on)
                saveBase()
            }
        )
        settingsCol.addView(
            checkRow("Mostrar FPS na tela", BooleanSetting.GFX_SHOW_FPS.boolean) { on ->
                BooleanSetting.GFX_SHOW_FPS.setBoolean(NativeConfig.LAYER_BASE, on)
                saveBase()
            }
        )
        settingsCol.addView(
            checkRow("VSync", BooleanSetting.GFX_VSYNC.boolean) { on ->
                BooleanSetting.GFX_VSYNC.setBoolean(NativeConfig.LAYER_BASE, on)
                saveBase()
            }
        )
    }

    private fun renderControls() {
        settingsCol.addView(title("CONTROLES").apply { setPadding(0, dp(28), 0, dp(8)) })

        settingsCol.addView(label("Tamanho dos botões na tela", 14f, Color.WHITE))
        settingsCol.addView(
            seekRow(20, 150, IntSetting.MAIN_CONTROL_SCALE.int) { v ->
                IntSetting.MAIN_CONTROL_SCALE.setInt(NativeConfig.LAYER_BASE, v)
                saveBase()
            }
        )
        settingsCol.addView(label("Opacidade dos botões na tela", 14f, Color.WHITE))
        settingsCol.addView(
            seekRow(0, 100, IntSetting.MAIN_CONTROL_OPACITY.int) { v ->
                IntSetting.MAIN_CONTROL_OPACITY.setInt(NativeConfig.LAYER_BASE, v)
                saveBase()
            }
        )
        settingsCol.addView(
            hint("Para mudar a posição dos botões na tela, abra o menu durante o jogo e escolha \"Editar posição dos controles\".")
        )

        renderHudMapping()

        settingsCol.addView(
            checkRow(
                "Chacoalhar o celular = agitar o Wii Remote (dribles e roubos de bola)",
                prefs.getBoolean("shake_phone", true)
            ) { on -> prefs.edit().putBoolean("shake_phone", on).apply() }
        )
        settingsCol.addView(
            checkRow("Minimapa na tela (jogadores azuis e vermelhos)", prefs.getBoolean("minimap", true)) { on ->
                prefs.edit().putBoolean("minimap", on).apply()
            }
        )
        settingsCol.addView(
            checkRow("Inverter as cores do minimapa", prefs.getBoolean("minimap_swap", false)) { on ->
                prefs.edit().putBoolean("minimap_swap", on).apply()
            }
        )

        settingsCol.addView(label("Mapear botões do controle físico (Wii Remote 1)", 14f, Color.WHITE).apply {
            setPadding(0, dp(20), 0, dp(4))
        })
        settingsCol.addView(hint("Toque em MAPEAR e aperte o botão do seu controle que você quer usar."))

        try {
            val controller = EmulatedController.getWiimote(0)
            for (g in 0 until controller.getGroupCount()) {
                val group = controller.getGroup(g)
                if (group.getGroupType() != ControlGroup.TYPE_BUTTONS) continue
                settingsCol.addView(label(group.getUiName(), 13f, gold).apply {
                    setPadding(0, dp(12), 0, dp(2))
                })
                for (c in 0 until group.getControlCount()) {
                    settingsCol.addView(controlRow(controller, group.getControl(c)))
                }
            }
            settingsCol.addView(
                makeButton("RESTAURAR PADRÃO", "#E53935").apply {
                    setOnClickListener {
                        try {
                            controller.loadDefaultSettings()
                            MappingCommon.save()
                            toast("Controles restaurados")
                            renderSettings()
                        } catch (e: Throwable) {
                            toast("Erro: ${e.message}")
                        }
                    }
                },
                LinearLayout.LayoutParams(dp(220), dp(44)).apply { topMargin = dp(16) }
            )
        } catch (e: Throwable) {
            settingsCol.addView(label("Controles indisponíveis agora: ${e.message}", 13f, Color.parseColor("#EF5350")))
        }
        // espaço no fim da lista
        settingsCol.addView(View(this), LinearLayout.LayoutParams(-1, dp(40)))
    }

    private fun renderHudMapping() {
        settingsCol.addView(label("O que cada botão da tela faz no Wii", 14f, Color.WHITE).apply {
            setPadding(0, dp(20), 0, dp(4))
        })
        settingsCol.addView(
            hint(
                "Padrão do jogo: PASSE = A (passe/bloqueio), CHUTAR = B (chute/carrinho; segure para " +
                    "carregar o hissatsu), CORRER = Z, TROCAR = C, C+Z = modo especial. " +
                    "Toque no botão da direita para trocar; vale na próxima vez que abrir o jogo."
            )
        )
        for ((hudKey, hudText) in InazumaMap.hudButtons) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(label(hudText, 14f, Color.WHITE), LinearLayout.LayoutParams(0, -2, 1f))
            val btn = makeButton(InazumaMap.current(this, hudKey), "#FFB300")
            btn.setOnClickListener {
                val next = InazumaMap.next(InazumaMap.current(this, hudKey))
                InazumaMap.save(this, hudKey, next)
                btn.text = next
            }
            row.addView(btn, LinearLayout.LayoutParams(dp(110), dp(38)))
            settingsCol.addView(row)
        }
    }

    private fun controlRow(controller: EmulatedController, control: Control): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(label(control.getUiName(), 14f, Color.WHITE), LinearLayout.LayoutParams(dp(120), -2))
        val expr = control.getControlReference().getExpression()
        row.addView(
            label(if (expr.isEmpty()) "(vazio)" else expr, 12f, Color.parseColor("#90A4AE")),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        row.addView(
            makeButton("MAPEAR", "#1E88E5"),
            LinearLayout.LayoutParams(dp(110), dp(38))
        )
        (row.getChildAt(2) as Button).setOnClickListener {
            RemapDialog(this, controller, control) { renderSettings() }.show()
        }
        return row
    }

    // ---------- pedaços de interface ----------

    private fun title(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(gold)
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, 0, 0, dp(8))
    }

    private fun label(text: String, size: Float, color: Int) = TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = size
        setPadding(0, dp(10), 0, dp(4))
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#78909C"))
        textSize = 11f
        setPadding(0, 0, 0, dp(4))
    }

    private fun optionRow(
        names: List<String>,
        values: List<Int>,
        current: Int,
        onPick: (Int) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = ArrayList<Button>()
        fun paint(sel: Int) {
            for ((i, b) in buttons.withIndex()) {
                b.background = GradientDrawable().apply {
                    setColor(if (values[i] == sel) gold else gray)
                    cornerRadius = dp(8).toFloat()
                }
                b.setTextColor(if (values[i] == sel) Color.parseColor("#0B1220") else Color.WHITE)
            }
        }
        for ((i, n) in names.withIndex()) {
            val b = Button(this).apply {
                text = n
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                setOnClickListener {
                    try {
                        onPick(values[i])
                        paint(values[i])
                    } catch (e: Throwable) {
                        toast("Erro: ${e.message}")
                    }
                }
            }
            buttons.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) })
        }
        paint(current)
        return row
    }

    private fun checkRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit): CheckBox =
        CheckBox(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            isChecked = checked
            setPadding(dp(6), dp(10), 0, dp(10))
            setOnCheckedChangeListener { _, on ->
                try {
                    onChange(on)
                } catch (e: Throwable) {
                    toast("Erro: ${e.message}")
                }
            }
        }

    private fun seekRow(min: Int, max: Int, current: Int, onDone: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val value = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.END
        }
        val seek = SeekBar(this).apply {
            this.max = max - min
            progress = (current - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    value.text = (p + min).toString()
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}

                override fun onStopTrackingTouch(s: SeekBar?) {
                    try {
                        onDone((s?.progress ?: 0) + min)
                    } catch (e: Throwable) {
                        toast("Erro: ${e.message}")
                    }
                }
            })
        }
        value.text = (seek.progress + min).toString()
        row.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(value, LinearLayout.LayoutParams(dp(48), -2))
        return row
    }

    // -----------------------------------------------------------------------

    private fun startGame() {
        val uri = gameUri ?: return
        AfterDirectoryInitializationRunner().runWithLifecycle(this) {
            prepareForPlay()
            EmulationActivity.launch(this, uri.toString(), false)
        }
    }

    /** 0 = Desempenho, 1 = Equilibrado, 2 = Qualidade. */
    private fun applyProfile(p: Int) {
        val l = NativeConfig.LAYER_BASE
        // comum a todos os perfis
        BooleanSetting.MAIN_CPU_THREAD.setBoolean(l, true)
        BooleanSetting.MAIN_FASTMEM.setBoolean(l, true)
        BooleanSetting.MAIN_MMU.setBoolean(l, false)
        BooleanSetting.MAIN_DSP_HLE.setBoolean(l, true)
        BooleanSetting.GFX_ENABLE_VALIDATION_LAYER.setBoolean(l, false)
        BooleanSetting.GFX_WAIT_FOR_SHADERS_BEFORE_STARTING.setBoolean(l, false)
        BooleanSetting.GFX_FAST_DEPTH_CALC.setBoolean(l, true)
        IntSetting.GFX_MSAA.setInt(l, 1)

        when (p) {
            0 -> {
                IntSetting.GFX_EFB_SCALE.setInt(l, 1)
                IntSetting.GFX_SHADER_COMPILATION_MODE.setInt(l, 3)
                IntSetting.GFX_SAFE_TEXTURE_CACHE_COLOR_SAMPLES.setInt(l, 0)
                BooleanSetting.GFX_DISABLE_FOG.setBoolean(l, true)
                BooleanSetting.GFX_HACK_EFB_ACCESS_ENABLE.setBoolean(l, false)
                BooleanSetting.GFX_ENABLE_PIXEL_LIGHTING.setBoolean(l, false)
                BooleanSetting.GFX_HACK_VERTEX_ROUNDING.setBoolean(l, false)
                BooleanSetting.MAIN_SYNC_GPU.setBoolean(l, false)
            }

            1 -> {
                IntSetting.GFX_EFB_SCALE.setInt(l, 2)
                IntSetting.GFX_SHADER_COMPILATION_MODE.setInt(l, 2)
                IntSetting.GFX_SAFE_TEXTURE_CACHE_COLOR_SAMPLES.setInt(l, 128)
                BooleanSetting.GFX_DISABLE_FOG.setBoolean(l, false)
                BooleanSetting.GFX_HACK_EFB_ACCESS_ENABLE.setBoolean(l, true)
                BooleanSetting.GFX_ENABLE_PIXEL_LIGHTING.setBoolean(l, false)
                BooleanSetting.GFX_HACK_VERTEX_ROUNDING.setBoolean(l, false)
                BooleanSetting.MAIN_SYNC_GPU.setBoolean(l, false)
            }

            else -> {
                IntSetting.GFX_EFB_SCALE.setInt(l, 3)
                IntSetting.GFX_SHADER_COMPILATION_MODE.setInt(l, 2)
                IntSetting.GFX_SAFE_TEXTURE_CACHE_COLOR_SAMPLES.setInt(l, 512)
                BooleanSetting.GFX_DISABLE_FOG.setBoolean(l, false)
                BooleanSetting.GFX_HACK_EFB_ACCESS_ENABLE.setBoolean(l, true)
                BooleanSetting.GFX_ENABLE_PIXEL_LIGHTING.setBoolean(l, false)
                BooleanSetting.GFX_HACK_VERTEX_ROUNDING.setBoolean(l, false)
                BooleanSetting.MAIN_SYNC_GPU.setBoolean(l, false)
            }
        }
        NativeConfig.save(l)
        prefs.edit().putInt("perf_profile", p).apply()
    }

    /** Deixa o Wii Remote 1 com Nunchuk e liga a HUD na tela antes de abrir o jogo. */
    private fun prepareForPlay() {
        try {
            if (!prefs.contains("perf_profile")) applyProfile(1)
            IntSetting.MAIN_OVERLAY_WII_CONTROLLER.setInt(NativeConfig.LAYER_BASE, 4)
            BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.setBoolean(NativeConfig.LAYER_BASE, true)
            IntSetting.WIIMOTE_1_SOURCE.setInt(NativeConfig.LAYER_BASE, 1)
            NativeConfig.save(NativeConfig.LAYER_BASE)

            val controller = EmulatedController.getWiimote(0)
            for (g in 0 until controller.getGroupCount()) {
                val group = controller.getGroup(g)
                if (group.getGroupType() == ControlGroup.TYPE_ATTACHMENTS) {
                    group.getAttachmentSetting().setIntValue(1) // 1 = Nunchuk
                } else if (group.getGroupType() == ControlGroup.TYPE_SHAKE) {
                    // agitar o Wii Remote = chacoalhar o celular (sensor de movimento)
                    val on = prefs.getBoolean("shake_phone", true)
                    val dev = "Android/0/Device Sensors"
                    val axes = listOf(
                        "`$dev:Accel Right` | `$dev:Accel Left`",
                        "`$dev:Accel Forward` | `$dev:Accel Backward`",
                        "`$dev:Accel Up` | `$dev:Accel Down`"
                    )
                    for (c in 0 until minOf(3, group.getControlCount())) {
                        val ref = group.getControl(c).getControlReference()
                        ref.setExpression(if (on) axes[c] else "")
                        controller.updateSingleControlReference(ref)
                    }
                }
            }
            MappingCommon.save()
        } catch (e: Throwable) {
            toast("Não consegui preparar os controles: ${e.message}")
        }
    }

    private fun setGame(uri: Uri) {
        gameUri = uri
        gameStatus.text = displayName(uri)
        styleChip("● PRONTO PARA JOGAR", "#66BB6A")
        if (hasCover) coverView.visibility = View.VISIBLE
        setPlayEnabled(true)
    }

    private fun setPlayEnabled(on: Boolean) {
        playButton.isEnabled = on
        playButton.alpha = if (on) 1f else 0.4f
        playPulse?.cancel()
        playPulse = null
        playButton.scaleX = 1f
        playButton.scaleY = 1f
        if (on) {
            playPulse = ObjectAnimator.ofPropertyValuesHolder(
                playButton,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.05f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.05f)
            ).apply {
                duration = 900
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
        }
    }

    override fun onDestroy() {
        playPulse?.cancel()
        super.onDestroy()
    }

    private fun styleChip(text: String, colorHex: String) {
        val c = Color.parseColor(colorHex)
        statusChip.text = text
        statusChip.setTextColor(c)
        statusChip.background = GradientDrawable().apply {
            setColor((c and 0x00FFFFFF) or 0x22000000)
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), c)
        }
    }

    private fun fancyButton(
        label: String,
        top: String,
        bottom: String,
        textColor: String = "#FFFFFF"
    ) = Button(this).apply {
        text = label
        isAllCaps = true
        setTextColor(Color.parseColor(textColor))
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(top), Color.parseColor(bottom))
        ).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(2), Color.parseColor("#66FFFFFF"))
        }
        elevation = dp(6).toFloat()
        stateListAnimator = null
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }

    private fun canRead(uri: Uri): Boolean = try {
        contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) return c.getString(i)
        }
        return uri.lastPathSegment ?: "arquivo"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun makeButton(label: String, color: String) = Button(this).apply {
        text = label
        setTextColor(Color.parseColor("#0B1220"))
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            setColor(Color.parseColor(color))
            cornerRadius = dp(10).toFloat()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

/** Janela que espera o jogador apertar um botão do controle e grava o mapeamento. */
class RemapDialog(
    private val activity: LauncherActivity,
    private val controller: EmulatedController,
    private val control: Control,
    private val onDone: () -> Unit
) : AlertDialog(activity) {

    private val handler = Handler(Looper.getMainLooper())
    private val detector = InputDetector()
    private var running = false

    init {
        setTitle("Mapear: ${control.getUiName()}")
        setMessage("Aperte agora o botão do controle que você quer usar.\n\nSem controle conectado? Toque fora da janela para cancelar.")
    }

    override fun onStart() {
        super.onStart()
        running = true
        detector.start(controller.getDefaultDevice(), true)
        periodicUpdate()
    }

    override fun onStop() {
        super.onStop()
        running = false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        ControllerInterface.dispatchKeyEvent(event)
        updateDetector()
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        ControllerInterface.dispatchGenericMotionEvent(event)
        updateDetector()
        return true
    }

    private fun updateDetector() {
        if (!running) return
        if (detector.isComplete()) {
            val expr = detector.takeResults(controller.getDefaultDevice())
            if (expr.isNotEmpty()) {
                val ref = control.getControlReference()
                ref.setExpression(expr)
                controller.updateSingleControlReference(ref)
                MappingCommon.save()
            }
            running = false
            handler.post {
                dismiss()
                onDone()
            }
        } else {
            detector.update()
        }
    }

    private fun periodicUpdate() {
        updateDetector()
        if (running) handler.postDelayed({ periodicUpdate() }, 10)
    }
}

// FIM
