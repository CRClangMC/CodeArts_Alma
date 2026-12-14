package com.alma.ui

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.alma.R
import com.alma.databinding.ActivityReminderBinding
import com.alma.ui.common.ElderTheme
import com.alma.viewmodel.ReminderViewModel

/** 守常页：温和关怀卡片列表、已读回执（spec 5.3）。 */
class ReminderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReminderBinding
    private val viewModel: ReminderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReminderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel.loadNotifications(
            onDone = { items ->
                runOnUiThread { render(items.map { it.summary to it.notificationId }) }
            },
            onError = { message ->
                runOnUiThread {
                    binding.emptyText.text = message
                    binding.emptyText.visibility = View.VISIBLE
                }
            }
        )
    }

    private fun render(items: List<Pair<String, String>>) {
        binding.cardContainer.removeAllViews()
        if (items.isEmpty()) {
            binding.emptyText.visibility = View.VISIBLE
            return
        }
        binding.emptyText.visibility = View.GONE
        val margin = ElderTheme.dpToPx(this, 8)
        items.forEach { (summary, id) ->
            val card = TextView(this)
            card.text = summary
            card.textSize = ElderTheme.BODY_SP
            card.setPadding(margin * 2, margin * 2, margin * 2, margin * 2)
            card.setBackgroundResource(R.drawable.bg_card)
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.setMargins(0, margin, 0, margin)
            card.layoutParams = params
            card.setOnClickListener {
                viewModel.ack(id)
                card.visibility = View.GONE
            }
            binding.cardContainer.addView(card)
        }
    }
}