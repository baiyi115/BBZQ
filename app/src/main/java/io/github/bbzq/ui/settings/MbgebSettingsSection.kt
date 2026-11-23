package io.github.bbzq.ui.settings

import android.view.View
import io.github.bbzq.ModuleSettings
import io.github.bbzq.R

/**
 * 移植自 Make Bilibili Great Than Ever Before 的功能。
 *
 * 单独成栏目，便于整批取用与取舍；上游合并时这一块也是连续且互不相交的改动。
 * 各开关的取舍理由写在对应 hook 类的注释里，面向用户的行只说明它有什么用。
 */
internal fun SettingsContentFactory.powerSaveRows(): List<View> = listOf(
    createSwitchRow(
        context.getString(R.string.power_save_enabled_title),
        context.getString(R.string.power_save_enabled_summary),
        ModuleSettings.KEY_POWER_SAVE_ENABLED,
        false,
    ),
)

internal fun SettingsContentFactory.mbgebRows(): List<View> = listOf(
    createInfoRow(
        context.getString(R.string.mbgeb_about_title),
        context.getString(R.string.mbgeb_about_summary),
    ),
    createSwitchRow(
        context.getString(R.string.mbgeb_p2p_disable_title),
        context.getString(R.string.mbgeb_p2p_disable_summary),
        ModuleSettings.KEY_P2P_DISABLE_ENABLED,
        false,
    ),
    createSwitchRow(
        context.getString(R.string.mbgeb_prefer_hardware_decoder_title),
        context.getString(R.string.mbgeb_prefer_hardware_decoder_summary),
        ModuleSettings.KEY_PREFER_HARDWARE_DECODER_ENABLED,
        false,
    ),
    createSwitchRow(
        context.getString(R.string.mbgeb_parallel_download_title),
        context.getString(R.string.mbgeb_parallel_download_summary),
        ModuleSettings.KEY_PARALLEL_DOWNLOAD_ENABLED,
        false,
    ),
    createSwitchRow(
        context.getString(R.string.mbgeb_live_original_quality_title),
        context.getString(R.string.mbgeb_live_original_quality_summary),
        ModuleSettings.KEY_LIVE_ORIGINAL_QUALITY_ENABLED,
        false,
    ),
    createSwitchRow(
        context.getString(R.string.mbgeb_live_backup_url_title),
        context.getString(R.string.mbgeb_live_backup_url_summary),
        ModuleSettings.KEY_LIVE_BACKUP_URL_ENABLED,
        false,
    ),
)
