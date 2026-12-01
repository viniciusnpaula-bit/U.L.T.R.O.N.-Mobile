package com.viniciusnpaula.ultron_smart_island.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.viniciusnpaula.ultron_smart_island.R
import com.viniciusnpaula.ultron_smart_island.model.AppCategory
import com.viniciusnpaula.ultron_smart_island.model.InstalledAppEntry
import com.viniciusnpaula.ultron_smart_island.model.InstalledAppsCatalog
import kotlin.concurrent.thread

/**
 * Seletor de aplicativos instalados com busca, filtros por categoria, ações em lote
 * e pré-visualização por aplicativo.
 */
object InstalledAppsPickerDialog {

    private class AppRowHolder(
        val container: LinearLayout,
        val icon: ImageView,
        val title: TextView,
        val subtitle: TextView,
        val testBtn: TextView?,
        val check: CheckBox,
    )

    fun show(
        context: Context,
        title: String,
        subtitle: String,
        initialSelected: List<String>,
        maxSelection: Int? = null,
        onTestApp: ((InstalledAppEntry, isSelected: Boolean) -> Unit)? = null,
        onSave: (List<String>) -> Unit,
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val selected = linkedSetOf<String>().apply { addAll(initialSelected) }
        var allApps: List<InstalledAppEntry> = emptyList()
        var filteredApps: List<InstalledAppEntry> = emptyList()
        var activeCategory = AppCategory.ALL
        var searchQuery = ""

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(context.getColor(R.color.ultron_surface))
            setPadding(dp(16), dp(16), dp(16), dp(10))
        }

        root.addView(TextView(context).apply {
            text = title
            setTextColor(context.getColor(R.color.ultron_text_primary))
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(context).apply {
            text = subtitle
            setTextColor(context.getColor(R.color.ultron_text_secondary))
            textSize = 12f
            setPadding(0, dp(4), 0, dp(10))
        })

        val searchBox = EditText(context).apply {
            hint = "Buscar por nome ou pacote"
            setTextColor(context.getColor(R.color.ultron_text_primary))
            setHintTextColor(context.getColor(R.color.ultron_text_tertiary))
            textSize = 13f
            setSingleLine(true)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(context.getColor(R.color.ultron_surface_elevated))
                setStroke(dp(1), context.getColor(R.color.ultron_border))
            }
        }
        root.addView(searchBox)

        val categoryButtons = LinkedHashMap<AppCategory, MaterialButton>()
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8), 0, dp(4))
        }
        val catRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        fun styleChip(btn: MaterialButton, isSelected: Boolean) {
            val crimson = context.getColor(R.color.ultron_crimson)
            if (isSelected) {
                btn.backgroundTintList = ColorStateList.valueOf(
                    Color.argb(38, Color.red(crimson), Color.green(crimson), Color.blue(crimson)),
                )
                btn.strokeColor = ColorStateList.valueOf(crimson)
                btn.setTextColor(context.getColor(R.color.ultron_text_primary))
            } else {
                btn.backgroundTintList =
                    ColorStateList.valueOf(context.getColor(R.color.ultron_surface_elevated))
                btn.strokeColor = ColorStateList.valueOf(context.getColor(R.color.ultron_border))
                btn.setTextColor(context.getColor(R.color.ultron_text_secondary))
            }
        }

        val countLabel = TextView(context).apply {
            setTextColor(context.getColor(R.color.ultron_text_secondary))
            textSize = 11.5f
            fontFeatureSettings = "tnum"
            setPadding(0, dp(4), 0, dp(6))
        }

        val emptyLabel = TextView(context).apply {
            text = "Nenhum app encontrado para este filtro."
            setTextColor(context.getColor(R.color.ultron_text_secondary))
            textSize = 12.5f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(28), dp(12), dp(28))
            visibility = View.GONE
        }

        val listView = ListView(context).apply {
            dividerHeight = dp(6)
            divider = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(310),
            )
            visibility = View.GONE
        }

        val loadingBar = ProgressBar(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(28)
                bottomMargin = dp(28)
            }
        }

        var saveBtn: MaterialButton? = null

        fun refreshCounterAndSelection() {
            val maxSuffix = if (maxSelection != null) " / máx. $maxSelection" else ""
            countLabel.text =
                "Selecionados: ${selected.size}$maxSuffix · Exibindo ${filteredApps.size} de ${allApps.size} apps"
            saveBtn?.text = "Salvar (${selected.size})"
        }

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filteredApps.size
            override fun getItem(position: Int): InstalledAppEntry = filteredApps[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val holder: AppRowHolder
                val rowView: View
                if (convertView == null) {
                    val container = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                    }
                    val iconView = ImageView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                            marginEnd = dp(10)
                        }
                    }
                    val texts = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f,
                        )
                    }
                    val titleTv = TextView(context).apply {
                        setTextColor(context.getColor(R.color.ultron_text_primary))
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    val subTv = TextView(context).apply {
                        setTextColor(context.getColor(R.color.ultron_text_secondary))
                        textSize = 10.5f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    texts.addView(titleTv)
                    texts.addView(subTv)

                    val testBtnView = if (onTestApp != null) {
                        TextView(context).apply {
                            text = "Testar"
                            setTextColor(context.getColor(R.color.ultron_text_primary))
                            textSize = 11f
                            setPadding(dp(9), dp(4), dp(9), dp(4))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ).apply {
                                marginEnd = dp(6)
                            }
                            background = GradientDrawable().apply {
                                cornerRadius = dp(7).toFloat()
                                setColor(Color.parseColor("#24242D"))
                                setStroke(dp(1), context.getColor(R.color.ultron_border))
                            }
                        }
                    } else {
                        null
                    }

                    val check = CheckBox(context).apply {
                        isFocusable = false
                        isClickable = false
                        buttonTintList = ColorStateList.valueOf(context.getColor(R.color.ultron_crimson))
                    }

                    container.addView(iconView)
                    container.addView(texts)
                    if (testBtnView != null) {
                        container.addView(testBtnView)
                    }
                    container.addView(check)

                    holder = AppRowHolder(container, iconView, titleTv, subTv, testBtnView, check)
                    container.tag = holder
                    rowView = container
                } else {
                    rowView = convertView
                    holder = convertView.tag as AppRowHolder
                }

                val entry = filteredApps[position]
                val isSelected = selected.contains(entry.packageName)

                holder.container.background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(context.getColor(R.color.ultron_surface_elevated))
                    setStroke(
                        dp(1),
                        if (isSelected) {
                            context.getColor(R.color.ultron_crimson)
                        } else {
                            context.getColor(R.color.ultron_border)
                        },
                    )
                }

                if (entry.icon != null) {
                    holder.icon.setImageDrawable(entry.icon)
                } else {
                    holder.icon.setImageDrawable(null)
                }
                holder.title.text = entry.label
                holder.subtitle.text = "${entry.category.label} · ${entry.packageName}"
                holder.check.isChecked = isSelected

                holder.testBtn?.setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onTestApp?.invoke(entry, selected.contains(entry.packageName))
                }

                holder.container.setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (selected.contains(entry.packageName)) {
                        selected.remove(entry.packageName)
                    } else if (maxSelection == null || selected.size < maxSelection) {
                        selected.add(entry.packageName)
                    } else {
                        Toast.makeText(
                            context,
                            "Limite de $maxSelection apps atingido.",
                            Toast.LENGTH_SHORT,
                        ).show()
                        return@setOnClickListener
                    }
                    notifyDataSetChanged()
                    refreshCounterAndSelection()
                }
                return rowView
            }
        }
        listView.adapter = adapter

        fun applyFilter() {
            filteredApps = InstalledAppsCatalog.filterApps(allApps, searchQuery, activeCategory)
            adapter.notifyDataSetChanged()
            refreshCounterAndSelection()
            if (loadingBar.visibility == View.GONE) {
                val isEmpty = filteredApps.isEmpty()
                emptyLabel.visibility = if (isEmpty) View.VISIBLE else View.GONE
                listView.visibility = if (isEmpty) View.GONE else View.VISIBLE
            }
        }

        for (cat in AppCategory.entries) {
            val btn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = cat.label
                textSize = 11f
                cornerRadius = dp(8)
                insetTop = 0
                insetBottom = 0
                minHeight = dp(32)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    activeCategory = cat
                    categoryButtons.forEach { (c, b) -> styleChip(b, c == activeCategory) }
                    applyFilter()
                }
            }
            categoryButtons[cat] = btn
            styleChip(btn, cat == activeCategory)
            catRow.addView(btn)
        }
        catScroll.addView(catRow)
        root.addView(catScroll)

        val bulkRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
        }
        fun bulkBtn(label: String, onClick: () -> Unit): MaterialButton {
            return MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = label
                textSize = 11f
                cornerRadius = dp(8)
                insetTop = 0
                insetBottom = 0
                minHeight = dp(34)
                setPadding(dp(6), dp(4), dp(6), dp(4))
                setTextColor(context.getColor(R.color.ultron_text_primary))
                strokeColor = ColorStateList.valueOf(context.getColor(R.color.ultron_border))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { onClick() }
            }
        }

        val addBanksBtn = bulkBtn("+ Bancos") {
            for (pkg in InstalledAppsCatalog.bankPackages(allApps)) {
                if (maxSelection == null || selected.size < maxSelection) selected.add(pkg)
            }
            adapter.notifyDataSetChanged()
            refreshCounterAndSelection()
        }
        val addMediaBtn = bulkBtn("+ Jogos e vídeos") {
            for (pkg in InstalledAppsCatalog.mediaGamePackages(allApps)) {
                if (maxSelection == null || selected.size < maxSelection) selected.add(pkg)
            }
            adapter.notifyDataSetChanged()
            refreshCounterAndSelection()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
        }
        val clearBtn = bulkBtn("Limpar") {
            selected.clear()
            adapter.notifyDataSetChanged()
            refreshCounterAndSelection()
        }
        bulkRow.addView(addBanksBtn)
        bulkRow.addView(addMediaBtn)
        bulkRow.addView(clearBtn)
        root.addView(bulkRow)

        root.addView(countLabel)
        root.addView(loadingBar)
        root.addView(emptyLabel)
        root.addView(listView)

        searchBox.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                    searchQuery = s?.toString().orEmpty()
                    applyFilter()
                }

                override fun afterTextChanged(s: Editable?) {}
            },
        )

        val dialog = AlertDialog.Builder(context)
            .setView(root)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar (${selected.size})") { _, _ ->
                onSave(selected.toList())
            }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(
                GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(context.getColor(R.color.ultron_surface))
                    setStroke(dp(1), context.getColor(R.color.ultron_border))
                },
            )
            saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE) as? MaterialButton
            saveBtn?.apply {
                text = "Salvar (${selected.size})"
                setTextColor(context.getColor(R.color.ultron_crimson))
            }
            (dialog.getButton(AlertDialog.BUTTON_NEGATIVE) as? MaterialButton)
                ?.setTextColor(context.getColor(R.color.ultron_text_secondary))
        }
        dialog.show()

        val mainHandler = Handler(Looper.getMainLooper())
        thread {
            val loaded = InstalledAppsCatalog.loadInstalledApps(context)
            mainHandler.post {
                allApps = loaded
                loadingBar.visibility = View.GONE
                applyFilter()
            }
        }
    }
}
