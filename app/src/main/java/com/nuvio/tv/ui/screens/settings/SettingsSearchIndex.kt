package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import com.nuvio.tv.R

/** Some pages hold other rows in the essential mode of the app. */
internal enum class SettingsSearchMode { ANY, ADVANCED, ESSENTIAL }

/**
 * One setting the search can find.
 *
 * [row] is the title of the row to stop on: the setting's own row, the row whose dialog holds the setting, or null
 * when opening the page is all there is to do. [section] is the title of the group that has to be open for it.
 */
internal data class SettingsSearchEntry(
    @param:StringRes val title: Int,
    @param:StringRes val description: Int?,
    @param:StringRes val row: Int?,
    @param:StringRes val section: Int?,
    val category: SettingsCategory,
    val integration: IntegrationSettingsSection?,
    val mode: SettingsSearchMode
)

private class SettingsSearchIndexBuilder {
    val entries = mutableListOf<SettingsSearchEntry>()

    fun category(category: SettingsCategory, @StringRes title: Int, @StringRes description: Int? = null) {
        entries += SettingsSearchEntry(title, description, null, null, category, null, SettingsSearchMode.ANY)
    }

    fun page(
        category: SettingsCategory,
        integration: IntegrationSettingsSection? = null,
        @StringRes section: Int? = null,
        mode: SettingsSearchMode = SettingsSearchMode.ANY,
        rows: Page.() -> Unit
    ) {
        if (section != null) {
            entries += SettingsSearchEntry(section, null, section, section, category, integration, mode)
        }
        Page(category, integration, section, mode).rows()
    }

    inner class Page(
        private val category: SettingsCategory,
        private val integration: IntegrationSettingsSection?,
        private val section: Int?,
        private val mode: SettingsSearchMode
    ) {
        fun entry(@StringRes title: Int, @StringRes description: Int? = null, @StringRes row: Int? = title) {
            // A group named like its first row is one result, not two.
            if (title == section) return
            entries += SettingsSearchEntry(title, description, row, section, category, integration, mode)
        }
    }
}

/**
 * Every setting by its row title. A new row is added here with the title it shows on screen; a row that is hidden
 * at the moment (its feature is off) still leads to its group.
 */
internal val settingsSearchIndex: List<SettingsSearchEntry> = SettingsSearchIndexBuilder().apply {
    category(SettingsCategory.SHONTI, R.string.shonti_group_title, R.string.shonti_group_description)
    category(SettingsCategory.ACCOUNT, R.string.settings_account, R.string.settings_account_section_subtitle)
    category(SettingsCategory.PROFILES, R.string.settings_profiles)
    category(SettingsCategory.WATCH_PARTY, R.string.party_title)
    category(SettingsCategory.APPEARANCE, R.string.appearance_title, R.string.appearance_subtitle)
    category(SettingsCategory.LAYOUT, R.string.settings_layout, R.string.layout_subtitle)
    category(SettingsCategory.CONTENT_DISCOVERY, R.string.settings_content_discovery, R.string.settings_content_discovery_subtitle)
    category(SettingsCategory.PLAYBACK, R.string.settings_playback)
    category(SettingsCategory.NUVIO_RESHAPED, R.string.settings_nuvio_reshaped, R.string.settings_nuvio_reshaped_description)
    category(SettingsCategory.INTEGRATION, R.string.settings_integration, R.string.settings_integrations_section_subtitle)
    category(SettingsCategory.TRACKING, R.string.settings_tracking_title)
    category(SettingsCategory.ADVANCED, R.string.settings_advanced, R.string.settings_advanced_subtitle)
    category(SettingsCategory.ABOUT, R.string.about_title)
    page(SettingsCategory.INTEGRATION) {
        entry(R.string.debrid_title, R.string.settings_debrid_subtitle)
        entry(R.string.usenet_title, R.string.settings_usenet_subtitle)
        entry(R.string.mdblist_title, R.string.settings_mdblist_subtitle)
    }
    page(SettingsCategory.SHONTI) {
        entry(R.string.shonti_install_account_title, R.string.shonti_install_account_description)
        entry(R.string.shonti_build_title)
        entry(R.string.shonti_debrid_connect_title)
        entry(R.string.shonti_torbox_signup_title, R.string.shonti_torbox_signup_description)
        entry(R.string.shonti_debrid_disconnect_title, R.string.shonti_debrid_disconnect_description)
        entry(R.string.shonti_anime_title, R.string.shonti_anime_description)
        entry(R.string.shonti_meta_english_title, R.string.shonti_meta_english_description)
        entry(R.string.shonti_catalog_he_title, R.string.shonti_catalog_he_description)
        entry(R.string.shonti_send_log_title, R.string.shonti_send_log_description)
        entry(R.string.shonti_gemini_title)
        entry(R.string.shonti_gemini_disconnect_title, R.string.shonti_gemini_disconnect_description)
        entry(R.string.shonti_share_profiles_title, R.string.shonti_share_profiles_description)
        entry(R.string.shonti_live_subs_title, R.string.shonti_live_subs_description)
        entry(R.string.shonti_live_dub_title, R.string.shonti_live_dub_description)
        entry(R.string.shonti_live_dub_voice_title, R.string.shonti_live_dub_voice_description)
        entry(R.string.shonti_live_dub_sync_title, R.string.shonti_live_dub_sync_description)
        entry(R.string.shonti_live_dub_sync_trim_title, R.string.shonti_live_dub_sync_trim_description)
        entry(R.string.shonti_home_clock_title, R.string.shonti_home_clock_description)
        entry(R.string.shonti_live_now_setting_title, R.string.shonti_live_now_setting_description)
        entry(R.string.shonti_home_card_title, R.string.shonti_home_card_description)
        entry(R.string.shonti_cinema_mode_title, R.string.shonti_cinema_mode_description)
        entry(R.string.shonti_folder_carousel_title, R.string.shonti_folder_carousel_description)
        entry(R.string.shonti_wiki_cast_title, R.string.shonti_wiki_cast_description)
        entry(R.string.shonti_hebrew_first_title, R.string.shonti_hebrew_first_description)
        entry(R.string.shonti_dns_title, R.string.shonti_dns_description)
        entry(R.string.shonti_autoplay_title, R.string.shonti_autoplay_description)
        entry(R.string.shonti_home_weather_title, R.string.shonti_home_weather_description)
        entry(R.string.shonti_sports_title, R.string.shonti_sports_setting_description)
        entry(R.string.shonti_kids_title, R.string.shonti_kids_main_hint)
        entry(R.string.shonti_launcher_toggle, R.string.shonti_launcher_toggle_on)
        entry(R.string.shonti_phone_setup_title, R.string.shonti_phone_setup_row_hint)
        entry(R.string.shonti_launcher_open_installer, R.string.shonti_launcher_open_installer_hint)
        entry(R.string.shonti_launcher_open_accessibility, R.string.shonti_launcher_open_accessibility_hint)
        entry(R.string.shonti_launcher_choose_home_app, R.string.shonti_launcher_choose_home_app_hint)
        entry(R.string.shonti_launcher_apps_row_toggle, R.string.shonti_launcher_apps_row_toggle_hint)
        entry(R.string.shonti_telegram_title)
        entry(R.string.shonti_telegram_disconnect_title, R.string.shonti_telegram_disconnect_description)
        entry(R.string.shonti_tgseries_title)
        entry(R.string.shonti_tglive_title, R.string.shonti_tglive_subtitle)
        entry(R.string.shonti_tglive_auto_title, R.string.shonti_tglive_auto_subtitle)
        entry(R.string.shonti_tglive_pick_title)
        entry(R.string.shonti_storage_title)
        entry(R.string.shonti_storage_breakdown_title, R.string.shonti_storage_breakdown_description)
        entry(R.string.shonti_device_status_title)
        entry(R.string.shonti_memory_free_title, R.string.shonti_memory_free_description)
        entry(R.string.shonti_device_filter_title, R.string.shonti_device_filter_description)
        entry(R.string.shonti_max_quality_title, R.string.shonti_max_quality_description)
        entry(R.string.shonti_sources_setting, R.string.shonti_sources_setting_sub)
        entry(R.string.shonti_device_support_title, R.string.shonti_device_support_description)
        entry(R.string.shonti_reset_title, R.string.shonti_reset_description)
        entry(R.string.shonti_rewind_after_pause_title)
    }
    page(SettingsCategory.PROFILES) {
        entry(R.string.profile_manage_button)
    }
    page(SettingsCategory.APPEARANCE) {
        entry(R.string.appearance_amoled_mode, R.string.appearance_amoled_mode_subtitle)
        entry(R.string.appearance_amoled_surfaces_mode, R.string.appearance_amoled_surfaces_mode_subtitle)
        entry(R.string.appearance_app_icon_and_banner, R.string.appearance_app_icon_and_banner_subtitle)
        entry(R.string.appearance_font, R.string.appearance_font_subtitle)
        entry(R.string.appearance_language, R.string.appearance_language_subtitle)
        entry(R.string.ambient_mode_title, R.string.ambient_mode_enabled_subtitle)
        entry(R.string.ambient_mode_timeout, R.string.ambient_mode_timeout_subtitle)
        entry(R.string.ambient_mode_catalogs, R.string.ambient_mode_catalogs_subtitle)
        entry(R.string.appearance_color_theme, R.string.appearance_color_theme_subtitle, row = null)
        entry(R.string.appearance_settings_style, R.string.appearance_settings_style_subtitle, row = null)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_home) {
        entry(R.string.layout_fullscreen_hero_backdrop, R.string.layout_fullscreen_hero_backdrop_sub)
        entry(R.string.layout_classic_focus_gradient, R.string.layout_classic_focus_gradient_sub)
        entry(R.string.layout_show_hero, R.string.layout_show_hero_sub)
        entry(R.string.layout_background_mode, R.string.layout_background_mode_sub)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_content, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.layout_poster_labels, R.string.layout_modern_poster_labels_sub)
        entry(R.string.layout_addon_name, R.string.layout_addon_name_sub)
        entry(R.string.layout_catalog_type, R.string.layout_catalog_type_sub)
        entry(R.string.layout_hide_unreleased, R.string.layout_hide_unreleased_sub)
        entry(R.string.layout_overall_ratings, R.string.layout_overall_ratings_sub_on)
        entry(R.string.layout_hero_description_auto_scroll, R.string.layout_hero_description_auto_scroll_sub)
        entry(R.string.layout_show_discover, R.string.layout_show_discover_sub)
        entry(R.string.layout_discover_location_action)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_sidebar, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.layout_modern_sidebar, R.string.layout_modern_sidebar_sub)
        entry(R.string.layout_modern_sidebar_blur, R.string.layout_modern_sidebar_blur_sub)
        entry(R.string.layout_hide_floating_pill, R.string.layout_hide_floating_pill_sub)
        entry(R.string.layout_collapse_sidebar, R.string.layout_collapse_sidebar_sub)
        entry(R.string.layout_hide_calendar, R.string.layout_hide_calendar_sub)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_continue_watching, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.layout_cw_enabled, R.string.layout_cw_enabled_sub)
        entry(R.string.layout_use_episode_thumbnails_cw, R.string.layout_use_episode_thumbnails_cw_sub)
        entry(R.string.layout_use_episode_thumbnails_calendar, R.string.layout_use_episode_thumbnails_calendar_sub)
        entry(R.string.layout_blur_cw_next_up, R.string.layout_blur_cw_next_up_sub)
        entry(R.string.layout_blur_calendar, R.string.layout_blur_calendar_sub)
        entry(R.string.layout_next_up_furthest_episode, R.string.layout_next_up_furthest_episode_sub)
        entry(R.string.layout_show_unaired_next_up, R.string.layout_show_unaired_next_up_sub)
        entry(R.string.layout_show_premieres_in_cw, R.string.layout_show_premieres_in_cw_sub)
        entry(R.string.layout_cw_click_action, R.string.layout_cw_click_action_sub)
        entry(R.string.layout_cw_sort_mode, R.string.layout_cw_sort_mode_sub)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_focused, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.layout_expand_poster, R.string.layout_expand_poster_sub)
        entry(R.string.layout_expand_delay, R.string.layout_expand_delay_sub)
        entry(R.string.layout_autoplay_trailer, R.string.layout_autoplay_trailer_sub)
        entry(R.string.layout_autoplay_trailer_expanded, R.string.layout_autoplay_trailer_expanded_sub)
        entry(R.string.layout_trailer_muted, R.string.layout_trailer_muted_sub_preview)
        entry(R.string.layout_trailer_continue_in_details, R.string.layout_trailer_continue_in_details_sub)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_card_style, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.layout_landscape_posters, R.string.layout_landscape_posters_sub)
        entry(R.string.layout_always_show_landscape_clearlogo, R.string.layout_always_show_landscape_clearlogo_sub)
        entry(R.string.layout_show_library_badge, R.string.layout_show_library_badge_sub)
    }
    page(SettingsCategory.LAYOUT, section = R.string.settings_card_depth_title, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.settings_card_depth_enabled, R.string.settings_card_depth_description)
        entry(R.string.settings_card_depth_fine_tune, R.string.settings_card_depth_fine_tune_hint_tv)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_custom_poster_title, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.layout_custom_poster_qr)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_detail, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.layout_episode_options_overlay, R.string.layout_episode_options_overlay_sub)
        entry(R.string.random_episode_title, R.string.layout_random_episode_sub)
        entry(R.string.layout_season_posters, R.string.layout_season_posters_sub)
        entry(R.string.layout_blur_unwatched, R.string.layout_blur_unwatched_sub)
        entry(R.string.layout_episode_ratings, R.string.layout_episode_ratings_sub)
        entry(R.string.audio_autoplay_trailers, R.string.audio_autoplay_trailers_sub)
        entry(R.string.layout_trailer_play_in_background, R.string.layout_trailer_play_in_background_sub)
        entry(R.string.layout_trailer_pause_on_scroll, R.string.layout_trailer_pause_on_scroll_sub)
        entry(R.string.audio_trailer_delay)
        entry(R.string.layout_trailer_4k, R.string.layout_trailer_4k_sub)
        entry(R.string.layout_trailer_subtitles, R.string.layout_trailer_subtitles_sub)
        entry(R.string.layout_trailer_button, R.string.layout_trailer_button_sub)
        entry(R.string.layout_prefer_external_meta, R.string.layout_prefer_external_meta_sub)
        entry(R.string.layout_show_full_release_date, R.string.layout_show_full_release_date_sub)
        entry(R.string.layout_background_mode, R.string.layout_background_mode_sub)
    }
    page(SettingsCategory.LAYOUT, section = R.string.layout_section_streams, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.settings_stream_size_badges_title, R.string.settings_stream_size_badges_description)
        entry(R.string.settings_stream_badge_position_title)
        entry(R.string.settings_stream_badge_urls_title)
        entry(R.string.settings_stream_badges_in_player_title, R.string.settings_stream_badges_in_player_description)
        entry(R.string.settings_stream_player_badges_title)
        entry(R.string.settings_stream_addon_logo_title, R.string.settings_stream_addon_logo_description)
    }
    page(SettingsCategory.CONTENT_DISCOVERY) {
        entry(R.string.addon_title, R.string.settings_content_discovery_addons_list_subtitle)
        entry(R.string.settings_media_servers, R.string.settings_media_servers_subtitle)
    }
    page(SettingsCategory.CONTENT_DISCOVERY, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.plugin_title, R.string.settings_content_discovery_plugins_subtitle)
        entry(R.string.addon_reorder_title, R.string.addon_reorder_subtitle)
        entry(R.string.collections_card_title, R.string.collections_card_subtitle)
    }
    page(SettingsCategory.PLAYBACK, mode = SettingsSearchMode.ESSENTIAL) {
        entry(R.string.essential_stream_selection, R.string.essential_stream_selection_subtitle)
        entry(R.string.essential_autoplay_next_episode, R.string.essential_autoplay_next_episode_subtitle)
        entry(R.string.autoplay_post_play_recommendations, R.string.autoplay_post_play_recommendations_sub)
        entry(R.string.essential_p2p_streams, R.string.essential_p2p_streams_subtitle)
        entry(R.string.essential_subtitle_language, R.string.essential_subtitle_language_subtitle)
        entry(R.string.sub_use_forced_subtitles, R.string.sub_use_forced_subtitles_desc)
        entry(R.string.essential_audio_language, R.string.essential_audio_language_subtitle)
        entry(R.string.audio_decoder_priority, R.string.audio_decoder_controls)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.playback_section_player_title, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.playback_default_player)
        entry(R.string.playback_internal_player_engine)
        entry(R.string.playback_auto_switch_internal_player_on_error, R.string.playback_auto_switch_internal_player_on_error_sub)
        entry(R.string.playback_release_decoder_on_background, R.string.playback_release_decoder_on_background_sub)
        entry(R.string.playback_external_forward_subtitles, R.string.playback_external_forward_subtitles_sub)
        entry(R.string.playback_external_send_skip_segments, R.string.playback_external_send_skip_segments_sub)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.playback_section_stream_selection, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.autoplay_stream_selection)
        entry(R.string.autoplay_regex_title)
        entry(R.string.ranked_regex_title)
        entry(R.string.autoplay_fallback_next_source, R.string.autoplay_fallback_next_source_sub)
        entry(R.string.autoplay_fallback_max_sources, R.string.autoplay_fallback_max_sources_sub)
        entry(R.string.autoplay_fallback_startup_timeout, R.string.autoplay_fallback_startup_timeout_sub)
        entry(R.string.autoplay_scope)
        entry(R.string.autoplay_allowed_addons)
        entry(R.string.autoplay_allowed_plugins)
        entry(R.string.autoplay_timeout_title, R.string.autoplay_timeout_sub)
        entry(R.string.autoplay_preload_next_episode, R.string.autoplay_preload_next_episode_sub)
        entry(R.string.autoplay_reuse_last_link, R.string.autoplay_reuse_last_link_sub)
        entry(R.string.autoplay_last_link_cache)
        entry(R.string.shonti_debrid_plays_now_title)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.playback_section_up_next, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.autoplay_next_episode, R.string.autoplay_next_episode_sub)
        entry(R.string.autoplay_next_episode_fallback, R.string.autoplay_next_episode_fallback_sub)
        entry(R.string.autoplay_threshold_mode)
        entry(R.string.autoplay_threshold_pct_title, R.string.autoplay_threshold_pct_sub)
        entry(R.string.autoplay_threshold_min_title, R.string.autoplay_threshold_pct_sub)
        entry(R.string.still_watching_setting_title, R.string.still_watching_setting_sub)
        entry(R.string.still_watching_threshold_title, R.string.still_watching_threshold_sub)
        entry(R.string.autoplay_prefer_binge_group, R.string.autoplay_prefer_binge_group_sub)
        entry(R.string.autoplay_reuse_binge_group, R.string.autoplay_reuse_binge_group_sub)
        entry(R.string.autoplay_post_play_recommendations, R.string.autoplay_post_play_recommendations_sub)
        entry(R.string.autoplay_post_play_movie_threshold, R.string.autoplay_post_play_movie_threshold_sub)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.playback_section_skip, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.playback_skip_intro, R.string.playback_skip_intro_sub)
        entry(R.string.auto_skip_intro, R.string.auto_skip_intro_sub)
        entry(R.string.auto_skip_recap, R.string.auto_skip_recap_sub)
        entry(R.string.auto_skip_outro, R.string.auto_skip_outro_sub)
        entry(R.string.auto_skip_movie_credits, R.string.auto_skip_movie_credits_sub)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.playback_section_interface, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.playback_loading_overlay)
        entry(R.string.playback_show_loading_status)
        entry(R.string.playback_pause_overlay, R.string.playback_pause_overlay_sub)
        entry(R.string.playback_osd_clock, R.string.playback_show_clock_sub)
        entry(R.string.playback_parental_guide, R.string.playback_parental_guide_sub)
        entry(R.string.playback_exo_chapters_title, R.string.playback_exo_chapters_sub)
        entry(R.string.playback_chapter_title_title, R.string.playback_chapter_title_sub)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.audio_section, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.audio_preferred_lang)
        entry(R.string.sub_secondary_lang)
        entry(R.string.audio_skip_silence, R.string.audio_skip_silence_sub)
        entry(R.string.audio_night_mode, R.string.audio_night_mode_sub)
        entry(R.string.audio_remember_delay_per_device, R.string.audio_remember_delay_per_device_sub)
        entry(R.string.audio_decoder_priority)
        entry(R.string.audio_enable_downmix_title, R.string.audio_enable_downmix_subtitle)
        entry(R.string.audio_number_of_channels)
        entry(R.string.audio_maintain_original_audio_on_downmix_title, R.string.audio_maintain_original_audio_on_downmix_subtitle)
        entry(R.string.audio_downmix_lfe_level, R.string.audio_downmix_lfe_level_sub)
        entry(R.string.audio_tunneled)
        entry(R.string.audio_force_optical_passthrough, R.string.audio_force_optical_passthrough_sub)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.playback_section_subtitles, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.sub_preferred_lang)
        entry(R.string.sub_secondary_lang)
        entry(R.string.sub_use_forced_subtitles, R.string.sub_use_forced_subtitles_desc)
        entry(R.string.sub_show_only_preferred_languages, R.string.sub_show_only_preferred_languages_desc)
        entry(R.string.sub_strip_sdh, R.string.sub_strip_sdh_desc)
        entry(R.string.sub_on_rewind, R.string.sub_on_rewind_desc)
        entry(R.string.sub_appearance, R.string.sub_appearance_desc)
        entry(R.string.sub_hdr_style, R.string.sub_hdr_style_sub)
        entry(R.string.sub_hdr_text_color)
        entry(R.string.sub_hdr_brightness)
        entry(R.string.sub_hdr_dim_player_controls, R.string.sub_hdr_dim_player_controls_sub)
        entry(R.string.sub_libass, R.string.sub_libass_sub)
        entry(R.string.sub_libass_render_mode, R.string.sub_libass_render_mode_sub)
        entry(R.string.sub_libass_render_scale, R.string.sub_libass_render_scale_sub)
        entry(R.string.sub_font, row = R.string.sub_appearance)
        entry(R.string.sub_size, row = R.string.sub_appearance)
        entry(R.string.sub_bold, row = R.string.sub_appearance)
        entry(R.string.subtitle_style_text_opacity, row = R.string.sub_appearance)
        entry(R.string.sub_bg_opacity, row = R.string.sub_appearance)
        entry(R.string.sub_bg_roundness, row = R.string.sub_appearance)
        entry(R.string.sub_outline, row = R.string.sub_appearance)
        entry(R.string.sub_outline_width, row = R.string.sub_appearance)
        entry(R.string.sub_shadow, row = R.string.sub_appearance)
        entry(R.string.sub_shadow_opacity, row = R.string.sub_appearance)
        entry(R.string.sub_shadow_size, row = R.string.sub_appearance)
        entry(R.string.sub_vertical_offset, row = R.string.sub_appearance)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.video_section, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.playback_afr_mode)
        entry(R.string.playback_resolution_matching, R.string.playback_resolution_matching_sub)
        entry(R.string.dv7_handling_title)
        entry(R.string.audio_dv7_preserve_mapping_title, R.string.audio_dv7_preserve_mapping_sub)
        entry(R.string.audio_dv5_to_dv81_title, R.string.audio_dv5_to_dv81_sub)
        entry(R.string.audio_zero_dovi_l5_title, R.string.audio_zero_dovi_l5_sub)
        entry(R.string.audio_strip_hdr10plus_title, R.string.audio_strip_hdr10plus_sub)
        entry(R.string.playback_true_black_letterbox, R.string.playback_true_black_letterbox_sub)
        entry(R.string.audio_mpv_hwdec_title)
        entry(R.string.audio_mpv_hi10p_gnext_sw_title, R.string.audio_mpv_hi10p_gnext_sw_subtitle)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.playback_section_buffer_network, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.playback_net_nuvio_performance_mode, R.string.playback_net_nuvio_performance_mode_sub)
        entry(R.string.playback_buffer_custom, R.string.playback_buffer_custom_sub)
        entry(R.string.playback_net_custom, R.string.playback_net_custom_sub)
        entry(R.string.playback_buffer_min, R.string.playback_buffer_min_sub)
        entry(R.string.playback_buffer_max, R.string.playback_buffer_max_sub)
        entry(R.string.playback_buffer_initial, R.string.playback_buffer_initial_sub)
        entry(R.string.playback_buffer_after_rebuffer, R.string.playback_buffer_after_rebuffer_sub)
        entry(R.string.playback_buffer_back, R.string.playback_buffer_back_sub)
        entry(R.string.playback_buffer_managed, R.string.playback_buffer_managed_sub)
        entry(R.string.playback_buffer_target, R.string.playback_buffer_target_sub)
        entry(R.string.playback_buffer_allow_large, R.string.playback_buffer_allow_large_sub)
        entry(R.string.playback_cache_vod, R.string.playback_cache_vod_sub)
        entry(R.string.playback_cache_auto_size, R.string.playback_cache_auto_size_sub)
        entry(R.string.playback_cache_vod_size, R.string.playback_cache_vod_size_sub)
        entry(R.string.playback_net_http2, R.string.playback_net_http2_sub)
        entry(R.string.playback_net_parallel, R.string.playback_net_parallel_sub)
        entry(R.string.playback_net_connection_count, R.string.playback_net_connection_count_sub)
        entry(R.string.playback_net_chunk_size, R.string.playback_net_chunk_size_sub)
    }
    page(SettingsCategory.PLAYBACK, section = R.string.settings_p2p_title, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.p2p_consent_enable)
        entry(R.string.settings_p2p_hide_stats_title, R.string.settings_p2p_hide_stats_subtitle)
        entry(R.string.settings_p2p_profile_title)
        entry(R.string.settings_p2p_cache_size_title, R.string.settings_p2p_cache_size_description)
        entry(R.string.settings_p2p_clear_cache_title)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.reshaped_group_subtitles) {
        entry(R.string.autosync_setting_title, R.string.autosync_setting_description)
        entry(R.string.autosync_tolerance_title, R.string.autosync_tolerance_description)
        entry(R.string.autosync_thorough_title, R.string.autosync_thorough_description)
        entry(R.string.audio_sync_metered_title, R.string.audio_sync_metered_description)
        entry(R.string.audio_sync_sampling_title, R.string.audio_sync_sampling_off_description)
        entry(R.string.subtitle_font_title)
        entry(R.string.settings_autosync_bubble_toast, R.string.settings_autosync_bubble_toast_description)
        entry(R.string.settings_autosync_failures_only, R.string.settings_autosync_failures_only_description)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.reshaped_group_seek_previews) {
        entry(R.string.torbox_preview_title, R.string.torbox_preview_description)
        entry(R.string.settings_seek_preview_copies, R.string.settings_seek_preview_copies_description)
        entry(R.string.settings_seek_preview_next, R.string.settings_seek_preview_next_description)
        entry(R.string.torbox_preview_connected_title, R.string.torbox_preview_connected_description)
        entry(R.string.torbox_preview_connect_title, R.string.torbox_preview_connect_description)
        entry(R.string.settings_seekr_api_key)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.reshaped_formats_header) {
        entry(R.string.reshaped_formats_enabled, R.string.reshaped_formats_enabled_sub)
        entry(R.string.reshaped_formats_surround_mode, R.string.reshaped_formats_device_only_note)
        entry(R.string.reshaped_formats_channel_target, R.string.reshaped_formats_channel_target_sub)
        entry(R.string.reshaped_formats_inject_hdr10, R.string.reshaped_formats_inject_hdr10_sub)
        entry(R.string.reshaped_formats_reset_iec_probe, R.string.reshaped_formats_reset_iec_probe_sub)
        entry(R.string.reshaped_formats_forget_rejections, R.string.reshaped_formats_forget_rejections_sub)
        entry(R.string.reshaped_formats_forget_tunnel_stalls)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.reshaped_group_streams) {
        entry(R.string.settings_stream_connection_fit_title, R.string.settings_stream_connection_fit_description)
        entry(R.string.settings_auto_source_recovery, R.string.settings_auto_source_recovery_description)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.reshaped_group_home) {
        entry(R.string.settings_netflix_ui_title, R.string.settings_netflix_ui_description)
        entry(R.string.settings_pill_nav_title, R.string.settings_pill_nav_description)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.settings_live_tv_title) {
        entry(R.string.settings_live_tv_title, R.string.settings_live_tv_description)
        entry(R.string.live_tv_sources_title, R.string.settings_live_tv_sources_description)
        entry(R.string.settings_live_tv_previews_title, R.string.settings_live_tv_previews_description)
        entry(R.string.settings_live_tv_preview_sound_title, R.string.settings_live_tv_preview_sound_description)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.reshaped_sync_sign_in_title) {
        entry(R.string.reshaped_sync_sign_in_title, R.string.reshaped_sync_sign_in_description)
        entry(R.string.reshaped_sync_account_title)
        entry(R.string.reshaped_sync_settings_title, R.string.reshaped_sync_settings_description)
        entry(R.string.reshaped_sync_live_tv_title, R.string.reshaped_sync_live_tv_description)
        entry(R.string.reshaped_sync_personal_title, R.string.reshaped_sync_personal_description)
        entry(R.string.reshaped_sync_now_title)
    }
    page(SettingsCategory.NUVIO_RESHAPED, section = R.string.reshaped_group_diagnostics) {
        entry(R.string.autosync_debug_logs_title, R.string.autosync_debug_logs_description)
        entry(R.string.reshaped_debug_logs_to_phone_title, R.string.reshaped_debug_logs_to_phone_description)
        entry(R.string.audio_sync_show_statistics_title, R.string.audio_sync_show_statistics_subtitle)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Debrid) {
        entry(R.string.debrid_cloud_library, R.string.debrid_cloud_library_description)
        entry(R.string.debrid_enable_title, R.string.debrid_enable_subtitle)
        entry(R.string.debrid_resolve_with, R.string.debrid_resolve_with_description)
        entry(R.string.debrid_prepare_instant_playback, R.string.debrid_prepare_instant_playback_description)
        entry(R.string.debrid_prepare_stream_count)
        entry(R.string.debrid_formatter_title, R.string.debrid_formatter_subtitle)
        entry(R.string.debrid_format_server_results, R.string.debrid_format_server_results_description)
        entry(R.string.debrid_formatter_reset_title, R.string.debrid_formatter_reset_subtitle)
        entry(R.string.debrid_stream_max_results_title, R.string.debrid_stream_max_results_subtitle)
        entry(R.string.debrid_stream_sort_title, R.string.debrid_stream_sort_subtitle)
        entry(R.string.debrid_stream_per_resolution_limit_title, R.string.debrid_stream_per_resolution_limit_subtitle)
        entry(R.string.debrid_stream_per_quality_limit_title, R.string.debrid_stream_per_quality_limit_subtitle)
        entry(R.string.debrid_stream_size_range_title, R.string.debrid_stream_size_range_subtitle)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Usenet) {
        entry(R.string.usenet_builtin_enabled, R.string.usenet_builtin_description)
        entry(R.string.usenet_phone_setup, R.string.usenet_phone_setup_description)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Usenet, section = R.string.usenet_section_providers) {
        entry(R.string.usenet_add_provider, R.string.usenet_provider_priority_hint)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Usenet, section = R.string.usenet_section_indexers) {
        entry(R.string.usenet_add_indexer, R.string.usenet_indexer_hint)
        entry(R.string.usenet_indexer_fallback, R.string.usenet_indexer_fallback_description)
        entry(R.string.usenet_hide_duplicates, R.string.usenet_hide_duplicates_description)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Usenet, section = R.string.usenet_section_search) {
        entry(R.string.usenet_custom_addon_name, R.string.usenet_custom_addon_name_hint)
        entry(R.string.usenet_addon_name_format)
        entry(R.string.usenet_filters, R.string.usenet_filters_hint)
        entry(R.string.usenet_sort_priority, R.string.usenet_sort_priority_hint)
        entry(R.string.usenet_ranking_phone, R.string.usenet_ranking_phone_desc)
        entry(R.string.usenet_result_limit, R.string.usenet_result_limit_description)
        entry(R.string.usenet_indexer_results, R.string.usenet_indexer_results_description)
        entry(R.string.usenet_progressive_results, R.string.usenet_progressive_results_description)
        entry(R.string.usenet_available_first, R.string.usenet_available_first_description)
        entry(R.string.usenet_stream_formatter, R.string.usenet_stream_formatter_description)
        entry(R.string.usenet_show_release_names, R.string.usenet_show_release_names_description)
        entry(R.string.usenet_min_resolution, row = R.string.usenet_filters)
        entry(R.string.usenet_max_size, row = R.string.usenet_filters)
        entry(R.string.usenet_max_age, row = R.string.usenet_filters)
        entry(R.string.usenet_exclude_low_quality, row = R.string.usenet_filters)
        entry(R.string.usenet_exclude_full_disc, row = R.string.usenet_filters)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Usenet, section = R.string.usenet_section_playback) {
        entry(R.string.usenet_self_hosted, R.string.usenet_self_hosted_description)
        entry(R.string.usenet_search_user_agent, R.string.usenet_search_user_agent_description)
        entry(R.string.usenet_download_user_agent, R.string.usenet_download_user_agent_description)
        entry(R.string.usenet_fallback, R.string.usenet_fallback_description)
        entry(R.string.usenet_fallback_max_attempts, R.string.usenet_fallback_max_attempts_description)
        entry(R.string.usenet_hole_filling, R.string.usenet_hole_filling_description)
        entry(R.string.usenet_max_missing_articles)
        entry(R.string.usenet_max_consecutive_missing)
        entry(R.string.usenet_prefetch_results, R.string.usenet_prefetch_results_description)
        entry(R.string.usenet_cache_nzb, R.string.usenet_cache_nzb_description)
        entry(R.string.usenet_fast_mkv, R.string.usenet_fast_mkv_description)
        entry(R.string.usenet_fast_nzb, R.string.usenet_fast_nzb_description)
        entry(R.string.usenet_prewarm, R.string.usenet_prewarm_description)
        entry(R.string.usenet_profile, R.string.usenet_profile_description)
        entry(R.string.usenet_read_ahead, R.string.usenet_read_ahead_description)
        entry(R.string.usenet_connections, R.string.usenet_connections_description)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Usenet, section = R.string.usenet_section_diagnostics) {
        entry(R.string.usenet_stats_reset, R.string.usenet_stats_reset_desc)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.Tmdb) {
        entry(R.string.tmdb_enable_title, R.string.tmdb_enable_subtitle)
        entry(R.string.tmdb_modern_home_title, R.string.tmdb_modern_home_subtitle)
        entry(R.string.tmdb_enrich_continue_watching_title, R.string.tmdb_enrich_continue_watching_subtitle)
        entry(R.string.tmdb_language_title, R.string.tmdb_language_subtitle)
        entry(R.string.tmdb_artwork_title, R.string.tmdb_artwork_subtitle)
        entry(R.string.tmdb_basic_info_title, R.string.tmdb_basic_info_subtitle)
        entry(R.string.tmdb_details_title, R.string.tmdb_details_subtitle)
        entry(R.string.tmdb_credits_title, R.string.tmdb_credits_subtitle)
        entry(R.string.tmdb_productions_title, R.string.tmdb_productions_subtitle)
        entry(R.string.tmdb_networks_title, R.string.tmdb_networks_subtitle)
        entry(R.string.tmdb_episodes_title, R.string.tmdb_episodes_subtitle)
        entry(R.string.tmdb_season_posters_title, R.string.tmdb_season_posters_subtitle)
        entry(R.string.tmdb_trailers_title, R.string.tmdb_trailers_subtitle)
        entry(R.string.tmdb_more_like_this_title, R.string.tmdb_more_like_this_subtitle)
        entry(R.string.tmdb_collections_title, R.string.tmdb_collections_subtitle)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.MdbList) {
        entry(R.string.mdblist_enable_title, R.string.mdblist_enable_subtitle)
        entry(R.string.mdblist_api_key_title, R.string.mdblist_ratings_credentials_subtitle)
        entry(R.string.mdblist_show_on_hero_title, R.string.mdblist_show_on_hero_subtitle)
    }
    page(SettingsCategory.INTEGRATION, integration = IntegrationSettingsSection.AnimeSkip) {
        entry(R.string.animeskip_enable_title, R.string.animeskip_enable_subtitle)
        entry(R.string.animeskip_client_id_title, R.string.animeskip_client_id_subtitle)
    }
    page(SettingsCategory.TRACKING) {
        entry(R.string.trakt_name)
        entry(R.string.simkl_name)
        entry(R.string.mdblist_name)
        entry(R.string.trakt_library_source_title, R.string.trakt_library_source_subtitle)
        entry(R.string.trakt_watch_progress_title, R.string.trakt_watch_progress_subtitle)
        entry(R.string.trakt_more_like_this_source_title, R.string.trakt_more_like_this_source_subtitle)
        entry(R.string.tracking_ratings_title, R.string.tracking_ratings_subtitle)
        entry(R.string.trakt_continue_watching_window, R.string.trakt_continue_watching_subtitle)
        entry(R.string.trakt_comments_title, R.string.trakt_comments_subtitle)
        entry(R.string.tracking_simkl_anime_id_title, R.string.tracking_simkl_anime_id_subtitle)
        entry(R.string.settings_tracking_completion_title, R.string.settings_tracking_completion_subtitle)
        entry(R.string.settings_tracking_rewatch_title, R.string.settings_tracking_rewatch_subtitle)
        entry(R.string.mdblist_library_lists, R.string.mdblist_library_lists_description)
    }
    page(SettingsCategory.ADVANCED, mode = SettingsSearchMode.ESSENTIAL) {
        entry(R.string.experience_mode_switch_to_advanced, R.string.experience_mode_switch_to_advanced_subtitle)
    }
    page(SettingsCategory.ADVANCED, mode = SettingsSearchMode.ADVANCED) {
        entry(R.string.experience_mode_switch_to_essential, R.string.experience_mode_switch_to_essential_subtitle)
        entry(R.string.advanced_fast_horizontal_navigation, R.string.advanced_fast_horizontal_navigation_subtitle)
        entry(R.string.advanced_nuvio_focus_scroll, R.string.advanced_nuvio_focus_scroll_subtitle)
        entry(R.string.advanced_rgb565, R.string.advanced_rgb565_subtitle)
        entry(R.string.advanced_hardware_bitmaps, R.string.advanced_hardware_bitmaps_subtitle)
        entry(R.string.appearance_startup_splash, R.string.appearance_startup_splash_subtitle)
        entry(R.string.advanced_remember_last_profile, R.string.advanced_remember_last_profile_subtitle)
        entry(R.string.advanced_confirm_exit, R.string.advanced_confirm_exit_subtitle)
        entry(R.string.advanced_sentry_reports, R.string.advanced_sentry_reports_subtitle)
        entry(R.string.advanced_playback_issue_reports, R.string.advanced_playback_issue_reports_subtitle)
        entry(R.string.advanced_player_stats_hud, R.string.advanced_player_stats_hud_subtitle)
        entry(R.string.network_speed_test_run, R.string.network_speed_test_subtitle)
        entry(R.string.stream_test_card_title, R.string.stream_quality_unknown)
        entry(R.string.advanced_clear_cw_cache, R.string.advanced_clear_cw_cache_subtitle)
        entry(R.string.dv7_libdovi_mode_row_title, R.string.dv7_libdovi_mode_caption)
    }
    page(SettingsCategory.ABOUT) {
        entry(R.string.about_update_channel_title, R.string.about_update_channel_subtitle)
        entry(R.string.about_update_banner_title, R.string.about_update_banner_subtitle)
        entry(R.string.about_update_optimize_install_title, R.string.about_update_optimize_install_subtitle)
        entry(R.string.about_update_auto_install_title, R.string.about_update_auto_install_subtitle)
        entry(R.string.about_update_auto_install_notice_title, R.string.about_update_auto_install_notice_subtitle)
        entry(R.string.about_check_updates, R.string.about_check_updates_subtitle)
        entry(R.string.about_privacy_policy, R.string.about_privacy_policy_subtitle)
        entry(R.string.support_nuvio_name, R.string.about_supporters_contributors_subtitle)
        entry(R.string.about_licenses_attributions, R.string.about_licenses_attributions_subtitle)
    }
}.entries

internal fun visibleSettingsSearchEntries(
    categories: Collection<SettingsCategory>,
    isEssentialMode: Boolean
): List<SettingsSearchEntry> = settingsSearchIndex.filter { entry ->
    entry.category in categories && when (entry.mode) {
        SettingsSearchMode.ANY -> true
        SettingsSearchMode.ADVANCED -> !isEssentialMode
        SettingsSearchMode.ESSENTIAL -> isEssentialMode
    }
}
