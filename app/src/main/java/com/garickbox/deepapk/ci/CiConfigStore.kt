package com.garickbox.deepapk.ci

import android.content.Context
import com.garickbox.deepapk.ProjectFs

data class CiConfig(
    val manualRepo: String = "",
    val branch: String = "main",
    val githubToken: String = "",
    val termuxDir: String = "~/deep2run"
)

object CiConfigStore {
    private const val PREF = "deep2run_ci_config"
    const val SELF_REPO = "Garickbox/deep3run"

    fun load(ctx: Context): CiConfig {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return CiConfig(
            manualRepo = p.getString("manual_repo", "").orEmpty(),
            branch = p.getString("branch", "main").orEmpty().ifBlank { "main" },
            githubToken = p.getString("github_token", "").orEmpty(),
            termuxDir = p.getString("termux_dir", "~/deep2run").orEmpty().ifBlank { "~/deep2run" }
        )
    }

    fun save(ctx: Context, cfg: CiConfig) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("manual_repo", CiLogTrimmer.extractOwnerRepo(cfg.manualRepo).orEmpty())
            .putString("branch", cfg.branch.trim().ifBlank { "main" })
            .putString("github_token", cfg.githubToken.trim())
            .putString("termux_dir", CiLogTrimmer.sanitizeTermuxDir(cfg.termuxDir))
            .apply()
    }

    fun detectSafRepo(ctx: Context): String? {
        if (!ProjectFs.isReady(ctx)) return null
        val gitCfg = ProjectFs.readRelFile(ctx, ".git/config") ?: return null
        return CiLogTrimmer.parseGitRemoteRepo(gitCfg)
    }

    fun resolveActiveRepo(ctx: Context, explicit: String = ""): Pair<String, String> {
        val cleanExplicit = CiLogTrimmer.extractOwnerRepo(explicit)
        if (!cleanExplicit.isNullOrBlank()) return cleanExplicit to "явно"
        val cfg = load(ctx)
        val safRepo = detectSafRepo(ctx)
        if (!safRepo.isNullOrBlank()) return safRepo to "SAF .git/config"
        if (cfg.manualRepo.isNotBlank()) return cfg.manualRepo to "настройки CI"
        return SELF_REPO to "deep3run (по умолч.)"
    }

    fun resolveTermuxDir(ctx: Context): String {
        val cfg = load(ctx)
        val safLabel = ProjectFs.getLabel(ctx).trim()
        return if (cfg.termuxDir == "~/deep2run" && safLabel.isNotBlank() && safLabel != "deep2run") {
            "~/${safLabel.replace(" ", "_")}"
        } else {
            cfg.termuxDir
        }
    }
}
