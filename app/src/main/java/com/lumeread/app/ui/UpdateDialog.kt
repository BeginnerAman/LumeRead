package com.lumeread.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.lumeread.app.BuildConfig
import com.lumeread.app.R
import com.lumeread.app.databinding.DialogGlassUpdateBinding
import com.lumeread.app.update.GitHubUpdater
import com.lumeread.app.update.RemoteVersionInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Apple-style frosted-glass in-app update dialog matching LumeRead's native theme.
 */
object UpdateDialog {

    fun show(
        context: Context,
        scope: CoroutineScope,
        updater: GitHubUpdater,
        info: RemoteVersionInfo
    ) {
        val binding = DialogGlassUpdateBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_LumeRead_GlassDialog)
        dialog.setContentView(binding.root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val margin = (24 * context.resources.displayMetrics.density).toInt()
            val width = (context.resources.displayMetrics.widthPixels - margin * 2)
                .coerceAtMost((440 * context.resources.displayMetrics.density).toInt())
            setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }

        binding.tvVersionPill.text = "v${BuildConfig.VERSION_NAME} → v${info.versionName}"
        binding.tvChangelog.text = info.changelog.ifBlank {
            "Performance improvements and bug fixes."
        }

        var downloadJob: Job? = null
        var readyToInstall = updater.hasVerifiedApk(info)
        binding.btnAction.text = if (readyToInstall) "Install" else "Update"

        fun triggerInstall() {
            if (!updater.canInstallPackages()) {
                Toast.makeText(
                    context,
                    "Allow 'Install unknown apps' for LumeRead, then tap Install.",
                    Toast.LENGTH_LONG
                ).show()
                updater.launchInstallPermissionSettings(context)
                return
            }
            val started = updater.launchInstaller(context, info)
            if (started) {
                dialog.dismiss()
            } else {
                Toast.makeText(context, "Could not launch installer.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnLater.setOnClickListener {
            downloadJob?.cancel()
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            downloadJob?.cancel()
        }

        binding.btnAction.setOnClickListener {
            if (readyToInstall) {
                triggerInstall()
                return@setOnClickListener
            }
            if (downloadJob?.isActive == true) return@setOnClickListener

            binding.progressGroup.visibility = View.VISIBLE
            binding.progressDownload.progress = 0
            binding.tvDownloadStatus.text = "Downloading update…"
            binding.btnAction.isEnabled = false
            binding.btnAction.alpha = 0.6f
            binding.btnAction.text = "Downloading"

            downloadJob = scope.launch {
                val res = updater.downloadUpdate(info) { pct ->
                    binding.root.post {
                        binding.progressDownload.progress = pct
                        binding.tvDownloadStatus.text = if (pct >= 100) {
                            "Verifying package…"
                        } else {
                            "Downloading… $pct%"
                        }
                    }
                }
                binding.btnAction.isEnabled = true
                binding.btnAction.alpha = 1f

                res.onSuccess {
                    readyToInstall = true
                    binding.progressDownload.progress = 100
                    binding.tvDownloadStatus.text = "Verified & ready to install."
                    binding.btnAction.text = "Install"
                    triggerInstall()
                }.onFailure { err ->
                    binding.tvDownloadStatus.text = err.localizedMessage ?: "Download failed."
                    binding.btnAction.text = "Retry"
                }
            }
        }

        dialog.show()
    }
}
