package com.jarvis.assistant.ui.settings

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.ActivityHandsFreeBinding
import com.jarvis.assistant.ui.permission.PermissionActivity
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager

class HandsFreeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHandsFreeBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityHandsFreeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root); com.jarvis.assistant.ui.glass.LiquidGlass.installBackdrop(binding.root, withBase = true); com.jarvis.assistant.ui.glass.LiquidGlass.glassify(binding.root)
        // Readable label ink on the accent fill for every theme, including Venom (white accent).
        val accentInk = ThemeManager.accentInk()
        binding.btnToggleAccessibility.setTextColor(accentInk)
        binding.btnOpenAccessibilitySettings.setTextColor(accentInk)

        setupListeners()
        binding.switchAmbientContext.isChecked = (application as com.jarvis.assistant.JarvisApp).preferences.isAmbientContextEnabled
    }

    override fun onResume() {
        super.onResume()
        updateServiceStatus()
        binding.switchAmbientContext.isChecked = (application as com.jarvis.assistant.JarvisApp).preferences.isAmbientContextEnabled
    }

    private fun setupListeners() {
        binding.switchAmbientContext.setOnCheckedChangeListener { _, enabled ->
            val app = application as com.jarvis.assistant.JarvisApp
            app.preferences.isAmbientContextEnabled = enabled
            com.jarvis.assistant.background.JarvisConversationService.refreshAmbientContextMode()
            Toast.makeText(this, if (enabled) "Local conversation context enabled" else "Local conversation context paused", Toast.LENGTH_SHORT).show()
        }

        binding.btnClearAmbientContext.setOnClickListener {
            com.jarvis.assistant.background.JarvisConversationService.clearAmbientContext()
            Toast.makeText(this, "Recent conversation context cleared", Toast.LENGTH_SHORT).show()
        }

        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnToggleAccessibility.setOnClickListener {
            PermissionHelper.openAccessibilitySettings(this)
        }

        binding.btnOpenAccessibilitySettings.setOnClickListener {
            PermissionHelper.openAccessibilitySettings(this)
        }

        binding.btnOpenAllPermissions.setOnClickListener {
            startActivity(Intent(this, PermissionActivity::class.java))
        }

        binding.btnConfigureApi.setOnClickListener {
            startActivity(Intent(this, ApiConnectionActivity::class.java))
        }

        binding.btnHandsFreeOfficialTelegram.setOnClickListener {
            openUrl("https://t.me/sukantcodesbycreator")
        }

        binding.btnHandsFreeDiscussion.setOnClickListener {
            openUrl("https://t.me/sukantcodesbycreator")
        }

        binding.btnHandsFreeInstagram.setOnClickListener {
            openUrl("https://www.instagram.com/___itz__sukanta__?vrfl=bzg3djZ5MDh3NmY2")
        }

        binding.tvFooterHandsFree.setOnClickListener {
            openUrl("https://www.youtube.com/@Sukant_Codes")
        }
    }

    /** Keeps a status hue readable on the active theme surface. */
    private fun statusInk(color: Int): Int =
        com.jarvis.assistant.ui.chat.ChatThemeColors.readableOnBase(this, color)

    private fun updateServiceStatus() {
        val isEnabled = PermissionHelper.isAccessibilityServiceEnabled(this)
        if (isEnabled) {
            val okInk = statusInk(ThemeManager.getThemeSuccessColor())
            binding.dotAccessibilityStatus.backgroundTintList = ColorStateList.valueOf(okInk)
            binding.tvAccessibilityStatus.text = "HANDS-FREE SERVICE: ACTIVE"
            binding.tvAccessibilityStatus.setTextColor(okInk)
            binding.btnToggleAccessibility.text = "Accessibility Service is Active"
        } else {
            val offInk = statusInk(com.jarvis.assistant.ui.chat.ChatThemeColors.error(this))
            binding.dotAccessibilityStatus.backgroundTintList = ColorStateList.valueOf(offInk)
            binding.tvAccessibilityStatus.text = "SERVICE DISABLED • TAP TO ENABLE"
            binding.tvAccessibilityStatus.setTextColor(offInk)
            binding.btnToggleAccessibility.text = "Enable Accessibility Service"
        }
    }

    private fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open link", Toast.LENGTH_SHORT).show()
        }
    }
}
