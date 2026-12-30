cmake_minimum_required(VERSION 3.22)

project(keihome_hyos_native LANGUAGES CXX ASM)

if(NOT ANDROID)
    message(FATAL_ERROR "KeiHome native payload requires the Android NDK")
endif()
if(NOT "${ANDROID_ABI}" STREQUAL "arm64-v8a")
    message(FATAL_ERROR "KeiHome supports only arm64-v8a for the launcher payload")
endif()

add_library(keihome_hyos_lsp SHARED
    keihome_hyos_native_hook.cpp
    lsposed_hook_backend.cpp
    arm64_exact_patch.cpp
    icon_highlight_profile.cpp
    small_folder_material_profile.cpp
    transition_blur_profile.cpp
    transition_blur_hooks.cpp
    carousel_idle_profile.cpp
    carousel_idle.cpp
    carousel_idle.S
    maml_ticker_idle_profile.cpp
    maml_ticker_idle.cpp
    maml_ticker_idle.S
    maml_icon_update_profile.cpp
    maml_icon_update.cpp
    maml_icon_update.S
    transition_blur.S
    small_folder_material.cpp
    small_folder_material_bridge.S
    small_folder_scale_profile.cpp
    small_folder_scale.cpp
    small_folder_scale.S
    drawer_background_profile.cpp
    drawer_background.cpp
    drawer_background.S
    maml_hd_scale_profile.cpp
    maml_hd_scale.cpp
    maml_hd_scale.S
    search_capsule_profile.cpp
    search_capsule.cpp
    search_capsule.S
    icon_highlight_hooks.cpp
    icon_highlight_bridge.S
    icon_dimming_profile.cpp
    icon_dimming_hooks.cpp
    icon_dimming_bridge.S
    recents_white_backing_profile.cpp
    recents_white_backing_hooks.cpp
    recents_white_backing_bridge.S
    launcher_label_profile.cpp
    launcher_label_hooks.cpp
    launcher_label_bridge.S
    dock_glass_profile.cpp
    dock_glass_refresh.cpp
    dock_glass_hooks.cpp
    dock_glass_payload.S
    pad_dock_profile.cpp
    pad_dock_hooks.cpp
    pad_dock_bridge.S
    pad_recents_profile.cpp
    pad_recents_hooks.cpp
    pad_recents_bridge.S
    launcher_glass_policy.cpp
    launcher_glass_material_profile.cpp
    launcher_glass_material_hooks.cpp
    launcher_glass_material_bridge.S
    launcher_glass_patch.cpp
    monet_hooks.cpp
    verified_elf_image.cpp
    launcher_form_factor.cpp
    monet_image_identity.cpp
    monet_image_recovery.cpp
    monet_image_recovery_resolver.cpp
    monet_image_recovery_bridge.S
    monet_policy_server.cpp
    monet_tint_profile.cpp
    monochrome_gate_resolver.cpp
    monet_tint_bridge.S
    selection_profile.cpp
    monet_selection_bridge.S
    deferred_zip_release.cpp
    bg_thread_priority.cpp
    bg_thread_priority_hooks.cpp
    maml_zip_release_profile.cpp
    maml_zip_release_hooks.cpp
    maml_zip_share.cpp
    maml_zip_share_profile.cpp
    wallpaper_reconnect_profile.cpp
    wallpaper_reconnect_hooks.cpp
    top_task_guard_profile.cpp
    top_task_guard_hooks.cpp
    top_task_guard_bridge.S
)

target_include_directories(keihome_hyos_lsp PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
)
target_compile_features(keihome_hyos_lsp PRIVATE cxx_std_17)
target_compile_options(keihome_hyos_lsp PRIVATE
    -fno-exceptions
    -fno-rtti
    -fno-threadsafe-statics
    -fvisibility=hidden
    -fvisibility-inlines-hidden
    -ffunction-sections
    -fdata-sections
    -mbranch-protection=standard
    -Wall
    -Wextra
    -Werror
)
target_link_options(keihome_hyos_lsp PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
    -Wl,--gc-sections
    -Wl,--no-undefined
    -Wl,-z,relro
    -Wl,-z,now
)
target_link_libraries(keihome_hyos_lsp PRIVATE log dl binder_ndk android)
set_target_properties(keihome_hyos_lsp PROPERTIES
    CXX_EXTENSIONS OFF
    OUTPUT_NAME "keihome_hyos_lsp"
)
